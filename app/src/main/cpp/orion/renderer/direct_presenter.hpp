#pragma once

#include <android/hardware_buffer.h>
#include <android/native_window.h>

#include <atomic>
#include <cstdint>
#include <mutex>
#include <unordered_map>

class WindowManager;

// The EGL-free half of Pure DisplayX: guest DisplayX buffers and X11 window contents are attached straight to
// ASurfaceControl children of the SurfaceView window, so SurfaceFlinger shows them without Orion's renderer ever
// creating a GL context or drawing a frame. Each mapped X11 window gets its own surface control (geometry, z-order,
// visibility), while the first version only lets a single topmost opaque window covering the view scan out directly;
// other scenes fall back to the EGL renderer. The last shown buffer and its geometry are kept so a resize, area change
// or recreated Surface can redraw the picture before the guest presents another frame.
class DirectPresenter {
public:
    // present() results. Only SHOWN takes ownership of the fence descriptor; every other result leaves it to the
    // caller, and RETRY/FAILED can be attempted again with the same buffer. BLOCKED means the window stack cannot
    // show this window directly right now (e.g. another window covers it); UNSUPPORTED means the API or buffer format
    // is not usable for direct scanout at all.
    enum Result : int {
        SHOWN = 1,
        RETRY = 0,
        FAILED = -1,
        UNSUPPORTED = -2,
        BLOCKED = -3,
    };

    DirectPresenter() = default;
    ~DirectPresenter();
    DirectPresenter(const DirectPresenter &) = delete;
    DirectPresenter &operator=(const DirectPresenter &) = delete;

    void setWindowManager(WindowManager *manager);
    void setPure(bool enabled);
    bool isPure() const { return pure.load(); }

    // Surface lifecycle from XServerView. The ANativeWindow stays owned by the caller/JNI side.
    void setSurface(ANativeWindow *window, int width, int height);
    void changeSurface(int width, int height);
    void destroySurface();
    void release();

    void toggleFullscreen();
    void setFullscreen(bool enabled);
    bool isFullscreen() const { return fullscreen.load(); }
    void setScreenArea(int x, int y, int width, int height);

    int present(uint32_t windowId, AHardwareBuffer *ahb, int fenceFd,
                void (*onComplete)(void *context) = nullptr, void *completionContext = nullptr);
    int presentContent(uint32_t windowId, AHardwareBuffer *ahb, int fenceFd);
    // Cheap preflight used before flushing CPU-written content: false means presentContent() would reject this
    // window anyway (e.g. a centred menu that does not cover the view), so the caller must not pay for a flush/fence wait.
    bool contentCanScanOut(uint32_t windowId);
    // Recomputes geometry/z-order/visibility of the per-window controls after X11 window tree changes.
    void syncWindows();
    void forgetWindow(uint32_t windowId);
    // The DisplayX server has no swapchain left: X11 window content may replace the last scanned-out frame again.
    void clearDisplayX();
    bool isContentDirectShowing() const { return contentDirectShowing.load(); }
    bool isDisplayXWindow(uint32_t windowId);
    void setVisible(bool shown);
    // Draws the X cursor over a directly scanned-out frame. The buffer is borrowed for the duration of the call and
    // kept referenced until it is replaced; a null buffer or !visible hides the overlay. Coordinates are X root pixels.
    void setCursor(AHardwareBuffer *buffer, int width, int height, int hotspotX, int hotspotY,
                   int pointerX, int pointerY, bool visible);
    void clearCursor();

private:
    struct WindowSurface {
        void *control = nullptr;
        AHardwareBuffer *lastBuffer = nullptr;
        bool content = false;       // the last frame came from X11 window content (not a DisplayX swapchain)
        bool shown = false;         // a buffer has been applied to this control
    };

    WindowManager *windowManager = nullptr;
    std::atomic_bool pure{false};
    std::atomic_bool fullscreen{false};
    std::atomic<int> surfaceWidth{0};
    std::atomic<int> surfaceHeight{0};
    std::atomic<int> areaX{0};
    std::atomic<int> areaY{0};
    std::atomic<int> areaWidth{0};
    std::atomic<int> areaHeight{0};
    std::atomic_bool contentDirectShowing{false};
    std::atomic_bool displayXActive{false};

    std::mutex scanoutLock;
    ANativeWindow *window = nullptr;
    bool visible = true;
    std::unordered_map<uint32_t, WindowSurface> surfaces;
    std::atomic<int> warned{0};

    struct CursorState {
        AHardwareBuffer *buffer = nullptr;
        int width = 0;
        int height = 0;
        int hotspotX = 0;
        int hotspotY = 0;
        int pointerX = 0;
        int pointerY = 0;
        bool visible = false;
    } cursor;
    void *cursorControl = nullptr;
    bool cursorShown = false;
    bool cursorBufferDirty = false;
    int cursorFenceFd = -1;
    int32_t cursorLastSource[4] = {0, 0, 0, 0};
    int32_t cursorLastDestination[4] = {0, 0, 0, 0};

    void releaseControlsLocked();
    void releaseBuffersLocked();
    void releaseCursorControlLocked();
    void applyCursorLocked();
    int applyLocked(uint32_t windowId, AHardwareBuffer *ahb, int fenceFd, bool remember, bool content,
                    void (*onComplete)(void *), void *completionContext);
    void reapplyLocked();
    void syncWindowsLocked();
    int skip(int bit, const char *why);
};
