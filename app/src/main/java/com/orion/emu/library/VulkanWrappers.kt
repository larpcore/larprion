package com.orion.emu.library

import android.content.Context
import com.orion.emu.core.EnvVars
import com.orion.emu.core.Packs
import com.orion.emu.core.TarCompressorUtils
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

/**
 * The Vulkan wrappers a container can run on. A wrapper sits between Wine's graphics and the phone's own Vulkan driver;
 * they are builds of the same idea by different people and differ in what they can be told, so each has its own list
 * of settings and the variables it reads.
 *
 * Orion's own comes with the system. The others are downloaded when a container is set to one, from where their
 * authors publish them: each address is one release or one commit, and the file must be exactly the one whose size
 * and hash are written here, because it is code that runs inside the game.
 *
 * The system has one copy of the wrapper, in the files that every container shares, so the wrapper of the container
 * that starts is unpacked into it when it is not the one that is there ([apply]).
 */
object VulkanWrappers {
    const val ORION = "orion"

    /** Where the choice is kept: in the graphics driver settings, next to the others. */
    const val KEY = "wrapper"

    private const val LIBRARY = "libvulkan_wrapper.so"
    private const val BROKEN = "unpacking"

    /** What a wrapper's pack is: a whole tar with its libraries and driver file, or the one library in a zip. */
    enum class Kind { ARCHIVE, LIBRARY }

    /** The settings of the graphics driver page that a wrapper reads. The others are not shown for it. */
    enum class Feature { CARD, MEMORY, PRESENT_WAIT, SHARED_MEMORY }

    /** One value of a setting, with the variables it sets. */
    class Value(val value: String, val label: String, val env: Map<String, String> = emptyMap())

    /** A setting that only some wrappers have. [default] is the value that sets nothing. */
    class Extra(val key: String, val title: String, val detail: String, val values: List<Value>, val advanced: Boolean = false) {
        val default: String get() = values.first().value

        /** The same setting, shown under the wrapper's advanced ones. */
        fun advanced() = Extra(key, title, detail, values, true)
    }

    class Wrapper(
        val id: String,
        val title: String,
        val about: String,
        /** The pack, as the name it is kept under; null for Orion's own, which is part of the system. */
        val pack: String?,
        val kind: Kind,
        val asset: Asset?,
        val features: Set<Feature>,
        val extras: List<Extra>,
    )

    private fun on(name: String) = mapOf(name to "1")

    private fun switch(key: String, title: String, detail: String, name: String) =
        Extra(key, title, detail, listOf(Value("0", "Off"), Value("1", "On", on(name))))

    /** Automatic, or forced on, or forced off, for the wrappers that have a variable for each. */
    private fun force(key: String, title: String, detail: String, onName: String, offName: String) =
        Extra(key, title, detail, listOf(Value("auto", "Automatic"), Value("on", "Always", on(onName)), Value("off", "Never", on(offName))))

    private val DEPTH = Extra(
        "depth", "Depth buffers", "Smaller depth buffers save memory and bandwidth; some games draw wrongly with them",
        listOf(
            Value("normal", "As the game asks"), Value("safe", "16-bit", mapOf("WRAPPER_REDUCE_DEPTH_FORMAT" to "safe")),
            Value("aggressive", "16-bit, no stencil", mapOf("WRAPPER_REDUCE_DEPTH_FORMAT" to "aggressive")),
        ),
    )

    /** Something the wrapper does by itself, with a variable that turns it off. */
    private fun off(key: String, title: String, detail: String, name: String) =
        Extra(key, title, detail, listOf(Value("on", "On"), Value("off", "Off", on(name)))).advanced()

    /** Decoding BC textures on the processor: the wrappers built from leegao's name the formats in the variable. */
    private val CPU_BCN = Extra(
        "cpuBcn", "Decode BC textures on the processor", "Instead of the graphics chip; slower, for textures that come out wrong",
        listOf(
            Value("off", "Off"), Value("all", "All formats", mapOf("USE_CPU_BCN" to "all")),
            Value("bc67", "BC6 and BC7 only", mapOf("USE_CPU_BCN" to "bc6,bc7")),
        ),
        true,
    )

    /**
     * What Orion's wrapper and GameNative's, which come from the same source, both read. Every one is a 0 or 1 in the wrapper's
     * source; the ones that turn something off are named for what they turn off.
     */
    private val TUNING = listOf(
        off("shaderConstants", "Shader constant fix", "Patches shaders that build a constant from parts; turn off for a game whose shaders break", "WRAPPER_NO_PATCH_OPCONSTCOMP"),
        off("clipCleanup", "Clip distance clean-up", "Takes clip distance out of shaders the driver cannot run; turn off to keep them as the game wrote them", "WRAPPER_NO_REMOVE_CLIP_DISTANCE"),
        off("placedImages", "Placed picture images", "Turn off for a picture that stays black or breaks", "WRAPPER_DISABLE_PLACED"),
        off("bcnThread", "Convert textures on a thread of their own", "Turn off to convert on the thread that asks; slower, for a hang while loading", "WRAPPER_NO_BCN_THREAD"),
        Extra(
            "safeDevice", "Safe device creation", "Keeps a game's request for a device from failing on features the driver lacks",
            listOf(Value("on", "On"), Value("off", "Off", mapOf("WRAPPER_SAFE_CREATE_DEVICE" to "0"))), true,
        ),
        switch("cachedMemory", "Cached DMA memory", "Shared memory the processor caches; can be faster on some phones", "WRAPPER_DMAHEAP_CACHED").advanced(),
        switch("blit", "Copy the picture to the screen", "Always copies it instead of showing it directly; slower, for a picture that tears or breaks", "WRAPPER_BLIT").advanced(),
        switch("pushDescriptors", "Push descriptors", "Always done by the wrapper, even where the driver has them", "WRAPPER_EMULATE_PUSH_DESCRIPTOR").advanced(),
    )

    private val ONE_BY_ONE = switch("oneByOne", "Convert textures one by one", "Slower; for a game whose textures come out wrong or hang", "WRAPPER_ONE_BY_ONE")

    private val ALL = Feature.entries.toSet()

    val ORION_WRAPPER = Wrapper(
        ORION, "Orion", "Made for Mali phones; the one Orion is tested with", null, Kind.ARCHIVE, null, ALL,
        listOf(
            Extra(
                "eds", "Dynamic state emulation", "For drivers whose dynamic state is wrong, which DXVK 2.7 and newer use",
                listOf(Value("auto", "Automatic"), Value("on", "Always", mapOf("WRAPPER_EDS_EMU" to "1")), Value("off", "Never", mapOf("WRAPPER_EDS_EMU" to "0"))),
            ),
            Extra(
                "int64", "64-bit integers in shaders", "For a driver without them, DXVK 2.7 and newer need them",
                listOf(Value("auto", "Automatic"), Value("on", "Always", on("WRAPPER_FORCE_INT64_EMU")), Value("off", "Never", on("WRAPPER_NO_INT64_EMU"))),
            ),
            switch("fullBarriers", "Full barriers", "Waits for more between steps; for flicker and torn pictures, slower", "WRAPPER_FULL_BARRIERS"),
            switch("forceDxvk3", "DXVK 3 on old Mali", "Starts DXVK 3 on Mali G52, G71 and G76 although they lack features it asks for", "WRAPPER_FORCE_DXVK3"),
            switch("dualSource", "Dual-source blending", "Always draw it in two passes; for drivers that blend it wrongly", "WRAPPER_FORCE_DUALSRC_EMU"),
            switch("mdi", "Multi-draw", "Always draw one by one; for drivers that mishandle it", "WRAPPER_FORCE_MDI_EMU"),
        ) + TUNING + listOf(
            off("foldVertex", "Geometry shader clean-up", "Folds the per-vertex values of geometry and tessellation shaders, which crash Mali's compiler; off hands them over as they are", "WRAPPER_NO_FOLD"),
            off("shaderPrep", "Shader preparation for Mali", "Rewrites shaders for Mali's driver; off hands them over untouched, to find a fault", "WRAPPER_NO_SHADER_PREP"),
            off("clipEmulation", "Clip and cull emulation", "Done in the shader; off leaves clip and cull distances to the driver", "WRAPPER_NO_CLIP_EMU"),
            Extra(
                "submitBarrier", "Barrier at each submit", "A wait at the end of every batch of commands; slower, for flicker",
                listOf(Value("auto", "Automatic"), Value("on", "Always", mapOf("WRAPPER_SUBMIT_BARRIER" to "1")), Value("off", "Never", mapOf("WRAPPER_SUBMIT_BARRIER" to "0"))), true,
            ),
        ),
    )

    /** The wrapper GameNative ships; it takes the settings of Orion's page, and has a texture quality of its own. */
    val GAMENATIVE = Wrapper(
        "gamenative", "GameNative", "From the GameNative app, built for Adreno and Mali",
        "graphics_driver/wrapper-gamenative.tzst", Kind.ARCHIVE,
        Asset(
            listOf("https://raw.githubusercontent.com/utkarshdalal/GameNative/b4854de669932a1f3bd769c5604389cf614d6d4a/app/src/legacy/assets/graphics_driver/wrapper-gamenative.tzst"),
            1163691, "a6fb9e2948d4133cb603a9138ea2e422a6c462f834ef384a2a4fd2ab571e2557", 4_300_000,
        ),
        ALL,
        listOf(
            Extra(
                "quality", "Texture quality", "How finely converted textures are stored",
                listOf(Value("auto", "Automatic"), Value("low", "Low", mapOf("WRAPPER_ASTC_BLOCK" to "8x8")), Value("high", "High", mapOf("WRAPPER_ASTC_BLOCK" to "4x4"))),
            ),
        ) + TUNING,
    )

    val FRISTONERR = Wrapper(
        "fristonerr", "FristOneRR", "Made for FristOneRR's PanVK driver on Mali; may not start on the phone's own driver",
        "graphics_driver/wrapper-fristonerr.tzst", Kind.ARCHIVE,
        Asset(
            listOf("https://github.com/FristOneRR-Admin/FristOneRR-Wrapperv1/releases/download/v3.1.0/wrapper-fristonerr.tzst"),
            3981564, "b61cab354a3400cab5ffcc6c4d9312062bc096777d1f9c08e851456a1355b69a", 15_100_000,
        ),
        setOf(Feature.CARD, Feature.MEMORY, Feature.PRESENT_WAIT),
        listOf(
            DEPTH, ONE_BY_ONE,
            force("clip", "Clip distance", "Shader clip planes", "FORCE_CLIP_DISTANCE", "DISABLE_CLIP_DISTANCE"),
            force("barriers", "Optimisation barriers", "Keeps the driver's shader compiler from moving code across them", "FORCE_OPTIMIZATION_BARRIERS", "DISABLE_OPTIMIZATION_BARRIERS"),
            force("specConstants", "Composite constants", "For shaders whose constants the driver gets wrong", "FORCE_SPEC_COMPOSITE_CONSTANTS", "DISABLE_SPEC_COMPOSITE_CONSTANTS"),
            switch("optShaders", "Optimise shaders", "Runs the SPIR-V optimiser on every shader; slower to load", "OPT_SHADERS"),
            Extra(
                "externalFd", "Memory sharing", "Turn off for a driver that cannot share memory as file descriptors",
                listOf(Value("auto", "Automatic"), Value("off", "Off", on("DISABLE_EXTERNAL_FD"))),
            ),
            CPU_BCN,
        ),
    )

    /** A bare build: it reads few variables, and no graphics card or memory limit among them. */
    val LEEGAO = Wrapper(
        "leegao", "leegao", "The bionic Vulkan wrapper the others are made from; the least it can be told",
        "graphics_driver/wrapper-leegao.zip", Kind.LIBRARY,
        Asset(
            listOf("https://github.com/leegao/bionic-vulkan-wrapper/releases/download/ETC2-Milestone-2/libvulkan_wrapper_5_25_26.so.zip"),
            3092726, "7f151f94731b358bdbe70f3f30ae252afdf3fd41d56c2986bcabafddf773f597", 8_800_000,
        ),
        emptySet(),
        listOf(DEPTH, ONE_BY_ONE, CPU_BCN),
    )

    val all: List<Wrapper> = listOf(ORION_WRAPPER, GAMENATIVE, FRISTONERR, LEEGAO)

    fun byId(id: String?): Wrapper = all.firstOrNull { it.id == id }
        ?: id?.takeIf { it.startsWith("wrapper-") }?.let { installed ->
            // a wrapper laid in by the file manager: a plain build that takes the common settings
            Wrapper(
                installed, installed.removePrefix("wrapper-").replaceFirstChar { it.uppercase() },
                "A wrapper pack installed from a file", "graphics_driver/$installed.tzst",
                Kind.ARCHIVE, null, setOf(Feature.CARD, Feature.MEMORY), TUNING,
            )
        } ?: ORION_WRAPPER

    /**
     * The wrapper a container runs on. DXML talks to the phone's driver through Orion's own wrapper only, whatever
     * the setting says.
     */
    @JvmStatic
    fun of(config: Map<String, String>, dxml: Boolean): Wrapper = if (dxml) ORION_WRAPPER else byId(config[KEY])

    /** A download that is not in the list the server gives: the pack of a wrapper from elsewhere. */
    @JvmStatic
    fun pack(id: String): Pack? = all.firstOrNull { it.pack == id }?.let { Pack(id, 1, it.asset!!, true, 0, "${it.title} wrapper", "") }

    @JvmStatic
    fun title(id: String): String? = all.firstOrNull { it.pack == id }?.let { "the ${it.title} wrapper" }

    /**
     * Adds what [wrapper] is told beyond the settings every wrapper takes, and takes out what it would not understand.
     * [bcnLayer] is whether Orion's own layer converts the BC textures, so that the wrapper need not.
     */
    @JvmStatic
    fun adapt(wrapper: Wrapper, config: Map<String, String>, env: EnvVars, bcnMode: String, bcnLayer: Boolean) {
        for (extra in wrapper.extras) {
            val chosen = config[extra.key].orEmpty().ifEmpty { extra.default }
            val value = extra.values.firstOrNull { it.value == chosen } ?: extra.values.first()
            value.env.forEach { (name, text) -> env.put(name, text) }
        }
        when (wrapper.id) {
            FRISTONERR.id -> {
                // it has no variable for the wait, the texture memory or the cache of the others
                if (config["disablePresentWait"] == "1") env.put("NO_PRESENT_WAIT", "1")
                if (bcnLayer || bcnMode == "none") env.put("NO_BCN_EMULATION", "1") else if (bcnMode == "full") env.put("FORCE_BCN_EMULATION", "1")
            }
            LEEGAO.id -> env.get("WRAPPER_VK_VERSION")?.takeIf { it.isNotEmpty() }?.let { env.put("MESA_VK_VERSION_OVERRIDE", it) }
        }
        if (Feature.SHARED_MEMORY !in wrapper.features) env.remove("WRAPPER_RESOURCE_TYPE")
        if (Feature.CARD !in wrapper.features) listOf("WRAPPER_DEVICE_NAME", "WRAPPER_DEVICE_ID", "WRAPPER_VENDOR_ID").forEach(env::remove)
        if (Feature.MEMORY !in wrapper.features) env.remove("WRAPPER_VMEM_MAX_SIZE")
        if (Feature.PRESENT_WAIT !in wrapper.features) env.remove("WRAPPER_DISABLE_PRESENT_WAIT")
    }

    private fun record(root: File) = File(root, ".orion/applied-wrapper")

    /** The wrapper whose files are in the system now: Orion's unless something else was unpacked over it. */
    fun current(root: File): String = runCatching { record(root).readText().trim() }.getOrDefault(ORION).ifEmpty { ORION }

    /** Orion's own pack was unpacked: it replaced whatever was there. */
    @JvmStatic
    fun forget(root: File) {
        record(root).delete()
    }

    private fun note(root: File, id: String) {
        val file = record(root)
        file.parentFile?.mkdirs()
        file.writeText(id)
    }

    /**
     * Puts [wrapper]'s files in the system if they are not there. A pack that is not on the phone leaves things as they
     * are. An unpacking that stops halfway is redone at the next start, whichever wrapper that start wants.
     */
    @JvmStatic
    @Throws(IOException::class)
    fun apply(context: Context, root: File, wrapper: Wrapper) {
        if (current(root) == wrapper.id) return
        val id = wrapper.pack ?: AppliedPacks.WRAPPER
        // a wrapper laid in from a file may be the other shape than the one its name says: a .zip
        // holding libvulkan_wrapper.so where a .tzst was expected, or the other way round
        var actualId = id
        var library = wrapper.kind == Kind.LIBRARY
        if (!Packs.exists(context, actualId)) {
            val other = when {
                id.endsWith(".tzst") -> id.dropLast(5) + ".zip"
                id.endsWith(".zip") -> id.dropLast(4) + ".tzst"
                else -> null
            }
            if (other != null && Packs.exists(context, other)) {
                actualId = other
                library = other.endsWith(".zip")
            }
        }
        if (!Packs.exists(context, actualId)) throw IOException("The ${wrapper.title} wrapper is not on this phone")
        note(root, BROKEN)
        if (library) {
            ZipInputStream(Packs.open(context, actualId)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null && entry.name.substringAfterLast('/') != LIBRARY) entry = zip.nextEntry
                if (entry == null) throw IOException("$LIBRARY is not in the ${wrapper.title} wrapper's file")
                val target = File(root, "usr/lib/$LIBRARY")
                val part = File(target.path + ".part")
                part.outputStream().use { zip.copyTo(it) }
                part.setReadable(true, false)
                part.setExecutable(true, false)
                if (!part.renameTo(target)) {
                    target.delete()
                    if (!part.renameTo(target)) throw IOException("Could not put the ${wrapper.title} wrapper in place")
                }
            }
        } else TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context, actualId, root)
        if (wrapper.pack == null) AppliedPacks.mark(context, root, id) else note(root, wrapper.id)
        if (wrapper.pack == null) forget(root)
    }
}
