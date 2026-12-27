package com.orion.emu.library

import android.content.Context
import android.os.Environment
import android.util.Log
import com.orion.emu.container.ContainerManager
import com.orion.emu.epic.EpicDownloads
import com.orion.emu.gog.GogDownloads
import com.orion.emu.itch.ItchDownloads
import com.orion.emu.steam.SafeFiles
import com.orion.emu.steam.SteamClientFiles
import com.orion.emu.steam.SteamDownloads
import com.orion.emu.steam.SteamLibrary
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Where a game's files are, as its container sees them. */
enum class GamePlace { UNKNOWN, OUTSIDE, ON_C, MOVED_TO_C }

/** A storage destination offered when moving a game's files. */
data class MoveOption(
    val label: String,
    val detail: String,
    val base: File?,
    val back: Boolean = false,
)

sealed interface MovePlan {
    data class Ready(
        val gameId: String,
        val name: String,
        val from: File,
        val to: File,
        val files: Int,
        val bytes: Long,
        val free: Long,
        /** Out of drive C again, to where the game came from. */
        val back: Boolean,
        val steam: Int?,
        val toDriveC: Boolean = !back,
        val targetLabel: String? = null,
    ) : MovePlan {
        val fits get() = free - SPARE >= bytes
    }

    data class Refused(val why: String) : MovePlan

    companion object {
        /** Left free on the storage a game is moved to. */
        const val SPARE = 500L * 1024 * 1024
    }
}

/**
 * Moves a game's files between drive C, internal storage, SD cards, and USB OTG drives. The files are copied and
 * checked first, then the game is switched over, and only then is the old copy deleted, so that the game is whole in
 * one place at every moment. What was under way is written down, for [tidy] to finish or undo should the app stop
 * half way.
 *
 * A Steam game is on drive C when it lies in Orion's own storage: every container reaches Valve's folder there through
 * a link in its Program Files.
 */
class DriveC(context: Context) {

    private val app = context.applicationContext
    private val library = GameLibrary(app)
    private val steam by lazy { SteamLibrary(app) }
    private val journal = File(app.filesDir, "drive-move.json")

    private fun driveOf(containerId: Int): File? = library.containerHome(containerId)?.let { File(it, ".wine/drive_c") }

    private fun under(file: File, folder: File) = file.path == folder.path || file.path.startsWith(folder.path.trimEnd('/') + "/")

    private fun canonical(file: File): File = runCatching { file.canonicalFile }.getOrDefault(file.absoluteFile)

    fun place(game: Game): GamePlace {
        val program = game.program ?: return GamePlace.UNKNOWN
        val drive = driveOf(game.containerId) ?: return GamePlace.UNKNOWN
        val real = canonical(program)
        val here = under(real, canonical(drive)) || (game.steamApp != null && under(real, canonical(SteamClientFiles(app).root)))
        if (!here) return GamePlace.OUTSIDE
        return if (library.store.read(game.id).cameFrom != null) GamePlace.MOVED_TO_C else GamePlace.ON_C
    }

    /** Storage destinations this game can be moved to across Drive C, Phone storage, SD cards, and USB OTG drives. */
    fun options(game: Game): List<MoveOption> {
        val out = ArrayList<MoveOption>()
        val seen = HashSet<String>()
        val currentPlace = place(game)
        val currentFolder = currentFolder(game)
        val currentVolRoot = currentFolder?.let { StorageVolumes.matchVolume(app, it)?.root?.let(::canonical)?.path }

        val prevPath = library.store.read(game.id).cameFrom?.let(::File)
        if (prevPath != null && (currentFolder == null || canonical(prevPath) != canonical(currentFolder))) {
            out += MoveOption(
                label = "Back to ${StorageVolumes.matchVolume(app, prevPath)?.label ?: "original location"}",
                detail = StorageVolumes.placeLabel(app, prevPath),
                base = prevPath.parentFile,
                back = true,
            )
            seen += canonical(prevPath).path
        }

        if (currentPlace == GamePlace.OUTSIDE) {
            val detail = if (game.steamApp != null) "Orion's internal Steam folder" else "Container drive C (${game.containerName})"
            out += MoveOption("Drive C (Orion storage)", detail, base = null, back = false)
        }

        val storeSub = when {
            game.steamApp != null -> "OrionGames/Steam"
            game.store == Store.EPIC -> "OrionGames/Epic"
            game.store == Store.GOG -> "OrionGames/GOG"
            game.store == Store.ITCH -> "OrionGames/itch.io"
            else -> "OrionGames"
        }
        for (vol in StorageVolumes.storeVolumes(app)) {
            val volBase = vol.storeBase ?: continue
            val destBase = File(volBase, storeSub)
            val volCanon = canonical(vol.root).path
            if (currentFolder != null && currentVolRoot == volCanon && under(canonical(currentFolder), canonical(destBase))) continue
            if (!seen.add(canonical(destBase).path)) continue
            val title = if (vol.kind == VolumeKind.PHONE) "Phone storage" else vol.label
            val freeSpace = generateSequence(volBase) { it.parentFile }.firstOrNull { it.isDirectory }?.usableSpace ?: 0L
            val descNote = vol.description?.takeIf { !it.equals(title, ignoreCase = true) }?.let { "$it · " } ?: ""
            val appNote = if (vol.appDir != null && canonical(volBase) == canonical(vol.appDir)) "Orion folder · " else ""
            out += MoveOption(
                label = title,
                detail = "$descNote$appNote${SteamDownloads.size(freeSpace)} free",
                base = destBase,
                back = false,
            )
        }
        return out
    }

    private fun currentFolder(game: Game): File? {
        game.steamApp?.let { appId ->
            val rec = steam.record(appId) ?: return null
            return steam.elsewhere(rec.installDir) ?: steam.folder(rec.installDir)
        }
        val program = game.program ?: return null
        return FolderCopy.wholeFolder(program)
    }

    /** What moving this game would do: onto drive C, to [destinationBase], or back where it came from. */
    fun plan(game: Game, destinationBase: File? = null, back: Boolean = false, targetLabel: String? = null): MovePlan {
        val currentPlace = place(game)
        if (currentPlace == GamePlace.UNKNOWN) return MovePlan.Refused("Orion cannot find the game's program.")
        if (back && library.store.read(game.id).cameFrom == null) {
            return MovePlan.Refused("Orion does not know where this game came from.")
        }
        if (destinationBase == null && !back && currentPlace != GamePlace.OUTSIDE) {
            return MovePlan.Refused("The game is on drive C already.")
        }
        val appId = game.steamApp
        return if (appId != null) {
            steamPlan(game, appId, destinationBase, back, targetLabel)
        } else {
            ownPlan(game, destinationBase, back, targetLabel)
        }
    }

    private fun ready(game: Game, from: File, to: File, back: Boolean, toDriveC: Boolean, targetLabel: String?): MovePlan {
        val (files, bytes) = GameFiles.measure(from)
        val room = generateSequence(to.absoluteFile) { it.parentFile }.firstOrNull { it.isDirectory }?.usableSpace ?: 0L
        return MovePlan.Ready(game.id, game.name, from, to, files, bytes, room, back, game.steamApp, toDriveC, targetLabel)
    }

    private fun others(game: Game) = library.games().filter { it.id != game.id }.mapNotNull { it.program?.absoluteFile }

    private fun ownPlan(game: Game, destinationBase: File?, back: Boolean, targetLabel: String?): MovePlan {
        val program = game.program!!.absoluteFile
        val folder = FolderCopy.wholeFolder(program) ?: return MovePlan.Refused("The program has no folder of its own.")
        if (SafeFiles.isLink(folder)) return MovePlan.Refused("The game's folder is a link.")
        val drives = ContainerManager(app).containers.flatMap { DosPaths.parse(it.drives) }
            .map { it.target }.filter { it.isNotEmpty() }.map(::File)
        GameFiles.refusal(folder, library.storageRoots(), drives, others(game))?.let {
            return MovePlan.Refused("$it Give the game a folder of its own first.")
        }
        if (!library.canRetarget(game)) return MovePlan.Refused("Orion cannot rewrite this game's shortcut.")

        val toDriveC = destinationBase == null && !back
        val to = when {
            back -> File(library.store.read(game.id).cameFrom!!)
            destinationBase != null -> File(destinationBase, DosPaths.unusedName(folder.name) { File(destinationBase, it).exists() })
            else -> {
                val games = File(driveOf(game.containerId)!!, GAMES)
                File(games, DosPaths.unusedName(folder.name) { File(games, it).exists() })
            }
        }
        val fromCanon = canonical(folder)
        val toCanon = canonical(to)
        if (fromCanon == toCanon || under(toCanon, fromCanon) || under(fromCanon, toCanon)) {
            return MovePlan.Refused("The game is already there.")
        }
        if (back && taken(to)) return MovePlan.Refused("There is already something at ${to.path}.")
        val label = targetLabel ?: if (toDriveC) "Drive C" else StorageVolumes.matchVolume(app, to)?.label
        return ready(game, folder, to, back, toDriveC, label)
    }

    private fun busy(appId: Int) =
        if (SteamDownloads.state.value[appId]?.unfinished == true) MovePlan.Refused("Let its download finish, or cancel it, first.") else null

    private fun steamPlan(game: Game, appId: Int, destinationBase: File?, back: Boolean, targetLabel: String?): MovePlan {
        val record = steam.record(appId)?.takeIf { it.finished } ?: return MovePlan.Refused("Finish installing the game first.")
        busy(appId)?.let { return it }
        val at = steam.folder(record.installDir)
        val real = steam.elsewhere(record.installDir) ?: at.takeIf { it.isDirectory }
            ?: return MovePlan.Refused("The storage that holds this game is not there.")
        if (!real.isDirectory) return MovePlan.Refused("The storage that holds this game is not there.")
        if (!real.name.equals(record.installDir, true)) return MovePlan.Refused("The game's folder does not carry its name.")
        if (others(game).any { under(it, real) }) return MovePlan.Refused("Another game in your library starts from this folder.")

        val toDriveC = destinationBase == null && !back
        val to = when {
            back -> File(library.store.read(game.id).cameFrom!!)
            destinationBase != null -> File(destinationBase, record.installDir)
            else -> at
        }
        if (canonical(real) == canonical(to)) return MovePlan.Refused("The game is already there.")
        if (canonical(to) != canonical(at) && taken(to)) return MovePlan.Refused("There is already something at ${to.path}.")
        val label = targetLabel ?: if (canonical(to) == canonical(at)) "Drive C" else StorageVolumes.matchVolume(app, to)?.label
        return ready(game, real, to, back, canonical(to) == canonical(at), label)
    }

    private fun taken(folder: File) = folder.exists() && !(folder.isDirectory && folder.list()?.isEmpty() == true)

    /**
     * Carries a plan out. [switching] is told when the copy is complete and stopping is no longer possible. Returns
     * words about old files that could not be deleted, or null.
     */
    fun carryOut(plan: MovePlan.Ready, copied: (Long) -> Unit, check: () -> Unit, switching: () -> Unit): String? {
        val game = library.games().firstOrNull { it.id == plan.gameId } ?: throw IOException("The game is no longer in the library")
        val targetBase = if (plan.back || plan.toDriveC) null else plan.to.parentFile
        val now = plan(game, targetBase, plan.back, plan.targetLabel)
        if (now !is MovePlan.Ready || canonical(now.from) != canonical(plan.from)) {
            throw IOException((now as? MovePlan.Refused)?.why ?: "The game has changed meanwhile")
        }
        val to = now.to
        if (!now.fits) throw IOException("There is not enough room")
        val parent = to.absoluteFile.parentFile!!
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Orion cannot write to ${parent.path}")
        val staging = File(parent, STAGING + to.name)
        SafeFiles.delete(staging)
        val steamAt = now.steam?.let { appId -> steam.record(appId)?.installDir?.let(steam::folder) }
        write(now, staging, to, steamAt)
        try {
            FolderCopy.copy(now.from, staging, copied, check)
            switching()
            val leftover = if (now.steam != null) switchSteam(now, staging, to, steamAt!!) else switchOwn(game, now, staging, to)
            return try {
                SafeFiles.delete(leftover)
                journal.delete()
                null
            } catch (e: IOException) {
                Log.w(TAG, "Old files stayed at $leftover", e)
                journal.delete()
                "Some old files could not be deleted: ${leftover.path}"
            }
        } catch (e: Throwable) {
            runCatching { SafeFiles.delete(staging) }
            journal.delete()
            throw e
        }
    }

    /** A game of one's own: the folder takes its place and the shortcut is pointed at it. Returns what is now to go. */
    private fun switchOwn(game: Game, plan: MovePlan.Ready, staging: File, to: File): File {
        val relative = game.program!!.absoluteFile.relativeTo(plan.from.absoluteFile).path
        if (to.isDirectory) to.delete()
        if (!staging.renameTo(to)) throw IOException("The copy could not be put in place")
        try {
            val program = FolderCopy.spelt(to, relative)
            if (!program.isFile) throw IOException("The program did not arrive")
            library.retarget(game, program, cameFrom = if (plan.back) null else plan.from.path)
            EpicDownloads.relocateIfAt(app, plan.from, to)
            GogDownloads.relocateIfAt(app, plan.from, to)
            ItchDownloads.relocateIfAt(app, plan.from, to)
        } catch (e: Throwable) {
            runCatching { SafeFiles.delete(to) }
            throw e
        }
        return plan.from
    }

    /** A Steam game keeps its place beside Valve's client: a folder of Orion's own there, or a link to one outside. */
    private fun switchSteam(plan: MovePlan.Ready, staging: File, to: File, at: File): File {
        val movingToAt = canonical(to) == canonical(at)
        val movingFromAt = canonical(plan.from) == canonical(at)
        val aside = File(at.parentFile, ASIDE + at.name)
        SafeFiles.delete(aside)
        if (!movingToAt) {
            if (to.isDirectory) to.delete()
            if (!staging.renameTo(to)) throw IOException("The copy could not be put in place")
        }
        if (!at.renameTo(aside)) throw IOException("The game's old place could not be set aside")
        try {
            if (movingToAt) {
                if (!staging.renameTo(at)) throw IOException("The copy could not be put in place")
            } else {
                Files.createSymbolicLink(at.toPath(), to.toPath())
            }
        } catch (e: Throwable) {
            aside.renameTo(at)
            if (!movingToAt) runCatching { SafeFiles.delete(to) }
            throw e
        }
        library.store.update(plan.gameId) { it.copy(cameFrom = if (plan.back) null else plan.from.path) }
        return if (movingFromAt) {
            aside
        } else {
            SafeFiles.delete(aside) // only the old symlink
            plan.from
        }
    }

    private fun write(plan: MovePlan.Ready, staging: File, to: File, steamAt: File?) {
        val obj = JSONObject().put("game", plan.gameId).put("steam", plan.steam != null).put("back", plan.back)
            .put("from", plan.from.path).put("to", to.path).put("staging", staging.path)
        if (steamAt != null) obj.put("at", steamAt.path)
        journal.writeText(obj.toString())
    }

    /** Finishes or undoes a move the app was stopped in, going by what the files say happened. */
    fun tidy() {
        val j = runCatching { JSONObject(journal.readText()) }.getOrNull() ?: return
        runCatching {
            val from = File(j.getString("from"))
            val to = File(j.getString("to"))
            val staging = File(j.getString("staging"))
            val back = j.getBoolean("back")
            if (j.getBoolean("steam")) {
                val at = j.optString("at").takeIf { it.isNotEmpty() }?.let(::File) ?: if (back) from else to
                tidySteam(j.getString("game"), back, from, to, at)
            } else {
                tidyOwn(j.getString("game"), back, from, to)
            }
            if (staging.name.startsWith(STAGING)) SafeFiles.delete(staging)
        }.onFailure { Log.w(TAG, "A move that was cut off could not be tidied up", it) }
        journal.delete()
    }

    private fun tidySteam(gameId: String, back: Boolean, from: File, to: File, at: File) {
        val movingToAt = canonical(to) == canonical(at)
        val movingFromAt = canonical(from) == canonical(at)
        val aside = File(at.parentFile, ASIDE + at.name)
        val switched = if (movingToAt) {
            !SafeFiles.isLink(at) && at.isDirectory
        } else {
            SafeFiles.isLink(at) && canonical(at) == canonical(to)
        }
        if (switched) {
            library.store.update(gameId) { it.copy(cameFrom = if (back) null else from.path) }
            if (movingFromAt) SafeFiles.delete(aside)
            else {
                SafeFiles.delete(aside)
                SafeFiles.delete(from)
            }
            return
        }
        // stopped between setting the old place aside and filling it again
        if (!SafeFiles.isLink(at) && !at.exists() && (SafeFiles.isLink(aside) || aside.isDirectory)) aside.renameTo(at)
        // the copy outside is given up only while the game's own is plainly where it was
        if (!movingToAt && (SafeFiles.isLink(at) || at.isDirectory) && to.isDirectory) SafeFiles.delete(to)
    }

    private fun tidyOwn(gameId: String, back: Boolean, from: File, to: File) {
        val game = library.games().firstOrNull { it.id == gameId } ?: return
        val program = library.store.read(gameId).program?.let(::File)?.takeIf { it.isFile } ?: return
        when {
            under(program, to.absoluteFile) -> {
                library.retarget(game, program, cameFrom = if (back) null else from.path)
                EpicDownloads.relocateIfAt(app, from, to)
                GogDownloads.relocateIfAt(app, from, to)
                ItchDownloads.relocateIfAt(app, from, to)
                SafeFiles.delete(from)
            }
            under(program, from.absoluteFile) -> {
                library.retarget(game, program, cameFrom = if (back) to.path else null)
                SafeFiles.delete(to)
            }
        }
    }

    private companion object {
        const val TAG = "DriveC"
        const val GAMES = "Games"
        const val STAGING = ".orion-moving-"
        const val ASIDE = ".orion-aside-"
    }
}
