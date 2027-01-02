package com.orion.emu.ui

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Dp
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** One page, or one dialog, as a controller sees it: where its focus starts. */
class PadScope {
    val whole = FocusRequester()
    var start: FocusRequester? = null
    /** The line last chosen on this page, by its name, and where it is now. */
    var memory: MutableState<String?>? = null
    var back: FocusRequester? = null

    /** The page being shown, as opposed to the one still sliding out. */
    var current by mutableStateOf(true)
    var focused = false
    var onBack = false
    var step: (() -> Unit)? = null

    /** Puts the focus where this page wants it, or on its first thing below the way back. */
    fun enter() {
        val wanted = back ?: start
        wanted?.let { runCatching { it.requestFocus() } }
        if (wanted == null || !focused) {
            runCatching { whole.requestFocus() }
            if (onBack) step?.invoke()
        }
    }
}

val LocalPadScope = compositionLocalOf<PadScope?> { null }

/** A button of the controller with something of its own to do on the page being shown. */
class PadAction(val key: Int, val label: String?, val run: () -> Unit)

/** What the screens know about the controller. */
object Pad {
    /** A controller, not a finger, was used last: the focus is kept visible and the buttons are explained. */
    var active by mutableStateOf(false)
    val actions = mutableStateListOf<PadAction>()
    var page: PadScope? = null
    var anyFocus = false
    var dockFocus = false
    /** Buttons pressed so far: tells whether the focus was moved by hand since a page arrived. */
    var presses = 0
    /** The dock stands at the side, not at the bottom. */
    var dockAside = false

    fun isPadKey(event: KeyEvent) =
        event.isFromSource(InputDevice.SOURCE_GAMEPAD) || event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.isFromSource(InputDevice.SOURCE_DPAD) &&
            !event.isFromSource(InputDevice.SOURCE_KEYBOARD)

    private val steering = setOf(
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_A,
    )

    /** Whether the key is one that moves the focus or presses what has it. */
    fun steers(key: Int) = key in steering

    private var stickCode = 0
    private val stickTimer = Handler(Looper.getMainLooper())
    private var stickRepeat: Runnable? = null

    fun resetStick() {
        stickCode = 0
        stickRepeat?.let { stickTimer.removeCallbacks(it) }
        stickRepeat = null
    }

    /**
     * The left stick as cross keys, for menus. Android makes cross keys of its own out of any joystick motion left
     * unhandled, so every event of a tilted stick is taken here, or one tilt would move two steps. One step per
     * tilt, then a slow repeat while held for as long as [listening] says so. True when the event is dealt with.
     */
    fun stick(event: MotionEvent, listening: () -> Boolean, send: (KeyEvent) -> Unit): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK) && !event.isFromSource(InputDevice.SOURCE_GAMEPAD)) return false
        if (event.actionMasked != MotionEvent.ACTION_MOVE) return false
        // the hat is left to Android, which already turns it into cross keys
        if (kotlin.math.abs(event.getAxisValue(MotionEvent.AXIS_HAT_X)) > 0.5f ||
            kotlin.math.abs(event.getAxisValue(MotionEvent.AXIS_HAT_Y)) > 0.5f
        ) {
            resetStick()
            return false
        }
        val x = event.getAxisValue(MotionEvent.AXIS_X)
        val y = event.getAxisValue(MotionEvent.AXIS_Y)
        val ax = kotlin.math.abs(x)
        val ay = kotlin.math.abs(y)
        val most = maxOf(ax, ay)
        if (most < 0.35f) {
            val held = stickCode != 0
            resetStick()
            return held
        }
        val code = if (ax > ay) {
            if (x > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        } else {
            if (y > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
        }
        if (code == stickCode || most < 0.55f) return true
        resetStick()
        stickCode = code
        val device = event.deviceId
        val source = event.source
        // down and up both: a slider saves its value on the release
        fun press() {
            val now = SystemClock.uptimeMillis()
            send(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0, device, 0, 0, source))
            send(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, 0, device, 0, 0, source))
        }
        val repeat = object : Runnable {
            override fun run() {
                if (stickRepeat !== this) return
                if (!listening() || InputDevice.getDevice(device) == null) {
                    resetStick()
                    return
                }
                press()
                if (stickRepeat === this) stickTimer.postDelayed(this, 350)
            }
        }
        stickRepeat = repeat
        stickTimer.postDelayed(repeat, 350)
        press()
        return true
    }


    /** True when the event is dealt with here. [canGoBack] says whether B has anywhere to lead. */
    fun key(event: KeyEvent, model: LibraryViewModel, canGoBack: Boolean): Boolean {
        if (!isPadKey(event)) return false
        val pressed = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
        val arriving = !active
        if (pressed) presses++
        if (event.action == KeyEvent.ACTION_DOWN) active = true
        val code = event.keyCode
        // the first press, and one with nothing focused, only shows where the focus starts: Android's own choice
        // when the app opens is whatever stands first, which sideways is the dock
        if (code in steering && (arriving || (!anyFocus && !(page?.focused ?: false)))) {
            if (pressed) page?.enter()
            return true
        }
        // the dock lies over the page rather than beside it, so the way from it back into the page is made here
        if (dockFocus && code == if (dockAside) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_UP) {
            if (pressed) page?.enter()
            return true
        }
        val own = actions.lastOrNull { it.key == code }
        if (own != null) {
            if (pressed) own.run()
            return true
        }
        if (model.stack.size == 1 && (code == KeyEvent.KEYCODE_BUTTON_L1 || code == KeyEvent.KEYCODE_BUTTON_R1)) {
            if (pressed) model.tab = (model.tab + if (code == KeyEvent.KEYCODE_BUTTON_L1) -1 else 1).coerceIn(0, 2)
            return true
        }
        // on the first page B has nowhere to lead: leaving Orion is for the system's own gesture
        return code == KeyEvent.KEYCODE_BUTTON_B && !canGoBack
    }
}

/** Wraps a page: while a controller is in use, the focus moves into the page once it has arrived. */
@Composable
fun PadPage(current: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val scope = remember { PadScope() }
    scope.memory = rememberSaveable { mutableStateOf<String?>(null) }
    scope.current = current
    val focus = LocalFocusManager.current
    scope.step = { focus.moveFocus(FocusDirection.Down) }
    SideEffect { if (current) Pad.page = scope }
    DisposableEffect(scope) { onDispose { if (Pad.page === scope) Pad.page = null } }
    Box(modifier.focusRequester(scope.whole).onFocusChanged { scope.focused = it.hasFocus }.focusGroup()) {
        CompositionLocalProvider(LocalPadScope provides scope) { content() }
    }
    LaunchedEffect(current, Pad.active) {
        if (current && Pad.active) {
            // The page it came from is still there until the way over is done, and as it goes Android puts the focus on
            // whatever stands first. Unless it was moved by hand meanwhile, it belongs where this page starts.
            val before = Pad.presses
            delay(480)
            if (Pad.presses == before && (!scope.focused || scope.back != null || scope.start != null || scope.onBack)) scope.enter()
        }
    }
}

/** Marks a line that opens something, so that coming back finds the focus on it again. */
fun Modifier.padReturn(name: String): Modifier = composed {
    val scope = LocalPadScope.current
    if (scope == null || scope.memory?.value != name) return@composed Modifier
    val requester = remember { FocusRequester() }
    DisposableEffect(scope) {
        scope.back = requester
        onDispose { if (scope.back === requester) scope.back = null }
    }
    Modifier.focusRequester(requester)
}

/** A pressable face that opens something and is returned to. */
fun Modifier.padOpens(name: String, onClick: () -> Unit): Modifier = composed {
    val scope = LocalPadScope.current
    padReturn(name).pressable {
        scope?.memory?.value = name
        onClick()
    }
}

/** Marks what a controller starts on, on this page or in this dialog. */
fun Modifier.padStart(here: Boolean = true): Modifier = composed {
    val scope = LocalPadScope.current
    if (!here || scope == null) return@composed Modifier
    val requester = remember { FocusRequester() }
    DisposableEffect(scope) {
        scope.start = requester
        onDispose { if (scope.start === requester) scope.start = null }
    }
    Modifier.focusRequester(requester)
}

/** Down from a button over the page's picture goes to where the page starts, where Android's own search finds nothing. */
fun Modifier.padDown(): Modifier = composed {
    val scope = LocalPadScope.current
    Modifier.focusProperties { scope?.start?.let { down = it } }
}

/** Gives a controller button something to do while this page is shown; with a [label] it is listed among the hints. */
@Composable
fun PadButton(key: Int, label: String? = null, run: () -> Unit) {
    val latest by rememberUpdatedState(run)
    val current = LocalPadScope.current?.current ?: true
    val action = remember(key, label) { PadAction(key, label) { latest() } }
    DisposableEffect(action, current) {
        if (current) Pad.actions.add(action)
        onDispose { Pad.actions.remove(action) }
    }
}

private fun buttonName(key: Int) = when (key) {
    KeyEvent.KEYCODE_BUTTON_X -> "X"
    KeyEvent.KEYCODE_BUTTON_Y -> "Y"
    KeyEvent.KEYCODE_BUTTON_START -> "☰"
    KeyEvent.KEYCODE_BUTTON_L1 -> "LB RB"
    else -> ""
}

/** The height the hints take from the bottom of a page while they are shown. */
val PadRoom: Dp @Composable get() = if (Pad.active) 36.dp else 0.dp

/** What the buttons do here, in one small bar that only a controller brings up. */
@Composable
fun PadHints(model: LibraryViewModel, modifier: Modifier = Modifier) {
    AnimatedVisibility(Pad.active, modifier, enter = fadeIn(), exit = fadeOut()) {
        Row(
            Modifier.clip(CircleShape).background(Color(0xE60B0B0D)).glassEdge(CircleShape).padding(horizontal = 9.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Hint("A", "Select")
            if (model.stack.size > 1) Hint("B", "Back")
            Pad.actions.filter { it.label != null }.distinctBy { it.key }.forEach { Hint(buttonName(it.key), it.label!!) }
            if (model.stack.size == 1) Hint("LB RB", "Tabs")
        }
    }
}

@Composable
private fun Hint(button: String, does: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.height(18.dp).widthIn(min = 18.dp).clip(CircleShape).background(Color(0x38FFFFFF)).padding(horizontal = 5.dp), contentAlignment = Alignment.Center) {
            Text(button, color = Amber, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
        Spacer(Modifier.width(4.dp))
        Text(does, color = OnArt, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}
