package com.orion.emu;

import com.orion.emu.library.GameEngine;
import com.orion.emu.library.DeviceScreen;
import com.orion.emu.ingame.ColorPresets;
import com.orion.emu.ingame.Controls;
import com.orion.emu.ingame.GameLayer;
import com.orion.emu.ingame.GameSession;
import com.orion.emu.ingame.ProcessListener;
import com.orion.emu.winhandler.ProcessInfo;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import com.orion.emu.library.StorageVolumes;
import com.orion.emu.core.DisplayConfig;
import com.orion.emu.core.BCnConfig;
import static com.orion.emu.core.AppUtils.showToast;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import com.orion.emu.steam.SteamLaunchWatch;
import com.orion.emu.steam.SteamPlay;
import com.orion.emu.ui.LibraryActivity;
import com.orion.emu.ui.Pad;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;

import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.HardwareBuffer;

import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.PointerIcon;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;

import com.orion.emu.container.Container;
import com.orion.emu.container.ContainerManager;
import com.orion.emu.container.Shortcut;
import com.orion.emu.contentdialog.ContentDialog;
import com.orion.emu.core.DXMLConfig;
import com.orion.emu.core.DXVKConfig;
import com.orion.emu.ingame.GameLog;
import com.orion.emu.core.GraphicsDriverConfig;
import com.orion.emu.core.WineD3DConfig;
import com.orion.emu.contents.ContentProfile;
import com.orion.emu.contents.ContentsManager;
import com.orion.emu.contents.AdrenotoolsManager;
import com.orion.emu.contents.BundledTurnip;
import com.orion.emu.core.AppUtils;
import com.orion.emu.core.DefaultVersion;
import com.orion.emu.core.DXMLPolicy;
import com.orion.emu.core.EnvVars;
import com.orion.emu.core.FileUtils;
import com.orion.emu.core.GPUInformation;
import com.orion.emu.core.KeyValueSet;
import com.orion.emu.core.OnExtractFileListener;
import com.orion.emu.core.ProcessHelper;
import com.orion.emu.core.StringUtils;
import com.orion.emu.core.TarCompressorUtils;
import com.orion.emu.core.WineInfo;
import com.orion.emu.core.WineRegistryEditor;
import com.orion.emu.core.WineRequestHandler;
import com.orion.emu.core.WineStartMenuCreator;
import com.orion.emu.core.WineThemeManager;
import com.orion.emu.core.WineUtils;
import com.orion.emu.inputcontrols.ControlsProfile;
import com.orion.emu.inputcontrols.ExternalController;
import com.orion.emu.inputcontrols.InputControlsManager;
import com.orion.emu.math.XForm;
import com.orion.emu.midi.MidiHandler;
import com.orion.emu.midi.MidiManager;
import com.orion.emu.services.NotificationService;
import com.orion.emu.ingame.PowerGoal;
import com.orion.emu.widget.ControlsOverlay;
import com.orion.emu.widget.InputControlsView;
import com.orion.emu.widget.TouchpadView;
import com.orion.emu.widget.GameRecorder;
import com.orion.emu.widget.DirectAudioTap;
import com.orion.emu.widget.Screenshot;
import com.orion.emu.widget.RecordingSettings;
import com.orion.emu.ingame.RecordingBadge;
import com.orion.emu.widget.TouchscreenGestures;
import com.orion.emu.widget.XServerView;
import com.orion.emu.winhandler.MouseEventFlags;
import com.orion.emu.winhandler.WinHandler;
import com.orion.emu.xconnector.UnixSocketConfig;
import com.orion.emu.xenvironment.ImageFs;
import com.orion.emu.xenvironment.XEnvironment;
import com.orion.emu.xenvironment.components.ALSAComponent;
import com.orion.emu.xenvironment.components.GuestProgramLauncherComponent;
import com.orion.emu.xenvironment.components.MicrophoneComponent;
import com.orion.emu.xenvironment.components.PulseAudioComponent;
import com.orion.emu.xenvironment.components.RamBoosterComponent;
import com.orion.emu.xenvironment.components.SysVSharedMemoryComponent;
import com.orion.emu.xenvironment.components.XServerComponent;
import com.orion.emu.xserver.Pointer;
import com.orion.emu.xserver.Property;
import com.orion.emu.xserver.ScreenInfo;
import com.orion.emu.xserver.Window;
import com.orion.emu.xserver.Drawable;
import com.orion.emu.xserver.WindowManager;
import com.orion.emu.xserver.XLock;
import com.orion.emu.xserver.XServer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import cn.sherlock.com.sun.media.sound.SF2Soundbank;

public class XServerDisplayActivity extends AppCompatActivity implements GameSession {
    private XServerView xServerView;
    private RecordingBadge recordingBadge;          // the recording clock over the game
    private GameRecorder gameRecorder;                  // in-game video recording, made when first used
    private PulseAudioComponent pulseAudioComponent;    // what the recording takes the game's sound from; null with ALSA/DirectAudio
    private InputControlsView inputControlsView;
    private TouchpadView touchpadView;
    private XEnvironment environment;
    private GameLayer layer;
    private boolean logsEnabled;
    private boolean stretched;
    // Wine's desktop window, and the display mode it was last given by a game
    /** The part of Wine's screen that the game is in (null: all of it), as the windows last said. */
    private volatile GameArea.Rect gameArea;
    private ContainerManager containerManager;
    protected Container container;
    private XServer xServer;
    private InputControlsManager inputControlsManager;
    private ImageFs imageFs;
    private Runnable editInputControlsCallback;
    private Shortcut shortcut;
    /** What a Steam game's own arguments become: they go to Valve's client, not to the program the container runs. */
    private String steamArguments = "";
    private SteamLaunchWatch steamWatch;
    private com.orion.emu.ingame.AchievementWatch achievementWatch;
    private com.orion.emu.steam.DockFriends steamFriends;

    @Override
    public com.orion.emu.steam.DockFriends getFriends() {
        if (steamFriends == null && SteamPlay.appOf(shortcut) != null) steamFriends = SteamPlay.friends(container);
        return steamFriends;
    }
    private String graphicsDriver = Container.DEFAULT_GRAPHICS_DRIVER;
    private HashMap<String, String> graphicsDriverConfig;
    private String audioDriver = Container.DEFAULT_AUDIO_DRIVER;
    private String emulator = Container.DEFAULT_EMULATOR;
    private String dxwrapper = Container.DEFAULT_DXWRAPPER;
    private KeyValueSet dxwrapperConfig;
    private KeyValueSet displayConfig;
    private KeyValueSet bcnConfig;
    private String startupSelection;
    private WineInfo wineInfo;
    private Intent notificationService;
    private final EnvVars envVars = new EnvVars();
    private boolean firstTimeBoot = false;
    private SharedPreferences preferences;
    private OnExtractFileListener onExtractFileListener;
    private WinHandler winHandler;
    private WineRequestHandler wineRequestHandler;
    private float globalCursorSpeed = 1.0f;
    private float refreshRate = 60.0f;
    private GameLog gameLog;
    private boolean crashReports;
    private boolean noLogging;
    private boolean debugCapture;
    private boolean diagFinished;
    private volatile boolean closing;
    private volatile boolean exiting;
    private volatile boolean storageLost;
    private File trackedGameProgram;
    private File trackedStorageRoot;
    private BroadcastReceiver storageReceiver;
    private boolean storageReceiverActive;
    private Runnable storageCheckRunnable;
    private long gameStartedAt;
    private android.media.AudioDeviceCallback audioRouteCallback;
    private boolean audioRouteCallbackPrimed = false;
    private final Runnable audioRouteResetRunnable = this::resetGuestAudioForRouteChange;
    private static final int RECORD_AUDIO_REQUEST_CODE = 1002;
    /** "<count>:<core>,<core>,..." for WINE_CPU_TOPOLOGY from an affinity mask (bit n = core n); empty for no cores. */
    private static String cpuTopologyValue(int mask) {
        StringBuilder cores = new StringBuilder();
        int count = 0;
        for (int i = 0; i < 16; i++) {
            if ((mask & (1 << i)) == 0) continue;
            if (count++ > 0) cores.append(',');
            cores.append(i);
        }
        return count == 0 ? "" : count + ":" + cores;
    }

    /**
     * Host cores in the order WINE_CPU_TOPOLOGY numbers them (virtual core i is host core [i]), set only when
     * Orion itself synced the topology; empty otherwise. With the topology synced, Wine packs the picked cores
     * to 0..n-1 (2-7 arrives as 0-5), so every mask crossing into Wine is packed, and every mask coming back
     * is unpacked to the host core it was picked as.
     */
    private int[] topologyHostCores = new int[0];

    /** Host mask -> the packed mask Wine/governing guest code speaks; identity when the topology is not synced. */
    private int toGuestMask(int hostMask) {
        if (topologyHostCores.length == 0) return hostMask;
        int guest = 0;
        for (int i = 0; i < topologyHostCores.length; i++) {
            if ((hostMask & (1 << topologyHostCores[i])) != 0) guest |= (1 << i);
        }
        return guest;
    }

    /** Packed mask from Wine -> the host mask it was picked as; identity when not synced, or when Wine clearly did not pack (bits past the virtual count). */
    private int toHostMask(int guestMask) {
        if (topologyHostCores.length == 0) return guestMask;
        if ((guestMask >>> topologyHostCores.length) != 0) return guestMask;
        int host = 0;
        for (int i = 0; i < topologyHostCores.length; i++) {
            if ((guestMask & (1 << i)) != 0) host |= (1 << topologyHostCores[i]);
        }
        return host;
    }

    private short taskAffinityMask = 0;
    private short taskAffinityMaskWoW64 = 0;
    private boolean cursorLock; // Flag to track if pointer capture was requested
    private float virtualCursorX = Float.NaN, virtualCursorY = Float.NaN; // where a captured mouse has put the pointer in absolute mode
    private final float[] xform = XForm.getInstance();
    private ContentsManager contentsManager;
    private MidiHandler midiHandler;
    private String midiSoundFont = "";
    private String lc_all = "";
    private Runnable configChangedCallback = null;
    private boolean isPaused = false;
    private boolean isRelativeMouseMovement = false;
    private boolean isSuspendEnabled = true;

    // Playtime stats tracking
    private long startTime;
    private SharedPreferences playtimePrefs;
    private String shortcutName;
    private Handler handler;
    private Runnable savePlaytimeRunnable;
    private static final long SAVE_INTERVAL_MS = 1000;

    private Handler  timeoutHandler = new Handler(Looper.getMainLooper());
    private Runnable hideControlsRunnable;

    private boolean isDarkMode;

    private String screenEffectProfile;

    private GuestProgramLauncherComponent guestProgramLauncherComponent;
    private EnvVars overrideEnvVars;
    
    public int textureFilter;
     
    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (configChangedCallback != null) {
            configChangedCallback.run();
            configChangedCallback = null;
        }
    }

    private float pickHighestRefreshRate() {
    	android.view.Display display = getWindowManager().getDefaultDisplay();
    	android.view.Display.Mode[] modes = display.getSupportedModes();
    	
    	float maxRefresh = 0f;
    	
    	for (android.view.Display.Mode mode : modes) {
			if (mode.getRefreshRate() > maxRefresh)
    	    	maxRefresh = mode.getRefreshRate();
    	}

    	Log.d("XServerDisplayActivity", "Picking refresh rate " + maxRefresh);

    	return maxRefresh;
    }
    
     
    // Frame generation shows no more frames than the screen's rate: the rate is read again whenever the system changes it (an adaptive screen moves
    // between 60, 90 and 120), and while generation is on the screen is asked for its fastest mode, as the 'Highest refresh rate' setting does.
    private final android.hardware.display.DisplayManager.DisplayListener displayListener = new android.hardware.display.DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int displayId) {}
        @Override public void onDisplayRemoved(int displayId) {}
        @Override public void onDisplayChanged(int displayId) {
            if (displayId == getWindowManager().getDefaultDisplay().getDisplayId()) {
                if (frameGen.getEnabled()) askForFastestMode();
                readRefreshRate();
            }
        }
    };

    private void readRefreshRate() {
        float hertz = getWindowManager().getDefaultDisplay().getRefreshRate();
        if (hertz < 20f || hertz == refreshRate) return;
        refreshRate = hertz;
        if (xServerView != null) xServerView.nativeSetRefreshRate(hertz);
    }

    private void askForFastestMode() {
        android.view.Display display = getWindowManager().getDefaultDisplay();
        android.view.Display.Mode current = display.getMode(), best = current;
        for (android.view.Display.Mode mode : display.getSupportedModes())
            if (mode.getPhysicalWidth() == current.getPhysicalWidth() && mode.getPhysicalHeight() == current.getPhysicalHeight() && mode.getRefreshRate() > best.getRefreshRate())
                best = mode;
        android.view.WindowManager.LayoutParams params = getWindow().getAttributes();
        if (params.preferredDisplayModeId == best.getModeId()) return;
        params.preferredDisplayModeId = best.getModeId();
        getWindow().setAttributes(params);
    }

    private void restorePreferredDisplayMode() {
        android.view.WindowManager.LayoutParams params = getWindow().getAttributes();
        if (params.preferredDisplayModeId == 0) return;
        params.preferredDisplayModeId = 0;
        getWindow().setAttributes(params);
    }

    public void setRefreshRate(float refreshRate) {
        this.refreshRate = refreshRate;
    }
    
    public float getRefreshRate() {
        return this.refreshRate;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppUtils.hideSystemUI(this);
        AppUtils.keepScreenOn(this);

        setContentView(R.layout.xserver_display_activity);
        
        layer = new GameLayer(this, findViewById(R.id.GameLayer), this);
        preferences = PreferenceManager.getDefaultSharedPreferences(this);
        
        if (preferences.getBoolean("high_refresh_rate_mode", false)) {
            android.view.WindowManager.LayoutParams params = getWindow().getAttributes();
            params.preferredRefreshRate = pickHighestRefreshRate();
            this.refreshRate = params.preferredRefreshRate;
            getWindow().setAttributes(params);
        }
	    else {
            android.view.Display display = getWindowManager().getDefaultDisplay();
            refreshRate = display.getRefreshRate();
	    }

        cursorLock = preferences.getBoolean("cursor_lock", true);
        mouseSpeed = preferences.getFloat("mouse_speed", 1f);

        // Check for Dark Mode
        isDarkMode = preferences.getBoolean("dark_mode", false);

        boolean isOpenWithAndroidBrowser = preferences.getBoolean("open_with_android_browser", false);
        boolean isShareAndroidClipboard = preferences.getBoolean("share_android_clipboard", false);
        
        isSuspendEnabled = preferences.getBoolean("pause_resume_wine", true);

        // Initialize the WinHandler after context is set up
        winHandler = new WinHandler(this);
        winHandler.setPadListener((connected, name) -> layer.notice(connected ? "Controller connected" : "Controller disconnected", name));

        if (isOpenWithAndroidBrowser || isShareAndroidClipboard)
            wineRequestHandler = new WineRequestHandler(this);




        // Check if xinputDisabled extra is passed
        boolean xinputDisabledFromShortcut = false;






        // Record the start time
        startTime = System.currentTimeMillis();

        // Initialize handler for periodic saving
        handler = new Handler(Looper.getMainLooper());
        savePlaytimeRunnable = new Runnable() {
            @Override
            public void run() {
                savePlaytimeData();
                handler.postDelayed(this, SAVE_INTERVAL_MS);
            }
        };
        handler.postDelayed(savePlaytimeRunnable, SAVE_INTERVAL_MS);


        // hides the on-screen buttons after a while without touches, if that is switched on
        hideControlsRunnable = () -> {
            // never while the layout is being edited: the editor would lose what it edits
            if (autoHideControls() && !inputControlsView.isEditMode()) inputControlsView.setVisibility(View.GONE);
        };

        contentsManager = new ContentsManager(this);
        contentsManager.syncContents();

        logsEnabled = preferences.getBoolean("enable_wine_debug", false) || preferences.getBoolean("enable_box64_logs", false);

        imageFs = ImageFs.find(this);

        // Prepare dev/input for the fake evdev gamepads (libfakeinput reads these)
        File devInputDir = new File(imageFs.getRootDir(), "dev/input");
        if (devInputDir.exists() || devInputDir.mkdirs()) {
            for (int i = 0; i < 4; i++) {
                File eventFile = new File(devInputDir, "event" + i);
                if (eventFile.exists()) eventFile.delete();
            }
        }

        String screenSize = Container.DEFAULT_SCREEN_SIZE;
        containerManager = new ContainerManager(this);
        container = containerManager.getContainerById(getIntent().getIntExtra("container_id", 0));

        // Log shortcut_path
        String shortcutPath = getIntent().getStringExtra("shortcut_path");
        Log.d("XServerDisplayActivity", "Shortcut Path: " + shortcutPath);


        // Determine container ID
        int containerId = getIntent().getIntExtra("container_id", 0);
        Log.d("XServerDisplayActivity", "Container ID from Intent: " + containerId);
        if (containerId == 0) {
            Log.d("XServerDisplayActivity", "Container ID is 0, attempting to parse from .desktop file");
            // Proceed with .desktop file parsing
        }


        // If container_id is 0, read from the .desktop file
        if (containerId == 0 && shortcutPath != null && !shortcutPath.isEmpty()) {
            File shortcutFile = new File(shortcutPath);
            containerId = parseContainerIdFromDesktopFile(shortcutFile);
            Log.d("XServerDisplayActivity", "Parsed Container ID from .desktop file: " + containerId);
        }

        // Initialize playtime tracking
        playtimePrefs = getSharedPreferences("playtime_stats", MODE_PRIVATE);
        shortcutName = getIntent().getStringExtra("shortcut_name");

        // Ensure shortcutPath is not null before proceeding
        if (shortcutPath != null && !shortcutPath.isEmpty()) {
            if (shortcutName == null || shortcutName.isEmpty()) {
                shortcutName = parseShortcutNameFromDesktopFile(new File(shortcutPath));
                Log.d("XServerDisplayActivity", "Parsed Shortcut Name from .desktop file: " + shortcutName);
            }
        } else {
            Log.d("XServerDisplayActivity", "No shortcut path provided, skipping shortcut parsing.");
        }

        // Increment play count at the start of a session
        incrementPlayCount();

        // Log the final container_id
        Log.d("XServerDisplayActivity", "Final Container ID: " + containerId);

        // Retrieve the container and check if it's null
        container = containerManager.getContainerById(containerId);

        if (container == null) {
            Log.e("XServerDisplayActivity", "Failed to retrieve container with ID: " + containerId);
            finish();  // Gracefully exit the activity to avoid crashing
            return;
        }

        containerManager.activateContainer(container);

        if (shortcutPath != null && !shortcutPath.isEmpty()) {
            shortcut = new Shortcut(container, new File(shortcutPath));
        }
        // Sustained performance mode is off by default; a shortcut can override its container
        String sustainedPerformance = container.getExtra("sustainedPerformance", "0");
        if (shortcut != null) sustainedPerformance = shortcut.getExtra("sustainedPerformance", sustainedPerformance);
        getWindow().setSustainedPerformanceMode("1".equals(sustainedPerformance));
        boolean directController = shortcut == null || !"0".equals(shortcut.getExtra("directController", "1"));
        winHandler.setDirectControllerEnabled(directController);
        winHandler.setStickUpdateRate(shortcut != null ? shortcut.getExtra("stickUpdateRate", "auto") : "auto");
        winHandler.setRumbleTarget(shortcut != null ? shortcut.getExtra("rumbleTarget", "controller") : "controller");
        winHandler.setRumbleIntensity(shortcut != null ? shortcut.getExtra("rumbleIntensity", "100") : "100");
        winHandler.setRumbleMotors(shortcut != null ? shortcut.getExtra("rumbleMotors", "both") : "both");
        if (directController) {
            winHandler.setFakeInputPath(devInputDir.getAbsolutePath());
        }
        trackedGameProgram = StorageVolumes.resolveShortcutProgram(this, container, shortcut);
        trackedStorageRoot = StorageVolumes.removableRootFor(this, trackedGameProgram);
        registerStorageWatch();

        // a Steam game needs its sign-in handed over, which only a start from the library does; a front end is sent there
        if (SteamPlay.appOf(shortcut) != null && !getIntent().getBooleanExtra(SteamPlay.INTENT_PREPARED, false)) {
            startActivity(new Intent(this, LibraryActivity.class)
                    .putExtra(LibraryActivity.EXTRA_PLAY, shortcut.getExtra("uuid"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
            finish();
            return;
        }

        taskAffinityMask = (short) ProcessHelper.getAffinityMask(container.getCPUList(true));
        taskAffinityMaskWoW64 = (short) ProcessHelper.getAffinityMask(container.getCPUListWoW64(true));

        if (shortcut != null && !shortcut.getExtra("cpuList").isEmpty()) {
            taskAffinityMask = (short) ProcessHelper.getAffinityMask(shortcut.getExtra("cpuList"));
            taskAffinityMaskWoW64 = taskAffinityMask;
        }

        // Determine the class name for the startup workarounds
        String wmClass = shortcut != null ? shortcut.getExtra("wmClass", "") : "";
        Log.d("XServerDisplayActivity", "Startup wmClass: " + wmClass);

        firstTimeBoot = container.getExtra("imgVersion").isEmpty();

        String wineVersion = container.getWineVersion();
        wineInfo = WineInfo.fromIdentifier(this, contentsManager, wineVersion);

        imageFs.setWinePath(wineInfo.path);

        ProcessHelper.removeAllDebugCallbacks();
        // the one switch for no logging: no log page, no log file, and nothing kept for a crash report
        noLogging = com.orion.emu.core.LogConfig.of(container, shortcut).off();
        debugCapture = !noLogging && com.orion.emu.library.DiagnosticsStore.INSTANCE.consumeNextRunDebug(this);
        if (debugCapture) logsEnabled = true;
        if (noLogging) logsEnabled = false;
        if (logsEnabled) {
            ProcessHelper.addDebugCallback(gameLog = new GameLog(this, getExecutable()));
        }
        // what the game's programs print is kept in memory for a crash report, unless the player said no to reports
        crashReports = !noLogging && com.orion.emu.library.Reports.INSTANCE.capturing(this);
        com.orion.emu.library.Reports.INSTANCE.getRing().clear();
        com.orion.emu.library.Reports.INSTANCE.setComponentLogs(null);
        if (crashReports) ProcessHelper.addDebugCallback(com.orion.emu.library.Reports.INSTANCE.getRing());
        if (!noLogging) ProcessHelper.addDebugCallback(com.orion.emu.library.DiagnosticsStore.INSTANCE.getRing());
        
        String displayConfig = container.getEGLConfig();
        String bcnConfig = container.getBCnConfig();
        graphicsDriver = container.getGraphicsDriver();
        String graphicsDriverConfig = container.getGraphicsDriverConfig();
        audioDriver = container.getAudioDriver();
        emulator = container.getEmulator();
        midiSoundFont = container.getMIDISoundFont();
        dxwrapper = container.getDXWrapper();
        String dxwrapperConfig = container.getDXWrapperConfig();
        screenSize = container.getScreenSize();
        displayBackend = container.getExtra("displayBackend", "egl");
        pureDisplayXSetting = container.getExtra("pureDisplayX", "0");
        lc_all = container.getLC_ALL();

        // Log the entire intent to verify the extras
        Intent intent = getIntent();
        Log.d("XServerDisplayActivity", "Intent Extras: " + intent.getExtras());

        if (shortcut != null) {
            displayConfig = shortcut.getExtra("eglConfig", container.getEGLConfig());
            bcnConfig = shortcut.getExtra("bcnConfig", container.getBCnConfig());
            graphicsDriver = shortcut.getExtra("graphicsDriver", container.getGraphicsDriver());
            graphicsDriverConfig = shortcut.getExtra("graphicsDriverConfig", container.getGraphicsDriverConfig());
            audioDriver = shortcut.getExtra("audioDriver", container.getAudioDriver());
            emulator = shortcut.getExtra("emulator", container.getEmulator());
            dxwrapper = shortcut.getExtra("dxwrapper", container.getDXWrapper());
            dxwrapperConfig = shortcut.getExtra("dxwrapperConfig", container.getDXWrapperConfig());
            screenSize = shortcut.getExtra("screenSize", container.getScreenSize());
            displayBackend = shortcut.getExtra("displayBackend", displayBackend);
            pureDisplayXSetting = shortcut.getExtra("pureDisplayX", pureDisplayXSetting);
            lc_all = shortcut.getExtra("lc_all", container.getLC_ALL());
            midiSoundFont = shortcut.getExtra("midiSoundFont", container.getMIDISoundFont());
        }
        if ("directaudio".equals(audioDriver) && !com.orion.emu.core.DirectAudioSupport.isSupported(this, container.getWineVersion())) {
            Log.w("XServerDisplayActivity", "DirectAudio unsupported for " + container.getWineVersion() + ", falling back to " + Container.DEFAULT_AUDIO_DRIVER);
            audioDriver = Container.DEFAULT_AUDIO_DRIVER;
        }
        if (("directaudio".equals(audioDriver) || "pulseaudio".equals(audioDriver))
                && isMicrophoneEnabledForLaunch(mergedRawEnvVars())
                && !MicrophoneComponent.allowed(this)) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, RECORD_AUDIO_REQUEST_CODE);
        }
        // no language chosen means the phone's
        if (lc_all.isEmpty() && !Locale.getDefault().getCountry().isEmpty()) lc_all = Locale.getDefault().getLanguage() + "_" + Locale.getDefault().getCountry() + ".UTF-8";
        
        this.displayConfig = DisplayConfig.parse(displayConfig);
        this.bcnConfig = BCnConfig.parseConfig(bcnConfig);
        this.textureFilter = this.displayConfig.get("textureFilter").equals("linear") ? 1 : 0;

        // a container or shortcut saved when DXML was a DXVK version is DXML now
        dxwrapper = DXMLPolicy.wrapperOf(dxwrapper, dxwrapperConfig);
        dxwrapperConfig = DXMLPolicy.configOf(dxwrapper, dxwrapperConfig);

        // DXML only runs on the system driver with the wrapper in passthrough mode.
        // Everything else (DXVK, VKD3D, WineD3D) runs with passthrough off.
        graphicsDriverConfig = DXMLPolicy.apply(dxwrapper, graphicsDriverConfig);

        if (crashReports) {
            // what a report says about the run: the game's own settings where it has them, else its container's
            java.util.Map<String, String> details = new java.util.LinkedHashMap<>();
            details.put("game", getExecutable());
            Integer steamApp = SteamPlay.appOf(shortcut);
            details.put("store", steamApp != null ? "steam" : "other");
            if (steamApp != null) details.put("id", String.valueOf(steamApp));
            details.put("wine", container.getWineVersion());
            details.put("driver", graphicsDriver);
            details.put("dxwrapper", dxwrapper);
            details.put("emulator", emulator);
            details.put("box64", shortcut != null ? shortcut.getExtra("box64Preset", container.getBox64Preset()) : container.getBox64Preset());
            details.put("fex", shortcut != null ? shortcut.getExtra("fexcorePreset", container.getFEXCorePreset()) : container.getFEXCorePreset());
            boolean dxmlRun = com.orion.emu.library.Setup.DXML.equals(dxwrapper);
            details.put("wrapper", com.orion.emu.library.VulkanWrappers.of(com.orion.emu.library.Parts.INSTANCE.read("graphicsDriverConfig", graphicsDriverConfig), dxmlRun).getId());
            KeyValueSet components = new KeyValueSet(dxwrapperConfig);
            details.put(dxmlRun ? "dxml_version" : "dxvk_version", components.get(dxmlRun ? "dxmlVersion" : "version"));
            if (!dxmlRun) details.put("vkd3d_version", components.get("vkd3dVersion"));
            details.put("vulkan_driver", com.orion.emu.library.Parts.INSTANCE.read("graphicsDriverConfig", graphicsDriverConfig).get("version"));
            com.orion.emu.core.LogConfig logConfig = com.orion.emu.core.LogConfig.of(container, shortcut);
            details.put("log_options", logConfig.text());
            // the files DXVK, VKD3D-Proton, DXML and the wrapper write for this run go along with the report
            if (logConfig.files()) com.orion.emu.library.Reports.INSTANCE.setComponentLogs(
                    new kotlin.Pair<>(com.orion.emu.ingame.GameLog.folder(this), System.currentTimeMillis() - 5000));
            com.orion.emu.library.Reports.INSTANCE.setSession(details);
        }

        this.graphicsDriverConfig = GraphicsDriverConfig.parseGraphicsDriverConfig(graphicsDriverConfig);
        this.dxwrapperConfig = DXVKConfig.parseConfig(dxwrapperConfig);

        {
            boolean dxmlRun = com.orion.emu.library.Setup.DXML.equals(dxwrapper);
            java.util.Map<String, String> driverParts = com.orion.emu.library.Parts.INSTANCE.read("graphicsDriverConfig", graphicsDriverConfig);
            String vkDriverVer = driverParts.get("version");
            if (vkDriverVer == null) vkDriverVer = "";
            KeyValueSet compParts = new KeyValueSet(dxwrapperConfig);
            com.orion.emu.core.LogConfig logConfig = com.orion.emu.core.LogConfig.of(container, shortcut);
            String box64ecVer = container.getBox64ECVersion() != null ? container.getBox64ECVersion() : "";
            if (shortcut != null) box64ecVer = shortcut.getExtra("box64ecVersion", box64ecVer);
            String forceSsbsVal = container.getExtra("forceSsbs", "1");
            if (shortcut != null) forceSsbsVal = shortcut.getExtra("forceSsbs", forceSsbsVal);
            String ramBoostOn = container.getExtra("ramBoosterEnabled", "0");
            if (shortcut != null) ramBoostOn = shortcut.getExtra("ramBoosterEnabled", ramBoostOn);
            String ramBoostProfile = container.getExtra("ramBoosterProfile", "smart");
            if (shortcut != null) ramBoostProfile = shortcut.getExtra("ramBoosterProfile", ramBoostProfile);
            String fgRaw = shortcut != null ? shortcut.getExtra("orionFg") : null;
            String fgLabel = (fgRaw == null || fgRaw.isEmpty()) ? "Off" : fgRaw;
            boolean dcOn = shortcut == null || !"0".equals(shortcut.getExtra("directController", "1"));
            Integer steamApp = SteamPlay.appOf(shortcut);
            String sessionGame = (shortcut != null && shortcut.name != null && !shortcut.name.isEmpty())
                    ? shortcut.name : getExecutable();
            java.util.Map<String, String> diagFeatures = new java.util.LinkedHashMap<>();
            diagFeatures.put("game", getExecutable());
            diagFeatures.put("store", steamApp != null ? "steam (" + steamApp + ")" : "other");
            diagFeatures.put("wine", container.getWineVersion());
            diagFeatures.put("graphics", graphicsDriver + " / "
                    + com.orion.emu.library.VulkanWrappers.of(driverParts, dxmlRun).getId()
                    + " (" + vkDriverVer + ")");
            diagFeatures.put("dxwrapper", dxmlRun
                    ? (dxwrapper + " (" + compParts.get("dxmlVersion") + ")")
                    : (dxwrapper + " (dxvk=" + compParts.get("version") + ", vkd3d=" + compParts.get("vkd3dVersion") + ")"));
            diagFeatures.put("audioDriver", audioDriver);
            diagFeatures.put("emulator", emulator
                    + (wineInfo.isArm64EC() && !box64ecVer.isEmpty() ? " (arm64ec:" + box64ecVer + ")" : "")
                    + " / " + (shortcut != null ? shortcut.getExtra("box64Preset", container.getBox64Preset()) : container.getBox64Preset()));
            diagFeatures.put("forceSsbs", wineInfo.isArm64EC() ? ("1".equals(forceSsbsVal) ? "on" : "off") : "n/a");
            diagFeatures.put("directController", dcOn ? "on" : "off");
            diagFeatures.put("ramBooster", "1".equals(ramBoostOn) ? ramBoostProfile : "off");
            diagFeatures.put("frameGen", fgLabel);
            String cfgText = logConfig.text().trim();
            if (cfgText.isEmpty()) cfgText = "default";
            diagFeatures.put("logConfig", debugCapture ? (cfgText + " + next-run-debug") : cfgText);
            diagFinished = false;
            com.orion.emu.library.DiagnosticsStore.INSTANCE.startSession(
                    this,
                    sessionGame,
                    container.getName(),
                    diagFeatures,
                    (!noLogging && gameLog != null) ? gameLog.getLogFile().getAbsolutePath() : null,
                    (!noLogging && "pulseaudio".equals(audioDriver)) ? new File(getFilesDir(), "pulseaudio/pulse.log").getAbsolutePath() : null,
                    (!noLogging && (logConfig.files() || debugCapture)) ? com.orion.emu.ingame.GameLog.folder(this).getAbsolutePath() : null,
                    debugCapture
            );
        }

        if (!wineInfo.isWin64()) {
            onExtractFileListener = (file, size) -> {
                String path = file.getPath();
                if (path.contains("system32/")) return null;
                return new File(path.replace("syswow64/", "system32/"));
            };
        }

        layer.showLaunch(shortcut, container.getName(), firstTimeBoot ? "Setting up this container for the first time" : "Starting");

        inputControlsManager = new InputControlsManager(this);
        screenSize = DeviceScreen.INSTANCE.resolve(this, screenSize);
        xServer = new XServer(new ScreenInfo(screenSize), this.displayConfig);
        // A shortcut may tell its game a fake resolution; the screen itself stays at the resolved size
        if (shortcut != null) {
            String fake = shortcut.getExtra("fakeResolution", "").trim();
            if (!fake.isEmpty()) {
                try {
                    String[] parts = fake.toLowerCase().split("x");
                    xServer.screenInfo.setReportedSize(Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()));
                } catch (Exception ignored) {}
            }
        }
        xServer.setWinHandler(winHandler);

        boolean[] winStarted = {false};
        
        notificationService = new Intent(this, NotificationService.class);
        
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            NotificationService.createChannel(this);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                startForegroundService(notificationService);
            else    
                startService(notificationService);
        }    
        else if (Build.VERSION.SDK_INT < 33) {
            NotificationService.createChannel(this);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                startForegroundService(notificationService);
            else    
                startService(notificationService);
        }

        // Add the OnWindowModificationListener for dynamic workarounds
        xServer.windowManager.addOnWindowModificationListener(new WindowManager.OnWindowModificationListener() {
            @Override
            public void onUpdateWindowContentDirect(Window window, Drawable drawable) {
                layer.getFrames().updated(window.id);
            }
            
            @Override
            public void onUpdateWindowContent(Window window) {
                if (!winStarted[0] && window.isApplicationWindow()) {
                    // not when the touchscreen mouse is on with its pointer switched off
                    boolean pointerOff = touchscreenMouse && !preferences.getBoolean(TouchscreenGestures.SHOW_POINTER, true);
                    if (!pointerOff && !xServer.isSimulateTouchScreen()) xServerView.setCursorVisible(true);
                    layer.hideLaunch();
                    winStarted[0] = true;
                }

                layer.getFrames().updated(window.id);
            }
           
            @Override
            public void onUpdateWindowGeometry(Window window, boolean resized) {
                followGameArea(0);
            }

            @Override
            public void onUnmapWindow(Window window) {
                followGameArea(window.id);
            }

            @Override
            public void onMapWindow(Window window) {
                followGameArea(0);
                // Log the class name of the mapped window
                Log.d("XServerDisplayActivity", "onMapWindow: Mapping window: " + window.getClassName());
                assignTaskAffinity(window);
            }

            @Override
            public void onModifyWindowProperty(Window window, Property property) {
                String name = (property != null) ? property.nameAsString() : "";
                Log.d("XServerDisplayActivity", "onModifyWindowProperty: Changed property " + name + " for window " + window.id);
                if (property != null) layer.getFrames().property(window.id, name);
                if (name.equals("WM_CLASS")) followGameArea(0);
            }

            @Override
            public void onDestroyWindow(Window window) {
                Log.d("XServerDisplayActivity", "onDestroyWindow: Destroying window " + window.getClassName());
                layer.getFrames().destroyed(window.id);
                followGameArea(window.id);
            }
        });

        if (!midiSoundFont.equals("")) {
            InputStream in = null;
            InputStream finalIn = in;
            MidiManager.OnMidiLoadedCallback callback = new MidiManager.OnMidiLoadedCallback() {
                @Override
                public void onSuccess(SF2Soundbank soundbank) {
                    midiHandler = new MidiHandler();
                    midiHandler.setSoundBank(soundbank);
                    midiHandler.start();
                }

                @Override
                public void onFailed(Exception e) {
                    try {
                        finalIn.close();
                    } catch (Exception e2) {}
                }
            };
            try {
                if (midiSoundFont.equals(MidiManager.DEFAULT_SF2_FILE)) {
                    in = getAssets().open(MidiManager.SF2_ASSETS_DIR + "/" + midiSoundFont);
                    MidiManager.load(in, callback);
                } else
                    MidiManager.load(new File(MidiManager.getSoundFontDir(this), midiSoundFont), callback);
            } catch (Exception e) {}
        }

        // Check if a profile is defined by the shortcut
		
        Runnable runnable = () -> {
            setupUI();
            Executors.newSingleThreadExecutor().execute(() -> {
                describeForHud();
                layer.launchStatus("Preparing Windows");
                setupWineSystemFiles();
                layer.launchStatus("Setting up graphics");
                extractGraphicsDriverFiles();
                changeWineAudioDriver();
                layer.launchStatus("Starting Windows");
                if (trackedStorageRoot != null && !StorageVolumes.isStorageMounted(this, trackedGameProgram, trackedStorageRoot)) {
                    handleStorageRemoved();
                    return;
                }
                try {
                    setupXEnvironment();
                } catch (PackageManager.NameNotFoundException e) {
                    throw new RuntimeException(e);
                }
                layer.launchStatus(shortcut != null ? "Waiting for the game" : "Waiting for the desktop");
            });
        };

        if (xServer.screenInfo.height > xServer.screenInfo.width) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            configChangedCallback = runnable;
        } else
              runnable.run();
    }

    // Method to parse container_id from .desktop file
    private int parseContainerIdFromDesktopFile(File desktopFile) {
        int containerId = 0;
        if (desktopFile.exists()) {
            try (BufferedReader reader = new BufferedReader(new FileReader(desktopFile))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("container_id:")) {
                        containerId = Integer.parseInt(line.split(":")[1].trim());
                        break;
                    }
                }
            } catch (IOException | NumberFormatException e) {
                Log.e("XServerDisplayActivity", "Error parsing container_id from .desktop file", e);
            }
        }
        return containerId;
    }

    private boolean parseBoolean(String value) {
        // Return true for "true", "1", "yes" (case-insensitive)
        if ("true".equalsIgnoreCase(value) || "1".equals(value) || "yes".equalsIgnoreCase(value)) {
            return true;
        }
        // Return false for any other value, including "false", "0", "no"
        return false;
    }

    // Inside XServerDisplayActivity class
    /** What the mouse moves are scaled by, and the fractions of a step that were left over. */
    private float mouseSpeed = 1f, mouseCarryX, mouseCarryY;

    private void handleCapturedPointer(MotionEvent event) {
        boolean handled = false;
        if (inputControlsView != null) inputControlsView.onExternalInput();

        int actionButton = event.getActionButton();
        switch (event.getAction()) {
            case MotionEvent.ACTION_BUTTON_PRESS:
                if (actionButton == MotionEvent.BUTTON_PRIMARY) {
                    if (xServer.isRelativeMouseMovement())
                        xServer.getWinHandler().mouseEvent(MouseEventFlags.LEFTDOWN, 0, 0, 0);
                    else
                        xServer.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT);
                } else if (actionButton == MotionEvent.BUTTON_SECONDARY) {
                    if (xServer.isRelativeMouseMovement())
                        xServer.getWinHandler().mouseEvent(MouseEventFlags.RIGHTDOWN, 0, 0, 0);
                    else
                        xServer.injectPointerButtonPress(Pointer.Button.BUTTON_RIGHT);
                } else if (actionButton == MotionEvent.BUTTON_TERTIARY) {
                    if (xServer.isRelativeMouseMovement())
                        xServer.getWinHandler().mouseEvent(MouseEventFlags.MIDDLEDOWN, 0, 0, 0);
                    else
                        xServer.injectPointerButtonPress(Pointer.Button.BUTTON_MIDDLE); // Add this line for middle mouse button press
                }
                handled = true;
                break;
            case MotionEvent.ACTION_BUTTON_RELEASE:
                if (actionButton == MotionEvent.BUTTON_PRIMARY) {
                    if (xServer.isRelativeMouseMovement())
                        xServer.getWinHandler().mouseEvent(MouseEventFlags.LEFTUP, 0, 0, 0);
                    else
                        xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT);
                } else if (actionButton == MotionEvent.BUTTON_SECONDARY) {
                    if (xServer.isRelativeMouseMovement())
                        xServer.getWinHandler().mouseEvent(MouseEventFlags.RIGHTUP, 0, 0, 0);
                    else
                        xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_RIGHT);
                } else if (actionButton == MotionEvent.BUTTON_TERTIARY) {
                    if (xServer.isRelativeMouseMovement())
                        xServer.getWinHandler().mouseEvent(MouseEventFlags.MIDDLEUP, 0, 0, 0);
                    else
                        xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_MIDDLE); // Add this line for middle mouse button release
                }
                handled = true;
                break;
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_HOVER_MOVE:
                // a fast mouse delivers several moves in one event: the ones before the last are in its history, and all count
                float moveX = event.getX(), moveY = event.getY();
                for (int h = 0, n = event.getHistorySize(); h < n; h++) {
                    moveX += event.getHistoricalX(h);
                    moveY += event.getHistoricalY(h);
                }
                float[] transformedPoint = XForm.transformPoint(xform, moveX * mouseSpeed + mouseCarryX, moveY * mouseSpeed + mouseCarryY);
                int stepX = (int) transformedPoint[0], stepY = (int) transformedPoint[1];
                mouseCarryX = transformedPoint[0] - stepX;
                mouseCarryY = transformedPoint[1] - stepY;
                if (xServer.isRelativeMouseMovement()) {
                    xServer.getWinHandler().mouseMoveRelative(stepX, stepY);
                } else {
                    // the raw event reaches games that read raw input; the pointer itself moves for the
                    // rest, chasing a virtual cursor that stays inside the screen
                    if (Float.isNaN(virtualCursorX)) {
                        virtualCursorX = xServer.screenInfo.width / 2f;
                        virtualCursorY = xServer.screenInfo.height / 2f;
                    }
                    virtualCursorX = Math.max(0, Math.min(xServer.screenInfo.width - 1, virtualCursorX + stepX));
                    virtualCursorY = Math.max(0, Math.min(xServer.screenInfo.height - 1, virtualCursorY + stepY));
                    xServer.injectPointerMoveDelta(stepX, stepY);
                    xServer.setPointerPositionOnly((int) virtualCursorX, (int) virtualCursorY);
                }
                handled = true;
                break;
            case MotionEvent.ACTION_SCROLL:
                float scrollY = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
                if (scrollY <= -1.0f) {
                    if (xServer.isRelativeMouseMovement())
                        xServer.getWinHandler().mouseEvent(MouseEventFlags.WHEEL, 0, 0, (int)scrollY * 270);
                    else {
                        xServer.injectPointerButtonPress(Pointer.Button.BUTTON_SCROLL_DOWN);
                        xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_SCROLL_DOWN);
                    }
                } else if (scrollY >= 1.0f) {
                    if (xServer.isRelativeMouseMovement())
                        xServer.getWinHandler().mouseEvent(MouseEventFlags.WHEEL, 0, 0,(int)scrollY * 270);
                    else {
                        xServer.injectPointerButtonPress(Pointer.Button.BUTTON_SCROLL_UP);
                        xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_SCROLL_UP);
                    }
                }
                handled = true;
                break;
        }
    }


    private com.orion.emu.core.PerformanceBooster performanceBooster;

    /** Holds the game's CPU clocks high without touch input (the phone only boosts them while it sees touches). */
    private void startPerformanceBooster() {
        // No setting is shown: "auto" picks the method by itself. The preferences exist for testing ("off", "hint", "spinner").
        com.orion.emu.core.PerformanceBooster.Mode mode = com.orion.emu.core.PerformanceBooster.parseMode(
            preferences.getString("performance_boost_mode", "auto"), preferences.getBoolean("performance_boost", true));
        if (mode == com.orion.emu.core.PerformanceBooster.Mode.OFF) return;
        if (performanceBooster == null) performanceBooster = new com.orion.emu.core.PerformanceBooster(this, mode,
            preferences.getBoolean("performance_boost_thermal_backoff", false));
        performanceBooster.start();
    }

    /** The microphone is let go while the game is not in front. */
    private void setMicrophonePaused(boolean paused) {
        MicrophoneComponent microphone = microphone();
        if (microphone == null) return;
        if (paused) microphone.pause(); else microphone.resume();
    }

    /** The phone's microphone as a game input, when this session was given it. */
    private MicrophoneComponent microphone() {
        return environment != null ? environment.getComponent(MicrophoneComponent.class) : null;
    }

    private PulseAudioComponent pulseAudio() {
        return environment != null ? environment.getComponent(PulseAudioComponent.class) : null;
    }

    private void setPulseSinkSuspended(boolean suspend) {
        final PulseAudioComponent audio = pulseAudio();
        if (audio == null) return;
        new Thread(() -> audio.setSinkSuspended(suspend), suspend ? "audio-suspend" : "audio-resume").start();
    }

    public void resetGuestAudioForRouteChange() {
        final PulseAudioComponent audio = pulseAudio();
        if (audio == null) return;
        new Thread(audio::recreateSinkForRouteChange, "audio-route-recreate").start();
    }

    private static boolean isRouteChangingOutput(android.media.AudioDeviceInfo d) {
        if (d == null || !d.isSink()) return false;
        switch (d.getType()) {
            case android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case android.media.AudioDeviceInfo.TYPE_USB_HEADSET:
            case android.media.AudioDeviceInfo.TYPE_USB_DEVICE:
            case android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
            case android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
            case android.media.AudioDeviceInfo.TYPE_HDMI:
            case android.media.AudioDeviceInfo.TYPE_HDMI_ARC:
            case android.media.AudioDeviceInfo.TYPE_HDMI_EARC:
            case android.media.AudioDeviceInfo.TYPE_AUX_LINE:
                return true;
            default:
                return d.getType() == 26 || d.getType() == 27;
        }
    }

    private Handler uiHandler() {
        return handler != null ? handler : timeoutHandler;
    }

    private void onAudioRouteChanged(android.media.AudioDeviceInfo[] devices) {
        if (devices == null) return;
        boolean relevant = false;
        for (android.media.AudioDeviceInfo d : devices) {
            if (isRouteChangingOutput(d)) {
                relevant = true;
                break;
            }
        }
        if (!relevant) return;
        Handler h = uiHandler();
        h.removeCallbacks(audioRouteResetRunnable);
        h.postDelayed(audioRouteResetRunnable, 350);
    }

    private void registerAudioRouteWatcher() {
        if (audioRouteCallback != null || !"pulseaudio".equals(audioDriver)) return;
        try {
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
            if (am == null) return;
            audioRouteCallbackPrimed = false;
            audioRouteCallback = new android.media.AudioDeviceCallback() {
                @Override
                public void onAudioDevicesAdded(android.media.AudioDeviceInfo[] addedDevices) {
                    if (!audioRouteCallbackPrimed) {
                        audioRouteCallbackPrimed = true;
                        return;
                    }
                    onAudioRouteChanged(addedDevices);
                }

                @Override
                public void onAudioDevicesRemoved(android.media.AudioDeviceInfo[] removedDevices) {
                    onAudioRouteChanged(removedDevices);
                }
            };
            am.registerAudioDeviceCallback(audioRouteCallback, uiHandler());
        } catch (Exception e) {
            Log.w("XServerDisplayActivity", "audio route watcher register failed", e);
            audioRouteCallback = null;
        }
    }

    private void unregisterAudioRouteWatcher() {
        uiHandler().removeCallbacks(audioRouteResetRunnable);
        if (audioRouteCallback == null) return;
        try {
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
            if (am != null) am.unregisterAudioDeviceCallback(audioRouteCallback);
        } catch (Exception e) {
            Log.w("XServerDisplayActivity", "audio route watcher unregister failed", e);
        } finally {
            audioRouteCallback = null;
        }
    }

    private String mergedRawEnvVars() {
        String cEnv = container != null && container.getEnvVars() != null ? container.getEnvVars() : "";
        String sEnv = shortcut != null ? shortcut.getExtra("envVars", "") : "";
        return (cEnv + " " + sEnv).trim();
    }

    private boolean isMicrophoneEnabledForLaunch(String rawEnvStr) {
        String cMic = container != null ? container.getExtra("microphone", "") : "";
        String gMic = shortcut != null ? shortcut.getExtra("microphone", "") : "";
        boolean globalMic = preferences != null && preferences.getBoolean("microphone_for_games", false);
        return com.orion.emu.library.AudioConfigKt.resolveMicrophoneEnabled(gMic, cMic, globalMic, rawEnvStr);
    }

    @Override
    public boolean getMicrophoneAvailable() {
        MicrophoneComponent microphone = microphone();
        return microphone != null && microphone.isUsed();
    }

    @Override
    public boolean getMicrophoneMuted() {
        MicrophoneComponent microphone = microphone();
        return microphone != null && microphone.isMuted();
    }

    @Override
    public void setMicrophoneMuted(boolean muted) {
        MicrophoneComponent microphone = microphone();
        if (microphone != null) microphone.setMuted(muted);
    }

    @Override
    public void onResume() {
        super.onResume();
        ((android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE)).registerDisplayListener(displayListener, handler);
        readRefreshRate();
        checkExternalStorageLost();
        if (storageLost) return;

        if (NotificationService.isRunning())
            NotificationService.releaseLock();

        if (!isInPictureInPictureMode()) {
            // the wine processes run again before the environment and the view start working (Pipetto 8ff802e9)
            if (isSuspendEnabled && !isPaused)
                ProcessHelper.resumeAllWineProcesses();

            if (environment != null)
                environment.onResume();

            if ("pulseaudio".equals(audioDriver)) {
                setPulseSinkSuspended(false);
                registerAudioRouteWatcher();
            }
            setMicrophonePaused(false);
            xServerView.onResume();
        }

        if (environment != null)
            startPerformanceBooster();

        startTime = System.currentTimeMillis();
        handler.postDelayed(savePlaytimeRunnable, SAVE_INTERVAL_MS);
    }

    @Override
    public void onPause() {
        super.onPause();
        saveKept.run();
        ((android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE)).unregisterDisplayListener(displayListener);
        menuChord.forget();
        if (inputControlsView != null) inputControlsView.releaseTouches();

        if (performanceBooster != null) performanceBooster.stop();

        if (NotificationService.isRunning())
            NotificationService.acquireLock();
            
        // Check if we are entering Picture-in-Picture mode
        if (!isInPictureInPictureMode()) {
            unregisterAudioRouteWatcher();
            if (gameRecorder != null) gameRecorder.stop(null);      // the screen is going away: the recording ends here
            if (recordingBadge != null) recordingBadge.refresh();
            // Only pause environment and xServerView if not in PiP mode; the view first (Pipetto 8ff802e9)
            xServerView.onPause();

            if ("pulseaudio".equals(audioDriver))
                setPulseSinkSuspended(true);
            if (environment != null) {
                environment.onPause();
            }
            setMicrophonePaused(true);

            if (isSuspendEnabled)
                ProcessHelper.pauseAllWineProcesses();
        }

        savePlaytimeData();
        handler.removeCallbacks(savePlaytimeRunnable);
    }


    private void savePlaytimeData() {
        long endTime = System.currentTimeMillis();
        long playtime = endTime - startTime;

        // Ensure that playtime is not negative
        if (playtime < 0) {
            playtime = 0;
        }

        SharedPreferences.Editor editor = playtimePrefs.edit();
        String playtimeKey = shortcutName + "_playtime";

        // Accumulate the playtime into totalPlaytime
        long totalPlaytime = playtimePrefs.getLong(playtimeKey, 0) + playtime;
        editor.putLong(playtimeKey, totalPlaytime);
        editor.apply();

        // Reset startTime to the current time for the next interval
        startTime = System.currentTimeMillis();
    }


    private void incrementPlayCount() {
        SharedPreferences.Editor editor = playtimePrefs.edit();
        String playCountKey = shortcutName + "_play_count";
        int playCount = playtimePrefs.getInt(playCountKey, 0) + 1;
        editor.putInt(playCountKey, playCount);
        editor.apply();
    }

    private void steamFailed(String why) {
        if (isFinishing() || isDestroyed()) return;
        layer.showMessage("Steam", why, "Close", () -> { exit(); return kotlin.Unit.INSTANCE; });
    }

    private void registerStorageWatch() {
        if (trackedStorageRoot == null || storageReceiverActive) return;
        final String rootPath = trackedStorageRoot.getAbsolutePath();
        storageCheckRunnable = this::checkExternalStorageLost;
        storageReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || storageLost) return;
                String action = intent.getAction();
                if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                    checkExternalStorageLost();
                    if (handler != null && storageCheckRunnable != null) {
                        handler.removeCallbacks(storageCheckRunnable);
                        handler.postDelayed(storageCheckRunnable, 400);
                    }
                    return;
                }
                Uri data = intent.getData();
                String eventPath = data != null ? data.getPath() : null;
                boolean matchesRoot = eventPath != null && (rootPath.equals(eventPath) || rootPath.startsWith(eventPath + "/") || eventPath.startsWith(rootPath + "/"));
                if (Intent.ACTION_MEDIA_EJECT.equals(action) && matchesRoot) {
                    handleStorageRemoved();
                } else if (matchesRoot || !StorageVolumes.isStorageMounted(XServerDisplayActivity.this, trackedGameProgram, trackedStorageRoot)) {
                    handleStorageRemoved();
                }
            }
        };
        IntentFilter mediaFilter = new IntentFilter();
        mediaFilter.addAction(Intent.ACTION_MEDIA_EJECT);
        mediaFilter.addAction(Intent.ACTION_MEDIA_UNMOUNTED);
        mediaFilter.addAction(Intent.ACTION_MEDIA_BAD_REMOVAL);
        mediaFilter.addAction(Intent.ACTION_MEDIA_REMOVED);
        mediaFilter.addDataScheme("file");
        IntentFilter usbFilter = new IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED);
        ContextCompat.registerReceiver(this, storageReceiver, mediaFilter, ContextCompat.RECEIVER_EXPORTED);
        ContextCompat.registerReceiver(this, storageReceiver, usbFilter, ContextCompat.RECEIVER_EXPORTED);
        storageReceiverActive = true;
    }

    private void unregisterStorageWatch() {
        if (handler != null && storageCheckRunnable != null) {
            handler.removeCallbacks(storageCheckRunnable);
        }
        if (storageReceiverActive && storageReceiver != null) {
            try {
                unregisterReceiver(storageReceiver);
            } catch (IllegalArgumentException ignored) {}
            storageReceiverActive = false;
        }
    }

    private void checkExternalStorageLost() {
        if (storageLost || trackedStorageRoot == null) return;
        if (!StorageVolumes.isStorageMounted(this, trackedGameProgram, trackedStorageRoot)) {
            handleStorageRemoved();
        }
    }

    private void handleStorageRemoved() {
        if (storageLost) return;
        storageLost = true;
        closing = true;
        unregisterStorageWatch();
        unregisterAudioRouteWatcher();
        boolean named = shortcutName != null && !shortcutName.isEmpty();
        ExecutorService stopExec = Executors.newSingleThreadExecutor();
        stopExec.execute(() -> {
            if (environment != null) environment.stopEnvironmentComponents();
            ProcessHelper.terminateAllWineProcesses();
        });
        stopExec.shutdown();
        if (!isFinishing() && !isDestroyed()) {
            layer.showMessage(
                    "Storage disconnected",
                    named ? String.format("The SD card or USB drive holding %s was removed, so the game had to stop.", shortcutName)
                            : "The SD card or USB drive holding this game was removed, so the game had to stop.",
                    "Close",
                    () -> { exit(); return kotlin.Unit.INSTANCE; }
            );
        } else {
            exit();
        }
    }

    private void exit() {
        if (exiting) return;
        exiting = true;
        closing = true;
        unregisterStorageWatch();
        if (gameRecorder != null) gameRecorder.stop(null);
        if (recordingBadge != null) recordingBadge.refresh();
        unregisterAudioRouteWatcher();
        if (achievementWatch != null) achievementWatch.stop();
        if (steamWatch != null) {
            steamWatch.stop();
            SteamPlay.clean(this);
        }
        layer.showClosing("Closing the game");
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                // the video must be finished before the renderer is destroyed and the process restarts
                if (gameRecorder != null) gameRecorder.awaitStopped(8000);
                savePlaytimeData(); // Save on destroy
                handler.removeCallbacks(savePlaytimeRunnable);
                if (midiHandler != null) midiHandler.stop();
                if (environment != null) environment.stopEnvironmentComponents();
                if (winHandler != null) winHandler.stop();
                if (wineRequestHandler != null) wineRequestHandler.stop();
                xServerView.onDestroy();
                /* Gracefully terminate all running wine processes, giving them a short while to close */
                ProcessHelper.terminateAllWineProcesses();
                long start = System.currentTimeMillis();
                while (!ProcessHelper.listRunningWineProcesses().isEmpty()) {
                    if (System.currentTimeMillis() - start >= 2000) break;
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                /* Whatever ignored the polite termination (hung games, stubborn helpers) is force-killed now:
                   leaving it behind kept its RAM "clogged" across restarts until the phone rebooted. Wineserver
                   goes last in the list sweep too, since killing it first can orphan the rest under a new server. */
                if (!ProcessHelper.listRunningWineProcesses().isEmpty()) {
                    ProcessHelper.killAllWineProcesses();
                    long forceStart = System.currentTimeMillis();
                    while (!ProcessHelper.listRunningWineProcesses().isEmpty()) {
                        if (System.currentTimeMillis() - forceStart >= 1000) break;
                        try {
                            Thread.sleep(100);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                    if (!ProcessHelper.listRunningWineProcesses().isEmpty())
                        ProcessHelper.killAllWineProcesses();
                }
                if (NotificationService.isRunning()) {
                    NotificationService.releaseLock();
                    stopService(notificationService);
                }
                if (!diagFinished) {
                    diagFinished = true;
                    long ranMs = gameStartedAt > 0L ? Math.max(0L, System.currentTimeMillis() - gameStartedAt) : 0L;
                    com.orion.emu.library.DiagnosticsStore.INSTANCE.finishSession(getApplicationContext(), 0, ranMs, true);
                }

                AppUtils.restartApplication(getApplicationContext());
            }
        }, 1000);
    }

    @Override
    protected void onDestroy() {
        if (powerGoal != null) powerGoal.stop();
        unregisterStorageWatch();
        if (performanceBooster != null) performanceBooster.stop();
        if (gameRecorder != null) gameRecorder.stop(null);
        super.onDestroy();
    }

    @Override
    protected void onStop() {
        super.onStop();
        savePlaytimeData();
        handler.removeCallbacks(savePlaytimeRunnable);
    }

    @Override
    public void onBackPressed() {
        if (environment != null) layer.back();
    }

    /**
     * What is shown of Wine's screen: the game, as large as it fits, instead of a small picture in a corner of a bigger screen. The game is a
     * window of its own on that screen: a game that picks a lower resolution shrinks the desktop around its window, and one that runs windowed
     * (a 1024x768 window on a 1600x900 container) sits in the middle of an empty desktop. GameArea picks the window out of the screen's windows;
     * this reads them (the shell's own windows are told by their class, and the game's are inside the desktop's) and shows what it picked.
     */
    private void followGameArea(int leaving) {
        try {
            Window root = xServer.windowManager.rootWindow;
            List<GameArea.Win> windows = new ArrayList<>();
            GameArea.Rect bounds = null;
            int screenWidth = xServer.screenInfo.width, screenHeight = xServer.screenInfo.height;
            for (Window top : root.getChildren()) {
                collectWindow(top, windows, leaving, true);
                // a game that picks a lower resolution shrinks the desktop, in the corner of the screen
                boolean desktop = top.id != leaving && top.getClassName().toLowerCase(Locale.ROOT).contains("explorer.exe");
                if (desktop && top.getX() == 0 && top.getY() == 0 && top.getWidth() >= 320 && top.getHeight() >= 200
                        && top.getWidth() <= screenWidth && top.getHeight() <= screenHeight
                        && (top.getWidth() < screenWidth || top.getHeight() < screenHeight))
                    bounds = new GameArea.Rect(0, 0, top.getWidth(), top.getHeight());
            }
            GameArea.Rect next = GameArea.choose(windows, screenWidth, screenHeight, bounds, xServerView != null ? xServerView.getWidth() : 0, xServerView != null ? xServerView.getHeight() : 0);
            if (GameArea.sameArea(next, gameArea)) return;
            gameArea = next;
            // a window that comes and goes in a moment (a splash, a tooltip) does not move the picture: what stands for a moment is shown
            handler.removeCallbacks(showGameAreaRunnable);
            handler.postDelayed(showGameAreaRunnable, 150);
        } catch (RuntimeException e) {
            // the windows changed while they were read; the next change reads them again
            Log.w("XServerDisplayActivity", "Game area not read: " + e);
        }
    }

    private final Runnable showGameAreaRunnable = this::showGameArea;

    private void collectWindow(Window window, List<GameArea.Win> into, int leaving, boolean top) {
        if (window.id == leaving) return;
        boolean shell = window.getClassName().toLowerCase(Locale.ROOT).contains("explorer.exe");
        into.add(new GameArea.Win(window.id, window.getRootX(), window.getRootY(), window.getWidth(), window.getHeight(),
                window.getMapState() == Window.MapState.VIEWABLE, shell, window.attributes.isOverrideRedirect()));
        if (shell && top) for (Window child : window.getChildren()) collectWindow(child, into, leaving, false);
    }

    private void showGameArea() {
        GameArea.Rect area = getFollowsGame() ? gameArea : null;
        int x = area != null ? area.x : 0, y = area != null ? area.y : 0;
        int width = area != null ? area.width : 0, height = area != null ? area.height : 0;
        Log.i("XServerDisplayActivity", "Game area: " + (area != null && width > 0 ? area : "whole screen") + (getFollowsGame() ? "" : " (off)"));
        if (xServerView != null) xServerView.setScreenArea(x, y, width, height);
        if (touchpadView != null) touchpadView.setScreenArea(x, y, width, height);
    }

    // ---- what the game menu works with

    // What the menu changes is remembered with the game (its shortcut's extras), so the next start finds it as it was left. A setting the game
    // has no choice of its own for follows the app's setting; with no shortcut nothing is remembered and the app's setting is what changes.
    private boolean restoringLook, keptDirty;
    private final Runnable saveKept = () -> {
        if (keptDirty && shortcut != null) {
            keptDirty = false;
            shortcut.saveData();
        }
    };

    private String own(String key) {
        return shortcut != null ? shortcut.getExtra(key) : "";
    }

    private boolean ownFlag(String key, boolean otherwise) {
        String value = own(key);
        return value.isEmpty() ? otherwise : value.equals("1");
    }

    private boolean autoHideControls() {
        return ownFlag("orionAutoHide", preferences.getBoolean("touchscreen_timeout_enabled", false));
    }

    /** Remembers one value with the game (written a moment later, so a slider does not write on every step). False when there is no game to keep it for. */
    private boolean keep(String key, String value) {
        if (shortcut == null) return false;
        if (restoringLook) return true;
        shortcut.putExtra(key, value);
        keptDirty = true;
        handler.removeCallbacks(saveKept);
        handler.postDelayed(saveKept, 400);
        return true;
    }

    /** What the menu left with the game that the start itself does not read (the rest is read where it is used). */
    private void restoreMenuChoices() {
        restoringLook = true;
        try {
            if (!own("orionTouchMouse").isEmpty()) xServer.setMouseDisabled(!own("orionTouchMouse").equals("1"));
            if (!own("orionButtons").isEmpty()) setButtonsShown(own("orionButtons").equals("1"));
            if (!own("orionHaptics").isEmpty()) inputControlsView.setHapticsOverride(own("orionHaptics").equals("1"));
            if (!own("orionTouchPerformance").isEmpty()) inputControlsView.setPerformanceMode(own("orionTouchPerformance").equals("1"));
            if (winHandler != null) winHandler.setPhoneRumble(phoneRumble());
            try {
                if (!own("orionMouseSpeed").isEmpty()) mouseSpeed = Float.parseFloat(own("orionMouseSpeed"));
                if (!own("orionZoom").isEmpty()) setZoom(Float.parseFloat(own("orionZoom")));
            } catch (NumberFormatException ignored) {}
            if (own("controlsProfile").equals(TouchscreenGestures.CHOICE)) applyTouchscreenMouse(true);
        } finally {
            restoringLook = false;
        }
    }

    // "Touchscreen mouse": it needs the absolute pointer, so it sets the mouse settings aside while on and puts them back after
    private boolean touchscreenMouse, relativeBeforeTouchscreen, mouseDisabledBeforeTouchscreen, simTouchBeforeTouchscreen;

    private void applyTouchscreenMouse(boolean on) {
        if (on == touchscreenMouse) return;
        touchscreenMouse = on;
        if (on) {
            hideInputControls();
            relativeBeforeTouchscreen = xServer.isRelativeMouseMovement();
            mouseDisabledBeforeTouchscreen = xServer.isMouseDisabled();
            simTouchBeforeTouchscreen = touchpadView.isSimTouchScreen();
            touchpadView.setSimTouchScreen(false);
            xServer.setRelativeMouseMovement(false);
            xServer.setMouseDisabled(false);
            touchpadView.setTouchscreenMouse(true);
            if (!preferences.getBoolean(TouchscreenGestures.SHOW_POINTER, true)) xServerView.setCursorVisible(false);
        } else {
            touchpadView.setTouchscreenMouse(false);
            touchpadView.setSimTouchScreen(simTouchBeforeTouchscreen);
            xServer.setRelativeMouseMovement(relativeBeforeTouchscreen);
            xServer.setMouseDisabled(mouseDisabledBeforeTouchscreen);
        }
    }

    @Override
    public void setTouchscreenMouse(boolean on) {
        applyTouchscreenMouse(on);
        // the same setting as the game's "Touch controls"; when switched off, setProfile writes what replaces it
        if (on) keep("controlsProfile", TouchscreenGestures.CHOICE);
    }

    @Override
    public boolean getFollowsGame() {
        return ownFlag("orionFollow", preferences.getBoolean("follow_game_resolution", true));
    }

    @Override
    public void setFollowsGame(boolean on) {
        if (!keep("orionFollow", on ? "1" : "0")) preferences.edit().putBoolean("follow_game_resolution", on).apply();
        showGameArea();
    }

    @Override
    public String getSessionTitle() {
        return shortcut != null ? shortcut.name : container.getName();
    }

    @Override
    public GameLog getLogs() {
        return gameLog;
    }

    @Override
    public boolean getPictureInPictureAvailable() {
        return getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    @Override
    public boolean getHadFpsCounter() {
        return container != null && container.isShowFPS();
    }

    @Override
    public Boolean getOverlayWish() {
        String own = shortcut != null ? shortcut.getExtra("orionOverlay") : "";
        return own.isEmpty() ? null : own.equals("1");
    }

    @Override
    public boolean keepOverlayWish(boolean shown) {
        if (shortcut == null) return false;
        shortcut.putExtra("orionOverlay", shown ? "1" : "0");
        shortcut.saveData();
        return true;
    }

    @Override
    public Controls controls() {
        ArrayList<kotlin.Pair<Integer, String>> profiles = new ArrayList<>();
        for (ControlsProfile profile : inputControlsManager.getProfiles(true)) profiles.add(new kotlin.Pair<>(profile.id, profile.getName()));
        ControlsProfile current = inputControlsView.getProfile();
        return new Controls(profiles, current != null ? current.id : null, inputControlsView.isShowTouchscreenControls(),
                autoHideControls(), ownFlag("orionHaptics", preferences.getBoolean("touchscreen_haptics_enabled", false)),
                inputControlsView.isDynamicJoysticks(), !xServer.isMouseDisabled(), xServer.isRelativeMouseMovement(), menuByController(),
                preferences.getBoolean("hide_touch_with_external_input", true), mouseSpeed, phoneRumble(), inputControlsView.isPerformanceMode(),
                touchscreenMouse);
    }

    @Override
    public void setProfile(Integer id) {
        // choosing a layout, or Off, leaves the touchscreen mouse
        setTouchscreenMouse(false);
        ControlsProfile profile = id != null ? inputControlsManager.getProfile(id) : null;
        if (profile != null) showInputControls(profile);
        else hideInputControls();
        keep("controlsProfile", profile != null ? String.valueOf(profile.id) : "");
    }

    @Override
    public void setButtonsShown(boolean shown) {
        inputControlsView.setShowTouchscreenControls(shown);
        inputControlsView.invalidate();
        keep("orionButtons", shown ? "1" : "0");
    }

    @Override
    public void setAutoHide(boolean on) {
        if (!keep("orionAutoHide", on ? "1" : "0")) preferences.edit().putBoolean("touchscreen_timeout_enabled", on).apply();
        startTouchscreenTimeout();
    }

    @Override
    public void setHideTouchOnExternal(boolean on) {
        preferences.edit().putBoolean("hide_touch_with_external_input", on).apply();
        if (!on) inputControlsView.setSuppressed(false);
    }

    @Override
    public void setMouseSpeed(float speed) {
        mouseSpeed = speed;
        mouseCarryX = mouseCarryY = 0;
        if (!keep("orionMouseSpeed", String.valueOf(speed))) preferences.edit().putFloat("mouse_speed", speed).apply();
    }

    @Override
    public void setMenuByController(boolean on) {
        preferences.edit().putBoolean("menu_by_controller", on).apply();
    }

    private boolean menuUp, frameGenPageUp;

    // while the menu is up the GPU is left to it, except on the page that shows what frame generation does
    private void applyFrameGenPause() {
        if (xServerView != null) xServerView.nativeSetFrameGenPaused(menuUp && !frameGenPageUp);
    }

    @Override
    public void frameGenPageOpen(boolean open) {
        frameGenPageUp = open;
        applyFrameGenPause();
    }

    private boolean phoneRumble() {
        return ownFlag("orionRumble", true);
    }

    @Override
    public void setPhoneRumble(boolean on) {
        if (winHandler != null) winHandler.setPhoneRumble(on);
        keep("orionRumble", on ? "1" : "0");
    }

    @Override
    public void setHaptics(boolean on) {
        inputControlsView.setHapticsOverride(on);
        if (!keep("orionHaptics", on ? "1" : "0")) preferences.edit().putBoolean("touchscreen_haptics_enabled", on).apply();
    }

    @Override
    public void setPerformanceMode(boolean on) {
        inputControlsView.setPerformanceMode(on);
        if (!keep("orionTouchPerformance", on ? "1" : "0"))
            preferences.edit().putBoolean("touch_controls_performance_mode", on).apply();
    }

    @Override
    public void setFloatingSticks(boolean on) {
        if (!keep("dynamicJoysticks", on ? "1" : "0")) preferences.edit().putBoolean("dynamic_joysticks", on).apply();
        inputControlsView.setDynamicJoysticksOverride(on);
    }

    @Override
    public void setTouchMouse(boolean on) {
        xServer.setMouseDisabled(!on);
        keep("orionTouchMouse", on ? "1" : "0");
    }

    @Override
    public void setRelativeMouse(boolean on) {
        isRelativeMouseMovement = on;
        xServer.setRelativeMouseMovement(on);
        keep("relativeMouse", on ? "1" : "0");
    }

    @Override
    public void editControls() {
        if (pureDisplayX) return; // controls are not drawn in Pure DisplayX, so there is no visible layout to edit
        ControlsProfile current = inputControlsView.getProfile();
        if (current == null || inputControlsView.isEditMode()) return;
        // over the running game, with the controls it is played with
        com.orion.emu.LiveControlsEditor.show(this, (FrameLayout) findViewById(R.id.FLXServerDisplay), inputControlsView, current, () -> {});
    }

    @Override
    public boolean getStretched() {
        return stretched;
    }

    @Override
    public void setStretched(boolean on) {
        if (on == stretched) return;
        stretched = on;
        xServerView.toggleFullscreen();
        touchpadView.toggleFullscreen();
        if (!restoringLook) keep("fullscreenStretched", on ? "1" : "0");
    }

    @Override
    public float getZoom() {
        return xServerView.getMagnifierZoom();
    }

    @Override
    public void setZoom(float zoom) {
        // Pure DisplayX scans the frame out as it is, so the zoom view stays at 1x there
        if (pureDisplayX) zoom = 1f;
        xServerView.setMagnifierZoom(zoom);
        if (!restoringLook) keep("orionZoom", String.valueOf(zoom));
    }

    private String colorPreset = "off";
    private int colorStrength = ColorPresets.DEFAULT_STRENGTH;
    private int fpsLimit = 0;
    private int fpsLimitChoice = 60;
    private String displayBackend = "egl"; // "egl" or "displayx"
    private boolean pureDisplayX;
    private String pureDisplayXSetting = "0"; // the stored switch, "1" for on
    private int upscaler = 3;
    private int nisSharpness = 25;
    private int fsrSharpness = 20;
    private int gsrSharpness = 100;
    private int upscaleQuality = 0;
    private boolean autoSharpen = true;
    private com.orion.emu.ingame.FrameGenSettings frameGen = new com.orion.emu.ingame.FrameGenSettings(false, 0, 4, 60, false);

    /** Takes the colour and frame rate the game was left with, and shows them. */
    private void restoreLook() {
        if (shortcut != null) {
            String[] color = shortcut.getExtra("orionColor").split(":");
            if (color.length == 2) {
                colorPreset = color[0];
                try { colorStrength = Integer.parseInt(color[1]); } catch (NumberFormatException ignored) {}
            }
            try {
                String[] fg = shortcut.getExtra("orionFg").split(":");
                if (fg.length >= 5) {
                    frameGen = new com.orion.emu.ingame.FrameGenSettings(fg[0].equals("1"), Integer.parseInt(fg[1]), Integer.parseInt(fg[2]), Integer.parseInt(fg[3]), fg[4].equals("1"), fg.length > 5 ? Integer.parseInt(fg[5]) : 0, fg.length > 6 && fg[6].equals("1"));
                }
            } catch (NumberFormatException ignored) {}
            try {
                String[] frames = shortcut.getExtra("orionFps").split(":");
                if (frames.length == 2) {
                    fpsLimit = Integer.parseInt(frames[0]);
                    fpsLimitChoice = Integer.parseInt(frames[1]);
                }
            } catch (NumberFormatException ignored) {}
            try {
                powerPreset = Integer.parseInt(shortcut.getExtra("orionPower"));
            } catch (NumberFormatException ignored) {}
            try {
                String[] up = shortcut.getExtra("orionUpscaler").split(":");
                if (up.length >= 2) {
                    upscaler = Math.max(0, Math.min(4, Integer.parseInt(up[0])));
                    nisSharpness = Math.max(0, Math.min(100, Integer.parseInt(up[1])));
                    if (up.length >= 3) fsrSharpness = Math.max(0, Math.min(100, Integer.parseInt(up[2])));
                    if (up.length >= 4) gsrSharpness = Math.max(50, Math.min(150, Integer.parseInt(up[3])));
                    if (up.length >= 5) autoSharpen = !up[4].equals("0");
                    if (up.length >= 6) upscaleQuality = Math.max(0, Math.min(2, Integer.parseInt(up[5])));
                }
            } catch (RuntimeException ignored) {}
        }
        // Pure DisplayX: the HUD FPS meter, frame generation and upscalers stay off, so frames can scan out directly
        pureDisplayX = "displayx".equals(displayBackend) && "1".equals(pureDisplayXSetting);
        if (inputControlsView != null) inputControlsView.setDrawHidden(pureDisplayX);
        if (pureDisplayX) {
            frameGen = new com.orion.emu.ingame.FrameGenSettings(false, frameGen.getMode(), frameGen.getMultiplier(), frameGen.getTarget(), frameGen.getQuality(), frameGen.getCost(), frameGen.getForce());
        }
        showColor();
        showUpscaler();
        xServerView.nativeSetDisplayX("displayx".equals(displayBackend));
        xServerView.nativeSetDisplayXScanout(pureDisplayX);
        xServerView.nativeSetPureDisplayX(pureDisplayX);
        String presentMode = graphicsDriverConfig.get("presentMode");
        if (presentMode == null || presentMode.isEmpty()) presentMode = "mailbox";
        xServerView.nativeSetPresentMode(presentMode);
        nativeRegisterDisplayXFrameCallback();
        xServer.setFpsLimit(fpsLimit);
        xServerView.nativeSetDisplayXFpsLimit(fpsLimit);
        if (BuildConfig.DEBUG && getIntent().hasExtra("orion_fg")) {   // for testing from adb: "enabled:mode:multiplier:target:quality[:cost[:force]]"
            String[] fg = getIntent().getStringExtra("orion_fg").split(":");
            try {
                frameGen = new com.orion.emu.ingame.FrameGenSettings(fg[0].equals("1"), Integer.parseInt(fg[1]), Integer.parseInt(fg[2]), Integer.parseInt(fg[3]), fg[4].equals("1"), fg.length > 5 ? Integer.parseInt(fg[5]) : 0, fg.length > 6 && fg[6].equals("1"));
            } catch (RuntimeException ignored) {}
        }
        if (BuildConfig.DEBUG && getIntent().hasExtra("orion_fps")) {   // for testing from adb: the frame rate limit
            fpsLimit = getIntent().getIntExtra("orion_fps", 0);
            if (fpsLimit > 0) fpsLimitChoice = fpsLimit;
            xServer.setFpsLimit(fpsLimit);
        }
        showFrameGen();
        if (BuildConfig.DEBUG && getIntent().hasExtra("orion_test_fps")) xServerView.nativeSetTestSource(getIntent().getIntExtra("orion_test_fps", 0), getIntent().getIntExtra("orion_test_pattern", 0));
    }

    private void showFrameGen() {
        if (frameGen.getEnabled()) askForFastestMode();
        else restorePreferredDisplayMode();
        xServerView.nativeSetFrameGen(frameGen.getEnabled(), frameGen.getMode(), frameGen.getMultiplier(), frameGen.getTarget(), frameGen.getQuality(), frameGen.getCost(), frameGen.getForce());
    }

    private void showColor() {
        // Pure DisplayX shows the guest's buffers as they are, so colour grading stays off there
        xServerView.nativeSetColorGrade(pureDisplayX ? null : ColorPresets.INSTANCE.values(colorPreset, colorStrength));
    }

    private void showUpscaler() {
        xServerView.nativeSetUpscaler(pureDisplayX ? 3 : upscaler, nisSharpness / 100f, fsrSharpness / 100f, gsrSharpness / 100f, autoSharpen, upscaleQuality);
    }

    @Override
    public boolean getPureDisplayX() {
        return pureDisplayX;
    }

    @Override
    public void setHudFpsShown(boolean shown) {
        // Pure DisplayX scans frames out whatever the HUD shows; below it the FPS meter keeps them drawn, since only the
        // drawn path counts them.
        xServerView.nativeSetDisplayXScanout("displayx".equals(displayBackend) && (pureDisplayX || !shown));
        // The HUD's frame counter sees the renderer's swaps; in Pure DisplayX the scanned presents are counted instead
        xServerView.nativeSetHudFpsFromDisplayX(pureDisplayX);
    }

    private void keepLook() {
        if (shortcut == null) return;
        shortcut.putExtra("orionColor", colorPreset + ":" + colorStrength);
        shortcut.putExtra("orionFps", fpsLimit + ":" + fpsLimitChoice);
        shortcut.putExtra("orionPower", String.valueOf(powerPreset));
        shortcut.putExtra("orionUpscaler", upscaler + ":" + nisSharpness + ":" + fsrSharpness + ":" + gsrSharpness + ":" + (autoSharpen ? "1" : "0") + ":" + upscaleQuality);
        shortcut.putExtra("orionFg", (frameGen.getEnabled() ? "1" : "0") + ":" + frameGen.getMode() + ":" + frameGen.getMultiplier() + ":" + frameGen.getTarget() + ":" + (frameGen.getQuality() ? "1" : "0") + ":" + frameGen.getCost() + ":" + (frameGen.getForce() ? "1" : "0"));
        shortcut.saveData();
    }

    @Override
    public String getColorPreset() {
        return colorPreset;
    }

    @Override
    public void setColorPreset(String preset) {
        colorPreset = preset;
        showColor();
        keepLook();
    }

    @Override
    public int getColorStrength() {
        return colorStrength;
    }

    @Override
    public void setColorStrength(int strength) {
        colorStrength = strength;
        showColor();
        keepLook();
    }

    @Override
    public int getUpscaler() {
        return upscaler;
    }

    @Override
    public void setUpscaler(int kind) {
        upscaler = Math.max(0, Math.min(4, kind));
        showUpscaler();
        keepLook();
    }

    @Override
    public int getNisSharpness() {
        return nisSharpness;
    }

    @Override
    public void setNisSharpness(int sharpness) {
        nisSharpness = Math.max(0, Math.min(100, sharpness));
        showUpscaler();
        keepLook();
    }

    @Override
    public int getFsrSharpness() {
        return fsrSharpness;
    }

    @Override
    public void setFsrSharpness(int sharpness) {
        fsrSharpness = Math.max(0, Math.min(100, sharpness));
        showUpscaler();
        keepLook();
    }

    @Override
    public int getGsrSharpness() {
        return gsrSharpness;
    }

    @Override
    public int getUpscaleQuality() { return upscaleQuality; }

    @Override
    public void setUpscaleQuality(int quality) {
        upscaleQuality = Math.max(0, Math.min(2, quality));
        showUpscaler();
        keepLook();
    }

    @Override
    public void showUpscalerQuality(int quality) {
        setUpscaleQuality(quality);
    }

    @Override
    public void setGsrSharpness(int sharpness) {
        gsrSharpness = Math.max(50, Math.min(150, sharpness));
        showUpscaler();
        keepLook();
    }

    @Override
    public boolean getAutoSharpen() {
        return autoSharpen;
    }

    @Override
    public void setAutoSharpen(boolean on) {
        autoSharpen = on;
        showUpscaler();
        keepLook();
    }

    @Override
    public int getFpsLimit() {
        return fpsLimit;
    }

    private com.orion.emu.library.VulkanWrappers.Wrapper vulkanWrapper;
    private PowerGoal powerGoal;
    private int powerPreset = -1;

    @Override
    public PowerGoal getPower() {
        if (powerGoal == null) powerGoal = new PowerGoal(this, new PowerGoal.Host() {
            @Override public void hold(int framesPerSecond) {
                int held = framesPerSecond < 0 ? fpsLimit : framesPerSecond;
                xServer.setFpsLimit(held);
                xServerView.nativeSetDisplayXFpsLimit(held);
            }
            @Override public int getLimit() { return fpsLimit; }
            @Override public void setLimit(int framesPerSecond) { keepFpsLimit(framesPerSecond); }
            @Override public int getPreset() { return powerPreset; }
            @Override public void setPreset(int preset) { powerPreset = preset; keepLook(); }
        });
        return powerGoal;
    }

    @Override
    public void setFpsLimit(int framesPerSecond) {
        if (powerGoal != null) powerGoal.playerChoseLimit();      // a limit the player chose stands over the goal's steps
        powerPreset = -1;
        keepFpsLimit(framesPerSecond);
    }

    private void keepFpsLimit(int framesPerSecond) {
        fpsLimit = framesPerSecond;
        if (framesPerSecond > 0) fpsLimitChoice = framesPerSecond;
        xServer.setFpsLimit(fpsLimit);
        xServerView.nativeSetDisplayXFpsLimit(fpsLimit);
        keepLook();
    }

    @Override
    public int getFpsLimitChoice() {
        return fpsLimitChoice;
    }

    @Override
    public void chooseFpsLimit(int framesPerSecond) {
        fpsLimitChoice = framesPerSecond;
        if (fpsLimit > 0) fpsLimit = framesPerSecond;
        xServer.setFpsLimit(fpsLimit);
        xServerView.nativeSetDisplayXFpsLimit(fpsLimit);
        keepLook();
    }

    @Override
    public com.orion.emu.ingame.FrameGenSettings getFrameGen() {
        return frameGen;
    }

    @Override
    public void setFrameGen(com.orion.emu.ingame.FrameGenSettings settings) {
        frameGen = pureDisplayX && settings.getEnabled()
                ? new com.orion.emu.ingame.FrameGenSettings(false, settings.getMode(), settings.getMultiplier(), settings.getTarget(), settings.getQuality(), settings.getCost(), settings.getForce())
                : settings;
        showFrameGen();
        keepLook();
        String fgLabel = settings == null || !settings.getEnabled()
                ? "Off"
                : "on (mode=" + settings.getMode() + ", x" + settings.getMultiplier() + ")";
        com.orion.emu.library.DiagnosticsStore.INSTANCE.updateFeatures(
                this, java.util.Collections.singletonMap("frameGen", fgLabel)
        );
    }

    @Override
    public com.orion.emu.ingame.FrameGenStats frameGenStats() {
        float[] v = xServerView.nativeFrameGenStats();
        return new com.orion.emu.ingame.FrameGenStats((int) v[0], v[1], v[2], v[3], v[4], (int) v[5]);
    }

    @Override
    public String frameGenReason() {
        return xServerView.nativeFrameGenReason();
    }

    @Override
    public boolean getPaused() {
        return isPaused;
    }

    @Override
    public void setPaused(boolean paused) {
        if (paused == isPaused) return;
        isPaused = paused;
        if (paused) {
            xServerView.onPause();
            ProcessHelper.pauseAllWineProcesses();
        } else {
            ProcessHelper.resumeAllWineProcesses();
            xServerView.onResume();
        }
    }

    @Override
    public void showKeyboard() {
        // with a controller in use the pad's own keyboard answers, and its keys go to the game as pressed keys
        if (Pad.INSTANCE.getActive() && layer != null) layer.showPadKeyboard();
        else AppUtils.showKeyboard(this);
    }

    @Override
    public void enterPictureInPicture() {
        enterPictureInPictureMode();
    }

    @Override
    public boolean getRecording() {
        return gameRecorder != null && gameRecorder.isRecording();
    }

    @Override
    public void toggleRecording() {
        if (xServerView == null) return;
        if (gameRecorder == null) {
            GameRecorder.AudioTap tap = pulseAudioComponent != null
                    ? pulseAudioComponent
                    : new DirectAudioTap(new File(imageFs.getTmpDir(), "orion_audio_tap.sock"));
            gameRecorder = new GameRecorder(this, xServerView, tap, layer.getHud());
        }
        final GameRecorder recorder = gameRecorder;
        if (recorder.isRecording()) {
            recorder.stop(() -> layer.notice("Recording", "Saved to Movies/Orion"));
            if (recordingBadge != null) recordingBadge.refresh();
        } else if (recorder.isStopping()) {
            layer.notice("Recording", "Still saving the last recording");
        } else {
            final RecordingSettings settings = RecordingSettings.load(androidx.preference.PreferenceManager.getDefaultSharedPreferences(this));
            // starting waits for the render thread: not on the UI thread
            new Thread(() -> {
                boolean ok = recorder.start(settings);
                runOnUiThread(() -> {
                    if (recordingBadge != null) recordingBadge.refresh();
                    if (!ok) {
                        layer.notice("Recording", "Could not start recording");
                    } else if (recorder.hasAudio()) {
                        layer.notice("Recording", "Started");
                    } else if (recorder.getAudioError().isEmpty()) {
                        layer.notice("Recording", "Started without sound");
                    } else if (!isFinishing() && !isDestroyed()) {
                        layer.notice("Recording", "Started without sound: " + recorder.getAudioError());
                    }
                });
            }, "GameRecorder-start").start();
        }
    }

    @Override
    public boolean getRecordingPaused() {
        return gameRecorder != null && gameRecorder.isPaused();
    }

    @Override
    public long getRecordingElapsedMs() {
        return gameRecorder != null ? gameRecorder.getElapsedMs() : 0L;
    }

    @Override
    public void toggleRecordingPause() {
        if (gameRecorder == null || !gameRecorder.isRecording()) return;
        gameRecorder.setPaused(!gameRecorder.isPaused());
        if (recordingBadge != null) recordingBadge.refresh();
    }

    @Override
    public void takeScreenshot() {
        if (xServerView == null) return;
        // waits for the render thread: not on the UI thread
        new Thread(() -> {
            boolean ok = Screenshot.save(this, xServerView);
            if (layer != null) {
                layer.notice("Screenshot", ok ? "Saved to Pictures/Orion" : "Could not take a screenshot");
            } else {
                runOnUiThread(() -> showToast(this, ok ? "Screenshot saved to Pictures/Orion" : "Could not take a screenshot"));
            }
        }, "Screenshot").start();
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPictureInPicture, Configuration newConfig) {
        super.onPictureInPictureModeChanged(inPictureInPicture, newConfig);
        layer.getHud().setAlpha(inPictureInPicture ? 0f : 1f);
        if (recordingBadge != null) recordingBadge.setSuppressed(inPictureInPicture);
        // the touch buttons keep their full-screen places, so in the small window they are not drawn
        if (inputControlsView != null) inputControlsView.setAlpha(inPictureInPicture ? 0f : 1f);
    }

    private final Object processesLock = new Object();
    private boolean processesListing = false;
    private boolean processesDelivered = false;
    private final Runnable processesWatchdog = () -> {
        synchronized (processesLock) {
            processesListing = false;
        }
    };

    @Override
    public void watchProcesses(ProcessListener listener) {
        if (listener == null) {
            winHandler.setOnGetProcessInfoListener(null);
            synchronized (processesLock) {
                processesListing = false;
            }
            handler.removeCallbacks(processesWatchdog);
            return;
        }
        ArrayList<ProcessInfo> collected = new ArrayList<>();
        winHandler.setOnGetProcessInfoListener((index, count, info) -> {
            synchronized (collected) {
                synchronized (processesLock) {
                    if (index == 0) {
                        // a new listing always starts collected from empty: without the clear, listings
                        // appended to each other and the Task Manager filled with duplicates of every process
                        collected.clear();
                        processesListing = true;
                        handler.removeCallbacks(processesWatchdog);
                        handler.postDelayed(processesWatchdog, 3000);
                    }
                    // Wine reports the packed numbering under a synced topology; show the host cores picked
                    if (count > 0 && info != null) collected.add(new ProcessInfo(info.pid, info.name, info.memoryUsage, toHostMask(info.affinityMask), info.wow64Process));
                    if (count == 0 || index == count - 1) {
                        processesListing = false;
                        handler.removeCallbacks(processesWatchdog);
                        // one entry per pid, however the packets interleaved
                        java.util.LinkedHashMap<Integer, ProcessInfo> byPid = new java.util.LinkedHashMap<>();
                        for (ProcessInfo entry : collected) byPid.putIfAbsent(entry.pid, entry);
                        ArrayList<ProcessInfo> whole = new ArrayList<>(byPid.values());
                        // an empty answer before Wine has ever replied means the query failed, not "no processes":
                        // keep the page in its asking state instead of flashing an empty list
                        if (whole.isEmpty() && !processesDelivered) return;
                        processesDelivered = true;
                        runOnUiThread(() -> listener.found(whole));
                    }
                }
            }
        });
    }

    @Override
    public void refreshProcesses() {
        synchronized (processesLock) {
            if (processesListing) return;
        }
        winHandler.listProcesses();
    }

    @Override
    public void bringToFront(ProcessInfo process) {
        winHandler.bringToFront(process.name);
    }

    @Override
    public void stopProcess(ProcessInfo process) {
        winHandler.killProcess(process.name);
        // a guest that ignores the polite kill (hung game, or its name truncated to 32 bytes in the list so
        // the guest-side match missed) still dies: 1.5s later its host processes, found by exe name in
        // /proc, are SIGKILLed - guest pids from the list are not host pids and cannot be killed directly
        String name = process.name;
        handler.postDelayed(() -> ProcessHelper.killWineProcessByName(name), 1500);
    }

    @Override
    public void setAffinity(ProcessInfo process, int mask) {
        // mask is in host cores (as the Task Manager shows them); Wine wants its packed numbering when synced
        int guest = toGuestMask(mask);
        if (guest == 0) return;
        winHandler.setProcessAffinity(process.pid, guest);
    }

    @Override
    public void run(String command) {
        winHandler.exec(command);
    }

    /** A DisplayX frame was handed to the renderer: feed the HUD's frame counter like a window update. */
    public void onDisplayXFrame(int windowId) {
        if (layer == null) return;
        layer.getFrames().property(windowId, "_MESA_DRV");
        layer.getFrames().updated(windowId);
    }

    private native void nativeRegisterDisplayXFrameCallback();

    @Override
    public void menuOpened() {
        menuUp = true;
        // the touchpad and the controls hide the pointer; the menu needs one to click with
        inputControlsView.setPointerIcon(null);
        touchpadView.setPointerIcon(null);
        applyFrameGenPause();
        if (inputControlsView != null) inputControlsView.releaseHeld();
        if (touchpadView != null) touchpadView.releaseGestures();
        if (winHandler != null) winHandler.releaseControllers();
        if (touchpadView != null) touchpadView.releasePointerCapture();
    }

    @Override
    public void menuClosed() {
        menuUp = false;
        applyFrameGenPause();
        // back to the hidden pointer the touchpad and the controls use
        inputControlsView.setPointerIcon(PointerIcon.load(getResources(), R.drawable.hidden_pointer_arrow));
        touchpadView.setPointerIcon(PointerIcon.load(getResources(), R.drawable.hidden_pointer_arrow));
        if (touchpadView != null) {
            touchpadView.requestFocus();
            if (cursorLock) touchpadView.requestPointerCapture();
            virtualCursorX = Float.NaN;
            virtualCursorY = Float.NaN;
        }
    }

    @Override
    public void taskManagerOpen(boolean open) {
        // a frozen game shows frozen processes: the task manager is only honest about a running game
        if (open && isPaused) setPaused(false);
    }

    @Override
    public void leave() {
        layer.closeMenu();
        exit();
    }

    /** What the performance display says about who draws the game. */
    private void describeForHud() {
        String api;
        // the build for ARM64EC containers is the same release
        if (DXMLPolicy.isDxml(dxwrapper)) api = "DXML " + dxwrapperConfig.get("dxmlVersion").replace("-arm64ec", "");
        else if (dxwrapper.contains("dxvk")) api = "DXVK " + dxwrapperConfig.get("version").replace("-arm64ec", "");
        else api = "WineD3D";
        String vkd3d = dxwrapperConfig.get("vkd3dVersion");
        String directDraw = dxwrapperConfig.get("ddrawrapper");
        com.orion.emu.hud.GraphicsInUse.Layers layers = new com.orion.emu.hud.GraphicsInUse.Layers(api,
                vkd3d.isEmpty() || vkd3d.equals("None") ? null : "VKD3D-Proton " + vkd3d,
                directDraw.isEmpty() || directDraw.equals("none") ? null : directDraw);
        String gpu = GPUInformation.getRenderer(null, this);
        String size = xServer.screenInfo.width + " × " + xServer.screenInfo.height;
        runOnUiThread(() -> {
            layer.getHud().setLayers(layers);
            layer.getHud().setScaling(() -> xServerView != null ? xServerView.nativeFilterState() : 0);
            layer.getHud().setFrameGen(() -> xServerView != null ? xServerView.nativeFrameGenStats() : new float[6]);
            layer.getHud().setGpu(gpu != null ? gpu : "");
            layer.getHud().setResolution(size);
        });
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) menuChord.forget();

        if (touchpadView == null) return;
        if (hasFocus && cursorLock && !layer.getMenuOpen())
            touchpadView.requestPointerCapture();
        else if (!hasFocus)
            touchpadView.releasePointerCapture();
    }

    /** Lays the DisplayX layer and its manifest into the system files, for the Vulkan loader to find. */
    private void stageDisplayXLayer() {
        try {
            File root = imageFs.getRootDir();
            File libDir = new File(root, "usr/lib");
            libDir.mkdirs();
            File lib = new File(libDir, "libdisplayx_layer.so");
            try (java.io.InputStream in = new FileInputStream(new File(getApplicationInfo().nativeLibraryDir, "libdisplayx_layer.so"))) {
                Files.copy(in, lib.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            File jsonDir = new File(root, "usr/share/vulkan/explicit_layer.d");
            jsonDir.mkdirs();
            String json = "{\"file_format_version\":\"1.0.0\",\"layer\":{\"name\":\"VK_LAYER_DISPLAYX_display_x\",\"type\":\"GLOBAL\",\"library_path\":\"" + lib.getAbsolutePath() + "\",\"api_version\":\"1.0.0\",\"implementation_version\":\"1\",\"description\":\"DisplayX, an implementation of Xlib/Xcb wsi for Android\",\"functions\":{\"vkGetInstanceProcAddr\":\"DisplayX_GetInstanceProcAddr\",\"vkGetDeviceProcAddr\":\"DisplayX_GetDeviceProcAddr\"},\"instance_extensions\":[{\"name\":\"VK_KHR_xcb_surface\",\"spec_version\":\"6\"},{\"name\":\"VK_KHR_xlib_surface\",\"spec_version\":\"6\"}]}}";
            Files.write(new File(jsonDir, "displayx_layer.json").toPath(), json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.e("XServerDisplayActivity", "Could not lay in the DisplayX layer", e);
        }
    }

    private void setupWineSystemFiles() {
        String imgVersion = String.valueOf(imageFs.getVersion());
        boolean containerDataChanged = false;

        if (!container.getExtra("imgVersion").equals(imgVersion)) {
            applyGeneralPatches(container);
            container.putExtra("imgVersion", imgVersion);
            containerDataChanged = true;
        }

        if ("displayx".equals(displayBackend)) {
            stageDisplayXLayer();
            envVars.put("VK_INSTANCE_LAYERS", "VK_LAYER_DISPLAYX_display_x");
            envVars.put("VK_LAYER_PATH", new File(imageFs.getRootDir(), "usr/share/vulkan/explicit_layer.d").getAbsolutePath());
            // Pipetto's fix from Ludashi: offer only RGBA formats, so DXVK never negotiates a BGRA
            // swapchain whose buffer a Mali EGL import can hand back with red and blue swapped
            envVars.put("DISPLAYX_SURFACE_FORMAT", "rgba8");
            String presentMode = graphicsDriverConfig.get("presentMode");
            if (presentMode != null && presentMode.contains("immediate")) envVars.put("DISPLAYX_PRESENT_MODE", "immediate");
            else if (presentMode != null && presentMode.contains("relaxed")) envVars.put("DISPLAYX_PRESENT_MODE", "relaxed");
            else if (presentMode != null && presentMode.contains("fifo")) envVars.put("DISPLAYX_PRESENT_MODE", "fifo");
            else if (presentMode != null && presentMode.contains("mailbox")) envVars.put("DISPLAYX_PRESENT_MODE", "mailbox");
            else envVars.remove("DISPLAYX_PRESENT_MODE");
        }

        String dxwrapper = this.dxwrapper;

        if (DXMLPolicy.isDxml(dxwrapper)) {
            String dxmlWrapper = "dxml-" + DXMLPolicy.versionFor(this, dxwrapperConfig.get("dxmlVersion", DefaultVersion.DXML), wineInfo.isArm64EC());
            // DXML runs with passthrough on, which VKD3D cannot use: it is never paired with DXML (Direct3D 12 comes with our own DX12 later). Wine's own d3d12 stays in place.
            String vkd3dWrapper = "vkd3d-None";
            String ddrawrapper = dxwrapperConfig.get("ddrawrapper", Container.DEFAULT_DDRAWRAPPER);
            dxwrapper = dxmlWrapper + ";" + vkd3dWrapper + ";" + ddrawrapper;
        } else if (dxwrapper.contains("dxvk")) {
            String dxvkWrapper = "dxvk-" + dxwrapperConfig.get("version");
            // a game or container saved before these existed has no such entry: the defaults stand in
            String vkd3dVersion = dxwrapperConfig.get("vkd3dVersion");
            String vkd3dWrapper = "vkd3d-" + (vkd3dVersion.isEmpty() ? DefaultVersion.VKD3D : vkd3dVersion);
            String ddrawrapper = dxwrapperConfig.get("ddrawrapper", Container.DEFAULT_DDRAWRAPPER);
            dxwrapper = dxvkWrapper + ";" + vkd3dWrapper + ";" + ddrawrapper;
        }

        // "applied" is only written once every pack it names was there: an earlier version wrote it after a pack that was not on the phone
        // (VKD3D-Proton) had failed to unpack, and then never tried again
        boolean wrapperVerified = "1".equals(container.getExtra("dxwrapperVerified"));
        if (!dxwrapper.equals(container.getExtra("dxwrapper")) || !wrapperVerified) {
            extractDXWrapperFiles(dxwrapper);
            container.putExtra("dxwrapper", dxwrapper);
            container.putExtra("dxwrapperVerified", shortcut == null || com.orion.emu.library.OptionalPacks.INSTANCE.missing(this, shortcut).isEmpty() ? "1" : "0");
            containerDataChanged = true;
        }

        String wincomponents = shortcut != null ? shortcut.getExtra("wincomponents", container.getWinComponents()) : container.getWinComponents();
        if (!wincomponents.equals(container.getExtra("wincomponents"))) {
            extractWinComponentFiles();
            container.putExtra("wincomponents", wincomponents);
            containerDataChanged = true;
        }

        KeyValueSet components = new KeyValueSet(wincomponents);
        if (components.get("builtinDecoder").contains("ffmpeg")) envVars.put("WINE_USE_DMO", "1");
        if (components.get("softwareDecoding").contains("1")) envVars.put("WINE_DO_NOT_CREATE_DXGI_DEVICE_MANAGER", "1");
        if (dxwrapper.endsWith(";cnc-ddraw")) envVars.put("CNC_DDRAW_CONFIG_FILE", "C:\\windows\\syswow64\\ddraw.ini");

        String desktopTheme = container.getDesktopTheme();
        if (!(desktopTheme+","+xServer.screenInfo).equals(container.getExtra("desktopTheme"))) {
            WineThemeManager.apply(this, new WineThemeManager.ThemeInfo(desktopTheme), xServer.screenInfo);
            container.putExtra("desktopTheme", desktopTheme+","+xServer.screenInfo);
            containerDataChanged = true;
        }

        WineStartMenuCreator.create(this, container);
        WineUtils.createDosdevicesSymlinks(container);

        if (shortcut != null)
            startupSelection = shortcut.getExtra("startupSelection", String.valueOf(container.getStartupSelection()));
        else
            startupSelection = String.valueOf(container.getStartupSelection());

        // ":i3" marks containers whose services were set up with winebus/winehid always starting (older ones had them off or on demand)
        String servicesMark = startupSelection + ":i3";
        if (!servicesMark.equals(container.getExtra("startupSelection"))) {
            WineUtils.changeServicesStatus(container, Byte.parseByte(startupSelection));
            WineUtils.setWinebusOptions(container);
            container.putExtra("startupSelection", servicesMark);
            containerDataChanged = true;
        }
        
        // Pads reach Wine through libfakeinput (XInput + DInput); just make sure DInput isn't hidden
        WineUtils.setJoystickRegistryKeys(container, true, false);

        // DLL overrides the user set: the container's prefix-wide, a game's own for its executable only
        try {
            WineUtils.applyDllOverrides(container, shortcut, container.getDllOverrides(),
                    shortcut != null ? shortcut.getExtra("dllOverrides", "") : "",
                    shortcut != null ? shortcut.getExecutable() : null);
        } catch (Exception e) {
            Log.e("XServerDisplayActivity", "Could not apply DLL overrides", e);
        }

        if (containerDataChanged) container.saveData();
    }

    private void setupXEnvironment() throws PackageManager.NameNotFoundException {

        // Set environment variables
        envVars.put("LC_ALL", lc_all);
        envVars.put("WINEPREFIX", imageFs.wineprefix);

        boolean enableWineDebug = preferences.getBoolean("enable_wine_debug", false);
        String wineDebugChannels = preferences.getString("wine_debug_channels", com.orion.emu.core.OrionPaths.DEFAULT_WINE_DEBUG_CHANNELS);
        // with the Wine log off, only its errors are kept: they cost nothing and are what a crash report needs
        envVars.put("WINEDEBUG", enableWineDebug && !wineDebugChannels.isEmpty()
                ? "+" + wineDebugChannels.replace(",", ",+")
                : (crashReports ? "err+all" : "-all")
        );

        // Clear any temporary directory
        String rootPath = imageFs.getRootDir().getPath();
        FileUtils.clear(imageFs.getTmpDir());


        guestProgramLauncherComponent = new GuestProgramLauncherComponent(
                contentsManager,
                contentsManager.getProfileByEntryName(container.getWineVersion()),
                shortcut
        );

        // Additional container checks and environment configuration
        if (container != null) {
            // services.exe is never killed: it starts winedevice, which hosts winebus and every gamepad
            guestProgramLauncherComponent.setContainer(this.container);
            guestProgramLauncherComponent.setWineInfo(this.wineInfo);

            String guestExecutable = "wine " + runAsAdminPrefix() + "explorer /desktop=shell," + xServer.screenInfo + " " + getWineStartCommand();

            guestProgramLauncherComponent.setGuestExecutable(guestExecutable);

            // set by the present mode, if it asked for one
            String frameImages = envVars.get("WRAPPER_MAX_IMAGE_COUNT");

            envVars.putAll(container.getEnvVars());

            if (shortcut != null) envVars.putAll(shortcut.getExtra("envVars"));

            // every container carries WRAPPER_MAX_IMAGE_COUNT=0 ("no limit"); that must not undo the Immediate present mode
            if (!frameImages.isEmpty() && envVars.get("WRAPPER_MAX_IMAGE_COUNT").equals("0")) envVars.put("WRAPPER_MAX_IMAGE_COUNT", frameImages);
            // after the card's own variables, which must not point the dock elsewhere
            if (SteamPlay.appOf(shortcut) != null) new SteamPlay(this).configure(envVars, shortcut, steamArguments);
            guestProgramLauncherComponent.setDisplayConfig(this.displayConfig);

            String syncMode = com.orion.emu.core.WineSync.resolve(
                    container.getExtra(com.orion.emu.core.WineSync.KEY, ""),
                    shortcut != null ? shortcut.getExtra(com.orion.emu.core.WineSync.KEY, "") : "",
                    container.getEnvVars(),
                    shortcut != null ? shortcut.getExtra("envVars", "") : ""
            );
            com.orion.emu.core.WineSync.apply(envVars, syncMode);
            java.util.Map<String, String> syncUpdate = new java.util.LinkedHashMap<>();
            syncUpdate.put("syncMode", syncMode);
            syncUpdate.put("audioDriver", audioDriver);
            com.orion.emu.library.DiagnosticsStore.INSTANCE.updateFeatures(this, syncUpdate);

            ArrayList<String> bindingPaths = new ArrayList<>();
            for (String[] drive : container.drivesIterator()) {
                bindingPaths.add(drive[1]);
            }

            guestProgramLauncherComponent.setBindingPaths(bindingPaths.toArray(new String[0]));

            guestProgramLauncherComponent.setBox64Preset(
                    shortcut != null
                            ? shortcut.getExtra("box64Preset", container.getBox64Preset())
                            : container.getBox64Preset()
            );

            guestProgramLauncherComponent.setFEXCorePreset(
                    shortcut != null
                            ? shortcut.getExtra("fexcorePreset", container.getFEXCorePreset())
                            : container.getFEXCorePreset()
            );
        }

        // Merge overrideEnvVars if present
        if (overrideEnvVars != null) {
            envVars.putAll(overrideEnvVars);
            overrideEnvVars.clear(); // Clear overrideEnvVars as per smali logic
        }

        // Sync CPU topology (Bannerlator): after every env source is merged, a WINE_CPU_TOPOLOGY in the
        // user's own env vars wins; otherwise Windows is told only the picked cores exist.
        {
            String sync = shortcut != null ? shortcut.getExtra("syncCpuTopology") : null;
            if (sync == null || sync.isEmpty()) sync = container.getExtra("syncCpuTopology");
            String topology = "1".equals(sync) ? cpuTopologyValue(taskAffinityMask & 0xFFFF) : "";
            if (!topology.isEmpty() && !envVars.has("WINE_CPU_TOPOLOGY")) {
                envVars.put("WINE_CPU_TOPOLOGY", topology);
                // Wine numbers these cores 0..n-1 from here on; remember the host core behind each number
                int picked = taskAffinityMask & 0xFFFF;
                int[] hostCores = new int[Integer.bitCount(picked)];
                for (int i = 0, at = 0; i < 16; i++) {
                    if ((picked & (1 << i)) != 0) hostCores[at++] = i;
                }
                topologyHostCores = hostCores;
            }
        }

        // Create our overall XEnvironment with various components
        environment = new XEnvironment(this, imageFs);
        environment.addComponent(
                new SysVSharedMemoryComponent(
                        xServer,
                        UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.SYSVSHM_SERVER_PATH)
                )
        );
        environment.addComponent(
                new XServerComponent(
                        xServer,
                        UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.XSERVER_PATH)
                )
        );

        // Audio driver logic
        com.orion.emu.library.AudioConfigKt.seedAudioPrefsFromEnv(this, audioDriver, envVars.toString());
        boolean micEnabled = isMicrophoneEnabledForLaunch(envVars.toString()) && MicrophoneComponent.allowed(this);
        if (audioDriver.equals("alsa")) {
            environment.addComponent(new ALSAComponent(this, imageFs));
        } else if (audioDriver.equals("pulseaudio")) {
            envVars.put("PULSE_SERVER", rootPath + UnixSocketConfig.PULSE_SERVER_PATH);
            if (!envVars.has("PULSE_LATENCY_MSEC")) {
                int lat = com.orion.emu.library.AudioConfigKt.loadAudioConfig(this, "pulseaudio").getLatencyMsec();
                if (lat > 0) envVars.put("PULSE_LATENCY_MSEC", String.valueOf(lat));
            }
            File micPipe = micEnabled ? new File(getFilesDir(), "pulseaudio/microphone.pipe") : null;
            if (micPipe != null) micPipe.delete();
            File pulseLog = new File(getFilesDir(), "pulseaudio/pulse.log");
            pulseLog.delete();
            if (!noLogging) {
                com.orion.emu.library.DiagnosticsStore.INSTANCE.updatePaths(this, null, pulseLog.getAbsolutePath(), null);
            }
            PulseAudioComponent pulseAudio = new PulseAudioComponent(
                    UnixSocketConfig.createSocket(rootPath, UnixSocketConfig.PULSE_SERVER_PATH),
                    this,
                    envVars,
                    micPipe
            );
            environment.addComponent(pulseAudio);
            pulseAudioComponent = pulseAudio;
            if (micPipe != null) environment.addComponent(new MicrophoneComponent(micPipe, pulseAudio::isRecorded));
            uiHandler().post(this::registerAudioRouteWatcher);
        } else if (audioDriver.equals("directaudio")) {
            com.orion.emu.core.DirectAudioSupport.installDriver(this, container.getWineVersion());
            java.util.Map<String, String> daEnv = com.orion.emu.library.AudioConfigKt.buildDirectAudioLaunchEnv(
                    this, new File(getFilesDir(), "banner_audio_directaudio.rt"));
            for (java.util.Map.Entry<String, String> entry : daEnv.entrySet()) {
                envVars.put(entry.getKey(), entry.getValue());
            }
            if (micEnabled) {
                envVars.put(com.orion.emu.core.DirectAudioSupport.MIC_ENV_KEY, "1");
            } else {
                envVars.remove(com.orion.emu.core.DirectAudioSupport.MIC_ENV_KEY);
            }
        }

        // Pass final envVars to the launcher
        guestProgramLauncherComponent.setDebugCapture(debugCapture);
        guestProgramLauncherComponent.setEnvVars(envVars);
        gameStartedAt = System.currentTimeMillis();
        guestProgramLauncherComponent.setTerminationCallback((status) -> {
            if (!storageLost && trackedStorageRoot != null
                    && !StorageVolumes.isStorageMounted(getApplicationContext(), trackedGameProgram, trackedStorageRoot)) {
                handleStorageRemoved();
                return;
            }
            if (storageLost) return;
            // a program that ended by itself and not because the player closed the game
            long ranMs = System.currentTimeMillis() - gameStartedAt;
            com.orion.emu.library.Reports.INSTANCE.gameEnded(getApplicationContext(), status, ranMs, closing || noLogging);
            if (!diagFinished) {
                diagFinished = true;
                com.orion.emu.library.DiagnosticsStore.INSTANCE.finishSession(getApplicationContext(), status, ranMs, closing);
            }
            exit();
        });

        // Add RamBooster before the launcher so pre-launch trims start right alongside container startup
        environment.addComponent(new RamBoosterComponent(container, shortcut, layer));
        environment.addComponent(guestProgramLauncherComponent);

        // Start all environment components (XServer, Audio, etc.)
        environment.startEnvironmentComponents();

        if (SteamPlay.appOf(shortcut) != null) {
            steamWatch = new SteamLaunchWatch(container, status -> { layer.launchStatus(status); return kotlin.Unit.INSTANCE; },
                    failure -> { steamFailed(failure); return kotlin.Unit.INSTANCE; },
                    () -> { exit(); return kotlin.Unit.INSTANCE; });
            steamWatch.start();
            final int app = SteamPlay.appOf(shortcut);
            achievementWatch = new com.orion.emu.ingame.AchievementWatch(this, app, (unlocked, picture) -> { layer.achieved(app, unlocked, picture); return kotlin.Unit.INSTANCE; });
            achievementWatch.start();
        }

        // Start the WinHandler
        winHandler.start();

        startPerformanceBooster();

        if (wineRequestHandler != null) wineRequestHandler.start();

        // Reset dxwrapper config
        dxwrapperConfig = null;
        
    }

    private void createWrapperScript(String path, String content) {
        File scriptFile = new File(path);
        FileUtils.writeString(scriptFile, content);
        scriptFile.setExecutable(true);
    }

    private void setupUI() {
        pureDisplayX = "displayx".equals(displayBackend) && "1".equals(pureDisplayXSetting);
        FrameLayout rootView = findViewById(R.id.FLXServerDisplay);
        xServerView = new XServerView(this, xServer, pureDisplayX);
        xServerView.setCursorVisible(false);
        // how much enlarging gains depends on the display's shape, which a turn of the phone changes
        xServerView.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                try (XLock lock = xServer.lock(XServer.Lockable.WINDOW_MANAGER)) {
                    followGameArea(0);
                }
            }
        });

        if (shortcut != null) {
            xServerView.setUnviewableWMClass("explorer.exe");
        }
        
        xServer.setXServerView(xServerView);

        rootView.addView(xServerView);

        globalCursorSpeed = preferences.getFloat("cursor_speed", 1.0f);
        touchpadView = new TouchpadView(this, xServer, timeoutHandler, hideControlsRunnable);
        touchpadView.setSensitivity(globalCursorSpeed);
        touchpadView.setFourFingersTapCallback(() -> layer.openMenu());
        touchpadView.setKeyboardTapCallback(this::showKeyboard);
        View.OnCapturedPointerListener capturedPointerListener = new View.OnCapturedPointerListener() {
        	@Override
            public boolean onCapturedPointer(View view, MotionEvent event) {
            	handleCapturedPointer(event);
                return true;
            }
        };
        touchpadView.setOnCapturedPointerListener(cursorLock ? capturedPointerListener : null);
        touchpadView.setFocusable(true);
        touchpadView.setFocusableInTouchMode(true);
        rootView.addView(touchpadView);

        inputControlsView = new InputControlsView(this, timeoutHandler, hideControlsRunnable);
        inputControlsView.setOverlayOpacity(preferences.getFloat("overlay_opacity", InputControlsView.DEFAULT_OVERLAY_OPACITY));
        inputControlsView.setTouchpadView(touchpadView);
        inputControlsView.setXServer(xServer);
        inputControlsView.setVisibility(View.GONE);
        // Pure DisplayX scans the game's buffer straight out, so the renderer never draws: the controls stay touchable,
        // but this view draws nothing and no overlay is sent to the renderer.
        inputControlsView.setDrawHidden(pureDisplayX);
        // the controls are shown by the renderer, over the game, in the pass that draws it: as a layer of the window they cost the game GPU time
        if (!pureDisplayX) inputControlsView.setOverlay(new ControlsOverlay(inputControlsView, xServerView));
        rootView.addView(inputControlsView);


        rootView.addView(layer.getHud());
        layer.startHud();
        recordingBadge = new RecordingBadge(this, this);
        rootView.addView(recordingBadge, new FrameLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT));

        // a game without a choice of its own has its container's
        String ownStretch = shortcut != null ? shortcut.getExtra("fullscreenStretched") : "";
        boolean shouldStretch = ownStretch.isEmpty() ? container != null && container.isFullscreenStretched() : ownStretch.equals("1");

        if (shouldStretch) {
            // Toggle fullscreen mode based on the final decision
            restoringLook = true;
            setStretched(true);
            restoringLook = false;
        }
        restoreLook();

        if (shortcut != null) {
            String controlsProfile = shortcut.getExtra("controlsProfile");
            if (!controlsProfile.isEmpty() && !controlsProfile.equals(TouchscreenGestures.CHOICE)) {
                ControlsProfile profile = inputControlsManager.getProfile(Integer.parseInt(controlsProfile));
                if (profile != null) showInputControls(profile);
            }

            String simTouchScreen = shortcut.getExtra("simTouchScreen");
            touchpadView.setSimTouchScreen(simTouchScreen.equals("1"));

            // Games start with relative mouse on unless the shortcut turns it off
            isRelativeMouseMovement = !shortcut.getExtra("relativeMouse", "1").equals("0");
            xServer.setRelativeMouseMovement(isRelativeMouseMovement);

            String dynamicJoysticks = shortcut.getExtra("dynamicJoysticks", "");
            if (inputControlsView != null && !dynamicJoysticks.isEmpty()) inputControlsView.setDynamicJoysticksOverride(dynamicJoysticks.equals("1"));
            restoreMenuChoices();
        }

        AppUtils.observeSoftKeyboardVisibility(findViewById(R.id.GameRoot), xServerView::setScreenOffsetYRelativeToCursor);
    }



    private ActivityResultLauncher<Intent> controlsEditorActivityResultLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (editInputControlsCallback != null) {
                    editInputControlsCallback.run();
                    editInputControlsCallback = null;
                }
            }
    );

    private String parseShortcutNameFromDesktopFile(File desktopFile) {
        String shortcutName = "";
        if (desktopFile.exists()) {
            try (BufferedReader reader = new BufferedReader(new FileReader(desktopFile))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("Name=")) {
                        shortcutName = line.split("=")[1].trim();
                        break;
                    }
                }
            } catch (IOException e) {
                Log.e("XServerDisplayActivity", "Error reading shortcut name from .desktop file", e);
            }
        }
        return shortcutName;
    }

    private void startTouchscreenTimeout() {
        boolean isTimeoutEnabled = autoHideControls();

        if (isTimeoutEnabled) {
            // Show controls initially and set up touch event listeners
            inputControlsView.setVisibility(View.VISIBLE);
            Log.d("XServerDisplayActivity", "Timeout is enabled, setting up timeout logic.");

            // Attach the OnTouchListener to reset the timeout on touch events
            touchpadView.setOnTouchListener((v, event) -> {
                int action = event.getAction();
                if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                    // Reset the timeout on any touch event
                    //Log.d("XServerDisplayActivity", "Touch detected, resetting timeout.");

                    // Keep the controls visible
                    inputControlsView.setVisibility(View.VISIBLE);

                    // Remove any pending hide callbacks and reset the timeout
                    timeoutHandler.removeCallbacks(hideControlsRunnable);
                    timeoutHandler.postDelayed(hideControlsRunnable, 5000); // Reset timeout
                }

                return false; // Allow the touch event to propagate
            });

            // Reset the timeout when the controls are initially displayed
            timeoutHandler.removeCallbacks(hideControlsRunnable);
            timeoutHandler.postDelayed(hideControlsRunnable, 5000); // Hide after 5 seconds of inactivity
        } else {
            // If timeout is disabled, keep the controls always visible
            Log.d("XServerDisplayActivity", "Timeout is disabled, controls will stay visible.");

            inputControlsView.setVisibility(View.VISIBLE); // Ensure controls are visible
            timeoutHandler.removeCallbacks(hideControlsRunnable); // Remove any existing hide callbacks
            touchpadView.setOnTouchListener(null); // Remove the touch listener
        }
    }

    private void showInputControls(ControlsProfile profile) {
        inputControlsView.requestFocus();
        inputControlsView.setProfile(profile);

        touchpadView.setSensitivity(profile.getCursorSpeed() * globalCursorSpeed);
        touchpadView.setPointerButtonRightEnabled(false);

        startTouchscreenTimeout();
        inputControlsView.invalidate();
    }

    private void hideInputControls() {
        inputControlsView.setShowTouchscreenControls(true);
        timeoutHandler.removeCallbacks(hideControlsRunnable);
        touchpadView.setOnTouchListener(null);
        inputControlsView.setVisibility(View.GONE);
        inputControlsView.setProfile(null);

        touchpadView.setSensitivity(globalCursorSpeed);
        touchpadView.setPointerButtonLeftEnabled(true);
        touchpadView.setPointerButtonRightEnabled(true);

        inputControlsView.invalidate();
    }

    /** MESA_VK_WSI_DEBUG holds comma-separated flags, so each caller adds its own instead of replacing the others. */
    private void addWsiDebugFlag(String flag) {
        String current = envVars.has("MESA_VK_WSI_DEBUG") ? envVars.get("MESA_VK_WSI_DEBUG") : "";
        envVars.put("MESA_VK_WSI_DEBUG", current.isEmpty() ? flag : current + "," + flag);
    }

    private void extractGraphicsDriverFiles() {
        String adrenoToolsDriverId = BundledTurnip.current(graphicsDriverConfig.get("version"), this);

        Log.d("GraphicsDriverExtraction", "Adrenotools DriverID: " + adrenoToolsDriverId);

        File rootDir = imageFs.getRootDir();

        if (DXMLPolicy.isDxml(dxwrapper)) {
            DXMLConfig.setEnvVars(this, dxwrapperConfig, envVars);
        } else if (dxwrapper.contains("dxvk")) {
            DXVKConfig.setEnvVars(this, dxwrapperConfig, envVars);
            String version = dxwrapperConfig.get("version");
            if (version.equals("1.11.1-sarek")) {
                Log.d("GraphicsDriverExtraction", "Disabling Wrapper PATCH_OPCONSTCOMP SPIR-V pass");
                envVars.put("WRAPPER_NO_PATCH_OPCONSTCOMP", "1");
            }
        }
        else {
            WineD3DConfig.setEnvVars(this, dxwrapperConfig, envVars);
        }

        // Software display: Mesa presents through PutImage / MIT-SHM instead of DRI3.
        if (xServer.isSoftwareDisplay()) addWsiDebugFlag("sw");

        envVars.put("VK_ICD_FILENAMES", imageFs.getShareDir() + "/vulkan/icd.d/wrapper_icd.aarch64.json");
        envVars.put("MESA_LOADER_DRIVER_OVERRIDE", "zink");

        // the wrapper, the layers and the BCn layer are unpacked at a container's first start, and again whenever a
        // newer version of one was downloaded since
        if (!firstTimeBoot) com.orion.emu.library.AppliedPacks.adopt(this, rootDir);
        for (String pack : com.orion.emu.library.AppliedPacks.AT_START) {
            if (!com.orion.emu.core.Packs.exists(this, pack)) continue;
            if (firstTimeBoot || com.orion.emu.library.AppliedPacks.outdated(this, rootDir, pack)) {
                Log.d("XServerDisplayActivity", (firstTimeBoot ? "First time container boot" : "Newer pack") + ", unpacking " + pack);
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, pack, rootDir);
                com.orion.emu.library.AppliedPacks.mark(this, rootDir, pack);
            }
        }

        // the wrapper of this container goes in the shared system if another one is there
        vulkanWrapper = com.orion.emu.library.VulkanWrappers.of(graphicsDriverConfig, DXMLPolicy.isDxml(dxwrapper));
        Log.i("GraphicsDriverExtraction", "Vulkan wrapper: " + vulkanWrapper.getId());
        try {
            com.orion.emu.library.VulkanWrappers.apply(this, rootDir, vulkanWrapper);
        } catch (java.io.IOException e) {
            Log.e("GraphicsDriverExtraction", "Could not set up the " + vulkanWrapper.getTitle() + " wrapper", e);
        }

        if (!"System".equals(adrenoToolsDriverId)) {
            AdrenotoolsManager adrenotoolsManager = new AdrenotoolsManager(this);
            adrenotoolsManager.setDriverById(envVars, imageFs, adrenoToolsDriverId);
        }

        String vulkanVersion = graphicsDriverConfig.get("vulkanVersion");
        String[] driverVersion = GPUInformation.getVulkanVersion(adrenoToolsDriverId, this).split("\\.");
        // an added driver that cannot be asked leaves the patch version to the phone's own
        if (driverVersion.length < 3) driverVersion = GPUInformation.getVulkanVersion("System", this).split("\\.");
        vulkanVersion = vulkanVersion + "." + (driverVersion.length < 3 ? "0" : driverVersion[2]);
        envVars.put("WRAPPER_VK_VERSION", vulkanVersion);

        String blacklistedExtensions = graphicsDriverConfig.get("blacklistedExtensions");
        envVars.put("WRAPPER_EXTENSION_BLACKLIST", blacklistedExtensions);

        String gpuName = graphicsDriverConfig.get("gpuName");
        String dxvkVersion = dxwrapperConfig.get("version");
        if (!gpuName.equals("Device") && !(dxwrapper.contains("dxvk") && dxvkVersion.equals("1.11.1-sarek"))) {
            envVars.put("WRAPPER_DEVICE_NAME", gpuName);
            envVars.put("WRAPPER_DEVICE_ID", WineD3DConfig.getDeviceIdFromGPUName(this, gpuName));
            envVars.put("WRAPPER_VENDOR_ID", WineD3DConfig.getVendorIdFromGPUName(this, gpuName));
        }

        String maxDeviceMemory = graphicsDriverConfig.get("maxDeviceMemory");
        if (maxDeviceMemory != null && Integer.parseInt(maxDeviceMemory) > 0)
            envVars.put("WRAPPER_VMEM_MAX_SIZE", maxDeviceMemory);
        
        String presentMode = graphicsDriverConfig.get("presentMode");
        if (presentMode.contains("immediate")) {
            envVars.put("WRAPPER_MAX_IMAGE_COUNT", "1");
        }
        // the setting's "relaxed" is Mesa's fifo_relaxed
        envVars.put("MESA_VK_WSI_PRESENT_MODE", "relaxed".equals(presentMode) ? "fifo_relaxed" : presentMode);

        String resourceType = graphicsDriverConfig.get("resourceType");
        envVars.put("WRAPPER_RESOURCE_TYPE", resourceType);

        String syncFrame = graphicsDriverConfig.get("syncFrame");
        if (syncFrame.equals("1"))
            addWsiDebugFlag("forcesync");

        // The wrapper's software path never reports a frame as shown: a game allowed to wait for that stops at its first.
        String disablePresentWait = xServer.isSoftwareDisplay() ? "1" : graphicsDriverConfig.get("disablePresentWait");
        envVars.put("WRAPPER_DISABLE_PRESENT_WAIT", disablePresentWait);

        // Passthrough: the wrapper reports the GPU driver as it is (for the DXML translator).
        if ("1".equals(graphicsDriverConfig.get("passthrough")))
            envVars.put("WRAPPER_PASSTHROUGH", "1");

        String bcnEmulation = bcnConfig.get("bcnEmulation");
        // The BCn layer is on for auto and full, except on Qualcomm GPUs.
        boolean bcnLayerOn = (bcnEmulation.equals("auto") || bcnEmulation.equals("full")) && GPUInformation.getVendorID(null, null) != 0x5143;
        if (bcnLayerOn) {
            envVars.put("ENABLE_BCN_COMPUTE", "1");
            envVars.put("BCN_COMPUTE_AUTO", bcnEmulation.equals("auto") ? "1" : "0");
            envVars.put("BCN_NATIVE_DIRECT", bcnConfig.get("directTranscode"));
            envVars.put("BCN_KEEP_RAW", bcnConfig.get("keepRawBlocks"));
            // Low-memory mode: level 1-4 (0 = off). The ASTC 12x12 flat-colour storage rides on it.
            String lowMem = bcnConfig.get("lowMem");
            if (lowMem != null && !lowMem.isEmpty() && !lowMem.equals("0")) {
                envVars.put("BCN_LOWMEM", lowMem);
                envVars.put("BCN_LOWMEM_ASTC12", bcnConfig.get("lowMemAstc12"));
            }
        }
        if (bcnLayerOn) {
            // The layer advertises and converts BC itself (it answers every format query), so the wrapper stays out of it.
            envVars.put("WRAPPER_EMULATE_BCN", "0");
        }
        else {
            switch (bcnEmulation) {
                case "auto" -> envVars.put("WRAPPER_EMULATE_BCN", "3");
                case "full" -> envVars.put("WRAPPER_EMULATE_BCN", "2");
                case "none" -> envVars.put("WRAPPER_EMULATE_BCN", "0");
                default -> envVars.put("WRAPPER_EMULATE_BCN", "1");
            }
        }

        envVars.put("WRAPPER_USE_BCN_CACHE", bcnConfig.get("bcnEmulationCache"));
        com.orion.emu.library.VulkanWrappers.adapt(vulkanWrapper, graphicsDriverConfig, envVars, bcnEmulation, bcnLayerOn);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        // a finger puts the controller aside, so the keyboard asked for is the system's again
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            Pad.INSTANCE.setActive(false);
            Pad.INSTANCE.resetStick();
        }
        return super.dispatchTouchEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        // while the menu is up, sticks and wheels move through it
        if (layer != null && layer.getMenuOpen()) {
            if (Pad.INSTANCE.stick(event, () -> layer.getMenuOpen() && hasWindowFocus(), key -> {
                dispatchKeyEvent(key);
                return kotlin.Unit.INSTANCE;
            })) return true;
            return super.dispatchGenericMotionEvent(event);
        }

        if (inputControlsView != null && (event.isFromSource(android.view.InputDevice.SOURCE_MOUSE) || isPadPushed(event))) inputControlsView.onExternalInput();

        boolean handledByWinHandler = false;
        boolean handledByTouchpadView = false;

        // Let winHandler process the event if available
        if (winHandler != null) {
            handledByWinHandler = winHandler.onGenericMotionEvent(event);
            if (handledByWinHandler) {
                //Log.d("XServerDisplayActivity", "Event handled by winHandler");
            }
        }

        // Let touchpadView process the event if available
        if (touchpadView != null) {
            handledByTouchpadView = touchpadView.onExternalMouseEvent(event);
            if (handledByTouchpadView) {
                //Log.d("XServerDisplayActivity", "Event handled by touchpadView");
            }
        }

        // the super call only matters for what is left over; a handled move skips it, and the
        // work it does for nothing showed up in heavy games
        if (handledByWinHandler || handledByTouchpadView) return true;
        return super.dispatchGenericMotionEvent(event);
    }


    private static final int[] PAD_AXES = {
            MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ,
            MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y };

    /** A stick, trigger or hat of a game controller pushed well off its rest: used on purpose, not the drift of a pad that lies still. */
    private static boolean isPadPushed(MotionEvent event) {
        if (!event.isFromSource(android.view.InputDevice.SOURCE_JOYSTICK) || event.isFromSource(android.view.InputDevice.SOURCE_MOUSE)) return false;
        for (int axis : PAD_AXES) if (Math.abs(event.getAxisValue(axis)) > 0.6f) return true;
        return false;
    }

    private static final int RECAPTURE_DELAY_MS = 10000; // 10 seconds

    private final com.orion.emu.ingame.MenuChord menuChord = new com.orion.emu.ingame.MenuChord(() -> {
        if (layer.getMenuOpen()) layer.closeMenu();
        else if (menuByController()) onBackPressed();
    });

    /** Whether a controller's buttons may open the in-game menu; closing it, and the touch and phone ways in, are not affected. */
    private boolean menuByController() {
        return preferences.getBoolean("menu_by_controller", true);
    }

    /** A keyboard that is plugged or paired, not the phone's own on-screen one. */
    private static boolean isPhysicalKeyboard(KeyEvent event) {
        android.view.InputDevice device = event.getDevice();
        return device != null && !device.isVirtual() && device.getKeyboardType() == android.view.InputDevice.KEYBOARD_TYPE_ALPHABETIC;
    }

    /** Whether a key comes from a game controller, whatever the system makes of the device (some count as virtual or as keyboards). */
    private static boolean isPadKey(KeyEvent event) {
        int source = event.getSource();
        return (source & android.view.InputDevice.SOURCE_GAMEPAD) == android.view.InputDevice.SOURCE_GAMEPAD
                || (source & android.view.InputDevice.SOURCE_JOYSTICK) == android.view.InputDevice.SOURCE_JOYSTICK
                || ExternalController.isGameController(event.getDevice());
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {

        boolean fromPad = isPadKey(event);
        boolean menuUp = layer.getMenuOpen();
        if (inputControlsView != null && event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0 && (fromPad || isPhysicalKeyboard(event)))
            inputControlsView.onExternalInput();
        if (!fromPad || menuUp || menuByController()) menuChord.watch(event);

        // Android makes a Back of an unused controller button (B, mostly) and of Esc: that is the game's to use, never a wish for the menu
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && (event.getFlags() & KeyEvent.FLAG_FALLBACK) != 0) return true;

        // Handle the PlayStation or Xbox Home button and Controller Back button to open the drawer
        boolean isBackFromController = event.getKeyCode() == KeyEvent.KEYCODE_BACK;
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_MODE || event.getKeyCode() == KeyEvent.KEYCODE_HOME || isBackFromController) {
                if (!fromPad || menuUp || menuByController()) {
                    Log.i("GameMenu", "menu asked by " + KeyEvent.keyCodeToString(event.getKeyCode()) + ", source 0x" + Integer.toHexString(event.getSource()));
                    onBackPressed();
                    return true;
                }
            }
        }

        if (layer.getMenuOpen()) return layer.padKey(event) || super.dispatchKeyEvent(event);

        // Fallback to existing input handling
        return (!inputControlsView.onKeyEvent(event) && !winHandler.onKeyEvent(event) && xServer.keyboard.onKeyEvent(event)) ||
                (!ExternalController.isGameController(event.getDevice()) && super.dispatchKeyEvent(event));
    }

    public InputControlsView getInputControlsView() {
        return inputControlsView;
    }

    private static final String TAG = "DXWrapperExtraction";

    private void extractDXWrapperFiles(String dxwrapper) {
        final String[] dlls = {"d3d10.dll", "d3d10_1.dll", "d3d10core.dll", "d3d11.dll", "d3d12.dll", "d3d12core.dll", "d3d8.dll", "d3d9.dll", "dxgi.dll", "ddraw.dll", "d3dimm.dll"};

        File rootDir = imageFs.getRootDir();
        File windowsDir = new File(rootDir, ImageFs.WINEPREFIX + "/drive_c/windows");

        // DXML ("dxml-<version>;...") and DXVK ("dxvk-<version>;...") put their Direct3D 9, 10 and 11 DLLs in place, then both go on with VKD3D and DDraw
        final boolean dxml = dxwrapper.startsWith("dxml-");

        if (dxwrapper.contains("dxvk") || dxml) {
            Log.d(TAG, "Extracting " + (dxml ? "DXML" : "DXVK") + " wrapper files, version: " + dxwrapper);

            // split keeps empty parts: a setting that was never stored leaves its part empty, and must not take the others with it
            String[] wrapperParts = dxwrapper.split(";", -1);
            String dxvkWrapper = wrapperParts[0];
            String vkd3dWrapper = wrapperParts.length > 1 && !wrapperParts[1].isEmpty() ? wrapperParts[1] : "vkd3d-" + DefaultVersion.VKD3D;
            String ddrawrapper = wrapperParts.length > 2 && !wrapperParts[2].isEmpty() ? wrapperParts[2] : Container.DEFAULT_DDRAWRAPPER;

            // Direct3D 10 is d3d10core.dll for DXML and DXVK 2.x; d3d10.dll and d3d10_1.dll are Wine's own then (DXVK 1.x brings others, whose leftovers would not find our d3d10core)
            restoreOriginalDllFiles(new String[]{"d3d10.dll", "d3d10_1.dll"});

            ContentProfile dxvkProfile = contentsManager.getProfileByEntryName(dxvkWrapper);
            if (dxvkProfile != null) {
                Log.d(TAG, "Applying user-defined " + (dxml ? "DXML" : "DXVK") + " content profile: " + dxvkWrapper);
                contentsManager.applyContent(dxvkProfile);
            } else {
                Log.d(TAG, "Extracting bundled " + (dxml ? "DXML" : "DXVK") + " .tzst archive: " + dxvkWrapper);
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "dxwrapper/" + dxvkWrapper + ".tzst", windowsDir, onExtractFileListener);

                if (!dxml && compareVersion(dxvkWrapper, "2.4") < 0) {
                    Log.d(TAG, "Extracting d8vk as part of DXVK version " + dxvkWrapper);
                    TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "dxwrapper/d8vk-" + DefaultVersion.D8VK + ".tzst", windowsDir, onExtractFileListener);
                }
            }

            // Direct3D 8: d8vk turns it into Direct3D 9, which DXML then runs
            if (dxml) {
                Log.d(TAG, "Extracting d8vk for Direct3D 8 on DXML");
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "dxwrapper/d8vk-" + DefaultVersion.D8VK + ".tzst", windowsDir, onExtractFileListener);
            }

            if (vkd3dWrapper.contains("None")) {
                Log.d(TAG, "No VKD3D has been selected, restoring original d3d12");
                restoreOriginalDllFiles(new String[]{"d3d12.dll", "d3d12core.dll"});
            }
            else {
                ContentProfile vkd3dProfile = contentsManager.getProfileByEntryName(vkd3dWrapper);
                if (vkd3dProfile != null) {
                    Log.d(TAG, "Applying user-defined VKD3D content profile: " + vkd3dWrapper);
                    contentsManager.applyContent(vkd3dProfile);
                } else {
                    Log.d(TAG, "Extracting fallback VKD3D .tzst archive: " + vkd3dWrapper);
                    TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "dxwrapper/" + vkd3dWrapper + ".tzst", windowsDir, onExtractFileListener);
                }
            }

            Log.d(TAG, "Extracting nglide wrapper");
            TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "ddrawrapper/nglide.tzst", windowsDir, onExtractFileListener);
            
            ContentProfile d7vk = ddrawrapper.startsWith("d7vk-") ? contentsManager.find(ContentProfile.ContentType.CONTENT_TYPE_D7VK, ddrawrapper.substring(5)) : null;
            if (d7vk != null) {
                Log.d(TAG, "Applying the D7VK package " + ddrawrapper);
                contentsManager.applyContent(d7vk);
            }
            else if (ddrawrapper.contains("none") || ddrawrapper.startsWith("d7vk-")) {
                Log.d(TAG, "No DDRaw wrapper has been selected, restoring original ddraw files");
                restoreOriginalDllFiles(new String[]{ "ddraw.dll", "d3dimm.dll" });
            }
            else {
                Log.d(TAG, "Extracting ddrawrapper " + ddrawrapper);
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "ddrawrapper/" + ddrawrapper + ".tzst", windowsDir, onExtractFileListener);
            }

            Log.d(TAG, "Finished extraction of " + (dxml ? "DXML" : "DXVK") + " wrapper files, version: " + dxwrapper);
        } else if (dxwrapper.contains("wined3d")) {
            Log.d(TAG, "Restoring original DLL files for wined3d.");
            restoreOriginalDllFiles(dlls);
        }
    }

    private static int compareVersion(String varA, String varB) {
        int[] a = parseSemverLoose(varA);
        int[] b = parseSemverLoose(varB);

        if (a[0] != b[0]) return a[0] - b[0];
        if (a[1] != b[1]) return a[1] - b[1];
        return a[2] - b[2];
    }

    private static final Pattern SEMVER_LOOSE =
            Pattern.compile("(\\d+)\\.(\\d+)(?:\\.(\\d+))?");

    private static int[] parseSemverLoose(String s) {
        if (s == null) return new int[]{0, 0, 0};

        Matcher m = SEMVER_LOOSE.matcher(s);

        String g1 = null, g2 = null, g3 = null;
        while (m.find()) {
            g1 = m.group(1);
            g2 = m.group(2);
            g3 = m.group(3);
        }

        if (g1 == null || g2 == null) {
            return new int[]{0, 0, 0};
        }

        int major = safeParseInt(g1);
        int minor = safeParseInt(g2);
        int patch = safeParseInt(g3);
        return new int[]{major, minor, patch};
    }

    private static int safeParseInt(String s) {
        if (s == null || s.isEmpty()) return 0;
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }
    
    private void extractWinComponentFiles() {
        Log.d("XServerDisplayActivity", "Extracting WinComponents");
        File rootDir = imageFs.getRootDir();
        File windowsDir = new File(rootDir, ImageFs.WINEPREFIX+"/drive_c/windows");
        File systemRegFile = new File(rootDir, ImageFs.WINEPREFIX+"/system.reg");

        try {
            JSONObject wincomponentsJSONObject = new JSONObject(FileUtils.readString(this, "wincomponents/wincomponents.json"));
            ArrayList<String> dlls = new ArrayList<>();
            String wincomponents = shortcut != null ? shortcut.getExtra("wincomponents", container.getWinComponents()) : container.getWinComponents();

            KeyValueSet applied = new KeyValueSet(container.getExtra("wincomponents", Container.FALLBACK_WINCOMPONENTS));
            
            KeyValueSet wincomponentsSet = new KeyValueSet(wincomponents);

            for (String[] wincomponent : wincomponentsSet) {
                if (wincomponent[0].contains("builtinDecoder") || wincomponent[0].contains("softwareDecoding")) continue;
                if (wincomponent[1].equals(applied.get(wincomponent[0])) && !firstTimeBoot) continue;
                String identifier = wincomponent[0];
                boolean useNative = wincomponent[1].equals("1");

                if (useNative) {
                    TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "wincomponents/"+identifier+".tzst", windowsDir, onExtractFileListener);
                }
                else {
                    JSONArray dlnames = wincomponentsJSONObject.getJSONArray(identifier);
                    for (int i = 0; i < dlnames.length(); i++) {
                        String dlname = dlnames.getString(i);
                        dlls.add(!dlname.endsWith(".exe") ? dlname+".dll" : dlname);
                    }
                }
                Log.d("XServerDisplayActivity", "Setting wincomponent " + identifier + " to " + String.valueOf(useNative));
                WineUtils.overrideWinComponentDlls(this, container, identifier, useNative);
                WineUtils.setWinComponentRegistryKeys(systemRegFile, identifier, useNative, this);
            }

            if (!dlls.isEmpty()) restoreOriginalDllFiles(dlls.toArray(new String[0]));
        }
        catch (JSONException e) {}
    }

    private void restoreOriginalDllFiles(final String... dlls) {
        File rootDir = imageFs.getRootDir();
        File windowsDir = new File(rootDir, ImageFs.WINEPREFIX+"/drive_c/windows");
        File system32dlls = null;
        File syswow64dlls = null;

        if (wineInfo.isArm64EC())
            system32dlls = new File(imageFs.getWinePath() + "/lib/wine/aarch64-windows");
        else
            system32dlls = new File(imageFs.getWinePath() + "/lib/wine/x86_64-windows");

        syswow64dlls = new File(imageFs.getWinePath() + "/lib/wine/i386-windows");


        for (String dll : dlls) {
            File srcFile = new File(system32dlls, dll);
            File dstFile = new File(windowsDir, "system32/" + dll);
            FileUtils.copy(srcFile, dstFile);
            srcFile = new File(syswow64dlls, dll);
            dstFile = new File(windowsDir, "syswow64/" + dll);
            FileUtils.copy(srcFile, dstFile);
        }
   }

    /** "runadmin.exe " when this session is set to run as administrator, so that everything in it inherits elevation. */
    private String runAsAdminPrefix() {
        String enabled = container.getExtra("runAsAdmin", "0");
        if (shortcut != null) enabled = shortcut.getExtra("runAsAdmin", enabled);
        if (!enabled.equals("1")) return "";

        File launcher = new File(container.getRootDir(), ".wine/drive_c/windows/runadmin.exe");
        FileUtils.copy(this, "runadmin.exe", launcher);
        // without the launcher the session still starts, just not through it
        if (!launcher.isFile()) {
            Log.w("XServerDisplayActivity", "runadmin.exe is missing from the assets");
            return "";
        }
        return "runadmin.exe ";
    }

    private String getWineStartCommand() {
        // Initialize overrideEnvVars if not already done
        EnvVars envVars = getOverrideEnvVars();

        // Define default arguments
        String args = "";

        if (shortcut != null) {
            String execArgs = com.orion.emu.epic.EpicLaunch.extend(shortcut.file.getPath(), shortcut.getExtra("execArgs"));
            // an engine that takes a size on its command line starts at the one set here
            String sizeArgs = shortcut.getExtra("tellResolution", "1").equals("0") ? "" : GameEngine.launchArguments(
                    shortcut.path, container.getDrives() + "C:" + new File(container.getRootDir(), ".wine/drive_c").getPath(),
                    execArgs, xServer.screenInfo.reportedWidth, xServer.screenInfo.reportedHeight);
            execArgs = !execArgs.isEmpty() ? " " + execArgs : "";
            if (!sizeArgs.isEmpty()) {
                Log.i("XServerDisplayActivity", "Size arguments: " + sizeArgs);
                execArgs += " " + sizeArgs;
            }

            // a Steam game is started by Valve's client: the container runs the dock in its place
            String target = shortcut.path;
            if (SteamPlay.appOf(shortcut) != null) {
                steamArguments = execArgs.trim();
                execArgs = "";
                target = SteamPlay.HOST_PATH;
            }

            if (target.endsWith(".lnk")) {
                args += "\"" + target + "\"" + execArgs;
            } else {
                String exeDir = FileUtils.getDirname(target);
                String filename = FileUtils.getName(target);

                int dotIndex = filename.lastIndexOf(".");
                int spaceIndex = (dotIndex != -1) ? filename.indexOf(" ", dotIndex) : -1;

                if (spaceIndex != -1) {
                    execArgs = filename.substring(spaceIndex + 1) + execArgs;
                    filename = filename.substring(0, spaceIndex);
                }

                // a path without a folder (a broken shortcut) gets no /dir: Wine then reports the file it cannot find
                String dirArg = exeDir.isEmpty() ? "" : "/dir " + StringUtils.escapeDOSPath(exeDir) + " ";
                args += dirArg + "\"" + filename + "\"" + execArgs;
            }
        } else {
            // Append EXTRA_EXEC_ARGS from overrideEnvVars if it exists
            if (getIntent().getBooleanExtra("install_runtimes", false)) {
                // a session that only runs the installers of the runtimes chosen in the settings, then ends
                args += com.orion.emu.library.Runtimes.SESSION_COMMAND;
            } else if (envVars.has("EXTRA_EXEC_ARGS")) {
                args += " " + envVars.get("EXTRA_EXEC_ARGS");
                envVars.remove("EXTRA_EXEC_ARGS"); // Remove the key after use
            } else {
                args += "\"wfm.exe\"";
            }
        }
        // Construct the final command
        String command = "winhandler.exe " + args;

        return command;
    }

    private String getExecutable() {
        String filename = "";
        if (shortcut != null) {
            filename = FileUtils.getName(shortcut.path);
        }
        else
            filename = "wfm.exe";
        return filename;
    }


    public XServer getXServer() {
        return xServer;
    }

    public WinHandler getWinHandler() {
        return winHandler;
    }

    public XServerView getXServerView() {
        return xServerView;
    }

    public Container getContainer() {
        return container;
    }

    public void setDXWrapper(String dxwrapper) {
        this.dxwrapper = dxwrapper;
    }

    public EnvVars getOverrideEnvVars() {
        if (overrideEnvVars == null) {
            overrideEnvVars = new EnvVars();
        }
        return overrideEnvVars;
    }

    private void changeWineAudioDriver() {
        if (firstTimeBoot || !audioDriver.equals(container.getExtra("audioDriver"))) {
            File rootDir = imageFs.getRootDir();
            File userRegFile = new File(rootDir, ImageFs.WINEPREFIX+"/user.reg");
            try (WineRegistryEditor registryEditor = new WineRegistryEditor(userRegFile)) {
                if (audioDriver.equals("alsa")) {
                    registryEditor.setStringValue("Software\\Wine\\Drivers", "Audio", "alsa");
                }
                else if (audioDriver.equals("pulseaudio")) {
                    registryEditor.setStringValue("Software\\Wine\\Drivers", "Audio", "pulse");
                }
                else if (audioDriver.equals("directaudio")) {
                    registryEditor.setStringValue("Software\\Wine\\Drivers", "Audio", "directaudio");
                }
            }
            container.putExtra("audioDriver", audioDriver);
            container.saveData();
        }
    }

    private void applyGeneralPatches(Container container) {
        File rootDir = imageFs.getRootDir();
        TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, this, "container_pattern_common.tzst", rootDir);
        WineUtils.applySystemTweaks(this, wineInfo);
        container.putExtra("graphicsDriver", null);
        container.putExtra("desktopTheme", null);
    }

    private void assignTaskAffinity(Window window) {
        if (taskAffinityMask == 0 || taskAffinityMaskWoW64 == 0) return;
        int processId = window.getProcessId();
        String className = window.getClassName();

        if (processId > 0) {
            // Wine speaks the packed numbering when the topology is synced; the picks stay host cores here
            winHandler.assignAffinity(processId, toGuestMask(taskAffinityMask & 0xFFFF), toGuestMask(taskAffinityMaskWoW64 & 0xFFFF));
        }
        else if (!className.isEmpty()) {
            winHandler.setProcessAffinity(className, toGuestMask(taskAffinityMask & 0xFFFF));
        }
    }

    public String getScreenEffectProfile() {
        return screenEffectProfile;
    }

    public void setScreenEffectProfile(String screenEffectProfile) {
        this.screenEffectProfile = screenEffectProfile;
    }
    

}
