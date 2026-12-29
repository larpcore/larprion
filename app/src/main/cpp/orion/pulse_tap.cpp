// In-game recording, sound: reads what the game plays from PulseAudio's monitor of the output, as raw 48 kHz 16-bit stereo.
// Larprion's pulseaudio pack ships libpulse.so (13.0) but no libpulse-simple.so and no pactl, so this talks to the running
// PulseAudio through the plain libpulse context/stream API (the same dlopen pattern as pasink.c), loaded at run time by path.
// The DirectAudio/AAudio socket tap below shares this file (it is part of the app's "orion" library, unlike audiotap.cpp).
#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <errno.h>
#include <poll.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#define TAG "PulseTap"

namespace {
struct SampleSpec { int format; uint32_t rate; uint8_t channels; };                 // pa_sample_spec
struct BufferAttr { uint32_t maxlength, tlength, prebuf, minreq, fragsize; };        // pa_buffer_attr

typedef void *(*MainloopNew)(void);
typedef int (*MainloopStart)(void *);
typedef void (*MainloopVoid)(void *);
typedef void *(*MainloopGetApi)(void *);
typedef void (*MainloopSignal)(void *, int);
typedef void *(*ContextNew)(void *, const char *);
typedef int (*ContextConnect)(void *, const char *, int, void *);
typedef void (*ContextVoid)(void *);
typedef void (*ContextSetStateCb)(void *, void (*)(void *, void *), void *);
typedef int (*ContextGetState)(void *);
typedef int (*ContextGetErrno)(void *);
typedef void *(*ContextGetInfo)(void *, void (*)(void *, const void *, void *), void *);
typedef void *(*ContextGetSourceInfoList)(void *, void (*)(void *, const void *, int, void *), void *);
typedef int (*OperationGetState)(void *);
typedef void *(*StreamNew)(void *, const char *, const SampleSpec *, const void *);
typedef int (*StreamConnectRecord)(void *, const char *, const BufferAttr *, int);
typedef void (*StreamSetReadCb)(void *, void (*)(void *, size_t, void *), void *);
typedef void (*StreamSetStateCb)(void *, void (*)(void *, void *), void *);
typedef int (*StreamPeek)(void *, void **, size_t *);
typedef int (*StreamDrop)(void *);
typedef const SampleSpec *(*StreamGetSampleSpec)(void *);
typedef const char *(*StrError)(int);

struct Api {
    MainloopNew mainloop_new = nullptr;
    MainloopStart mainloop_start = nullptr;
    MainloopVoid mainloop_stop = nullptr, mainloop_free = nullptr, mainloop_lock = nullptr,
                 mainloop_unlock = nullptr, mainloop_wait = nullptr;
    MainloopSignal mainloop_signal = nullptr;
    MainloopGetApi mainloop_get_api = nullptr;
    ContextNew context_new = nullptr;
    ContextConnect context_connect = nullptr;
    ContextVoid context_disconnect = nullptr, context_unref = nullptr;
    ContextSetStateCb context_set_state_callback = nullptr;
    ContextGetState context_get_state = nullptr;
    ContextGetErrno context_get_errno = nullptr;
    ContextGetInfo context_get_server_info = nullptr;
    ContextGetSourceInfoList context_get_source_info_list = nullptr;
    OperationGetState operation_get_state = nullptr;
    ContextVoid operation_unref = nullptr;
    StreamNew stream_new = nullptr;
    StreamConnectRecord stream_connect_record = nullptr;
    ContextVoid stream_disconnect = nullptr, stream_unref = nullptr;
    ContextGetState stream_get_state = nullptr;
    StreamSetReadCb stream_set_read_callback = nullptr;
    StreamSetStateCb stream_set_state_callback = nullptr;
    StreamPeek stream_peek = nullptr;
    StreamDrop stream_drop = nullptr;
    StreamGetSampleSpec stream_get_sample_spec = nullptr;
    StrError pa_strerror = nullptr;
};

std::mutex gLock;
bool gLoaded = false;
Api gApi;
std::string gError;

void setError(const std::string &text) {
    std::lock_guard<std::mutex> g(gLock);
    gError = text;
    __android_log_print(ANDROID_LOG_WARN, TAG, "%s", text.c_str());
}

std::string toString(JNIEnv *env, jstring s) {
    if (!s) return "";
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

template <typename T>
bool sym(void *h, T &out, const char *name) {
    out = (T) dlsym(h, name);
    return out != nullptr;
}

bool loadLibraries(const std::string &dir) {
    std::lock_guard<std::mutex> g(gLock);
    if (gLoaded) return true;

    // the pack's own copies, by path, exactly as pasink loads them (libpulsecore is the daemon's library: not loaded here)
    const char *names[] = {"libsndfile.so", "libpulsecommon-17.0.so", "libpulsecommon-13.0.so"};
    for (const char *name : names)
        dlopen((dir + "/" + name).c_str(), RTLD_NOW | RTLD_GLOBAL);
    void *pulse = dlopen((dir + "/libpulse.so").c_str(), RTLD_NOW | RTLD_GLOBAL);
    if (!pulse) {
        gError = std::string("could not load libpulse.so: ") + (dlerror() ? dlerror() : "?");
        __android_log_print(ANDROID_LOG_WARN, TAG, "%s", gError.c_str());
        return false;
    }
#define SYM(field, name) if (!sym(pulse, gApi.field, name)) { gError = std::string("libpulse.so has no ") + name; return false; }
    SYM(mainloop_new, "pa_threaded_mainloop_new")
    SYM(mainloop_start, "pa_threaded_mainloop_start")
    SYM(mainloop_stop, "pa_threaded_mainloop_stop")
    SYM(mainloop_free, "pa_threaded_mainloop_free")
    SYM(mainloop_lock, "pa_threaded_mainloop_lock")
    SYM(mainloop_unlock, "pa_threaded_mainloop_unlock")
    SYM(mainloop_wait, "pa_threaded_mainloop_wait")
    SYM(mainloop_signal, "pa_threaded_mainloop_signal")
    SYM(mainloop_get_api, "pa_threaded_mainloop_get_api")
    SYM(context_new, "pa_context_new")
    SYM(context_connect, "pa_context_connect")
    SYM(context_disconnect, "pa_context_disconnect")
    SYM(context_unref, "pa_context_unref")
    SYM(context_set_state_callback, "pa_context_set_state_callback")
    SYM(context_get_state, "pa_context_get_state")
    SYM(context_get_server_info, "pa_context_get_server_info")
    SYM(context_get_source_info_list, "pa_context_get_source_info_list")
    SYM(operation_get_state, "pa_operation_get_state")
    SYM(operation_unref, "pa_operation_unref")
    SYM(stream_new, "pa_stream_new")
    SYM(stream_connect_record, "pa_stream_connect_record")
    SYM(stream_disconnect, "pa_stream_disconnect")
    SYM(stream_unref, "pa_stream_unref")
    SYM(stream_get_state, "pa_stream_get_state")
    SYM(stream_set_read_callback, "pa_stream_set_read_callback")
    SYM(stream_set_state_callback, "pa_stream_set_state_callback")
    SYM(stream_peek, "pa_stream_peek")
    SYM(stream_drop, "pa_stream_drop")
#undef SYM
    sym(pulse, gApi.stream_get_sample_spec, "pa_stream_get_sample_spec"); // optional, for logging
    // PA 13 calls it pa_context_errno (pa_context_get_errno is the newer name): try both, it is only for error text
    if (!sym(pulse, gApi.context_get_errno, "pa_context_errno"))
        sym(pulse, gApi.context_get_errno, "pa_context_get_errno");
    sym(pulse, gApi.pa_strerror, "pa_strerror");                          // optional
    gLoaded = true;
    return true;
}

// One open recording, fed by the stream's read callback into a ring the reader thread drains.
// Never deleted (a few bytes per recording): a thread still inside a read when closed must not touch freed memory.
struct Tap {
    void *mainloop = nullptr;
    void *ctx = nullptr;
    void *stream = nullptr;
    std::mutex m;
    std::condition_variable cv;
    std::vector<uint8_t> ring = std::vector<uint8_t>(1 << 18);
    size_t head = 0, size = 0;
    bool closing = false, failed = false, openDone = false;
    bool loggedFirst = false;               // read callback only

    void push(const uint8_t *data, size_t n) {
        std::lock_guard<std::mutex> g(m);
        if (closing) return;
        size_t over = size + n - ring.size();
        if (over > 0) {
            over = (over + 3) & ~3u;
            head = (head + over) % ring.size();
            size -= over;
        }
        size_t tail = (head + size) % ring.size();
        size_t first = std::min(n, ring.size() - tail);
        memcpy(ring.data() + tail, data, first);
        memcpy(ring.data(), data + first, n - first);
        size += n;
        cv.notify_all();
    }
};

void wake(Tap *tap) {
    if (tap->mainloop) gApi.mainloop_signal(tap->mainloop, 0);
}

void stream_read_cb(void *stream, size_t /*nbytes*/, void *userdata) {
    Tap *tap = (Tap *) userdata;
    void *data = nullptr;
    size_t n = 0;
    while (gApi.stream_peek(stream, &data, &n) == 0 && data != nullptr && n > 0) {
        if (!tap->loggedFirst) {
            tap->loggedFirst = true;
            __android_log_print(ANDROID_LOG_INFO, TAG, "first monitor chunk: %zu bytes", n);
        }
        tap->push((const uint8_t *) data, n);
        if (gApi.stream_drop(stream) != 0) break;
    }
}

void state_cb(void * /*what*/, void *userdata) { wake((Tap *) userdata); }

struct Discover {
    std::string defaultSink;
    std::string firstMonitor;
    bool wantMonitor = false;
    std::string wanted;
    std::string guess;
    bool guessFound = false;
};

void server_info_cb(void * /*ctx*/, const void *info, void *userdata) {
    if (!info) return;
    Discover *d = (Discover *) userdata;
    const char *sink = *(const char *const *) ((const uint8_t *) info + 32);    // pa_server_info.default_sink_name
    if (sink) d->defaultSink = sink;
}

void source_info_cb(void * /*ctx*/, const void *info, int eol, void *userdata) {
    if (eol || !info) return;
    Discover *d = (Discover *) userdata;
    const char *name = *(const char *const *) ((const uint8_t *) info + 8);     // pa_source_info.name (after uint32 index)
    if (!name) return;
    size_t len = strlen(name);
    if (name == d->guess) d->guessFound = true;
    if (len > 8 && strcmp(name + len - 8, ".monitor") == 0) {
        if (d->firstMonitor.empty()) d->firstMonitor = name;
        if (name == d->wanted) d->wantMonitor = true;
    }
}

// waits (mainloop locked by the caller) until the operation leaves RUNNING (0) or the watchdog marks failure
void waitOperation(Tap *tap, void *op) {
    while (op && gApi.operation_get_state(op) == 0) {
        {
            std::lock_guard<std::mutex> g(tap->m);
            if (tap->failed) break;
        }
        gApi.mainloop_wait(tap->mainloop);
    }
    if (op) gApi.operation_unref(op);
}

void closeTap(Tap *tap) {
    {
        std::lock_guard<std::mutex> g(tap->m);
        tap->closing = true;
    }
    tap->cv.notify_all();
    if (tap->mainloop) {
        gApi.mainloop_lock(tap->mainloop);
        if (tap->stream) { gApi.stream_disconnect(tap->stream); gApi.stream_unref(tap->stream); tap->stream = nullptr; }
        if (tap->ctx) { gApi.context_disconnect(tap->ctx); gApi.context_unref(tap->ctx); tap->ctx = nullptr; }
        gApi.mainloop_unlock(tap->mainloop);
        gApi.mainloop_stop(tap->mainloop);
        gApi.mainloop_free(tap->mainloop);
        tap->mainloop = nullptr;
    }
}
}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_orion_emu_xenvironment_components_PulseAudioComponent_nativeOpenTap(JNIEnv *env, jclass, jstring jdir, jstring jserver, jstring jdevice) {
    std::string dir = toString(env, jdir), server = toString(env, jserver), device = toString(env, jdevice);
    if (!loadLibraries(dir)) return 0;

    // the client: no auto-start of a PulseAudio of its own, no shared memory (the server runs with --disable-shm).
    // No cookie file: larprion's server is auth-anonymous with auth-cookie disabled, and pasink connects fine without one.
    std::string conf = dir + "/rec_client.conf";
    if (FILE *f = fopen(conf.c_str(), "w")) {
        fprintf(f, "autospawn = no\nenable-shm = no\n");
        fclose(f);
    }
    setenv("PULSE_CLIENTCONFIG", conf.c_str(), 1);

    Tap *tap = new Tap();                   // leaked on close, deliberately (see Tap)
    tap->mainloop = gApi.mainloop_new();
    if (!tap->mainloop || gApi.mainloop_start(tap->mainloop) < 0) {
        setError("could not start a PulseAudio mainloop");
        closeTap(tap);
        return 0;
    }
    // the threaded mainloop's wait has no timeout: a watchdog wakes the waits below after 5 s
    std::thread([tap] {
        std::this_thread::sleep_for(std::chrono::seconds(5));
        {
            std::lock_guard<std::mutex> g(tap->m);
            if (!tap->openDone) tap->failed = true;
        }
        wake(tap);
        tap->cv.notify_all();
    }).detach();

    gApi.mainloop_lock(tap->mainloop);
    auto fail = [&](const std::string &why) {
        gApi.mainloop_unlock(tap->mainloop);
        setError(why);
        closeTap(tap);
        return (jlong) 0;
    };

    tap->ctx = gApi.context_new(gApi.mainloop_get_api(tap->mainloop), "Orion recorder");
    if (!tap->ctx) return fail("pa_context_new failed");
    gApi.context_set_state_callback(tap->ctx, state_cb, tap);
    if (gApi.context_connect(tap->ctx, server.c_str(), 0, nullptr) < 0)
        return fail("pa_context_connect failed");

    while (true) {
        int state = gApi.context_get_state(tap->ctx);
        if (state == 4 /* PA_CONTEXT_READY */) break;
        if (state == 5 /* FAILED */ || state == 6 /* TERMINATED */) {
            int e = gApi.context_get_errno ? gApi.context_get_errno(tap->ctx) : 0;
            return fail(std::string("connecting to PulseAudio failed: ") + (gApi.pa_strerror ? gApi.pa_strerror(e) : "error"));
        }
        bool timedOut;
        {
            std::lock_guard<std::mutex> g(tap->m);
            timedOut = tap->failed;
        }
        if (timedOut) return fail("connecting to PulseAudio timed out");
        gApi.mainloop_wait(tap->mainloop);
    }

    // which monitor to record: the default sink's, else the caller's guess if it exists, else the first monitor there is
    Discover discover;
    waitOperation(tap, gApi.context_get_server_info(tap->ctx, server_info_cb, &discover));
    if (!discover.defaultSink.empty()) discover.wanted = discover.defaultSink + ".monitor";
    discover.guess = device;
    waitOperation(tap, gApi.context_get_source_info_list(tap->ctx, source_info_cb, &discover));
    std::string chosen = discover.wantMonitor ? discover.wanted
            : discover.guessFound ? device
            : !discover.firstMonitor.empty() ? discover.firstMonitor
            : device;

    SampleSpec spec = {3 /* PA_SAMPLE_S16LE */, 48000, 2};
    BufferAttr attr;
    attr.maxlength = attr.tlength = attr.prebuf = attr.minreq = (uint32_t) -1;     // the server's choice
    attr.fragsize = 4096;                                                           // 1024 frames: about 21 ms a read
    tap->stream = gApi.stream_new(tap->ctx, "game sound", &spec, nullptr);
    if (!tap->stream) return fail("pa_stream_new failed");
    gApi.stream_set_state_callback(tap->stream, state_cb, tap);
    gApi.stream_set_read_callback(tap->stream, stream_read_cb, tap);
    if (gApi.stream_connect_record(tap->stream, chosen.c_str(), &attr, 0) < 0) {
        int e = gApi.context_get_errno ? gApi.context_get_errno(tap->ctx) : 0;
        return fail(std::string("pa_stream_connect_record(") + chosen + ") failed: " + (gApi.pa_strerror ? gApi.pa_strerror(e) : "error")
                + " (stream state " + std::to_string(gApi.stream_get_state(tap->stream)) + ", default sink '" + discover.defaultSink
                + "', first monitor '" + discover.firstMonitor + "')");
    }
    while (true) {
        int state = gApi.stream_get_state(tap->stream);
        if (state == 2 /* PA_STREAM_READY */) break;
        if (state == 3 /* FAILED */ || state == 4 /* TERMINATED */)
            return fail(std::string("recording the monitor ") + chosen + " failed");
        bool timedOut;
        {
            std::lock_guard<std::mutex> g(tap->m);
            timedOut = tap->failed;
        }
        if (timedOut) return fail(std::string("recording the monitor ") + chosen + " timed out");
        gApi.mainloop_wait(tap->mainloop);
    }

    {
        std::lock_guard<std::mutex> g(tap->m);
        tap->openDone = true;
    }
    gApi.mainloop_unlock(tap->mainloop);
    const SampleSpec *actual = gApi.stream_get_sample_spec ? gApi.stream_get_sample_spec(tap->stream) : nullptr;
    __android_log_print(ANDROID_LOG_INFO, TAG, "recording monitor %s (format %d rate %u channels %u)",
                        chosen.c_str(), actual ? actual->format : -1, actual ? actual->rate : 0, actual ? (unsigned) actual->channels : 0);
    return (jlong) (intptr_t) tap;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_orion_emu_xenvironment_components_PulseAudioComponent_nativeReadTap(JNIEnv *env, jclass, jlong handle, jbyteArray buffer, jint length) {
    Tap *tap = (Tap *) (intptr_t) handle;
    if (!tap || length <= 0) return -1;
    uint8_t chunk[8192];
    if (length > (jint) sizeof(chunk)) length = (jint) sizeof(chunk);

    std::unique_lock<std::mutex> lk(tap->m);
    while (tap->size == 0 && !tap->closing && !tap->failed)
        tap->cv.wait_for(lk, std::chrono::milliseconds(200));
    if (tap->size == 0) return -1;
    size_t n = std::min((size_t) length, tap->size) & ~3u;
    if (n == 0) return -1;
    size_t first = std::min(n, tap->ring.size() - tap->head);
    memcpy(chunk, tap->ring.data() + tap->head, first);
    memcpy(chunk + first, tap->ring.data(), n - first);
    tap->head = (tap->head + n) % tap->ring.size();
    tap->size -= n;
    lk.unlock();
    env->SetByteArrayRegion(buffer, 0, (jsize) n, (const jbyte *) chunk);
    return (jint) n;
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_xenvironment_components_PulseAudioComponent_nativeCloseTap(JNIEnv *, jclass, jlong handle) {
    Tap *tap = (Tap *) (intptr_t) handle;
    if (!tap) return;
    closeTap(tap);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_orion_emu_xenvironment_components_PulseAudioComponent_nativeLastError(JNIEnv *env, jclass) {
    std::lock_guard<std::mutex> g(gLock);
    return env->NewStringUTF(gError.c_str());
}

// ---- DirectAudio / AAudio LD_PRELOAD tap server (AF_UNIX stream socket) ----

namespace {
struct SocketTap {
    std::mutex m;
    int serverFd = -1;
    int clientFd = -1;
    std::string path;
    std::atomic_bool closed{false};
    bool inRead = false;
    bool freeOnExit = false;
};

std::mutex gSockErrLock;
std::string gSockError;

void setSockError(const std::string &err) {
    std::lock_guard<std::mutex> g(gSockErrLock);
    gSockError = err;
    __android_log_print(ANDROID_LOG_WARN, "DirectAudioTap", "%s", err.c_str());
}
}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_orion_emu_widget_DirectAudioTap_nativeOpenSocketTap(JNIEnv *env, jclass, jstring jpath) {
    std::string path = toString(env, jpath);
    if (path.empty() || path.size() >= sizeof(sockaddr_un::sun_path)) {
        setSockError("invalid audio tap socket path");
        return 0;
    }
    unlink(path.c_str());
    int fd = socket(AF_UNIX, SOCK_STREAM, 0);
    if (fd < 0) {
        setSockError(std::string("socket() failed: ") + strerror(errno));
        return 0;
    }
    struct sockaddr_un addr{};
    addr.sun_family = AF_UNIX;
    memcpy(addr.sun_path, path.c_str(), path.size() + 1);
    if (bind(fd, reinterpret_cast<struct sockaddr *>(&addr), sizeof(addr)) < 0) {
        setSockError(std::string("bind(") + path + ") failed: " + strerror(errno));
        close(fd);
        return 0;
    }
    if (listen(fd, 2) < 0) {
        setSockError(std::string("listen() failed: ") + strerror(errno));
        close(fd);
        unlink(path.c_str());
        return 0;
    }
    auto *tap = new SocketTap();
    tap->serverFd = fd;
    tap->path = path;
    return reinterpret_cast<jlong>(tap);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_orion_emu_widget_DirectAudioTap_nativeReadSocketTap(JNIEnv *env, jclass, jlong handle, jbyteArray buffer, jint length) {
    auto *tap = reinterpret_cast<SocketTap *>(handle);
    if (!tap || length <= 0) return -1;
    uint8_t chunk[8192];
    if (length > (jint) sizeof(chunk)) length = (jint) sizeof(chunk);

    {
        std::lock_guard<std::mutex> g(tap->m);
        if (tap->closed.load() || tap->serverFd < 0) return -1;
        tap->inRead = true;
    }

    int out = -1;
    while (!tap->closed.load()) {
        int client = -1;
        int server = -1;
        {
            std::lock_guard<std::mutex> g(tap->m);
            client = tap->clientFd;
            server = tap->serverFd;
        }
        if (server < 0) break;

        if (client < 0) {
            struct pollfd pfd{server, POLLIN, 0};
            int pr = poll(&pfd, 1, 200);
            if (pr < 0) {
                if (errno == EINTR) continue;
                break;
            }
            if (pr == 0) continue;
            int accepted = accept(server, nullptr, nullptr);
            if (accepted < 0) {
                if (errno == EINTR || errno == EAGAIN) continue;
                break;
            }
            std::lock_guard<std::mutex> g(tap->m);
            if (tap->closed.load()) {
                close(accepted);
                break;
            }
            tap->clientFd = accepted;
            client = accepted;
        }

        struct pollfd pfd{client, POLLIN, 0};
        int pr = poll(&pfd, 1, 200);
        if (pr < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (pr == 0) continue;

        ssize_t n = recv(client, chunk, (size_t) length, 0);
        if (n > 0) {
            out = (jint) n;
            break;
        }
        if (n < 0 && errno == EINTR) continue;
        // Client disconnected (e.g. game restarted stream); close and wait for reconnect
        std::lock_guard<std::mutex> g(tap->m);
        if (tap->clientFd == client) {
            close(tap->clientFd);
            tap->clientFd = -1;
        }
    }

    if (out > 0) {
        env->SetByteArrayRegion(buffer, 0, out, reinterpret_cast<const jbyte *>(chunk));
    }

    bool doFree = false;
    {
        std::lock_guard<std::mutex> g(tap->m);
        tap->inRead = false;
        if (tap->freeOnExit) doFree = true;
    }
    if (doFree) delete tap;
    return out;
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_DirectAudioTap_nativeCloseSocketTap(JNIEnv *, jclass, jlong handle) {
    auto *tap = reinterpret_cast<SocketTap *>(handle);
    if (!tap) return;
    bool doFree = false;
    {
        std::lock_guard<std::mutex> g(tap->m);
        tap->closed = true;
        if (tap->clientFd >= 0) {
            shutdown(tap->clientFd, SHUT_RDWR);
            close(tap->clientFd);
            tap->clientFd = -1;
        }
        if (tap->serverFd >= 0) {
            shutdown(tap->serverFd, SHUT_RDWR);
            close(tap->serverFd);
            tap->serverFd = -1;
        }
        if (!tap->path.empty()) unlink(tap->path.c_str());
        if (!tap->inRead) doFree = true;
        else tap->freeOnExit = true;
    }
    if (doFree) delete tap;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_orion_emu_widget_DirectAudioTap_nativeLastError(JNIEnv *env, jclass) {
    std::lock_guard<std::mutex> g(gSockErrLock);
    return env->NewStringUTF(gSockError.c_str());
}
