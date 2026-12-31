package com.orion.emu.core;

import android.content.Context;
import com.orion.emu.container.Container;
import com.orion.emu.xenvironment.ImageFs;

/** The DXVK and VKD3D settings of a container or game, as they are stored and as the game's environment gets them. */
public abstract class DXVKConfig {
    public static final String DEFAULT_CONFIG = Container.DEFAULT_DXWRAPPERCONFIG;

    public static KeyValueSet parseConfig(Object config) {
        String data = config != null && !config.toString().isEmpty() ? config.toString() :  DEFAULT_CONFIG;
        return new KeyValueSet(data);
    }

    public static void setEnvVars(Context context, KeyValueSet config, EnvVars envVars) {
        String content = "";

        String framerate = config.get("framerate");

        if (!framerate.isEmpty() && !framerate.equals("0")) {
            content += "dxgi.maxFrameRate = " + framerate + "; ";
            content += "d3d9.maxFrameRate = " + framerate;
            envVars.put("DXVK_FRAME_RATE", framerate);
        }

        String async = config.get("async");
        if (!async.isEmpty() && !async.equals("0"))
            envVars.put("DXVK_ASYNC", "1");

        String asyncCache = config.get("asyncCache");
        if (!asyncCache.isEmpty() && !asyncCache.equals("0"))
            envVars.put("DXVK_GPLASYNCCACHE", "1");

        // shader compiler threads matched to the performance cores: the default is a fixed count
        // that either starves big-core phones or oversubscribes little ones; both key spellings are
        // set because stock DXVK reads one and the async fork the other (unknown keys are ignored)
        int compilerThreads = Math.max(1, Math.min(8, CpuTopology.performanceCores().size()));
        if (!content.isEmpty()) content += "; ";
        content += "dxvk.numCompilerThreads = " + compilerThreads + "; dxvk.numAsyncCompilerThreads = " + compilerThreads;

        // a DXVK_CONFIG of the user's own still has the last word
        if (!envVars.has("DXVK_CONFIG"))
            envVars.put("DXVK_CONFIG", content);

        // DXVK's overlay shows only what was chosen for it; a variable of the user's own still has the last word
        String hud = config.get("dxvkHud");
        if (!hud.isEmpty()) envVars.put("DXVK_HUD", hud.replace('|', ','));

        envVars.put("VKD3D_FEATURE_LEVEL", config.get("vkd3dLevel"));
        envVars.put("DXVK_STATE_CACHE_PATH", context.getFilesDir() + "/imagefs/" + ImageFs.CACHE_PATH);
    }
}
