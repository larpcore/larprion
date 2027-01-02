package com.orion.emu.ui

import android.view.KeyEvent
import kotlinx.coroutines.delay
import com.orion.emu.library.wineName
import android.text.format.Formatter
import androidx.compose.runtime.mutableIntStateOf
import com.orion.emu.library.Footprint
import com.orion.emu.library.OptionalPacks
import com.orion.emu.library.VulkanWrappers
import com.orion.emu.library.Outside
import com.orion.emu.library.DxvkOverlay
import com.orion.emu.container.Container
import com.orion.emu.core.DefaultVersion
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Icon
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.orion.emu.library.Choice
import com.orion.emu.library.DeviceScreen
import com.orion.emu.library.DosPaths
import com.orion.emu.library.GameEngine
import com.orion.emu.library.Option
import com.orion.emu.library.Parts
import com.orion.emu.library.Setup
import com.orion.emu.library.SetupChoices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Section(val title: String, val icon: ImageVector, val inGame: Boolean = true, val inContainer: Boolean = true) {
    GAME("Game", Icons.Pad, inContainer = false),
    GENERAL("General", Icons.Sliders, inGame = false),
    DISPLAY("Display", Icons.Monitor),
    DIRECT3D("Direct3D", Icons.Cube),
    DRIVER("Driver", Icons.Card),
    TEXTURES("Textures", Icons.Picture),
    SOUND("Sound", Icons.Speaker),
    PROCESSOR("Processor", Icons.Cpu),
    WINE("Wine", Icons.Wine),
    LOGS("Logs", Icons.Terminal),
    DRIVES("Drives", Icons.Disk, inGame = false),
    VARIABLES("Variables", Icons.Braces),
}

/** The stored names of the settings. */
private object O {
    val name = Option("name")
    val screen = Option("screenSize", fallback = Container.DEFAULT_SCREEN_SIZE)
    val displayBackend = Option("displayBackend", fallback = "egl")
    val pureDisplayX = Option("pureDisplayX", fallback = "0")
    val stretch = Option("fullscreenStretched", fallback = "0")
    val filter = Option("eglConfig", "textureFilter", "linear")
    val surface = Option("eglConfig", "surfaceFormat", "bgra8")
    val software = Option("eglConfig", "softwareDisplay", "0")
    val syncMode = Option(com.orion.emu.core.WineSync.KEY, fallback = com.orion.emu.core.WineSync.DEFAULT)

    val wrapper = Option("dxwrapper")
    fun dx(part: String, fallback: String = "") = Option("dxwrapperConfig", part, fallback)
    val dxmlVersion = dx("dxmlVersion")
    val dxmlHud = dx("dxmlHud", "0")
    val orionOverlay = Option("orionOverlay")
    val dxmlTheme = dx("dxmlHudTheme", "glass")
    val dxmlLimit = dx("dxmlFrameLimit", "off")
    val dxvkVersion = dx("version")
    val dxvkLimit = dx("framerate", "0")
    val async = dx("async", "0")
    val asyncCache = dx("asyncCache", "0")
    val vkd3d = dx("vkd3dVersion", DefaultVersion.VKD3D)
    val vkd3dLevel = dx("vkd3dLevel", "12_1")
    val ddraw = dx("ddrawrapper", "none")
    val renderer = dx("renderer", "gl")
    val csmt = dx("csmt", "3")
    val strictMath = dx("strict_shader_math", "1")
    val offscreen = dx("OffscreenRenderingMode", "fbo")
    val card = dx("gpuName", "NVIDIA GeForce GTX 480")
    val videoMemory = dx("videoMemorySize", "2048")
    val dxvkHud = dx("dxvkHud", "")

    fun gfx(part: String, fallback: String = "") = Option("graphicsDriverConfig", part, fallback)
    val vkWrapper = gfx("wrapper", VulkanWrappers.ORION)
    val driver = gfx("version", Setup.SYSTEM_DRIVER)
    val vulkan = gfx("vulkanVersion", "1.3")
    val shownCard = gfx("gpuName", "Device")
    val memory = gfx("maxDeviceMemory", "0")
    val present = gfx("presentMode", "mailbox")
    val syncFrame = gfx("syncFrame", "0")
    val noPresentWait = gfx("disablePresentWait", "0")
    val resource = gfx("resourceType", "auto")
    val hidden = gfx("blacklistedExtensions")

    fun bcn(part: String, fallback: String) = Option("bcnConfig", part, fallback)
    val bcnMode = bcn("bcnEmulation", "auto")
    val bcnCache = bcn("bcnEmulationCache", "0")
    val direct = bcn("directTranscode", "1")
    val keepRaw = bcn("keepRawBlocks", "0")
    val lowMem = bcn("lowMem", "0")
    val astc12 = bcn("lowMemAstc12", "0")

    val ramBoosterEnabled = Option("ramBoosterEnabled", fallback = "0")
    val ramBoosterToast = Option("ramBoosterToastEnabled", fallback = "1")
    val ramBoosterProfile = Option("ramBoosterProfile", fallback = "smart")
    val sustainedPerformance = Option("sustainedPerformance", fallback = "0")

    val audio = Option("audioDriver", fallback = "pulseaudio")
    val soundFont = Option("midiSoundFont")
    val microphone = Option("microphone", fallback = "0")

    val emulator = Option("emulator", fallback = "fexcore")
    val fexVersion = Option("fexcoreVersion")
    val fexPreset = Option("fexcorePreset")
    val boxVersion = Option("box64Version")
    val box64ecVersion = Option("box64ecVersion")
    val boxPreset = Option("box64Preset")
    val forceSsbs = Option("forceSsbs", fallback = "1")
    val cores = Option("cpuList")
    val cores32 = Option("cpuListWoW64")
    val syncCpuTopology = Option("syncCpuTopology", fallback = "0")

    fun component(id: String) = Option("wincomponents", id, "0")
    val decoder = component("builtinDecoder").copy(fallback = "gstreamer")
    val softDecoding = component("softwareDecoding")
    val language = Option("lc_all")
    val services = Option("startupSelection", fallback = "1")
    val blockNetwork = Option("blockNetwork", fallback = "0")
    val runAsAdmin = Option("runAsAdmin", fallback = "0")
    val mouseWarp = Option("mouseWarp", fallback = "disable")
    val desktop = Option("desktopTheme", fallback = "LIGHT,IMAGE,#0277bd")
    val drives = Option("drives")

    fun log(part: String, fallback: String = "default") = Option("logConfig", part, fallback)

    val arguments = Option("execArgs")
    val tell = Option("tellResolution", fallback = "1")
    val fake = Option("fakeResolution")
    val controls = Option("controlsProfile")
    val touchScreen = Option("simTouchScreen", fallback = "0")
    val relative = Option("relativeMouse", fallback = "1")
    val joysticks = Option("dynamicJoysticks", fallback = "0")
    val directController = Option("directController", fallback = "1")
    val stickUpdateRate = Option("stickUpdateRate", fallback = "auto")
    val controllerIdentity = Option("controllerIdentity", fallback = "generic")
    val rumbleTarget = Option("rumbleTarget", fallback = "controller")
    val rumbleIntensity = Option("rumbleIntensity", fallback = "100")
    val rumbleMotors = Option("rumbleMotors", fallback = "both")
    val variables = Option("envVars")
    val dllOverrides = Option("dllOverrides")
}

private class Loaded(val setup: Setup, val choices: SetupChoices, val engine: GameEngine?)

@Composable
fun SetupScreen(model: LibraryViewModel, host: Host, containerId: Int, gameId: String?, wide: Boolean, section: String? = null) {
    val game = gameId?.let(model::game)
    val loaded by produceState<Loaded?>(null, containerId, gameId, game == null) {
        value = withContext(Dispatchers.IO) {
            if (gameId != null && game == null) return@withContext null
            val setup = model.library.setup(containerId, game) ?: return@withContext null
            Loaded(setup, SetupChoices(host.activity, setup.arm64ec), game?.program?.let(GameEngine::of))
        }
    }
    val ready = loaded
    if (ready == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Amber) }
        return
    }
    val editor = remember(ready) { SetupEditor(ready.setup, ready.choices) { setup, changes -> model.saveSetup(setup, changes) } }
    Page(model, host, editor, ready.engine, wide, section)
    editor.dialog?.invoke()
}

@Composable
private fun Page(model: LibraryViewModel, host: Host, editor: SetupEditor, engine: GameEngine?, wide: Boolean, start: String?) {
    val setup = editor.setup
    val sections = remember(setup.isGame) { Section.entries.filter { if (setup.isGame) it.inGame else it.inContainer } }
    var chosen by rememberSaveable { mutableStateOf(sections.firstOrNull { it.name == start }?.name ?: sections.first().name) }
    val section = sections.firstOrNull { it.name == chosen } ?: sections.first()
    val scrolls = remember { sections.associateWith { ScrollState(0) } }
    val tick = rememberTick()
    val select = { it: Section ->
        if (it != section) tick()
        chosen = it.name
    }
    val turn = { by: Int -> select(sections[(sections.indexOf(section) + by).coerceIn(0, sections.lastIndex)]) }
    PadButton(KeyEvent.KEYCODE_BUTTON_L1, "Sections") { turn(-1) }
    PadButton(KeyEvent.KEYCODE_BUTTON_R1) { turn(1) }
    // the focus follows to the name of the section, whether what it lay on went away or not
    val pad = LocalPadScope.current
    LaunchedEffect(section) {
        if (Pad.active) {
            delay(350)
            pad?.memory?.value = null
            pad?.back = null
            pad?.enter()
        }
    }

    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    val screen = LocalScreenful.current
    val page = PaddingValues(
        start = safe.calculateStartPadding(direction) + screen.gutter, end = safe.calculateEndPadding(direction) + screen.gutter,
        top = safe.calculateTopPadding() + 10.dp, bottom = safe.calculateBottomPadding() + 16.dp,
    )
    val title = if (setup.isGame) setup.title else editor[O.name].ifEmpty { setup.title }

    PinnedPage(
        page, scrolled = { scrolls.getValue(section).value > 0 },
        header = {
            ScreenTitle(title, if (setup.isGame) "This game's settings" else "Container settings", Modifier.widthIn(max = 940.dp), onBack = { model.back() })
            if (!wide) Box(Modifier.fillMaxWidth().glass(CircleShape).padding(3.dp).clip(CircleShape)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    sections.forEach { Tab(it, it == section, Modifier) { select(it) } }
                }
            }
        },
    ) { inner ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Row(Modifier.widthIn(max = 940.dp).fillMaxSize().padding(start = inner.calculateStartPadding(direction), end = inner.calculateEndPadding(direction))) {
                if (wide) {
                    Box(Modifier.width(158.dp).fillMaxHeight().padding(top = inner.calculateTopPadding(), bottom = inner.calculateBottomPadding())) {
                        val shape = RoundedCornerShape(20.dp)
                        Column(
                            Modifier.fillMaxWidth().glass(shape).verticalScroll(rememberScrollState()).padding(5.dp),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) { sections.forEach { Tab(it, it == section, Modifier.fillMaxWidth()) { select(it) } } }
                    }
                    Spacer(Modifier.width(14.dp))
                }
                AnimatedContent(
                    section, Modifier.weight(1f).fillMaxHeight(),
                    transitionSpec = { (fadeIn(tween(220, delayMillis = 50)) + slideInVertically(tween(300)) { it / 24 }) togetherWith fadeOut(tween(90)) },
                    label = "section",
                ) { shown ->
                    Column(
                        Modifier.fillMaxSize().verticalScroll(scrolls.getValue(shown))
                            .padding(top = inner.calculateTopPadding(), bottom = inner.calculateBottomPadding()),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        when (shown) {
                            Section.GAME -> editor.GameSection(model, engine)
                            Section.GENERAL -> editor.GeneralSection(model, host)
                            Section.DISPLAY -> editor.DisplaySection(model)
                            Section.DIRECT3D -> editor.Direct3DSection(model)
                            Section.DRIVER -> editor.DriverSection()
                            Section.TEXTURES -> editor.TextureSection()
                            Section.SOUND -> editor.SoundSection(model, host)
                            Section.PROCESSOR -> editor.ProcessorSection()
                            Section.WINE -> editor.WineSection(model, host)
                            Section.LOGS -> editor.LogSection { model.open(Screen.LogManager) }
                            Section.DRIVES -> editor.DriveSection()
                            Section.VARIABLES -> editor.VariableSection()
                        }
                    }
                }
            }
        }
    }
}

/** One section's name and icon in the strip or the rail; only the chosen one has a face of its own. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tab(section: Section, chosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(chosen) { if (chosen) view.bringIntoView() }
    val tint = if (chosen) OnAmber else InkSoft
    Row(
        modifier.bringIntoViewRequester(view).padStart(chosen).pressable(role = Role.Tab, ring = if (chosen) Color.White else Amber, onClick = onClick).clip(CircleShape)
            .then(if (chosen) Modifier.background(AccentBrush) else Modifier)
            .heightIn(min = 32.dp).padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(section.icon, null, Modifier.size(16.dp), tint = tint)
        Spacer(Modifier.width(7.dp))
        Text(section.title, color = tint, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
private fun Note(text: String) {
    Text(text, Modifier.padding(horizontal = 16.dp), color = InkFaint, style = MaterialTheme.typography.bodySmall.copy(shadow = Halo))
}

private fun values(vararg pairs: Pair<String, String>) = pairs.map { Choice(it.first, it.second) }

// ---------------------------------------------------------------- the sections

@Composable
private fun SetupEditor.GameSection(model: LibraryViewModel, engine: GameEngine?) {
    SettingsGroup("HUD") {
        Switch("Orion HUD", O.orionOverlay, "Frame rate, processor and graphics, drawn by Orion", icon = Icons.Levels)
    }
    SettingsGroup("Starting") {
        val arguments = this@GameSection[O.arguments]
        SettingRow("Launch arguments", value = arguments.ifEmpty { "None" }, own = own(O.arguments), onClick = {
            dialog = { ArgumentsDialog() }
        }, icon = Icons.Terminal)
        if (engine != null) Switch("Start at this resolution", O.tell, "Passed to ${engine.title} when the game starts", icon = Icons.Begin)
    }
    SettingsGroup("Controls") {
        Pick("Touch controls", O.controls, choices.controlProfiles, icon = Icons.Pad)
        Switch("Taps go where you touch", O.touchScreen, "The screen acts as the game's own touch screen", icon = Icons.Target)
        Switch("Relative mouse", O.relative, "For games that turn the camera with the mouse", icon = Icons.Mouse)
        Switch("Floating sticks", O.joysticks, "They appear under your thumb instead of staying put", icon = Icons.Stick)
    }
    SettingsGroup("Game controller") {
        Switch("Direct controller", O.directController, "Games read the controller directly (XInput and DirectInput alike); on by default", icon = Icons.Pad)
        if (this@GameSection[O.directController] == "1") {
            Pick(
                "Stick updates", O.stickUpdateRate,
                values("auto" to "Auto", "30" to "Up to 30 per second", "60" to "Up to 60 per second", "90" to "Up to 90 per second", "120" to "Up to 120 per second"),
                detail = "Caps stick and trigger event frequency; buttons always send immediately",
                icon = Icons.Speed,
            )
            Pick(
                "Controller identity", O.controllerIdentity,
                values("generic" to "Generic", "xbox360" to "Xbox 360", "xbox_one" to "Xbox One", "ps4" to "DualShock 4", "ps5" to "DualSense"),
                detail = "Device name and USB ID shown to games",
                icon = Icons.Badge,
            )
            Pick(
                "Rumble target", O.rumbleTarget,
                values("controller" to "Controller", "phone" to "Phone", "both" to "Both", "off" to "Off"),
                detail = "Where the game's force feedback vibrates",
                icon = Icons.Vibrate,
            )
            if (this@GameSection[O.rumbleTarget] != "off") {
                Pick(
                    "Rumble intensity", O.rumbleIntensity,
                    listOf("25", "50", "75", "100").map { Choice(it, "$it%") },
                    custom = Custom("Rumble intensity", "Percent from 0 to 100", "Another percentage…") { typed ->
                        typed.trim().removeSuffix("%").trim().toIntOrNull()?.coerceIn(0, 100)?.toString()
                            ?: null.also { model.message = "Write a percentage from 0 to 100" }
                    },
                    label = { "$it%" },
                    icon = Icons.Levels,
                )
                Pick(
                    "Rumble motors", O.rumbleMotors,
                    values("both" to "Both (PC-accurate)", "strong" to "Strong motor only", "weak" to "Weak motor only", "combined" to "Combined"),
                    icon = Icons.Sliders,
                )
            }
        }
    }
    if (setup.base != null && setup.values != setup.base) SettingsGroup(null) {
        SettingRow("Use the container's settings for everything", detail = "Forget all of this game's own values", onClick = {
            val game = setup.gameId?.let(model::game) ?: return@SettingRow
            dialog = {
                ForgetDialog(game.name, ::close) {
                    close()
                    model.resetSettings(game)
                    model.back()
                }
            }
        }, icon = Icons.Undo)
    }
    Note("A lit icon marks what this game keeps for itself. Everything else follows its container.")
}

private val ARGUMENTS = listOf("-windowed", "-force-d3d11", "-force-d3d9", "-force-dx9", "-force-gfx-direct", "-force-d3d11-singlethreaded", "/d3d9", "-dx11", "-nosplash", "-novid")

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SetupEditor.ArgumentsDialog() {
    var text by remember { mutableStateOf(this[O.arguments]) }
    GlassDialog(
        "Launch arguments", ::close,
        actions = {
            ButtonRow {
                GlassButton("Cancel", onClick = ::close)
                AccentButton("Save") {
                    set(O.arguments, text.trim())
                    close()
                }
            }
        },
    ) {
        GlassField(text, { text = it }, "-windowed")
        Spacer(Modifier.height(12.dp))
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ARGUMENTS.forEach { argument ->
                val on = argument in text.split(' ')
                GlassButton(argument, tint = if (on) Amber else InkSoft) {
                    text = if (on) text.split(' ').filter { it != argument }.joinToString(" ") else "$text $argument".trim()
                }
            }
        }
    }
}

@Composable
private fun SetupEditor.GeneralSection(model: LibraryViewModel, host: Host) {
    SettingsGroup("Container") {
        val name = this@GeneralSection[O.name]
        SettingRow("Name", value = name, onClick = {
            dialog = {
                TextDialog("Name", name, "Name", "Rename", ::close) {
                    set(O.name, it)
                    close()
                }
            }
        }, icon = Icons.Tag)
        SettingRow("Wine version", detail = "Chosen when the container is made", value = wineName(setup.values["wineVersion"].orEmpty()), trailing = {}, mark = wineMark(setup.values["wineVersion"].orEmpty()))
    }
    SettingsGroup(null) {
        SettingRow("Open the desktop", detail = "Install programs, change things inside Wine", onClick = { model.library.openDesktop(host.activity, setup.containerId) }, icon = Icons.Monitor)
    }
    val context = LocalContext.current
    var cleared by remember { mutableIntStateOf(0) }
    val space by produceState<Footprint?>(null, setup.containerId, cleared) {
        value = withContext(Dispatchers.IO) { runCatching { Outside(context).footprint(setup.containerId) }.getOrNull() }
    }
    fun bytes(count: Long) = Formatter.formatShortFileSize(context, count)
    SettingsGroup("Storage") {
        SettingRow("Drive C", detail = "What is installed inside this container", value = space?.let { bytes(it.drive) } ?: "…", icon = Icons.Disk)
        SettingRow("Cache", detail = "Clearing it is safe: it is made again as needed", value = space?.let { bytes(it.cache) } ?: "…", icon = Icons.Trash, onClick = {
            model.clearCache(setup.containerId) { cleared++ }
        })
    }
}

/** The plain warning shown while Pure DisplayX is on: it skips Orion's renderer entirely. */
@Composable
private fun PureDisplayXWarning() {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(10.dp)).background(Amber.copy(alpha = 0.12f)).padding(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(Icons.Block, null, Modifier.size(18.dp), tint = Amber)
        Spacer(Modifier.width(10.dp))
        Column {
            Text("Warning", color = Amber, style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(2.dp))
            Text(
                "Pure DisplayX sends the game's frames straight to the screen, bypassing Orion's renderer. Upscaling, frame generation and colour grading are unavailable, and touch controls are not drawn (they still respond to touch). It needs Android 10 or newer; on Android 9 or older the game falls back to Orion's renderer so it still shows. The HUD FPS meter and in-game menu still work.",
                color = InkSoft, style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun SetupEditor.DisplaySection(model: LibraryViewModel) {
    val context = LocalContext.current
    val panel = remember { DeviceScreen.panel(context) }
    val perfSizes = remember { DeviceScreen.performanceSizes(panel) }
    val fitting = remember { DeviceScreen.sizes(panel) }
    var customOpen by remember { mutableStateOf(false) }
    val saved = this[O.screen]
    val sizes = remember(saved, perfSizes, fitting) {
        (listOf(Container.DEFAULT_SCREEN_SIZE) + perfSizes + fitting + listOf("640x360", "800x600", "854x480", "960x544", "1024x768", "1280x800", "1600x900", "1920x1080") + listOf(saved))
            .filter { Regex("\\d{3,4}x\\d{3,4}").matches(it) }
            .distinct().map { Choice(it, resolutionText(it)) } + Choice(SIZE_CUSTOM_VALUE, "Custom")
    }
    SettingsGroup("Picture") {
        Pick(
            "Resolution", O.screen, sizes,
            detail = "The size of the screen Wine shows the game",
            notes = perfSizes.associateWith { "Performance · fills this screen with GSR 1 upscaling" } +
                fitting.associateWith { "Fills this screen" } +
                (Container.DEFAULT_SCREEN_SIZE to "The default") +
                (SIZE_CUSTOM_VALUE to "Type your own width and height"),
            label = ::resolutionText,
            onCustom = { customOpen = true },
            icon = Icons.Frame,
        )
        if (customOpen) CustomSizeDialog(panel, saved, { customOpen = false }) { typed ->
            customOpen = false
            this@DisplaySection.set(O.screen, typed)
        }
        if (setup.isGame) {
            var fakeCustomOpen by remember { mutableStateOf(false) }
            val fakeSaved = this@DisplaySection[O.fake]
            val fakeSizes = (listOf("1280x720", "1600x900", "1920x1080", "2560x1440", "3840x2160", "800x600", "1024x768", "1280x800", "1366x768", "640x480") +
                fakeSaved.takeIf { it.isNotEmpty() }).filterNotNull().distinct()
            Pick(
                "Fake resolution", O.fake,
                listOf(Choice("", "Off")) + fakeSizes.map { Choice(it, resolutionText(it)) } + Choice(SIZE_CUSTOM_VALUE, "Custom"),
                detail = "The game is told this size; the screen stays as set in Resolution",
                label = { value -> if (value.isEmpty()) "Off" else resolutionText(value) },
                onCustom = { fakeCustomOpen = true },
                icon = Icons.Frame,
            )
            if (fakeCustomOpen) CustomSizeDialog(panel, fakeSaved, { fakeCustomOpen = false }) { typed ->
                fakeCustomOpen = false
                this@DisplaySection.set(O.fake, typed)
            }
        }
        Pick(
            "Display server", O.displayBackend,
            values("egl" to "EGL (Orion renderer)", "displayx" to "DisplayX (direct present)"),
            detail = "DisplayX frames go through Orion's renderer, so upscalers, grading and the HUD keep working",
            icon = Icons.Monitor,
        )
        if (this@DisplaySection[O.displayBackend] == "displayx") {
            Switch(
                "Pure DisplayX", O.pureDisplayX,
                "Shows the game's own frames as they are: the upscaler and frame generation stay off, and nothing of Orion's is drawn into them. The HUD's FPS meter still works; only its upscaler and Orion FG readings have nothing to show",
                icon = Icons.Bolt,
            )
            if (this@DisplaySection[O.pureDisplayX] == "1") PureDisplayXWarning()
        }
        Switch("Stretch to the screen", O.stretch, "Fills the screen even when the shapes differ", icon = Icons.Stretch)
        Pick("Scaling", O.filter, values("linear" to "Smooth", "nearest" to "Sharp pixels"), icon = Icons.Pixels)
    }
    SettingsGroup("Compatibility") {
        Pick("Colour order", O.surface, values("bgra8" to "Automatic", "rgba8" to "RGBA"), detail = "Automatic is right for every wrapper; try RGBA only if red and blue look swapped", icon = Icons.Drop)
        Switch("Software display", O.software, "Shared memory instead of DRI3; for a picture that stays black or broken", icon = Icons.Cpu)
    }
    SettingsGroup("Sync") {
        val ntsyncReady = com.orion.emu.core.WineSync.ntsyncAvailable()
        val autoNote = if (ntsyncReady) {
            "Uses NT sync on this kernel, falling back to Esync when unavailable"
        } else {
            "Uses Esync (NT sync unavailable on this kernel)"
        }
        val ntsyncNote = when {
            ntsyncReady -> "Closest to Windows; this phone's kernel offers /dev/ntsync"
            com.orion.emu.core.WineSync.ntsyncExists() -> "This phone's kernel has /dev/ntsync but does not let apps use it"
            else -> "Needs /dev/ntsync, which this phone's kernel does not have"
        }
        Pick(
            "Thread synchronisation", O.syncMode,
            values(
                com.orion.emu.core.WineSync.AUTO to "Automatic",
                com.orion.emu.core.WineSync.ESYNC to "Esync",
                com.orion.emu.core.WineSync.NTSYNC to "NT sync",
                com.orion.emu.core.WineSync.FSYNC to "Fsync",
                com.orion.emu.core.WineSync.WINESERVER to "Wineserver",
            ),
            detail = "How Wine waits between threads; replaces the old sync variables",
            notes = mapOf(
                com.orion.emu.core.WineSync.AUTO to autoNote,
                com.orion.emu.core.WineSync.ESYNC to "Eventfd synchronisation",
                com.orion.emu.core.WineSync.NTSYNC to ntsyncNote,
                com.orion.emu.core.WineSync.FSYNC to "Futex wait; Android usually blocks this in the kernel",
                com.orion.emu.core.WineSync.WINESERVER to "Classic server sync; slowest, highest compatibility",
            ),
            icon = Icons.Sync,
        )
    }
}

@Composable
private fun SetupEditor.Direct3DSection(model: LibraryViewModel) {
    val wrapper = this[O.wrapper]
    val dxml = wrapper == Setup.DXML
    val dxvk = wrapper.contains("dxvk")
    val otherWrapper = VulkanWrappers.byId(this[O.vkWrapper]).id != VulkanWrappers.ORION
    SettingsGroup("Translation") {
        Pick(
            "Direct3D", O.wrapper, values("dxvk+vkd3d" to "DXVK + VKD3D", Setup.DXML to "DXML", "wined3d" to "WineD3D"),
            notes = mapOf(
                "dxvk+vkd3d" to "Direct3D 8 to 12",
                Setup.DXML to if (otherWrapper) "Needs Orion's wrapper; change it under Driver" else "Early experimental (Direct3D 8–11, Mali only)",
                "wined3d" to "Wine's own; for very old games",
            ),
            icon = Icons.Cube,
            onPick = { picked ->
                if (picked == Setup.DXML && otherWrapper) {
                    dialog = { DxmlNeedsOrionWrapperDialog(VulkanWrappers.byId(this@Direct3DSection[O.vkWrapper]).title, ::close) }
                } else if (picked == Setup.DXML && this@Direct3DSection[O.wrapper] != Setup.DXML) {
                    dialog = {
                        DxmlNoticeDialog(onDismiss = ::close) {
                            set(O.wrapper, Setup.DXML)
                            close()
                        }
                    }
                } else {
                    set(O.wrapper, picked)
                    close()
                }
            },
        )
    }
    if (dxml) SettingsGroup("DXML") {
        Pick("Version", O.dxmlVersion, choices.dxml, icon = Icons.Hash)
        Pick(
            "Frame limit", O.dxmlLimit, listOf(Choice("off", "Off"), Choice("auto", "Auto")) + listOf("30", "45", "60", "90", "120").map { Choice(it, "$it FPS") },
            notes = mapOf("auto" to "Holds the rate the game can keep"),
            custom = Custom("Frame limit", "Frames per second, 10 to 240", "Another rate…") { typed ->
                typed.trim().toIntOrNull()?.coerceIn(10, 240)?.toString() ?: null.also { model.message = "Write a number of frames per second" }
            },
            label = { when (it) { "off", "0", "" -> "Off"; "auto" -> "Auto"; else -> "$it FPS" } },
            icon = Icons.Gauge,
        )
        Switch("DXML HUD", O.dxmlHud, "DXML's frame rate and API in a corner of the game", icon = Icons.Eye)
        if (this@Direct3DSection[O.dxmlHud] == "1") Pick("DXML HUD look", O.dxmlTheme, values("glass" to "Glass", "dark" to "Dark"), icon = Icons.Palette)
    }
    if (dxvk) {
        SettingsGroup("DXVK") {
            val vkd3d = this@Direct3DSection[O.vkd3d] != "None"
            val fitting = choices.dxvk.filter { !vkd3d || Setup.major(it.value) != 1 }
            // say why a version that was added is not among them
            Pick("Version", O.dxvkVersion, fitting, detail = "1.x needs VKD3D-Proton off".takeIf { fitting.size < choices.dxvk.size }, mark = Mark.DXVK)
            Pick(
                "Frame limit", O.dxvkLimit, listOf(Choice("0", "Off")) + listOf("30", "40", "45", "50", "60", "90", "120").map { Choice(it, "$it FPS") },
                label = { if (it == "0" || it.isEmpty()) "Off" else "$it FPS" },
                icon = Icons.Gauge,
            )
            val version = this@Direct3DSection[O.dxvkVersion]
            if (version.contains("async")) Switch("Compile shaders in the background", O.async, "Less stutter; things may appear a moment late", icon = Icons.Bolt)
            if (version.contains("gplasync")) Switch("Keep compiled shaders", O.asyncCache, icon = Icons.Save)
            SettingRow("DXVK HUD", value = DxvkOverlay.summary(this@Direct3DSection[O.dxvkHud]), own = own(O.dxvkHud), variable = com.orion.emu.library.EnvNames.line(com.orion.emu.library.EnvNames.of(O.dxvkHud)), onClick = {
                dialog = {
                    DxvkOverlayDialog(this@Direct3DSection[O.dxvkHud], this@Direct3DSection[O.dxvkVersion], ::close) {
                        set(O.dxvkHud, it)
                        close()
                    }
                }
            }, icon = Icons.Eye)
        }
        SettingsGroup("Direct3D 12") {
            Pick("VKD3D-Proton", O.vkd3d, choices.vkd3d, notes = mapOf("None" to "Wine's own Direct3D 12 stays"), mark = Mark.VKD3D)
            if (this@Direct3DSection[O.vkd3d] != "None") Pick(
                "Feature level", O.vkd3dLevel, listOf("12_2", "12_1", "12_0", "11_1", "11_0", "10_1", "10_0", "9_3").map { Choice(it, it.replace('_', '.')) },
                icon = Icons.Levels,
            )
        }
    }
    if (dxml || dxvk) SettingsGroup("DirectDraw") {
        Pick(
            "DirectDraw", O.ddraw, values("none" to "Wine's own", "cnc-ddraw" to "cnc-ddraw", "dd7to9" to "Dd7To9") + this@Direct3DSection.choices.d7vk,
            detail = "For games from before Direct3D 8",
            icon = Icons.Shapes,
        )
    } else SettingsGroup("WineD3D") {
        Pick("Draws with", O.renderer, values("gl" to "OpenGL", "vulkan" to "Vulkan", "gdi" to "The processor"), icon = Icons.Palette)
        Switch("Separate drawing thread", O.csmt, on = "3", off = "0", icon = Icons.Fork)
        Switch("Strict shader arithmetic", O.strictMath, icon = Icons.Sum)
        Pick("Off-screen drawing", O.offscreen, values("fbo" to "Frame buffers", "backbuffer" to "Back buffer"), icon = Icons.Layers)
        PickFromMany("Graphics card it claims", O.card, this@Direct3DSection.choices.cards.map { Choice(it, it) }, icon = Icons.Badge)
        Pick("Video memory it claims", O.videoMemory, listOf("32", "64", "128", "256", "512", "1024", "2048", "4096").map { Choice(it, "$it MB") }, icon = Icons.Memory)
    }
}

@Composable
private fun SetupEditor.DriverSection() {
    val dxml = this[O.wrapper] == Setup.DXML
    val wrapper = if (dxml) VulkanWrappers.ORION_WRAPPER else VulkanWrappers.byId(this[O.vkWrapper])
    val reads = wrapper.features
    SettingsGroup("Vulkan") {
        if (dxml) {
            SettingRow("Wrapper", detail = "DXML only runs on Orion's own wrapper, with passthrough on", value = VulkanWrappers.ORION_WRAPPER.title, trailing = {}, icon = Icons.Layers)
            SettingRow("Driver", detail = "DXML talks to the phone's own driver directly", value = Setup.SYSTEM_DRIVER, trailing = {}, icon = Icons.Card)
        } else {
            Pick("Wrapper", O.vkWrapper, this@DriverSection.choices.wrappers, detail = wrapper.about, icon = Icons.Layers)
            if (wrapper.id != VulkanWrappers.ORION) SettingRow(
                "Not made by Orion", detail = "Orion has not tested it on every phone. If a game stops at once, go back to Orion's wrapper.", trailing = {}, icon = Icons.Shield,
            )
            if (wrapper.id in this@DriverSection.choices.wrappersToFetch) SettingRow(
                "Needs a download",
                detail = if (this@DriverSection.choices.offline) "The phone has no internet now. Connect before you play: the wrapper is fetched when the game starts."
                else "${OptionalPacks.size(wrapper.asset!!.size)}, fetched when the game starts.",
                trailing = {}, icon = if (this@DriverSection.choices.offline) Icons.Offline else Icons.Download,
            )
            Pick("Driver", O.driver, choices.drivers, icon = Icons.Card)
        }
        Pick("Vulkan version games see", O.vulkan, values("1.1" to "1.1", "1.2" to "1.2", "1.3" to "1.3"), icon = Icons.Hash)
        if (VulkanWrappers.Feature.CARD in reads) PickFromMany(
            "Graphics card games see", O.shownCard,
            listOf(Choice("Device", "The phone's own")) + this@DriverSection.choices.cards.map { Choice(it, it) },
            icon = Icons.Badge,
        )
        if (VulkanWrappers.Feature.MEMORY in reads) Pick(
            "Video memory limit", O.memory, listOf(Choice("0", "None")) + listOf("512", "1024", "2048", "4096", "8192", "12288", "16384").map { Choice(it, "$it MB") },
            detail = "For a game that asks for more than the phone has",
            icon = Icons.Memory,
        )
    }
    SettingsGroup("Showing the picture") {
        Pick(
            "Present mode", O.present, values("mailbox" to "Mailbox", "fifo" to "V-Sync", "immediate" to "Immediate", "relaxed" to "Relaxed V-Sync"),
            notes = mapOf("mailbox" to "The newest finished frame; no tearing", "fifo" to "Every frame, in step with the screen", "immediate" to "At once; may tear", "relaxed" to "In step unless a frame is late"),
            icon = Icons.Present,
        )
        Switch("Wait for every frame", O.syncFrame, "Steadier on some games, slower", icon = Icons.Sync)
        if (VulkanWrappers.Feature.PRESENT_WAIT in reads) Switch("Don't wait for the screen", O.noPresentWait, "Turns the driver's present wait off", icon = Icons.Skip)
    }
    SettingsGroup("Compatibility") {
        if (VulkanWrappers.Feature.SHARED_MEMORY in reads) Pick("Shared picture memory", O.resource, values("auto" to "Automatic", "dmabuf" to "DMA-BUF", "ahb" to "Android buffer", "opaque" to "Opaque"), icon = Icons.Link)
        HiddenExtensions(O.hidden, if (dxml) Setup.SYSTEM_DRIVER else this@DriverSection[O.driver])
    }
    for ((advanced, extras) in wrapper.extras.partition { !it.advanced }.toList().withIndex().map { (i, list) -> (i == 1) to list }) {
        if (extras.isNotEmpty()) SettingsGroup(if (advanced) "The ${wrapper.title} wrapper, advanced" else "The ${wrapper.title} wrapper") {
            for (extra in extras) Pick(
                extra.title, O.gfx(extra.key, extra.default), extra.values.map { Choice(it.value, it.label) }, detail = extra.detail, icon = Icons.Sliders,
                variable = com.orion.emu.library.EnvNames.line(com.orion.emu.library.EnvNames.of(extra)),
            )
        }
    }
}

@Composable
private fun SetupEditor.TextureSection() {
    val mode = this[O.bcnMode]
    // Orion's own layer converts for "auto" and "full"; Qualcomm phones read BC textures themselves
    val layer = (mode == "auto" || mode == "full") && !choices.isQualcomm
    SettingsGroup("BC textures") {
        Pick(
            "Conversion", O.bcnMode, values("auto" to "Automatic", "full" to "Everything", "partial" to "By the driver wrapper", "none" to "Off"),
            detail = "Direct3D games use textures that Mali cannot read",
            notes = mapOf("auto" to "Recommended", "full" to "Converts even what the phone could read", "partial" to "The older way", "none" to "Games with these textures will look wrong"),
            icon = Icons.Picture,
        )
        if (layer) {
            Switch("Convert directly", O.direct, "Straight into the phone's format", icon = Icons.Bolt)
            Switch("Keep the original blocks", O.keepRaw, "For games that copy textures around; more memory", icon = Icons.Copy)
        } else if (mode != "none") Switch("Keep converted textures on storage", O.bcnCache, icon = Icons.Save)
    }
    if (layer) SettingsGroup("Low memory") {
        Pick(
            "Smaller textures", O.lowMem, listOf(Choice("0", "Off")) + (1..4).map { Choice("$it", "Level $it") },
            detail = "Only for games that run out of memory; the picture gets softer",
            icon = Icons.Shrink,
        )
        if (this@TextureSection[O.lowMem] != "0") Switch("Store flat colours smaller", O.astc12, icon = Icons.Block)
    }
}

@Composable
private fun SetupEditor.SoundSection(model: LibraryViewModel, host: Host) {
    val context = LocalContext.current
    val driver = this[O.audio]
    val wineVersion = setup.values["wineVersion"].orEmpty()
    val directSupported = remember(wineVersion) { com.orion.emu.core.DirectAudioSupport.isSupported(context, wineVersion) }
    var micRefused by remember { mutableStateOf(false) }

    SettingsGroup("Sound") {
        Pick(
            "Sound system", O.audio,
            values("pulseaudio" to "PulseAudio", "directaudio" to "DirectAudio (Experimental)", "alsa" to "ALSA"),
            notes = mapOf(
                "pulseaudio" to "Recommended · Adaptive PulseAudio 13.0",
                "directaudio" to if (directSupported) "Lowest delay directly via Android AAudio" else com.orion.emu.core.DirectAudioSupport.UNSUPPORTED_NOTE,
                "alsa" to "Ends games on some phones",
            ),
            icon = Icons.Speaker,
            onPick = { picked ->
                if (picked == "directaudio" && !directSupported) {
                    dialog = {
                        GlassDialog(
                            "DirectAudio unavailable",
                            ::close,
                            actions = { ButtonRow { AccentButton("OK", onClick = ::close) } },
                        ) {
                            Text(
                                "This container uses a Wine or Proton layer without DirectAudio support. Keep PulseAudio or ALSA, or switch to an ARM64EC Wine 10/11 layer.",
                                Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                color = InkSoft,
                            )
                        }
                    }
                } else if (picked == "directaudio" && driver != "directaudio") {
                    dialog = {
                        GlassDialog(
                            "DirectAudio is experimental",
                            ::close,
                            actions = {
                                ButtonRow {
                                    GlassButton("Cancel", onClick = ::close)
                                    AccentButton("Use DirectAudio") {
                                        set(O.audio, "directaudio")
                                        close()
                                    }
                                }
                            },
                        ) {
                            Text(
                                "Sends game sound directly through Android's audio system without a PulseAudio or ALSA server (lowest latency, and mixes game audio directly).",
                                Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                color = Ink,
                            )
                            Text(
                                "Auto / Smart preset is the smoothest. If a game hits audio quirks, switch back to PulseAudio or ALSA.",
                                Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                color = InkSoft,
                            )
                        }
                    }
                } else {
                    set(O.audio, picked)
                    close()
                }
            },
        )
        if (driver == "pulseaudio" || driver == "directaudio") {
            val ownVars = this@SoundSection[O.variables]
            val ownOverride = setup.isGame && com.orion.emu.library.hasAudioConfigInEnv(ownVars, driver)
            val effectiveVars = if (setup.isGame && !ownOverride) setup.containerVariables else ownVars
            val cfg = com.orion.emu.library.audioConfigFromEnv(effectiveVars, driver)
            val driverName = if (driver == "directaudio") "DirectAudio" else "PulseAudio"
            SettingRow(
                "Audio tuning",
                detail = "Presets and adaptive AAudio buffer size for $driverName",
                value = com.orion.emu.library.audioPresetLabel(cfg.preset),
                own = if (ownOverride) ({ set(O.variables, com.orion.emu.library.clearAudioConfigFromEnv(ownVars, driver)) }) else null,
                onClick = {
                    dialog = {
                        AudioSettingsDialog(
                            initial = cfg,
                            driverId = driver,
                            driverLabel = driverName,
                            scopeLabel = if (setup.isGame) "This game" else "This container",
                            canReset = ownOverride,
                            onReset = {
                                set(O.variables, com.orion.emu.library.clearAudioConfigFromEnv(ownVars, driver))
                                close()
                            },
                            onDismiss = ::close,
                            onSave = { updated ->
                                set(O.variables, com.orion.emu.library.audioConfigToEnv(ownVars, updated, driver))
                                close()
                            },
                        )
                    }
                },
                icon = Icons.Sliders,
            )
        }
        if (driver == "alsa") {
            SettingRow(
                "Microphone",
                detail = "Available on PulseAudio and DirectAudio sound systems",
                value = "Off",
                icon = Icons.Mic,
            )
        } else {
            val micOn = this@SoundSection[O.microphone] == "1" && com.orion.emu.xenvironment.components.MicrophoneComponent.allowed(context)
            fun flipMic(want: Boolean) {
                if (!want) {
                    micRefused = false
                    set(O.microphone, "0")
                } else if (com.orion.emu.xenvironment.components.MicrophoneComponent.allowed(context)) {
                    micRefused = false
                    set(O.microphone, "1")
                } else {
                    host.requestMicrophone { granted ->
                        micRefused = !granted
                        if (granted) set(O.microphone, "1")
                    }
                }
            }
            SettingRow(
                "Microphone",
                detail = when {
                    micRefused -> "Microphone permission denied. Allow microphone access for Orion in Android settings."
                    driver == "directaudio" -> "Let games use the mic (DirectAudio captures input)"
                    else -> "Let games use the mic (captured on demand via PulseAudio)"
                },
                own = own(O.microphone),
                variable = if (driver == "directaudio") com.orion.emu.core.DirectAudioSupport.MIC_ENV_KEY else null,
                onClick = { flipMic(!micOn) },
                trailing = { Toggle(micOn) { flipMic(it) } },
                icon = Icons.Mic,
            )
        }
        Pick("MIDI sound font", O.soundFont, choices.soundFonts(), detail = "The instruments old games play their music with", icon = Icons.Note)
        SettingRow("Add a sound font", detail = "An sf2 file from the phone", onClick = {
            host.pickFile { uri -> model.addSoundFont(uri) { set(O.soundFont, it) } }
        }, icon = Icons.Add)
    }
}

@Composable
private fun SetupEditor.ProcessorSection() {
    val arm = setup.arm64ec
    if (arm) {
        val box64ecActive = this@ProcessorSection[O.box64ecVersion].isNotEmpty()
        val box32Active = this@ProcessorSection[O.emulator].equals("box64", ignoreCase = true)
        SettingsGroup("FEXCore, for 64-bit games") {
            Pick(
                "Version", O.fexVersion, choices.fexcore,
                detail = if (box64ecActive) "Replaced by Box64EC while selected below" else null,
                mark = Mark.FEX,
                enabled = !box64ecActive,
            )
            Pick("Preset", O.fexPreset, choices.fexcorePresets, notes = PRESET_NOTES, icon = Icons.Sliders, enabled = !box64ecActive)
        }
        SettingsGroup("Box64EC, for 64-bit games") {
            Pick(
                "Box64EC version", O.box64ecVersion, choices.box64ec,
                detail = if (choices.box64ec.size <= 1) "No Box64EC installed. Add a Box64EC .wcp in Components." else "Uses Box64 ARM64EC instead of FEXCore when chosen",
                mark = Mark.BOX64,
            )
            if (box64ecActive && !box32Active) {
                Pick("Box64 preset", O.boxPreset, this@ProcessorSection.choices.box64Presets, icon = Icons.Sliders)
            }
        }
        SettingsGroup("32-bit games") {
            Pick("Run with", O.emulator, values("fexcore" to "FEXCore", "box64" to "Box64"), icon = Icons.Cpu)
            if (box32Active) {
                Pick("Box64 version", O.boxVersion, this@ProcessorSection.choices.box64, mark = Mark.WOWBOX64)
                Pick("Box64 preset", O.boxPreset, this@ProcessorSection.choices.box64Presets, icon = Icons.Sliders)
            }
        }
        SettingsGroup("ARM64EC tuning") {
            Switch("Force SSBS (CPU speed fix)", O.forceSsbs, "Keeps the CPU's speculative-store fast path on for game threads (arm64ec only)", icon = Icons.Bolt)
        }
    } else SettingsGroup("Box64") {
        Pick("Version", O.boxVersion, choices.box64, mark = Mark.BOX64)
        Pick("Preset", O.boxPreset, choices.box64Presets, icon = Icons.Sliders)
    }
    SettingsGroup("Processor cores") {
        if (setup.isGame) Cores("Cores for this game", O.cores, detail = "For the game and what it starts, instead of the container's", icon = Icons.Cpu)
        else {
            Cores("Cores for 64-bit programs", O.cores, detail = "Unless a game sets its own", icon = Icons.Cpu)
            Cores("Cores for 32-bit programs", O.cores32, detail = "Unless a game sets its own", icon = Icons.Cpu)
        }
        Switch("Sync CPU topology", O.syncCpuTopology, "Windows sees only the picked cores (WINE_CPU_TOPOLOGY), so games size their thread pools to them. Needs a core pick above", icon = Icons.Cpu)
    }
    SettingsGroup("RAM Booster") {
        Switch("Enable RAM Booster", O.ramBoosterEnabled, "Frees background RAM when memory gets tight", icon = Icons.Memory)
        if (this@ProcessorSection[O.ramBoosterEnabled] == "1") {
            Pick(
                "Booster profile", O.ramBoosterProfile,
                values(
                    "smart" to "Smart Auto",
                    "prelaunch" to "Pre-launch only",
                    "low" to "Low",
                    "medium" to "Medium",
                    "high" to "High",
                    "aggressive" to "Aggressive",
                    "max" to "Max",
                ),
                notes = mapOf(
                    "smart" to "Recommended",
                    "prelaunch" to "Trims background RAM once at launch; zero mid-game overhead",
                ),
                icon = Icons.Gauge,
            )
            Switch("Show RAM Booster notifications", O.ramBoosterToast, "Show notices while boosting", icon = Icons.Bell)
        }
    }
    SettingsGroup("Performance") {
        Switch(
            "Sustained performance mode",
            O.sustainedPerformance,
            "Asks Android to hold a steady performance level for long sessions instead of short boosts; support varies by device",
            icon = Icons.Gauge,
        )
    }
}

/** Levels the same way for DXVK, VKD3D-Proton and Wine's own errors; the names are the ones the programs read. */
private val DXVK_LEVELS = values(
    "default" to "As it is", "none" to "Nothing", "error" to "Errors", "warn" to "Warnings", "info" to "Information", "debug" to "Debug", "trace" to "Everything",
)
private val VKD3D_LEVELS = values(
    "default" to "As it is", "none" to "Nothing", "err" to "Errors", "warn" to "Warnings", "fixme" to "Missing features", "info" to "Information", "trace" to "Everything",
)

@Composable
internal fun SetupEditor.LogSection(onOpenLogManager: (() -> Unit)? = null) {
    val off = this[O.log("off", "0")] == "1"
    val wrapper = this[O.wrapper]
    if (onOpenLogManager != null) {
        SettingsGroup("Log manager") {
            SettingRow(
                "Open Log Manager",
                detail = "Inspect crashed or erroring features, toggle next-run debug logs, or share Orion/logs as .zip",
                icon = Icons.Log,
                onClick = onOpenLogManager,
            )
        }
    }
    SettingsGroup("Logging") {
        Switch(
            "No logging at all", O.log("off", "0"), "Nothing is logged for this one: no log page, no files, nothing kept for a crash report, whatever else is set",
            icon = Icons.Block,
        )
    }
    if (off) return
    SettingsGroup("Wine") {
        Pick(
            "Wine log", O.log("wine"), values("default" to "As in Settings", "off" to "Nothing", "errors" to "Errors only"),
            detail = "What Wine itself prints; the channels are chosen in Settings, Troubleshooting", icon = Icons.Terminal,
        )
    }
    if (wrapper == "dxvk+vkd3d") SettingsGroup("DXVK and VKD3D-Proton") {
        Pick("DXVK log", O.log("dxvk"), DXVK_LEVELS, detail = "Direct3D 8 to 11", icon = Icons.Terminal)
        Pick("VKD3D-Proton log", O.log("vkd3d"), VKD3D_LEVELS, detail = "Direct3D 12", icon = Icons.Terminal)
        Pick("VKD3D-Proton shader log", O.log("vkd3dShader"), VKD3D_LEVELS, icon = Icons.Terminal)
    }
    if (wrapper == Setup.DXML) SettingsGroup("DXML") {
        Pick(
            "DXML log", O.log("dxml"), values("default" to "Off", "log" to "Calls and errors", "stats" to "Frame times", "both" to "Both"),
            detail = "Calls and errors slow a game down a little", icon = Icons.Terminal,
        )
    }
    SettingsGroup("Vulkan wrapper") {
        Pick(
            "Wrapper log", O.log("wrapper"),
            values("default" to "Off", "error" to "Errors", "info" to "Information", "shader" to "Shaders too", "validation" to "Validation too", "bcn" to "BC textures too"),
            detail = "Written by the wrapper itself; slows a game down", icon = Icons.Terminal,
        )
    }
    SettingsGroup("Processor") {
        Pick(
            "FEXCore log", O.log("fex"), values("default" to "As it is", "off" to "Off", "on" to "On"),
            detail = "For 64-bit games, and for 32-bit games that run with FEXCore", icon = Icons.Cpu,
        )
        Pick(
            "Box64 log", O.log("box64"), values("default" to "As in Settings", "off" to "Off", "info" to "Information", "debug" to "Debug", "dump" to "Everything"),
            detail = "For 64-bit programs on a Box64 Wine, and for 32-bit games that run with Box64", icon = Icons.Cpu,
        )
        Pick(
            "Box64 dynamic recompiler log", O.log("box64Dynarec"), values("default" to "As it is", "off" to "Off", "info" to "Information", "debug" to "Debug", "verbose" to "Everything"),
            icon = Icons.Cpu,
        )
        Switch("Show where Box64 crashes", O.log("box64Crash", "0"), "Writes the place and the calls that led to it", icon = Icons.Lines)
    }
    SettingsGroup("Files") {
        Switch(
            "Write logs to files", O.log("files", "0"), "DXVK, VKD3D-Proton, DXML and the wrapper write their own files in the Orion folder, under logs",
            icon = Icons.Save,
        )
    }
}

private val PRESET_NOTES = mapOf(
    "STABILITY" to "Slowest, for games that crash", "COMPATIBILITY" to "Careful", "INTERMEDIATE" to "Recommended",
    "PERFORMANCE" to "Fastest; some games misbehave",
)

/**
 * The "Prefer game-folder DLLs" toggle, ported from Bannerlator: a *view* over WINEDLLOVERRIDES rather
 * than a field of its own - one source of truth, and hand-editing the variable keeps working.
 * Grammar: ';'-separated `dll[,dll2]=order` entries, order lists 'n' (native) before 'b' (builtin).
 * The toggle's signature is a single-key entry with value "n,b".
 */
private object DllOverrides {
    const val VAR = "WINEDLLOVERRIDES"

    /** DLLs a game may ship next to its EXE that Wine is happy to load native-first. Graphics DLLs
     * (d3d9/10/11/12, dxgi) are deliberately absent: DXVK/VKD3D own those. */
    val PREFER_GAME_FOLDER: List<String> =
        listOf("version", "winmm", "dinput", "dinput8", "dsound", "xinput1_3", "msacm32", "dbghelp")

    private const val SIGNATURE = "n,b"

    private data class Entry(val keys: List<String>, val order: String?) {
        fun render(): String = keys.joinToString(",") + if (order != null) "=$order" else ""
        fun has(dll: String): Boolean = keys.any { it.equals(dll, ignoreCase = true) }
    }

    private fun parse(raw: String): MutableList<Entry> =
        raw.split(';').map { it.trim() }.filter { it.isNotEmpty() }
            .map { part ->
                val i = part.indexOf('=')
                if (i < 0) Entry(part.split(',').map { it.trim() }.filter { it.isNotEmpty() }, null)
                else Entry(
                    part.substring(0, i).split(',').map { it.trim() }.filter { it.isNotEmpty() },
                    part.substring(i + 1).trim(),
                )
            }.filter { it.keys.isNotEmpty() }.toMutableList()

    private fun render(entries: List<Entry>): String = entries.joinToString(";") { it.render() }

    private fun isNativeFirst(order: String?): Boolean {
        val first = order?.split(',')?.firstOrNull()?.trim()?.lowercase() ?: return false
        return first == "n" || first == "native"
    }

    private fun isSignature(e: Entry): Boolean =
        e.keys.size == 1 &&
            PREFER_GAME_FOLDER.any { it.equals(e.keys[0], ignoreCase = true) } &&
            e.order?.replace(" ", "")?.lowercase() == SIGNATURE

    fun isEnabled(overrides: String, dll: String): Boolean {
        if (overrides.isBlank()) return false
        return parse(overrides).any { it.has(dll) && isNativeFirst(it.order) }
    }

    fun isEnabled(overrides: String, dlls: List<String>): Boolean =
        dlls.isNotEmpty() && dlls.all { isEnabled(overrides, it) }

    /** Turn a single [dll] native-first, splitting it out of any group it shared. */
    fun enable(overrides: String, dll: String): String {
        val entries = parse(overrides)
        val idx = entries.indexOfFirst { it.has(dll) }
        if (idx < 0) {
            entries += Entry(listOf(dll), SIGNATURE)
        } else {
            val existing = entries[idx]
            if (!isNativeFirst(existing.order)) {
                if (existing.keys.size == 1) {
                    entries[idx] = Entry(listOf(dll), SIGNATURE)
                } else {
                    entries[idx] = existing.copy(keys = existing.keys.filterNot { it.equals(dll, ignoreCase = true) })
                    entries += Entry(listOf(dll), SIGNATURE)
                }
            }
        }
        return render(entries)
    }

    fun enable(overrides: String, dlls: List<String>): String =
        dlls.fold(overrides) { acc, dll -> enable(acc, dll) }

    /** Turn a single [dll] back off, restoring what [baseline] said about it (a hand-written
     * builtin-first entry we split apart comes back intact). */
    fun disable(overrides: String, baseline: String, dll: String): String {
        val entries = parse(overrides).mapNotNull { e ->
            if (!e.has(dll)) e
            else e.keys.filterNot { it.equals(dll, ignoreCase = true) }
                .takeIf { it.isNotEmpty() }?.let { e.copy(keys = it) }
        }.toMutableList()
        parse(baseline).firstOrNull { it.has(dll) }?.let { b ->
            if (entries.none { it.has(dll) }) entries += Entry(listOf(dll), b.order)
        }
        return render(entries)
    }

    fun disable(overrides: String, baseline: String, dlls: List<String>): String =
        dlls.fold(overrides) { acc, dll -> disable(acc, baseline, dll) }

    /** Everything except our own signature entries: what switching off restores to. */
    fun baselineOf(overrides: String): String =
        render(parse(overrides).filterNot { isSignature(it) })
}

@Composable
private fun SetupEditor.WineSection(model: LibraryViewModel, host: Host) {
    // Prefer game-folder DLLs, on top: a view over WINEDLLOVERRIDES (see DllOverrides), per-DLL rows
    // for the DLLs this game's folder actually ships (shortcuts only; containers get the master switch)
    val overrides = Parts.read("envVars", this[O.variables])[DllOverrides.VAR].orEmpty()
    val baseline = DllOverrides.baselineOf(overrides)
    val foundDlls by produceState<List<String>>(emptyList(), setup.gameId) {
        val game = if (setup.isGame) model.games?.firstOrNull { it.id == setup.gameId } else null
        val dir = game?.program?.parentFile
        value = if (dir == null) emptyList() else withContext(Dispatchers.IO) {
            runCatching {
                dir.listFiles().orEmpty()
                    .filter { it.isFile && it.extension.equals("dll", ignoreCase = true) }
                    .map { it.nameWithoutExtension.lowercase() }
                    .filter { it in DllOverrides.PREFER_GAME_FOLDER }
                    .distinct().sorted()
            }.getOrDefault(emptyList())
        }
    }
    val masterScope = if (foundDlls.isNotEmpty()) foundDlls else DllOverrides.PREFER_GAME_FOLDER
    val allOn = DllOverrides.isEnabled(overrides, masterScope)
    val anyOn = masterScope.any { DllOverrides.isEnabled(overrides, it) }
    SettingsGroup("Game folder DLLs") {
        SettingRow(
            "Prefer game-folder DLLs",
            detail = "Loads the game's own copies of " + DllOverrides.PREFER_GAME_FOLDER.joinToString(", ") +
                " instead of Wine's. Needed by many wrappers and mod loaders. Graphics DLLs are never included - DXVK/VKD3D own those.",
            icon = Icons.Folder,
            trailing = {
                Toggle(allOn) { on ->
                    val next = if (on) DllOverrides.enable(overrides, masterScope)
                    else DllOverrides.disable(overrides, baseline, masterScope)
                    set(Option("envVars", DllOverrides.VAR), next)
                }
            },
        )
        if (foundDlls.isNotEmpty()) {
            SettingRow("Detected in the game folder - toggle each individually:", trailing = {})
            foundDlls.forEach { dll ->
                SettingRow(
                    dll, icon = Icons.Package,
                    trailing = {
                        Toggle(DllOverrides.isEnabled(overrides, dll)) { on ->
                            val next = if (on) DllOverrides.enable(overrides, dll)
                            else DllOverrides.disable(overrides, baseline, dll)
                            set(Option("envVars", DllOverrides.VAR), next)
                        }
                    },
                )
            }
        }
        if (anyOn && !allOn) Text(
            "Some game-folder DLLs on - see below.",
            Modifier.padding(start = 16.dp, top = 4.dp, bottom = 8.dp), color = Amber, style = MaterialTheme.typography.labelSmall,
        )
    }
    SettingsGroup("DLL overrides") {
        DllOverridesEditor()
    }
    SettingsGroup("Take from Microsoft instead of Wine") {
        this@WineSection.choices.componentIds.forEach { Switch(this@WineSection.choices.componentName(it), O.component(it), icon = Icons.Package) }
    }
    RuntimesGroup(model, host)
    SettingsGroup("Video") {
        Pick("Decoder", O.decoder, values("gstreamer" to "GStreamer", "ffmpeg" to "FFmpeg"), detail = "For videos inside games", icon = Icons.Film)
        Switch("Decode video on the processor", O.softDecoding, icon = Icons.Cpu)
    }
    SettingsGroup("System") {
        PickFromMany("Language and region", O.language, this@WineSection.choices.locales, icon = Icons.Globe)
        Pick(
            "Wine services", O.services, values("0" to "All", "1" to "Needed ones", "2" to "As few as possible"),
            notes = mapOf("1" to "Recommended"),
            icon = Icons.Lines,
        )
        Switch("No network", O.blockNetwork, "Games see no connection", icon = Icons.NoNetwork)
        Switch("Run as administrator", O.runAsAdmin, "Every program starts with administrator rights", icon = Icons.Cpu)
        if (!setup.isGame) SettingRow("Registry editor", detail = "Browse and edit HKCU and HKLM", icon = Icons.Pencil, onClick = { model.open(Screen.Registry(setup.containerId)) })
        if (!setup.isGame) Pick("Mouse warping", O.mouseWarp, values("disable" to "Off", "enable" to "When a game asks", "force" to "Always"), icon = Icons.Mouse)
    }
    if (!setup.isGame) DesktopGroup(model, host)
}

private val COLOURS = values(
    "#0277bd" to "Blue", "#000000" to "Black", "#263238" to "Slate", "#1b5e20" to "Green", "#4a148c" to "Purple", "#b71c1c" to "Red", "#5d4037" to "Brown",
)

@Composable
private fun SetupEditor.DesktopGroup(model: LibraryViewModel, host: Host) {
    // "theme,background,colour" and, for a picture, when it was chosen
    val parts = this[O.desktop].split(',').let { if (it.size < 3) listOf(it.first(), "IMAGE", it.getOrElse(1) { "#0277bd" }) else it }
    val (theme, background, colour) = parts
    fun store(newTheme: String = theme, newBackground: String = background, newColour: String = colour, stamp: String? = parts.getOrNull(3)) {
        set(O.desktop, listOfNotNull(newTheme, newBackground, newColour, stamp.takeIf { newBackground == "IMAGE" }).joinToString(","))
    }
    SettingsGroup("Desktop") {
        SettingRow("Wine colours", value = if (theme == "DARK") "Dark" else "Light", onClick = { store(newTheme = if (theme == "DARK") "LIGHT" else "DARK") }, icon = Icons.Palette)
        SettingRow("Background", value = if (background == "IMAGE") "Picture" else "One colour", onClick = { store(newBackground = if (background == "IMAGE") "COLOR" else "IMAGE") }, icon = Icons.Picture)
        if (background == "IMAGE") {
            val stamp = parts.getOrNull(3).orEmpty()
            SettingRow(
                "Wallpaper image", value = if (stamp.isNotBlank()) "Custom image" else "Default wallpaper", icon = Icons.Picture,
                trailing = {
                    GlassButton(if (stamp.isNotBlank()) "Change" else "Choose") {
                        host.pickPicture { uri -> model.useWallpaper(uri) { newStamp -> store(stamp = newStamp) } }
                    }
                },
            )
            if (stamp.isNotBlank()) SettingRow("Use default wallpaper", detail = "Back to Wine's own desktop picture", icon = Icons.Undo, onClick = { store(stamp = null) })
        }
        else SettingRow("Colour", value = COLOURS.firstOrNull { it.value.equals(colour, true) }?.label ?: colour, onClick = {
            dialog = {
                GlassDialog("Colour", ::close) {
                    COLOURS.forEach { choice ->
                        SettingRow(choice.label, onClick = {
                            store(newColour = choice.value)
                            close()
                        }, trailing = {
                            Box(Modifier.size(24.dp).clip(CircleShape).background(Color(android.graphics.Color.parseColor(choice.value))).glassEdge(CircleShape))
                        })
                    }
                }
            }
        }, icon = Icons.Drop)
    }
}

@Composable
private fun SetupEditor.DriveSection() {
    val drives = DosPaths.parse(this[O.drives])
    fun store(next: List<DosPaths.Drive>) = set(O.drives, DosPaths.format(next.sortedBy { it.letter }))
    SettingsGroup("Phone folders inside Wine") {
        drives.forEach { drive ->
            SettingRow("${drive.letter}:", detail = drive.target, onClick = {
                dialog = {
                    var picking by remember { mutableStateOf(false) }
                    if (picking) FolderDialog(drive.target, ::close) { folder ->
                        store(drives.map { if (it.letter == drive.letter) it.copy(target = folder) else it })
                        close()
                    } else GlassDialog("Drive ${drive.letter}:", ::close) {
                        SettingRow("Another folder", detail = drive.target, onClick = { picking = true }, icon = Icons.Open)
                        SettingRow("Remove this drive", detail = "The folder and its files stay", onClick = {
                            store(drives.filter { it.letter != drive.letter })
                            close()
                        }, icon = Icons.Trash)
                    }
                }
            }, icon = Icons.Disk)
        }
        val free = "DEFGHIJKLMNOPQRSTUVWXY".firstOrNull { letter -> drives.none { it.letter.equals(letter, true) } }
        if (free != null) SettingRow("Add a drive", onClick = {
            dialog = {
                FolderDialog(null, ::close) { folder ->
                    store(drives + DosPaths.Drive(free, folder))
                    close()
                }
            }
        }, icon = Icons.Add)
    }
    Note("Games added to the library get a drive by themselves.")
}

@Composable
private fun SetupEditor.VariableSection() {
    val own = Parts.read("envVars", this[O.variables])
    if (setup.isGame) {
        val inherited = Parts.read("envVars", setup.containerVariables)
        if (inherited.isNotEmpty()) SettingsGroup("From the container") {
            inherited.forEach { (name, value) -> SettingRow(name, detail = if (name in own) "Replaced below" else value, trailing = {}, icon = Icons.Braces) }
        }
    }
    SettingsGroup(if (setup.isGame) "This game's own" else "Environment variables") {
        own.forEach { (name, value) ->
            SettingRow(name, detail = value.ifEmpty { "Empty" }, onClick = { dialog = { VariableDialog(name, value) } }, icon = Icons.Braces)
        }
        SettingRow("Add a variable", onClick = { dialog = { VariableDialog(null, "") } }, icon = Icons.Add)
    }
}

private val KNOWN_VARIABLES = listOf(
    "DXVK_HUD", "DXVK_LOG_LEVEL", "VKD3D_CONFIG", "WINEDLLOVERRIDES", "WINE_LARGE_ADDRESS_AWARE", "WINE_DO_NOT_CREATE_DXGI_DEVICE_MANAGER",
    "WINE_NEW_MEDIASOURCE", "mesa_glthread", "MESA_SHADER_CACHE_DISABLE", "MESA_SHADER_CACHE_MAX_SIZE", "MESA_GL_VERSION_OVERRIDE", "MESA_EXTENSION_MAX_YEAR",
    "ZINK_DEBUG", "ZINK_DESCRIPTORS", "WRAPPER_MAX_IMAGE_COUNT", "PULSE_LATENCY_MSEC", "FEX_TSOENABLED", "FEX_MULTIBLOCK", "DXMALI_FPS",
)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SetupEditor.VariableDialog(existing: String?, was: String) {
    var name by remember { mutableStateOf(existing.orEmpty()) }
    var value by remember { mutableStateOf(was) }
    val clean = { text: String -> text.filter { !it.isWhitespace() && it != '=' } }
    GlassDialog(
        existing ?: "New variable", ::close,
        actions = {
            ButtonRow {
                if (existing != null) GlassButton("Remove", tint = Danger) {
                    set(O.variables, Parts.write("envVars", Parts.read("envVars", this@VariableDialog[O.variables]) - existing))
                    close()
                }
                GlassButton("Cancel", onClick = ::close)
                AccentButton("Save", enabled = name.isNotEmpty()) {
                    set(Option("envVars", name), value)
                    close()
                }
            }
        },
    ) {
        if (existing == null) {
            GlassField(name, { name = clean(it) }, "Name")
            Spacer(Modifier.height(10.dp))
            val suggested = KNOWN_VARIABLES.filter { it.contains(name, true) && it != name }.take(8)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                suggested.forEach { GlassButton(it, tint = InkSoft) { name = it } }
            }
            Spacer(Modifier.height(10.dp))
        }
        GlassField(value, { value = it.filter { c -> !c.isWhitespace() } }, "Value")
    }
}
