package com.orion.emu.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.orion.emu.core.StringUtils
import com.orion.emu.i18n.Text
import com.orion.emu.i18n.counted
import com.orion.emu.library.GameLibrary
import com.orion.emu.library.SetupBundle
import com.orion.emu.library.SetupBundle.BackupEntry
import com.orion.emu.library.SetupBundle.BackupItem
import com.orion.emu.library.SetupBundle.Category
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface BackupDialogState {
    data object None : BackupDialogState
    data class Inspect(val entry: BackupEntry) : BackupDialogState
    data class Rename(val entry: BackupEntry) : BackupDialogState
    data class DeleteConfirm(val entries: List<BackupEntry>) : BackupDialogState
}

/**
 * Portable `.zip` Backup and Restore: create multiple named `.zip` backups with expandable
 * category inspection (everything checked and collapsed by default), and restore from any
 * saved backup or picked `.zip` file.
 */
@Composable
fun BackupScreen(model: LibraryViewModel, host: Host) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val itch: ItchModel = viewModel()
    var revision by remember { mutableIntStateOf(0) }
    var working by remember { mutableStateOf<String?>(null) }
    var workLabel by remember { mutableStateOf("") }
    var workProgress by remember { mutableFloatStateOf(0f) }
    var pickingFile by remember { mutableStateOf(false) }
    var selectingDelete by remember { mutableStateOf(false) }
    val deleteSelected = remember { mutableStateMapOf<String, Boolean>() }
    var dialogState by remember { mutableStateOf<BackupDialogState>(BackupDialogState.None) }

    var customName by remember { mutableStateOf("") }
    var defaultName by remember(revision) { mutableStateOf(SetupBundle.defaultBackupName()) }

    DisposableEffect(Unit) {
        onDispose { SetupBundle.clearPickedCache(context) }
    }

    val liveItems by produceState<List<BackupItem>>(emptyList(), revision) {
        value = withContext(Dispatchers.IO) { SetupBundle.inspectLiveItems(context) }
    }
    val backups by produceState<List<BackupEntry>>(emptyList(), revision, model.fileAccess) {
        value = withContext(Dispatchers.IO) { SetupBundle.listBackups(context) }
    }

    // All items checked and all categories unexpanded by default
    val exportSelected = remember { mutableStateMapOf<String, Boolean>() }
    val exportExpanded = remember {
        mutableStateMapOf<Category, Boolean>().apply {
            Category.entries.forEach { put(it, false) }
        }
    }
    LaunchedEffect(liveItems) {
        for (item in liveItems) {
            if (item.id !in exportSelected) exportSelected[item.id] = true
        }
    }

    val list = rememberLazyListState()
    val screen = LocalScreenful.current
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    val page = PaddingValues(
        start = safe.calculateStartPadding(direction) + screen.gutter,
        end = safe.calculateEndPadding(direction) + screen.gutter,
        top = safe.calculateTopPadding() + 10.dp,
        bottom = safe.calculateBottomPadding() + 16.dp,
    )
    val wide = Modifier.widthIn(max = 620.dp)

    fun startRestore(entry: BackupEntry, wantedIds: Set<String>) {
        dialogState = BackupDialogState.None
        working = "restore"
        workLabel = "Preparing restore…"
        workProgress = 0.05f
        val wantedCats = entry.items.filter { it.id in wantedIds }.map { it.category }.toSet()
        scope.launch {
            val res = runCatching {
                withContext(Dispatchers.IO) {
                    SetupBundle.importBackup(context, entry, GameLibrary(context), selectedItems = wantedIds) { pct, status ->
                        scope.launch(Dispatchers.Main) {
                            workLabel = "$status ($pct%)"
                            workProgress = pct / 100f
                        }
                    }
                }
            }
            if (res.isSuccess) {
                model.applyRestoredState(refreshStores = Category.ACCOUNTS in wantedCats)
                if (Category.ACCOUNTS in wantedCats) itch.restored()
            }
            SetupBundle.clearPickedCache(context)
            working = null
            revision++
            model.message = res.fold(
                onSuccess = { r -> "Restored ${counted(r.categories.size, "category", "categories")} from ${r.sourceName}" },
                onFailure = { it.message ?: "Restore failed" },
            )
        }
    }

    PinnedPage(
        page,
        scrolled = { list.canScrollBackward },
        header = { ScreenTitle("Backup and restore", modifier = wide, onBack = { model.back() }) },
    ) { inner ->
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = inner,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            if (!model.fileAccess) {
                item {
                    SettingsGroup("Permission needed", wide.animateItem()) {
                        SettingRow(
                            "Allow Orion to manage files",
                            icon = Icons.Folder,
                            detail = "Backups are saved as .zip files in ${SetupBundle.folder(context).path}, which survives uninstalls",
                            onClick = { host.requestFileAccess() },
                        )
                    }
                }
            }

            if (working != null) {
                item {
                    SettingsGroup(if (working == "backup") "Backing up" else "Restoring", wide.animateItem()) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(workLabel.ifEmpty { "Working…" }, color = Ink, style = MaterialTheme.typography.bodyMedium)
                            LinearProgressIndicator(
                                progress = { workProgress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                                color = Amber,
                                trackColor = SurfaceInk.copy(alpha = 0.15f),
                                gapSize = 0.dp,
                                drawStopIndicator = {},
                            )
                        }
                    }
                }
            }

            item {
                val chosenIds = liveItems.filter { exportSelected[it.id] != false }.map { it.id }.toSet()
                SettingsGroup("Backup", wide.animateItem()) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Backup name", Modifier.padding(start = 4.dp), color = InkSoft, style = MaterialTheme.typography.labelMedium)
                        GlassField(
                            value = customName,
                            onChange = { customName = it },
                            hint = defaultName,
                            icon = Icons.Pencil,
                        )
                        Text(
                            "Saves as ${SetupBundle.previewZipFileName(customName, defaultName)} · Leave empty for date & time",
                            Modifier.padding(start = 4.dp),
                            color = InkFaint,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }

                    BackupCategoryTree(
                        items = liveItems,
                        selected = exportSelected,
                        expanded = exportExpanded,
                        enabled = working == null,
                    )

                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                        AccentButton(
                            "Backup selected",
                            Modifier.fillMaxWidth(),
                            enabled = model.fileAccess && working == null && chosenIds.isNotEmpty(),
                        ) {
                            val requested = customName.trim().ifEmpty { defaultName }
                            working = "backup"
                            workLabel = "Preparing backup…"
                            workProgress = 0.05f
                            scope.launch {
                                val res = runCatching {
                                    withContext(Dispatchers.IO) {
                                        SetupBundle.exportAll(
                                            context = context,
                                            selectedItems = chosenIds,
                                            backupName = requested,
                                        ) { pct, status ->
                                            scope.launch(Dispatchers.Main) {
                                                workLabel = "$status ($pct%)"
                                                workProgress = pct / 100f
                                            }
                                        }
                                    }
                                }
                                working = null
                                customName = ""
                                defaultName = SetupBundle.defaultBackupName()
                                revision++
                                model.message = res.fold(
                                    onSuccess = { r -> "Saved ${r.fileName} (${StringUtils.formatBytes(r.sizeBytes)})" },
                                    onFailure = { it.message ?: "Backup failed" },
                                )
                            }
                        }
                    }
                }
            }

            item {
                SettingsGroup("Restore & import", wide.animateItem()) {
                    if (!selectingDelete) {
                        SettingRow(
                            if (pickingFile) "Reading backup .zip…" else "Import from backup .zip…",
                            detail = "Choose any Orion backup .zip file from Downloads, SD card or USB",
                            icon = Icons.Open,
                            onClick = if (working == null && !pickingFile) ({
                                host.pickFile { uri ->
                                    pickingFile = true
                                    scope.launch {
                                        val staged = withContext(Dispatchers.IO) { SetupBundle.stagePickedUri(context, uri) }
                                        pickingFile = false
                                        if (staged == null) {
                                            model.message = "That file is not a valid Orion backup .zip"
                                        } else {
                                            dialogState = BackupDialogState.Inspect(staged)
                                        }
                                    }
                                }
                            }) else null,
                            trailing = if (pickingFile) ({
                                CircularProgressIndicator(Modifier.size(20.dp), color = Amber, strokeWidth = 2.dp)
                            }) else null,
                        )
                    }

                    LaunchedEffect(backups.isEmpty()) {
                        if (backups.isEmpty()) {
                            selectingDelete = false
                            deleteSelected.clear()
                        }
                    }

                    if (backups.isEmpty()) {
                        Text(
                            if (model.fileAccess) "No saved .zip backups in ${SetupBundle.folder(context).path} yet. Create one above or choose a .zip file."
                            else "Allow file access above to see saved .zip backups in ${SetupBundle.folder(context).path}, or import a .zip file above.",
                            Modifier.padding(14.dp),
                            color = InkSoft,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        if (selectingDelete && backups.size > 1) {
                            val allChecked = backups.all { deleteSelected[it.id] == true }
                            SettingRow(
                                if (allChecked) "Deselect all" else "Select all (${backups.size})",
                                icon = Icons.Check,
                                onClick = {
                                    val target = !allChecked
                                    backups.forEach { deleteSelected[it.id] = target }
                                },
                                trailing = {
                                    BackupTickbox(allChecked, "Select all backups") {
                                        val target = !allChecked
                                        backups.forEach { deleteSelected[it.id] = target }
                                    }
                                },
                            )
                        }
                        backups.forEach { entry ->
                            val picked = deleteSelected[entry.id] == true
                            SettingRow(
                                entry.name,
                                detail = formatBackupMeta(entry),
                                value = StringUtils.formatBytes(entry.summary.sizeBytes),
                                icon = if (entry.isLegacyFolder) Icons.Folder else Icons.Package,
                                onClick = if (working == null && !pickingFile) ({
                                    if (selectingDelete) {
                                        deleteSelected[entry.id] = !picked
                                    } else {
                                        dialogState = BackupDialogState.Inspect(entry)
                                    }
                                }) else null,
                                trailing = if (selectingDelete) ({
                                    BackupTickbox(picked, entry.name) { deleteSelected[entry.id] = !picked }
                                }) else null,
                            )
                        }
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (selectingDelete) {
                                val chosenToDelete = backups.filter { deleteSelected[it.id] == true }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    GlassButton("Cancel", Modifier.weight(1f), enabled = working == null) {
                                        selectingDelete = false
                                        deleteSelected.clear()
                                    }
                                    GlassButton(
                                        if (chosenToDelete.isEmpty()) "Delete" else "Delete (${chosenToDelete.size})",
                                        Modifier.weight(1f),
                                        icon = Icons.Trash,
                                        tint = Danger,
                                        enabled = working == null && chosenToDelete.isNotEmpty(),
                                    ) {
                                        dialogState = BackupDialogState.DeleteConfirm(chosenToDelete)
                                    }
                                }
                            } else {
                                GlassButton(
                                    "Select backups to delete",
                                    Modifier.fillMaxWidth(),
                                    icon = Icons.Trash,
                                    tint = Danger,
                                    enabled = working == null && !pickingFile,
                                ) {
                                    deleteSelected.clear()
                                    selectingDelete = true
                                }
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    "Backups are saved as portable .zip files in /sdcard/Orion/SetupBackup so you can keep multiple backups, rename or share them, and import them anytime or on the first launch screen. Uncheck Store logins before sharing a backup with others: it holds your sign-ins.",
                    wide.padding(horizontal = 8.dp),
                    color = InkFaint,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    when (val open = dialogState) {
        BackupDialogState.None -> {}
        is BackupDialogState.Inspect -> {
            RestoreBackupDialog(
                entry = open.entry,
                confirmLabel = "Restore",
                canManage = !open.entry.isExternal && !open.entry.isLegacyFolder,
                canDelete = !open.entry.isExternal,
                onDismiss = {
                    if (open.entry.isExternal) SetupBundle.clearPickedCache(context)
                    dialogState = BackupDialogState.None
                },
                onRename = {
                    dialogState = BackupDialogState.Rename(open.entry)
                },
                onDelete = {
                    dialogState = BackupDialogState.None
                    scope.launch {
                        withContext(Dispatchers.IO) { SetupBundle.deleteBackup(context, open.entry) }
                        revision++
                        model.message = "Deleted ${open.entry.name}"
                    }
                },
                onRestore = { wantedIds ->
                    startRestore(open.entry, wantedIds)
                },
            )
        }
        is BackupDialogState.DeleteConfirm -> {
            val totalSize = open.entries.sumOf { it.summary.sizeBytes }
            val namesPreview = open.entries.joinToString(", ") { it.name }
            GlassDialog(
                title = "Delete ${counted(open.entries.size, "saved backup", "saved backups")}?",
                onDismiss = { dialogState = BackupDialogState.None },
                actions = {
                    ButtonRow {
                        GlassButton("Cancel") { dialogState = BackupDialogState.None }
                        GlassButton("Delete", tint = Danger) {
                            val listToRemove = open.entries
                            dialogState = BackupDialogState.None
                            selectingDelete = false
                            deleteSelected.clear()
                            scope.launch {
                                withContext(Dispatchers.IO) { SetupBundle.deleteBackups(context, listToRemove) }
                                revision++
                                model.message = "Deleted ${counted(listToRemove.size, "backup", "backups")}"
                            }
                        }
                    }
                },
            ) {
                Text(
                    "Removes $namesPreview (${StringUtils.formatBytes(totalSize)}) from Orion/SetupBackup. Your installed app, containers, and games stay.",
                    Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    color = InkSoft,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        is BackupDialogState.Rename -> {
            TextDialog(
                title = "Rename backup",
                initial = open.entry.name,
                hint = "Backup name",
                confirm = "Save",
                onDismiss = { dialogState = BackupDialogState.Inspect(open.entry) },
                reject = { candidate ->
                    if (SetupBundle.sanitizeBackupName(candidate).isEmpty()) "Enter a valid file name" else null
                },
            ) { newName ->
                scope.launch {
                    val renamed = runCatching {
                        withContext(Dispatchers.IO) { SetupBundle.renameBackup(context, open.entry, newName) }
                    }
                    renamed.onSuccess { updated ->
                        revision++
                        dialogState = BackupDialogState.Inspect(updated)
                        model.message = "Renamed to ${updated.name}.zip"
                    }.onFailure { err ->
                        dialogState = BackupDialogState.Inspect(open.entry)
                        model.message = err.message ?: "Could not rename backup"
                    }
                }
            }
        }
    }
}

internal fun categoryIcon(cat: Category) = when (cat) {
    Category.SETTINGS -> Icons.Sliders
    Category.SYSTEM -> Icons.Package
    Category.ACCOUNTS -> Icons.Key
    Category.SAVES -> Icons.Save
}

internal fun formatBackupMeta(entry: BackupEntry): String {
    val s = entry.summary
    val stamp = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.created))
    val parts = buildList {
        add(stamp)
        if (s.containers > 0) add(counted(s.containers, "container", "containers"))
        if (s.games > 0) add(counted(s.games, "game", "games"))
        if (s.accounts.isNotEmpty()) add(s.accounts.joinToString("/"))
        if (entry.isLegacyFolder) add("Legacy folder")
    }
    return parts.joinToString(" · ")
}

/** Expandable list of backup categories & sub-items: checked and unexpanded by default. */
@Composable
internal fun BackupCategoryTree(
    items: List<BackupItem>,
    selected: SnapshotStateMap<String, Boolean>,
    expanded: SnapshotStateMap<Category, Boolean>,
    enabled: Boolean = true,
) {
    val grouped = remember(items) { items.groupBy { it.category } }
    Category.entries.forEach { cat ->
        val catItems = grouped[cat].orEmpty()
        if (catItems.isEmpty()) return@forEach
        val selectedCount = catItems.count { selected[it.id] != false }
        val allOn = selectedCount == catItems.size
        val anyOn = selectedCount > 0
        val isExpanded = expanded[cat] == true
        val chevronAngle by animateFloatAsState(if (isExpanded) 90f else 0f, label = "expand_${cat.key}")

        val statusDetail = when {
            allOn -> cat.detail
            anyOn -> "$selectedCount of ${catItems.size} selected · ${cat.detail}"
            else -> "Excluded"
        }

        SettingRow(
            title = cat.title,
            detail = statusDetail,
            icon = categoryIcon(cat),
            onClick = { expanded[cat] = !isExpanded },
            trailing = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(SurfaceInk.copy(alpha = 0.08f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Forward,
                            if (isExpanded) "Hide ${cat.title}" else "Show ${cat.title}",
                            Modifier.size(16.dp).rotate(chevronAngle),
                            tint = InkSoft,
                        )
                    }
                    Toggle(checked = anyOn) { turnOn ->
                        if (enabled) catItems.forEach { selected[it.id] = turnOn }
                    }
                }
            },
        )

        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically(spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)) + fadeIn(tween(200)),
            exit = shrinkVertically(tween(220)) + fadeOut(tween(160)),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 12.dp, bottom = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(SurfaceInk.copy(alpha = 0.07f))
                    .padding(vertical = 4.dp),
            ) {
                catItems.forEach { item ->
                    val checked = selected[item.id] != false
                    val flip = { if (enabled) selected[item.id] = !checked }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .pressable(enabled = enabled, scale = 0.985f, role = Role.Checkbox, onClick = flip)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                item.title,
                                color = if (checked) Ink else InkSoft,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                item.detail,
                                color = InkFaint,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        BackupTickbox(checked, item.title, flip)
                    }
                }
            }
        }
    }
}

@Composable
internal fun BackupTickbox(on: Boolean, label: String, flip: () -> Unit) {
    Box(
        Modifier.size(32.dp).pressable(scale = 0.9f, role = Role.Checkbox, onClick = flip),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(if (on) Amber.copy(alpha = 0.25f) else Color.Transparent)
                .border(1.5.dp, if (on) Amber else SurfaceInk.copy(alpha = 0.40f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (on) Icon(Icons.Check, "$label selected", Modifier.size(14.dp), tint = Amber)
        }
    }
}

/** Dialog to inspect, customize categories/items, rename, delete, or restore a chosen backup. */
@Composable
internal fun RestoreBackupDialog(
    entry: BackupEntry,
    confirmLabel: String,
    canManage: Boolean,
    canDelete: Boolean,
    onDismiss: () -> Unit,
    onRename: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onRestore: (Set<String>) -> Unit,
) {
    var confirmingDelete by remember { mutableStateOf(false) }
    val selected = remember(entry) {
        mutableStateMapOf<String, Boolean>().apply {
            entry.items.forEach { put(it.id, true) }
        }
    }
    val expanded = remember(entry) {
        mutableStateMapOf<Category, Boolean>().apply {
            Category.entries.forEach { put(it, false) }
        }
    }
    val chosenIds = entry.items.filter { selected[it.id] != false }.map { it.id }.toSet()

    GlassDialog(
        title = entry.name,
        onDismiss = onDismiss,
        actions = {
            ButtonRow {
                GlassButton("Cancel", onClick = onDismiss)
                AccentButton(confirmLabel, enabled = chosenIds.isNotEmpty()) {
                    onRestore(chosenIds)
                }
            }
        },
    ) {
        val summaryLine = buildString {
            append(formatBackupMeta(entry))
            append(" · ")
            append(StringUtils.formatBytes(entry.summary.sizeBytes))
            if (entry.summary.appVersion.isNotEmpty()) {
                append(" · v${entry.summary.appVersion}")
            }
        }
        Text(summaryLine, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = InkSoft, style = MaterialTheme.typography.bodySmall)
        if (canManage && onRename != null) {
            SettingRow("Rename backup", icon = Icons.Pencil, onClick = onRename)
        }
        Spacer(Modifier.height(4.dp))
        BackupCategoryTree(
            items = entry.items,
            selected = selected,
            expanded = expanded,
            enabled = true,
        )
        if (canDelete && onDelete != null) {
            SettingRow(
                title = if (confirmingDelete) "Tap again to delete backup" else "Delete saved backup",
                detail = if (confirmingDelete) "Removes ${entry.file?.name ?: "this backup"} from Orion/SetupBackup" else null,
                icon = Icons.Trash,
                onClick = { if (confirmingDelete) onDelete() else confirmingDelete = true },
                trailing = {
                    if (confirmingDelete) Text("Confirm", color = Danger, style = MaterialTheme.typography.labelLarge)
                },
            )
        }
        Text(
            "Everything inside this backup is selected by default. Tap any category arrow to inspect or uncheck specific items.",
            Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            color = InkFaint,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
