package com.orion.emu.ui

import android.app.NotificationManager
import com.orion.emu.services.NotificationService
import android.content.res.Configuration
import android.content.pm.ActivityInfo
import com.orion.emu.BuildConfig
import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.toArgb
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceManager

/** What the screens need from the activity. */
interface Host {
    val activity: ComponentActivity
    fun requestFileAccess()
    fun requestNotifications()
    /** Asks for the microphone, and says whether Orion may use it. */
    fun requestMicrophone(onAnswer: (Boolean) -> Unit)
    fun pickPicture(onPicked: (Uri) -> Unit)
    /** A video file; the address handed on stays readable after a restart. */
    fun pickVideo(onPicked: (Uri) -> Unit)
    fun pickFile(onPicked: (Uri) -> Unit)
    /** A new file, named [name], that the player puts where they like. */
    fun createFile(name: String, onPicked: (Uri) -> Unit)
    /** A folder Orion may write into, also after a restart. */
    fun pickFolder(onPicked: (Uri) -> Unit)
}

class LibraryActivity : ComponentActivity(), Host {

    private val model: LibraryViewModel by viewModels()
    private val storageHandler = Handler(Looper.getMainLooper())
    private val refreshStorageRunnable = Runnable { model.storageChanged() }
    private val storageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            storageHandler.removeCallbacks(refreshStorageRunnable)
            val delay = if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) 350L else 0L
            storageHandler.postDelayed(refreshStorageRunnable, delay)
        }
    }
    private var storageReceiverActive = false
    private var whenPicked: ((Uri) -> Unit)? = null

    private val picture = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            // keep the grant across the coroutine that copies the picture, and across activity pauses
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            whenPicked?.invoke(uri)
        }
        whenPicked = null
    }

    private val document = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            whenPicked?.invoke(uri)
        }
        whenPicked = null
    }

    private var whenMicrophone: ((Boolean) -> Unit)? = null

    private val microphone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        whenMicrophone?.invoke(granted)
        whenMicrophone = null
    }

    override fun requestMicrophone(onAnswer: (Boolean) -> Unit) {
        whenMicrophone = onAnswer
        microphone.launch(Manifest.permission.RECORD_AUDIO)
    }

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        model.fileAccess = hasFileAccess()
    }

    private fun lookAtPermissions() {
        model.fileAccess = hasFileAccess()
        model.notificationsAllowed = getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    }

    override val activity: ComponentActivity get() = this

    override fun onCreate(savedInstanceState: Bundle?) {
        val clear = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(SystemBarStyle.dark(clear), SystemBarStyle.dark(clear))
        // Orion is dark; the dialogs it has not rebuilt yet follow this
        PreferenceManager.getDefaultSharedPreferences(this).let { if (!it.getBoolean("dark_mode", false)) it.edit().putBoolean("dark_mode", true).apply() }
        super.onCreate(savedInstanceState)
        useWholeScreen()
        SystemBars.follow(window, resources.configuration.orientation)
        // makes Android/data/<package>/files (the system creates it for the app): a game folder there is served by
        // the kernel (FUSE-BPF), not the storage daemon
        runCatching { getExternalFilesDir(null) }
        // opened by a game's shortcut on the home screen
        if (savedInstanceState == null) model.pendingPlay = intent.getStringExtra(EXTRA_PLAY)

        // test builds can show another device's window ("673x841", in dp) and a library padded to many games
        val window = if (BuildConfig.BUILD_TYPE != "release") intent.getStringExtra("orionWindow")?.split('x')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 } else null
        if (window != null) requestedOrientation = if (window[0] > window[1]) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        if (BuildConfig.BUILD_TYPE != "release") model.padTo = intent.getIntExtra("orionManyGames", 0)

        ThemeStore.init(this)
        this.window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(ThemeStore.active.backgroundColor.toArgb()))
        setContent {
            OrionTheme {
                if (window == null) OrionApp(model, this) else WindowOfSize(window[0], window[1]) { OrionApp(model, this) }
                BatteryPrompt()
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        SystemBars.follow(window, newConfig.orientation)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            SystemBars.follow(window, resources.configuration.orientation)
            lookAtPermissions()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_PLAY)?.let { model.pendingPlay = it }
    }

    override fun onStart() {
        super.onStart()
        if (!storageReceiverActive) {
            val mediaFilter = IntentFilter().apply {
                addAction(Intent.ACTION_MEDIA_MOUNTED)
                addAction(Intent.ACTION_MEDIA_UNMOUNTED)
                addAction(Intent.ACTION_MEDIA_EJECT)
                addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
                addAction(Intent.ACTION_MEDIA_REMOVED)
                addDataScheme("file")
            }
            val usbFilter = IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            }
            ContextCompat.registerReceiver(this, storageReceiver, mediaFilter, ContextCompat.RECEIVER_EXPORTED)
            ContextCompat.registerReceiver(this, storageReceiver, usbFilter, ContextCompat.RECEIVER_EXPORTED)
            storageReceiverActive = true
        }
    }

    override fun onStop() {
        if (storageReceiverActive) {
            runCatching { unregisterReceiver(storageReceiver) }
            storageReceiverActive = false
        }
        storageHandler.removeCallbacks(refreshStorageRunnable)
        // make sure a freshly picked background picture / theme change is on disk before the app can be killed
        ThemeStore.flush(this)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        lookAtPermissions()
        // the system files are unpacked the first time, and again when an update of Orion brings new ones
        model.ensureSystem()
        model.storageChanged()
        model.refreshStores()
        model.resumeDownloads()
        model.lookForUpdates()
        model.lookAtReports()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // while a controller's buttons are being bound, every one of them belongs to that
        model.padListener?.let { return it(event) || super.dispatchKeyEvent(event) }
        return Pad.key(event, model, onBackPressedDispatcher.hasEnabledCallbacks()) || super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            Pad.active = false
            Pad.resetStick()
        }
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (model.padListener?.invoke(event) == true) return true
        // the stick moves the focus like the cross does
        if (Pad.stick(event, { hasWindowFocus() }) { dispatchKeyEvent(it) }) return true
        return super.dispatchGenericMotionEvent(event)
    }

    private fun useWholeScreen() {
        val attributes = window.attributes
        if (Build.VERSION.SDK_INT >= 28) attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        // ask for the panel's fastest rate: scrolling and transitions should run at it
        @Suppress("DEPRECATION")
        val screen = windowManager.defaultDisplay
        val current = screen.mode
        screen.supportedModes.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
            .maxByOrNull { it.refreshRate }?.let { attributes.preferredDisplayModeId = it.modeId }
        window.attributes = attributes
    }

    private fun hasFileAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    override fun requestFileAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        } else {
            // refused once with "don't ask again", only the app's own settings page can still grant it
            val preferences = PreferenceManager.getDefaultSharedPreferences(this)
            val asked = preferences.getBoolean(KEY_ASKED, false)
            if (asked && !shouldShowRequestPermissionRationale(Manifest.permission.READ_EXTERNAL_STORAGE)) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            } else {
                preferences.edit().putBoolean(KEY_ASKED, true).apply()
                permissions.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
            }
        }
    }

    override fun requestNotifications() {
        // Orion is made for an older Android: there, making the first notification channel is what asks
        if (getSystemService(NotificationManager::class.java).getNotificationChannel(NotificationService.CHANNEL_ID) == null) {
            NotificationService.createChannel(this)
        } else {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    override fun pickPicture(onPicked: (Uri) -> Unit) {
        whenPicked = onPicked
        picture.launch(arrayOf("image/*"))
    }

    override fun pickVideo(onPicked: (Uri) -> Unit) {
        whenPicked = onPicked
        document.launch(arrayOf("video/*"))
    }

    private val folder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            whenPicked?.invoke(uri)
        }
        whenPicked = null
    }

    override fun pickFolder(onPicked: (Uri) -> Unit) {
        whenPicked = onPicked
        folder.launch(null)
    }

    private val created = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) whenPicked?.invoke(uri)
        whenPicked = null
    }

    // the zip launcher above makes DocumentsUI append .zip to any name not already ending in it,
    // which turned theme exports into .otheme.zip; a wildcard mime has no known extension to append
    private val createdAny = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri != null) whenPicked?.invoke(uri)
        whenPicked = null
    }

    override fun createFile(name: String, onPicked: (Uri) -> Unit) {
        whenPicked = onPicked
        if (name.endsWith(".otheme")) createdAny.launch(name) else created.launch(name)
    }

    override fun pickFile(onPicked: (Uri) -> Unit) {
        whenPicked = onPicked
        document.launch(arrayOf("*/*"))
    }

    companion object {
        const val EXTRA_PLAY = "orion_play"
        private const val KEY_ASKED = "orion_asked_storage"
    }
}
