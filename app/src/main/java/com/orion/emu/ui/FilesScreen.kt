package com.orion.emu.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.orion.emu.contents.AdrenotoolsManager
import com.orion.emu.container.Container
import com.orion.emu.container.ContainerManager
import com.orion.emu.core.Packs
import com.orion.emu.i18n.Text
import com.orion.emu.library.DosPaths
import com.orion.emu.library.Packages
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

/**
 * A file manager for the whole phone and every container's drives. Folders open; files run in a
 * container, preview, extract, move by copy and cut, or install themselves: a .zip that holds a
 * phone GPU driver, a .wcp package (Wine, DXVK, Box64…), and a .tzst that matches a known pack
 * such as a Vulkan wrapper.
 */

/** One place the manager can start in: a label and the folder it opens. */
private class Location(val label: String, val detail: String, val dir: File)

/** One row of a folder, with the disk checks already done off the main thread. */
private class FileEntry(val file: File, val isDirectory: Boolean, val size: Long, val kind: FileKind)

private class FilesPlaces(val preferred: Container?, val containers: List<Container>, val locations: List<Location>)

private fun loadPlaces(host: Host, preferredContainer: Int): FilesPlaces {
    val containers = runCatching { ContainerManager(host.activity).containers }.getOrDefault(emptyList())
    val locations = buildList {
        val storage = android.os.Environment.getExternalStorageDirectory()
        if (storage != null) add(Location("Phone storage", "The phone's shared folders", storage))
        for (container in containers) {
            add(Location("${container.name} · C:", "The container's own drive", File(container.rootDir, ".wine/drive_c")))
            DosPaths.parse(container.drives).forEach { drive ->
                if (drive.target.isNotEmpty()) add(Location("${container.name} · ${drive.letter}:", "A mapped Android folder", File(drive.target)))
            }
        }
    }
    return FilesPlaces(containers.firstOrNull { it.id == preferredContainer }, containers, locations)
}

/** Everything a clipboard holds: files to move or copy, and whether a paste moves them. */
private class Clip(val files: List<File>, val cut: Boolean)

private fun underAny(file: File, roots: List<File>): Boolean {
    val path = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
    return roots.any { root ->
        val rootPath = runCatching { root.canonicalPath }.getOrDefault(root.absolutePath)
        path == rootPath || path.startsWith(rootPath + File.separator)
    }
}

/** What a file can be here, beyond a plain file; the first word goes on its row. */
private enum class FileKind { RUN, DRIVER, PACKAGE, PACK, ARCHIVE, PLAIN, WRAPPER_ZIP, PACK_ZIP }

private fun kindOf(file: File): FileKind = when {
    file.extension.equals("zip", true) -> FileKind.DRIVER
    file.extension.equals("wcp", true) -> FileKind.PACKAGE
    file.extension.equals("tar.xz", true) || file.extension.equals("txz", true) -> FileKind.PACKAGE
    file.extension.equals("tzst", true) -> FileKind.PACK
    file.extension.equals("7z", true) -> FileKind.ARCHIVE
    listOf("exe", "msi", "bat", "lnk", "reg").any { file.extension.equals(it, true) } -> FileKind.RUN
    else -> FileKind.PLAIN
}

/** The pack id a .tzst lands under: a known name goes to its own folder, anything else becomes a wrapper pack. */
private fun packIdOf(name: String): String {
    val base = name.lowercase()
    val folder = when {
        base.startsWith("dxvk-") || base.startsWith("d7vk-") || base.startsWith("ddrawrapper-") || base.startsWith("vkd3d-") -> "dxwrapper"
        base.startsWith("wowbox64-") -> "wowbox64"
        base.startsWith("box64-") -> "box64"
        base.startsWith("fexcore") -> "fexcore"
        base.startsWith("wincomponents-") -> "wincomponents"
        else -> "graphics_driver"
    }
    return "$folder/$base"
}

/** Lays a .tzst into the packs folder, so the launchers unpack it. */
private suspend fun installPack(host: Host, file: File): Boolean = withContext(Dispatchers.IO) {
    val target = Packs.file(host.activity, packIdOf(file.name))
    target.parentFile?.mkdirs()
    file.copyTo(target, overwrite = true)
    true
}

/** What looking inside a .zip found: its entries, and the installer it really is. */
private class ZipScan(
    val kind: FileKind,
    val entries: Int,
    val total: Long,
    val libraryName: String? = null,
    val librarySize: Long = 0,
    val innerPack: String? = null,
    val innerEntry: String? = null,
    val metaName: String? = null,
    val metaVersion: String? = null,
    val driverLibs: Int = 0,
    val alreadyInstalled: Boolean = false,
)

/** Names the pack a wrapper .zip lands under, from the name it was downloaded with. */
private fun wrapperZipPackId(zipName: String): String {
    val stem = zipName.substringBeforeLast('.').lowercase().replace(Regex("[^a-z0-9._-]"), "-")
    val id = when {
        stem.startsWith("wrapper-") -> stem
        stem.startsWith("libvulkan_wrapper") -> "wrapper-" + stem.removePrefix("libvulkan_wrapper").trim('_', '-').ifEmpty { "custom" }
        stem == "wrapper" -> "wrapper-custom"
        else -> "wrapper-$stem"
    }
    return "graphics_driver/$id.zip"
}

/** Looks inside a .zip: a wrapper library, a pack in a zip, or a phone GPU driver, with what each holds. */
private suspend fun scanZip(host: Host, file: File): ZipScan = withContext(Dispatchers.IO) {
    var library: java.util.zip.ZipEntry? = null
    var inner: java.util.zip.ZipEntry? = null
    var meta: java.util.zip.ZipEntry? = null
    var driverLibs = 0
    var total = 0L
    ZipFile(file).use { zip ->
        val all = zip.entries().toList()
        for (entry in all) {
            total += entry.size.coerceAtLeast(0)
            val base = entry.name.substringAfterLast('/').lowercase()
            if (base == "libvulkan_wrapper.so") library = entry
            if (base.endsWith(".tzst") && (inner == null || base.startsWith("wrapper-"))) inner = entry
            if (base == "meta.json" && meta == null) meta = entry
            if (base.endsWith(".so") && base != "libvulkan_wrapper.so" && (base.contains("vulkan") || base.contains("adreno"))) driverLibs++
        }
        var metaName: String? = null
        var metaVersion: String? = null
        if (meta != null) {
            val json = runCatching {
                val buf = ByteArray(65536)
                val read = zip.getInputStream(meta).use { it.read(buf) }
                JSONObject(String(buf, 0, maxOf(read, 0), Charsets.UTF_8))
            }.getOrNull()
            metaName = json?.optString("name")?.takeIf { it.isNotEmpty() }
            metaVersion = json?.optString("driverVersion")?.takeIf { it.isNotEmpty() }
        }
        val already = metaName != null && runCatching {
            val manager = AdrenotoolsManager(host.activity)
            manager.enumarateInstalledDrivers().any { manager.getDriverName(it) == metaName }
        }.getOrDefault(false)
        ZipScan(
            kind = when {
                library != null -> FileKind.WRAPPER_ZIP
                inner != null -> FileKind.PACK_ZIP
                else -> FileKind.DRIVER
            },
            entries = all.size,
            total = total,
            libraryName = library?.name?.substringAfterLast('/'),
            librarySize = library?.size?.coerceAtLeast(0) ?: 0,
            innerPack = inner?.name?.substringAfterLast('/'),
            innerEntry = inner?.name,
            metaName = metaName,
            metaVersion = metaVersion,
            driverLibs = driverLibs,
            alreadyInstalled = already,
        )
    }
}

/** Lays a wrapper .zip in the packs folder, under the name its wrapper will be picked by. */
private suspend fun installWrapperZip(host: Host, file: File): String = withContext(Dispatchers.IO) {
    val target = Packs.file(host.activity, wrapperZipPackId(file.name))
    target.parentFile?.mkdirs()
    file.copyTo(target, overwrite = true)
    ""
}

/** Takes the .tzst out of a .zip and lays it in the packs folder, under its own name. */
private suspend fun installPackInZip(host: Host, file: File, entryName: String): String = withContext(Dispatchers.IO) {
    ZipFile(file).use { zip ->
        val entry = zip.getEntry(entryName) ?: return@withContext "That pack is not in the zip"
        val target = Packs.file(host.activity, packIdOf(entry.name.substringAfterLast('/')))
        target.parentFile?.mkdirs()
        zip.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
    }
    ""
}

/** Copies [from] into [to] (folder or not yet existing), whole and safe. */
private fun copyTo(from: File, to: File) {
    val target = if (to.isDirectory) File(to, from.name) else to
    if (from.isDirectory) from.copyRecursively(target, overwrite = true)
    else {
        target.parentFile?.mkdirs()
        from.copyTo(target, overwrite = true)
    }
}

/** Installs a phone GPU driver from a .zip; "" when the zip holds none. */
private suspend fun installGpuDriver(host: Host, zip: File): String = withContext(Dispatchers.IO) {
    AdrenotoolsManager(host.activity).installDriver(Uri.fromFile(zip)).orEmpty()
}

/** Installs a .wcp package (Wine, DXVK, Box64, FEXCore…). Throws with a readable reason. */
private suspend fun installPackage(host: Host, file: File) = withContext(Dispatchers.IO) {
    val packages = Packages(host.activity)
    val unpacked = packages.unpack(Uri.fromFile(file))
    packages.install(unpacked)
    packages.discard()
}

/** Unpacks a .zip or .7z beside itself, into a folder named after it. */
private suspend fun extract(file: File): String = withContext(Dispatchers.IO) {
    val into = File(file.parentFile, file.name.substringBeforeLast('.'))
    into.mkdirs()
    if (file.extension.equals("zip", true)) {
        ZipFile(file).use { zip ->
            val root = into.canonicalPath + File.separator
            for (entry in zip.entries().asSequence()) {
                if (entry.isDirectory) continue
                val target = File(into, entry.name)
                if (!target.canonicalPath.startsWith(root)) return@withContext "The archive would write outside its folder"
                target.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
            }
        }
    } else {
        // 7z through the same reader the mod tool importer uses
        org.apache.commons.compress.archivers.sevenz.SevenZFile(file).use { sz ->
            val root = into.canonicalPath + File.separator
            while (true) {
                val entry = sz.nextEntry ?: break
                if (entry.isDirectory) continue
                val target = File(into, entry.name)
                if (!target.canonicalPath.startsWith(root)) return@withContext "The archive would write outside its folder"
                target.parentFile?.mkdirs()
                target.outputStream().use { out ->
                    val buf = ByteArray(65536)
                    var remaining = entry.size
                    while (remaining > 0) {
                        val n = sz.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                        if (n < 0) throw java.io.IOException("Unexpected end of the archive")
                        out.write(buf, 0, n)
                        remaining -= n
                    }
                }
            }
        }
    }
    return@withContext ""
}

@Composable
fun FilesScreen(model: LibraryViewModel, host: Host, preferredContainer: Int) {
    val scope = rememberCoroutineScope()
    val storage = remember { android.os.Environment.getExternalStorageDirectory()?.let { Location("Phone storage", "The phone's shared folders", it) } }
    var places by remember(preferredContainer) { mutableStateOf(FilesPlaces(null, emptyList(), listOfNotNull(storage))) }
    var loaded by remember(preferredContainer) { mutableStateOf(false) }
    var current by remember { mutableStateOf<File?>(null) }
    LaunchedEffect(preferredContainer) {
        val found = withContext(Dispatchers.IO) { loadPlaces(host, preferredContainer) }
        places = found
        loaded = true
        if (current == null && found.preferred != null) current = File(found.preferred.rootDir, ".wine/drive_c")
    }
    val locations = places.locations
    var clip by remember { mutableStateOf<Clip?>(null) }
    var confirmDelete by remember { mutableStateOf<List<File>>(emptyList()) }
    var renaming by remember { mutableStateOf<File?>(null) }
    var preview by remember { mutableStateOf<File?>(null) }
    var installAsk by remember { mutableStateOf<Pair<FileKind, File>?>(null) }
    var zipScan by remember { mutableStateOf<ZipScan?>(null) }
    var packageAsk by remember { mutableStateOf<Packages.Unpacked?>(null) }
    var packageFile by remember { mutableStateOf<File?>(null) }
    var runAsk by remember { mutableStateOf<File?>(null) }
    var sheetFor by remember { mutableStateOf<File?>(null) }
    var creatingFolder by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }

    fun refresh() { tick++ }

    val entries by produceState<List<FileEntry>?>(null, current, tick) {
        val dir = current
        value = if (dir == null) null else withContext(Dispatchers.IO) {
            runCatching {
                dir.listFiles().orEmpty().map { file ->
                    val isDir = file.isDirectory
                    FileEntry(file, isDir, if (isDir) 0L else file.length(), if (isDir) FileKind.PLAIN else kindOf(file))
                }.sortedWith(compareBy<FileEntry> { !it.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.file.name })
            }.getOrNull()
        }
    }

    fun go(file: File?) {
        current = file?.takeIf { it.isDirectory && underAny(it, locations.map { l -> l.dir }) }
    }

    fun closeInstall() {
        installAsk = null
        zipScan = null
    }

    /** Opens the installer for [file], looking inside a .zip or unpacking a package first so the dialog can say what it holds. */
    fun askInstall(file: File) {
        if (busy != null) return
        when (kindOf(file)) {
            FileKind.PACKAGE -> {
                busy = "Reading package…"
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { Packages(host.activity).unpack(Uri.fromFile(file)) }
                    }
                    busy = null
                    result.onSuccess { unpacked -> packageAsk = unpacked; packageFile = file }
                        .onFailure { message = it.message ?: "That package could not be read" }
                }
            }
            FileKind.DRIVER -> {
                busy = "Looking inside…"
                scope.launch {
                    val scan = withContext(Dispatchers.IO) { runCatching { scanZip(host, file) }.getOrNull() }
                    busy = null
                    if (scan != null) {
                        zipScan = scan
                        installAsk = scan.kind to file
                    } else message = "That zip could not be read"
                }
            }
            FileKind.PACK, FileKind.ARCHIVE -> installAsk = kindOf(file) to file
            else -> {}
        }
    }

    fun work(what: String, task: suspend () -> String) {
        if (busy != null) return
        busy = what
        scope.launch {
            val trouble = withContext(Dispatchers.IO) { runCatching { task() }.getOrElse { it.message ?: "It did not work" } }
            busy = null
            message = trouble.ifEmpty { null }
            refresh()
        }
    }

    // back leaves a dialog first, then the folder, and only then the screen
    BackHandler(enabled = sheetFor != null || installAsk != null || packageAsk != null || runAsk != null || confirmDelete.isNotEmpty() || renaming != null || preview != null || creatingFolder || current != null) {
        when {
            sheetFor != null -> sheetFor = null
            packageAsk != null -> {
                packageAsk = null
                scope.launch { withContext(Dispatchers.IO) { Packages(host.activity).discard() } }
            }
            installAsk != null -> closeInstall()
            runAsk != null -> runAsk = null
            confirmDelete.isNotEmpty() -> confirmDelete = emptyList()
            renaming != null -> renaming = null
            preview != null -> preview = null
            creatingFolder -> creatingFolder = false
            current != null -> current = current?.parentFile?.takeIf { underAny(it, locations.map { l -> l.dir }) }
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
    val title = current?.name ?: "Files"

    PinnedPage(page, scrolled = { list.canScrollBackward }, header = {
        ScreenTitle(title, subtitle = current?.path ?: "The phone and the containers' drives", modifier = wide,
            onBack = { current = current?.parentFile?.takeIf { underAny(it, locations.map { l -> l.dir }) } ?: run { if (current == null) model.back(); null } })
    }) { inner ->
        Box(Modifier.fillMaxSize()) {
        AnimatedContent(
            current, Modifier.fillMaxSize(),
            transitionSpec = {
                (fadeIn(tween(220, delayMillis = 50)) + slideInVertically(tween(300)) { it / 24 }) togetherWith fadeOut(tween(90))
            },
            label = "files",
        ) { folder ->
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = inner,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (folder == null) 18.dp else 10.dp)) {
            if (folder == null) {
                item(key = "places") {
                    SettingsGroup("Places", wide) {
                        for (place in locations) SettingRow(place.label, icon = if (place.label.contains("·")) Icons.Folder else Icons.Memory, detail = place.detail, value = place.dir.path, onClick = { go(place.dir) })
                        if (!loaded) SettingRow("Looking for containers…", icon = Icons.Sync, trailing = { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Amber) })
                    }
                }
            } else {
                item(key = "header") {
                    SettingsGroup(folder.path, wide) {
                        SettingRow("New folder", icon = Icons.Add, onClick = { creatingFolder = true })
                        val shown = entries
                        when {
                            shown == null -> SettingRow("Reading folder…", icon = Icons.Folder, trailing = { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Amber) })
                            shown.isEmpty() -> SettingRow("Empty folder", icon = Icons.Package)
                        }
                    }
                }
                val shown = entries
                if (shown != null) {
                    items(shown, key = { it.file.absolutePath }) { entry ->
                        val file = entry.file
                        SettingsGroup(null, wide) {
                            FileRow(entry,
                                onTap = {
                                    when (entry.kind) {
                                        FileKind.DRIVER, FileKind.PACKAGE, FileKind.PACK, FileKind.ARCHIVE, FileKind.WRAPPER_ZIP, FileKind.PACK_ZIP -> askInstall(file)
                                        FileKind.RUN -> if (file.extension.equals("reg", true)) preview = file else runAsk = file
                                        FileKind.PLAIN -> if (entry.isDirectory) go(file) else preview = file
                                    }
                                },
                                onMenu = { sheetFor = file })
                        }
                    }
                }
            }
        }
        }
        if (clip != null && current != null) AccentButton(
            "Paste", icon = Icons.Download,
            modifier = Modifier.align(Alignment.BottomEnd).padding(18.dp),
        ) {
            val task = clip; val dir = current
            if (task != null && dir != null) work("Pasting…", {
                var trouble = ""
                for (f in task.files) {
                    val target = File(dir, f.name)
                    if (runCatching { target.canonicalPath == f.canonicalPath }.getOrDefault(false)) continue
                    runCatching { copyTo(f, dir) }.onFailure { trouble = it.message ?: "" }
                }
                if (task.cut) for (f in task.files) runCatching { f.deleteRecursively() }
                if (task.cut) clip = null
                trouble
            })
        }
        }
    }

    sheetFor?.let { file ->
        val kind = if (file.isDirectory) FileKind.PLAIN else kindOf(file)
        GlassDialog(file.name, { sheetFor = null }) {
            SettingRow("Copy", icon = Icons.Download, onClick = { clip = Clip(listOf(file), false); sheetFor = null })
            SettingRow("Cut", icon = Icons.Sync, onClick = { clip = Clip(listOf(file), true); sheetFor = null })
            SettingRow("Preview", icon = Icons.Eye, onClick = { sheetFor = null; preview = file })
            if (kind == FileKind.RUN) SettingRow("Run in a container", icon = Icons.Play, onClick = { sheetFor = null; runAsk = file })
            if (kind == FileKind.DRIVER || kind == FileKind.PACKAGE || kind == FileKind.PACK || kind == FileKind.ARCHIVE)
                SettingRow("Install or extract", icon = Icons.Package, onClick = { sheetFor = null; askInstall(file) })
            SettingRow("Rename", icon = Icons.Pencil, onClick = { sheetFor = null; renaming = file })
            SettingRow("Delete", icon = Icons.Trash, onClick = { sheetFor = null; confirmDelete = listOf(file) })
        }
    }

    packageAsk?.let { unpacked ->
        val profile = unpacked.profile
        val source = packageFile
        fun closePackage() {
            packageAsk = null
            scope.launch { withContext(Dispatchers.IO) { Packages(host.activity).discard() } }
        }
        GlassDialog("Install ${source?.name ?: profile.verName}", { closePackage() }) {
            SettingRow("Kind", value = profile.type.toString(), icon = Icons.Package, detail = "An Orion package: Wine, Proton, DXVK, Box64, FEXCore and their kind")
            SettingRow(
                "Version", value = if (profile.verCode > 0) "${profile.verName} · code ${profile.verCode}" else profile.verName,
                icon = Icons.Lines,
            )
            if (!profile.desc.isNullOrBlank()) SettingRow("About", detail = profile.desc, icon = Icons.Pencil)
            SettingRow("Files", value = "${profile.fileList?.size ?: 0}", icon = Icons.Folder)
            if (unpacked.outside.isNotEmpty()) SettingRow(
                "Writes to", value = "${unpacked.outside.size} place(s)", icon = Icons.Folder,
                detail = unpacked.outside.take(3).joinToString(", "),
            )
            if (source != null) SettingRow(
                "Size", value = android.text.format.Formatter.formatShortFileSize(host.activity, source.length()),
                icon = Icons.Memory, detail = source.parent,
            )
            ButtonRow {
                GlassButton("Cancel", onClick = { closePackage() })
                AccentButton("Install", onClick = {
                    packageAsk = null
                    work("Installing ${profile.verName}…", {
                        val packages = Packages(host.activity)
                        packages.install(unpacked)
                        packages.discard()
                        ""
                    })
                })
            }
        }
    }

    installAsk?.let { (kind, file) ->
        val context = host.activity
        val scan = zipScan
        GlassDialog("Install ${file.name}", { closeInstall() }) {
            SettingRow("Kind", value = when (kind) {
                FileKind.DRIVER -> "Phone GPU driver"
                FileKind.WRAPPER_ZIP -> "Vulkan wrapper (.zip)"
                FileKind.PACK_ZIP -> "Orion pack in a zip"
                FileKind.PACKAGE -> "Orion package"
                FileKind.PACK -> "Orion pack"
                FileKind.ARCHIVE -> "Archive"
                else -> "File"
            }, icon = Icons.Package, detail = when (kind) {
                FileKind.DRIVER -> "A .zip holding a Turnip, PanVK or other Adreno driver"
                FileKind.WRAPPER_ZIP -> "A .zip holding libvulkan_wrapper.so, installed as a wrapper pack"
                FileKind.PACK_ZIP -> "A .zip holding a .tzst pack, taken out and installed"
                FileKind.PACKAGE -> "A .wcp: Wine, Proton, DXVK, Box64, FEXCore and their kind"
                FileKind.PACK -> "A .tzst the launchers unpack for the version it names"
                FileKind.ARCHIVE -> "Extracted into a folder next to it"
                else -> null
            })
            SettingRow("Size", value = android.text.format.Formatter.formatShortFileSize(context, file.length()), icon = Icons.Memory, detail = file.parent)
            when (kind) {
                FileKind.DRIVER -> {
                    if (scan == null) SettingRow("Looking inside…", icon = Icons.Search, trailing = { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Amber) })
                    else {
                        if (scan.metaName != null) SettingRow(
                            "Driver", value = scan.metaName, icon = Icons.Card,
                            detail = scan.metaVersion?.let { "Version $it" },
                        )
                        SettingRow(
                            "Libraries inside", value = if (scan.driverLibs > 0) "${scan.driverLibs}" else "None",
                            icon = if (scan.driverLibs > 0) Icons.Check else Icons.Close,
                            detail = if (scan.driverLibs > 0) null else "Installing it will do nothing",
                        )
                        if (scan.alreadyInstalled) SettingRow("Already on this phone", icon = Icons.Check)
                    }
                }
                FileKind.WRAPPER_ZIP -> {
                    SettingRow(
                        "Wrapper library", value = scan?.libraryName ?: "libvulkan_wrapper.so", icon = Icons.Package,
                        detail = android.text.format.Formatter.formatShortFileSize(context, scan?.librarySize ?: 0),
                    )
                    SettingRow("Goes to", value = wrapperZipPackId(file.name), icon = Icons.Folder, detail = "Chosen later under Driver › Wrapper")
                }
                FileKind.PACK_ZIP -> {
                    SettingRow("Pack inside", value = scan?.innerPack ?: "?", icon = Icons.Package)
                    if (scan?.innerPack != null) SettingRow("Goes to", value = packIdOf(scan.innerPack), icon = Icons.Folder, detail = "The launchers unpack it from there")
                }
                FileKind.PACK -> {
                    SettingRow("Pack", value = com.orion.emu.library.OptionalPacks.title(packIdOf(file.name)), icon = Icons.Package)
                    SettingRow("Goes to", value = packIdOf(file.name), icon = Icons.Folder, detail = "The launchers unpack it from there")
                    if (Packs.exists(context, packIdOf(file.name))) SettingRow("Already on this phone", icon = Icons.Check)
                }
                FileKind.ARCHIVE -> {
                    if (scan != null) SettingRow(
                        "Contents", value = "${scan.entries} files", icon = Icons.Folder,
                        detail = android.text.format.Formatter.formatShortFileSize(context, scan.total) + " unpacked",
                    )
                }
                else -> {}
            }
            val plainZip = kind == FileKind.DRIVER && scan != null && scan.driverLibs == 0 && scan.metaName == null
            ButtonRow {
                GlassButton("Cancel", onClick = { closeInstall() })
                AccentButton(if (kind == FileKind.ARCHIVE || plainZip) "Extract" else "Install", onClick = {
                    closeInstall()
                    work("Installing ${file.name}…", {
                        when (kind) {
                            FileKind.DRIVER -> if (plainZip) extract(file) else installGpuDriver(host, file).ifEmpty { "That zip holds no phone GPU driver" }
                            FileKind.WRAPPER_ZIP -> installWrapperZip(host, file)
                            FileKind.PACK_ZIP -> installPackInZip(host, file, scan?.innerEntry ?: "")
                            FileKind.PACKAGE -> { installPackage(host, file); "" }
                            FileKind.PACK -> { installPack(host, file); "" }
                            FileKind.ARCHIVE -> extract(file)
                            else -> ""
                        }
                    })
                })
            }
        }
    }

    runAsk?.let { file ->
        GlassDialog("Run in a container", { runAsk = null }) {
            Text("Which container should start \"${file.name}\"? Windows files only run inside one.", Modifier.padding(6.dp), color = Ink, style = MaterialTheme.typography.bodyMedium)
            for (c in places.containers) {
                SettingRow(c.name, icon = Icons.Folder, onClick = {
                    runAsk = null
                    runCatching { model.library.launchProgram(host.activity, c.id, file, file.name) }
                        .onFailure { message = it.message ?: "Could not start it" }
                })
            }
        }
    }

    message?.let { text ->
        GlassDialog("Files", { message = null }) {
            Text(text, Modifier.padding(6.dp), color = Ink, style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (busy != null) GlassDialog("Working", { }) {
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(color = Amber, strokeWidth = 2.dp)
            Text(busy.orEmpty(), color = Ink, style = MaterialTheme.typography.bodyMedium)
        }
    }

    confirmDelete.forEach { file ->
        GlassDialog("Delete ${file.name}", { confirmDelete = emptyList() }, actions = {
            ButtonRow {
                GlassButton("Cancel", onClick = { confirmDelete = emptyList() })
                AccentButton("Delete", onClick = {
                    confirmDelete = emptyList()
                    work("Deleting ${file.name}…", {
                        val ok = if (file.isDirectory) file.deleteRecursively() else file.delete()
                        if (ok) "" else "Could not delete ${file.name}"
                    })
                })
            }
        }) {
            Text(if (file.isDirectory) "Delete the folder \"${file.name}\" and everything in it?" else "Delete \"${file.name}\"?", Modifier.padding(6.dp), color = Ink, style = MaterialTheme.typography.bodyMedium)
        }
    }
    renaming?.let { file ->
        TextDialog("Rename", file.name, "New name", "Rename", { renaming = null }) { text ->
            renaming = null
            val target = File(file.parentFile, text.trim())
            if (text.isNotBlank() && underAny(target, locations.map { l -> l.dir })) work("Renaming…", {
                if (runCatching { file.renameTo(target) }.getOrDefault(false)) "" else "Could not rename it"
            }) else message = "That name will not work here"
        }
    }
    if (creatingFolder) {
        val dir = current
        TextDialog("New folder", "", "Name", "Create", { creatingFolder = false }) { text ->
            creatingFolder = false
            if (dir == null || text.isBlank()) return@TextDialog
            work("Making the folder…", {
                if (runCatching { File(dir, text.trim()).mkdirs() }.getOrDefault(false)) "" else "Could not create it"
            })
        }
    }
    preview?.let { file ->
        val body by produceState<String?>(null, file) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val buf = ByteArray(6000)
                    val read = file.inputStream().use { it.read(buf) }
                    String(buf, 0, maxOf(read, 0), Charsets.ISO_8859_1)
                }.getOrNull()
            }
        }
        GlassDialog(file.name, { preview = null }, actions = { ButtonRow { AccentButton("Close", onClick = { preview = null }) } }) {
            val text = body
            if (text == null) CircularProgressIndicator(Modifier.padding(14.dp), color = Amber, strokeWidth = 2.dp)
            else Text(text, Modifier.padding(6.dp), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** One file's row: tap opens it (or offers its special action first); a long press opens everything else. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(entry: FileEntry, onTap: () -> Unit, onMenu: () -> Unit) {
    val file = entry.file
    Box(Modifier.fillMaxWidth().combinedClickable(onClick = onTap, onLongClick = onMenu)) {
        SettingRow(
            file.name,
            icon = if (entry.isDirectory) Icons.Folder else Icons.Package,
            detail = when (entry.kind) {
                FileKind.DRIVER, FileKind.WRAPPER_ZIP, FileKind.PACK_ZIP -> "Tap to look inside and install"
                FileKind.PACKAGE -> "Tap to install as a package"
                FileKind.PACK -> "Tap to install as an Orion pack"
                FileKind.ARCHIVE -> "Tap to extract it here"
                FileKind.RUN -> if (file.extension.equals("reg", true)) "A registry file" else "Tap to run in a container"
                FileKind.PLAIN -> if (entry.isDirectory) "Folder" else "${entry.size / 1024} KB"
            },
        )
    }
}
