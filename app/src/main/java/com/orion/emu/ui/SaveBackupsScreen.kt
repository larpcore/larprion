package com.orion.emu.ui

import android.os.Environment
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.orion.emu.library.Game
import com.orion.emu.saves.Anchor
import com.orion.emu.saves.Backup
import com.orion.emu.saves.BackupKind
import com.orion.emu.saves.Found
import com.orion.emu.saves.SaveArchive
import com.orion.emu.saves.SaveBackups
import com.orion.emu.saves.SaveBases
import com.orion.emu.saves.SaveChoice
import com.orion.emu.saves.SavePlace
import com.orion.emu.saves.Tally
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** A chosen place and how much lies there now; [tally] is null where it is too much to back up. */
data class PlaceNow(val place: SavePlace, val where: String, val tally: Tally?)

data class SaveView(
    val choice: SaveChoice,
    val places: List<PlaceNow>,
    val found: List<Pair<Found, String>>,
    val backups: List<Backup>,
    val bases: SaveBases?,
    /** Whether a second copy goes to the phone's storage, the folder chosen for it (null is the usual one) and where it goes now (null: not allowed yet). */
    val phoneCopy: Boolean,
    val phoneFolder: String?,
    val phoneRoot: String?,
    val played: Boolean,
)

/** One game's save backups and what is being done with them; one thing at a time. */
class SaveModel(private val backups: SaveBackups, private val scope: CoroutineScope, private val resolver: android.content.ContentResolver, private val game: () -> Game?) {
    var view by mutableStateOf<SaveView?>(null)
        private set
    var doing by mutableStateOf<String?>(null)
        private set
    var outcome by mutableStateOf<String?>(null)
        private set
    var failed by mutableStateOf(false)
        private set

    fun look() = run("Looking…") { null }

    fun backUp() = run("Backing up…") { game ->
        val made = backups.backUp(game, BackupKind.MANUAL)
        val said = "Backed up ${files(made.manifest.files)}"
        when {
            made.onPhone -> "$said to Orion's storage and the phone's storage"
            made.phoneProblem != null -> "$said to Orion's storage. The second copy on the phone's storage was not made: ${made.phoneProblem}"
            else -> "$said to Orion's storage"
        }
    }

    fun import(source: android.net.Uri) = run("Importing…") { game ->
        val made = resolver.openInputStream(source)?.use { backups.import(game, it) } ?: throw java.io.IOException("That file could not be opened.")
        "Imported a backup of ${files(made.manifest.files)}. Tap it below to put it back."
    }

    fun export(backup: Backup, to: android.net.Uri) = run("Saving the file…") {
        resolver.openOutputStream(to)?.use { backups.export(backup, it) } ?: throw java.io.IOException("That file could not be written.")
        "Saved the backup to the file you chose"
    }

    fun restore(backup: Backup, exactly: Boolean) = run("Restoring…") { game ->
        "Restored ${files(backups.restore(game, backup, exactly))} to where they came from"
    }

    fun delete(backup: Backup) = run("Deleting…") {
        backups.delete(backup)
        "Backup deleted"
    }

    fun add(added: List<File>) = change { game, choice ->
        val bases = checkNotNull(backups.bases(game)) { "This game's container is missing." }
        val places = (choice.places + added.mapNotNull(bases::place)).distinctBy { it.key }
        // a place inside another chosen one would be in every backup twice
        choice.copy(places = places.filter { place -> places.none { it != place && place.key.startsWith(it.key + "/") } })
    }

    fun drop(place: SavePlace) = change { _, choice -> choice.copy(places = choice.places - place) }

    fun automatic(on: Boolean) = change { _, choice -> choice.copy(automatic = on) }

    fun keepIn(copy: Boolean, folder: String?) = change { _, choice ->
        backups.phoneCopy = copy
        backups.phoneFolder = folder
        choice
    }

    private fun change(edit: (Game, SaveChoice) -> SaveChoice) = run(null) { game ->
        backups.keep(game, edit(game, backups.choice(game)))
        null
    }

    private fun run(what: String?, work: (Game) -> String?) {
        if (doing != null) return
        doing = what ?: "Saving…"
        if (what != "Looking…") outcome = null
        scope.launch {
            try {
                val (said, seen) = withContext(Dispatchers.IO) {
                    val game = checkNotNull(game()) { "This game is no longer in the library." }
                    val said = work(game)
                    said to see(this@SaveModel.game() ?: game)
                }
                view = seen
                if (said != null) {
                    outcome = said
                    failed = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                outcome = e.message ?: "That did not work."
                failed = true
                withContext(Dispatchers.IO) { runCatching { game()?.let(::see) }.getOrNull() }?.let { view = it }
            } finally {
                doing = null
            }
        }
    }

    private fun see(game: Game): SaveView {
        // each place gets the backups the other has, which brings them back after a reinstall
        runCatching { backups.sync(game) }
        val choice = backups.choice(game)
        val bases = backups.bases(game)
        val places = choice.places.map { place ->
            val file = bases?.file(place)
            PlaceNow(place, where(place), if (file == null) Tally(0, 0, 0) else SaveArchive.measure(file))
        }
        return SaveView(
            choice, places, backups.found(game).map { it to where(it.place) }, backups.list(game), bases, backups.phoneCopy, backups.phoneFolder, backups.phoneRoot()?.path,
            game.info.lastPlayed > 0,
        )
    }

    companion object {
        fun files(count: Int) = if (count == 1) "1 file" else "$count files"

        /** The folder a place lies in, said the way a person would look for it. */
        fun where(place: SavePlace): String {
            val above = place.path.trimEnd('/').substringBeforeLast('/', "")
            val base = when (place.anchor) {
                Anchor.USER -> "Windows user"
                Anchor.GAME -> "Game folder"
                Anchor.DRIVE -> "C: drive"
                Anchor.PHONE -> return phonePath(above)
            }
            return if (above.isEmpty()) base else "$base › ${above.replace("/", " › ")}"
        }

        fun phonePath(path: String): String {
            @Suppress("DEPRECATION")
            val phone = Environment.getExternalStorageDirectory().path
            return when {
                path == phone -> "Phone storage"
                path.startsWith("$phone/") -> "Phone storage › " + path.removePrefix("$phone/").replace("/", " › ")
                "/files/steam/userdata/" in path -> "Steam's save folder"
                "/files/" in path -> "Orion's storage › " + path.substringAfter("/files/").replace("/", " › ")
                else -> path
            }
        }
    }
}

private sealed interface Asking {
    data object Nothing : Asking
    data object Picking : Asking
    data object Folder : Asking
    data object PhoneFolder : Asking
    data class About(val backup: Backup) : Asking
}

@Composable
fun SaveBackupsScreen(model: LibraryViewModel, host: Host, id: String) {
    val saves = remember(id) { model.saves(id) }
    val game = model.game(id)?.name.orEmpty()
    var asking by remember { mutableStateOf<Asking>(Asking.Nothing) }
    val close = { asking = Asking.Nothing }
    LaunchedEffect(saves) { saves.look() }
    val view = saves.view
    val state = rememberLazyListState()
    val page = WindowInsets.safeDrawing.asPaddingValues()
    val wide = Modifier.widthIn(max = 620.dp)
    val padding = PaddingValues(start = 18.dp, end = 18.dp, top = page.calculateTopPadding() + 12.dp, bottom = page.calculateBottomPadding() + 18.dp)
    val idle = saves.doing == null

    when (val open = asking) {
        Asking.Nothing -> {}
        Asking.Picking -> view?.bases?.let { bases ->
            SavePicker(bases, model.fileAccess, { host.requestFileAccess() }, close) {
                close()
                saves.add(it)
            }
        }
        Asking.Folder -> ChoiceDialog(
            "Where to keep backups",
            listOf(0 to "Orion's storage and the phone's storage", 1 to "Orion's storage only", 2 to "Orion's storage and a folder I choose"),
            when {
                view?.phoneCopy != true -> 1
                view.phoneFolder != null -> 2
                else -> 0
            },
            close,
            detail = {
                when (it) {
                    0 -> "Recommended. The second copy, in Orion › Save backups on the phone, stays when Orion is removed"
                    1 -> "Backups are lost if Orion is removed"
                    else -> "The second copy goes to a folder you choose; you can copy or sync it"
                }
            },
        ) { mode ->
            when {
                mode == 1 -> {
                    close()
                    saves.keepIn(false, null)
                }
                mode == 0 -> {
                    close()
                    saves.keepIn(true, null)
                    if (!model.fileAccess) host.requestFileAccess()
                }
                !model.fileAccess -> {
                    close()
                    host.requestFileAccess()
                }
                else -> asking = Asking.PhoneFolder
            }
        }
        Asking.PhoneFolder -> FolderDialog(view?.phoneFolder, close) {
            close()
            saves.keepIn(true, it)
        }
        is Asking.About -> BackupDialog(open.backup, close, restore = { exactly ->
            close()
            saves.restore(open.backup, exactly)
        }, export = {
            close()
            host.createFile("${model.game(id)?.name.orEmpty().ifBlank { "Orion" }} saves ${open.backup.file.nameWithoutExtension}.zip") { saves.export(open.backup, it) }
        }, delete = {
            close()
            saves.delete(open.backup)
        })
    }

    PinnedPage(
        padding, scrolled = { state.canScrollBackward },
        header = { ScreenTitle("Save backups", game, wide, onBack = { model.back() }) },
    ) { inner ->
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = inner, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                Column(wide.fillMaxWidth().glass(RoundedCornerShape(20.dp), LocalCard.current).padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!idle) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = Amber, strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(saves.doing ?: headline(view), color = Ink, style = MaterialTheme.typography.titleMedium)
                    }
                    // the line is there while something runs too, so that the card and what is under it stay put
                    Text(
                        if (idle) saves.outcome ?: hint(view) else "", Modifier.padding(top = 4.dp),
                        color = if (saves.failed) Amber else InkSoft, style = MaterialTheme.typography.bodyMedium, minLines = 1,
                    )
                    Spacer(Modifier.height(14.dp))
                    Buttons(
                        canBackUp = idle && view?.choice?.places?.isNotEmpty() == true, canAdd = idle && view?.bases != null,
                        backUp = { saves.backUp() }, add = { asking = Asking.Picking }, import = { host.pickFile { saves.import(it) } },
                    )
                }
            }
            if (view == null) return@LazyColumn
            if (view.places.isNotEmpty()) item {
                SettingsGroup("What gets backed up", wide) {
                    view.places.forEach { now ->
                        val tally = now.tally
                        val much = when {
                            tally == null -> "Too much for a save backup"
                            tally.files == 0 -> "Nothing there now"
                            else -> "${SaveModel.files(tally.files)} · ${size(tally.bytes)}"
                        }
                        SettingRow(now.place.name, detail = "${now.where}\n$much", trailing = {
                            RoundButton(Icons.Close, "Stop backing up ${now.place.name}", size = 30.dp) { saves.drop(now.place) }
                        })
                    }
                }
            }
            if (view.backups.isNotEmpty()) item {
                SettingsGroup("Backups", wide) {
                    view.backups.forEach { backup ->
                        SettingRow(
                            moment(backup.manifest.taken),
                            detail = "${backup.manifest.kind.title} · ${SaveModel.files(backup.manifest.files)} · ${size(backup.manifest.bytes)}",
                            onClick = { if (idle) asking = Asking.About(backup) },
                        )
                    }
                }
            }
            if (view.found.isNotEmpty()) item {
                SettingsGroup("Files the game just wrote: tap one to back it up", wide) {
                    view.found.forEach { (found, where) ->
                        val add = { view.bases?.file(found.place)?.let { saves.add(listOf(it)) } ?: Unit }
                        SettingRow(
                            found.place.name, detail = "$where\n${SaveModel.files(found.files)} changed", onClick = add,
                            icon = if (found.folder) Icons.Folder else Icons.File,
                            trailing = { Icon(Icons.Plus, "Back this up", Modifier.size(22.dp), tint = Amber) },
                        )
                    }
                }
            } else if (view.places.isEmpty()) item {
                Text(
                    if (!view.played) "How this works:\n1. Play the game and save once. Orion lists here the files it wrote.\n2. Tap + next to them, then Back up now.\n3. New phone or reinstalled Orion? Use Import a backup, then tap the backup to put it back."
                    else "Nothing new was seen since the last start. Tap Choose what to back up and pick the game's save folders, or play, save, and come back. Have a backup file already? Import a backup.",
                    wide.padding(horizontal = 16.dp), color = InkSoft, style = MaterialTheme.typography.bodyMedium,
                )
            }
            item {
                SettingsGroup("Options", wide) {
                    SettingRow(
                        "Back up after playing", detail = "A copy after each game that changed these places; the last 10 are kept",
                        onClick = { saves.automatic(!view.choice.automatic) },
                        trailing = { Toggle(view.choice.automatic) { saves.automatic(it) } },
                    )
                    SettingRow(
                        "Keep backups in",
                        value = when {
                            !view.phoneCopy -> "Orion only"
                            view.phoneFolder != null -> "Orion and a folder"
                            else -> "Orion and phone"
                        },
                        detail = when {
                            !view.phoneCopy -> "Backups are lost if Orion is removed. Tap to keep a second copy on the phone's storage too"
                            view.phoneRoot == null -> "Tap to allow Orion to use the phone's storage for the second copy"
                            else -> "A second copy is kept in ${SaveModel.phonePath(view.phoneRoot)}"
                        },
                        onClick = { asking = Asking.Folder },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Buttons(canBackUp: Boolean, canAdd: Boolean, backUp: () -> Unit, add: () -> Unit, import: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AccentButton("Back up now", enabled = canBackUp, onClick = backUp)
        GlassButton("Import a backup", Modifier.height(44.dp), enabled = canAdd, onClick = import)
        GlassButton("Choose what to back up", Modifier.height(44.dp), enabled = canAdd, onClick = add)
    }
}

private fun headline(view: SaveView?) = when {
    view == null -> "Save backups"
    view.choice.places.isEmpty() -> "Choose what to back up"
    else -> view.backups.firstOrNull { it.manifest.kind != BackupKind.SAFETY }?.manifest?.taken?.let(::lastBackup) ?: "No backup yet"
}

/** What the card says under its headline when nothing has just been done. */
private fun hint(view: SaveView?) = when {
    view == null -> ""
    view.choice.places.isEmpty() -> "Choose the folders where this game keeps its saves, or import a backup you made before"
    view.choice.places.size == 1 -> "1 place is copied"
    else -> "${view.choice.places.size} places are copied"
}

private fun lastBackup(taken: Long): String {
    val now = System.currentTimeMillis()
    return if (now - taken < DateUtils.MINUTE_IN_MILLIS) "Backed up just now"
    else "Last backup ${DateUtils.getRelativeTimeSpanString(taken, now, DateUtils.MINUTE_IN_MILLIS)}"
}

@Composable
private fun size(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

@Composable
private fun moment(time: Long): String =
    DateUtils.formatDateTime(LocalContext.current, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)

@Composable
private fun BackupDialog(backup: Backup, close: () -> Unit, restore: (Boolean) -> Unit, export: () -> Unit, delete: () -> Unit) {
    var sure by remember { mutableStateOf(false) }
    var exactly by remember { mutableStateOf(false) }
    GlassDialog(
        moment(backup.manifest.taken), close,
        actions = {
            ButtonRow {
                GlassButton(if (sure) "Tap again" else "Delete", tint = Danger) { if (sure) delete() else sure = true }
                GlassButton("Cancel", onClick = close)
                AccentButton("Restore") { restore(exactly) }
            }
        },
    ) {
        backup.manifest.held.forEach { held ->
            SettingRow(held.place.name, detail = "${SaveModel.where(held.place)} · ${SaveModel.files(held.files)}", icon = if (held.folder) Icons.Folder else Icons.File)
        }
        Text(
            "Restore puts these files back where they came from, over the ones there now. What is there now is backed up first.",
            Modifier.padding(horizontal = 8.dp, vertical = 8.dp), color = InkSoft, style = MaterialTheme.typography.bodyMedium,
        )
        SettingRow("Save a copy as a file", detail = "To keep it elsewhere or take it to another phone; Import puts it back", onClick = export, icon = Icons.Download)
        if (backup.manifest.held.any { it.folder }) SettingRow(
            "Remove newer files", detail = if (exactly) "The folders end up exactly as they were" else "Files added since stay where they are",
            onClick = { exactly = !exactly }, trailing = { Toggle(exactly) { exactly = it } },
        )
    }
}

/** Any number of folders and files, from the game's container, its own folder or anywhere on the phone. */
@Composable
private fun SavePicker(bases: SaveBases, fileAccess: Boolean, allow: () -> Unit, onDismiss: () -> Unit, onPick: (List<File>) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val roots = remember(fileAccess) {
        listOfNotNull(
            "Windows" to bases.user, bases.game?.let { "Game" to it }, "C: drive" to bases.drive,
        ) + if (fileAccess) storageRoots(context).filter { it.first != "Downloads" } else emptyList()
    }
    var root by remember { mutableStateOf(roots.first()) }
    var folder by remember { mutableStateOf(roots.first().second) }
    val chosen = remember { mutableStateListOf<File>() }
    val inside by produceState<List<File>?>(null, folder) {
        value = null
        value = withContext(Dispatchers.IO) {
            // the downloader's own notes lie in a Steam game's folder and are nothing to keep
            folder.listFiles()?.filter { it.name != ".DepotDownloader" }
                ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() }).orEmpty()
        }
    }
    fun flip(file: File) {
        if (!chosen.remove(file)) chosen.add(file)
    }

    GlassDialog(
        "Folders and files", onDismiss, scrolls = false,
        actions = {
            ButtonRow {
                GlassButton("Cancel", onClick = onDismiss)
                AccentButton("Add", enabled = chosen.isNotEmpty()) { onPick(chosen.toList()) }
            }
        },
    ) {
        Segmented(roots.map { it.first }, roots.indexOf(root), Modifier.fillMaxWidth()) {
            root = roots[it]
            folder = roots[it].second
        }
        if (!fileAccess) SettingRow("Show the phone's storage too", onClick = allow, icon = Icons.Folder)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.heightIn(min = 34.dp), verticalAlignment = Alignment.CenterVertically) {
            if (folder != root.second) {
                RoundButton(Icons.Back, "Up one folder", size = 34.dp) { folder.parentFile?.let { folder = it } }
                Spacer(Modifier.width(10.dp))
            } else Spacer(Modifier.width(8.dp))
            Text(
                if (folder == root.second) root.first else folder.path.removePrefix(root.second.path).trim('/').replace("/", " › "),
                color = InkSoft, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        val list = inside
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 160.dp, max = 340.dp)) {
            if (list != null && list.isEmpty()) item { Text("This folder is empty.", Modifier.padding(14.dp), color = InkFaint) }
            items(list.orEmpty(), key = { it.path }) { file ->
                val directory = file.isDirectory
                SettingRow(
                    file.name, onClick = { if (directory) folder = file else flip(file) },
                    icon = if (directory) Icons.Folder else Icons.File,
                    trailing = { Tickbox(file in chosen, file.name) { flip(file) } },
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            if (chosen.isEmpty()) "Tick the circles; tap a folder's name to open it" else "${chosen.size} chosen",
            Modifier.padding(horizontal = 8.dp), color = InkFaint, style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun Tickbox(on: Boolean, name: String, flip: () -> Unit) {
    Box(
        Modifier.size(34.dp).pressable(scale = 0.9f, role = Role.Checkbox, onClick = flip),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(24.dp).clip(CircleShape).background(if (on) Amber.copy(alpha = 0.25f) else Color.Transparent)
                .border(1.5.dp, if (on) Amber else Color(0x66FFFFFF), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (on) Icon(Icons.Check, "$name chosen", Modifier.size(15.dp), tint = Amber)
        }
    }
}
