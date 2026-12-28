package com.orion.emu.library

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import android.system.Os
import androidx.preference.PreferenceManager
import com.orion.emu.container.Container
import com.orion.emu.container.ContainerManager
import com.orion.emu.contents.AdrenotoolsManager
import com.orion.emu.contents.ContentProfile
import com.orion.emu.contents.ContentsManager
import com.orion.emu.core.FileUtils
import com.orion.emu.core.Packs
import com.orion.emu.core.StringUtils
import com.orion.emu.core.WineInfo
import com.orion.emu.core.WineThemeManager
import com.orion.emu.epic.EpicAccount
import com.orion.emu.epic.EpicAuth
import com.orion.emu.gog.GogAccount
import com.orion.emu.gog.GogAuth
import com.orion.emu.itch.ItchAccount
import com.orion.emu.itch.ItchDownloads
import com.orion.emu.midi.MidiManager
import com.orion.emu.steam.SafeFiles
import com.orion.emu.steam.SteamAccount
import com.orion.emu.steam.SteamLibrary
import com.orion.emu.steam.SteamPlay
import com.orion.emu.xenvironment.ImageFs
import com.orion.emu.xenvironment.ImageFsInstaller
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.PosixFilePermission
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.archivers.zip.Zip64Mode
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorOutputStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * Portable, selective backup and restore saved as single `.zip` archives in `/sdcard/Orion/SetupBackup`
 * (surviving uninstalls). Supports multiple named backups, per-item expandable selection, and custom
 * import/restore from saved backups or any `.zip` file chosen from device storage.
 */
object SetupBundle {
    private const val FOLDER_NAME = "SetupBackup"
    private const val META_FILE = "setup-meta.json"
    private const val BACKUP_FILE = "orion-backup.zip"
    private const val IMAGEFS_ARCHIVE = "imagefs.tzst"
    private const val CONTENTS_ARCHIVE = "contents.tzst"
    private const val PACKS_ARCHIVE = "packs.tar"
    private const val MANIFEST_ARCHIVE = "manifest.tar"
    private const val EXTRAS_ARCHIVE = "extras.tar"
    private const val ACCOUNTS_FILE = "accounts.json"
    private const val STORES_ARCHIVE = "stores.tar"
    private const val SAVES_ARCHIVE = "saves.tzst"
    private const val PICKED_CACHE_NAME = "setup_picked_import.zip"
    private const val FORMAT = 4
    private const val IO_BUF = 64 * 1024

    // Stable item IDs for expandable per-item selection across backup & restore
    const val ITEM_SETTINGS_PREFS = "settings:prefs"
    const val ITEM_SETTINGS_LIBRARY = "settings:library"
    const val ITEM_SETTINGS_CONTROLS = "settings:controls"
    const val ITEM_SETTINGS_EXTRAS = "settings:extras"

    const val ITEM_SYSTEM_IMAGEFS = "system:imagefs"
    const val ITEM_SYSTEM_WINE_LEGACY = "system:wine"
    const val ITEM_SYSTEM_WINE_PREFIX = "system:wine:"
    const val ITEM_SYSTEM_LAYERS = "system:layers"
    const val ITEM_SYSTEM_DRIVERS = "system:drivers"
    const val ITEM_SYSTEM_PACKS = "system:packs"

    const val ITEM_ACCOUNTS_STEAM = "accounts:steam"
    const val ITEM_ACCOUNTS_GOG = "accounts:gog"
    const val ITEM_ACCOUNTS_EPIC = "accounts:epic"
    const val ITEM_ACCOUNTS_ITCH = "accounts:itch"

    const val ITEM_SAVES_BACKUPS = "saves:backups"
    const val ITEM_SAVES_CLOUD = "saves:cloud"
    const val ITEM_SAVES_CONTAINERS_LEGACY = "saves:containers"
    const val ITEM_SAVES_CONTAINER_PREFIX = "saves:container:"

    private val LAYER_CONTENT_TYPES = setOf(
        ContentProfile.ContentType.CONTENT_TYPE_DXVK.toString(),
        ContentProfile.ContentType.CONTENT_TYPE_DXML.toString(),
        ContentProfile.ContentType.CONTENT_TYPE_VKD3D.toString(),
        ContentProfile.ContentType.CONTENT_TYPE_D7VK.toString(),
        ContentProfile.ContentType.CONTENT_TYPE_BOX64.toString(),
        ContentProfile.ContentType.CONTENT_TYPE_WOWBOX64.toString(),
        ContentProfile.ContentType.CONTENT_TYPE_BOX64EC.toString(),
        ContentProfile.ContentType.CONTENT_TYPE_FEXCORE.toString(),
    )

    private val WINE_CONTENT_TYPES = setOf(
        ContentProfile.ContentType.CONTENT_TYPE_WINE.toString(),
        ContentProfile.ContentType.CONTENT_TYPE_PROTON.toString(),
    )

    private val LEGACY_LOOSE_FILES = listOf(
        META_FILE,
        BACKUP_FILE,
        IMAGEFS_ARCHIVE,
        CONTENTS_ARCHIVE,
        PACKS_ARCHIVE,
        MANIFEST_ARCHIVE,
        EXTRAS_ARCHIVE,
        ACCOUNTS_FILE,
        STORES_ARCHIVE,
        SAVES_ARCHIVE,
    )

    enum class Category(val key: String, val title: String, val detail: String) {
        SETTINGS(
            "settings",
            "Settings, library & controls",
            "Preferences, containers, games, collections, soundfonts & control profiles",
        ),
        SYSTEM(
            "system",
            "System files & Proton / Wine",
            "Linux system files, Proton/Wine builds, DXVK, VKD3D, Box64, drivers & packs",
        ),
        ACCOUNTS(
            "accounts",
            "Store logins & libraries",
            "Steam, GOG, Epic and itch.io sign-ins, store game lists and achievements",
        ),
        SAVES(
            "saves",
            "Game saves & cloud state",
            "Save backups, cloud sync state and container user save folders",
        ),
    }

    private val SETTINGS_PREF_FILES = listOf(
        "default",
        "playtime_stats",
        "orion_downloads",
        "orion_setup",
        "contents_manager_prefs",
        "saves",
        "stores",
        "manifest",
    )

    private val STORE_PREF_FILES = listOf("steam", "gog", "epic", "itch")

    private val TRANSIENT_DEFAULT_PREFS = setOf("orion_return_to_game", "orion_played", "orion_return_to_setup")

    private val SAVE_CACHE_DIRS = setOf("Temp", "tmp", "Cache", "Code Cache", "GPUCache", "ShaderCache", "CrashDumps", "DawnCache", "GrShaderCache")

    internal val APK_MANAGED_IMAGEFS_LIBS = setOf(
        "usr/lib/libfakeinput.so",
        "usr/lib/libdirshim.so",
        "usr/lib/libforce_ssbs.so",
        "usr/lib/libaudiotap.so",
    )

    /**
     * Container `extraData` keys that track runtime DLL/component extractions into `.wine/drive_c` or `imagefs`.
     * Clearing these on export/restore forces Orion to re-verify & extract required emulator, DXVK/VKD3D, WinComponent,
     * audio, and registry files onto newly created or restored containers instead of falsely skipping them.
     */
    internal val EXTRACTION_STAMPS = listOf(
        "imgVersion",
        "dxwrapper",
        "dxwrapperVerified",
        "wincomponents",
        "box64Version",
        "fexcoreVersion",
        "appliedBox64ecVersion",
        "startupSelection",
        "desktopTheme",
        "audioDriver",
        "graphicsDriver",
    )

    data class BackupItem(
        val id: String,
        val category: Category,
        val title: String,
        val detail: String,
        val available: Boolean = true,
    )

    data class Summary(
        val created: Long,
        val appVersion: String,
        val containers: Int,
        val games: Int,
        val sizeBytes: Long,
        val available: Set<Category>,
        val accounts: List<String>,
    )

    data class BackupEntry(
        val id: String,
        val name: String,
        val file: File?,
        val legacyDir: File?,
        val isExternal: Boolean,
        val summary: Summary,
        val items: List<BackupItem>,
    ) {
        val isLegacyFolder: Boolean get() = legacyDir != null && file == null
    }

    data class ExportResult(
        val categories: Set<Category>,
        val packages: Int,
        val packs: Int,
        val path: String,
        val fileName: String,
        val sizeBytes: Long,
    )

    data class ImportResult(
        val categories: Set<Category>,
        val packages: Int,
        val packs: Int,
        val settingsRestored: Boolean,
        val systemRestored: Boolean,
        val accountsRestored: Int,
        val savesRestored: Int,
        val sourceName: String,
    )

    fun folder(context: Context): File {
        val base = Environment.getExternalStorageDirectory()
        return File(File(base, "Orion"), FOLDER_NAME)
    }

    /** Default grey placeholder backup name using local date & time without filesystem-illegal characters. */
    fun defaultBackupName(now: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd HH-mm", Locale.getDefault()).format(Date(now))

    /** Sanitizes a user-typed backup name into a safe filename base without `.zip`. */
    internal fun sanitizeBackupName(raw: String): String {
        val stripped = raw.trim().let { s ->
            if (s.lowercase(Locale.ROOT).endsWith(".zip")) s.dropLast(4) else s
        }
        val cleaned = buildString {
            for (ch in stripped) {
                when {
                    ch.code < 0x20 || ch in "/\\:*?\"<>|" -> append('-')
                    else -> append(ch)
                }
            }
        }
            .replace(Regex("""\s+"""), " ")
            .replace(Regex("""-{2,}"""), "-")
            .trim(' ', '.', '-')
        return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") "" else cleaned.take(120)
    }

    /** Shows what `.zip` filename will be created for the current text & default timestamp. */
    fun previewZipFileName(requestedName: String?, defaultName: String): String {
        val base = sanitizeBackupName(requestedName.orEmpty()).ifEmpty { sanitizeBackupName(defaultName).ifEmpty { "Orion-backup" } }
        return "$base.zip"
    }

    /** Picks a collision-free `.zip` file inside [folder]. */
    internal fun resolveZipTarget(folder: File, requestedName: String?, now: Long = System.currentTimeMillis()): File {
        val fallback = defaultBackupName(now)
        val base = sanitizeBackupName(requestedName.orEmpty()).ifEmpty { fallback }
        var candidate = File(folder, "$base.zip")
        var n = 2
        while (candidate.exists()) {
            candidate = File(folder, "$base (${n++}).zip")
        }
        return candidate
    }

    fun hasBackup(context: Context): Boolean = listBackups(context).isNotEmpty()

    fun inspect(context: Context): Summary? = listBackups(context).firstOrNull()?.summary

    /** Lists all `.zip` backups in `Orion/SetupBackup` (plus any legacy loose-folder backup), newest first. */
    fun listBackups(context: Context): List<BackupEntry> {
        val dir = folder(context)
        val entries = ArrayList<BackupEntry>()
        dir.listFiles { f -> f.isFile && f.name.endsWith(".zip", ignoreCase = true) }
            .orEmpty()
            .forEach { file ->
                inspectZipFile(file, isExternal = false)?.let { entries += it }
            }
        if (hasLegacyLooseFiles(dir)) {
            inspectLegacyDir(dir)?.let { entries += it }
        }
        // backups made before this screen live in Orion/backup and stay restorable
        Backup.list(context).forEach { file -> inspectZipFile(file)?.let { entries += it } }
        return entries.sortedWith(compareByDescending<BackupEntry> { it.summary.created }.thenBy { it.name.lowercase(Locale.ROOT) })
    }

    /** Inspects any local `.zip` backup file on disk. */
    fun inspectZipFile(file: File, isExternal: Boolean = false): BackupEntry? {
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching {
            ZipFile(file).use { zip ->
                val metaEntry = zip.getEntry(META_FILE)
                val meta = metaEntry?.let { entry ->
                    zip.getInputStream(entry).use { ins -> runCatching { JSONObject(ins.bufferedReader().readText()) }.getOrNull() }
                }
                val entryNames = LinkedHashSet<String>()
                val all = zip.entries
                while (all.hasMoreElements()) {
                    val e = all.nextElement()
                    if (!e.isDirectory) entryNames += e.name
                }
                val recognized = meta != null || LEGACY_LOOSE_FILES.any { it != META_FILE && it in entryNames }
                if (!recognized) return@runCatching oldFormatEntry(file, isExternal)

                val innerBackupSummary = zip.getEntry(BACKUP_FILE)?.let { entry ->
                    runCatching { zip.getInputStream(entry).use { Backup.summary(Backup.read(it)) } }.getOrNull()
                }
                val accountsJson = zip.getEntry(ACCOUNTS_FILE)?.let { entry ->
                    zip.getInputStream(entry).use { ins -> runCatching { JSONObject(ins.bufferedReader().readText()) }.getOrNull() }
                }
                val defaultName = file.nameWithoutExtension.ifBlank { file.name }
                buildEntryFromArchive(
                    id = file.absolutePath,
                    name = defaultName,
                    file = file,
                    legacyDir = null,
                    isExternal = isExternal,
                    meta = meta,
                    hasEntry = { it in entryNames },
                    sizeBytes = file.length(),
                    fallbackTime = file.lastModified(),
                    zipSummary = innerBackupSummary,
                    accountsJson = accountsJson,
                )
            }
        }.getOrNull()
    }

    /** A [Backup] zip used directly: library, container settings, preferences and controls. */
    private fun oldFormatEntry(file: File, isExternal: Boolean): BackupEntry? {
        val old = Backup.summaryOf(file) ?: return null
        val items = listOf(
            BackupItem(ITEM_SETTINGS_PREFS, Category.SETTINGS, "App & Wine preferences", "Orion settings & playtime"),
            BackupItem(ITEM_SETTINGS_LIBRARY, Category.SETTINGS, "Containers, games & collections", "${old.containers} containers · ${old.games} games"),
            BackupItem(ITEM_SETTINGS_CONTROLS, Category.SETTINGS, "Control profiles", "On-screen & gamepad profiles"),
        )
        val summary = Summary(old.created, old.appVersion, old.containers, old.games, file.length(), setOf(Category.SETTINGS), emptyList())
        return BackupEntry(file.absolutePath, file.nameWithoutExtension, file, null, isExternal, summary, items)
    }

    /** Resolves or stages an externally picked `.zip` [Uri] so it can be inspected and restored cleanly. */
    fun stagePickedUri(context: Context, uri: Uri): BackupEntry? {
        val app = context.applicationContext
        val rawPath = runCatching { FileUtils.getFilePathFromUri(app, uri) }.getOrNull()
        if (!rawPath.isNullOrBlank()) {
            val direct = File(rawPath)
            if (direct.isFile && direct.canRead()) {
                inspectZipFile(direct, isExternal = true)?.let { return it }
            }
        }
        val cacheTarget = File(app.cacheDir, PICKED_CACHE_NAME)
        val cachePart = File(app.cacheDir, "$PICKED_CACHE_NAME.part")
        SafeFiles.delete(cachePart)
        SafeFiles.delete(cacheTarget)
        val copied = runCatching {
            val stream = app.contentResolver.openInputStream(uri) ?: return null
            stream.use { input ->
                val buf = ByteArray(IO_BUF)
                val first = input.read(buf)
                if (first < 4 || buf[0] != 'P'.code.toByte() || buf[1] != 'K'.code.toByte()) {
                    return null
                }
                BufferedOutputStream(FileOutputStream(cachePart), IO_BUF).use { out ->
                    out.write(buf, 0, first)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                }
            }
            if (!cachePart.renameTo(cacheTarget)) {
                cachePart.copyTo(cacheTarget, overwrite = true)
                cachePart.delete()
            }
            true
        }.getOrElse {
            SafeFiles.delete(cachePart)
            SafeFiles.delete(cacheTarget)
            return null
        }
        if (!copied) return null
        val display = resolveDisplayNameFromUri(app, uri)?.let(::sanitizeBackupName)?.ifBlank { null }
        val entry = inspectZipFile(cacheTarget, isExternal = true)
        if (entry == null) {
            SafeFiles.delete(cacheTarget)
            return null
        }
        return if (display != null) entry.copy(name = display) else entry
    }

    fun clearPickedCache(context: Context) {
        val cache = context.applicationContext.cacheDir
        SafeFiles.delete(File(cache, PICKED_CACHE_NAME))
        SafeFiles.delete(File(cache, "$PICKED_CACHE_NAME.part"))
    }

    private fun resolveDisplayNameFromUri(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    private fun hasLegacyLooseFiles(dir: File): Boolean =
        LEGACY_LOOSE_FILES.any { File(dir, it).isFile }

    private fun inspectLegacyDir(dir: File): BackupEntry? {
        val meta = File(dir, META_FILE).takeIf { it.isFile }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }
        val accountsJson = File(dir, ACCOUNTS_FILE).takeIf { it.isFile }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }
        val zipSummary = File(dir, BACKUP_FILE).takeIf { it.isFile }?.let { f ->
            runCatching { f.inputStream().use { Backup.summary(Backup.read(it)) } }.getOrNull()
        }
        val sizeBytes = LEGACY_LOOSE_FILES.map { File(dir, it) }.filter { it.isFile }.sumOf { it.length() }
        return buildEntryFromArchive(
            id = "legacy:${dir.absolutePath}",
            name = "Legacy SetupBackup",
            file = null,
            legacyDir = dir,
            isExternal = false,
            meta = meta,
            hasEntry = { File(dir, it).isFile },
            sizeBytes = sizeBytes,
            fallbackTime = File(dir, META_FILE).takeIf { it.isFile }?.lastModified() ?: dir.lastModified(),
            zipSummary = zipSummary,
            accountsJson = accountsJson,
        )
    }

    private fun buildEntryFromArchive(
        id: String,
        name: String,
        file: File?,
        legacyDir: File?,
        isExternal: Boolean,
        meta: JSONObject?,
        hasEntry: (String) -> Boolean,
        sizeBytes: Long,
        fallbackTime: Long,
        zipSummary: Backup.Summary?,
        accountsJson: JSONObject?,
    ): BackupEntry {
        val available = LinkedHashSet<Category>()
        val items = ArrayList<BackupItem>()
        val metaItems = parseMetaItems(meta)

        if (metaItems.isNotEmpty()) {
            for (item in metaItems) {
                items += item
                available += item.category
            }
        } else {
            // Backwards compatibility for pre-itemized backups (format <= 3) or raw subsets
            if (hasEntry(BACKUP_FILE) || meta?.optJSONObject("prefs") != null || hasEntry(EXTRAS_ARCHIVE)) {
                available += Category.SETTINGS
                if (meta?.optJSONObject("prefs") != null) {
                    items += BackupItem(ITEM_SETTINGS_PREFS, Category.SETTINGS, "App & Wine preferences", "Orion settings, setup & playtime")
                }
                val contCount = meta?.optJSONArray("containersFull")?.length() ?: zipSummary?.containers ?: 0
                val gameCount = zipSummary?.games ?: 0
                if (hasEntry(BACKUP_FILE) || contCount > 0) {
                    items += BackupItem(
                        ITEM_SETTINGS_LIBRARY,
                        Category.SETTINGS,
                        "Containers, games & collections",
                        "$contCount containers · $gameCount games",
                    )
                    items += BackupItem(ITEM_SETTINGS_CONTROLS, Category.SETTINGS, "Control profiles", "On-screen & gamepad profiles")
                }
                if (hasEntry(EXTRAS_ARCHIVE)) {
                    items += BackupItem(ITEM_SETTINGS_EXTRAS, Category.SETTINGS, "SoundFonts & theme wallpaper", "Custom instruments & background")
                }
            }
            if (hasEntry(IMAGEFS_ARCHIVE) || hasEntry(CONTENTS_ARCHIVE) || hasEntry(PACKS_ARCHIVE) || hasEntry(MANIFEST_ARCHIVE)) {
                available += Category.SYSTEM
                if (hasEntry(IMAGEFS_ARCHIVE)) items += BackupItem(ITEM_SYSTEM_IMAGEFS, Category.SYSTEM, "Linux system files (ImageFs)", "Core Linux environment")
                if (hasEntry(CONTENTS_ARCHIVE)) {
                    items += BackupItem(ITEM_SYSTEM_WINE_LEGACY, Category.SYSTEM, "Proton & Wine builds", "Installed Wine/Proton runtimes")
                    items += BackupItem(ITEM_SYSTEM_LAYERS, Category.SYSTEM, "DXVK, VKD3D, Box64 & FEXCore", "Direct3D & CPU translation layers")
                    items += BackupItem(ITEM_SYSTEM_DRIVERS, Category.SYSTEM, "Graphics drivers", "Installed Turnip / Adrenotools drivers")
                }
                if (hasEntry(PACKS_ARCHIVE) || hasEntry(MANIFEST_ARCHIVE)) {
                    items += BackupItem(ITEM_SYSTEM_PACKS, Category.SYSTEM, "Cached packages & manifests", "Setup downloads")
                }
            }
            val storePrefs = meta?.optJSONObject("storePrefs")
            if (hasEntry(ACCOUNTS_FILE) || hasEntry(STORES_ARCHIVE) || storePrefs != null) {
                if (accountsJson?.has("steam") == true || storePrefs?.has("steam") == true) {
                    available += Category.ACCOUNTS
                    val user = accountsJson?.optJSONObject("steam")?.optString("name").orEmpty()
                    items += BackupItem(ITEM_ACCOUNTS_STEAM, Category.ACCOUNTS, "Steam", if (user.isNotEmpty()) "Account: $user" else "Library & prefs")
                }
                if (accountsJson?.has("gog") == true || storePrefs?.has("gog") == true) {
                    available += Category.ACCOUNTS
                    items += BackupItem(ITEM_ACCOUNTS_GOG, Category.ACCOUNTS, "GOG", "Signed-in account & library")
                }
                if (accountsJson?.has("epic") == true || storePrefs?.has("epic") == true) {
                    available += Category.ACCOUNTS
                    items += BackupItem(ITEM_ACCOUNTS_EPIC, Category.ACCOUNTS, "Epic Games", "Signed-in account & library")
                }
                if (items.none { it.category == Category.ACCOUNTS } && hasEntry(STORES_ARCHIVE)) {
                    available += Category.ACCOUNTS
                    items += BackupItem(ITEM_ACCOUNTS_STEAM, Category.ACCOUNTS, "Steam", "Store data")
                    items += BackupItem(ITEM_ACCOUNTS_GOG, Category.ACCOUNTS, "GOG", "Store data")
                    items += BackupItem(ITEM_ACCOUNTS_EPIC, Category.ACCOUNTS, "Epic Games", "Store data")
                }
            }
            if (hasEntry(SAVES_ARCHIVE)) {
                available += Category.SAVES
                items += BackupItem(ITEM_SAVES_BACKUPS, Category.SAVES, "Orion save backups", "Saved game archives")
                items += BackupItem(ITEM_SAVES_CLOUD, Category.SAVES, "Store cloud save state", "Steam, GOG & Epic cloud sync")
                val saveContainers = meta?.optJSONObject("saveContainers")
                if (saveContainers != null && saveContainers.length() > 0) {
                    for (key in saveContainers.keys()) {
                        val cName = saveContainers.optString(key).ifBlank { "Container $key" }
                        items += BackupItem("$ITEM_SAVES_CONTAINER_PREFIX$key", Category.SAVES, "$cName user saves", "Windows user save folders")
                    }
                } else {
                    items += BackupItem(ITEM_SAVES_CONTAINERS_LEGACY, Category.SAVES, "Container user saves", "Windows user save folders")
                }
            }
        }

        val accounts = ArrayList<String>().apply {
            if (items.any { it.id == ITEM_ACCOUNTS_STEAM } || accountsJson?.has("steam") == true) add("Steam")
            if (items.any { it.id == ITEM_ACCOUNTS_GOG } || accountsJson?.has("gog") == true) add("GOG")
            if (items.any { it.id == ITEM_ACCOUNTS_EPIC } || accountsJson?.has("epic") == true) add("Epic")
            if (items.any { it.id == ITEM_ACCOUNTS_ITCH } || accountsJson?.has("itch") == true) add("itch.io")
        }

        val created = meta?.optLong("created")?.takeIf { it > 0L }
            ?: zipSummary?.created
            ?: fallbackTime
        val appVersion = meta?.optString("app").orEmpty().ifEmpty { zipSummary?.appVersion.orEmpty() }
        val containers = meta?.optJSONArray("containersFull")?.length() ?: zipSummary?.containers ?: 0
        val games = zipSummary?.games ?: 0

        val summary = Summary(created, appVersion, containers, games, sizeBytes, available, accounts)
        return BackupEntry(id, name, file, legacyDir, isExternal, summary, items)
    }

    private fun parseMetaItems(meta: JSONObject?): List<BackupItem> {
        val arr = meta?.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<BackupItem>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id")
            val cat = Category.entries.firstOrNull { it.key == obj.optString("category") } ?: continue
            val title = obj.optString("title")
            val detail = obj.optString("detail")
            if (id.isNotEmpty() && title.isNotEmpty()) {
                out += BackupItem(id, cat, title, detail, available = obj.optBoolean("available", true))
            }
        }
        return out
    }

    /** Inspects what is currently installed/configured on the device so Backup expand lists show real items. */
    fun inspectLiveItems(context: Context): List<BackupItem> {
        val app = context.applicationContext
        val items = ArrayList<BackupItem>()

        // 1. Settings, library & controls
        val containers = runCatching { ContainerManager(app).containers }.getOrDefault(emptyList())
        val gameCount = File(app.filesDir, "library").listFiles { f -> f.isDirectory }?.size ?: 0
        val profileCount = File(app.filesDir, "profiles").listFiles { f -> f.isFile }?.size ?: 0
        val soundFontCount = MidiManager.getSoundFontDir(app).listFiles { f -> f.isFile }?.size ?: 0
        val hasWallpaper = WineThemeManager.getUserWallpaperFile(app).isFile

        items += BackupItem(ITEM_SETTINGS_PREFS, Category.SETTINGS, "App & Wine preferences", "General settings, downloads, setup & playtime")
        items += BackupItem(
            ITEM_SETTINGS_LIBRARY,
            Category.SETTINGS,
            "Containers, games & collections",
            if (containers.isEmpty() && gameCount == 0) "No containers or games yet" else "${containers.size} containers · $gameCount games",
            available = containers.isNotEmpty() || gameCount > 0 || File(app.filesDir, "collections.json").isFile,
        )
        items += BackupItem(
            ITEM_SETTINGS_CONTROLS,
            Category.SETTINGS,
            "Control profiles",
            if (profileCount == 0) "No custom profiles" else "$profileCount control profile(s)",
            available = profileCount > 0,
        )
        items += BackupItem(
            ITEM_SETTINGS_EXTRAS,
            Category.SETTINGS,
            "SoundFonts & theme wallpaper",
            buildList {
                if (soundFontCount > 0) add("$soundFontCount soundfont(s)")
                if (hasWallpaper) add("custom wallpaper")
            }.joinToString(" · ").ifEmpty { "None added" },
            available = soundFontCount > 0 || hasWallpaper,
        )

        // 2. System files & Proton / Wine
        val imageFs = ImageFs.find(app)
        items += BackupItem(
            ITEM_SYSTEM_IMAGEFS,
            Category.SYSTEM,
            "Linux system files (ImageFs)",
            if (imageFs.isValid) "Base Linux root filesystem" else "Not installed yet",
            available = imageFs.isValid,
        )

        val contentsDir = ContentsManager.getContentDir(app)
        val wineBuilds = ArrayList<Pair<String, String>>() // relPath ("Proton/proton-11"), label
        for (typeName in listOf(ContentProfile.ContentType.CONTENT_TYPE_PROTON.toString(), ContentProfile.ContentType.CONTENT_TYPE_WINE.toString())) {
            val typeDir = File(contentsDir, typeName)
            typeDir.listFiles { f -> f.isDirectory }.orEmpty().sortedBy { it.name.lowercase(Locale.ROOT) }.forEach { buildDir ->
                wineBuilds += ("$typeName/${buildDir.name}" to "$typeName · ${buildDir.name}")
            }
        }
        if (wineBuilds.isEmpty()) {
            items += BackupItem(ITEM_SYSTEM_WINE_LEGACY, Category.SYSTEM, "Proton & Wine builds", "None downloaded yet", available = false)
        } else {
            for ((rel, label) in wineBuilds) {
                items += BackupItem("$ITEM_SYSTEM_WINE_PREFIX$rel", Category.SYSTEM, label, "Wine/Proton runtime package")
            }
        }

        val installedLayers = LAYER_CONTENT_TYPES.mapNotNull { typeName ->
            val count = File(contentsDir, typeName).listFiles { f -> f.isDirectory }?.size ?: 0
            if (count > 0) "$typeName ($count)" else null
        }
        items += BackupItem(
            ITEM_SYSTEM_LAYERS,
            Category.SYSTEM,
            "DXVK, VKD3D, Box64 & FEXCore",
            if (installedLayers.isEmpty()) "None installed" else installedLayers.joinToString(", "),
            available = installedLayers.isNotEmpty(),
        )

        val driverNames = AdrenotoolsManager(app).enumarateInstalledDrivers()
        items += BackupItem(
            ITEM_SYSTEM_DRIVERS,
            Category.SYSTEM,
            "Graphics drivers",
            if (driverNames.isEmpty()) "No custom drivers installed" else "${driverNames.size} installed (${driverNames.take(2).joinToString(", ")})",
            available = driverNames.isNotEmpty(),
        )

        val packCount = Packs.folder(app).listFiles { f -> f.isFile && f.name != "index.json" }?.size ?: 0
        val hasManifest = File(app.filesDir, "manifest").listFiles()?.isNotEmpty() == true
        items += BackupItem(
            ITEM_SYSTEM_PACKS,
            Category.SYSTEM,
            "Cached packages & manifests",
            if (packCount == 0 && !hasManifest) "No cached setup downloads" else "$packCount cached package(s)",
            available = packCount > 0 || hasManifest,
        )

        // 3. Store logins & libraries
        val steamAcct = SteamAccount(app).read()
        val hasSteamDir = File(app.filesDir, "steam").listFiles()?.isNotEmpty() == true
        items += BackupItem(
            ITEM_ACCOUNTS_STEAM,
            Category.ACCOUNTS,
            "Steam",
            when {
                steamAcct != null -> "Signed in as ${steamAcct.name}"
                hasSteamDir -> "Cached library data"
                else -> "Not signed in"
            },
            available = steamAcct != null || hasSteamDir,
        )

        val gogAcct = GogAccount(app).read()
        val hasGogDir = File(app.filesDir, "gog").listFiles()?.isNotEmpty() == true
        items += BackupItem(
            ITEM_ACCOUNTS_GOG,
            Category.ACCOUNTS,
            "GOG",
            when {
                gogAcct != null -> "Signed in"
                hasGogDir -> "Cached library data"
                else -> "Not signed in"
            },
            available = gogAcct != null || hasGogDir,
        )

        val epicAcct = EpicAccount(app).read()
        val hasEpicDir = File(app.filesDir, "epic").listFiles()?.isNotEmpty() == true
        items += BackupItem(
            ITEM_ACCOUNTS_EPIC,
            Category.ACCOUNTS,
            "Epic Games",
            when {
                epicAcct != null -> "Signed in"
                hasEpicDir -> "Cached library data"
                else -> "Not signed in"
            },
            available = epicAcct != null || hasEpicDir,
        )

        val itchName = ItchAccount(app).name()
        val hasItchDir = File(app.filesDir, "itch").listFiles()?.isNotEmpty() == true
        items += BackupItem(
            ITEM_ACCOUNTS_ITCH,
            Category.ACCOUNTS,
            "itch.io",
            when {
                itchName != null -> "Signed in as $itchName"
                hasItchDir -> "Cached library data"
                else -> "Not signed in"
            },
            available = itchName != null || hasItchDir,
        )

        // 4. Game saves & cloud state
        val saveBackupsCount = File(app.filesDir, "saves").listFiles()?.size ?: 0
        items += BackupItem(
            ITEM_SAVES_BACKUPS,
            Category.SAVES,
            "Orion save backups",
            if (saveBackupsCount == 0) "No save backups yet" else "$saveBackupsCount backed-up game folder(s)",
            available = saveBackupsCount > 0,
        )
        val cloudStores = listOf("steam", "gog", "epic").filter {
            File(app.filesDir, "$it/cloud").listFiles()?.isNotEmpty() == true
        }
        items += BackupItem(
            ITEM_SAVES_CLOUD,
            Category.SAVES,
            "Store cloud save state",
            if (cloudStores.isEmpty()) "No cloud save metadata" else cloudStores.joinToString(", ") { it.replaceFirstChar(Char::uppercase) },
            available = cloudStores.isNotEmpty(),
        )
        for (c in containers) {
            val usersDir = File(c.rootDir, ".wine/drive_c/users")
            items += BackupItem(
                "$ITEM_SAVES_CONTAINER_PREFIX${c.id}",
                Category.SAVES,
                "${c.name} user saves",
                if (usersDir.isDirectory) "Windows user save folders" else "Container prefix not initialized yet",
                available = usersDir.isDirectory,
            )
        }

        return items
    }

    fun renameBackup(context: Context, entry: BackupEntry, newName: String): BackupEntry {
        val file = entry.file ?: throw IOException("Only saved .zip backups can be renamed")
        if (entry.isExternal) throw IOException("Copy or move external files from your file manager")
        val sanitized = sanitizeBackupName(newName)
        if (sanitized.isEmpty()) throw IOException("Enter a valid backup name")
        val target = File(file.parentFile ?: folder(context), "$sanitized.zip")
        if (target.absolutePath == file.absolutePath) return entry
        if (target.exists()) throw IOException("A backup named ${target.name} already exists")
        if (!file.renameTo(target)) throw IOException("Could not rename backup")
        return inspectZipFile(target, isExternal = false) ?: entry.copy(id = target.absolutePath, name = sanitized, file = target)
    }

    fun deleteBackup(context: Context, entry: BackupEntry? = null) {
        val dir = folder(context)
        if (entry == null) {
            deleteEntries(listBackups(context), dir)
            return
        }
        deleteEntries(listOf(entry), dir)
    }

    fun deleteBackups(context: Context, entries: Collection<BackupEntry>) {
        deleteEntries(entries, folder(context))
    }

    internal fun deleteEntries(entries: Collection<BackupEntry>, legacyFallbackDir: File? = null) {
        for (entry in entries) {
            if (entry.isExternal) continue
            if (entry.file != null && entry.file.isFile) {
                entry.file.delete()
            } else {
                val legacy = entry.legacyDir ?: legacyFallbackDir
                if (legacy != null) {
                    for (name in LEGACY_LOOSE_FILES) {
                        File(legacy, name).takeIf { it.exists() }?.delete()
                    }
                }
            }
        }
    }

    // ---- Tar / Zstd / Zip helpers (preserving symlinks & POSIX modes cleanly across /sdcard boundaries) ----

    internal fun packDirectory(
        srcDir: File,
        destFile: File,
        compressZstd: Boolean,
        excludeTopLevel: Set<String> = emptySet(),
        shouldExclude: (relPath: String, file: File, isSymlink: Boolean) -> Boolean = { _, _, _ -> false },
    ): Int {
        if (!srcDir.isDirectory) return 0
        destFile.parentFile?.mkdirs()
        val part = File(destFile.path + ".part")
        var count = 0
        try {
            val rawOut = BufferedOutputStream(FileOutputStream(part), IO_BUF)
            val stream: OutputStream = if (compressZstd) ZstdCompressorOutputStream(rawOut, 1) else rawOut
            TarArchiveOutputStream(stream).use { tar ->
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
                val children = srcDir.listFiles().orEmpty().sortedBy { it.name }
                for (child in children) {
                    if (child.name in excludeTopLevel) continue
                    count += writeTarNode(tar, child, child.name, ByteArray(IO_BUF), shouldExclude)
                }
                tar.finish()
            }
            if (destFile.exists()) destFile.delete()
            if (!part.renameTo(destFile)) throw IOException("Could not save ${destFile.name}")
            return count
        } catch (t: Throwable) {
            part.delete()
            throw t
        }
    }

    private fun writeTarNode(
        tar: TarArchiveOutputStream,
        file: File,
        relPath: String,
        buf: ByteArray,
        shouldExclude: (relPath: String, file: File, isSymlink: Boolean) -> Boolean,
    ): Int {
        val path = file.toPath()
        val isSym = Files.isSymbolicLink(path)
        if (shouldExclude(relPath, file, isSym)) return 0
        if (isSym) {
            val target = Files.readSymbolicLink(path).toString()
            val entry = TarArchiveEntry(relPath, TarConstants.LF_SYMLINK).apply { linkName = target }
            tar.putArchiveEntry(entry)
            tar.closeArchiveEntry()
            return 1
        }
        if (file.isDirectory) {
            val dirPath = if (relPath.endsWith('/')) relPath else "$relPath/"
            val entry = TarArchiveEntry(file, dirPath).apply {
                val m = readPosixMode(file)
                if (m != 0) mode = m
            }
            tar.putArchiveEntry(entry)
            tar.closeArchiveEntry()
            var n = 0
            for (child in file.listFiles().orEmpty().sortedBy { it.name }) {
                n += writeTarNode(tar, child, dirPath + child.name, buf, shouldExclude)
            }
            return n
        }
        if (file.isFile) {
            val entry = TarArchiveEntry(file, relPath).apply {
                val m = readPosixMode(file)
                if (m != 0) mode = m
            }
            tar.putArchiveEntry(entry)
            FileInputStream(file).use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    tar.write(buf, 0, read)
                }
            }
            tar.closeArchiveEntry()
            return 1
        }
        return 0
    }

    internal fun unpackDirectory(
        archiveFile: File,
        destDir: File,
        compressedZstd: Boolean,
        minFileMode: Int = 0x180,
        minDirMode: Int = 0x1C0,
        shouldInclude: (relPath: String) -> Boolean = { true },
    ): Int {
        if (!archiveFile.isFile) return 0
        return FileInputStream(archiveFile).use { fis ->
            unpackDirectoryFromStream(fis, destDir, compressedZstd, minFileMode, minDirMode, shouldInclude)
        }
    }

    internal fun unpackDirectoryFromStream(
        input: InputStream,
        destDir: File,
        compressedZstd: Boolean,
        minFileMode: Int = 0x180,
        minDirMode: Int = 0x1C0,
        shouldInclude: (relPath: String) -> Boolean = { true },
    ): Int {
        destDir.mkdirs()
        val destCanonical = destDir.canonicalFile
        val destPrefix = destCanonical.path + File.separator
        val dirModes = ArrayList<Pair<File, Int>>()
        var count = 0
        val buf = ByteArray(IO_BUF)

        val rawIn = BufferedInputStream(input, IO_BUF)
        val stream: InputStream = if (compressedZstd) ZstdCompressorInputStream(rawIn) else rawIn
        TarArchiveInputStream(stream).use { tar ->
            while (true) {
                val entry = tar.nextEntry as? TarArchiveEntry ?: break
                if (!tar.canReadEntryData(entry)) continue
                val cleanName = entry.name.trimEnd('/')
                if (cleanName.isEmpty()) continue
                if (!Backup.safeName(cleanName)) throw IOException("Unsafe archive entry: ${entry.name}")
                if (!shouldInclude(cleanName)) continue
                val target = File(destCanonical, cleanName)
                val targetCanonical = target.canonicalFile
                if (targetCanonical.path != destCanonical.path && !targetCanonical.path.startsWith(destPrefix)) {
                    throw IOException("Entry escapes destination: ${entry.name}")
                }
                if (entry.isDirectory) {
                    if (Files.isSymbolicLink(target.toPath())) target.delete()
                    target.mkdirs()
                    val dirMode = ((entry.mode and 0x1FF).takeIf { it != 0 } ?: 0x1ED) or minDirMode
                    applyPosixMode(target, dirMode)
                    dirModes.add(target to dirMode)
                } else if (entry.isSymbolicLink) {
                    target.parentFile?.mkdirs()
                    deleteNode(target)
                    createSymlink(entry.linkName, target)
                    count++
                } else {
                    target.parentFile?.mkdirs()
                    deleteNode(target)
                    FileOutputStream(target).use { out ->
                        while (true) {
                            val read = tar.read(buf)
                            if (read < 0) break
                            out.write(buf, 0, read)
                        }
                    }
                    val mode = (entry.mode and 0x1FF).takeIf { it != 0 } ?: 0x1ED
                    applyPosixMode(target, mode or minFileMode)
                    count++
                }
            }
        }
        for ((dir, mode) in dirModes.asReversed()) {
            applyPosixMode(dir, mode or minDirMode)
        }
        return count
    }

    internal data class ZipPayload(val name: String, val file: File, val stored: Boolean)

    internal fun writePortableZip(
        destFile: File,
        metaJsonBytes: ByteArray,
        payloads: List<ZipPayload>,
        onProgress: (written: Long, total: Long) -> Unit = { _, _ -> },
    ) {
        destFile.parentFile?.mkdirs()
        val part = File(destFile.path + ".part")
        val totalBytes = metaJsonBytes.size.toLong() + payloads.sumOf { it.file.length() }
        var writtenBytes = 0L
        val buf = ByteArray(IO_BUF)
        try {
            ZipArchiveOutputStream(BufferedOutputStream(FileOutputStream(part), IO_BUF)).use { zip ->
                zip.setUseZip64(Zip64Mode.AsNeeded)
                zip.setUseLanguageEncodingFlag(true)
                zip.setFallbackToUTF8(true)

                // Always place setup-meta.json first for O(1) inspection even over streams
                val metaEntry = ZipArchiveEntry(META_FILE).apply {
                    method = ZipArchiveOutputStream.DEFLATED
                }
                zip.setLevel(6)
                zip.putArchiveEntry(metaEntry)
                zip.write(metaJsonBytes)
                zip.closeArchiveEntry()
                writtenBytes += metaJsonBytes.size
                onProgress(writtenBytes, totalBytes.coerceAtLeast(1L))

                for (payload in payloads) {
                    if (!payload.file.isFile) continue
                    val entry = ZipArchiveEntry(payload.name)
                    if (payload.stored) {
                        val size = payload.file.length()
                        val crc = computeCrc32(payload.file)
                        entry.method = ZipArchiveOutputStream.STORED
                        entry.size = size
                        entry.crc = crc
                    } else {
                        entry.method = ZipArchiveOutputStream.DEFLATED
                    }
                    zip.putArchiveEntry(entry)
                    FileInputStream(payload.file).use { input ->
                        while (true) {
                            val read = input.read(buf)
                            if (read < 0) break
                            zip.write(buf, 0, read)
                            writtenBytes += read
                            onProgress(writtenBytes, totalBytes.coerceAtLeast(1L))
                        }
                    }
                    zip.closeArchiveEntry()
                }
                zip.finish()
            }
            if (destFile.exists()) destFile.delete()
            if (!part.renameTo(destFile)) throw IOException("Could not save ${destFile.name}")
        } catch (t: Throwable) {
            part.delete()
            throw t
        }
    }

    private fun computeCrc32(file: File): Long {
        val crc = CRC32()
        val buf = ByteArray(IO_BUF)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                crc.update(buf, 0, read)
            }
        }
        return crc.value
    }

    private fun deleteNode(file: File) {
        val path = file.toPath()
        if (Files.isSymbolicLink(path) || file.isFile) {
            file.delete()
        } else if (file.isDirectory) {
            SafeFiles.delete(file)
        }
    }

    private fun createSymlink(target: String, linkFile: File) {
        try {
            val linkPath = linkFile.toPath()
            Files.createSymbolicLink(linkPath, linkPath.fileSystem.getPath(target))
        } catch (_: Throwable) {
            Os.symlink(target, linkFile.path)
        }
    }

    private fun readPosixMode(file: File): Int = runCatching {
        val path = file.toPath()
        val perms = Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS)
        var mode = 0
        if (PosixFilePermission.OWNER_READ in perms) mode = mode or 0x100
        if (PosixFilePermission.OWNER_WRITE in perms) mode = mode or 0x080
        if (PosixFilePermission.OWNER_EXECUTE in perms) mode = mode or 0x040
        if (PosixFilePermission.GROUP_READ in perms) mode = mode or 0x020
        if (PosixFilePermission.GROUP_WRITE in perms) mode = mode or 0x010
        if (PosixFilePermission.GROUP_EXECUTE in perms) mode = mode or 0x008
        if (PosixFilePermission.OTHERS_READ in perms) mode = mode or 0x004
        if (PosixFilePermission.OTHERS_WRITE in perms) mode = mode or 0x002
        if (PosixFilePermission.OTHERS_EXECUTE in perms) mode = mode or 0x001
        mode
    }.getOrElse {
        runCatching { Os.lstat(file.path).st_mode and 0x1FF }.getOrDefault(0)
    }

    private fun applyPosixMode(file: File, mode: Int) {
        val clean = mode and 0x1FF
        val applied = runCatching {
            val perms = HashSet<PosixFilePermission>()
            if (clean and 0x100 != 0) perms.add(PosixFilePermission.OWNER_READ)
            if (clean and 0x080 != 0) perms.add(PosixFilePermission.OWNER_WRITE)
            if (clean and 0x040 != 0) perms.add(PosixFilePermission.OWNER_EXECUTE)
            if (clean and 0x020 != 0) perms.add(PosixFilePermission.GROUP_READ)
            if (clean and 0x010 != 0) perms.add(PosixFilePermission.GROUP_WRITE)
            if (clean and 0x008 != 0) perms.add(PosixFilePermission.GROUP_EXECUTE)
            if (clean and 0x004 != 0) perms.add(PosixFilePermission.OTHERS_READ)
            if (clean and 0x002 != 0) perms.add(PosixFilePermission.OTHERS_WRITE)
            if (clean and 0x001 != 0) perms.add(PosixFilePermission.OTHERS_EXECUTE)
            Files.setPosixFilePermissions(file.toPath(), perms)
        }.isSuccess
        if (!applied) {
            runCatching { Os.chmod(file.path, clean) }
        }
    }

    internal fun shouldExcludeImageFsEntry(relPath: String, isSymlink: Boolean): Boolean {
        val norm = relPath.trimEnd('/')
        if (norm.startsWith("tmp/") || norm.startsWith("usr/tmp/") || norm.startsWith("dev/")) return true
        if (!isSymlink && norm in APK_MANAGED_IMAGEFS_LIBS) return true
        return false
    }

    internal fun shouldExcludeStoreEntry(relPath: String, isDirectory: Boolean, isSymlink: Boolean): Boolean {
        if (isSymlink) return false
        val norm = relPath.trimEnd('/')
        if (norm == "steam/cloud" || norm == "gog/cloud" || norm == "epic/cloud") return true
        if (norm == "gog/games" || norm == "epic/games" || norm == "itch/games" || norm == "itch/queue.json") return true
        if (norm.startsWith("steam/client/steamapps/common/") && isDirectory) return true
        if (norm == "steam/client/logs" || norm == "steam/client/dumps") return true
        return false
    }

    internal fun shouldExcludeSaveEntry(relPath: String, file: File, isSymlink: Boolean): Boolean {
        if (isSymlink) return false
        if (file.isDirectory && file.name in SAVE_CACHE_DIRS) return true
        val lower = relPath.lowercase()
        if (lower.endsWith(".desktop") || lower.endsWith(".lnk")) return true
        return false
    }

    /** Matches a `contents/` relative path against granular system selection IDs. */
    internal fun shouldIncludeContentPath(relPath: String, selectedIds: Set<String>): Boolean {
        val norm = relPath.trimEnd('/')
        if (norm.isEmpty()) return false
        val parts = norm.split('/')
        val top = parts[0]
        if (top in WINE_CONTENT_TYPES) {
            if (ITEM_SYSTEM_WINE_LEGACY in selectedIds) return true
            val selectedBuilds = selectedIds.filter { it.startsWith(ITEM_SYSTEM_WINE_PREFIX) }
                .map { it.removePrefix(ITEM_SYSTEM_WINE_PREFIX) }
            if (selectedBuilds.isEmpty()) return false
            if (parts.size == 1) return selectedBuilds.any { it.startsWith("$top/") }
            return "$top/${parts[1]}" in selectedBuilds
        }
        if (top == "adrenotools") {
            return ITEM_SYSTEM_DRIVERS in selectedIds
        }
        if (top in LAYER_CONTENT_TYPES) {
            return ITEM_SYSTEM_LAYERS in selectedIds
        }
        return ITEM_SYSTEM_LAYERS in selectedIds
    }

    /** Filters [Backup.snapshot] entries map according to granular Settings/Accounts selections. */
    internal fun filterBackupZipEntries(
        rawEntries: Map<String, ByteArray>,
        includeLibrary: Boolean,
        includeControls: Boolean,
        includePrefs: Boolean,
    ): LinkedHashMap<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        for ((name, bytes) in rawEntries) {
            when {
                name == "manifest.json" -> continue
                name.startsWith("containers/") || name.startsWith("library/") -> if (includeLibrary) out[name] = bytes
                name.startsWith("profiles/") -> if (includeControls) out[name] = bytes
                name == "settings/steam.json" || name == "settings/gog.json" || name == "settings/epic.json" -> {
                    // Store prefs belong under ACCOUNTS (`meta.storePrefs`), never leak into generic settings zip
                }
                name.startsWith("settings/") -> if (includePrefs) out[name] = bytes
            }
        }
        val origManifest = rawEntries["manifest.json"]?.let { runCatching { JSONObject(String(it)) }.getOrNull() } ?: JSONObject()
        val manifest = JSONObject().apply {
            put("format", origManifest.optInt("format", Backup.FORMAT))
            put("created", origManifest.optLong("created", System.currentTimeMillis()))
            put("app", origManifest.optString("app"))
            put("containers", if (includeLibrary) origManifest.optJSONArray("containers") ?: JSONArray() else JSONArray())
            put("games", if (includeLibrary) origManifest.optJSONArray("games") ?: JSONArray() else JSONArray())
        }
        out["manifest.json"] = manifest.toString().toByteArray()
        return out
    }

    internal fun resolveEffectiveWine(saved: JSONObject): String =
        saved.optString("wineVersion").ifBlank { WineInfo.MAIN_WINE_VERSION.identifier() }

    internal fun clearExtractionStamps(container: Container) {
        for (key in EXTRACTION_STAMPS) {
            container.putExtra(key, null)
        }
    }

    internal fun clearExtractionStamps(extraData: JSONObject?) {
        if (extraData == null) return
        for (key in EXTRACTION_STAMPS) {
            extraData.remove(key)
        }
    }

    internal fun prepareRestoredContainerJson(
        saved: JSONObject,
        targetId: Int,
        targetName: String,
        installedWine: Set<String>,
    ): Pair<JSONObject, String>? {
        val effectiveWine = resolveEffectiveWine(saved)
        if (effectiveWine !in installedWine) return null
        val copy = JSONObject(saved.toString())
        copy.put("id", targetId)
        if (copy.optString("name").isBlank()) copy.put("name", targetName)
        copy.put("wineVersion", effectiveWine)
        clearExtractionStamps(copy.optJSONObject("extraData"))
        return copy to effectiveWine
    }

    // ---- Export & Import ----

    fun exportAll(
        context: Context,
        categories: Set<Category> = Category.entries.toSet(),
        selectedItems: Set<String>? = null,
        backupName: String? = null,
        now: Long = System.currentTimeMillis(),
        onProgress: (percent: Int, status: String) -> Unit = { _, _ -> },
    ): ExportResult {
        val app = context.applicationContext
        val target = folder(app)
        if (!target.isDirectory && !target.mkdirs()) {
            throw IOException("Cannot write to ${target.path}. Check file access permission.")
        }

        val live = inspectLiveItems(app)
        val wantedIds = if (selectedItems != null) {
            live.map { it.id }.filter { it in selectedItems }.toSet()
        } else {
            live.filter { it.category in categories }.map { it.id }.toSet()
        }
        val activeItems = live.filter { it.id in wantedIds }
        val effectiveCategories = activeItems.map { it.category }.toSet()
        require(activeItems.isNotEmpty()) { "Select at least one item to back up" }

        val stageDir = File(target, ".staging_$now").apply {
            SafeFiles.delete(this)
            mkdirs()
        }
        val payloads = ArrayList<ZipPayload>()

        try {
            val appVersion = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull().orEmpty()
            val itemsJson = JSONArray()
            for (item in activeItems) {
                itemsJson.put(
                    JSONObject()
                        .put("id", item.id)
                        .put("category", item.category.key)
                        .put("title", item.title)
                        .put("detail", item.detail)
                        .put("available", item.available),
                )
            }

            val destZip = resolveZipTarget(target, backupName, now)
            val meta = JSONObject().apply {
                put("format", FORMAT)
                put("name", destZip.nameWithoutExtension)
                put("created", now)
                put("app", appVersion)
                put("baseLevel", ImageFsInstaller.LATEST_VERSION.toInt())
                put("categories", JSONArray(effectiveCategories.map { it.key }))
                put("items", itemsJson)
            }

            // 1. Settings, library, containers & controls
            val includePrefs = ITEM_SETTINGS_PREFS in wantedIds
            val includeLibrary = ITEM_SETTINGS_LIBRARY in wantedIds
            val includeControls = ITEM_SETTINGS_CONTROLS in wantedIds
            val includeExtras = ITEM_SETTINGS_EXTRAS in wantedIds
            if (includePrefs || includeLibrary || includeControls || includeExtras) {
                onProgress(8, "Preparing settings, library & controls…")
                if (includePrefs || includeLibrary || includeControls) {
                    val filteredZipMap = filterBackupZipEntries(
                        Backup.snapshot(app, now),
                        includeLibrary = includeLibrary,
                        includeControls = includeControls,
                        includePrefs = includePrefs,
                    )
                    val backupStageFile = File(stageDir, BACKUP_FILE)
                    backupStageFile.outputStream().use { Backup.write(it, filteredZipMap) }
                    payloads += ZipPayload(BACKUP_FILE, backupStageFile, stored = true)
                }

                val extrasStage = File(stageDir, "extras_tree").apply {
                    SafeFiles.delete(this)
                    mkdirs()
                }
                if (includeLibrary) {
                    val collectionsFile = File(app.filesDir, "collections.json")
                    if (collectionsFile.isFile) collectionsFile.copyTo(File(extrasStage, "collections.json"), overwrite = true)
                }
                if (includeExtras) {
                    val wallpaper = WineThemeManager.getUserWallpaperFile(app)
                    if (wallpaper.isFile) wallpaper.copyTo(File(extrasStage, "user-wallpaper.png"), overwrite = true)
                    val sfDir = MidiManager.getSoundFontDir(app)
                    if (sfDir.isDirectory && sfDir.listFiles()?.isNotEmpty() == true) {
                        sfDir.copyRecursively(File(extrasStage, "soundfonts"), overwrite = true)
                    }
                }
                if (includePrefs) {
                    // the theme's background pictures, which the saved theme points at
                    app.filesDir.listFiles { f -> f.isFile && f.name.startsWith("theme_background_") }.orEmpty()
                        .forEach { it.copyTo(File(extrasStage, "theme/${it.name}"), overwrite = true) }
                    val presets = File(app.filesDir, "theme_presets")
                    if (presets.isDirectory) presets.copyRecursively(File(extrasStage, "theme/theme_presets"), overwrite = true)
                }
                if (extrasStage.listFiles()?.isNotEmpty() == true) {
                    val extrasFile = File(stageDir, EXTRAS_ARCHIVE)
                    packDirectory(extrasStage, extrasFile, compressZstd = false)
                    payloads += ZipPayload(EXTRAS_ARCHIVE, extrasFile, stored = false)
                }

                if (includePrefs) {
                    val prefsObj = JSONObject()
                    for (name in SETTINGS_PREF_FILES) {
                        val p = if (name == "default") PreferenceManager.getDefaultSharedPreferences(app)
                        else app.getSharedPreferences(name, Context.MODE_PRIVATE)
                        val j = Backup.prefsToJson(p.all)
                        if (j.length() > 0) prefsObj.put(name, j)
                    }
                    meta.put("prefs", prefsObj)
                }

                if (includeLibrary) {
                    val containersArr = JSONArray()
                    for (c in ContainerManager(app).containers) {
                        runCatching {
                            val cfg = JSONObject(c.configFile.readText())
                            if (cfg.optString("wineVersion").isBlank()) {
                                cfg.put("wineVersion", c.wineVersion.ifBlank { WineInfo.MAIN_WINE_VERSION.identifier() })
                            }
                            clearExtractionStamps(cfg.optJSONObject("extraData"))
                            containersArr.put(cfg)
                        }
                    }
                    meta.put("containersFull", containersArr)
                }
            }

            // 2. System files, Proton/Wine, drivers & cached packs
            var contentsCount = 0
            var packFiles = 0
            if (ITEM_SYSTEM_IMAGEFS in wantedIds) {
                onProgress(22, "Archiving Linux system files…")
                val imageFs = ImageFs.find(app)
                if (imageFs.isValid) {
                    val imageFsFile = File(stageDir, IMAGEFS_ARCHIVE)
                    packDirectory(
                        imageFs.rootDir,
                        imageFsFile,
                        compressZstd = true,
                        excludeTopLevel = setOf("home"),
                        shouldExclude = { rel, _, sym -> shouldExcludeImageFsEntry(rel, sym) },
                    )
                    payloads += ZipPayload(IMAGEFS_ARCHIVE, imageFsFile, stored = true)
                }
            }

            val wantsAnyContent = wantedIds.any {
                it == ITEM_SYSTEM_DRIVERS || it == ITEM_SYSTEM_LAYERS || it == ITEM_SYSTEM_WINE_LEGACY || it.startsWith(ITEM_SYSTEM_WINE_PREFIX)
            }
            if (wantsAnyContent) {
                onProgress(42, "Archiving Proton, Wine, layers & drivers…")
                val contentsDir = ContentsManager.getContentDir(app)
                if (contentsDir.isDirectory) {
                    val contentsFile = File(stageDir, CONTENTS_ARCHIVE)
                    val packed = packDirectory(
                        contentsDir,
                        contentsFile,
                        compressZstd = true,
                        shouldExclude = { rel, _, _ -> !shouldIncludeContentPath(rel, wantedIds) },
                    )
                    if (packed > 0 && contentsFile.isFile) {
                        payloads += ZipPayload(CONTENTS_ARCHIVE, contentsFile, stored = true)
                    }
                    contentsCount = wantedIds.count { it.startsWith(ITEM_SYSTEM_WINE_PREFIX) || it == ITEM_SYSTEM_DRIVERS || it == ITEM_SYSTEM_LAYERS }
                }
            }

            if (ITEM_SYSTEM_PACKS in wantedIds) {
                onProgress(58, "Archiving cached packages & manifests…")
                val packsDir = Packs.folder(app)
                if (packsDir.isDirectory) {
                    val packsFile = File(stageDir, PACKS_ARCHIVE)
                    packFiles = packDirectory(packsDir, packsFile, compressZstd = false)
                    if (packFiles > 0 && packsFile.isFile) {
                        payloads += ZipPayload(PACKS_ARCHIVE, packsFile, stored = false)
                    }
                }
                val manifestDir = File(app.filesDir, "manifest")
                if (manifestDir.isDirectory) {
                    val manifestFile = File(stageDir, MANIFEST_ARCHIVE)
                    val mCount = packDirectory(manifestDir, manifestFile, compressZstd = false)
                    if (mCount > 0 && manifestFile.isFile) {
                        payloads += ZipPayload(MANIFEST_ARCHIVE, manifestFile, stored = false)
                    }
                }
            }

            // 3. Store logins (Steam, GOG, Epic) & store library caches/manifests
            val selectedStores = buildList {
                if (ITEM_ACCOUNTS_STEAM in wantedIds) add("steam")
                if (ITEM_ACCOUNTS_GOG in wantedIds) add("gog")
                if (ITEM_ACCOUNTS_EPIC in wantedIds) add("epic")
                if (ITEM_ACCOUNTS_ITCH in wantedIds) add("itch")
            }
            if (selectedStores.isNotEmpty()) {
                onProgress(68, "Backing up selected store logins…")
                val accountsJson = JSONObject()
                if ("steam" in selectedStores) {
                    SteamAccount(app).read()?.let { saved ->
                        accountsJson.put("steam", JSONObject().put("name", saved.name).put("token", saved.token))
                    }
                }
                if ("gog" in selectedStores) {
                    GogAccount(app).read()?.let { tokens ->
                        accountsJson.put("gog", JSONObject().put("tokens", tokens.toJson()))
                    }
                }
                if ("epic" in selectedStores) {
                    EpicAccount(app).read()?.let { tokens ->
                        accountsJson.put("epic", JSONObject().put("tokens", tokens.toJson()))
                    }
                }
                if ("itch" in selectedStores) {
                    ItchAccount(app).export()?.let { accountsJson.put("itch", it) }
                }
                val accountsFile = File(stageDir, ACCOUNTS_FILE)
                accountsFile.writeText(accountsJson.toString())
                payloads += ZipPayload(ACCOUNTS_FILE, accountsFile, stored = false)

                val storePrefsObj = JSONObject()
                for (name in selectedStores) {
                    val j = Backup.prefsToJson(app.getSharedPreferences(name, Context.MODE_PRIVATE).all)
                    if (j.length() > 0) storePrefsObj.put(name, j)
                }
                meta.put("storePrefs", storePrefsObj)

                val storeStage = File(stageDir, "stores_tree").apply {
                    SafeFiles.delete(this)
                    mkdirs()
                }
                for (dirName in selectedStores) {
                    val src = File(app.filesDir, dirName)
                    if (!src.isDirectory) continue
                    copyFiltered(src, File(storeStage, dirName), dirName) { rel, file, sym ->
                        shouldExcludeStoreEntry(rel, file.isDirectory, sym)
                    }
                }
                if (storeStage.listFiles()?.isNotEmpty() == true) {
                    val storesFile = File(stageDir, STORES_ARCHIVE)
                    packDirectory(storeStage, storesFile, compressZstd = false)
                    payloads += ZipPayload(STORES_ARCHIVE, storesFile, stored = false)
                }
            }

            // 4. Game saves, cloud sync metadata & container user saves
            val wantsSaveBackups = ITEM_SAVES_BACKUPS in wantedIds
            val wantsSaveCloud = ITEM_SAVES_CLOUD in wantedIds
            val selectedContainerIds = wantedIds.filter { it.startsWith(ITEM_SAVES_CONTAINER_PREFIX) }
                .mapNotNull { it.removePrefix(ITEM_SAVES_CONTAINER_PREFIX).toIntOrNull() }
                .toSet()
            if (wantsSaveBackups || wantsSaveCloud || selectedContainerIds.isNotEmpty()) {
                onProgress(78, "Archiving game saves & cloud state…")
                val savesStage = File(stageDir, "saves_tree").apply {
                    SafeFiles.delete(this)
                    mkdirs()
                }
                if (wantsSaveBackups) {
                    val savesDir = File(app.filesDir, "saves")
                    if (savesDir.isDirectory) {
                        copyFiltered(savesDir, File(savesStage, "files"), "saves") { rel, file, sym ->
                            shouldExcludeSaveEntry(rel, file, sym)
                        }
                    }
                }
                if (wantsSaveCloud) {
                    for (storeName in listOf("steam", "gog", "epic")) {
                        val cloudDir = File(app.filesDir, "$storeName/cloud")
                        if (cloudDir.isDirectory) {
                            copyFiltered(cloudDir, File(savesStage, "cloud/$storeName"), storeName) { rel, file, sym ->
                                shouldExcludeSaveEntry(rel, file, sym)
                            }
                        }
                    }
                }
                val saveContainerNames = JSONObject()
                if (selectedContainerIds.isNotEmpty()) {
                    for (c in ContainerManager(app).containers) {
                        if (c.id !in selectedContainerIds) continue
                        val usersDir = File(c.rootDir, ".wine/drive_c/users")
                        if (usersDir.isDirectory) {
                            saveContainerNames.put(c.id.toString(), c.name)
                            copyFiltered(usersDir, File(savesStage, "containers/${c.id}/users"), "users") { rel, file, sym ->
                                shouldExcludeSaveEntry(rel, file, sym)
                            }
                        }
                    }
                }
                meta.put("saveContainers", saveContainerNames)
                if (savesStage.listFiles()?.isNotEmpty() == true) {
                    val savesFile = File(stageDir, SAVES_ARCHIVE)
                    packDirectory(savesStage, savesFile, compressZstd = true) { rel, file, sym ->
                        shouldExcludeSaveEntry(rel, file, sym)
                    }
                    payloads += ZipPayload(SAVES_ARCHIVE, savesFile, stored = true)
                }
            }

            // 5. Write single portable .zip archive atomically
            onProgress(86, "Writing ${destZip.name}…")
            writePortableZip(destZip, meta.toString().toByteArray(), payloads) { written, total ->
                val pct = (86 + (written * 13 / total)).toInt().coerceIn(86, 99)
                onProgress(pct, "Writing ${destZip.name}…")
            }

            onProgress(100, "Backup complete")
            return ExportResult(
                categories = effectiveCategories,
                packages = contentsCount,
                packs = packFiles,
                path = destZip.absolutePath,
                fileName = destZip.name,
                sizeBytes = destZip.length(),
            )
        } finally {
            SafeFiles.delete(stageDir)
        }
    }

    suspend fun importAll(
        context: Context,
        games: GameLibrary,
        categories: Set<Category>? = null,
        selectedItems: Set<String>? = null,
        onProgress: (percent: Int, status: String) -> Unit = { _, _ -> },
    ): ImportResult {
        val entry = listBackups(context).firstOrNull()
            ?: throw IOException("No backup found in ${folder(context).path}")
        return importBackup(context, entry, games, categories, selectedItems, onProgress)
    }

    suspend fun importBackup(
        context: Context,
        entry: BackupEntry,
        games: GameLibrary,
        categories: Set<Category>? = null,
        selectedItems: Set<String>? = null,
        onProgress: (percent: Int, status: String) -> Unit = { _, _ -> },
    ): ImportResult {
        val app = context.applicationContext
        val availableIds = entry.items.map { it.id }.toSet()
        val wantedIds = when {
            selectedItems != null -> availableIds.intersect(selectedItems)
            categories != null -> entry.items.filter { it.category in categories }.map { it.id }.toSet()
            else -> availableIds
        }
        val wantedCategories = entry.items.filter { it.id in wantedIds }.map { it.category }.toSet()
        if (wantedIds.isEmpty()) {
            throw IOException("Select at least one item present in this backup to restore")
        }

        val zipHandle = entry.file?.let { ZipFile(it) }
        try {
            // an old-format backup is itself the inner settings zip
            val oldFormat = zipHandle != null && zipHandle.getEntry(META_FILE) == null && zipHandle.getEntry("manifest.json") != null

            fun openEntry(name: String): InputStream? = when {
                oldFormat && name == BACKUP_FILE -> entry.file?.let(::FileInputStream)
                zipHandle != null -> zipHandle.getEntry(name)?.let { zipHandle.getInputStream(it) }
                entry.legacyDir != null -> File(entry.legacyDir, name).takeIf { it.isFile }?.let(::FileInputStream)
                else -> null
            }

            fun hasEntry(name: String): Boolean = when {
                oldFormat && name == BACKUP_FILE -> true
                zipHandle != null -> zipHandle.getEntry(name) != null
                entry.legacyDir != null -> File(entry.legacyDir, name).isFile
                else -> false
            }

            val meta = openEntry(META_FILE)?.use { ins -> runCatching { JSONObject(ins.bufferedReader().readText()) }.getOrNull() }
            val hasGranularContents = entry.items.any { it.id.startsWith(ITEM_SYSTEM_WINE_PREFIX) }

            var restoredPacks = 0
            var systemRestored = false

            // 1. System files & packages
            if (ITEM_SYSTEM_PACKS in wantedIds) {
                onProgress(10, "Restoring cached packages & manifests…")
                openEntry(MANIFEST_ARCHIVE)?.use { ins ->
                    val manifestDir = File(app.filesDir, "manifest")
                    val stage = File(app.filesDir, "manifest-import").apply { SafeFiles.delete(this); mkdirs() }
                    try {
                        unpackDirectoryFromStream(ins, stage, compressedZstd = false)
                        SafeFiles.delete(manifestDir)
                        if (!stage.renameTo(manifestDir)) {
                            stage.copyRecursively(manifestDir, overwrite = true)
                            SafeFiles.delete(stage)
                        }
                    } catch (t: Throwable) {
                        SafeFiles.delete(stage)
                        throw t
                    }
                }
                openEntry(PACKS_ARCHIVE)?.use { ins ->
                    val packsDir = Packs.folder(app)
                    val stage = File(app.filesDir, "packs-import").apply { SafeFiles.delete(this); mkdirs() }
                    try {
                        restoredPacks = unpackDirectoryFromStream(ins, stage, compressedZstd = false)
                        SafeFiles.delete(packsDir)
                        if (!stage.renameTo(packsDir)) {
                            stage.copyRecursively(packsDir, overwrite = true)
                            SafeFiles.delete(stage)
                        }
                    } catch (t: Throwable) {
                        SafeFiles.delete(stage)
                        throw t
                    }
                }
            }

            val wantsAnyContent = wantedIds.any {
                it == ITEM_SYSTEM_DRIVERS || it == ITEM_SYSTEM_LAYERS || it == ITEM_SYSTEM_WINE_LEGACY || it.startsWith(ITEM_SYSTEM_WINE_PREFIX)
            }
            if (wantsAnyContent && hasEntry(CONTENTS_ARCHIVE)) {
                onProgress(28, "Restoring Proton, Wine & drivers…")
                val contentsDir = ContentsManager.getContentDir(app).apply { mkdirs() }
                val stage = File(app.filesDir, "contents-import").apply { SafeFiles.delete(this); mkdirs() }
                try {
                    openEntry(CONTENTS_ARCHIVE)?.use { ins ->
                        unpackDirectoryFromStream(
                            ins,
                            stage,
                            compressedZstd = true,
                            minFileMode = 0x1F9,
                            minDirMode = 0x1F9,
                            shouldInclude = { rel ->
                                if (!hasGranularContents && ITEM_SYSTEM_WINE_LEGACY in wantedIds && ITEM_SYSTEM_LAYERS in wantedIds && ITEM_SYSTEM_DRIVERS in wantedIds) {
                                    true
                                } else {
                                    shouldIncludeContentPath(rel, wantedIds)
                                }
                            },
                        )
                    }
                    val fullReplace = !hasGranularContents &&
                        ITEM_SYSTEM_WINE_LEGACY in wantedIds &&
                        ITEM_SYSTEM_LAYERS in wantedIds &&
                        ITEM_SYSTEM_DRIVERS in wantedIds
                    if (fullReplace) {
                        SafeFiles.delete(contentsDir)
                        if (!stage.renameTo(contentsDir)) throw IOException("Could not place restored contents directory")
                    } else {
                        for (topDir in stage.listFiles().orEmpty()) {
                            if (!topDir.isDirectory) continue
                            if (topDir.name in WINE_CONTENT_TYPES) {
                                val targetTypeDir = File(contentsDir, topDir.name).apply { mkdirs() }
                                for (buildDir in topDir.listFiles().orEmpty()) {
                                    if (!buildDir.isDirectory) continue
                                    val targetBuild = File(targetTypeDir, buildDir.name)
                                    SafeFiles.delete(targetBuild)
                                    if (!buildDir.renameTo(targetBuild)) {
                                        mergeTree(buildDir, targetBuild)
                                    }
                                }
                            } else {
                                val targetSub = File(contentsDir, topDir.name)
                                SafeFiles.delete(targetSub)
                                if (!topDir.renameTo(targetSub)) {
                                    mergeTree(topDir, targetSub)
                                }
                            }
                        }
                        SafeFiles.delete(stage)
                    }
                    ContentsManager(app).syncContents()
                } catch (t: Throwable) {
                    SafeFiles.delete(stage)
                    throw t
                }
            }

            if (ITEM_SYSTEM_IMAGEFS in wantedIds) {
                onProgress(50, "Restoring Linux system files…")
                val imageFs = ImageFs.find(app)
                openEntry(IMAGEFS_ARCHIVE)?.use { ins ->
                    val stage = File(app.filesDir, "imagefs-import").apply { SafeFiles.delete(this); mkdirs() }
                    try {
                        unpackDirectoryFromStream(ins, stage, compressedZstd = true, minFileMode = 0x1F9, minDirMode = 0x1F9)
                        val root = imageFs.rootDir
                        val keptHome = File(app.filesDir, "imagefs-home-keep")
                        SafeFiles.delete(keptHome)
                        val existingHome = File(root, "home")
                        if (existingHome.isDirectory) {
                            existingHome.renameTo(keptHome)
                        }
                        SafeFiles.delete(root)
                        if (!stage.renameTo(root)) {
                            if (keptHome.isDirectory && !existingHome.exists()) keptHome.renameTo(File(root, "home"))
                            throw IOException("Could not place restored system files")
                        }
                        val newHome = File(root, "home")
                        if (keptHome.isDirectory) {
                            SafeFiles.delete(newHome)
                            keptHome.renameTo(newHome)
                        } else {
                            newHome.mkdirs()
                        }
                        for (sub in listOf("tmp", "usr/tmp", "dev")) {
                            val d = File(root, sub)
                            SafeFiles.delete(d)
                            d.mkdirs()
                            applyPosixMode(d, 0x1F9)
                        }
                        for (libRel in APK_MANAGED_IMAGEFS_LIBS) {
                            deleteNode(File(root, libRel))
                        }
                        systemRestored = imageFs.isValid
                    } catch (t: Throwable) {
                        SafeFiles.delete(stage)
                        throw t
                    }
                }
            }
            val contentsCount = ContentsManager.getContentDir(app).listFiles()?.count { it.isDirectory || it.isFile } ?: 0

            // 2. Store logins & store libraries
            var accountsRestored = 0
            val selectedStores = buildList {
                if (ITEM_ACCOUNTS_STEAM in wantedIds) add("steam")
                if (ITEM_ACCOUNTS_GOG in wantedIds) add("gog")
                if (ITEM_ACCOUNTS_EPIC in wantedIds) add("epic")
                if (ITEM_ACCOUNTS_ITCH in wantedIds) add("itch")
            }
            if (selectedStores.isNotEmpty()) {
                val itchInstalls = ItchDownloads.recordedInstalls(app)
                onProgress(66, "Restoring store logins…")
                val accountsJson = openEntry(ACCOUNTS_FILE)?.use { ins -> runCatching { JSONObject(ins.bufferedReader().readText()) }.getOrNull() }
                if (accountsJson != null) {
                    if ("steam" in selectedStores) {
                        accountsJson.optJSONObject("steam")?.let { s ->
                            val name = s.optString("name")
                            val token = s.optString("token")
                            if (name.isNotEmpty() && token.isNotEmpty()) {
                                SteamAccount(app).save(name, token)
                                accountsRestored++
                            }
                        }
                    }
                    if ("gog" in selectedStores) {
                        accountsJson.optJSONObject("gog")?.optString("tokens")?.takeIf { it.isNotEmpty() }?.let { raw ->
                            GogAuth.Tokens.fromJson(raw)?.let {
                                GogAccount(app).save(it)
                                accountsRestored++
                            }
                        }
                    }
                    if ("epic" in selectedStores) {
                        accountsJson.optJSONObject("epic")?.optString("tokens")?.takeIf { it.isNotEmpty() }?.let { raw ->
                            EpicAuth.Tokens.fromJson(raw)?.let {
                                EpicAccount(app).save(it)
                                accountsRestored++
                            }
                        }
                    }
                    if ("itch" in selectedStores) {
                        accountsJson.optJSONObject("itch")?.let {
                            if (ItchAccount(app).adopt(it)) accountsRestored++
                        }
                    }
                }

                openEntry(STORES_ARCHIVE)?.use { ins ->
                    val stage = File(app.cacheDir, "setup_stores_unpack").apply { SafeFiles.delete(this); mkdirs() }
                    try {
                        unpackDirectoryFromStream(ins, stage, compressedZstd = false)
                        for (dirName in selectedStores) {
                            val srcDir = File(stage, dirName)
                            if (srcDir.isDirectory) mergeTree(srcDir, File(app.filesDir, dirName))
                        }
                    } finally {
                        SafeFiles.delete(stage)
                    }
                }

                meta?.optJSONObject("storePrefs")?.let { storePrefs ->
                    restorePrefsObject(app, storePrefs, selectedStores)
                }
                if ("itch" in selectedStores) ItchDownloads.adoptInstalls(app, itchInstalls)
            }

            // 3. Settings, containers, library, profiles & extras
            val wantPrefs = ITEM_SETTINGS_PREFS in wantedIds
            val wantLibrary = ITEM_SETTINGS_LIBRARY in wantedIds
            val wantControls = ITEM_SETTINGS_CONTROLS in wantedIds
            val wantExtras = ITEM_SETTINGS_EXTRAS in wantedIds
            var restoredSettings = false

            if (wantPrefs || wantLibrary || wantControls || wantExtras) {
                onProgress(76, "Restoring settings, containers & profiles…")
                openEntry(EXTRAS_ARCHIVE)?.use { ins ->
                    val stage = File(app.cacheDir, "setup_extras_unpack").apply { SafeFiles.delete(this); mkdirs() }
                    try {
                        unpackDirectoryFromStream(ins, stage, compressedZstd = false)
                        if (wantLibrary) {
                            File(stage, "collections.json").takeIf { it.isFile }?.copyTo(File(app.filesDir, "collections.json"), overwrite = true)
                        }
                        val theme = File(stage, "theme")
                        if (wantPrefs && theme.isDirectory) mergeTree(theme, app.filesDir)
                        if (wantExtras) {
                            File(stage, "user-wallpaper.png").takeIf { it.isFile }?.let { wp ->
                                WineThemeManager.getUserWallpaperFile(app).apply { parentFile?.mkdirs() }.also { wp.copyTo(it, overwrite = true) }
                            }
                            val sfSrc = File(stage, "soundfonts")
                            if (sfSrc.isDirectory) {
                                mergeTree(sfSrc, MidiManager.getSoundFontDir(app))
                            }
                            restoredSettings = true
                        }
                    } finally {
                        SafeFiles.delete(stage)
                    }
                }

                val savedStorePrefs = snapshotPrefs(app, STORE_PREF_FILES.filter { it !in selectedStores })
                val backupStageZip = File(app.cacheDir, "setup_inner_backup.zip")
                SafeFiles.delete(backupStageZip)
                if ((wantPrefs || wantLibrary || wantControls) && hasEntry(BACKUP_FILE)) {
                    try {
                        val rawEntries = openEntry(BACKUP_FILE)?.use { Backup.read(it) }
                        if (rawEntries != null) {
                            val filtered = filterBackupZipEntries(
                                rawEntries,
                                includeLibrary = wantLibrary,
                                includeControls = wantControls,
                                includePrefs = wantPrefs,
                            )
                            backupStageZip.outputStream().use { Backup.write(it, filtered) }
                            Backup.restore(app, backupStageZip, games)
                            restoredSettings = true
                            if (wantLibrary && "steam" in selectedStores) {
                                restoreSteamShortcuts(app, filtered)
                            }
                        }
                    } finally {
                        SafeFiles.delete(backupStageZip)
                    }
                }

                if (wantPrefs) {
                    meta?.optJSONObject("prefs")?.let { prefsObj ->
                        restorePrefsObject(app, prefsObj, SETTINGS_PREF_FILES)
                        restoredSettings = true
                    } ?: run {
                        if (restoredSettings) PreferenceManager.getDefaultSharedPreferences(app).edit().commit()
                    }
                }

                if (savedStorePrefs.isNotEmpty()) {
                    restorePrefsSnapshot(app, savedStorePrefs)
                }

                val manager = ContainerManager(app)
                if (wantLibrary) {
                    val fullContainers = meta?.optJSONArray("containersFull")
                    if (fullContainers != null) {
                        val installedWine = games.wineVersions().toSet()
                        val contents = ContentsManager(app).apply { syncContents() }
                        val handled = HashSet<Int>()
                        for (i in 0 until fullContainers.length()) {
                            val saved = fullContainers.optJSONObject(i) ?: continue
                            val name = saved.optString("name")
                            val isDefault = saved.optJSONObject("extraData")?.optString("orionDefault") == "1"
                            val savedId = saved.optInt("id", -1)
                            val target = manager.containers.firstOrNull { name.isNotEmpty() && it.name == name && it.id !in handled }
                                ?: (if (isDefault) manager.containers.firstOrNull { it.getExtra("orionDefault") == "1" && it.id !in handled } else null)
                                ?: manager.containers.firstOrNull { it.id == savedId && it.id !in handled }
                                ?: continue
                            handled += target.id
                            runCatching {
                                val prepared = prepareRestoredContainerJson(saved, target.id, target.name, installedWine)
                                if (prepared != null) {
                                    val (cleanJson, effectiveWine) = prepared
                                    val prevWine = target.wineVersion.ifBlank { WineInfo.MAIN_WINE_VERSION.identifier() }
                                    val wineChanged = !prevWine.equals(effectiveWine, ignoreCase = true)
                                    if (!wineChanged || layContainerWine(manager, contents, target, effectiveWine)) {
                                        target.loadData(cleanJson)
                                    }
                                }
                                clearExtractionStamps(target)
                                target.saveData()
                            }
                        }
                    }
                    for (c in manager.containers) {
                        clearExtractionStamps(c)
                        c.saveData()
                    }
                } else if (Category.SYSTEM in wantedCategories) {
                    for (c in manager.containers) {
                        clearExtractionStamps(c)
                        c.saveData()
                    }
                }

                if (selectedStores.isNotEmpty()) {
                    meta?.optJSONObject("storePrefs")?.let { restorePrefsObject(app, it, selectedStores) }
                }
            } else if (Category.SYSTEM in wantedCategories) {
                for (c in ContainerManager(app).containers) {
                    clearExtractionStamps(c)
                    c.saveData()
                }
            }

            // 4. Game saves, cloud sync metadata & container user saves
            var savesRestored = 0
            val wantSaveBackups = ITEM_SAVES_BACKUPS in wantedIds
            val wantSaveCloud = ITEM_SAVES_CLOUD in wantedIds
            val wantAllSaveContainers = ITEM_SAVES_CONTAINERS_LEGACY in wantedIds
            val wantSaveContainerIds = wantedIds.filter { it.startsWith(ITEM_SAVES_CONTAINER_PREFIX) }
                .mapNotNull { it.removePrefix(ITEM_SAVES_CONTAINER_PREFIX).toIntOrNull() }
                .toSet()

            if ((wantSaveBackups || wantSaveCloud || wantAllSaveContainers || wantSaveContainerIds.isNotEmpty()) && hasEntry(SAVES_ARCHIVE)) {
                onProgress(90, "Restoring game saves & cloud state…")
                val stage = File(app.cacheDir, "setup_saves_unpack").apply { SafeFiles.delete(this); mkdirs() }
                try {
                    openEntry(SAVES_ARCHIVE)?.use { ins ->
                        unpackDirectoryFromStream(ins, stage, compressedZstd = true)
                    }
                    if (wantSaveBackups) {
                        val filesSrc = File(stage, "files")
                        if (filesSrc.isDirectory) {
                            mergeTree(filesSrc, File(app.filesDir, "saves"))
                            savesRestored++
                        }
                    }
                    if (wantSaveCloud) {
                        for (storeName in listOf("steam", "gog", "epic")) {
                            val cloudSrc = File(stage, "cloud/$storeName")
                            if (cloudSrc.isDirectory) {
                                mergeTree(cloudSrc, File(app.filesDir, "$storeName/cloud"))
                                savesRestored++
                            }
                        }
                    }
                    if (wantAllSaveContainers || wantSaveContainerIds.isNotEmpty()) {
                        val containersSrc = File(stage, "containers")
                        if (containersSrc.isDirectory) {
                            val saveNames = meta?.optJSONObject("saveContainers")
                            val manager = ContainerManager(app)
                            for (cDir in containersSrc.listFiles().orEmpty()) {
                                if (!cDir.isDirectory) continue
                                val savedId = cDir.name.toIntOrNull()
                                if (!wantAllSaveContainers && (savedId == null || savedId !in wantSaveContainerIds)) continue
                                val usersSrc = File(cDir, "users")
                                if (!usersSrc.isDirectory) continue
                                val savedName = saveNames?.optString(cDir.name).orEmpty()
                                val target: Container = manager.containers.firstOrNull { savedName.isNotEmpty() && it.name == savedName }
                                    ?: savedId?.let { id -> manager.getContainerById(id) }
                                    ?: manager.containers.firstOrNull { it.getExtra("orionDefault") == "1" }
                                    ?: manager.containers.singleOrNull()
                                    ?: continue
                                val usersDst = File(target.rootDir, ".wine/drive_c/users").apply { mkdirs() }
                                mergeTree(usersSrc, usersDst)
                                savesRestored++
                            }
                        }
                    }
                } finally {
                    SafeFiles.delete(stage)
                }
            }

            if (systemRestored) {
                app.getSharedPreferences("orion_setup", Context.MODE_PRIVATE).edit().putBoolean("agreed", true).commit()
            }

            onProgress(100, "Restore complete")
            return ImportResult(
                categories = wantedCategories,
                packages = contentsCount,
                packs = restoredPacks,
                settingsRestored = restoredSettings,
                systemRestored = systemRestored,
                accountsRestored = accountsRestored,
                savesRestored = savesRestored,
                sourceName = entry.name,
            )
        } finally {
            runCatching { zipHandle?.close() }
        }
    }

    private fun layContainerWine(manager: ContainerManager, contents: ContentsManager, c: Container, wine: String): Boolean {
        val player = listOf(".wine/drive_c/users", ".wine/user.reg", ".wine/userdef.reg", ".wine/system.reg", ".wine/dosdevices")
        val root = c.rootDir.absolutePath + File.separator
        return runCatching {
            manager.extractContainerPatternFile(c, wine, contents, c.rootDir, true) { file, _ ->
                val inside = file.absolutePath.removePrefix(root).replace(File.separatorChar, '/')
                if (player.any { inside == it || inside.startsWith("$it/") }) null else file
            }
        }.getOrDefault(false)
    }

    /** Restores custom Steam shortcut cards & artwork skipped by Backup.restore when accounts are also restored. */
    private fun restoreSteamShortcuts(app: Context, entries: Map<String, ByteArray>) {
        val meta = runCatching { JSONObject(String(entries.getValue("manifest.json"))) }.getOrNull() ?: return
        if (meta.optInt("format", 0) > Backup.FORMAT) return

        val installedIds = runCatching { SteamLibrary(app).installed().keys }.getOrDefault(emptySet())
        val manager = ContainerManager(app)
        val mapped = HashMap<Int, Container>()
        for (id in entries.keys.mapNotNull { Regex("""containers/(\d+)/config\.json""").matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }) {
            val saved = runCatching { JSONObject(String(entries.getValue("containers/$id/config.json"))) }.getOrNull() ?: continue
            val name = saved.optString("name").ifBlank { "Container-$id" }
            val existing = manager.containers.firstOrNull { it.name == name } ?: manager.containers.minByOrNull { it.id } ?: continue
            mapped[id] = existing
        }

        val libraryRoot = File(app.filesDir, "library")
        for ((name, bytes) in entries) {
            val m = Regex("""containers/(\d+)/desktop/(.+\.desktop)""").matchEntire(name) ?: continue
            val container = mapped[m.groupValues[1].toInt()] ?: continue
            val text = String(bytes)
            val steamId = text.lineSequence().firstOrNull { it.startsWith("${SteamPlay.EXTRA_APP}=") }
                ?.substringAfter('=')?.trim()?.toIntOrNull() ?: continue
            if (steamId !in installedIds) continue
            val uuid = text.lineSequence().firstOrNull { it.startsWith("uuid=") }?.removePrefix("uuid=")?.trim().orEmpty()
            if (uuid.isEmpty() || !uuid.all { it.isLetterOrDigit() || it == '-' }) continue
            val desktop = container.desktopDir.apply { mkdirs() }
            val target = File(desktop, m.groupValues[2])
            if (!target.exists()) target.writeBytes(bytes)
            val gameDir = File(libraryRoot, uuid).apply { mkdirs() }
            for ((entry, data) in entries) {
                if (entry.startsWith("library/$uuid/")) {
                    val out = gameDir.resolve(entry.removePrefix("library/$uuid/"))
                    if (!out.exists()) out.writeBytes(data)
                }
            }
        }
    }

    private fun restorePrefsObject(app: Context, prefsObj: JSONObject, allowed: List<String>) {
        for (name in allowed) {
            val json = prefsObj.optJSONObject(name) ?: continue
            val prefs = if (name == "default") PreferenceManager.getDefaultSharedPreferences(app)
            else app.getSharedPreferences(name, Context.MODE_PRIVATE)
            val editor = prefs.edit()
            for ((key, v) in Backup.prefsFromJson(json)) {
                if (name == "default" && key in TRANSIENT_DEFAULT_PREFS) continue
                when (v.type) {
                    'b' -> editor.putBoolean(key, v.value as Boolean)
                    'i' -> editor.putInt(key, v.value as Int)
                    'l' -> editor.putLong(key, v.value as Long)
                    'f' -> editor.putFloat(key, v.value as Float)
                    's' -> editor.putString(key, v.value as String)
                }
            }
            if (name == "default") {
                for (transientKey in TRANSIENT_DEFAULT_PREFS) editor.remove(transientKey)
            }
            editor.commit()
        }
    }

    private fun snapshotPrefs(app: Context, names: List<String>): Map<String, Map<String, Any?>> =
        names.associateWith { name -> HashMap(app.getSharedPreferences(name, Context.MODE_PRIVATE).all) }

    private fun restorePrefsSnapshot(app: Context, snapshot: Map<String, Map<String, Any?>>) {
        for ((name, values) in snapshot) {
            val editor = app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
            for ((k, v) in values) {
                when (v) {
                    is Boolean -> editor.putBoolean(k, v)
                    is Int -> editor.putInt(k, v)
                    is Long -> editor.putLong(k, v)
                    is Float -> editor.putFloat(k, v)
                    is String -> editor.putString(k, v)
                }
            }
            editor.commit()
        }
    }

    private fun copyFiltered(
        src: File,
        dst: File,
        relBase: String,
        shouldExclude: (relPath: String, file: File, isSymlink: Boolean) -> Boolean,
    ) {
        val isSym = Files.isSymbolicLink(src.toPath())
        if (shouldExclude(relBase, src, isSym)) return
        if (isSym) {
            dst.parentFile?.mkdirs()
            deleteNode(dst)
            createSymlink(Files.readSymbolicLink(src.toPath()).toString(), dst)
            return
        }
        if (src.isDirectory) {
            dst.mkdirs()
            for (child in src.listFiles().orEmpty()) {
                copyFiltered(child, File(dst, child.name), "$relBase/${child.name}", shouldExclude)
            }
        } else if (src.isFile) {
            dst.parentFile?.mkdirs()
            src.copyTo(dst, overwrite = true)
        }
    }

    private fun mergeTree(src: File, dst: File) {
        val path = src.toPath()
        if (Files.isSymbolicLink(path)) {
            dst.parentFile?.mkdirs()
            deleteNode(dst)
            createSymlink(Files.readSymbolicLink(path).toString(), dst)
            return
        }
        if (src.isDirectory) {
            dst.mkdirs()
            for (child in src.listFiles().orEmpty()) {
                mergeTree(child, File(dst, child.name))
            }
        } else if (src.isFile) {
            dst.parentFile?.mkdirs()
            deleteNode(dst)
            src.copyTo(dst, overwrite = true)
            applyPosixMode(dst, readPosixMode(src).takeIf { it != 0 } ?: 0x1A4)
        }
    }
}
