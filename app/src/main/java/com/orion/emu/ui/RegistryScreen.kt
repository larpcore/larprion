package com.orion.emu.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import com.orion.emu.container.Container
import com.orion.emu.container.ContainerManager
import com.orion.emu.core.WineRegistryEditor
import com.orion.emu.i18n.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Browses and edits a container's Wine registry: HKCU (user.reg) and HKLM (system.reg). Changes go
 * straight into the .reg files, so a running Wine session should not be active while editing.
 */
private class RegListing(val keys: List<String>, val values: LinkedHashMap<String, String>)

@Composable
fun RegistryScreen(model: LibraryViewModel, host: Host, containerId: Int) {
    var hive by remember { mutableStateOf("HKCU") }
    var path by remember { mutableStateOf(listOf<String>()) }
    var editValue by remember { mutableStateOf<Triple<String, String?, String>?>(null) } // (key, name, raw)
    var adding by remember { mutableStateOf<String?>(null) } // key a new value goes into
    val scope = rememberCoroutineScope()
    var busyTick by remember { mutableIntStateOf(0) }

    // back leaves the value editor first, then the key, and only then the screen
    BackHandler(enabled = editValue != null || adding != null || path.isNotEmpty()) {
        when {
            editValue != null -> editValue = null
            adding != null -> adding = null
            path.isNotEmpty() -> path = path.dropLast(1)
        }
    }

    val container = remember(containerId) {
        runCatching { ContainerManager(host.activity).getContainerById(containerId) }.getOrNull()
    }
    val rootKey = path.joinToString("\\")
    val fullKey = if (rootKey.isEmpty()) "" else "$hive\\$rootKey"

    val listing by produceState<RegListing?>(null, hive, fullKey, busyTick) {
        if (container == null) { value = null; return@produceState }
        value = withContext(Dispatchers.IO) {
            runCatching {
                val file = File(container.rootDir, ".wine/" + if (hive == "HKLM") "system.reg" else "user.reg")
                val editor = WineRegistryEditor(file)
                val keys = editor.listKeys(fullKey)
                val values = if (fullKey.isEmpty()) LinkedHashMap<String, String>() else editor.listValues(fullKey)
                editor.close()
                RegListing(keys, values)
            }.getOrNull()
        }
    }

    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    val screen = LocalScreenful.current
    val page = PaddingValues(
        start = safe.calculateStartPadding(direction) + screen.gutter,
        end = safe.calculateEndPadding(direction) + screen.gutter,
        top = safe.calculateTopPadding() + 10.dp,
        bottom = safe.calculateBottomPadding() + 16.dp,
    )
    val wide = Modifier.widthIn(max = 620.dp)
    val list = rememberLazyListState()

    PinnedPage(page, scrolled = { list.canScrollBackward }, header = {
        ScreenTitle("Registry", subtitle = container?.let { "${it.name} · changes land in the .reg files at once" },
            modifier = wide, onBack = { if (path.isNotEmpty()) path = path.dropLast(1) else model.back() })
    }) { inner ->
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = inner,
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item {
                SettingsGroup("Hive", wide) {
                    SettingRow(
                        if (hive == "HKCU") "HKEY_CURRENT_USER" else "HKEY_LOCAL_MACHINE",
                        icon = Icons.Package,
                        detail = if (hive == "HKCU") "Programs' own settings" else "Machine-wide settings",
                        onClick = { hive = if (hive == "HKCU") "HKLM" else "HKCU"; path = emptyList() },
                    )
                    if (path.isNotEmpty()) SettingRow(rootKey, icon = Icons.Folder, detail = "Open the folder above", onClick = { path = path.dropLast(1) })
                }
            }
            item {
                SettingsGroup("Keys", wide) {
                    when {
                        container == null -> SettingRow("Container not found", icon = Icons.Close)
                        listing == null -> CircularProgressIndicator(Modifier.padding(14.dp), color = Amber, strokeWidth = 2.dp)
                        else -> {
                            val keys = listing!!.keys
                            if (keys.isEmpty()) SettingRow("No subkeys", detail = if (fullKey.isEmpty()) "Pick the hive and walk down" else "This key has none", icon = Icons.Package)
                            else for (key in keys) SettingRow(key, icon = Icons.Folder, detail = "Open", onClick = { path = path + key })
                        }
                    }
                }
            }
            item {
                SettingsGroup("Values", wide) {
                    when {
                        container == null || listing == null || fullKey.isEmpty() -> SettingRow("Open a key to see its values", icon = Icons.Package)
                        else -> {
                            val values = listing!!.values
                            if (values.isEmpty()) SettingRow("No values", detail = "Add one below", icon = Icons.Package)
                            else for ((name, raw) in values) SettingRow(
                                name ?: "(Default)", icon = Icons.Lines, detail = rawPreview(raw), value = rawKind(raw),
                                onClick = { editValue = Triple(fullKey, name, raw) },
                            )
                            SettingRow("Add a value", icon = Icons.Add, onClick = { adding = fullKey })
                        }
                    }
                }
            }
        }
    }

    editValue?.let { (key, name, raw) ->
        when {
            raw.startsWith("dword:") -> {
                var number by remember(editValue) { mutableStateOf(raw.substring(6).toLong(16).toString()) }
                TextDialog(name ?: "(Default)", number, "Number (decimal)", "Save", { editValue = null }) { text ->
                    editValue = null
                    val parsed = text.trim().toLongOrNull()?.toInt() ?: return@TextDialog
                    scope.launch { writeValue(container, hive, key, name) { it.setDwordValue(key, name, parsed) }; busyTick++ }
                }
            }
            raw.startsWith("\"") -> {
                var text by remember(editValue) { mutableStateOf(raw.trim('"')) }
                TextDialog(name ?: "(Default)", text, "Text", "Save", { editValue = null }) { value ->
                    editValue = null
                    scope.launch { writeValue(container, hive, key, name) { it.setStringValue(key, name, value) }; busyTick++ }
                }
            }
            else -> GlassDialog("Binary value", { editValue = null }) {
                Text("This value holds binary data; edit it in Wine's own regedit while the container runs.", Modifier.padding(6.dp), color = Ink, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    adding?.let { key ->
        AddValueDialog(onClose = { adding = null }) { name, kind, data ->
            scope.launch {
                writeValue(container, hive, key, name.ifEmpty { null }) { editor ->
                    if (kind == "Dword") editor.setDwordValue(key, name.ifEmpty { null }, data.toIntOrNull() ?: 0)
                    else editor.setStringValue(key, name.ifEmpty { null }, data)
                }
                busyTick++
            }
        }
    }
}

private fun rawKind(raw: String): String = when {
    raw.startsWith("dword:") -> "Number"
    raw.startsWith("hex") -> "Binary"
    raw.startsWith("\"") -> "Text"
    else -> "Value"
}

private fun rawPreview(raw: String): String = when {
    raw.startsWith("dword:") -> raw.substring(6).toLongOrNull(16)?.toString() ?: raw
    else -> raw.trim('"').take(80)
}

/** Names a new registry value: its name (empty for the key's default), its kind, and its data. */
@Composable
private fun AddValueDialog(onClose: () -> Unit, onSave: (name: String, kind: String, data: String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("Text") }
    var data by remember { mutableStateOf("") }
    GlassDialog("Add a value", onClose, actions = {
        ButtonRow {
            GlassButton("Cancel", onClick = onClose)
            AccentButton("Add", onClick = { onClose(); onSave(name.trim(), kind, data) })
        }
    }) {
        GlassField(name, { name = it }, "Name (empty = default)", icon = Icons.Pencil)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Text", "Number").forEach { choice ->
                GlassButton(choice, icon = if (kind == choice) Icons.Check else null, modifier = Modifier.weight(1f)) { kind = choice }
            }
        }
        Spacer(Modifier.height(6.dp))
        GlassField(data, { data = it }, if (kind == "Number") "A whole number" else "The text it holds", icon = Icons.Pencil)
    }
}


/** Writes through the registry editor on the hive's file; null [name] is the key's default value. */
private suspend fun writeValue(container: Container?, hive: String, key: String, name: String?, write: (WineRegistryEditor) -> Unit) {
    if (container == null) return
    withContext(Dispatchers.IO) {
        val file = File(container.rootDir, ".wine/" + if (hive == "HKLM") "system.reg" else "user.reg")
        WineRegistryEditor(file).use { write(it) }
    }
}
