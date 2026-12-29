package com.orion.emu.ui

import androidx.activity.compose.BackHandler
import androidx.compose.ui.focus.focusProperties
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import com.orion.emu.i18n.counted
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.orion.emu.library.DriveC
import com.orion.emu.library.Game
import com.orion.emu.library.GameMove
import com.orion.emu.library.GameMoves
import com.orion.emu.library.MovePlan
import com.orion.emu.library.StorageVolumes
import com.orion.emu.steam.SteamDownloads
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Lets the user choose where to move a game's files (Drive C, Phone, SD card, USB OTG, or a custom folder) and confirms the move. */
@Composable
fun MoveDialog(model: LibraryViewModel, game: Game, close: () -> Unit) {
    val context = LocalContext.current
    val options = remember(game.id, model.revision) { DriveC(context).options(game) }
    var pickedBase by remember(game.id) { mutableStateOf<File?>(null) }
    var pickedBack by remember(game.id) { mutableStateOf(false) }
    var pickedLabel by remember(game.id) { mutableStateOf<String?>(null) }
    var chosen by remember(game.id) { mutableStateOf(false) }
    var browsing by remember(game.id) { mutableStateOf(false) }

    if (browsing) {
        FolderDialog(null, { browsing = false }) { path ->
            val dir = File(path)
            pickedBase = dir
            pickedBack = false
            pickedLabel = StorageVolumes.matchVolume(context, dir)?.label ?: dir.name
            browsing = false
            chosen = true
        }
        return
    }

    if (!chosen) {
        GlassDialog("Move game files", close) {
            options.forEach { opt ->
                SettingRow(
                    opt.label, detail = opt.detail, icon = Icons.Disk,
                    onClick = {
                        pickedBase = opt.base
                        pickedBack = opt.back
                        pickedLabel = opt.label
                        chosen = true
                    },
                )
            }
            SettingRow("Choose a folder…", detail = "Phone, SD card, or USB drive", icon = Icons.Folder, onClick = { browsing = true })
        }
        return
    }

    val plan by produceState<MovePlan?>(null, game.id, pickedBase, pickedBack) {
        value = withContext(Dispatchers.IO) {
            runCatching { DriveC(context).plan(game, pickedBase, pickedBack, pickedLabel) }
                .getOrElse { MovePlan.Refused("The folder could not be read: ${it.message}") }
        }
    }
    val found = plan
    val title = when {
        pickedBack -> "Move back?"
        pickedBase == null -> "Move to drive C?"
        else -> "Move to ${pickedLabel ?: "folder"}?"
    }
    GlassDialog(
        title, close,
        actions = {
            ButtonRow {
                GlassButton("Back") { chosen = false }
                if (found is MovePlan.Ready && found.fits) GlassButton("Move", tint = Amber) {
                    close()
                    model.moveFiles(found)
                }
            }
        },
    ) {
        @Composable
        fun line(text: String, color: Color = InkSoft) =
            Text(text, Modifier.padding(horizontal = 6.dp, vertical = 3.dp), color = color, style = MaterialTheme.typography.bodyMedium)
        when (found) {
            null -> Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.Center) {
                CircularProgressIndicator(Modifier.size(26.dp), color = Amber, strokeWidth = 3.dp)
            }
            is MovePlan.Refused -> line(found.why)
            is MovePlan.Ready -> {
                line("From")
                line(placeText(context, found.from), Ink)
                line("To")
                line(placeText(context, found.to), Ink)
                line("${counted(found.files, "file", "files")} · ${SteamDownloads.size(found.bytes)} · ${SteamDownloads.size(found.free)} free there")
                if (!found.fits) line("There is not enough room.", Danger)
                else line("The files are copied and checked first, and only then deleted from where they are now.")
                if (found.toDriveC) line(
                    if (found.steam != null) "Drive C is Orion's own storage: removing Orion removes the game."
                    else "Drive C is Orion's own storage: removing Orion or this container removes the game. " +
                        "A game that was set up by an installer may not start from a new place; you can move it back.",
                )
            }
        }
    }
}

/** Covers the screen while a game's files are on their way, and lets the move be stopped. */
@Composable
fun Moving(model: LibraryViewModel) {
    val move by GameMoves.state.collectAsState()
    var last by remember { mutableStateOf<GameMove?>(null) }
    if (move != null) last = move
    val view = LocalView.current
    view.keepScreenOn = move != null
    AnimatedVisibility(move != null, enter = fadeIn(), exit = fadeOut()) {
        val shown = last ?: return@AnimatedVisibility
        BackHandler {}
        Box(
            Modifier.fillMaxSize().background(Color(0xD1000000)).focusProperties { canFocus = false }.clickable(remember { MutableInteractionSource() }, indication = null) {},
            contentAlignment = Alignment.Center,
        ) {
            Column(Modifier.padding(24.dp).widthIn(max = 420.dp).fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(22.dp)) {
                Text(
                    when {
                        shown.back -> "Moving back"
                        shown.targetLabel != null -> "Moving to ${shown.targetLabel}"
                        else -> "Moving to drive C"
                    },
                    color = Ink, style = MaterialTheme.typography.titleMedium,
                )
                Text(shown.name, Modifier.padding(top = 4.dp), color = InkSoft, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(16.dp))
                val bar = Modifier.fillMaxWidth().height(6.dp)
                if (shown.switching || shown.total <= 0) LinearProgressIndicator(bar, color = Amber, trackColor = Color(0x33FFFFFF))
                else LinearProgressIndicator(
                    { (shown.done.toFloat() / shown.total).coerceIn(0f, 1f) }, bar,
                    color = Amber, trackColor = Color(0x33FFFFFF), gapSize = 0.dp, drawStopIndicator = {},
                )
                Text(
                    if (shown.switching) "Removing the old copy…"
                    else "${SteamDownloads.size(shown.done.coerceAtLeast(1))} of ${SteamDownloads.size(shown.total)}" +
                        if (shown.speed > 0) " · ${SteamDownloads.size(shown.speed)}/s" else "",
                    Modifier.padding(top = 10.dp), color = InkSoft, style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(16.dp))
                ButtonRow { GlassButton("Stop", enabled = !shown.switching) { GameMoves.cancel() } }
            }
        }
    }
}
