#pragma once

class EGLRenderer;

// The DisplayX server half: listens on the abstract socket the DisplayX Vulkan layer connects to,
// receives its AHardwareBuffers and hands each presented frame to the renderer as that window's
// external content, so the usual pipeline (upscalers, grading, HUD) draws it. Started from the EGL
// surface when the player chose the DisplayX display server.
bool displayx_start(EGLRenderer *renderer);
void displayx_stop();
/** The player's frame limit (0: none), enforced on present completion like the X11 limiter. */
void displayx_setFpsLimit(int framesPerSecond);
/** Tells the activity a DisplayX frame was handed to the renderer, for the HUD's frame counter. */
void displayx_notifyFrame(int windowId);
/** Called by the renderer after every swap, so a present can finish once its frame was shown. */
void displayx_frameSwapped();
