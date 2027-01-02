package com.orion.emu.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Slider
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import android.content.res.Configuration
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.unit.Constraints
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.foundation.text.KeyboardActions
import android.content.res.AssetManager
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import com.orion.emu.i18n.Tr
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild

/** True black: the screen's pixels are off wherever nothing is. */
// The palette is snapshot state, not constants: OrionTheme rewrites it from the user's theme
// (applyThemeColors), so the hundreds of places that read Amber/Ink/Night follow the theme immediately.
var Night by mutableStateOf(Color(0xFF000000))
var Amber by mutableStateOf(Color(0xFFFFAD66))
var AmberLight by mutableStateOf(Color(0xFFFFD093))
var AmberDeep by mutableStateOf(Color(0xFFFF9747))
var OnAmber by mutableStateOf(Color(0xFF241204))
var Ink by mutableStateOf(Color(0xFFF5F5F7))
/** Ink for fills and scrims (glass gradients, unlit tiles, placeholders) - always derived from the card
 * colour, never from the custom text colour, so picking a text colour does not tint backgrounds. */
var SurfaceInk by mutableStateOf(Color(0xFFF5F5F7))
var InkSoft by mutableStateOf(Color(0xADEBEBF0))
var InkFaint by mutableStateOf(Color(0x75EBEBF0))
var Danger by mutableStateOf(Color(0xFFFF7B72))

val AccentBrush: Brush get() = Brush.verticalGradient(listOf(AmberLight, AmberDeep))
/** Solid sheets: dialogs, the add panel, messages. */
var SheetFill by mutableStateOf(Color(0xFF121214))
/** The in-game menu's glass: 62 % of its dark backing. */
private val ThinFill: Color get() = ThemeStore.active.cardColor.copy(alpha = 0.62f)
private val GlassFill: Brush get() = Brush.verticalGradient(listOf(SurfaceInk.copy(alpha = 0.10f), SurfaceInk.copy(alpha = 0.047f)))
private val GlassEdge: Brush get() = Brush.verticalGradient(listOf(SurfaceInk.copy(alpha = 0.22f), SurfaceInk.copy(alpha = 0.05f), SurfaceInk.copy(alpha = 0.09f)))

/** The Material text styles in Inter, the face of the on-screen controls. */
@OptIn(ExperimentalTextApi::class)
private fun inter(assets: AssetManager): Typography {
    val family = FontFamily(
        listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map {
            Font("fonts/Inter.ttf", assets, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
        },
    )
    fun TextStyle.set() = copy(fontFamily = family)
    return Typography().run {
        Typography(
            displayLarge.set(), displayMedium.set(), displaySmall.set(), headlineLarge.set(), headlineMedium.set(), headlineSmall.set(),
            titleLarge.set(), titleMedium.set(), titleSmall.set(), bodyLarge.set(), bodyMedium.set(), bodySmall.set(),
            labelLarge.set(), labelMedium.set(), labelSmall.set(),
        )
    }
}

@Composable
fun OrionTheme(content: @Composable () -> Unit) {
    val assets = LocalContext.current.assets
    val base = remember { inter(assets) }
    val appContext = LocalContext.current.applicationContext
    // loaded in the first composition, not after it: the stock theme must never flash before the saved one
    remember(appContext) { ThemeStore.init(appContext) }
    val view = LocalView.current
    val saved = ThemeStore.config
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    // Material 3 resolves its seed into the full role scheme for the current light/dark mode; every other
    // theme uses its saved config as-is.
    val resolved = remember(saved, systemDark) { resolveTheme(saved, systemDark) }
    val theme = resolved.config
    androidx.compose.runtime.SideEffect {
        ThemeStore.resolveActive(theme)
        applyThemeColors(theme, resolved.material3)
        val activity = view.context as? android.app.Activity
        if (activity != null) {
            val bars = androidx.core.view.WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            val lightBg = 0.299f * theme.backgroundColor.red + 0.587f * theme.backgroundColor.green + 0.114f * theme.backgroundColor.blue > 0.6f
            bars.isAppearanceLightStatusBars = lightBg
            bars.isAppearanceLightNavigationBars = lightBg
        }
    }
    // the language decides which way the screen reads, so Arabic and Persian mirror
    CompositionLocalProvider(
        LocalLayoutDirection provides Tr.direction,
        LocalTheme provides theme,
        LocalCard provides theme.cardColor,
    ) {
    MaterialTheme(
        colorScheme = resolved.material3 ?: darkColorScheme(
            primary = theme.accentColor, onPrimary = onColor(theme.accentColor),
            background = theme.backgroundColor, onBackground = smoothInkOn(theme.backgroundColor), surface = theme.backgroundColor, onSurface = smoothInkOn(theme.backgroundColor),
            secondary = theme.accentColor.darkened(0.08f),
        ),
        typography = base.copy(
            displaySmall = base.displaySmall.copy(fontWeight = FontWeight.Bold, letterSpacing = if (Tr.current.rtl) 0.sp else (-0.7).sp, fontSize = 28.sp, lineHeight = 34.sp),
            headlineSmall = base.headlineSmall.copy(fontSize = 21.sp, lineHeight = 27.sp),
            titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = if (Tr.current.rtl) 0.sp else (-0.3).sp, fontSize = 18.sp, lineHeight = 24.sp),
            titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 21.sp, letterSpacing = 0.sp),
            bodyLarge = base.bodyLarge.copy(fontSize = 14.5.sp, lineHeight = 20.sp, letterSpacing = 0.sp),
            bodyMedium = base.bodyMedium.copy(fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp),
            bodySmall = base.bodySmall.copy(fontSize = 11.5.sp, lineHeight = 15.sp, letterSpacing = 0.1.sp),
            labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp),
            labelMedium = base.labelMedium.copy(fontSize = 11.sp),
            labelSmall = base.labelSmall.copy(fontSize = 10.5.sp),
        ),
        content = content,
    )
    }
}

/** What a pane is made of: solid enough that no star of the sky shows through behind its words. */
// Read live from the theme, like the rest of the palette: glass() and the buttons built on it are everywhere,
// and a frozen near-black here kept every option surface dark whatever theme was picked.
private val CardBase: Color get() = ThemeStore.active.cardColor

/** The cards' own backing; a page that lays them over a picture asks for a thinner one. */
val LocalCard = compositionLocalOf { CardBase }

/** Keeps words that stand on the open sky readable when a star passes behind them. */
val Halo: Shadow get() = Shadow(Night, Offset.Zero, 16f)

/** Dialogs opened over a running game (the layout editor) are thin glass the game shows through, and do not darken it. */
val LocalThinDialogs = compositionLocalOf { false }

/** The haze state every frosted surface samples: the dock and glass pills, whose backdrop is the page content. */
val SharedHaze = HazeState()

/** A second haze state whose capture is only the background layers (sky / wallpaper). Blurred cards sample
 * this one: they live inside the page content, so sampling the content capture would put hazeChild nodes
 * inside a haze node - which Haze forbids (and crashes on). Cards are siblings of the backdrop box instead. */
val BackdropHaze = HazeState()

/** True only inside a window that actually hosts the haze capture (the library activity, while resumed) -
 * blurred cards must never register haze areas in windows without one (dialogs, the controls editor). */
val LocalHazeActive = compositionLocalOf { false }

/** Frosted card glass: the backdrop, blurred and tinted with the card colour, under the usual glass sheen. */
fun Modifier.blurredGlass(shape: Shape, theme: ThemeConfig): Modifier =
    clip(shape)
        .hazeChild(BackdropHaze, shape, HazeStyle(backgroundColor = theme.cardColor.copy(alpha = 1f), tints = listOf(HazeTint(theme.cardColor.copy(alpha = 0.45f))), blurRadius = theme.cardBlurDp.coerceIn(1f, 24f).dp, noiseFactor = 0f))
        .background(theme.cardColor.copy(alpha = 0.55f))
        .background(GlassFill)
        .border(1.dp, GlassEdge, shape)

/** A group of lines that lies on a pane already, so it draws no card of its own. */
val LocalBare = compositionLocalOf { false }

/** A pane of glass without blur: cheap enough for every card in a scrolling list. [base] lies beneath the glass. */
fun Modifier.glass(shape: Shape = RoundedCornerShape(24.dp), base: Color = CardBase): Modifier =
    if (ThemeStore.active.material3) clip(shape).background(base).border(1.dp, SurfaceInk.copy(alpha = 0.10f), shape)
    else clip(shape).background(base).background(GlassFill).border(1.dp, GlassEdge, shape)

fun Modifier.glassEdge(shape: Shape): Modifier = border(1.dp, GlassEdge, shape)

/** A floating pane that blurs what passes behind it (Android 12 and later; a darker tint before). */
fun Modifier.frosted(
    state: HazeState, shape: Shape,
    blurDp: Float = 30f, tintAlpha: Float = 0.54f, tintColor: Color = Color(0xFF121214),
    backgroundColor: Color = Night, highlight: Float = 0.35f,
): Modifier = shadow(18.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
    .clip(shape)
    .hazeChild(state, shape, HazeStyle(backgroundColor = backgroundColor, tints = listOf(HazeTint(tintColor.copy(alpha = tintAlpha))), blurRadius = blurDp.dp, noiseFactor = 0.03f))
    .background(GlassFill)
    .border(1.dp, SolidColor(Color.White.copy(alpha = 0.08f + highlight.coerceIn(0f, 1f) * 0.35f)), shape)

/**
 * Whether the finger has sunk what it is on: a moment after it came down, so that a finger that is only starting a
 * scroll moves nothing, and briefly after a tap that was quicker than that.
 */
@Composable
private fun sunk(source: MutableInteractionSource): Boolean {
    var down by remember { mutableStateOf(false) }
    LaunchedEffect(source) {
        var waiting: Job? = null
        source.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    waiting?.cancel()
                    waiting = launch {
                        delay(REST_MS)
                        down = true
                    }
                }
                is PressInteraction.Release -> if (waiting?.isActive == true) {
                    waiting?.cancel()
                    down = true
                    waiting = launch {
                        delay(REST_MS)
                        down = false
                    }
                } else down = false
                is PressInteraction.Cancel -> {
                    waiting?.cancel()
                    down = false
                }
            }
        }
    }
    return down
}

private const val REST_MS = 90L

/** Sinks a little under the finger and springs back; ringed in amber while a gamepad or keyboard is on it. */
fun Modifier.pressable(
    enabled: Boolean = true, scale: Float = 0.965f, role: Role = Role.Button,
    /** Given by one who wants to watch the presses too. */
    source: MutableInteractionSource? = null,
    /** The colour that says a controller is on it; white where the face itself is amber. */
    ring: Color = Amber,
    /** What it feels and sounds like; a switch plays its own, because what it plays depends on which way it goes. */
    cue: Feel.Cue? = when (role) { Role.Switch -> null; Role.Tab -> Feel.Cue.SELECT; else -> Feel.Cue.TAP },
    onClick: () -> Unit,
): Modifier = composed {
    val view = LocalView.current
    val own = remember { MutableInteractionSource() }
    @Suppress("NAME_SHADOWING") val source = source ?: own
    val down = sunk(source)
    val size by animateFloatAsState(if (down) scale else 1f, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow), label = "press")
    val focused by source.collectIsFocusedAsState()
    drawWithContent {
        drawContent()
        // a finger never leaves focus behind, so this shows only when the keys move around
        if (focused) drawRoundRect(ring, style = Stroke(2.dp.toPx()), cornerRadius = CornerRadius(minOf(18.dp.toPx(), this.size.height / 2)))
    }.graphicsLayer {
        scaleX = size
        scaleY = size
    }.clickable(source, indication = null, enabled = enabled, role = role) {
        cue?.let { Feel.play(view, it) }
        onClick()
    }
}

@Composable
fun AccentButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) {
    if (LocalTheme.current.material3) {
        Button(
            onClick = onClick, enabled = enabled, modifier = modifier,
            shape = RoundedCornerShape(20.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
        ) {
            if (icon != null) {
                Icon(icon, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
        return
    }
    val accent = LocalTheme.current.accentColor
    Row(
        modifier.pressable(enabled, ring = Color.White, onClick = onClick)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .shadow(10.dp, CircleShape, spotColor = accent.darkened(0.08f), ambientColor = accent.darkened(0.08f))
            .clip(CircleShape).background(Brush.verticalGradient(listOf(accent.lightened(0.16f), accent.darkened(0.04f)))).heightIn(min = 44.dp).padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(19.dp), tint = onColor(accent))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = onColor(accent), style = MaterialTheme.typography.titleMedium, maxLines = 1)
    }
}

private val LocalButtonHeight = compositionLocalOf { 38.dp }

/** The buttons that close a dialog: at its end, in one line and all of one height. */
@Composable
fun ButtonRow(content: @Composable RowScope.() -> Unit) {
    CompositionLocalProvider(LocalButtonHeight provides 44.dp) {
        Row(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically, content = content,
        )
    }
}

@Composable
fun GlassButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, tint: Color = Ink, enabled: Boolean = true, onArt: Boolean = false, onClick: () -> Unit) {
    if (LocalTheme.current.material3) {
        val danger = tint == Danger
        OutlinedButton(
            onClick = onClick, enabled = enabled, modifier = modifier,
            shape = RoundedCornerShape(20.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant),
        ) {
            if (icon != null) {
                Icon(icon, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
        return
    }
    Row(
        modifier.pressable(enabled, onClick = onClick).graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .glass(CircleShape, if (onArt) LocalTheme.current.cardColor.copy(alpha = 0.55f) else CardBase).heightIn(min = LocalButtonHeight.current).padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(17.dp), tint = tint)
            Spacer(Modifier.width(6.dp))
        }
        Text(text, color = tint, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
fun RoundButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, tint: Color = Ink, size: Dp = 40.dp, onArt: Boolean = false, onClick: () -> Unit) {
    if (LocalTheme.current.material3) {
        FilledTonalIconButton(
            onClick = onClick, modifier = modifier.size(size),
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = if (tint == Danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        ) { Icon(icon, label, Modifier.size(size * 0.5f)) }
        return
    }
    val base = if (onArt) LocalTheme.current.cardColor.copy(alpha = 0.55f) else CardBase
    Box(modifier.pressable(scale = 0.9f, onClick = onClick).size(size).glass(CircleShape, base), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(size * 0.5f), tint = tint)
    }
}

/** Tabs in one glass capsule; the light pill slides to the chosen one. */
@Composable
fun Segmented(options: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    if (options.isEmpty()) return
    val safe = selected.coerceIn(0, options.lastIndex)
    if (LocalTheme.current.material3) {
        SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
            options.forEachIndexed { index, option ->
                SegmentedButton(
                    selected = index == safe,
                    onClick = { onSelect(index) },
                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                    icon = {},
                    label = {
                        Text(
                            option, style = MaterialTheme.typography.labelLarge,
                            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                        )
                    },
                )
            }
        }
        return
    }
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    // on a pane of glass (the in-game menu, the editor) it is as thin as the chips there
    BoxWithConstraints(modifier.height(38.dp).glass(CircleShape, if (LocalBare.current) SurfaceInk.copy(alpha = 0.10f) else CardBase).padding(3.dp)) {
        // Four tabs (the library's shelves, for one) still fit side by side on a phone; squeezing them all into
        // the capsule is better than hiding the last ones behind a scroll. Only five or more scroll.
        val slot = if (options.size <= 4) maxWidth / options.size else maxOf(maxWidth / options.size, 102.dp)
        val total = slot * options.size
        val scrollable = total > maxWidth + 0.5.dp
        val at by animateDpAsState(slot * safe, spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow), label = "pill")
        LaunchedEffect(safe, scrollable, slot, maxWidth) {
            if (scrollable) {
                val centerPx = with(density) { (slot * safe + slot / 2 - maxWidth / 2).toPx() }.toInt().coerceAtLeast(0)
                scroll.animateScrollTo(centerPx)
            }
        }
        Box(if (scrollable) Modifier.fillMaxSize().clip(CircleShape).horizontalScroll(scroll) else Modifier.fillMaxSize()) {
            Box(Modifier.width(total).fillMaxHeight()) {
                Box(Modifier.offset(x = at).width(slot).fillMaxHeight().clip(CircleShape).background(Color(0x33FFFFFF)))
                Row(Modifier.fillMaxSize()) {
                    options.forEachIndexed { index, option ->
                        val color by animateColorAsState(if (index == safe) Ink else InkSoft, label = "tab")
                        Box(
                            Modifier.width(slot).fillMaxHeight().clip(CircleShape)
                                .pressable(role = Role.Tab) { onSelect(index) }
                                .padding(horizontal = if (options.size <= 4) 4.dp else 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                option,
                                color = color,
                                style = MaterialTheme.typography.labelLarge,
                                textAlign = TextAlign.Center,
                                softWrap = false,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun Chip(text: String, modifier: Modifier = Modifier, strong: Boolean = false) {
    if (LocalTheme.current.material3) {
        Surface(
            modifier = modifier,
            shape = CircleShape,
            color = if (strong) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
            contentColor = if (strong) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
        ) {
            Text(text, Modifier.padding(horizontal = 9.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
        return
    }
    Text(
        text,
        modifier.clip(CircleShape).background(if (strong) AccentBrush else SolidColor(Color(0xA6101012)))
            .border(1.dp, Color(0x33FFFFFF), CircleShape).padding(horizontal = 9.dp, vertical = 4.dp),
        color = if (strong) OnAmber else Ink, style = MaterialTheme.typography.labelSmall, maxLines = 1,
    )
}

/** A toggle inside a row that already flips on press (see [SettingRow]) is not a focus stop of its own. */
private val LocalToggleFocusable = staticCompositionLocalOf { true }

@Composable
fun Toggle(checked: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val toggleFocusable = LocalToggleFocusable.current
    if (LocalTheme.current.material3) {
        Switch(
            checked = checked, onCheckedChange = onChange, enabled = enabled,
            modifier = modifier.focusProperties { canFocus = toggleFocusable },
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                uncheckedBorderColor = MaterialTheme.colorScheme.outline,
            ),
        )
        return
    }
    val view = LocalView.current
    val at by animateDpAsState(if (checked) 20.dp else 2.dp, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium), label = "knob")
    val track by animateColorAsState(if (checked) LocalTheme.current.accentColor.darkened(0.08f) else Color(0x33FFFFFF), label = "track")
    Box(modifier.size(46.dp, 28.dp).alpha(if (enabled) 1f else 0.45f).focusProperties { canFocus = toggleFocusable && enabled }.pressable(enabled, scale = 0.94f, role = Role.Switch) {
        Feel.play(view, if (checked) Feel.Cue.OFF else Feel.Cue.ON)
        onChange(!checked)
    }.clip(CircleShape).background(track)) {
        Box(Modifier.offset(x = at, y = 2.dp).size(24.dp).shadow(4.dp, CircleShape).clip(CircleShape).background(Color.White))
    }
}

/** Lines inside a dialog stand closer than the ones of a page. */
private val LocalInDialog = staticCompositionLocalOf { false }

/** One line of a settings list. */
@Composable
fun SettingRow(
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    value: String? = null,
    onClick: (() -> Unit)? = null,
    /** For a game's own value: lights the line's icon and offers the way back to the container's. */
    own: (() -> Unit)? = null,
    icon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    /** A component's logo, in the icon's place. */
    mark: Mark? = null,
    /** A row that cannot be chosen in this mode: shown, but greyed out. */
    enabled: Boolean = true,
    /** The environment variable(s) the setting really sets, under the explanation, so that the plain name can be found by its real one. */
    variable: String? = null,
    /** A small mark right after the name, such as "Official". */
    tag: String? = null,
    /** Lights the line's icon tile, as [own] does, without the way back. */
    iconLit: Boolean = false,
    /** Keeps a trailing switch focusable even though the row itself is clickable. */
    focusToggleAtTrailing: Boolean = false,
) {
    val tight = LocalInDialog.current
    val pad = LocalPadScope.current
    val open = onClick?.let { go -> { pad?.memory?.value = title; go() } }
    Row(
        modifier.fillMaxWidth().then(if (enabled) Modifier else Modifier.alpha(0.45f)).then(if (open != null) Modifier.padReturn(title).pressable(scale = 0.985f, onClick = open) else Modifier)
            .heightIn(min = if (tight) 42.dp else 50.dp).padding(horizontal = if (tight) 8.dp else 12.dp, vertical = if (tight) 6.dp else 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (mark != null) {
            MarkTile(mark, lit = iconLit || own != null)
            Spacer(Modifier.width(12.dp))
        } else if (icon != null) {
            IconTile(icon, lit = iconLit || own != null)
            Spacer(Modifier.width(12.dp))
        } else Spacer(Modifier.width(if (tight) 2.dp else 4.dp))
        NameAndValue(title, value, detail, variable, if (own != null) Amber else InkSoft, Modifier.weight(1f), tag)
        if (own != null) {
            Spacer(Modifier.width(8.dp))
            RoundButton(Icons.Undo, "Use the container's", size = 28.dp, tint = Amber, onClick = own)
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            // the row itself flips/presses, so a trailing toggle inside it is not a second focus stop
            CompositionLocalProvider(LocalToggleFocusable provides (onClick == null || focusToggleAtTrailing)) { trailing() }
        } else if (onClick != null) {
            Icon(Icons.Forward, null, Modifier.size(18.dp), tint = InkFaint)
        }
    }
}

/** The small square an icon sits in; lit amber where a game keeps its own value. */
@Composable
fun IconTile(icon: ImageVector, lit: Boolean = false, modifier: Modifier = Modifier) {
    if (LocalTheme.current.material3) {
        Surface(
            modifier = modifier.size(32.dp), shape = RoundedCornerShape(10.dp),
            color = if (lit) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = if (lit) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        ) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(18.dp)) }
        }
        return
    }
    Box(modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(if (lit) Amber.copy(alpha = 0.22f) else SurfaceInk.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(18.dp), tint = if (lit) Amber else InkSoft)
    }
}

/**
 * A setting's name, its value and the line of explanation. The value stands at the right where the name still fits on
 * one line beside it, and under the name where it does not, so that neither is ever squeezed into a narrow column.
 */
@Composable
private fun NameAndValue(title: String, value: String?, detail: String?, variable: String?, valueColor: Color, modifier: Modifier, tag: String? = null) {
    Layout(
        content = {
            Row(Modifier.layoutId("title"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, Modifier.weight(1f, fill = false), color = Ink, style = MaterialTheme.typography.bodyLarge)
                if (tag != null) Text(
                    tag, Modifier.clip(RoundedCornerShape(6.dp)).background(Amber.copy(alpha = 0.22f)).padding(horizontal = 7.dp, vertical = 2.dp),
                    color = Amber, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                )
            }
            if (value != null) Text(
                value, Modifier.layoutId("value"), color = valueColor, style = MaterialTheme.typography.bodyMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) Text(detail, Modifier.layoutId("detail"), color = InkFaint, style = MaterialTheme.typography.bodySmall)
            if (variable != null) Text(
                variable, Modifier.layoutId("variable"), color = InkFaint.copy(alpha = 0.8f),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
            )
        },
        modifier = modifier,
    ) { parts, constraints ->
        fun part(id: String) = parts.firstOrNull { it.layoutId == id }
        val room = constraints.maxWidth
        val gap = 10.dp.roundToPx()
        val name = part("title")!!
        val wanted = part("value")?.maxIntrinsicWidth(constraints.maxHeight) ?: 0
        val beside = wanted in 1..(room * 0.58f).toInt() && name.maxIntrinsicWidth(constraints.maxHeight) <= room - wanted - gap
        val loose = Constraints(maxWidth = room)
        val side = if (beside) part("value")!!.measure(Constraints(maxWidth = wanted)) else null
        val column = if (side != null) Constraints(maxWidth = room - side.width - gap) else loose
        val first = name.measure(column)
        val under = if (side == null) part("value")?.measure(loose) else null
        val last = part("detail")?.measure(column)
        val named = part("variable")?.measure(column)
        val tall = first.height + (under?.height ?: 0) + (last?.height ?: 0) + (named?.height ?: 0)
        val height = maxOf(tall, side?.height ?: 0, constraints.minHeight)
        layout(room, height) {
            var y = (height - tall) / 2
            first.placeRelative(0, y)
            y += first.height
            under?.let {
                it.placeRelative(0, y)
                y += it.height
            }
            last?.placeRelative(0, y)
            y += last?.height ?: 0
            named?.placeRelative(0, y)
            side?.placeRelative(room - side.width, (height - side.height) / 2)
        }
    }
}

@Composable
fun SettingsGroup(title: String?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val bare = LocalBare.current
    if (LocalTheme.current.material3) {
        Column(modifier.fillMaxWidth()) {
            if (title != null) Text(
                com.orion.emu.i18n.Tr.t(title),
                Modifier.padding(start = if (bare) 4.dp else 12.dp, bottom = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge,
            )
            if (bare) Column(Modifier.fillMaxWidth(), content = content)
            else Surface(
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) { Column(Modifier.fillMaxWidth(), content = content) }
        }
        return
    }
    Column(modifier.fillMaxWidth()) {
        if (title != null) Text(
            com.orion.emu.i18n.Tr.t(title).uppercase(), Modifier.padding(start = if (bare) 6.dp else 16.dp, bottom = if (bare) 2.dp else 6.dp),
            // section labels sit on the background, not on the card below them (unless headings are customised)
            color = (if (LocalTheme.current.customHeadingColor) Color(LocalTheme.current.headingColor) else onColor(LocalTheme.current.backgroundColor)).copy(alpha = if (bare) 0.68f else 0.46f), style = MaterialTheme.typography.labelMedium.copy(shadow = Halo),
        )
        val themeNow = LocalTheme.current
        val card = if (bare) Modifier else if (themeNow.cardBlur && LocalHazeActive.current) Modifier.blurredGlass(RoundedCornerShape(20.dp), themeNow).padding(vertical = 3.dp)
        else Modifier.glass(RoundedCornerShape(20.dp), LocalCard.current).padding(vertical = 3.dp)
        Column(Modifier.fillMaxWidth().then(card), content = content)
    }
}

@Composable
fun GlassField(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    onDone: (() -> Unit)? = null,
    /** A password: shown as dots and kept from the keyboard's suggestions. */
    secret: Boolean = false,
) {
    val field = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var typing by remember { mutableStateOf(false) }
    var asked by remember { mutableStateOf(false) }
    var textValue by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    var padKeyboard by remember { mutableStateOf(false) }
    LaunchedEffect(value) {
        if (value != textValue.text) textValue = TextFieldValue(value, TextRange(value.length))
    }
    LaunchedEffect(asked) {
        if (asked) {
            runCatching { field.requestFocus() }
            if (!Pad.active) keyboard?.show()
            asked = false
        }
    }
    fun insertPadText(text: String) {
        val start = minOf(textValue.selection.start, textValue.selection.end)
        val end = maxOf(textValue.selection.start, textValue.selection.end)
        val next = textValue.text.replaceRange(start, end, text)
        textValue = TextFieldValue(next, TextRange(start + text.length))
        onChange(next)
    }
    fun padBackspace() {
        val start = minOf(textValue.selection.start, textValue.selection.end)
        val end = maxOf(textValue.selection.start, textValue.selection.end)
        val from = if (start == end) (start - 1).coerceAtLeast(0) else start
        if (from == end) return
        val next = textValue.text.replaceRange(from, end, "")
        textValue = TextFieldValue(next, TextRange(from))
        onChange(next)
    }
    val onPad = if (Pad.active && !typing) Modifier.pressable(scale = 0.99f) { typing = true; padKeyboard = true; asked = true } else Modifier
    val fieldSurface = if (LocalTheme.current.material3) Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(28.dp))
    else Modifier.fillMaxWidth().glass(CircleShape)
    Row(modifier.then(onPad).then(fieldSurface).heightIn(min = if (LocalTheme.current.material3) 56.dp else 42.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(18.dp), tint = InkSoft)
            Spacer(Modifier.width(10.dp))
        }
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(hint, color = InkFaint, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            BasicTextField(
                textValue, { textValue = it; onChange(it.text) },
                Modifier.fillMaxWidth().focusRequester(field).focusProperties { canFocus = !Pad.active || typing }
                    .onFocusChanged { if (!it.isFocused && !asked && !padKeyboard) typing = false }
                    .onPreviewKeyEvent {
                        val way = when (it.key) {
                            Key.DirectionUp -> FocusDirection.Up
                            Key.DirectionDown -> FocusDirection.Down
                            else -> return@onPreviewKeyEvent false
                        }
                        if (it.type == KeyEventType.KeyDown) {
                            typing = false
                            keyboard?.hide()
                            focus.moveFocus(way)
                        }
                        true
                    },
                singleLine = true,
                textStyle = TextStyle(color = if (LocalTheme.current.material3) MaterialTheme.colorScheme.onSurface else Ink, fontSize = MaterialTheme.typography.bodyLarge.fontSize),
                cursorBrush = SolidColor(if (LocalTheme.current.material3) MaterialTheme.colorScheme.primary else Amber),
                keyboardOptions = KeyboardOptions(
                    imeAction = if (onDone != null) ImeAction.Done else ImeAction.Default,
                    keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text, autoCorrectEnabled = !secret,
                ),
                keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            )
        }
    }
    // with a controller in use, typing happens on the pad's own keyboard instead of the touch keyboard
    if (padKeyboard) PadKeyboardDialog(
        onInput = ::insertPadText,
        onBackspace = ::padBackspace,
        onClose = { padKeyboard = false; typing = false; keyboard?.hide() },
        onDone = { padKeyboard = false; typing = false; keyboard?.hide(); onDone?.invoke() },
    )
}

/**
 * A dialog as a solid glass sheet that never grows taller than the screen. The [actions], its buttons, stay below the content
 * and in view; only the content scrolls, so that a sideways phone, which has little height, never pushes them off the screen.
 */
@Composable
fun GlassDialog(title: String, onDismiss: () -> Unit, scrolls: Boolean = true, actions: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val orientation = LocalConfiguration.current.orientation
    val thin = LocalThinDialogs.current
    // the dialog grows in, and shrinks out before it is gone; back and a tap beside it both take this road
    var leaving by remember { mutableStateOf(false) }
    val close = {
        if (!leaving) leaving = true
        Unit
    }
    val anim = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { anim.animateTo(1f, androidx.compose.animation.core.tween(170)) }
    LaunchedEffect(leaving) { if (leaving) { anim.animateTo(0f, androidx.compose.animation.core.tween(130)); onDismiss() } }
    // the dialog is told about the keyboard, to stay above it
    Dialog({ close() }, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        LaunchedEffect(orientation) { (view.parent as? DialogWindowProvider)?.window?.let { SystemBars.follow(it, orientation) } }
        LaunchedEffect(thin) { if (thin) (view.parent as? DialogWindowProvider)?.window?.setDimAmount(0f) }
        val shape = RoundedCornerShape(24.dp)
        val keyboard = WindowInsets.ime
        val density = LocalDensity.current
        // a keyboard on a sideways phone leaves room for what is typed and what it finds, no more
        val cramped by remember(orientation, density) {
            derivedStateOf { orientation == Configuration.ORIENTATION_LANDSCAPE && keyboard.getBottom(density) > 0 }
        }
        // The window covers the screen whatever the dialog's height. A window only as tall as the dialog is told of
        // less keyboard once the dialog is smaller, which made it grow, be covered and shrink again, without end.
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { close() } }
                .systemBarsPadding().imePadding().padding(horizontal = 24.dp, vertical = if (cramped) 4.dp else 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            val m3 = LocalTheme.current.material3
            val dialogBase = if (m3) Modifier.widthIn(max = 380.dp).fillMaxWidth()
                .graphicsLayer { alpha = anim.value; val k = 0.94f + 0.06f * anim.value; scaleX = k; scaleY = k }
                .clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(28.dp))
            else Modifier.widthIn(max = 380.dp).fillMaxWidth()
                .graphicsLayer { alpha = anim.value; val k = 0.94f + 0.06f * anim.value; scaleX = k; scaleY = k }
                .clip(shape).background(if (thin) ThinFill else SheetFill).background(GlassFill).border(1.dp, GlassEdge, shape)
            Column(
                dialogBase.pointerInput(Unit) { detectTapGestures {} }.padding(if (cramped) 6.dp else if (m3) 20.dp else 14.dp),
            ) {
                if (!cramped) {
                    Text(
                        title, Modifier.padding(horizontal = 8.dp),
                        color = if (m3) MaterialTheme.colorScheme.onSurface else if (LocalTheme.current.customHeadingColor) Color(LocalTheme.current.headingColor) else Ink,
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                val pad = remember { PadScope() }
                // a dialog is its own window: the page behind it loses focus, so the dialog's scope is the page definer-wise
                DisposableEffect(pad) {
                    val previous = Pad.page
                    Pad.page = pad
                    onDispose { Pad.page = previous }
                }
                LaunchedEffect(Pad.active) {
                    if (Pad.active) {
                        delay(150)
                        if (!pad.focused || pad.start != null) pad.enter()
                    }
                }
                CompositionLocalProvider(LocalInDialog provides true, LocalPadScope provides pad, LocalBare provides (thin || LocalBare.current)) {
                    val scroll = rememberScrollState()
                    Column(Modifier.weight(1f, fill = false).focusRequester(pad.whole).onFocusChanged { pad.focused = it.hasFocus }.focusGroup()) {
                        Column(
                            Modifier.weight(1f, fill = false).then(if (scrolls) Modifier.fadingEdges(scroll).verticalScroll(scroll) else Modifier),
                            content = content,
                        )
                        if (actions != null) {
                            Spacer(Modifier.height(12.dp))
                            actions()
                        }
                    }
                }
            }
        }
    }
}

/** Pick one of a few values. */
@Composable
fun <T> ChoiceDialog(
    title: String, options: List<Pair<T, String>>, selected: T?, onDismiss: () -> Unit, detail: (T) -> String? = { null }, onPick: (T) -> Unit,
) {
    GlassDialog(title, onDismiss) {
        options.forEach { (value, label) ->
            SettingRow(label, Modifier.padStart(value == selected), detail = detail(value), onClick = { onPick(value) }, trailing = {
                if (value == selected) Icon(Icons.Check, "Chosen", Modifier.size(20.dp), tint = Amber) else Spacer(Modifier.size(20.dp))
            })
        }
    }
}

@Composable
fun TextDialog(
    title: String, initial: String, hint: String, confirm: String, onDismiss: () -> Unit, allowEmpty: Boolean = false,
    /** Says why the text cannot be taken (and holds the confirm button back), or null when it can. */
    reject: (String) -> String? = { null },
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    GlassDialog(title, onDismiss) {
        val problem = reject(text.trim())
        val ok = (allowEmpty || text.isNotBlank()) && problem == null
        val done = { if (ok) onConfirm(text.trim()) }
        GlassField(text, { text = it }, hint, onDone = done)
        if (problem != null) Text(problem, Modifier.padding(start = 8.dp, top = 8.dp), color = Danger, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(16.dp))
        ButtonRow {
            GlassButton("Cancel", onClick = onDismiss)
            AccentButton(confirm, enabled = ok, onClick = done)
        }
    }
}

/** The app's slider: a thin glass track and a round knob, as light as the switches beside it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlassSlider(
    value: Float,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    onDone: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    // while a finger (or key) is driving the thumb, the slider shows the local drag value: a controlled
    // Slider whose parent updates it mid-drag can snap back to the start value when its modifier chain
    // or parent recomposes (the card-opacity slider visibly reset around the middle of its travel)
    var dragValue by remember { mutableStateOf<Float?>(null) }
    val shown = if (enabled) dragValue ?: value else value
    val part = ((shown - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    var held by remember { mutableStateOf(false) }
    val currentValue by rememberUpdatedState(shown)
    val currentChange by rememberUpdatedState(onChange)
    val currentDone by rememberUpdatedState(onDone)
    val currentEnabled by rememberUpdatedState(enabled)
    val keys = remember {
        Modifier.onFocusChanged { held = it.hasFocus }.onPreviewKeyEvent {
            if (!currentEnabled) return@onPreviewKeyEvent false
            val way = when (it.key) {
                Key.DirectionLeft -> -1
                Key.DirectionRight -> 1
                else -> return@onPreviewKeyEvent false
            }
            if (it.type == KeyEventType.KeyDown) {
                val next = (currentValue + way * (range.endInclusive - range.start) / 20f).coerceIn(range.start, range.endInclusive)
                dragValue = next
                currentChange(next)
            } else {
                dragValue = null
                currentDone?.invoke()
            }
            true
        }
    }
    val ring = if (enabled && held && Pad.active) Modifier.border(2.dp, Amber, CircleShape) else Modifier
    if (LocalTheme.current.material3) {
        Slider(
            shown, { dragValue = it; onChange(it) }, modifier.then(keys).then(ring).height(40.dp), enabled = enabled, valueRange = range,
            onValueChangeFinished = { dragValue = null; onDone?.invoke() },
        )
    } else {
        Slider(
            shown, { dragValue = it; onChange(it) }, modifier.then(keys).then(ring).height(32.dp), enabled = enabled, valueRange = range,
            onValueChangeFinished = { dragValue = null; onDone?.invoke() },
            thumb = { Box(Modifier.size(20.dp).shadow(4.dp, CircleShape).clip(CircleShape).background(Color.White)) },
            track = {
                Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(Color(0x33FFFFFF))) {
                    Box(Modifier.fillMaxWidth(part).fillMaxHeight().background(LocalTheme.current.accentColor.darkened(0.08f)))
                }
            },
        )
    }
}
