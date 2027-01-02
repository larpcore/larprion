#pragma once

#include <android/hardware_buffer.h>

class DirectPresenter;

// The callbacks the DisplayX server uses when a frame has to go through the EGL renderer: the ordinary DisplayX
// path, and the fallback when Pure DisplayX cannot scan a frame out directly (older Android, an unsupported buffer,
// or a dialog covering the game). Keeping them behind callbacks means displayx_server.cpp has no EGLRenderer
// dependency, and Pure DisplayX can run its whole direct path without an EGL thread or context.
struct DisplayXContentSink {
    void *context = nullptr;
    // Makes sure the renderer has a surface and a running thread to draw through. Returns false if the surface is not
    // ready yet.
    bool (*prepareFallback)(void *context) = nullptr;
    // Takes the guest buffer as the window's external content (ownership of the drawable stays with the sink).
    bool (*setContent)(void *context, uint32_t windowId, int drawableId, AHardwareBuffer *buffer) = nullptr;
    // Shows content this window already has under the id again.
    bool (*touchContent)(void *context, uint32_t windowId, int drawableId) = nullptr;
    void (*removeContent)(void *context, uint32_t windowId, int drawableId) = nullptr;
    // Called when a Pure DisplayX frame has been scanned out directly: a renderer that was only drawing non-DisplayX
    // X11 content (the game's launcher or menu) can now be stopped, since the direct child sits above it.
    void (*directShown)(void *context) = nullptr;
};

// The DisplayX server half: listens on the abstract socket the DisplayX Vulkan layer connects to, receives its
// AHardwareBuffers and shows each presented frame either directly through [presenter] (Pure DisplayX) or through the
// supplied EGL content sink.
bool displayx_start(DirectPresenter *presenter, const DisplayXContentSink &sink);
void displayx_stop();
/** The player's frame limit (0: none), enforced on present completion like the X11 limiter. */
void displayx_setFpsLimit(int framesPerSecond);
/** Kept for the activity's scanout switch; Pure DisplayX decides from the pure flag below. */
void displayx_setScanoutAllowed(bool allowed);
/** Enables the renderer-free direct path (Pure DisplayX). */
void displayx_setPureDisplayX(bool pure);
/** Whether a Pure DisplayX frame is currently being shown through the direct scanout path. */
bool displayx_isDirectShowing();
/** While recording, Pure DisplayX sends frames through the EGL renderer so the recorder can copy them. */
void displayx_setRecording(bool recording);
/**
 * Whether the HUD's frame rate is counted from the presents themselves (Pure DisplayX, where the renderer does not swap
 * for them) rather than from the renderer's swaps, which then only count the pictures the renderer drew.
 */
void displayx_setHudFpsFromPresents(bool fromPresents);
/** Tells the activity a DisplayX frame was handed to the renderer, for the HUD's frame counter. */
void displayx_notifyFrame(int windowId);
/** Called by the renderer after every swap, so a present can finish once its frame was shown. */
void displayx_frameSwapped();
