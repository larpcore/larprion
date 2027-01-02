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
import com.orion.emu.library.AchievementSources
import com.orion.emu.library.StoreAchievement
import com.orion.emu.steam.SteamStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A GOG or Epic game's achievements: what the phone kept at once, then what the store answers. */
@Composable
fun StoreAchievementsScreen(model: LibraryViewModel, storeName: String, product: String, game: String) {
    val context = LocalContext.current
    val store = remember(storeName, product) { AchievementSources.of(context, storeName, product) }
    val shop = store?.store ?: storeName
    var list by remember(storeName, product) { mutableStateOf<List<StoreAchievement>?>(null) }
    var asking by remember(storeName, product) { mutableStateOf(true) }
    var failure by remember(storeName, product) { mutableStateOf<String?>(null) }
    var again by remember(product) { mutableIntStateOf(0) }
    val missing = missingLink()
    OnReconnect { again++ }
    LaunchedEffect(storeName, product, again) {
        asking = true
        failure = null
        if (store == null) { failure = "This store has no achievements Orion can read."; asking = false; return@LaunchedEffect }
        list = withContext(Dispatchers.IO) { store.known() }
        try {
            list = withContext(Dispatchers.IO) { store.refresh() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e.message ?: "$shop could not be asked."
        }
        asking = false
    }

    val shown = list
    val unlocked = shown.orEmpty().count { it.unlocked }
    val ordered = remember(shown) { shown.orEmpty().sortedWith(compareBy({ !it.unlocked }, { -(it.unlockedAt ?: 0L) }, { it.hidden && !it.unlocked })) }
    val state = rememberLazyListState()
    val page = WindowInsets.safeDrawing.asPaddingValues()
    val wide = Modifier.widthIn(max = 620.dp)
    val padding = PaddingValues(start = 18.dp, end = 18.dp, top = page.calculateTopPadding() + 12.dp, bottom = page.calculateBottomPadding() + 18.dp)
    PinnedPage(
        padding, scrolled = { state.canScrollBackward },
        header = {
            ScreenTitle("Achievements", game, wide, onBack = { model.back() }, tally = if (shown.isNullOrEmpty()) null else "$unlocked / ${shown.size}") {
                if (asking && !shown.isNullOrEmpty()) CircularProgressIndicator(Modifier.size(22.dp), color = Amber, strokeWidth = 2.dp)
            }
        },
    ) { inner ->
        LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = inner, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (asking && shown.isNullOrEmpty()) item { Line("Asking $shop…", spinning = true) }
            if (missing != null) item { OfflineCard(missing, "This is what the phone last read from $shop.", wide) }
            if (missing == null) failure?.let { why -> item { Line(if (shown == null) why else "$why This is what the phone knows.") } }
            if (missing != null && !asking && shown.isNullOrEmpty()) item { Line("Nothing has been read for this game yet.") }
            if (!asking && failure == null && shown.isNullOrEmpty()) item { Line("This game has no $shop achievements.") }
            items(ordered, key = { it.key }) { achievement -> StoreAchievementCard(achievement, wide) }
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
private fun StoreAchievementCard(achievement: StoreAchievement, modifier: Modifier) {
    val secret = achievement.hidden && !achievement.unlocked
    val picture = if (achievement.unlocked) achievement.iconUnlocked else achievement.iconLocked.ifEmpty { achievement.iconUnlocked }
    Row(modifier.fillMaxWidth().glass(RoundedCornerShape(18.dp), LocalCard.current).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x1FFFFFFF)), contentAlignment = Alignment.Center) {
            Icon(Icons.Trophy, null, Modifier.fillMaxSize(0.55f), tint = if (achievement.unlocked) Amber else InkFaint)
            if (picture.isNotEmpty() && !secret) AsyncImage(picture, null, Modifier.fillMaxSize())
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).alpha(if (achievement.unlocked) 1f else 0.75f)) {
            Text(if (secret) "Hidden achievement" else achievement.name, color = Ink, style = MaterialTheme.typography.titleMedium)
            val about = if (secret) "Hidden until unlocked" else achievement.description
            if (about.isNotEmpty()) Text(about, color = InkSoft, style = MaterialTheme.typography.bodyMedium)
            val time = achievement.unlockedAt
            if (time != null) Text(
                if (time == 0L) "Unlocked" else "Unlocked " + DateUtils.formatDateTime(LocalContext.current, time * 1000, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH),
                color = Amber, style = MaterialTheme.typography.labelMedium,
            )
            if (achievement.rarity.isNotEmpty() && !secret) Text(achievement.rarity, color = InkFaint, style = MaterialTheme.typography.labelSmall)
        }
    }
}
