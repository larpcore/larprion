package com.orion.emu.debug

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import com.orion.emu.core.DisplayConfig
import com.orion.emu.widget.XServerView
import com.orion.emu.xserver.ScreenInfo
import com.orion.emu.xserver.XServer

/**
 * A made-up game for Orion FG on a phone: the real renderer and the real frame generation path, fed by the renderer's test source instead of a
 * Wine game, so the scene's weight, its frame rate and the phone's other load are set from adb. Debug builds only.
 *
 *   adb shell am start -n com.larprion.emu.lab/com.orion.emu.debug.FgBenchActivity --ei fps 30 --ei gpu 40 --es fg 1:0:4:60:0
 *   adb shell am broadcast -a com.larprion.emu.BENCH --ei fps 60 --ei gpu 0 --ei cpu_threads 4 --ei cpu_pct 70 --es fg 0:0:2:60:0
 *
 * extras: fps (game frames a second at most, 0 stops it), pattern (0..3 simple squares, 4 the scene), gpu (extra pixel work, 0 is light; one unit is about
 * 0.65 ms of a Mali-G615 MC2 at 720p), cpu_threads, cpu_pct (how much of each 10 ms they are busy), fg ("enabled:mode:multiplier:target:quality",
 * mode 0 auto, 1 fixed, 2 target; quality 1 is the Quality engine), size ("1280x720", at start only), hz (display rate asked for, at start only).
 */
class FgBenchActivity : Activity() {
    private lateinit var view: XServerView
    private var receiver: BroadcastReceiver? = null
    private var fps = 30
    private var pattern = 4
    private var gpu = 0
    private var cpuThreads = 0
    private var cpuPercent = 50
    private var refresh = 60f

    /** Asked by the renderer (native side) for the display's rate, as XServerDisplayActivity answers it. */
    fun getRefreshRate(): Float = refresh

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_FULLSCREEN)
        // hz: the display's refresh rate to ask for (0 keeps the phone's current one)
        val wanted = intent.getIntExtra("hz", 0)
        if (wanted > 0) window.attributes = window.attributes.apply { preferredRefreshRate = wanted.toFloat() }
        @Suppress("DEPRECATION")
        refresh = if (wanted > 0) wanted.toFloat() else windowManager.defaultDisplay.refreshRate
        if (wanted == 0 && intent.getIntExtra("fastest", 1) != 0) {
            // as XServerDisplayActivity does while frame generation is on: ask for the fastest mode of the current size
            @Suppress("DEPRECATION")
            val screen = windowManager.defaultDisplay
            val current = screen.mode
            screen.supportedModes.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
                .maxByOrNull { it.refreshRate }?.let { best -> window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId } }
        }
        val size = intent.getStringExtra("size") ?: "1280x720"
        val server = XServer(ScreenInfo(size), DisplayConfig.parse(""))
        view = XServerView(this, server)
        view.setCursorVisible(false)
        server.setXServerView(view)
        val root = FrameLayout(this)
        root.addView(view)
        setContentView(root)
        @Suppress("DEPRECATION")
        root.systemUiVisibility = View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        apply(intent)
        receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = apply(intent)
        }
        registerReceiver(receiver, IntentFilter("com.larprion.emu.BENCH"))
    }

    private fun apply(i: Intent) {
        fps = i.getIntExtra("fps", fps)
        pattern = i.getIntExtra("pattern", pattern)
        gpu = i.getIntExtra("gpu", gpu)
        cpuThreads = i.getIntExtra("cpu_threads", cpuThreads)
        cpuPercent = i.getIntExtra("cpu_pct", cpuPercent)
        i.getStringExtra("fg")?.split(":")?.let { fg ->
            runCatching { view.nativeSetFrameGen(fg[0] == "1", fg[1].toInt(), fg[2].toInt(), fg[3].toInt(), fg[4] == "1", fg.getOrNull(5)?.toInt() ?: 0, fg.getOrNull(6) == "1") }
        }
        view.nativeSetTestLoad(gpu, cpuThreads, cpuPercent)
        view.nativeSetTestSource(fps, pattern)
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            @Suppress("DEPRECATION")
            val hertz = windowManager.defaultDisplay.refreshRate
            if (hertz < 20f || hertz == refresh) return
            refresh = hertz
            view.nativeSetRefreshRate(hertz)
            android.util.Log.i("FgBench", "display rate now $hertz Hz")
        }
    }

    override fun onResume() {
        super.onResume()
        (getSystemService(DISPLAY_SERVICE) as DisplayManager).registerDisplayListener(displayListener, null)
        view.onResume()
    }
    override fun onPause() {
        (getSystemService(DISPLAY_SERVICE) as DisplayManager).unregisterDisplayListener(displayListener)
        view.onPause()
        super.onPause()
    }
    override fun onDestroy() {
        receiver?.let { unregisterReceiver(it) }
        view.nativeSetTestSource(0, 0)
        view.nativeSetTestLoad(0, 0, 0)
        view.onDestroy()
        super.onDestroy()
    }
}
