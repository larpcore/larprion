package com.orion.emu.ui

import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.runtime.mutableIntStateOf
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.orion.emu.steam.Achievement
import com.orion.emu.steam.SteamAchievements
import com.orion.emu.steam.SteamStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A Steam game's achievements: what the phone knows at once, then what Steam answers. */
@Composable
fun AchievementsScreen(model: LibraryViewModel, appId: Int, game: String) {
    val context = LocalContext.current
    val store = remember { SteamAchievements(context) }
    var list by remember(appId) { mutableStateOf<List<Achievement>?>(null) }
    var asking by remember(appId) { mutableStateOf(true) }
    var failure by remember(appId) { mutableStateOf<String?>(null) }
    var again by remember(appId) { mutableIntStateOf(0) }
    val missing = missingLink()
    OnReconnect { again++ }
    LaunchedEffect(appId, again) {
        asking = true
        failure = null
        list = withContext(Dispatchers.IO) { store.known(appId) }
        try {
            store.refresh(appId)
            list = withContext(Dispatchers.IO) { store.known(appId) } ?: emptyList()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e.message ?: "Steam could not be asked."
        }
        asking = false
    }

    val shown = list
    val unlocked = shown.orEmpty().count { it.unlocked }
    // the newest unlocks first, then what is still to get, the secret ones last
    val ordered = remember(shown) { shown.orEmpty().sortedWith(compareBy({ !it.unlocked }, { -(it.unlockedAt ?: 0L) }, { it.hidden && !it.unlocked })) }
    val state = rememberLazyListState()
    val page = WindowInsets.safeDrawing.asPaddingValues()
    val wide = Modifier.widthIn(max = 620.dp)
    val padding = PaddingValues(start = 18.dp, end = 18.dp, top = page.calculateTopPadding() + 12.dp, bottom = page.calculateBottomPadding() + 18.dp)
    PinnedPage(
        padding, scrolled = { state.canScrollBackward },
        header = {
            ScreenTitle("Achievements", game, wide, onBack = { model.back() }, tally = if (shown.isNullOrEmpty()) null else "$unlocked / ${shown.size}") {
                // beside the title, so that the list does not jump when the check is through
                if (asking && !shown.isNullOrEmpty()) CircularProgressIndicator(Modifier.size(22.dp), color = Amber, strokeWidth = 2.dp)
            }
        },
    ) { inner ->
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = inner, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (asking && shown.isNullOrEmpty()) item { Line("Asking Steam…", spinning = true) }
            if (missing != null) item { OfflineCard(missing, "This is what the phone last read from Steam.", wide) }
            if (missing == null) failure?.let { why -> item { Line(if (shown == null) why else "$why This is what the phone knows.") } }
            if (missing != null && !asking && shown.isNullOrEmpty()) item { Line("Nothing has been read for this game yet.") }
            if (!asking && failure == null && shown.isNullOrEmpty()) item { Line("This game has no Steam achievements.") }
            items(ordered, key = { "${it.slot.stat}-${it.slot.bit}" }) { achievement -> AchievementCard(appId, achievement, wide) }
        }
    }
}

@Composable
private fun Line(text: String, spinning: Boolean = false) {
    Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (spinning) {
            CircularProgressIndicator(Modifier.size(16.dp), color = Amber, strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
        }
        Text(text, color = InkSoft, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun AchievementCard(appId: Int, achievement: Achievement, modifier: Modifier) {
    val secret = achievement.hidden && !achievement.unlocked
    Row(modifier.fillMaxWidth().glass(RoundedCornerShape(18.dp), LocalCard.current).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        AchievementIcon(appId, achievement, Modifier.size(48.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).alpha(if (achievement.unlocked) 1f else 0.75f)) {
            Text(achievement.name, color = Ink, style = MaterialTheme.typography.titleMedium)
            val about = if (secret) "Hidden until unlocked" else achievement.description
            if (about.isNotEmpty()) Text(about, color = InkSoft, style = MaterialTheme.typography.bodyMedium)
            val time = achievement.unlockedAt
            if (time != null) Text(
                if (time == 0L) "Unlocked" else "Unlocked " + DateUtils.formatDateTime(LocalContext.current, time * 1000, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH),
                color = Amber, style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

/** The achievement's picture from Steam, with a cup in its place until it is there or when there is none. */
@Composable
fun AchievementIcon(appId: Int, achievement: Achievement, modifier: Modifier = Modifier, ready: ImageBitmap? = null) {
    val file = if (achievement.unlocked) achievement.icon else achievement.lockedIcon.ifEmpty { achievement.icon }
    val context = LocalContext.current
    val source: Any = remember(appId, file) {
        SteamAchievements(context).pictureFile(appId, file)?.takeIf { it.length() > 0 } ?: SteamStats.picture(appId, file)
    }
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(Color(0x1FFFFFFF)), contentAlignment = Alignment.Center) {
        Icon(Icons.Trophy, null, Modifier.fillMaxSize(0.55f), tint = if (achievement.unlocked) Amber else InkFaint)
        if (ready != null) Image(ready, null, Modifier.fillMaxSize())
        else if (file.isNotEmpty() && !(achievement.hidden && !achievement.unlocked)) AsyncImage(source, null, Modifier.fillMaxSize())
    }
}
