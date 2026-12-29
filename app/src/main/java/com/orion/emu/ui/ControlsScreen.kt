package com.orion.emu.ui

import android.content.Intent
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import com.orion.emu.widget.TouchscreenGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.orion.emu.ControlsEditorActivity
import com.orion.emu.library.Layout
import com.orion.emu.library.Layouts
import com.orion.emu.library.Pad
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private fun pieces(count: Int) = when (count) {
    0 -> "Nothing on it yet"
    1 -> "1 control"
    else -> "$count controls"
}

/** The touch layouts. */
@Composable
fun ControlsScreen(model: LibraryViewModel, host: Host, landscape: Boolean, padding: PaddingValues) {
    val context = LocalContext.current
    val layouts = remember { Layouts(context) }
    // read again after the editor too, which comes back as a refresh of the library
    val all by produceState<List<Layout>?>(null, model.revision, model.layoutRevision, model.ready) {
        value = if (model.ready) withContext(Dispatchers.IO) { layouts.list() } else null
    }
    var adding by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var opacity by remember { mutableFloatStateOf(layouts.opacity) }
    val grid = rememberLazyGridState()

    PinnedPage(
        padding, scrolled = { grid.canScrollBackward },
        header = {
            ScreenTitle("Controls", "Touch layouts for your games") {
                RoundButton(Icons.Plus, "Add a layout", tint = Amber) { adding = true }
            }
        },
    ) { inner ->
        LazyVerticalGrid(
            GridCells.Adaptive(260.dp), Modifier.fillMaxSize(), state = grid, contentPadding = inner,
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(all.orEmpty(), key = { it.id }) { layout ->
                Row(
                    Modifier.fillMaxWidth().padStart(layout.id == all?.firstOrNull()?.id).padOpens("layout ${layout.id}") { model.open(Screen.Layout(layout.id)) }.glass(RoundedCornerShape(22.dp)).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(Color(0x26FFFFFF)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Gamepad, null, Modifier.size(24.dp), tint = Amber)
                    }
                    Spacer(Modifier.width(13.dp))
                    Column(Modifier.weight(1f)) {
                        Text(layout.name, color = Ink, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(pieces(layout.pieces), color = InkFaint, style = MaterialTheme.typography.bodySmall)
                    }
                    Icon(Icons.Forward, null, Modifier.size(20.dp), tint = InkFaint)
                }
            }
            if (all?.isEmpty() == true) item(span = { GridItemSpan(maxLineSpan) }) { Empty("No layouts yet", "Make one with the + button.") }
            if (all != null) item(span = { GridItemSpan(maxLineSpan) }) {
                SettingsGroup(null, Modifier.padding(top = 6.dp)) {
                    SettingRow("Button opacity", detail = "How strongly touch controls show over a game", value = "${(opacity * 100).roundToInt()} %", icon = Icons.Eye)
                    GlassSlider(
                        opacity, { opacity = (it * 20).roundToInt() / 20f }, Modifier.padding(start = 18.dp, end = 18.dp, bottom = 6.dp), range = 0.1f..1f,
                        onDone = { layouts.opacity = opacity },
                    )
                }
            }
            if (all != null) item(span = { GridItemSpan(maxLineSpan) }) { TouchscreenMouseSettings() }
            if (all != null) item(span = { GridItemSpan(maxLineSpan) }) { PadKeyboardSettings() }
        }
    }

    if (adding) GlassDialog("Add a layout", { adding = false }) {
        SettingRow("Empty layout", detail = "Place the buttons yourself", icon = Icons.Add, onClick = {
            adding = false
            naming = true
        })
        SettingRow("Ready-made", detail = "Layouts others made for particular games, from the Winlator project on GitHub", icon = Icons.Globe, onClick = {
            adding = false
            ready = true
        })
        SettingRow("From a file", detail = "An .icp file on the phone", icon = Icons.Folder, onClick = {
            adding = false
            host.pickFile { model.importLayout(it) }
        })
    }
    if (naming) TextDialog("New layout", "", "Name", "Create", { naming = false }) {
        naming = false
        model.createLayout(it)
    }
    if (ready) ReadyMade(model) { ready = false }
}

/** How the controller's keyboard looks, in every place a controller types. */
@Composable
private fun PadKeyboardSettings() {
    val context = LocalContext.current
    val prefs = remember { PreferenceManager.getDefaultSharedPreferences(context) }
    var size by remember { mutableFloatStateOf(prefs.getFloat(PadKeyboardPrefs.SIZE, 0.9f)) }
    var opacity by remember { mutableFloatStateOf(prefs.getFloat(PadKeyboardPrefs.OPACITY, 0.92f)) }
    var position by remember { mutableStateOf(prefs.getInt(PadKeyboardPrefs.POSITION, 2)) }
    var side by remember { mutableStateOf(prefs.getInt(PadKeyboardPrefs.SIDE, 1)) }

    SettingsGroup("Controller keyboard", Modifier.padding(top = 6.dp)) {
        SettingRow("Size", value = "${(size * 100).roundToInt()} %")
        GlassSlider(
            size, { size = (it * 20).roundToInt() / 20f }, Modifier.padding(horizontal = 18.dp), range = 0.4f..1.3f,
            onDone = { prefs.edit().putFloat(PadKeyboardPrefs.SIZE, size).apply() },
        )
        SettingRow("Position", detail = "Where the keyboard sits while a controller is in use")
        Segmented(listOf("Top", "Center", "Bottom"), position, Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
            position = it
            prefs.edit().putInt(PadKeyboardPrefs.POSITION, it).apply()
        }
        Segmented(listOf("Left", "Middle", "Right"), side, Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp)) {
            side = it
            prefs.edit().putInt(PadKeyboardPrefs.SIDE, it).apply()
        }
        SettingRow("Opacity", value = "${(opacity * 100).roundToInt()} %")
        GlassSlider(
            opacity, { opacity = (it * 20).roundToInt() / 20f }, Modifier.padding(horizontal = 18.dp, vertical = 6.dp), range = 0.4f..1f,
            onDone = { prefs.edit().putFloat(PadKeyboardPrefs.OPACITY, opacity).apply() },
        )
    }
}

/** How the touchscreen mouse behaves, in every game. It is switched on per game, in the game menu. */
@Composable
private fun TouchscreenMouseSettings() {
    val context = LocalContext.current
    val prefs = remember { PreferenceManager.getDefaultSharedPreferences(context) }
    var swipeScrolls by remember { mutableStateOf(prefs.getBoolean(TouchscreenGestures.SWIPE_SCROLLS, false)) }
    var longPress by remember { mutableFloatStateOf(prefs.getInt(TouchscreenGestures.LONG_PRESS_MS, 500).toFloat()) }
    var jitter by remember { mutableStateOf(prefs.getInt(TouchscreenGestures.JITTER, 1)) }
    var speed by remember { mutableFloatStateOf(prefs.getFloat(TouchscreenGestures.SCROLL_SPEED, 1f)) }

    SettingsGroup("Touchscreen mouse", Modifier.padding(top = 6.dp)) {
        SettingRow("One-finger swipe", detail = "Turn the mode on in the game menu, under Input controls", icon = Icons.Pointer)
        Segmented(listOf("Drag", "Scroll"), if (swipeScrolls) 1 else 0, Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
            swipeScrolls = it == 1
            prefs.edit().putBoolean(TouchscreenGestures.SWIPE_SCROLLS, swipeScrolls).apply()
        }
        SettingRow("Long-press time", value = "${longPress.roundToInt()} ms")
        GlassSlider(
            longPress, { longPress = (it / 50).roundToInt() * 50f }, Modifier.padding(horizontal = 18.dp), range = 250f..1000f,
            onDone = { prefs.edit().putInt(TouchscreenGestures.LONG_PRESS_MS, longPress.roundToInt()).apply() },
        )
        SettingRow("Jitter tolerance", detail = "How far a finger may wobble and still count as a tap")
        Segmented(listOf("Low", "Medium", "High"), jitter, Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
            jitter = it
            prefs.edit().putInt(TouchscreenGestures.JITTER, it).apply()
        }
        SettingRow("Scroll speed", value = "${(speed * 100).roundToInt()} %")
        GlassSlider(
            speed, { speed = (it * 20).roundToInt() / 20f }, Modifier.padding(horizontal = 18.dp), range = 0.25f..3f,
            onDone = { prefs.edit().putFloat(TouchscreenGestures.SCROLL_SPEED, speed).apply() },
        )
        PrefSwitch(prefs, TouchscreenGestures.SHOW_POINTER, "Show mouse pointer")
        PrefSwitch(prefs, TouchscreenGestures.PINCH_ZOOM, "Pinch to zoom", "Sends Ctrl and the mouse wheel")
        PrefSwitch(prefs, TouchscreenGestures.HOLD_RING, "Ring when a hold registers")
        PrefSwitch(prefs, TouchscreenGestures.HOLD_VIBRATE, "Vibrate when a hold registers")
        PrefSwitch(prefs, TouchscreenGestures.KEYBOARD_TAP, "Three-finger tap for the keyboard")
    }
}

@Composable
private fun PrefSwitch(prefs: SharedPreferences, key: String, title: String, detail: String? = null) {
    var on by remember { mutableStateOf(prefs.getBoolean(key, true)) }
    val change = { value: Boolean ->
        on = value
        prefs.edit().putBoolean(key, value).apply()
    }
    SettingRow(title, detail = detail, onClick = { change(!on) }, trailing = { Toggle(on, onChange = change) })
}

@Composable
private fun ReadyMade(model: LibraryViewModel, close: () -> Unit) {
    LaunchedEffect(Unit) { model.lookForLayouts() }
    val missing = missingLink()
    OnReconnect { if (model.readyLayouts == null) model.lookForLayouts() }
    var term by remember { mutableStateOf("") }
    var added by remember { mutableStateOf(emptySet<String>()) }
    val names = model.readyLayouts
    val found = remember(names, term) { names.orEmpty().filter { it.contains(term.trim(), ignoreCase = true) } }
    GlassDialog("Ready-made layouts", close, scrolls = false) {
        if (names == null && missing != null) OfflineCard(missing, "Ready-made layouts are downloaded from the internet.")
        else if (names == null) {
            Text(
                if (model.readyLayoutsFailed) "The list could not be read." else "Looking…",
                Modifier.padding(horizontal = 6.dp, vertical = 8.dp), color = InkSoft, style = MaterialTheme.typography.bodyMedium,
            )
            if (model.readyLayoutsFailed) GlassButton("Try again", icon = Icons.Sync) { model.lookForLayouts() }
        } else {
            GlassField(term, { term = it }, "Search", icon = Icons.Search)
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(found, key = { it }) { name ->
                    SettingRow(name.removeSuffix(".icp"), onClick = {
                        if (name !in added) {
                            added = added + name
                            model.addReadyLayout(name)
                        }
                    }, trailing = { if (name in added) Tick(true) else Icon(Icons.Plus, "Add", Modifier.size(20.dp), tint = InkFaint) })
                }
            }
        }
    }
}

/** One layout: its buttons, and what physical controllers do under it. */
@Composable
fun LayoutScreen(model: LibraryViewModel, id: Int) {
    val context = LocalContext.current
    val layouts = remember { Layouts(context) }
    val layout by produceState<Layout?>(null, model.revision, model.layoutRevision, id) {
        value = withContext(Dispatchers.IO) { layouts.list().firstOrNull { it.id == id } }
    }
    val pads by produceState<List<Pad>>(emptyList(), model.revision, model.layoutRevision, id) {
        value = withContext(Dispatchers.IO) { runCatching { layouts.controllers(id) }.getOrDefault(emptyList()) }
    }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var forgetting by remember { mutableStateOf<Pad?>(null) }
    val now = layout ?: return
    val list = rememberLazyListState()
    val screen = LocalScreenful.current
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    val page = PaddingValues(
        start = safe.calculateStartPadding(direction) + screen.gutter, end = safe.calculateEndPadding(direction) + screen.gutter,
        top = safe.calculateTopPadding() + 10.dp, bottom = safe.calculateBottomPadding() + 16.dp,
    )
    val wide = Modifier.widthIn(max = 620.dp)

    PinnedPage(page, scrolled = { list.canScrollBackward }, header = { ScreenTitle(now.name, "Touch layout", wide, onBack = { model.back() }) }) { inner ->
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = inner, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item {
                SettingsGroup(null, wide) {
                    SettingRow("Edit the controls", detail = pieces(now.pieces), icon = Icons.Sliders, onClick = {
                        context.startActivity(Intent(context, ControlsEditorActivity::class.java).putExtra("profile_id", id))
                    })
                    SettingRow("Rename", icon = Icons.Pencil, onClick = { renaming = true })
                    SettingRow("Duplicate", icon = Icons.Copy, onClick = { model.duplicateLayout(id) })
                    SettingRow("Export", detail = "To the Orion folder", icon = Icons.Save, onClick = { model.exportLayout(id) })
                    SettingRow("Delete", icon = Icons.Trash, onClick = { deleting = true })
                }
            }
            item {
                SettingsGroup("Controllers", wide) {
                    if (pads.isEmpty()) SettingRow("No controller connected", detail = "Connect one to choose what its buttons do under this layout", icon = Icons.Pad)
                    pads.forEach { pad ->
                        val bound = when (pad.bindings) {
                            0 -> "Nothing changed"
                            1 -> "1 binding"
                            else -> "${pad.bindings} bindings"
                        }
                        SettingRow(
                            pad.name, detail = if (pad.connected) "Connected · $bound" else "Not connected · $bound", icon = Icons.Pad,
                            onClick = { model.open(Screen.Controller(id, pad.id, pad.name)) },
                            trailing = if (pad.bindings > 0) ({ RoundButton(Icons.Trash, "Forget ${pad.name}", size = 34.dp) { forgetting = pad } }) else null,
                        )
                    }
                }
            }
        }
    }

    if (renaming) TextDialog("Rename", now.name, "Name", "Rename", { renaming = false }) {
        renaming = false
        model.renameLayout(id, it)
    }
    if (deleting) GlassDialog(
        "Delete ${now.name}?", { deleting = false },
        actions = {
            ButtonRow {
                GlassButton("Cancel") { deleting = false }
                GlassButton("Delete", tint = Danger) {
                    deleting = false
                    model.deleteLayout(id)
                }
            }
        },
    ) {
    }
    forgetting?.let { pad ->
        GlassDialog(
            "Forget ${pad.name}'s bindings?", { forgetting = null },
            actions = {
                ButtonRow {
                    GlassButton("Cancel") { forgetting = null }
                    GlassButton("Forget", tint = Danger) {
                        forgetting = null
                        model.forgetController(id, pad.id)
                    }
                }
            },
        ) {
        }
    }
}
