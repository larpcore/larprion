package com.orion.emu.xenvironment.components;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Process;
import android.util.Log;

import com.orion.emu.core.AppUtils;
import com.orion.emu.core.EnvVars;
import com.orion.emu.core.FileUtils;
import com.orion.emu.core.ProcessHelper;
import com.orion.emu.core.Sha256Util;
import com.orion.emu.core.TarCompressorUtils;
import com.orion.emu.xconnector.UnixSocketConfig;
import com.orion.emu.xenvironment.EnvironmentComponent;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Hosts Bannerlator's PulseAudio 13.0 daemon with adaptive AAudio sink, live sink recovery via
 * pasink, and optional on-demand microphone capture via module-pipe-source.
 */
public class PulseAudioComponent extends EnvironmentComponent implements com.orion.emu.widget.GameRecorder.AudioTap {
    private static final String TAG = "PulseAudioComponent";
    private static final String PREFS_NAME = "banner_audio_pulseaudio";
    private static final String DEFAULT_SINK = "AAudioSink";
    private static final String[] PACKAGED_LIBS = {
        "libltdl.so", "libpulseaudio.so", "libpulse.so",
        "libpulsecommon-13.0.so", "libpulsecore-13.0.so", "libsndfile.so"
    };

    private final UnixSocketConfig socketConfig;
    private final Context context;
    private final EnvVars envVars;
    /** The pipe the phone's microphone is written to; null when the microphone is off. */
    private final File micPipe;
    private int pid = -1;
    private final Object lock = new Object();
    private final Object recoverLock = new Object();
    private int lastRecoverModuleIdx = -1;
    private int recoverCounter = 0;
    private volatile String currentSinkName = DEFAULT_SINK;

    static {
        try {
            System.loadLibrary("pasink");
        } catch (Throwable t) {
            Log.w(TAG, "pasink native lib unavailable", t);
        }
    }

    private static native int nativeSuspendSink(String pulseDir, String server, String sink, boolean suspend);

    private static native int nativeRecreateSink(String pulseDir, String server, String newSinkName, String extraArgs, int unloadModuleIdx);

    private static native int nativeHasSourceOutputs(String pulseDir, String server);

    // ---- in-game recording: the game's sound. The pulseaudio pack has no module-pipe-sink / module-loopback and no pacat, so the app reads the
    // monitor of the output itself, through the pack's libpulse-simple (native, pulse_tap.cpp).

    private static boolean nativeTapAvailable;
    static {
        try {
            System.loadLibrary("orion");
            nativeTapAvailable = true;
        } catch (UnsatisfiedLinkError e) {
            Log.w(TAG, "native library not loaded: " + e);
        }
    }

    private static native long nativeOpenTap(String pulseDir, String server, String device);
    private static native int nativeReadTap(long handle, byte[] buffer, int length);
    private static native void nativeCloseTap(long handle);
    private static native String nativeLastError();

    private volatile String lastTapError = "";
    private TapSession tapSession;

    public String getLastTapError() {
        return lastTapError;
    }

    /** One recording of the game's sound: a thread reading the monitor, and the buffer it fills. */
    private static final class TapSession {
        final long handle;
        final RingInput ring;
        volatile boolean stopped;
        Thread thread;

        TapSession(long handle, RingInput ring) {
            this.handle = handle;
            this.ring = ring;
        }
    }

    /** The newest 64 KB of sound; when the reader falls behind, the oldest is dropped (always in whole 4-byte frames). */
    private static final class RingInput extends InputStream {
        private final byte[] buf = new byte[1 << 16];
        private int head, size;
        private boolean closed;

        synchronized void push(byte[] data, int length) {
            if (closed) return;
            int over = size + length - buf.length;
            if (over > 0) {
                over = (over + 3) & ~3;
                head = (head + over) % buf.length;
                size -= over;
            }
            int tail = (head + size) % buf.length;
            int first = Math.min(length, buf.length - tail);
            System.arraycopy(data, 0, buf, tail, first);
            System.arraycopy(data, first, buf, 0, length - first);
            size += length;
            notifyAll();
        }

        @Override
        public synchronized int available() {
            return size;
        }

        @Override
        public synchronized int read(byte[] out, int off, int len) throws IOException {
            while (size == 0 && !closed) {
                try {
                    wait(100);
                } catch (InterruptedException e) {
                    throw new java.io.InterruptedIOException();
                }
            }
            if (size == 0) return -1;
            int n = Math.min(len, size);
            int first = Math.min(n, buf.length - head);
            System.arraycopy(buf, head, out, off, first);
            System.arraycopy(buf, 0, out, off + first, n - first);
            head = (head + n) % buf.length;
            size -= n;
            return n;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : (one[0] & 0xff);
        }

        @Override
        public synchronized void close() {
            closed = true;
            notifyAll();
        }
    }

    /** pactl against this PulseAudio: its output on success, null on failure. */
    private String pactl(String... args) {
        File dir = new File(context.getFilesDir(), "pulseaudio");
        java.util.List<String> command = new ArrayList<>();
        command.add(new File(dir, "pactl").getAbsolutePath());
        command.add("--server=unix:" + socketConfig.path);
        command.addAll(java.util.Arrays.asList(args));
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().put("LD_LIBRARY_PATH", new File(dir, "modules") + ":" + dir);
        builder.environment().put("HOME", dir.getAbsolutePath());
        java.lang.Process process = null;
        try {
            process = builder.start();
            java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(process.getInputStream()));
            StringBuilder out = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) out.append(line).append('\n');
            if (!process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS) || process.exitValue() != 0) return null;
            return out.toString();
        } catch (IOException | InterruptedException e) {
            Log.w(TAG, "pactl " + String.join(" ", args) + ": " + e.getMessage());
            return null;
        } finally {
            if (process != null) process.destroy();
        }
    }

    /** What the game plays comes out of the output's monitor. This component created the sink and tracks its
     *  current name across route recoveries, so its monitor is known without asking the server (the pack has no pactl). */
    private String findMonitorSource() {
        synchronized (recoverLock) {
            return currentSinkName + ".monitor";
        }
    }

    /**
     * A stream of what the game plays, as raw 48 kHz 16-bit stereo (read it in whole 4-byte frames; available() says what is there). Null when
     * it cannot be opened; getLastTapError() says why.
     */
    public synchronized InputStream openRecordingTap() {
        stopRecordingTap();
        lastTapError = "";
        if (!nativeTapAvailable) {
            lastTapError = "the native sound tap is not loaded";
            return null;
        }
        String monitor = findMonitorSource();
        long handle = nativeOpenTap(new File(context.getFilesDir(), "pulseaudio").getAbsolutePath(), "unix:" + socketConfig.path, monitor);
        if (handle == 0) {
            lastTapError = "monitor=" + monitor + "\n" + nativeLastError();
            Log.w(TAG, lastTapError);
            return null;
        }
        final TapSession session = new TapSession(handle, new RingInput());
        startReader(session);
        return session.ring;
    }

    private void startReader(TapSession session) {
        session.thread = new Thread(() -> {
            byte[] chunk = new byte[4096];
            while (!session.stopped) {
                int n = nativeReadTap(session.handle, chunk, chunk.length);      // waits for the next 21 ms of sound
                if (n <= 0) {
                    if (!session.stopped) Log.w(TAG, "sound tap ended: " + nativeLastError());
                    break;
                }
                session.ring.push(chunk, n);
            }
        }, "PulseTap");
        session.thread.setDaemon(true);
        session.thread.start();
        tapSession = session;
    }

    /** After the sink was rebuilt: moves a running recording to the new sink's monitor, filling the same buffer. */
    private synchronized void retargetRecordingTap() {
        TapSession old = tapSession;
        if (old == null) return;
        String monitor = findMonitorSource();
        long handle = nativeOpenTap(pulseDir().getAbsolutePath(), pulseServer(), monitor);
        if (handle == 0) {
            Log.w(TAG, "cannot move the recording to " + monitor + ": " + nativeLastError());
            return;
        }
        old.stopped = true;
        nativeCloseTap(old.handle);         // wakes the old reader, which may be waiting on a silent monitor
        try {
            old.thread.join(400);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        startReader(new TapSession(handle, old.ring));
    }

    public synchronized void stopRecordingTap() {
        TapSession session = tapSession;
        tapSession = null;
        if (session == null) return;
        session.stopped = true;
        try {
            session.thread.join(400);
        } catch (InterruptedException ignored) {
        }
        nativeCloseTap(session.handle);     // if the thread is still inside a read, that read frees the stream when it returns
        session.ring.close();
    }

    public PulseAudioComponent(UnixSocketConfig socketConfig, Context context, EnvVars envVars, File micPipe) {
        this.socketConfig = socketConfig;
        this.context = context;
        this.envVars = envVars != null ? envVars : new EnvVars();
        this.micPipe = micPipe;
    }

    private File pulseDir() {
        return new File(context.getFilesDir(), "pulseaudio");
    }

    private String pulseServer() {
        return "unix:" + socketConfig.path;
    }

    private String resolveSinkArgs() {
        try {
            SharedPreferences p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            int perf = p.getInt("perf_mode", 1);
            boolean adaptive = p.getBoolean("adaptive", true);
            int bf = p.getInt("buffer_frames", 0);
            int mbf = p.getInt("max_buffer_frames", 0);
            StringBuilder sb = new StringBuilder();
            sb.append("performance_mode=").append(perf).append(" adaptive=").append(adaptive ? 1 : 0);
            if (bf > 0) sb.append(" buffer_frames=").append(bf);
            if (mbf > 0) sb.append(" max_buffer_frames=").append(mbf);
            // module-aaudio-sink defaults to 0.0 volume unless volume=1.0 is passed explicitly
            sb.append(" volume=1.0");
            return sb.toString();
        } catch (Throwable t) {
            return "performance_mode=1 adaptive=1 volume=1.0";
        }
    }

    /** Whether a program of the game is recording from the microphone right now. */
    public boolean isRecorded() {
        synchronized (lock) {
            if (pid == -1) return false;
        }
        try {
            return nativeHasSourceOutputs(pulseDir().getAbsolutePath(), pulseServer()) > 0;
        } catch (Throwable t) {
            Log.w(TAG, "cannot ask PulseAudio about recording: " + t.getMessage());
            return false;
        }
    }

    @Override
    public void start() {
        synchronized (lock) {
            stop();
            synchronized (recoverLock) {
                lastRecoverModuleIdx = -1;
                recoverCounter = 0;
                currentSinkName = DEFAULT_SINK;
            }
            pid = execPulseAudio();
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

    public void setSinkSuspended(boolean suspend) {
        synchronized (lock) {
            if (pid == -1) return;
        }
        try {
            nativeSuspendSink(pulseDir().getAbsolutePath(), pulseServer(), currentSinkName, suspend);
        } catch (Throwable t) {
            Log.w(TAG, "setSinkSuspended failed", t);
        }
    }

    /** Rebuilds the sink onto the active output route and moves guest streams onto it. Call off the main thread. */
    public void recreateSinkForRouteChange() {
        synchronized (lock) {
            if (pid == -1) return;
        }
        String dir = pulseDir().getAbsolutePath();
        String server = pulseServer();
        synchronized (recoverLock) {
            String name = "recover" + (++recoverCounter);
            try {
                int idx = nativeRecreateSink(dir, server, name, resolveSinkArgs(), lastRecoverModuleIdx);
                if (idx >= 0) {
                    lastRecoverModuleIdx = idx;
                    currentSinkName = name;
                } else {
                    Log.w(TAG, "recreateSink rc=" + idx);
                }
            } catch (Throwable t) {
                Log.w(TAG, "recreateSinkForRouteChange failed", t);
            }
        }
        // outside recoverLock: openRecordingTap takes this object's lock first, then recoverLock
        retargetRecordingTap();
    }

    private void extractFromAssets(File workingDir) {
        Log.d(TAG, "Extracting PulseAudio assets");
        FileUtils.clear(workingDir);
        TarCompressorUtils.extractAsset(TarCompressorUtils.Type.ZSTD, context, "pulseaudio.tzst", workingDir);
    }

    private void copyFromLibraryDir(File dst) {
        ClassLoader loader = PulseAudioComponent.class.getClassLoader();
        File nativeDir = new File(context.getApplicationInfo().nativeLibraryDir);
        for (String lib : PACKAGED_LIBS) {
            Path target = Paths.get(dst.getAbsolutePath(), lib);
            File nativeFile = new File(nativeDir, lib);
            if (nativeFile.isFile()) {
                if (FileUtils.copy(nativeFile, target.toFile())) {
                    FileUtils.chmod(target.toFile(), 0771);
                }
                continue;
            }
            String resource = "lib/arm64-v8a/" + lib;
            URL url = loader != null ? loader.getResource(resource) : null;
            if (url == null) continue;
            try (InputStream is = url.openStream()) {
                Files.copy(is, target, StandardCopyOption.REPLACE_EXISTING);
                FileUtils.chmod(target.toFile(), 0771);
            } catch (IOException e) {
                throw new RuntimeException("Failed to unpack " + lib, e);
            }
        }
    }

    private int execPulseAudio() {
        File workingDir = pulseDir();
        if (!workingDir.isDirectory()) {
            workingDir.mkdirs();
            FileUtils.chmod(workingDir, 0771);
        }

        File sumFile = new File(workingDir, ".pulseaudio.sha256sum");
        byte[] sha256Sum = Sha256Util.calculateAsset(context, "pulseaudio.tzst");
        byte[] oldSum = sumFile.exists() ? Sha256Util.readFromFile(sumFile) : null;
        if (oldSum == null || !Sha256Util.isEqual(oldSum, sha256Sum)) {
            extractFromAssets(workingDir);
            Sha256Util.writeToFile(sumFile, sha256Sum);
        }

        // Remove stale CLI/FIFO paths so module-pipe-source never hits EEXIST
        new File(workingDir, "cli").delete();
        if (micPipe != null) micPipe.delete();

        File configFile = new File(workingDir, "default.pa");
        List<String> config = new ArrayList<>();
        config.add("load-module module-native-protocol-unix auth-anonymous=1 auth-cookie-enabled=0 socket=\"" + socketConfig.path + "\"");
        config.add("load-module module-aaudio-sink " + resolveSinkArgs());
        config.add("set-default-sink " + DEFAULT_SINK);
        if (micPipe != null) {
            config.add("load-module module-pipe-source source_name=OrionMic file=\"" + micPipe.getAbsolutePath()
                    + "\" format=s16le rate=" + MicrophoneComponent.SAMPLE_RATE + " channels=1");
            config.add("set-default-source OrionMic");
        }
        FileUtils.writeString(configFile, String.join("\n", config));

        String archName = AppUtils.getArchName();
        File modulesDir = new File(workingDir, "modules/" + archName);
        String systemLibPath = archName.equals("arm64") ? "/system/lib64" : "/system/lib";

        EnvVars daemonEnv = new EnvVars();
        daemonEnv.put("LD_LIBRARY_PATH", systemLibPath + ":" + modulesDir + ":" + workingDir.getAbsolutePath());
        daemonEnv.put("HOME", workingDir.getAbsolutePath());
        daemonEnv.put("TMPDIR", environment.getImageFs().getTmpDir().getAbsolutePath());
        String latency = this.envVars.get("PULSE_LATENCY_MSEC");
        if (!latency.isEmpty()) daemonEnv.put("PULSE_LATENCY_MSEC", latency);

        copyFromLibraryDir(workingDir);

        String command = workingDir.getAbsolutePath() + "/libpulseaudio.so"
                + " --system=false"
                + " --disable-shm=true"
                + " --fail=false"
                + " -n --file=default.pa"
                + " --daemonize=false"
                + " --use-pid-file=false"
                + " --exit-idle-time=-1"
                + " --log-level=" + (com.orion.emu.library.DiagnosticsStore.INSTANCE.getActiveDebugCapture() ? "info" : "warning")
                + " --log-target=file:" + new File(workingDir, "pulse.log").getAbsolutePath();

        return ProcessHelper.exec(command, daemonEnv.toStringArray(), workingDir);
    }
}
