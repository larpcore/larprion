package com.orion.emu.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import com.orion.emu.library.Emulator
import com.orion.emu.library.PresetSetting
import com.orion.emu.library.Presets

@Composable
private fun pagePadding(): PaddingValues {
    val screen = LocalScreenful.current
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    return PaddingValues(
        start = safe.calculateStartPadding(direction) + screen.gutter, end = safe.calculateEndPadding(direction) + screen.gutter,
        top = safe.calculateTopPadding() + 10.dp, bottom = safe.calculateBottomPadding() + 16.dp,
    )
}

/** The sets of settings of one emulator: the built-in ones and the user's. */
@Composable
fun PresetsScreen(model: LibraryViewModel, host: Host, emulator: Emulator) {
    val context = LocalContext.current
    val presets = remember { Presets(context) }
    val all = remember(model.presetRevision) { presets.list(emulator) }
    val usual = remember(model.presetRevision) { presets.default(emulator) }
    val list = rememberLazyListState()
    val wide = Modifier.widthIn(max = 620.dp)

    PinnedPage(
        pagePadding(), scrolled = { list.canScrollBackward },
        header = {
            ScreenTitle("${emulator.title} presets", modifier = wide, onBack = { model.back() }) {
                RoundButton(Icons.Open, "Import a preset") { host.pickFile { model.importPreset(emulator, it) } }
            }
        },
    ) { inner ->
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = inner, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            for ((title, custom) in listOf("Yours" to true, "Built in" to false)) {
                val group = all.filter { it.custom == custom }
                if (group.isNotEmpty()) item {
                    SettingsGroup(title, wide.animateItem()) {
                        group.forEach { preset ->
                            SettingRow(
                                preset.name, detail = if (preset.id == usual) "New containers start with this" else null,
                                icon = if (preset.id == usual) Icons.Check else Icons.Sliders,
                                onClick = { model.open(Screen.PresetPage(emulator, preset.id)) },
                            )
                        }
                    }
                }
            }
            item {
                SettingsGroup(null, wide.animateItem()) {
                    SettingRow("New preset", detail = "Starts as a copy of the one new containers get", icon = Icons.Add, onClick = {
                        val id = presets.save(emulator, null, presets.freeName(emulator, "My preset"), presets.values(emulator, usual))
                        model.presetsChanged()
                        model.open(Screen.PresetPage(emulator, id))
                    })
                }
            }
        }
    }
}

/** One preset's settings. The user's are kept as they are changed; the built-in ones can be read and copied. */
@Composable
fun PresetScreen(model: LibraryViewModel, emulator: Emulator, id: String) {
    val context = LocalContext.current
    val presets = remember { Presets(context) }
    val preset = remember(model.presetRevision, id) { presets.list(emulator).firstOrNull { it.id == id } } ?: return
    val settings = remember { presets.settings(emulator) }
    val values = remember(model.presetRevision, id) { settings.associate { it.name to it.default } + presets.values(emulator, id) }
    val usual = remember(model.presetRevision) { presets.default(emulator) }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<PresetSetting?>(null) }
    val list = rememberLazyListState()
    val wide = Modifier.widthIn(max = 620.dp)

    fun keep(name: String, value: String) {
        presets.save(emulator, id, preset.name, values + (name to value))
        model.presetsChanged()
    }

    fun copy() {
        val copy = presets.save(emulator, null, presets.freeName(emulator, preset.name), values)
        model.presetsChanged()
        model.back()
        model.open(Screen.PresetPage(emulator, copy))
    }

    PinnedPage(
        pagePadding(), scrolled = { list.canScrollBackward },
        header = {
            ScreenTitle(preset.name, "${emulator.title} preset", wide, onBack = { model.back() }) {
                RoundButton(Icons.More, "More") { menu = true }
            }
        },
    ) { inner ->
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = inner, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            if (!preset.custom) item {
                SettingsGroup(null, wide.animateItem()) { SettingRow("Built in", detail = "Make a copy to change these", icon = Icons.Copy, onClick = { copy() }) }
            }
            item {
                SettingsGroup(null, wide.animateItem()) {
                    settings.forEach { setting ->
                        val value = values[setting.name] ?: setting.default
                        val title = setting.title
                        if (setting.isSwitch) {
                            val flip = { keep(setting.name, if (value == "1") "0" else "1") }
                            SettingRow(title, detail = setting.help, onClick = if (preset.custom) flip else null, trailing = {
                                if (preset.custom) Toggle(value == "1") { flip() } else Text(if (value == "1") "On" else "Off", color = InkSoft)
                            })
                        } else SettingRow(title, detail = setting.help, value = value, onClick = if (preset.custom) ({ editing = setting }) else null)
                    }
                }
            }
        }
    }

    editing?.let { setting ->
        val value = values[setting.name] ?: setting.default
        if (setting.typed) TextDialog(setting.title, value, setting.default, "Save", { editing = null }) {
            editing = null
            keep(setting.name, it)
        } else ChoiceDialog(setting.title, setting.values.map { it to it }, value, { editing = null }, detail = { setting.notes[it] }) {
            editing = null
            keep(setting.name, it)
        }
    }
    if (menu) GlassDialog(preset.name, { menu = false }) {
        if (id != usual) SettingRow("Use for new containers", icon = Icons.Check, onClick = {
            menu = false
            presets.setDefault(emulator, id)
            model.presetsChanged()
        })
        SettingRow("Duplicate", icon = Icons.Copy, onClick = {
            menu = false
            copy()
        })
        if (preset.custom) {
            SettingRow("Rename", icon = Icons.Pencil, onClick = {
                menu = false
                renaming = true
            })
            SettingRow("Export", detail = "To the Orion folder", icon = Icons.Save, onClick = {
                menu = false
                model.exportPreset(emulator, id)
            })
            SettingRow("Delete", icon = Icons.Trash, onClick = {
                menu = false
                deleting = true
            })
        }
    }
    if (renaming) TextDialog("Rename", preset.name, "Name", "Rename", { renaming = false }) {
        renaming = false
        presets.save(emulator, id, it, values)
        model.presetsChanged()
    }
    if (deleting) GlassDialog(
        "Delete ${preset.name}?", { deleting = false },
        actions = {
            ButtonRow {
                GlassButton("Cancel") { deleting = false }
                GlassButton("Delete", tint = Danger) {
                    deleting = false
                    model.back()
                    presets.remove(emulator, id)
                    model.presetsChanged()
                }
            }
        },
    ) {
    }
}
