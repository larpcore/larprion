package com.orion.emu.library

import android.content.Context
import com.orion.emu.R
import com.orion.emu.box64.Box64PresetManager
import com.orion.emu.contents.AdrenotoolsManager
import com.orion.emu.contents.BundledTurnip
import com.orion.emu.contents.ContentProfile.ContentType
import com.orion.emu.contents.ContentsManager
import com.orion.emu.core.CpuTopology
import com.orion.emu.core.DefaultVersion
import com.orion.emu.core.FileUtils
import com.orion.emu.core.GPUInformation
import com.orion.emu.core.KeyValueSet
import com.orion.emu.core.Packs
import com.orion.emu.core.StringUtils
import com.orion.emu.fexcore.FEXCorePresetManager
import com.orion.emu.inputcontrols.InputControlsManager
import com.orion.emu.midi.MidiManager
import com.orion.emu.widget.TouchscreenGestures
import org.json.JSONArray
import java.io.File

/** A value that can be stored, with the words it is shown in. */
data class Choice(val value: String, val label: String)

/** What can be chosen in the settings: the versions the app brings and the ones the user installed. Read off the main thread. */
class SetupChoices(context: Context, val arm64ec: Boolean) {

    private val app = context.applicationContext
    private val contents = ContentsManager(app).apply { syncContents() }

    private fun bundled(array: Int): List<String> = app.resources.getStringArray(array).toList()

    /** Installed packages of a kind, as "name-code". */
    private fun installed(type: ContentType): List<String> =
        contents.getProfiles(type).orEmpty().map { ContentsManager.getEntryName(it).substringAfter('-') }

    private fun plain(values: List<String>) = values.distinct().map { Choice(it, it) }

    val dxml: List<Choice> = plain(
        bundled(R.array.dxml_version_entries).filter { it.contains("arm64ec") == arm64ec } + installed(ContentType.CONTENT_TYPE_DXML),
    )

    // a version whose pack is not on the phone is offered only if the list of downloads has it, and says so
    val dxvk: List<Choice> = OptionalPacks.offer(
        app, bundled(R.array.dxvk_version_entries).filter { arm64ec || !it.contains("arm64ec") }, { OptionalPacks.dxvk(it) },
    ) + plain(installed(ContentType.CONTENT_TYPE_DXVK).filter { arm64ec || !it.contains("arm64ec") })

    val vkd3d: List<Choice> = (OptionalPacks.offer(app, bundled(R.array.vkd3d_version_entries), { if (it == "None") null else OptionalPacks.vkd3d(it) }) +
        contents.getProfiles(ContentType.CONTENT_TYPE_VKD3D).orEmpty().map { "${it.verName}-${it.verCode}".let { name -> Choice(name, name) } })
        .distinctBy { it.value }.map { if (it.value == "None") Choice("None", "Off") else it }

    val fexcore: List<Choice> = plain(bundled(R.array.fexcore_version_entries) + installed(ContentType.CONTENT_TYPE_FEXCORE))

    val box64ec: List<Choice> = listOf(Choice("", "Off (use FEXCore)")) + plain(installed(ContentType.CONTENT_TYPE_BOX64EC))

    /** The DirectDraw wrappers that come as packages. */
    val d7vk: List<Choice> = contents.getProfiles(ContentType.CONTENT_TYPE_D7VK).orEmpty()
        .map { Choice("d7vk-${it.verName}-${it.verCode}", "D7VK ${it.verName.removePrefix("d7vk-")}") }

    val box64: List<Choice> = OptionalPacks.offer(
        app, if (arm64ec) bundled(R.array.wowbox64_version_entries) else bundled(R.array.box64_version_entries), { OptionalPacks.box64(it, arm64ec) },
    ) + plain(if (arm64ec) installed(ContentType.CONTENT_TYPE_WOWBOX64) else installed(ContentType.CONTENT_TYPE_BOX64))

    val fexcorePresets: List<Choice> = FEXCorePresetManager.getPresets(app).map { Choice(it.id, it.name) }

    val box64Presets: List<Choice> = Box64PresetManager.getPresets("box64", app).map { Choice(it.id, it.name) }

    /** The Vulkan wrappers, the ones that are not on the phone marked with the size of their download. */
    val wrappers: List<Choice> = buildList {
        addAll(OptionalPacks.offer(app, VulkanWrappers.all.map { it.id }, { VulkanWrappers.byId(it).pack }))
        // wrapper packs installed from files, whose names the manifest does not know
        val known = VulkanWrappers.all.map { it.id }.toSet() + VulkanWrappers.all.mapNotNull { it.pack }
        val folder = File(Packs.folder(app), "graphics_driver")
        folder.listFiles()?.filter { it.isFile && (it.extension == "tzst" || it.extension.equals("zip", true)) }?.forEach { pack ->
            val id = pack.name.removeSuffix(".tzst").removeSuffix(".zip")
            if (id !in known && "graphics_driver/${pack.name}" !in known && VulkanWrappers.byId(id).id == id) add(Choice(id, id))
        }
    }.distinctBy { it.value }
        .map { Choice(it.value, VulkanWrappers.byId(it.value).title + it.label.removePrefix(it.value)) }

    /** The wrappers that are not on the phone yet, and whether there is no way to get them now. */
    val wrappersToFetch: Set<String> = VulkanWrappers.all.filter { it.pack != null && !Packs.exists(app, it.pack) }.map { it.id }.toSet()
    val offline: Boolean = !Connection.possible(app)

    val drivers: List<Choice> = (listOf(DefaultVersion.WRAPPER) + BundledTurnip.fitting(app) + AdrenotoolsManager(app).enumarateInstalledDrivers())
        .distinct().map { Choice(it, BundledTurnip.title(it)) }

    /** Looked at each time: one can be added while the settings are open. */
    fun soundFonts(): List<Choice> = listOf(Choice("", "Off"), Choice(MidiManager.DEFAULT_SF2_FILE, "Built in")) +
        MidiManager.getSoundFontDir(app).listFiles().orEmpty().map { Choice(it.name, it.name.substringBeforeLast('.')) }

    val controlProfiles: List<Choice> = InputControlsManager(app).profiles.map { Choice(it.id.toString(), it.name) }.let { layouts ->
        val at = layouts.indexOfFirst { it.label == "Virtual Gamepad" }.let { if (it < 0) layouts.size else it + 1 }
        listOf(Choice("", "None")) + layouts.take(at) + Choice(TouchscreenGestures.CHOICE, "Touchscreen mouse") + layouts.drop(at)
    }

    /** The graphics cards a game can be told it runs on. The file lists some twice; a list keyed by name would crash on them. */
    val cards: List<String> = runCatching {
        val list = JSONArray(FileUtils.readString(app, "gpu_cards.json"))
        List(list.length()) { list.getJSONObject(it).getString("name") }.distinct()
    }.getOrDefault(emptyList())

    /** The Windows components a container can take from Windows instead of Wine, with their names. */
    fun componentName(id: String): String = StringUtils.getString(app, id) ?: id

    val componentIds: List<String> = KeyValueSet(com.orion.emu.container.Container.DEFAULT_WINCOMPONENTS)
        .map { it[0] }.filter { it != "builtinDecoder" && it != "softwareDecoding" }

    val locales: List<Choice> = listOf(Choice("", "The phone's")) + bundled(R.array.some_lc_all).map { Choice("$it.UTF-8", it.replace('_', '-')) }

    /** Slow: asks the driver itself. */
    fun extensions(driver: String): List<String> = runCatching { GPUInformation.enumerateExtensions(driver, app).toList().sorted() }.getOrDefault(emptyList())

    val isQualcomm: Boolean = GPUInformation.getVendorID(null, null) == 0x5143

    val processors: Int = Runtime.getRuntime().availableProcessors()

    private val coreFreqsKhz: List<Long?> = CpuTopology.coreFreqsKhz(processors)

    /** The processor cores of the phone with their top speed in GHz, where the phone tells. */
    val coreSpeeds: List<String?> = coreFreqsKhz.map { freq -> freq?.let { "%.1f".format(it / 1_000_000.0) } }

    val performanceCpuList: String = CpuTopology.format(CpuTopology.performanceCores(processors, coreFreqsKhz))

    val allCpuList: String = CpuTopology.format((0 until processors).toList())
}
