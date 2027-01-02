package com.orion.emu.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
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
private class FileEntry(
    val file: File,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val kind: FileKind,
)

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
private enum class FileKind { RUN, DRIVER, PACKAGE, PACK, ARCHIVE, PLAIN, WRAPPER_ZIP, PACK_ZIP, ZIP }

/** Cheap classification from the name only. A .zip has to be looked inside before it can be called a driver, wrapper or pack. */
private fun kindOf(file: File): FileKind = when {
    file.extension.equals("zip", true) -> FileKind.ZIP
    file.extension.equals("wcp", true) -> FileKind.PACKAGE
    file.name.endsWith(".tar.xz", true) || file.extension.equals("txz", true) -> FileKind.PACKAGE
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
    val metaLibrary: String? = null,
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
    var nativeLibs = 0
    var total = 0L
    ZipFile(file).use { zip ->
        val all = zip.entries().toList()
        for (entry in all) {
            total += entry.size.coerceAtLeast(0)
            val base = entry.name.substringAfterLast('/').lowercase()
            if (base == "libvulkan_wrapper.so") library = entry
            if (base.endsWith(".tzst") && (inner == null || base.startsWith("wrapper-"))) inner = entry
            if (base == "meta.json" && meta == null) meta = entry
            if (base.endsWith(".so") && base != "libvulkan_wrapper.so") {
                nativeLibs++
                if (base.contains("vulkan") || base.contains("adreno")) driverLibs++
            }
        }
        var metaName: String? = null
        var metaVersion: String? = null
        var metaLibrary: String? = null
        if (meta != null) {
            val json = runCatching {
                val buf = ByteArray(65536)
                val read = zip.getInputStream(meta).use { it.read(buf) }
                JSONObject(String(buf, 0, maxOf(read, 0), Charsets.UTF_8))
            }.getOrNull()
            metaName = json?.optString("name")?.takeIf { it.isNotEmpty() }
            metaVersion = json?.optString("driverVersion")?.takeIf { it.isNotEmpty() }
            metaLibrary = json?.optString("libraryName")?.takeIf { it.isNotEmpty() }
        }
        // A driver for libadrenotools has a meta.json naming it and a native library (usually named by
        // libraryName or driverVersion). Any other zip is a plain archive that can be extracted.
        val isDriverZip = metaName != null &&
            (driverLibs > 0 || nativeLibs > 0 || metaLibrary != null || metaVersion != null)
        val already = metaName != null && runCatching {
            val manager = AdrenotoolsManager(host.activity)
            manager.enumarateInstalledDrivers().any { manager.getDriverName(it) == metaName }
        }.getOrDefault(false)
        ZipScan(
            kind = when {
                library != null -> FileKind.WRAPPER_ZIP
                inner != null -> FileKind.PACK_ZIP
                isDriverZip -> FileKind.DRIVER
                else -> FileKind.ARCHIVE
            },
            entries = all.size,
            total = total,
            libraryName = library?.name?.substringAfterLast('/'),
            librarySize = library?.size?.coerceAtLeast(0) ?: 0,
            innerPack = inner?.name?.substringAfterLast('/'),
            innerEntry = inner?.name,
            metaName = metaName,
            metaVersion = metaVersion,
            metaLibrary = metaLibrary,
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

/** How the current folder is ordered; folders always stay above files. */
private enum class SortOrder(val label: String) {
    NAME_ASC("Name A–Z"),
    NAME_DESC("Name Z–A"),
    SIZE_ASC("Smallest first"),
    SIZE_DESC("Largest first"),
    NEWEST("Newest first"),
    OLDEST("Oldest first"),
    TYPE_ASC("Type A–Z"),
    TYPE_DESC("Type Z–A"),
}

private fun comparatorFor(order: SortOrder): Comparator<FileEntry> {
    val byName = Comparator<FileEntry> { a, b -> a.file.name.compareTo(b.file.name, ignoreCase = true) }
    val bySize = Comparator<FileEntry> { a, b -> a.size.compareTo(b.size) }
    val byTime = Comparator<FileEntry> { a, b -> a.lastModified.compareTo(b.lastModified) }
    val byType = Comparator<FileEntry> { a, b ->
        val at = a.file.extension.lowercase()
        val bt = b.file.extension.lowercase()
        if (at == bt) a.file.name.compareTo(b.file.name, ignoreCase = true) else at.compareTo(bt)
    }
    val chosen = when (order) {
        SortOrder.NAME_ASC -> byName
        SortOrder.NAME_DESC -> byName.reversed()
        SortOrder.SIZE_ASC -> bySize
        SortOrder.SIZE_DESC -> bySize.reversed()
        SortOrder.NEWEST -> byTime.reversed()
        SortOrder.OLDEST -> byTime
        SortOrder.TYPE_ASC -> byType
        SortOrder.TYPE_DESC -> byType.reversed()
    }
    return Comparator { a, b ->
        if (a.isDirectory != b.isDirectory) {
            if (a.isDirectory) -1 else 1
        } else chosen.compare(a, b)
    }
}

private val ImageExtensions = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif")
private val VideoExtensions = setOf("mp4", "mkv", "avi", "mov", "webm", "3gp")
private val AudioExtensions = setOf("mp3", "ogg", "wav", "flac", "m4a", "aac", "opus")
private val TextExtensions = setOf("txt", "md", "json", "xml", "ini", "cfg", "conf", "log", "csv", "yml", "yaml", "toml", "sh", "bat", "reg", "lua", "js", "kt", "java", "c", "h", "cpp")

private fun isImage(file: File) = file.extension.lowercase() in ImageExtensions
private fun isVideo(file: File) = file.extension.lowercase() in VideoExtensions
private fun isAudio(file: File) = file.extension.lowercase() in AudioExtensions
private fun isTextFile(file: File) = file.extension.lowercase() in TextExtensions

private fun humanSize(context: android.content.Context, bytes: Long): String =
    if (bytes <= 0L) "0 B" else android.text.format.Formatter.formatShortFileSize(context, bytes)

private fun categoryName(file: File): String {
    val ext = file.extension.lowercase()
    return when {
        isImage(file) -> "Image"
        isVideo(file) -> "Video"
        isAudio(file) -> "Audio"
        isTextFile(file) -> "Text"
        ext.isNotEmpty() -> "${ext.uppercase()} file"
        else -> "File"
    }
}

private fun rowIcon(entry: FileEntry) = when {
    entry.isDirectory -> Icons.Folder
    entry.kind == FileKind.DRIVER || entry.kind == FileKind.PACKAGE || entry.kind == FileKind.PACK ||
        entry.kind == FileKind.ARCHIVE || entry.kind == FileKind.WRAPPER_ZIP || entry.kind == FileKind.PACK_ZIP ||
        entry.kind == FileKind.ZIP -> Icons.Package
    isImage(entry.file) -> Icons.Picture
    isVideo(entry.file) -> Icons.Film
    isAudio(entry.file) -> Icons.Note
    else -> Icons.File
}

private class TextPreview(val text: String?, val binary: Boolean, val truncated: Boolean)

/** Reads the start of a text-like file for the preview, refusing binaries and huge files. */
private fun readPreview(file: File): TextPreview {
    val limit = 64 * 1024
    val buf = ByteArray(limit)
    val read = runCatching {
        file.inputStream().use { input ->
            var total = 0
            while (total < limit) {
                val n = input.read(buf, total, limit - total)
                if (n < 0) break
                total += n
            }
            total
        }
    }.getOrDefault(0)
    if (read <= 0) return TextPreview("", false, false)
    var odd = 0
    for (i in 0 until read) {
        val b = buf[i].toInt() and 0xFF
        if (b == 0) return TextPreview(null, true, false)
        if (b < 9 || (b in 14..31 && b != 27)) odd++
    }
    if (odd > read / 10) return TextPreview(null, true, false)
    val text = String(buf, 0, read, Charsets.UTF_8)
    return TextPreview(text, false, file.length() > limit)
}

private class FileInfo(
    val file: File,
    val directory: Boolean,
    val size: Long,
    val modified: Long,
    val canRead: Boolean,
    val canWrite: Boolean,
    val items: Int,
)

private fun inspectFile(file: File): FileInfo {
    var total = if (file.isDirectory) 0L else file.length()
    var count = 0
    if (file.isDirectory) {
        runCatching {
            file.walkTopDown().forEach { child ->
                if (child != file) {
                    count++
                    if (!child.isDirectory) total += child.length()
                }
            }
        }
    }
    return FileInfo(file, file.isDirectory, total, file.lastModified(), file.canRead(), file.canWrite(), count)
}

@Composable
fun FilesScreen(model: LibraryViewModel, host: Host, preferredContainer: Int) {
    val context = LocalContext.current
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
    var properties by remember { mutableStateOf<File?>(null) }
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
    var sortOrder by remember { mutableStateOf(SortOrder.NAME_ASC) }
    var sortDialog by remember { mutableStateOf(false) }
    var optionsOpen by remember { mutableStateOf(false) }
    var searchDialog by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Map<String, File>>(emptyMap()) }

    fun refresh() { tick++ }

    var cache by remember(preferredContainer) { mutableStateOf<Map<String, List<FileEntry>>>(emptyMap()) }
    var failures by remember(preferredContainer) { mutableStateOf<Map<String, Throwable>>(emptyMap()) }
    LaunchedEffect(current, tick) {
        val dir = current ?: return@LaunchedEffect
        val key = dir.absolutePath
        if (failures.containsKey(key)) failures = failures - key
        val result = withContext(Dispatchers.IO) {
            runCatching {
                dir.listFiles().orEmpty().map { file ->
                    val isDir = file.isDirectory
                    FileEntry(
                        file = file,
                        isDirectory = isDir,
                        size = if (isDir) 0L else file.length(),
                        lastModified = file.lastModified(),
                        kind = if (isDir) FileKind.PLAIN else kindOf(file),
                    )
                }
            }
        }
        if (current?.absolutePath != key) return@LaunchedEffect
        result.onSuccess { cache = cache + (key to it); failures = failures - key }
            .onFailure { failures = failures + (key to it) }
    }
    val visibleEntries = remember(current, cache, query, showHidden, sortOrder) {
        val needle = query.trim()
        current?.let { cache[it.absolutePath] }.orEmpty()
            .filter { showHidden || !it.file.name.startsWith(".") }
            .filter { needle.isEmpty() || it.file.name.contains(needle, ignoreCase = true) }
            .sortedWith(comparatorFor(sortOrder))
    }
    val selectedFiles = selected.values.toList()

    fun go(file: File?) {
        current = file?.takeIf { it.isDirectory && underAny(it, locations.map { l -> l.dir }) }
        selected = emptyMap()
        query = ""
    }

    fun goUp() {
        val dir = current ?: return
        go(dir.parentFile?.takeIf { underAny(it, locations.map { l -> l.dir }) })
    }

    fun select(file: File) {
        val path = file.absolutePath
        selected = if (path in selected) selected - path else selected + (path to file)
    }

    fun pasteInto(dir: File, task: Clip) {
        if (busy != null) return
        busy = if (task.cut) "Moving…" else "Copying…"
        scope.launch {
            val (problems, failed) = withContext(Dispatchers.IO) {
                val trouble = mutableListOf<String>()
                var hadFailure = false
                for (f in task.files) {
                    if (!f.exists()) {
                        hadFailure = true
                        trouble += "${f.name} no longer exists"
                        continue
                    }
                    val target = File(dir, f.name)
                    val from = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
                    val to = runCatching { target.canonicalPath }.getOrDefault(target.absolutePath)
                    if (from == to) continue
                    if (f.isDirectory && to.startsWith(from + File.separator)) {
                        hadFailure = true
                        trouble += "Cannot paste ${f.name} inside itself"
                        continue
                    }
                    if (target.exists()) {
                        hadFailure = true
                        trouble += "${f.name} already exists here"
                        continue
                    }
                    val copied = runCatching { copyTo(f, target) }.isSuccess
                    if (!copied) {
                        hadFailure = true
                        trouble += "Could not copy ${f.name}"
                        continue
                    }
                    if (task.cut) {
                        val removed = runCatching { if (f.isDirectory) f.deleteRecursively() else f.delete() }.getOrDefault(false)
                        if (!removed) {
                            hadFailure = true
                            trouble += "Copied ${f.name}, but could not remove the original"
                        }
                    }
                }
                trouble to hadFailure
            }
            busy = null
            message = problems.takeIf { it.isNotEmpty() }?.joinToString("\n")
            if (task.cut && !failed) clip = null
            refresh()
        }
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
            FileKind.ZIP, FileKind.DRIVER -> {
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

    fun openFile(entry: FileEntry) {
        val file = entry.file
        when (entry.kind) {
            FileKind.ZIP, FileKind.DRIVER, FileKind.PACKAGE, FileKind.PACK, FileKind.ARCHIVE, FileKind.WRAPPER_ZIP, FileKind.PACK_ZIP -> askInstall(file)
            FileKind.RUN -> if (file.extension.equals("reg", true)) preview = file else runAsk = file
            FileKind.PLAIN -> if (entry.isDirectory) go(file) else preview = file
        }
    }

    // back leaves a dialog first, then a selection, then the folder, and only then the screen
    BackHandler(enabled = optionsOpen || searchDialog || sortDialog || properties != null || sheetFor != null || installAsk != null || packageAsk != null || runAsk != null || confirmDelete.isNotEmpty() || renaming != null || preview != null || creatingFolder || selected.isNotEmpty() || current != null) {
        when {
            optionsOpen -> optionsOpen = false
            searchDialog -> searchDialog = false
            sortDialog -> sortDialog = false
            properties != null -> properties = null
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
            selected.isNotEmpty() -> selected = emptyMap()
            current != null -> goUp()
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
    val holder = rememberSaveableStateHolder()

    AnimatedContent(
        targetState = current,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            val target = targetState
            val initial = initialState
            val deeper = when {
                target == null -> false
                initial == null -> true
                else -> target.absolutePath.count { it == '/' } > initial.absolutePath.count { it == '/' }
            }
            if (deeper) forward() else backward()
        },
        label = "files",
    ) { folder ->
        holder.SaveableStateProvider(folder?.absolutePath ?: "places") {
            val list = rememberLazyListState()
            val parent = folder?.parentFile?.takeIf { underAny(it, locations.map { l -> l.dir }) }
            val allEntries = folder?.let { cache[it.absolutePath] }.orEmpty()
            val loadFailure = folder?.let { failures[it.absolutePath] }
            val loading = folder != null && loadFailure == null && folder.absolutePath !in cache
            val folderVisible = remember(allEntries, query, showHidden, sortOrder) {
                val needle = query.trim()
                allEntries
                    .filter { showHidden || !it.file.name.startsWith(".") }
                    .filter { needle.isEmpty() || it.file.name.contains(needle, ignoreCase = true) }
                    .sortedWith(comparatorFor(sortOrder))
            }
            val chunks = remember(folderVisible) { folderVisible.chunked(16) }

            PinnedPage(page, scrolled = { list.canScrollBackward }, header = {
                ScreenTitle(
                    folder?.name ?: "Files",
                    subtitle = folder?.path ?: "The phone and the containers' drives",
                    modifier = wide,
                    tally = selected.size.takeIf { it > 0 }?.toString(),
                    onBack = {
                        when {
                            selected.isNotEmpty() -> selected = emptyMap()
                            current != null -> goUp()
                            else -> model.back()
                        }
                    },
                    actions = {
                        if (folder != null) {
                            if (selected.isNotEmpty()) RoundButton(Icons.Close, "Clear selection", tint = Amber) { selected = emptyMap() }
                            RoundButton(Icons.More, "Options") { optionsOpen = true }
                        }
                    },
                )
            }) { inner ->
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(
                        Modifier.fillMaxSize(), state = list, contentPadding = inner,
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(if (folder == null) 18.dp else 10.dp),
                    ) {
                        if (folder == null) {
                            item(key = "places") {
                                SettingsGroup("Places", wide.animateItem()) {
                                    for (place in locations) {
                                        SettingRow(
                                            place.label,
                                            icon = if (place.label.contains("·")) Icons.Folder else Icons.Memory,
                                            detail = place.detail,
                                            value = place.dir.path,
                                            onClick = { go(place.dir) },
                                        )
                                    }
                                    if (!loaded) LoadingRow("Looking for containers…", icon = Icons.Sync)
                                }
                            }
                        } else {
                            item(key = "toolbar") {
                                SettingsGroup(folder.path, wide.animateItem()) {
                                    if (parent != null) {
                                        SettingRow("Parent folder", icon = Icons.Up, detail = parent.path, onClick = { go(parent) })
                                    }
                                    Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                                        GlassField(query, { query = it }, "Search this folder", Modifier.fillMaxWidth(), icon = Icons.Search)
                                    }
                                    Spacer(Modifier.height(4.dp))
                                }
                            }
                            clip?.let { task ->
                                item(key = "clipboard") {
                                    SettingsGroup("Clipboard", wide.animateItem()) {
                                        SettingRow(
                                            if (task.files.size == 1) task.files[0].name else "${task.files.size} items",
                                            icon = if (task.cut) Icons.Move else Icons.Copy,
                                            detail = if (task.cut) "Cut — paste into this folder to move here" else "Copied — paste into this folder to copy here",
                                            trailing = { GlassButton("Cancel") { clip = null } },
                                        )
                                    }
                                }
                            }
                            if (selectedFiles.isNotEmpty()) {
                                item(key = "selection") {
                                    SettingsGroup("${selectedFiles.size} selected", wide.animateItem()) {
                                        SettingRow("Copy", icon = Icons.Copy, detail = "Pick another folder and paste", onClick = {
                                            clip = Clip(selectedFiles, false)
                                            selected = emptyMap()
                                        })
                                        SettingRow("Cut", icon = Icons.Move, detail = "Pick another folder and paste to move", onClick = {
                                            clip = Clip(selectedFiles, true)
                                            selected = emptyMap()
                                        })
                                        SettingRow("Select all shown", icon = Icons.Check, onClick = {
                                            selected = folderVisible.associate { it.file.absolutePath to it.file }
                                        })
                                        if (selectedFiles.size == 1) {
                                            SettingRow("Properties", icon = Icons.About, onClick = { properties = selectedFiles[0]; selected = emptyMap() })
                                        }
                                        SettingRow("Delete", icon = Icons.Trash, onClick = { confirmDelete = selectedFiles })
                                    }
                                }
                            }
                            item(key = "summary") {
                                SettingsGroup(null, wide.animateItem()) {
                                    when {
                                        loadFailure != null -> SettingRow("Could not read this folder", icon = Icons.Block, detail = loadFailure.message ?: "Permission may be needed")
                                        loading -> {
                                            LoadingRow("Reading folder…", icon = Icons.Folder)
                                            repeat(3) { SkeletonRow() }
                                        }
                                        folderVisible.isEmpty() -> SettingRow(
                                            when {
                                                query.isNotBlank() -> "No matches for \"${query.trim()}\""
                                                allEntries.isNotEmpty() && !showHidden -> "Nothing shown (hidden files are off)"
                                                else -> "Empty folder"
                                            },
                                            icon = Icons.Package,
                                        )
                                        else -> SettingRow(
                                            "${folderVisible.size} item${if (folderVisible.size == 1) "" else "s"}",
                                            icon = Icons.Lines,
                                            detail = if (query.isNotBlank()) "Filtered from ${allEntries.size}" else null,
                                        )
                                    }
                                }
                            }
                            items(chunks, key = { chunk -> "files:" + chunk.first().file.absolutePath }) { chunk ->
                                SettingsGroup(null, wide.animateItem()) {
                                    for (entry in chunk) {
                                        val file = entry.file
                                        val path = file.absolutePath
                                        val picked = path in selected
                                        FileRow(
                                            entry,
                                            selected = picked,
                                            onTap = {
                                                if (selected.isNotEmpty()) select(file) else openFile(entry)
                                            },
                                            onMenu = {
                                                if (selected.isEmpty()) selected = mapOf(path to file) else select(file)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (clip != null && folder != null) {
                        AccentButton(
                            "Paste here", icon = Icons.Download,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(18.dp),
                        ) {
                            val task = clip
                            if (task != null) pasteInto(folder, task)
                        }
                    }
                }
            }
        }
    }

    sheetFor?.let { file ->
        val kind = if (file.isDirectory) FileKind.PLAIN else kindOf(file)
        GlassDialog(file.name, { sheetFor = null }) {
            SettingRow("Copy", icon = Icons.Copy, onClick = { clip = Clip(listOf(file), false); sheetFor = null })
            SettingRow("Cut", icon = Icons.Move, onClick = { clip = Clip(listOf(file), true); sheetFor = null })
            SettingRow("Rename", icon = Icons.Pencil, onClick = { sheetFor = null; renaming = file })
            SettingRow("Properties", icon = Icons.About, onClick = { sheetFor = null; properties = file })
            if (!file.isDirectory) SettingRow("Preview", icon = Icons.Eye, onClick = { sheetFor = null; preview = file })
            if (kind == FileKind.RUN) SettingRow("Run in a container", icon = Icons.Play, onClick = { sheetFor = null; runAsk = file })
            if (kind == FileKind.ZIP || kind == FileKind.DRIVER || kind == FileKind.PACKAGE || kind == FileKind.PACK || kind == FileKind.ARCHIVE)
                SettingRow("Install or extract", icon = Icons.Package, onClick = { sheetFor = null; askInstall(file) })
            SettingRow("Delete", icon = Icons.Trash, onClick = { sheetFor = null; confirmDelete = listOf(file) })
        }
    }

    if (optionsOpen) {
        GlassDialog("File options", { optionsOpen = false }) {
            SettingRow(
                "Sort by", value = sortOrder.label, icon = Icons.Sliders,
                onClick = { optionsOpen = false; sortDialog = true },
            )
            SettingRow(
                "Search this folder", value = if (query.isBlank()) "All files" else "\"${query.trim()}\"",
                icon = Icons.Search,
                onClick = { optionsOpen = false; searchDialog = true },
            )
            SettingRow(
                "Show hidden files",
                detail = if (showHidden) "Hidden files are shown" else "Hidden files are hidden",
                icon = if (showHidden) Icons.Eye else Icons.EyeOff,
                trailing = { Toggle(showHidden) { showHidden = it } },
            )
            val parentNow = current?.parentFile?.takeIf { underAny(it, locations.map { l -> l.dir }) }
            if (parentNow != null) SettingRow(
                "Parent folder", value = parentNow.name, detail = parentNow.path, icon = Icons.Up,
                onClick = { optionsOpen = false; go(parentNow) },
            )
            SettingRow("New folder", icon = Icons.Add, onClick = { optionsOpen = false; creatingFolder = true })
            SettingRow("Refresh", detail = "Read this folder again", icon = Icons.Sync, onClick = { optionsOpen = false; refresh() })
            if (visibleEntries.isNotEmpty()) SettingRow(
                "Select all shown", value = "${visibleEntries.size} item${if (visibleEntries.size == 1) "" else "s"}",
                icon = Icons.Check,
                onClick = {
                    optionsOpen = false
                    selected = visibleEntries.associate { it.file.absolutePath to it.file }
                },
            )
        }
    }

    if (searchDialog) {
        TextDialog(
            "Search this folder", query, "Part of a file name", "Search",
            onDismiss = { searchDialog = false }, allowEmpty = true,
        ) {
            query = it
            searchDialog = false
        }
    }

    if (sortDialog) {
        ChoiceDialog(
            "Sort by", SortOrder.entries.map { it to it.label }, sortOrder, { sortDialog = false },
            detail = { order ->
                when (order) {
                    SortOrder.NAME_ASC, SortOrder.NAME_DESC -> "Folders first, then by name"
                    SortOrder.SIZE_ASC, SortOrder.SIZE_DESC -> "Folders first, then by file size"
                    SortOrder.NEWEST, SortOrder.OLDEST -> "Folders first, then by modified date"
                    SortOrder.TYPE_ASC, SortOrder.TYPE_DESC -> "Folders first, then by file type"
                }
            },
            onPick = { sortOrder = it; sortDialog = false },
        )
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
                "Size", value = humanSize(context, source.length()),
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
        val scan = zipScan
        GlassDialog(if (kind == FileKind.ARCHIVE || kind == FileKind.ZIP) "Archive ${file.name}" else "Install ${file.name}", { closeInstall() }) {
            SettingRow("Kind", value = when (kind) {
                FileKind.DRIVER -> "Phone GPU driver"
                FileKind.WRAPPER_ZIP -> "Vulkan wrapper (.zip)"
                FileKind.PACK_ZIP -> "Orion pack in a zip"
                FileKind.PACKAGE -> "Orion package"
                FileKind.PACK -> "Orion pack"
                FileKind.ARCHIVE, FileKind.ZIP -> "Zip archive"
                else -> "File"
            }, icon = Icons.Package, detail = when (kind) {
                FileKind.DRIVER -> "A .zip holding a Turnip, PanVK or other Adreno driver"
                FileKind.WRAPPER_ZIP -> "A .zip holding libvulkan_wrapper.so, installed as a wrapper pack"
                FileKind.PACK_ZIP -> "A .zip holding a .tzst pack, taken out and installed"
                FileKind.PACKAGE -> "A .wcp: Wine, Proton, DXVK, Box64, FEXCore and their kind"
                FileKind.PACK -> "A .tzst the launchers unpack for the version it names"
                FileKind.ARCHIVE, FileKind.ZIP -> "Not a phone GPU driver or known pack: extracted into a folder next to it"
                else -> null
            })
            SettingRow("Size", value = humanSize(context, file.length()), icon = Icons.Memory, detail = file.parent)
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
                        detail = humanSize(context, scan?.librarySize ?: 0),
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
                        detail = humanSize(context, scan.total) + " unpacked",
                    )
                }
                else -> {}
            }
            ButtonRow {
                GlassButton("Cancel", onClick = { closeInstall() })
                AccentButton(if (kind == FileKind.ARCHIVE || kind == FileKind.ZIP) "Extract" else "Install", onClick = {
                    closeInstall()
                    work("Installing ${file.name}…", {
                        when (kind) {
                            FileKind.DRIVER -> installGpuDriver(host, file).ifEmpty { "That zip holds no phone GPU driver" }
                            FileKind.WRAPPER_ZIP -> installWrapperZip(host, file)
                            FileKind.PACK_ZIP -> installPackInZip(host, file, scan?.innerEntry ?: "")
                            FileKind.PACKAGE -> { installPackage(host, file); "" }
                            FileKind.PACK -> { installPack(host, file); "" }
                            FileKind.ARCHIVE, FileKind.ZIP -> extract(file)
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

    if (confirmDelete.isNotEmpty()) {
        val targets = confirmDelete
        GlassDialog(
            if (targets.size == 1) "Delete ${targets[0].name}" else "Delete ${targets.size} items",
            { confirmDelete = emptyList() },
            actions = {
                ButtonRow {
                    GlassButton("Cancel", onClick = { confirmDelete = emptyList() })
                    AccentButton("Delete", onClick = {
                        confirmDelete = emptyList()
                        selected = emptyMap()
                        work(if (targets.size == 1) "Deleting ${targets[0].name}…" else "Deleting ${targets.size} items…", {
                            val failed = targets.count { f ->
                                !runCatching { if (f.isDirectory) f.deleteRecursively() else f.delete() }.getOrDefault(false)
                            }
                            if (failed == 0) "" else "Could not delete $failed item${if (failed == 1) "" else "s"}"
                        })
                    })
                }
            },
        ) {
            Text(
                if (targets.size == 1) {
                    if (targets[0].isDirectory) "Delete the folder \"${targets[0].name}\" and everything in it?"
                    else "Delete \"${targets[0].name}\"?"
                } else "Delete these ${targets.size} items? Folders are deleted with everything in them.",
                Modifier.padding(6.dp), color = Ink, style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    renaming?.let { file ->
        TextDialog(
            "Rename", file.name, "New name", "Rename",
            onDismiss = { renaming = null },
            reject = { name ->
                when {
                    name.isBlank() -> "Enter a name"
                    name.contains('/') -> "A name cannot contain /"
                    name == "." || name == ".." -> "That name will not work here"
                    !underAny(File(file.parentFile, name), locations.map { l -> l.dir }) -> "That name will not work here"
                    File(file.parentFile, name).absolutePath != file.absolutePath && File(file.parentFile, name).exists() -> "Something with that name already exists"
                    else -> null
                }
            },
        ) { text ->
            renaming = null
            val target = File(file.parentFile, text.trim())
            if (text.isNotBlank()) work("Renaming…", {
                if (runCatching { file.renameTo(target) }.getOrDefault(false)) "" else "Could not rename it"
            })
        }
    }
    if (creatingFolder) {
        val dir = current
        TextDialog(
            "New folder", "", "Name", "Create",
            onDismiss = { creatingFolder = false },
            reject = { name ->
                when {
                    dir == null || name.isBlank() -> null
                    name.contains('/') -> "A name cannot contain /"
                    name == "." || name == ".." -> "That name will not work here"
                    !underAny(File(dir, name), locations.map { l -> l.dir }) -> "That name will not work here"
                    File(dir, name).exists() -> "A folder with that name already exists"
                    else -> null
                }
            },
        ) { text ->
            creatingFolder = false
            if (dir == null || text.isBlank()) return@TextDialog
            work("Making the folder…", {
                if (runCatching { File(dir, text.trim()).mkdirs() }.getOrDefault(false)) "" else "Could not create it"
            })
        }
    }
    properties?.let { file ->
        val info by produceState<FileInfo?>(null, file) {
            value = withContext(Dispatchers.IO) { runCatching { inspectFile(file) }.getOrNull() }
        }
        GlassDialog("Properties", { properties = null }, actions = { ButtonRow { AccentButton("Close", onClick = { properties = null }) } }) {
            val now = info
            SettingRow("Name", value = file.name, icon = Icons.File)
            SettingRow("Location", detail = file.parent, icon = Icons.Folder)
            if (now == null) {
                SettingRow("Reading details…", icon = Icons.About, trailing = { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Amber) })
            } else {
                SettingRow("Kind", value = if (now.directory) "Folder" else categoryName(file), icon = rowIcon(FileEntry(file, now.directory, now.size, now.modified, if (now.directory) FileKind.PLAIN else kindOf(file))))
                SettingRow("Size", value = humanSize(context, now.size), icon = Icons.Memory, detail = if (now.directory) "Including everything inside" else null)
                if (now.directory) SettingRow("Contains", value = "${now.items} item${if (now.items == 1) "" else "s"}", icon = Icons.Folder)
                SettingRow("Modified", value = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(now.modified)), icon = Icons.Clock)
                SettingRow("Access", value = buildString {
                    append(if (now.canRead) "Readable" else "Not readable")
                    append(" · ")
                    append(if (now.canWrite) "Writable" else "Read-only")
                }, icon = Icons.Shield)
            }
        }
    }
    preview?.let { file ->
        GlassDialog(file.name, { preview = null }, actions = { ButtonRow { AccentButton("Close", onClick = { preview = null }) } }) {
            if (isImage(file)) {
                AsyncImage(
                    model = file,
                    contentDescription = file.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 320.dp).clip(RoundedCornerShape(14.dp)),
                )
                Spacer(Modifier.height(8.dp))
                Text(humanSize(context, file.length()), color = InkSoft, style = MaterialTheme.typography.bodySmall)
            } else {
                val body by produceState<TextPreview?>(null, file) {
                    value = withContext(Dispatchers.IO) { runCatching { readPreview(file) }.getOrNull() }
                }
                val text = body
                if (text == null) CircularProgressIndicator(Modifier.padding(14.dp), color = Amber, strokeWidth = 2.dp)
                else if (text.binary) {
                    Text(
                        "This file looks binary, so there is no text preview. Use Properties for its details.",
                        Modifier.padding(6.dp), color = InkSoft, style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    Text(
                        text.text?.ifEmpty { "(empty file)" } ?: "",
                        Modifier.padding(6.dp), color = Ink, style = MaterialTheme.typography.bodySmall,
                    )
                    if (text.truncated) {
                        Spacer(Modifier.height(8.dp))
                        Text("Showing the first 64 KB", color = InkFaint, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

/** One file's row: tap opens it, or picks it while selecting; a long press starts or extends a selection. */
@Composable
private fun FileRow(entry: FileEntry, selected: Boolean, onTap: () -> Unit, onMenu: () -> Unit) {
    val context = LocalContext.current
    val file = entry.file
    val trail: (@Composable () -> Unit)? = if (selected) {
        { Icon(Icons.Check, "Selected", Modifier.size(18.dp), tint = Amber) }
    } else null
    Box(Modifier.fillMaxWidth().background(if (selected) Amber.copy(alpha = 0.14f) else Color.Transparent)) {
        SettingRow(
            file.name,
            icon = rowIcon(entry),
            detail = when {
                entry.isDirectory -> "Folder"
                else -> {
                    val size = humanSize(context, entry.size)
                    when (entry.kind) {
                        FileKind.DRIVER, FileKind.WRAPPER_ZIP, FileKind.PACK_ZIP -> "Tap to look inside and install · $size"
                        FileKind.ZIP -> "Zip archive · Tap to look inside · $size"
                        FileKind.PACKAGE -> "Package · $size"
                        FileKind.PACK -> "Orion pack · $size"
                        FileKind.ARCHIVE -> "Archive · $size"
                        FileKind.RUN -> if (file.extension.equals("reg", true)) "Registry file · $size" else "Runs in a container · $size"
                        FileKind.PLAIN -> "${categoryName(file)} · $size"
                    }
                }
            },
            trailing = trail,
            onLongClick = onMenu,
            onClick = onTap,
        )
    }
}
