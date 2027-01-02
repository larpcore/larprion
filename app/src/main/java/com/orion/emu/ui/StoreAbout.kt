package com.orion.emu.ui

import android.text.Html
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.orion.emu.library.Game
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

private class About(val text: String, val minimum: String, val recommended: String, val shots: List<Pair<String, String>>)

/** Kept while the app runs, so going back to a game shows it at once. */
private val cache = ConcurrentHashMap<String, About>()

internal fun forgetStoreAbout() = cache.clear()

private fun plain(html: String) = Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT).toString()
    .lines().map { it.trim() }
    .filter { it.isNotEmpty() && it != "Minimum:" && it != "Recommended:" }
    .joinToString("\n")

private fun load(id: String, folder: java.io.File): About? = runCatching {
    // the store's answer is kept on the phone for a week, so a page seen before fills at once
    val saved = java.io.File(folder, "about-$id.json")
    val fresh = saved.isFile && System.currentTimeMillis() - saved.lastModified() < 7 * 86_400_000L
    val body = if (fresh) saved.readText() else {
        val link = URL("https://store.steampowered.com/api/appdetails?appids=$id&l=english")
        val connection = link.openConnection() as HttpURLConnection
        connection.connectTimeout = 8000
        connection.readTimeout = 8000
        try { connection.inputStream.bufferedReader().use { it.readText() } } finally { connection.disconnect() }
    }
    val data = JSONObject(body).getJSONObject(id).getJSONObject("data")
    if (!fresh) runCatching { saved.writeText(body) }
    val pc = data.optJSONObject("pc_requirements")
    val shots = data.optJSONArray("screenshots")
    About(
        plain(data.optString("short_description")),
        plain(pc?.optString("minimum").orEmpty()),
        plain(pc?.optString("recommended").orEmpty()),
        (0 until minOf(shots?.length() ?: 0, 8)).map {
            val shot = shots!!.getJSONObject(it)
            shot.getString("path_thumbnail") to shot.getString("path_full")
        },
    )
}.getOrNull()

/** Screenshots, description and PC requirements of any game with a Steam match: store or imported. */
@Composable
fun StoreAbout(model: LibraryViewModel, game: Game) {
    val id = game.info.steamId ?: return
    if (!model.library.onlineArt) return
    val folder = androidx.compose.ui.platform.LocalContext.current.cacheDir
    var loading by remember(id) { mutableStateOf(cache[id] == null) }
    val about by produceState(cache[id], id) {
        if (value == null) value = withContext(Dispatchers.IO) { load(id, folder) }?.also { cache[id] = it }
        loading = false
    }
    var viewing by remember(id) { mutableStateOf<Int?>(null) }
    val shape = RoundedCornerShape(20.dp)

    Column(Modifier.fillMaxWidth().animateContentSize()) {
        val info = about
        if (info == null) {
            // holds the place of the pictures, so the page does not jump when they arrive
            if (loading) Box(Modifier.fillMaxWidth().height(112.dp).clip(shape).background(LocalCard.current).shimmer(true))
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(info.shots) { index, shot ->
                    AsyncImage(
                        shot.first, "Screenshot ${index + 1}", contentScale = ContentScale.Crop,
                        modifier = Modifier.width(200.dp).aspectRatio(16f / 9f).clip(shape).background(LocalCard.current).clickable { viewing = index },
                    )
                }
            }
            if (info.text.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                // the same titled glass card as the rest of the page
                SettingsGroup("About") {
                    Text(info.text, Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = Ink, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Requirements(info)
        }
        Spacer(Modifier.height(16.dp))
    }

    val start = viewing
    val shots = about?.shots.orEmpty()
    if (start != null) Dialog({ viewing = null }, DialogProperties(usePlatformDefaultWidth = false)) {
        val pager = rememberPagerState(start) { shots.size }
        // the page stays in sight, darkened, behind the picture; a tap beside it closes
        Box(Modifier.fillMaxSize().background(Color(0x66000000)).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { viewing = null }, contentAlignment = Alignment.Center) {
            HorizontalPager(pager, Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                    AsyncImage(
                        shots[it].second, "Screenshot ${it + 1}", contentScale = ContentScale.Crop,
                        modifier = Modifier.aspectRatio(16f / 9f).clip(RoundedCornerShape(24.dp)).background(Color(0xFF151517)),
                    )
                }
            }
            RoundButton(Icons.Close, "Close", Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp), onArt = true) { viewing = null }
        }
    }
}

@Composable
private fun Requirements(info: About) {
    if (info.minimum.isEmpty()) return
    var open by remember(info) { mutableStateOf(false) }
    var recommended by remember(info) { mutableStateOf(false) }
    Spacer(Modifier.height(12.dp))
    SettingsGroup(null) {
        SettingRow("System requirements", onClick = { open = !open }, trailing = {
            androidx.compose.material3.Icon(Icons.Forward, if (open) "Hide" else "Show", Modifier.size(18.dp).rotate(if (open) 90f else 0f), tint = InkFaint)
        })
        if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Text("Minimum", Modifier.clickable { recommended = false }.padding(vertical = 6.dp), color = if (!recommended) Amber else InkFaint, style = MaterialTheme.typography.titleSmall)
                if (info.recommended.isNotEmpty()) {
                    Text("Recommended", Modifier.clickable { recommended = true }.padding(vertical = 6.dp), color = if (recommended) Amber else InkFaint, style = MaterialTheme.typography.titleSmall)
                }
            }
            (if (recommended) info.recommended else info.minimum).lines().forEach { line ->
                val label = line.substringBefore(':', "")
                Column(Modifier.padding(top = 8.dp)) {
                    if (label.isNotEmpty()) Text(label, color = InkFaint, style = MaterialTheme.typography.bodySmall)
                    Text(if (label.isEmpty()) line else line.substringAfter(':').trim(), color = InkSoft, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}