package com.orion.emu.ui

import android.view.KeyEvent
import com.orion.emu.library.GamePlace
import com.orion.emu.library.LibraryView
import com.orion.emu.library.DriveC
import com.orion.emu.library.StorageVolumes
import android.content.Context
import androidx.compose.runtime.collectAsState
import com.orion.emu.library.GameLibrary
import com.orion.emu.library.Store
import com.orion.emu.saves.SaveBackups
import com.orion.emu.steam.FriendsStatus
import com.orion.emu.steam.SteamOffline
import com.orion.emu.steam.SteamAchievements
import com.orion.emu.library.GameFiles
import com.orion.emu.steam.SteamDownloads
import com.orion.emu.steam.SteamLibrary
import com.orion.emu.steam.SteamVerified
import com.orion.emu.library.DxvkOverlay
import com.orion.emu.container.Container
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clipToBounds
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import com.orion.emu.i18n.counted
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import com.orion.emu.library.DeviceScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.orion.emu.library.ContainerChoice
import com.orion.emu.library.Game
import com.orion.emu.library.GameSettings
import com.orion.emu.library.VulkanWrappers
import com.orion.emu.library.LibraryStore
import com.orion.emu.library.VideoLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

internal enum class Sheet { NONE, MENU, CONTAINER, RESOLUTION, LIMIT, WRAPPER, DXML_NOTICE, DXML_NEEDS_ORION, CONTROLS, ARGUMENTS, SEARCH, RENAME, REMOVE, DELETE, TRAILER, FORGET, DXML_OVERLAY, DXVK_OVERLAY, DRIVE, CUSTOM, TAGS, COLLECTIONS, EXE }

/** The parts of a game's page that are read from files. */
class PageFacts(val settings: GameSettings?, val achievements: String?, val offline: SteamOffline.State?, val backups: Int?, val place: GamePlace) {
    companion object {
        fun read(context: Context, library: GameLibrary, game: Game) = PageFacts(
            library.settings(game), game.steamApp?.let { achievementsLine(context, it) },
            game.steamApp?.let { SteamOffline(context).state(it) }, backupCount(context, game), placeOf(context, game),
        )
    }
}

private fun achievementsLine(context: Context, appId: Int): String? =
    SteamAchievements(context).known(appId)?.takeIf { it.isNotEmpty() }?.let { list -> "${list.count { it.unlocked }} of ${list.size}" }

private fun placeOf(context: Context, game: Game): GamePlace = runCatching { DriveC(context).place(game) }.getOrDefault(GamePlace.UNKNOWN)

/** Where the game's files are, read again whenever the library is. */
@Composable
private fun rememberPlace(model: LibraryViewModel, game: Game): GamePlace {
    val context = LocalContext.current
    val place by produceState(model.facts(game.id)?.place ?: GamePlace.UNKNOWN, game.id, model.revision) {
        value = withContext(Dispatchers.IO) { placeOf(context, game) }
    }
    return place
}

private fun backupCount(context: Context, game: Game): Int? = runCatching { SaveBackups(context).list(game).size }.getOrNull()

@Composable
fun GameScreen(model: LibraryViewModel, host: Host, id: String, landscape: Boolean) {
    val game = model.game(id)
    if (game == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (model.games == null) CircularProgressIndicator(color = Amber)
            else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("This game is no longer in the library", color = InkSoft)
                Spacer(Modifier.height(14.dp))
                GlassButton("Back", icon = Icons.Back) { model.back() }
            }
        }
        return
    }

    val settings by produceState(model.facts(game.id)?.settings, game.id, model.revision) { value = if (game.pending != null) null else withContext(Dispatchers.IO) { model.library.settings(game) } }
    // this page's pictures and size go ahead of the rest of the library
    LaunchedEffect(game.id) { model.visit(game) }
    var installing by remember { mutableStateOf(false) }
    // a YouTube video is only ever shown in YouTube's own player, never behind the title
    val youTube = VideoLink.youTubeId(game.info.trailer)
    val trailer = rememberTrailer(game.info.trailer.takeIf { youTube == null })
    var sheet by remember { mutableStateOf(Sheet.NONE) }

    // the trailer starts by itself once the page has arrived, if the user's data setting allows it
    LaunchedEffect(trailer) {
        val allowed = when (model.library.trailers) {
            2 -> true
            1 -> VideoLink.onPhone(game.info.trailer) || model.library.unmeteredNetwork()
            else -> false
        }
        if (trailer != null && allowed) {
            delay(1200)
            trailer.start()
        }
    }

    val blocker = model.playBlocker(game)
    PadButton(KeyEvent.KEYCODE_BUTTON_START, if (game.pending != null) "Download" else "Play") {
        if (game.pending != null) installing = true else if (blocker == null) model.launch(host.activity, game)
    }
    PadButton(KeyEvent.KEYCODE_BUTTON_X, "More") { sheet = Sheet.MENU }
    PadButton(KeyEvent.KEYCODE_BUTTON_Y, "Star") { model.favourite(game) }

    androidx.compose.runtime.CompositionLocalProvider(LocalInstallRequest provides { installing = true }) {
    Box(Modifier.fillMaxSize()) {
        val watch: (() -> Unit)? = if (youTube != null) ({ host.activity.startActivity(YouTubeActivity.intent(host.activity, game.info.trailer!!)) }) else null
        if (landscape) Wide(model, host, game, settings, trailer, watch) { sheet = it }
        else Tall(model, host, game, settings, trailer, watch) { sheet = it }
        AnimatedVisibility(trailer?.fullscreen == true, enter = fadeIn(tween(220)), exit = fadeOut(tween(180))) {
            if (trailer != null) FullscreenTrailer(trailer)
        }
    }
    }

    Sheets(model, host, game, settings, sheet) { sheet = it }
    // the store's own dialog: size, where to install, the download itself
    if (installing && game.pending != null) StoreInstallDialog(model, host, game) { installing = false }
}

/** Lets everything below [from] (a fraction of the height) fade to nothing. */
private fun Modifier.fadeOutBelow(from: Float): Modifier = graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
    drawContent()
    drawRect(Brush.verticalGradient(from to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
}

/** The artwork with the trailer fading in over it. */
@Composable
private fun Stage(game: Game, trailer: Trailer?, modifier: Modifier) {
    Box(modifier) {
        Crossfade(game.hero ?: game.wide ?: game.cover, animationSpec = tween(500), label = "hero") {
            GameArt(it, game.name, Modifier.fillMaxSize(), showTitle = false)
        }
        if (trailer != null && trailer.started && !trailer.fullscreen && !trailer.failed) VideoSurface(trailer, Modifier.fillMaxSize(), fill = true)
    }
}

@Composable
private fun TrailerButtons(trailer: Trailer?, onYouTube: (() -> Unit)?, modifier: Modifier = Modifier) {
    if (onYouTube != null) GlassButton("Trailer", modifier, icon = Icons.Play, onArt = true, onClick = onYouTube)
    if (trailer == null || trailer.failed) return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!trailer.started) GlassButton("Trailer", icon = Icons.Play, onArt = true) { trailer.watch() }
        else {
            if (!trailer.showing) CircularProgressIndicator(Modifier.size(22.dp), color = Amber, strokeWidth = 2.dp)
            RoundButton(if (trailer.playing) Icons.Pause else Icons.Play, "Play or pause", size = 38.dp, onArt = true) { trailer.toggle() }
            RoundButton(if (trailer.muted) Icons.SoundOff else Icons.SoundOn, "Sound", size = 38.dp, onArt = true) { trailer.sound(trailer.muted) }
            RoundButton(Icons.Expand, "Full screen", size = 38.dp, onArt = true) { trailer.watch() }
        }
    }
}

@Composable
private fun TopButtons(model: LibraryViewModel, game: Game, name: () -> Float, onSheet: (Sheet) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RoundButton(Icons.Back, "Back", onArt = true) { model.back() }
        Text(
            game.name, Modifier.weight(1f).padding(horizontal = 12.dp).graphicsLayer { alpha = name() },
            color = OnArt, style = MaterialTheme.typography.titleMedium.copy(shadow = OnArtHalo), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        RoundButton(if (game.info.favourite) Icons.Star else Icons.StarOutline, "Favourite", Modifier.padDown(), tint = if (game.info.favourite) Amber else Ink, onArt = true) { model.favourite(game) }
        Spacer(Modifier.width(10.dp))
        RoundButton(Icons.More, "More", Modifier.padDown(), onArt = true) { onSheet(Sheet.MENU) }
    }
}

/** How far below the buttons of a scrolled page its shade thins out - long and soft, so content
 * scrolling under the header dissolves instead of being cut by a hard band. */
private val HeaderFade = 44.dp

@Composable
private fun Tall(model: LibraryViewModel, host: Host, game: Game, settings: GameSettings?, trailer: Trailer?, onYouTube: (() -> Unit)?, onSheet: (Sheet) -> Unit) {
    val screen = LocalScreenful.current
    val scroll = rememberScrollState()
    val picture = with(LocalDensity.current) { screen.stage.toPx() }
    // 0 while the picture is in view, 1 once the top buttons would lie on the text below it
    val covered = { ((scroll.value - picture * 0.5f) / (picture * 0.22f)).coerceIn(0f, 1f) }
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(screen.stage)) {
            // the art melts away over the page's own background (sky or your picture), so the hero has no
            // hard lower edge cutting across the screen; only a whisper of scrim remains behind the logo row
            Box(Modifier.fillMaxSize().clipToBounds().fadeOutBelow(0.55f)) {
                // the picture follows the page more slowly than the text does
                Stage(game, trailer, Modifier.fillMaxSize().graphicsLayer { translationY = scroll.value * 0.4f })
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x8C000000), 0.25f to Color.Transparent, 0.62f to Color.Transparent, 1f to Color(0x40000000))))
            }
            Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 18.dp, end = 16.dp, bottom = 22.dp), verticalAlignment = Alignment.Bottom) {
                // without a logo the name stands once, below
                Box(Modifier.weight(1f).height(84.dp)) { if (game.logo != null) TitleArt(game, Modifier.fillMaxSize()) }
                Spacer(Modifier.width(12.dp))
                TrailerButtons(trailer, onYouTube)
            }
        }
        Column(Modifier.widthIn(max = screen.column).fillMaxWidth().padding(horizontal = screen.gutter).windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 18.dp + PadRoom)) {
            // the cover and title ride up over the hero's melted edge instead of butting against it
            Box(Modifier.offset(y = (-20).dp)) {
                Identity(game, model.fetching[game.id] == true, cover = !screen.tiny)
            }
            Spacer(Modifier.height(16.dp))
            PlayButton(model, host, game, Modifier.fillMaxWidth())
            Spacer(Modifier.height(22.dp))
            StoreAbout(model, game)
            Panel(model, host, game, settings, onSheet)
        }
    }
    // once the page lies under the buttons it sinks into black behind them, without an edge
    Box(
        Modifier.fillMaxWidth().drawBehind {
            val buttons = 1f - HeaderFade.toPx() / size.height
            drawRect(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.72f),
                    buttons * 0.55f to Color.Black.copy(alpha = 0.40f),
                    buttons to Color.Black.copy(alpha = 0.18f),
                    1f to Color.Transparent,
                ),
                alpha = covered(),
            )
        }.statusBarsPadding().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = HeaderFade),
    ) { TopButtons(model, game, covered, onSheet) }
    }
}

@Composable
private fun Wide(model: LibraryViewModel, host: Host, game: Game, settings: GameSettings?, trailer: Trailer?, onYouTube: (() -> Unit)?, onSheet: (Sheet) -> Unit) {
    val screen = LocalScreenful.current
    Box(Modifier.fillMaxSize()) {
        Stage(game, trailer, Modifier.fillMaxSize())
        // dark enough behind the settings column that its faint labels read over any picture
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xC7000000), 0.4f to Color(0x24000000), 0.62f to Color(0xC7000000), 1f to Color(0xF0000000))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color(0x99000000))))
        // no PadRoom here: the bottom-anchored Play row sits on the same row as the controller hints;
        // the side column below keeps the room, so nothing scrolls under them
        Row(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 10.dp, vertical = 8.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                RoundButton(Icons.Back, "Back", onArt = true) { model.back() }
                Spacer(Modifier.weight(1f))
                if (game.logo != null) {
                    TitleArt(game, Modifier.height(if (screen.shallow) 68.dp else if (screen.roomy) 112.dp else 80.dp).fillMaxWidth(0.62f))
                    Spacer(Modifier.height(8.dp))
                }
                Identity(game, model.fetching[game.id] == true, cover = false, onArt = true)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    PlayButton(model, host, game, Modifier.weight(1f, fill = false).widthIn(max = 208.dp))
                    TrailerButtons(trailer, onYouTube)
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.width(screen.side).fillMaxHeight().padding(bottom = PadRoom)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    RoundButton(if (game.info.favourite) Icons.Star else Icons.StarOutline, "Favourite", Modifier.padDown(), tint = if (game.info.favourite) Amber else Ink, onArt = true) { model.favourite(game) }
                    Spacer(Modifier.width(10.dp))
                    RoundButton(Icons.More, "More", Modifier.padDown(), onArt = true) { onSheet(Sheet.MENU) }
                }
                Spacer(Modifier.height(12.dp))
                val side = rememberScrollState()
                Column(Modifier.weight(1f).fadingEdges(side).verticalScroll(side)) {
                    CompositionLocalProvider(LocalCard provides LocalTheme.current.cardColor.copy(alpha = 0.65f)) {
                        StoreAbout(model, game)
                        Panel(model, host, game, settings, onSheet)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Identity(game: Game, fetching: Boolean, cover: Boolean = true, onArt: Boolean = false) {
    val titleInk = if (onArt) OnArt else Ink
    val playedInk = if (onArt) OnArtSoft else InkFaint
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (cover) {
            val shape = RoundedCornerShape(14.dp)
            Box(Modifier.width(74.dp).aspectRatio(2f / 3f).sharedArt("cover-${game.id}").shadow(12.dp, shape).clip(shape)) {
                GameArt(game.cover, game.name, Modifier.fillMaxSize().shimmer(fetching), showTitle = false)
                Box(Modifier.matchParentSize().glassEdge(shape))
            }
            Spacer(Modifier.width(14.dp))
        }
        Column {
            Text(
                game.name, color = titleInk,
                style = if (onArt) MaterialTheme.typography.titleLarge.copy(shadow = OnArtHalo) else MaterialTheme.typography.titleLarge,
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StoreBadge(game, Modifier.size(24.dp))
                if (fetching) Chip("Finding art…", strong = true)
                if (game.pending != null) Chip("Not installed")
                game.info.year?.let { Chip(it.toString()) }
                game.info.details.split(" · ").filter { it.isNotEmpty() }.forEach { Chip(it) }
            }
            val played = playedText(game)
            if (played != null) Text(
                played, Modifier.padding(top = 8.dp), color = playedInk,
                style = if (onArt) MaterialTheme.typography.bodySmall.copy(shadow = OnArtHalo) else MaterialTheme.typography.bodySmall,
            )
        }
    }
}

internal fun playedText(game: Game): String? {
    val time = game.playtimeMs / 60_000
    val spent = when {
        time >= 60 -> "${time / 60} h ${time % 60} min"
        time >= 1 -> "$time min"
        else -> null
    }
    val now = System.currentTimeMillis()
    val ago = now - game.info.lastPlayed
    val last = when {
        game.info.lastPlayed <= 0 -> null
        ago < DateUtils.MINUTE_IN_MILLIS -> "just now"
        ago < DateUtils.HOUR_IN_MILLIS -> "${counted((ago / DateUtils.MINUTE_IN_MILLIS).toInt(), "minute", "minutes")} ago"
        ago < DateUtils.DAY_IN_MILLIS -> "${counted((ago / DateUtils.HOUR_IN_MILLIS).toInt(), "hour", "hours")} ago"
        ago < 7 * DateUtils.DAY_IN_MILLIS -> "${counted((ago / DateUtils.DAY_IN_MILLIS).toInt(), "day", "days")} ago"
        else -> DateUtils.formatDateTime(null, game.info.lastPlayed, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
    }
    return when {
        last == null -> spent?.let { "$it played" }
        spent == null -> "Last played $last"
        else -> "Last played $last · $spent in total"
    }
}

@Composable
private fun PlayButton(model: LibraryViewModel, host: Host, game: Game, modifier: Modifier) {
    if (game.pending != null) {
        StoreGameButton(model, game, modifier)
        return
    }
    val blocker = model.playBlocker(game)
    val downloads by SteamDownloads.state.collectAsState()
    val fetching = game.steamApp?.let { downloads[it] }?.takeIf { it.unfinished }
    Column(modifier) {
        AccentButton("Play", Modifier.fillMaxWidth().padStart(), icon = Icons.Play, enabled = blocker == null) { model.launch(host.activity, game) }
        if (fetching != null) {
            Text(downloadText(fetching), Modifier.padding(top = 8.dp), color = InkSoft, style = MaterialTheme.typography.bodySmall, maxLines = 1)
            DownloadBar(fetching, Modifier.fillMaxWidth().padding(top = 6.dp).height(4.dp), Color(0x33FFFFFF))
        } else if (blocker != null) Text(
            blocker,
            Modifier.padding(top = 8.dp), color = Danger, style = MaterialTheme.typography.bodySmall,
        )
    }
}

internal fun resolutionText(value: String) = if (value == DeviceScreen.AUTO) "Automatic" else value.replace("x", " × ")

private fun limitText(value: String) = when (value) {
    "off", "0", "" -> "Off"
    "auto" -> "Auto"
    else -> "$value FPS"
}

@Composable
private fun BackupsRow(model: LibraryViewModel, game: Game) {
    val context = LocalContext.current
    val count by produceState(model.facts(game.id)?.backups, game.id, model.containers) {
        value = withContext(Dispatchers.IO) { backupCount(context, game) }
    }
    SettingRow(
        "Save backups", detail = "Back up, restore or import this game's saves",
        value = count?.takeIf { it > 0 }?.let { if (it == 1) "1 backup" else "$it backups" },
        onClick = { model.open(Screen.SaveBackups(game.id)) }, icon = Icons.Save,
    )
}

/** What Steam keeps about this game. */
@Composable
private fun SteamGroup(model: LibraryViewModel, game: Game, appId: Int) {
    val context = LocalContext.current
    val count by produceState(model.facts(game.id)?.achievements, appId) {
        value = withContext(Dispatchers.IO) { achievementsLine(context, appId) }
    }
    // asked again whenever the library is read, which is also after a game has ended
    val offline by produceState(model.facts(game.id)?.offline, appId, model.containers) {
        value = withContext(Dispatchers.IO) { SteamOffline(context).state(appId) }
    }
    var friends by remember { mutableStateOf(FriendsStatus.chosen(context)) }
    var choosing by remember { mutableStateOf(false) }
    if (choosing) {
        ChoiceDialog("Friends while playing", FriendsStatus.entries.map { it to it.title }, friends, { choosing = false }, detail = { it.about }) { picked ->
            FriendsStatus.choose(context, picked)
            friends = picked
            choosing = false
        }
    }
    val missing = missingLink()
    val downloads by SteamDownloads.state.collectAsState()
    SettingsGroup("Steam") {
        if (appId in model.updates && downloads[appId]?.unfinished != true) SettingRow(
            "Update available", icon = Icons.Download, onClick = { model.updateGame(appId, game.name) },
            detail = if (missing != null) "$missing. It starts when you are back online." else "A newer build is on Steam. Tap to update.",
        )
        SettingRow("Achievements", value = count, onClick = { model.open(Screen.Achievements(appId, game.name)) }, icon = Icons.Trophy)
        SettingRow(
            "Cloud saves", detail = "Needs the internet".takeIf { missing != null },
            onClick = { model.open(Screen.CloudSaves(Store.STEAM, appId.toString(), game.name, game.containerId)) }, icon = Icons.Cloud,
        )
        BackupsRow(model, game)
        // the row is also where the check shows how far it is, and what it found when it is over
        val work = downloads[appId]
        val working = work?.running == true
        // kept past a restart, for the build that was checked; read again when a check ends
        val last by produceState<SteamVerified.Check?>(null, appId, work?.step) {
            value = withContext(Dispatchers.IO) { SteamVerified.of(context, appId, SteamLibrary(context).record(appId)?.buildId) }
        }
        SettingRow(
            "Verify files", icon = Icons.Check, onClick = if (missing != null || working) null else ({ SteamDownloads.start(context, appId, game.name, verify = true) }),
            detail = when {
                work != null && work.unfinished -> downloadText(work)
                last != null -> SteamVerified.line(last!!)
                work?.note != null -> work.note
                missing != null -> "Needs the internet"
                else -> "Checks every file and fetches what is wrong. Not checked yet"
            },
        )
        if (working) DownloadBar(work!!, Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp).height(4.dp).clip(RoundedCornerShape(2.dp)), Color(0x33FFFFFF))
        SettingRow("Friends", value = friends.title, onClick = { choosing = true }, icon = Icons.People)
        offline?.let { state ->
            SettingRow(
                "Offline play", icon = Icons.Offline,
                detail = when (state) {
                    SteamOffline.State.READY -> "Starts without a network"
                    SteamOffline.State.NEEDS_FIRST_START -> "Start this game once with a network first"
                    SteamOffline.State.NEEDS_ONLINE -> "Start any Steam game once with a network first"
                },
                value = if (state == SteamOffline.State.READY) "Ready" else "Not yet",
            )
        }
    }
    Spacer(Modifier.height(18.dp))
}

@Composable
private fun Panel(model: LibraryViewModel, host: Host, game: Game, settings: GameSettings?, onSheet: (Sheet) -> Unit) {
    if (game.pending != null) {
        StorePanel(model, game)
        return
    }
    val steam = game.steamApp
    val gogContext = LocalContext.current
    val gogProduct = if (game.store == Store.GOG) remember(game.program, model.revision) {
        com.orion.emu.gog.GogCloudSaves.installOf(gogContext, game.program)?.product
    } else null
    val epicManaged = if (game.store == Store.EPIC) remember(game.program, model.revision) { com.orion.emu.library.StoreInstalls.of(gogContext, game) } else null
    if (steam != null) SteamGroup(model, game, steam) else if (gogProduct != null) {
        val missing = missingLink()
        SettingsGroup("GOG") {
            SettingRow(
                "Cloud saves", detail = "Needs the internet".takeIf { missing != null } ?: "Keep this game's saves in your GOG account",
                onClick = { model.open(Screen.CloudSaves(Store.GOG, gogProduct, game.name, game.containerId)) }, icon = Icons.Cloud,
            )
            val count = remember(gogProduct, model.revision) {
                com.orion.emu.gog.GogAchievements(gogContext, gogProduct).known()
                    ?.takeIf { it.isNotEmpty() }?.let { list -> "${list.count { it.unlocked }} of ${list.size}" }
            }
            SettingRow("Achievements", value = count, onClick = { model.open(Screen.StoreAchievements(Store.GOG, gogProduct, game.name)) }, icon = Icons.Trophy)
            var gogOffline by remember(gogProduct) { mutableStateOf(com.orion.emu.library.StoreOffline.get(gogContext, "gog", gogProduct)) }
            SettingRow(
                "Play offline", icon = Icons.Offline,
                onClick = { gogOffline = !gogOffline; com.orion.emu.library.StoreOffline.set(gogContext, "gog", gogProduct, gogOffline) },
                detail = if (gogOffline) "No contact with GOG when it starts or ends: saves are not synced" else "Saves are synced with GOG when it starts and ends",
                trailing = { Toggle(gogOffline) { gogOffline = it; com.orion.emu.library.StoreOffline.set(gogContext, "gog", gogProduct, it) } },
            )
            BackupsRow(model, game)
            com.orion.emu.library.StoreInstalls.of(gogContext, game).let { StoreInstallRows(model, game, it ?: return@let) }
        }
        Spacer(Modifier.height(18.dp))
    } else if (game.store == Store.EPIC && epicManaged != null) {
        SettingsGroup("Epic") {
            val away = missingLink()
            SettingRow(
                "Cloud saves", detail = "Needs the internet".takeIf { away != null } ?: "Keep this game's saves in your Epic account",
                onClick = { model.open(Screen.CloudSaves(Store.EPIC, epicManaged.key, game.name, game.containerId)) }, icon = Icons.Cloud,
            )
            val count = remember(epicManaged.key, model.revision) {
                com.orion.emu.epic.EpicAchievements(gogContext, epicManaged.key).known()?.takeIf { it.isNotEmpty() }?.let { list -> "${list.count { it.unlocked }} of ${list.size}" }
            }
            SettingRow("Achievements", value = count, onClick = { model.open(Screen.StoreAchievements(Store.EPIC, epicManaged.key, game.name)) }, icon = Icons.Trophy)
            var offline by remember(epicManaged.key) { mutableStateOf(com.orion.emu.epic.EpicLaunch.offline(gogContext, epicManaged.key)) }
            SettingRow(
                "Play offline", icon = Icons.Offline,
                onClick = { offline = !offline; com.orion.emu.epic.EpicLaunch.setOffline(gogContext, epicManaged.key, offline) },
                detail = if (offline) "Starts without signing in to Epic: no online features" else "Starts signed in to Epic, so online features and achievements work",
                trailing = { Toggle(offline) { offline = it; com.orion.emu.epic.EpicLaunch.setOffline(gogContext, epicManaged.key, it) } },
            )
            BackupsRow(model, game)
            StoreInstallRows(model, game, epicManaged)
        }
        Spacer(Modifier.height(18.dp))
    } else {
        SettingsGroup("Saves") { BackupsRow(model, game) }
        Spacer(Modifier.height(18.dp))
    }
    SettingsGroup("Runs in") {
        // not the container's resolution or Direct3D: the game may have its own, shown below
        val others = (model.containers.firstOrNull { it.id == game.containerId }?.games ?: 1) - 1
        SettingRow(
            game.containerName,
            detail = if (others < 1) "A container of its own" else if (others == 1) "Shared with 1 other game" else "Shared with $others other games",
            onClick = { onSheet(Sheet.CONTAINER) },
            icon = Icons.Wine,
        )
        when (rememberPlace(model, game)) {
            GamePlace.OUTSIDE -> SettingRow(
                "Move to drive C", detail = "Its files are outside Orion", onClick = { onSheet(Sheet.DRIVE) }, icon = Icons.Disk,
            )
            GamePlace.MOVED_TO_C -> SettingRow(
                "Move off drive C", detail = "Back to where it came from", onClick = { onSheet(Sheet.DRIVE) }, icon = Icons.Disk,
            )
            GamePlace.ON_C -> SettingRow("Game files", value = "On drive C", icon = Icons.Disk, trailing = {})
            GamePlace.UNKNOWN -> {}
        }
    }
    Spacer(Modifier.height(18.dp))
    if (settings != null) {
        val dxml = settings.wrapper == "dxml"
        SettingsGroup("This game") {
            SettingRow("Resolution", value = resolutionText(settings.resolution), onClick = { onSheet(Sheet.RESOLUTION) }, icon = Icons.Frame)
            if (settings.engine != null) SettingRow(
                "Start at this resolution", detail = "Passed to ${settings.engine.title} when the game starts",
                trailing = { Toggle(settings.tellResolution) { model.saveSettings(game, settings, settings.copy(tellResolution = it)) } },
                icon = Icons.Begin,
            )
            SettingRow("Direct3D", value = wrapperName(settings.wrapper), onClick = { onSheet(Sheet.WRAPPER) }, icon = Icons.Cube)
            if (settings.wrapper != "wined3d") SettingRow("Frame limit", value = limitText(settings.frameLimit), onClick = { onSheet(Sheet.LIMIT) }, icon = Icons.Gauge, variable = if (dxml) "DXMALI_FRAME_LIMIT" else "DXVK_FRAME_RATE")
            val flipOverlay = { model.saveSettings(game, settings, settings.copy(overlay = !settings.overlay)) }
            SettingRow("Orion HUD", detail = "Frame rate, processor and graphics", onClick = flipOverlay, trailing = {
                Toggle(settings.overlay) { flipOverlay() }
            }, icon = Icons.Levels)
            if (dxml) SettingRow("DXML HUD", value = dxmlOverlayText(settings.dxmlOverlay), onClick = { onSheet(Sheet.DXML_OVERLAY) }, icon = Icons.Eye, variable = "DXMALI_HUD  DXMALI_HUD_THEME")
            if (settings.wrapper.contains("dxvk")) SettingRow("DXVK HUD", value = DxvkOverlay.summary(settings.dxvkOverlay), onClick = { onSheet(Sheet.DXVK_OVERLAY) }, icon = Icons.Eye, variable = "DXVK_HUD")
            val profiles = remember(model.revision) { model.library.controlProfiles() }
            SettingRow(
                "Touch controls", value = profiles.firstOrNull { it.first == settings.controlsProfile }?.second ?: "None",
                onClick = { onSheet(Sheet.CONTROLS) },
                icon = Icons.Pad,
            )
            SettingRow("Launch arguments", value = settings.arguments.ifEmpty { "None" }, onClick = { onSheet(Sheet.ARGUMENTS) }, icon = Icons.Terminal)
            SettingRow("All settings", detail = "Graphics driver, FEXCore, components and more", onClick = {
                model.open(Screen.Configure(game.containerId, game.id))
            }, icon = Icons.Sliders)
            if (settings.changed) SettingRow("Use the container's settings", detail = "Forget this game's own values", onClick = { onSheet(Sheet.FORGET) }, icon = Icons.Undo)
        }
        Spacer(Modifier.height(18.dp))
    }
    val context = LocalContext.current
    val place = remember(game.program, model.revision) { game.program?.let { placeText(context, it) } }
    if (place != null) Text(place, Modifier.padding(horizontal = 18.dp), color = InkFaint, style = MaterialTheme.typography.bodySmall)
}

/**
 * Where a file really lies. A Steam game kept outside Orion is reached through a link beside Valve's client, whose path
 * would say that the files are inside Orion.
 */
internal fun placeText(context: Context, file: File): String = StorageVolumes.placeLabel(context, file)

@Composable
internal fun Sheets(model: LibraryViewModel, host: Host, game: Game, settings: GameSettings?, sheet: Sheet, onSheet: (Sheet) -> Unit) {
    val close = { onSheet(Sheet.NONE) }
    fun save(change: (GameSettings) -> GameSettings) {
        if (settings != null) model.saveSettings(game, settings, change(settings))
        close()
    }
    val canExe = remember(game.id, model.revision, sheet) { sheet == Sheet.MENU && game.pending == null && model.canChangeExe(game) }
    when (sheet) {
        Sheet.NONE -> {}
        Sheet.MENU -> GlassDialog(game.name, close) {
            SettingRow("Choose artwork", detail = "Covers, backgrounds and logos to pick from", onClick = {
                close()
                model.open(Screen.Artwork(game.id))
            }, icon = Icons.Picture)
            SettingRow("Wrong or missing art?", detail = "Search for the right game", onClick = { onSheet(Sheet.SEARCH) }, icon = Icons.Find)
            SettingRow("Change trailer", onClick = { onSheet(Sheet.TRAILER) }, icon = Icons.Film)
            SettingRow("Tags", value = game.info.tags.joinToString(", ").ifEmpty { "None" }, detail = "Your own labels, to filter the library by", onClick = { onSheet(Sheet.TAGS) }, icon = Icons.Check)
            SettingRow(
                "Collections", value = model.collections.filter { game.id in it.games }.joinToString(", ") { it.name }.ifEmpty { "None" },
                detail = "Folders of your own, to group games in", onClick = { onSheet(Sheet.COLLECTIONS) }, icon = Icons.Folder,
            )
            if (game.pending == null) {
                SettingRow("Rename", onClick = { onSheet(Sheet.RENAME) }, icon = Icons.Pencil)
                if (canExe) SettingRow(
                    "Change exe", detail = game.program?.let { "Now: ${it.name}" } ?: "Choose the program that starts this game",
                    onClick = { onSheet(Sheet.EXE) }, icon = Icons.File,
                )
                SettingRow("Move to another container", onClick = { onSheet(Sheet.CONTAINER) }, icon = Icons.Move)
                val place = rememberPlace(model, game)
                if (game.program != null && game.program.isFile && place != GamePlace.UNKNOWN) SettingRow(
                    "Move game files",
                    detail = game.program.let { placeText(LocalContext.current, it) },
                    onClick = { onSheet(Sheet.DRIVE) }, icon = Icons.Disk,
                )
                SettingRow("Add to the home screen", onClick = {
                    close()
                    model.pinGame(game)
                }, icon = Icons.Home)
                SettingRow("Export for a front end", detail = "Writes its shortcut file into the Orion folder", onClick = {
                    close()
                    model.exportGame(game)
                }, icon = Icons.Save)
                SettingRow("Remove from library", detail = "The game's files stay on the phone", onClick = { onSheet(Sheet.REMOVE) }, icon = Icons.Close)
                SettingRow(
                    "Delete from the phone", detail = if (game.steamApp != null || game.store == Store.GOG || game.store == Store.EPIC || game.store == Store.ITCH) "Uninstalls it and deletes its files" else "Deletes the game's folder for good",
                    onClick = { onSheet(Sheet.DELETE) }, icon = Icons.Trash,
                )
            }
        }
        Sheet.EXE -> if (!model.fileAccess) GlassDialog(
            "Change exe", close,
            actions = {
                ButtonRow {
                    GlassButton("Cancel", onClick = close)
                    GlassButton("Allow file access") { close(); host.requestFileAccess() }
                }
            },
        ) {
            Text("Orion needs to see your files to choose a new program.", Modifier.padding(horizontal = 6.dp, vertical = 5.dp), color = InkSoft)
        }
        else ExePickerDialog(game.program, close) { picked ->
            close()
            model.changeExe(game, picked)
        }
        Sheet.CONTAINER -> ContainerPicker(model.containers, ContainerChoice.Existing(game.containerId), automatic = false, game.name, close) {
            close()
            model.move(game, it)
        }
        Sheet.RESOLUTION -> {
            val context = LocalContext.current
            // the sizes in the phone's own shape first: with them a game fills the whole screen
            val panel = remember { DeviceScreen.panel(context) }
            val perfSizes = remember { DeviceScreen.performanceSizes(panel) }
            val fitting = remember { DeviceScreen.sizes(panel) }
            val standard = Container.DEFAULT_SCREEN_SIZE
            val others = (listOfNotNull(settings?.resolution) + RESOLUTIONS).distinct()
                .filter { it != DeviceScreen.AUTO && it != standard && it !in perfSizes && it !in fitting && it != CUSTOM_CHOICE }
                .sortedBy { it.substringBefore('x').toIntOrNull() ?: 0 }
            ChoiceDialog(
                "Resolution",
                ((listOf(standard) + perfSizes + fitting + others).distinct() + CUSTOM_CHOICE).map { it to if (it == CUSTOM_CHOICE) "Custom" else resolutionText(it) },
                settings?.resolution, close,
                detail = {
                    when (it) {
                        standard -> "The default"
                        CUSTOM_CHOICE -> "Type your own width and height"
                        in perfSizes -> "Performance · fills this screen with GSR 1 upscaling"
                        in fitting -> "Fills this screen"
                        else -> null
                    }
                },
            ) { picked -> if (picked == CUSTOM_CHOICE) onSheet(Sheet.CUSTOM) else save { it.copy(resolution = picked) } }
        }
        Sheet.CUSTOM -> CustomSizeDialog(DeviceScreen.panel(LocalContext.current), settings?.resolution?.takeIf { it != DeviceScreen.AUTO && it != CUSTOM_CHOICE }.orEmpty(), close) { typed ->
            close()
            save { it.copy(resolution = typed) }
        }
        Sheet.LIMIT -> {
            val offered = if (settings?.wrapper == "dxml") listOf("off", "auto", "30", "45", "60", "90", "120") else listOf("off", "30", "45", "60", "90", "120")
            val values = (offered + listOfNotNull(settings?.frameLimit)).distinct()
            ChoiceDialog("Frame limit", values.map { it to limitText(it) }, settings?.frameLimit, close) { picked -> save { it.copy(frameLimit = picked) } }
        }
        Sheet.WRAPPER -> ChoiceDialog(
            "Direct3D",
            listOf("dxvk+vkd3d" to "DXVK + VKD3D", "dxml" to "DXML (Experimental, Mali DX9–11)", "wined3d" to "WineD3D"),
            settings?.wrapper, close,
        ) { picked ->
            if (picked == "dxml" && settings?.vulkanWrapper != VulkanWrappers.ORION && settings?.wrapper != "dxml") onSheet(Sheet.DXML_NEEDS_ORION)
            else if (picked == "dxml" && settings?.wrapper != "dxml") onSheet(Sheet.DXML_NOTICE)
            else save { it.copy(wrapper = picked) }
        }
        Sheet.DXML_NEEDS_ORION -> DxmlNeedsOrionWrapperDialog(VulkanWrappers.byId(settings?.vulkanWrapper ?: VulkanWrappers.ORION).title, close)
        Sheet.DXML_NOTICE -> DxmlNoticeDialog(onDismiss = close) { save { it.copy(wrapper = "dxml") } }
        Sheet.CONTROLS -> {
            val profiles = remember { model.library.controlProfiles() }
            ChoiceDialog<Int>("Touch controls", listOf(0 to "None") + profiles, settings?.controlsProfile ?: 0, close) { picked ->
                save { it.copy(controlsProfile = picked.takeIf { id -> id != 0 }) }
            }
        }
        Sheet.ARGUMENTS -> TextDialog("Launch arguments", settings?.arguments.orEmpty(), "-windowed", "Save", close, allowEmpty = true) { text ->
            save { it.copy(arguments = text) }
        }
        Sheet.TRAILER -> TrailerPicker(
            model.library::finder, game.info.steamId, game.info.trailer, game.info.trailerOwn, close,
            onChoose = { url, clip -> close(); model.chooseTrailer(game, url, clip) },
            onAutomatic = { close(); model.automaticTrailer(game) },
            onPickFile = { close(); host.pickVideo { model.chooseTrailer(game, it.toString()) } },
        )
        Sheet.SEARCH -> ArtSearch(model.library::finder, game.info.title ?: game.name, close) {
            close()
            model.applyMatch(game, it)
        }
        Sheet.TAGS -> TextDialog("Tags", game.info.tags.joinToString(", "), "Co-op, Finished, With friends", "Save", close, allowEmpty = true) {
            close()
            model.setTags(game, LibraryView.parseTags(it))
        }
        Sheet.COLLECTIONS -> GameCollectionsDialog(model, game, close)
        Sheet.RENAME -> TextDialog("Rename", game.name, "Name", "Rename", close) {
            close()
            model.rename(game, it)
        }
        Sheet.DXML_OVERLAY -> ChoiceDialog(
            "DXML HUD", listOf("off", "glass", "dark").map { it to dxmlOverlayText(it) }, settings?.dxmlOverlay, close,
        ) { picked -> save { it.copy(dxmlOverlay = picked) } }
        Sheet.DXVK_OVERLAY -> DxvkOverlayDialog(settings?.dxvkOverlay.orEmpty(), settings?.dxvkVersion.orEmpty(), close) { picked ->
            save { it.copy(dxvkOverlay = picked) }
        }
        Sheet.FORGET -> ForgetDialog(game.name, close) {
            close()
            model.resetSettings(game)
        }
        Sheet.DELETE -> DeleteDialog(model, game, close)
        Sheet.DRIVE -> MoveDialog(model, game, close)
        Sheet.REMOVE -> GlassDialog(
            "Remove ${game.name}?", close,
            actions = {
                ButtonRow {
                    GlassButton("Cancel", onClick = close)
                    GlassButton("Remove", tint = Danger) {
                        close()
                        model.remove(game)
                    }
                }
            },
        ) {
            val onC = rememberPlace(model, game) == GamePlace.MOVED_TO_C
            Text(
                "It leaves the library with its settings and pictures. The game's own files are not deleted." +
                    if (onC) " They stay on drive C of ${game.containerName}; move the game off drive C first to keep them within reach." else "",
                Modifier.padding(horizontal = 6.dp), color = InkSoft,
            )
        }
    }
}

/** Says exactly what goes before anything does. */
@Composable
private fun DeleteDialog(model: LibraryViewModel, game: Game, close: () -> Unit) {
    val context = LocalContext.current
    val managed = remember(game.id, game.program) { com.orion.emu.library.StoreInstalls.of(context, game) }
    val steam = game.steamApp != null || managed != null
    val plan by produceState<GameFiles.Plan?>(null, game.id) { value = if (steam) null else withContext(Dispatchers.IO) { model.library.deletion(game) } }
    val found = plan
    GlassDialog(
        "Delete ${game.name}?", close,
        actions = {
            ButtonRow {
                GlassButton("Cancel", onClick = close)
                if (steam || found is GameFiles.Plan.Folder) GlassButton("Delete", tint = Danger) {
                    close()
                    model.deleteForGood(game)
                }
            }
        },
    ) {
        @Composable
        fun line(text: String, color: Color = InkSoft) =
            Text(text, Modifier.padding(horizontal = 6.dp, vertical = 3.dp), color = color, style = MaterialTheme.typography.bodyMedium)
        when {
            managed != null -> line("The game is uninstalled: its files are deleted from the phone and it goes back to your ${when (managed.store) { Store.GOG -> "GOG"; Store.ITCH -> "itch.io"; else -> "Epic" }} games, ready to download again. Saves kept inside containers stay.")
            steam -> line("The game is uninstalled: its files are deleted from the phone for good and its card leaves the library. Saves kept inside containers stay.")
            found == null -> Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.Center) {
                CircularProgressIndicator(Modifier.size(26.dp), color = Amber, strokeWidth = 3.dp)
            }
            found is GameFiles.Plan.Folder -> {
                line("This folder and everything in it is deleted for good:")
                line(placeText(context, found.folder), Ink)
                line("${counted(found.files, "file", "files")} · ${SteamDownloads.size(found.bytes)}. Saved games kept inside it go too.")
            }
            found is GameFiles.Plan.Refused -> {
                line("Orion will not delete this one. ${found.why}")
                line("Remove from library takes the card away and leaves the files.")
            }
        }
    }
}

private val RESOLUTIONS = listOf("640x360", "800x600", "854x480", "960x544", "1024x768", "1280x720", "1280x800", "1560x720", "1600x900", "1920x1080")

private const val CUSTOM_CHOICE = "custom"
