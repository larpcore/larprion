package com.orion.emu.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.focus.focusProperties
import androidx.activity.compose.BackHandler
import com.orion.emu.library.StorageVolumes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.orion.emu.library.ArtFinder
import com.orion.emu.library.ContainerChoice
import com.orion.emu.library.GameIdentifier
import com.orion.emu.library.PeHeader
import com.orion.emu.library.ProgramList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private data class Detection(
    val header: PeHeader?,
    val identity: GameIdentifier.Identity,
    val match: ArtFinder.Match?,
)

internal fun storageRoots(context: android.content.Context): List<Pair<String, File>> = StorageVolumes.browseRoots(context)

@Composable
fun AddGameScreen(model: LibraryViewModel, host: Host, landscape: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val roots = remember(model.fileAccess, model.storageRevision) { storageRoots(context) }
    val folder = model.browsing?.takeIf { it.isDirectory && it.canRead() } ?: roots.first().second
    var chosenPath by rememberSaveable { mutableStateOf<String?>(null) }
    val chosen = chosenPath?.let(::File)?.takeIf { it.isFile }
    val atRoot = roots.any { it.second == folder }

    BackHandler(chosen != null || !atRoot) {
        if (chosen != null) chosenPath = null
        else model.browsing = folder.parentFile
    }

    val screen = LocalScreenful.current
    // where there is little height or width, Steam is a button beside the title instead of a card of its own
    val cramped = screen.shallow || screen.tiny
    // signed in: the store's games are in the library; not yet: the page where to sign in
    val toStore = { to: Screen ->
        model.openStore(
            when (to) {
                Screen.Steam -> com.orion.emu.library.Store.STEAM
                Screen.Epic -> com.orion.emu.library.Store.EPIC
                Screen.Itch -> com.orion.emu.library.Store.ITCH
                else -> com.orion.emu.library.Store.GOG
            },
            to,
        )
    }
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier.align(Alignment.TopCenter).widthIn(max = if (landscape) 1200.dp else screen.column + 32.dp).fillMaxSize()
                .safeDrawingPadding().padding(horizontal = screen.gutter).padding(top = 10.dp),
        ) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                ScreenTitle("Add a game", "Choose the program that starts it".takeUnless { screen.tiny }, onBack = { model.back() }) {
                    if (cramped) {
                        RoundButton(Icons.Steam, "Install from Steam") { toStore(Screen.Steam) }
                        RoundButton(Icons.Gog, "Install from GOG") { toStore(Screen.Gog) }
                        RoundButton(Icons.Epic, "Install from Epic Games") { toStore(Screen.Epic) }
                        RoundButton(Icons.Itch, "Install from itch.io") { model.open(Screen.Itch) }
                    }
                }
                if (!cramped) {
                    SettingsGroup(null) {
                        SettingRow("Install from Steam", detail = "Your Steam games, in the library", icon = Icons.Steam, onClick = { toStore(Screen.Steam) })
                        SettingRow("Install from GOG", detail = "Your GOG games, in the library", icon = Icons.Gog, onClick = { toStore(Screen.Gog) })
                        SettingRow("Install from Epic Games", detail = "Your Epic games, in the library", icon = Icons.Epic, onClick = { toStore(Screen.Epic) })
                        SettingRow("Install from itch.io", detail = "Your itch.io games and catalog", icon = Icons.Itch, onClick = { model.open(Screen.Itch) })
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("ON THIS PHONE", Modifier.padding(start = 16.dp, bottom = 8.dp), color = InkFaint, style = MaterialTheme.typography.labelMedium)
                }
                if (!model.fileAccess) {
                    Empty("Orion needs to see your files", "Allow file access so that you can pick your games.")
                    Spacer(Modifier.height(16.dp))
                    AccentButton("Allow file access", Modifier.fillMaxWidth()) { host.requestFileAccess() }
                } else {
                    // the root the folder is in: the one with the longest path leading to it
                    val inside = roots.indices.filter { folder.path == roots[it].second.path || folder.path.startsWith(roots[it].second.path + "/") }
                        .maxByOrNull { roots[it].second.path.length } ?: 0
                    Segmented(roots.map { it.first }, inside, Modifier.fillMaxWidth()) {
                        model.browsing = roots[it].second
                        chosenPath = null
                    }
                    // one height with and without the button, so the list does not jump between folders
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (!atRoot) {
                            RoundButton(Icons.Back, "Up one folder", size = 36.dp) {
                                model.browsing = folder.parentFile
                                chosenPath = null
                            }
                            Spacer(Modifier.width(10.dp))
                        } else Spacer(Modifier.width(16.dp))
                        Text(shortPath(folder), color = InkSoft, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Files(folder, chosen, Modifier.weight(1f), onFolder = {
                        model.browsing = it
                        chosenPath = null
                    }, onProgram = { chosenPath = it.path })
                }
            }
            if (landscape) {
                Spacer(Modifier.width(14.dp))
                Box(Modifier.width(screen.side).fillMaxHeight().padding(bottom = 10.dp).glass(RoundedCornerShape(28.dp))) {
                    if (chosen == null) Text(
                        "Orion reads the program and finds its name and cover.",
                        Modifier.align(Alignment.Center).padding(28.dp), color = InkSoft, style = MaterialTheme.typography.bodyMedium,
                    )
                    else Found(model, chosen, Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp))
                }
            }
        }

        if (!landscape) {
            var last by remember { mutableStateOf(chosen) }
            if (chosen != null) last = chosen
            AnimatedVisibility(chosen != null, enter = fadeIn(), exit = fadeOut()) {
                Box(Modifier.fillMaxSize().background(Color(0xB8000000)).focusProperties { canFocus = false }.clickable(remember { MutableInteractionSource() }, indication = null) { chosenPath = null })
            }
            AnimatedVisibility(
                chosen != null, Modifier.align(Alignment.BottomCenter),
                enter = slideInVertically(spring(0.86f, Spring.StiffnessMediumLow)) { it } + fadeIn(),
                exit = slideOutVertically(tween(260)) { it } + fadeOut(tween(260)),
            ) {
                val shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp)
                Box(Modifier.widthIn(max = screen.column).fillMaxWidth().clip(shape).background(SheetFill).glass(shape).clickable(remember { MutableInteractionSource() }, indication = null) {}) {
                    last?.let { Found(model, it, Modifier.fillMaxWidth().imePadding().navigationBarsPadding().heightIn(max = minOf(620.dp, screen.height * 0.9f)).verticalScroll(rememberScrollState()).padding(20.dp)) }
                }
            }
        }
    }
}

@Composable
private fun Files(folder: File, chosen: File?, modifier: Modifier, onFolder: (File) -> Unit, onProgram: (File) -> Unit) {
    val entries by produceState<List<ProgramList.Entry>?>(null, folder) {
        value = null
        value = withContext(Dispatchers.IO) { ProgramList.of(folder) }
    }
    AnimatedContent(
        folder to entries, modifier.fillMaxWidth(),
        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(110)) },
        contentKey = { it.first.path + (it.second == null) },
        label = "folder",
    ) { (_, list) ->
        val state = rememberLazyListState()
        when {
            list == null -> Box(Modifier.fillMaxSize())
            list.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Empty("Nothing to start here", "Folders and exe, bat, cmd, msi and lnk files are shown.")
            }
            else -> LazyColumn(Modifier.fillMaxSize().fadingEdges(top = { if (state.canScrollBackward) 1f else 0f }), state = state, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list, key = { it.file.path }) { entry ->
                    FileRow(entry, entry.file == chosen) { if (entry.folder) onFolder(entry.file) else onProgram(entry.file) }
                }
                item { Spacer(Modifier.navigationBarsPadding().height(12.dp)) }
            }
        }
    }
}

@Composable
private fun FileRow(entry: ProgramList.Entry, chosen: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().pressable(scale = 0.98f, onClick = onClick).glass(shape)
            .background(if (chosen) Amber.copy(alpha = 0.20f) else Color.Transparent).heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (entry.folder) Icons.Folder else Icons.File, null, Modifier.size(24.dp), tint = if (entry.recommended || entry.game) Amber else InkSoft)
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.file.name, color = if (entry.helper) InkSoft else Ink, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!entry.folder) Text(
                size(entry.file.length()) + if (entry.helper) " · setup or tool" else "",
                color = InkFaint, style = MaterialTheme.typography.bodySmall,
            )
        }
        if (entry.recommended) Chip("The game", strong = true)
        else if (entry.folder) Icon(Icons.Forward, null, Modifier.size(20.dp), tint = InkFaint)
    }
}

/** The end of a long path says the most. */
private fun shortPath(folder: File): String {
    val path = folder.path.removePrefix("/storage/emulated/0").ifEmpty { "/" }
    return if (path.length <= 44) path else "…" + path.takeLast(43)
}

private fun size(bytes: Long) = when {
    bytes >= 1 shl 20 -> String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
    else -> "${maxOf(1L, bytes / 1024)} KB"
}

/** What was found out about the chosen program, and where the game should live. */
@Composable
private fun Found(model: LibraryViewModel, program: File, modifier: Modifier) {
    val missing = missingLink()
    // looked at again once the internet is back
    val detection by produceState<Detection?>(null, program, missing == null) {
        value = null
        value = withContext(Dispatchers.IO) {
            val header = PeHeader.read(program)
            val identity = GameIdentifier.identify(program)
            val library = model.library
            val match = if (library.onlineArt && library.online()) runCatching { library.finder().find(identity, header?.builtYear) }.getOrNull() else null
            Detection(header, identity, match)
        }
    }
    var picked by remember(program) { mutableStateOf<ArtFinder.Match?>(null) }
    var typed by remember(program) { mutableStateOf<String?>(null) }
    var choice by remember(program) { mutableStateOf<ContainerChoice>(ContainerChoice.Automatic) }
    var searching by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }

    val found = detection
    val match = picked ?: found?.match
    val title = typed ?: match?.title ?: found?.identity?.name ?: program.nameWithoutExtension

    Column(modifier) {
        if (found == null) {
            Row(Modifier.padding(vertical = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(28.dp), color = Amber, strokeWidth = 3.dp)
                Spacer(Modifier.width(16.dp))
                Column {
                    Text("Reading ${program.name}", color = Ink, style = MaterialTheme.typography.titleMedium)
                    Text("Finding the game and its cover…", color = InkSoft, style = MaterialTheme.typography.bodySmall)
                }
            }
        } else {
            val wide = match?.wides.orEmpty() + match?.heroes.orEmpty()
            AnimatedContent(match?.id, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(200)) }, label = "art") {
                WebArt(wide.ifEmpty { match?.covers.orEmpty() }, title, Modifier.fillMaxWidth().aspectRatio(616f / 353f).clip(RoundedCornerShape(18.dp)))
            }
            Spacer(Modifier.height(12.dp))
            Text(
                listOf(
                    if (picked != null) "Chosen by you, from ${sourceName(picked!!.source)}" else clueText(found, model),
                    found.header?.summary().orEmpty(),
                ).filter { it.isNotEmpty() }.joinToString(" · "),
                color = InkSoft, style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(10.dp))
            if (missing != null && model.library.onlineArt) {
                OfflineCard(missing, "You can add the game now. Its name, cover and trailer are looked up when you are back online.")
                Spacer(Modifier.height(10.dp))
            }
            GlassField(title, { typed = it }, "Name")
            Spacer(Modifier.height(10.dp))
            GlassButton("Change game", Modifier.fillMaxWidth(), icon = Icons.Search) { searching = true }
            Spacer(Modifier.height(12.dp))
            SettingsGroup(null) {
                SettingRow("Container", value = choiceName(choice, model.containers), onClick = { picking = true }, icon = Icons.Wine)
            }
            if (program.extension.equals("msi", true)) Text(
                "This is an installer. Play it once to install, then add the installed game.",
                Modifier.padding(top = 10.dp), color = Amber, style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(14.dp))
            AccentButton("Add to library", Modifier.fillMaxWidth(), icon = Icons.Plus, enabled = title.isNotBlank()) {
                // the match keeps its pictures; the name is the user's if they changed it
                model.add(program, title.trim(), found.header, match?.copy(title = typed?.trim()?.ifEmpty { null } ?: match.title), choice)
            }
        }
    }

    if (searching) ArtSearch(model.library::finder, found?.identity?.name ?: program.nameWithoutExtension, { searching = false }) {
        picked = it
        typed = null
        searching = false
    }
    if (picking) ContainerPicker(model.containers, choice, automatic = true, title, { picking = false }) {
        choice = it
        picking = false
    }
}

private fun clueText(found: Detection, model: LibraryViewModel): String {
    if (found.match == null) {
        return if (!model.library.onlineArt) "Online covers are off" else if (!model.library.online()) "No cover yet" else "No cover found: the program's icon is used"
    }
    return when (found.identity.clue) {
        GameIdentifier.Clue.GOG_FILE -> "Found from the game's GOG file"
        GameIdentifier.Clue.STEAM_FILE -> "Found from the game's Steam file"
        GameIdentifier.Clue.PROGRAM -> "Found by the name inside the program"
        GameIdentifier.Clue.FILE_NAME -> "Found by the file's name"
    }
}
