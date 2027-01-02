package com.orion.emu.ui

import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.PI
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.orion.emu.core.StringUtils
import com.orion.emu.library.PackageDownloads
import com.orion.emu.library.PackageTask
import com.orion.emu.library.SetupBundle
import com.orion.emu.library.SetupBundle.BackupEntry
import com.orion.emu.library.SetupBundle.Category
import com.orion.emu.library.SystemSetup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Phase { ASK, RUN, FAILED, PICK, DONE }

/** What the player reads on the dark: no grey that is hard to see. */
private val Quiet = Color(0xB3EBEBF0)

/**
 * Shown while Orion's system files are downloaded and unpacked: the first time with the permissions Orion asks
 * for, and again when they are reinstalled. Nothing behind it can be used meanwhile. In a portrait phone it is one
 * column, in landscape two (the words on the left, what the player does on the right), and what changes from one
 * step to the next changes in place: nothing around it moves.
 */
@Composable
fun FirstStartScreen(model: LibraryViewModel, host: Host, install: Install) {
    BackHandler {}
    val view = LocalView.current
    DisposableEffect(install.running) {
        view.keepScreenOn = install.running
        onDispose { view.keepScreenOn = false }
    }
    val shown by animateFloatAsState(install.percent / 100f, tween(400), label = "installed")
    // when everything is in place, the player picks what runs the games
    val choosing = install.first && !install.running && !install.failed && model.wineMissing
    LaunchedEffect(choosing) { if (choosing) model.lookForRecommendation() }
    val tasks by PackageDownloads.state.collectAsState()
    val task = model.recommended?.remoteUrl?.let { tasks[it] }
    var asked by remember { mutableStateOf(false) }
    // a download that is done leaves no task for a moment before the Wine shows as installed: the card does not go back to the button
    LaunchedEffect(asked, task == null) {
        if (asked && task == null) {
            delay(4000)
            asked = false
        }
    }
    val phase = when {
        install.failed -> Phase.FAILED
        install.asking -> Phase.ASK
        install.running -> Phase.RUN
        choosing -> Phase.PICK
        else -> Phase.DONE
    }

    // a checkpoint at each quarter, as a game saves; and a rise when it is all done, or a low note when it failed
    val feel = LocalView.current
    val quarter = if (phase == Phase.RUN) (install.percent / 25).coerceIn(0, 3) else 0
    LaunchedEffect(quarter) { if (quarter > 0) Feel.play(feel, Feel.Cue.STAR, quarter - 1) }
    LaunchedEffect(phase) {
        if (phase == Phase.DONE || phase == Phase.PICK) Feel.play(feel, Feel.Cue.SUCCESS)
        if (phase == Phase.FAILED) Feel.play(feel, Feel.Cue.ERROR)
    }
    val dawn by animateFloatAsState(
        when (phase) {
            Phase.FAILED -> 0.1f
            Phase.ASK -> 0.25f
            Phase.RUN -> 0.25f + 0.6f * shown
            else -> 1f
        },
        tween(900), label = "dawn",
    )
    val access = model.fileAccess && (Build.VERSION.SDK_INT < 33 || model.notificationsAllowed)
    val size = Formatter.formatShortFileSize(LocalContext.current, install.bytes)

    BoxWithConstraints(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null) {}) {
        // the chosen Material 3 background colour, picture or gradient shows through this setup overlay too
        ThemeBackground(LocalTheme.current)
        // the words lie on a soft shade, and below them the day comes up as Orion gets ready
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Color(0x80000000))
            val rise = 0.14f + 0.08f * dawn
            drawRect(
                Brush.verticalGradient(
                    listOf(Color.Transparent, Amber.copy(alpha = 0.02f + 0.06f * dawn)),
                    startY = this.size.height * (1f - rise), endY = this.size.height,
                ),
            )
        }
        Crossfade(phase, animationSpec = tween(320), label = "step") { now ->
            val landscape = maxWidth > maxHeight
            val heading: @Composable () -> Unit = { Heading(now, install, size, access) }
            val panel: @Composable () -> Unit = { Panel(now, install, shown, access, model, host, task, finishing = asked && task == null, onAsk = { asked = true }) }
            val buttons: @Composable () -> Unit = { Buttons(now, install, access, model, host) }
            val insets = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
            if (landscape) {
                Row(insets.padding(horizontal = 32.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) { heading() }
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Spacer(Modifier.height(4.dp))
                            panel()
                        }
                        Spacer(Modifier.height(12.dp))
                        buttons()
                    }
                }
            } else {
                val top = (maxHeight.value * 0.09f).dp
                Column(insets.padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                        Spacer(Modifier.height(top))
                        heading()
                        Spacer(Modifier.height(28.dp))
                        panel()
                        Spacer(Modifier.height(16.dp))
                    }
                    Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(top = 8.dp, bottom = 20.dp)) { buttons() }
                }
            }
        }
    }
}

@Composable
private fun Heading(phase: Phase, install: Install, size: String, access: Boolean) {
    Column(Modifier.fillMaxWidth()) {
        Text("ORION", color = Amber, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, letterSpacing = 3.sp, fontWeight = FontWeight.SemiBold))
        Spacer(Modifier.height(10.dp))
        Text(
            when (phase) {
                Phase.FAILED -> "Something went wrong"
                Phase.ASK -> "Before we start"
                Phase.PICK -> "Choose your Wine or Proton"
                Phase.RUN -> if (install.first) "Getting Orion ready" else "Reinstalling"
                Phase.DONE -> "Orion is ready"
            },
            color = Ink,
            style = MaterialTheme.typography.headlineSmall.copy(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp, shadow = Halo),
        )
        Spacer(Modifier.height(10.dp))
        Text(
            when (phase) {
                Phase.FAILED -> install.problem ?: "Orion could not get ready."
                Phase.ASK -> "Orion needs to download some required packages, about $size, before it can run games." +
                    (if (install.askMobile) " You are on mobile data, so Wi-Fi is best." else "") +
                    (if (access) " It carries on in the background if you leave the app." else " Allow both below to continue.")
                Phase.RUN -> "This happens once. You can leave the app: it carries on in the background."
                Phase.PICK -> "It runs your Windows games. Take Orion's pick, or browse every source. More can be added later."
                Phase.DONE -> "Everything is in place."
            },
            color = Quiet, modifier = Modifier.heightIn(min = 66.dp),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, lineHeight = 22.sp, shadow = Halo),
        )
    }
}

/** What the player looks at or does: the progress while it runs, the permissions before it starts, the choice of a Wine after. */
@Composable
private fun Panel(phase: Phase, install: Install, shown: Float, access: Boolean, model: LibraryViewModel, host: Host, task: PackageTask?, finishing: Boolean, onAsk: () -> Unit) {
    if (install.first && (phase == Phase.ASK || phase == Phase.DONE && !access)) {
        SettingsGroup("Orion asks for", Modifier.fillMaxWidth()) {
            SettingRow(
                "Your phone's files", detail = "To find games and read their files", icon = Icons.Folder,
                onClick = if (model.fileAccess) null else ({ host.requestFileAccess() }),
                trailing = { if (model.fileAccess) Tick(true) else Text("Allow", color = Amber, style = MaterialTheme.typography.labelLarge) },
            )
            if (Build.VERSION.SDK_INT >= 33) SettingRow(
                "Notifications", detail = "Keeps a game alive while another app is in front", icon = Icons.Bell,
                onClick = if (model.notificationsAllowed) null else ({ host.requestNotifications() }),
                trailing = { if (model.notificationsAllowed) Tick(true) else Text("Allow", color = Amber, style = MaterialTheme.typography.labelLarge) },
            )
        }
    }
    if (phase == Phase.RUN) Progress(install, shown)
    if (phase == Phase.DONE && install.first) Achievement()
    if (phase == Phase.PICK) WineChoice(model, host, task, Modifier.fillMaxWidth(), finishing, onAsk)
}

@Composable
private fun Progress(install: Install, shown: Float) {
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                install.label, Modifier.weight(1f), color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
            )
            Text("${install.percent}%", color = Amber, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
        }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Color(0x26FFFFFF))) {
            Box(Modifier.fillMaxWidth(shown.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(Brush.horizontalGradient(listOf(AmberDeep, Amber))))
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            val at = if (install.installing) 1 else 0
            listOf("Download", "Set up", "Ready").forEachIndexed { index, name ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(if (index <= at) Amber else Color(0x4DFFFFFF)))
                    Text(name, color = if (index == at) Ink else Quiet, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = if (index == at) FontWeight.SemiBold else FontWeight.Normal))
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x1FFFFFFF)))
        Spacer(Modifier.height(12.dp))
        FunLine()
    }
}

@Composable
private fun Buttons(phase: Phase, install: Install, access: Boolean, model: LibraryViewModel, host: Host) {
    val button = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (phase) {
            Phase.FAILED -> {
                AccentButton("Try again", button) { model.installSystem() }
                RestoreBackup(model, host, button)
            }
            Phase.ASK -> {
                AccentButton("Download", button, enabled = access) { SystemSetup.accept() }
                RestoreBackup(model, host, button)
            }
            Phase.PICK -> {
                GlassButton("Browse all sources", button) { model.browseSources() }
                GlassButton("Choose later", button) { model.closeInstall() }
            }
            Phase.DONE -> if (install.first) AccentButton("Start playing", button, enabled = access) { model.closeInstall() }
            Phase.RUN -> {}
        }
    }
}

private fun DrawScope.drawStar(center: Offset, outer: Float, inner: Float, color: Color) {
    val path = Path()
    for (i in 0 until 10) {
        val radius = if (i % 2 == 0) outer else inner
        val angle = -PI / 2 + i * PI / 5
        val point = Offset(center.x + (radius * cos(angle)).toFloat(), center.y + (radius * sin(angle)).toFloat())
        if (i == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
    }
    path.close()
    drawPath(path, color)
}

/** What a game shows when something was done: the first start is one. The star is Orion's. */
@Composable
private fun Achievement() {
    Row(
        Modifier.fillMaxWidth().glass(RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(44.dp)) {
            drawCircle(Amber.copy(alpha = 0.16f))
            drawCircle(Amber.copy(alpha = 0.5f), style = Stroke(1.5.dp.toPx()))
            drawStar(center, 13.dp.toPx(), 5.5.dp.toPx(), AmberLight)
        }
        Column {
            Text("ACHIEVEMENT UNLOCKED", color = Amber, style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.SemiBold))
            Spacer(Modifier.height(2.dp))
            Text("Welcome to Orion", color = Ink, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium))
            Text("Everything is set up. Time to play.", color = Quiet, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp))
        }
    }
}

private val FUN = listOf(
    "Teaching your phone to run Windows games\u2026",
    "Convincing the GPU to cooperate\u2026",
    "Polishing every last pixel\u2026",
    "Feeding the shader gremlins\u2026",
    "Counting polygons. So many polygons\u2026",
    "Warming up the frame buffer\u2026",
    "Dusting off some old DirectX\u2026",
    "Stretching your thumbs for the first game\u2026",
    "Almost there. Probably\u2026",
    "Your phone is about to do something it was never meant to.",
)

/** A light line that changes every few seconds while Orion works. It has a place of its own, so nothing around it moves. */
@Composable
private fun FunLine() {
    var at by remember { mutableIntStateOf((System.nanoTime() % FUN.size).toInt()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(5000)
            at = (at + 1) % FUN.size
        }
    }
    Box(Modifier.fillMaxWidth().height(40.dp), contentAlignment = Alignment.TopStart) {
        Crossfade(at, animationSpec = tween(700), label = "fun") { line ->
            Text(FUN[line], color = Quiet, maxLines = 2, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp))
        }
    }
}

/** Orion's own pick of a Wine: one tap to download it, with its progress. */
@Composable
private fun WineChoice(model: LibraryViewModel, host: Host, task: PackageTask?, modifier: Modifier, finishing: Boolean, onAsk: () -> Unit) {
    val offer = model.recommended
    val context = LocalContext.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (offer == null) {
            Text("Orion's pick could not be found just now. Browse the sources, or try again later.", color = Quiet, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp))
            RestoreBackup(model, host, Modifier.fillMaxWidth().heightIn(min = 48.dp))
            return@Column
        }
        val name = friendly(offer.verName)
        val size = Formatter.formatShortFileSize(context, offer.size + offer.prefixSize)
        SettingsGroup("Recommended", Modifier.fillMaxWidth()) {
            SettingRow(name, detail = "Made for Orion \u00B7 about $size", icon = Icons.Wine, onClick = null, trailing = {})
        }
        when {
            task != null && task.running -> {
                val percent = if (task.total > 0) (task.done * 100 / task.total).toInt() else 0
                LinearProgressIndicator(
                    progress = { percent / 100f }, modifier = Modifier.fillMaxWidth().height(10.dp).clip(CircleShape),
                    color = Amber, trackColor = Color(0x26FFFFFF), gapSize = 0.dp, drawStopIndicator = {},
                )
                Text("Getting it ready \u00B7 $percent %. You can leave the app: it carries on in the background.", color = Quiet, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp))
            }
            task != null && task.step == PackageTask.Step.FAILED -> {
                Text(task.problem ?: "That did not work", color = Quiet, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp))
                AccentButton("Try again", Modifier.fillMaxWidth().heightIn(min = 48.dp)) { onAsk(); model.downloadRecommended() }
            }
            finishing -> {
                LinearProgressIndicator(
                    progress = { 1f }, modifier = Modifier.fillMaxWidth().height(10.dp).clip(CircleShape),
                    color = Amber, trackColor = Color(0x26FFFFFF), gapSize = 0.dp, drawStopIndicator = {},
                )
                Text("Finishing up\u2026", color = Quiet, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp))
            }
            else -> {
                AccentButton("Download recommended", Modifier.fillMaxWidth().heightIn(min = 48.dp)) { onAsk(); model.downloadRecommended() }
                RestoreBackup(model, host, Modifier.fillMaxWidth().heightIn(min = 48.dp))
            }
        }
    }
}

/** The way back in from a backup: the button, why the last try failed, and the choice of what to restore. */
@Composable
private fun RestoreBackup(model: LibraryViewModel, host: Host, button: Modifier) {
    val itch: ItchModel = viewModel()
    var showImport by remember { mutableStateOf(false) }
    GlassButton("Restore a backup", button) {
        model.importError = null
        showImport = true
    }
    model.importError?.let { Text(it, color = Danger, style = MaterialTheme.typography.bodySmall) }
    if (showImport) {
        SetupImportPickerDialog(
            model = model,
            host = host,
            onDismiss = { showImport = false },
            onImport = { entry, selectedIds ->
                showImport = false
                model.importSetup(entry, selectedIds) { itch.restored() }
            },
        )
    }
}

/** Lets the player pick a `.zip` backup on first start and choose what to take from it. */
@Composable
private fun SetupImportPickerDialog(
    model: LibraryViewModel,
    host: Host,
    onDismiss: () -> Unit,
    onImport: (BackupEntry, Set<String>) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<BackupEntry?>(null) }
    var readingFile by remember { mutableStateOf(false) }
    var pickError by remember { mutableStateOf<String?>(null) }
    val backups by produceState<List<BackupEntry>?>(null, model.fileAccess) {
        value = withContext(Dispatchers.IO) { SetupBundle.listBackups(context) }
    }
    // the picked copy is cleared by Cancel and Back; an import clears it itself when it is done with the file
    fun cancel() {
        SetupBundle.clearPickedCache(context)
        onDismiss()
    }

    val chosen = picked
    if (chosen == null) {
        GlassDialog(
            title = "Restore a backup",
            onDismiss = ::cancel,
            actions = { ButtonRow { GlassButton("Cancel") { cancel() } } },
        ) {
            SettingRow(
                if (readingFile) "Reading backup .zip…" else "Choose backup .zip from storage",
                detail = "Pick an Orion backup .zip from Downloads, SD card or USB",
                icon = Icons.Open,
                onClick = if (!readingFile) ({
                    pickError = null
                    host.pickFile { uri ->
                        readingFile = true
                        scope.launch {
                            val staged = withContext(Dispatchers.IO) { SetupBundle.stagePickedUri(context, uri) }
                            readingFile = false
                            if (staged == null) pickError = "That file is not a valid Orion backup .zip" else picked = staged
                        }
                    }
                }) else null,
                trailing = if (readingFile) ({ CircularProgressIndicator(Modifier.size(20.dp), color = Amber, strokeWidth = 2.dp) }) else null,
            )
            pickError?.let {
                Text(it, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = Danger, style = MaterialTheme.typography.bodySmall)
            }
            val list = backups
            if (list == null) {
                Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), color = Amber)
                }
            } else if (list.isEmpty()) {
                Text(
                    if (model.fileAccess) "No saved backups found on this phone. Tap above to pick a .zip file."
                    else "Allow your phone's files to list saved backups, or tap above to pick a .zip file.",
                    Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    color = InkSoft,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Text("SAVED BACKUPS", Modifier.padding(start = 10.dp, top = 8.dp, bottom = 4.dp), color = InkFaint, style = MaterialTheme.typography.labelMedium)
                list.forEach { entry ->
                    SettingRow(
                        entry.name,
                        detail = formatBackupMeta(entry),
                        value = StringUtils.formatBytes(entry.summary.sizeBytes),
                        icon = if (entry.isLegacyFolder) Icons.Folder else Icons.Package,
                        onClick = if (!readingFile) ({
                            pickError = null
                            picked = entry
                        }) else null,
                    )
                }
            }
        }
    } else {
        val selected = remember(chosen) { mutableStateMapOf<String, Boolean>().apply { chosen.items.forEach { put(it.id, true) } } }
        val expanded = remember(chosen) { mutableStateMapOf<Category, Boolean>().apply { Category.entries.forEach { put(it, false) } } }
        val wantedIds = chosen.items.filter { selected[it.id] != false }.map { it.id }.toSet()

        GlassDialog(
            title = chosen.name,
            onDismiss = ::cancel,
            actions = {
                ButtonRow {
                    GlassButton("Back") {
                        if (chosen.isExternal) SetupBundle.clearPickedCache(context)
                        picked = null
                    }
                    AccentButton("Restore", enabled = wantedIds.isNotEmpty()) { onImport(chosen, wantedIds) }
                }
            },
        ) {
            Text(
                "${formatBackupMeta(chosen)} · ${StringUtils.formatBytes(chosen.summary.sizeBytes)}",
                Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                color = InkSoft,
                style = MaterialTheme.typography.bodySmall,
            )
            BackupCategoryTree(items = chosen.items, selected = selected, expanded = expanded, enabled = true)
            Text(
                "Everything in this backup is selected. Open a category to uncheck items.",
                Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                color = InkFaint,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** "proton-11-arm64ec" as a player reads it: "Proton 11 \u00B7 ARM64EC". */
private fun friendly(name: String): String {
    val parts = Regex("^(proton|wine)-([0-9][0-9.]*)(?:-(.+))?$", RegexOption.IGNORE_CASE).find(name)?.groupValues
        ?: return name.replace('-', ' ').replaceFirstChar { it.uppercase() }
    return parts[1].replaceFirstChar { it.uppercase() } + " " + parts[2] + if (parts[3].isNotEmpty()) " \u00B7 " + parts[3].uppercase() else ""
}
