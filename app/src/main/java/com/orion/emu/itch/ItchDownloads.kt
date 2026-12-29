package com.orion.emu.itch

import android.content.Context
import android.os.StatFs
import com.orion.emu.library.ContainerChoice
import com.orion.emu.library.GameLibrary
import com.orion.emu.library.PeHeader
import com.orion.emu.library.Store
import com.orion.emu.library.StoreQueue
import com.orion.emu.steam.SafeFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** An itch.io game installed on the phone. */
data class ItchInstall(
    val key: String,
    val gameId: String,
    val title: String,
    val path: String,
    val uploadId: String,
    val program: String?,
    val finished: Boolean,
)

/** Current status of one itch.io download. */
data class ItchDownload(
    val key: String,
    val gameId: String,
    val name: String,
    val step: Step,
    val done: Long = 0,
    val total: Long = 0,
    val speed: Long = 0,
    val message: String? = null,
    val secondsLeft: Long = 0,
    val resumed: Boolean = false,
) {
    enum class Step { WAITING, PLANNING, DOWNLOADING, EXTRACTING, FINISHING, OFFLINE, DONE, FAILED, PAUSED }

    val running: Boolean
        get() = step == Step.WAITING || step == Step.PLANNING || step == Step.DOWNLOADING ||
            step == Step.EXTRACTING || step == Step.FINISHING || step == Step.OFFLINE

    val progress: Float?
        get() = if ((step == Step.DOWNLOADING || step == Step.EXTRACTING || step == Step.PAUSED || step == Step.OFFLINE) && total > 0) {
            (done.toDouble() / total).toFloat().coerceIn(0f, 1f)
        } else null
}

/**
 * Manages itch.io downloads, archive extraction, and installation into Orion's library.
 */
object ItchDownloads {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val flags = ConcurrentHashMap<String, AtomicBoolean>()
    private val running = MutableStateFlow<Map<String, ItchDownload>>(emptyMap())
    private val recorded = MutableStateFlow<Map<String, ItchInstall>?>(null)

    val state: StateFlow<Map<String, ItchDownload>> get() = running

    fun installs(context: Context): StateFlow<Map<String, ItchInstall>> {
        if (recorded.value == null) recorded.value = read(context)
        @Suppress("UNCHECKED_CAST")
        return recorded as StateFlow<Map<String, ItchInstall>>
    }

    private fun file(context: Context) = File(context.applicationContext.filesDir, "itch/installs.json")

    private fun read(context: Context): Map<String, ItchInstall> = runCatching {
        val array = JSONObject(file(context).readText()).getJSONArray("installs")
        (0 until array.length()).map { array.getJSONObject(it) }.associate { o ->
            o.getString("key") to ItchInstall(
                key = o.getString("key"),
                gameId = o.getString("gameId"),
                title = o.getString("title"),
                path = o.getString("path"),
                uploadId = o.optString("uploadId"),
                program = o.optString("program").ifEmpty { null },
                finished = o.optBoolean("finished", true),
            )
        }
    }.getOrDefault(emptyMap())

    @Synchronized
    private fun keep(context: Context, install: ItchInstall?, key: String) {
        val next = (recorded.value ?: read(context)).toMutableMap()
        if (install == null) next.remove(key) else next[key] = install
        recorded.value = next
        val array = JSONArray()
        next.values.forEach {
            array.put(
                JSONObject()
                    .put("key", it.key)
                    .put("gameId", it.gameId)
                    .put("title", it.title)
                    .put("path", it.path)
                    .put("uploadId", it.uploadId)
                    .put("program", it.program ?: "")
                    .put("finished", it.finished),
            )
        }
        val f = file(context)
        f.parentFile?.mkdirs()
        val part = File(f.path + ".part")
        part.writeText(JSONObject().put("version", 1).put("installs", array).toString())
        f.delete()
        part.renameTo(f)
    }

    /** What is recorded now, to hold on to while a backup is laid over it. */
    fun recordedInstalls(context: Context): Map<String, ItchInstall> = read(context)

    /** After a restore: the backup's records plus this phone's [earlier] ones, keeping only games whose folder is here. */
    @Synchronized
    fun adoptInstalls(context: Context, earlier: Map<String, ItchInstall>) {
        recorded.value = (read(context) + earlier).filterValues { File(it.path).exists() }
        keep(context, null, "")
    }

    fun base(context: Context): String? =
        context.applicationContext.getSharedPreferences("itch", Context.MODE_PRIVATE).getString("base", null)

    fun setBase(context: Context, path: String?) =
        context.applicationContext.getSharedPreferences("itch", Context.MODE_PRIVATE).edit().putString("base", path).apply()

    private fun root(context: Context): File {
        val chosen = base(context)
        return if (chosen != null) File(chosen) else File(context.applicationContext.filesDir, "itch/games")
    }

    private fun partialDir(context: Context, key: String): File =
        File(context.applicationContext.cacheDir, "itch-partial/$key")

    private fun put(download: ItchDownload) {
        running.value = running.value + (download.key to download)
    }

    private fun update(key: String, change: (ItchDownload) -> ItchDownload) {
        running.value = running.value.toMutableMap().also { map -> map[key]?.let { map[key] = change(it) } }
    }

    fun start(
        context: Context,
        game: ItchGame,
        uploadId: String? = null,
        resumed: Boolean = false,
    ) {
        val app = context.applicationContext
        val key = game.key
        if (jobs[key]?.isActive == true) return
        val flag = AtomicBoolean(false)
        flags[key] = flag
        put(ItchDownload(key, game.id, game.title, ItchDownload.Step.WAITING, resumed = resumed))
        remember(app, Queued(game, uploadId, paused = false))
        ItchDownloadService.start(app)
        jobs[key] = scope.launch {
            try {
                StoreQueue.gate.withLock {
                    if (flag.get()) throw ItchCancelled()
                    StoreQueue.retrying(
                        verify = false,
                        done = { running.value[key]?.done ?: 0L },
                        stopped = { flag.get() },
                        stop = { ItchCancelled() },
                        hopeless = { e ->
                            e is ItchCancelled || e is ItchSignedOut ||
                                (e is ItchHttpException && !retryable(e.status))
                        },
                        offline = { e ->
                            val before = running.value[key]
                            put(
                                ItchDownload(
                                    key, game.id, game.title, ItchDownload.Step.OFFLINE,
                                    before?.done ?: 0L, before?.total ?: 0L, message = e.message,
                                ),
                            )
                        },
                        network = { StoreQueue.waitForNetwork(app) { flag.get() } },
                        online = { StoreQueue.online(app) },
                    ) { _, began -> attempt(app, game, uploadId, flag, began) }
                }
            } catch (_: ItchCancelled) {
                paused(key, game)
                remember(app, Queued(game, uploadId, paused = true))
            } catch (e: kotlinx.coroutines.CancellationException) {
                paused(key, game)
                remember(app, Queued(game, uploadId, paused = true))
                throw e
            } catch (e: Exception) {
                val why = if (e is ItchSignedOut) "Sign in to itch.io again on the itch.io page." else e.message ?: "The download failed"
                put(ItchDownload(key, game.id, game.title, ItchDownload.Step.FAILED, message = why))
                forget(app, key)
                ItchDownloadService.tell(app, key, game.title, why)
            }
        }
    }

    private fun paused(key: String, game: ItchGame) {
        val was = running.value[key]
        put(
            was?.copy(step = ItchDownload.Step.PAUSED, speed = 0, secondsLeft = 0, message = null, resumed = false)
                ?: ItchDownload(key, game.id, game.title, ItchDownload.Step.PAUSED),
        )
    }

    private fun retryable(status: Int) = status == 408 || status == 425 || status == 429 || status >= 500

    private fun folderName(title: String, key: String): String {
        val clean = title.replace(Regex("[\\\\/:*?\"<>|]"), " ").replace(Regex("\\s+"), " ").trim().take(48)
        return if (clean.isNotBlank()) "$clean ($key)" else "itch-$key"
    }

    private suspend fun attempt(
        app: Context,
        game: ItchGame,
        requestedUploadId: String?,
        flag: AtomicBoolean,
        began: () -> Unit,
    ) {
        val key = game.key
        update(key) { it.copy(step = ItchDownload.Step.PLANNING, message = null, speed = 0, secondsLeft = 0) }
        val session = ItchSession(ItchAccount(app))
        val resolved = ItchApi.resolve(session, game)
        val uploads = ItchApi.uploads(session, resolved, all = true)
        // An upload asked for by id may be any file (Force download); a resume keeps the one it began with.
        val wanted = requestedUploadId ?: (recorded.value ?: read(app))[key]?.takeIf { !it.finished }?.uploadId
        val upload = uploads.firstOrNull { it.id == wanted }
            ?: uploads.firstOrNull { it.supported }
            ?: throw StoreQueue.Hopeless("itch.io has no supported Windows download for this game.")
        val downloadUrl = ItchApi.downloadUrl(resolved, upload)

        val folder = folderName(resolved.title, key)
        val target = File(root(app), folder)
        val staging = File(target.parentFile, ".staging-$key")
        val partial = partialDir(app, key)
        val archive = File(partial, upload.name.replace(Regex("[^A-Za-z0-9._-]"), "_"))

        partial.mkdirs()
        target.parentFile?.mkdirs()
        val room = StatFs(target.parentFile!!.path).availableBytes
        // An archive already kept on the same storage does not need its room a second time.
        val held = if (base(app) == null && archive.isFile) archive.length() else 0L
        val needed = if (upload.size > 0) (upload.size * 2 - held).coerceAtLeast(0) + (128L shl 20) else (256L shl 20)
        if (room < needed) {
            throw StoreQueue.Hopeless("Not enough space: needs about ${size(needed)} and ${size(room)} is free.")
        }

        keep(app, ItchInstall(key, resolved.id, resolved.title, target.path, upload.id, null, false), key)
        val pace = StoreQueue.Pace()
        put(ItchDownload(key, resolved.id, resolved.title, ItchDownload.Step.DOWNLOADING, 0L, upload.size))
        began()

        // A fetch that is already whole (it failed while unpacking) is unpacked again, not fetched again.
        // The marker covers files whose size itch.io does not list, or lists wrongly, and ties a kept archive to this upload.
        val whole = File(partial, ".whole")
        val marker = if (whole.isFile) whole.readText() else null
        val kept = archive.isFile && (marker == "${upload.id}:${archive.length()}" ||
            (marker == null && upload.size > 0 && archive.length() == upload.size))
        val bytes = if (kept) archive.length() else ItchInstaller.download(
            session = session,
            url = downloadUrl,
            destination = archive,
            expectedSize = upload.size,
            cancelled = { flag.get() },
            onLength = { total, offset ->
                pace.reset()
                update(key) { it.copy(step = ItchDownload.Step.DOWNLOADING, done = offset, total = total.takeIf { t -> t > 0 } ?: upload.size, speed = 0, secondsLeft = 0) }
            },
            onProgress = { done ->
                val currentTotal = running.value[key]?.total ?: upload.size
                pace.feed(done, currentTotal, System.nanoTime())
                update(key) { it.copy(step = ItchDownload.Step.DOWNLOADING, done = done, total = currentTotal, speed = pace.speed, secondsLeft = pace.left) }
            },
        )

        whole.writeText("${upload.id}:${archive.length()}")

        if (flag.get()) throw ItchCancelled()
        update(key) { it.copy(step = ItchDownload.Step.EXTRACTING, done = 0, total = 0, speed = 0, secondsLeft = 0) }
        SafeFiles.delete(staging)
        var shown = -1L
        ItchInstaller.extract(archive, staging, { flag.get() }) { done, total ->
            val percent = if (total > 0) done * 100 / total else -1L
            if (percent != shown) {
                shown = percent
                update(key) { it.copy(done = done, total = total) }
            }
        }
        if (ItchInstaller.findExecutables(staging).isEmpty()) {
            update(key) { it.copy(done = 0, total = 0) }
            ItchInstaller.unpackNested(staging) { flag.get() }
        }

        if (flag.get()) throw ItchCancelled()
        update(key) { it.copy(step = ItchDownload.Step.FINISHING, speed = 0, secondsLeft = 0) }
        if (ItchInstaller.findExecutables(staging).isEmpty()) {
            throw StoreQueue.Hopeless("No .exe in ${upload.name}. Open the game and tap Choose another file.")
        }

        SafeFiles.delete(target)
        if (!staging.renameTo(target)) throw IOException("Could not finalize the game directory")

        // No program yet: the person picks it, and choose() adds the game to the library.
        keep(app, ItchInstall(key, resolved.id, resolved.title, target.path, upload.id, null, true), key)
        SafeFiles.delete(partial)
        put(ItchDownload(key, resolved.id, resolved.title, ItchDownload.Step.DONE, bytes, bytes))
        forget(app, key)
        ItchDownloadService.tell(app, key, resolved.title, "Downloaded. Choose the game exe.")
    }

    /** Every `.exe` of an install, as paths inside its folder, the likeliest game first. */
    fun executables(install: ItchInstall): List<String> {
        val root = File(install.path)
        val exes = ItchInstaller.findExecutables(root)
        val likely = ItchInstaller.pickDefaultExecutable(root, exes, install.title)
        return exes.sortedWith(compareBy<File>({ it != likely }, { it.path.lowercase() }))
            .map { it.relativeTo(root).invariantSeparatorsPath }
    }

    /** Makes [relative] the game's program and gives the game its library card. */
    fun choose(context: Context, key: String, relative: String, done: () -> Unit = {}) {
        val app = context.applicationContext
        scope.launch {
            val install = (recorded.value ?: read(app))[key] ?: return@launch
            val program = File(install.path, relative)
            if (!program.isFile) return@launch
            val games = GameLibrary(app)
            if (games.games().none { it.program?.canonicalPath == program.canonicalPath }) {
                games.add(program, install.title, PeHeader.read(program), ContainerChoice.Automatic, "", Store.ITCH, Store.pendingId(Store.ITCH, install.gameId))
            }
            keep(app, install.copy(program = relative), key)
            android.os.Handler(android.os.Looper.getMainLooper()).post(done)
        }
    }

    fun pause(key: String) {
        flags[key]?.set(true)
        if (running.value[key]?.step.let { it == ItchDownload.Step.WAITING || it == ItchDownload.Step.OFFLINE }) {
            jobs[key]?.cancel()
        }
    }

    fun relocateIfAt(context: Context, from: File, to: File) {
        val fromPath = runCatching { from.canonicalPath }.getOrDefault(from.absolutePath)
        val current = (recorded.value ?: read(context)).values.filter {
            runCatching { File(it.path).canonicalPath }.getOrDefault(File(it.path).absolutePath) == fromPath
        }
        current.forEach { keep(context, it.copy(path = to.absolutePath), it.key) }
    }

    fun uninstall(context: Context, key: String, done: () -> Unit = {}) {
        val app = context.applicationContext
        pause(key)
        val install = (recorded.value ?: read(app))[key]
        scope.launch {
            jobs[key]?.join()
            if (install != null) {
                val games = GameLibrary(app)
                val folder = File(install.path).canonicalPath + File.separator
                games.games().filter { it.program?.canonicalPath?.startsWith(folder) == true }.forEach(games::remove)
                SafeFiles.delete(File(install.path))
            }
            SafeFiles.delete(partialDir(app, key))
            forget(app, key)
            keep(app, null, key)
            running.value = running.value - key
            android.os.Handler(android.os.Looper.getMainLooper()).post(done)
        }
    }

    fun clear(key: String) {
        running.value = running.value - key
    }

    fun size(bytes: Long): String = com.orion.emu.steam.SteamDownloads.size(bytes)

    fun speed(bytesPerSecond: Long): String = com.orion.emu.steam.SteamDownloads.speed(bytesPerSecond)

    // ---- Queue persistence ----

    private class Queued(val game: ItchGame, val uploadId: String?, val paused: Boolean)

    private fun queueFile(context: Context) = File(context.applicationContext.filesDir, "itch/queue.json")

    private fun readQueue(context: Context): List<Queued> = runCatching {
        val array = JSONArray(queueFile(context).readText())
        (0 until array.length()).mapNotNull { i ->
            val o = array.getJSONObject(i)
            val game = ItchGame.fromJson(o.getJSONObject("game")) ?: return@mapNotNull null
            Queued(game, o.optString("uploadId").ifEmpty { null }, o.optBoolean("paused"))
        }
    }.getOrDefault(emptyList())

    @Synchronized
    private fun writeQueue(context: Context, list: List<Queued>) {
        val f = queueFile(context)
        if (list.isEmpty()) {
            f.delete()
            return
        }
        f.parentFile?.mkdirs()
        val array = JSONArray()
        list.forEach { q ->
            array.put(
                JSONObject()
                    .put("game", q.game.toJson())
                    .put("uploadId", q.uploadId ?: "")
                    .put("paused", q.paused),
            )
        }
        val part = File(f.path + ".part")
        part.writeText(array.toString())
        f.delete()
        part.renameTo(f)
    }

    private fun remember(context: Context, q: Queued) =
        writeQueue(context, readQueue(context).filter { it.game.key != q.game.key } + q)

    private fun forget(context: Context, key: String) =
        writeQueue(context, readQueue(context).filter { it.game.key != key })

    private var restored = false

    @Synchronized
    fun restore(context: Context) {
        if (restored) return
        restored = true
        val app = context.applicationContext
        for (q in readQueue(app)) {
            if (q.paused) {
                put(ItchDownload(q.game.key, q.game.id, q.game.title, ItchDownload.Step.PAUSED))
            } else {
                start(app, q.game, q.uploadId, resumed = true)
            }
        }
    }
}
