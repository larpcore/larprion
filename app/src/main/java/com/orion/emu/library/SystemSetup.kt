package com.orion.emu.library

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import android.text.format.Formatter
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.orion.emu.R
import com.orion.emu.contents.AdrenotoolsManager
import com.orion.emu.contents.BundledTurnip
import com.orion.emu.core.Packs
import com.orion.emu.services.NotificationService
import com.orion.emu.xenvironment.ImageFs
import com.orion.emu.xenvironment.ImageFsInstaller
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How far Orion is with getting its system files in place. */
data class SetupState(
    /** True when this is the first time, not a reinstall that the player asked for. */
    val first: Boolean,
    val stage: Stage = Stage.CHECKING,
    /** What is being done, in words. */
    val label: String = "",
    val percent: Int = 0,
    val problem: String? = null,
    /** The phone is on mobile data, which the player is told before agreeing to a big download. */
    val askMobile: Boolean = false,
    val bytes: Long = 0,
    /** True when [ImageFs] was already installed and nothing needed downloading or unpacking. */
    val quiet: Boolean = false,
    /** True when the player explicitly asked for a reinstall. */
    val reinstall: Boolean = false,
) {
    enum class Stage { CHECKING, ASKING, DOWNLOADING, INSTALLING, DONE, FAILED }

    val running get() = stage == Stage.CHECKING || stage == Stage.ASKING || stage == Stage.DOWNLOADING || stage == Stage.INSTALLING
}

/**
 * Gets the system into place: finds out from the signed list what Orion needs, downloads what is not here and
 * checks it, and only then unpacks it. It goes on when the screen is left, and a download that was stopped is taken
 * up again from where it stopped the next time.
 */
object SystemSetup {
    private const val TAG = "SystemSetup"
    private const val RESULT_ID = 106

    /** Below this a download is not worth asking about on mobile data. */
    private const val SMALL = 30L shl 20

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var work: Job? = null
    private val current = MutableStateFlow<SetupState?>(null)
    val state: StateFlow<SetupState?> = current.asStateFlow()

    @Volatile
    private var consent: CompletableDeferred<Unit>? = null

    /** The packs that are only unpacked once, into the system: they are not kept. */
    private fun installOnly(context: Context): Set<String> =
        setOf("imagefs.tzst") + context.resources.getStringArray(R.array.wine_entries).map { "$it.tzst" }

    private fun drivers(context: Context): Set<String> {
        val manager = AdrenotoolsManager(context)
        return BundledTurnip.fitting(context).map { manager.getAssetPath(it) }.toSet()
    }

    private fun folder(context: Context) = Packs.folder(context)

    private fun index(context: Context) = PackIndex(File(folder(context), "index.json"))

    private fun installed(context: Context) = ImageFs.find(context).let { it.isValid && it.version >= ImageFsInstaller.LATEST_VERSION }

    /** Computes `(first, needInstall, quiet)` for a [SystemSetup] run based on whether [ImageFs] is already on disk. */
    internal fun classifyRun(alreadyInstalled: Boolean, again: Boolean, missingCount: Int): Triple<Boolean, Boolean, Boolean> {
        val first = !again && !alreadyInstalled
        val needInstall = again || !alreadyInstalled
        val quiet = !needInstall && missingCount == 0
        return Triple(first, needInstall, quiet)
    }

    /**
     * Whether the system is whole: the Linux files are unpacked and every pack that a game needs is here. A build that
     * has never seen the list of downloads, and carries its own Linux files, only needs those unpacked.
     * Not for the main thread.
     */
    fun ready(context: Context): Boolean {
        if (!installed(context)) return false
        val manifest = ManifestStore.cached(context) ?: return Packs.inApp(context, "imagefs.tzst")
        // a pack that is only older than the list names is an update, not a reason to stop the player
        return missing(context, manifest, installed = true, olderIsFine = true).isEmpty()
    }

    private fun missing(context: Context, manifest: Manifest, installed: Boolean, olderIsFine: Boolean = false): List<Pack> {
        val needed = Base.required(manifest, installed, installOnly(context), drivers(context))
        return Base.missing(needed, index(context), folder(context), olderIsFine) { Packs.inApp(context, it) }
    }

    /** The packs that are here but older than the kept list names: the wrapper, the BCn layer, a driver. */
    fun stale(context: Context, manifest: Manifest? = ManifestStore.cached(context)): List<Pack> {
        if (manifest == null || !installed(context)) return emptyList()
        val needed = Base.required(manifest, installed = true, installOnly(context), drivers(context))
        return Base.stale(needed, index(context), folder(context)) { Packs.inApp(context, it) }
    }

    /** What an update did: the packs it brought up to date, and the bytes it left for Wi-Fi. */
    class Updated(val packs: List<Pack>, val waiting: Long) {
        val ids get() = packs.map { it.id }
    }

    /** A pack on the phone and the newer version the list names. */
    class Pending(val pack: Pack, val have: Int)

    /** What the list names newer than what is on the phone, with the version held. */
    fun pending(context: Context, manifest: Manifest? = ManifestStore.cached(context)): List<Pending> {
        val index = index(context)
        return stale(context, manifest).map { Pending(it, index.version(it.id) ?: 0) }
    }

    /** Whether the player has asked for system files to be brought up to date without asking each time. */
    fun automatic(context: Context): Boolean = context.getSharedPreferences("orion_setup", Context.MODE_PRIVATE).getBoolean("auto_update", false)

    fun automatic(context: Context, on: Boolean) = context.getSharedPreferences("orion_setup", Context.MODE_PRIVATE).edit().putBoolean("auto_update", on).apply()

    @Volatile
    private var updating = false

    /**
     * Brings the packs that are older than the list names up to date without the player's attention: each is
     * downloaded and checked before it replaces the old one, and is then unpacked the next time a game starts. A big
     * update on mobile data is left for Wi-Fi. Not for the main thread, and not while a game runs.
     */
    fun updateQuietly(
        context: Context, manifest: Manifest? = ManifestStore.cached(context), asked: Boolean = false,
        progress: (done: Int, of: Int, pack: Pack) -> Unit = { _, _, _ -> },
    ): Updated {
        val app = context.applicationContext
        if (updating || current.value?.running == true) return Updated(emptyList(), 0)
        val old = stale(app, manifest)
        if (old.isEmpty()) return Updated(emptyList(), 0)
        val total = old.sumOf { it.asset.size }
        // what the player has asked for goes on whatever the network; what Orion does by itself waits for Wi-Fi when it is big
        if (!asked && total > SMALL && metered(app)) return Updated(emptyList(), total)
        updating = true
        val done = ArrayList<Pack>()
        try {
            val index = index(app)
            for (pack in old) {
                progress(done.size, old.size, pack)
                Downloader().fetch(pack.asset.download(Packs.file(app, pack.id)))
                index.put(pack.id, pack.version)
                done.add(pack)
            }
        } catch (e: IOException) {
            Log.w(TAG, "A system update could not be fetched: ${Downloader.explain(e)}")
        } finally {
            updating = false
        }
        return Updated(done, 0)
    }

    @Volatile
    private var silentCancel = false

    /** Starts, or goes on; false while it is already at work. [again] is a reinstall that the player asked for. */
    @Synchronized
    fun start(context: Context, again: Boolean = false): Boolean {
        if (current.value?.running == true) return false
        val app = context.applicationContext
        current.value = SetupState(first = !again, reinstall = again)
        work = scope.launch {
            try {
                run(app, again, coroutineContext[Job])
            } catch (e: CancellationException) {
                if (!silentCancel) fail(app, "Stopped. Open Orion again to go on.")
                throw e
            } catch (e: IOException) {
                Log.e(TAG, "Could not get the system files", e)
                fail(app, Downloader.explain(e))
            } catch (e: Exception) {
                Log.e(TAG, "Could not get the system files", e)
                fail(app, "That did not work")
            }
        }
        return true
    }

    fun cancel() {
        work?.cancel()
    }

    /** Drops a setup that is waiting or running after a backup was restored, and checks from scratch. */
    suspend fun recheck(context: Context) {
        val prev = synchronized(this) {
            silentCancel = true
            // the job first: a cancelled consent must not read as the player's yes
            work?.cancel()
            consent?.cancel()
            consent = null
            work
        }
        runCatching { prev?.join() }
        synchronized(this) {
            silentCancel = false
            current.value = null
        }
        start(context, again = false)
    }

    /** The player agreed to the download. */
    fun accept() {
        consent?.complete(Unit)
    }

    /** The player has seen how it ended. */
    @Synchronized
    fun consume(context: Context) {
        if (current.value?.running == true) return
        current.value = null
        runCatching { NotificationManagerCompat.from(context).cancel(RESULT_ID) }
    }

    private fun run(app: Context, again: Boolean, job: Job?) {
        val (first, needInstall, _) = classifyRun(installed(app), again, missingCount = 1)
        update(SetupState(first, SetupState.Stage.CHECKING, "Checking what Orion needs", reinstall = again))

        // the newest list if it can be had; what was kept if not, which is enough when everything is already here
        var manifest: Manifest? = null
        var offline: IOException? = null
        try {
            // with no network at all there is nothing to wait for: it is said at once, not after the retries
            if (!online(app)) throw java.net.UnknownHostException("no network")
            manifest = ManifestStore.refresh(app)
        } catch (e: IOException) {
            offline = e
            manifest = ManifestStore.cached(app)
        }
        if (manifest == null) throw offline ?: IOException("Orion could not find what it needs to download")
        if (manifest.baseLevel != ImageFsInstaller.LATEST_VERSION.toInt()) {
            throw IOException("The system files that are online are not for this version of Orion. Update Orion, then try again")
        }

        val missing = missing(app, manifest, installed = !needInstall)
        val total = missing.sumOf { it.asset.size }
        val room = missing.sumOf { it.asset.unpacked } + total
        if (room > folder(app).apply { mkdirs() }.usableSpace) {
            throw IOException("Orion needs about ${Formatter.formatShortFileSize(app, room)} free on the phone")
        }
        // the download is the part that is waited for; unpacking is the rest
        val shareOfDownload = if (needInstall) 40 else 100

        // the first time, and any big download on mobile data, waits for the player's word before it starts; once
        // given, it is remembered, so a retry or a reopened app goes straight on instead of asking again
        val prefs = app.getSharedPreferences("orion_setup", Context.MODE_PRIVATE)
        val onMobile = total > SMALL && metered(app)
        val askFirst = first && !again && !prefs.getBoolean("agreed", false)
        val askMobile = onMobile && !prefs.getBoolean("agreed_mobile", false)
        if (missing.isNotEmpty() && (askFirst || askMobile)) {
            val wait = CompletableDeferred<Unit>().also { consent = it }
            update(SetupState(first, SetupState.Stage.ASKING, "", bytes = total, askMobile = metered(app), reinstall = again))
            while (!wait.isCompleted) {
                job?.ensureActive()
                Thread.sleep(200)
            }
            consent = null
            prefs.edit().putBoolean("agreed", true).apply { if (onMobile) putBoolean("agreed_mobile", true) }.apply()
        }
        val quiet = !needInstall && missing.isEmpty()
        if (!quiet) {
            // only now does Orion keep the phone awake and show a notification
            SystemSetupService.start(app)
        }

        if (missing.isNotEmpty()) {
            var before = 0L
            val index = index(app)
            for (pack in missing) {
                var told = 0L
                Downloader().fetch(pack.asset.download(Packs.file(app, pack.id))) { done, _ ->
                    job?.ensureActive()
                    val now = System.currentTimeMillis()
                    if (now - told >= 250) {
                        told = now
                        val so = before + done
                        update(SetupState(first, SetupState.Stage.DOWNLOADING, "Downloading packages", (so * shareOfDownload / total).toInt().coerceAtMost(shareOfDownload), bytes = total, reinstall = again))
                    }
                }
                index.put(pack.id, pack.version)
                before += pack.asset.size
            }
        }

        // whatever is about to be unpacked is checked once more, however it came to be here; a bad file is fetched again
        if (needInstall) {
            update(SetupState(first, SetupState.Stage.DOWNLOADING, "Checking the downloads", shareOfDownload, reinstall = again))
            val index = index(app)
            val unpack = Base.required(manifest, installed = false, installOnly(app), drivers(app)).filter { !Packs.inApp(app, it.id) }
            val bad = unpack.filter { job?.ensureActive(); !Base.intact(Packs.file(app, it.id), it.asset) }
            for (pack in bad) {
                Log.w(TAG, "${pack.id} did not check out, fetching it again")
                Packs.discard(app, pack.id)
                index.remove(pack.id)
                Downloader().fetch(pack.asset.download(Packs.file(app, pack.id))) { _, _ -> job?.ensureActive() }
                index.put(pack.id, pack.version)
            }
            if (bad.any { !Base.intact(Packs.file(app, it.id), it.asset) }) throw IOException("A downloaded file did not check out. Try again")
        }

        if (needInstall) {
            update(SetupState(first, SetupState.Stage.INSTALLING, "Setting up", shareOfDownload, reinstall = again))
            val done = ImageFsInstaller.install(app) { percent ->
                job?.ensureActive()
                update(SetupState(first, SetupState.Stage.INSTALLING, "Setting up", shareOfDownload + percent * (100 - shareOfDownload) / 100, reinstall = again))
            }
            if (!done) throw IOException("The system files could not be unpacked. Check that the phone has a few gigabytes free")
            // the big archives are in the system now; a reinstall fetches them again
            val index = index(app)
            for (id in installOnly(app)) {
                if (!Packs.inApp(app, id)) {
                    Packs.discard(app, id)
                    index.remove(id)
                }
            }
        }
        update(SetupState(first, SetupState.Stage.DONE, "Orion is ready", 100, quiet = quiet, reinstall = again))
        if (!quiet && !RuntimeDownloads.watching) tell(app, "Orion is ready", "Everything is in place. Open Orion to carry on.")
    }

    private fun online(app: Context): Boolean {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        val caps = manager.getNetworkCapabilities(manager.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun metered(app: Context): Boolean =
        app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    private fun update(state: SetupState) {
        current.value = state
    }

    private fun fail(app: Context, why: String) {
        current.update { (it ?: SetupState(true)).copy(stage = SetupState.Stage.FAILED, problem = why, askMobile = false) }
        if (!RuntimeDownloads.watching) tell(app, "Orion could not get ready", why)
    }

    private fun tell(app: Context, title: String, text: String) {
        NotificationService.createChannel(app)
        val open = PendingIntent.getActivity(app, 0, app.packageManager.getLaunchIntentForPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE)
        val notice = NotificationCompat.Builder(app, NotificationService.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(com.orion.emu.i18n.Tr.t(title)).setContentText(com.orion.emu.i18n.Tr.t(text))
            .setContentIntent(open).setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching { NotificationManagerCompat.from(app).notify(RESULT_ID, notice) }
    }
}

/** Keeps the phone and the app awake while [SystemSetup] works, and shows how far it is. */
class SystemSetupService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        NotificationService.createChannel(this)
        startForeground(ID, notification(SystemSetup.state.value))
        if (wake == null) {
            wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "orion:system").apply { acquire(LIMIT_MS) }
            wifi = applicationContext.getSystemService(WifiManager::class.java)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "orion:system").apply { acquire() }
        }
        if (watcher?.isActive != true) watcher = scope.launch {
            while (true) {
                delay(1000)
                val now = SystemSetup.state.value
                if (now?.running != true) break
                runCatching { NotificationManagerCompat.from(this@SystemSetupService).notify(ID, notification(now)) }
            }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { wake?.release() }
        runCatching { wifi?.release() }
        super.onDestroy()
    }

    private fun notification(state: SetupState?): Notification {
        val open = PendingIntent.getActivity(this, 0, packageManager.getLaunchIntentForPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, NotificationService.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(com.orion.emu.i18n.Tr.t("Getting Orion ready"))
            .setContentText(com.orion.emu.i18n.Tr.t(state?.label?.takeIf { it.isNotBlank() } ?: "Preparing"))
            .setProgress(100, state?.percent ?: 0, state == null || state.stage == SetupState.Stage.CHECKING)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        private const val ID = 105
        private const val LIMIT_MS = 3L * 60 * 60 * 1000

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, SystemSetupService::class.java))
        }
    }
}
