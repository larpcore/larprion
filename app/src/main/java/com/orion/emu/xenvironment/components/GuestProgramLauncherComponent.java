package com.orion.emu.xenvironment.components;

import java.util.Arrays;
import com.orion.emu.R;
import android.app.Service;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.os.Process;
import android.util.Log;

import androidx.preference.PreferenceManager;

import com.orion.emu.XServerDisplayActivity;
import com.orion.emu.box64.Box64Preset;
import com.orion.emu.box64.Box64PresetManager;
import com.orion.emu.container.Container;
import com.orion.emu.container.Shortcut;
import com.orion.emu.contents.ContentProfile;
import com.orion.emu.contents.ContentsManager;
import com.orion.emu.core.Callback;
import com.orion.emu.core.EnvVars;
import com.orion.emu.core.FileUtils;
import com.orion.emu.core.GPUInformation;
import com.orion.emu.core.KeyValueSet;
import com.orion.emu.core.ProcessHelper;
import com.orion.emu.core.TarCompressorUtils;
import com.orion.emu.core.WineInfo;
import com.orion.emu.fexcore.FEXCoreManager;
import com.orion.emu.fexcore.FEXCorePreset;
import com.orion.emu.fexcore.FEXCorePresetManager;
import com.orion.emu.xconnector.UnixSocketConfig;
import com.orion.emu.xenvironment.EnvironmentComponent;
import com.orion.emu.xenvironment.ImageFs;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;

public class GuestProgramLauncherComponent extends EnvironmentComponent {
    private String guestExecutable;
    private static int pid = -1;
    private String[] bindingPaths;
    private EnvVars envVars;
    private WineInfo wineInfo;
    private KeyValueSet displayConfig = null;
    private String box64Preset = Box64Preset.COMPATIBILITY;
    private String fexcorePreset = FEXCorePreset.INTERMEDIATE;
    private Callback<Integer> terminationCallback;
    private static final Object lock = new Object();
    private final ContentsManager contentsManager;
    private final ContentProfile wineProfile;
    private Container container;
    private final Shortcut shortcut;

    public static int getPid() {
        return pid;
    }

    public void setWineInfo(WineInfo wineInfo) {
        this.wineInfo = wineInfo;
    }
    public WineInfo getWineInfo() {
        return this.wineInfo;
    }
    
    public void setDisplayConfig(KeyValueSet displayConfig) {
        this.displayConfig = displayConfig;
    }

    public Container getContainer() { return this.container; }
    public void setContainer(Container container) { this.container = container; }

    private boolean debugCapture;
    public void setDebugCapture(boolean debugCapture) { this.debugCapture = debugCapture; }

    private void extractBox64Files() {
        ImageFs imageFs = environment.getImageFs();
        Context context = environment.getContext();

        // Fallback to default if the shared preference is not set or is empty
        String box64Version = container.getBox64Version();

        if (shortcut != null)
            box64Version = shortcut.getExtra("box64Version", shortcut.container.getBox64Version());

        Log.d("GuestProgramLauncherComponent", "box64Version: " + box64Version);

        File rootDir = imageFs.getRootDir();

        if (!box64Version.equals(container.getExtra("box64Version"))) {
            ContentProfile profile = contentsManager.getProfileByEntryName("box64-" + box64Version);
            if (profile != null)
                contentsManager.applyContent(profile);
            else
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context, "box64/box64-" + box64Version + ".tzst", rootDir);
            container.putExtra("box64Version", box64Version);
            container.saveData();
        }

        // Set execute permissions for box64 just in case
        File box64File = new File(rootDir, "/usr/bin/box64");
        if (box64File.exists()) {
            FileUtils.chmod(box64File, 0755);
        }
    }

    private void extractEmulatorsDlls() {;
        Context context = environment.getContext();
        File rootDir = environment.getImageFs().getRootDir();
        File system32dir = new File(rootDir + "/home/xuser/.wine/drive_c/windows/system32");
        boolean containerDataChanged = false;

        String wowbox64Version = container.getBox64Version();
        String fexcoreVersion = container.getFEXCoreVersion();
        String box64ecVersion = container.getBox64ECVersion() != null ? container.getBox64ECVersion() : "";

        if (shortcut != null) {
            wowbox64Version = shortcut.getExtra("box64Version", shortcut.container.getBox64Version());
            fexcoreVersion = shortcut.getExtra("fexcoreVersion", shortcut.container.getFEXCoreVersion());
            box64ecVersion = shortcut.getExtra("box64ecVersion", box64ecVersion);
        }

        Log.d("GuestProgramLauncherComponent", "box64Version in use: " + wowbox64Version);
        Log.d("GuestProgramLauncherComponent", "fexcoreVersion in use: " + fexcoreVersion);
        Log.d("GuestProgramLauncherComponent", "box64ecVersion in use: " + box64ecVersion);

        String prevBox64ec = container.getExtra("appliedBox64ecVersion", "");
        ContentProfile box64ecProfile = box64ecVersion.isEmpty() ? null : addedBox64EC(box64ecVersion);
        boolean box64ecChanged = !box64ecVersion.equals(prevBox64ec);
        if (box64ecProfile == null) {
            clearBox64ECUnixLibraries();
        }
        if (box64ecChanged && !prevBox64ec.isEmpty()) {
            ContentProfile prevProfile = addedBox64EC(prevBox64ec);
            if (prevProfile != null) contentsManager.removeAppliedContentFiles(prevProfile);
            clearBox64ECUnixLibraries();
            container.putExtra("fexcoreVersion", null);
            container.putExtra("box64Version", null);
            container.putExtra("appliedBox64ecVersion", null);
            containerDataChanged = true;
        }

        boolean wowExtracted = false;
        if (!wowbox64Version.equals(container.getExtra("box64Version"))) {
            ContentProfile profile = contentsManager.getProfileByEntryName("wowbox64-" + wowbox64Version);
            if (profile != null)
                contentsManager.applyContent(profile);
            else
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, environment.getContext(), "wowbox64/wowbox64-" + wowbox64Version + ".tzst", system32dir);
            container.putExtra("box64Version", wowbox64Version);
            containerDataChanged = true;
            wowExtracted = true;
        }

        ContentProfile fex = addedFex(fexcoreVersion);
        String fexInPlace = fex != null ? fexcoreVersion : fexcoreVersion + BUNDLED_FEX_BUILD;
        boolean fexExtracted = false;
        if (!fexInPlace.equals(container.getExtra("fexcoreVersion"))) {
            ContentProfile profile = fex;
            if (profile != null)
                contentsManager.applyContent(profile);
            else
                TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, environment.getContext(), "fexcore/fexcore-" + fexcoreVersion + ".tzst", system32dir);
            container.putExtra("fexcoreVersion", fexInPlace);
            containerDataChanged = true;
            fexExtracted = true;
        }
        placeFexUnixLibrary(fexcoreVersion);
        if (box64ecProfile != null && (box64ecChanged || wowExtracted || fexExtracted)) {
            contentsManager.applyContent(box64ecProfile);
            placeBox64ECUnixLibrary(box64ecProfile);
            container.putExtra("appliedBox64ecVersion", box64ecVersion);
            containerDataChanged = true;
        }
        if (containerDataChanged) container.saveData();
    }

    /** Raised whenever the package Orion brings under the same version name changes, so containers take it again. */
    private static final String BUNDLED_FEX_BUILD = "+1";

    /** The package a FEXCore choice means; null for a version Orion brings. */
    private ContentProfile addedFex(String version) {
        for (String own : environment.getContext().getResources().getStringArray(R.array.fexcore_version_entries))
            if (own.equals(version)) return null;
        return contentsManager.find(ContentProfile.ContentType.CONTENT_TYPE_FEXCORE, version);
    }

    private ContentProfile addedBox64EC(String version) {
        if (version == null || version.isEmpty()) return null;
        return contentsManager.find(ContentProfile.ContentType.CONTENT_TYPE_BOX64EC, version);
    }

    private static final String[] FEX_UNIX_LIBRARIES = {"libarm64ecfex.so", "libwow64fex.so", "libarm64ecfe.so", "libwow64fe.so"};

    private boolean hasFexUnixLibrary() {
        File folder = new File(environment.getImageFs().getLibDir(), "wine/aarch64-unix");
        File[] files = folder.listFiles();
        if (files != null) {
            for (File file : files)
                if (file.isFile() && file.getName().endsWith(".so")) return true;
        }
        return false;
    }

    private void clearBox64ECUnixLibraries() {
        File folder = new File(environment.getImageFs().getLibDir(), "wine/aarch64-unix");
        File[] files = folder.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file.isFile() && file.getName().endsWith(".so") && !Arrays.asList(FEX_UNIX_LIBRARIES).contains(file.getName())) {
                file.delete();
            }
        }
    }

    private void placeBox64ECUnixLibrary(ContentProfile profile) {
        clearBox64ECUnixLibraries();
        if (profile == null || profile.fileList == null) return;
        File folder = new File(environment.getImageFs().getLibDir(), "wine/aarch64-unix");
        for (ContentProfile.ContentFile file : profile.fileList) {
            String name = new File(file.target).getName();
            if (!name.endsWith(".so")) continue;
            File source = new File(ContentsManager.getInstallDir(environment.getContext(), profile), file.source);
            File target = new File(folder, name);
            if (source.isFile() && (folder.isDirectory() || folder.mkdirs()) && FileUtils.copy(source, target)) FileUtils.chmod(target, 0755);
        }
    }

    private String resolveBox64ECDllName(ContentProfile profile) {
        if (profile == null || profile.fileList == null) return null;
        for (ContentProfile.ContentFile file : profile.fileList) {
            String lower = file.target.toLowerCase();
            if (!lower.endsWith(".dll")) continue;
            String name = new File(file.target).getName();
            if (name.equalsIgnoreCase("wowbox64.dll") || name.equalsIgnoreCase("libwow64fex.dll")) continue;
            return name;
        }
        return null;
    }

    /**
     * Some FEXCore packages bring a native half, which Wine looks for in one folder shared by every container.
     * It has to hold the chosen version's, or nothing: another version's would be loaded beside these DLLs.
     */
    private void placeFexUnixLibrary(String version) {
        File folder = new File(environment.getImageFs().getLibDir(), "wine/aarch64-unix");
        for (String name : FEX_UNIX_LIBRARIES) new File(folder, name).delete();
        ContentProfile profile = addedFex(version);
        if (profile == null || profile.fileList == null) return;
        for (ContentProfile.ContentFile file : profile.fileList) {
            String name = new File(file.target).getName();
            if (!Arrays.asList(FEX_UNIX_LIBRARIES).contains(name)) continue;
            File source = new File(ContentsManager.getInstallDir(environment.getContext(), profile), file.source);
            File target = new File(folder, name);
            if (source.isFile() && (folder.isDirectory() || folder.mkdirs()) && FileUtils.copy(source, target)) FileUtils.chmod(target, 0755);
        }
    }

    public GuestProgramLauncherComponent(ContentsManager contentsManager, ContentProfile wineProfile, Shortcut shortcut) {
        this.contentsManager = contentsManager;
        this.wineProfile = wineProfile;
        this.shortcut = shortcut;
    }

    @Override
    public void start() {
        synchronized (lock) {
            if (wineInfo.isArm64EC())
                extractEmulatorsDlls();
            else
                extractBox64Files();
            pid = execGuestProgram();
        }
    }


    @Override
    public void stop() {
        synchronized (lock) {
            if (pid != -1) {
                Process.killProcess(pid);
                pid = -1;
            }
        }
    }

    public Callback<Integer> getTerminationCallback() {
        return terminationCallback;
    }

    public void setTerminationCallback(Callback<Integer> terminationCallback) {
        this.terminationCallback = terminationCallback;
    }

    public String getGuestExecutable() {
        return guestExecutable;
    }

    public void setGuestExecutable(String guestExecutable) {
        this.guestExecutable = guestExecutable;
    }

    public String[] getBindingPaths() {
        return bindingPaths;
    }

    public void setBindingPaths(String[] bindingPaths) {
        this.bindingPaths = bindingPaths;
    }

    public EnvVars getEnvVars() {
        return envVars;
    }

    public void setEnvVars(EnvVars envVars) {
        this.envVars = envVars;
    }

    public String getBox64Preset() {
        return box64Preset;
    }

    public void setBox64Preset(String box64Preset) {
        this.box64Preset = box64Preset;
    }

    public void setFEXCorePreset (String fexcorePreset) { this.fexcorePreset = fexcorePreset; }

    private int execGuestProgram() {
        Context context = environment.getContext();
        ImageFs imageFs = environment.getImageFs();
        File rootDir = imageFs.getRootDir();

        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context);
        boolean enableBox64Logs = preferences.getBoolean("enable_box64_logs", false);
        boolean openWithAndroidBrowser = preferences.getBoolean("open_with_android_browser", false);
        boolean shareAndroidClipboard = preferences.getBoolean("share_android_clipboard", false);

        if (openWithAndroidBrowser)
            envVars.put("WINE_OPEN_WITH_ANDROID_BROWSER", "1");
        if (shareAndroidClipboard) {
            envVars.put("WINE_FROM_ANDROID_CLIPBOARD", "1");
            envVars.put("WINE_TO_ANDROID_CLIPBOARD", "1");
        }

        EnvVars envVars = new EnvVars();

        addBox64EnvVars(envVars, enableBox64Logs);
        envVars.putAll(FEXCorePresetManager.getEnvVars(context, fexcorePreset));

        String renderer = GPUInformation.getRenderer(null, null);

        if (renderer.contains("Mali"))
            envVars.put("BOX64_MMAP32", "0");

        if (envVars.get("BOX64_MMAP32").equals("1") && !wineInfo.isArm64EC()) {
            Log.d("GuestProgramLauncherComponent", "Disabling map memory placed");
            envVars.put("WRAPPER_DISABLE_PLACED", "1");
        }

        // Setting up essential environment variables for Wine
        envVars.put("HOME", imageFs.home_path);
        envVars.put("USER", ImageFs.USER);
        envVars.put("TMPDIR", rootDir.getPath() + "/usr/tmp");
        envVars.put("XDG_DATA_DIRS", rootDir.getPath() + "/usr/share");
        envVars.put("LD_LIBRARY_PATH", rootDir.getPath() + "/usr/lib" + ":" + "/system/lib64");
        // not every Wine looks in the shared folder for a FEXCore Unix library by itself: it is told to when one is there
        if (hasFexUnixLibrary()) {
            String path = new File(imageFs.getLibDir(), "wine").getPath();
            String given = envVars.get("WINEDLLPATH");
            envVars.put("WINEDLLPATH", given.isEmpty() ? path : given + ":" + path);
        }
        envVars.put("XDG_CONFIG_DIRS", rootDir.getPath() + "/usr/etc/xdg");
        envVars.put("GST_PLUGIN_PATH", rootDir.getPath() + "/usr/lib/gstreamer-1.0");
        envVars.put("FONTCONFIG_PATH", rootDir.getPath() + "/usr/etc/fonts");
        envVars.put("VK_LAYER_PATH", rootDir.getPath() + "/usr/share/vulkan/implicit_layer.d" + ":" + rootDir.getPath() + "/usr/share/vulkan/explicit_layer.d");
        envVars.put("WRAPPER_LAYER_PATH", rootDir.getPath() + "/usr/lib");
        envVars.put("WRAPPER_CACHE_PATH", rootDir.getPath() + "/usr/var/cache");
        envVars.put("WINE_NO_DUPLICATE_EXPLORER", "1");
        envVars.put("PREFIX", rootDir.getPath() + "/usr");
        envVars.put("DISPLAY", ":0");
        envVars.put("WINE_DISABLE_FULLSCREEN_HACK", "1");
        envVars.put("GST_PLUGIN_FEATURE_RANK", "ximagesink:3000");
        envVars.put("ALSA_CONFIG_PATH", rootDir.getPath() + "/usr/share/alsa/alsa.conf" + ":" + rootDir.getPath() + "/usr/etc/alsa/conf.d/android_alsa.conf");
        envVars.put("ALSA_PLUGIN_DIR", rootDir.getPath() + "/usr/lib/alsa-lib");
        envVars.put("OPENSSL_CONF", rootDir.getPath() + "/usr/etc/tls/openssl.cnf");
        envVars.put("SSL_CERT_FILE", rootDir.getPath() + "/usr/etc/tls/cert.pem");
        envVars.put("SSL_CERT_DIR", rootDir.getPath() + "/usr/etc/tls/certs");
        envVars.put("WINE_X11FORCEGLX", "1");
        envVars.put("WINE_GST_NO_GL", "1");
        envVars.put("SteamGameId", "0");
        envVars.put("PROTON_AUDIO_CONVERT", "0");
        envVars.put("PROTON_VIDEO_CONVERT", "0");
        envVars.put("PROTON_DEMUX", "0");

        String winePath = imageFs.getWinePath() + "/bin";

        Log.d("GuestProgramLauncherComponent", "WinePath is " + winePath);

        envVars.put("PATH", winePath + ":" +
                rootDir.getPath() + "/usr/bin");

 
        envVars.put("ANDROID_SYSVSHM_SERVER", rootDir.getPath() + UnixSocketConfig.SYSVSHM_SERVER_PATH);

        String primaryDNS = "8.8.4.4";
        ConnectivityManager connectivityManager = (ConnectivityManager) context.getSystemService(Service.CONNECTIVITY_SERVICE);
        if (connectivityManager.getActiveNetwork() != null) {
            ArrayList<InetAddress> dnsServers = new ArrayList<>(connectivityManager.getLinkProperties(connectivityManager.getActiveNetwork()).getDnsServers());
            primaryDNS = dnsServers.get(0).toString().substring(1);
        }
        envVars.put("ANDROID_RESOLV_DNS", primaryDNS);
        envVars.put("WINE_NEW_NDIS", "1");
        
        String ld_preload = "";
        
        // Check for specific shared memory libraries
        if ((new File(imageFs.getLibDir(), "libandroid-sysvshm.so")).exists()){
            ld_preload = imageFs.getLibDir() + "/libandroid-sysvshm.so";
        }

        // winebus loads SDL as libSDL2-2.0.so.0 to find the evdev gamepads; without this link it finds none
        File sdlLink = new File(imageFs.getLibDir(), "libSDL2-2.0.so.0");
        if (!sdlLink.exists() && new File(imageFs.getLibDir(), "libSDL2-2.0.so").exists())
            FileUtils.symlink("libSDL2-2.0.so", sdlLink.getAbsolutePath());

        boolean directController = shortcut == null || !"0".equals(shortcut.getExtra("directController", "1"));
        String blockNet = container.getExtra("blockNetwork", "0");
        if (shortcut != null) blockNet = shortcut.getExtra("blockNetwork", blockNet);

        // Fake evdev gamepads & per-game network block: libfakeinput exposes /dev/input/event* and/or hooks socket calls
        if (directController || "1".equals(blockNet)) {
            ld_preload = appendPreload(ld_preload, copyNativeLibToImageFs("libfakeinput.so", imageFs));
        }

        // the directory cache for shared storage (a FUSE file system): the same way, from the native library directory into the image (DIRSHIM_OFF=1 in the environment turns it off)
        if (!this.envVars.has("DIRSHIM_OFF")) {
            ld_preload = appendPreload(ld_preload, copyNativeLibToImageFs("libdirshim.so", imageFs));
        }

        if (directController) {
            File devInputDir = new File(imageFs.getRootDir(), "dev/input");
            devInputDir.mkdirs();
            File event0 = new File(devInputDir, "event0");
            if (!event0.exists()) {
                try { event0.createNewFile(); } catch (Exception e) {}
            }
            envVars.put("FAKE_EVDEV_DIR", devInputDir.getAbsolutePath());
            String controllerIdentity = shortcut != null ? shortcut.getExtra("controllerIdentity", "generic") : "generic";
            envVars.put("FAKE_EVDEV_IDENTITY", controllerIdentity);
            String rumbleTarget = shortcut != null ? shortcut.getExtra("rumbleTarget", "controller") : "controller";
            String rumbleIntensity = shortcut != null ? shortcut.getExtra("rumbleIntensity", "100") : "100";
            boolean vibrationOn = !"off".equals(rumbleTarget) && !"0".equals(rumbleIntensity);
            envVars.put("FAKE_EVDEV_VIBRATION", vibrationOn ? "1" : "0");
        } else {
            envVars.put("FAKE_EVDEV_OFF", "1");
            envVars.put("FAKE_EVDEV_VIBRATION", "0");
        }
        // Per-shortcut: only this game's processes lose internet (hooks in libfakeinput); the phone is untouched
        // The shortcut setting wins; without one the container setting applies
        if (blockNet.equals("1")) envVars.put("FAKE_BLOCK_NET", "1");

        String forceSsbs = container.getExtra("forceSsbs", "1");
        if (shortcut != null) forceSsbs = shortcut.getExtra("forceSsbs", forceSsbs);
        if (wineInfo.isArm64EC() && "1".equals(forceSsbs)) {
            String ssbsPath = copyNativeLibToImageFs("libforce_ssbs.so", imageFs);
            if (ssbsPath != null) {
                ld_preload = appendPreload(ld_preload, ssbsPath);
                envVars.put("ORION_FORCE_SSBS", "1");
            }
        }

        // a debugging hook: an extra library from the environment (a measuring tool such as libfsprof.so)
        String preloadExtra = this.envVars.get("LD_PRELOAD_EXTRA");
        String audioTapPath = copyNativeLibToImageFs("libaudiotap.so", imageFs);
        if (audioTapPath != null) {
            ld_preload = appendPreload(ld_preload, audioTapPath);
            envVars.put("ORION_AUDIO_TAP_SOCKET", new File(imageFs.getTmpDir(), "orion_audio_tap.sock").getAbsolutePath());
        }
        // fake libaaudio.so in the guest's usr/lib (LD_LIBRARY_PATH: usr/lib before /system/lib64): the ALSA
        // android_alsa plugin dlopens libaaudio.so and dlsyms the builder functions, which the LD_PRELOAD
        // interposition above cannot see; the forwarder taps those streams too and passes everything else on.
        try {
            File fakeSrc = new File(environment.getContext().getApplicationInfo().nativeLibraryDir, "libaaudiotapfake.so");
            File fakeDest = new File(imageFs.getLibDir(), "libaaudio.so");
            if (fakeSrc.exists() && (!fakeDest.exists() || fakeDest.length() != fakeSrc.length() || fakeDest.lastModified() < fakeSrc.lastModified()))
                FileUtils.copy(fakeSrc, fakeDest);
        } catch (Exception e) {
            Log.e("GuestLauncher", "could not install libaaudio.so forwarder: " + e.getMessage());
        }

        if (preloadExtra != null && !preloadExtra.isEmpty()) ld_preload += (ld_preload.isEmpty() ? "" : ":") + preloadExtra;

        envVars.put("LD_PRELOAD", ld_preload);

        if (this.envVars.has("MANGOHUD")) {
            this.envVars.remove("MANGOHUD");
        }

        if (this.envVars.has("MANGOHUD_CONFIG")) {
            this.envVars.remove("MANGOHUD_CONFIG");
        }
        
        String surfaceFormat = displayConfig.get("surfaceFormat");
        envVars.put("WRAPPER_SURFACE_FORMAT", surfaceFormat.equals("rgba8") ? "rgba8" : "bgra8");
        
        // Merge any additional environment variables from external sources
        if (this.envVars != null) {
            envVars.putAll(this.envVars);
        }

        // what the game's programs log is settled last: the one switch for no logging beats presets and typed variables
        com.orion.emu.core.LogConfig logs = com.orion.emu.core.LogConfig.of(container, shortcut);
        File logFolder = (logs.files() || debugCapture) ? com.orion.emu.ingame.GameLog.folder(context) : null;
        logs.apply(envVars, logFolder,
                android.text.format.DateFormat.format("yyyy-MM-dd_HH-mm-ss", new java.util.Date()).toString(),
                debugCapture);

        String emulator = container.getEmulator();
        if (shortcut != null)
            emulator = shortcut.getExtra("emulator", container.getEmulator());

        // Construct the command without Box64 to the Wine executable
        String command = "";
        String overriddenCommand = envVars.get("GUEST_PROGRAM_LAUNCHER_COMMAND");
        if (!overriddenCommand.isEmpty()) {
            String[] parts = overriddenCommand.split(";");
            for (String part : parts)
                command += part + " ";
            command = command.trim();
        }
        else {
            if (wineInfo.isArm64EC()) {
                command = winePath + "/" + guestExecutable;
                if (emulator.toLowerCase().equals("fexcore"))
                    envVars.put("HODLL", "libwow64fex.dll");
                else
                    envVars.put("HODLL", "wowbox64.dll");

                String box64ecVersion = container.getBox64ECVersion() != null ? container.getBox64ECVersion() : "";
                if (shortcut != null) box64ecVersion = shortcut.getExtra("box64ecVersion", box64ecVersion);
                if (!box64ecVersion.isEmpty()) {
                    String ecDll = resolveBox64ECDllName(addedBox64EC(box64ecVersion));
                    if (ecDll != null && !ecDll.equalsIgnoreCase("libarm64ecfex.dll")) {
                        envVars.put("HODLL64", ecDll);
                        envVars.put("ARM64EC_HODLL", ecDll);
                    }
                }
            }
            else
                command = imageFs.getBinDir() + "/box64 " + guestExecutable;
        }

        // **Maybe remove this: Set execute permissions for box64 if necessary (Glibc/Proot artifact)
        File box64File = new File(rootDir, "/usr/bin/box64");
        if (box64File.exists()) {
            FileUtils.chmod(box64File, 0755);
        }

        return ProcessHelper.exec(command, envVars.toStringArray(), rootDir, (status) -> {
            synchronized (lock) {
                pid = -1;
            }

            if (terminationCallback != null)
                terminationCallback.call(status);
        });
    }

    private String copyNativeLibToImageFs(String fileName, ImageFs imageFs) {
        File dest = new File(imageFs.getLibDir(), fileName);
        File src = new File(environment.getContext().getApplicationInfo().nativeLibraryDir, fileName);
        try {
            if (src.exists() && (!dest.exists() || dest.length() != src.length() || dest.lastModified() < src.lastModified()))
                FileUtils.copy(src, dest);
        } catch (Exception e) {
            Log.e("GuestLauncher", "Failed to copy " + fileName + ": " + e.getMessage());
        }
        return dest.exists() ? dest.getAbsolutePath() : null;
    }

    private static String appendPreload(String current, String path) {
        if (path == null || path.isEmpty()) return current;
        return current.isEmpty() ? path : current + ":" + path;
    }

    private void addBox64EnvVars(EnvVars envVars, boolean enableLogs) {
        envVars.put("BOX64_NOBANNER", ProcessHelper.PRINT_DEBUG && enableLogs ? "0" : "1");
        envVars.put("BOX64_DYNAREC", "1");

        if (enableLogs) {
            envVars.put("BOX64_LOG", "1");
            envVars.put("BOX64_DYNAREC_MISSING", "1");
        }

        envVars.putAll(Box64PresetManager.getEnvVars("box64", environment.getContext(), box64Preset));
        envVars.put("BOX64_X11GLX", "1");
        envVars.put("BOX64_NORCFILES", "1");
    }

    public void suspendProcess() {
        synchronized (lock) {
            if (pid != -1) ProcessHelper.suspendProcess(pid);
        }
    }

    public void resumeProcess() {
        synchronized (lock) {
            if (pid != -1) ProcessHelper.resumeProcess(pid);
        }
    }
}
