package com.orion.emu.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import com.orion.emu.i18n.Text
import com.orion.emu.library.GameFiles
import com.orion.emu.mods.ImportedTool
import com.orion.emu.mods.ModToolAdvancedPlugin
import com.orion.emu.mods.ModToolListEditPlugin
import com.orion.emu.mods.ModToolListPlugin
import com.orion.emu.mods.ModToolMediaPlugin
import com.orion.emu.mods.ModToolOrderPlugin
import com.orion.emu.mods.ModToolPlugin
import com.orion.emu.mods.ModTools
import com.orion.emu.mods.ToolActionParams
import com.orion.emu.mods.ToolActionResult
import com.orion.emu.mods.ToolList
import com.orion.emu.mods.ToolListItem
import com.orion.emu.mods.ToolPage
import com.orion.emu.mods.ToolDescriptor
import com.orion.emu.mods.ToolModInfo
import com.orion.emu.mods.ToolProgress
import com.orion.emu.mods.ToolRow
import com.orion.emu.mods.ToolRowType
import com.orion.emu.mods.ToolVariationRequired
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun toolDisplayName(context: Context, uri: Uri): String {
    var name: String? = null
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) name = c.getString(0)
    }
    return (name ?: uri.lastPathSegment ?: "tool.zip").substringAfterLast('/')
}

private fun copyToolUri(context: Context, uri: Uri): File {
    val name = toolDisplayName(context, uri).replace(Regex("[^A-Za-z0-9._-]"), "_")
    val target = File(context.cacheDir, "modtool-$name")
    context.contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use { input.copyTo(it) } }
        ?: throw java.io.IOException("Cannot read the selected file")
    return target
}

@Composable
fun ModManagerScreen(model: LibraryViewModel, host: Host) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("modtools", Context.MODE_PRIVATE) }
    var tools by remember { mutableStateOf<List<ImportedTool>>(emptyList()) }
    var opened by remember { mutableStateOf<ImportedTool?>(null) }
    var plugin by remember { mutableStateOf<ModToolPlugin?>(null) }
    var descriptor by remember { mutableStateOf<ToolDescriptor?>(null) }
    var pickActionId by remember { mutableStateOf("install") }
    var mods by remember { mutableStateOf<List<ToolModInfo>>(emptyList()) }
    var toolsLoading by remember { mutableStateOf(true) }
    var toolLoading by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var toolsLoaded by remember { mutableStateOf(false) }
    var loadedFor by remember { mutableStateOf<String?>(null) }
    var savedLoads by remember { mutableStateOf<Map<String, ModLoad>>(emptyMap()) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var progressLabel by remember { mutableStateOf<String?>(null) }
    var cancelRequested by remember { mutableStateOf(false) }
    var logs by remember { mutableStateOf<List<String>>(emptyList()) }
    val taskScope = remember { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    DisposableEffect(Unit) { onDispose { taskScope.cancel() } }
    var pendingVariation by remember { mutableStateOf<PendingVariation?>(null) }
    var customFolder by remember(opened?.id) { mutableStateOf(opened?.id?.let { prefs.getString("folder_$it", null) }) }
    var folderPicker by remember { mutableStateOf(false) }
    var editRow by remember { mutableStateOf<ToolRow?>(null) }
    var dropRow by remember { mutableStateOf<ToolRow?>(null) }
    var listItems by remember { mutableStateOf<Map<String, List<ToolListItem>>>(emptyMap()) }
    var imageMap by remember { mutableStateOf<Map<String, ByteArray>>(emptyMap()) }
    var confirmAction by remember { mutableStateOf<Pair<ToolRow, ToolListItem?>?>(null) }
    var pendingExport by remember { mutableStateOf<ToolActionResult?>(null) }
    var pendingFolderRow by remember { mutableStateOf<ToolRow?>(null) }
    var pendingFileRow by remember { mutableStateOf<ToolRow?>(null) }
    var openedPage by remember { mutableStateOf<String?>(null) }
    var editItemTarget by remember { mutableStateOf<Pair<ToolList, ToolListItem>?>(null) }
    var confirmRollback by remember { mutableStateOf<ImportedTool?>(null) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val onProgress: (Float) -> Unit = { v -> mainHandler.post { progress = v } }
    fun execAction(p: ModToolPlugin, f: String, actionId: String, params: ToolActionParams, cb: ((Float) -> Unit)?): ToolActionResult? {
        return if (p is ModToolAdvancedPlugin) {
            p.executeActionAdvanced(context, f, actionId, params, { tp: ToolProgress ->
                tp.percent?.let { cb?.invoke(it) }
                tp.label?.let { mainHandler.post { progressLabel = it } }
            }, { cancelRequested })
        } else p.executeAction(context, f, actionId, params, cb)
    }

    fun gameOf(tool: ImportedTool?) = tool?.let { t ->
        model.games.orEmpty().firstOrNull { g -> t.executables.any { g.program?.name.equals(it, true) } }
    }
    val game = gameOf(opened)
    val folder = customFolder ?: game?.program?.let { GameFiles.gameFolder(it)?.absolutePath }
    fun folderOf(tool: ImportedTool?): String? {
        if (tool == null) return null
        if (opened?.id == tool.id) return folder
        return prefs.getString("folder_${tool.id}", null)
            ?: gameOf(tool)?.program?.let { GameFiles.gameFolder(it)?.absolutePath }
    }

    LaunchedEffect(refresh) {
        // the first fill shows the page structure with quiet placeholders; later refreshes update in place
        if (!toolsLoaded) toolsLoading = true
        tools = withContext(Dispatchers.IO) { runCatching { ModTools.installed(context) }.getOrDefault(emptyList()) }
        toolsLoading = false
        toolsLoaded = true
    }
    LaunchedEffect(opened?.id, folder, refresh) {
        val t = opened
        if (t == null) { toolLoading = false; return@LaunchedEffect }
        // switching keeps any cached data visible until the new tool is ready; refreshes update in place
        val sameTool = loadedFor == t.id
        if (!sameTool) toolLoading = true
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val p = ModTools.loadPlugin(context, t)
                val d = p.describe()
                if (folder == null) ModLoad(p, d, emptyList(), emptyMap(), emptyMap())
                else coroutineScope {
                    val allLists = d.lists + d.pages.flatMap { it.lists }
                    val modsAwait = async { p.listMods(context, folder) }
                    val itemsAwait = async {
                        allLists.associate { l -> l.id to ((p as? ModToolListPlugin)?.listItems(context, folder, l.id) ?: emptyList<ToolListItem>()) }
                    }
                    val imagesAwait = async {
                        (p as? ModToolMediaPlugin)?.let { mp ->
                            d.sections.flatMap { s -> s.rows }.filter { it.type == ToolRowType.IMAGE }
                                .mapNotNull { row -> mp.image(context, folder, row.id)?.let { row.id to it } }.toMap()
                        } ?: emptyMap()
                    }
                    ModLoad(p, d, modsAwait.await(), itemsAwait.await(), imagesAwait.await())
                }
            }
        }
        if (opened?.id != t.id) return@LaunchedEffect
        result.onSuccess {
            plugin = it.plugin; descriptor = it.descriptor; mods = it.mods; listItems = it.lists; imageMap = it.images
            loadedFor = t.id; error = null
            savedLoads = savedLoads + (t.id to it)
        }.onFailure { error = it.message ?: it.toString() }
        if (opened?.id == t.id) toolLoading = false
    }
    fun runTask(label: String, task: () -> Unit, done: () -> Unit = {}) {
        if (busy != null) return
        busy = label; error = null; progress = null; progressLabel = null; cancelRequested = false; logs = emptyList()
        taskScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { task() } }
            result.onFailure { error = it.message ?: it.toString() }
            busy = null; progress = null
            if (result.isSuccess) done()
        }
    }

    /** Removes a file this screen copied into the cache; never touches paths the user chose. */
    fun deleteStaged(path: String?) {
        if (path != null && File(path).parentFile == context.cacheDir) runCatching { File(path).delete() }
    }

    // back leaves a dialog, then a tool page, then the tool itself; only after all that does the screen go
    BackHandler(enabled = pendingVariation != null || editRow != null || dropRow != null || confirmAction != null || confirmRollback != null || editItemTarget != null || folderPicker || openedPage != null || opened != null) {
        when {
            pendingVariation != null -> { deleteStaged(pendingVariation?.base?.path); pendingVariation = null }
            editRow != null -> editRow = null
            dropRow != null -> dropRow = null
            confirmAction != null -> confirmAction = null
            confirmRollback != null -> confirmRollback = null
            editItemTarget != null -> editItemTarget = null
            folderPicker -> { folderPicker = false; pendingFolderRow = null }
            openedPage != null -> openedPage = null
            opened != null -> { opened = null; openedPage = null; error = null }
        }
    }

    fun triggerRow(row: ToolRow, item: ToolListItem? = null, path: String? = null, staged: File? = null) {
        if (row.confirm != null) { confirmAction = row to item; return }
        val p = plugin; val f = folder
        if (busy != null || p == null || f == null) return
        var result: ToolActionResult? = null
        var variation: ToolVariationRequired? = null
        runTask(row.label + "...", {
            try {
                result = execAction(p, f, row.id, ToolActionParams(itemId = item?.id, path = path), onProgress)
            } catch (e: ToolVariationRequired) {
                variation = e
            }
        }, done = {
            val v = variation
            if (v != null) {
                pendingVariation = PendingVariation(row.id, ToolActionParams(itemId = item?.id, path = path), v.names)
            } else {
                val r = result
                message = r?.message
                if (r?.logs?.isNotEmpty() == true) logs = r.logs
                if (r?.exportBytes != null) pendingExport = r
                if (r?.refresh != false) refresh++
                staged?.delete()
            }
        })
    }

    val toolPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || busy != null) return@rememberLauncherForActivityResult
        busy = "Importing mod tool..."
        error = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { ModTools.importArchive(context, copyToolUri(context, uri), toolDisplayName(context, uri)) } }
            result.onFailure { error = it.message ?: it.toString() }
            busy = null
            if (result.isSuccess) refresh++
        }
    }

    val modPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val t = opened; val p = plugin; val f = folder
        if (uri == null || busy != null || t == null || p == null || f == null) return@rememberLauncherForActivityResult
        busy = "Installing mod..."
        error = null
        cancelRequested = false
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val file = copyToolUri(context, uri)
                    try {
                        val r = execAction(p, f, pickActionId, ToolActionParams(path = file.absolutePath), onProgress)
                        file.delete()
                        InstallOutcome(r, null)
                    } catch (e: ToolVariationRequired) {
                        InstallOutcome(null, PendingVariation(pickActionId, ToolActionParams(path = file.absolutePath), e.names))
                    } catch (e: Throwable) {
                        file.delete()
                        throw e
                    }
                }
            }
            result.onSuccess { out ->
                val v = out?.variation
                if (v != null) {
                    pendingVariation = v
                } else {
                    val r = out?.result
                    message = r?.message
                    if (r?.logs?.isNotEmpty() == true) logs = r.logs
                    if (r?.exportBytes != null) pendingExport = r
                    if (r?.refresh != false) refresh++
                }
            }
                .onFailure { error = it.message ?: it.toString() }
            busy = null; progress = null
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val row = pendingFileRow
        pendingFileRow = null
        if (uri == null || row == null || busy != null) return@rememberLauncherForActivityResult
        busy = "Reading file..."
        error = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { copyToolUri(context, uri) } }
            busy = null
            result.onSuccess { file -> triggerRow(row, null, path = file.absolutePath, staged = file) }
                .onFailure { error = it.message ?: it.toString() }
        }
    }
    val createDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val exp = pendingExport
        pendingExport = null
        if (uri != null && exp?.exportBytes != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(exp.exportBytes) } }.isSuccess
                }
                message = if (ok) "Saved ${exp.exportFileName}" else "Could not save export"
            }
        }
    }
    LaunchedEffect(pendingExport) {
        val exp = pendingExport
        if (exp?.exportBytes != null) {
            pendingExport = null
            createDoc.launch(exp.exportFileName?.takeUnless { it.isBlank() } ?: "plugin-export.bin")
        }
    }
    pendingVariation?.let { pv ->
        GlassDialog("Choose a variation", {
            pendingVariation = null
            deleteStaged(pv.base.path)
        }) {
            SettingsGroup("Variations", Modifier.widthIn(max = 520.dp)) {
                for (name in pv.names) SettingRow(name, icon = Icons.Package, onClick = {
                    pendingVariation = null
                    val p = plugin; val f = folder
                    if (p != null && f != null) runTask("Installing $name...", {
                        try {
                            execAction(p, f, pv.actionId, pv.base.copy(variation = name), onProgress)
                        } finally {
                            deleteStaged(pv.base.path)
                        }
                    }, done = { refresh++ })
                })
            }
        }
    }

    if (folderPicker && opened != null) {
        FolderDialog(folder, { folderPicker = false; pendingFolderRow = null }) { picked ->
            val action = pendingFolderRow
            if (action != null) {
                pendingFolderRow = null
                folderPicker = false
                triggerRow(action, null, path = picked)
            } else {
                val t = opened
                customFolder = picked
                if (t != null) prefs.edit().putString("folder_${t.id}", picked).apply()
                folderPicker = false
            }
        }
    }

    editItemTarget?.let { (list, item) ->
        TextDialog(item.title, item.value ?: "", item.detail ?: "Value", "Save", { editItemTarget = null }) { text ->
            editItemTarget = null
            val p = plugin; val f = folder
            if (p is ModToolListEditPlugin && f != null) runTask("Saving ${item.title}...", {
                p.editItem(context, f, list.id, item.id, text)
            }, done = { refresh++ })
        }
    }
    editRow?.let { row ->
        val key = "set_${opened?.id}_${row.key ?: row.id}"
        TextDialog(row.label, prefs.getString(key, row.value ?: "") ?: "", row.detail ?: "Value", "Save", { editRow = null }) { text ->
            editRow = null
            prefs.edit().putString(key, text).apply()
            val p = plugin; val f = folder
            if (p != null && f != null) runTask("Saving ${row.label}...", {
                execAction(p, f, row.id, ToolActionParams(text = text, number = text.toIntOrNull(), key = row.key ?: row.id), onProgress)
            }, done = { refresh++ })
        }
    }
    dropRow?.let { row ->
        val key = "set_${opened?.id}_${row.key ?: row.id}"
        GlassDialog(row.label, { dropRow = null }) {
            SettingsGroup(row.label, Modifier.widthIn(max = 520.dp)) {
                for (option in row.options) SettingRow(option, icon = Icons.Package,
                    value = if (option == prefs.getString(key, row.value ?: "")) "Selected" else null,
                    onClick = {
                        dropRow = null
                        prefs.edit().putString(key, option).apply()
                        val p = plugin; val f = folder
                        if (p != null && f != null) runTask("Saving ${row.label}...", {
                            execAction(p, f, row.id, ToolActionParams(text = option, key = row.key ?: row.id), onProgress)
                        }, done = { refresh++ })
                    })
            }
        }
    }
    confirmRollback?.let { tool ->
        GlassDialog("Rollback plugin", { confirmRollback = null }, actions = {
            ButtonRow {
                GlassButton("Cancel", onClick = { confirmRollback = null })
                AccentButton("Rollback", onClick = {
                    confirmRollback = null
                    busy = "Rolling back plugin..."
                    error = null
                    message = null
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { runCatching { ModTools.rollback(context, tool.id) }.getOrElse { false } }
                        busy = null
                        message = if (ok) "Rolled back ${tool.title}" else "No backup found for ${tool.title}"
                        if (ok) refresh++
                    }
                })
            }
        }) {
            Text("Restore the previous version of ${tool.title}? The current plugin version will be replaced.", Modifier.padding(6.dp), color = Ink)
        }
    }
    confirmAction?.let { (row, item) ->
        GlassDialog("Confirm", { confirmAction = null }, actions = {
            ButtonRow {
                GlassButton("Cancel", onClick = { confirmAction = null })
                AccentButton("Continue", onClick = {
                    confirmAction = null
                    triggerRow(row.copy(confirm = null), item)
                })
            }
        }) {
            Text(row.confirm ?: row.label, Modifier.padding(6.dp), color = Ink)
        }
    }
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
    val holder = rememberSaveableStateHolder()

    AnimatedContent(
        targetState = ModPage(opened, openedPage.takeIf { opened != null }),
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            fun depth(p: ModPage) = (if (p.tool != null) 1 else 0) + (if (p.pageId != null) 1 else 0)
            if (depth(targetState) > depth(initialState)) forward() else backward()
        },
        label = "modmanager",
    ) { view ->
        holder.SaveableStateProvider("${view.tool?.id ?: "-"}:${view.pageId ?: ""}") {
            val list = rememberLazyListState()
            val tool = view.tool
            val pageId = view.pageId
            val active = tool != null && opened?.id == tool.id
            val cached = tool?.id?.let { savedLoads[it] }
            val ready = active && loadedFor == tool.id
            val pagePlugin = if (ready) plugin else cached?.plugin
            val pageDescriptor = if (ready) descriptor else cached?.descriptor
            val pageMods = if (ready) mods else cached?.mods.orEmpty()
            val pageLists = if (ready) listItems else cached?.lists.orEmpty()
            val pageImages = if (ready) imageMap else cached?.images.orEmpty()
            val pageGame = if (active) game else gameOf(tool)
            val pageFolder = folderOf(tool)
            val missing = tool != null && pagePlugin == null
            val pageLoading = missing && (toolLoading || error == null)

            PinnedPage(page, scrolled = { list.canScrollBackward }, header = {
                ScreenTitle(
                    tool?.title ?: "Mod manager",
                    subtitle = if (tool != null) pageDescriptor?.game?.title?.ifBlank { null } else null,
                    modifier = wide,
                    onBack = {
                        when {
                            openedPage != null -> openedPage = null
                            opened != null -> { opened = null; openedPage = null; error = null }
                            else -> model.back()
                        }
                    },
                )
            }) { inner ->
                LazyColumn(
                    Modifier.fillMaxSize(), state = list, contentPadding = inner,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    if (tool == null) {
                        item(key = "tools") {
                            SettingsGroup("Mod tools", wide.animateItem()) {
                                SettingRow(
                                    "Import mod tool", icon = Icons.Download,
                                    detail = "Choose a .zip or .7z tool package",
                                    onClick = if (busy == null) ({ toolPicker.launch(arrayOf("application/zip", "application/x-7z-compressed", "*/*")) }) else null,
                                )
                                if (toolsLoading && tools.isEmpty()) {
                                    LoadingRow("Looking for mod tools…", icon = Icons.Package)
                                    repeat(2) { SkeletonRow() }
                                } else if (tools.isEmpty()) {
                                    SettingRow("No mod tools imported", detail = "Import a tool package to begin", icon = Icons.Package)
                                } else for (imported in tools) SettingRow(
                                    imported.title, icon = Icons.Package, value = "v${imported.version}",
                                    detail = imported.gameTitle.ifBlank { "Tap to open" },
                                    onClick = { opened = imported; openedPage = null; error = null; message = null },
                                    trailing = { RoundButton(Icons.Trash, "Remove ${imported.title}", size = 32.dp) {
                                        if (busy == null) runTask("Removing ${imported.title}...", { ModTools.remove(imported) }, done = { refresh++ })
                                    } },
                                )
                            }
                        }
                    } else {
                        if (active && (busy != null || error != null || message != null)) {
                            item(key = "status") {
                                SettingsGroup("Status", wide.animateItem()) {
                                    val b = busy
                                    if (b != null) SettingRow(
                                        b, icon = Icons.Download,
                                        detail = progressLabel ?: (progress?.let { "${(it.coerceIn(0f, 1f) * 100).toInt()}%" } ?: "Working..."),
                                        trailing = {
                                            Row {
                                                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = Amber)
                                                Spacer(Modifier.size(6.dp))
                                                RoundButton(Icons.Close, "Cancel", size = 26.dp) { cancelRequested = true }
                                            }
                                        },
                                    )
                                    message?.let { SettingRow(it, icon = Icons.Check) }
                                    error?.let { SettingRow("Something went wrong", detail = it, icon = Icons.Close) }
                                }
                            }
                        }
                        item(key = "game") {
                            SettingsGroup("Game", wide.animateItem()) {
                                if (pageGame == null) SettingRow("Game not found", detail = "Add the game to your library or choose its folder", icon = Icons.Package)
                                else SettingRow(pageGame.name, icon = Icons.Package, value = "Selected", detail = pageGame.program?.parentFile?.absolutePath)
                                SettingRow(
                                    "Game location", icon = Icons.Folder,
                                    value = pageFolder?.substringAfterLast('/') ?: "Not found",
                                    detail = pageFolder ?: "Choose the folder holding the game executable",
                                    onClick = if (active) ({ folderPicker = true }) else null,
                                )
                                val pageCustom = if (active) customFolder else tool?.id?.let { prefs.getString("folder_$it", null) }
                                if (pageCustom != null) SettingRow("Use the game's own folder", icon = Icons.Undo, onClick = if (active) ({
                                    customFolder = null
                                    prefs.edit().remove("folder_${tool.id}").apply()
                                }) else null)
                                val backupCount = tool?.let { ModTools.backups(context, it.id).size } ?: 0
                                if (backupCount > 0) SettingRow(
                                    "Rollback previous plugin version", icon = Icons.Undo,
                                    detail = "$backupCount backup(s) available",
                                    onClick = if (active && busy == null) ({ confirmRollback = opened }) else null,
                                )
                            }
                        }
                        if (pageLoading) {
                            item(key = "tool-loading") {
                                SettingsGroup("Tool", wide.animateItem()) {
                                    LoadingRow("Loading ${tool.title}…", icon = Icons.Package)
                                    repeat(3) { SkeletonRow() }
                                }
                            }
                        }
                        val desc = pageDescriptor
                        val activePage = desc?.pages?.firstOrNull { it.id == pageId }
                        val activeSections = activePage?.sections ?: desc?.sections ?: emptyList()
                        val activeLists = activePage?.lists ?: desc?.lists ?: emptyList()
                        if (desc != null && pageId == null && desc.pages.isNotEmpty()) {
                            item(key = "pages") {
                                SettingsGroup("Pages", wide.animateItem()) {
                                    for (page in desc.pages) SettingRow(
                                        page.title, icon = Icons.Folder, detail = "Open page",
                                        onClick = if (active) ({ openedPage = page.id }) else null,
                                    )
                                }
                            }
                        }
                        if (desc != null) {
                            for ((index, section) in activeSections.withIndex()) {
                                item(key = "section:$index:${section.title}") {
                                    SettingsGroup(section.title, wide.animateItem()) {
                                        if (pageFolder == null || pagePlugin == null) {
                                            SettingRow("Waiting for game folder and tool...", detail = error ?: "Set the game location first")
                                        } else for (row in section.rows) {
                                            val enabled = active && busy == null && pageFolder != null && pagePlugin != null
                                            val settingKey = "set_${tool.id}_${row.key ?: row.id}"
                                            when (row.type) {
                                                ToolRowType.IMAGE -> {
                                                    val bmp = pageImages[row.id]?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                                                    if (bmp != null) Image(bitmap = bmp.asImageBitmap(), contentDescription = row.label, modifier = Modifier.widthIn(max = 520.dp).padding(8.dp))
                                                    else SettingRow(row.label, icon = Icons.Frame, detail = row.detail ?: "Image preview unavailable")
                                                }
                                                ToolRowType.INFO -> SettingRow(row.label, icon = Icons.Package, detail = row.detail, value = row.value)
                                                ToolRowType.TOGGLE -> SettingRow(row.label, icon = Icons.Check, detail = row.detail,
                                                    trailing = { Toggle(prefs.getBoolean(settingKey, row.value == "true")) { checked ->
                                                        prefs.edit().putBoolean(settingKey, checked).apply()
                                                        val p = pagePlugin; val f = pageFolder
                                                        if (enabled && p != null && f != null) runTask("Saving ${row.label}...", {
                                                            execAction(p, f, row.id, ToolActionParams(flag = checked, key = row.key ?: row.id), onProgress)
                                                        }, done = { refresh++ })
                                                    } })
                                                ToolRowType.TEXT_INPUT -> SettingRow(row.label, icon = Icons.Pencil,
                                                    value = (prefs.getString(settingKey, row.value ?: "") ?: "").ifBlank { "None" }, detail = row.detail,
                                                    onClick = if (enabled) ({ editRow = row }) else null)
                                                ToolRowType.NUMBER_INPUT -> SettingRow(row.label, icon = Icons.Gauge,
                                                    value = (prefs.getString(settingKey, row.value ?: "") ?: "").ifBlank { "Default" }, detail = row.detail,
                                                    onClick = if (enabled) ({ editRow = row }) else null)
                                                ToolRowType.DROPDOWN -> SettingRow(row.label, icon = Icons.More,
                                                    value = (prefs.getString(settingKey, row.value ?: "") ?: "").ifBlank { "Default" }, detail = row.detail,
                                                    onClick = if (enabled) ({ dropRow = row }) else null)
                                                ToolRowType.PICK_FOLDER -> SettingRow(row.label, icon = Icons.Folder, detail = row.detail, onClick = if (enabled) ({ pendingFolderRow = row; folderPicker = true }) else null)
                                                ToolRowType.PICK_FILE -> SettingRow(row.label, icon = Icons.Folder, detail = row.detail,
                                                    onClick = if (enabled) ({ pendingFileRow = row; filePicker.launch(if (row.options.isEmpty()) arrayOf("*/*") else row.options.toTypedArray()) }) else null)
                                                ToolRowType.PICK_ARCHIVE -> SettingRow(row.label, icon = Icons.Download, detail = row.detail,
                                                    onClick = if (enabled) ({ pickActionId = row.id; modPicker.launch(arrayOf("application/zip", "application/x-7z-compressed", "*/*")) }) else null)
                                                ToolRowType.BUTTON -> SettingRow(row.label, icon = Icons.Sync, detail = row.detail,
                                                    onClick = if (enabled) ({ triggerRow(row) }) else null)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        for (listModel in activeLists) {
                            item(key = "list:${listModel.id}") {
                                SettingsGroup(listModel.title, wide.animateItem()) {
                                    val listItemsFor = pageLists[listModel.id].orEmpty()
                                    if (listItemsFor.isEmpty()) SettingRow(listModel.emptyText, icon = Icons.Package)
                                    else for (item in listItemsFor) {
                                        SettingRow(
                                            item.title, icon = Icons.Package, detail = item.detail,
                                            value = item.value ?: if (item.checked == true) "On" else if (item.checked == false) "Off" else null,
                                            onClick = if (item.editable && active && busy == null) ({ editItemTarget = listModel to item }) else null,
                                            trailing = {
                                                Row {
                                                    if (item.reorder) {
                                                        RoundButton(Icons.Up, "Move up", size = 30.dp) {
                                                            val p = pagePlugin; val f = pageFolder
                                                            if (active && busy == null && p is ModToolOrderPlugin && f != null) runTask("Reordering...", { p.moveItem(context, f, listModel.id, item.id, -1) }, done = { refresh++ })
                                                        }
                                                        RoundButton(Icons.Down, "Move down", size = 30.dp) {
                                                            val p = pagePlugin; val f = pageFolder
                                                            if (active && busy == null && p is ModToolOrderPlugin && f != null) runTask("Reordering...", { p.moveItem(context, f, listModel.id, item.id, 1) }, done = { refresh++ })
                                                        }
                                                    }
                                                    for (action in item.actions) RoundButton(Icons.More, action.label, size = 32.dp) {
                                                        if (active && busy == null) triggerRow(action, item)
                                                    }
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        if (active && logs.isNotEmpty()) {
                            item(key = "logs") {
                                SettingsGroup("Plugin logs", wide.animateItem()) {
                                    SettingRow("Export plugin log", icon = Icons.Download,
                                        detail = "${logs.size} line(s)",
                                        onClick = {
                                            pendingExport = ToolActionResult(
                                                exportFileName = "plugin-log.txt",
                                                exportBytes = logs.joinToString("\n").toByteArray(),
                                            )
                                        })
                                }
                            }
                        }
                        item(key = "mods") {
                            SettingsGroup("Installed mods", wide.animateItem()) {
                                when {
                                    pageLoading -> {
                                        LoadingRow("Loading mods…", icon = Icons.Package)
                                        repeat(2) { SkeletonRow() }
                                    }
                                    missing -> SettingRow("Tool could not be loaded", detail = error ?: "Try opening it again", icon = Icons.Close)
                                    pageMods.isEmpty() -> SettingRow("No mods installed", detail = "Install a mod archive to begin", icon = Icons.Package)
                                    else -> for (mod in pageMods) SettingRow(
                                        mod.name, icon = Icons.Package, detail = "Version ${mod.version}",
                                        trailing = {
                                            Toggle(mod.enabled) { checked ->
                                                val p = pagePlugin; val f = pageFolder
                                                if (active && busy == null && p != null && f != null) runTask(if (checked) "Enabling mod..." else "Disabling mod...", {
                                                    p.setEnabled(context, f, mod.archiveId, checked, onProgress)
                                                }, done = { refresh++ })
                                            }
                                            RoundButton(Icons.Trash, "Remove ${mod.name}", size = 32.dp) {
                                                val p = pagePlugin; val f = pageFolder
                                                if (active && busy == null && p != null && f != null) runTask("Removing mod...", {
                                                    p.uninstall(context, f, mod.archiveId, onProgress)
                                                }, done = { refresh++ })
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class ModPage(val tool: ImportedTool?, val pageId: String?)

private data class ModLoad(
    val plugin: ModToolPlugin,
    val descriptor: ToolDescriptor,
    val mods: List<ToolModInfo>,
    val lists: Map<String, List<ToolListItem>>,
    val images: Map<String, ByteArray>,
)

/** A mod archive staged for install, waiting for the user to pick one of the plugin's variations. */
private data class PendingVariation(
    val actionId: String,
    val base: ToolActionParams,
    val names: List<String>,
)

/** What a mod install from the picker produced: a result, or a request to choose a variation. */
private class InstallOutcome(val result: ToolActionResult?, val variation: PendingVariation?)
