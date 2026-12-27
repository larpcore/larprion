package com.orion.emu.itch

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.orion.emu.R
import com.orion.emu.services.NotificationService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keeps the phone and the app awake while [ItchDownloads] works, and shows progress in the notification shade. */
class ItchDownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        NotificationService.createChannel(this)
        if (intent?.action == ACTION_PAUSE) ItchDownloads.pause(intent.getStringExtra(EXTRA_KEY).orEmpty())
        startForeground(
            ID,
            notification(
                ItchDownloads.state.value.values.let { all ->
                    all.firstOrNull { it.running && it.step != ItchDownload.Step.WAITING } ?: all.firstOrNull { it.running }
                },
            ),
        )
        if (intent == null) ItchDownloads.restore(this)
        if (wake == null) {
            wake = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "orion:itch-download")
                .apply { acquire(LIMIT_MS) }
            wifi = applicationContext.getSystemService(WifiManager::class.java)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "orion:itch-download")
                .apply { acquire() }
        }
        if (watcher?.isActive != true) {
            watcher = scope.launch {
                while (true) {
                    delay(1000)
                    val current = ItchDownloads.state.value.values.let { all ->
                        all.firstOrNull { it.running && it.step != ItchDownload.Step.WAITING } ?: all.firstOrNull { it.running }
                    } ?: break
                    runCatching { NotificationManagerCompat.from(this@ItchDownloadService).notify(ID, notification(current)) }
                }
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { wake?.release() }
        runCatching { wifi?.release() }
        super.onDestroy()
    }

    private fun notification(download: ItchDownload?): Notification {
        val open = PendingIntent.getActivity(this, 0, packageManager.getLaunchIntentForPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
        val percent = download?.progress?.let { (it * 100).toInt() }
        val builder = NotificationCompat.Builder(this, NotificationService.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(download?.name ?: "Orion Emu")
            .setContentText(
                com.orion.emu.i18n.Tr.t(
                    when (download?.step) {
                        ItchDownload.Step.DOWNLOADING -> "Downloading from itch.io" +
                            (percent?.let { " · $it%" } ?: "") +
                            if (download.speed > 0) {
                                " · ${ItchDownloads.speed(download.speed)}" +
                                    if (download.secondsLeft > 0) " · ${com.orion.emu.steam.SteamDownloads.timeLeft(download.secondsLeft)}" else ""
                            } else ""
                        ItchDownload.Step.OFFLINE -> "Waiting for the network"
                        ItchDownload.Step.EXTRACTING -> "Extracting files"
                        ItchDownload.Step.WAITING -> "Waiting its turn"
                        ItchDownload.Step.FINISHING -> "Finishing"
                        else -> "Asking itch.io"
                    },
                ),
            )
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
        if (download != null) {
            builder.setProgress(100, percent ?: 0, percent == null)
            val pause = Intent(this, ItchDownloadService::class.java).setAction(ACTION_PAUSE).putExtra(EXTRA_KEY, download.key)
            builder.addAction(
                0,
                "Pause",
                PendingIntent.getService(this, download.key.hashCode(), pause, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
        }
        return builder.build()
    }

    companion object {
        private const val ID = 104
        private const val ENDED = 40_000_000
        private const val ACTION_PAUSE = "com.orion.emu.itch.PAUSE"
        private const val EXTRA_KEY = "key"
        private const val LIMIT_MS = 12L * 60 * 60 * 1000

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, ItchDownloadService::class.java))
        }

        fun tell(context: Context, key: String, name: String, what: String) {
            val app = context.applicationContext
            runCatching {
                NotificationService.createChannel(app)
                val open = PendingIntent.getActivity(app, 0, app.packageManager.getLaunchIntentForPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE)
                val notice = NotificationCompat.Builder(app, NotificationService.CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_download)
                    .setContentTitle(name)
                    .setContentText(com.orion.emu.i18n.Tr.t(what))
                    .setStyle(NotificationCompat.BigTextStyle().bigText(com.orion.emu.i18n.Tr.t(what)))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build()
                NotificationManagerCompat.from(app).notify(ENDED + (key.hashCode() and 0xFFFFF), notice)
            }
        }
    }
}
