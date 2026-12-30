package com.orion.emu.library

import android.content.Context
import androidx.preference.PreferenceManager
import com.orion.emu.container.ContainerManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * A backup of what a reinstall would lose and the phone cannot rebuild: the library (its details and pictures), each container's settings,
 * the shortcuts that point at games kept outside Orion's own storage, Orion's settings and the controls profiles. It is one zip in the Orion
 * folder (which survives an uninstall). Games, Wine and the system packs are not in it, and neither is any sign-in (those are locked to the phone
 * and are asked for again; Steam games are found again after signing in).
 *
 * Restoring only adds: a container, a shortcut or a game that is there is left as it is.
 */
object Backup {
    const val FORMAT = 1
    /** The mark a container carries when Orion made it as the default one (the same text GameLibrary writes). */
    private const val DEFAULT_MARK = "orionDefault"
    private const val LIMIT_ENTRY = 32L shl 20
    private const val LIMIT_ALL = 128L shl 20
    private const val LIMIT_ENTRIES = 20_000

    /** Settings files that go in the backup, by their name. A key that holds a secret never does. */
    private val PREFS = listOf("default", "playtime_stats", "steam", "gog", "epic", "modtools")
    private val SKIPPED_KEYS = setOf("inputcontrols_app_version", "orion_path_uri")

    /** Container settings that name a version of a component: those may not be on the phone after a reinstall, so a restored container takes the current ones. */
    private val VERSIONED = setOf("id", "name", "wineVersion", "box64Version", "fexcoreVersion", "dxwrapper", "dxwrapperConfig", "extraData")

    class Summary(val created: Long, val appVersion: String, val containers: Int, val games: Int)

    class Report(
        var containersMade: Int = 0, var containersKept: Int = 0, var gamesAdded: Int = 0, var gamesMissing: Int = 0,
        var steamLeft: Int = 0, var settings: Int = 0, var profiles: Int = 0, var tools: Int = 0,
    )

    // ---- the zip itself (pure) ----

    /** A name inside a backup: relative, with no `..`, no empty parts and nothing a file system treats specially. */
    fun safeName(name: String): Boolean {
        if (name.isEmpty() || name.length > 300 || name.startsWith("/") || name.contains('\\') || name.any { it.code < 0x20 }) return false
        return name.split('/').none { it.isEmpty() || it == "." || it == ".." }
    }

    fun write(out: OutputStream, entries: Map<String, ByteArray>) {
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                require(safeName(name)) { "bad name $name" }
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    /** Every entry of a backup, bounded in size and number; an entry with an unsafe name or a backup that is too big is an error. */
    fun read(input: InputStream): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                if (!safeName(entry.name)) throw IOException("The backup holds a name Orion will not use")
                if (out.size >= LIMIT_ENTRIES) throw IOException("The backup holds too many files")
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(32 * 1024)
                var size = 0L
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    size += n
                    total += n
                    if (size > LIMIT_ENTRY || total > LIMIT_ALL) throw IOException("The backup is larger than Orion expects")
                    bytes.write(buffer, 0, n)
                }
                out[entry.name] = bytes.toByteArray()
            }
        }
        if (!out.containsKey("manifest.json")) throw IOException("This is not an Orion backup")
        return out
    }

    fun summary(entries: Map<String, ByteArray>): Summary? = runCatching {
        val m = JSONObject(String(entries.getValue("manifest.json")))
        if (m.getInt("format") > FORMAT) return null
        Summary(m.getLong("created"), m.optString("app"), m.getJSONArray("containers").length(), m.getJSONArray("games").length())
    }.getOrNull()

    // ---- settings (pure) ----

    /** A settings file as JSON that keeps each value's type; secrets and per-install keys are left out. */
    fun prefsToJson(all: Map<String, *>): JSONObject {
        val out = JSONObject()
        for ((key, value) in all) {
            if (key in SKIPPED_KEYS || secret(key)) continue
            val typed = when (value) {
                is Boolean -> JSONArray().put("b").put(value)
                is Int -> JSONArray().put("i").put(value)
                is Long -> JSONArray().put("l").put(value)
                is Float -> JSONArray().put("f").put(value.toDouble())
                is String -> JSONArray().put("s").put(value)
                else -> continue
            }
            out.put(key, typed)
        }
        return out
    }

    class Value(val type: Char, val value: Any)

    fun prefsFromJson(json: JSONObject): Map<String, Value> {
        val out = LinkedHashMap<String, Value>()
        for (key in json.keys()) {
            if (key in SKIPPED_KEYS || secret(key)) continue
            val a = json.optJSONArray(key) ?: continue
            val type = a.optString(0).singleOrNull() ?: continue
            val value: Any = when (type) {
                'b' -> a.optBoolean(1)
                'i' -> a.optInt(1)
                'l' -> a.optLong(1)
                'f' -> a.optDouble(1).toFloat()
                's' -> a.optString(1)
                else -> continue
            }
            out[key] = Value(type, value)
        }
        return out
    }

    private fun secret(key: String) = key.lowercase().let { "token" in it || "password" in it || "secret" in it || "cookie" in it }

    /** The overlay a restored container takes from its backed-up settings: everything but what names a component version. */
    fun containerOverlay(saved: JSONObject): JSONObject {
        val out = JSONObject()
        for (key in saved.keys()) if (key !in VERSIONED) out.put(key, saved.get(key))
        return out
    }

    // ---- on the phone ----

    fun folder(context: Context): File = File(OrionFolder(context).path(), "backup")

    /** The backups in the Orion folder, newest first. */
    fun list(context: Context): List<File> =
        folder(context).listFiles { f -> f.isFile && f.name.endsWith(".zip") && f.name.startsWith("Orion-backup-") }.orEmpty().sortedByDescending { it.name }

    fun summaryOf(file: File): Summary? = runCatching { file.inputStream().use { summary(read(it)) } }.getOrNull()

    /** Collects what a backup holds from the phone. */
    fun snapshot(context: Context, now: Long = System.currentTimeMillis()): Map<String, ByteArray> {
        val app = context.applicationContext
        val entries = LinkedHashMap<String, ByteArray>()
        val containerIds = JSONArray()
        val gameIds = JSONArray()
        val manager = ContainerManager(app)
        for (container in manager.containers) {
            val config = runCatching { container.configFile.readText() }.getOrNull() ?: continue
            entries["containers/${container.id}/config.json"] = config.toByteArray()
            containerIds.put(container.id)
            container.desktopDir.listFiles { f -> f.isFile && f.name.endsWith(".desktop") }.orEmpty().forEach { file ->
                if (file.length() in 1..65_536) entries["containers/${container.id}/desktop/${file.name}"] = file.readBytes()
            }
        }
        val library = File(app.filesDir, "library")
        library.listFiles { f -> f.isDirectory }.orEmpty().forEach { dir ->
            if (!dir.name.all { it.isLetterOrDigit() || it == '-' }) return@forEach
            dir.listFiles { f -> f.isFile && f.length() <= 8L shl 20 }.orEmpty().forEach { f ->
                if (safeName(f.name)) entries["library/${dir.name}/${f.name}"] = f.readBytes()
            }
            gameIds.put(dir.name)
        }
        for (name in PREFS) {
            val prefs = if (name == "default") PreferenceManager.getDefaultSharedPreferences(app) else app.getSharedPreferences(name, Context.MODE_PRIVATE)
            val json = prefsToJson(prefs.all)
            if (json.length() > 0) entries["settings/$name.json"] = json.toString().toByteArray()
        }
        File(app.filesDir, "profiles").listFiles { f -> f.isFile && f.length() <= 4L shl 20 }.orEmpty().forEach { f ->
            if (safeName(f.name)) entries["profiles/${f.name}"] = f.readBytes()
        }
        // the imported mod tools, with everything they need to run; the transient rollback copies stay out
        val modtools = File(app.filesDir, "modtools")
        modtools.listFiles { f -> f.isDirectory }.orEmpty().forEach { dir ->
            dir.walkTopDown().filter { it.isFile && it.length() in 1..(64L shl 20) }.forEach { f ->
                val rel = f.relativeTo(modtools).path
                if (safeName(rel)) entries["modtools/$rel"] = f.readBytes()
            }
        }
        val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull().orEmpty()
        entries["manifest.json"] = JSONObject().put("format", FORMAT).put("created", now).put("app", version)
            .put("containers", containerIds).put("games", gameIds).toString().toByteArray()
        return entries
    }

    /** Writes a new backup into the Orion folder and returns it. The file is complete or absent. */
    fun create(context: Context, now: Long = System.currentTimeMillis()): File {
        val folder = folder(context)
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("The Orion folder cannot be written. Allow Orion to manage files in its settings.")
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(now))
        var file = File(folder, "Orion-backup-$stamp.zip")
        var n = 2
        while (file.exists()) file = File(folder, "Orion-backup-$stamp-${n++}.zip")
        val part = File(folder, file.name + ".part")
        part.outputStream().use { write(it, snapshot(context, now)) }
        if (!part.renameTo(file)) throw IOException("The backup could not be saved")
        // five backups are kept, so that the folder does not grow without end
        list(context).drop(5).forEach { it.delete() }
        return file
    }

    /**
     * Puts a backup back. A container with the name of a backed-up one is kept as it is and the shortcuts are added to it; the others are made
     * again with the current Wine and the backed-up settings. A game whose program is no longer on the phone is not restored, and one from Steam is
     * found again after signing in to Steam.
     */
    suspend fun restore(context: Context, file: File, games: GameLibrary): Report {
        val app = context.applicationContext
        val entries = file.inputStream().use { read(it) }
        if (summary(entries) == null) throw IOException("This backup is from a newer Orion")
        val report = Report()

        // settings
        for (name in PREFS) {
            val json = entries["settings/$name.json"]?.let { runCatching { JSONObject(String(it)) }.getOrNull() } ?: continue
            val prefs = if (name == "default") PreferenceManager.getDefaultSharedPreferences(app) else app.getSharedPreferences(name, Context.MODE_PRIVATE)
            val editor = prefs.edit()
            for ((key, v) in prefsFromJson(json)) {
                when (v.type) {
                    'b' -> editor.putBoolean(key, v.value as Boolean)
                    'i' -> editor.putInt(key, v.value as Int)
                    'l' -> editor.putLong(key, v.value as Long)
                    'f' -> editor.putFloat(key, v.value as Float)
                    's' -> editor.putString(key, v.value as String)
                }
                report.settings++
            }
            editor.apply()
        }

        // controls profiles that are not there
        val profiles = File(app.filesDir, "profiles").apply { mkdirs() }
        for ((name, bytes) in entries) {
            if (!name.startsWith("profiles/")) continue
            val target = File(profiles, name.removePrefix("profiles/"))
            if (!target.exists()) { target.writeBytes(bytes); report.profiles++ }
        }

        // mod tools that are not on the phone; one that is there stays as it is
        val modtools = File(app.filesDir, "modtools").apply { mkdirs() }
        for ((name, bytes) in entries) {
            if (!name.startsWith("modtools/")) continue
            val target = File(modtools, name.removePrefix("modtools/"))
            if (!target.exists()) {
                target.parentFile?.mkdirs()
                target.writeBytes(bytes)
                report.tools++
            }
        }

        // containers
        val savedIds = entries.keys.mapNotNull { Regex("""containers/(\d+)/config\.json""").matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }.sorted()
        val mapped = HashMap<Int, com.orion.emu.container.Container>()
        for (id in savedIds) {
            val saved = runCatching { JSONObject(String(entries.getValue("containers/$id/config.json"))) }.getOrNull() ?: continue
            val name = saved.optString("name").ifBlank { "Container-$id" }
            val isDefault = saved.optJSONObject("extraData")?.optString(DEFAULT_MARK) == "1"
            val manager = ContainerManager(app)
            val existing = (if (isDefault) manager.containers.firstOrNull { it.getExtra(DEFAULT_MARK) == "1" } else null)
                ?: manager.containers.firstOrNull { it.name == name }
            if (existing != null) {
                mapped[id] = existing
                report.containersKept++
                continue
            }
            val made = try {
                games.resolve(ContainerChoice.New(name, saved.optString("wineVersion").ifBlank { null }))
            } catch (e: Exception) {
                // the Wine it was made with is not on the phone: the current one is used
                runCatching { games.resolve(ContainerChoice.New(name)) }.getOrNull()
            } ?: continue
            runCatching {
                made.loadData(containerOverlay(saved).put("wineVersion", made.wineVersion).put("name", made.name))
                made.saveData()
            }
            mapped[id] = made
            report.containersMade++
        }

        // shortcuts and what the library knows about each game
        val libraryRoot = File(app.filesDir, "library")
        for ((name, bytes) in entries) {
            val m = Regex("""containers/(\d+)/desktop/(.+\.desktop)""").matchEntire(name) ?: continue
            val container = mapped[m.groupValues[1].toInt()] ?: continue
            val text = String(bytes)
            if (text.lineSequence().any { it.startsWith("steamAppId=") }) { report.steamLeft++; continue }
            val uuid = text.lineSequence().firstOrNull { it.startsWith("uuid=") }?.removePrefix("uuid=")?.trim().orEmpty()
            if (uuid.isEmpty() || !uuid.all { it.isLetterOrDigit() || it == '-' }) continue
            val info = entries["library/$uuid/info.json"]?.let { runCatching { JSONObject(String(it)) }.getOrNull() }
            val program = info?.optString("program").orEmpty()
            if (program.isEmpty() || !File(program).isFile) { report.gamesMissing++; continue }
            val desktop = container.desktopDir.apply { mkdirs() }
            val target = File(desktop, m.groupValues[2])
            if (target.exists() || File(libraryRoot, uuid).isDirectory) continue
            target.writeBytes(bytes)
            File(libraryRoot, uuid).mkdirs()
            for ((entry, data) in entries) {
                if (entry.startsWith("library/$uuid/")) File(libraryRoot, uuid).resolve(entry.removePrefix("library/$uuid/")).also { if (!it.exists()) it.writeBytes(data) }
            }
            report.gamesAdded++
        }
        return report
    }
}
