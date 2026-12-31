#include "displayx_server.hpp"

#include "egl.hpp"

#include <android/hardware_buffer.h>
#include <android/log.h>
#include <poll.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>
#include <algorithm>
#include <atomic>
#include <cerrno>
#include <chrono>
#include <csignal>
#include <deque>
#include <cstring>
#include <map>
#include <memory>
#include <mutex>
#include <thread>
#include <vector>

#define DX_TAG "DisplayX"
#define DX_LOGI(...) __android_log_print(ANDROID_LOG_INFO, DX_TAG, __VA_ARGS__)
#define DX_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, DX_TAG, __VA_ARGS__)

namespace {

// The layer's request codes (DisplayXCodes in its header).
enum : uint32_t {
    CREATE_SWAPCHAIN = 1,
    DESTROY_SWAPCHAIN_NOTIFY = 2,
    PRESENT = 3,
    PRESENT_COMPLETE = 4,
    HDR_METADATA = 6,
    DESTROY_SWAPCHAIN_COMPLETE = 7,
};

/** DisplayX drawable ids sit far above the Java direct-content ids on the same window. */
constexpr int DISPLAYX_DRAWABLE_BASE = 1 << 20;

struct Image {
    AHardwareBuffer *ahb = nullptr;
    Drawable *drawable = nullptr; // owned by the window's direct slots once handed over
};

std::atomic<int> fpsLimit{0};

struct Swapchain {
    int ownerFd = -1;
    uint32_t window = 0;
    uint32_t colorSpace = 0;
    float hdr[12] = {};
    bool hdrSet = false;
    int32_t lastPresented = -1;
    int64_t lastShownNs = 0;
    std::vector<Image> images;
};

std::mutex lock;
std::condition_variable swappedCv;
std::atomic<uint64_t> swapCounter{0};
std::atomic<uint64_t> presentCounter{0};
std::atomic<bool> running{false};
std::map<uint64_t, std::shared_ptr<Swapchain>> swapchains;

uint64_t swapchainKey(int fd, uint8_t id) {
    return (static_cast<uint64_t>(static_cast<uint32_t>(fd)) << 8) | id;
}
std::vector<int> clientFds;
std::vector<std::thread> clientThreads;

/** One presented frame waiting its turn; the dispatcher shows the newest per swapchain and drops the rest. */
struct QueuedFrame {
    uint8_t swapId;
    uint32_t index;
    uint64_t presentId;
    int fenceFd;
    int clientFd;
};
std::deque<QueuedFrame> presentQueue;
std::condition_variable queueCv;
std::thread dispatchThread;
int listenFd = -1;
std::thread acceptThread;
EGLRenderer *renderer = nullptr;

void releaseSwapchain(const std::shared_ptr<Swapchain> &swapchain) {
    for (auto &image : swapchain->images) {
        if (image.drawable && renderer) {
            int drawableId = image.drawable->id;
            renderer->displayxRemoveContent(swapchain->window, drawableId);
            image.drawable = nullptr;
        }
        if (image.ahb) {
            AHardwareBuffer_release(image.ahb);
            image.ahb = nullptr;
        }
    }
}

/** One SEQPACKET datagram, plus the fence fd it may carry. */
ssize_t recvPacket(int fd, char *buf, size_t cap, int *ancillaryFd) {
    *ancillaryFd = -1;
    std::vector<char> control(CMSG_SPACE(sizeof(int)));
    struct iovec iov{buf, cap};
    struct msghdr msg{};
    msg.msg_iov = &iov;
    msg.msg_iovlen = 1;
    msg.msg_control = control.data();
    msg.msg_controllen = control.size();
    ssize_t size = recvmsg(fd, &msg, MSG_CMSG_CLOEXEC);
    if (size < 0) return size;
    for (struct cmsghdr *cmsg = CMSG_FIRSTHDR(&msg); cmsg; cmsg = CMSG_NXTHDR(&msg, cmsg)) {
        if (cmsg->cmsg_level == SOL_SOCKET && cmsg->cmsg_type == SCM_RIGHTS && cmsg->cmsg_len >= CMSG_LEN(sizeof(int)))
            *ancillaryFd = *reinterpret_cast<int *>(CMSG_DATA(cmsg));
    }
    return size;
}

bool sendPacket(int fd, const void *data, size_t len) {
    return send(fd, data, len, MSG_NOSIGNAL) == static_cast<ssize_t>(len);
}

void presentComplete(int fd, uint8_t id, uint64_t presentId, const std::vector<uint32_t> &released) {
    std::vector<char> buf(4 + 1 + 8 + 4 + released.size() * 4);
    size_t at = 0;
    uint32_t code = PRESENT_COMPLETE;
    memcpy(buf.data() + at, &code, 4); at += 4;
    memcpy(buf.data() + at, &id, 1); at += 1;
    memcpy(buf.data() + at, &presentId, 8); at += 8;
    uint32_t count = static_cast<uint32_t>(released.size());
    memcpy(buf.data() + at, &count, 4); at += 4;
    if (!released.empty()) memcpy(buf.data() + at, released.data(), released.size() * 4);
    sendPacket(fd, buf.data(), at);
}

/** Waits for the fence the guest rendered with, then closes it. Bounded: a fence that never
 * signals (a wedged GPU queue) must not wedge the dispatcher — the guest's audio thread would
 * keep playing over a frozen picture while its render thread starves in acquire. */
void waitFence(int fd) {
    if (fd < 0) return;
    struct pollfd pfd{fd, POLLIN, 0};
    for (int waited = 0; waited < 2000 && running.load(); waited += 50) {
        if (poll(&pfd, 1, 50) > 0) break;
        if (waited == 1950)
            DX_LOGE("fence did not signal within 2s; presenting anyway");
    }
    close(fd);
}

void dispatchLoop() {
    while (true) {
        QueuedFrame frame;
        std::vector<uint32_t> dropped;
        {
            std::unique_lock<std::mutex> guard(lock);
            queueCv.wait(guard, [] { return !presentQueue.empty() || !running.load(); });
            if (presentQueue.empty()) {
                if (!running.load()) return;
                continue;
            }
            // the newest frame wins; everything older for the same swapchain is dropped whole
            frame = presentQueue.back();
            for (auto it = presentQueue.begin(); it != presentQueue.end();) {
                if (it->swapId == frame.swapId && &*it != &presentQueue.back()) {
                    dropped.push_back(it->index);
                    if (it->fenceFd >= 0) close(it->fenceFd);
                    it = presentQueue.erase(it);
                } else ++it;
            }
            presentQueue.pop_back();
        }
        std::shared_ptr<Swapchain> swapchain;
        {
            std::lock_guard<std::mutex> guard(lock);
            auto it = swapchains.find(swapchainKey(frame.clientFd, frame.swapId));
            if (it != swapchains.end()) swapchain = it->second;
        }
        if (!swapchain || frame.index >= swapchain->images.size() || !swapchain->images[frame.index].ahb || !renderer) {
            if (frame.fenceFd >= 0) close(frame.fenceFd);
            std::vector<uint32_t> released = dropped;
            released.push_back(frame.index);
            presentComplete(frame.clientFd, frame.swapId, frame.presentId, released);
            continue;
        }
        waitFence(frame.fenceFd);
        // the frame limiter, before the frame is shown: holding the completion alone does not
        // slow a mailbox guest, which never waits for it (the X11 limiter's guest does)
        {
            int limit = fpsLimit.load();
            if (limit > 0) {
                int64_t period = 1000000000LL / limit;
                int64_t now = std::chrono::duration_cast<std::chrono::nanoseconds>(
                        std::chrono::steady_clock::now().time_since_epoch()).count();
                int64_t showAt = std::max(now, std::min(swapchain->lastShownNs + period, now + 8 * period));
                while (running.load()) {
                    int64_t left = showAt - std::chrono::duration_cast<std::chrono::nanoseconds>(
                            std::chrono::steady_clock::now().time_since_epoch()).count();
                    if (left <= 0) break;
                    std::this_thread::sleep_for(std::chrono::milliseconds(std::min<int64_t>(left / 1000000 + 1, 10)));
                }
                swapchain->lastShownNs = showAt;
            }
        }
        Image &image = swapchain->images[frame.index];
        int drawableId = DISPLAYX_DRAWABLE_BASE + ((frame.swapId << 8) | static_cast<int>(frame.index));
        // snapshot before requestRenderer() inside displayxTouchContent/SetContent so a fast
        // swap that finishes before wait_for() is still observed instead of stalling 500ms
        uint64_t seen = swapCounter.load();
        bool shown = false;
        if (image.drawable)
            shown = renderer->displayxTouchContent(swapchain->window, drawableId);
        if (!shown) {
            AHardwareBuffer_Desc desc{};
            AHardwareBuffer_describe(image.ahb, &desc);
            auto drawable = std::make_unique<Drawable>();
            drawable->id = drawableId;
            drawable->width = static_cast<int>(desc.width);
            drawable->height = static_cast<int>(desc.height);
            drawable->format = static_cast<int>(desc.format);
            drawable->ahb = image.ahb;
            drawable->isDirectContent = true;
            drawable->swapRB = false;
            if (renderer->displayxSetContent(swapchain->window, drawableId, drawable.get())) {
                image.drawable = drawable.release();
                shown = true;
            } else {
                DX_LOGE("displayxSetContent failed for swapchain %u window %u image %u",
                        frame.swapId, swapchain->window, frame.index);
            }
        }
        std::vector<uint32_t> released = dropped;
        if (shown) {
            {
                std::unique_lock<std::mutex> guard(lock);
                // bounded, like the fence: a renderer that stopped swapping (paused surface,
                // wedged frame) must not wedge the dispatcher behind it
                if (!swappedCv.wait_for(guard, std::chrono::milliseconds(500),
                                        [&] { return swapCounter.load() != seen || !running.load(); })
                        && running.load())
                    DX_LOGE("no swap within 500ms of presenting swapchain %u (presents=%llu swaps=%llu)",
                            frame.swapId,
                            static_cast<unsigned long long>(presentCounter.load()),
                            static_cast<unsigned long long>(seen));
            }
            if (swapchain->lastPresented >= 0 && swapchain->lastPresented != static_cast<int32_t>(frame.index))
                released.push_back(static_cast<uint32_t>(swapchain->lastPresented));
            swapchain->lastPresented = static_cast<int32_t>(frame.index);
        } else {
            released.push_back(frame.index);
        }
        presentComplete(frame.clientFd, frame.swapId, frame.presentId, released);
    }
}

void handleClient(int fd) {
    char buf[1024];
    while (true) {
        int fenceFd = -1;
        ssize_t size = recvPacket(fd, buf, sizeof(buf), &fenceFd);
        if (size < 4) {
            if (fenceFd >= 0) close(fenceFd);
            break;
        }
        uint32_t code;
        memcpy(&code, buf, 4);
        switch (code) {
            case CREATE_SWAPCHAIN: {
                if (size < 25) break;
                auto swapchain = std::make_shared<Swapchain>();
                uint8_t id = static_cast<uint8_t>(buf[4]);
                uint32_t imageCount;
                memcpy(&imageCount, buf + 5, 4);
                memcpy(&swapchain->window, buf + 9, 4);
                memcpy(&swapchain->colorSpace, buf + 21, 4);
                swapchain->ownerFd = fd;
                bool ok = true;
                for (uint32_t i = 0; i < imageCount; i++) {
                    AHardwareBuffer *buffer = nullptr;
                    if (AHardwareBuffer_recvHandleFromUnixSocket(fd, &buffer) != 0 || !buffer) {
                        ok = false;
                        break;
                    }
                    swapchain->images.push_back(Image{buffer, nullptr});
                }
                if (ok) {
                    std::lock_guard<std::mutex> guard(lock);
                    auto previous = swapchains.find(swapchainKey(fd, id));
                    if (previous != swapchains.end()) releaseSwapchain(previous->second);
                    swapchains[swapchainKey(fd, id)] = swapchain;
                    DX_LOGI("swapchain %u: %zu images on window %u, color space %u", id, swapchain->images.size(), swapchain->window, swapchain->colorSpace);
                } else {
                    releaseSwapchain(swapchain);
                }
                break;
            }
            case PRESENT: {
                if (size < 17) {
                    if (fenceFd >= 0) close(fenceFd);
                    break;
                }
                QueuedFrame queued{};
                memcpy(&queued.swapId, buf + 4, 1);
                memcpy(&queued.index, buf + 5, 4);
                memcpy(&queued.presentId, buf + 9, 8);
                queued.fenceFd = fenceFd;
                queued.clientFd = fd;
                presentCounter.fetch_add(1);
                {
                    std::lock_guard<std::mutex> guard(lock);
                    presentQueue.push_back(queued);
                }
                queueCv.notify_one();
                break;
            }
            case DESTROY_SWAPCHAIN_NOTIFY: {
                if (size < 5) break;
                uint8_t id = static_cast<uint8_t>(buf[4]);
                {
                    std::lock_guard<std::mutex> guard(lock);
                    for (auto it = presentQueue.begin(); it != presentQueue.end();) {
                        if (it->swapId == id) {
                            if (it->fenceFd >= 0) close(it->fenceFd);
                            it = presentQueue.erase(it);
                        } else ++it;
                    }
                }
                std::shared_ptr<Swapchain> swapchain;
                {
                    std::lock_guard<std::mutex> guard(lock);
                    auto it = swapchains.find(swapchainKey(fd, id));
                    if (it != swapchains.end()) {
                        swapchain = it->second;
                        swapchains.erase(it);
                    }
                }
                char reply[5];
                uint32_t complete = DESTROY_SWAPCHAIN_COMPLETE;
                memcpy(reply, &complete, 4);
                memcpy(reply + 4, &id, 1);
                sendPacket(fd, reply, sizeof(reply));
                if (swapchain) releaseSwapchain(swapchain);
                break;
            }
            case HDR_METADATA: {
                if (size >= 53) {
                    uint8_t id = static_cast<uint8_t>(buf[4]);
                    std::lock_guard<std::mutex> guard(lock);
                    auto it = swapchains.find(swapchainKey(fd, id));
                    if (it != swapchains.end()) {
                        memcpy(it->second->hdr, buf + 5, sizeof(it->second->hdr));
                        it->second->hdrSet = true;
                        DX_LOGI("swapchain %u HDR metadata: white %.3f, max %.0f cd/m2, maxCLL %.0f nits",
                                id, it->second->hdr[6], it->second->hdr[8], it->second->hdr[10]);
                    }
                }
                break;
            }
            default:
                if (fenceFd >= 0) close(fenceFd);
                break;
        }
    }
    {
        std::lock_guard<std::mutex> guard(lock);
        clientFds.erase(std::remove(clientFds.begin(), clientFds.end(), fd), clientFds.end());
        for (auto it = swapchains.begin(); it != swapchains.end();) {
            if (it->second->ownerFd == fd) {
                releaseSwapchain(it->second);
                it = swapchains.erase(it);
            } else ++it;
        }
    }
    close(fd);
}

void acceptLoop() {
    while (running.load()) {
        int fd = accept(listenFd, nullptr, nullptr);
        if (fd < 0) break;
        std::lock_guard<std::mutex> guard(lock);
        clientFds.push_back(fd);
        clientThreads.emplace_back(handleClient, fd);
    }
}

} // namespace

static std::mutex startLock;

bool displayx_start(EGLRenderer *instance) {
    std::lock_guard<std::mutex> guard(startLock);
    if (running.load()) return true;
    if (!instance) return false;
    signal(SIGPIPE, SIG_IGN);
    renderer = instance;
    listenFd = socket(AF_UNIX, SOCK_SEQPACKET, 0);
    if (listenFd < 0) return false;
    struct sockaddr_un address{};
    address.sun_family = AF_UNIX;
    const char *name = "displayx";
    size_t nameLen = strlen(name);
    address.sun_path[0] = '\0';
    memcpy(address.sun_path + 1, name, nameLen);
    socklen_t length = static_cast<socklen_t>(offsetof(struct sockaddr_un, sun_path) + 1 + nameLen);
    if (bind(listenFd, reinterpret_cast<struct sockaddr *>(&address), length) != 0 || listen(listenFd, 1) != 0) {
        DX_LOGE("could not bind the displayx socket, errno %d", errno);
        close(listenFd);
        listenFd = -1;
        renderer = nullptr;
        return false;
    }
    running.store(true);
    acceptThread = std::thread(acceptLoop);
    dispatchThread = std::thread(dispatchLoop);
    DX_LOGI("listening");
    return true;
}

void displayx_stop() {
    std::unique_lock<std::mutex> guard(startLock);
    if (!running.exchange(false)) return;
    if (listenFd >= 0) {
        shutdown(listenFd, SHUT_RDWR);
        close(listenFd);
        listenFd = -1;
    }
    std::vector<int> clients;
    {
        std::lock_guard<std::mutex> guard(lock);
        clients = clientFds;
    }
    for (int fd : clients) shutdown(fd, SHUT_RDWR);
    queueCv.notify_all();
    swappedCv.notify_all();
    if (acceptThread.joinable()) acceptThread.join();
    if (dispatchThread.joinable()) dispatchThread.join();
    {
        std::lock_guard<std::mutex> guard(lock);
        for (auto &queued : presentQueue)
            if (queued.fenceFd >= 0) close(queued.fenceFd);
        presentQueue.clear();
    }
    for (auto &thread : clientThreads)
        if (thread.joinable()) thread.join();
    clientThreads.clear();
    {
        std::lock_guard<std::mutex> guard(lock);
        for (auto &entry : swapchains) releaseSwapchain(entry.second);
        swapchains.clear();
        clientFds.clear();
    }
    renderer = nullptr;
    DX_LOGI("stopped");
}

void displayx_setFpsLimit(int framesPerSecond) {
    fpsLimit.store(std::max(0, std::min(1000, framesPerSecond)));
}

void displayx_frameSwapped() {
    if (!running.load()) return;
    swapCounter.fetch_add(1);
    {
        std::lock_guard<std::mutex> guard(lock);
    }
    swappedCv.notify_all();
}
