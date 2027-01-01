package com.orion.emu.ui

import com.orion.emu.library.LibrarySort
import com.orion.emu.library.LibraryShow
import com.orion.emu.library.LibraryView
import com.orion.emu.steam.SteamDownloads
import androidx.compose.runtime.collectAsState
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.delay
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.orion.emu.library.Game
import com.orion.emu.library.GameSettings
import com.orion.emu.library.LibraryStore
import com.orion.emu.library.Store

@Composable
fun LibraryScreen(model: LibraryViewModel, host: Host, landscape: Boolean, padding: PaddingValues) {
    var searching by rememberSaveable { mutableStateOf(false) }
    var term by rememberSaveable { mutableStateOf("") }
    var arranging by rememberSaveable { mutableStateOf(false) }
    var showing by rememberSaveable { mutableStateOf(false) }
    var sorting by rememberSaveable { mutableStateOf(false) }
    var tagging by rememberSaveable { mutableStateOf(false) }
    var collecting by rememberSaveable { mutableStateOf(false) }
    var managing by rememberSaveable { mutableStateOf(false) }
    val all = model.games
    // My Games is only listed while something is installed, and is the default until the player chooses a shelf
    val hasInstalled = all?.any { it.pending == null } ?: false
    val shelves = remember(hasInstalled) {
        buildList {
            if (hasInstalled) add(SHELF_MY_GAMES to "My Games")
            add(0 to "All"); add(1 to "Recent"); add(2 to "Favourites")
        }
    }
    val shelfPos = shelves.indexOfFirst { it.first == model.shelf }.takeIf { it >= 0 } ?: 0
    LaunchedEffect(all, hasInstalled) {
        if (all == null) return@LaunchedEffect
        if (!hasInstalled && model.shelf == SHELF_MY_GAMES) model.shelf = 0
        else if (hasInstalled && !model.shelfChosen && model.shelf == 0) model.shelf = SHELF_MY_GAMES
    }
    val epicDownloads by com.orion.emu.epic.EpicDownloads.state.collectAsState()
    val gogDownloads by com.orion.emu.gog.GogDownloads.state.collectAsState()
    val itchDownloads by com.orion.emu.itch.ItchDownloads.state.collectAsState()
    val steamDownloads by SteamDownloads.state.collectAsState()
    val arranged = remember(all, model.shelf, term, searching, model.show, model.sort, model.installedFirst, model.tag, model.collection, model.collections, model.myGamesOrder) {
        val list = LibraryView.arrange(all.orEmpty().filter { !searching || it.name.contains(term.trim(), ignoreCase = true) }, model.show, model.sort, model.installedFirst, model.tag, model.members)
        when (model.shelf) {
            1 -> list.filter { it.info.lastPlayed > 0 }.sortedByDescending { it.info.lastPlayed }
            2 -> list.filter { it.info.favourite }
            SHELF_MY_GAMES -> LibraryView.inOrder(list.filter { it.pending == null }, model.myGamesOrder)
            else -> list
        }
    }
    // which GOG or Epic product an installed game is, looked up only when the library or the installs change
    val context = androidx.compose.ui.platform.LocalContext.current
    val epicInstalls by com.orion.emu.epic.EpicDownloads.installs(context).collectAsState()
    val gogInstalls by com.orion.emu.gog.GogDownloads.installs(context).collectAsState()
    val itchInstalls by com.orion.emu.itch.ItchDownloads.installs(context).collectAsState()
    val managed = remember(all, epicInstalls, gogInstalls, itchInstalls) {
        all.orEmpty().filter { it.pending == null }.mapNotNull { game ->
            com.orion.emu.library.StoreInstalls.of(context, game)?.let { game.id to it.key }
        }.toMap()
    }
    // games being fetched, updated or repaired: true while one is moving, false when it is paused or has failed
    val downloading = all.orEmpty().mapNotNull { game ->
        val moving: Boolean? = if (game.pending != null) {
            storeProgress(game, epicDownloads, gogDownloads, steam = steamDownloads, itch = itchDownloads)?.running
        } else {
            val key = managed[game.id]
            val steam = game.steamApp?.let { steamDownloads[it] }?.takeIf { it.unfinished }
            val epic = epicDownloads[key]?.takeIf { game.store == com.orion.emu.library.Store.EPIC }
            val gog = gogDownloads[key]?.takeIf { game.store == com.orion.emu.library.Store.GOG }
            val itch = itchDownloads[key]?.takeIf { game.store == com.orion.emu.library.Store.ITCH }
            when {
                steam != null -> steam.running
                epic != null && (epic.running || epic.step == com.orion.emu.epic.EpicDownload.Step.PAUSED || epic.step == com.orion.emu.epic.EpicDownload.Step.FAILED) -> epic.running
                gog != null && (gog.running || gog.step == com.orion.emu.gog.GogDownload.Step.PAUSED || gog.step == com.orion.emu.gog.GogDownload.Step.FAILED) -> gog.running
                itch != null && (itch.running || itch.step == com.orion.emu.itch.ItchDownload.Step.PAUSED || itch.step == com.orion.emu.itch.ItchDownload.Step.FAILED) -> itch.running
                else -> null
            }
        }
        moving?.let { game.id to it }
    }.toMap()
    // they go on top, the moving ones first; the sort is stable, so everything else keeps its order
    // (in My Games the player's own arrangement stands instead, downloads included)
    val shown = remember(arranged, downloading, model.shelf) {
        if (model.shelf == SHELF_MY_GAMES) arranged
        else arranged.sortedBy { when (downloading[it.id]) { true -> 0; false -> 1; null -> 2 } }
    }
    // a cover screen has no room for the card above the list
    val smallest = LocalScreenful.current.tiny
    val featured = remember(all, model.shelf, searching, smallest, model.show, model.tag, model.collection) {
        // Continue playing stands on All and on My Games (installed games only there)
        val candidate = all.orEmpty().filter { it.info.lastPlayed > 0 && (model.shelf != SHELF_MY_GAMES || it.pending == null) }
        if ((model.shelf == 0 || model.shelf == SHELF_MY_GAMES) && !searching && !smallest && model.show == LibraryShow.ALL && model.tag == null && model.collection == null) candidate.maxByOrNull { it.info.lastPlayed } else null
    }
    val grid = rememberLazyGridState()
    // Crossing to or from My Games changes the grid itself (fixed wide cards), so its games cannot
    // morph like they do between the other shelves: the new list fades in instead of popping.
    val shelfFade = remember { Animatable(1f) }
    var lastShelf by remember { mutableIntStateOf(model.shelf) }
    LaunchedEffect(model.shelf) {
        val crossing = (lastShelf == SHELF_MY_GAMES) != (model.shelf == SHELF_MY_GAMES)
        lastShelf = model.shelf
        if (crossing) {
            shelfFade.snapTo(0f)
            shelfFade.animateTo(1f, tween(260))
        }
    }
    // the grid holds on to the game it showed first, which would leave a new download just out of sight above it
    LaunchedEffect(downloading.keys) {
        if (downloading.isNotEmpty() && grid.firstVisibleItemIndex <= downloading.size) grid.scrollToItem(0)
    }
    val screen = LocalScreenful.current
    val direction = LocalLayoutDirection.current
    val across = screen.width - padding.calculateStartPadding(direction) - padding.calculateEndPadding(direction)
    val oneLine = across >= 640.dp
    val entering = remember { !model.arrived }
    LaunchedEffect(all != null) {
        if (all != null) {
            delay(900)
            model.arrived = true
        }
    }
    val missing = missingLink()
    val headers = (if (featured != null) 1 else 0) + (if (missing != null) 1 else 0)
    val scope = rememberCoroutineScope()
    val toTop = { scope.launch { grid.scrollToItem(0) }; Unit }
    val choose = { shelf: Int ->
        model.shelfChosen = true
        model.shelf = shelf
        toTop()
    }
    val pickShelf = { pos: Int -> shelves.getOrNull(pos)?.let { choose(it.first) }; Unit }
    val startOn = model.lastOpened?.takeIf { id -> shown.any { it.id == id } }
    var held by remember { mutableStateOf<Pair<String, Game>?>(null) }
    val watch = { place: String, game: Game -> Modifier.onFocusChanged { if (it.hasFocus) held = place to game else if (held?.first == place) held = null } }
    // arranging My Games: drag a card by its handle badge; crossing another card swaps them, and the order is kept
    // (pressing and holding the card itself opens the game's menu instead)
    val myGames = model.shelf == SHELF_MY_GAMES
    val draggable = myGames && !searching && model.show == LibraryShow.ALL && model.tag == null && model.collection == null
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    val shownNow by rememberUpdatedState(shown)
    val endDrag = { dragId = null; dragOffset = Offset.Zero; Unit }
    val dragMove = { change: PointerInputChange, amount: Offset, id: String ->
        if (dragId == id) {
            change.consume()
            dragOffset += amount
            val items = grid.layoutInfo.visibleItemsInfo
            val dragged = items.firstOrNull { it.key == id }
            if (dragged != null) {
                val cx = dragged.offset.x + dragOffset.x + dragged.size.width / 2f
                val cy = dragged.offset.y + dragOffset.y + dragged.size.height / 2f
                val target = items.firstOrNull { it.key != id && cx >= it.offset.x && cx < it.offset.x + it.size.width && cy >= it.offset.y && cy < it.offset.y + it.size.height }
                if (target != null) {
                    val list = shownNow
                    val from = list.indexOfFirst { it.id == id }
                    val to = list.indexOfFirst { it.id == target.key }
                    if (from >= 0 && to >= 0 && from != to) {
                        // keep the card under the finger: its slot is about to move by the target's offset delta
                        dragOffset = Offset(dragOffset.x - (target.offset.x - dragged.offset.x), dragOffset.y - (target.offset.y - dragged.offset.y))
                        model.arrangeMyGames(list.map { it.id }.toMutableList().apply { add(to, removeAt(from)) })
                    }
                }
            }
        }
        Unit
    }
    // the game's own menu (the three dots on its page), opened by pressing and holding a My Games card
    var menuGame by remember { mutableStateOf<Game?>(null) }
    var menuSheet by remember { mutableStateOf(Sheet.NONE) }
    val menuSettings by produceState<GameSettings?>(null, menuGame?.id, model.revision) {
        value = menuGame?.let { if (it.pending != null) null else withContext(Dispatchers.IO) { model.library.settings(it) } }
    }
    val search = remember { FocusRequester() }
    val closeSearch = {
        searching = false
        term = ""
    }
    BackHandler(searching) { closeSearch() }
    PadButton(KeyEvent.KEYCODE_BUTTON_Y, if (searching) "Close search" else "Search") {
        if (searching) closeSearch() else searching = true
        toTop()
    }
    LaunchedEffect(searching) {
        if (searching && Pad.active) {
            delay(300)
            runCatching { search.requestFocus() }
        }
    }
    held?.second?.let { game ->
        // a game that is not installed opens its page, where Download is; missing games stay non-launchable
        val playable = game.pending != null || model.playBlocker(game) == null
        val act = { if (game.pending != null) model.open(Screen.GamePage(game.id)) else if (playable) model.launch(host.activity, game) }
        if (playable) {
            PadButton(KeyEvent.KEYCODE_BUTTON_X, if (game.pending != null) "Open" else "Play") { act() }
            PadButton(KeyEvent.KEYCODE_BUTTON_START) { act() }
        }
    }
    PadButton(KeyEvent.KEYCODE_BUTTON_L2) { pickShelf((shelfPos - 1).coerceAtLeast(0)) }
    PadButton(KeyEvent.KEYCODE_BUTTON_R2) { pickShelf((shelfPos + 1).coerceAtMost(shelves.lastIndex)) }

    if (arranging) GlassDialog("Sort and filter", { arranging = false }) {
        SettingRow("Show", value = model.show.title, icon = Icons.Eye, onClick = { arranging = false; showing = true })
        SettingRow("Sort by", value = model.sort.title, icon = Icons.Levels, onClick = { arranging = false; sorting = true })
        SettingRow("Collection", value = model.collections.firstOrNull { it.id == model.collection }?.name ?: "Any", detail = "Folders of your own (a game's page, the menu, Collections)", icon = Icons.Folder, onClick = { arranging = false; collecting = true })
        SettingRow("Tag", value = model.tag ?: "Any", detail = "Games you labelled yourself (a game's page, the menu, Tags)", icon = Icons.Check, onClick = { arranging = false; tagging = true })
        SettingRow(
            "Installed games first", detail = "Games on the phone come before the ones to install", icon = Icons.Check,
            onClick = { model.chooseInstalledFirst(!model.installedFirst) }, trailing = { Toggle(model.installedFirst) { model.chooseInstalledFirst(it) } },
        )
        SettingRow(
            "Read my stores again", detail = "Looks for games bought since, in Steam, GOG and Epic", icon = Icons.Sync,
            onClick = { arranging = false; model.readStoresAgain() },
        )
    }
    if (showing) ChoiceDialog("Show", LibraryShow.entries.map { it to it.title }, model.show, { showing = false }, detail = { it.about }) {
        model.chooseShow(it)
        showing = false
        toTop()
    }
    if (collecting) CollectionChoice(model, { collecting = false }, onManage = { collecting = false; managing = true }) {
        model.chooseCollection(it)
        collecting = false
        toTop()
    }
    if (managing) CollectionManager(model) { managing = false }
    if (tagging) {
        // inside a collection, the tags of the games in it; the tag chosen stays listed so that it can be left
        val inside = remember(all, model.collection, model.collections) { LibraryView.within(all.orEmpty(), null, model.members) }
        val tags = remember(inside, model.tag) { LibraryView.allTags(inside).let { list -> model.tag?.takeIf { t -> list.none { it.equals(t, true) } }?.let { list + it } ?: list } }
        val shownGames = all.orEmpty()
        ChoiceDialog(
            "Tag", listOf<String?>(null).plus(tags).map { it to (it ?: "Any tag") }, model.tag, { tagging = false },
            detail = { t -> LibraryView.within(shownGames, t, model.members).size.let { if (it == 1) "1 game" else "$it games" } },
        ) {
            model.chooseTag(it)
            tagging = false
            toTop()
        }
    }
    if (sorting) ChoiceDialog("Sort by", LibrarySort.entries.map { it to it.title }, model.sort, { sorting = false }) {
        model.chooseSort(it)
        sorting = false
        toTop()
    }

    menuGame?.let { game ->
        Sheets(model, host, game, menuSettings, menuSheet) { picked ->
            menuSheet = picked
            if (picked == Sheet.NONE) menuGame = null
        }
    }

    PinnedPage(
        padding, scrolled = { grid.canScrollBackward },
        header = {
            val tally = all?.let { if ((searching && term.isNotBlank()) || model.show != LibraryShow.ALL || model.tag != null || model.collection != null) "${shown.size} of ${it.size}" else it.size.toString() }
            ScreenTitle("Library", tally = tally.takeUnless { screen.tiny }) {
                if (oneLine) Segmented(shelves.map { it.second }, shelfPos, Modifier.width(420.dp), pickShelf)
                RoundButton(if (searching) Icons.Close else Icons.Search, "Search", onClick = {
                    searching = !searching
                    if (!searching) term = ""
                    toTop()
                })
                RoundButton(Icons.Sliders, "Sort and filter", onClick = { arranging = true })
                // held in place on My Games (where the grid is always wide) so the other buttons don't jump
                if (!myGames) RoundButton(if (model.wide) Icons.Posters else Icons.Wide, if (model.wide) "Show tall covers" else "Show wide covers", onClick = { model.showWide(!model.wide) })
                else Spacer(Modifier.size(40.dp))
            }
            AnimatedVisibility(searching, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                GlassField(term, { term = it; toTop() }, "Search your games", Modifier.padding(top = 4.dp, bottom = 4.dp).focusRequester(search), icon = Icons.Search)
            }
            if (model.show != LibraryShow.ALL) GlassButton("Showing ${model.show.title}", Modifier.align(Alignment.Start).padding(bottom = 4.dp), icon = Icons.Close) {
                model.chooseShow(LibraryShow.ALL)
                toTop()
            }
            // the player's collections, to narrow the library in one touch; a tag can be chosen as well
            // (nothing is shown until one exists; the first is made from Sort and filter or a game's menu)
            if (model.collections.isNotEmpty()) Row(Modifier.align(Alignment.Start).horizontalScroll(rememberScrollState()).padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                model.collections.forEach { c ->
                    val on = c.id == model.collection
                    GlassButton(c.name, icon = Icons.Folder, tint = if (on) Amber else Ink) {
                        model.chooseCollection(if (on) null else c.id)
                        toTop()
                    }
                }
                GlassButton("Edit", icon = Icons.Pencil) { managing = true }
            }
            model.tag?.let { tag ->
                GlassButton("Tagged $tag", Modifier.align(Alignment.Start).padding(bottom = 4.dp), icon = Icons.Close) {
                    model.chooseTag(null)
                    toTop()
                }
            }
            if (!oneLine) Segmented(shelves.map { it.second }, shelfPos, Modifier.align(Alignment.Start).widthIn(max = 420.dp).fillMaxWidth(), pickShelf)
        },
    ) { inner ->
    LazyVerticalGrid(
        if (myGames) GridCells.Fixed(2) else GridCells.Adaptive(if (model.wide) screen.banner else screen.poster),
        Modifier.fillMaxSize().graphicsLayer { alpha = shelfFade.value }, state = grid, contentPadding = inner,
        horizontalArrangement = Arrangement.spacedBy(if (screen.tiny) 10.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(if (screen.tiny) 12.dp else 18.dp),
    ) {
        if (missing != null) item(key = "offline", span = { GridItemSpan(maxLineSpan) }) {
            OfflineCard(missing, "Games on the phone still start. Covers, downloads and Steam need the internet.")
        }
        if (featured != null) item(key = "featured", span = { GridItemSpan(maxLineSpan) }) {
            Featured(
                featured, screen.featured(across), watch("featured", featured).padStart(startOn == null),
                playable = model.playBlocker(featured) == null,
                onOpen = { model.lastOpened = null; model.open(Screen.GamePage(featured.id)) }, onPlay = { model.launch(host.activity, featured) },
            )
        }
        if (all != null && shown.isEmpty()) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
            if (all.isEmpty()) Empty("No games yet", "Pick a program on your phone and Orion finds its name and cover.", "Add a game") { model.open(Screen.Add) }
            else Empty(
                if (searching) "Nothing matches" else if (model.shelf == 1) "Nothing played yet" else if (model.shelf == SHELF_MY_GAMES && model.show == LibraryShow.ALL && model.tag == null && model.collection == null) "No installed games" else if (model.show != LibraryShow.ALL || model.tag != null || model.collection != null) "Nothing here" else "No favourites yet",
                if (searching) "Try another name." else if (model.shelf == 1) "Games you start show up here." else if (model.shelf == SHELF_MY_GAMES && model.show == LibraryShow.ALL && model.tag == null && model.collection == null) "Games you install show up here. Drag a card by its handle to arrange them; press and hold a card for its menu."
                else if (model.collection != null && model.tag != null) "No game in this collection has the tag \"${model.tag}\"."
                else if (model.tag != null) "No game here has the tag \"${model.tag}\"."
                else if (model.collection != null) "No game is in this collection yet. Tap Edit, then Games in it."
                else if (model.show != LibraryShow.ALL) "No game fits \"${model.show.title}\". Choose another filter, or sign in to a store in Settings."
                else "Tap the star on a game's page.",
            )
        }
        itemsIndexed(shown, key = { _, game -> game.id }, contentType = { _, _ -> if (myGames || model.wide) "wide" else "tall" }) { index, game ->
            val open = { model.lastOpened = game.id; model.open(Screen.GamePage(game.id)) }
            val first = startOn == game.id || startOn == null && featured == null && index == 0
            val place = Modifier.animateItem().arrive(entering && !model.arrived, index).then(watch(game.id, game)).padStart(first)
            // dragging starts from the card's handle badge, so that pressing and holding the card can open its menu
            val handleDrag = if (draggable) Modifier.pointerInput(game.id) {
                detectDragGestures(
                    onDragStart = { dragId = game.id; dragOffset = Offset.Zero },
                    onDrag = { change, amount -> dragMove(change, amount, game.id) },
                    onDragEnd = { endDrag() }, onDragCancel = endDrag,
                )
            } else Modifier
            // the held card rides above the others, following the finger
            val lifted = if (dragId == game.id) Modifier.graphicsLayer { translationX = dragOffset.x; translationY = dragOffset.y }.zIndex(1f) else Modifier
            val cardPlace = place.then(lifted)
            val newer = game.steamApp in model.updates
            // a game that is not installed: what it is called in its store, how big it is, how far its download is
            val status = if (game.pending == null) null else {
                val progress = storeProgress(game, epicDownloads, gogDownloads, steam = steamDownloads, itch = itchDownloads)
                TileStatus(
                    chip = progress?.line ?: "Not installed", strong = progress?.running == true,
                    line = listOfNotNull(storeName(game), model.storeSizes[game.id]?.let { SteamDownloads.size(it) }).joinToString(" · "),
                    bar = if (progress?.running == true) progress.fraction ?: 0f else null,
                )
            }
            // which tiles are on screen decides what is looked up first
            androidx.compose.runtime.DisposableEffect(game.id) {
                model.shown(game)
                onDispose { model.gone(game) }
            }
            if (game.pending != null) LaunchedEffect(game.id) {
                model.wantArt(game)
                model.wantSize(game)
            }
            if (myGames || model.wide) WideCard(
                game, model.fetching[game.id] == true, newer, cardPlace, open, status,
                draggable = draggable, handleDrag = handleDrag,
                onLongClick = if (myGames) ({ menuGame = game; menuSheet = Sheet.MENU }) else null,
            )
            else PosterCard(game, model.fetching[game.id] == true, newer, place, open, status)
        }
    }
    if (shown.size > 24) FastScroller(
        grid, shown.size + headers,
        letter = { shown.getOrNull((it - headers).coerceAtLeast(0))?.name?.take(1)?.uppercase().orEmpty() },
        Modifier.align(Alignment.TopEnd).fillMaxHeight().padding(top = 12.dp, bottom = inner.calculateBottomPadding()),
    )
    }
}

/** Shelves are numbered as they were (0 All, 1 Recent, 2 Favourites); My Games is the one added beside All. */
private const val SHELF_MY_GAMES = 3

@Composable
private fun Featured(game: Game, tall: Dp, modifier: Modifier, playable: Boolean, onOpen: () -> Unit, onPlay: () -> Unit) {
    val shape = RoundedCornerShape(28.dp)
    val screen = LocalScreenful.current
    Box(
        modifier.fillMaxWidth().height(tall)
            .pressable(scale = 0.98f, onClick = onOpen).shadow(20.dp, shape).clip(shape),
    ) {
        GameArt(game.hero ?: game.wide ?: game.cover, game.name, Modifier.fillMaxSize(), showTitle = false)
        // darkened where the words stand, on the left and below, and left alone elsewhere
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xB8000000), 0.65f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to Color(0xD9000000))))
        Box(Modifier.matchParentSize().glassEdge(shape))
        Row(
            Modifier.align(Alignment.TopStart).padding(14.dp).clip(CircleShape).background(Color(0xA6070708)).glassEdge(CircleShape)
                .padding(start = 9.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Clock, null, Modifier.size(15.dp), tint = Amber)
            Spacer(Modifier.width(6.dp))
            Text("Continue playing", color = Ink, style = MaterialTheme.typography.labelLarge)
        }
        StoreBadge(game, Modifier.align(Alignment.TopEnd).padding(14.dp))
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 18.dp, end = 16.dp, bottom = 16.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                TitleArt(game, Modifier.height(if (screen.roomy) 108.dp else if (screen.shallow) 62.dp else 76.dp).fillMaxWidth(0.8f))
                // beside the button there is room for two short lines, not for one long one broken anywhere
                // translated first, as a whole, and only then broken into its two lines
                val played = playedText(game)?.let { com.orion.emu.i18n.Tr.t(it).replace(" · ", "\n") }
                if (played != null) Text(
                    played, Modifier.padding(top = 8.dp), color = InkSoft,
                    style = MaterialTheme.typography.bodySmall.copy(shadow = Halo), maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(12.dp))
            AccentButton("Play", icon = Icons.Play, enabled = playable, onClick = onPlay)
        }
    }
}

/** The game's logo when there is one, otherwise its name. */
@Composable
fun TitleArt(game: Game, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.BottomStart) {
        if (game.logo != null) GameArt(game.logo, game.name, Modifier.fillMaxSize(), ContentScale.Fit, Alignment.BottomStart)
        else Text(game.name, color = Ink, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** What a tile of a game that is not installed says: a word on the picture, its store and size under it, and how far its download is. */
private class TileStatus(val chip: String?, val strong: Boolean, val line: String, val bar: Float?)

@Composable
private fun PosterCard(game: Game, fetching: Boolean, newer: Boolean, modifier: Modifier, onClick: () -> Unit, status: TileStatus? = null) {
    Column(modifier.pressable(onClick = onClick)) {
        val shape = RoundedCornerShape(20.dp)
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).sharedArt("cover-${game.id}").shadow(14.dp, shape).clip(shape)) {
            GameArt(game.cover, game.name, Modifier.fillMaxSize().shimmer(fetching))
            Edge(shape)
            Badges(game, fetching, newer, status)
        }
        Caption(game, status)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WideCard(
    game: Game, fetching: Boolean, newer: Boolean, modifier: Modifier, onClick: () -> Unit, status: TileStatus? = null,
    draggable: Boolean = false, handleDrag: Modifier = Modifier, onLongClick: (() -> Unit)? = null,
) {
    Column(if (onLongClick != null) modifier.combinedClickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick, onLongClick = onLongClick) else modifier.pressable(onClick = onClick)) {
        val shape = RoundedCornerShape(20.dp)
        Box(Modifier.fillMaxWidth().aspectRatio(616f / 353f).sharedArt("wide-${game.id}").shadow(14.dp, shape).clip(shape)) {
            val picture = game.wide ?: game.hero
            if (picture != null) GameArt(picture, game.name, Modifier.fillMaxSize().shimmer(fetching))
            else {
                // only a tall picture: it stands in the middle of its own colours
                GameArt(game.cover, game.name, Modifier.fillMaxSize().shimmer(fetching), showTitle = game.cover == null)
                if (game.cover != null) {
                    Box(Modifier.fillMaxSize().background(Color(0xCC000000)))
                    GameArt(game.cover, game.name, Modifier.fillMaxSize(), ContentScale.Fit)
                }
            }
            Edge(shape)
            Badges(game, fetching, newer, status)
            if (draggable) Box(
                Modifier.align(Alignment.BottomEnd).padding(8.dp).size(36.dp).clip(CircleShape).background(Color(0xA6101012)).then(handleDrag),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Drag, "Drag to arrange", Modifier.size(17.dp), tint = Ink) }
        }
        Caption(game, status)
    }
}

@Composable
private fun BoxScope.Edge(shape: RoundedCornerShape) {
    Box(Modifier.matchParentSize().glassEdge(shape))
}

@Composable
private fun BoxScope.Badges(game: Game, fetching: Boolean, newer: Boolean, status: TileStatus?) {
    StoreBadge(game, Modifier.align(Alignment.TopStart).padding(8.dp))
    if (status?.bar != null) StoreBar(status.bar, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp), Color(0x99000000))
    if (fetching) Chip("Finding art…", Modifier.align(Alignment.BottomStart).padding(8.dp))
    else if (status?.chip != null) Chip(status.chip, Modifier.align(Alignment.BottomStart).padding(start = 8.dp, end = 8.dp, bottom = if (status.bar != null) 12.dp else 8.dp), strong = status.strong)
    else if (game.program == null) Chip("File missing", Modifier.align(Alignment.BottomStart).padding(8.dp))
    else if (newer) Chip("Update", Modifier.align(Alignment.BottomStart).padding(8.dp), strong = true)
    if (game.info.favourite) Box(
        Modifier.align(Alignment.TopEnd).padding(8.dp).size(28.dp).clip(CircleShape).background(Color(0xA6101012)),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Star, "Favourite", Modifier.size(17.dp), tint = Amber) }
}

/** Marks a game that came from a store: Steam (which also starts it), GOG or Epic. */
@Composable
internal fun StoreBadge(game: Game, modifier: Modifier = Modifier) {
    val mark = when {
        game.steamApp != null || game.store == Store.STEAM -> Icons.Steam to "Steam"
        game.store == Store.GOG -> Icons.Gog to "GOG"
        game.store == Store.EPIC -> Icons.Epic to "Epic Games"
        game.store == Store.ITCH -> Icons.Itch to "itch.io"
        else -> return
    }
    Box(modifier.size(28.dp).clip(CircleShape).background(Color(0xA6101012)), contentAlignment = Alignment.Center) {
        Icon(mark.first, mark.second, Modifier.size(17.dp), tint = Ink)
    }
}

/** Marks a game that came from Steam and starts through it. */
@Composable
internal fun SteamBadge(modifier: Modifier = Modifier) {
    Box(modifier.size(28.dp).clip(CircleShape).background(Color(0xA6101012)), contentAlignment = Alignment.Center) {
        Icon(Icons.Steam, "Steam", Modifier.size(17.dp), tint = Ink)
    }
}

@Composable
private fun Caption(game: Game, status: TileStatus? = null) {
    Text(game.name, Modifier.padding(start = 4.dp, top = 8.dp, end = 4.dp), color = Ink, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    val detail = status?.line ?: game.info.details.ifEmpty { if (game.info.artState == LibraryStore.ArtState.NONE) "" else game.containerName }
    if (detail.isNotEmpty()) Text(detail, Modifier.padding(horizontal = 4.dp), color = InkFaint, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun Empty(title: String, text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp).glass(RoundedCornerShape(28.dp)).padding(horizontal = 24.dp, vertical = 34.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, color = Ink, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(text, color = InkSoft, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(20.dp))
            AccentButton(action, icon = Icons.Plus, onClick = onAction)
        }
    }
}
