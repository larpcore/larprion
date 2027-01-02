#include "direct_presenter.hpp"

#include "window.hpp"
#include "../cpu_map.h"

#include <android/log.h>
#include <dlfcn.h>
#include <poll.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <memory>
#include <vector>

// HAL_PIXEL_FORMAT_BGRA_8888: the AHardwareBuffer format DisplayX's Vulkan layer creates for VK_FORMAT_B8G8R8A8.
// Older NDK headers do not name it.
#ifndef AHARDWAREBUFFER_FORMAT_B8G8R8A8_UNORM
#define AHARDWAREBUFFER_FORMAT_B8G8R8A8_UNORM 5
#endif

// The ASurfaceControl functions are API 29 (setBufferTransform is 31); the app still runs on 28, so they are looked up
// at run time. Everything is plain void* here so the surface_control.h types never reach API 28 builds.
namespace {
struct ScanoutRect {
    int32_t left, top, right, bottom;
};
struct ScanoutApi {
    void *(*createFromWindow)(ANativeWindow *, const char *) = nullptr;
    void (*release)(void *) = nullptr;
    void *(*transactionCreate)() = nullptr;
    void (*transactionDelete)(void *) = nullptr;
    void (*transactionApply)(void *) = nullptr;
    void (*setBuffer)(void *, void *, AHardwareBuffer *, int) = nullptr;
    void (*setGeometry)(void *, void *, const ScanoutRect &, const ScanoutRect &, int32_t) = nullptr;
    void (*setVisibility)(void *, void *, int8_t) = nullptr;
    void (*setTransparency)(void *, void *, int8_t) = nullptr;
    void (*setZOrder)(void *, void *, int32_t) = nullptr;
    void (*setBufferTransform)(void *, void *, int32_t) = nullptr;
    void (*setOnComplete)(void *, void *, void (*)(void *, void *)) = nullptr;
    void (*getSurfaceControls)(void *, void ***, size_t *) = nullptr;
    void (*releaseSurfaceControls)(void **) = nullptr;
    int (*getPreviousReleaseFenceFd)(void *, void *) = nullptr;
    bool ok = false;
    ScanoutApi() {
        void *lib = dlopen("libandroid.so", RTLD_LAZY | RTLD_GLOBAL);
        auto get = [lib](const char *name) -> void * {
            void *symbol = dlsym(RTLD_DEFAULT, name);
            if (symbol == nullptr && lib != nullptr)
                symbol = dlsym(lib, name);
            return symbol;
        };
        createFromWindow = reinterpret_cast<void *(*)(ANativeWindow *, const char *)>(get("ASurfaceControl_createFromWindow"));
        release = reinterpret_cast<void (*)(void *)>(get("ASurfaceControl_release"));
        transactionCreate = reinterpret_cast<void *(*)()>(get("ASurfaceTransaction_create"));
        transactionDelete = reinterpret_cast<void (*)(void *)>(get("ASurfaceTransaction_delete"));
        transactionApply = reinterpret_cast<void (*)(void *)>(get("ASurfaceTransaction_apply"));
        setBuffer = reinterpret_cast<void (*)(void *, void *, AHardwareBuffer *, int)>(get("ASurfaceTransaction_setBuffer"));
        setGeometry = reinterpret_cast<void (*)(void *, void *, const ScanoutRect &, const ScanoutRect &, int32_t)>(get("ASurfaceTransaction_setGeometry"));
        setVisibility = reinterpret_cast<void (*)(void *, void *, int8_t)>(get("ASurfaceTransaction_setVisibility"));
        setTransparency = reinterpret_cast<void (*)(void *, void *, int8_t)>(get("ASurfaceTransaction_setBufferTransparency"));
        setZOrder = reinterpret_cast<void (*)(void *, void *, int32_t)>(get("ASurfaceTransaction_setZOrder"));
        setBufferTransform = reinterpret_cast<void (*)(void *, void *, int32_t)>(get("ASurfaceTransaction_setBufferTransform"));
        setOnComplete = reinterpret_cast<void (*)(void *, void *, void (*)(void *, void *))>(get("ASurfaceTransaction_setOnComplete"));
        getSurfaceControls = reinterpret_cast<void (*)(void *, void ***, size_t *)>(get("ASurfaceTransactionStats_getASurfaceControls"));
        releaseSurfaceControls = reinterpret_cast<void (*)(void **)>(get("ASurfaceTransactionStats_releaseASurfaceControls"));
        getPreviousReleaseFenceFd = reinterpret_cast<int (*)(void *, void *)>(get("ASurfaceTransactionStats_getPreviousReleaseFenceFd"));
        ok = createFromWindow && release && transactionCreate && transactionDelete && transactionApply
                && setBuffer && setGeometry && setVisibility && setZOrder && setOnComplete;
        if (!ok)
            __android_log_print(ANDROID_LOG_ERROR, "DisplayX", "scanout unavailable: surface control symbols missing");
    }
};
ScanoutApi &scanoutApi() {
    static ScanoutApi api;
    return api;
}
constexpr int32_t SCANOUT_Z_ORDER = 0x7FFFFFFF;
constexpr int8_t SURFACE_VISIBLE = 1;                 // ASURFACE_TRANSACTION_VISIBILITY_SHOW
constexpr int8_t SURFACE_HIDDEN = 0;                  // ASURFACE_TRANSACTION_VISIBILITY_HIDE
constexpr int8_t SURFACE_TRANSLUCENT = 1;             // ASURFACE_TRANSACTION_TRANSPARENCY_TRANSLUCENT
constexpr int8_t SURFACE_OPAQUE = 2;                  // ASURFACE_TRANSACTION_TRANSPARENCY_OPAQUE
constexpr int32_t TRANSFORM_ROT_90 = 4;               // NATIVE_WINDOW_TRANSFORM_ROT_90

struct ViewInfo {
    int vx, vy, vw, vh;
};

// The completion context is intentionally independent of DirectPresenter: the callback can arrive on any thread,
// after a resize or even after the presenter has forgotten the window.
struct ScanoutCompletion {
    AHardwareBuffer *releaseBuffer = nullptr;
    void (*callback)(void *) = nullptr;
    void *context = nullptr;
};

void onScanoutComplete(void *context, void *stats) {
    std::unique_ptr<ScanoutCompletion> completion(static_cast<ScanoutCompletion *>(context));
    ScanoutApi &api = scanoutApi();
    if (stats != nullptr && api.getSurfaceControls && api.releaseSurfaceControls && api.getPreviousReleaseFenceFd) {
        void **controls = nullptr;
        size_t count = 0;
        api.getSurfaceControls(stats, &controls, &count);
        for (size_t i = 0; controls != nullptr && i < count; i++) {
            int fd = api.getPreviousReleaseFenceFd(stats, controls[i]);
            if (fd >= 0) {
                // The previous buffer may be reused after this callback; make sure its optional release fence has
                // signaled before telling the guest the image is free again.
                struct pollfd pfd{fd, POLLIN, 0};
                for (int waited = 0; waited < 100; waited += 5) {
                    if (poll(&pfd, 1, 5) > 0)
                        break;
                }
                close(fd);
            }
        }
        if (controls != nullptr)
            api.releaseSurfaceControls(controls);
    }
    if (completion->releaseBuffer)
        AHardwareBuffer_release(completion->releaseBuffer);
    if (completion->callback)
        completion->callback(completion->context);
}

bool computeViewLocked(WindowManager *wm, int areaX, int areaY, int areaW, int areaH, ViewInfo &view) {
    Window *root = wm ? wm->getRootWindow() : nullptr;
    if (!root || root->destroyed || root->width <= 0 || root->height <= 0)
        return false;
    const int vw = areaW > 0 && areaW < root->width ? areaW : root->width;
    const int vh = areaH > 0 && areaH < root->height ? areaH : root->height;
    const int vx = root->width - vw > 0 ? std::clamp(areaX, 0, root->width - vw) : 0;
    const int vy = root->height - vh > 0 ? std::clamp(areaY, 0, root->height - vh) : 0;
    if (vw <= 0 || vh <= 0)
        return false;
    view = {vx, vy, vw, vh};
    return true;
}

bool intersectsView(Window *w, const ViewInfo &v) {
    const int wx = w->getRootX(), wy = w->getRootY();
    return wx < v.vx + v.vw && wy < v.vy + v.vh && wx + w->width > v.vx && wy + w->height > v.vy;
}

bool windowDraws(Window *w) {
    return w && !w->destroyed && w->mapped && w->inputOutput && w->enabled
            && w->width > 1 && w->height > 1 && !w->isHidden()
            && (w->hasContent || w->externalContent.load(std::memory_order_acquire) != nullptr);
}

bool contentWindowEligible(Window *root, Window *found, const ViewInfo &view) {
    if (!found || found == root || found->destroyed || !found->mapped || !found->inputOutput || !found->enabled)
        return false;
    if (found->width <= 1 || found->height <= 1 || found->isHidden())
        return false;
    if (!found->hasContent || !found->drawable || !found->drawable->ahb)
        return false;
    if (found->externalContent.load(std::memory_order_acquire) != nullptr)
        return false;
    const int wx = found->getRootX(), wy = found->getRootY();
    // First version: the window has to be an opaque X11 window covering the whole visible view. Smaller windows or
    // transparent/multi-window scenes stay on the renderer.
    if (wx > view.vx || wy > view.vy || wx + found->width < view.vx + view.vw
            || wy + found->height < view.vy + view.vh)
        return false;
    Window *last = nullptr;
    bool sawFound = false;
    auto walk = [&](auto &&self, Window *w) -> void {
        if (!w || w->destroyed || !w->mapped || !w->inputOutput)
            return;
        if (w != root && windowDraws(w) && intersectsView(w, view)) {
            last = w;
            if (w == found)
                sawFound = true;
        }
        if (w == found)
            sawFound = true;
        for (Window *child : w->children)
            self(self, child);
    };
    walk(walk, root);
    return sawFound && last == found;
}

bool displayxWindowEligible(Window *root, Window *found, const ViewInfo &view) {
    if (!found || found == root || found->destroyed || !found->mapped || !found->inputOutput || !found->enabled)
        return false;
    if (found->width <= 0 || found->height <= 0 || found->isHidden())
        return false;
    if (!intersectsView(found, view))
        return false;
    bool sawFound = false, occluded = false;
    auto walk = [&](auto &&self, Window *w) -> void {
        if (!w || w->destroyed || !w->mapped || !w->inputOutput)
            return;
        if (w == found) {
            sawFound = true;
        } else if (sawFound && w != root && windowDraws(w) && intersectsView(w, view)) {
            occluded = true;
        }
        for (Window *child : w->children)
            self(self, child);
    };
    walk(walk, root);
    return sawFound && !occluded;
}

bool computeGeometry(Window *found, int bw, int bh, const ViewInfo &view, int sw, int sh, bool fullscreen,
                     ScanoutRect &source, ScanoutRect &destination, int32_t &transform) {
    if (!found || bw <= 0 || bh <= 0)
        return false;
    const int wx = found->getRootX(), wy = found->getRootY();
    const int ww = found->width, wh = found->height;
    if (ww <= 0 || wh <= 0)
        return false;
    const int ix0 = std::max(wx, view.vx), iy0 = std::max(wy, view.vy);
    const int ix1 = std::min(wx + ww, view.vx + view.vw), iy1 = std::min(wy + wh, view.vy + view.vh);
    if (ix1 <= ix0 || iy1 <= iy0)
        return false;
    int turn = 0;
    if (bw == wh && bh == ww && bw != bh && !(bw == ww && bh == wh))
        turn = 1;
    const bool fit = !fullscreen;
    const double scale = fit ? std::min(static_cast<double>(sw) / view.vw, static_cast<double>(sh) / view.vh) : 0.0;
    const double ox = fit ? (sw - view.vw * scale) * 0.5 : 0.0;
    const double oy = fit ? (sh - view.vh * scale) * 0.5 : 0.0;
    auto mapX = [&](int x) -> double {
        return fit ? ox + (x - view.vx) * scale : static_cast<double>(x - view.vx) * sw / view.vw;
    };
    auto mapY = [&](int y) -> double {
        return fit ? oy + (y - view.vy) * scale : static_cast<double>(y - view.vy) * sh / view.vh;
    };
    int dx = static_cast<int>(std::lround(mapX(ix0)));
    int dy = static_cast<int>(std::lround(mapY(iy0)));
    int dx2 = static_cast<int>(std::lround(mapX(ix1)));
    int dy2 = static_cast<int>(std::lround(mapY(iy1)));
    dx = std::clamp(dx, 0, sw);
    dy = std::clamp(dy, 0, sh);
    dx2 = std::clamp(dx2, 0, sw);
    dy2 = std::clamp(dy2, 0, sh);
    if (dx2 <= dx || dy2 <= dy)
        return false;
    transform = turn == 1 ? TRANSFORM_ROT_90 : 0;
    if (turn == 0) {
        auto mapBufX = [&](int x) -> int32_t {
            return static_cast<int32_t>(std::lround(static_cast<double>(x - wx) * bw / ww));
        };
        auto mapBufY = [&](int y) -> int32_t {
            return static_cast<int32_t>(std::lround(static_cast<double>(y - wy) * bh / wh));
        };
        source = {
            std::clamp(mapBufX(ix0), 0, bw),
            std::clamp(mapBufY(iy0), 0, bh),
            std::clamp(mapBufX(ix1), 0, bw),
            std::clamp(mapBufY(iy1), 0, bh),
        };
        if (source.right <= source.left || source.bottom <= source.top)
            return false;
    } else if (ix0 != wx || iy0 != wy || ix1 != wx + ww || iy1 != wy + wh) {
        // A rotated buffer needs the whole window visible for a simple, correct source rectangle.
        return false;
    } else {
        source = {0, 0, bw, bh};
    }
    destination = {dx, dy, dx2, dy2};
    return true;
}
}

DirectPresenter::~DirectPresenter() {
    std::lock_guard<std::mutex> guard(scanoutLock);
    releaseControlsLocked();
    releaseBuffersLocked();
    releaseCursorControlLocked();
    if (cursor.buffer != nullptr) {
        AHardwareBuffer_release(cursor.buffer);
        cursor.buffer = nullptr;
    }
    if (cursorFenceFd >= 0) {
        close(cursorFenceFd);
        cursorFenceFd = -1;
    }
}

void DirectPresenter::setWindowManager(WindowManager *manager) {
    std::lock_guard<std::mutex> guard(scanoutLock);
    windowManager = manager;
}

void DirectPresenter::setPure(bool enabled) {
    std::lock_guard<std::mutex> guard(scanoutLock);
    pure.store(enabled);
    if (!enabled) {
        releaseControlsLocked();
        releaseBuffersLocked();
        displayXActive.store(false);
    }
}

void DirectPresenter::setSurface(ANativeWindow *newWindow, int width, int height) {
    std::lock_guard<std::mutex> guard(scanoutLock);
    if (window != newWindow)
        releaseControlsLocked();
    window = newWindow;
    surfaceWidth.store(width);
    surfaceHeight.store(height);
    if (pure.load())
        reapplyLocked();
}

void DirectPresenter::changeSurface(int width, int height) {
    std::lock_guard<std::mutex> guard(scanoutLock);
    surfaceWidth.store(width);
    surfaceHeight.store(height);
    if (pure.load())
        reapplyLocked();
}

void DirectPresenter::destroySurface() {
    std::lock_guard<std::mutex> guard(scanoutLock);
    releaseControlsLocked();
    window = nullptr;
    surfaceWidth.store(0);
    surfaceHeight.store(0);
}

void DirectPresenter::release() {
    std::lock_guard<std::mutex> guard(scanoutLock);
    releaseControlsLocked();
    releaseBuffersLocked();
}

void DirectPresenter::releaseControlsLocked() {
    releaseCursorControlLocked();
    ScanoutApi &api = scanoutApi();
    for (auto &entry : surfaces) {
        if (entry.second.control != nullptr) {
            if (api.release)
                api.release(entry.second.control);
            entry.second.control = nullptr;
        }
        entry.second.shown = false;
    }
    contentDirectShowing.store(false);
}

void DirectPresenter::releaseCursorControlLocked() {
    if (cursorControl != nullptr) {
        ScanoutApi &api = scanoutApi();
        if (api.release)
            api.release(cursorControl);
        cursorControl = nullptr;
    }
    cursorShown = false;
}

void DirectPresenter::releaseBuffersLocked() {
    for (auto &entry : surfaces) {
        if (entry.second.lastBuffer != nullptr) {
            AHardwareBuffer_release(entry.second.lastBuffer);
            entry.second.lastBuffer = nullptr;
        }
    }
    surfaces.clear();
    contentDirectShowing.store(false);
}

void DirectPresenter::forgetWindow(uint32_t windowId) {
    std::lock_guard<std::mutex> guard(scanoutLock);
    auto it = surfaces.find(windowId);
    if (it == surfaces.end())
        return;
    if (it->second.control != nullptr) {
        ScanoutApi &api = scanoutApi();
        if (api.release)
            api.release(it->second.control);
    }
    if (it->second.lastBuffer != nullptr)
        AHardwareBuffer_release(it->second.lastBuffer);
    bool wasContent = it->second.content && it->second.shown;
    surfaces.erase(it);
    if (wasContent) {
        bool any = false;
        for (auto &entry : surfaces)
            if (entry.second.content && entry.second.shown) any = true;
        contentDirectShowing.store(any);
    }
}

void DirectPresenter::clearDisplayX() {
    std::lock_guard<std::mutex> guard(scanoutLock);
    displayXActive.store(false);
    applyCursorLocked();
}

bool DirectPresenter::isDisplayXWindow(uint32_t windowId) {
    std::lock_guard<std::mutex> guard(scanoutLock);
    if (!pure.load() || !displayXActive.load())
        return false;
    auto it = surfaces.find(windowId);
    return it != surfaces.end() && it->second.shown && !it->second.content;
}

void DirectPresenter::setVisible(bool shown) {
    std::lock_guard<std::mutex> guard(scanoutLock);
    visible = shown;
    ScanoutApi &api = scanoutApi();
    if (!api.ok)
        return;
    void *txn = api.transactionCreate();
    if (txn == nullptr)
        return;
    bool any = false;
    for (auto &entry : surfaces) {
        if (entry.second.control == nullptr)
            continue;
        api.setVisibility(txn, entry.second.control, (shown && entry.second.shown) ? SURFACE_VISIBLE : SURFACE_HIDDEN);
        any = true;
    }
    if (any) {
        api.transactionApply(txn);
        api.transactionDelete(txn);
    } else {
        api.transactionDelete(txn);
    }
    if (shown && pure.load() && !any)
        reapplyLocked();
    applyCursorLocked();
}

void DirectPresenter::toggleFullscreen() {
    std::lock_guard<std::mutex> guard(scanoutLock);
    fullscreen.store(!fullscreen.load());
    if (pure.load())
        reapplyLocked();
}

void DirectPresenter::setFullscreen(bool enabled) {
    std::lock_guard<std::mutex> guard(scanoutLock);
    fullscreen.store(enabled);
    if (pure.load())
        reapplyLocked();
}

void DirectPresenter::setScreenArea(int x, int y, int width, int height) {
    std::lock_guard<std::mutex> guard(scanoutLock);
    areaX.store(x);
    areaY.store(y);
    areaWidth.store(width);
    areaHeight.store(height);
    if (pure.load())
        reapplyLocked();
}

int DirectPresenter::skip(int bit, const char *why) {
    const int mask = 1 << bit;
    if ((warned.fetch_or(mask) & mask) == 0)
        __android_log_print(ANDROID_LOG_WARN, "DisplayX", "scanout skipped: %s", why);
    return RETRY;
}

int DirectPresenter::present(uint32_t windowId, AHardwareBuffer *ahb, int fenceFd,
                             void (*onComplete)(void *), void *completionContext) {
    if (!pure.load())
        return RETRY;
    if (!ahb)
        return skip(0, "no buffer");
    ScanoutApi &api = scanoutApi();
    if (!api.ok)
        return UNSUPPORTED;     // no API 29 surface controls: the caller falls back to the renderer
    AHardwareBuffer_Desc desc{};
    AHardwareBuffer_describe(ahb, &desc);
    if ((desc.usage & AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE) == 0 || desc.width == 0 || desc.height == 0)
        return UNSUPPORTED;
    switch (desc.format) {
        case AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM:
        case AHARDWAREBUFFER_FORMAT_R8G8B8X8_UNORM:
        case AHARDWAREBUFFER_FORMAT_B8G8R8A8_UNORM:
        case AHARDWAREBUFFER_FORMAT_R8G8B8_UNORM:
        case AHARDWAREBUFFER_FORMAT_R5G6B5_UNORM:
        case AHARDWAREBUFFER_FORMAT_R10G10B10A2_UNORM:
        case AHARDWAREBUFFER_FORMAT_R16G16B16A16_FLOAT:
            break;
        default: {
            static std::atomic<int> warnedFormat{-1};
            if (warnedFormat.exchange(static_cast<int>(desc.format)) != static_cast<int>(desc.format))
                __android_log_print(ANDROID_LOG_WARN, "DisplayX", "scanout skipped: unsupported buffer format 0x%x", desc.format);
            return UNSUPPORTED;
        }
    }
    std::lock_guard<std::mutex> guard(scanoutLock);
    if (!pure.load())
        return RETRY;
    return applyLocked(windowId, ahb, fenceFd, true, false, onComplete, completionContext);
}

bool DirectPresenter::contentCanScanOut(uint32_t windowId) {
    if (!pure.load() || scanoutApi().ok == false)
        return false;
    std::lock_guard<std::mutex> guard(scanoutLock);
    if (!pure.load() || window == nullptr || windowManager == nullptr)
        return false;
    if (surfaceWidth.load() <= 0 || surfaceHeight.load() <= 0)
        return false;
    auto existing = surfaces.find(windowId);
    if (displayXActive.load() && existing != surfaces.end() && existing->second.shown && !existing->second.content)
        return false;
    auto wlock = windowManager->windowLock.lock();
    Window *root = windowManager->getRootWindow();
    ViewInfo view{};
    if (!root || root->destroyed || !computeViewLocked(windowManager, areaX.load(), areaY.load(),
                                                     areaWidth.load(), areaHeight.load(), view))
        return false;
    auto found = windowManager->getWindow(static_cast<int>(windowId));
    return contentWindowEligible(root, found.get(), view);
}

int DirectPresenter::presentContent(uint32_t windowId, AHardwareBuffer *ahb, int fenceFd) {
    if (!pure.load())
        return RETRY;
    if (!ahb)
        return skip(0, "no buffer");
    ScanoutApi &api = scanoutApi();
    if (!api.ok)
        return UNSUPPORTED;
    AHardwareBuffer_Desc desc{};
    AHardwareBuffer_describe(ahb, &desc);
    if ((desc.usage & AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE) == 0 || desc.width == 0 || desc.height == 0)
        return UNSUPPORTED;
    switch (desc.format) {
        case AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM:
        case AHARDWAREBUFFER_FORMAT_R8G8B8X8_UNORM:
        case AHARDWAREBUFFER_FORMAT_B8G8R8A8_UNORM:
        case AHARDWAREBUFFER_FORMAT_R8G8B8_UNORM:
        case AHARDWAREBUFFER_FORMAT_R5G6B5_UNORM:
        case AHARDWAREBUFFER_FORMAT_R10G10B10A2_UNORM:
        case AHARDWAREBUFFER_FORMAT_R16G16B16A16_FLOAT:
            break;
        default:
            return UNSUPPORTED;
    }
    std::lock_guard<std::mutex> guard(scanoutLock);
    if (!pure.load())
        return RETRY;
    // The game's own X11 drawable can still receive a stale redraw after its DisplayX swapchain took over the window.
    // Do not let that old 2D picture cover the live direct frame until the swapchain is gone.
    auto existing = surfaces.find(windowId);
    if (displayXActive.load() && existing != surfaces.end() && existing->second.shown && !existing->second.content)
        return BLOCKED;
    int result = applyLocked(windowId, ahb, fenceFd, true, true, nullptr, nullptr);
    if (result == SHOWN) {
        // Only one X11 window scans out directly in this version; any other shown content is stale now.
        for (auto &entry : surfaces) {
            if (entry.first != windowId && entry.second.content)
                entry.second.shown = false;
        }
    } else {
        auto it = surfaces.find(windowId);
        if (it != surfaces.end() && it->second.content)
            it->second.shown = false;
        bool any = false;
        for (auto &entry : surfaces)
            if (entry.second.content && entry.second.shown) any = true;
        contentDirectShowing.store(any);
    }
    return result;
}

void DirectPresenter::syncWindows() {
    std::lock_guard<std::mutex> guard(scanoutLock);
    syncWindowsLocked();
}

void DirectPresenter::syncWindowsLocked() {
    if (!pure.load() || window == nullptr || windowManager == nullptr)
        return;
    ScanoutApi &api = scanoutApi();
    if (!api.ok)
        return;
    const int sw = surfaceWidth.load(), sh = surfaceHeight.load();
    if (sw <= 0 || sh <= 0)
        return;
    ViewInfo view{};
    {
        auto wlock = windowManager->windowLock.lock();
        if (!computeViewLocked(windowManager, areaX.load(), areaY.load(), areaWidth.load(), areaHeight.load(), view))
            return;
        Window *root = windowManager->getRootWindow();
        struct EntryLayout {
            ScanoutRect source{}, destination{};
            int32_t transform = 0;
            int32_t z = SCANOUT_Z_ORDER;
            bool valid = false;
            bool show = false;
        };
        std::unordered_map<uint32_t, EntryLayout> layouts;
        int stack = 0;
        bool anyContentLost = false;
        auto walk = [&](auto &&self, Window *w) -> void {
            if (!w || w->destroyed || !w->mapped || !w->inputOutput)
                return;
            if (w != root) {
                const int z = ++stack;
                if (w->enabled && w->width > 1 && w->height > 1) {
                    auto &entry = surfaces[static_cast<uint32_t>(w->id)];
                    if (entry.control == nullptr)
                        entry.control = api.createFromWindow(window, "displayx-window");
                    EntryLayout layout{};
                    layout.z = z;
                    if (entry.control != nullptr) {
                        int bw = w->width, bh = w->height;
                        if (entry.lastBuffer != nullptr) {
                            AHardwareBuffer_Desc desc{};
                            AHardwareBuffer_describe(entry.lastBuffer, &desc);
                            bw = static_cast<int>(desc.width);
                            bh = static_cast<int>(desc.height);
                        }
                        bool eligible = true;
                        if (entry.shown) {
                            eligible = entry.content ? contentWindowEligible(root, w, view)
                                                     : displayxWindowEligible(root, w, view);
                            if (!eligible && entry.content) {
                                entry.shown = false;
                                anyContentLost = true;
                            }
                        }
                        layout.valid = computeGeometry(w, bw, bh, view, sw, sh, fullscreen.load(),
                                                        layout.source, layout.destination, layout.transform);
                        layout.show = visible && entry.shown && eligible && layout.valid && !w->isHidden();
                    }
                    layouts[static_cast<uint32_t>(w->id)] = layout;
                }
            }
            for (Window *child : w->children)
                self(self, child);
        };
        walk(walk, root);
        void *txn = api.transactionCreate();
        if (txn == nullptr)
            return;
        bool any = false;
        for (auto &kv : surfaces) {
            auto &entry = kv.second;
            if (entry.control == nullptr)
                continue;
            auto layoutIt = layouts.find(kv.first);
            bool show = layoutIt != layouts.end() && layoutIt->second.show;
            if (show) {
                api.setGeometry(txn, entry.control, layoutIt->second.source, layoutIt->second.destination,
                                layoutIt->second.transform);
                api.setZOrder(txn, entry.control, layoutIt->second.z);
                api.setVisibility(txn, entry.control, SURFACE_VISIBLE);
                if (api.setTransparency)
                    api.setTransparency(txn, entry.control, SURFACE_OPAQUE);
            } else {
                api.setVisibility(txn, entry.control, SURFACE_HIDDEN);
            }
            any = true;
        }
        if (any) {
            api.transactionApply(txn);
            api.transactionDelete(txn);
        } else {
            api.transactionDelete(txn);
        }
        if (anyContentLost) {
            bool anyContent = false;
            for (auto &entry : surfaces)
                if (entry.second.content && entry.second.shown) anyContent = true;
            contentDirectShowing.store(anyContent);
        }
    }
    applyCursorLocked();
}

void DirectPresenter::reapplyLocked() {
    if (!pure.load() || !visible || window == nullptr || windowManager == nullptr)
        return;
    if (surfaceWidth.load() <= 0 || surfaceHeight.load() <= 0 || !scanoutApi().ok)
        return;
    std::vector<std::pair<uint32_t, bool>> entries;
    for (auto &kv : surfaces) {
        if (kv.second.lastBuffer != nullptr)
            entries.emplace_back(kv.first, kv.second.content);
    }
    for (auto &item : entries) {
        auto it = surfaces.find(item.first);
        if (it == surfaces.end() || it->second.lastBuffer == nullptr)
            continue;
        applyLocked(item.first, it->second.lastBuffer, -1, false, item.second, nullptr, nullptr);
    }
    syncWindowsLocked();
}

int DirectPresenter::applyLocked(uint32_t windowId, AHardwareBuffer *ahb, int fenceFd, bool remember, bool content,
                                 void (*onComplete)(void *), void *completionContext) {
    ScanoutApi &api = scanoutApi();
    ANativeWindow *target = window;
    if (target == nullptr || windowManager == nullptr)
        return skip(2, "window not ready yet");
    const int sw = surfaceWidth.load(), sh = surfaceHeight.load();
    if (sw <= 0 || sh <= 0)
        return skip(3, "surface size not set yet");
    AHardwareBuffer_Desc desc{};
    AHardwareBuffer_describe(ahb, &desc);
    ScanoutRect source{}, destination{};
    int32_t transform = 0;
    int32_t stackOrder = SCANOUT_Z_ORDER;
    {
        auto wlock = windowManager->windowLock.lock();
        Window *root = windowManager->getRootWindow();
        ViewInfo view{};
        if (!root || root->destroyed || !computeViewLocked(windowManager, areaX.load(), areaY.load(),
                                                         areaWidth.load(), areaHeight.load(), view))
            return skip(14, "root window not ready yet");
        auto found = windowManager->getWindow(static_cast<int>(windowId));
        if (!found || found->destroyed || !found->mapped || !found->inputOutput || !found->enabled)
            return skip(7, "window is not mapped yet");
        if (found->isHidden())
            return skip(8, "window is hidden behind a direct surface");
        if (content) {
            if (!contentWindowEligible(root, found.get(), view)) {
                bool sawFound = false, occluded = false;
                auto check = [&](auto &&self, Window *w) -> void {
                    if (!w || w->destroyed || !w->mapped || !w->inputOutput) return;
                    if (w == found.get()) sawFound = true;
                    else if (sawFound && w != root && windowDraws(w) && intersectsView(w, view)) occluded = true;
                    for (Window *child : w->children) self(self, child);
                };
                check(check, root);
                if (!found->hasContent || !found->drawable || !found->drawable->ahb)
                    return skip(15, "window has no X11 content yet");
                if (found->externalContent.load(std::memory_order_acquire) != nullptr)
                    return skip(16, "window is showing DisplayX content");
                if (!intersectsView(found.get(), view))
                    return skip(10, "window is off screen");
                if (occluded)
                    return BLOCKED;
                return skip(12, "content window does not cover the whole view");
            }
        } else {
            if (!displayxWindowEligible(root, found.get(), view)) {
                if (!intersectsView(found.get(), view))
                    return skip(10, "swapchain window is off screen");
                bool sawFound = false, occluded = false;
                auto check = [&](auto &&self, Window *w) -> void {
                    if (!w || w->destroyed || !w->mapped || !w->inputOutput) return;
                    if (w == found.get()) sawFound = true;
                    else if (sawFound && w != root && windowDraws(w) && intersectsView(w, view)) occluded = true;
                    for (Window *child : w->children) self(self, child);
                };
                check(check, root);
                if (occluded)
                    return skip(11, "another window covers the swapchain window");
                return skip(11, "swapchain window not in the stack");
            }
        }
        if (!computeGeometry(found.get(), static_cast<int>(desc.width), static_cast<int>(desc.height), view,
                             sw, sh, fullscreen.load(), source, destination, transform)) {
            if (transform == 0)
                return skip(12, "the visible part maps to an empty rectangle");
            return skip(12, "a rotated window is only partly visible");
        }
        // Use the same DFS stack order as syncWindows so a DisplayX child and X11 content windows overlap correctly.
        int stack = 0;
        auto order = [&](auto &&self, Window *w) -> bool {
            if (!w || w->destroyed || !w->mapped || !w->inputOutput)
                return false;
            if (w != root && ++stack > 0 && w->id == found->id) {
                stackOrder = stack;
                return true;
            }
            for (Window *child : w->children)
                if (self(self, child)) return true;
            return false;
        };
        order(order, root);
    }
    auto &entry = surfaces[windowId];
    if (entry.control == nullptr) {
        entry.control = api.createFromWindow(target, "displayx-scanout");
        if (entry.control == nullptr)
            return skip(13, "ASurfaceControl_createFromWindow failed");
    }
    void *txn = api.transactionCreate();
    if (txn == nullptr)
        return FAILED;
    ScanoutCompletion *completion = nullptr;
    if (remember) {
        // Keep a reference so the last shown picture can be re-applied after a resize or a recreated Surface. The
        // previous reference can be dropped right away: SurfaceFlinger holds its own reference while compositing it,
        // so this does not depend on a transaction completion callback ever arriving.
        AHardwareBuffer_acquire(ahb);
        if (entry.lastBuffer != nullptr)
            AHardwareBuffer_release(entry.lastBuffer);
        entry.lastBuffer = ahb;
        entry.content = content;
        if (onComplete != nullptr) {
            completion = new ScanoutCompletion();
            completion->callback = onComplete;
            completion->context = completionContext;
        }
    }
    if (completion != nullptr)
        api.setOnComplete(txn, completion, &onScanoutComplete);
    // setBuffer takes ownership of fenceFd, so it is only passed once the transaction exists and will be applied.
    api.setBuffer(txn, entry.control, ahb, fenceFd);
    if (api.setTransparency)
        api.setTransparency(txn, entry.control, SURFACE_OPAQUE);
    api.setGeometry(txn, entry.control, source, destination, transform);
    api.setVisibility(txn, entry.control, visible ? SURFACE_VISIBLE : SURFACE_HIDDEN);
    api.setZOrder(txn, entry.control, stackOrder);
    api.transactionApply(txn);
    api.transactionDelete(txn);
    entry.shown = true;
    if (remember) {
        if (content) {
            displayXActive.store(false);
            contentDirectShowing.store(true);
        } else {
            displayXActive.store(true);
            bool anyContent = false;
            for (auto &kv : surfaces)
                if (&kv.second != &entry && kv.second.content && kv.second.shown) anyContent = true;
            contentDirectShowing.store(anyContent);
        }
        static std::atomic_bool announced{false};
        if (!announced.exchange(true))
            __android_log_print(ANDROID_LOG_INFO, "DisplayX", "scanout active: window %u buffer %ux%u -> %d,%d %dx%d",
                    windowId, desc.width, desc.height, destination.left, destination.top,
                    destination.right - destination.left, destination.bottom - destination.top);
    }
    applyCursorLocked();
    return SHOWN;
}


void DirectPresenter::setCursor(AHardwareBuffer *buffer, int width, int height, int hotspotX, int hotspotY,
                                int pointerX, int pointerY, bool visible) {
    std::lock_guard<std::mutex> guard(scanoutLock);
    if (buffer != cursor.buffer) {
        if (cursor.buffer != nullptr)
            AHardwareBuffer_release(cursor.buffer);
        cursor.buffer = buffer;
        if (cursor.buffer != nullptr)
            AHardwareBuffer_acquire(cursor.buffer);
        cursorBufferDirty = true;
    }
    if (buffer != nullptr) {
        int fence = cpuFlushFence(buffer);
        if (fence >= 0) {
            if (cursorFenceFd >= 0)
                close(cursorFenceFd);
            cursorFenceFd = fence;
            cursorBufferDirty = true;
        }
    }
    cursor.width = width;
    cursor.height = height;
    cursor.hotspotX = hotspotX;
    cursor.hotspotY = hotspotY;
    cursor.pointerX = pointerX;
    cursor.pointerY = pointerY;
    cursor.visible = visible && buffer != nullptr && width > 0 && height > 0;
    applyCursorLocked();
}

void DirectPresenter::clearCursor() {
    std::lock_guard<std::mutex> guard(scanoutLock);
    releaseCursorControlLocked();
    if (cursor.buffer != nullptr) {
        AHardwareBuffer_release(cursor.buffer);
        cursor.buffer = nullptr;
    }
    if (cursorFenceFd >= 0) {
        close(cursorFenceFd);
        cursorFenceFd = -1;
    }
    cursor = {};
    cursorBufferDirty = false;
}

void DirectPresenter::applyCursorLocked() {
    if (!pure.load() || !visible || window == nullptr || windowManager == nullptr || !scanoutApi().ok) {
        if (cursorShown)
            releaseCursorControlLocked();
        return;
    }
    const bool show = cursor.visible && cursor.buffer != nullptr
            && (displayXActive.load() || contentDirectShowing.load());
    if (!show) {
        if (!cursorShown || cursorControl == nullptr)
            return;
        void *txn = scanoutApi().transactionCreate();
        if (txn == nullptr)
            return;
        scanoutApi().setVisibility(txn, cursorControl, SURFACE_HIDDEN);
        scanoutApi().transactionApply(txn);
        scanoutApi().transactionDelete(txn);
        cursorShown = false;
        return;
    }
    const int sw = surfaceWidth.load(), sh = surfaceHeight.load();
    if (sw <= 0 || sh <= 0)
        return;
    ViewInfo view{};
    {
        auto wlock = windowManager->windowLock.lock();
        if (!computeViewLocked(windowManager, areaX.load(), areaY.load(), areaWidth.load(), areaHeight.load(), view))
            return;
    }
    const bool fit = !fullscreen.load();
    const double scale = fit ? std::min(static_cast<double>(sw) / view.vw, static_cast<double>(sh) / view.vh) : 0.0;
    const double ox = fit ? (sw - view.vw * scale) * 0.5 : 0.0;
    const double oy = fit ? (sh - view.vh * scale) * 0.5 : 0.0;
    auto mapX = [&](int x) -> double {
        return fit ? ox + (x - view.vx) * scale : static_cast<double>(x - view.vx) * sw / view.vw;
    };
    auto mapY = [&](int y) -> double {
        return fit ? oy + (y - view.vy) * scale : static_cast<double>(y - view.vy) * sh / view.vh;
    };
    const int left = cursor.pointerX - cursor.hotspotX;
    const int top = cursor.pointerY - cursor.hotspotY;
    const double rawL = mapX(left), rawR = mapX(left + cursor.width);
    const double rawT = mapY(top), rawB = mapY(top + cursor.height);
    if (rawR <= rawL || rawB <= rawT)
        return;
    const int dl = std::clamp(static_cast<int>(std::lround(rawL)), 0, sw);
    const int dt = std::clamp(static_cast<int>(std::lround(rawT)), 0, sh);
    const int dr = std::clamp(static_cast<int>(std::lround(rawR)), 0, sw);
    const int db = std::clamp(static_cast<int>(std::lround(rawB)), 0, sh);
    if (dr <= dl || db <= dt) {
        if (cursorShown && cursorControl != nullptr) {
            void *txn = scanoutApi().transactionCreate();
            if (txn == nullptr)
                return;
            scanoutApi().setVisibility(txn, cursorControl, SURFACE_HIDDEN);
            scanoutApi().transactionApply(txn);
            scanoutApi().transactionDelete(txn);
            cursorShown = false;
        }
        return;
    }
    auto unmapX = [&](int x) -> int {
        return cursor.width <= 0 ? 0 : static_cast<int>(std::lround((x - rawL) * cursor.width / (rawR - rawL)));
    };
    auto unmapY = [&](int y) -> int {
        return cursor.height <= 0 ? 0 : static_cast<int>(std::lround((y - rawT) * cursor.height / (rawB - rawT)));
    };
    ScanoutRect source{
        std::clamp(unmapX(dl), 0, cursor.width),
        std::clamp(unmapY(dt), 0, cursor.height),
        std::clamp(unmapX(dr), 0, cursor.width),
        std::clamp(unmapY(db), 0, cursor.height),
    };
    ScanoutRect destination{dl, dt, dr, db};
    if (source.right <= source.left || source.bottom <= source.top)
        return;
    const bool same = cursorShown && cursorControl != nullptr
            && !cursorBufferDirty
            && cursorLastSource[0] == source.left && cursorLastSource[1] == source.top
            && cursorLastSource[2] == source.right && cursorLastSource[3] == source.bottom
            && cursorLastDestination[0] == destination.left && cursorLastDestination[1] == destination.top
            && cursorLastDestination[2] == destination.right && cursorLastDestination[3] == destination.bottom;
    if (same)
        return;
    ScanoutApi &api = scanoutApi();
    if (cursorControl == nullptr) {
        cursorControl = api.createFromWindow(window, "displayx-cursor");
        if (cursorControl == nullptr)
            return;
        cursorBufferDirty = true;
        cursorShown = false;
    }
    void *txn = api.transactionCreate();
    if (txn == nullptr)
        return;
    if (cursorBufferDirty || cursorFenceFd >= 0) {
        api.setBuffer(txn, cursorControl, cursor.buffer, cursorFenceFd);
        cursorFenceFd = -1;
        cursorBufferDirty = false;
    }
    if (api.setTransparency)
        api.setTransparency(txn, cursorControl, SURFACE_TRANSLUCENT);
    api.setGeometry(txn, cursorControl, source, destination, 0);
    api.setZOrder(txn, cursorControl, SCANOUT_Z_ORDER);
    api.setVisibility(txn, cursorControl, SURFACE_VISIBLE);
    api.transactionApply(txn);
    api.transactionDelete(txn);
    cursorShown = true;
    cursorLastSource[0] = source.left; cursorLastSource[1] = source.top;
    cursorLastSource[2] = source.right; cursorLastSource[3] = source.bottom;
    cursorLastDestination[0] = destination.left; cursorLastDestination[1] = destination.top;
    cursorLastDestination[2] = destination.right; cursorLastDestination[3] = destination.bottom;
}
