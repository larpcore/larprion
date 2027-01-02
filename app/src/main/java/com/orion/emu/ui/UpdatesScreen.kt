package com.orion.emu.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import com.orion.emu.i18n.Text
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import com.orion.emu.BuildConfig
import com.orion.emu.core.StringUtils
import com.orion.emu.library.ManifestStore
import com.orion.emu.library.PackIndex
import com.orion.emu.library.SystemSetup
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the version of each part of Orion is, and what has a newer one: the app, the system files and the packages. */
@Composable
fun UpdatesScreen(model: LibraryViewModel, host: Host) {
    val context = LocalContext.current
    val list = rememberLazyListState()
    model.switchAsked?.let { switch ->
        var removeOld by remember(switch) { mutableStateOf(false) }
        val oldSize by produceState(0L, switch) { value = withContext(Dispatchers.IO) { model.library.wineSize(switch.from) } }
        GlassDialog("Use ${switch.name}?", { model.switchAsked = null }, actions = {
            ButtonRow {
                GlassButton("Keep current") { model.switchAsked = null }
                AccentButton("Switch") { model.switchAsked = null; model.useNewWine(switch, removeOld) }
            }
        }) {
            val pad = Modifier.padding(horizontal = 6.dp, vertical = 5.dp)
            Text("${switch.containers.joinToString(", ")} will run on the newer build.", pad, color = Ink)
            Text("Stays as it is: your saves and user folders, installed games, registry, drive links and settings, and every game folder you added.", pad, color = InkSoft)
            Text("Changes: the new build's Windows files and libraries replace the container's system files, and the next start sets up the graphics wrapper and Windows components again. Orion keeps a copy of the registry from before. A container updated this way may not start well on the older build again, so test a game before you rely on it.", pad, color = InkSoft)
            Text("You can undo this from here afterwards: the registry and the older files are put back.", pad, color = InkSoft)
            SettingRow(
                "Remove the older build too", icon = Icons.Trash, onClick = { removeOld = !removeOld },
                detail = if (removeOld) "Frees ${StringUtils.formatBytes(oldSize)}. There is no going back to it then."
                else "Keeps it for going back" + if (oldSize > 0) ", ${StringUtils.formatBytes(oldSize)}" else "",
                trailing = { Toggle(removeOld) { removeOld = it } },
            )
        }
    }
    model.undoAsked?.let { entry ->
        GlassDialog("Go back to ${entry.from}?", { model.undoAsked = null }, actions = {
            ButtonRow {
                GlassButton("Keep it") { model.undoAsked = null }
                AccentButton("Go back") { model.undoAsked = null; model.undoSwitch(entry) }
            }
        }) {
            val pad = Modifier.padding(horizontal = 6.dp, vertical = 5.dp)
            Text(
                if (entry.kind == com.orion.emu.library.SwitchUndo.WINE) "The container ${entry.containerName} goes back from ${entry.to} to ${entry.from}, with the registry it had before."
                else "The container ${entry.containerName} goes back from ${entry.to} to ${entry.from}, put in at the next start.",
                pad, color = Ink,
            )
            Text("Games, saves and settings stay as they are.", pad, color = InkSoft)
        }
    }
    model.componentSwitchAsked?.let { switch ->
        GlassDialog("Use ${switch.name}?", { model.componentSwitchAsked = null }, actions = {
            ButtonRow {
                GlassButton("Keep current") { model.componentSwitchAsked = null }
                AccentButton("Switch") { model.componentSwitchAsked = null; model.useNewComponent(switch) }
            }
        }) {
            val pad = Modifier.padding(horizontal = 6.dp, vertical = 5.dp)
            Text("${switch.containers.joinToString(", ")} will run on the newer build, put in at the next start.", pad, color = Ink)
            Text("Games, saves and settings stay as they are. The older build stays installed; pick it again in the container's setup to go back.", pad, color = InkSoft)
        }
    }
    val screen = LocalScreenful.current
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    val page = PaddingValues(
        start = safe.calculateStartPadding(direction) + screen.gutter, end = safe.calculateEndPadding(direction) + screen.gutter,
        top = safe.calculateTopPadding() + 10.dp, bottom = safe.calculateBottomPadding() + 16.dp,
    )
    val wide = Modifier.widthIn(max = 620.dp)
    // every look at this page asks again, so that it is true when it is read
    androidx.compose.runtime.LaunchedEffect(Unit) { model.checkForUpdate() }
    val installs by com.orion.emu.library.PackageDownloads.installed.collectAsState()
    androidx.compose.runtime.LaunchedEffect(installs) { if (installs > 0) model.refreshComponents() }
    val held by produceState<List<Triple<String, Int, Boolean>>>(emptyList(), model.systemPending, model.systemUpdating) {
        value = withContext(Dispatchers.IO) { systemFiles(context) }
    }

    PinnedPage(page, scrolled = { list.canScrollBackward }, header = { ScreenTitle("Updates", modifier = wide, onBack = { model.back() }) }) { inner ->
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = inner, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item {
                SettingsGroup("Orion", wide.animateItem()) {
                    val offered = model.update
                    SettingRow(
                        "Orion ${BuildConfig.VERSION_NAME}", icon = Icons.About, trailing = {},
                        detail = "Version code ${BuildConfig.VERSION_CODE} · ${BuildConfig.MANIFEST_CHANNEL} channel",
                    )
                    SettingRow(
                        if (offered != null) "Orion ${offered.name} is ready" else "Check for updates",
                        detail = model.updateStatus ?: offered?.let { "Download ${StringUtils.formatBytes(it.asset.size)}" } ?: lookedAt(model.lastLook),
                        icon = Icons.Download,
                        onClick = if (model.updating) null else ({ if (offered != null) model.installUpdate(host.activity) else model.checkForUpdate(forced = true) }),
                        value = if (offered != null) "Install" else null,
                    )
                }
            }
            model.update?.takeIf { it.changes.isNotBlank() }?.let { offered ->
                item {
                    SettingsGroup("What's new in ${offered.name}", wide.animateItem()) {
                        Changelog(offered.changes, Modifier.padding(horizontal = 18.dp, vertical = 14.dp))
                    }
                }
            }
            item {
                SettingsGroup("System files", wide.animateItem()) {
                    if (model.systemPending.isEmpty() && held.isEmpty()) {
                        SettingRow("Nothing downloaded yet", detail = "They come at the first start", trailing = {}, icon = Icons.Package)
                    }
                    for (item in model.systemPending) {
                        SettingRow(
                            item.pack.title, icon = Icons.Package, trailing = {},
                            value = "${item.have} → ${item.pack.version}",
                            detail = item.pack.changes.ifBlank { "A newer version" } + " · " + StringUtils.formatBytes(item.pack.asset.size),
                        )
                    }
                    if (model.systemPending.isNotEmpty()) {
                        SettingRow(
                            if (model.systemUpdating) "Updating…" else "Update system files",
                            detail = model.systemStatus ?: "${model.systemPending.size} to update, ${StringUtils.formatBytes(model.systemPending.sumOf { it.pack.asset.size })}",
                            icon = Icons.Sync,
                            onClick = if (model.systemUpdating) null else ({ model.updateSystem() }),
                            value = if (model.systemUpdating) null else "Update",
                        )
                    }
                    val newer = model.systemPending.map { it.pack.id }.toSet()
                    for ((title, version, _) in held.filter { it.first !in newer.map { id -> nameOf(context, id) } }) {
                        SettingRow(title, icon = Icons.Package, trailing = {}, value = "v$version", detail = "Up to date")
                    }
                    SettingRow(
                        "Update system files by itself", icon = Icons.Sync,
                        detail = "Otherwise Orion asks first. Big ones wait for Wi-Fi.",
                        onClick = { model.chooseAutoUpdate(!model.autoUpdate) },
                        trailing = { Toggle(model.autoUpdate) { model.chooseAutoUpdate(it) } },
                    )
                }
            }
            if (model.wineSwitches.isNotEmpty() || model.componentSwitches.isNotEmpty() || model.switchUndos.isNotEmpty()) item {
                SettingsGroup("Containers", wide.animateItem()) {
                    for (entry in model.switchUndos) {
                        SettingRow(
                            "Undo for ${entry.containerName}", icon = Icons.Undo, value = "Undo",
                            detail = "Back from ${entry.to} to ${entry.from}",
                            onClick = { model.undoAsked = entry },
                        )
                    }
                    for (switch in model.componentSwitches) {
                        SettingRow(
                            "Use ${switch.name}", icon = Icons.Package, value = "Switch",
                            detail = switch.containers.joinToString(", ").let { if (switch.containers.size == 1) "$it is on an older build. Games and saves stay." else "$it are on an older build. Games and saves stay." },
                            onClick = { model.componentSwitchAsked = switch },
                        )
                    }
                    for (switch in model.wineSwitches) {
                        SettingRow(
                            "Use ${switch.name}", icon = Icons.Wine, value = "Switch",
                            detail = switch.containers.joinToString(", ").let { if (switch.containers.size == 1) "$it is on an older build. Games and saves stay." else "$it are on an older build. Games and saves stay." },
                            onClick = { model.switchAsked = switch },
                        )
                    }
                }
            }
            item {
                SettingsGroup("Packages", wide.animateItem()) {
                    if (model.componentUpdates.isEmpty()) {
                        SettingRow("Wine, DXML, DXVK, Box64 and the rest", detail = "All up to date", icon = Icons.Package, onClick = { model.open(Screen.Components) })
                    }
                    for (offer in model.componentUpdates) {
                        SettingRow(
                            offer.verName, icon = Icons.Package, value = "Update",
                            detail = (offer.desc?.ifBlank { null } ?: "Version code ${offer.verCode}") + if (offer.size > 0) " · " + StringUtils.formatBytes(offer.size) else "",
                            onClick = { model.updateComponent(offer) },
                        )
                    }
                    SettingRow(
                        "From other sources", icon = Icons.Globe, trailing = {},
                        detail = "Only packages that came from Orion are followed here. One from another source is updated from Components.",
                    )
                }
            }
        }
    }
}

private fun lookedAt(time: Long): String =
    if (time <= 0) "Orion looks each time it starts and when it goes online"
    else "Looked ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))}"

private fun nameOf(context: android.content.Context, id: String): String = ManifestStore.cached(context)?.packs?.firstOrNull { it.id == id }?.title ?: id

/** The system files that are on the phone and kept up to date: their names and versions. */
private fun systemFiles(context: android.content.Context): List<Triple<String, Int, Boolean>> {
    val manifest = ManifestStore.cached(context) ?: return emptyList()
    val index = PackIndex(File(com.orion.emu.core.Packs.folder(context), "index.json"))
    return manifest.packs.filter { it.info() }.mapNotNull { pack ->
        index.version(pack.id)?.let { Triple(pack.title, it, File(com.orion.emu.core.Packs.folder(context), pack.id).isFile) }
    }
}

/** Only the packs that were given a name in the list are shown by name; the rest are plumbing. */
private fun com.orion.emu.library.Pack.info(): Boolean = name.isNotBlank()
