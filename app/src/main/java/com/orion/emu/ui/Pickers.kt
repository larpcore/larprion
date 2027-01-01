package com.orion.emu.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import java.io.File
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.orion.emu.library.ArtFinder
import com.orion.emu.library.ContainerChoice
import com.orion.emu.library.ContainerRow
import com.orion.emu.library.VideoLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun wrapperName(id: String): String = when (id) {
    "dxml" -> "DXML"
    "dxvk+vkd3d" -> "DXVK + VKD3D"
    "wined3d" -> "WineD3D"
    else -> id
}

/** Shown before switching to DXML so players know it is early experimental work. */
/** Shown instead of switching to DXML while another Vulkan wrapper is chosen: nothing is changed behind the player's back. */
@Composable
fun DxmlNeedsOrionWrapperDialog(wrapperTitle: String, onDismiss: () -> Unit) {
    GlassDialog("DXML needs Orion's wrapper", onDismiss, actions = { ButtonRow { AccentButton("OK", onClick = onDismiss) } }) {
        Text(
            "This game uses the $wrapperTitle wrapper. DXML only runs on Orion's own wrapper, with passthrough on, so it cannot be chosen now.",
            Modifier.padding(horizontal = 6.dp, vertical = 5.dp), color = Ink,
        )
        Text(
            "To use DXML, first choose Orion's wrapper under Driver > Wrapper.",
            Modifier.padding(horizontal = 6.dp, vertical = 5.dp), color = InkSoft,
        )
    }
}

@Composable
fun DxmlNoticeDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    GlassDialog(
        "DXML is in an early stage", onDismiss,
        actions = {
            ButtonRow {
                GlassButton("Cancel", onClick = onDismiss)
                AccentButton("Use DXML", onClick = onConfirm)
            }
        },
    ) {
        val pad = Modifier.padding(horizontal = 6.dp, vertical = 5.dp)
        Text(
            "DXML is in a very early stage and is not completed yet. Expect bugs, rendering glitches, crashes, and missing features.",
            pad, color = Ink,
        )
        Text(
            "It cannot be compared with DXVK, which has years of optimizations and game fixes behind it. For the best compatibility and stability, use DXVK + VKD3D.",
            pad, color = InkSoft,
        )
        Text(
            "DXML is for Mali GPUs only and forces the System driver with passthrough on (no VKD3D-Proton).",
            pad, color = InkFaint, style = MaterialTheme.typography.bodySmall,
        )
    }
}

fun containerSummary(row: ContainerRow): String =
    listOf(resolutionText(row.resolution), wrapperName(row.wrapper), if (row.games == 1) "1 game" else "${row.games} games").joinToString(" · ")

fun choiceName(choice: ContainerChoice, containers: List<ContainerRow>): String = when (choice) {
    ContainerChoice.Automatic -> containers.firstOrNull { it.isDefault }?.let { "Automatic (${it.name})" } ?: "Automatic"
    is ContainerChoice.Existing -> containers.firstOrNull { it.id == choice.id }?.name ?: "Container ${choice.id}"
    is ContainerChoice.New -> "New: ${choice.name}"
}

/** Which container a game lives in: the usual one, any that exists, or a new one of its own. */
@Composable
fun ContainerPicker(
    containers: List<ContainerRow>,
    selected: ContainerChoice,
    automatic: Boolean,
    suggestedName: String,
    onDismiss: () -> Unit,
    onPick: (ContainerChoice) -> Unit,
) {
    var naming by remember { mutableStateOf(false) }
    if (naming) {
        TextDialog("New container", suggestedName, "Name", "Use it", onDismiss = { naming = false }) { onPick(ContainerChoice.New(it)) }
        return
    }
    GlassDialog("Container", onDismiss) {
        @Composable
        fun mark(chosen: Boolean) {
            if (chosen) Icon(Icons.Check, "Chosen", Modifier.size(20.dp), tint = Amber) else Spacer(Modifier.size(20.dp))
        }
        if (automatic) SettingRow(
            "Automatic",
            detail = containers.firstOrNull { it.isDefault }?.let { "Uses ${it.name}" } ?: "Orion sets one up the first time",
            onClick = { onPick(ContainerChoice.Automatic) },
            trailing = { mark(selected == ContainerChoice.Automatic) },
            icon = Icons.Bolt,
        )
        containers.forEach { row ->
            SettingRow(row.name, detail = containerSummary(row), onClick = { onPick(ContainerChoice.Existing(row.id)) }, trailing = {
                mark(selected == ContainerChoice.Existing(row.id))
            }, icon = Icons.Wine)
        }
        SettingRow(
            "New container…", detail = "A separate Wine setup for games that need their own", onClick = { naming = true },
            trailing = { if (selected is ContainerChoice.New) mark(true) else Icon(Icons.Plus, null, Modifier.size(20.dp), tint = Amber) },
            icon = Icons.Add,
        )
    }
}

/** Search the stores by name and take the right game's pictures. */
@Composable
fun ArtSearch(finder: () -> ArtFinder, initial: String, onDismiss: () -> Unit, onPick: (ArtFinder.Match) -> Unit) {
    var term by remember { mutableStateOf(initial) }
    var results by remember { mutableStateOf<List<ArtFinder.Match>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    fun search() {
        if (term.isBlank()) return
        job?.cancel()
        busy = true
        job = scope.launch {
            results = withContext(Dispatchers.IO) { runCatching { finder().search(term.trim()) }.getOrDefault(emptyList()) }
            busy = false
        }
    }
    remember { search() }
    val missing = missingLink()
    OnReconnect { search() }

    GlassDialog("Find the game", onDismiss, scrolls = false) {
        GlassField(term, { term = it }, "Game name", icon = Icons.Search, onDone = ::search)
        Spacer(Modifier.height(12.dp))
        val found = results
        when {
            busy -> Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(30.dp), color = Amber) }
            found.isNullOrEmpty() && missing != null -> OfflineCard(missing, "Searching the stores needs the internet.")
            found.isNullOrEmpty() -> Text("Nothing found. Check the spelling.", Modifier.padding(14.dp), color = InkSoft)
            else -> LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(found, key = { it.source.name + it.id }) { match ->
                    Row(Modifier.fillMaxWidth().pressable { onPick(match) }.padding(vertical = 7.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        WebArt(match.covers.drop(if (match.source == ArtFinder.Source.STEAM) 1 else 0), match.title, Modifier.width(48.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp)))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(match.title, color = Ink, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(sourceName(match.source), match.year?.toString()).joinToString(" · "),
                                color = InkFaint, style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Another trailer for a game: any of the store's videos, a YouTube link, a file on the phone, or none. */
@Composable
fun TrailerPicker(
    finder: () -> ArtFinder,
    steamId: String?,
    current: String?,
    own: Boolean,
    onDismiss: () -> Unit,
    onChoose: (trailer: String?, clip: String?) -> Unit,
    onAutomatic: () -> Unit,
    onPickFile: () -> Unit,
) {
    var link by remember { mutableStateOf("") }
    val missing = missingLink()
    val videos by produceState<List<ArtFinder.Video>?>(if (steamId == null) emptyList() else null, steamId, missing == null) {
        if (steamId != null) value = withContext(Dispatchers.IO) { runCatching { finder().videos(steamId) }.getOrNull().orEmpty() }
    }
    val fromLink = VideoLink.fromLink(link)

    GlassDialog("Trailer", onDismiss, scrolls = false) {
        LazyColumn(Modifier.fillMaxWidth()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlassField(link, { link = it }, "Paste a YouTube link", Modifier.weight(1f), onDone = { fromLink?.let { onChoose(it, null) } })
                    Spacer(Modifier.width(8.dp))
                    AccentButton("Use", enabled = fromLink != null) { fromLink?.let { onChoose(it, null) } }
                }
                Spacer(Modifier.height(6.dp))
                SettingRow("A video on this phone", onClick = onPickFile, icon = Icons.Film)
                if (steamId != null) SettingRow(
                    "Automatic", detail = "Orion's pick from the store", onClick = onAutomatic,
                    trailing = { Mark(!own) },
                    icon = Icons.Bolt,
                )
                SettingRow("No trailer", onClick = { onChoose(null, null) }, trailing = { Mark(own && current == null) }, icon = Icons.EyeOff)
                if (steamId != null) Text(
                    "FROM THE STORE", Modifier.padding(start = 18.dp, top = 10.dp, bottom = 4.dp), color = InkFaint, style = MaterialTheme.typography.labelMedium,
                )
            }
            val list = videos
            if (list == null) item {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp), color = Amber) }
            } else if (list.isEmpty() && steamId != null) item {
                if (missing != null) OfflineCard(missing, "The store's videos need the internet. A video on this phone works without it.")
                else Text("The store lists no videos, or could not be reached.", Modifier.padding(18.dp), color = InkSoft)
            } else items(list) { video ->
                val url = video.trailer ?: video.clip
                Row(Modifier.fillMaxWidth().pressable { onChoose(url, video.clip) }.padding(vertical = 7.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    WebArt(listOfNotNull(video.picture), "", Modifier.width(96.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)))
                    Spacer(Modifier.width(12.dp))
                    Text(video.title, Modifier.weight(1f), color = Ink, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Mark(url == current)
                }
            }
        }
    }
}

@Composable
private fun Mark(chosen: Boolean) {
    if (chosen) Icon(Icons.Check, "Chosen", Modifier.size(20.dp), tint = Amber) else Spacer(Modifier.size(20.dp))
}

fun sourceName(source: ArtFinder.Source): String = when (source) {
    ArtFinder.Source.GOG -> "GOG"
    ArtFinder.Source.STEAM -> "Steam"
    ArtFinder.Source.STEAMGRIDDB -> "SteamGridDB"
}

/** A folder of the phone, found by walking to it. */
@Composable
fun FolderDialog(initial: String?, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val roots = remember { storageRoots(context) }
    var folder by remember { mutableStateOf(initial?.let(::File)?.takeIf { it.isDirectory } ?: roots.first().second) }
    val inside by produceState<List<File>?>(null, folder) {
        value = null
        value = withContext(Dispatchers.IO) {
            // folders the phone hides (a name that starts with a dot) are listed too, after the others
            folder.listFiles()?.filter { it.isDirectory }?.sortedWith(compareBy({ it.name.startsWith(".") }, { it.name.lowercase() })).orEmpty()
        }
    }
    GlassDialog(
        "Choose a folder", onDismiss, scrolls = false,
        actions = {
            ButtonRow {
                GlassButton("Cancel", onClick = onDismiss)
                AccentButton("Use this folder") { onPick(folder.path) }
            }
        },
    ) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            roots.forEach { (name, root) -> GlassButton(name, icon = Icons.Folder, tint = if (folder == root) Amber else Ink) { folder = root } }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (roots.none { it.second == folder }) {
                RoundButton(Icons.Back, "Up one folder", size = 34.dp) { folder.parentFile?.let { folder = it } }
                Spacer(Modifier.width(10.dp))
            }
            Text(folder.path, color = InkSoft, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(6.dp))
        val list = inside
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 320.dp)) {
            if (list != null && list.isEmpty()) item { Text("No folders inside this one.", Modifier.padding(14.dp), color = InkFaint) }
            items(list.orEmpty(), key = { it.path }) { SettingRow(it.name, onClick = { folder = it }, icon = Icons.Open) }
        }
    }
}

/** A program (.exe) of the phone, found by walking to it: folders to walk into, exe files to pick. */
@Composable
fun ExePickerDialog(initial: File?, onDismiss: () -> Unit, onPick: (File) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val roots = remember { storageRoots(context) }
    var folder by remember(initial) { mutableStateOf(initial?.parentFile?.takeIf { it.isDirectory } ?: roots.first().second) }
    val inside by produceState<List<File>?>(null, folder) {
        value = null
        value = withContext(Dispatchers.IO) {
            folder.listFiles()?.filter { it.isDirectory || it.extension.equals("exe", true) }
                ?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })).orEmpty()
        }
    }
    GlassDialog(
        "Change exe", onDismiss, scrolls = false,
        actions = {
            ButtonRow {
                GlassButton("Cancel", onClick = onDismiss)
            }
        },
    ) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            roots.forEach { (name, root) -> GlassButton(name, icon = Icons.Folder, tint = if (folder == root) Amber else Ink) { folder = root } }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (roots.none { it.second == folder }) {
                RoundButton(Icons.Back, "Up one folder", size = 34.dp) { folder.parentFile?.let { folder = it } }
                Spacer(Modifier.width(10.dp))
            }
            Text(folder.path, color = InkSoft, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(6.dp))
        val list = inside
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 320.dp)) {
            if (list != null && list.isEmpty()) item { Text("No folders or exe files inside this one.", Modifier.padding(14.dp), color = InkFaint) }
            items(list.orEmpty(), key = { it.path }) { entry ->
                if (entry.isDirectory) SettingRow(entry.name, onClick = { folder = entry }, icon = Icons.Open)
                else SettingRow(entry.name, detail = "exe", onClick = { onPick(entry) }, icon = Icons.File)
            }
        }
    }
}

/** Asked before a game's own settings are thrown away: one touch must not do that. */
@Composable
fun ForgetDialog(game: String, onDismiss: () -> Unit, onForget: () -> Unit) {
    GlassDialog(
        "Forget this game's settings?", onDismiss,
        actions = {
            ButtonRow {
                GlassButton("Cancel", onClick = onDismiss)
                GlassButton("Forget them", tint = Danger, onClick = onForget)
            }
        },
    ) {
        Text(
            "$game goes back to whatever its container has. Its own resolution, Direct3D and other values are lost.",
            Modifier.padding(horizontal = 8.dp), color = InkSoft, style = MaterialTheme.typography.bodyMedium,
        )
    }
}
