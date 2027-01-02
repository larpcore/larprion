package com.orion.emu.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.orion.emu.library.ArtFinder
import com.orion.emu.library.Game
import com.orion.emu.library.LibraryStore
import com.orion.emu.library.Picture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One kind of picture a game has: what it is called, its shape, and how narrow a tile of it may get. */
private enum class Shelf(val title: String, val kind: LibraryStore.Art, val shape: Float, val narrow: Dp) {
    COVER("Cover", LibraryStore.Art.COVER, 2f / 3f, 104.dp),
    WIDE("Wide", LibraryStore.Art.WIDE, 616f / 353f, 190.dp),
    HERO("Background", LibraryStore.Art.HERO, 1920f / 620f, 250.dp),
    LOGO("Logo", LibraryStore.Art.LOGO, 16f / 9f, 150.dp);

    fun of(game: Game): Picture? = when (this) {
        COVER -> game.cover
        WIDE -> game.wide
        HERO -> game.hero
        LOGO -> game.logo
    }
}

/** Every picture the stores have for a game, each shown, any of them to be taken with a tap. */
@Composable
fun ArtworkScreen(model: LibraryViewModel, host: Host, id: String) {
    val game = model.game(id) ?: return
    var chosen by rememberSaveable { mutableIntStateOf(0) }
    val shelf = Shelf.entries[chosen]
    val online = model.library.onlineArt
    val missing = missingLink()
    val offers by produceState<Map<LibraryStore.Art, List<ArtFinder.Offer>>?>(null, id, online, game.info.sourceId, missing == null) {
        value = if (!online) emptyMap() else withContext(Dispatchers.IO) { runCatching { model.library.artOffers(game) }.getOrDefault(emptyMap()) }
    }
    // offers whose picture never arrived leave the shelf
    val gone = remember(id) { mutableStateListOf<String>() }
    val shown = offers?.get(shelf.kind).orEmpty().filter { it.full.first() !in gone }
    val fit = if (shelf == Shelf.LOGO) ContentScale.Fit else ContentScale.Crop

    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val screen = LocalScreenful.current
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    val page = PaddingValues(
        start = safe.calculateStartPadding(direction) + screen.gutter, end = safe.calculateEndPadding(direction) + screen.gutter,
        top = safe.calculateTopPadding() + 10.dp, bottom = safe.calculateBottomPadding() + 16.dp,
    )

    PinnedPage(
        page, scrolled = { grid.canScrollBackward },
        header = {
            ScreenTitle("Artwork", game.name, onBack = { model.back() })
            Segmented(Shelf.entries.map { it.title }, chosen, Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
                chosen = it
                scope.launch { grid.scrollToItem(0) }
            }
        },
    ) { inner ->
        LazyVerticalGrid(
            GridCells.Adaptive(shelf.narrow), Modifier.fillMaxSize(), state = grid, contentPadding = inner,
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "used-${shelf.name}") {
                Tile(shelf, "In use", chosen = true) {
                    val picture = shelf.of(game)
                    if (picture != null) GameArt(picture, game.name, Modifier.fillMaxSize().shimmer(model.fetching[id] == true), fit)
                    else Sign(Icons.Close, "None")
                }
            }
            item(key = "own-${shelf.name}") {
                Tile(shelf, null, onClick = { host.pickPicture { model.useOwnPicture(game, shelf.kind, it) } }) { Sign(Icons.Add, "From your phone") }
            }
            // a game without a logo is written out in plain lettering
            if (shelf == Shelf.LOGO && game.logo != null) item(key = "none") {
                Tile(shelf, null, onClick = { model.dropArt(game, shelf.kind) }) { Sign(Icons.Close, "No logo") }
            }
            items(shown, key = { shelf.name + it.full.first() }) { offer ->
                Tile(shelf, offer.from, onClick = { model.useOffer(game, shelf.kind, offer) }) {
                    WebArt(offer.preview, "", Modifier.fillMaxSize(), fit, onFailed = { gone.add(offer.full.first()) })
                }
            }
            if (offers == null) item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Amber) }
            } else if (shown.isEmpty() && online && missing != null) item(span = { GridItemSpan(maxLineSpan) }) {
                OfflineCard(missing, "Pictures from the stores need the internet. Your own pictures work without it.", Modifier.widthIn(max = 520.dp))
            } else if (shown.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    if (!online) "Switch on “Find covers online” in Settings to see what the stores have."
                    else "The stores have nothing of this kind. “Wrong or missing art?” on the game page searches under another name.",
                    Modifier.padding(horizontal = 8.dp, vertical = 12.dp), color = InkFaint, style = MaterialTheme.typography.bodySmall.copy(shadow = Halo),
                )
            }
        }
    }
}

@Composable
private fun Tile(shelf: Shelf, from: String?, chosen: Boolean = false, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier.fillMaxWidth().aspectRatio(shelf.shape)
            .then(if (onClick != null) Modifier.pressable(onClick = onClick) else Modifier)
            .clip(shape).background(Color(0xFF141417)),
    ) {
        // a logo is seen whole, above the label
        val inset = if (shelf == Shelf.LOGO) Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = if (from != null) 30.dp else 8.dp) else Modifier
        Box(Modifier.fillMaxSize().then(inset)) { content() }
        if (from != null) Chip(from, Modifier.align(Alignment.BottomStart).padding(6.dp), strong = chosen)
        if (chosen) Box(Modifier.matchParentSize().border(2.dp, Amber, shape))
        else Box(Modifier.matchParentSize().glassEdge(shape))
    }
}

@Composable
private fun Sign(icon: ImageVector, text: String) {
    Column(Modifier.fillMaxSize().padding(6.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(24.dp), tint = Amber)
        Spacer(Modifier.height(6.dp))
        Text(text, color = OnArtSoft, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }
}
