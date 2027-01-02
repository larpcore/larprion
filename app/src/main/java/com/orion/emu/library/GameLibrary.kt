package com.orion.emu.library

import com.orion.emu.contents.AdrenotoolsManager
import com.orion.emu.contents.BundledTurnip
import com.orion.emu.steam.DockReport
import com.orion.emu.box64.Box64Preset
import com.orion.emu.fexcore.FEXCorePreset
import com.orion.emu.hud.HudSettings
import com.orion.emu.hud.PerformanceHud
import android.net.Uri
import com.orion.emu.core.FileUtils
import com.orion.emu.core.WineThemeManager
import com.orion.emu.midi.MidiManager
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import com.orion.emu.R
import com.orion.emu.core.BCnConfig
import com.orion.emu.contents.ContentProfile
import com.orion.emu.core.DisplayConfig
import com.orion.emu.core.WineRegistryEditor
import android.app.Activity
import android.content.Context
import android.os.Environment
import com.orion.emu.steam.SafeFiles
import android.content.Intent
import android.net.ConnectivityManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.preference.PreferenceManager
import com.orion.emu.BuildConfig
import com.orion.emu.XServerDisplayActivity
import com.orion.emu.container.Container
import com.orion.emu.core.ProcessHelper
import com.orion.emu.container.ContainerManager
import com.orion.emu.container.Shortcut
import com.orion.emu.core.DXVKConfig
import com.orion.emu.core.GraphicsDriverConfig
import com.orion.emu.contents.ContentsManager
import com.orion.emu.core.DXMLPolicy
import com.orion.emu.core.DefaultVersion
import com.orion.emu.core.ExeIconExtractor
import com.orion.emu.core.WineInfo
import com.orion.emu.inputcontrols.InputControlsManager
import com.orion.emu.widget.TouchscreenGestures
import com.orion.emu.xenvironment.ImageFs
import com.orion.emu.xenvironment.ImageFsInstaller
import com.orion.emu.steam.SteamPlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.UUID
import kotlin.coroutines.resume

/** A game in the library: a shortcut in a container plus what [LibraryStore] knows about it. */
data class Game(
    val id: String,
    val name: String,
    val shortcut: File,
    val containerId: Int,
    val containerName: String,
    val program: File?,
    val info: LibraryStore.Info,
    val cover: Picture?,
    val wide: Picture?,
    val hero: Picture?,
    val logo: Picture?,
    val playtimeMs: Long,
    /** The Steam app id of a game Valve's client starts. */
    val steamApp: Int? = null,
    /** The store a game was installed from other than Steam: [Store.GOG], [Store.EPIC], or [Store.ITCH]. */
    val store: String? = null,
    /** For a game the account owns and the phone does not hold yet: its store and key ("epic:AppName"). Such a game has no shortcut or container. */
    val pending: String? = null,
    /** Original resolved program path even when the file or removable storage is currently missing. */
    val missingPath: String? = null,
)

/** The stores other than Steam that Orion installs games from, as a game remembers them. */
object Store {
    const val GOG = "gog"
    const val EPIC = "epic"
    const val ITCH = "itch"

    /** A game of Steam that is in the library before it is installed (an installed one is told by its Steam app id). */
    const val STEAM = "steam"

    /**
     * The library id of a game the account owns and the phone does not hold yet. It stays the same when the game is installed, so its
     * pictures, trailer and page carry over to the installed game. Letters and digits only, as an id must be.
     */
    fun pendingId(store: String, key: String): String {
        val bytes = java.security.MessageDigest.getInstance("SHA-1").digest("$store:$key".toByteArray())
        return "p" + bytes.joinToString("") { "%02x".format(it) }.take(24)
    }
}

/** A game an account owns in a store, as the library lists it before it is installed. */
data class OwnedGame(
    val store: String,
    /** Epic's app name, GOG's product id. */
    val key: String,
    val title: String,
    /** The store's own portrait and wide pictures, for when no other source knows the game. */
    val tall: String? = null,
    val wide: String? = null,
    /** What it takes on the phone, when the store's list already says (Steam's does). */
    val size: Long? = null,
) {
    val id: String get() = Store.pendingId(store, key)
    val ref: String get() = "$store:$key"
}

/** A picture file with the time it was written, so that a replaced picture is seen as a new one. */
data class Picture(val file: File, val version: Long)

data class ContainerRow(
    val id: Int,
    val name: String,
    val wine: String,
    val resolution: String,
    val wrapper: String,
    val games: Int,
    val isDefault: Boolean,
)

/** Where a game should live. */
/** A container or a game needs a Wine and none is installed yet. */
class NoWine : java.io.IOException("Choose a Wine or Proton first. Open Components to add one.")

sealed interface ContainerChoice {
    data object Automatic : ContainerChoice
    data class Existing(val id: Int) : ContainerChoice
    data class New(val name: String, val wine: String? = null) : ContainerChoice
}

/** A game's own settings; null means "as its container has it". */
data class GameSettings(
    val resolution: String,
    val wrapper: String,
    /** The Vulkan wrapper chosen for the game (see [VulkanWrappers]); DXML only runs on Orion's. */
    val vulkanWrapper: String,
    /** Orion's own overlay. */
    val overlay: Boolean,
    /** DXML's overlay: "off", "glass" or "dark". */
    val dxmlOverlay: String,
    /** DXVK's overlay as [DxvkOverlay] writes it, and the DXVK that draws it. */
    val dxvkOverlay: String,
    val dxvkVersion: String,
    val frameLimit: String,
    val controlsProfile: Int?,
    val arguments: String,
    val changed: Boolean,
    /** The engine that can be told the resolution, when the program is one. */
    val engine: GameEngine?,
    val tellResolution: Boolean,
)

class GameLibrary(context: Context) {

    private val app = context.applicationContext
    val store = LibraryStore(File(app.filesDir, "library"))
    val collections = GameCollections(File(app.filesDir, "collections.json"))
    private val prefs = PreferenceManager.getDefaultSharedPreferences(app)
    private val containerLock = Mutex()
    private var cachedManagers: Pair<Long, ContainerManager>? = null

    /** A recently built [ContainerManager], reused for a moment so bursts of reads parse the containers once. */
    private fun cachedManager(): ContainerManager = synchronized(this) {
        val now = android.os.SystemClock.elapsedRealtime()
        cachedManagers?.takeIf { now - it.first < MANAGER_CACHE_MS }?.second
            ?: ContainerManager(app).also { cachedManagers = now to it }
    }

    var onlineArt: Boolean
        get() = prefs.getBoolean(KEY_ONLINE, true)
        set(value) = prefs.edit().putBoolean(KEY_ONLINE, value).apply()

    /** Snow drifting over the screens. */
    var snowfall: Boolean
        get() = prefs.getBoolean(KEY_SNOW, true)
        set(value) = prefs.edit().putBoolean(KEY_SNOW, value).apply()

    /** 0: never, 1: on unmetered networks, 2: always. */
    var trailers: Int
        get() = prefs.getInt(KEY_TRAILERS, 1)
        set(value) = prefs.edit().putInt(KEY_TRAILERS, value).apply()

    /** What the library lists and how it orders it, kept between runs. */
    var viewShow: LibraryShow
        get() = LibraryShow.entries.firstOrNull { it.name == prefs.getString("view_show", null) } ?: LibraryShow.ALL
        set(value) = prefs.edit().putString("view_show", value.name).apply()
    var viewSort: LibrarySort
        get() = LibrarySort.entries.firstOrNull { it.name == prefs.getString("view_sort", null) } ?: LibrarySort.NAME
        set(value) = prefs.edit().putString("view_sort", value.name).apply()
    var installedFirst: Boolean
        get() = prefs.getBoolean("view_installed_first", true)
        set(value) = prefs.edit().putBoolean("view_installed_first", value).apply()

    /** The tag the library is narrowed to, or null for every game. */
    var viewTag: String?
        get() = prefs.getString("view_tag", null)
        set(value) = prefs.edit().putString("view_tag", value).apply()

    /** The collection the library is narrowed to (its id), or null for every game. */
    var viewCollection: String?
        get() = prefs.getString("view_collection", null)
        set(value) = prefs.edit().putString("view_collection", value).apply()

    var wideCards: Boolean
        get() = prefs.getBoolean(KEY_WIDE, false)
        set(value) = prefs.edit().putBoolean(KEY_WIDE, value).apply()

    /** The player's arrangement of their installed games (My Games), as game ids in order; one per line. */
    var myGamesOrder: List<String>
        get() = prefs.getString("my_games_order", null)?.split('\n')?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct().orEmpty()
        set(value) = prefs.edit().putString("my_games_order", value.joinToString("\n")).apply()

    fun finder() = ArtFinder(BuildConfig.SGDB_KEY)

    /** Whether the system files are unpacked and every pack that games need is here. Not for the main thread. */
    fun systemReady(): Boolean = SystemSetup.ready(app)

    // ---------------------------------------------------------------- games

    fun games(): List<Game> {
        if (!systemReady()) return emptyList()
        adoptDefaultResolution()
        adoptQuietOverlays()
        adoptAutomaticColours()
        adoptBundledDrivers()
        val playtime = app.getSharedPreferences("playtime_stats", Context.MODE_PRIVATE)
        val seen = HashSet<String>()
        return cachedManager().loadShortcuts().map { shortcut ->
            var id = shortcut.getExtra("uuid")
            // duplicating a container copies the ids with the shortcuts, so the second one gets its own
            if (id.isEmpty() || id.any { !it.isLetterOrDigit() && it != '-' } || !seen.add(id)) {
                id = UUID.randomUUID().toString()
                shortcut.putExtra("uuid", id)
                shortcut.saveData()
                seen.add(id)
            }
            val info = store.read(id)
            val resolved = info.program?.let(::File)
                ?: DosPaths.toAndroid(shortcut.path, DosPaths.withC(DosPaths.parse(shortcut.container.drives), driveC(shortcut.container).path))
                    ?.let(::File)
            val program = resolved?.takeIf { it.isFile }
            fun picture(kind: LibraryStore.Art) = store.art(id, kind)?.let { Picture(it, it.lastModified()) }
            Game(
                id, shortcut.name, shortcut.file, shortcut.container.id, shortcut.container.name, program, info,
                picture(LibraryStore.Art.COVER) ?: shortcut.customCoverArtPath.takeIf { it.isNotEmpty() }?.let(::File)
                    ?.takeIf { it.isFile }?.let { Picture(it, it.lastModified()) },
                picture(LibraryStore.Art.WIDE), picture(LibraryStore.Art.HERO), picture(LibraryStore.Art.LOGO),
                playtime.getLong(shortcut.name + "_playtime", 0),
                SteamPlay.appOf(shortcut),
                storeOf(shortcut, program),
                missingPath = resolved?.path,
            )
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    /**
     * The games the account owns and the phone does not hold: each has an entry of its own (its pictures, its trailer) and no shortcut.
     * An id that a shortcut already has is not listed twice.
     */
    fun pending(owned: List<OwnedGame>, installed: Set<String>): List<Game> {
        return owned.filter { it.id !in installed }.map { o ->
            val id = o.id
            var info = store.read(id)
            if (info.title == null) info = store.update(id) { it.copy(title = o.title, added = System.currentTimeMillis()) }
            fun picture(kind: LibraryStore.Art) = store.art(id, kind)?.let { Picture(it, it.lastModified()) }
            Game(
                id, o.title, File(""), -1, "", null, info,
                picture(LibraryStore.Art.COVER), picture(LibraryStore.Art.WIDE), picture(LibraryStore.Art.HERO), picture(LibraryStore.Art.LOGO),
                0, null, o.store, o.ref,
            )
        }
    }

    /** Removes the pictures and store facts looked up for a game, keeping the player's own. Returns the bytes freed. */
    fun forgetFetched(id: String): Long {
        if (store.read(id).artState == LibraryStore.ArtState.OWN) return 0
        var bytes = 0L
        LibraryStore.Art.entries.forEach {
            val file = store.artFile(id, it)
            val size = file.length()
            if (file.delete()) bytes += size
        }
        store.update(id) { it.copy(artState = LibraryStore.ArtState.NONE, details = "") }
        return bytes
    }

    /** Only the store's tall picture, so that a tile has a face while the rest is being looked for. */
    fun quickCover(owned: OwnedGame): Boolean {
        val target = store.artFile(owned.id, LibraryStore.Art.COVER)
        if (store.art(owned.id, LibraryStore.Art.COVER) != null || !online()) return false
        target.parentFile?.mkdirs()
        val next = File(target.path + ".new")
        next.delete()
        val urls = listOfNotNull(owned.tall, owned.wide)
        return (urls.isNotEmpty() && ArtFinder.download(urls, next) && next.renameTo(target)).also { if (!it) next.delete() }
    }

    /**
     * Finds the pictures, the trailer and the facts of a game that is not installed, by its title (a GOG game by its number). When no source
     * knows it, the store's own pictures are used. Returns whether anything was found.
     */
    fun lookUpOwned(owned: OwnedGame): Boolean {
        val id = owned.id
        var settled = !onlineArt
        if (onlineArt && online()) {
            val identity = GameIdentifier.Identity(
                owned.title, steamId = owned.key.toIntOrNull()?.takeIf { owned.store == Store.STEAM },
                gogId = owned.key.takeIf { owned.store == Store.GOG }, clue = GameIdentifier.Clue.FILE_NAME,
            )
            val match = finder().find(identity, null)
            if (match != null && store.apply(id, match)) return true
            settled = match == null
        }
        // the store's own pictures stand in; a later start looks again if the network was missing
        val fallback = mapOf(LibraryStore.Art.COVER to listOfNotNull(owned.tall, owned.wide), LibraryStore.Art.WIDE to listOfNotNull(owned.wide))
        var got = false
        for ((kind, urls) in fallback) {
            // a cover that quickCover brought counts as found
            if (store.art(id, kind) != null) got = true
            if (urls.isEmpty() || store.art(id, kind) != null || !online()) continue
            val next = File(store.artFile(id, kind).path + ".new")
            next.delete()
            if (ArtFinder.download(urls, next)) {
                store.artFile(id, kind).delete()
                got = next.renameTo(store.artFile(id, kind)) || got
            } else next.delete()
        }
        if (got || settled) store.update(id) { it.copy(artState = if (got) LibraryStore.ArtState.ICON else LibraryStore.ArtState.FOUND) }
        return got
    }

    /** The store behind a game: what it was added with, or else where its files are. */
    private fun storeOf(shortcut: Shortcut, program: File?): String? {
        shortcut.getExtra("store").takeIf { it == Store.GOG || it == Store.EPIC || it == Store.ITCH }?.let { return it }
        if (shortcut.getExtra("execArgs").contains("-epicapp=")) return Store.EPIC
        val path = program?.path ?: return null
        return when {
            "/OrionGames/Epic/" in path || "/files/epic/games/" in path -> Store.EPIC
            "/OrionGames/GOG/" in path || "/files/gog/games/" in path -> Store.GOG
            "/OrionGames/itch.io/" in path || "/files/itch/games/" in path -> Store.ITCH
            else -> null
        }
    }

    /** Once: containers and games still on the earlier "automatic" default move to the present one. */
    private fun adoptDefaultResolution() {
        if (prefs.getBoolean(KEY_DEFAULT_RESOLUTION, false)) return
        val manager = ContainerManager(app)
        manager.containers.filter { it.screenSize == DeviceScreen.AUTO }.forEach {
            it.screenSize = Container.DEFAULT_SCREEN_SIZE
            it.saveData()
        }
        manager.loadShortcuts().filter { it.getExtra("screenSize") == DeviceScreen.AUTO }.forEach {
            it.putExtra("screenSize", null)
            it.saveData()
        }
        prefs.edit().putBoolean(KEY_DEFAULT_RESOLUTION, true).apply()
    }

    /** Once: the overlays of DXML and DXVK, which used to be on without having been asked for, go off. */
    private fun adoptQuietOverlays() {
        if (prefs.getBoolean(KEY_QUIET_OVERLAYS, false)) return
        fun quiet(config: String) =
            if (Parts.read("dxwrapperConfig", config)["dxmlHud"] == "1") Parts.put("dxwrapperConfig", config, "dxmlHud", "0") else null
        fun withoutOldHud(variables: String): String? {
            val parts = Parts.read("envVars", variables)
            if (parts["DXVK_HUD"] != OLD_DXVK_HUD) return null
            parts.remove("DXVK_HUD")
            return Parts.write("envVars", parts)
        }
        val manager = ContainerManager(app)
        manager.containers.forEach { container ->
            val config = quiet(container.dxWrapperConfig)
            val variables = withoutOldHud(container.envVars)
            if (config == null && variables == null) return@forEach
            config?.let { container.dxWrapperConfig = it }
            variables?.let { container.envVars = it }
            container.saveData()
        }
        manager.loadShortcuts().forEach { shortcut ->
            val config = quiet(shortcut.getExtra("dxwrapperConfig"))
            val variables = withoutOldHud(shortcut.getExtra("envVars"))
            if (config == null && variables == null) return@forEach
            config?.let { shortcut.putExtra("dxwrapperConfig", it) }
            variables?.let { shortcut.putExtra("envVars", it.ifEmpty { null }) }
            shortcut.saveData()
        }
        prefs.edit().putBoolean(KEY_QUIET_OVERLAYS, true).apply()
    }

    /**
     * Once: every container and game that was set to the colour order RGBA goes back to Automatic. RGBA was a way round colours that came out
     * with red and blue swapped; the renderer now gets them right from the buffer itself, so a game left on RGBA would keep its old workaround.
     * A later choice of RGBA, made by hand, is kept.
     */
    private fun adoptAutomaticColours() {
        if (prefs.getBoolean(KEY_AUTOMATIC_COLOURS, false)) return
        fun automatic(config: String) =
            if (Parts.read("eglConfig", config)["surfaceFormat"] == "rgba8") Parts.put("eglConfig", config, "surfaceFormat", "bgra8") else null
        val manager = ContainerManager(app)
        manager.containers.forEach { container ->
            val config = automatic(container.eglConfig) ?: return@forEach
            container.eglConfig = config
            container.saveData()
        }
        manager.loadShortcuts().forEach { shortcut ->
            val config = automatic(shortcut.getExtra("eglConfig")) ?: return@forEach
            shortcut.putExtra("eglConfig", config)
            shortcut.saveData()
        }
        prefs.edit().putBoolean(KEY_AUTOMATIC_COLOURS, true).apply()
    }

    /** Once for each set of drivers Orion brings: unpacks this phone's, and moves on settings that name one that is gone. */
    private fun adoptBundledDrivers() {
        if (prefs.getBoolean(KEY_BUNDLED_DRIVERS, false)) return
        fun moved(config: String): String? {
            val parts = GraphicsDriverConfig.parseGraphicsDriverConfig(config)
            if (!BundledTurnip.isRetired(parts["version"].orEmpty())) return null
            parts["version"] = BundledTurnip.defaultDriver(app)
            return GraphicsDriverConfig.toGraphicsDriverConfig(parts)
        }
        val manager = ContainerManager(app)
        manager.containers.forEach { container ->
            moved(container.graphicsDriverConfig)?.let {
                container.graphicsDriverConfig = it
                container.saveData()
            }
        }
        manager.loadShortcuts().forEach { shortcut ->
            val own = shortcut.getExtra("graphicsDriverConfig")
            if (own.isEmpty()) return@forEach
            moved(own)?.let {
                shortcut.putExtra("graphicsDriverConfig", it)
                shortcut.saveData()
            }
        }
        AdrenotoolsManager(app).bringBundled()
        prefs.edit().putBoolean(KEY_BUNDLED_DRIVERS, true).apply()
    }

    /** What deleting this game from the phone for good would remove; see [GameFiles]. Walks the folder. */
    fun deletion(game: Game): GameFiles.Plan {
        val program = game.program ?: return GameFiles.Plan.Refused("Orion cannot find the game's program.")
        val folder = GameFiles.gameFolder(program) ?: return GameFiles.Plan.Refused("The program has no folder of its own.")
        val storage = storageRoots()
        val drives = cachedManager().containers.flatMap { DosPaths.parse(it.drives) }
            .map { it.target }.filter { it.isNotEmpty() }.map(::File)
        val others = games().filter { it.id != game.id }.mapNotNull { it.program }
        GameFiles.refusal(folder, storage, drives, others)?.let { return GameFiles.Plan.Refused(it) }
        val (files, bytes) = GameFiles.measure(folder)
        return GameFiles.Plan.Folder(folder, files, bytes)
    }

    /** The roots of the phone's, SD cards', USB OTG drives', and external app folders' storage. */
    internal fun storageRoots(): List<File> = StorageVolumes.allRoots(app)

    private fun driveC(container: Container) = File(container.rootDir, ".wine/drive_c")

    /** Whether the game's shortcut names its program, so that it can be pointed elsewhere. */
    internal fun canRetarget(game: Game): Boolean {
        val program = game.program ?: return false
        return game.shortcut.isFile && game.shortcut.readLines().any { DosPaths.retargeted(it, program.name, "C:\\x") != null }
    }

    /** Points a game at a different program the player chose (Change exe), whatever its name. */
    fun changeExe(game: Game, program: File) {
        val old = game.program ?: error("This game has no program to change from.")
        val container = checkNotNull(ContainerManager(app).getContainerById(game.containerId)) { "The game's container is not there" }
        val dos = reach(container, program)
        var found = false
        val text = game.shortcut.readLines().joinToString("") { line ->
            val next = DosPaths.retargeted(line, old.name, dos)
            if (next != null) found = true
            (next ?: line) + "\n"
        }
        check(found) { "The game's shortcut could not be rewritten" }
        val part = File(game.shortcut.path + ".part")
        part.writeText(text)
        check(part.renameTo(game.shortcut)) { "The game's shortcut could not be saved" }
        val cameFrom = store.read(game.id).cameFrom
        store.update(game.id) { it.copy(program = program.absolutePath, cameFrom = cameFrom) }
    }

    /** Points a game at its program's new place. */
    internal fun retarget(game: Game, program: File, cameFrom: String?) {
        val container = checkNotNull(ContainerManager(app).getContainerById(game.containerId)) { "The game's container is not there" }
        val dos = reach(container, program)
        var found = false
        val text = game.shortcut.readLines().joinToString("") { line ->
            val next = DosPaths.retargeted(line, program.name, dos)
            if (next != null) found = true
            (next ?: line) + "\n"
        }
        check(found) { "The game's shortcut could not be rewritten" }
        val part = File(game.shortcut.path + ".part")
        part.writeText(text)
        check(part.renameTo(game.shortcut)) { "The game's shortcut could not be saved" }
        store.update(game.id) { it.copy(program = program.absolutePath, cameFrom = cameFrom) }
    }

    /** Deletes the game's folder for good and takes its card out. The folder is looked at again first. */
    fun delete(game: Game) {
        when (val plan = deletion(game)) {
            is GameFiles.Plan.Refused -> error(plan.why)
            is GameFiles.Plan.Folder -> SafeFiles.delete(plan.folder)
        }
        remove(game)
    }

    /** The game that ran last and whose saves have not been looked at since, once. */
    @Synchronized
    /** The game last started, until it has been dealt with. */
    fun played(): String? = prefs.getString(KEY_PLAYED, null)

    fun takePlayed(): Game? {
        val id = prefs.getString(KEY_PLAYED, null) ?: return null
        prefs.edit().remove(KEY_PLAYED).apply()
        return games().firstOrNull { it.id == id }
    }

    /** What the dock said about the last start in a container. */
    fun dockReport(containerId: Int): DockReport? = cachedManager().getContainerById(containerId)?.let(SteamPlay::report)

    /** The folder of a container, where its Windows drive lies. */
    fun containerHome(containerId: Int): File? = cachedManager().getContainerById(containerId)?.rootDir

    private fun shortcutOf(game: Game, manager: ContainerManager = cachedManager()): Shortcut? {
        val container = manager.getContainerById(game.containerId) ?: return null
        return if (game.shortcut.isFile) Shortcut(container, game.shortcut) else null
    }

    /** Puts a program in the library and returns the new game's id. Pictures are fetched by [lookUp] or [applyMatch]. */
    suspend fun add(program: File, title: String, header: PeHeader?, choice: ContainerChoice, arguments: String = "", from: String? = null, id: String? = null): String {
        val container = resolve(choice)
        return withContext(Dispatchers.IO) {
            val dos = reach(container, program)
            val desktop = container.desktopDir.apply { mkdirs() }
            val name = DosPaths.unusedName(DosPaths.fileName(title)) { taken(desktop, it) }
            val file = File(desktop, "$name.desktop")
            file.writeText(DosPaths.desktopFile(name, ImageFs.find(app).wineprefix, dos))
            // a game that was in the library before it was installed keeps its id, and with it its pictures and trailer
            val id = id ?: UUID.randomUUID().toString()
            Shortcut(container, file).apply {
                putExtra("uuid", id)
                if (arguments.isNotBlank()) putExtra("execArgs", arguments.trim())
                if (from != null) putExtra("store", from)
                saveData()
            }
            store.update(id) {
                it.copy(program = program.absolutePath, title = name, details = header?.summary().orEmpty(), added = System.currentTimeMillis())
            }
            id
        }
    }

    /** The card of a game installed from Steam: it names the game's program, and is started through Valve's client. */
    suspend fun addSteam(program: File, dos: String, title: String, appId: Int, choice: ContainerChoice, id: String? = null): String {
        val container = resolve(choice)
        return withContext(Dispatchers.IO) {
            val desktop = container.desktopDir.apply { mkdirs() }
            val name = DosPaths.unusedName(DosPaths.fileName(title)) { taken(desktop, it) }
            val file = File(desktop, "$name.desktop")
            file.writeText(DosPaths.desktopFile(name, ImageFs.find(app).wineprefix, dos))
            // a game that was in the library before it was installed keeps its id, and with it its pictures and trailer
            val id = id ?: UUID.randomUUID().toString()
            Shortcut(container, file).apply {
                putExtra("uuid", id)
                putExtra(SteamPlay.EXTRA_APP, appId.toString())
                saveData()
            }
            store.update(id) { it.copy(program = program.absolutePath, title = name, steamId = appId.toString(), added = System.currentTimeMillis()) }
            id
        }
    }

    /** Which of Steam's launch entries Play starts for this card; null for Steam's own choice. */
    fun steamLaunch(game: Game): Int? = shortcutOf(game)?.getExtra(SteamPlay.EXTRA_LAUNCH)?.toIntOrNull()

    fun setSteamLaunch(game: Game, index: Int) {
        shortcutOf(game)?.apply {
            putExtra(SteamPlay.EXTRA_LAUNCH, index.toString())
            saveData()
        }
    }

    /** The program's Windows path in a container, mapping one more drive when none reaches it. */
    private fun reach(container: Container, program: File): String {
        // drive C is every container's own and is not written into its drive string
        DosPaths.toDos(program.absolutePath, listOf(DosPaths.Drive('C', driveC(container).path)))?.let { return it }
        val before = DosPaths.parse(container.drives)
        val drives = DosPaths.reaching(program.absolutePath, before)
        if (drives != before) {
            container.drives = DosPaths.format(drives)
            container.saveData()
        }
        return DosPaths.toDos(program.absolutePath, drives)!!
    }

    private fun taken(desktop: File, name: String) = File(desktop, "$name.desktop").exists() || File(desktop, "$name.lnk").exists()

    /** Finds out what a game is and gets its pictures; falls back to a cover made from the program's own icon. */
    fun lookUp(id: String, program: File): Boolean {
        val header = PeHeader.read(program)
        if (header != null) store.update(id) { it.copy(details = header.summary()) }
        // without a network nothing is decided: the next start tries again
        var settled = !onlineArt
        if (onlineArt && online()) {
            // a card from Steam already knows which game it is
            val known = store.read(id).takeIf { it.source == null }?.steamId?.toIntOrNull()
            val identity = GameIdentifier.identify(program).let { if (known != null) it.copy(steamId = known) else it }
            val match = finder().find(identity, header?.builtYear)
            if (match != null && store.apply(id, match)) return true
            settled = match == null
        }
        return useIconCover(id, program, settled)
    }

    fun online(): Boolean = app.getSystemService(ConnectivityManager::class.java).activeNetwork != null

    fun unmeteredNetwork(): Boolean = online() && !app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    /** Whether the game's trailer was chosen by an older rule than today's. */
    fun oldTrailer(game: Game): Boolean =
        onlineArt && !game.info.trailerOwn && game.info.steamId != null && game.info.trailerRule < ArtFinder.TRAILER_RULE

    /** Chooses the trailer again; the game's pictures stay. Without an answer from the store the next start tries again. */
    fun renewTrailer(id: String) {
        val steamId = store.read(id).steamId ?: return
        if (!online()) return
        val (trailer, clip) = finder().trailers(steamId) ?: return
        store.update(id) { it.copy(trailer = trailer, clip = clip, trailerRule = ArtFinder.TRAILER_RULE) }
    }

    /** Whether the game's background has yet to be looked over. A picture the user chose is left as it is. */
    fun unseenHero(game: Game): Boolean =
        onlineArt && game.info.artState == LibraryStore.ArtState.FOUND && game.info.steamId != null && game.info.heroRule < ArtFinder.HERO_RULE

    /** Replaces a background that is mostly black with one that fills the picture, where any source has such a one. */
    fun renewHero(id: String) {
        val steamId = store.read(id).steamId ?: return
        val hero = store.art(id, LibraryStore.Art.HERO)
        if (hero != null && !fills(hero)) {
            if (!online()) return
            val others = finder().heroes(steamId)
            if (others.isEmpty()) return
            val next = File(hero.path + ".try")
            for (url in others) {
                if (!ArtFinder.download(listOf(url), next) || !fills(next)) continue
                hero.delete()
                next.renameTo(hero)
                break
            }
            next.delete()
        }
        store.update(id) { it.copy(heroRule = ArtFinder.HERO_RULE) }
    }

    /** Whether a file is a picture with something on most of it. */
    private fun fills(file: File): Boolean {
        val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 4 }) ?: return false
        return FrameTrim.emptiness(bitmap.width, bitmap.height, bitmap::getPixel) == null
    }

    /** Every picture the stores have of a game, for the user to choose from. */
    fun artOffers(game: Game): Map<LibraryStore.Art, List<ArtFinder.Offer>> {
        val info = store.read(game.id)
        val source = ArtFinder.Source.entries.firstOrNull { it.name == info.source }
        return finder().offers(info.steamId, source, info.sourceId, info.title ?: game.name)
    }

    /** Takes a picture the user chose from the stores'; false when it could not be had. */
    fun useOffer(id: String, kind: LibraryStore.Art, offer: ArtFinder.Offer): Boolean {
        val target = store.artFile(id, kind)
        val next = File(target.path + ".pick")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (ArtFinder.download(offer.full, next)) BitmapFactory.decodeFile(next.path, bounds)
        if (bounds.outWidth <= 0) {
            next.delete()
            return false
        }
        target.delete()
        if (!next.renameTo(target)) return false
        store.update(id) { it.copy(artState = LibraryStore.ArtState.OWN) }
        return true
    }

    /** Takes a picture away, such as a logo the user would rather not have. */
    fun dropArt(id: String, kind: LibraryStore.Art) {
        store.artFile(id, kind).delete()
        store.update(id) { it.copy(artState = LibraryStore.ArtState.OWN) }
    }

    /** Sets the user's own trailer; null for none. */
    fun chooseTrailer(id: String, trailer: String?, clip: String? = null) {
        store.update(id) { it.copy(trailer = trailer, clip = clip, trailerOwn = true) }
    }

    /** Goes back to the store's trailer. */
    fun automaticTrailer(id: String) {
        store.update(id) { it.copy(trailerOwn = false, trailerRule = 0) }
        renewTrailer(id)
    }

    /** Applies a match the user chose. */
    fun applyMatch(id: String, match: ArtFinder.Match): Boolean = store.apply(id, finder().complete(match))

    /** [settled]: no store has this game, so it is not looked up again on its own. */
    fun useIconCover(id: String, program: File, settled: Boolean = true): Boolean {
        var made = store.art(id, LibraryStore.Art.COVER) != null
        if (!made) {
            val target = store.artFile(id, LibraryStore.Art.COVER)
            target.parentFile?.mkdirs()
            made = program.isFile && ExeIconExtractor.extractCover(program, target)
        }
        if (settled) store.update(id) { it.copy(artState = LibraryStore.ArtState.ICON) }
        return made
    }

    /** Whether the game's pictures are still to be looked for. A cover the user set in the old screens stays. */
    fun needsArt(game: Game): Boolean = (game.program != null || game.pending != null) && game.info.artState == LibraryStore.ArtState.NONE &&
        (game.cover == null || game.cover.file == store.artFile(game.id, LibraryStore.Art.COVER))

    /** A picture from the user's own files. */
    fun useOwnPicture(id: String, kind: LibraryStore.Art, open: () -> InputStream?): Boolean {
        val bytes = open()?.use { it.readBytes() } ?: return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return false
        val options = BitmapFactory.Options().apply {
            inSampleSize = generateSequence(1) { it * 2 }.first { maxOf(bounds.outWidth, bounds.outHeight) / (it * 2) < 1920 }
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return false
        val target = store.artFile(id, kind)
        target.parentFile?.mkdirs()
        target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        store.update(id) { it.copy(artState = LibraryStore.ArtState.OWN) }
        return true
    }

    fun setFavourite(id: String, favourite: Boolean) {
        store.update(id) { it.copy(favourite = favourite) }
    }

    fun setTags(id: String, tags: List<String>) {
        store.update(id) { it.copy(tags = tags) }
    }

    fun rename(game: Game, title: String) {
        val shortcut = shortcutOf(game) ?: return
        val wanted = DosPaths.fileName(title)
        if (wanted == game.name) return
        val folder = game.shortcut.parentFile ?: return
        val name = if (wanted.equals(game.name, ignoreCase = true)) wanted else DosPaths.unusedName(wanted) { taken(folder, it) }
        val lnk = File(folder, game.name + ".lnk")
        if (!shortcut.file.renameTo(File(folder, "$name.desktop"))) return
        if (lnk.exists()) lnk.renameTo(File(folder, "$name.lnk"))
        val stats = app.getSharedPreferences("playtime_stats", Context.MODE_PRIVATE)
        stats.edit()
            .putLong(name + "_playtime", stats.getLong(game.name + "_playtime", 0))
            .putInt(name + "_play_count", stats.getInt(game.name + "_play_count", 0))
            .apply()
    }

    /** Takes a game out of the library. The game's files are not touched. */
    fun remove(game: Game) {
        val folder = game.shortcut.parentFile
        // a link of the same name would turn into a shortcut again
        if (folder != null) File(folder, game.name + ".lnk").delete()
        game.shortcut.delete()
        store.delete(game.id)
        collections.forget(game.id)
    }

    suspend fun move(game: Game, choice: ContainerChoice) {
        val target = resolve(choice)
        if (target.id == game.containerId) return
        withContext(Dispatchers.IO) { moveShortcut(game, target) }
    }

    private fun moveShortcut(game: Game, target: Container) {
        val source = shortcutOf(game) ?: return
        // files Orion put on the old container's drive C go along; a rename does, as both lie in Orion's storage
        val brought = if (game.steamApp == null) bringAlong(game, source.container, target) else null
        val desktop = target.desktopDir.apply { mkdirs() }
        val name = DosPaths.unusedName(game.name) { taken(desktop, it) }
        val file = File(desktop, "$name.desktop")
        source.file.copyTo(file)
        source.iconFile?.takeIf { it.isFile }?.let { icon ->
            icon.copyTo(File(target.getIconsDir(64), icon.name), overwrite = true)
        }
        // a cover kept inside the old container would be lost with it
        source.customCoverArtPath.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf { it.isFile && store.art(game.id, LibraryStore.Art.COVER) == null }?.let {
            it.copyTo(store.artFile(game.id, LibraryStore.Art.COVER).apply { parentFile?.mkdirs() }, overwrite = true)
            store.update(game.id) { info -> info.copy(artState = LibraryStore.ArtState.OWN) }
        }
        val moved = Shortcut(target, file)
        moved.putExtra("customCoverArtPath", null)
        val program = brought ?: game.program
        // a Steam game's path is the same in every container: the Steam folder is linked in when it starts
        if (program != null && SteamPlay.appOf(moved) == null) {
            val dos = reach(target, program)
            val arguments = moved.getExtra("execArgs")
            file.writeText(DosPaths.desktopFile(name, ImageFs.find(app).wineprefix, dos))
            if (arguments.isNotEmpty()) moved.putExtra("execArgs", arguments)
        }
        moved.saveData()
        File(source.file.parentFile, game.name + ".lnk").delete()
        source.file.delete()
    }

    /** Moves a game's folder from one container's drive C to another's; returns where its program is now. */
    private fun bringAlong(game: Game, from: Container, to: Container): File? {
        val program = game.program?.absoluteFile ?: return null
        if (store.read(game.id).cameFrom == null) return null
        val games = File(driveC(from), "Games").absoluteFile
        if (!program.path.startsWith(games.path + "/")) return null
        val inside = program.relativeTo(games).path
        val folder = File(games, inside.substringBefore('/'))
        val there = File(driveC(to), "Games")
        check(there.isDirectory || there.mkdirs()) { "The other container's drive C cannot be written" }
        val place = File(there, DosPaths.unusedName(folder.name) { File(there, it).exists() })
        check(folder.renameTo(place)) { "The game's files could not be taken along" }
        val now = File(place, inside.substringAfter('/'))
        store.update(game.id) { it.copy(program = now.absolutePath) }
        return now
    }

    /**
     * Explains why [game] cannot be launched right now, or returns null when its executable is ready.
     */
    fun playBlocker(game: Game, fileAccess: Boolean): String? {
        if (game.pending != null) return null
        val program = game.program
        if (program != null && program.isFile) return null
        val recordedPath = game.info.program ?: game.missingPath
        if (StorageVolumes.isRemovablePath(app, recordedPath)) {
            return "The SD card or USB drive holding this game was not found."
        }
        val inOwnDir = recordedPath?.startsWith(app.filesDir.path.trimEnd('/') + "/") == true
        return if (fileAccess || inOwnDir) "The program file was not found on the phone."
        else "Orion needs file access to see the program."
    }

    suspend fun launch(activity: Activity, game: Game, wait: (String) -> Unit = {}) {
        val (shortcut, steam) = withContext(Dispatchers.IO) {
            val shortcut = shortcutOf(game) ?: return@withContext null
            // what the container is set to may be a version that was never downloaded: it comes now, or the game does not start
            OptionalPacks.ensure(app, shortcut, wait)
            val steam = game.steamApp != null
            if (steam) {
                SteamPlay(app).prepare(shortcut.container, shortcut)
            }
            if (game.store == Store.GOG) com.orion.emu.gog.GogCloudSaves.beforePlay(app, game.program, shortcut.container.rootDir)
            if (game.store == Store.EPIC) {
                com.orion.emu.epic.EpicCloudSaves.beforePlay(app, game.program, shortcut.container.rootDir)
                com.orion.emu.epic.EpicLaunch.prepare(app, game, shortcut.file.path)
            }
            // the app restarts when a game ends; the new one brings the user back to the game and looks after its saves
            prefs.edit().putString(KEY_RETURN, game.id).putString(KEY_PLAYED, game.id).apply()
            store.update(game.id) { it.copy(lastPlayed = System.currentTimeMillis()) }
            shortcut to steam
        } ?: return
        activity.startActivity(Intent(activity, XServerDisplayActivity::class.java).apply {
            putExtra("container_id", game.containerId)
            putExtra("shortcut_path", game.shortcut.path)
            putExtra("shortcut_name", game.name)
            putExtra("disableXinput", shortcut.getExtra("disableXinput", "0"))
            if (steam) putExtra(SteamPlay.INTENT_PREPARED, true)
        })
    }

    /** Runs a program of a container without adding it to the library; the file explorer uses this. */
    fun launchProgram(activity: Activity, containerId: Int, program: File, title: String) {
        val container = ContainerManager(app).getContainerById(containerId)
            ?: throw IllegalStateException("Container not found")
        val dos = reach(container, program)
        val dir = File(app.cacheDir, "launchers").apply { mkdirs() }
        val name = DosPaths.fileName(title)
        val file = File(dir, "${System.currentTimeMillis()}-$name.desktop")
        file.writeText(DosPaths.desktopFile(name, ImageFs.find(app).wineprefix, dos))
        activity.startActivity(Intent(activity, XServerDisplayActivity::class.java).apply {
            putExtra("container_id", containerId)
            putExtra("shortcut_path", file.path)
            putExtra("shortcut_name", title)
        })
    }

    /** The container, and the game if it was a game's settings, that a session with no game was started from, once. */
    fun takeReturnSetup(): Pair<Int, String?>? = prefs.getString(KEY_RETURN_SETUP, null)?.also { prefs.edit().remove(KEY_RETURN_SETUP).apply() }
        ?.split(':', limit = 2)?.let { (id, game) -> id.toIntOrNull()?.let { it to game.ifEmpty { null } } }

    /** The game that was last started, once. */
    fun takeReturnPage(): String? = prefs.getString(KEY_RETURN, null)?.also { prefs.edit().remove(KEY_RETURN).apply() }

    // ---------------------------------------------------------------- per-game settings

    fun settings(game: Game): GameSettings? {
        val shortcut = shortcutOf(game) ?: return null
        val container = shortcut.container
        val wrapperName = shortcut.getExtra("dxwrapper", container.dxWrapper)
        val configText = shortcut.getExtra("dxwrapperConfig", container.dxWrapperConfig)
        val wrapper = DXMLPolicy.wrapperOf(wrapperName, configText)
        val config = DXVKConfig.parseConfig(DXMLPolicy.configOf(wrapperName, configText))
        val limit = if (DXMLPolicy.isDxml(wrapper)) config.get("dxmlFrameLimit") else config.get("framerate")
        return GameSettings(
            resolution = shortcut.getExtra("screenSize", container.screenSize),
            wrapper = wrapper,
            vulkanWrapper = VulkanWrappers.of(
                com.orion.emu.core.GraphicsDriverConfig.parseGraphicsDriverConfig(shortcut.getExtra("graphicsDriverConfig", container.graphicsDriverConfig)), false,
            ).id,
            overlay = shortcut.getExtra("orionOverlay").ifEmpty { overlayByDefault(container) } == "1",
            dxmlOverlay = if (config.getBoolean("dxmlHud", false)) config.get("dxmlHudTheme", "glass") else "off",
            dxvkOverlay = config.get("dxvkHud"),
            dxvkVersion = config.get("version"),
            frameLimit = limit.takeUnless { it.isEmpty() || it == "0" } ?: "off",
            controlsProfile = shortcut.getExtra("controlsProfile").let { saved ->
                if (saved == TouchscreenGestures.CHOICE) TouchscreenGestures.CHOICE_ID else saved.toIntOrNull()?.takeIf { it > 0 }
            },
            arguments = shortcut.getExtra("execArgs"),
            changed = OVERRIDES.any { shortcut.getExtra(it).isNotEmpty() },
            engine = game.program?.let(GameEngine::of),
            tellResolution = shortcut.getExtra("tellResolution") != "0",
        )
    }

    /** The quick settings of a game's page, stored the way the full settings are: only what differs from the container. */
    fun saveSettings(game: Game, before: GameSettings, after: GameSettings) {
        var setup = setup(game.containerId, game) ?: return
        val changes = LinkedHashMap<String, String?>()
        fun put(option: Option, value: String) {
            val (next, stored) = setup.with(option, value)
            setup = next
            changes.putAll(stored)
        }
        if (after.resolution != before.resolution) put(Option("screenSize"), after.resolution)
        if (after.tellResolution != before.tellResolution) put(Option("tellResolution", fallback = "1"), if (after.tellResolution) "1" else "0")
        if (after.wrapper != before.wrapper) put(Option("dxwrapper"), after.wrapper)
        if (after.overlay != before.overlay) put(Option("orionOverlay"), if (after.overlay) "1" else "0")
        if (after.dxmlOverlay != before.dxmlOverlay) {
            put(Option("dxwrapperConfig", "dxmlHud", "0"), if (after.dxmlOverlay == "off") "0" else "1")
            if (after.dxmlOverlay != "off") put(Option("dxwrapperConfig", "dxmlHudTheme", "glass"), after.dxmlOverlay)
        }
        if (after.dxvkOverlay != before.dxvkOverlay) put(Option("dxwrapperConfig", "dxvkHud"), after.dxvkOverlay)
        // each wrapper keeps the limit under its own name, so it goes along when the wrapper changes
        if (after.frameLimit != before.frameLimit || after.wrapper != before.wrapper) {
            if (DXMLPolicy.isDxml(after.wrapper)) put(Option("dxwrapperConfig", "dxmlFrameLimit", "off"), after.frameLimit)
            else put(Option("dxwrapperConfig", "framerate", "0"), after.frameLimit.toIntOrNull()?.toString() ?: "0")
        }
        if (after.controlsProfile != before.controlsProfile) put(
            Option("controlsProfile"),
            if (after.controlsProfile == TouchscreenGestures.CHOICE_ID) TouchscreenGestures.CHOICE else after.controlsProfile?.toString().orEmpty(),
        )
        if (after.arguments != before.arguments) put(Option("execArgs"), after.arguments.trim())
        saveSetup(game.containerId, game, changes)
    }

    /** Whether Orion's overlay shows in a game that has no wish of its own. */
    private fun overlayByDefault(container: Container): String =
        if (HudSettings.load(prefs, container.isShowFPS).style != PerformanceHud.Style.OFF) "1" else "0"

    fun resetSettings(game: Game) {
        val shortcut = shortcutOf(game) ?: return
        OVERRIDES.forEach { shortcut.putExtra(it, null) }
        shortcut.saveData()
    }

    /** The choices of "Touch controls": the layouts, with the touchscreen mouse under Virtual Gamepad. */
    fun controlProfiles(): List<Pair<Int, String>> {
        val layouts = InputControlsManager(app).profiles.map { it.id to it.name }
        val at = layouts.indexOfFirst { it.second == "Virtual Gamepad" }.let { if (it < 0) layouts.size else it + 1 }
        return layouts.take(at) + (TouchscreenGestures.CHOICE_ID to "Touchscreen mouse") + layouts.drop(at)
    }

    // ---------------------------------------------------------------- all settings

    /** Everything that can be set for a container, or, with [game], for that game in it. */
    fun setup(containerId: Int, game: Game?): Setup? {
        if (!systemReady()) return null
        val manager = cachedManager()
        val container = manager.getContainerById(containerId) ?: return null
        val contents = ContentsManager(app).apply { syncContents() }
        val arm64ec = WineInfo.fromIdentifier(app, contents, container.wineVersion).isArm64EC
        val own = containerValues(container, arm64ec)
        if (game == null) return Setup(container.id, null, container.name, own, null, arm64ec)

        val shortcut = shortcutOf(game, manager) ?: return null
        val base = LinkedHashMap(own.filterKeys { it !in CONTAINER_ONLY })
        base["envVars"] = ""
        // a 32-bit game starts on the cores its container gives to 32-bit programs
        if (game.program?.let(PeHeader::read)?.bits == 32) base["cpuList"] = own.getValue("cpuListWoW64")
        base["execArgs"] = ""
        base["controlsProfile"] = ""
        base["simTouchScreen"] = "0"
        base["relativeMouse"] = "1"
        base["dynamicJoysticks"] = if (prefs.getBoolean("dynamic_joysticks", false)) "1" else "0"
        base["directController"] = "1"
        base["stickUpdateRate"] = "auto"
        base["controllerIdentity"] = "generic"
        base["rumbleTarget"] = "controller"
        base["rumbleIntensity"] = "100"
        base["rumbleMotors"] = "both"
        base["tellResolution"] = "1"
        base["fakeResolution"] = ""
        base["orionOverlay"] = overlayByDefault(container)
        val values = LinkedHashMap(base)
        for (field in base.keys) {
            val stored = shortcut.getExtra(field, NOT_SET)
            if (stored == NOT_SET) continue
            values[field] = if (field in COMBINED) over(field, base.getValue(field), stored) else stored
        }
        val wrapper = shortcut.getExtra("dxwrapper", container.dxWrapper)
        val config = shortcut.getExtra("dxwrapperConfig", container.dxWrapperConfig)
        values["dxwrapper"] = DXMLPolicy.wrapperOf(wrapper, config)
        values["dxwrapperConfig"] = wrapperConfig(wrapper, config, arm64ec)
        val ownSync = shortcut.getExtra(com.orion.emu.core.WineSync.KEY, NOT_SET)
        if (ownSync == NOT_SET) {
            com.orion.emu.core.WineSync.inferFromEnvVars(shortcut.getExtra("envVars"))?.let { values[com.orion.emu.core.WineSync.KEY] = it }
        }
        return Setup(container.id, game.id, game.name, values, base, arm64ec, container.envVars)
    }

    /** [stored] laid over [under], so that an entry an older save lacks still has a value. */
    private fun over(field: String, under: String, stored: String): String {
        val parts = Parts.read(field, under)
        parts.putAll(Parts.read(field, stored))
        return Parts.write(field, parts)
    }

    private fun wrapperConfig(wrapper: String, stored: String, arm64ec: Boolean): String {
        val config = over("dxwrapperConfig", Container.DEFAULT_DXWRAPPERCONFIG, DXMLPolicy.configOf(wrapper, stored))
        // the bundled DXML is named differently for the two kinds of Wine
        val version = Parts.read("dxwrapperConfig", config)["dxmlVersion"].orEmpty()
        return Parts.put("dxwrapperConfig", config, "dxmlVersion", DXMLPolicy.versionFor(app, version, arm64ec))
    }

    private fun containerValues(c: Container, arm64ec: Boolean): LinkedHashMap<String, String> = linkedMapOf(
        "name" to c.name,
        "screenSize" to c.screenSize,
        "displayBackend" to c.getExtra("displayBackend", "egl"),
        "pureDisplayX" to c.getExtra("pureDisplayX", "0"),
        "fullscreenStretched" to if (c.isFullscreenStretched) "1" else "0",
        "syncMode" to com.orion.emu.core.WineSync.resolve(c.getExtra(com.orion.emu.core.WineSync.KEY, ""), null, c.envVars, null),
        "eglConfig" to DisplayConfig.parse(c.eglConfig).toString(),
        "dxwrapper" to DXMLPolicy.wrapperOf(c.dxWrapper, c.dxWrapperConfig),
        "dxwrapperConfig" to wrapperConfig(c.dxWrapper, c.dxWrapperConfig, arm64ec),
        "graphicsDriver" to c.graphicsDriver,
        "graphicsDriverConfig" to over("graphicsDriverConfig", Container.DEFAULT_GRAPHICSDRIVERCONFIG, c.graphicsDriverConfig),
        "bcnConfig" to BCnConfig.parseConfig(c.bCnConfig).toString(),
        "audioDriver" to c.audioDriver,
        "midiSoundFont" to c.midiSoundFont,
        "microphone" to c.getExtra("microphone").ifEmpty {
            if (com.orion.emu.core.DirectAudioSupport.isMicEnabledInEnv(c.envVars) || prefs.getBoolean("microphone_for_games", false)) "1" else "0"
        },
        "emulator" to (c.emulator?.lowercase() ?: if (arm64ec) "fexcore" else "box64"),
        "fexcoreVersion" to (c.fexCoreVersion ?: DefaultVersion.FEXCORE),
        "fexcorePreset" to c.fexCorePreset,
        "box64Version" to (c.box64Version ?: if (arm64ec) DefaultVersion.WOWBOX64 else DefaultVersion.BOX64),
        "box64ecVersion" to c.box64ECVersion.orEmpty(),
        "box64Preset" to c.box64Preset,
        "cpuList" to c.getCPUList(true),
        "cpuListWoW64" to c.getCPUListWoW64(true),
        "syncCpuTopology" to c.getExtra("syncCpuTopology", "0"),
        "lc_all" to c.lC_ALL,
        "startupSelection" to c.startupSelection.toString(),
        "wincomponents" to over("wincomponents", Container.DEFAULT_WINCOMPONENTS, c.winComponents),
        "dllOverrides" to c.getDllOverrides(),
        "blockNetwork" to c.getExtra("blockNetwork", "0"),
        "runAsAdmin" to c.getExtra("runAsAdmin", "0"),
        "ramBoosterEnabled" to c.getExtra("ramBoosterEnabled", "0"),
        "ramBoosterToastEnabled" to c.getExtra("ramBoosterToastEnabled", "1"),
        "ramBoosterProfile" to c.getExtra("ramBoosterProfile", "smart"),
        "sustainedPerformance" to c.getExtra("sustainedPerformance", "0"),
        "forceSsbs" to c.getExtra("forceSsbs", "1"),
        "logConfig" to c.getExtra("logConfig", ""),
        "envVars" to c.envVars,
        "drives" to c.drives,
        "desktopTheme" to c.desktopTheme,
        "mouseWarp" to mouseWarp(c),
        "wineVersion" to c.wineVersion,
    )

    private fun registry(c: Container) = File(c.rootDir, ".wine/user.reg")

    private fun mouseWarp(c: Container): String = WineRegistryEditor(registry(c)).use {
        it.getStringValue("Software\\Wine\\DirectInput", "MouseWarpOverride", "disable")
    }

    /** Stores [changes] of a container's settings, or of [game]'s own; null gives a game's setting back to its container. */
    fun saveSetup(containerId: Int, game: Game?, changes: Map<String, String?>) {
        val manager = ContainerManager(app)
        if (game != null) {
            val shortcut = shortcutOf(game, manager) ?: return
            changes.forEach { (field, value) -> shortcut.putExtra(field, value) }
            if (changes.containsKey(com.orion.emu.core.WineSync.KEY)) {
                val cleanedEnv = com.orion.emu.core.WineSync.stripSyncEnvVars(shortcut.getExtra("envVars"))
                shortcut.putExtra("envVars", cleanedEnv.ifEmpty { null })
            }
            shortcut.saveData()
            return
        }
        val c = manager.getContainerById(containerId) ?: return
        val contents = ContentsManager(app).apply { syncContents() }
        val before = containerValues(c, WineInfo.fromIdentifier(app, contents, c.wineVersion).isArm64EC)
        for ((field, value) in changes) {
            if (value == null) continue
            when (field) {
                "name" -> if (value.isNotBlank()) c.name = value.trim()
                "screenSize" -> c.screenSize = value
                "displayBackend" -> c.putExtra("displayBackend", value)
                "pureDisplayX" -> c.putExtra("pureDisplayX", value)
                "fullscreenStretched" -> c.isFullscreenStretched = value == "1"
                "syncMode" -> {
                    c.putExtra(com.orion.emu.core.WineSync.KEY, com.orion.emu.core.WineSync.normalize(value))
                    c.envVars = com.orion.emu.core.WineSync.stripSyncEnvVars(c.envVars)
                }
                "eglConfig" -> c.eglConfig = value
                "dxwrapper" -> c.dxWrapper = value
                "dxwrapperConfig" -> c.dxWrapperConfig = value
                "graphicsDriver" -> c.graphicsDriver = value
                "graphicsDriverConfig" -> c.graphicsDriverConfig = value
                "bcnConfig" -> c.bCnConfig = value
                "audioDriver" -> c.audioDriver = value
                "midiSoundFont" -> c.setMidiSoundFont(value)
                "microphone" -> c.putExtra("microphone", value)
                "emulator" -> c.emulator = value
                "fexcoreVersion" -> c.fexCoreVersion = value
                "fexcorePreset" -> c.fexCorePreset = value
                "box64Version" -> c.box64Version = value
                "box64ecVersion" -> c.box64ECVersion = value
                "box64Preset" -> c.box64Preset = value
                "cpuList" -> c.cpuList = value
                "cpuListWoW64" -> c.cpuListWoW64 = value
                "syncCpuTopology" -> c.putExtra("syncCpuTopology", value)
                "lc_all" -> c.lC_ALL = value
                "startupSelection" -> c.startupSelection = value.toByte()
                "wincomponents" -> c.winComponents = value
                "dllOverrides" -> c.dllOverrides = value
                "blockNetwork" -> c.putExtra("blockNetwork", value)
                "runAsAdmin" -> c.putExtra("runAsAdmin", value)
                "ramBoosterEnabled" -> c.putExtra("ramBoosterEnabled", value)
                "ramBoosterToastEnabled" -> c.putExtra("ramBoosterToastEnabled", value)
                "ramBoosterProfile" -> c.putExtra("ramBoosterProfile", value)
                "sustainedPerformance" -> c.putExtra("sustainedPerformance", value)
                "forceSsbs" -> c.putExtra("forceSsbs", value)
                "logConfig" -> c.putExtra("logConfig", value)
                "envVars" -> c.envVars = value
                "drives" -> c.drives = value
                "desktopTheme" -> c.desktopTheme = value
                "mouseWarp" -> WineRegistryEditor(registry(c)).use {
                    it.setStringValue("Software\\Wine\\DirectInput", "MouseWarpOverride", value)
                }
            }
        }
        c.saveData()
        carryOver(manager, c.id, before, changes)
    }

    /** Games with their own copy of a changed value take over the entries they had not changed themselves. */
    private fun carryOver(manager: ContainerManager, containerId: Int, before: Map<String, String>, changes: Map<String, String?>) {
        val parted = changes.filter { it.key in Parts.PARTED && it.value != null }
        if (parted.isEmpty()) return
        for (shortcut in manager.loadShortcuts()) {
            if (shortcut.container.id != containerId) continue
            var changed = false
            for ((field, after) in parted) {
                val own = shortcut.getExtra(field, NOT_SET)
                if (own == NOT_SET || own.isEmpty()) continue
                val next = Parts.follow(field, own, before.getValue(field), after!!)
                if (next == own) continue
                shortcut.putExtra(field, next)
                changed = true
            }
            if (changed) shortcut.saveData()
        }
    }

    /** Takes a picture for the desktops; null when it is none. */
    fun useWallpaper(uri: Uri): Long? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        // no desktop is larger than this, and the launcher decodes the whole picture
        var shrink = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / shrink > 2560) shrink *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = shrink }
        val picture = app.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val file = WineThemeManager.getUserWallpaperFile(app)
        file.parentFile?.mkdirs()
        file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        picture.recycle()
        return file.lastModified()
    }

    suspend fun addSoundFont(uri: Uri): String {
        val name = FileUtils.getUriFileName(app, uri) ?: error("The file has no name")
        suspendCoroutine<Unit> { done ->
            MidiManager.installSF2File(app, uri, object : MidiManager.OnSoundFontInstalledCallback {
                override fun onSuccess() = done.resume(Unit)
                override fun onFailed(reason: Int) = done.resumeWithException(
                    IllegalStateException(
                        when (reason) {
                            MidiManager.ERROR_EXIST -> "A sound font with that name is already there"
                            MidiManager.ERROR_BADFORMAT -> "That file is not a sound font"
                            else -> "The sound font could not be added"
                        },
                    ),
                )
            })
        }
        return name
    }

    /** The Wine and Proton builds that are installed: the one that came in the system, and the ones that were added. */
    fun wineVersions(): List<String> {
        val imageFs = ImageFs.find(app)
        val inSystem = app.resources.getStringArray(R.array.wine_entries).filter { File(imageFs.rootDir, "opt/$it/bin").isDirectory }
        val contents = ContentsManager(app).apply { syncContents() }
        return (inSystem +
            listOf(ContentProfile.ContentType.CONTENT_TYPE_WINE, ContentProfile.ContentType.CONTENT_TYPE_PROTON)
                .flatMap { contents.getProfiles(it).orEmpty() }.filter { it.remoteUrl == null }.map(ContentsManager::getEntryName)).distinct()
    }

    fun hasWine(): Boolean = wineVersions().isNotEmpty()

    /** Containers made with an older build of a Wine that Orion also has installed in a newer one. */
    class WineSwitch(val from: String, val to: String, val name: String, val containers: List<String>)

    /**
     * Where a container could take up the newer build of the Wine it was made with. Only builds that came from Orion's
     * own servers ([origins]) are offered, and only of the same name: a Wine from another source is never swapped in.
     */
    fun wineSwitches(origins: Set<String>): List<WineSwitch> {
        val contents = ContentsManager(app).apply { syncContents() }
        val installed = listOf(ContentProfile.ContentType.CONTENT_TYPE_WINE, ContentProfile.ContentType.CONTENT_TYPE_PROTON)
            .flatMap { contents.getProfiles(it).orEmpty() }
            .filter { it.remoteUrl == null && it.sourceUrl != null && originOf(it.sourceUrl) in origins }
        val containers = cachedManager().containers
        val found = ArrayList<WineSwitch>()
        for (group in installed.groupBy { it.type to it.verName.lowercase() }.values) {
            val newest = group.maxByOrNull { it.verCode } ?: continue
            val target = ContentsManager.getEntryName(newest)
            for (old in group.filter { it.verCode < newest.verCode }) {
                val entry = ContentsManager.getEntryName(old)
                val using = containers.filter { it.wineVersion.equals(entry, ignoreCase = true) }
                if (using.isNotEmpty()) found += WineSwitch(entry, target, "${newest.verName} ${newest.verCode}", using.map { it.name })
            }
        }
        return found
    }

    class Switched(val moved: Int, val failed: Int, val running: Boolean = false, val freed: Long = 0)

    /**
     * Moves the containers that use [from] to [to]. The new build's own Windows files are laid over each container, as
     * when one is made, except what is the player's: the user folders (saves, documents), the registry and the drive
     * links. The stamps that say what was set up are reset, so the next start puts the patches, the graphics wrapper
     * and the Windows components in again against the new files. A container whose files cannot be laid stays as it was.
     */
    fun switchWine(from: String, to: String, removeOld: Boolean = false): Switched {
        if (ProcessHelper.listRunningWineProcesses().isNotEmpty()) return Switched(0, 0, running = true)
        var moved = 0
        var failed = 0
        val manager = ContainerManager(app)
        val contents = ContentsManager(app).apply { syncContents() }
        for (c in manager.containers) {
            if (!c.wineVersion.equals(from, ignoreCase = true)) continue
            // a newer Wine brings the prefix up to date when it starts; the registry from before is kept, to go back with
            SwitchUndo.save(c.rootDir, SwitchUndo.WINE, from, to)
            if (!layWine(manager, contents, c, to)) { SwitchUndo.drop(c.rootDir, SwitchUndo.WINE); failed++; continue }
            c.wineVersion = to
            resetSetUp(c)
            c.saveData()
            moved++
        }
        var freed = 0L
        if (removeOld && moved > 0 && failed == 0) freed = removeBuild(contents, manager.containers, from, to)
        return Switched(moved, failed, freed = freed)
    }

    /** The new build's own Windows files, laid over a container except what is the player's: user folders, registry, drive links. */
    private fun layWine(manager: ContainerManager, contents: ContentsManager, c: Container, wine: String): Boolean {
        val player = listOf(".wine/drive_c/users", ".wine/user.reg", ".wine/userdef.reg", ".wine/system.reg", ".wine/dosdevices")
        val root = c.rootDir.absolutePath + File.separator
        return runCatching {
            manager.extractContainerPatternFile(c, wine, contents, c.rootDir, true) { file, _ ->
                val inside = file.absolutePath.removePrefix(root).replace(File.separatorChar, '/')
                if (player.any { inside == it || inside.startsWith("$it/") }) null else file
            }
        }.getOrDefault(false)
    }

    /** What was set up against the old files is set up again on the next start. */
    private fun resetSetUp(c: Container) {
        c.putExtra("imgVersion", "0")
        c.putExtra("dxwrapper", null)
        c.putExtra("wincomponents", "switched=1")
        c.putExtra("desktopTheme", null)
    }

    /** Takes the older build off the phone once no container is on it. Returns the bytes freed. */
    private fun removeBuild(contents: ContentsManager, containers: List<Container>, from: String, to: String): Long {
        if (containers.any { it.wineVersion.equals(from, ignoreCase = true) }) return 0
        val profile = contents.getProfileByEntryName(from) ?: return 0
        val dir = ContentsManager.getInstallDir(app, profile)
        val size = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
        SwitchUndo.dropAllTo(containers.map(::targetOf), SwitchUndo.WINE, from)
        if (prefs.getString(KEY_DEFAULT_WINE, null).equals(from, ignoreCase = true)) chooseDefaultWine(to)
        contents.removeContent(profile)
        return if (dir.exists()) 0 else size
    }

    /** The size on the phone of an installed Wine, for the question before it is removed. */
    fun wineSize(entry: String): Long {
        val profile = ContentsManager(app).apply { syncContents() }.getProfileByEntryName(entry) ?: return 0
        return ContentsManager.getInstallDir(app, profile).walkBottomUp().filter { it.isFile }.sumOf { it.length() }
    }

    /** The switches a player can still undo. */
    fun undoable(): List<SwitchUndo.Entry> = SwitchUndo.list(cachedManager().containers.map(::targetOf))

    private fun targetOf(c: Container) = SwitchUndo.Target(c.id, c.name, c.rootDir, c.wineVersion, c.fexCoreVersion, c.box64Version)

    /** Puts a container back on the build before a switch. Returns what went wrong, or null. */
    fun undoSwitch(entry: SwitchUndo.Entry): String? {
        if (ProcessHelper.listRunningWineProcesses().isNotEmpty()) return "A game is running. Close it first."
        val manager = ContainerManager(app)
        val c = manager.containers.firstOrNull { it.id == entry.containerId } ?: return "That container is gone"
        when (entry.kind) {
            SwitchUndo.WINE -> {
                val contents = ContentsManager(app).apply { syncContents() }
                if (contents.getProfileByEntryName(entry.from) == null) return "${entry.from} is not installed any more"
                if (!layWine(manager, contents, c, entry.from)) return "Could not put the older files back, so ${c.name} stays as it is"
                SwitchUndo.restoreRegistry(c.rootDir)
                c.wineVersion = entry.from
                resetSetUp(c)
            }
            SwitchUndo.FEXCORE -> c.fexCoreVersion = entry.from
            else -> c.box64Version = entry.from
        }
        c.saveData()
        SwitchUndo.drop(c.rootDir, entry.kind)
        return null
    }

    /** Containers set to an older build of a translator (FEXCore, Box64, WOWBox64) that Orion also has in a newer one. */
    class ComponentSwitch(val type: ContentProfile.ContentType, val kind: String, val from: String, val to: String, val name: String, val containers: List<String>)

    private fun translatorVersion(c: com.orion.emu.container.Container, type: ContentProfile.ContentType): String? =
        if (type == ContentProfile.ContentType.CONTENT_TYPE_FEXCORE) c.fexCoreVersion else c.box64Version

    /**
     * Where a container could take up a newer build of its translator. Only builds from Orion's own servers
     * ([origins]) are offered, of the same name, and only for containers that name the older build exactly.
     */
    fun componentSwitches(origins: Set<String>): List<ComponentSwitch> {
        val contents = ContentsManager(app).apply { syncContents() }
        val containers = cachedManager().containers
        val kinds = listOf(
            ContentProfile.ContentType.CONTENT_TYPE_FEXCORE to "FEXCore",
            ContentProfile.ContentType.CONTENT_TYPE_WOWBOX64 to "WOWBox64",
            ContentProfile.ContentType.CONTENT_TYPE_BOX64 to "Box64",
        )
        val found = ArrayList<ComponentSwitch>()
        for ((type, kind) in kinds) {
            val installed = contents.getProfiles(type).orEmpty().filter { it.remoteUrl == null && it.sourceUrl != null && originOf(it.sourceUrl) in origins }
            for (group in installed.groupBy { it.verName.lowercase() }.values) {
                val newest = group.maxByOrNull { it.verCode } ?: continue
                val target = "${newest.verName}-${newest.verCode}"
                for (old in group.filter { it.verCode < newest.verCode }) {
                    val entry = "${old.verName}-${old.verCode}"
                    val using = containers.filter { translatorVersion(it, type).equals(entry, ignoreCase = true) }
                    if (using.isNotEmpty()) found += ComponentSwitch(type, kind, entry, target, "$kind ${newest.verName} ${newest.verCode}", using.map { it.name })
                }
            }
        }
        return found
    }

    /** Points the containers on [switch]'s older build at the newer one; the next start puts the new files in. */
    fun switchComponent(switch: ComponentSwitch): Switched {
        if (ProcessHelper.listRunningWineProcesses().isNotEmpty()) return Switched(0, 0, running = true)
        var moved = 0
        val fex = switch.type == ContentProfile.ContentType.CONTENT_TYPE_FEXCORE
        for (c in ContainerManager(app).containers) {
            if (!translatorVersion(c, switch.type).equals(switch.from, ignoreCase = true)) continue
            SwitchUndo.save(c.rootDir, if (fex) SwitchUndo.FEXCORE else SwitchUndo.BOX64, switch.from, switch.to)
            if (fex) c.fexCoreVersion = switch.to else c.box64Version = switch.to
            c.saveData()
            moved++
        }
        return Switched(moved, 0)
    }

    /** The player was asked to choose a Wine and chose to do it later, or to look at the sources. */
    var winePromptDismissed: Boolean
        get() = prefs.getBoolean(KEY_WINE_PROMPT, false)
        set(value) = prefs.edit().putBoolean(KEY_WINE_PROMPT, value).apply()

    /** What a new container is made with when none is chosen: the one the player set, else Orion's own, else any. */
    fun defaultWine(): String? {
        val all = wineVersions()
        return prefs.getString(KEY_DEFAULT_WINE, null)?.takeIf { it in all }
            ?: all.firstOrNull { it == WineInfo.MAIN_WINE_VERSION.identifier() } ?: all.firstOrNull()
    }

    fun chooseDefaultWine(identifier: String) = prefs.edit().putString(KEY_DEFAULT_WINE, identifier).apply()

    // ---------------------------------------------------------------- containers

    fun containers(): List<ContainerRow> {
        if (!systemReady()) return emptyList()
        val manager = cachedManager()
        val counts = manager.loadShortcuts().groupingBy { it.container.id }.eachCount()
        val default = defaultOf(manager)?.id
        return manager.containers.sortedBy { it.id }.map {
            ContainerRow(it.id, it.name, it.wineVersion, it.screenSize, DXMLPolicy.wrapperOf(it.dxWrapper, it.dxWrapperConfig), counts[it.id] ?: 0, it.id == default)
        }
    }

    /** The container "Automatic" means: the marked one, else the oldest. */
    private fun defaultOf(manager: ContainerManager): Container? =
        manager.containers.firstOrNull { it.getExtra(DEFAULT_MARK) == "1" } ?: manager.containers.minByOrNull { it.id }

    fun makeDefault(id: Int) {
        for (container in ContainerManager(app).containers) {
            val mark = if (container.id == id) "1" else null
            if (container.getExtra(DEFAULT_MARK) != (mark ?: "")) {
                container.putExtra(DEFAULT_MARK, mark)
                container.saveData()
            }
        }
    }

    suspend fun resolve(choice: ContainerChoice): Container = containerLock.withLock {
        val manager = withContext(Dispatchers.IO) { ContainerManager(app) }
        when (choice) {
            is ContainerChoice.Existing -> manager.getContainerById(choice.id) ?: error("That container no longer exists")
            ContainerChoice.Automatic -> defaultOf(manager) ?: create(manager, "Orion").also {
                it.putExtra(DEFAULT_MARK, "1")
                it.saveData()
            }
            is ContainerChoice.New -> create(manager, choice.name, choice.wine)
        }
    }

    private suspend fun create(manager: ContainerManager, name: String, wine: String? = null): Container {
        val contents = ContentsManager(app)
        val data = withContext(Dispatchers.IO) {
            contents.syncContents()
            val identifier = wine ?: defaultWine() ?: throw NoWine()
            val chosen = WineInfo.fromIdentifier(app, contents, identifier)
            // the container keeps the name the Wine was chosen by: for an added one that is its package
            newContainerData(name.trim().ifEmpty { "Container-" + manager.nextContainerId }, identifier, chosen)
        }
        // the manager reports back through a handler, which has to belong to the main thread
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { waiting ->
                manager.createContainerAsync(data, contents) { waiting.resume(it) }
            }
        } ?: error("The container could not be created")
    }

    /** What the container form saves when nothing in it is changed. */
    private fun newContainerData(name: String, version: String, wine: WineInfo): JSONObject {
        val wrapper = Container.DEFAULT_DXWRAPPER
        val driver = GraphicsDriverConfig.parseGraphicsDriverConfig(Container.DEFAULT_GRAPHICSDRIVERCONFIG)
        if (driver["version"].isNullOrEmpty()) {
            driver["version"] = BundledTurnip.defaultDriver(app)
        }
        val config = DXVKConfig.parseConfig(Container.DEFAULT_DXWRAPPERCONFIG)
        config.put("dxmlVersion", DXMLPolicy.versionFor(app, DefaultVersion.DXML, wine.isArm64EC))
        return JSONObject()
            .put("name", name)
            .put("wineVersion", version)
            .put("screenSize", Container.DEFAULT_SCREEN_SIZE)
            .put("envVars", Container.DEFAULT_ENV_VARS)
            .put("graphicsDriver", Container.DEFAULT_GRAPHICS_DRIVER)
            .put("graphicsDriverConfig", DXMLPolicy.apply(wrapper, GraphicsDriverConfig.toGraphicsDriverConfig(driver)))
            .put("dxwrapper", wrapper)
            .put("dxwrapperConfig", config.toString())
            .put("eglConfig", "surfaceFormat=bgra8,textureFilter=linear,softwareDisplay=0")
            .put("bcnConfig", "bcnEmulation=auto,bcnEmulationCache=0,directTranscode=1,keepRawBlocks=0,lowMem=0,lowMemAstc12=0")
            .put("emulator", if (wine.isArm64EC) "fexcore" else "box64")
            .put("fexcoreVersion", DefaultVersion.FEXCORE)
            .put("fexcorePreset", prefs.getString("fexcore_preset", FEXCorePreset.INTERMEDIATE))
            .put("box64Version", if (wine.isArm64EC) DefaultVersion.WOWBOX64 else DefaultVersion.BOX64)
            .put("box64Preset", prefs.getString("box64_preset", Box64Preset.COMPATIBILITY))
            .put("drives", Container.DEFAULT_DRIVES)
            .put("extraData", JSONObject().put(com.orion.emu.core.WineSync.KEY, com.orion.emu.core.WineSync.DEFAULT).put("forceSsbs", "1"))
    }

    fun renameContainer(id: Int, name: String) {
        val container = ContainerManager(app).getContainerById(id) ?: return
        container.name = name.trim().ifEmpty { return }
        container.saveData()
    }

    suspend fun duplicateContainer(id: Int) = containerLock.withLock {
        val manager = withContext(Dispatchers.IO) { ContainerManager(app) }
        val source = manager.getContainerById(id) ?: return@withLock
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { waiting -> manager.duplicateContainerAsync(source) { waiting.resume(Unit) } }
        }
        // the copy must not claim to be the default as well
        withContext(Dispatchers.IO) {
            ContainerManager(app).containers.maxByOrNull { it.id }?.takeIf { it.id != id && it.getExtra(DEFAULT_MARK) == "1" }?.let {
                it.putExtra(DEFAULT_MARK, null)
                it.saveData()
            }
        }
    }

    /** Deletes a container with its Windows files. Its games go to [moveGamesTo] first, or leave the library with it. */
    suspend fun deleteContainer(id: Int, moveGamesTo: Int?) {
        val mine = withContext(Dispatchers.IO) { games().filter { it.containerId == id } }
        for (game in mine) {
            if (moveGamesTo != null) move(game, ContainerChoice.Existing(moveGamesTo))
            else withContext(Dispatchers.IO) {
                store.delete(game.id)
                collections.forget(game.id)
                Outside(app).forget(game.id)
            }
        }
        containerLock.withLock {
            val manager = withContext(Dispatchers.IO) { ContainerManager(app) }
            val container = manager.getContainerById(id) ?: return@withLock
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { waiting -> manager.removeContainerAsync(container) { waiting.resume(Unit) } }
            }
        }
    }

    fun openDesktop(activity: Activity, containerId: Int) {
        activity.startActivity(Intent(activity, XServerDisplayActivity::class.java).putExtra("container_id", containerId))
    }

    /** A session with no game that runs the installers [Runtimes.script] wrote, and ends when they are done. */
    fun installRuntimes(activity: Activity, containerId: Int, gameId: String? = null) {
        // the app restarts when the session ends; the new one comes back to the settings page this was started from
        prefs.edit().putString(KEY_RETURN_SETUP, "$containerId:${gameId.orEmpty()}").apply()
        activity.startActivity(
            Intent(activity, XServerDisplayActivity::class.java).putExtra("container_id", containerId).putExtra("install_runtimes", true),
        )
    }

    private companion object {
        /** How long one parsed set of containers is reused for reads before it is built again. */
        const val MANAGER_CACHE_MS = 2_000L
        const val DEFAULT_MARK = "orionDefault"
        const val KEY_ONLINE = "orion_online_art"
        const val KEY_TRAILERS = "orion_trailers"
        const val KEY_SNOW = "orion_snowfall"
        const val KEY_WIDE = "orion_wide_cards"
        const val KEY_RETURN = "orion_return_to_game"
        const val KEY_RETURN_SETUP = "orion_return_to_setup"
        const val KEY_DEFAULT_RESOLUTION = "orion_default_720p"
        const val KEY_DEFAULT_WINE = "orion_default_wine"
        const val KEY_WINE_PROMPT = "orion_wine_prompt_dismissed"
        const val KEY_PLAYED = "orion_played"
        const val KEY_QUIET_OVERLAYS = "orion_quiet_overlays"
        const val KEY_AUTOMATIC_COLOURS = "orion_automatic_colours"
        const val KEY_BUNDLED_DRIVERS = "orion_drivers_turnip27"
        const val OLD_DXVK_HUD = "devinfo,fps,frametimes,gpuload,version,api"
        const val NOT_SET = "\u0000"
        val COMBINED = setOf("eglConfig", "graphicsDriverConfig", "bcnConfig", "wincomponents", "logConfig", "dllOverrides")
        val CONTAINER_ONLY = setOf("name", "cpuListWoW64", "drives", "desktopTheme", "mouseWarp", "wineVersion")
        val OVERRIDES = listOf(
            "screenSize", "displayBackend", "pureDisplayX", "syncMode", "dxwrapper", "dxwrapperConfig", "graphicsDriverConfig", "controlsProfile", "execArgs", "tellResolution", "fakeResolution",
            "fullscreenStretched", "eglConfig", "graphicsDriver", "bcnConfig", "audioDriver", "midiSoundFont", "microphone", "emulator", "fexcoreVersion",
            "fexcorePreset", "box64Version", "box64ecVersion", "box64Preset", "forceSsbs", "cpuList", "syncCpuTopology", "lc_all", "startupSelection", "wincomponents", "blockNetwork", "runAsAdmin", "logConfig",
            "envVars", "dllOverrides", "simTouchScreen", "relativeMouse", "dynamicJoysticks",
            "directController", "stickUpdateRate", "controllerIdentity", "rumbleTarget", "rumbleIntensity", "rumbleMotors",
            "orionOverlay", "sustainedPerformance",
        )
    }
}
