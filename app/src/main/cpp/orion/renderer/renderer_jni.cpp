#include "egl.hpp"
#include "displayx_server.hpp"
#include "direct_presenter.hpp"
#include "../cpu_map.h"

#include <poll.h>
#include <unistd.h>

#define STB_IMAGE_IMPLEMENTATION
#include "stb_image.h"

#define LOG_TAG "Renderer"
#define printf(...) __android_log_print(ANDROID_LOG_DEBUG, LOG_TAG, __VA_ARGS__)

JNICache cache;
JNIXServer xserver;
WindowManager windowManager;
CursorManager cursorManager;
EGLRenderer renderer;
DirectPresenter directPresenter;

// Keeps the direct-scanout cursor overlay in step with the X pointer and cursor image. EGL draws the cursor itself;
// the renderer-free DisplayX path has no GL frame to draw into, so the cursor is a translucent SurfaceControl layer.
static void syncDirectCursor(JNIEnv *env) {
    if (env == nullptr || !directPresenter.isPure())
        return;
    AHardwareBuffer *ahb = nullptr;
    int width = 0, height = 0, hotspotX = 0, hotspotY = 0;
    bool visible = renderer.cursorVisible;
    if (visible && xserver.inputDeviceManager != nullptr) {
        jobject pointWindowObj = env->CallObjectMethod(xserver.inputDeviceManager, cache.getPointWindow);
        Window *pointWindow = nullptr;
        if (pointWindowObj != nullptr) {
            jint id = env->GetIntField(pointWindowObj, cache.windowID);
            env->DeleteLocalRef(pointWindowObj);
            pointWindow = windowManager.getWindow(id).get();
        }
        Cursor *cursor = (pointWindow != nullptr && !pointWindow->destroyed) ? pointWindow->cursor : nullptr;
        if (cursor != nullptr) {
            if (cursor->visible && cursor->image && cursor->image->ahb) {
                ahb = cursor->image->ahb;
                width = cursor->image->width;
                height = cursor->image->height;
                hotspotX = cursor->hotspotX;
                hotspotY = cursor->hotspotY;
            }
        } else if (Cursor *root = cursorManager.getRootCursor(); root && root->image && root->image->ahb) {
            ahb = root->image->ahb;
            width = root->image->width;
            height = root->image->height;
        }
        if (env->ExceptionCheck())
            env->ExceptionClear();
    }
    directPresenter.setCursor(ahb, width, height, hotspotX, hotspotY,
            cursorManager.pointer.posX, cursorManager.pointer.posY, visible && ahb != nullptr);
}

namespace {
// The native side owns one ANativeWindow reference from nativeCreateSurface until nativeDestroySurface, and keeps the
// surface geometry even while Pure DisplayX runs without the EGL renderer, so a fallback can start it later.
std::mutex lifecycleLock;
ANativeWindow *surfaceWindow = nullptr;
int surfaceWidth = 0;
int surfaceHeight = 0;
bool rendererStarted = false;
bool rendererSurfaceAttached = false;
bool backdropPosted = false;
bool cpuApiConnected = false;
int backdropWidth = 0;
int backdropHeight = 0;
std::atomic_bool contentEglActive{false};
std::atomic_bool fullscreenState{false};
std::atomic_bool recordingActive{false};

// The NDK keeps ANativeWindow opaque, but its layout up to the perform hook is part of the platform ABI and
// unchanged since the first NDK (system/window.h). ANativeWindow_lock connects the window as the CPU API, and EGL
// cannot connect the same window until that connection is closed again; the platform helper
// native_window_api_disconnect() is not exported, so call the perform hook it wraps directly.
struct LegacyNativeWindow {
    struct {
        int magic;
        int version;
        void *reserved[4];
        void (*incRef)(void *);
        void (*decRef)(void *);
    } common;
    uint32_t flags;
    int minSwapInterval;
    int maxSwapInterval;
    float xdpi;
    float ydpi;
    intptr_t oem[4];
    void *setSwapInterval;
    void *dequeueBuffer_DEPRECATED;
    void *lockBuffer_DEPRECATED;
    void *queueBuffer_DEPRECATED;
    void *query;
    int (*perform)(LegacyNativeWindow *, int, ...);
};
constexpr int NATIVE_WINDOW_API_CPU = 2;
constexpr int NATIVE_WINDOW_API_DISCONNECT = 14;
int disconnectCpuApi(ANativeWindow *window) {
    auto *legacy = reinterpret_cast<LegacyNativeWindow *>(window);
    if (legacy == nullptr || legacy->perform == nullptr)
        return -1;
    return legacy->perform(legacy, NATIVE_WINDOW_API_DISCONNECT, NATIVE_WINDOW_API_CPU);
}

// SurfaceFlinger only gives a SurfaceView's layer bounds once it has a buffer (or an EGL surface has been connected).
// Pure DisplayX has neither: the child ASurfaceControl would be clipped to an empty parent and the screen would stay
// black. Post one black frame on the parent window directly (no EGL/GL) so its layer is sized and visible under the
// scanout child. The scanout child still presents every game frame.
void ensureParentBackdropLocked() {
    if (rendererStarted || surfaceWindow == nullptr || surfaceWidth <= 0 || surfaceHeight <= 0)
        return;
    if (backdropPosted && backdropWidth == surfaceWidth && backdropHeight == surfaceHeight)
        return;
    if (ANativeWindow_setBuffersGeometry(surfaceWindow, surfaceWidth, surfaceHeight, WINDOW_FORMAT_RGBA_8888) != 0)
        return;
    ANativeWindow_Buffer buffer{};
    if (ANativeWindow_lock(surfaceWindow, &buffer, nullptr) != 0)
        return;
    cpuApiConnected = true;
    if (buffer.bits != nullptr) {
        for (int y = 0; y < buffer.height; y++) {
            uint32_t *row = static_cast<uint32_t *>(buffer.bits) + static_cast<size_t>(y) * buffer.stride;
            std::fill(row, row + buffer.width, 0xFF000000u);   // opaque black
        }
    }
    if (ANativeWindow_unlockAndPost(surfaceWindow) == 0) {
        backdropPosted = true;
        backdropWidth = surfaceWidth;
        backdropHeight = surfaceHeight;
    }
}

// Gives the window back from the CPU API to EGL when the lazy content renderer takes over.
void releaseCpuApiLocked() {
    if (!cpuApiConnected || surfaceWindow == nullptr)
        return;
    int result = disconnectCpuApi(surfaceWindow);
    __android_log_print(result == 0 ? ANDROID_LOG_INFO : ANDROID_LOG_ERROR, "DisplayX",
            "released CPU window API for EGL (%d)", result);
    cpuApiConnected = false;
    backdropPosted = false;
}

// Starts the renderer on the current surface if it is not running yet and rebuilds the scene from the live window
// tree (window events that arrived while Pure DisplayX had no render thread were not processed). Caller holds lifecycleLock.
bool ensureEglLocked(const char *reason) {
    if (surfaceWindow == nullptr || surfaceWidth <= 0 || surfaceHeight <= 0) {
        __android_log_print(ANDROID_LOG_WARN, "DisplayX", "EGL %s waiting for the surface", reason);
        return false;
    }
    if (!rendererStarted) {
        renderer.start();
        rendererStarted = true;
        rendererSurfaceAttached = false;
        // start() begins with an empty event queue, and every window event that arrived while pure mode had no render
        // thread was queued and is now gone. Rebuild the scene from the live window tree before the first draw.
        renderer.queueEvent([] { renderer.updateScene(); });
        __android_log_print(ANDROID_LOG_INFO, "DisplayX", "starting EGL renderer (%s)", reason);
    }
    if (!rendererSurfaceAttached) {
        // Pure DisplayX posted its black parent backdrop through ANativeWindow_lock, which connects the Surface as the
        // CPU API. EGL cannot connect a window that is still connected to another API, so release it first.
        releaseCpuApiLocked();
        renderer.createSurface(surfaceWindow);
        rendererSurfaceAttached = true;
        renderer.changeSurface(surfaceWidth, surfaceHeight);
    }
    renderer.requestRenderer();
    return true;
}

bool prepareEglFallback(void *) {
    std::lock_guard<std::mutex> guard(lifecycleLock);
    return ensureEglLocked("fallback");
}

bool hasDisplayableContent() {
    auto lock = windowManager.windowLock.lock();
    for (auto &entry : windowManager.getWindowTree()) {
        Window *w = entry.second.get();
        if (w != nullptr && !w->destroyed && w->mapped && w->inputOutput && w->enabled
                && w->width > 1 && w->height > 1 && w->hasContent)
            return true;
    }
    return false;
}

void ensureEglForContentLocked(bool allowOverlay = false) {
    if (!directPresenter.isPure() || rendererStarted)
        return;
    if (!allowOverlay && (displayx_isDirectShowing() || directPresenter.isContentDirectShowing()))
        return;
    if (surfaceWindow == nullptr || surfaceWidth <= 0 || surfaceHeight <= 0)
        return;
    if (!hasDisplayableContent())
        return;
    // A previous direct frame must not stay on top of the X11 content now being shown (e.g. after returning to a menu).
    directPresenter.release();
    contentEglActive.store(true);
    if (!ensureEglLocked("X11 content"))
        contentEglActive.store(false);
}

// Pure DisplayX normally draws nothing itself, but X11 window content (the game's 2D menu or launcher, which is not a
// DisplayX swapchain) still needs a renderer until the game starts presenting frames directly. Starts the renderer
// lazily for that content; directShown stops it again as soon as scanout takes over.
void ensureEglForContent(bool allowOverlay = false) {
    if (!directPresenter.isPure() || recordingActive.load())
        return;
    if (!allowOverlay && displayx_isDirectShowing())
        return;
    std::lock_guard<std::mutex> guard(lifecycleLock);
    ensureEglForContentLocked(allowOverlay);
}

void sinkDirectShown(void *);

// Publishes CPU writes before handing the buffer to someone else (SurfaceFlinger or the GL renderer).
void waitAndCloseFence(int fence) {
    if (fence < 0)
        return;
    struct pollfd pfd{fence, POLLIN, 0};
    for (int waited = 0; waited < 100; waited += 5) {
        if (poll(&pfd, 1, 5) > 0)
            break;
    }
    close(fence);
}

// X11 window content (a game's menu or launcher) is normally an opaque, full-view X11 window too. Give it the
// renderer-free path when it qualifies, with the CPU unlock fence so SurfaceFlinger never samples half-drawn pixels.
int tryDirectContent(Window *window) {
    if (!directPresenter.isPure() || recordingActive.load() || !window || !window->drawable || !window->drawable->ahb)
        return DirectPresenter::RETRY;
    int fence = cpuFlushFence(window->drawable->ahb);
    int result = directPresenter.presentContent(static_cast<uint32_t>(window->id), window->drawable->ahb, fence);
    if (result == DirectPresenter::SHOWN) {
        // The direct frame is on top now: a lazy EGL renderer used for a previous fallback can go away again.
        sinkDirectShown(nullptr);
        return result;
    }
    // On failure the presenter left the fence to us; make the writes visible before the EGL path samples the buffer.
    waitAndCloseFence(fence);
    return result;
}

// After an X11 window-tree change, refresh the per-window scanout controls and fall back to EGL only when the new
// scene is no longer eligible for direct scanout.
void syncDirectWindows() {
    if (!directPresenter.isPure())
        return;
    if (recordingActive.load())
        return;
    directPresenter.syncWindows();
    ensureEglForContent();
}

void sinkDirectShown(void *) {
    if (recordingActive.load())
        return;     // recording keeps the EGL renderer and direct path disabled until it stops
    contentEglActive.store(false);
    std::lock_guard<std::mutex> guard(lifecycleLock);
    if (!rendererStarted || !directPresenter.isPure())
        return;
    if (rendererSurfaceAttached) {
        renderer.destroySurface();
        rendererSurfaceAttached = false;
    }
    renderer.stop();
    rendererStarted = false;
    backdropPosted = false;
    ensureParentBackdropLocked();
    __android_log_print(ANDROID_LOG_INFO, "DisplayX", "direct scanout active: stopped EGL content renderer");
}

bool sinkSetContent(void *, uint32_t windowId, int drawableId, AHardwareBuffer *buffer) {
    if (!buffer)
        return false;
    AHardwareBuffer_Desc desc{};
    AHardwareBuffer_describe(buffer, &desc);
    auto drawable = std::make_unique<struct Drawable>();
    drawable->id = drawableId;
    drawable->glTexture = nullptr;
    drawable->width = static_cast<int>(desc.width);
    drawable->height = static_cast<int>(desc.height);
    drawable->format = static_cast<int>(desc.format);
    drawable->stride = static_cast<int>(desc.stride);
    drawable->data = nullptr;
    drawable->ahb = buffer;
    drawable->sync_fence = -1;
    drawable->isDirectContent = true;
    drawable->swapRB = false;
    if (renderer.displayxSetContent(windowId, drawableId, drawable.get())) {
        drawable.release();
        return true;
    }
    return false;
}

bool sinkTouchContent(void *, uint32_t windowId, int drawableId) {
    return renderer.displayxTouchContent(windowId, drawableId);
}

void sinkRemoveContent(void *, uint32_t windowId, int drawableId) {
    renderer.displayxRemoveContent(windowId, drawableId);
}

DisplayXContentSink displayXSink() {
    return DisplayXContentSink{nullptr, prepareEglFallback, sinkSetContent, sinkTouchContent, sinkRemoveContent, sinkDirectShown};
}
} // namespace

extern "C" jint JNI_OnLoad(JavaVM* vm, void*) {
    JNIEnv* env = nullptr;
    jint result = vm->GetEnv((void**)&env, JNI_VERSION_1_6);
    
    cache.init(vm, env);
    
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeInit(JNIEnv *env, jobject thiz, jobject context, jobject xServer, jboolean pureDisplayX) {
    windowManager.clear();
    {
        std::lock_guard<std::mutex> guard(lifecycleLock);
        if (rendererStarted) {
            if (rendererSurfaceAttached) {
                renderer.destroySurface();
                rendererSurfaceAttached = false;
            }
            renderer.stop();
            rendererStarted = false;
        }
        if (surfaceWindow != nullptr) {
            ANativeWindow_release(surfaceWindow);
            surfaceWindow = nullptr;
        }
        surfaceWidth = 0;
        surfaceHeight = 0;
    }
    backdropPosted = false;
    backdropWidth = 0;
    backdropHeight = 0;
    cpuApiConnected = false;
    contentEglActive.store(false);
    fullscreenState.store(false);
    directPresenter.destroySurface();
    directPresenter.release();
    directPresenter.clearCursor();
    directPresenter.setVisible(true);
    directPresenter.setWindowManager(&windowManager);
    directPresenter.setPure(pureDisplayX != 0);
    recordingActive.store(false);
    displayx_setRecording(false);
    displayx_setPureDisplayX(pureDisplayX != 0);
    directPresenter.setFullscreen(false);
    directPresenter.setScreenArea(0, 0, 0, 0);
    renderer.pureDisplayX = pureDisplayX != 0;
    displayx_setPureDisplayX(pureDisplayX != 0);

    jobject windowManagerObj = env->GetObjectField(xServer, cache.windowManager);
    jobject inputDeviceManagerObj = env->GetObjectField(xServer, cache.inputDeviceManager);
    jobject rootWindowObj = env->GetObjectField(windowManagerObj, cache.rootWindow);
    
    auto rootWindow = std::make_shared<struct Window>();
    
    rootWindow->id = env->GetIntField(rootWindowObj, cache.windowID);
    rootWindow->width = env->CallShortMethod(rootWindowObj, cache.windowGetWidth);
    rootWindow->height = env->CallShortMethod(rootWindowObj, cache.windowGetHeight);
    rootWindow->x = env->CallShortMethod(rootWindowObj, cache.windowGetX);
    rootWindow->y = env->CallShortMethod(rootWindowObj, cache.windowGetY);
    rootWindow->z_order = INT32_MIN;
    rootWindow->className = "";
    
    auto drawable = std::make_unique<struct Drawable>();
    jobject drawableObj = env->CallObjectMethod(rootWindowObj, cache.windowGetContent);
    jobject gpuImageObj = env->CallObjectMethod(drawableObj, cache.drawableGetGPUImage);
    
    drawable->id = env->GetIntField(drawableObj, cache.drawableID);
    drawable->glTexture = nullptr;
    drawable->width = env->GetShortField(drawableObj, cache.drawableWidth);
    drawable->height = env->GetShortField(drawableObj, cache.drawableHeight);
    
    drawable->ahb = (AHardwareBuffer *)env->CallLongMethod(gpuImageObj, cache.gpuImageGetAHB);
    drawable->stride = env->CallShortMethod(gpuImageObj, cache.gpuImageGetStride);
    drawable->format = env->GetIntField(gpuImageObj, cache.gpuImageFormat);
    
    drawable->data = nullptr;
    drawable->isDirectContent = false;
    
    rootWindow->drawable = std::move(drawable);
    
    env->DeleteLocalRef(drawableObj);
    env->DeleteLocalRef(gpuImageObj);
    
    rootWindow->cursor = nullptr;
    rootWindow->parent = nullptr;
    rootWindow->mapped = true;
    rootWindow->enabled = true;
    rootWindow->inputOutput = true;
    rootWindow->externalContent = nullptr;
    
    env->DeleteLocalRef(rootWindowObj);
    
    windowManager.setRootWindow(rootWindow.get());
    windowManager.addWindow(rootWindow->id, std::move(rootWindow));
    
    jclass contextClass = env->GetObjectClass(context);
    jmethodID getAssets = env->GetMethodID(contextClass, "getAssets", "()Landroid/content/res/AssetManager;");
    jobject assetManagerObject = env->CallObjectMethod(context, getAssets);
    AAssetManager *assetManager = AAssetManager_fromJava(env, assetManagerObject);
    
    AAsset *cursorAsset = AAssetManager_open(assetManager, "cursor.png", AASSET_MODE_BUFFER);
    off_t len = AAsset_getLength(cursorAsset);
    const unsigned char *data = static_cast<const unsigned char *>(AAsset_getBuffer(cursorAsset));
    
    int w, h, c, ret;
    unsigned char *cursorData = stbi_load_from_memory(data, len, &w, &h, &c, 4);
    
    AAsset_close(cursorAsset);
    
    auto cursorDrawable = std::make_unique<struct Drawable>();
    cursorDrawable->id = -1;
    cursorDrawable->glTexture = nullptr;
    cursorDrawable->isDirectContent = false;
    cursorDrawable->format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
    cursorDrawable->width = w;
    cursorDrawable->height = h;
    cursorDrawable->data = nullptr;
    cursorDrawable->isDirectContent = false;
    
    AHardwareBuffer_Desc desc{};
    desc.width = w;
    desc.height = h;
    desc.format = cursorDrawable->format;
    desc.layers = 1;
    desc.usage = AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN |
                 AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN |
                 AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE;
                 
    ret = AHardwareBuffer_allocate(&desc, &cursorDrawable->ahb);
    if (ret != 0)
        return; 
        
    AHardwareBuffer_Desc outDesc{};
    AHardwareBuffer_describe(cursorDrawable->ahb, &outDesc);
    cursorDrawable->stride = outDesc.stride;
        
    uint8_t *dst, *src;
        
    ret = AHardwareBuffer_lock(cursorDrawable->ahb, AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN, -1, nullptr, reinterpret_cast<void **>(&dst));
    if (ret != 0)    
        return;
        
    src = reinterpret_cast<uint8_t *>(cursorData);
    
    for (int y = 0; y < h; ++y) {
        memcpy(dst + y * cursorDrawable->stride * 4, src + y * cursorDrawable->width * 4, cursorDrawable->width * 4);
    }
    
    AHardwareBuffer_unlock(cursorDrawable->ahb, nullptr);
    
    auto rootCursor = std::make_unique<struct Cursor>();
    rootCursor->id = cursorDrawable->id;
    rootCursor->image = std::move(cursorDrawable);
    rootCursor->hotspotX = 0;
    rootCursor->hotspotY = 0;
    rootCursor->visible = true;
    
    cursorManager.setRootCursor(std::move(rootCursor));
    
    xserver.windowManager = env->NewGlobalRef(windowManagerObj);
    xserver.inputDeviceManager = env->NewGlobalRef(inputDeviceManagerObj);
    // the debug bench activity (FgBenchActivity) is not an XServerDisplayActivity but answers getRefreshRate the same way
    const bool isDisplayActivity = env->IsInstanceOf(context, cache.xserverDisplayActivityClass);
    if (isDisplayActivity) {
        xserver.refreshRate = env->CallFloatMethod(context, cache.getRefreshRate);
    } else {
        jclass own = env->GetObjectClass(context);
        xserver.refreshRate = env->CallFloatMethod(context, env->GetMethodID(own, "getRefreshRate", "()F"));
        env->DeleteLocalRef(own);
    }
    xserver.xserver = env->NewGlobalRef(xServer);
    xserver.xserverDisplayActivity = env->NewGlobalRef(context);
    
    env->DeleteLocalRef(windowManagerObj);
    env->DeleteLocalRef(inputDeviceManagerObj);
    
    renderer.windowManager = &windowManager;
    renderer.cursorManager = &cursorManager;
    renderer.cache = &cache;
    renderer.xServer = &xserver;
    
    renderer.setTextureFilter(isDisplayActivity ? env->GetIntField(context, cache.textureFilter) : 1);
    if (pureDisplayX == 0) {
        renderer.start();
        std::lock_guard<std::mutex> guard(lifecycleLock);
        rendererStarted = true;
    }
    syncDirectCursor(env);
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeCreateWindow(JNIEnv *env, jobject thiz, jobject windowObj, jint parentId) {
    auto window = std::make_shared<struct Window>();
    window->id = env->GetIntField(windowObj, cache.windowID);
    window->width = env->CallShortMethod(windowObj, cache.windowGetWidth);
    window->height = env->CallShortMethod(windowObj, cache.windowGetHeight);
    window->x = env->CallShortMethod(windowObj, cache.windowGetX);
    window->y = env->CallShortMethod(windowObj, cache.windowGetY);
    window->z_order = 100;
    window->className = "";
    
    bool isInputOutput = env->CallBooleanMethod(windowObj, cache.windowIsInputOutput);
    window->inputOutput = isInputOutput;
    window->drawable = nullptr;
    
    if (isInputOutput) {
        auto drawable = std::make_unique<struct Drawable>();
        jobject drawableObj = env->CallObjectMethod(windowObj, cache.windowGetContent);
        jobject gpuImageObj = env->CallObjectMethod(drawableObj, cache.drawableGetGPUImage);
        
        drawable->id = env->GetIntField(drawableObj, cache.drawableID);
        drawable->glTexture = nullptr;
        drawable->width = env->GetShortField(drawableObj, cache.drawableWidth);
        drawable->height = env->GetShortField(drawableObj, cache.drawableHeight);
        drawable->data = nullptr;
        
        drawable->ahb = (AHardwareBuffer *)env->CallLongMethod(gpuImageObj, cache.gpuImageGetAHB);
        drawable->stride = env->CallShortMethod(gpuImageObj, cache.gpuImageGetStride);
        drawable->format = env->GetIntField(gpuImageObj, cache.gpuImageFormat);
        
        drawable->isDirectContent = false;
        window->drawable = std::move(drawable);
        
        env->DeleteLocalRef(drawableObj);
        env->DeleteLocalRef(gpuImageObj);
    }
    
    window->cursor = nullptr;
    window->mapped = false;
    window->parent = nullptr;
    window->compositeRedirected = false;
    window->externalContent = nullptr;
    window->enabled = true;
    
    {
        auto lock = windowManager.windowLock.lock();
        if (parentId > -1) {
            auto parent = windowManager.getWindow(parentId);
            if (parent) {
                window->parent = parent.get();
                parent->children.push_back(window.get());
            }
        }
        windowManager.addWindow(window->id, std::move(window));
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeMapWindow(JNIEnv *env, jobject thiz, jint id) {
    auto window = windowManager.getWindow(id);
    if (!window) 
        return;
        
    if (!windowManager.getUnviewableWMClass().empty() && !strcmp(window->className.c_str(), windowManager.getUnviewableWMClass().c_str()))
        window->enabled = false;
    
    window->mapped = true;
    
    renderer.queueEvent([]{ renderer.updateScene(); });
    renderer.requestRenderer();
    syncDirectWindows();
    syncDirectCursor(env);
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeUnmapWindow(JNIEnv *env, jobject thiz, jint id) {
    auto window = windowManager.getWindow(id);
    if (!window) 
        return;
    
    window->mapped = false;
    
    renderer.queueEvent([]{ renderer.updateScene(); });
    renderer.requestRenderer();
    syncDirectWindows();
    syncDirectCursor(env);
}

static void destroyWindowResourcesOnRenderThread(Window *window) {
    if (!window)
        return;

    std::vector<Window *> childrenCopy;
    {
        auto lock = windowManager.windowLock.lock();
        childrenCopy = window->children;
    }
    for (Window *child : childrenCopy)
        destroyWindowResourcesOnRenderThread(child);

    if (window->drawable && window->drawable->glTexture != nullptr) {
        renderer.destroyTexture(window->drawable->glTexture.get());
        window->drawable->glTexture.reset();
    }

    std::vector<Drawable *> orphaned;
    {
        std::lock_guard<std::mutex> dLock(window->directLock);
        window->destroyed = true;
        window->externalContent.store(nullptr, std::memory_order_release);
        for (auto &entry : window->directContents) {
            if (entry.second)
                orphaned.push_back(entry.second.release());
        }
        window->directContents.clear();
    }
    for (Drawable *old : orphaned) {
        if (old->glTexture != nullptr)
            renderer.destroyTexture(old->glTexture.get());
        delete old;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeDestroyWindow(JNIEnv *env, jobject thiz, jint id) {
    auto window = windowManager.getWindow(id);
    if (!window)
        return;

    {
        std::lock_guard<std::mutex> dLock(window->directLock);
        window->destroyed = true;
    }
    if (directPresenter.isPure()) {
        directPresenter.forgetWindow(static_cast<uint32_t>(id));
        syncDirectWindows();
        syncDirectCursor(env);
    }

    renderer.queueEvent([window] {
        destroyWindowResourcesOnRenderThread(window.get());
        windowManager.deleteWindow(window.get());
        renderer.updateScene();
    });
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeCreateCursor(JNIEnv *env, jobject thiz, jobject cursorObj) {
    auto drawable = std::make_unique<struct Drawable>();
    jobject drawableObj = env->GetObjectField(cursorObj, cache.cursorImage);
    jobject gpuImageObj = env->CallObjectMethod(drawableObj, cache.drawableGetGPUImage);
    
    drawable->id = env->GetIntField(drawableObj, cache.drawableID);
    drawable->width = env->GetShortField(drawableObj, cache.drawableWidth);
    drawable->height = env->GetShortField(drawableObj, cache.drawableHeight);
    drawable->data = nullptr;
    
    drawable->ahb = (AHardwareBuffer *)env->CallLongMethod(gpuImageObj, cache.gpuImageGetAHB);
    drawable->stride = env->CallShortMethod(gpuImageObj, cache.gpuImageGetStride);
    drawable->format = env->GetIntField(gpuImageObj, cache.gpuImageFormat);
    
    drawable->isDirectContent = false;
    drawable->glTexture = nullptr;
    
    env->DeleteLocalRef(drawableObj);
    env->DeleteLocalRef(gpuImageObj);
    
    auto cursor = std::make_unique<struct Cursor>();
    cursor->id = env->GetIntField(cursorObj, cache.cursorID);
    cursor->image = std::move(drawable);
    cursor->hotspotX = env->GetIntField(cursorObj, cache.cursorHotspotX);
    cursor->hotspotY = env->GetIntField(cursorObj, cache.cursorHotspotY);
    cursor->visible = env->CallBooleanMethod(cursorObj, cache.cursorIsVisible);
   
    cursorManager.addCursor(cursor->id, std::move(cursor));
    syncDirectCursor(env);
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeFreeCursor(JNIEnv *env, jobject thiz, jint id) {
    auto cursor = cursorManager.getCursor(id);
    if (!cursor)
        return;
    
    if (directPresenter.isPure()) {
        jobject pointWindowObj = env->CallObjectMethod(xserver.inputDeviceManager, cache.getPointWindow);
        if (pointWindowObj != nullptr) {
            jint id = env->GetIntField(pointWindowObj, cache.windowID);
            env->DeleteLocalRef(pointWindowObj);
            auto pointWindow = windowManager.getWindow(id);
            if (pointWindow && pointWindow->cursor == cursor) pointWindow->cursor = nullptr;
        }
        syncDirectCursor(env);
    }
    renderer.queueEvent([cursor] { 
        JNIEnv *env = cache.getEnv();
        if (cursor->image->glTexture != nullptr)
            renderer.destroyTexture(cursor->image->glTexture.get()); 
            
        jobject pointWindowObj = env->CallObjectMethod(xserver.inputDeviceManager, cache.getPointWindow);
        jint id = pointWindowObj != nullptr ? env->GetIntField(pointWindowObj, cache.windowID) : -1;
        if (pointWindowObj != nullptr) env->DeleteLocalRef(pointWindowObj);
        auto pointWindow = windowManager.getWindow(id);
        if (pointWindow && pointWindow->cursor == cursor) pointWindow->cursor = nullptr;
        syncDirectCursor(env);
        cursorManager.removeCursor(env, cursor);
    });
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeBindCursor(JNIEnv *env, jobject thiz, jint windowId, jint cursorId, jboolean visible) {
    auto window = windowManager.getWindow(windowId);
    if (!window) 
        return;
        
    auto cursor = cursorManager.getCursor(cursorId);
    if (!cursor) 
        return;
      
    cursor->visible = visible;
    
    window->cursor = cursor;
    {
        auto lock = windowManager.windowLock.lock();
        for (auto &child : window->children)
            child->cursor = cursor;
    }
    
    renderer.requestRenderer();
    syncDirectCursor(env);
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativePointerMove(JNIEnv *env, jclass obj, jint posX, jint posY) {
    cursorManager.pointer.posX = posX;
    cursorManager.pointer.posY = posY;

    // A pointer that is not drawn (games that take the mouse hide it, and Wine reports where it is on every move) and
    // that moves nothing else (the follow and zoom views) changes nothing in the picture: a frame for each move would
    // only take the GPU from the game.
    syncDirectCursor(env);
    bool moves = renderer.screenOffsetYRelativeToCursor || (renderer.magnifierEnabled && renderer.magnifierZoom != 1.0f);
    if (renderer.cursorVisible || moves)
        renderer.requestRenderer(false);
}


extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeChangeWindowZOrder(JNIEnv *env, jobject thiz, jint stackMode, jint id, jint siblingId) {
    auto window = windowManager.getWindow(id);
    auto sibling = windowManager.getWindow(siblingId);
    
    if (!window) 
        return;
    
    windowManager.changeZOrder(stackMode, window.get(), sibling.get());
    
    renderer.queueEvent([]{ renderer.updateScene(); });
    renderer.requestRenderer();
    syncDirectWindows();
    syncDirectCursor(env);
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeUpdateWindowGeometry(JNIEnv *env, jobject thiz, jint id, jint width, jint height, jint x, jint y, jboolean resized, jobject windowObj) {
    auto window = windowManager.getWindow(id);
    if (!window)
        return;
    
    window->width = width;
    window->height = height;
    window->x = x;
    window->y = y;
    
    if (resized && window->inputOutput) {
        jobject drawableObj = env->CallObjectMethod(windowObj, cache.windowGetContent);
        jobject gpuImageObj = env->CallObjectMethod(drawableObj, cache.drawableGetGPUImage);
        
        window->drawable->data = nullptr;
        window->drawable->width = width;
        window->drawable->height = height;
        window->drawable->ahb = (AHardwareBuffer *)env->CallLongMethod(gpuImageObj, cache.gpuImageGetAHB);
        window->drawable->stride = env->CallShortMethod(gpuImageObj, cache.gpuImageGetStride);
        
        env->DeleteLocalRef(drawableObj);
        env->DeleteLocalRef(gpuImageObj);
        
        if (window->drawable->glTexture != nullptr) 
            window->drawable->glTexture->sizeChanged = true;
    }
    
    if (resized) {
        renderer.queueEvent([]{ renderer.updateScene(); });
    } else {
        renderer.queueEvent([window]{ renderer.updateWindowPosition(window.get()); });
        renderer.queueEvent([]{ renderer.updateScene(); });
    }
    renderer.requestRenderer();
    syncDirectWindows();
    syncDirectCursor(env);
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeUpdateWindowContent(JNIEnv *env, jclass obj, jint id) {
    auto window = windowManager.getWindow(id);
    if (!window) 
        return;
    
    window->hasContent = true;
    
    renderer.markContentUpdate(id, false);
    // A stale 2D redraw of the window whose DisplayX swapchain is currently being scanned out must not replace the
    // live game frame (and must not pull the renderer back in).
    if (directPresenter.isDisplayXWindow(static_cast<uint32_t>(id)))
        return;
    if (window.get() == windowManager.getRootWindow()) {
        if (!directPresenter.isPure() || (!displayx_isDirectShowing() && !directPresenter.isContentDirectShowing())) {
            renderer.requestRenderer();
            ensureEglForContent();
        }
        return;
    }
    // Only try to hand X11 content straight to SurfaceFlinger when it qualifies (an opaque full-view window).
    // Checking first avoids flushing/waiting on the CPU buffer for every 2D draw operation of a normal menu that
    // the EGL fallback is going to render anyway.
    int direct = DirectPresenter::RETRY;
    if (!recordingActive.load() && directPresenter.contentCanScanOut(static_cast<uint32_t>(id)))
        direct = tryDirectContent(window.get());
    if (direct == DirectPresenter::SHOWN)
        return;
    if (direct == DirectPresenter::BLOCKED
            && (displayx_isDirectShowing() || directPresenter.isContentDirectShowing()))
        return;     // an occluded window behind the live direct frame; nothing to fall back for
    renderer.requestRenderer();
    if (window->mapped && window->enabled && !window->isHidden())
        ensureEglForContent(true);
    else
        ensureEglForContent();
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeReparentWindow(JNIEnv *env, jobject thiz, jint id, jint parentId, jshort x, jshort y) {
    auto window = windowManager.getWindow(id);
    auto parent = windowManager.getWindow(parentId);
    
    if (!window || !parent) 
        return;
    
    window->x = x;
    window->y = y;
    
    windowManager.reparentWindow(window.get(), parent.get());
    
    renderer.queueEvent([window]{ renderer.updateWindowPosition(window.get()); });
    renderer.queueEvent([]{ renderer.updateScene(); });
    renderer.requestRenderer();
    syncDirectWindows();
    syncDirectCursor(env);
}


extern "C" JNIEXPORT jint JNICALL
Java_com_orion_emu_widget_XServerView_nativeFilterState(JNIEnv *env, jobject thiz) {
    return renderer.drawnFilter.load();
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeToggleFullscreen(JNIEnv *env, jobject thiz) {
    const bool now = !fullscreenState.load();
    fullscreenState.store(now);
    directPresenter.setFullscreen(now);
    renderer.setFullscreen(now);
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetScreenArea(JNIEnv *env, jobject thiz, jint x, jint y, jint width, jint height) {
    renderer.areaX = x;
    renderer.areaY = y;
    renderer.areaWidth = width;
    renderer.areaHeight = height;
    renderer.areaChanged = true;
    directPresenter.setScreenArea(x, y, width, height);
    renderer.requestRenderer();
    if (directPresenter.isPure())
        syncDirectWindows();
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetCursorVisible(JNIEnv *env, jobject thiz, jboolean visible) {
    renderer.cursorVisible = visible;
    syncDirectCursor(env);
    renderer.requestRenderer();
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetScreenOffsetYRelativeToCursor(JNIEnv *env, jobject thiz, jboolean cond) {
    renderer.screenOffsetYRelativeToCursor = cond;
    renderer.requestRenderer();
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetMagnifierZoom(JNIEnv *env, jobject thiz, float magnifierZoom) {
    renderer.magnifierZoom = magnifierZoom;
    renderer.requestRenderer();
}

// The upscaler for windows shown larger than they are: 0 Snapdragon GSR 1, 1 NVIDIA NIS, 2 AMD FSR 1, 3 off, 4 auto; NIS sharpness 0..1, FSR RCAS sharpness in stops 0..1 (1 = no RCAS),
// GSR edge sharpness scale 0.5..1.5, and whether to sharpen near 1x. Safe from any thread.
extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetUpscaler(JNIEnv *env, jobject thiz, jint upscaler, jfloat nisSharpness, jfloat fsrSharpness, jfloat gsrSharpness, jboolean autoSharpen, jint upscaleQuality) {
    (void) env;
    (void) thiz;
    renderer.upscaler = upscaler == 1 ? 1 : upscaler == 2 ? 2 : upscaler == 4 ? 4 : 3;
    renderer.nisSharpness = std::min(std::max(nisSharpness, 0.0f), 1.0f);
    renderer.fsrSharpness = std::min(std::max(fsrSharpness, 0.0f), 1.0f);
    renderer.gsrSharpness = std::min(std::max(gsrSharpness, 0.5f), 1.5f);
    renderer.autoSharpen = autoSharpen != 0;
    renderer.upscaleQuality = std::min(std::max(upscaleQuality, 0), 2);
    renderer.requestRenderer();
}

static jobject g_displayXActivity = nullptr;
static jmethodID g_displayXFrameMethod = nullptr;

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_XServerDisplayActivity_nativeRegisterDisplayXFrameCallback(JNIEnv *env, jobject thiz) {
    if (g_displayXActivity) env->DeleteGlobalRef(g_displayXActivity);
    g_displayXActivity = env->NewGlobalRef(thiz);
    jclass cls = env->GetObjectClass(thiz);
    g_displayXFrameMethod = cls ? env->GetMethodID(cls, "onDisplayXFrame", "(I)V") : nullptr;
    if (cls) env->DeleteLocalRef(cls);
}

/** Tells the activity a DisplayX frame was handed over, so the HUD's frame counter sees it. */
namespace {
struct JniThreadEnv {
    JNIEnv *env = nullptr;
    bool attached = false;
    ~JniThreadEnv() {
        if (attached && cache.vm != nullptr)
            cache.vm->DetachCurrentThread();
    }
    JNIEnv *get() {
        if (env != nullptr) return env;
        if (cache.vm == nullptr) return nullptr;
        if (cache.vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
            env = nullptr;
            if (cache.vm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
                env = nullptr;
                return nullptr;
            }
            attached = true;
        }
        return env;
    }
};
}

void displayx_notifyFrame(int windowId) {
    if (!g_displayXActivity || !g_displayXFrameMethod) return;
    thread_local JniThreadEnv threadEnv;
    JNIEnv *env = threadEnv.get();
    if (env == nullptr) return;
    env->CallVoidMethod(g_displayXActivity, g_displayXFrameMethod, windowId);
    if (env->ExceptionCheck()) env->ExceptionClear();
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetDisplayXFpsLimit(JNIEnv *env, jobject thiz, jint framesPerSecond) {
    (void) env;
    (void) thiz;
    displayx_setFpsLimit(framesPerSecond);
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetDisplayXScanout(JNIEnv *env, jobject thiz, jboolean allowed) {
    (void) env;
    (void) thiz;
    displayx_setScanoutAllowed(allowed != 0);
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetPureDisplayX(JNIEnv *env, jobject thiz, jboolean enabled) {
    (void) env;
    (void) thiz;
    const bool pure = enabled != 0;
    renderer.pureDisplayX = pure;
    directPresenter.setPure(pure);
    displayx_setPureDisplayX(pure);
    displayx_setHudFpsFromPresents(pure);
    {
        std::lock_guard<std::mutex> guard(lifecycleLock);
        contentEglActive.store(false);
        if (pure) {
            if (rendererStarted) {
                if (rendererSurfaceAttached) {
                    renderer.destroySurface();
                    rendererSurfaceAttached = false;
                }
                renderer.stop();
                rendererStarted = false;
                backdropPosted = false;
            }
            ensureParentBackdropLocked();
            ensureEglForContentLocked();
        } else {
            if (!rendererStarted) {
                renderer.start();
                rendererStarted = true;
                rendererSurfaceAttached = false;
                renderer.queueEvent([] { renderer.updateScene(); });
            }
            if (surfaceWindow != nullptr && !rendererSurfaceAttached) {
                renderer.createSurface(surfaceWindow);
                rendererSurfaceAttached = true;
                if (surfaceWidth > 0 && surfaceHeight > 0)
                    renderer.changeSurface(surfaceWidth, surfaceHeight);
            }
            renderer.requestRenderer();
        }
    }
    syncDirectCursor(env);
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetHudFpsFromDisplayX(JNIEnv *env, jobject thiz, jboolean fromPresents) {
    (void) env;
    (void) thiz;
    displayx_setHudFpsFromPresents(fromPresents != 0);
}

// The renderer's own swap behavior: "mailbox", "fifo" (V-Sync), "immediate", or "relaxed".
extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetPresentMode(JNIEnv *env, jobject thiz, jstring mode) {
    (void) thiz;
    int value = 1;      // V-Sync
    if (mode != nullptr) {
        const char *s = env->GetStringUTFChars(mode, nullptr);
        if (s != nullptr) {
            if (strcmp(s, "mailbox") == 0) value = 0;
            else if (strcmp(s, "immediate") == 0) value = 2;
            else if (strcmp(s, "relaxed") == 0) value = 3;
            env->ReleaseStringUTFChars(mode, s);
        }
    }
    renderer.setPresentMode(value);
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetDisplayX(JNIEnv *env, jobject thiz, jboolean enabled) {
    (void) env;
    (void) thiz;
    if (enabled) {
        if (!displayx_start(&directPresenter, displayXSink()))
            __android_log_print(ANDROID_LOG_ERROR, "DisplayX", "DisplayX server did not start");
    } else {
        displayx_stop();
        directPresenter.release();
    }
    renderer.requestRenderer();
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetColorGrade(JNIEnv *env, jobject thiz, jfloatArray values) {
    if (values == nullptr || env->GetArrayLength(values) < 20) {
        renderer.setColorGrade(nullptr);
        return;
    }
    jfloat *numbers = env->GetFloatArrayElements(values, nullptr);
    renderer.setColorGrade(numbers);
    env->ReleaseFloatArrayElements(values, numbers, JNI_ABORT);
}

// The touch controls, drawn by the app into a bitmap and shown over the picture by the renderer (see EGLRenderer::renderControls).
extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetControlsBitmap(JNIEnv *env, jobject thiz, jobject bitmap) {
    renderer.setControlsBitmap(env, bitmap);
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeUpdateControls(JNIEnv *env, jobject thiz, jintArray tiles, jint left, jint top, jint right, jint bottom) {
    const jsize count = tiles != nullptr ? env->GetArrayLength(tiles) / 4 : 0;
    jint *places = tiles != nullptr ? env->GetIntArrayElements(tiles, nullptr) : nullptr;
    renderer.stageControls(env, places, count, left, top, right, bottom);
    if (places != nullptr)
        env->ReleaseIntArrayElements(tiles, places, JNI_ABORT);
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetControlsThumb(JNIEnv *env, jobject thiz, jfloat x, jfloat y, jfloat radius, jfloat alpha, jboolean visible) {
    renderer.setControlsThumb(x, y, radius, alpha, visible);
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeShowControls(JNIEnv *env, jobject thiz, jboolean shown) {
    renderer.showControls(shown);
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeNudgeControls(JNIEnv *env, jobject thiz) {
    renderer.nudgeControls();
}

// A made-up game that presents at [fps] (0 stops it), for trying frame generation without one. Debug builds only call this.
extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetTestSource(JNIEnv *env, jobject thiz, jint fps, jint pattern) {
    renderer.setTestSource(fps, pattern);
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetTestLoad(JNIEnv *env, jobject thiz, jint gpuLoad, jint cpuThreads, jint cpuPercent) {
    renderer.setTestLoad(gpuLoad, cpuThreads, cpuPercent);
}

// The screen's refresh rate changed (the system or the app moved it): frame generation reads it for how many frames the screen can show.
extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetRefreshRate(JNIEnv *env, jobject thiz, jfloat hertz) {
    if (hertz >= 20.0f) xserver.refreshRate = hertz;
}

// The in-game menu is up (true) or gone: while it is, no frames are generated. Safe from any thread.
extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetFrameGenPaused(JNIEnv *env, jobject thiz, jboolean paused) {
    renderer.fgPaused = paused;
}

// In-game recording: the Surface is the input of a MediaCodec video encoder. Blocks until the render thread has done it, so call from a worker thread.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_orion_emu_widget_XServerView_nativeStartRecording(JNIEnv *env, jobject thiz, jobject surface, jint fps) {
    (void) thiz;
    ANativeWindow *encoderWindow = ANativeWindow_fromSurface(env, surface);
    if (!encoderWindow)
        return JNI_FALSE;
    if (directPresenter.isPure()) {
        // Pure DisplayX has no EGL renderer; recording copies frames on one, so bring the lazy EGL renderer up for the
        // duration of the recording (and route DisplayX frames through it). Direct scanout returns after stop.
        recordingActive.store(true);
        displayx_setRecording(true);
        bool started = false;
        {
            std::lock_guard<std::mutex> guard(lifecycleLock);
            directPresenter.release();
            started = ensureEglLocked("recording");
        }
        if (started) {
            renderer.requestRenderer();
            started = renderer.startRecording(encoderWindow, fps);
        } else {
            ANativeWindow_release(encoderWindow);
        }
        if (!started) {
            recordingActive.store(false);
            displayx_setRecording(false);
        }
        __android_log_print(started ? ANDROID_LOG_INFO : ANDROID_LOG_WARN, "DisplayX",
                "Pure DisplayX recording: %s", started ? "using EGL renderer" : "could not start");
        return started ? JNI_TRUE : JNI_FALSE;
    }
    return renderer.startRecording(encoderWindow, fps) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeStopRecording(JNIEnv *env, jobject thiz) {
    (void) env;
    (void) thiz;
    renderer.stopRecording();
    if (recordingActive.exchange(false)) {
        displayx_setRecording(false);
        __android_log_print(ANDROID_LOG_INFO, "DisplayX", "Pure DisplayX recording stopped: returning to direct scanout");
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetRecordingPaused(JNIEnv *env, jobject thiz, jboolean paused) {
    (void) env;
    (void) thiz;
    renderer.setRecordingPaused(paused == JNI_TRUE);
}

// A picture (a direct ByteBuffer of RGBA rows from the top) drawn over the recording; null takes it away.
extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetRecordingOverlay(JNIEnv *env, jobject thiz, jobject pixels, jint width, jint height, jint x, jint y) {
    (void) thiz;
    const uint8_t *data = pixels ? (const uint8_t *) env->GetDirectBufferAddress(pixels) : nullptr;
    if (data && env->GetDirectBufferCapacity(pixels) < (jlong) width * height * 4)
        data = nullptr;
    renderer.setRecordingOverlay(data, width, height, x, y);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_orion_emu_widget_XServerView_nativeScreenshot(JNIEnv *env, jobject thiz, jintArray size) {
    (void) thiz;
    std::vector<uint8_t> pixels;
    int w = 0, h = 0;
    if (!renderer.screenshot(pixels, w, h))
        return nullptr;
    jbyteArray out = env->NewByteArray((jsize) pixels.size());
    if (!out)
        return nullptr;
    env->SetByteArrayRegion(out, 0, (jsize) pixels.size(), (const jbyte *) pixels.data());
    const jint dims[2] = {w, h};
    env->SetIntArrayRegion(size, 0, 2, dims);
    return out;
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeGetGameSize(JNIEnv *env, jobject thiz, jintArray size) {
    (void) thiz;
    int w = 0, h = 0;
    renderer.gameSize(w, h);
    const jint dims[2] = {w, h};
    env->SetIntArrayRegion(size, 0, 2, dims);
}

// Frame generation: on or off, how many frames to show per game frame, and which engine. Safe from any thread.
extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetFrameGen(JNIEnv *env, jobject thiz, jboolean enabled, jint mode, jint multiplier, jint target, jboolean quality, jint cost, jboolean force) {
    renderer.fgMode = mode;
    renderer.fgMultiplier = multiplier;
    renderer.fgTarget = target;
    renderer.fgQuality = quality;
    renderer.fgCost = cost;
    renderer.fgForce = force;
    renderer.fgGuard.cap = 0;       // a new choice starts the guard again
    renderer.fgEnabled = enabled;
    renderer.requestRenderer();
}

// {state (0 off, 1 on but not generating, 2 generating, 3 not available), frames shown per game frame, the game's frame rate, the frame rate shown, GPU ms per generated frame, the engine's cost tier}
extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_orion_emu_widget_XServerView_nativeFrameGenStats(JNIEnv *env, jobject thiz) {
    float values[6] = { (float) renderer.fgState.load(), renderer.fgStatMultiplier.load(), renderer.fgStatGameFps.load(), renderer.fgStatShownFps.load(), renderer.fgStatMs.load(), renderer.fgStatTier.load() };
    jfloatArray result = env->NewFloatArray(6);
    env->SetFloatArrayRegion(result, 0, 6, values);
    return result;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_orion_emu_widget_XServerView_nativeFrameGenReason(JNIEnv *env, jobject thiz) {
    return env->NewStringUTF(renderer.frameGenReason().c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetUnviewableWMClass(JNIEnv *env, jobject thiz, jstring unviewableWMName) {
    const char *chars = env->GetStringUTFChars(unviewableWMName, nullptr);
    std::string str(chars);
    env->ReleaseStringUTFChars(unviewableWMName, chars);
    windowManager.setUnviewableWMClass(str);
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetWindowClassName(JNIEnv *env, jobject thiz, jint id, jstring className) {
    auto window = windowManager.getWindow(id);
    if (!window) 
        return;
    
    const char *chars = env->GetStringUTFChars(className, nullptr);
    std::string str(chars);
    env->ReleaseStringUTFChars(className, chars);
    window->className = str;
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeCreateSurface(JNIEnv *env, jobject thiz, jobject surface) {
    ANativeWindow *window = ANativeWindow_fromSurface(env, surface);
    if (window == nullptr)
        return;
    std::lock_guard<std::mutex> guard(lifecycleLock);
    if (surfaceWindow != nullptr) {
        directPresenter.destroySurface();
        if (rendererStarted && rendererSurfaceAttached) {
            renderer.destroySurface();
            rendererSurfaceAttached = false;
        }
        ANativeWindow_release(surfaceWindow);
    }
    surfaceWindow = window;
    backdropPosted = false;
    cpuApiConnected = false;
    directPresenter.setSurface(window, surfaceWidth, surfaceHeight);
    if (rendererStarted) {
        renderer.createSurface(window);
        rendererSurfaceAttached = true;
    } else if (directPresenter.isPure()) {
        ensureParentBackdropLocked();
        ensureEglForContentLocked();
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeDestroySurface(JNIEnv *env, jobject thiz) {
    std::lock_guard<std::mutex> guard(lifecycleLock);
    directPresenter.destroySurface();
    if (rendererStarted && rendererSurfaceAttached) {
        renderer.destroySurface();
        rendererSurfaceAttached = false;
    }
    if (surfaceWindow != nullptr) {
        ANativeWindow_release(surfaceWindow);
        surfaceWindow = nullptr;
    }
    surfaceWidth = 0;
    surfaceHeight = 0;
    backdropPosted = false;
    cpuApiConnected = false;
    backdropWidth = 0;
    backdropHeight = 0;
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeChangeSurface(JNIEnv *env, jobject thiz, jint width, jint height) {
    std::lock_guard<std::mutex> guard(lifecycleLock);
    surfaceWidth = width;
    surfaceHeight = height;
    if (!rendererStarted && directPresenter.isPure())
        ensureParentBackdropLocked();
    directPresenter.changeSurface(width, height);
    if (rendererStarted && rendererSurfaceAttached)
        renderer.changeSurface(width, height);
    if (!rendererStarted && directPresenter.isPure())
        ensureEglForContentLocked();
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativePause(JNIEnv *env, jobject thiz) {
    std::lock_guard<std::mutex> guard(lifecycleLock);
    directPresenter.setVisible(false);
    if (rendererStarted)
        renderer.pause();
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeResume(JNIEnv *env, jobject thiz) {
    std::lock_guard<std::mutex> guard(lifecycleLock);
    directPresenter.setVisible(true);
    if (rendererStarted)
        renderer.resume();
    else
        ensureEglForContentLocked();
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeStop(JNIEnv *env, jobject thiz) {
    displayx_stop();
    contentEglActive.store(false);
    recordingActive.store(false);
    displayx_setRecording(false);
    {
        std::lock_guard<std::mutex> guard(lifecycleLock);
        directPresenter.destroySurface();
        directPresenter.release();
        directPresenter.clearCursor();
        if (rendererStarted) {
            if (rendererSurfaceAttached) {
                renderer.destroySurface();
                rendererSurfaceAttached = false;
            }
            renderer.stop();
            rendererStarted = false;
        }
        if (surfaceWindow != nullptr) {
            ANativeWindow_release(surfaceWindow);
            surfaceWindow = nullptr;
        }
        surfaceWidth = 0;
        surfaceHeight = 0;
        backdropPosted = false;
        cpuApiConnected = false;
        backdropWidth = 0;
        backdropHeight = 0;
    }
    windowManager.clear();
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeAddDirectContent(JNIEnv *env, jobject thiz, jint windowId, jobject drawableObj, jboolean rgbaHoldsBgr) {
    auto window = windowManager.getWindow(windowId);
    if (!window)
        return;

    if (window->parent)
        window->parent->surface = window.get();

    auto drawable = std::make_unique<struct Drawable>();
    drawable->id = env->GetIntField(drawableObj, cache.drawableID);
    drawable->glTexture = nullptr;
    drawable->width = env->GetShortField(drawableObj, cache.drawableWidth);
    drawable->height = env->GetShortField(drawableObj, cache.drawableHeight);
    drawable->data = nullptr;

    jobject gpuImageObj = env->CallObjectMethod(drawableObj, cache.drawableGetGPUImage);
    drawable->ahb = (AHardwareBuffer *)env->CallLongMethod(gpuImageObj, cache.gpuImageGetAHB);
    drawable->stride = env->CallShortMethod(gpuImageObj, cache.gpuImageGetStride);
    drawable->format = env->GetIntField(gpuImageObj, cache.gpuImageFormat);

    drawable->isDirectContent = true;
    // As in Winlator Mali: whatever wrapper filled the buffer, one declared RGBA is read with red and blue swapped, so colours are right with any of them
    drawable->swapRB = rgbaHoldsBgr && (drawable->format == AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM || drawable->format == AHARDWAREBUFFER_FORMAT_R8G8B8X8_UNORM);

    env->DeleteLocalRef(gpuImageObj);

    Drawable *old = nullptr;
    {
        std::lock_guard<std::mutex> dLock(window->directLock);
        if (window->destroyed)
            return;
        window->externalContent.store(nullptr, std::memory_order_release);
        auto &slot = window->directContents[drawable->id];
        if (slot)
            old = slot.release();
        slot = std::move(drawable);
    }

    if (old) {
        /* an older content with this id: the render thread may still be drawing it, so it is freed there */
        renderer.queueEvent([old] {
            if (old->glTexture != nullptr)
                renderer.destroyTexture(old->glTexture.get());
            delete old;
        });
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeUpdateDirectContent(JNIEnv *env, jclass obj, jint windowId, jint drawableId) {
    auto window = windowManager.getWindow(windowId);
    if (!window)
        return;

    bool found = false;
    {
        std::lock_guard<std::mutex> dLock(window->directLock);
        if (!window->destroyed) {
            auto it = window->directContents.find(drawableId);
            if (it != window->directContents.end() && it->second) {
                window->externalContent.store(it->second.get(), std::memory_order_release);
                found = true;
            }
        }
    }
    if (!found)
        return;

    renderer.markContentUpdate(windowId, true);

    {
        auto lock = windowManager.windowLock.lock();
        if (window->hasSiblings() && !window->isOnTop()) {
            windowManager.changeZOrder(1, window.get(), nullptr);
            renderer.queueEvent([]{ renderer.updateScene(); });
        }
    }

    renderer.requestRenderer();
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeRemoveDirectContent(JNIEnv *env, jclass obj, jint windowId, jint drawableId) {
    auto window = windowManager.getWindow(windowId);
    if (!window)
        return;

    Drawable *old = nullptr;
    {
        std::lock_guard<std::mutex> dLock(window->directLock);
        auto it = window->directContents.find(drawableId);
        if (it == window->directContents.end())
            return;
        old = it->second.release();
        window->directContents.erase(it);
        if (window->externalContent.load(std::memory_order_relaxed) == old)
            window->externalContent.store(nullptr, std::memory_order_release);
    }

    renderer.queueEvent([old] {
        if (old->glTexture != nullptr)
            renderer.destroyTexture(old->glTexture.get());
        delete old;
    });
    renderer.requestRenderer();
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeSetCompositeRedirected(JNIEnv *env, jclass obj, jint windowId, jboolean redirected) {
    auto window = windowManager.getWindow(windowId);
    if (!window) 
        return;
    
    window->compositeRedirected = redirected;
}

extern "C" JNIEXPORT void JNICALL
Java_com_orion_emu_widget_XServerView_nativeCompositeRedirect(JNIEnv *env, jclass obj, jint srcDrawableId, jint dstDrawableId, jshort dstX, jshort dstY) {
    auto srcWindow = windowManager.getWindow(srcDrawableId);
    if (!srcWindow) 
        return;
    
    auto dstWindow = windowManager.getWindow(dstDrawableId);
    if (!dstWindow)
        return;
    
    if (!srcWindow->isAncestorOf(dstWindow.get())) {
        bool positionChanged = false;
        bool zOrderChanged = false;
        std::shared_ptr<Window> sibling = nullptr;
        {
            auto lock = windowManager.windowLock.lock();
            Window *sib = srcWindow->getWindowSibling(dstWindow.get());
            if (!sib)
                return;
            sibling = windowManager.getWindow(sib->id);
            if (!sibling)
                return;

            int posX = dstWindow->x + dstX;
            int posY = dstWindow->y + dstY;

            if (sibling->x != posX || sibling->y != posY) {
                sibling->x = posX;
                sibling->y = posY;
                positionChanged = true;
            }

            if (sibling->z_order <= dstWindow->z_order) {
                windowManager.changeZOrder(1, sibling.get(), dstWindow.get());
                zOrderChanged = true;
            }
        }

        if (positionChanged || zOrderChanged)  {
            renderer.queueEvent([sibling]{ renderer.updateWindowPosition(sibling.get()); });
            renderer.queueEvent([]{ renderer.updateScene(); });
        }
    }
}
