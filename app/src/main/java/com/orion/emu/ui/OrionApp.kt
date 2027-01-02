@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.orion.emu.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
import kotlinx.coroutines.delay

/** The scopes a screen needs to hand a picture on to the next one; [flies] is false once a finger has come down mid-way. */
class Shared(val transition: SharedTransitionScope, val visibility: AnimatedVisibilityScope, val flies: () -> Boolean)

val LocalShared = compositionLocalOf<Shared?> { null }

/** Marks a picture that flies between screens (now kept grounded to avoid LookaheadDelegate layout crashes inside lazy grids). */
@Composable
fun Modifier.sharedArt(@Suppress("UNUSED_PARAMETER") key: String): Modifier = this

// Material's emphasized decelerate: quick off the mark, a long soft landing - the curve page moves feel silkiest on.
@Composable
fun OrionApp(model: LibraryViewModel, host: Host) {
    val theme = LocalTheme.current
    val haze = SharedHaze
    val saved = rememberSaveableStateHolder()
    // runtimes that were downloading while the player was elsewhere are installed when the player is back
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    // while a game (or any other activity) covers this UI, its expensive layers are not composed at all:
    // the full-screen haze backdrop, the sky and the snowfall release their buffers instead of holding
    // them hostage for the whole session; they rebuild on return, when nobody can tell the difference
    var resumed by remember { mutableStateOf(true) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            resumed = true
            com.orion.emu.library.RuntimeDownloads.watching = true
            try {
                com.orion.emu.library.RuntimeDownloads.state.collect { job ->
                    if (job?.step == com.orion.emu.library.RuntimeJob.Step.READY) {
                        com.orion.emu.library.RuntimeDownloads.consume(appContext)
                        model.library.installRuntimes(host.activity, job.containerId, job.gameId)
                    }
                }
            } finally {
                resumed = false
                com.orion.emu.library.RuntimeDownloads.watching = false
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(theme.backgroundColor).onFocusChanged { Pad.anyFocus = it.hasFocus }.focusGroup()) {
        val screen = Screenful(maxWidth, maxHeight)
        val landscape = screen.sideways
        val direction = LocalLayoutDirection.current
        val safe = WindowInsets.safeDrawing.asPaddingValues()
        // lists scroll beneath the system bars and the floating dock; this keeps their ends reachable
        val dock = PaddingValues(
            start = safe.calculateStartPadding(direction) + if (landscape) 68.dp + screen.gutter else screen.gutter,
            end = safe.calculateEndPadding(direction) + screen.gutter,
            top = safe.calculateTopPadding() + 12.dp,
            bottom = safe.calculateBottomPadding() + PadRoom + if (landscape) 16.dp else if (screen.tiny) 84.dp else 100.dp,
        )

        BackHandler(model.stack.size > 1 || model.tab != 0) {
            if (model.stack.size > 1) model.back() else model.tab = 0
        }

        CompositionLocalProvider(LocalScreenful provides screen) {
        ThemeBackground(theme)
        Snowfall(model.snowfall, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().then(if (resumed) Modifier.haze(haze) else Modifier)) {
            var depth by remember { mutableStateOf(model.stack.size) }
            val goingBack = model.stack.size < depth
            LaunchedEffect(model.stack.size) { depth = model.stack.size }
            AnimatedContent(
                model.stack.last(),
                Modifier.fillMaxSize(),
                transitionSpec = { if (goingBack) backward() else forward() },
                label = "screen",
            ) { page ->
                val window = LocalScreenful.current
                saved.SaveableStateProvider(page.toString()) {
                    // the first page is made of tabs, and each of those is a page of its own to a controller
                    if (page == Screen.Home) Home(model, host, landscape, dock)
                    // the game page paints its own art to the edge, so it reserves the hints' room inside its content
                    else PadPage(page == model.stack.last(), Modifier.fillMaxSize().padding(bottom = if (page is Screen.GamePage) 0.dp else PadRoom)) { when (page) {
                        Screen.Home -> Unit
                        is Screen.GamePage -> GameScreen(model, host, page.id, window.twoColumns)
                        is Screen.Artwork -> ArtworkScreen(model, host, page.id)
                        Screen.Add -> AddGameScreen(model, host, window.twoColumns)
                        Screen.Steam -> SteamScreen(model, host)
                        Screen.Gog -> GogScreen(model, host)
                        Screen.Epic -> EpicScreen(model, host)
                        Screen.Itch -> ItchScreen(model, host)
                        Screen.Backup -> BackupScreen(model, host)
                        is Screen.Achievements -> AchievementsScreen(model, page.appId, page.game)
                        is Screen.StoreAchievements -> StoreAchievementsScreen(model, page.store, page.key, page.game)
                        is Screen.CloudSaves -> CloudScreen(model, page.store, page.key, page.game, page.containerId)
                        is Screen.SaveBackups -> SaveBackupsScreen(model, host, page.id)
                        Screen.ModManager -> ModManagerScreen(model, host)
                        is Screen.Registry -> RegistryScreen(model, host, page.containerId)
                        is Screen.Files -> FilesScreen(model, host, page.containerId)
                        Screen.Containers -> ContainersScreen(model, host, landscape)
                        Screen.Components -> ComponentsScreen(model, host)
                        Screen.Updates -> UpdatesScreen(model, host)
                        Screen.Preferences -> PreferencesScreen(model, host)
                        Screen.LogManager -> LogManagerScreen(model)
                        Screen.ThemeSettings -> ThemeSettingsScreen(model, host)
                        is Screen.Layout -> LayoutScreen(model, page.id)
                        is Screen.Controller -> ControllerScreen(model, page.layoutId, page.id, page.name)
                        is Screen.Presets -> PresetsScreen(model, host, page.emulator)
                        is Screen.PresetPage -> PresetScreen(model, page.emulator, page.id)
                        is Screen.Configure -> SetupScreen(model, host, page.containerId, page.gameId, window.twoColumns, page.section)
                    } }
                }
            }
        }

        AnimatedVisibility(
            model.stack.last() == Screen.Home,
            Modifier.align(if (landscape) Alignment.CenterStart else Alignment.BottomCenter),
            enter = if (landscape) slideInHorizontally(spring(0.92f, Spring.StiffnessMediumLow)) { -it * 2 } + fadeIn()
            else slideInVertically(spring(0.92f, Spring.StiffnessMediumLow)) { it * 2 } + fadeIn(),
            exit = if (landscape) slideOutHorizontally(spring(0.92f, Spring.StiffnessMediumLow)) { -it * 2 } + fadeOut()
            else slideOutVertically(spring(0.92f, Spring.StiffnessMediumLow)) { it * 2 } + fadeOut(),
        ) {
            Dock(model.tab, landscape, haze, onTab = { model.tab = it }, onAdd = { model.open(Screen.Add) })
        }

        Pad.dockAside = landscape
        val onDock = model.stack.last() == Screen.Home && !landscape
        PadHints(
            model,
            Modifier.align(if (landscape) Alignment.BottomEnd else Alignment.BottomCenter).navigationBarsPadding()
                .padding(end = if (landscape) 14.dp else 0.dp, bottom = if (onDock) 80.dp else 8.dp),
        )

        SkyLapseLabel(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp))
        // low on the screen, where the thumb that just pressed something and the eyes that follow it already are, above the dock
        // and the controller hints, and never over a title or a header
        Message(model, Modifier.align(Alignment.BottomCenter), lift = (if (onDock) 92.dp else 16.dp) + if (Pad.active) 44.dp else 0.dp)
        UpdateDialogs(model, host)
        ConnectionWatch(model)
        Moving(model)
        Working(model.working)
        model.install?.let { if (!(model.browsingSources && model.stack.last() == Screen.Components)) FirstStartScreen(model, host, it) }
        LaunchedEffect(model.pendingPlay, model.revision, model.install) { model.playPending(host.activity) }
        }
    }
}

@Composable
private fun Home(model: LibraryViewModel, host: Host, landscape: Boolean, padding: PaddingValues) {
    val saved = rememberSaveableStateHolder()
    AnimatedContent(
        model.tab, Modifier.fillMaxSize(),
        transitionSpec = {
            val side: AnimatedContentTransitionScope.SlideDirection =
                if (targetState > initialState) AnimatedContentTransitionScope.SlideDirection.Start else AnimatedContentTransitionScope.SlideDirection.End
            (slideIntoContainer(side, spring(0.88f, Spring.StiffnessMediumLow)) { it / 11 } + fadeIn(tween(240, delayMillis = 26)) +
                scaleIn(initialScale = 0.988f, animationSpec = tween(260, easing = EmphasizedEasing))) togetherWith
                (fadeOut(tween(135)) + scaleOut(targetScale = 0.994f, animationSpec = tween(160)))
        },
        label = "tab",
    ) { tab ->
        saved.SaveableStateProvider(tab) {
            PadPage(tab == model.tab && model.stack.size == 1, Modifier.fillMaxSize()) {
                when (tab) {
                    0 -> LibraryScreen(model, host, landscape, padding)
                    1 -> ControlsScreen(model, host, landscape, padding)
                    else -> SettingsScreen(model, host, landscape, padding)
                }
            }
        }
    }
}

/** Library, controls and settings as icons on a floating glass bar, with the button that adds a game beside it.
 * The bar is themed: liquid glass blur, corner, size and glow come from the theme, and it can be swiped sideways
 * (up and down on a sideways phone) to change tabs, with the pill following the finger and stretching in glass. */
@Composable
private fun Dock(selected: Int, landscape: Boolean, haze: HazeState, onTab: (Int) -> Unit, onAdd: () -> Unit) {
    val theme = LocalTheme.current
    val items = listOf(Icons.Home to "Library", Icons.Gamepad to "Controls", Icons.Gear to "Settings")
    if (!theme.pillEnabled) {
        val view = LocalView.current
        val choose = { i: Int -> if (i != selected) Feel.play(view, Feel.Cue.SELECT); onTab(i) }
        val addGame = { Feel.play(view, Feel.Cue.TAP); onAdd() }
        // the standard Material 3 dock hands focus off to the page and back just like the pill one
        val focus = Modifier.onFocusChanged { Pad.dockFocus = it.hasFocus }.focusGroup()
        if (landscape) {
            NavigationRail(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxHeight().then(focus),
            ) {
                NavigationRailItem(
                    selected = false, onClick = addGame,
                    modifier = Modifier.padFocus(cornerRadius = 16.dp),
                    icon = { Icon(Icons.Plus, "Add a game", Modifier.size(24.dp)) },
                    label = { Text("Add") },
                )
                items.forEachIndexed { i, (icon, label) ->
                    NavigationRailItem(
                        selected = i == selected, onClick = { choose(i) },
                        modifier = Modifier.padFocus(cornerRadius = 16.dp),
                        icon = { Icon(icon, label, Modifier.size(24.dp)) },
                        label = { Text(label) },
                    )
                }
            }
        } else {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 0.dp,
                modifier = focus,
            ) {
                items.forEachIndexed { i, (icon, label) ->
                    NavigationBarItem(
                        selected = i == selected, onClick = { choose(i) },
                        modifier = Modifier.padFocus(cornerRadius = 16.dp),
                        icon = { Icon(icon, label, Modifier.size(24.dp)) },
                        label = { Text(label) },
                    )
                }
                NavigationBarItem(
                    selected = false, onClick = addGame,
                    modifier = Modifier.padFocus(cornerRadius = 16.dp),
                    icon = { Icon(Icons.Plus, "Add a game", Modifier.size(24.dp)) },
                    label = { Text("Add") },
                )
            }
        }
        return
    }
    val small = LocalScreenful.current.tiny
    // a sideways phone has little height: the vertical bar gets a smaller step so it doesn't eat two-thirds of the screen
    val step = (if (landscape) (if (small) 36.dp else 44.dp) else (if (small) 40.dp else 50.dp)) * theme.tabSizeScale
    val view = LocalView.current
    val density = LocalDensity.current
    val shape = RoundedCornerShape(theme.tabCornerDp.dp)
    // The pill's offset from its tab, in dp. While a finger drags it is snapped 1:1 to the finger
    // (rubber-banded past the bar's ends); on release it springs home while the selector springs to
    // the tab nearest where the pill stopped - the pill glides from the finger to its tab, Liquid-Glass style.
    val dragAnim = remember { Animatable(0f) }
    var dragDp by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    // snapTo/animateTo may not be called from the gesture's restricted scope, so the Animatable is driven
    // from here: while dragging it snaps to the finger's offset each move; on release it springs home.
    LaunchedEffect(dragging, dragDp) {
        if (dragging) dragAnim.snapTo(dragDp)
        else if (dragAnim.value != 0f) dragAnim.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow))
    }
    val at by animateDpAsState(step * selected, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow), label = "dock")
    val pillCenter = at + step / 2 + dragAnim.value.dp
    val nearestByCenter = kotlin.math.floor(pillCenter.value / step.value.coerceAtLeast(1f)).toInt().coerceIn(0, items.lastIndex)
    val offNearest = if (step.value > 0f) kotlin.math.abs(pillCenter.value - (nearestByCenter * step.value + step.value / 2)) / step.value else 0f
    // the pill stretches with its own setting, whatever the bar's liquid glass is doing
    val stretch = (1f + offNearest * theme.pillStretch * 0.9f).coerceAtMost(1.45f)
    val scheme = MaterialTheme.colorScheme
    val pillPaint = when (theme.pillColorMode) {
        "White" -> Color.White
        "Black" -> Color.Black
        "Custom" -> Color(theme.pillColor)
        // the default uses Material 3's active indicator role, not a translucent accent
        else -> scheme.secondaryContainer
    }
    val pillInk = when (theme.pillColorMode) {
        "White" -> Color.Black
        "Black" -> Color.White
        "Custom" -> onColor(Color(theme.pillColor))
        else -> scheme.onSecondaryContainer
    }
    val pillStrong = if (theme.pillColorMode == "Accent") scheme.primary else pillPaint
    val pill = step * stretch
    val pillPos = (pillCenter - pill / 2).coerceIn(0.dp, (step * 3 - pill).coerceAtLeast(0.dp))

    // A hand-rolled drag on the Initial pass: it sees every finger-down before the tab icons do, so their
    // tap handling can't starve it (the stock detectors lose to clickable children here, which left swipes
    // doing nothing and the pill stranded mid-drag when a gesture was cancelled at the bar's ends).
    // Nothing is consumed until the finger passes touch slop, so plain taps still reach the icons untouched.
    // The pill tracks the finger across the whole bar; where it stops decides the tab (nearest slot, with a
    // little velocity projection so flicks carry).
    val swipe: Modifier = if (!theme.swipeableTabBar) Modifier else Modifier.pointerInput(selected, landscape, step) {
        fun rubber(pos: Float): Float {
            val maxPos = step.value * items.lastIndex
            return when {
                pos < 0f -> pos * 0.22f
                pos > maxPos -> maxPos + (pos - maxPos) * 0.22f
                else -> pos
            }
        }
        awaitEachGesture {
            try {
                val down = awaitFirstDown(pass = PointerEventPass.Initial)
                var total = 0f
                var lastTotal = 0f
                var lastTime = down.uptimeMillis
                var velocity = 0f
                var active = false
                gesture@ while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.changedToUpIgnoreConsumed()) {
                        if (active) {
                            val base = at.value
                            val projected = base + dragAnim.value + velocity * 0.10f / density.density
                            val nearest = kotlin.math.floor(projected / step.value.coerceAtLeast(1f)).toInt().coerceIn(0, items.lastIndex)
                            val cur = selected
                            active = false
                            dragging = false
                            total = 0f
                            if (nearest != cur) onTab(nearest)
                        }
                        break@gesture
                    }
                    if (!change.pressed) break
                    val delta = if (landscape) change.position.y - change.previousPosition.y else change.position.x - change.previousPosition.x
                    total += delta
                    if (!active && kotlin.math.abs(total) > viewConfiguration.touchSlop) {
                        active = true
                        dragging = true
                    }
                    if (active) {
                        change.consume()
                        val now = change.uptimeMillis
                        if (now > lastTime) {
                            val instant = (total - lastTotal) / (now - lastTime) * 1000f
                            velocity = velocity * 0.7f + instant * 0.3f
                            lastTotal = total; lastTime = now
                        }
                        val raw = with(density) { total.toDp().value }
                        dragDp = rubber(at.value + raw) - at.value
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                dragging = false
                throw cancelled
            }
        }
    }

    val barFocus = remember { FocusRequester() }

    @Composable
    fun bar() {
        val barColor = scheme.surfaceContainerHigh
        val glow = if (theme.tabBarGlow) Modifier.shadow(22.dp, shape, spotColor = scheme.primary.copy(alpha = 0.40f), ambientColor = scheme.primary.copy(alpha = 0.25f)) else Modifier
        val body = glow.focusRequester(barFocus).focusGroup()
        val glassy = if (theme.liquidGlass) body.frosted(
            haze, shape, blurDp = theme.glassBlurDp, tintAlpha = theme.glassTintAlpha,
            tintColor = barColor, backgroundColor = scheme.surface, highlight = theme.glassHighlight,
        ) else body.shadow(16.dp, shape, ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.25f))
            .clip(shape).background(barColor)
            .border(1.dp, scheme.outlineVariant, shape)
        Box(glassy.then(swipe).padding(if (small) 4.dp else 5.dp)) {
            // the pill's own look: Material 3 tonal roles by default; styles only change its fill and edge
            val pillBorder = when (theme.pillStyle) {
                "Outline" -> Modifier.border(1.5.dp, pillStrong.copy(alpha = theme.tabIndicatorAlpha.coerceIn(0f, 1f)), CircleShape)
                "Glass" -> Modifier.border(1.dp, scheme.outlineVariant.copy(alpha = 0.6f), CircleShape)
                else -> Modifier
            }
            val pillAlpha = theme.tabIndicatorAlpha.coerceIn(0f, 1f)
            val pillFill: Modifier = when (theme.pillStyle) {
                "Outline" -> Modifier
                "Glass" -> Modifier.hazeChild(haze, CircleShape, dev.chrisbanes.haze.HazeStyle(backgroundColor = barColor, tints = listOf(dev.chrisbanes.haze.HazeTint(pillPaint.copy(alpha = pillAlpha))), blurRadius = theme.glassBlurDp.dp, noiseFactor = 0.03f))
                    .background(Brush.verticalGradient(listOf(scheme.surfaceBright.copy(alpha = 0.22f + pillAlpha * 0.3f), scheme.surfaceBright.copy(alpha = 0.06f))))
                "Gradient" -> if (theme.pillColorMode == "Accent") Modifier.background(Brush.linearGradient(listOf(scheme.primaryContainer.copy(alpha = pillAlpha), scheme.secondaryContainer.copy(alpha = pillAlpha))))
                    else Modifier.background(Brush.linearGradient(listOf(pillPaint.lightened(0.15f).copy(alpha = pillAlpha), pillPaint.darkened(0.10f).copy(alpha = pillAlpha))))
                else -> Modifier.background(pillPaint.copy(alpha = pillAlpha))
            }
            Box(
                Modifier.offset(x = if (landscape) 0.dp else pillPos, y = if (landscape) pillPos else 0.dp)
                    .size(if (landscape) step else pill, if (landscape) pill else step)
                    .then(if (theme.pillGlow) Modifier.shadow(20.dp, CircleShape, spotColor = pillStrong.copy(alpha = 0.55f), ambientColor = pillStrong.copy(alpha = 0.35f)) else Modifier)
                    .clip(CircleShape).then(pillFill).then(pillBorder),
            )
            val selectedTint = if (theme.pillStyle == "Outline") pillStrong else pillInk
            val choose = { i: Int -> dragging = false; if (i != selected) Feel.play(view, Feel.Cue.SELECT); onTab(i) }
            if (landscape) Column { items.forEachIndexed { i, (icon, label) -> DockItem(icon, label, i == selected, step, selectedTint) { choose(i) } } }
            else Row { items.forEachIndexed { i, (icon, label) -> DockItem(icon, label, i == selected, step, selectedTint) { choose(i) } } }
        }
    }

    @Composable
    fun add() {
        val accent = MaterialTheme.colorScheme.primary
        Box(
            // the way from the button back to the tabs: left, or up when the dock stands at the side
            Modifier.focusProperties { if (landscape) up = barFocus else left = barFocus }
                .pressable(scale = 0.88f, onClick = onAdd).size(step + 4.dp)
                .shadow(18.dp, CircleShape, spotColor = if (theme.tabBarGlow) accent.copy(alpha = 0.6f) else Color.Black.copy(alpha = 0.2f), ambientColor = if (theme.tabBarGlow) accent.copy(alpha = 0.4f) else Color.Black.copy(alpha = 0.2f))
                .clip(CircleShape).background(accent),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Plus, "Add a game", Modifier.size(25.dp), tint = MaterialTheme.colorScheme.onPrimary) }
    }

    // the button is part of the dock too, so the way back into the page works from it as from the tabs
    val insets = Modifier.onFocusChanged { Pad.dockFocus = it.hasFocus }.focusGroup()
        .padding(WindowInsets.safeDrawing.asPaddingValues())
    if (landscape) {
        Column(insets.padding(start = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            bar()
            add()
        }
    } else {
        Row(insets.padding(bottom = theme.tabMarginDp.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            bar()
            add()
        }
    }
}

@Composable
private fun DockItem(icon: ImageVector, label: String, selected: Boolean, size: Dp, tint: Color = Amber, onClick: () -> Unit) {
    val lift by animateDpAsState(size * if (selected) 0.47f else 0.42f, spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium), label = "icon")
    val ink by animateColorAsState(if (selected) tint else InkSoft, tween(220), label = "dock_item")
    Box(Modifier.size(size).pressable(scale = 0.86f, role = Role.Tab, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(lift), tint = ink)
    }
}

/** The offer of a newer Orion, and after an update what is new in it. Neither shows while a first start runs. */
@Composable
private fun UpdateDialogs(model: LibraryViewModel, host: Host) {
    if (model.install != null) return
    if (model.reportAsk) ReportAskDialog(model::answerReports)
    val offered = model.update
    val news = model.whatsNew
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    if (news != null) {
        val close = {
            model.whatsNew = null
            com.orion.emu.library.AppUpdate.markSeen(context, com.orion.emu.BuildConfig.VERSION_CODE)
        }
        GlassDialog("Orion ${news.name}", close, actions = { ButtonRow { AccentButton("Got it", onClick = close) } }) {
            Text("Orion was updated. What's new:", Modifier.padding(horizontal = 6.dp), color = InkSoft)
            if (news.changes.isNotBlank()) Changelog(news.changes, Modifier.padding(horizontal = 6.dp, vertical = 12.dp))
        }
    } else if (offered == null && model.systemPending.isNotEmpty() && !model.systemLater && !model.autoUpdate) {
        val busy = model.systemUpdating
        val size = model.systemPending.sumOf { it.pack.asset.size }
        GlassDialog("System update", { if (!busy) model.systemLater = true }, actions = {
            ButtonRow {
                if (!busy) GlassButton("Keep current") { model.systemLater = true }
                AccentButton(if (busy) "Updating…" else "Update", enabled = !busy) { model.updateSystem() }
            }
        }) {
            Text(
                "Newer system files are ready, ${com.orion.emu.core.StringUtils.formatBytes(size)} to download. Games keep working either way.",
                Modifier.padding(horizontal = 6.dp), color = InkSoft,
            )
            for (item in model.systemPending) {
                Text(
                    "${item.pack.title}  ${item.have} → ${item.pack.version}", Modifier.padding(horizontal = 6.dp, vertical = 6.dp), color = Ink,
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (item.pack.changes.isNotBlank()) Text(item.pack.changes, Modifier.padding(horizontal = 6.dp), color = InkSoft)
            }
            model.systemStatus?.let { Text(it, Modifier.padding(horizontal = 6.dp, vertical = 8.dp), color = Amber) }
        }
    } else if (offered != null && !model.updateLater) {
        val busy = model.updating
        GlassDialog("Orion ${offered.name} is ready", { if (!busy) model.updateLater = true }, actions = {
            ButtonRow {
                if (!busy) GlassButton("Later") { model.updateLater = true }
                AccentButton(if (busy) "Please wait" else "Update now", enabled = !busy) { model.installUpdate(host.activity) }
            }
        }) {
            Text("Download ${com.orion.emu.core.StringUtils.formatBytes(offered.asset.size)}", Modifier.padding(horizontal = 6.dp), color = InkSoft)
            if (offered.changes.isBlank()) Text("A newer Orion is available.", Modifier.padding(horizontal = 6.dp, vertical = 8.dp), color = InkSoft)
            else Changelog(offered.changes, Modifier.padding(horizontal = 6.dp, vertical = 12.dp))
            model.updateStatus?.let { Text(it, Modifier.padding(horizontal = 6.dp, vertical = 8.dp), color = Amber) }
        }
    }
}

@Composable
private fun Message(model: LibraryViewModel, modifier: Modifier, lift: Dp) {
    val text = model.message
    var last by remember { mutableStateOf("") }
    if (text != null) last = text
    LaunchedEffect(text) {
        if (text != null) {
            // long enough to be read at an easy pace: a second and a half to notice it, then about 55 ms for each letter
            delay((1500L + 55L * text.length).coerceIn(4000L, 9000L))
            model.message = null
        }
    }
    AnimatedVisibility(
        text != null, modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = lift),
        enter = slideInVertically(spring(0.86f, Spring.StiffnessMediumLow)) { it / 2 } + fadeIn(tween(200)) + scaleIn(initialScale = 0.94f, animationSpec = spring(0.86f, Spring.StiffnessMediumLow)),
        exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.96f, animationSpec = tween(180)),
    ) {
        Text(
            last,
            Modifier.widthIn(max = 520.dp).clip(RoundedCornerShape(22.dp)).background(SheetFill).glass(RoundedCornerShape(22.dp))
                .clickable { model.message = null }.padding(horizontal = 18.dp, vertical = 13.dp)
                // said aloud by a screen reader without taking its place
                .semantics { liveRegion = LiveRegionMode.Polite },
            color = Ink, style = MaterialTheme.typography.bodyMedium, maxLines = 3,
        )
    }
}

/** Covers the screen while something has to finish first. */
@Composable
private fun Working(label: String?) {
    var last by remember { mutableStateOf("") }
    if (label != null) last = label
    AnimatedVisibility(
        label != null,
        enter = fadeIn(tween(180)) + scaleIn(initialScale = 0.97f, animationSpec = spring(0.86f, Spring.StiffnessMediumLow)),
        exit = fadeOut(tween(160)),
    ) {
        BackHandler {}
        Box(
            Modifier.fillMaxSize().background(Color(0xD1000000)).focusProperties { canFocus = false }.clickable(remember { MutableInteractionSource() }, indication = null) {},
            contentAlignment = Alignment.Center,
        ) {
            Row(Modifier.padding(24.dp).glass(RoundedCornerShape(28.dp)).padding(horizontal = 22.dp, vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(26.dp), color = Amber, strokeWidth = 3.dp)
                Spacer(Modifier.width(16.dp))
                Text(last, color = Ink, style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/**
 * Thins what scrolls past the upper or lower edge out to nothing, so that it never ends in a line. [top] and [bottom]
 * say how much of that edge's fade shows, from none at 0 to all of it at 1.
 */
fun Modifier.fadingEdges(top: () -> Float, bottom: () -> Float = { 0f }): Modifier =
    graphicsLayer { compositingStrategy = if (top() > 0f || bottom() > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
        .drawWithContent {
            drawContent()
            val deep = minOf(24.dp.toPx(), size.height / 2f)
            val upper = top()
            if (upper > 0f) drawRect(
                Brush.verticalGradient(listOf(Color.Black.copy(alpha = 1f - upper), Color.Black), 0f, deep),
                size = Size(size.width, deep), blendMode = BlendMode.DstIn,
            )
            val lower = bottom()
            if (lower > 0f) drawRect(
                Brush.verticalGradient(listOf(Color.Black, Color.Black.copy(alpha = 1f - lower)), size.height - deep, size.height),
                topLeft = Offset(0f, size.height - deep), size = Size(size.width, deep), blendMode = BlendMode.DstIn,
            )
        }

/** The fades of a scrolling column, each showing only while there is more beyond its edge. */
fun Modifier.fadingEdges(scroll: ScrollState): Modifier = fadingEdges(
    top = { (scroll.value / 48f).coerceIn(0f, 1f) },
    bottom = { ((scroll.maxValue - scroll.value) / 48f).coerceIn(0f, 1f) },
)

/**
 * A page whose title and buttons stay where they are while the list beneath them moves. [padding] is the page's own;
 * the list gets what is left of it and fades out where it passes under the header.
 */
@Composable
fun PinnedPage(
    padding: PaddingValues, scrolled: () -> Boolean, header: @Composable ColumnScope.() -> Unit,
    content: @Composable BoxScope.(PaddingValues) -> Unit,
) {
    val direction = LocalLayoutDirection.current
    val start = padding.calculateStartPadding(direction)
    val end = padding.calculateEndPadding(direction)
    val under by remember { derivedStateOf(scrolled) }
    val shade by animateFloatAsState(if (under) 1f else 0f, tween(220), label = "shade")
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(start = start, end = end, top = padding.calculateTopPadding()), horizontalAlignment = Alignment.CenterHorizontally, content = header)
        // the list's own upper edge thins out to nothing, so the sky runs unbroken from the header into the page
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().fadingEdges(top = { shade })) { content(PaddingValues(start = start, end = end, top = 12.dp, bottom = padding.calculateBottomPadding())) }
    }
}

@Composable
fun ScreenTitle(
    title: String, subtitle: String? = null, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null,
    /** How many there are of what the page lists, shown beside the title. */
    tally: String? = null,
    /** The sign of whose page it is, before the title. */
    mark: ImageVector? = null, actions: @Composable () -> Unit = {},
) {
    val screen = LocalScreenful.current
    // the title stands on the background (sky or picture), so its ink is picked against that, not the cards
    val onBg = onColor(LocalTheme.current.backgroundColor)
    val headingInk = if (LocalTheme.current.customHeadingColor) Color(LocalTheme.current.headingColor) else onBg
    // where there is little height, the title takes less of it
    val short = screen.tiny || screen.shallow
    Row(modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            val pad = LocalPadScope.current
            RoundButton(Icons.Back, "Back", Modifier.onFocusChanged { pad?.onBack = it.hasFocus }, onClick = onBack)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            val type = MaterialTheme.typography
            val large = if (short) type.headlineSmall.copy(fontSize = 24.sp, lineHeight = 30.sp) else type.displaySmall.copy(fontSize = 30.sp, lineHeight = 36.sp)
            val style = if (onBack == null) large.copy(fontWeight = FontWeight.Bold, letterSpacing = if (com.orion.emu.i18n.Tr.current.rtl) 0.sp else (-0.8).sp) else type.titleLarge
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (mark != null) Icon(mark, null, Modifier.padding(end = 10.dp).size(24.dp), tint = headingInk)
                Text(title, Modifier.weight(1f, fill = false), color = headingInk, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                AnimatedContent(
                    targetState = tally,
                    transitionSpec = {
                        (fadeIn(tween(170)) + scaleIn(initialScale = 0.82f, animationSpec = spring(0.8f, Spring.StiffnessMedium))) togetherWith
                            (fadeOut(tween(110)) + scaleOut(targetScale = 0.82f, animationSpec = tween(120)))
                    },
                    label = "tally",
                ) { shown ->
                    if (shown != null) Text(
                        shown, Modifier.padding(start = 10.dp).glass(CircleShape).padding(horizontal = 10.dp, vertical = 3.dp),
                        color = Amber, style = type.labelLarge, maxLines = 1,
                    )
                }
            }
            if (subtitle != null) Text(subtitle, color = headingInk.copy(alpha = 0.68f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { actions() }
    }
    Spacer(Modifier.height(6.dp))
}
