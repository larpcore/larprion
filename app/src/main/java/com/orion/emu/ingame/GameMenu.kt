package com.orion.emu.ingame

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import kotlinx.coroutines.flow.filter
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.SideEffect
import com.orion.emu.ui.LocalPadScope
import com.orion.emu.ui.Pad
import com.orion.emu.ui.PadScope
import com.orion.emu.ui.padReturn
import com.orion.emu.ui.padStart
import androidx.compose.ui.graphics.ImageBitmap
import com.orion.emu.ui.LocalBare
import com.orion.emu.ui.LocalTheme
import com.orion.emu.hud.DeviceReadings
import java.util.Locale
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.key
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.widthIn
import com.orion.emu.steam.Achievement
import com.orion.emu.ui.AchievementIcon
import com.orion.emu.ui.GlassSlider
import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.orion.emu.hud.HudItem
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.orion.emu.core.StringUtils
import com.orion.emu.hud.HudSettings
import com.orion.emu.hud.PerformanceHud
import com.orion.emu.ui.Amber
import com.orion.emu.ui.AmberDeep
import androidx.compose.ui.graphics.toArgb
import com.orion.emu.ui.Danger
import com.orion.emu.ui.GlassButton
import com.orion.emu.ui.GlassField
import com.orion.emu.ui.Icons
import com.orion.emu.ui.Ink
import com.orion.emu.ui.InkFaint
import com.orion.emu.ui.InkSoft
import com.orion.emu.ui.RoundButton
import com.orion.emu.ui.Segmented
import com.orion.emu.ui.SettingRow
import com.orion.emu.ui.SettingsGroup
import com.orion.emu.ui.Toggle
import com.orion.emu.ui.pressable
import com.orion.emu.winhandler.ProcessInfo
import kotlinx.coroutines.delay

/** A page that has a [parent] goes back to it, the others to the main page. */
enum class Page(val title: String, val parent: Page? = null) {
    MAIN(""), CONTROLS("Input controls"), HUD("Orion HUD"), SCREEN("Display"), COLOUR("Colour", SCREEN), FRAMES("Frame rate", SCREEN), UPSCALER("Upscaler", SCREEN), POWER("Power", SCREEN), FRAMEGEN("Orion FG", SCREEN), TASKS("Task Manager"), FRIENDS("Friends"), LOGS("Logs")
}

/** What the menu asks of the layer that holds it. */
class MenuActions(
    val close: () -> Unit,
    val open: (Page) -> Unit,
    val hud: (HudSettings) -> Unit,
)

/** What the menu keeps for a controller from page to page. */
class MenuPad {
    var page: PadScope? = null
    /** The tile that opened the page last looked at. */
    val chosen = mutableStateOf<String?>(null)
    /** The same for the display page, which has pages under it. */
    val displayChosen = mutableStateOf<String?>(null)
}

/** The menu over a running game: a small pane of the controls' glass in the upper left corner, the game seen around and through it. */
@Composable
fun GameMenu(session: GameSession, page: Page, hud: HudSettings, actions: MenuActions, pad: MenuPad, modifier: Modifier = Modifier) {
    // each page is a page of its own to a controller; the first one remembers which tile led away from it
    val scope = remember(page) { PadScope().also { it.memory = when (page) { Page.MAIN -> pad.chosen; Page.SCREEN -> pad.displayChosen; else -> null } } }
    SideEffect { pad.page = scope }
    // a game takes the microphone only when it first needs it, which may be while the menu is open
    val microphone by produceState(session.microphoneAvailable) {
        while (true) {
            value = session.microphoneAvailable
            delay(1_000)
        }
    }
    LaunchedEffect(scope) {
        delay(60)
        // the list of programs arrives a little later, and its page takes the focus then
        // a finger needs no focus, and the first thing to take it may be a text field, which would raise the keyboard
        if (page != Page.TASKS && Pad.active) scope.enter()
    }
    Column(
        modifier.windowInsetsPadding(WindowInsets.displayCutout).padding(10.dp)
            .width(if (page != Page.MAIN) 328.dp else if (columns(session, microphone) == 4) 296.dp else 340.dp)
            .menuPanel(28.dp)
            // taps on the panel itself must not reach the scrim behind it, which closes the menu
            .swallowTaps()
            .onFocusChanged { scope.focused = it.hasFocus }
            .padding(horizontal = 14.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            AnimatedContent(
                targetState = page != Page.MAIN,
                transitionSpec = {
                    (fadeIn(tween(150)) + scaleIn(initialScale = 0.8f, animationSpec = spring(0.82f, Spring.StiffnessMedium))) togetherWith
                        (fadeOut(tween(100)) + scaleOut(targetScale = 0.8f, animationSpec = tween(110)))
                },
                label = "menu_back",
            ) { nested ->
                if (nested) {
                    RoundButton(Icons.Back, "Back", size = 32.dp, onArt = true) { actions.open(page.parent ?: Page.MAIN) }
                    Spacer(Modifier.width(10.dp))
                } else Spacer(Modifier.width(6.dp))
            }
            AnimatedContent(
                targetState = if (page == Page.MAIN) session.sessionTitle else page.title,
                modifier = Modifier.weight(1f),
                transitionSpec = {
                    (slideInHorizontally(spring(0.88f, Spring.StiffnessMediumLow)) { it / 6 } + fadeIn(tween(170))) togetherWith
                        (slideOutHorizontally(spring(0.88f, Spring.StiffnessMediumLow)) { -it / 8 } + fadeOut(tween(120)))
                },
                label = "menu_title",
            ) { title ->
                Text(
                    title, Modifier.fillMaxWidth(),
                    color = if (LocalTheme.current.customHeadingColor) Color(LocalTheme.current.headingColor) else MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            RoundButton(Icons.Close, "Back to the game", size = 32.dp, onArt = true) { actions.close() }
        }
        CompositionLocalProvider(LocalBare provides true, LocalPadScope provides scope) {
            val scroll = rememberScrollState()
            Column(
                // the ring around what has the focus is drawn on its edge, which at the top and bottom needs room
                Modifier.weight(1f, fill = false).fillMaxWidth().fadingEnds(scroll).verticalScroll(scroll).padding(vertical = 2.dp).focusRequester(scope.whole).focusGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AnimatedContent(
                    targetState = page,
                    modifier = Modifier.fillMaxWidth(),
                    transitionSpec = {
                        val goingBack = targetState.parent == initialState || targetState == Page.MAIN
                        val travel = if (goingBack) -1 else 1
                        (slideInHorizontally(spring(0.88f, Spring.StiffnessMediumLow)) { travel * it / 9 } + fadeIn(tween(190))) togetherWith
                            (slideOutHorizontally(spring(0.88f, Spring.StiffnessMediumLow)) { -travel * it / 14 } + fadeOut(tween(130)))
                    },
                    label = "menu_page",
                ) { shown ->
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        when (shown) {
                            Page.MAIN -> MainPage(session, microphone, actions)
                            Page.CONTROLS -> ControlsPage(session, actions)
                            Page.HUD -> HudPage(hud, actions, session.pureDisplayX)
                            Page.SCREEN -> ScreenPage(session, actions)
                            Page.COLOUR -> ColourPage(session)
                            Page.FRAMES -> FramesPage(session)
                            Page.UPSCALER -> UpscalerPage(session)
                            Page.POWER -> PowerPage(session)
                            Page.FRAMEGEN -> FrameGenPage(session)
                            Page.TASKS -> {
                                LaunchedEffect(Unit) { session.taskManagerOpen(true) }
                                DisposableEffect(Unit) { onDispose { session.taskManagerOpen(false) } }
                                TasksPage(session, actions)
                            }
                            Page.FRIENDS -> session.friends?.let { FriendsPage(it) }
                            Page.LOGS -> session.logs?.let { LogsPage(it) }
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
            }
        }
    }
}

/** The word that an achievement unlocked, on the same glass, low in the middle of the screen. */
@Composable
fun AchievementNews(appId: Int, achievement: Achievement, picture: ImageBitmap?) {
    Row(Modifier.padding(bottom = 14.dp).widthIn(max = 380.dp).menuPanel(24.dp).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        AchievementIcon(appId, achievement, Modifier.size(46.dp), picture)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.padding(end = 10.dp)) {
            Text("Achievement unlocked", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            Text(achievement.name, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (achievement.description.isNotEmpty()) {
                Text(achievement.description, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** A short notice on the same Material surface as the achievement one: [title] over [text]. */
@Composable
fun Notice(title: String, text: String) {
    Column(Modifier.padding(bottom = 14.dp).widthIn(max = 380.dp).menuPanel(24.dp).padding(horizontal = 18.dp, vertical = 12.dp)) {
        Text(title, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
        Text(text, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

internal const val MENU_BACKING = 0.62f

/** Lines fade out at an end beyond which there are more, instead of being cut through. */
private fun Modifier.fadingEnds(scroll: ScrollState): Modifier = graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    .drawWithContent {
        drawContent()
        val reach = 22.dp.toPx().coerceAtMost(size.height / 3)
        if (scroll.canScrollBackward) drawRect(
            Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = 0f, endY = reach),
            size = Size(size.width, reach), blendMode = BlendMode.DstIn,
        )
        if (scroll.canScrollForward) drawRect(
            Brush.verticalGradient(0f to Color.Black, 1f to Color.Transparent, startY = size.height - reach, endY = size.height),
            topLeft = Offset(0f, size.height - reach), size = Size(size.width, reach), blendMode = BlendMode.DstIn,
        )
    }

/** A Material 3 tonal panel used by the in-game menu, achievement notices and the controls editor. */
@Composable
internal fun Modifier.menuPanel(radius: Dp = 24.dp): Modifier {
    val shape = RoundedCornerShape(radius)
    val fill = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = LocalTheme.current.cardOpacity.coerceIn(0.2f, 1f))
    return clip(shape)
        .background(fill)
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
}

/** Compatibility name the controls editor still uses: the same Material 3 tonal pane. */
@Composable
internal fun Modifier.madeira(radius: Dp, backing: Float): Modifier = menuPanel(radius)

/** Four tiles to a row while two rows hold them all, else five: the menu stays low over the game. */
private fun columns(session: GameSession, microphone: Boolean): Int {
    val tiles = 9 + listOf(session.friends != null, session.pictureInPictureAvailable, session.logs != null, microphone).count { it }
    return if (tiles <= 8) 4 else 5
}

@Composable
private fun ColumnScope.MainPage(session: GameSession, microphone: Boolean, actions: MenuActions) {
    val scope = LocalPadScope.current
    fun open(page: Page) {
        scope?.memory?.value = page.name
        actions.open(page)
    }
    var paused by remember { mutableStateOf(session.paused) }
    var muted by remember { mutableStateOf(session.microphoneMuted) }

    val tiles = buildList<@Composable (Modifier) -> Unit> {
        add { Tile(Icons.Keyboard, "Keyboard", it.padStart()) { actions.close(); session.showKeyboard() } }
        add { Tile(Icons.Gamepad, "Input controls", it.padReturn(Page.CONTROLS.name)) { open(Page.CONTROLS) } }
        add { Tile(Icons.Speed, "HUD", it.padReturn(Page.HUD.name)) { open(Page.HUD) } }
        add { Tile(Icons.Screen, "Display", it.padReturn(Page.SCREEN.name)) { open(Page.SCREEN) } }
        add { Tile(Icons.Tasks, "Task Manager", it.padReturn(Page.TASKS.name)) { open(Page.TASKS) } }
        if (session.friends != null) add { Tile(Icons.People, "Friends", it.padReturn(Page.FRIENDS.name)) { open(Page.FRIENDS) } }
        add {
            Tile(if (paused) Icons.Play else Icons.Pause, if (paused) "Resume game" else "Pause game", it, on = paused) {
                paused = !paused
                session.paused = paused
            }
        }
        if (microphone) {
            add {
                Tile(if (muted) Icons.MicOff else Icons.Mic, if (muted) "Mic off" else "Mic on", it, on = muted) {
                    muted = !muted
                    session.microphoneMuted = muted
                }
            }
        }
        if (session.pictureInPictureAvailable) add { Tile(Icons.Window, "Picture in picture", it) { actions.close(); session.enterPictureInPicture() } }
        if (session.logs != null) add { Tile(Icons.Log, "Logs", it.padReturn(Page.LOGS.name)) { open(Page.LOGS) } }
        add { Tile(Icons.Picture, "Screenshot", it) { actions.close(); session.takeScreenshot() } }
        add { Tile(Icons.Record, if (session.recording) "Stop recording" else "Record", it, on = session.recording) { actions.close(); session.toggleRecording() } }
        add { HoldTile(Icons.Power, "Hold to exit", it) { session.leave() } }
    }
    val columns = columns(session, microphone)
    tiles.chunked(columns).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            row.forEach { tile -> tile(Modifier.weight(1f)) }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/**
 * A tile that has to be held, by a finger or a gamepad's button, while a ring closes around it: a stray tap does
 * nothing. The time is counted by the frames, so that a phone with animations switched off still makes one wait.
 */
@Composable
private fun HoldTile(icon: ImageVector, label: String, modifier: Modifier, done: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val held by source.collectIsPressedAsState()
    var closed by remember { mutableFloatStateOf(0f) }
    val buzz = LocalHapticFeedback.current
    val finish by rememberUpdatedState(done)
    LaunchedEffect(held) {
        closed = 0f
        if (!held) return@LaunchedEffect
        val start = withFrameMillis { it }
        while (closed < 1f) closed = withFrameMillis { ((it - start) / HOLD_MS).coerceAtMost(1f) }
        buzz.performHapticFeedback(HapticFeedbackType.LongPress)
        finish()
    }
    Tile(icon, label, modifier, on = closed > 0f, danger = true, source = source, ring = closed) {}
}

private const val HOLD_MS = 1_000f

@Composable
private fun Tile(
    icon: ImageVector, label: String, modifier: Modifier, on: Boolean = false, danger: Boolean = false,
    source: MutableInteractionSource? = null, ring: Float = 0f, onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val container = when {
        on -> if (danger) scheme.errorContainer else scheme.primaryContainer
        else -> scheme.surfaceContainerHighest
    }
    val content = when {
        on -> if (danger) scheme.onErrorContainer else scheme.onPrimaryContainer
        danger -> scheme.error
        else -> scheme.onSurfaceVariant
    }
    Column(modifier.pressable(scale = 0.94f, source = source, onClick = onClick).padding(vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val face = Modifier.size(46.dp).clip(CircleShape).background(container)
            .then(if (on) Modifier.border(1.dp, if (danger) scheme.error else scheme.primary, CircleShape) else Modifier)
            .drawWithContent {
                drawContent()
                if (ring > 0f) {
                    val line = 3.dp.toPx()
                    drawArc(
                        scheme.error, -90f, 360f * ring, useCenter = false, topLeft = Offset(line / 2, line / 2),
                        size = Size(size.width - line, size.height - line), style = Stroke(line, cap = StrokeCap.Round),
                    )
                }
            }
        Box(face, contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(22.dp), tint = content)
        }
        Spacer(Modifier.height(5.dp))
        Text(
            label, color = if (danger) scheme.error else scheme.onSurface, style = MaterialTheme.typography.labelSmall.copy(lineHeight = 13.sp),
            textAlign = TextAlign.Center, minLines = 2, maxLines = 2,
        )
    }
}

@Composable
private fun SwitchRow(title: String, icon: ImageVector, checked: Boolean, detail: String? = null, change: (Boolean) -> Unit) {
    SettingRow(title, detail = detail, icon = icon, onClick = { change(!checked) }, trailing = { Toggle(checked, onChange = change) })
}

@Composable
private fun ControlsPage(session: GameSession, actions: MenuActions) {
    var version by remember { mutableIntStateOf(0) }
    val controls = remember(version) { session.controls() }
    val pure = session.pureDisplayX
    fun then(change: () -> Unit) {
        change()
        version++
    }
    if (pure) Text(
        "Pure DisplayX is on: touch controls still work, but they are not drawn over the game and the layout cannot be edited here.",
        color = InkSoft, style = MaterialTheme.typography.bodySmall,
    )
    SettingsGroup("Touch layout") {
        val mouseRow: @Composable () -> Unit = {
            SettingRow(
                "Touchscreen mouse", detail = "Tap, hold, drag and pinch as on a Windows tablet", icon = Icons.Pointer,
                onClick = { then { session.setTouchscreenMouse(true) } },
                trailing = { if (controls.touchscreenMouse) Icon(Icons.Check, "Chosen", Modifier.size(20.dp), tint = Amber) },
            )
        }
        (listOf<Pair<Int?, String>>(null to "Off") + controls.profiles).forEach { (id, name) ->
            SettingRow(name, onClick = { then { session.setProfile(id) } }, trailing = {
                if (controls.profile == id && !controls.touchscreenMouse) Icon(Icons.Check, "Chosen", Modifier.size(20.dp), tint = Amber)
            }, icon = Icons.Pad)
            if (name == "Virtual Gamepad") mouseRow()
        }
        // without that layout the row still has a place
        if (controls.profiles.none { it.second == "Virtual Gamepad" }) mouseRow()
        if (controls.profile != null) SettingRow("Edit this layout", icon = Icons.Pencil, enabled = !pure, detail = if (pure) "Pure DisplayX does not draw the controls, so the layout cannot be edited here" else null, onClick = {
            if (!pure) {
                actions.close()
                session.editControls()
            }
        })
    }
    SettingsGroup("Touch") {
        if (controls.profile != null) {
            SwitchRow("Show buttons", Icons.Eye, controls.buttonsShown, detail = if (pure) "Touch controls are not drawn in Pure DisplayX" else null) { then { session.setButtonsShown(it) } }
            SwitchRow(
                "Performance mode", Icons.Gauge, controls.performanceMode,
                detail = "Keeps controls visible without updating their visuals while pressed or moving. Touch input still works.",
            ) { then { session.setPerformanceMode(it) } }
            SwitchRow("Hide when not touched", Icons.EyeOff, controls.autoHide) { then { session.setAutoHide(it) } }
            SwitchRow("Vibrate on press", Icons.Vibrate, controls.haptics) { then { session.setHaptics(it) } }
            SwitchRow("Floating sticks", Icons.Stick, controls.floatingSticks) { then { session.setFloatingSticks(it) } }
        }
        SwitchRow("Game vibration", Icons.Vibrate, controls.phoneRumble, detail = "The game's rumble, felt through this phone") { then { session.setPhoneRumble(it) } }
        // the touchscreen mouse decides these two itself while it is on
        if (!controls.touchscreenMouse) {
            SwitchRow("Touch moves the mouse", Icons.Pointer, controls.touchMouse) { then { session.setTouchMouse(it) } }
            SwitchRow("Relative mouse", Icons.Mouse, controls.relativeMouse, detail = "For games that turn the camera with the mouse") { then { session.setRelativeMouse(it) } }
        }
    }
    SettingsGroup("Controller, keyboard and mouse") {
        SwitchRow(
            "Hide touch buttons while these are used", Icons.EyeOff, controls.hideTouchOnExternal,
            detail = "Nothing is drawn or kept up to date for them; touching the screen brings them back.",
        ) { then { session.setHideTouchOnExternal(it) } }
        LabelledSlider("Mouse speed", "${(controls.mouseSpeed * 100).roundToInt()} %", controls.mouseSpeed, 0.25f..3f) {
            then { session.setMouseSpeed((it * 20).roundToInt() / 20f) }
        }
        SwitchRow(
            "Open this menu from the controller", Icons.Pad, controls.menuByController,
            detail = "Start and Select held together, the Home button and Back. Off leaves every button to the game.",
        ) { then { session.setMenuByController(it) } }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, Modifier.padding(start = 6.dp, top = 4.dp, bottom = 2.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun HudPage(hud: HudSettings, actions: MenuActions, pure: Boolean = false) {
    val styles = PerformanceHud.Style.values()
    Segmented(styles.map { it.label }, styles.indexOf(hud.style), Modifier.fillMaxWidth()) { actions.hud(hud.copy(style = styles[it])) }
    if (hud.style == PerformanceHud.Style.OFF) return
    Label("Position")
    val corners = PerformanceHud.Corner.values()
    Segmented(corners.map { it.mark }, corners.indexOf(hud.corner), Modifier.fillMaxWidth()) { actions.hud(hud.copy(corner = corners[it])) }
    LabelledSlider("Size", "${(hud.scale * 100).roundToInt()} %", hud.scale, HudSettings.SMALLEST..HudSettings.LARGEST) {
        actions.hud(hud.copy(scale = (it * 20).roundToInt() / 20f))
    }
    LabelledSlider("Background", if (hud.backing <= 0f) "None" else "${(hud.backing * 100).roundToInt()} %", hud.backing, 0f..1f) {
        actions.hud(hud.copy(backing = (it * 20).roundToInt() / 20f))
    }
    if (hud.style == PerformanceHud.Style.FPS) return
    Label("Show")
    HudItem.values().toList().chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pair.forEach { item ->
                // Pure DisplayX shows the game's own frames, so the upscaler and frame generation have nothing to say
                if ((item == HudItem.UPSCALER || item == HudItem.FRAMEGEN) && pure) Pick(item.label, false, Modifier.weight(1f), enabled = false) {}
                else Pick(item.label, item in hud.items, Modifier.weight(1f)) { actions.hud(hud.toggled(item)) }
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun LabelledSlider(title: String, value: String, at: Float, range: ClosedFloatingPointRange<Float>, change: (Float) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth()) {
            Label(title)
            Spacer(Modifier.weight(1f))
            Text(value, Modifier.padding(end = 6.dp, top = 4.dp), color = Ink, style = MaterialTheme.typography.labelMedium)
        }
        GlassSlider(at, change, Modifier.padding(horizontal = 6.dp), range)
    }
}

/** A thing that is on or off, as one half of a line, in Material 3 tonal chips. */
@Composable
private fun Pick(label: String, on: Boolean, modifier: Modifier, enabled: Boolean = true, toggle: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.then(if (enabled) Modifier.pressable(scale = 0.96f, role = Role.Checkbox, onClick = toggle) else Modifier).clip(shape)
            .background(if (on && enabled) scheme.secondaryContainer else scheme.surfaceContainerHighest)
            .border(1.dp, if (on && enabled) scheme.primary else scheme.outlineVariant, shape)
            .height(36.dp).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label, Modifier.weight(1f),
            color = if (!enabled) scheme.onSurface.copy(alpha = 0.38f) else if (on) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (on && enabled) Icon(Icons.Check, "Shown", Modifier.size(15.dp), tint = scheme.primary)
    }
}

private fun nearest(choices: List<Pair<String, Float>>, value: Float) = choices.indices.minBy { kotlin.math.abs(choices[it].second - value) }

private val ZOOMS = listOf("1×" to 1f, "1.25×" to 1.25f, "1.5×" to 1.5f, "2×" to 2f, "3×" to 3f)

@Composable
private fun ScreenPage(session: GameSession, actions: MenuActions) {
    var stretched by remember { mutableStateOf(session.stretched) }
    var follows by remember { mutableStateOf(session.followsGame) }
    var zoom by remember { mutableStateOf(session.zoom) }
    SettingsGroup(null) {
        SwitchRow("Enlarge to the game", Icons.Stretch, follows, detail = "A windowed game, or one that picks a lower resolution, fills the screen") {
            follows = it
            session.followsGame = it
        }
        SwitchRow("Stretch to fill the screen", Icons.Frame, stretched) {
            stretched = it
            session.stretched = it
        }
    }
    val scope = LocalPadScope.current
    fun open(page: Page) {
        scope?.memory?.value = page.name
        actions.open(page)
    }
    val preset = ColorPresets.all.firstOrNull { it.id == session.colorPreset }
    // Pure DisplayX shows the guest's buffers as they are: nothing of Orion's can be worked into them
    val pure = session.pureDisplayX
    SettingsGroup(null) {
        if (pure) SettingRow(
            "Colour", icon = Icons.Palette, value = "Off", enabled = false,
            detail = "Pure DisplayX shows the game's own frames as they are, so colour grading stays off",
        ) else SettingRow("Colour", Modifier.padReturn(Page.COLOUR.name), icon = Icons.Palette, value = preset?.let { "${it.label} ${session.colorStrength} %" } ?: "Off", onClick = { open(Page.COLOUR) })
        SettingRow("Frame rate", Modifier.padReturn(Page.FRAMES.name), icon = Icons.Timer, value = if (session.fpsLimit > 0) "${session.fpsLimit} FPS" else "No limit", onClick = { open(Page.FRAMES) })
        if (pure) SettingRow(
            "Upscaler", icon = Icons.Pixels, value = "Off", enabled = false,
            detail = "Pure DisplayX shows the game's own frames as they are, so there is nothing to upscale",
        ) else SettingRow("Upscaler", Modifier.padReturn(Page.UPSCALER.name), icon = Icons.Pixels, value = when (session.upscaler) { 1 -> "NVIDIA NIS"; 2 -> "AMD FSR 1"; 3 -> "Off"; 4 -> "Auto"; else -> "GSR 1" }, onClick = { open(Page.UPSCALER) })
        SettingRow("Power", Modifier.padReturn(Page.POWER.name), icon = Icons.Sun, value = session.power.state().let { st -> if (st.goalMinutes > 0) "Play for ${duration(st.goalMinutes)}" else PowerPlan.NAMES.getOrNull(st.preset) }, onClick = { open(Page.POWER) })
        if (pure) SettingRow(
            "Orion FG", icon = Icons.Bolt, value = "Off", enabled = false,
            detail = "Generated frames would have to be drawn again, which Pure DisplayX leaves out",
        ) else SettingRow("Orion FG", Modifier.padReturn(Page.FRAMEGEN.name), icon = Icons.Bolt, value = session.frameGen.let { if (it.enabled) "On" else "Off" }, onClick = { open(Page.FRAMEGEN) })
    }
    Label("Magnifier")
    if (pure) {
        SettingRow("Zoom", icon = Icons.Stretch, value = "1×", enabled = false,
            detail = "Pure DisplayX scans the game's frame out as it is, so the zoom view stays off")
    } else Segmented(ZOOMS.map { it.first }, nearest(ZOOMS, zoom), Modifier.fillMaxWidth()) {
        zoom = ZOOMS[it].second
        session.zoom = zoom
    }
}

@Composable
private fun ColourPage(session: GameSession) {
    if (session.pureDisplayX) {
        Text("Pure DisplayX is on: the game's own frames are shown as they are, so colour grading stays off. Turn Pure DisplayX off in the game's settings to choose a preset.", color = InkSoft, style = MaterialTheme.typography.bodySmall)
        return
    }
    var preset by remember { mutableStateOf(session.colorPreset) }
    var strength by remember { mutableStateOf(session.colorStrength) }
    val choices = listOf("off" to "Off") + ColorPresets.all.map { it.id to it.label }
    choices.chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            row.forEach { (id, label) ->
                Pick(label, preset == id, Modifier.weight(1f)) {
                    preset = id
                    session.colorPreset = id
                }
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    if (preset != "off") {
        LabelledSlider("Strength", "$strength %", strength / 100f, 0f..1f) {
            strength = (it * 20).roundToInt() * 5
            session.colorStrength = strength
        }
    }
}

private val FRAME_CHOICES = listOf(30, 45, 60, 90, 120)

@Composable
private fun UpscalerPage(session: GameSession) {
    var kind by remember { mutableStateOf(session.upscaler) }
    var nis by remember { mutableStateOf(session.nisSharpness) }
    var fsr by remember { mutableStateOf(session.fsrSharpness) }
    var gsr by remember { mutableStateOf(session.gsrSharpness) }
    var quality by remember { mutableStateOf(session.upscaleQuality) }
    var autoSharpen by remember { mutableStateOf(session.autoSharpen) }
    fun setQuality(value: Int) {
        quality = value
        session.showUpscalerQuality(value)
    }
    if (session.pureDisplayX) {
        Text("Pure DisplayX is on: the game's own frames are shown as they are, so the upscaler stays off. Turn Pure DisplayX off in the game's settings to choose one.", color = InkSoft, style = MaterialTheme.typography.bodySmall)
        return
    }
    SettingsGroup(null) {
        Label("When the game is shown larger than it renders")
        val choices = listOf(4 to "Auto", 0 to "GSR 1", 1 to "NVIDIA NIS", 2 to "AMD FSR 1", 3 to "Off")
        choices.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { (value, label) ->
                    Pick(label, kind == value, Modifier.weight(1f)) {
                        kind = value
                        session.upscaler = value
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
    if (kind == 4) {
        Text("Auto: picks the model by quality tier: Fast uses GSR 1 first, Balanced prefers NVIDIA NIS, Quality prefers AMD FSR 1, falling back by what the GPU supports.", color = InkSoft, style = MaterialTheme.typography.bodySmall)
    }
    if (kind == 0 || kind == 4) {
        LabelledSlider("GSR sharpness", "$gsr %", (gsr - 50) / 100f, 0f..1f) {
            gsr = 50 + (it * 20).roundToInt() * 5
            session.gsrSharpness = gsr
        }
        if (kind == 0)
            Text("Snapdragon Game Super Resolution 1: an edge-aware upscaler whose sharpness grows with the scale. 100 % follows the automatic sharpness; lower is softer, higher is sharper. Needs OpenGL ES 3.1; on older drivers the picture falls back to linear.", color = InkSoft, style = MaterialTheme.typography.bodySmall)
    }
    if (kind == 1 || kind == 2 || kind == 4) {
        Label(when (kind) { 1 -> "NIS quality / cost"; 2 -> "FSR quality / cost"; else -> "Upscaler quality / cost" })
        QualityChoices(quality) { setQuality(it) }
        if (kind == 1)
            Text("Style and sharpness from NVIDIA Image Scaling 1.0.3. Higher values sharpen edges more; 25 % is a light touch.", color = InkSoft, style = MaterialTheme.typography.bodySmall)
        if (kind == 2)
            Text("AMD FidelityFX Super Resolution 1: edge-adaptive spatial upscaling (EASU) followed by RCAS sharpening. Lower stops sharpen more: 0.00 is maximum, 0.20 is FSR's default, 1.00 turns RCAS off (EASU only, fully soft). Needs OpenGL ES 3.0; on older drivers the picture falls back to linear.", color = InkSoft, style = MaterialTheme.typography.bodySmall)
    }
    if (kind == 3) {
        Text("Off: windows are shown with plain scaling and no upscaler or automatic sharpening. Display › Scaling chooses linear (Smooth) or nearest (Sharp pixels).", color = InkSoft, style = MaterialTheme.typography.bodySmall)
    }
    if (kind != 3) {
        SettingsGroup("Advanced") {
            if (kind == 1 || kind == 4) {
                LabelledSlider("NIS sharpness", "$nis %", nis / 100f, 0f..1f) {
                    nis = (it * 20).roundToInt() * 5
                    session.nisSharpness = nis
                }
            }
            if (kind == 2 || kind == 4) {
                LabelledSlider("FSR RCAS sharpness", String.format(Locale.US, "%.2f stops", fsr / 100f), fsr / 100f, 0f..1f) {
                    fsr = (it * 20).roundToInt() * 5
                    session.fsrSharpness = fsr
                }
            }
            SwitchRow(
                "Auto sharpen near 1×", Icons.Pixels, autoSharpen,
                detail = "Light AMD FSR 1 RCAS sharpening when a window is shown at almost its own size",
            ) {
                autoSharpen = it
                session.autoSharpen = it
            }
        }
    }
}

@Composable
private fun QualityChoices(selected: Int, onSelect: (Int) -> Unit) {
    val choices = listOf(0 to "Fast", 1 to "Balanced", 2 to "Quality")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        choices.forEach { (value, label) -> Pick(label, selected == value, Modifier.weight(1f)) { onSelect(value) } }
    }
    Text("Fast: light NIS edge sharpening, single-pass FSR sharpening, or GSR. Balanced: 3×3 NIS or FSR EASU with soft RCAS. Quality: full NIS or full FSR RCAS.", color = InkSoft, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun FrameGenPage(session: GameSession) {
    var fg by remember { mutableStateOf(session.frameGen) }
    var stats by remember { mutableStateOf(session.frameGenStats()) }
    DisposableEffect(Unit) {
        session.frameGenPageOpen(true)
        onDispose { session.frameGenPageOpen(false) }
    }
    fun change(next: FrameGenSettings) {
        fg = next
        session.frameGen = next
    }
    LaunchedEffect(Unit) {
        while (true) {
            fg = session.frameGen
            stats = session.frameGenStats()
            delay(500)
        }
    }
    if (session.pureDisplayX) {
        Text("Pure DisplayX is on: the game's own frames are shown as they are, so frame generation stays off. Turn Pure DisplayX off in the game's settings to use it.", color = InkSoft, style = MaterialTheme.typography.bodySmall)
        return
    }
    SettingsGroup(null) {
        SwitchRow("Orion FG", Icons.Bolt, fg.enabled, detail = "Frame generation: makes frames between the game's own, on the GPU") { change(fg.copy(enabled = it)) }
    }
    if (stats.state == 3 || stats.state == 4) {
        Text(session.frameGenReason().ifEmpty { "Not available on this phone" }, color = InkSoft, style = MaterialTheme.typography.bodySmall)
    }
    if (fg.enabled) {
        Label("Frames per game frame")
        val modes = listOf("Auto", "2×", "3×", "4×", "Target")
        val at = if (fg.mode == 2) 4 else if (fg.mode == 0) 0 else fg.multiplier - 1
        Segmented(modes, at, Modifier.fillMaxWidth()) {
            change(when (it) {
                0 -> fg.copy(mode = 0, multiplier = 4)
                4 -> fg.copy(mode = 2)
                else -> fg.copy(mode = 1, multiplier = it + 1)
            })
        }
        if (fg.mode == 0) Text("Uses as many as your screen can show, up to 4×", color = InkSoft, style = MaterialTheme.typography.bodySmall)
        if (fg.mode == 2) {
            Text("Without Force: never more than 4× the game's own frame rate, nor what your screen can show", color = InkSoft, style = MaterialTheme.typography.bodySmall)
            LabelledSlider("Target frame rate", "${fg.target} FPS", (fg.target - 30) / 150f, 0f..1f) { change(fg.copy(target = 30 + (it * 30).roundToInt() * 5)) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(60, 90, 120, 144).forEach { Pick("$it", fg.target == it, Modifier.weight(1f)) { change(fg.copy(target = it)) } }
            }
        }
        SwitchRow("Force the setting", Icons.Bolt, fg.force, detail = if (fg.mode == 2) "Keep aiming at the target even when the GPU is too busy or the display is slower (it may stutter or slow the game). Loading stalls and unavailable hardware still stop generation." else "Keep this multiplier even when the GPU is too busy or the display is slower (it may stutter or slow the game). Loading stalls and unavailable hardware still stop generation.") { change(fg.copy(force = it)) }
        Label("Engine")
        Segmented(listOf("Balanced", "Quality"), if (fg.quality) 1 else 0, Modifier.fillMaxWidth()) { change(fg.copy(quality = it == 1)) }
        Text(if (fg.quality) "More careful where things cross, and costs the GPU more (about 40 % more on a Snapdragon 888)" else "Lighter on the GPU: the right one for most games", color = InkSoft, style = MaterialTheme.typography.bodySmall)
        if (!fg.quality) {
            Label("GPU cost of a generated frame")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Auto", "Full", "Mid", "Fast").forEachIndexed { i, name -> Pick(name, fg.cost == i, Modifier.weight(1f)) { change(fg.copy(cost = i)) } }
            }
            val tierNames = listOf("full", "mid", "fast")
            val now = tierNames.getOrElse(stats.tier) { "" }
            Text(when (fg.cost) {
                0 -> "The app picks for this GPU and changes it while you play when the GPU is too busy" + (if (stats.state == 2 && now.isNotEmpty()) " (now: $now)" else "")
                1 -> "Best picture, most GPU time (about 7 to 10 ms on a Mali-G615 at 720p ×2)"
                2 -> "Slightly less sharp where things move, about half the GPU time (about 6 ms on a Mali-G615 at 720p ×2)"
                else -> "Least GPU time, a little softer in fast motion (about 2.7 ms on a Mali-G615 at 720p ×2)"
            }, color = InkSoft, style = MaterialTheme.typography.bodySmall)
        }
        val gameFps = "%.0f".format(stats.gameFps)
        val line = when (stats.state) {
            2 -> "Game $gameFps FPS  →  shown ${"%.0f".format(stats.shownFps)} FPS  (${"%.1f".format(stats.multiplier)}×, ${"%.1f".format(stats.ms)} ms a frame)"
            1 -> if (stats.gameFps > 0) "Game $gameFps FPS: FG is on but idle (waiting for stable frames or paused)" else "FG is on: waiting for the game's frames"
            4 -> if (fg.force) "Game $gameFps FPS: generation is held even though Force is on; check the engine and renderer status" else "Game $gameFps FPS: paused for a while, the GPU is too busy for generated frames at this pace. It tries again by itself"
            else -> ""
        }
        if (line.isNotEmpty()) Text(line, color = InkSoft, style = MaterialTheme.typography.bodySmall)
        if (stats.state == 2) session.frameGenReason().takeIf { it.isNotEmpty() }?.let { Text(it, color = InkSoft, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun FramesPage(session: GameSession) {
    var limit by remember { mutableStateOf(session.fpsLimit) }
    var choice by remember { mutableStateOf(session.fpsLimitChoice) }
    fun choose(framesPerSecond: Int) {
        choice = framesPerSecond
        session.chooseFpsLimit(framesPerSecond)
        limit = session.fpsLimit
    }
    SettingsGroup(null) {
        SwitchRow("Limit the frame rate", Icons.Timer, limit > 0, detail = if (session.pureDisplayX) "Holds the DisplayX server's own presents back, so it still applies in Pure DisplayX" else "Holds back every game that draws through the X server, whatever it uses to draw") { on ->
            limit = if (on) choice else 0
            session.fpsLimit = limit
        }
    }
    LabelledSlider("Frames per second", "$choice", (choice - 15) / 225f, 0f..1f) { choose(15 + (it * 45).roundToInt() * 5) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FRAME_CHOICES.forEach { Pick("$it", choice == it, Modifier.weight(1f)) { choose(it) } }
    }
}

@Composable
private fun PowerPage(session: GameSession) {
    val power = session.power
    var state by remember { mutableStateOf(power.state()) }
    DisposableEffect(Unit) {
        power.watch(true)
        onDispose { power.watch(false) }
    }
    LaunchedEffect(Unit) {
        while (true) {
            state = power.state()
            delay(1_000)
        }
    }
    val watts = state.watts
    SettingsGroup(null) {
        SettingRow("Power now", icon = Icons.Bolt, value = when {
            state.charging -> "Charging"
            watts != null -> "%.1f W".format(Locale.US, watts)
            state.unavailable -> "Not given by this phone"
            else -> "Measuring"
        }, detail = if (watts == null && state.unavailable) "Android does not give this app the battery's current here, so the draw cannot be shown" else null, trailing = {})
        state.sessionWatts?.let { SettingRow("This session", icon = Icons.Timer, value = "${"%.1f".format(Locale.US, it)} W on average", trailing = {}) }
        state.minutesLeft?.let { SettingRow("Battery lasts", icon = Icons.Sun, value = "about ${duration(it)} at this draw", detail = state.percent?.let { p -> "$p % left" }, trailing = {}) }
    }
    Label("Battery target")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PowerPlan.NAMES.forEachIndexed { index, name ->
            Pick(name, state.preset == index, Modifier.weight(1f)) {
                power.pick(index)
                state = power.state()
            }
        }
    }
    val goals = PowerPlan.GOALS
    val at = goals.indexOf(state.goalMinutes).coerceAtLeast(0)
    LabelledSlider("Play for", if (at == 0) "Off" else duration(goals[at]), at / (goals.size - 1f), 0f..1f) {
        val picked = goals[(it * (goals.size - 1)).roundToInt()]
        if (picked != state.goalMinutes) {
            power.setGoal(picked)
            state = power.state()
        }
    }
    Text("The target sets the frame rate limit, as Frame rate does, and keeps it for this game: Battery 20 FPS, Balanced 30, Max none. With a time to play for, the limit moves inside the target's range: Battery 20 to 30, Balanced 20 to 40, Max 20 to 60 and the game's own rate.", color = InkSoft, style = MaterialTheme.typography.bodySmall)
    if (state.goalMinutes > 0) {
        val line = if (state.cap > 0 && state.note.startsWith("Holding")) "${state.note} another ${duration(state.goalLeftMinutes)}" else state.note
        Text(line.ifEmpty { "Measuring the draw" }, color = InkSoft, style = MaterialTheme.typography.bodySmall)
        Text("Every 20 seconds the draw is compared with what the battery can give for the time left, and the frame rate limit moves one step. A limit you choose yourself stops it.", color = InkSoft, style = MaterialTheme.typography.bodySmall)
    } else {
        Text("Pick a time and Orion lowers the frame rate limit, inside the target's range, as far as it takes for the battery to last that long.", color = InkSoft, style = MaterialTheme.typography.bodySmall)
    }
}

private fun duration(minutes: Int): String = if (minutes < 60) "$minutes min" else if (minutes % 60 == 0) "${minutes / 60} h" else "${minutes / 60} h ${minutes % 60} min"

@Composable
private fun TasksPage(session: GameSession, actions: MenuActions) {
    var list by remember { mutableStateOf<List<ProcessInfo>?>(null) }
    var chosen by remember { mutableStateOf<Int?>(null) }
    var command by remember { mutableStateOf("") }
    DisposableEffect(Unit) {
        session.watchProcesses { list = it }
        onDispose { session.watchProcesses(null) }
    }
    LaunchedEffect(Unit) {
        while (true) {
            session.refreshProcesses()
            delay(1_500)
        }
    }
    val processes = list
    val scope = LocalPadScope.current
    LaunchedEffect(processes != null) {
        if (processes == null || !Pad.active) return@LaunchedEffect
        delay(60)
        scope?.enter()
    }
    if (processes == null) {
        Text("Asking Wine…", Modifier.padding(8.dp), color = InkSoft, style = MaterialTheme.typography.bodyMedium)
    } else {
        SettingsGroup(if (processes.size == 1) "1 process" else "${processes.size} processes") {
            processes.sortedByDescending { it.memoryUsage }.forEach { process ->
                val open = chosen == process.pid
                key(process.pid) {
                    SettingRow(
                        process.name, detail = if (process.wow64Process) "32-bit" else null, value = StringUtils.formatBytes(process.memoryUsage),
                        onClick = { chosen = if (open) null else process.pid }, trailing = {},
                    )
                    if (open) ProcessActions(process, session, actions)
                }
            }
        }
    }
    GlassField(command, { command = it }, "Run a program, e.g. taskmgr.exe", onDone = {
        if (command.isNotBlank()) {
            session.run(command.trim())
            command = ""
        }
    })
}

/** What the game's programs print, newest at the bottom. The page follows the end until the reader scrolls up from it. */
@Composable
private fun LogsPage(logs: GameLog) {
    // the same list comes back while nothing was added, so only a new line makes the page draw again
    var lines by remember { mutableStateOf(logs.lines()) }
    var paused by remember { mutableStateOf(logs.paused) }
    LaunchedEffect(logs) {
        while (true) {
            lines = logs.lines()
            delay(500)
        }
    }
    SettingsGroup("Log") {
        SwitchRow("Pause", Icons.Pause, paused, "The file still gets every line") {
            paused = it
            logs.paused = it
        }
        SettingRow("Clear", icon = Icons.Trash, onClick = {
            logs.clear()
            lines = logs.lines()
        }, trailing = {})
    }
    val list = rememberLazyListState()
    var following by remember { mutableStateOf(true) }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.filter { !it }.collect {
            val last = list.layoutInfo.visibleItemsInfo.lastOrNull()
            following = last == null || last.index >= list.layoutInfo.totalItemsCount - 1
        }
    }
    LaunchedEffect(lines, following) {
        if (following && lines.isNotEmpty()) list.scrollToItem(lines.lastIndex)
    }
    Box(Modifier.fillMaxWidth().height(250.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        if (lines.isEmpty()) {
            Text("Nothing logged yet", Modifier.align(Alignment.Center).padding(12.dp), color = InkSoft, style = MaterialTheme.typography.bodyMedium)
        } else {
            LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(8.dp)) {
                items(lines.size) { index ->
                    val line = lines[index]
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(color = InkFaint)) { append(line.time + "  ") }
                            withStyle(SpanStyle(color = if (line.text.contains(":err:")) Danger else Ink)) { append(line.text) }
                        },
                        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 10.sp, lineHeight = 13.sp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ProcessActions(process: ProcessInfo, session: GameSession, actions: MenuActions) {
    var sure by remember { mutableStateOf(false) }
    var mask by remember { mutableIntStateOf(process.affinityMask) }
    val clocks = remember { DeviceReadings.coreCeilings() }
    // a process has to keep one processor
    fun use(next: Int) {
        if (next == 0 || next == mask) return
        mask = next
        session.setAffinity(process, next)
    }
    Column(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton("Show window") {
                actions.close()
                session.bringToFront(process)
            }
            GlassButton(if (sure) "Tap again" else "Stop", tint = Danger) {
                if (sure) session.stopProcess(process) else sure = true
            }
        }
        val every = (1 shl clocks.size) - 1
        val top = clocks.maxOfOrNull { it ?: 0 } ?: 0
        val fast = clocks.indices.filter { clocks[it] == top }.fold(0) { all, core -> all or (1 shl core) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Cores for this program, until it closes", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            CoreSet("All", mask and every == every) { use(every) }
            // only a processor with unequal cores has fast ones to pick
            if (fast != 0 && fast != every) CoreSet("Fast only", mask and every == fast) { use(fast) }
        }
        clocks.indices.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { core ->
                    Core(core, clocks[core], mask and (1 shl core) != 0, Modifier.weight(1f)) { use(mask xor (1 shl core)) }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** One processor core as a small pane: lit with the primary container when the program may run on it. */
@Composable
private fun Core(number: Int, megahertz: Int?, used: Boolean, modifier: Modifier, toggle: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier.pressable(scale = 0.94f, role = Role.Checkbox, onClick = toggle).clip(shape)
            .background(if (used) scheme.secondaryContainer else scheme.surfaceContainerHigh)
            .border(1.dp, if (used) scheme.primary else scheme.outlineVariant, shape)
            .padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("CPU $number", color = if (used) scheme.onSecondaryContainer else scheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        if (megahertz != null) Text(
            String.format(Locale.US, "%.1f GHz", megahertz / 1000f),
            color = if (used) scheme.onSecondaryContainer.copy(alpha = 0.75f) else scheme.onSurfaceVariant.copy(alpha = 0.75f),
            style = MaterialTheme.typography.labelSmall, maxLines = 1,
        )
    }
}

@Composable
private fun CoreSet(label: String, chosen: Boolean, pick: () -> Unit) {
    val shape = RoundedCornerShape(9.dp)
    val scheme = MaterialTheme.colorScheme
    Text(
        label,
        Modifier.pressable(scale = 0.94f, onClick = pick).clip(shape)
            .background(if (chosen) scheme.secondaryContainer else scheme.surfaceContainerHigh)
            .border(1.dp, if (chosen) scheme.primary else scheme.outlineVariant, shape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        color = if (chosen) scheme.onSecondaryContainer else scheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, maxLines = 1,
    )
}
