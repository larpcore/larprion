package com.orion.emu.ingame

import com.orion.emu.steam.DockFriends
import com.orion.emu.winhandler.ProcessInfo

/** The input settings of a running game. */
data class Controls(
    val profiles: List<Pair<Int, String>>,
    val profile: Int?,
    val buttonsShown: Boolean,
    val autoHide: Boolean,
    val haptics: Boolean,
    val floatingSticks: Boolean,
    val touchMouse: Boolean,
    val relativeMouse: Boolean,
    /** Whether a controller's buttons (Start and Select held, Home, Back) open this menu. */
    val menuByController: Boolean = true,
    /** Whether the touch buttons step aside while a controller, keyboard or mouse is used. */
    val hideTouchOnExternal: Boolean = true,
    /** What a captured mouse's movement is multiplied by. */
    val mouseSpeed: Float = 1f,
    /** Whether the game's rumble makes this phone vibrate (a controller's own motors are not touched by it). */
    val phoneRumble: Boolean = true,
    /** Whether touch control visuals stay static during input to avoid redraw work. */
    val performanceMode: Boolean = false,
    /** Whether fingers work as on a Windows tablet, in place of a touch layout. */
    val touchscreenMouse: Boolean = false,
)

/** Frame generation. [mode]: 0 automatic (as many as the display can show, up to [multiplier]), 1 fixed multiplier, 2 target frame rate. */
data class FrameGenSettings @JvmOverloads constructor(
    val enabled: Boolean = false,
    val mode: Int = 0,
    val multiplier: Int = 4,
    val target: Int = 60,
    val quality: Boolean = false,
    /** The cost of a generated frame, Balanced engine only: 0 automatic (the app picks and moves it), 1 full, 2 balanced, 3 fast. */
    val cost: Int = 0,
    /** Keep the multiplier or target even when the cost guard finds the GPU too busy for it (the game may stutter or slow down). */
    val force: Boolean = false,
)

/** What frame generation is doing now: [state] 0 off, 1 on but not generating, 2 generating, 3 not available, 4 paused for now: too heavy (see the reason). */
data class FrameGenStats @JvmOverloads constructor(val state: Int, val multiplier: Float, val gameFps: Float, val shownFps: Float, val ms: Float, val tier: Int = 0)

fun interface ProcessListener {
    fun found(processes: List<ProcessInfo>)
}

/** What the game menu can see and change in the running session. The game's activity implements it. */
interface GameSession {
    val sessionTitle: String
    /** What the game's programs print; null when the Wine log is not switched on. */
    val logs: GameLog?
    val pictureInPictureAvailable: Boolean
    /** Whether the game records from the phone's microphone: it is on in the settings and a program of the game has opened a recording. */
    val microphoneAvailable: Boolean
    /** Live: a muted microphone is let go altogether and the game hears silence. */
    var microphoneMuted: Boolean
    /** The old FPS counter was switched on for this container. */
    val hadFpsCounter: Boolean
    /** Whether this game wants Orion's overlay shown; null when it has no wish of its own. */
    val overlayWish: Boolean?

    /** The performance HUD's FPS display shown or not, live: DisplayX direct scanout is only used while it is off. */
    fun setHudFpsShown(shown: Boolean) {}

    /**
     * Whether this game runs on Pure DisplayX: the guest's own buffers are shown as they are, so the upscaler and
     * frame generation have nowhere to work and the HUD's frame rate, frame time and frame graph read the wrong thing.
     */
    val pureDisplayX: Boolean get() = false

    /** Steam friends, for a Steam game; null otherwise. */
    val friends: DockFriends?

    /** Remembers that wish with the game; false where no game is running to remember it for. */
    fun keepOverlayWish(shown: Boolean): Boolean

    fun controls(): Controls
    fun setProfile(id: Int?)
    fun setButtonsShown(shown: Boolean)
    fun setAutoHide(on: Boolean)
    fun setHaptics(on: Boolean)
    fun setPerformanceMode(on: Boolean)
    fun setPhoneRumble(on: Boolean)
    fun setMenuByController(on: Boolean)
    fun setHideTouchOnExternal(on: Boolean)
    fun setMouseSpeed(speed: Float)
    fun setFloatingSticks(on: Boolean)
    fun setTouchscreenMouse(on: Boolean)
    fun setTouchMouse(on: Boolean)
    fun setRelativeMouse(on: Boolean)
    fun editControls()

    /** A game that runs in a window, or changes the resolution, is shown as large as it fits. */
    var followsGame: Boolean
    var stretched: Boolean
    var zoom: Float
    var paused: Boolean

    /** The colour preset shown over the game ("off" for none) and how strongly, in percent. Live, and remembered with the game. */
    var colorPreset: String
    var colorStrength: Int

    /** Upscaler for games shown larger than they render: 0 Snapdragon GSR 1, 1 NVIDIA NIS, 2 AMD FSR 1, 3 off, 4 auto. Live, and remembered with the game. */
    var upscaler: Int
    /** NVIDIA NIS sharpness, in percent. Live, and remembered with the game. */
    var nisSharpness: Int
    /** AMD FSR 1 RCAS sharpness, in hundredths of a stop (0 maximum, 20 FSR default, 100 mildest). Live, and remembered with the game. */
    var fsrSharpness: Int
    /** Snapdragon GSR 1 edge sharpness scale, in percent (100 follows the scale). Live, and remembered with the game. */
    var gsrSharpness: Int
    /** Quality/cost tier for NIS and FSR: 0 fast, 1 balanced, 2 quality. */
    var upscaleQuality: Int
    fun showUpscalerQuality(quality: Int)
    /** Whether windows shown at almost their own size get the light FSR 1 RCAS sharpening. Live, and remembered with the game. */
    var autoSharpen: Boolean

    /** The most frames a second the game may show, 0 for no limit. Live, and remembered with the game. */
    var fpsLimit: Int
    /** The limit the switch goes back to: the last one chosen. */
    val fpsLimitChoice: Int
    fun chooseFpsLimit(framesPerSecond: Int)
    /** What the battery gives, the power preset and the time to play for. */
    val power: PowerGoal

    /** Frame generation, changed live and remembered with the game. Only the in-game menu changes it. */
    var frameGen: FrameGenSettings
    fun frameGenStats(): FrameGenStats
    fun frameGenReason(): String

    fun showKeyboard()
    fun enterPictureInPicture()

    /** In-game video recording (GameRecorder): whether one is going on, and starting or ending it. */
    val recording: Boolean
    fun toggleRecording()
    val recordingPaused: Boolean
    /** Time recorded so far, not counting pauses. */
    val recordingElapsedMs: Long
    fun toggleRecordingPause()
    /** A still of the game, saved to Pictures/Orion. */
    fun takeScreenshot()

    /** Asks Wine for its processes; [listener] is called on the UI thread with the whole list. Null stops listening. */
    fun watchProcesses(listener: ProcessListener?)
    fun refreshProcesses()
    fun bringToFront(process: ProcessInfo)
    fun stopProcess(process: ProcessInfo)
    fun setAffinity(process: ProcessInfo, mask: Int)
    fun run(command: String)

    fun menuOpened()
    fun menuClosed()
    /** The task manager page opened: the game wakes up, so its processes show what they are really doing. */
    fun taskManagerOpen(open: Boolean)
    fun frameGenPageOpen(open: Boolean)
    fun leave()
}
