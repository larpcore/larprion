package com.orion.emu.mods

import android.content.Context
import com.orion.emu.BuildConfig
import dalvik.system.DexClassLoader
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

data class ImportedTool(
    val id: String,
    val title: String,
    val version: String,
    val entry: String,
    val gameTitle: String,
    val executables: List<String>,
    val dir: File,
    val api: Int = 1,
)

object ModTools {
    fun root(context: Context): File = File(context.filesDir, "modtools").apply { mkdirs() }

    /** Tool ids come from untrusted manifests; keep them to one safe path segment. */
    private fun sanitizeId(raw: String): String =
        raw.filter { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }.trim('.')

    /** A manifest-declared file path inside an installed tool, or null when it escapes the tool. */
    private fun manifestFile(target: File, name: String): File? = try {
        safeTarget(target, name)
    } catch (e: IllegalArgumentException) {
        null
    }

    fun installed(context: Context): List<ImportedTool> {
        val out = ArrayList<ImportedTool>()
        root(context).listFiles()?.filter { it.isDirectory }?.forEach { dir ->
            val meta = File(dir, "tool.json").takeIf { it.isFile }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() } ?: return@forEach
            val entry = meta.optString("entry").takeIf { it.isNotBlank() } ?: return@forEach
            val game = meta.optJSONObject("game")
            val exes = game?.optJSONArray("executables")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
            out.add(ImportedTool(
                id = sanitizeId(meta.optString("id")).ifBlank { dir.name },
                title = meta.optString("title", dir.name),
                version = meta.optString("version", "1.0"),
                entry = entry,
                gameTitle = game?.optString("title") ?: "",
                executables = exes,
                dir = dir,
                api = meta.optInt("api", 1),
            ))
        }
        return out.sortedBy { it.title.lowercase() }
    }

    fun remove(tool: ImportedTool) {
        forgetNativeLibs(tool.dir)
        pluginCache.remove(tool.dir.absolutePath)
        tool.dir.deleteRecursively()
    }

    private val loadedLibs: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Drops remembered native libraries under [dir], so an updated or reinstalled tool reloads them. */
    private fun forgetNativeLibs(dir: File) {
        val prefix = dir.absolutePath + File.separator
        synchronized(loadedLibs) { loadedLibs.removeAll { it.startsWith(prefix) } }
    }

    private class LoadedPlugin(val stamp: String, val plugin: ModToolPlugin)
    private val pluginCache = java.util.concurrent.ConcurrentHashMap<String, LoadedPlugin>()

    fun loadPlugin(context: Context, tool: ImportedTool): ModToolPlugin {
        val meta = File(tool.dir, "tool.json").takeIf { it.isFile }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }
        val deps = meta?.optJSONArray("requiresTools")
        if (deps != null && deps.length() > 0) {
            val have = installed(context).map { it.id }.toSet()
            for (i in 0 until deps.length()) {
                val id = deps.optString(i)
                if (id.isNotBlank() && id !in have) throw IOException("This tool requires another plugin: $id")
            }
        }
        val dex = File(tool.dir, "classes.dex")
        if (!dex.isFile) throw IOException("Tool package has no classes.dex")
        // a changed dex means the tool was updated or rolled back: load it fresh
        val stamp = "${dex.lastModified()}:${dex.length()}"
        pluginCache[tool.dir.absolutePath]?.let { if (it.stamp == stamp) return it.plugin }
        val paths = ArrayList<String>()
        paths.add(dex.absolutePath)
        tool.dir.walkTopDown().filter { it.isFile && (it.extension.equals("jar", true) || it.extension.equals("dex", true)) && it != dex }
            .forEach { paths.add(it.absolutePath) }
        val opt = File(context.codeCacheDir, "modtools/${tool.dir.name}").apply { mkdirs() }
        val loader = DexClassLoader(paths.joinToString(File.pathSeparator), opt.absolutePath, null, context.classLoader)
        val libs = tool.dir.walkTopDown().filter { it.isFile && it.extension.equals("so", true) }
            .sortedBy { it.name }.toList()
        // two passes: a library whose dependencies sort later gets another chance once those are loaded
        var lastError: Throwable? = null
        for (pass in 1..2) {
            val failed = ArrayList<File>()
            for (lib in libs) synchronized(loadedLibs) {
                if (loadedLibs.add(lib.absolutePath)) {
                    try { System.load(lib.absolutePath) } catch (e: Throwable) {
                        loadedLibs.remove(lib.absolutePath)
                        lastError = e
                        failed.add(lib)
                    }
                }
            }
            if (failed.isEmpty()) break
            if (pass == 2) throw IOException("Could not load native library ${failed.first().name}: ${lastError?.message}")
        }
        val cls = loader.loadClass(tool.entry)
        val obj = runCatching { cls.getDeclaredField("INSTANCE").get(null) }.getOrNull()
            ?: cls.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        val plugin = if (tool.api <= 1) LegacyV1Plugin(obj, tool)
        else obj as? ModToolPlugin ?: throw IOException("Tool entry does not implement ModToolPlugin")
        pluginCache[tool.dir.absolutePath] = LoadedPlugin(stamp, plugin)
        return plugin
    }

    fun importArchive(context: Context, archive: File, displayName: String): ImportedTool {
        val temp = File(context.cacheDir, "modtool-${System.nanoTime()}").apply { mkdirs() }
        try {
            extractArchive(archive, temp)
            val metaFile = temp.walkTopDown().firstOrNull { it.isFile && it.name == "tool.json" }
                ?: throw IOException("Tool package has no tool.json")
            val pkgRoot = metaFile.parentFile ?: temp
            val meta = JSONObject(metaFile.readText())
            val api = meta.optInt("api", 1)
            if (api > MOD_TOOL_API) throw IOException("This tool needs a newer Larprion plugin API (needs $api, app has $MOD_TOOL_API)")
            if (api < MIN_TOOL_API) throw IOException("This tool uses an older unsupported plugin API ($api)")
            val minApp = meta.optInt("minAppVersion", 0)
            if (minApp > BuildConfig.VERSION_CODE) throw IOException("This tool needs a newer Larprion build (version code $minApp+)")
            val id = sanitizeId(meta.optString("id")).ifBlank { "tool-" + System.currentTimeMillis() }
            val target = File(root(context), id)
            var backup: File? = null
            if (target.isDirectory) {
                backup = File(File(root(context).parentFile, "modtools-backup"), "$id-${System.currentTimeMillis()}")
                backup.parentFile?.mkdirs()
                runCatching { target.copyRecursively(backup, overwrite = true) }
            }
            forgetNativeLibs(target)
            pluginCache.remove(target.absolutePath)
            target.deleteRecursively()
            try {
                pkgRoot.copyRecursively(target, overwrite = true)
                if (!File(target, "classes.dex").isFile) throw IOException("Tool package has no classes.dex")
                val files = meta.optJSONArray("files")
                if (files != null) for (i in 0 until files.length()) {
                    val name = files.optString(i)
                    if (name.isNotBlank() && manifestFile(target, name)?.isFile != true) throw IOException("Tool package is missing $name")
                }
                val checksums = meta.optJSONObject("checksums")
                if (checksums != null) {
                    val keys = checksums.keys()
                    while (keys.hasNext()) {
                        val name = keys.next()
                        val file = manifestFile(target, name) ?: throw IOException("Unsafe path in the tool manifest: $name")
                        if (!file.isFile) throw IOException("Tool package is missing $name")
                        val expected = checksums.optString(name)
                        val actual = sha256(file)
                        if (!actual.equals(expected, true)) throw IOException("Checksum mismatch for $name")
                    }
                }
            } catch (e: Throwable) {
                // a failed update must not leave the tool uninstalled: put the previous version back
                target.deleteRecursively()
                backup?.let { runCatching { it.copyRecursively(target, overwrite = true) } }
                throw e
            }
            return installed(context).firstOrNull { it.id == id } ?: throw IOException("Imported tool is invalid")
        } finally {
            temp.deleteRecursively()
            archive.delete()
        }
    }

    private fun safeTarget(root: File, name: String): File {
        val clean = name.replace('\\', '/').trim('/')
        require(clean.isNotEmpty() && !clean.contains("..")) { "Unsafe archive path" }
        val target = File(root, clean)
        val rootPath = root.canonicalFile.path + File.separator
        require(target.canonicalFile.path.startsWith(rootPath)) { "Archive path escapes target" }
        return target
    }

    private fun extractArchive(archive: File, dest: File) {
        val lower = archive.name.lowercase()
        if (lower.endsWith(".zip")) {
            ZipFile(archive).use { zip ->
                zip.entries().asSequence().filter { !it.isDirectory }.forEach { e ->
                    val target = safeTarget(dest, e.name)
                    target.parentFile?.mkdirs()
                    zip.getInputStream(e).use { input -> target.outputStream().use { input.copyTo(it) } }
                }
            }
        } else if (lower.endsWith(".7z")) {
            SevenZFile(archive).use { sz ->
                while (true) {
                    val e = sz.nextEntry ?: break
                    if (e.isDirectory) continue
                    val target = safeTarget(dest, e.name)
                    target.parentFile?.mkdirs()
                    target.outputStream().use { out ->
                        val buf = ByteArray(65536)
                        var remaining = e.size
                        while (true) {
                            val want = if (remaining > 0) minOf(buf.size.toLong(), remaining).toInt() else buf.size
                            val n = sz.read(buf, 0, want)
                            if (n < 0) {
                                if (remaining > 0) throw IOException("Unexpected end of 7z archive")
                                break
                            }
                            out.write(buf, 0, n)
                            if (remaining > 0) remaining -= n
                        }
                    }
                }
            }
        } else throw IOException("Tool packages must be .zip or .7z")
    }

    private fun sha256(file: File): String {
        if (!file.isFile) return ""
        val md = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(65536)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun backupDir(context: Context): File = File(root(context).parentFile, "modtools-backup")

    fun backups(context: Context, toolId: String): List<File> =
        backupDir(context).listFiles()?.filter { it.isDirectory && it.name.startsWith("$toolId-") }
            // the suffix must be the timestamp another tool's id could not supply: "tool-1" must not match "tool-1-extra-…"
            ?.filter { it.name.length > toolId.length + 1 && it.name.substring(toolId.length + 1).all { c -> c.isDigit() } }
            ?.sortedByDescending { it.name } ?: emptyList()

    fun rollback(context: Context, toolId: String): Boolean {
        val backup = backups(context, toolId).firstOrNull() ?: return false
        val target = File(root(context), toolId)
        target.deleteRecursively()
        backup.copyRecursively(target, overwrite = true)
        backup.deleteRecursively()
        forgetNativeLibs(target)
        pluginCache.remove(target.absolutePath)
        return true
    }
}
