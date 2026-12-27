package com.orion.emu.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.orion.emu.epic.EpicDownload
import com.orion.emu.epic.EpicDownloads
import com.orion.emu.gog.GogDownload
import com.orion.emu.gog.GogDownloads
import com.orion.emu.itch.ItchDownload
import com.orion.emu.itch.ItchDownloads
import com.orion.emu.library.Game
import com.orion.emu.library.Store
import com.orion.emu.steam.SteamDownloads

/** What a game that is not installed says about its download: a few words, how far it is, and which way it stands. */
internal class StoreProgress(val line: String, val fraction: Float?, val running: Boolean, val paused: Boolean, val failed: Boolean)

internal fun storeName(game: Game): String? = when (game.store) {
    Store.STEAM -> "Steam"
    Store.EPIC -> "Epic Games"
    Store.GOG -> "GOG"
    Store.ITCH -> "itch.io"
    else -> null
}

/** The key a store knows the game by (Epic's app name, GOG's product id). */
internal fun storeKey(game: Game): String? = game.pending?.substringAfter(':')

internal fun storeProgress(
    game: Game,
    epic: Map<String, EpicDownload>,
    gog: Map<String, GogDownload>,
    short: Boolean = true,
    steam: Map<Int, com.orion.emu.steam.Download> = emptyMap(),
    itch: Map<String, ItchDownload> = emptyMap(),
): StoreProgress? {
    val key = storeKey(game) ?: return null
    return when (game.store) {
        Store.STEAM -> key.toIntOrNull()?.let { steam[it] }?.let { d ->
            StoreProgress(downloadText(d, short), barOf(d), d.running, d.step == com.orion.emu.steam.Download.Step.PAUSED, d.step == com.orion.emu.steam.Download.Step.FAILED)
        }
        Store.EPIC -> epic[key]?.let { d ->
            epicState(d, null, short)?.let { StoreProgress(it, d.progress, d.running, d.step == EpicDownload.Step.PAUSED, d.step == EpicDownload.Step.FAILED) }
        }
        Store.GOG -> gog[key]?.let { d ->
            gogState(d, null, short)?.let { StoreProgress(it, d.progress, d.running, d.step == GogDownload.Step.PAUSED, d.step == GogDownload.Step.FAILED) }
        }
        Store.ITCH -> {
            val hashKey = com.orion.emu.itch.ItchGame(key, "").key
            itch[hashKey]?.let { d ->
                itchState(d, null, short)?.let { StoreProgress(it, d.progress, d.running, d.step == ItchDownload.Step.PAUSED, d.step == ItchDownload.Step.FAILED) }
            }
        }
        else -> null
    }?.takeIf { it.running || it.paused || it.failed }
}

@Composable
internal fun StoreBar(fraction: Float?, modifier: Modifier, track: Color) {
    if (fraction != null) LinearProgressIndicator({ fraction }, modifier, color = Amber, trackColor = track, gapSize = 0.dp, drawStopIndicator = {})
    else LinearProgressIndicator(modifier, color = Amber, trackColor = track)
}

/** Asks that the install dialog of the game be opened; the game's page provides it. */
internal val LocalInstallRequest = androidx.compose.runtime.compositionLocalOf<() -> Unit> { {} }

/** What the buttons of a not-installed game do, whichever store it is from. */
internal class StoreHandle(val pause: () -> Unit, val resume: () -> Unit, val ready: Boolean)

@Composable
internal fun rememberStoreHandle(game: Game): StoreHandle {
    val context = LocalContext.current
    val key = storeKey(game) ?: return StoreHandle({}, {}, false)
    return when (game.store) {
        Store.STEAM -> {
            val id = key.toIntOrNull() ?: return StoreHandle({}, {}, false)
            StoreHandle(
                { SteamDownloads.pause(context, id) },
                { if (SteamDownloads.state.value[id]?.step == com.orion.emu.steam.Download.Step.PAUSED) SteamDownloads.resume(context, id) else SteamDownloads.start(context, id, game.name) },
                true,
            )
        }
        Store.EPIC -> {
            val epic: EpicModel = viewModel()
            val item = epic.games?.firstOrNull { it.id == key }
            StoreHandle({ EpicDownloads.pause(key) }, { item?.let { EpicDownloads.clear(key); EpicDownloads.start(context, it) } }, item != null)
        }
        Store.GOG -> {
            val gog: GogModel = viewModel()
            val item = gog.games?.firstOrNull { it.id == key }
            StoreHandle({ GogDownloads.pause(key) }, { item?.let { GogDownloads.clear(key); GogDownloads.start(context, key, it.title) } }, item != null)
        }
        Store.ITCH -> {
            val itch: ItchModel = viewModel()
            val item = itch.games?.firstOrNull { it.id == key } ?: com.orion.emu.itch.ItchCatalog.selected(context, key)
            val hashKey = com.orion.emu.itch.ItchGame(key, "").key
            StoreHandle({ ItchDownloads.pause(hashKey) }, { item?.let { ItchDownloads.clear(hashKey); ItchDownloads.start(context, it) } }, item != null)
        }
        else -> StoreHandle({}, {}, false)
    }
}

/** Where Play is on an installed game's page: Download here, and while it comes, how far it is and how long it takes. */
@Composable
internal fun StoreGameButton(model: LibraryViewModel, game: Game, modifier: Modifier) {
    val install = LocalInstallRequest.current
    val epic by EpicDownloads.state.collectAsState()
    val gog by GogDownloads.state.collectAsState()
    val itch by ItchDownloads.state.collectAsState()
    val steam by SteamDownloads.state.collectAsState()
    val progress = storeProgress(game, epic, gog, short = false, steam = steam, itch = itch)
    val handle = rememberStoreHandle(game)
    val size = model.storeSizes[game.id]
    Column(modifier) {
        if (progress == null) {
            AccentButton("Download" + (size?.let { " · " + SteamDownloads.size(it) } ?: ""), Modifier.fillMaxWidth().padStart(), icon = Icons.Download) { install() }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                if (progress.running) GlassButton("Pause", Modifier.weight(1f)) { handle.pause() }
                else AccentButton(if (progress.failed) "Try again" else "Resume", Modifier.weight(1f).padStart(), icon = Icons.Download, enabled = handle.ready) { handle.resume() }
                GlassButton("Details", icon = Icons.More) { install() }
            }
            Text(progress.line, Modifier.padding(top = 8.dp), color = if (progress.failed) Danger else InkSoft, style = MaterialTheme.typography.bodySmall, maxLines = 2)
            if (!progress.failed) StoreBar(progress.fraction, Modifier.fillMaxWidth().padding(top = 6.dp).height(4.dp).clip(RoundedCornerShape(2.dp)), Color(0x33FFFFFF))
        }
    }
}

/** What the store says about a game that is not installed, in the place of the container and graphics settings. */
@Composable
internal fun StorePanel(model: LibraryViewModel, game: Game) {
    val key = storeKey(game) ?: return
    val install = LocalInstallRequest.current
    val name = storeName(game) ?: "Store"
    val missing = missingLink()
    when (game.store) {
        Store.STEAM -> {
            val steam: SteamModel = viewModel()
            val app = steam.games?.firstOrNull { it.id.toString() == key }
            SettingsGroup(name) {
                SettingRow("Space needed", value = app?.let { SteamDownloads.size(it.diskBytes()) } ?: "…", icon = Icons.Disk, trailing = {})
                app?.let { a -> a.dlcs().size.takeIf { it > 0 }?.let { SettingRow("Extra content", value = "$it owned or offered", detail = "Choose it when you download, or add it later", icon = Icons.Package, trailing = {}) } }
                app?.takeIf { it.branches.isNotEmpty() }?.let { SettingRow("Versions", value = "${it.branches.size + 1} offered", detail = "Pick one in the download dialog", icon = Icons.Fork, trailing = {}) }
                SettingRow("Install to", detail = "Choose where it goes, and the options, before you download", icon = Icons.Folder, onClick = install)
            }
        }
        Store.EPIC -> {
            val epic: EpicModel = viewModel()
            val item = epic.games?.firstOrNull { it.id == key }
            LaunchedEffect(item?.id) { item?.let { epic.look(it) } }
            val look = epic.seen[key]
            val dlcs by produceState(emptyList<com.orion.emu.epic.EpicItem>(), key, item?.id) { value = item?.let { epic.dlcOf(it) }.orEmpty() }
            val unknown = if (key in epic.looking) "Reading…" else if (key in epic.unanswered || missing != null) "Not known yet" else "…"
            SettingsGroup(name) {
                SettingRow("Download", value = look?.let { EpicDownloads.size(it.download) } ?: unknown, icon = Icons.Download, trailing = {})
                SettingRow("Space needed", value = look?.let { EpicDownloads.size(it.disk) } ?: unknown, icon = Icons.Disk, trailing = {})
                look?.let { SettingRow("Version", value = it.build.take(24), icon = Icons.Fork, trailing = {}) }
                if (dlcs.isNotEmpty()) SettingRow("Extra content", value = "${dlcs.size} owned", detail = "Install the game first, then add it from here", icon = Icons.Package, trailing = {})
                SettingRow("Install to", detail = "Choose where it goes before you download", icon = Icons.Folder, onClick = install)
            }
        }
        Store.GOG -> {
            val gog: GogModel = viewModel()
            val item = gog.games?.firstOrNull { it.id == key }
            LaunchedEffect(item?.id) { item?.let { gog.look(it) } }
            val look = gog.seen[key]
            val unknown = if (key in gog.looking) "Reading…" else if (key in gog.unanswered || missing != null) "Not known yet" else "…"
            SettingsGroup(name) {
                SettingRow("Download", value = look?.let { GogDownloads.size(it.download) } ?: unknown, icon = Icons.Download, trailing = {})
                SettingRow("Space needed", value = look?.let { GogDownloads.size(it.disk) } ?: unknown, icon = Icons.Disk, trailing = {})
                look?.takeIf { it.version.isNotBlank() }?.let { SettingRow("Version", value = it.version.take(24), icon = Icons.Fork, trailing = {}) }
                look?.takeIf { it.extras.isNotEmpty() }?.let { SettingRow("Extra content", value = "${it.extras.size} owned", detail = "Install the game first, then add it from here", icon = Icons.Package, trailing = {}) }
                SettingRow("Install to", detail = "Choose where it goes before you download", icon = Icons.Folder, onClick = install)
            }
        }
        Store.ITCH -> {
            val itch: ItchModel = viewModel()
            val item = itch.games?.firstOrNull { it.id == key } ?: com.orion.emu.itch.ItchCatalog.selected(LocalContext.current, key)
            LaunchedEffect(item?.id) { item?.let { itch.look(it) } }
            val look = itch.seen[key]
            val unknown = if (key in itch.looking) "Reading…" else if (key in itch.unanswered || missing != null) "Not known yet" else "…"
            SettingsGroup(name) {
                SettingRow("Download", value = look?.download?.takeIf { it > 0 }?.let { ItchDownloads.size(it) } ?: unknown, icon = Icons.Download, trailing = {})
                look?.primary?.let { SettingRow("Package", value = it.name, icon = Icons.Package, trailing = {}) }
                SettingRow("Install to", detail = "Choose where it goes before you download", icon = Icons.Folder, onClick = install)
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    Text(
        "After it is installed this page gets everything an installed game has: Play, settings for this game, saves and more.",
        Modifier.padding(horizontal = 18.dp), color = InkFaint, style = MaterialTheme.typography.bodySmall,
    )
    Spacer(Modifier.height(18.dp))
}

/**
 * The banner at the top of a store's install dialog, as Steam's has: the game's own wide picture from the library when it has one, else the
 * store's picture from its catalog. A sideways phone has little height, so the banner is the first thing to go and the buttons stay in view.
 */
@Composable
internal fun StoreBanner(art: Game?, urls: List<String>, title: String) {
    if (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 480) return
    val shape = RoundedCornerShape(14.dp)
    val modifier = Modifier.fillMaxWidth().height(110.dp).clip(shape).background(SurfaceInk.copy(alpha = 0.08f))
    val picture = art?.hero ?: art?.wide
    if (picture != null) GameArt(picture, title, modifier, showTitle = false)
    else if (urls.isNotEmpty()) WebArt(urls, title, modifier)
    else return
    Spacer(Modifier.height(10.dp))
}

/** The store's own dialog for the game: size, where to install, and the download itself. */
@Composable
internal fun StoreInstallDialog(model: LibraryViewModel, host: Host, game: Game, close: () -> Unit) {
    val context = LocalContext.current
    val key = storeKey(game) ?: return
    when (game.store) {
        Store.STEAM -> {
            val steam: SteamModel = viewModel()
            val downloads by SteamDownloads.state.collectAsState()
            val app = steam.games?.firstOrNull { it.id.toString() == key }
            if (app != null) GameDialog(model, host, steam, app, downloads[app.id], steam.installed[app.id], close)
        }
        Store.EPIC -> {
            val epic: EpicModel = viewModel()
            val downloads by EpicDownloads.state.collectAsState()
            val installs by EpicDownloads.installs(context).collectAsState()
            epic.games?.firstOrNull { it.id == key }?.let { EpicGameDialog(model, host, epic, it, downloads, installs, close, art = game) }
        }
        Store.GOG -> {
            val gog: GogModel = viewModel()
            val downloads by GogDownloads.state.collectAsState()
            val installs by GogDownloads.installs(context).collectAsState()
            gog.games?.firstOrNull { it.id == key }?.let { GogGameDialog(model, host, gog, it, downloads, installs, close, art = game) }
        }
        Store.ITCH -> {
            val itch: ItchModel = viewModel()
            val downloads by ItchDownloads.state.collectAsState()
            val installs by ItchDownloads.installs(context).collectAsState()
            val item = itch.games?.firstOrNull { it.id == key } ?: com.orion.emu.itch.ItchCatalog.selected(context, key)
            item?.let { ItchGameDialog(model, host, itch, it, downloads, installs, close, art = game) }
        }
    }
}

/** On the page of an installed GOG or Epic game: that a newer build is waiting, and a check of its files against the store's list. */
@Composable
internal fun StoreInstallRows(model: LibraryViewModel, game: Game, managed: com.orion.emu.library.Managed) {
    val context = LocalContext.current
    val missing = missingLink()
    val epic: EpicModel = viewModel()
    val gog: GogModel = viewModel()
    val downloads = if (managed.store == Store.GOG) gog.let { GogDownloads.state.collectAsState().value[managed.key]?.running == true }
    else EpicDownloads.state.collectAsState().value[managed.key]?.running == true
    val newest = model.storeNewest[managed.tag]
    val behind = newest != null && newest != managed.build
    fun begin() {
        if (managed.store == Store.GOG) {
            val language = GogDownloads.installs(context).value[managed.key]?.language?.takeIf { it != "*" && it.isNotBlank() }
            GogDownloads.clear(managed.key)
            GogDownloads.start(context, managed.key, game.name, language, verify = true)
        } else epic.games?.firstOrNull { it.id == managed.key }?.let {
            EpicDownloads.clear(managed.key)
            EpicDownloads.start(context, it, verify = true)
        }
    }
    LaunchedEffect(Unit) { model.lookForStoreUpdates() }
    if (behind && !downloads) SettingRow(
        "Update available", icon = Icons.Download, onClick = if (missing != null) null else ({ begin() }),
        detail = if (missing != null) "$missing. Update when you are back online." else "A newer build is on ${if (managed.store == Store.GOG) "GOG" else "Epic"}. Tap to update.",
    )
    SettingRow(
        "Check and repair files", icon = Icons.Sync, onClick = if (missing != null || downloads) null else ({ begin() }),
        detail = if (downloads) "Working on it now" else if (missing != null) "Needs the internet" else "Compares every file with the store's list and fetches only what changed or is damaged",
    )
}
