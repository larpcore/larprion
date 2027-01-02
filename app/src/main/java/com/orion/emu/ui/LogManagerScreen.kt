package com.orion.emu.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.core.content.FileProvider
import androidx.compose.foundation.horizontalScroll
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text as RawText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.preference.PreferenceManager
import com.orion.emu.core.ArrayUtils
import com.orion.emu.core.FileUtils
import com.orion.emu.core.OrionPaths
import com.orion.emu.core.StringUtils
import com.orion.emu.i18n.Text
import com.orion.emu.ingame.GameLog
import com.orion.emu.library.DiagnosticsAnalyzer
import com.orion.emu.library.DiagnosticsStore
import com.orion.emu.library.Game
import com.orion.emu.library.Scrub
import com.orion.emu.library.Setup
import com.orion.emu.library.SetupChoices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val LOG_CATEGORIES = listOf("All", "Wine", "Audio", "GFX", "Android")
private val AUDIO_WINE_FILTER = Regex("(?i)(winedirectaudio|directaudio|banner_audio|pulseaudio|libpulse|libaudiotap|audiotap|pasink|oboe|aaudio|winepulse|winealsa|dsound|mmdevapi|xaudio|openal)")
private val AUDIO_LOGCAT_FILTER = Regex("(?i)(DirectAudio|PulseAudioComponent|pasink|PulseTap|AudioTap|module-oboe|oboe|AAudio|MicrophoneComponent|AudioRecord|libpulse|BANNER_AUDIO)")
private val GFX_FILTER = Regex("(?i)(FrameGen|ZeroFG|lsfg|winfg|dxvk|vkd3d|DXMALI|dxml|Adrenotools|VulkanWrapper|VK_ERROR|EGL_BAD_|GL_OUT_OF_MEMORY|MaliBridge|mld3d)")

private fun formatStatus(status: String): String = when (status) {
    "app-crash" -> "App Crash"
    "native-crash" -> "Native Crash"
    "game-crash" -> "Game Crash"
    "oom" -> "Out of Memory"
    "anr" -> "ANR"
    "killed" -> "Killed"
    "running" -> "Active / Interrupted"
    "ok" -> "Clean"
    else -> status
}

private fun formatTimestamp(ms: Long): String =
    SimpleDateFormat("MMM d, HH:mm:ss", Locale.US).format(Date(ms))

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "Copied report to clipboard", Toast.LENGTH_SHORT).show()
}

private fun readTailLines(file: File, maxLines: Int = 250): List<String> = runCatching {
    if (!file.isFile) return emptyList()
    file.readLines().takeLast(maxLines).map { Scrub.clean(it) }
}.getOrDefault(emptyList())

private fun shareLogsZipIntent(context: Context, result: DiagnosticsStore.ExportZipResult) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.tileprovider", result.zipFile)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/zip"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, result.zipFile.name)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(send, "Share Orion logs").apply {
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(chooser)
}

private fun sessionMatchesGame(record: DiagnosticsStore.SessionRecord, game: Game): Boolean {
    if (record.game.equals(game.name, ignoreCase = true)) return true
    val exeName = game.program?.name ?: return false
    return record.features["game"]?.equals(exeName, ignoreCase = true) == true
}

private class GameSetupLoaded(val setup: Setup, val choices: SetupChoices)

private data class LogPage(val sessionId: String?, val gameId: String?)

/**
 * Out-of-game diagnostics & log manager: inspects captured sessions, detects crashing or erroring
 * Orion subsystems/mods, and copies scrubbed Markdown reports to paste for debugging.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LogManagerScreen(model: LibraryViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var revision by remember { mutableIntStateOf(0) }
    var sessions by remember { mutableStateOf<List<DiagnosticsStore.SessionRecord>?>(null) }
    var logFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var filesLoaded by remember { mutableStateOf(false) }
    var nextRunDebug by remember { mutableStateOf(DiagnosticsStore.isNextRunDebug(context)) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var selectedGameId by remember { mutableStateOf<String?>(null) }
    var selectedInput by remember { mutableStateOf<DiagnosticsAnalyzer.AnalysisInput?>(null) }
    var inputFor by remember { mutableStateOf<String?>(null) }
    var savedInputs by remember { mutableStateOf<Map<String, DiagnosticsAnalyzer.AnalysisInput>>(emptyMap()) }
    var savedSetups by remember { mutableStateOf<Map<String, GameSetupLoaded>>(emptyMap()) }
    var setupState by remember { mutableStateOf<Pair<String, GameSetupLoaded?>?>(null) }
    var setupCheckedFor by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<DiagnosticsStore.SessionRecord?>(null) }
    var previewFile by remember { mutableStateOf<File?>(null) }
    var previewLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var sharingZip by remember { mutableStateOf(false) }
    var category by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    val preferences = remember { PreferenceManager.getDefaultSharedPreferences(context) }
    var channels by remember {
        mutableStateOf(preferences.getString("wine_debug_channels", OrionPaths.DEFAULT_WINE_DEBUG_CHANNELS).orEmpty().split(',').filter { it.isNotBlank() })
    }
    var choosing by remember { mutableStateOf(false) }

    fun keepChannels(next: List<String>) {
        channels = next
        preferences.edit().putString("wine_debug_channels", next.joinToString(",")).apply()
    }

    LaunchedEffect(revision, model.storageRevision) {
        val loadedSessions = withContext(Dispatchers.IO) { DiagnosticsStore.listSessions(context) }
        val loadedFiles = withContext(Dispatchers.IO) {
            GameLog.folder(context).walkTopDown()
                .filter { it.isFile && !it.name.endsWith(".part") }
                .sortedByDescending { it.lastModified() }
                .toList()
        }
        sessions = loadedSessions
        logFiles = loadedFiles
        filesLoaded = true
        if (selectedId != null && loadedSessions.none { it.id == selectedId }) {
            selectedId = null
        }
    }

    val availableGames = remember(model.games) {
        model.games.orEmpty().filter { it.pending == null }
    }
    val selectedGame = remember(availableGames, selectedGameId) {
        availableGames.firstOrNull { it.id == selectedGameId }
    }
    LaunchedEffect(selectedGame?.id, model.revision) {
        val game = selectedGame ?: return@LaunchedEffect
        val id = game.id
        val cached = savedSetups[id]
        if (cached != null && setupState?.first != id) setupState = id to cached
        val loaded = withContext(Dispatchers.IO) {
            val setup = model.library.setup(game.containerId, game) ?: return@withContext null
            GameSetupLoaded(setup, SetupChoices(context, setup.arm64ec))
        }
        if (selectedGame?.id != id) return@LaunchedEffect
        setupState = id to loaded
        setupCheckedFor = setupCheckedFor + id
        if (loaded != null) savedSetups = savedSetups + (id to loaded)
    }

    fun shareZip(sessionId: String? = null) {
        if (sharingZip) return
        sharingZip = true
        scope.launch {
            try {
                val res = withContext(Dispatchers.IO) { DiagnosticsStore.exportLogsZip(context, sessionId) }
                if (res.logFiles == 0 && res.sessionCount == 0) {
                    withContext(Dispatchers.IO) { res.zipFile.delete() }
                    note = "No files in Orion/logs or recorded sessions to share yet."
                    Toast.makeText(context, "No logs to share yet", Toast.LENGTH_SHORT).show()
                } else {
                    note = "Packaged ${res.logFiles} Orion/logs files + ${res.sessionCount} sessions into ${res.zipFile.name}"
                    runCatching { shareLogsZipIntent(context, res) }.onFailure {
                        Toast.makeText(context, "Saved ${res.zipFile.name} (${res.logFiles} files)", Toast.LENGTH_LONG).show()
                    }
                }
            } finally {
                sharingZip = false
            }
        }
    }

    val selected = remember(sessions, selectedId) {
        sessions?.firstOrNull { it.id == selectedId }
    }

    LaunchedEffect(selected?.id) {
        val id = selected?.id
        category = 0
        query = ""
        if (id == null) { selectedInput = null; inputFor = null; return@LaunchedEffect }
        inputFor = id
        selectedInput = savedInputs[id]
        val loaded = withContext(Dispatchers.IO) { DiagnosticsStore.loadInput(selected) }
        if (selected?.id != id) return@LaunchedEffect
        selectedInput = loaded
        savedInputs = savedInputs + (id to loaded)
    }

    LaunchedEffect(previewFile) {
        val file = previewFile
        previewLines = if (file != null) withContext(Dispatchers.IO) { readTailLines(file) } else emptyList()
    }

    BackHandler(enabled = selected != null || selectedGame != null) {
        if (selected != null) selectedId = null else selectedGameId = null
    }

    val screen = LocalScreenful.current
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    val page = PaddingValues(
        start = safe.calculateStartPadding(direction) + screen.gutter,
        end = safe.calculateEndPadding(direction) + screen.gutter,
        top = safe.calculateTopPadding() + 10.dp,
        bottom = safe.calculateBottomPadding() + 16.dp,
    )
    val wide = Modifier.widthIn(max = 680.dp)
    val pageState = rememberSaveableStateHolder()
    val target = LogPage(selectedId, selectedGameId)
    AnimatedContent(
        targetState = target,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            fun depth(p: LogPage) = when {
                p.sessionId != null -> 2
                p.gameId != null -> 1
                else -> 0
            }
            if (depth(targetState) > depth(initialState)) forward() else backward()
        },
        label = "logmanager",
    ) { view ->
        pageState.SaveableStateProvider("${view.gameId ?: ""}:${view.sessionId ?: ""}") {
            val list = rememberLazyListState()
            val gameList = rememberLazyListState()
            val detailList = rememberLazyListState()
            val session = view.sessionId?.let { id -> sessions?.firstOrNull { it.id == id } }
            val game = view.gameId?.let { id -> availableGames.firstOrNull { it.id == id } }
            when {
                session == null && game == null -> {
        PinnedPage(
            page,
            scrolled = { list.canScrollBackward },
            header = {
                ScreenTitle(
                    "Log manager",
                    subtitle = "Available games, game log settings, feature fault detection & zip export",
                    modifier = wide,
                    onBack = { model.back() },
                    actions = {
                        RoundButton(Icons.Move, "Share all logs (.zip)", onClick = { shareZip(null) })
                        RoundButton(Icons.Sync, "Refresh", onClick = { revision++ })
                        RoundButton(Icons.Trash, "Clear all", onClick = { confirmClear = true })
                    },
                )
            },
        ) { inner ->
            LazyColumn(
                Modifier.fillMaxSize(),
                state = list,
                contentPadding = inner,
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                item {
                    SettingsGroup("Capture & export", wide.animateItem()) {
                        SettingRow(
                            "Debug capture for next launch",
                            detail = "Enables Wine error, DXVK, VKD3D, wrapper, PulseAudio info, DirectAudio, and Box64 crash logs for your next run only.",
                            icon = Icons.Terminal,
                            focusToggleAtTrailing = true,
                            onClick = {
                                val next = !nextRunDebug
                                nextRunDebug = next
                                DiagnosticsStore.setNextRunDebug(context, next)
                            },
                            trailing = {
                                Toggle(nextRunDebug) { next ->
                                    nextRunDebug = next
                                    DiagnosticsStore.setNextRunDebug(context, next)
                                }
                            },
                        )
                        SettingRow(
                            "Share all logs (.zip)",
                            value = if (sharingZip) "Zipping..." else if (logFiles.isEmpty()) "Sessions only" else "${logFiles.size} files",
                            detail = "Packages everything in Orion/logs plus captured session reports into a .zip to share.",
                            icon = Icons.Package,
                            onClick = if (sharingZip) null else ({ shareZip(null) }),
                        )
                    }
                }

                item {
                    SettingsGroup("Troubleshooting", wide.animateItem()) {
                        Kept("enable_wine_debug", false, "Wine log", Icons.Terminal, "Slows games down and can show file names; turn on only to look into a problem")
                        SettingRow("Wine log channels", value = channels.joinToString(", ").ifEmpty { "None" }, icon = Icons.Lines, variable = "WINEDEBUG", onClick = { choosing = true })
                        Kept("enable_box64_logs", false, "Box64 log", Icons.Terminal)
                    }
                }

                item {
                    SettingsGroup("Available games", wide.animateItem()) {
                        when {
                            model.games == null -> {
                                LoadingRow("Loading games...", icon = Icons.Clock)
                                repeat(2) { SkeletonRow() }
                            }
                            availableGames.isEmpty() -> {
                                SettingRow(
                                    "No installed games found",
                                    detail = "Add a game to your Library to configure its logging switches and inspect its sessions here.",
                                    icon = Icons.Play,
                                    trailing = {},
                                )
                            }
                            else -> {
                                availableGames.forEach { game ->
                                    val gameSessions = sessions.orEmpty().filter { sessionMatchesGame(it, game) }
                                    val hasIssue = gameSessions.any { it.analysis.issues.isNotEmpty() }
                                    val badge = when {
                                        gameSessions.isEmpty() -> "Logs settings"
                                        else -> "${gameSessions.size} ${if (gameSessions.size == 1) "session" else "sessions"}"
                                    }
                                    SettingRow(
                                        title = game.name,
                                        value = badge,
                                        detail = "${game.containerName} · Configure Wine/DXVK/VKD3D/Wrapper log switches & view reports",
                                        icon = Icons.Play,
                                        iconLit = hasIssue,
                                        onClick = { selectedGameId = game.id },
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    val listData = sessions
                    SettingsGroup("Recorded sessions", wide.animateItem()) {
                        when {
                            listData == null -> {
                                LoadingRow("Loading sessions...", icon = Icons.Clock)
                                repeat(2) { SkeletonRow() }
                            }
                            listData.isEmpty() -> {
                                SettingRow(
                                    "No sessions recorded yet",
                                    detail = "Start a game or container once to inspect feature health, audio logs, crashes, and reports.",
                                    icon = Icons.Log,
                                    trailing = {},
                                )
                            }
                            else -> {
                                listData.forEach { rec ->
                                    val statusText = formatStatus(rec.status)
                                    val featureNames = rec.analysis.issues.joinToString(", ") { it.feature }
                                    val detailText = buildString {
                                        append(formatTimestamp(rec.startedAtMs))
                                        if (rec.container.isNotBlank()) append(" · ").append(rec.container)
                                        append("\n").append(rec.analysis.headline)
                                        if (featureNames.isNotBlank()) append(" — ").append(featureNames)
                                    }
                                    SettingRow(
                                        title = rec.game,
                                        value = statusText,
                                        detail = detailText,
                                        icon = if (rec.analysis.issues.any { it.severity == DiagnosticsAnalyzer.IssueSeverity.CRASH }) Icons.About else Icons.Log,
                                        iconLit = rec.analysis.issues.isNotEmpty(),
                                        onClick = { selectedId = rec.id },
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    SettingsGroup("Files in logs folder", wide.animateItem()) {
                        if (!filesLoaded) {
                            LoadingRow("Looking through Orion logs...", icon = Icons.Folder)
                            repeat(2) { SkeletonRow() }
                        } else if (logFiles.isEmpty()) {
                            SettingRow(
                                "No files in Orion logs folder",
                                detail = "Component logs and saved .md reports appear here.",
                                icon = Icons.Folder,
                                trailing = {},
                            )
                        } else {
                            logFiles.forEach { file ->
                                SettingRow(
                                    title = file.name,
                                    value = StringUtils.formatBytes(file.length()),
                                    detail = formatTimestamp(file.lastModified()),
                                    icon = Icons.Terminal,
                                    onClick = { previewFile = file },
                                )
                            }
                        }
                    }
                }

                note?.let { msg ->
                    item {
                        RawText(msg, Modifier.padding(horizontal = 8.dp), color = InkSoft, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
}
                session == null && game != null -> {
        val gameSessions = remember(sessions, game) {
            sessions.orEmpty().filter { sessionMatchesGame(it, game) }
        }
        val readySetup = setupState?.takeIf { it.first == game.id }?.second
        val gameEditor = remember(readySetup) {
            readySetup?.let { ready -> SetupEditor(ready.setup, ready.choices) { setup, changes -> model.saveSetup(setup, changes) } }
        }
        PinnedPage(
            page,
            scrolled = { gameList.canScrollBackward },
            header = {
                ScreenTitle(
                    game.name,
                    subtitle = "${game.containerName} · Game log settings & captured sessions",
                    modifier = wide,
                    onBack = { selectedGameId = null },
                    actions = {
                        RoundButton(Icons.Move, "Share all logs (.zip)", onClick = { shareZip(null) })
                        RoundButton(Icons.Gear, "Full game settings", onClick = {
                            model.open(Screen.Configure(game.containerId, game.id, "LOGS"))
                        })
                    },
                )
            },
        ) { inner ->
            LazyColumn(
                Modifier.fillMaxSize(),
                state = gameList,
                contentPadding = inner,
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                item {
                    val ed = gameEditor
                    if (ed == null && game.id in setupCheckedFor) {
                        SettingsGroup("Game log settings", wide.animateItem()) {
                            SettingRow("This game has no saved setup yet", detail = "Configure it from the game's page first", icon = Icons.About)
                        }
                    } else if (ed == null) {
                        SettingsGroup("Game log settings", wide.animateItem()) {
                            LoadingRow("Loading game settings...", icon = Icons.Clock)
                            repeat(2) { SkeletonRow() }
                        }
                    } else {
                        Column(wide, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                            ed.LogSection()
                        }
                    }
                }

                item {
                    SettingsGroup("Sessions for ${game.name}", wide.animateItem()) {
                        if (gameSessions.isEmpty()) {
                            SettingRow(
                                "No recorded sessions for this game yet",
                                detail = "Launch ${game.name} to capture its crashes, errors, and logs here.",
                                icon = Icons.Log,
                                trailing = {},
                            )
                        } else {
                            gameSessions.forEach { rec ->
                                val statusText = formatStatus(rec.status)
                                val featureNames = rec.analysis.issues.joinToString(", ") { it.feature }
                                val detailText = buildString {
                                    append(formatTimestamp(rec.startedAtMs))
                                    append("\n").append(rec.analysis.headline)
                                    if (featureNames.isNotBlank()) append(" — ").append(featureNames)
                                }
                                SettingRow(
                                    title = rec.game,
                                    value = statusText,
                                    detail = detailText,
                                    icon = if (rec.analysis.issues.any { it.severity == DiagnosticsAnalyzer.IssueSeverity.CRASH }) Icons.About else Icons.Log,
                                    iconLit = rec.analysis.issues.isNotEmpty(),
                                    onClick = { selectedId = rec.id },
                                )
                            }
                        }
                    }
                }

                note?.let { msg ->
                    item {
                        RawText(msg, Modifier.padding(horizontal = 8.dp), color = InkSoft, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        gameEditor?.dialog?.invoke()
        }
                else -> {
                    val selected = session!!

        val input = selectedInput
        val filteredLines = remember(input, category, query) {
            if (input == null) emptyList()
            else {
                val base = when (category) {
                    1 -> input.wineLines
                    2 -> buildList {
                        addAll(input.pulseLines.map { "[pulse] $it" })
                        input.wineLines.filter { AUDIO_WINE_FILTER.containsMatchIn(it) }.forEach { add("[wine] $it") }
                        input.logcatLines.filter { AUDIO_LOGCAT_FILTER.containsMatchIn(it) }.forEach { add("[logcat] $it") }
                    }
                    3 -> buildList {
                        input.componentLogs.entries.forEach { (name, lines) -> lines.forEach { add("[$name] $it") } }
                        input.wineLines.filter { GFX_FILTER.containsMatchIn(it) }.forEach { add("[wine] $it") }
                        input.logcatLines.filter { GFX_FILTER.containsMatchIn(it) }.forEach { add("[logcat] $it") }
                    }
                    4 -> input.logcatLines
                    else -> buildList {
                        if (input.stack.isNotBlank()) addAll(input.stack.lines())
                        addAll(input.pulseLines.map { "[pulse] $it" })
                        addAll(input.wineLines.map { "[wine] $it" })
                        input.componentLogs.forEach { (name, lines) -> addAll(lines.map { "[$name] $it" }) }
                        addAll(input.logcatLines.map { "[logcat] $it" })
                    }
                }
                val q = query.trim()
                val matching = if (q.isEmpty()) base else base.filter { it.contains(q, ignoreCase = true) }
                matching.takeLast(250).map { Scrub.clean(it) }
            }
        }

        PinnedPage(
            page,
            scrolled = { detailList.canScrollBackward },
            header = {
                ScreenTitle(
                    selected.game,
                    subtitle = "${formatStatus(selected.status)} · ${selected.analysis.headline}",
                    modifier = wide,
                    onBack = { selectedId = null },
                    actions = {
                        RoundButton(Icons.Copy, "Copy report for fix", onClick = {
                            scope.launch {
                                val report = withContext(Dispatchers.IO) { DiagnosticsStore.formatSessionReport(context, selected) }
                                copyToClipboard(context, "Orion Diagnostics (${selected.game})", report)
                            }
                        })
                        RoundButton(Icons.Move, "Share logs (.zip)", onClick = { shareZip(selected.id) })
                        RoundButton(Icons.Save, "Save .md to logs", onClick = {
                            scope.launch {
                                val saved = withContext(Dispatchers.IO) { DiagnosticsStore.saveSessionReportToLogs(context, selected) }
                                model.storageChanged()
                                note = "Saved report to ${saved.name}"
                                Toast.makeText(context, "Saved ${saved.name}", Toast.LENGTH_SHORT).show()
                            }
                        })
                        RoundButton(Icons.Trash, "Delete session", onClick = { confirmDelete = selected })
                    },
                )
            },
        ) { inner ->
            LazyColumn(
                Modifier.fillMaxSize(),
                state = detailList,
                contentPadding = inner,
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    Column(wide.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AccentButton("Copy report", icon = Icons.Copy) {
                                scope.launch {
                                    val report = withContext(Dispatchers.IO) { DiagnosticsStore.formatSessionReport(context, selected) }
                                    copyToClipboard(context, "Orion Diagnostics (${selected.game})", report)
                                }
                            }
                            GlassButton(if (sharingZip) "Zipping..." else "Share .zip", icon = Icons.Move, enabled = !sharingZip) {
                                shareZip(selected.id)
                            }
                            GlassButton("Save .md", icon = Icons.Save) {
                                scope.launch {
                                    val saved = withContext(Dispatchers.IO) { DiagnosticsStore.saveSessionReportToLogs(context, selected) }
                                    model.storageChanged()
                                    note = "Saved report to ${saved.name}"
                                    Toast.makeText(context, "Saved ${saved.name}", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                        if (selected.analysis.issues.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                selected.analysis.issues.forEach { issue ->
                                    Chip(
                                        "${issue.severity.label}: ${issue.feature}",
                                        strong = issue.severity == DiagnosticsAnalyzer.IssueSeverity.CRASH,
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    SettingsGroup("Detected feature issues", wide.animateItem()) {
                        if (selected.analysis.issues.isEmpty()) {
                            SettingRow(
                                "No errors matched",
                                detail = "No crash signatures or subsystem error lines were detected in this session.",
                                icon = Icons.Check,
                                trailing = {},
                            )
                        } else {
                            selected.analysis.issues.forEach { issue ->
                                val evidenceText = buildString {
                                    append(issue.summary)
                                    issue.evidence.take(3).forEach { line ->
                                        append("\n• ").append(Scrub.clean(line))
                                    }
                                }
                                SettingRow(
                                    title = issue.feature,
                                    value = issue.severity.label,
                                    detail = evidenceText,
                                    icon = if (issue.severity == DiagnosticsAnalyzer.IssueSeverity.CRASH) Icons.About else Icons.Terminal,
                                    iconLit = true,
                                    trailing = {},
                                )
                            }
                        }
                    }
                }

                if (selected.features.isNotEmpty()) {
                    item {
                        SettingsGroup("Active features & settings", wide.animateItem()) {
                            selected.features.forEach { (key, value) ->
                                if (value.isNotBlank()) {
                                    SettingRow(
                                        title = key,
                                        value = Scrub.clean(value),
                                        trailing = {},
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    SettingsGroup("Captured log tail", wide.animateItem()) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Segmented(LOG_CATEGORIES, category) { category = it }
                            GlassField(query, { query = it }, "Filter log lines...", icon = Icons.Find)
                            if (input == null) {
                                LoadingRow("Loading log output...", icon = Icons.Lines)
                                repeat(2) { SkeletonRow() }
                            } else if (filteredLines.isEmpty()) {
                                RawText("No captured log lines match this filter.", color = InkSoft, style = MaterialTheme.typography.bodySmall)
                            } else {
                                Column(
                                    Modifier.fillMaxWidth()
                                        .glass(RoundedCornerShape(14.dp))
                                        .padding(10.dp)
                                        .horizontalScroll(rememberScrollState()),
                                ) {
                                    SelectionContainer {
                                        RawText(
                                            filteredLines.joinToString("\n"),
                                            color = Ink,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            lineHeight = 15.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                note?.let { msg ->
                    item {
                        RawText(msg, Modifier.padding(horizontal = 8.dp), color = InkSoft, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
                }
            }
        }
    }

    if (choosing) {
        val all = remember {
            runCatching { ArrayUtils.toStringArray(JSONArray(FileUtils.readString(context, "wine_debug_channels.json"))).toList() }.getOrDefault(emptyList())
        }
        var term by remember { mutableStateOf("") }
        // the chosen ones lead the list; their places are settled when it opens, so that no line moves under the finger
        val ordered = remember { channels.sorted() + all.filter { it !in channels } }
        val found = remember(term) { ordered.filter { it.contains(term.trim(), ignoreCase = true) } }
        GlassDialog("Wine log channels", { choosing = false }, scrolls = false) {
            GlassField(term, { term = it }, "Search", icon = Icons.Search)
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                if (term.isBlank()) item {
                    SettingRow("Usual channels", detail = OrionPaths.DEFAULT_WINE_DEBUG_CHANNELS.replace(",", ", "), icon = Icons.Sync, onClick = { keepChannels(OrionPaths.DEFAULT_WINE_DEBUG_CHANNELS.split(',')) })
                }
                items(found, key = { it }) { channel ->
                    val on = channel in channels
                    SettingRow(channel, onClick = { keepChannels(if (on) channels - channel else channels + channel) }, trailing = { Tick(on) })
                }
            }
        }
    }

    if (confirmClear) {
        GlassDialog(
            "Clear all logs?",
            { confirmClear = false },
            actions = {
                ButtonRow {
                    GlassButton("Cancel") { confirmClear = false }
                    AccentButton("Clear all") {
                        confirmClear = false
                        scope.launch {
                            withContext(Dispatchers.IO) { DiagnosticsStore.clearAll(context) }
                            selectedId = null
                            model.storageChanged()
                            revision++
                            note = "Cleared recorded sessions and log files."
                        }
                    }
                }
            },
        ) {
            Text(
                "Removes every recorded diagnostic session on this phone as well as component files in the Orion logs folder.",
                color = InkSoft,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    confirmDelete?.let { target ->
        GlassDialog(
            "Delete session?",
            { confirmDelete = null },
            actions = {
                ButtonRow {
                    GlassButton("Cancel") { confirmDelete = null }
                    AccentButton("Delete") {
                        confirmDelete = null
                        scope.launch {
                            withContext(Dispatchers.IO) { DiagnosticsStore.deleteSession(context, target.id) }
                            if (selectedId == target.id) selectedId = null
                            revision++
                        }
                    }
                }
            },
        ) {
            Text(
                "Delete diagnostics captured for ${target.game}?",
                color = InkSoft,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }

    previewFile?.let { file ->
        GlassDialog(
            file.name,
            { previewFile = null },
            actions = {
                ButtonRow {
                    GlassButton("Copy", icon = Icons.Copy) {
                        val content = previewLines.joinToString("\n")
                        copyToClipboard(context, file.name, content)
                    }
                    GlassButton("Delete", icon = Icons.Trash, tint = Danger) {
                        previewFile = null
                        scope.launch {
                            withContext(Dispatchers.IO) { file.delete() }
                            model.storageChanged()
                            revision++
                        }
                    }
                    AccentButton("Close") { previewFile = null }
                }
            },
        ) {
            val content = if (previewLines.isEmpty()) "(Empty or unreadable file)" else previewLines.joinToString("\n")
            Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                SelectionContainer {
                    RawText(
                        content,
                        color = InkSoft,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                }
            }
        }
    }
}
