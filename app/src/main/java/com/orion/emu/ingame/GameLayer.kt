package com.orion.emu.ingame

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import com.orion.emu.ui.Pad
import com.orion.emu.ui.PadKeyboardDialog
import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.orion.emu.steam.Achievement
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import android.graphics.RectF
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.preference.PreferenceManager
import com.orion.emu.container.Shortcut
import com.orion.emu.hud.GameFrames
import com.orion.emu.hud.HudSettings
import com.orion.emu.hud.PerformanceHud
import com.orion.emu.library.LibraryStore
import com.orion.emu.ui.OrionTheme
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import com.orion.emu.ui.GlassButton
import com.orion.emu.ui.GlassDialog
import com.orion.emu.ui.InkSoft
import java.io.File

/** Keeps taps on a surface from reaching what lies behind it. */
fun Modifier.swallowTaps(): Modifier = pointerInput(Unit) { detectTapGestures { } }

/**
 * Everything Orion draws over a running game: the loading screen, the game menu and the performance display. The two
 * screens live in one Compose view that is gone while neither is up, so that every touch goes to the game.
 */
class GameLayer(private val activity: AppCompatActivity, private val view: ComposeView, private val session: GameSession) {

    val hud = PerformanceHud(activity)
    val frames = GameFrames(hud.frames)

    private val main = Handler(Looper.getMainLooper())
    private val preferences = PreferenceManager.getDefaultSharedPreferences(activity)

    private var launch by mutableStateOf<Launch?>(null)
    // kept while the screen fades out
    private var lastLaunch: Launch? = null
    private val launchShown = MutableTransitionState(false)
    private val menuShown = MutableTransitionState(false)
    private var page by mutableStateOf(Page.MAIN)
    private var settings by mutableStateOf<HudSettings?>(null)
    private var hudAt by mutableStateOf<RectF?>(null)
    private var news by mutableStateOf<News?>(null)
    private val newsShown = MutableTransitionState(false)
    private val waiting = ArrayDeque<News>()
    private class Message(val title: String, val text: String, val button: String, val done: () -> Unit)
    private var message by mutableStateOf<Message?>(null)
    private var padKeyboard by mutableStateOf(false)
    private var newsApp = 0

    val menuOpen: Boolean get() = menuShown.targetState

    private val menuPad = MenuPad()

    init {
        val root = activity.window.decorView
        root.setViewTreeLifecycleOwner(activity)
        root.setViewTreeViewModelStoreOwner(activity)
        root.setViewTreeSavedStateRegistryOwner(activity)
        view.visibility = View.GONE
        view.isFocusable = true
        // keys go to the menu even when it was opened while the screen was being touched
        view.isFocusableInTouchMode = true
        view.setContent { OrionTheme { Content() } }
        hud.covers = { hudAt = it }
    }

    /** Applies the chosen look to the performance display; called once the session knows its container. */
    fun startHud() {
        settings = HudSettings.load(preferences, session.hadFpsCounter).wished(session.overlayWish, preferences).also { it.applyTo(hud) }
        session.setHudFpsShown(settings?.style != PerformanceHud.Style.OFF)
    }

    private fun changeHud(next: HudSettings) {
        settings = next
        if (session.keepOverlayWish(next.style != PerformanceHud.Style.OFF)) next.keepLook(preferences) else next.save(preferences)
        next.applyTo(hud)
        session.setHudFpsShown(next.style != PerformanceHud.Style.OFF)
    }

    /** The loading screen for a game, with its pictures from the library; a container started by itself has none. */
    fun showLaunch(shortcut: Shortcut?, title: String, status: String) {
        val id = shortcut?.getExtra("uuid").orEmpty()
        val store = LibraryStore(File(activity.filesDir, "library"))
        fun art(kind: LibraryStore.Art) = if (id.isEmpty()) null else store.art(id, kind)
        val hero = art(LibraryStore.Art.HERO) ?: art(LibraryStore.Art.WIDE) ?: art(LibraryStore.Art.COVER)
        show(Launch(shortcut?.name ?: title, hero, art(LibraryStore.Art.LOGO), status))
    }

    /** The same screen with another message, as when the game is closing. */
    fun showClosing(status: String) = onMain {
        closeMenu()
        show((launch ?: lastLaunch ?: Launch(session.sessionTitle, null, null, status)).copy(status = status))
    }

    private fun show(next: Launch) = onMain {
        launch = next
        lastLaunch = next
        view.visibility = View.VISIBLE
        launchShown.targetState = true
    }

    /** Something the game cannot go on without, in a pane of glass; [done] runs when its button is pressed. */
    fun showMessage(title: String, text: String, button: String, done: () -> Unit) = onMain {
        closeMenu()
        message = Message(title, text, button, done)
        view.visibility = View.VISIBLE
    }

    fun launchStatus(status: String) = onMain { launch?.let { show(it.copy(status = status)) } }

    fun hideLaunch() = onMain {
        launch = null
        launchShown.targetState = false
    }

    fun openMenu() {
        if (menuOpen) return
        page = Page.MAIN
        menuPad.chosen.value = null
        menuPad.displayChosen.value = null
        view.visibility = View.VISIBLE
        menuShown.targetState = true
        view.requestFocus()
        session.menuOpened()
    }

    fun closeMenu() {
        if (!menuOpen) return
        menuShown.targetState = false
        session.menuClosed()
    }

    /** The controller's keyboard over the game: its keys go to the game as ordinary pressed keys. */
    fun showPadKeyboard() = onMain {
        padKeyboard = true
        view.visibility = View.VISIBLE
    }

    private fun sendPadKey(code: Int, shift: Boolean = false) {
        val now = SystemClock.uptimeMillis()
        val meta = if (shift) KeyEvent.META_SHIFT_ON else 0
        activity.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta, -1, 0, 0, InputDevice.SOURCE_KEYBOARD))
        activity.dispatchKeyEvent(KeyEvent(now, now + 1, KeyEvent.ACTION_UP, code, 0, meta, -1, 0, 0, InputDevice.SOURCE_KEYBOARD))
    }

    private fun sendPadChar(c: Char) {
        when (c) {
            in 'a'..'z' -> sendPadKey(KeyEvent.KEYCODE_A + (c - 'a'))
            in 'A'..'Z' -> sendPadKey(KeyEvent.KEYCODE_A + (c - 'A'), shift = true)
            in '0'..'9' -> sendPadKey(KeyEvent.KEYCODE_0 + (c - '0'))
            ' ' -> sendPadKey(KeyEvent.KEYCODE_SPACE)
            ',' -> sendPadKey(KeyEvent.KEYCODE_COMMA)
            '.' -> sendPadKey(KeyEvent.KEYCODE_PERIOD)
            '-' -> sendPadKey(KeyEvent.KEYCODE_MINUS)
            '_' -> sendPadKey(KeyEvent.KEYCODE_MINUS, shift = true)
            '/' -> sendPadKey(KeyEvent.KEYCODE_SLASH)
            '@' -> sendPadKey(KeyEvent.KEYCODE_AT)
            ':' -> sendPadKey(KeyEvent.KEYCODE_SEMICOLON, shift = true)
            '\'' -> sendPadKey(KeyEvent.KEYCODE_APOSTROPHE)
        }
    }

    /** The back key: leaves a page, closes the menu, or opens it. */
    fun back() {
        when {
            !menuOpen -> openMenu()
            page != Page.MAIN -> page = Page.MAIN
            else -> closeMenu()
        }
    }

    /** A controller's button while the menu is up; true when it is dealt with here. */
    fun padKey(event: KeyEvent): Boolean {
        // a keyboard steers the menu too: its arrows, Enter and Esc mean the same as the pad's
        val translated = translateKeyboard(event)
        if (!Pad.isPadKey(translated)) return false
        if (translated.action == KeyEvent.ACTION_DOWN) Pad.active = true
        // with nothing focused, the first press only shows where the focus starts
        val scope = menuPad.page
        if (scope != null && !scope.focused && Pad.steers(translated.keyCode)) {
            if (translated.action == KeyEvent.ACTION_DOWN && translated.repeatCount == 0) scope.enter()
            return true
        }
        // Select and Start do nothing here by themselves: Android would take an unused Start for a press of what has the
        // focus, and the two held together are on their way to closing the menu
        if (translated.keyCode == KeyEvent.KEYCODE_BUTTON_SELECT || translated.keyCode == KeyEvent.KEYCODE_BUTTON_START) return true
        if (translated.keyCode != KeyEvent.KEYCODE_BUTTON_A) return false
        // Handed on as the centre of the cross. Android would make that of an unused A itself, but takes it back as soon
        // as the button repeats, and holding the button is how one leaves the game.
        view.dispatchKeyEvent(
            KeyEvent(
                translated.downTime, translated.eventTime, translated.action, KeyEvent.KEYCODE_DPAD_CENTER, translated.repeatCount,
                translated.metaState, translated.deviceId, translated.scanCode, translated.flags, translated.source,
            ),
        )
        return true

    }

    /** A keyboard's arrows, Enter and Esc stand in for the pad's cross and B, so the menu answers both the same. */
    private fun translateKeyboard(event: KeyEvent): KeyEvent {
        if (!event.isFromSource(android.view.InputDevice.SOURCE_KEYBOARD)) return event
        val code = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER -> event.keyCode
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> KeyEvent.KEYCODE_DPAD_CENTER
            KeyEvent.KEYCODE_ESCAPE -> KeyEvent.KEYCODE_BUTTON_B
            else -> return event
        }
        return KeyEvent(
            event.downTime, event.eventTime, event.action, code, event.repeatCount,
            event.metaState, event.deviceId, event.scanCode, event.flags,
            android.view.InputDevice.SOURCE_GAMEPAD,
        )
    }

    /** Shows an achievement as it unlocks; one at a time, and no touch is taken from the game. */
    fun achieved(appId: Int, achievement: Achievement, picture: Bitmap?) = onMain {
        newsApp = appId
        waiting.addLast(News(achievement, picture?.asImageBitmap()))
        if (!newsShown.targetState) tell()
    }

    /** A short word in the same place and glass, for something that happened outside the game, such as a controller being plugged. */
    fun notice(title: String, text: String) = onMain {
        waiting.addLast(News(null, null, title, text))
        if (!newsShown.targetState) tell()
    }

    /** An achievement, or else a notice of [title] and [text]. */
    private class News(val achievement: Achievement?, val picture: ImageBitmap?, val title: String = "", val text: String = "")

    private fun tell() {
        val next = waiting.removeFirstOrNull() ?: return
        news = next
        view.visibility = View.VISIBLE
        newsShown.targetState = true
        main.postDelayed({
            newsShown.targetState = false
            main.postDelayed(::tell, 500)
        }, if (next.achievement != null) NEWS_MS else NOTICE_MS)
    }

    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post(action)
    }

    /**
     * Room for the performance display where the menu would lie over it, so that changes to it are seen as they are
     * made: below a flat one, beside a tall one.
     */
    @Composable
    private fun clearOfHud(at: RectF?): Modifier {
        if (at == null) return Modifier
        val density = LocalDensity.current
        return with(density) {
            when {
                at.left > MENU_REACH.dp.toPx() || at.top > view.height / 3f -> Modifier
                at.bottom <= LOW.dp.toPx() -> Modifier.padding(top = (at.bottom.toDp() - 4.dp).coerceAtLeast(0.dp))
                else -> Modifier.padding(start = at.right.toDp())
            }
        }
    }

    @Composable
    private fun Content() {
        val idle = !launchShown.currentState && !launchShown.targetState && !menuShown.currentState && !menuShown.targetState &&
            !newsShown.currentState && !newsShown.targetState && message == null && !padKeyboard
        LaunchedEffect(idle) { if (idle && launch == null) view.visibility = View.GONE }
        Box(Modifier.fillMaxSize()) {
            AnimatedVisibility(launchShown, enter = fadeIn(tween(180)), exit = fadeOut(tween(450))) {
                lastLaunch?.let { shown -> LaunchScreen(launch ?: shown, onMenu = ::openMenu) }
            }
            AnimatedVisibility(
                newsShown, Modifier.align(Alignment.BottomCenter),
                enter = fadeIn(tween(200)) + slideInVertically(spring(0.8f, Spring.StiffnessMediumLow)) { it } +
                    scaleIn(initialScale = 0.94f, animationSpec = spring(0.82f, Spring.StiffnessMedium)),
                exit = fadeOut(tween(220)) + slideOutVertically(tween(280)) { it } + scaleOut(targetScale = 0.96f, animationSpec = tween(220)),
            ) {
                news?.let { shown ->
                    val achievement = shown.achievement
                    if (achievement != null) AchievementNews(newsApp, achievement, shown.picture) else Notice(shown.title, shown.text)
                }
            }
            AnimatedVisibility(menuShown, enter = fadeIn(tween(180)), exit = fadeOut(tween(150))) {
                Box(Modifier.fillMaxSize().background(Color(0x1F000000)).pointerInput(Unit) { detectTapGestures { closeMenu() } })
            }
            AnimatedVisibility(
                menuShown, Modifier.align(Alignment.TopStart),
                enter = fadeIn(tween(150)) + scaleIn(spring(0.8f, Spring.StiffnessMediumLow), 0.88f, TransformOrigin(0f, 0f)),
                exit = fadeOut(tween(120)) + scaleOut(tween(150), 0.94f, TransformOrigin(0f, 0f)),
            ) {
                val current = settings ?: remember { HudSettings.load(preferences, session.hadFpsCounter) }
                GameMenu(session, page, current, MenuActions(close = ::closeMenu, open = { page = it }, hud = ::changeHud), menuPad, clearOfHud(hudAt))
            }
        }
        if (padKeyboard) PadKeyboardDialog(
            onInput = { text -> text.forEach(::sendPadChar) },
            onBackspace = { sendPadKey(KeyEvent.KEYCODE_DEL) },
            onClose = { padKeyboard = false },
            onDone = { sendPadKey(KeyEvent.KEYCODE_ENTER); padKeyboard = false },
        )
        message?.let { shown ->
            GlassDialog(shown.title, onDismiss = {}) {
                Text(shown.text, Modifier.padding(horizontal = 8.dp), color = InkSoft, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(14.dp))
                GlassButton(shown.button, Modifier.fillMaxWidth()) {
                    message = null
                    shown.done()
                }
            }
        }
    }

    private companion object {
        /** In dp: how far right the menu reaches, and the deepest display it still fits under. */
        const val MENU_REACH = 360
        const val LOW = 90
        const val NEWS_MS = 5_500L
        const val NOTICE_MS = 3_000L
    }
}
