package com.orion.emu.core;

import com.orion.emu.container.Container;
import com.orion.emu.container.Shortcut;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/**
 * What a game's programs are told to log. One stored value of "name=value" pairs, kept by the container and by a game
 * that has its own: the same setting for DXVK, VKD3D-Proton, DXML, the Vulkan wrapper, FEXCore, Box64 (and the Box64
 * that runs 32-bit programs under 64-bit Wine) and Wine itself. The names are the ones the programs read, taken from
 * their sources: DXVK_LOG_LEVEL and DXVK_LOG_PATH, VKD3D_DEBUG, VKD3D_SHADER_DEBUG and VKD3D_LOG_FILE, DXMALI_LOG,
 * DXMALI_FRAMESTATS and DXMALI_LOGFILE, WRAPPER_LOG_LEVEL (a list of info, error, shader, validation, bcn) and
 * WRAPPER_LOG_FILE, FEX_SILENTLOG, BOX64_LOG, BOX64_DYNAREC_LOG and BOX64_SHOWSEGV.
 *
 * "off" is the one switch for no logging at all: it wins over everything, a variable typed into the game's own
 * variables included, and the game keeps no log page, no log file and no part of its output for a crash report.
 */
public final class LogConfig {
    public static final String KEY = "logConfig";

    /** Every variable that makes one of these programs write a log or dump something; "off" takes them all away. */
    private static final String[] LOG_VARIABLES = {
        "DXVK_LOG_LEVEL", "DXVK_LOG_PATH", "DXVK_DEBUG", "DXVK_SHADER_DUMP_PATH", "DXVK_CAPTURE_FRAMES",
        "VKD3D_DEBUG", "VKD3D_SHADER_DEBUG", "VKD3D_LOG_FILE", "VKD3D_LOG_BUFFERED", "VKD3D_SHADER_DUMP_PATH", "VKD3D_PROFILE_PATH",
        "WRAPPER_LOG_LEVEL", "WRAPPER_LOG_FILE",
        "DXMALI_LOG", "DXMALI_LOGFILE", "DXMALI_LOG_SYNC", "DXMALI_FRAMESTATS", "DXMALI_FPS", "DXMALI_PASSLOG", "DXMALI_VALIDATE",
        "DXMALI_CRUMBS", "DXMALI_HEAPCHECK", "DXMALI_SHADER_DUMP", "DXMALI_DUMP_DIR", "DXMALI_DEBUG_DIR", "DXMALI_PROFILE",
        "BOX64_SHOWSEGV", "BOX64_SHOWBT", "BOX64_DYNAREC_MISSING", "BOX64_TRACE_FILE", "BOX64_ROLLING_LOG",
        "FEX_OUTPUTLOG", "FEX_DUMPIR",
    };

    private final Map<String, String> parts = new HashMap<>();

    public LogConfig(String text) {
        if (text == null) return;
        for (String entry : text.split(",")) {
            int at = entry.indexOf('=');
            if (at > 0) parts.put(entry.substring(0, at), entry.substring(at + 1));
        }
    }

    /** The game's own setting; without one the container's. */
    public static LogConfig of(Container container, Shortcut shortcut) {
        String text = container.getExtra(KEY, "");
        if (shortcut != null) text = shortcut.getExtra(KEY, text);
        return new LogConfig(text);
    }

    private String get(String name) {
        String value = parts.get(name);
        return value == null || value.isEmpty() ? "default" : value;
    }

    /** The chosen options as they are stored, for a report to say what was switched on; empty when none is. */
    public String text() {
        StringBuilder out = new StringBuilder();
        new java.util.TreeMap<>(parts).forEach((key, value) -> {
            if (out.length() > 0) out.append(',');
            out.append(key).append('=').append(value);
        });
        return out.toString();
    }

    /** No logging at all, for this game. */
    public boolean off() {
        return "1".equals(parts.get("off"));
    }

    /** Whether the programs that can write their own log file are to write it to the Orion folder. */
    public boolean files() {
        return !off() && "1".equals(parts.get("files"));
    }

    /**
     * Puts the chosen logging into [env], after everything else has been put there. [folder] is where the programs
     * that can write their own file are told to, and [stamp] makes the file names of one run.
     */
    public void apply(EnvVars env, File folder, String stamp) {
        apply(env, folder, stamp, false);
    }

    /**
     * Same as {@link #apply(EnvVars, File, String)}, plus optional one-shot debug capture for subsystems left at defaults.
     */
    public void apply(EnvVars env, File folder, String stamp, boolean debugCapture) {
        if (off()) {
            for (String name : LOG_VARIABLES) env.remove(name);
            env.put("WINEDEBUG", "-all");
            env.put("DXVK_LOG_LEVEL", "none");
            env.put("DXVK_LOG_PATH", "none");
            env.put("VKD3D_DEBUG", "none");
            env.put("VKD3D_SHADER_DEBUG", "none");
            env.put("FEX_SILENTLOG", "1");
            env.put("BOX64_LOG", "0");
            env.put("BOX64_DYNAREC_LOG", "0");
            env.put("BOX64_NOBANNER", "1");
            return;
        }

        switch (get("wine")) {
            case "off": env.put("WINEDEBUG", "-all"); break;
            case "errors": env.put("WINEDEBUG", "err+all"); break;
            default: break;
        }

        String dxvk = get("dxvk");
        if (!dxvk.equals("default")) env.put("DXVK_LOG_LEVEL", dxvk);

        String vkd3d = get("vkd3d");
        if (!vkd3d.equals("default")) env.put("VKD3D_DEBUG", vkd3d);
        String vkd3dShader = get("vkd3dShader");
        if (!vkd3dShader.equals("default")) env.put("VKD3D_SHADER_DEBUG", vkd3dShader);

        // DXML: the call log keeps its end in the file when a game hangs; the frame statistics cost nothing to switch on
        String dxml = get("dxml");
        if (dxml.equals("log") || dxml.equals("both")) {
            env.put("DXMALI_LOG", "1");
            env.put("DXMALI_LOG_SYNC", "1");
        }
        if (dxml.equals("stats") || dxml.equals("both")) env.put("DXMALI_FRAMESTATS", "1");

        // the wrapper reads a list of what to log, not a level
        switch (get("wrapper")) {
            case "error": env.put("WRAPPER_LOG_LEVEL", "error"); break;
            case "info": env.put("WRAPPER_LOG_LEVEL", "info,error"); break;
            case "shader": env.put("WRAPPER_LOG_LEVEL", "info,error,shader"); break;
            case "validation": env.put("WRAPPER_LOG_LEVEL", "info,error,validation"); break;
            case "bcn": env.put("WRAPPER_LOG_LEVEL", "info,error,bcn"); break;
            default: break;
        }

        switch (get("fex")) {
            case "off": env.put("FEX_SILENTLOG", "1"); break;
            case "on": env.put("FEX_SILENTLOG", "0"); break;
            default: break;
        }

        switch (get("box64")) {
            case "off": env.put("BOX64_LOG", "0"); break;
            case "info": env.put("BOX64_LOG", "1"); break;
            case "debug": env.put("BOX64_LOG", "2"); break;
            case "dump": env.put("BOX64_LOG", "3"); break;
            default: break;
        }
        switch (get("box64Dynarec")) {
            case "off": env.put("BOX64_DYNAREC_LOG", "0"); break;
            case "info": env.put("BOX64_DYNAREC_LOG", "1"); break;
            case "debug": env.put("BOX64_DYNAREC_LOG", "2"); break;
            case "verbose": env.put("BOX64_DYNAREC_LOG", "3"); break;
            default: break;
        }
        if (get("box64Crash").equals("1")) {
            env.put("BOX64_SHOWSEGV", "1");
            env.put("BOX64_SHOWBT", "1");
        }

        if (debugCapture) {
            if (get("wine").equals("default") && !env.has("WINEDEBUG")) env.put("WINEDEBUG", "err+all");
            if (dxvk.equals("default") && !env.has("DXVK_LOG_LEVEL")) env.put("DXVK_LOG_LEVEL", "err");
            if (vkd3d.equals("default") && !env.has("VKD3D_DEBUG")) env.put("VKD3D_DEBUG", "err");
            if (get("wrapper").equals("default") && !env.has("WRAPPER_LOG_LEVEL")) env.put("WRAPPER_LOG_LEVEL", "info,error");
            if (!env.has("BANNER_AUDIO_DIRECT_LOG")) env.put("BANNER_AUDIO_DIRECT_LOG", "1");
            if (!env.has("BOX64_SHOWSEGV")) env.put("BOX64_SHOWSEGV", "1");
            if (!env.has("BOX64_SHOWBT")) env.put("BOX64_SHOWBT", "1");
        }

        // the programs that can write their own file are sent to the Orion folder's logs
        if ((get("files").equals("1") || debugCapture) && folder != null) {
            String dir = folder.getAbsolutePath();
            if (!dxvk.equals("none") && !env.has("DXVK_LOG_PATH")) env.put("DXVK_LOG_PATH", dir);
            if (!vkd3d.equals("none") && !env.has("VKD3D_LOG_FILE")) env.put("VKD3D_LOG_FILE", dir + "/vkd3d_" + stamp + ".log");
            if (!dxml.equals("off") && !env.has("DXMALI_LOGFILE")) env.put("DXMALI_LOGFILE", dir + "/dxml_" + stamp + ".log");
            if (!get("wrapper").equals("off") && !env.has("WRAPPER_LOG_FILE")) env.put("WRAPPER_LOG_FILE", dir + "/wrapper_" + stamp + ".log");
        }
    }
}
