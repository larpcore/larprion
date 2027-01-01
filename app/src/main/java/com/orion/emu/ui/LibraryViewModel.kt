package com.orion.emu.ui

import com.orion.emu.library.LibrarySort
import com.orion.emu.i18n.counted
import com.orion.emu.library.LibraryShow
import com.orion.emu.library.LibraryView
import com.orion.emu.library.Store
import com.orion.emu.library.OwnedGame
import kotlinx.coroutines.sync.withPermit
import android.content.Context
import com.orion.emu.library.MovePlan
import com.orion.emu.library.GameMoves
import com.orion.emu.library.DriveC
import com.orion.emu.library.Connection
import com.orion.emu.steam.SteamOffline
import kotlinx.coroutines.delay
import com.orion.emu.steam.SteamCloudSaves
import com.orion.emu.library.CloudBackend
import com.orion.emu.library.SaveState
import com.orion.emu.library.Outside
import com.orion.emu.library.Layouts
import com.orion.emu.library.Emulator
import com.orion.emu.library.Presets as PresetFiles
import com.orion.emu.contents.ContentProfile
import com.orion.emu.library.Packages
import com.orion.emu.library.PackageDownloads
import com.orion.emu.library.DriverOffer
import com.orion.emu.library.DriverSource
import com.orion.emu.library.PackageSource
import com.orion.emu.contents.RemoteList
import com.orion.emu.library.SetupState
import com.orion.emu.library.SystemSetup
import com.orion.emu.library.ManifestStore
import com.orion.emu.library.originOf
import com.orion.emu.library.Setup
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.app.Activity
import android.app.Application
import android.net.Uri
import android.view.InputEvent
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.orion.emu.library.ArtFinder
import com.orion.emu.library.ContainerChoice
import com.orion.emu.library.ContainerRow
import com.orion.emu.library.Game
import com.orion.emu.library.GameCollections
import com.orion.emu.library.GameLibrary
import com.orion.emu.library.GameSettings
import com.orion.emu.library.LibraryStore
import com.orion.emu.library.PeHeader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import com.orion.emu.core.ProcessHelper
import com.orion.emu.steam.SteamAccount
import com.orion.emu.steam.Download
import com.orion.emu.steam.SteamDownloads
import com.orion.emu.steam.SteamLibrary
import com.orion.emu.steam.SteamPlay
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Screen {
    data object Home : Screen
    data class GamePage(val id: String) : Screen
    /** The pictures a game can be given. */
    data class Artwork(val id: String) : Screen
    data object Add : Screen
    data object Steam : Screen
    data object Gog : Screen
    data object Epic : Screen
    data object Itch : Screen
    data object Backup : Screen
    data class Achievements(val appId: Int, val game: String) : Screen
    data class StoreAchievements(val store: String, val key: String, val game: String) : Screen
    /** [key] is the Steam app id or the GOG product id, by [store]. */
    data class CloudSaves(val store: String, val key: String, val game: String, val containerId: Int) : Screen
    data class SaveBackups(val id: String) : Screen
    /** Import and run mod tools. */
    data object ModManager : Screen
    /** Browse and edit a container's Wine registry. */
    data class Registry(val containerId: Int) : Screen
    /** Browse a container's drives: its C, and the mapped Android folders. */
    data class Files(val containerId: Int) : Screen
    data object Containers : Screen
    data object Components : Screen
    /** The version of Orion and of its parts, and what has a newer one. */
    data object Updates : Screen
    /** What holds for Orion as a whole. */
    data object Preferences : Screen
    /** Local session diagnostics, crash/feature fault detection, and paste-ready log reports. */
    data object LogManager : Screen
    /** Theme presets, custom colours, the floating bar, the background and motion blur. */
    data object ThemeSettings : Screen
    /** One touch layout. */
    data class Layout(val id: Int) : Screen
    /** What one controller does under a layout. */
    data class Controller(val layoutId: Int, val id: String, val name: String) : Screen
    data class Presets(val emulator: Emulator) : Screen
    data class PresetPage(val emulator: Emulator, val id: String) : Screen
    /** All the settings of a container, or with [gameId] of one game in it. */
    data class Configure(val containerId: Int, val gameId: String? = null, val section: String? = null) : Screen
}

/** The unpacking of the system files: [first] when they were missing, not asked for again by the user. */
data class Install(
    val first: Boolean,
    val running: Boolean = true,
    val failed: Boolean = false,
    val percent: Int = 0,
    /** What is being done, in words. */
    val label: String = "",
    val problem: String? = null,
    /** Orion is waiting for the player to agree to the download. */
    val asking: Boolean = false,
    /** The phone is on mobile data. */
    val askMobile: Boolean = false,
    val bytes: Long = 0,
    /** The downloads are in and the files are being set up. */
    val installing: Boolean = false,
)

class LibraryViewModel(application: Application) : AndroidViewModel(application) {

    var install by mutableStateOf<Install?>(null)
        private set
    var notificationsAllowed by mutableStateOf(true)
    /** A game asked for from outside, started as soon as the library is there. */
    var pendingPlay by mutableStateOf<String?>(null)
    /** Why the last first-start restore did not work; kept here because the screen is rebuilt while it runs. */
    var importError by mutableStateOf<String?>(null)
    private var importedSetup = false
    private var importingSetup = false

    private suspend fun followSetup() {
        SystemSetup.state.collect { setup ->
            if (setup == null) return@collect
            if (importingSetup) return@collect
            // Every start begins by checking. With the system already in place that check is not worth a full screen: it shows only if
            // the check finds something to fetch or install (then the stage changes), or when the player asked for a reinstall.
            if (setup.stage == SetupState.Stage.CHECKING && !setup.reinstall && !importedSetup && install == null &&
                withContext(Dispatchers.IO) { library.systemReady() }) return@collect
            val shown = Install(
                setup.first || importedSetup, running = setup.running, failed = setup.stage == SetupState.Stage.FAILED, percent = setup.percent,
                label = setup.label, problem = setup.problem, asking = setup.stage == SetupState.Stage.ASKING,
                askMobile = setup.askMobile, bytes = setup.bytes, installing = setup.stage == SetupState.Stage.INSTALLING,
            )
            if (setup.stage != SetupState.Stage.DONE) {
                install = shown
                return@collect
            }
            val fromImport = importedSetup
            importedSetup = false
            SystemSetup.consume(getApplication())
            // whether a Wine is still to be chosen is known before the screen changes, so it changes once
            val noWine = withContext(Dispatchers.IO) { !library.hasWine() }
            if (setup.first || fromImport) wineMissing = noWine
            install = when {
                setup.first || fromImport -> shown.copy(first = true, running = false, percent = 100)
                setup.quiet && noWine && !library.winePromptDismissed -> {
                    wineMissing = true
                    Install(first = true, running = false, percent = 100)
                }
                setup.quiet -> null
                else -> null.also { message = if (setup.reinstall) "The system files were reinstalled" else "System files are up to date" }
            }
            reload()
            lookUpMissing()
        }
    }

    /** Restores a backup on the first-start screen, then lets SystemSetup check what is still needed. */
    fun importSetup(entry: com.orion.emu.library.SetupBundle.BackupEntry, selectedItems: Set<String>, onRestored: () -> Unit) {
        if (importingSetup) return
        val app = getApplication<Application>()
        importingSetup = true
        importError = null
        val before = install
        install = Install(first = true, running = true, installing = true, label = "Restoring saved setup…", percent = 5)
        viewModelScope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        com.orion.emu.library.SetupBundle.importBackup(app, entry, library, categories = null, selectedItems = selectedItems) { pct, status ->
                            viewModelScope.launch(Dispatchers.Main) {
                                if (importingSetup) install = Install(first = true, running = true, installing = true, label = status, percent = pct.coerceIn(0, 99))
                            }
                        }
                    }
                }
                res.onSuccess { result ->
                    applyRestoredState(refreshStores = false)
                    onRestored()
                    importedSetup = result.systemRestored || withContext(Dispatchers.IO) { library.systemReady() }
                    importingSetup = false
                    SystemSetup.recheck(app)
                }.onFailure { err ->
                    importingSetup = false
                    install = before
                    importError = err.message ?: "Import failed"
                }
            } finally {
                importingSetup = false
                com.orion.emu.library.SetupBundle.clearPickedCache(app)
            }
        }
    }

    /** Looks whether the system is whole, and gets it in place if it is not. */
    fun ensureSystem() {
        if (importingSetup) return
        viewModelScope.launch {
            val (ready, noWine) = withContext(Dispatchers.IO) { library.systemReady().let { it to (it && !library.hasWine()) } }
            if (!ready && install?.failed != true && install?.running != true) installSystem()
            // the system is in place but no Wine was chosen yet: the choice is offered again until the player decides
            else if (noWine && install == null && !library.winePromptDismissed) {
                wineMissing = true
                install = Install(first = true, running = false, percent = 100)
            }
        }
    }

    fun installSystem(again: Boolean = false) {
        if (install?.running == true || importingSetup) return
        SystemSetup.consume(getApplication())
        install = Install(first = !again && (install?.first ?: true))
        SystemSetup.start(getApplication(), again)
    }

    /** No Wine or Proton is installed yet: nothing can be played or made until the player picks one. */
    var wineMissing by mutableStateOf(false)
        private set

    /** The one question about crash reports, until it is answered. */
    var reportAsk by mutableStateOf(false)

    /** Sends what waits if the player agreed, and asks once if something waits and they were not asked. */
    fun lookAtReports() {
        val app = getApplication<Application>()
        if (!com.orion.emu.library.Reports.available) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { com.orion.emu.library.Reports.sendWaiting(app) }
            reportAsk = withContext(Dispatchers.IO) { com.orion.emu.library.Reports.needsAnswer(app) }
        }
    }

    fun answerReports(yes: Boolean) {
        reportAsk = false
        com.orion.emu.library.Reports.setConsent(getApplication(), if (yes) com.orion.emu.library.Reports.Consent.YES else com.orion.emu.library.Reports.Consent.NO)
    }

    /** A newer Orion that this phone is offered, or null. */
    var update by mutableStateOf<com.orion.emu.library.Release?>(null)
        private set

    /** What the update check or download says, in words; null when there is nothing to say. */
    var updateStatus by mutableStateOf<String?>(null)
        private set

    var updating by mutableStateOf(false)
        private set

    /** Set when the player has put the offer of an update off until the next start. */
    var updateLater by mutableStateOf(false)

    /** What changed in this version, to be shown once after an update. */
    var whatsNew by mutableStateOf<com.orion.emu.library.AppUpdate.WhatsNew?>(null)

    /** System files on the phone that the list now names at a newer version. */
    var systemPending by mutableStateOf<List<SystemSetup.Pending>>(emptyList())
        private set

    /** Set when the player has put the offer of a system update off until the next start. */
    var systemLater by mutableStateOf(false)

    var systemUpdating by mutableStateOf(false)
        private set

    var systemStatus by mutableStateOf<String?>(null)
        private set

    /** Whether system files are brought up to date without asking each time. */
    var autoUpdate by mutableStateOf(SystemSetup.automatic(getApplication()))
        private set

    fun chooseAutoUpdate(on: Boolean) {
        SystemSetup.automatic(getApplication(), on)
        autoUpdate = on
        if (on) checkForUpdate()
    }

    /** Packages (DXML, DXVK, Box64, a Wine...) that Orion's list has in a newer version than the one installed. */
    var componentUpdates by mutableStateOf<List<ContentProfile>>(emptyList())
        private set

    /** Containers that could take up a newer build of their Wine, now that it is installed. */
    var wineSwitches by mutableStateOf<List<com.orion.emu.library.GameLibrary.WineSwitch>>(emptyList())
        private set

    /** The switch the player was asked about, while the question is on screen. */
    var switchAsked by mutableStateOf<com.orion.emu.library.GameLibrary.WineSwitch?>(null)

    /** Switches that can still be undone, and the one the player was asked about undoing. */
    var switchUndos by mutableStateOf<List<com.orion.emu.library.SwitchUndo.Entry>>(emptyList())
        private set
    var undoAsked by mutableStateOf<com.orion.emu.library.SwitchUndo.Entry?>(null)

    private suspend fun lookAtSwitches() {
        switchUndos = withContext(Dispatchers.IO) { runCatching { library.undoable() }.getOrDefault(emptyList()) }
    }

    /** Moves the containers on an older build of a Wine to the newer one the player installed. */
    fun useNewWine(switch: com.orion.emu.library.GameLibrary.WineSwitch, removeOld: Boolean = false) {
        viewModelScope.launch {
            val done = withContext(Dispatchers.IO) { library.switchWine(switch.from, switch.to, removeOld) }
            val moved = done.moved
            message = when {
                done.running -> "A game is running. Close it, then switch."
                done.failed > 0 && moved == 0 -> "Could not update the container's files, so it stays on the older build"
                done.failed > 0 -> "$moved now use ${switch.name}; ${done.failed} could not be updated and stay on the older build"
                else -> (if (moved == 1) "1 container now uses ${switch.name}" else "$moved containers now use ${switch.name}") +
                    if (done.freed > 0) ". The older build is removed: ${com.orion.emu.core.StringUtils.formatBytes(done.freed)} freed" else ""
            }
            packageRevision++
            wineSwitches = withContext(Dispatchers.IO) { runCatching { library.wineSwitches(ManifestStore.cached(getApplication())?.origins.orEmpty()) }.getOrDefault(emptyList()) }
            lookAtSwitches()
        }
    }

    /** Puts a container back on the build it was on before a switch. */
    fun undoSwitch(entry: com.orion.emu.library.SwitchUndo.Entry) {
        viewModelScope.launch {
            val problem = withContext(Dispatchers.IO) { runCatching { library.undoSwitch(entry) }.getOrElse { it.message ?: "It could not be undone" } }
            message = problem ?: "${entry.containerName} is back on ${entry.from}"
            packageRevision++
            wineSwitches = withContext(Dispatchers.IO) { runCatching { library.wineSwitches(ManifestStore.cached(getApplication())?.origins.orEmpty()) }.getOrDefault(emptyList()) }
            componentSwitches = withContext(Dispatchers.IO) { runCatching { library.componentSwitches(ManifestStore.cached(getApplication())?.origins.orEmpty()) }.getOrDefault(emptyList()) }
            lookAtSwitches()
        }
    }

    /** Containers set to an older build of FEXCore or Box64 that a newer installed build could replace. */
    var componentSwitches by mutableStateOf<List<com.orion.emu.library.GameLibrary.ComponentSwitch>>(emptyList())
        private set

    var componentSwitchAsked by mutableStateOf<com.orion.emu.library.GameLibrary.ComponentSwitch?>(null)

    fun useNewComponent(switch: com.orion.emu.library.GameLibrary.ComponentSwitch) {
        viewModelScope.launch {
            val done = withContext(Dispatchers.IO) { library.switchComponent(switch) }
            val moved = done.moved
            message = if (done.running) "A game is running. Close it, then switch."
            else if (moved == 1) "1 container now uses ${switch.name}" else "$moved containers now use ${switch.name}"
            packageRevision++
            lookAtSwitches()
            componentSwitches = withContext(Dispatchers.IO) { runCatching { library.componentSwitches(ManifestStore.cached(getApplication())?.origins.orEmpty()) }.getOrDefault(emptyList()) }
        }
    }

    /** The time of the last look at the servers, or 0. */
    var lastLook by mutableStateOf(0L)
        private set

    /** How many things have an update waiting: Orion, system files, packages. */
    val updateCount: Int get() = (if (update != null) 1 else 0) + systemPending.size + componentUpdates.size + wineSwitches.size + componentSwitches.size

    /** Downloads the system files that are older than the list names, as the player asked. */
    fun updateSystem() {
        if (systemUpdating) return
        val app = getApplication<android.app.Application>()
        if (!online("The download needs it.")) return
        systemUpdating = true
        viewModelScope.launch {
            try {
                val done = withContext(Dispatchers.IO) {
                    SystemSetup.updateQuietly(app, asked = true) { at, of, pack -> systemStatus = "Downloading ${pack.title} (${at + 1} of $of)" }
                }
                systemPending = withContext(Dispatchers.IO) { SystemSetup.pending(app) }
                systemStatus = null
                if (done.packs.isNotEmpty()) message = "Updated " + done.packs.joinToString(", ") { it.title }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                systemStatus = "The update did not work: ${e.message ?: "unknown error"}"
            } finally {
                systemUpdating = false
            }
        }
    }

    /** Looks again at which packages have a newer version, as after one was installed. */
    fun refreshComponents() {
        viewModelScope.launch {
            val app = getApplication<android.app.Application>()
            componentUpdates = withContext(Dispatchers.IO) { runCatching { newerComponents(app) }.getOrDefault(emptyList()) }
            wineSwitches = withContext(Dispatchers.IO) { runCatching { library.wineSwitches(ManifestStore.cached(app)?.origins.orEmpty()) }.getOrDefault(emptyList()) }
            componentSwitches = withContext(Dispatchers.IO) { runCatching { library.componentSwitches(ManifestStore.cached(app)?.origins.orEmpty()) }.getOrDefault(emptyList()) }
            lookAtSwitches()
        }
    }

    /** Starts the download of one package that Orion's list has in a newer version. */
    fun updateComponent(offer: ContentProfile) {
        if (online("The download needs it.")) PackageDownloads.start(getApplication(), offer)
    }

    /**
     * Looks for a newer Orion at every start and whenever the phone comes back online, and brings the system packs
     * that are older than the list names up to date. Without [forced] it says nothing when there is nothing to tell.
     */
    fun checkForUpdate(forced: Boolean = false) {
        if (updating || !com.orion.emu.library.ManifestStore.configured()) {
            if (forced) updateStatus = "This version of Orion does not know where to look"
            return
        }
        if (!forced && !Connection.possible(getApplication())) return
        viewModelScope.launch {
            if (forced) updateStatus = "Looking for a newer Orion…"
            try {
                val app = getApplication<android.app.Application>()
                // every look asks the servers: the list is a small file, and the player is told at once
                val found = withContext(Dispatchers.IO) {
                    com.orion.emu.library.AppUpdate.check(app, com.orion.emu.xenvironment.ImageFs.find(app).version.toInt(), forced = true)
                }
                if (found != null && found.code != update?.code) updateLater = false
                update = found
                if (forced) updateStatus = if (found == null) "Orion is up to date" else null
                lastLook = com.orion.emu.library.AppUpdate.lastChecked(app)
                // system files: what is newer is offered, and goes by itself only if the player chose that; never beside a running game
                val pending = withContext(Dispatchers.IO) { SystemSetup.pending(app) }
                if (pending.map { it.pack.id to it.pack.version } != systemPending.map { it.pack.id to it.pack.version }) systemLater = false
                systemPending = pending
                if (pending.isNotEmpty() && autoUpdate && ProcessHelper.listRunningWineProcesses().isEmpty()) updateSystem()
                refreshComponents()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (forced) updateStatus = "Could not look: ${e.message ?: "no answer"}"
            }
        }
    }

    /** Packages from Orion's own list that are newer than an installed one of the same kind. */
    private fun newerComponents(app: android.app.Application): List<ContentProfile> {
        val packages = Packages(app)
        // only what came from Orion's own servers is followed: a package from another source has its own list
        val origins = ManifestStore.cached(app)?.origins ?: return emptyList()
        val text = packages.offers(PackageSource.ORION) ?: return emptyList()
        val found = ArrayList<ContentProfile>()
        for (kind in Packages.Kind.entries) {
            val listing = packages.listing(kind, text)
            for (offer in listing.offered) {
                val older = listing.installed.filter { have ->
                    have.type == offer.type && (kind != Packages.Kind.WINE || have.verName.equals(offer.verName, ignoreCase = true)) &&
                        have.sourceUrl != null && originOf(have.sourceUrl) in origins
                }
                if (older.isNotEmpty() && older.maxOf { it.verCode } < offer.verCode) found += offer
            }
        }
        return found
    }

    /** Downloads the offered Orion, checks it, and hands it to Android's installer. */
    fun installUpdate(activity: android.app.Activity) {
        val release = update ?: return
        if (updating) return
        val app = getApplication<android.app.Application>()
        if (!com.orion.emu.library.AppUpdate.mayInstall(app)) {
            updateStatus = "Allow Orion to install updates, then try again"
            activity.startActivity(com.orion.emu.library.AppUpdate.allowInstallingIntent(app))
            return
        }
        updating = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    com.orion.emu.library.AppUpdate.download(app, release) { done, total ->
                        if (total > 0) updateStatus = "Downloading ${done * 100 / total}%"
                    }
                    updateStatus = "Installing…"
                    com.orion.emu.library.AppUpdate.install(app)
                }
                updateStatus = "Waiting for you to confirm the install"
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                updateStatus = "The update did not work: ${e.message ?: "unknown error"}"
            } finally {
                updating = false
            }
        }
    }

    /** Orion's own pick of a Wine, when it can be found out. */
    var recommended by mutableStateOf<ContentProfile?>(null)
        private set

    fun lookForRecommendation() {
        viewModelScope.launch {
            recommended = withContext(Dispatchers.IO) {
                Packages(getApplication()).offers(PackageSource.ORION)?.let { RemoteList.read(it) }?.firstOrNull { it.recommended }
            }
        }
    }

    fun downloadRecommended() {
        val offer = recommended ?: return
        if (online("The download needs it.")) PackageDownloads.start(getApplication(), offer)
    }

    /** True, and says so, when there is no Wine yet; then a game or container cannot be made. */
    private fun needsWine(): Boolean {
        if (!wineMissing) return false
        message = "Choose a Wine or Proton first"
        open(Screen.Components)
        return true
    }

    fun closeInstall() {
        if (wineMissing) library.winePromptDismissed = true
        browsingSources = false
        install = null
    }

    /** The player looks at every source for a Wine while the choice waits: the list opens, and back leads to the choice. */
    var browsingSources by mutableStateOf(false)

    fun browseSources() {
        browsingSources = true
        open(Screen.Components)
    }

    private val outside by lazy { Outside(getApplication()) }

    fun playPending(activity: Activity) {
        val id = pendingPlay ?: return
        val all = games
        if (!ready || install != null || all == null) return
        pendingPlay = null
        val game = all.firstOrNull { it.id == id }
        if (game == null) message = "That game is no longer in Orion" else launch(activity, game)
    }

    fun pinGame(game: Game) = task(null) { io { outside.pin(game) } }

    fun exportGame(game: Game) = task(null) {
        val file = io { outside.export(game) }
        message = "Written to ${file.path}"
    }

    fun clearCache(containerId: Int, done: () -> Unit) = task("Clearing the cache…") {
        io { outside.clearCache(containerId) }
        done()
    }

    val library = GameLibrary(application)

    /** Snow over the screens; the setting is kept in the library's preferences. */
    var snowfall by mutableStateOf(library.snowfall)
        private set

    fun showSnowfall(on: Boolean) {
        snowfall = on
        library.snowfall = on
    }

    var games by mutableStateOf<List<Game>?>(null)
        private set

    /** The games the accounts own and the phone does not hold yet, by game id. */
    private var owned: Map<String, OwnedGame> = emptyMap()

    /** What a game that is not installed takes on the phone, by game id, as the store last said. */
    var storeSizes by mutableStateOf<Map<String, Long>>(emptyMap())
        private set

    /** Counts the readings of the library: what was read from the same files is read again when this moves. */
    var revision by mutableIntStateOf(0)
        private set

    /** Rises when removable storage volumes (SD cards or USB OTG drives) mount or unmount. */
    var storageRevision by mutableIntStateOf(0)
        private set

    fun storageChanged() {
        storageRevision++
        refresh()
    }

    /** Whether the library has had its entrance. */
    var arrived = false

    /** Debug builds only: the list is repeated up to this many entries, to see a big library. */
    var padTo = 0
    var containers by mutableStateOf<List<ContainerRow>>(emptyList())
        private set
    var ready by mutableStateOf(true)
        private set
    var fileAccess by mutableStateOf(true)

    /** Games whose pictures are being fetched. */
    val fetching = mutableStateMapOf<String, Boolean>()

    // what the pages of the games take from files, read ahead so that a page does not fill in while it is opening
    private val facts = HashMap<String, PageFacts>()
    private val aheadQueue = java.util.concurrent.ConcurrentLinkedQueue<Game>()
    private var aheadWorkers: List<Job> = emptyList()

    /** What was last read for a game's page, or null; the page reads it anew for itself. */
    fun facts(id: String): PageFacts? = facts[id]

    private fun readAhead(list: List<Game>) {
        // only the games whose page facts are not warm yet; workers keep running across reloads
        aheadQueue.addAll(list.filter { it.id !in facts.keys })
        if (aheadWorkers.any { it.isActive }) return
        aheadWorkers = (1..AHEAD_AT_ONCE).map {
            viewModelScope.launch {
                while (true) {
                    val game = aheadQueue.poll() ?: break
                    if (facts.containsKey(game.id)) continue
                    facts[game.id] = withContext(Dispatchers.IO) { runCatching { PageFacts.read(getApplication(), library, game) }.getOrNull() } ?: continue
                }
            }
        }
    }

    /** A task the user has to wait for. */
    var working by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)

    val stack = mutableStateListOf<Screen>(Screen.Home)
    var tab by mutableIntStateOf(0)

    /** Remembered while the app runs, so that going back finds the list as it was left. */
    var shelf by mutableIntStateOf(0)

    /** Whether the player has picked a shelf themselves; until then My Games (when there is anything installed) is the default. */
    var shelfChosen by mutableStateOf(false)

    /** The player's arrangement of their installed games, kept between runs. */
    var myGamesOrder by mutableStateOf(library.myGamesOrder)
        private set
    var wide by mutableStateOf(library.wideCards)
        private set
    var show by mutableStateOf(library.viewShow)
        private set
    var sort by mutableStateOf(library.viewSort)
        private set
    var tag by mutableStateOf(library.viewTag)
        private set
    var installedFirst by mutableStateOf(library.installedFirst)
        private set
    /** The player's own collections of games, and the one the library is narrowed to (its id). */
    var collections by mutableStateOf(library.collections.all())
        private set
    var collection by mutableStateOf(library.viewCollection?.takeIf { id -> collections.any { it.id == id } })
        private set

    /** The games of the chosen collection, or null when none is chosen. */
    val members: Set<String>? get() = collection?.let { id -> collections.firstOrNull { it.id == id }?.games }

    fun chooseShow(value: LibraryShow) { show = value; library.viewShow = value }
    fun chooseSort(value: LibrarySort) { sort = value; library.viewSort = value }
    fun chooseTag(value: String?) { tag = value; library.viewTag = value }
    fun chooseCollection(id: String?) { collection = id; library.viewCollection = id }
    fun chooseInstalledFirst(value: Boolean) { installedFirst = value; library.installedFirst = value }
    fun arrangeMyGames(ids: List<String>) { myGamesOrder = ids; library.myGamesOrder = ids }
    var browsing by mutableStateOf<File?>(null)

    val packages = Packages(application)
    var packageSource by mutableStateOf(packages.source)
        private set
    /** The chosen list of packages; null until it has been had. */
    var offers by mutableStateOf<String?>(null)
        private set
    var lookingForPackages by mutableStateOf(false)
        private set
    private var lookingAt: Job? = null
    var unpacked by mutableStateOf<Packages.Unpacked?>(null)
        private set
    /** Rises whenever the installed packages or drivers change. */
    var packageRevision by mutableIntStateOf(0)
        private set

    /** Asks for the chosen list, unless it is there already; [again] asks afresh. */
    fun lookForPackages(again: Boolean = false) {
        if (!again && (offers != null || lookingForPackages)) return
        lookingAt?.cancel()
        offers = null
        lookingForPackages = true
        val from = packageSource
        lookingAt = viewModelScope.launch {
            offers = io { packages.offers(from) }
            lookingForPackages = false
        }
    }

    fun chooseSource(source: PackageSource, ownAddress: String? = null) {
        packages.choose(source, ownAddress)
        packageSource = source
        lookForPackages(again = true)
    }

    fun downloadPackage(offer: ContentProfile) {
        if (online("The download needs it.")) PackageDownloads.start(getApplication(), offer)
    }

    /** The source drivers are looked for in; null until the phone's chip has been asked. */
    var driverSource by mutableStateOf<DriverSource?>(null)
        private set
    /** What it has; null until it has answered. */
    var driverOffers by mutableStateOf<List<DriverOffer>?>(null)
        private set
    var lookingForDrivers by mutableStateOf(false)
        private set
    private var lookingAtDrivers: Job? = null
    /** What each source answered; GitHub allows only so many questions an hour. */
    private val driverLists = HashMap<DriverSource, List<DriverOffer>>()

    fun lookForDrivers(again: Boolean = false) {
        if (!again && (driverOffers != null || lookingForDrivers)) return
        lookingAtDrivers?.cancel()
        driverOffers = null
        lookingForDrivers = true
        lookingAtDrivers = viewModelScope.launch {
            val source = driverSource ?: io { packages.driverSource() }.also { driverSource = it }
            val found = driverLists[source] ?: io { packages.driverOffers(source) }
            if (found != null) driverLists[source] = found
            driverOffers = found
            lookingForDrivers = false
        }
    }

    fun chooseDriverSource(source: DriverSource) {
        packages.chooseDriverSource(source)
        driverSource = source
        lookForDrivers(again = true)
    }

    fun downloadDriver(driver: DriverOffer) {
        if (online("The download needs it.")) PackageDownloads.startDriver(getApplication(), driver)
    }

    /** Whether there is a network to try; says so, with [why] it matters, when there is none. */
    private fun online(why: String): Boolean = Connection.possible(getApplication()).also { if (!it) message = "No internet connection. $why" }

    /** The installed Steam games with a newer build on Steam. */
    var updates by mutableStateOf(emptySet<Int>())
        private set

    /** The newest build GOG or Epic has of each installed game of theirs, by "gog:product" or "epic:app"; the page compares it with what is on the phone. */
    var storeNewest by mutableStateOf(emptyMap<String, String>())
        private set
    private var askingStoreUpdates: kotlinx.coroutines.Job? = null

    /** Asks GOG and Epic for the newest build of what is installed from them, when that was long ago. */
    fun lookForStoreUpdates() {
        if (askingStoreUpdates?.isActive == true) return
        val app = getApplication<Application>()
        val kept = app.getSharedPreferences("stores", Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - kept.getLong("updates_at", 0L) in 0 until UPDATES_EVERY) return
        askingStoreUpdates = viewModelScope.launch {
            val found = withContext(Dispatchers.IO) {
                if (!Connection.possible(app)) return@withContext null
                val out = HashMap<String, String>()
                var whole = true
                runCatching {
                    val gog = com.orion.emu.gog.GogDownloads.installs(app).value.values.filter { it.finished }
                    val session = com.orion.emu.gog.GogSession(com.orion.emu.gog.GogAccount(app))
                    if (gog.isNotEmpty() && session.name() != null) {
                        val looks = com.orion.emu.gog.GogLooks(app, session)
                        for (install in gog) {
                            val latest = runCatching { looks.latestBuild(install.product) }.getOrNull()
                            if (latest == null) whole = false else out["gog:${install.product}"] = latest
                        }
                    }
                }.onFailure { whole = false }
                runCatching {
                    val epic = com.orion.emu.epic.EpicDownloads.installs(app).value.values.filter { it.finished }
                    val session = com.orion.emu.epic.EpicSession(com.orion.emu.epic.EpicAccount(app))
                    if (epic.isNotEmpty() && session.name() != null) {
                        val owned = com.orion.emu.epic.EpicLibrary(app, session).cached().associateBy { it.id }
                        val looks = com.orion.emu.epic.EpicLooks(app, session)
                        for (install in epic) {
                            val item = owned[install.app] ?: continue
                            val latest = runCatching { looks.latestBuild(item) }.getOrNull()
                            if (latest == null) whole = false else out["epic:${install.app}"] = latest
                        }
                    }
                }.onFailure { whole = false }
                // an answer that failed in part is asked for again at the next chance
                if (whole) kept.edit().putLong("updates_at", System.currentTimeMillis()).apply()
                out
            } ?: return@launch
            storeNewest = storeNewest + found
            val behind = com.orion.emu.library.StoreInstalls.let {
                found.filter { (tag, build) ->
                    val (store, key) = tag.split(':', limit = 2)
                    val have = if (store == com.orion.emu.library.Store.GOG) com.orion.emu.gog.GogDownloads.installs(app).value[key]?.buildId
                    else com.orion.emu.epic.EpicDownloads.installs(app).value[key]?.build
                    have != null && have != build
                }.keys
            }
            if (behind.isNotEmpty()) message = if (behind.size == 1) "A game has an update" else "${behind.size} games have updates"
        }
    }

    private var askingForUpdates: Job? = null

    /** Once in a few hours, and never beside a running game, asks Steam whether the installed games have changed. */
    fun lookForUpdates() {
        if (askingForUpdates?.isActive == true) return
        askingForUpdates = viewModelScope.launch {
            val found = withContext(Dispatchers.IO) {
                val app = getApplication<Application>()
                val kept = app.getSharedPreferences("steam", Context.MODE_PRIVATE)
                val due = System.currentTimeMillis() - kept.getLong(ASKED_FOR_UPDATES, 0L) !in 0 until UPDATES_EVERY
                if (!due || !Connection.possible(app) || SteamAccount(app).name() == null) return@withContext null
                if (SteamDownloads.state.value.values.any { it.running } || ProcessHelper.listRunningWineProcesses().isNotEmpty()) return@withContext null
                // without an answer the next return to the library asks again
                runCatching { SteamLibrary(app).lookForUpdates() }.onFailure { Log.w(TAG, "Steam could not be asked for updates", it) }.getOrNull()
                    ?.also { kept.edit().putLong(ASKED_FOR_UPDATES, System.currentTimeMillis()).apply() }
            } ?: return@launch
            val fresh = found - updates
            updates = found
            if (fresh.isNotEmpty()) message = if (fresh.size == 1) {
                "${games?.firstOrNull { it.steamApp == fresh.first() }?.name ?: "A game"} has an update"
            } else "${fresh.size} games have updates"
        }
    }

    fun updateGame(appId: Int, name: String) {
        SteamDownloads.start(getApplication(), appId, name)
        if (!Connection.possible(getApplication())) message = "The update starts when you are back online"
    }

    /** What was left undone for want of a connection is tried again. */
    fun cameOnline() {
        games.orEmpty().filter { library.needsArt(it) }.forEach { tried.remove(it.id) }
        renewed.clear()
        repainted.clear()
        lookUpMissing()
        lookForUpdates()
        lookForStoreUpdates()
        checkForUpdate()
        // what could not be read for want of a connection
        sizeAsked.clear()
        refreshStores(force = true)
        loadSizes()
    }

    fun acceptPackage(address: String) = PackageDownloads.accept(getApplication(), address)

    fun cancelPackage(address: String) = PackageDownloads.cancel(address)

    fun readPackage(source: Uri) = task("Reading the package…") { unpacked = io { packages.unpack(source) } }

    fun installPackage() {
        val waiting = unpacked ?: return
        unpacked = null
        task("Adding ${waiting.profile.verName}…") {
            io { packages.install(waiting) }
            packageRevision++
            message = "${waiting.profile.verName} was added"
        }
    }

    fun discardPackage() {
        unpacked = null
        task(null) { io { packages.discard() } }
    }

    fun removePackage(profile: ContentProfile) = task("Removing…") {
        io { packages.remove(profile) }
        packageRevision++
    }

    fun addDriver(source: Uri) = task("Adding the driver…") {
        io { packages.addDriver(source) }
        packageRevision++
    }

    /** Rises whenever a preset, or which one is the usual, changes. */
    var presetRevision by mutableIntStateOf(0)
        private set

    fun presetsChanged() {
        presetRevision++
    }

    fun importPreset(emulator: Emulator, source: Uri) = task(null) {
        io { PresetFiles(getApplication()).import(emulator, source) }
        presetRevision++
        message = "The preset was added"
    }

    fun exportPreset(emulator: Emulator, id: String) = task(null) {
        val file = io { PresetFiles(getApplication()).export(emulator, id) }
        message = "Written to ${file.path}"
    }

    /** Rises whenever a touch layout changes here; the editors' changes come with [revision]. */
    var layoutRevision by mutableIntStateOf(0)
        private set
    var readyLayouts by mutableStateOf<List<String>?>(null)
        private set
    var readyLayoutsFailed by mutableStateOf(false)
        private set

    private val layouts by lazy { Layouts(getApplication()) }

    /** Gets what a connected controller does before the screens do, while one is being set up. */
    var padListener: ((InputEvent) -> Boolean)? = null

    /** A change to a layout small enough to be made at once. */
    fun changeLayouts(work: () -> Unit) {
        runCatching(work).onFailure { message = it.message ?: "The layout could not be saved" }
        layoutRevision++
    }

    private fun layoutTask(label: String? = null, work: suspend () -> Unit) = task(label) {
        work()
        layoutRevision++
    }

    fun createLayout(name: String) = layoutTask { open(Screen.Layout(io { layouts.create(name) })) }

    fun importLayout(source: Uri) = layoutTask { open(Screen.Layout(io { layouts.import(source) })) }

    fun renameLayout(id: Int, name: String) = layoutTask { io { layouts.rename(id, name) } }

    fun duplicateLayout(id: Int) = layoutTask {
        val copy = io { layouts.duplicate(id) }
        back()
        open(Screen.Layout(copy))
    }

    fun deleteLayout(id: Int) {
        back()
        layoutTask { io { layouts.remove(id) } }
    }

    fun exportLayout(id: Int) = task(null) {
        val file = io { layouts.export(id) }
        message = "Written to ${file.path}"
    }

    fun forgetController(id: Int, controller: String) = layoutTask { io { layouts.forgetController(id, controller) } }

    fun lookForLayouts() {
        if (readyLayouts != null) return
        readyLayoutsFailed = false
        viewModelScope.launch {
            runCatching { io { layouts.readyMade() } }.onSuccess { readyLayouts = it }.onFailure { readyLayoutsFailed = true }
        }
    }

    fun addReadyLayout(name: String) = layoutTask {
        io { layouts.addReadyMade(name) }
        message = "${name.removeSuffix(".icp")} was added"
    }

    fun removeDriver(id: String) = task("Removing…") {
        io { packages.removeDriver(id) }
        packageRevision++
    }

    private val tried = HashSet<String>()
    private val renewed = HashSet<String>()
    private val repainted = HashSet<String>()
    private var artWorkers = 0
    private val ART_AT_ONCE = 6
    private var readingStores: kotlinx.coroutines.Job? = null
    private val lastStoreRead = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val sizeAsked = HashSet<String>()
    private val sizeTurn = kotlinx.coroutines.sync.Semaphore(4)
    private val wantedArt = LinkedHashSet<String>()
    /** Tiles the grid is showing now, filled and emptied by the tiles themselves. */
    private val onScreen = LinkedHashSet<String>()
    private var batch: kotlinx.coroutines.Deferred<Unit>? = null
    private val reading = Mutex()
    private val saveModels = HashMap<String, SaveModel>()
    private val clouds = HashMap<String, CloudModel>()
    private val writing = Mutex()
    /** The game whose page was opened from the list last: coming back, a controller starts on it again. */
    var lastOpened: String? = null

    init {
        // after the state and library are initialized above this block
        viewModelScope.launch { followSetup() }
        checkForUpdate()
        viewModelScope.launch { whatsNew = withContext(Dispatchers.IO) { com.orion.emu.library.AppUpdate.whatsNew(getApplication()) } }
        library.takeReturnPage()?.let { stack.add(Screen.GamePage(it)) }
        library.takeReturnSetup()?.let { (container, game) ->
            stack.add(if (game != null) Screen.GamePage(game) else Screen.Containers)
            stack.add(Screen.Configure(container, game, "WINE"))
        }
        // a sign-in hand-over that no dock took does not stay behind
        viewModelScope.launch(Dispatchers.IO) { if (ProcessHelper.listRunningWineProcesses().isEmpty()) SteamPlay.clean(getApplication()) }
        // what the Steam screens show is read before anyone opens them
        viewModelScope.launch(Dispatchers.IO) {
            SteamDownloads.show(getApplication())
            // downloads that were running when the app was closed go on by themselves; the screens say so too
            SteamDownloads.state.value.values.filter { it.resumed && it.running && it.step != Download.Step.GAME }.let { back ->
                if (back.isNotEmpty()) message = if (back.size == 1) "Resuming the ${back[0].name} download" else "Resuming ${back.size} downloads"
            }
            runCatching { if (SteamAccount(getApplication()).name() != null) SteamLibrary(getApplication()).cached() }
        }
        // Epic and GOG downloads that were running when the app was closed go on by themselves; the ones that were paused stay paused
        viewModelScope.launch(Dispatchers.IO) {
            com.orion.emu.epic.EpicDownloads.restore(getApplication())
            com.orion.emu.gog.GogDownloads.restore(getApplication())
            com.orion.emu.itch.ItchDownloads.restore(getApplication())
        }
        resumeDownloads()
        viewModelScope.launch { SteamDownloads.installs.drop(1).collect { refresh() } }
        // a game that finished installing leaves the not-installed games and takes its place among the others, with the same id
        viewModelScope.launch { com.orion.emu.epic.EpicDownloads.installs(getApplication()).drop(1).collect { refresh() } }
        viewModelScope.launch { com.orion.emu.gog.GogDownloads.installs(getApplication()).drop(1).collect { refresh() } }
        viewModelScope.launch { com.orion.emu.itch.ItchDownloads.installs(getApplication()).drop(1).collect { refresh() } }
        loadSizes()
        refreshStores(force = true)
        lookForStoreUpdates()
        viewModelScope.launch {
            com.orion.emu.library.StoreSync.version.drop(1).collect {
                refresh()
                loadSizes()
            }
        }
        viewModelScope.launch {
            PackageDownloads.installed.drop(1).collect {
                packageRevision++
                // a Wine that was just added ends the need to choose one
                wineMissing = ready && withContext(Dispatchers.IO) { !library.hasWine() }
            }
        }
        viewModelScope.launch { PackageDownloads.said.collect { message = it } }
        viewModelScope.launch(Dispatchers.IO) { if (GameMoves.state.value == null) DriveC(getApplication()).tidy() }
        viewModelScope.launch { GameMoves.said.collect { message = it } }
        viewModelScope.launch { GameMoves.ended.drop(1).collect { refresh() } }
    }

    fun open(screen: Screen) {
        if (stack.last() != screen) stack.add(screen)
    }

    fun back() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    /** Goes to the library with only one store's games listed. */
    fun showLibrary(show: LibraryShow) {
        chooseShow(show)
        shelf = 0
        shelfChosen = true
        tab = 0
        while (stack.size > 1) back()
    }

    /** The way to a store's games: the library, filtered, when someone is signed in; else the page where to sign in. */
    fun openStore(store: String, signIn: Screen) {
        val app = getApplication<android.app.Application>()
        val account = when (store) {
            Store.STEAM -> SteamAccount(app).name()
            Store.EPIC -> com.orion.emu.epic.EpicSession(com.orion.emu.epic.EpicAccount(app)).name()
            Store.ITCH -> com.orion.emu.itch.ItchSession(com.orion.emu.itch.ItchAccount(app)).name()
            else -> com.orion.emu.gog.GogSession(com.orion.emu.gog.GogAccount(app)).name()
        }
        if (account == null) { back(); open(signIn) }
        else showLibrary(when (store) { Store.STEAM -> LibraryShow.STEAM; Store.EPIC -> LibraryShow.EPIC; Store.ITCH -> LibraryShow.ITCH; else -> LibraryShow.GOG })
    }

    fun showWide(value: Boolean) {
        wide = value
        library.wideCards = value
    }

    fun game(id: String): Game? = games?.firstOrNull { it.id == id }

    /** Takes up settings, theme, language and the library's view after a backup was restored. */
    fun applyRestoredState(refreshStores: Boolean = true) {
        val app = getApplication<Application>()
        com.orion.emu.i18n.Tr.init(app)
        ThemeStore.reload(app)
        com.orion.emu.library.Downloader.load(app)
        autoUpdate = com.orion.emu.library.SystemSetup.automatic(app)
        snowfall = library.snowfall
        wide = library.wideCards
        show = library.viewShow
        sort = library.viewSort
        tag = library.viewTag
        installedFirst = library.installedFirst
        myGamesOrder = library.myGamesOrder
        collections = library.collections.all()
        collection = library.viewCollection?.takeIf { id -> collections.any { it.id == id } }
        refresh()
        if (refreshStores) refreshStores(force = true)
    }

    fun refresh() {
        viewModelScope.launch {
            reload()
            lookUpMissing()
        }
    }

    private suspend fun reload() {
        try {
            val (system, installed, boxes) = withContext(Dispatchers.IO) {
                val ready = library.systemReady()
                val scanned = library.games()
                // only scan the library again when a card was actually added
                val adopted = if (ready) runCatching { giveSteamCards(scanned) }.getOrDefault(false) else false
                Triple(ready, if (adopted) library.games() else scanned, library.containers())
            }
            // the games the accounts own and the phone does not hold sit among the others, with the same pictures and page
            val waiting = if (!system) emptyList() else withContext(Dispatchers.IO) {
                val all = runCatching { ownedGames(installed) }.getOrDefault(emptyList())
                owned = all.associateBy { it.id }
                // Steam's list says what each game takes, before anyone asks
                val known = all.mapNotNull { o -> o.size?.let { o.id to it } }.toMap()
                if (known.isNotEmpty()) storeSizes = storeSizes + known
                runCatching { library.pending(all, installed.map { it.id }.toSet()) }.getOrDefault(emptyList())
            }
            val list = if (waiting.isEmpty()) installed else (installed + waiting).sortedWith(compareBy<Game> { it.pending != null }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            ready = system
            wineMissing = system && withContext(Dispatchers.IO) { !library.hasWine() }
            games = if (list.isEmpty() || padTo <= list.size) list else List(padTo) { i ->
                val game = list[i % list.size]
                if (i < list.size) game else game.copy(id = "${game.id}-$i", name = "${'A' + i % 26} ${game.name}")
            }.sortedBy { it.name.lowercase() }
            containers = boxes
            updates = withContext(Dispatchers.IO) {
                runCatching { if (SteamAccount(getApplication()).name() != null) SteamLibrary(getApplication()).updates() else emptySet() }.getOrDefault(emptySet())
            }
            revision++
            readAhead(games.orEmpty().filter { it.pending == null })
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.e(TAG, "The library could not be read", e)
            message = "The library could not be read: ${e.message}"
            if (games == null) games = emptyList()
        }
    }

    /** The games Epic and GOG list for the signed-in accounts (as last read), less those already on the phone. */
    /** A Steam game that finished installing without a card (its program was not found then) gets one, or it would be nowhere. */
    private suspend fun giveSteamCards(installed: List<Game>): Boolean {
        val app = getApplication<android.app.Application>()
        val steam = SteamLibrary(app)
        val busy = SteamDownloads.state.value.filterValues { it.unfinished }.keys
        val missing = steam.installed().keys - installed.mapNotNull { it.steamApp }.toSet() - busy
        if (missing.isEmpty()) return false
        var added = false
        for (game in steam.cached().filter { it.id in missing }) {
            runCatching { SteamPlay(app).addToLibrary(library, game); added = true }
        }
        return added
    }

    private fun ownedGames(installed: List<Game>): List<OwnedGame> {
        val app = getApplication<android.app.Application>()
        val epicInstalls = com.orion.emu.epic.EpicDownloads.installs(app).value
        val gogInstalls = com.orion.emu.gog.GogDownloads.installs(app).value
        val itchInstalls = com.orion.emu.itch.ItchDownloads.installs(app).value
        val epicSession = com.orion.emu.epic.EpicSession(com.orion.emu.epic.EpicAccount(app))
        val gogSession = com.orion.emu.gog.GogSession(com.orion.emu.gog.GogAccount(app))
        val itchSession = com.orion.emu.itch.ItchSession(com.orion.emu.itch.ItchAccount(app))
        // a finished install hides its game only while a card holds its program: after a container was deleted or the card removed the files
        // are still there, and the game is listed again to install, which takes them over as they are
        val withCard = installed.mapNotNull { com.orion.emu.library.StoreInstalls.of(app, it) }.map { it.store to it.key }.toSet()
        val epic = if (epicSession.name() == null) emptyList() else com.orion.emu.epic.EpicLibrary(app, epicSession).cached()
            .filter { !(epicInstalls[it.id]?.finished == true && (Store.EPIC to it.id) in withCard) }.map { OwnedGame(Store.EPIC, it.id, it.title ?: it.id, it.tall, it.wide) }
        val gog = if (gogSession.name() == null) emptyList() else com.orion.emu.gog.GogLibrary(app, gogSession).cached()
            .filter { !(gogInstalls[it.id]?.finished == true && (Store.GOG to it.id) in withCard) }.map { OwnedGame(Store.GOG, it.id, it.title, it.cover ?: it.image, it.background) }
        val itch = if (itchSession.name() == null) emptyList() else com.orion.emu.itch.ItchLibrary(app, itchSession).cached()
            .filter { !(itchInstalls[it.key]?.finished == true && (Store.ITCH to it.key) in withCard) }.map { OwnedGame(Store.ITCH, it.id, it.title, it.image.ifBlank { null }) }
        // Steam: the owned games, less those with a card and those that have been installed (or are being)
        val steam = if (SteamAccount(app).name() == null) emptyList() else {
            val library = SteamLibrary(app)
            // a game being fetched stays among the games to install until it has its card, so that its tile shows how far it is
            val fetching = SteamDownloads.state.value.filterValues { it.unfinished }.keys
            val have = installed.mapNotNull { it.steamApp }.toSet() + (library.installed().keys - fetching)
            library.cached().filter { it.playable && it.id !in have }.map { OwnedGame(Store.STEAM, it.id.toString(), it.name, size = it.diskBytes()) }
        }
        return steam + epic + gog + itch
    }

    /** What the stores said last time about the space each game takes, so that the tiles show it at once and offline. */
    private fun loadSizes() {
        viewModelScope.launch {
            val app = getApplication<android.app.Application>()
            val sizes = withContext(Dispatchers.IO) {
                val epic = runCatching { com.orion.emu.epic.EpicLooks(app, com.orion.emu.epic.EpicSession(com.orion.emu.epic.EpicAccount(app))).all() }.getOrDefault(emptyMap())
                val gog = runCatching { com.orion.emu.gog.GogLooks(app, com.orion.emu.gog.GogSession(com.orion.emu.gog.GogAccount(app))).all() }.getOrDefault(emptyMap())
                val itch = runCatching { com.orion.emu.itch.ItchLooks(app, com.orion.emu.itch.ItchSession(com.orion.emu.itch.ItchAccount(app))).all() }.getOrDefault(emptyMap())
                epic.mapKeys { Store.pendingId(Store.EPIC, it.key) }.mapValues { it.value.disk } +
                    gog.mapKeys { Store.pendingId(Store.GOG, it.key) }.mapValues { it.value.disk } +
                    itch.mapKeys { Store.pendingId(Store.ITCH, it.key) }.mapValues { it.value.disk }
            }
            storeSizes = storeSizes + sizes
        }
    }

    /** Asked for by hand: reads the three libraries now, and says what came of it. */
    fun readStoresAgain() {
        if (!Connection.possible(getApplication())) {
            message = "No internet connection. Your stores are read when you are back."
            return
        }
        message = "Reading your Steam, GOG, Epic and itch.io libraries…"
        refreshStores(force = true)
    }

    /**
     * Reads all signed-in store libraries automatically whenever Orion opens with internet (or [force] is true),
     * refreshing Home as each store completes so newly purchased or signed-in games appear without manual clicks.
     */
    fun refreshStores(force: Boolean = false) {
        if (readingStores?.isActive == true) return
        val app = getApplication<android.app.Application>()
        val now = System.currentTimeMillis()
        fun due(store: String) = com.orion.emu.library.StoreSync.isDue(lastStoreRead[store], now, force, STORES_EVERY_MS)
        if (!listOf(Store.EPIC, Store.GOG, Store.ITCH, Store.STEAM).any(::due)) return
        readingStores = viewModelScope.launch(Dispatchers.IO) {
            if (!Connection.possible(app)) return@launch
            suspend fun read(store: String, signedIn: () -> Boolean, ask: suspend () -> Unit) {
                if (!due(store)) return
                val ok = runCatching { if (signedIn()) { ask(); true } else null }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; Log.w(TAG, "$store's library could not be read", it) }
                    .getOrNull()
                if (ok == true) {
                    lastStoreRead[store] = System.currentTimeMillis()
                    withContext(Dispatchers.Main) {
                        refresh()
                        loadSizes()
                    }
                }
            }
            read(Store.EPIC, { com.orion.emu.epic.EpicSession(com.orion.emu.epic.EpicAccount(app)).name() != null }) {
                com.orion.emu.epic.EpicLibrary(app, com.orion.emu.epic.EpicSession(com.orion.emu.epic.EpicAccount(app))).refresh()
            }
            read(Store.GOG, { com.orion.emu.gog.GogSession(com.orion.emu.gog.GogAccount(app)).name() != null }) {
                com.orion.emu.gog.GogLibrary(app, com.orion.emu.gog.GogSession(com.orion.emu.gog.GogAccount(app))).refresh()
            }
            read(Store.ITCH, { com.orion.emu.itch.ItchSession(com.orion.emu.itch.ItchAccount(app)).name() != null }) {
                com.orion.emu.itch.ItchLibrary(app, com.orion.emu.itch.ItchSession(com.orion.emu.itch.ItchAccount(app))).refresh()
            }
            // Steam's reading goes through its client connection: not while a download or game is running
            if (SteamDownloads.state.value.values.none { it.running } && ProcessHelper.listRunningWineProcesses().isEmpty()) {
                read(Store.STEAM, { SteamAccount(app).name() != null }) {
                    SteamLibrary(app).refresh()
                }
            }
        }
    }

    /** What a tile on screen wants: the game's size if the store has not been asked, and its pictures sooner than the rest. */
    fun wantSize(game: Game) = askSize(game, now = false)

    /** The game whose page is open: its pictures and size do not wait in any line. */
    fun visit(game: Game) {
        askSize(game, now = true)
        if (padTo > 0 || game.id in tried || game.id in fetching || !library.needsArt(game)) return
        viewModelScope.launch { lookUpArt(game) }
    }

    private fun askSize(game: Game, now: Boolean) {
        val own = owned[game.id] ?: return
        if (own.store == Store.STEAM) return
        if (game.id in storeSizes || !library.online() || (!sizeAsked.add(game.id) && !now)) return
        viewModelScope.launch {
            if (!now) sizeTurn.acquire()
            try {
                if (game.id in storeSizes) return@launch
                // scrolled past while waiting: leave the turn to what is on screen, and ask again when it comes back
                if (!now && game.id !in onScreen) {
                    sizeAsked.remove(game.id)
                    return@launch
                }
                val app = getApplication<android.app.Application>()
                val disk = withContext(Dispatchers.IO) {
                    runCatching {
                        if (own.store == Store.EPIC) {
                            val session = com.orion.emu.epic.EpicSession(com.orion.emu.epic.EpicAccount(app))
                            val item = com.orion.emu.epic.EpicLibrary(app, session).cached().firstOrNull { it.id == own.key } ?: return@runCatching null
                            com.orion.emu.epic.EpicLooks(app, session).fetch(item).disk
                        } else if (own.store == Store.ITCH) {
                            val session = com.orion.emu.itch.ItchSession(com.orion.emu.itch.ItchAccount(app))
                            val item = com.orion.emu.itch.ItchLibrary(app, session).cached().firstOrNull { it.id == own.key } ?: return@runCatching null
                            com.orion.emu.itch.ItchLooks(app, session).fetch(item).disk.takeIf { it > 0 }
                        } else {
                            val session = com.orion.emu.gog.GogSession(com.orion.emu.gog.GogAccount(app))
                            com.orion.emu.gog.GogLooks(app, session).fetch(own.key, com.orion.emu.gog.GogDownloads.preferredLanguages()).disk
                        }
                    }.getOrNull()
                }
                // a failed look is asked again when the tile comes on screen again, or the connection returns
                if (disk != null) storeSizes = storeSizes + (game.id to disk) else sizeAsked.remove(game.id)
            } finally {
                if (!now) sizeTurn.release()
            }
        }
    }

    /**
     * Throws away what can be fetched again: temporary pictures, and what was looked up for games that are not installed.
     * Installed games, a cover the user chose, saves and downloads stay. [done] is told what was freed.
     */
    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun clearCache(done: (String) -> Unit) {
        viewModelScope.launch {
            val app = getApplication<android.app.Application>()
            val away = games.orEmpty().filter { it.pending != null }
            val freed = runCatching {
                withContext(Dispatchers.IO) {
                    var bytes = 0L
                    fun drop(file: java.io.File) {
                        val size = file.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
                        if (file.deleteRecursively()) bytes += size
                    }
                    // only these: other folders in the cache hold work in progress
                    listOf("epic-art", "gog-art", "steam-art", "itch-page", "itch-catalog").forEach { drop(java.io.File(app.cacheDir, it)) }
                    away.mapNotNull { it.info.steamId }.forEach { drop(java.io.File(app.cacheDir, "about-$it.json")) }
                    away.forEach { bytes += library.forgetFetched(it.id) }
                    val images = coil.Coil.imageLoader(app)
                    bytes += images.diskCache?.size ?: 0L
                    images.diskCache?.clear()
                    images.memoryCache?.clear()
                    bytes
                }
            }.getOrNull()
            forgetStoreAbout()
            com.orion.emu.itch.ItchDetails.forget()
            com.orion.emu.itch.ItchCatalog.forget()
            away.forEach {
                tried.remove(it.id)
                sizeAsked.remove(it.id)
            }
            storeSizes = storeSizes - away.map { it.id }.toSet()
            reload()
            done(if (freed == null) "Could not clear everything" else "Freed %.1f MB".format(freed / 1048576.0))
        }
    }

    /** A tile of a game that is not installed has come on screen: its pictures are looked for before the rest. */
    fun wantArt(game: Game) {
        if (game.pending == null || game.info.artState != LibraryStore.ArtState.NONE || game.id in tried) return
        wantedArt.add(game.id)
        lookUpMissing()
    }

    fun shown(game: Game) {
        onScreen.add(game.id)
        if (library.needsArt(game)) lookUpMissing()
    }

    fun gone(game: Game) {
        onScreen.remove(game.id)
    }

    /** What is on screen goes first, then tiles passed by; a game that is not installed waits until it has been seen. */
    private fun nextArt(): Game? {
        fun open(g: Game) = g.id !in tried && g.id !in fetching && library.needsArt(g)
        val all = games.orEmpty()
        fun first(ids: Iterable<String>) = ids.firstNotNullOfOrNull { id -> all.firstOrNull { it.id == id && open(it) } }
        return first(onScreen) ?: first(wantedArt.reversed()) ?: all.firstOrNull { it.pending == null && open(it) }
    }

    private suspend fun lookUpArt(next: Game) {
        tried.add(next.id)
        wantedArt.remove(next.id)
        // the store's own tall picture shows first; finding the full set of art takes longer
        if (next.pending != null) owned[next.id]?.let { fetch(next.id) { library.quickCover(it) } }
        fetch(next.id) {
            if (next.pending != null) owned[next.id]?.let { library.lookUpOwned(it) } else library.lookUp(next.id, next.program!!)
        }
    }

    private fun lookUpMissing() {
        // a padded debug list holds copies that are not real games
        if (padTo > 0) return
        while (artWorkers < ART_AT_ONCE && nextArt() != null) {
            artWorkers++
            viewModelScope.launch {
                try {
                    while (true) lookUpArt(nextArt() ?: break)
                } finally {
                    artWorkers--
                }
                if (artWorkers == 0) renewArt()
            }
        }
        if (artWorkers == 0) viewModelScope.launch { renewArt() }
    }

    private suspend fun renewArt() {
        // renew every stale trailer and hero first, then reload the library once
        val trailers = games.orEmpty().filter { library.oldTrailer(it) && renewed.add(it.id) }
        val heroes = games.orEmpty().filter { library.unseenHero(it) && repainted.add(it.id) }
        if (trailers.isEmpty() && heroes.isEmpty()) return
        withContext(Dispatchers.IO) {
            for (game in trailers) runCatching { library.renewTrailer(game.id) }
            for (game in heroes) runCatching { library.renewHero(game.id) }
        }
        reload()
    }

    private suspend fun fetch(id: String, work: () -> Unit) {
        fetching[id] = true
        try {
            withContext(Dispatchers.IO) { work() }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.e(TAG, "Pictures could not be fetched", e)
        } finally {
            fetching.remove(id)
        }
        reloadSoon()
    }

    /**
     * Lookups that end close together share one reading of the library, so the grid is not rebuilt for each. Returns
     * when what the caller brought is on screen.
     */
    private suspend fun reloadSoon() {
        val next = batch ?: viewModelScope.async {
            kotlinx.coroutines.delay(200)
            // whoever comes from here on waits for the next reading
            batch = null
            reading.withLock { reload() }
        }.also { batch = it }
        next.await()
    }

    private fun task(label: String?, work: suspend () -> Unit) {
        viewModelScope.launch {
            if (label != null) working = label
            try {
                work()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e(TAG, "Failed: $label", e)
                message = e.message ?: "That did not work"
            } finally {
                if (label != null) working = null
            }
            reload()
        }
    }

    private suspend fun <T> io(work: () -> T): T = withContext(Dispatchers.IO) { work() }

    fun add(program: File, title: String, header: PeHeader?, match: ArtFinder.Match?, choice: ContainerChoice) {
        if (needsWine()) return
        val label = if (choice is ContainerChoice.New || containers.isEmpty()) "Setting up a Wine container…" else "Adding the game…"
        viewModelScope.launch {
            working = label
            try {
                val id = library.add(program, title, header, choice)
                tried.add(id)
                reload()
                // the Add screen gives way to the new game's page
                stack.remove(Screen.Add)
                open(Screen.GamePage(id))
                working = null
                fetch(id) {
                    if (match == null) library.lookUp(id, program)
                    else if (!library.applyMatch(id, match)) library.useIconCover(id, program, settled = false)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e(TAG, "The game could not be added", e)
                message = e.message ?: "The game could not be added"
            } finally {
                working = null
            }
        }
    }

    fun applyMatch(game: Game, match: ArtFinder.Match) {
        viewModelScope.launch {
            fetch(game.id) { if (!library.applyMatch(game.id, match)) message = "No pictures could be downloaded for ${match.title}" }
        }
    }

    fun useOffer(game: Game, kind: LibraryStore.Art, offer: ArtFinder.Offer) {
        viewModelScope.launch {
            fetch(game.id) { if (!library.useOffer(game.id, kind, offer)) message = "That picture could not be downloaded" }
        }
    }

    fun dropArt(game: Game, kind: LibraryStore.Art) = task(null) { io { library.dropArt(game.id, kind) } }

    fun chooseTrailer(game: Game, trailer: String?, clip: String? = null) = task(null) { io { library.chooseTrailer(game.id, trailer, clip) } }

    fun automaticTrailer(game: Game) = task(null) { io { library.automaticTrailer(game.id) } }

    /** Where "Look for missing covers" is, as "3 of 12"; null when it is not running. */
    var coverSearch by mutableStateOf<String?>(null)
        private set

    /** A store cover is held, or the game's own picture is, or the player chose one: nothing is missing. */
    private fun hasCover(game: Game) = when {
        game.info.artState == LibraryStore.ArtState.OWN -> true
        game.program == null -> game.cover != null
        else -> game.info.artState == LibraryStore.ArtState.FOUND && game.cover != null
    }

    fun refetchAll() {
        if (coverSearch != null) return
        if (!library.onlineArt) return run { message = "Online pictures are switched off in Settings" }
        if (!library.online()) return run { message = "Looking for covers needs the internet" }
        // installed games, and the ones an account owns that are not on the phone; a match the player chose by hand is never touched
        val missing = games.orEmpty().filter { !hasCover(it) && (it.program != null || owned[it.id] != null) }
        if (missing.isEmpty()) return run { message = "Every game has its cover" }
        viewModelScope.launch {
            var found = 0
            try {
                missing.forEachIndexed { index, game ->
                    coverSearch = "${index + 1} of ${missing.size}"
                    fetch(game.id) {
                        val program = game.program
                        if (program != null) {
                            library.store.artFile(game.id, LibraryStore.Art.COVER).delete()
                            library.lookUp(game.id, program)
                        } else owned[game.id]?.let { library.lookUpOwned(it) }
                    }
                    if (games?.firstOrNull { it.id == game.id }?.let(::hasCover) == true) found++
                }
            } finally {
                coverSearch = null
            }
            val rest = missing.size - found
            message = when {
                rest == 0 -> if (found == 1) "Found the cover" else "Found covers for all $found games"
                found > 0 -> "Found covers for $found of ${missing.size} games. For the rest, pick one by hand on the game's page"
                rest == 1 -> "No cover found for that game. Pick one by hand on the game's page"
                else -> "No covers found for those $rest games. Pick them by hand on the games' pages"
            }
        }
    }

    fun useOwnPicture(game: Game, kind: LibraryStore.Art, uri: Uri) = task(null) {
        val resolver = getApplication<Application>().contentResolver
        if (!io { library.useOwnPicture(game.id, kind) { resolver.openInputStream(uri) } }) message = "That file is not a picture"
    }

    fun favourite(game: Game) = task(null) { io { library.setFavourite(game.id, !game.info.favourite) } }

    fun setTags(game: Game, tags: List<String>) = task(null) {
        io { library.setTags(game.id, tags) }
        // a filter on a tag nothing has any more would show an empty library with no way to see why
        if (tag != null && game.info.tags.any { it.equals(tag, true) } && tags.none { it.equals(tag, true) } && games.orEmpty().none { it.id != game.id && LibraryView.hasTag(it, tag) }) chooseTag(null)
    }

    private val collectionLock = kotlinx.coroutines.sync.Mutex()

    /** Runs a change to the collections off the main thread, then shows what they are now. */
    private fun collect(change: GameCollections.() -> Unit) {
        viewModelScope.launch {
            // one change at a time, so that two quick ones end as the player made them
            collections = collectionLock.withLock {
                io {
                    library.collections.change()
                    library.collections.all()
                }
            }
            // a collection that is gone leaves the library showing nothing, with no way to see why
            if (collection != null && collections.none { it.id == collection }) chooseCollection(null)
        }
    }

    /** Makes a collection, with [first] games in it. Returns false (and makes nothing) when the name is empty or taken. */
    fun createCollection(name: String, first: Set<String> = emptySet()): Boolean {
        val clean = GameCollections.clean(name)
        if (clean.isEmpty() || collections.any { it.name.equals(clean, ignoreCase = true) }) return false
        collect { create(clean, first) }
        return true
    }

    fun renameCollection(id: String, name: String): Boolean {
        val clean = GameCollections.clean(name)
        if (clean.isEmpty() || collections.any { it.id != id && it.name.equals(clean, ignoreCase = true) }) return false
        collect { rename(id, clean) }
        return true
    }

    fun deleteCollection(id: String) = collect { delete(id) }
    fun putInCollection(id: String, game: Game, inside: Boolean) = collect { put(id, game.id, inside) }
    fun setCollectionGames(id: String, games: Set<String>) = collect { setGames(id, games) }

    /** Whether this game's shortcut can be pointed at another program. */
    fun canChangeExe(game: Game): Boolean = library.canRetarget(game)

    fun changeExe(game: Game, program: File) = task("Changing the exe…") {
        io { library.changeExe(game, program) }
    }

    fun rename(game: Game, title: String) = task(null) {
        io {
            library.rename(game, title)
            library.games().firstOrNull { it.id == game.id }?.let(outside::refresh)
        }
    }

    /** Downloads that were running, or that gave way to a game, go on once no game runs. */
    fun resumeDownloads() {
        viewModelScope.launch(Dispatchers.IO) { if (ProcessHelper.listRunningWineProcesses().isEmpty()) SteamDownloads.release(getApplication()) }
        afterGame()
    }

    /** A game's save backups; kept here so that leaving the page does not stop a copy half way. */
    fun saves(id: String): SaveModel = saveModels.getOrPut(id) {
        SaveModel(com.orion.emu.saves.SaveBackups(getApplication()), viewModelScope, getApplication<android.app.Application>().contentResolver) { library.games().firstOrNull { it.id == id } }
    }

    /** A game's cloud saves; kept here so that leaving the page does not stop a transfer half way. */
    fun cloud(store: String, key: String, containerId: Int): CloudModel? = clouds["$store.$key.$containerId"]
        ?: library.containerHome(containerId)?.let { home -> com.orion.emu.library.CloudBackends.of(getApplication(), store, key, home) }
            ?.let { CloudModel(it, viewModelScope).also { model -> clouds["$store.$key.$containerId"] = model } }

    fun remove(game: Game) = task("Removing…") {
        io {
            library.remove(game)
            outside.forget(game.id)
        }
        stack.remove(Screen.GamePage(game.id))
    }

    /** Deletes the game's files from the phone as well as its card. */
    fun deleteForGood(game: Game) = task("Deleting…") {
        io {
            val steam = game.steamApp
            val managed = com.orion.emu.library.StoreInstalls.of(getApplication(), game)
            if (managed != null) {
                // the store's own record of the install goes with the files, so that the game is not-installed again and can be fetched anew
                val finished = kotlinx.coroutines.CompletableDeferred<Unit>()
                val done = { finished.complete(Unit); Unit }
                if (managed.store == com.orion.emu.library.Store.GOG) com.orion.emu.gog.GogDownloads.uninstall(getApplication(), managed.key, done)
                else if (managed.store == com.orion.emu.library.Store.ITCH) com.orion.emu.itch.ItchDownloads.uninstall(getApplication(), managed.key, done)
                else com.orion.emu.epic.EpicDownloads.uninstall(getApplication(), managed.key, done)
                kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(120_000) { finished.await() } }
            } else if (steam == null) library.delete(game) else {
                SteamDownloads.cancel(getApplication(), steam)
                SteamDownloads.uninstall(getApplication(), steam)
                SteamLibrary(getApplication()).discard(steam)
                library.remove(game)
            }
            outside.forget(game.id)
        }
        stack.remove(Screen.GamePage(game.id))
    }

    /**
     * After a game: backs its saves up where that was asked for, and for a Steam game notes whether it can now start
     * offline and sends what it changed if its saves sync by themselves.
     */
    private fun afterGame() = viewModelScope.launch(Dispatchers.IO) {
        // Wine can take a few seconds to be gone after a game
        var waits = 0
        while (ProcessHelper.listRunningWineProcesses().isNotEmpty()) {
            if (++waits > 6) {
                // what was played stays noted, and the next return to the library tries again
                if (library.played() != null) withContext(Dispatchers.Main) { message = "A game still seems to be running, so its saves are not synced yet" }
                return@launch
            }
            delay(5_000)
        }
        val game = library.takePlayed() ?: return@launch
        val copied = runCatching { if (com.orion.emu.saves.SaveBackups(getApplication()).afterPlay(game)) "${game.name}: saves backed up" else null }
            .getOrElse { "${game.name}: the saves could not be backed up. ${it.message.orEmpty()}" }
        if (copied != null) withContext(Dispatchers.Main) { message = copied }
        game.steamApp?.let { appId -> library.dockReport(game.containerId)?.let { SteamOffline(getApplication()).observe(appId, it) } }
        val (store, key) = com.orion.emu.library.CloudBackends.keyOf(getApplication(), game) ?: return@launch
        val home = library.containerHome(game.containerId) ?: return@launch
        val saves = com.orion.emu.library.CloudBackends.of(getApplication(), store, key, home) ?: return@launch
        if (!saves.automatic || com.orion.emu.library.StoreOffline.get(getApplication(), store.lowercase(), key)) return@launch
        val said = runCatching {
            val report = saves.look()
            val sent = saves.send(report, report.files.filter { it.toCloud })
            val torn = report.files.count { it.state == SaveState.BOTH }
            when {
                torn > 0 -> "${game.name}: saves changed on both sides. Choose under Cloud saves."
                sent > 0 -> "${game.name}: ${counted(sent, "save", "saves")} sent to ${saves.store}"
                else -> null
            }
        }.getOrElse { "${game.name}: the saves could not be sent to ${saves.store}. ${it.message.orEmpty()}" }
        if (said != null) withContext(Dispatchers.Main) { message = said }
    }

    fun move(game: Game, choice: ContainerChoice) = task("Moving the game…") { library.move(game, choice) }

    /** Starts moving a game's files to drive C, or back, as [plan] says. */
    fun moveFiles(plan: MovePlan.Ready) {
        viewModelScope.launch {
            val busy = withContext(Dispatchers.IO) { ProcessHelper.listRunningWineProcesses().isNotEmpty() }
            if (busy) message = "Close the running game first" else GameMoves.start(getApplication(), plan)
        }
    }

    fun playBlocker(game: Game): String? = library.playBlocker(game, fileAccess)

    fun launch(activity: Activity, game: Game) {
        if (game.pending != null) return
        playBlocker(game)?.let {
            message = it
            return
        }
        if (needsWine()) return
        // Orion starts afresh when a game ends, which would cut a move off
        if (GameMoves.state.value != null) {
            message = "A game's files are being moved. Play when that is done."
            return
        }
        task(if (game.steamApp != null) "Getting Steam ready…" else null) {
            // hand the UI's picture memory to the game: bitmaps re-decode from the disk cache when the
            // player comes back, so nothing is lost - Wine/Box64 just get the headroom while it runs
            runCatching { coil.Coil.imageLoader(getApplication()).memoryCache?.clear() }
            headers.evictAll()
            covers.evictAll()
            // a version of DXVK, VKD3D or Box64 that was chosen but never downloaded is fetched first, with what it is said
            try { library.launch(activity, game) { working = it } } finally { working = null }
        }
    }

    fun saveSettings(game: Game, before: GameSettings, after: GameSettings) = task(null) { io { library.saveSettings(game, before, after) } }

    fun resetSettings(game: Game) = task(null) { io { library.resetSettings(game) } }

    fun createContainer(name: String) {
        if (!needsWine()) task("Setting up a Wine container…") { library.resolve(ContainerChoice.New(name)) }
    }

    /** Makes a container and goes on to its settings. */
    fun createByHand(name: String, wine: String) = task("Setting up a Wine container…") {
        open(Screen.Configure(library.resolve(ContainerChoice.New(name, wine)).id))
    }

    /** Changes are written one after another, in the order they were made. */
    fun saveSetup(setup: Setup, changes: Map<String, String?>) {
        val game = setup.gameId?.let(::game)
        if (setup.isGame && game == null) return
        task(null) { writing.withLock { io { library.saveSetup(setup.containerId, game, changes) } } }
    }

    /** The picture Windows shows on its desktop; [done] gets the mark that says it changed. */
    fun useWallpaper(uri: Uri, done: (String) -> Unit) = task(null) {
        val stamp = io { library.useWallpaper(uri) }
        if (stamp == null) message = "That file is not a picture" else done(stamp.toString())
    }

    /** Adds a sound font to the ones that can be chosen; [done] gets its name. */
    fun addSoundFont(uri: Uri, done: (String) -> Unit) = task("Adding the sound font…") { done(library.addSoundFont(uri)) }

    fun renameContainer(id: Int, name: String) = task(null) { io { library.renameContainer(id, name) } }

    fun duplicateContainer(id: Int) = task("Copying the container…") { library.duplicateContainer(id) }

    fun deleteContainer(id: Int, moveGamesTo: Int?) = task("Deleting the container…") { library.deleteContainer(id, moveGamesTo) }

    fun makeDefault(id: Int) = task(null) { io { library.makeDefault(id) } }

    private companion object {
        /** How many games get their page facts read at once. */
        const val AHEAD_AT_ONCE = 4

        /** Minimum pause between automatic store re-reads while returning to the app in the same session. */
        const val STORES_EVERY_MS = 60_000L
        const val TAG = "OrionLibrary"
    }
}

private const val ASKED_FOR_UPDATES = "updates_asked"
/** How long an answer about updates holds. */
private const val UPDATES_EVERY = 6 * 60 * 60 * 1000L
