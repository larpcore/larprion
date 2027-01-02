package com.orion.emu

import com.orion.emu.ui.GlassSlider
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.orion.emu.core.AppUtils
import com.orion.emu.inputcontrols.Binding
import com.orion.emu.inputcontrols.ControlElement
import com.orion.emu.inputcontrols.ControlsHistory
import com.orion.emu.inputcontrols.ControlsProfile
import com.orion.emu.inputcontrols.InputControlsManager
import com.orion.emu.ui.ActionPicker
import com.orion.emu.ui.Amber
import com.orion.emu.ui.AmberDeep
import com.orion.emu.ui.ChoiceDialog
import com.orion.emu.ui.GlassDialog
import com.orion.emu.ui.Danger
import com.orion.emu.ui.Icons
import com.orion.emu.ui.Ink
import com.orion.emu.ui.InkFaint
import com.orion.emu.ui.OrionTheme
import com.orion.emu.ui.LocalTheme
import com.orion.emu.ui.ThemeBackground
import com.orion.emu.ui.RoundButton
import com.orion.emu.ui.Segmented
import com.orion.emu.ui.SettingRow
import com.orion.emu.ui.SettingsGroup
import com.orion.emu.ui.TextDialog
import com.orion.emu.ui.Toggle
import com.orion.emu.ui.actionName
import com.orion.emu.ui.fadingEdges
import androidx.compose.runtime.CompositionLocalProvider
import com.orion.emu.ingame.MENU_BACKING
import com.orion.emu.ingame.madeira
import com.orion.emu.ui.LocalBare
import com.orion.emu.ui.LocalThinDialogs
import com.orion.emu.ui.glass
import com.orion.emu.ui.nightSky
import com.orion.emu.widget.InputControlsView
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val PanelWidth = 320.dp
// the room the bar takes up at either end of the screen, with a little to spare
private val BarWidth = 470.dp
private val BarDepth = 72.dp

private fun typeName(type: ControlElement.Type) = when (type) {
    ControlElement.Type.BUTTON -> "Button"
    ControlElement.Type.D_PAD -> "D-pad"
    ControlElement.Type.RANGE_BUTTON -> "Row of keys"
    ControlElement.Type.STICK -> "Stick"
    ControlElement.Type.TRACKPAD -> "Trackpad"
}

private fun rangeName(range: ControlElement.Range) = when (range) {
    ControlElement.Range.FROM_A_TO_Z -> "Letters, A to Z"
    ControlElement.Range.FROM_0_TO_9 -> "Digits, 0 to 9"
    ControlElement.Range.FROM_F1_TO_F12 -> "F1 to F12"
    ControlElement.Range.FROM_NP0_TO_NP9 -> "Number pad, 0 to 9"
}

private val shapes = listOf(
    ControlElement.Shape.CIRCLE to "Round", ControlElement.Shape.SQUARE to "Small",
    ControlElement.Shape.RECT to "Wide", ControlElement.Shape.ROUND_RECT to "Pill",
)

/** Places the buttons, sticks and pads of one touch layout and says what each of them does. */
class ControlsEditorActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppUtils.hideSystemUI(this)
        val profile = InputControlsManager.loadProfile(this, ControlsProfile.getProfileFile(this, intent.getIntExtra("profile_id", 0)))
        if (profile == null) {
            finish()
            return
        }
        com.orion.emu.ui.ThemeStore.init(this)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(com.orion.emu.ui.ThemeStore.active.backgroundColor.toArgb()))
        setContent { OrionTheme { Editor(profile) { finish() } } }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) AppUtils.hideSystemUI(this)
    }
}

/** How see-through the controls are, as the player keeps it: the editor shows them as they will look in the game. */
private fun savedOpacity(context: android.content.Context): Float =
    androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getFloat("overlay_opacity", InputControlsView.DEFAULT_OVERLAY_OPACITY)

@Composable
private fun Editor(profile: ControlsProfile, close: () -> Unit) {
    val context = LocalContext.current
    val view = remember {
        InputControlsView(context).apply {
            setEditMode(true)
            setOverlayOpacity(savedOpacity(context).coerceAtLeast(0.3f))
            this.profile = profile
        }
    }
    ControlsEditorBody(view, profile, live = false, close = close)
}

/** What everything the editor opens is made of: thin glass, as in the in-game menu. */
@Composable
internal fun ControlsEditorBody(
    view: InputControlsView, profile: ControlsProfile, live: Boolean, close: () -> Unit,
    place: (String, android.graphics.Rect?) -> Unit = { _, _ -> },
) = CompositionLocalProvider(LocalThinDialogs provides true) { EditorContent(view, profile, live, close, place) }

/**
 * The editor's bar and card over a layout. [live] is for editing over a running game: the view is the game's own, the
 * game stays in sight behind it, and nothing is drawn but what the editor needs.
 */
@Composable
private fun EditorContent(
    view: InputControlsView, profile: ControlsProfile, live: Boolean, close: () -> Unit,
    /** Told where each part of the editor lies (and when it is gone), so that a host can give every other touch to the layout itself. */
    place: (String, android.graphics.Rect?) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    var selected by remember { mutableStateOf<ControlElement?>(null) }
    var setting by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var layoutMenu by remember { mutableStateOf(false) }
    // rises with every change to the controls, which are not something Compose can watch
    var version by remember { mutableIntStateOf(0) }
    // every change is kept, so that any of them can be taken back
    val history = remember { ControlsHistory() }
    // [0]: the layout is loaded and the first state is kept; [1]: a state is being put back, which is not a change
    val flags = remember { BooleanArray(2) }
    remember {
        view.setEditListener {
            selected = view.selectedElement
            dragging = view.isDragging
            if (selected == null) setting = false
            if (flags[0] && !flags[1] && !view.isDragging) history.record(profile.snapshot())
            version++
        }
    }
    LaunchedEffect(Unit) {
        while (!profile.isElementsLoaded || view.width == 0) delay(40)
        history.record(profile.snapshot())
        flags[0] = true
        version++
    }

    fun commit() {
        history.record(profile.snapshot())
        version++
    }

    fun goTo(state: String?) {
        if (state == null) return
        flags[1] = true
        view.restoreLayout(state)
        flags[1] = false
        selected = null
        setting = false
        version++
    }

    fun changed() {
        profile.save()
        view.invalidate()
        commit()
    }

    fun delete() {
        view.removeElement()
        selected = null
        setting = false
        commit()
    }

    BackHandler(setting) { setting = false }
    BackHandler(layoutMenu) { layoutMenu = false }

    val editorTheme = LocalTheme.current
    val editorCustomBg = editorTheme.customBackground && java.io.File(editorTheme.backgroundImagePath).isFile
    BoxWithConstraints(
        if (live) Modifier.fillMaxSize()
        else Modifier.fillMaxSize().then(if (!editorCustomBg && !editorTheme.gradientBackground) Modifier.nightSky() else Modifier),
    ) {
        if (!live) ThemeBackground(editorTheme)
        if (!live) AndroidView({ view }, Modifier.fillMaxSize())

        val element = selected
        val panelWidth = minOf(PanelWidth, maxWidth * 0.44f)
        val density = LocalDensity.current
        val wide = with(density) { maxWidth.toPx() }
        val tall = with(density) { maxHeight.toPx() }
        // the bar goes to whichever end hides less: never over the chosen control if it can be helped, and as few others
        val barAtBottom = remember(version, selected, wide, tall) {
            with(density) {
                val half = BarWidth.toPx() / 2
                val deep = BarDepth.toPx()
                fun hidden(top: Float, bottom: Float) = profile.elements.sumOf { control ->
                    val box = control.boundingBox
                    val covered = box.right > wide / 2 - half && box.left < wide / 2 + half && box.bottom > top && box.top < bottom
                    val weight: Int = if (!covered) 0 else if (control == selected) 100 else 1
                    weight
                }
                profile.isElementsLoaded && hidden(tall - deep, tall) < hidden(0f, deep)
            }
        }
        // the card stands on the side that hides less of the chosen control, and across from it when neither hides any
        val cardOnLeft = remember(version, selected, wide) {
            val box = selected?.boundingBox ?: return@remember false
            val card = with(density) { panelWidth.toPx() }
            val onLeft = (minOf(box.right.toFloat(), card) - box.left).coerceAtLeast(0f)
            val onRight = (box.right - maxOf(box.left.toFloat(), wide - card)).coerceAtLeast(0f)
            if (onLeft != onRight) onLeft < onRight else box.centerX() > wide / 2
        }
        val place by animateFloatAsState(if (barAtBottom) 1f else -1f, spring(0.86f, Spring.StiffnessMediumLow), label = "bar")

        // while the card is open it carries the actions itself, and nothing else lies over the layout
        AnimatedVisibility(
            !dragging && !(setting && element != null), Modifier.align(BiasAlignment(0f, place)),
            enter = fadeIn(), exit = fadeOut(),
        ) {
            DisposableEffect(Unit) { onDispose { place("bar", null) } }
            Column(
                Modifier.onGloballyPositioned { place("bar", it.boundsInRoot().let { r -> android.graphics.Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt()) }) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val hint: @Composable () -> Unit = {
                    if (element == null) Text(
                        "Drag a control to move it. Tap an empty spot, then + to add one there.",
                        Modifier.padding(vertical = 6.dp).madeira(14.dp, MENU_BACKING).padding(horizontal = 14.dp, vertical = 6.dp),
                        color = InkFaint, style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (barAtBottom) hint()
                Row(
                    Modifier.madeira(26.dp, MENU_BACKING).pointerInput(Unit) { detectTapGestures {} }.padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RoundButton(Icons.Back, "Done", onArt = true) { close() }
                    Text(
                        profile.name, Modifier.widthIn(min = 90.dp, max = 170.dp).padding(horizontal = 12.dp),
                        color = Ink, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    RoundButton(Icons.UndoStep, "Undo", tint = if (history.canUndo()) Ink else InkFaint, onArt = true) { goTo(history.undo()) }
                    Spacer(Modifier.width(4.dp))
                    RoundButton(Icons.RedoStep, "Redo", tint = if (history.canRedo()) Ink else InkFaint, onArt = true) { goTo(history.redo()) }
                    Spacer(Modifier.width(8.dp))
                    RoundButton(Icons.Plus, "Add a control", tint = Amber, onArt = true) {
                        view.addElement()
                        selected = view.selectedElement
                        commit()
                    }
                    if (element != null) {
                        Spacer(Modifier.width(6.dp))
                        RoundButton(Icons.Copy, "Copy this control", onArt = true) {
                            view.duplicateElement()
                            selected = view.selectedElement
                            commit()
                        }
                        Spacer(Modifier.width(6.dp))
                        RoundButton(Icons.Sliders, "Set up this control", onArt = true) { setting = true }
                        Spacer(Modifier.width(6.dp))
                        RoundButton(Icons.Trash, "Delete this control", tint = Danger, onArt = true) { delete() }
                    }
                    Spacer(Modifier.width(6.dp))
                    RoundButton(Icons.More, "The whole layout", onArt = true) { layoutMenu = true }
                }
                if (!barAtBottom) hint()
            }
        }

        AnimatedVisibility(
            setting && element != null && !dragging, Modifier.align(if (cardOnLeft) Alignment.CenterStart else Alignment.CenterEnd),
            enter = slideInHorizontally { if (cardOnLeft) -it else it } + fadeIn(), exit = slideOutHorizontally { if (cardOnLeft) -it else it } + fadeOut(),
        ) {
            // kept while it slides away, after the selection is gone
            val shown = remember { mutableStateOf(element) }
            if (element != null) shown.value = element
            DisposableEffect(Unit) { onDispose { place("card", null) } }
            shown.value?.let {
                key(it) {
                    Box(Modifier.onGloballyPositioned { c -> place("card", c.boundsInRoot().let { r -> android.graphics.Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt()) }) }) {
                        Panel(view, it, panelWidth, version, ::changed, ::delete) { setting = false }
                    }
                }
            }
        }
    }

    if (layoutMenu) LayoutDialog(
        view, history.canUndo(), { layoutMenu = false },
        mirror = {
            view.mirrorLayout()
            commit()
        },
        revert = { goTo(history.revertToStart()) },
    )
}

/** What is done to all the controls at once, and how they look. */
@Composable
private fun LayoutDialog(view: InputControlsView, changedSinceOpen: Boolean, close: () -> Unit, mirror: () -> Unit, revert: () -> Unit) {
    val context = LocalContext.current
    var opacity by remember { mutableFloatStateOf(view.overlayOpacity) }
    GlassDialog("Whole layout", close) {
        SettingsGroup(null) {
            SettingRow("Turn left and right around", detail = "For the other hand", icon = Icons.Mirror, onClick = {
                mirror()
                close()
            })
            if (changedSinceOpen) SettingRow("Back to how it was", detail = "Undoes everything since you opened this", icon = Icons.UndoStep, onClick = {
                revert()
                close()
            })
        }
        SettingsGroup("How they look") {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Strength", color = Ink, style = MaterialTheme.typography.bodyLarge)
                GlassSlider(
                    opacity, {
                        opacity = (it * 20).roundToInt() / 20f
                        view.setOverlayOpacity(opacity)
                        view.invalidate()
                    }, Modifier.weight(1f).padding(horizontal = 12.dp), range = 0.1f..1f,
                    onDone = {
                        androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).edit().putFloat("overlay_opacity", opacity).apply()
                    },
                )
                Text("${(opacity * 100).roundToInt()} %", color = InkFaint, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun Panel(view: InputControlsView, element: ControlElement, width: Dp, version: Int, changed: () -> Unit, delete: () -> Unit, close: () -> Unit) {
    var kinds by remember { mutableStateOf(false) }
    var ranges by remember { mutableStateOf(false) }
    var labelling by remember { mutableStateOf(false) }
    var binding by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var size by remember { mutableFloatStateOf(element.scale) }
    val type = element.type

    Column(
        Modifier.padding(8.dp).width(width - 16.dp).madeira(26.dp, MENU_BACKING)
            .pointerInput(Unit) { detectTapGestures {} },
    ) {
    // on the glass its rows draw no panes of their own, as in the in-game menu
    CompositionLocalProvider(LocalBare provides true) {
    Row(Modifier.padding(start = 20.dp, end = 10.dp, top = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(typeName(type), Modifier.weight(1f), color = Ink, style = MaterialTheme.typography.titleMedium)
        RoundButton(Icons.Trash, "Delete this control", size = 36.dp, tint = Danger, onArt = true, onClick = delete)
        Spacer(Modifier.width(8.dp))
        RoundButton(Icons.Close, "Close", size = 36.dp, onArt = true, onClick = close)
    }
    val scroll = rememberScrollState()
    Column(
        Modifier.weight(1f, fill = false).fadingEdges(scroll).verticalScroll(scroll).padding(start = 8.dp, end = 8.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingsGroup(null) {
            SettingRow("Kind", value = typeName(type), onClick = { kinds = true })
            Row(Modifier.padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Size", color = Ink, style = MaterialTheme.typography.bodyLarge)
                GlassSlider(
                    size, {
                        size = (it * 20).roundToInt() / 20f
                        element.scale = size
                        view.invalidate()
                    }, Modifier.weight(1f).padding(horizontal = 12.dp), range = 0.5f..1.5f, onDone = changed,
                )
                Text("${(size * 100).roundToInt()} %", color = InkFaint, style = MaterialTheme.typography.bodyMedium)
            }
        }
        SettingsGroup(null) {
            SettingRow("Nudge", detail = "One step of the grid", trailing = {
                Row {
                    RoundButton(Icons.Left, "Left", size = 34.dp, onArt = true) { view.nudgeElement(-1, 0); changed() }
                    Spacer(Modifier.width(6.dp))
                    RoundButton(Icons.Up, "Up", size = 34.dp, onArt = true) { view.nudgeElement(0, -1); changed() }
                    Spacer(Modifier.width(6.dp))
                    RoundButton(Icons.Down, "Down", size = 34.dp, onArt = true) { view.nudgeElement(0, 1); changed() }
                    Spacer(Modifier.width(6.dp))
                    RoundButton(Icons.Right, "Right", size = 34.dp, onArt = true) { view.nudgeElement(1, 0); changed() }
                }
            })
        }
        if (type == ControlElement.Type.BUTTON) {
            Segmented(shapes.map { it.second }, shapes.indexOfFirst { it.first == element.shape }, Modifier.fillMaxWidth()) {
                element.shape = shapes[it].first
                changed()
            }
            SettingsGroup("Does") {
                BindingRow("Press", element.getBindingAt(0)) { binding = 0 to "Press" }
                BindingRow("Together with", element.getBindingAt(1)) { binding = 1 to "Together with" }
                SettingRow("Stays pressed", detail = "Until it is tapped again", trailing = {
                    Toggle(element.isToggleSwitch) {
                        element.isToggleSwitch = it
                        changed()
                    }
                })
            }
            SettingsGroup("Looks") {
                SettingRow("Label", value = element.text.ifEmpty { "From what it does" }, onClick = { labelling = true })
            }
        } else if (type == ControlElement.Type.RANGE_BUTTON) {
            SettingsGroup("Keys") {
                SettingRow("Which", value = rangeName(element.range), onClick = { ranges = true })
                SettingRow("Shown at once", value = element.bindingCount.toString(), trailing = {
                    Row {
                        RoundButton(Icons.Minus, "One fewer", size = 34.dp, onArt = true) {
                            if (element.bindingCount > 3) {
                                element.bindingCount = element.bindingCount - 1
                                changed()
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        RoundButton(Icons.Plus, "One more", size = 34.dp, onArt = true) {
                            if (element.bindingCount < 8) {
                                element.bindingCount = element.bindingCount + 1
                                changed()
                            }
                        }
                    }
                })
            }
            Segmented(listOf("Across", "Down"), if (element.orientation.toInt() == 1) 1 else 0, Modifier.fillMaxWidth()) {
                element.orientation = it.toByte()
                changed()
            }
        } else {
            SettingsGroup("Does") {
                listOf("Up", "Right", "Down", "Left").forEachIndexed { at, way -> BindingRow(way, element.getBindingAt(at)) { binding = at to way } }
            }
        }
    }
    }
    }

    if (kinds) ChoiceDialog("Kind", ControlElement.Type.values().map { it to typeName(it) }, type, { kinds = false }) {
        kinds = false
        if (it != type) {
            element.type = it
            changed()
        }
    }
    if (ranges) ChoiceDialog("Which keys", ControlElement.Range.values().map { it to rangeName(it) }, element.range, { ranges = false }) {
        ranges = false
        element.range = it
        changed()
    }
    if (labelling) TextDialog("Label", element.text, "Up to 8 letters", "Set", { labelling = false }, allowEmpty = true) {
        labelling = false
        element.text = it.take(8).uppercase()
        changed()
    }
    binding?.let { (at, way) ->
        ActionPicker(way, element.getBindingAt(at), { binding = null }) {
            binding = null
            element.setBindingAt(at, it)
            changed()
        }
    }
}

@Composable
private fun BindingRow(title: String, binding: Binding, onClick: () -> Unit) = SettingRow(title, value = actionName(binding), onClick = onClick)
