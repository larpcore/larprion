package com.orion.emu.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown

import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.orion.emu.i18n.Text
import com.orion.emu.itch.ItchAccount
import com.orion.emu.itch.ItchApi
import com.orion.emu.itch.ItchBrowseQuery
import com.orion.emu.itch.ItchCatalog
import com.orion.emu.itch.ItchDetails
import com.orion.emu.itch.ItchDownload
import com.orion.emu.itch.ItchDownloads
import com.orion.emu.itch.ItchGame
import com.orion.emu.itch.ItchInstall
import com.orion.emu.itch.ItchPage
import com.orion.emu.itch.ItchUpload
import com.orion.emu.library.LibraryShow
import com.orion.emu.library.StorageVolumes
import kotlinx.coroutines.CancellationException
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.io.File

private const val ITCH_CHOOSE = "?"
private fun itchPlaces(context: android.content.Context): List<String?> = StorageVolumes.storePlaces(context, "itch.io")
private fun itchPlaceName(context: android.content.Context, path: String?): String = StorageVolumes.storePlaceName(context, path, "itch.io", ITCH_CHOOSE)

/** itch.io: browser or API key sign-in, account overview, downloads, and catalog browser. */
@Composable
fun ItchScreen(model: LibraryViewModel, host: Host) {
    val itch: ItchModel = viewModel()
    DisposableEffect(Unit) { onDispose { model.refresh() } }
    LaunchedEffect(itch.message) {
        itch.message?.let {
            model.message = it
            itch.message = null
        }
    }
    val missing = missingLink()
    OnReconnect { if (itch.account != null && itch.games.isNullOrEmpty()) itch.refresh() }
    val context = LocalContext.current
    val downloads by ItchDownloads.state.collectAsState()
    val installs by ItchDownloads.installs(context).collectAsState()
    val finished = downloads.values.count { it.step == ItchDownload.Step.DONE }
    LaunchedEffect(finished) { if (finished > 0) model.refresh() }

    var leaving by remember { mutableStateOf(false) }
    var selectedCatalogGame by remember { mutableStateOf<ItchGame?>(null) }
    var opened by remember { mutableStateOf<ItchGame?>(null) }

    val screen = LocalScreenful.current
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    val page = PaddingValues(
        start = safe.calculateStartPadding(direction) + screen.gutter,
        end = safe.calculateEndPadding(direction) + screen.gutter,
        top = safe.calculateTopPadding() + 10.dp,
        bottom = safe.calculateBottomPadding() + 16.dp,
    )
    val wide = Modifier.widthIn(max = 620.dp)
    val account = itch.account

    // a download that just finished waits for its game exe: ask for it
    val waiting = installs.values.firstOrNull { it.finished && it.program == null }
    LaunchedEffect(waiting?.key, itch.games) {
        if (waiting != null && selectedCatalogGame == null) {
            selectedCatalogGame = itch.games?.firstOrNull { it.key == waiting.key } ?: ItchCatalog.selected(context, waiting.gameId)
        }
    }

    BackHandler(itch.browsing) {
        itch.browsing = false
        ItchCatalog.cancel()
    }

    BackHandler(opened != null) { opened = null }

    AnimatedContent(
        targetState = if (opened != null) 2 else if (itch.browsing) 1 else 0,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            val way = if (targetState > initialState) 1 else -1
            (slideInHorizontally(spring(0.9f, Spring.StiffnessMediumLow)) { way * it / 10 } + fadeIn(tween(240, delayMillis = 20))) togetherWith
                (slideOutHorizontally(spring(0.9f, Spring.StiffnessMediumLow)) { -way * it / 18 } + fadeOut(tween(160)))
        },
        label = "itch",
    ) { level ->
        val shown = remember { opened }
        if (level == 2 && shown != null) {
            ItchDetailsPage(
                page = page,
                game = shown,
                onBack = { opened = null },
                onInstall = { selectedCatalogGame = shown },
                onFilter = {
                    ItchCatalog.open(context, it)
                    opened = null
                },
            )
        } else if (level == 1) {
            ItchBrowseSheet(
                page = page,
                onBack = {
                    itch.browsing = false
                    ItchCatalog.cancel()
                },
                onPick = { opened = it },
            )
        } else {
            PinnedPage(page, scrolled = { false }, header = {
                ScreenTitle("itch.io", modifier = if (account == null) wide else Modifier, onBack = { model.back() }, mark = Icons.Itch.takeIf { account != null })
            }) { inner ->
                if (account == null) {
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = inner, horizontalAlignment = Alignment.CenterHorizontally) {
                        item {
                            Column(wide, horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Itch, null, Modifier.padding(top = 8.dp, bottom = 18.dp).size(if (screen.shallow) 48.dp else 76.dp), tint = Ink)
                                if (missing != null) {
                                    OfflineCard(missing, "Signing in to itch.io needs the internet.")
                                    Spacer(Modifier.height(10.dp))
                                }
                                if (itch.reading != null) {
                                    Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        CircularProgressIndicator(Modifier.size(18.dp), color = Amber, strokeWidth = 2.dp)
                                        Spacer(Modifier.width(12.dp))
                                        Text(itch.reading.orEmpty(), color = InkSoft, style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                                SettingsGroup("Sign in") {
                                    SettingRow(
                                        "Log in with itch.io",
                                        detail = "Sign in on itch.io's page in your browser and approve Orion.",
                                        icon = Icons.Itch,
                                        onClick = { com.orion.emu.itch.ItchLogin.start(context) },
                                    )
                                    SettingRow(
                                        "With an itch.io API key",
                                        detail = "Paste a key from your itch.io account settings. Orion keeps it locked to this phone.",
                                        icon = Icons.Key,
                                        onClick = { itch.signingIn = true },
                                    )
                                }
                                Spacer(Modifier.height(14.dp))
                                SettingsGroup("Catalog") {
                                    SettingRow(
                                        "Browse itch.io",
                                        detail = "Discover free, on-sale, and popular Windows games",
                                        icon = Icons.Find,
                                        onClick = { itch.browsing = true },
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    "Orion never sees your password. Your itch.io sign-in is locked to this phone. Orion is not made or endorsed by itch.io.",
                                    Modifier.padding(horizontal = 16.dp),
                                    color = InkFaint,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                } else {
                    AccountBody(
                        inner = inner,
                        wide = wide,
                        store = "itch.io",
                        account = account,
                        owned = itch.games?.size,
                        installed = installs.values.count { it.finished },
                        reading = itch.reading,
                        downloads = downloads.values
                            .filter { it.running || it.step == ItchDownload.Step.PAUSED || it.step == ItchDownload.Step.FAILED }
                            .map { d ->
                                val item = itch.games?.firstOrNull { it.key == d.key }
                                    ?: ItchCatalog.selected(context, d.gameId) ?: ItchGame(d.gameId, d.name)
                                AccountDownload(
                                    id = d.key,
                                    name = d.name,
                                    line = itchState(d, installs[d.key], false).orEmpty(),
                                    fraction = d.progress,
                                    running = d.running,
                                    paused = d.step == ItchDownload.Step.PAUSED,
                                    failed = d.step == ItchDownload.Step.FAILED,
                                    pause = { ItchDownloads.pause(d.key) },
                                    resume = { ItchDownloads.clear(d.key); ItchDownloads.start(context, item) },
                                    remove = { ItchDownloads.uninstall(context, d.key) { model.refresh() } },
                                    open = {
                                        selectedCatalogGame = null
                                        opened = item
                                    },
                                )
                            },
                        onLibrary = { model.showLibrary(LibraryShow.ITCH) },
                        onRefresh = { itch.refresh() },
                        onSignOut = { leaving = true },
                    ) {
                        item {
                            SettingsGroup("Catalog", wide) {
                                SettingRow(
                                    "Browse itch.io",
                                    detail = "Discover free, on-sale, and popular Windows games",
                                    icon = Icons.Find,
                                    onClick = { itch.browsing = true },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (itch.signingIn) {
        var token by remember { mutableStateOf("") }
        var error by remember { mutableStateOf("") }
        val busy = itch.reading != null
        GlassDialog("Sign in to itch.io", { if (!busy) itch.signingIn = false }) {
            Text(
                "Generate an API key in your itch.io account settings and paste it below.",
                Modifier.padding(horizontal = 4.dp),
                color = InkSoft,
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(10.dp))
            GlassButton("Open itch.io API keys", Modifier.fillMaxWidth(), icon = Icons.Link) {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ItchApi.KEYS_URL))) }
            }
            Spacer(Modifier.height(12.dp))
            GlassField(
                value = token,
                onChange = { token = it; error = "" },
                hint = "API key",
                icon = Icons.Key,
                secret = true,
                onDone = {
                    if (token.isNotBlank() && !busy) {
                        itch.signInWithKey(token) { error = it }
                    }
                },
            )
            if (error.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(error, Modifier.padding(horizontal = 4.dp), color = Danger, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(16.dp))
            ButtonRow {
                GlassButton("Cancel", enabled = !busy) { itch.signingIn = false }
                AccentButton(if (busy) "Signing in…" else "Sign in", icon = Icons.Key, enabled = token.isNotBlank() && !busy) {
                    error = ""
                    itch.signInWithKey(token) { error = it }
                }
            }
        }
    }

    if (leaving) {
        GlassDialog("Sign out of itch.io?", { leaving = false }) {
            Text(
                "Orion forgets your itch.io sign-in and library list. Games already installed stay on the phone.",
                Modifier.padding(horizontal = 4.dp),
                color = InkSoft,
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(16.dp))
            ButtonRow {
                GlassButton("Stay") { leaving = false }
                GlassButton("Sign out", tint = Danger) {
                    leaving = false
                    itch.signOut()
                }
            }
        }
    }

    selectedCatalogGame?.let { game ->
        ItchGameDialog(
            model = model,
            host = host,
            itch = itch,
            game = game,
            downloads = downloads,
            installs = installs,
            close = { selectedCatalogGame = null },
        )
    }
}

private val itchScroll = mutableMapOf<ItchBrowseQuery, LazyGridState>()

private val itchSections = listOf(
    Triple("free", "Free Windows games", ItchBrowseQuery(price = "price-free")),
    Triple("popular", "Popular", ItchBrowseQuery(feedOnly = true)),
    Triple("newest", "Newest", ItchBrowseQuery(sort = "newest")),
    Triple("sale", "On sale", ItchBrowseQuery(price = "on-sale")),
    Triple("rated", "Top rated", ItchBrowseQuery(sort = "top-rated")),
    Triple("sellers", "Top sellers", ItchBrowseQuery(sort = "top-sellers")),
)

private fun itchLabel(slug: String) = slug.replace('-', ' ').replaceFirstChar { it.uppercase() }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ItchBrowseSheet(
    page: PaddingValues,
    onBack: () -> Unit,
    onPick: (ItchGame) -> Unit,
) {
    val context = LocalContext.current
    val snapshot by ItchCatalog.state.collectAsState()
    val query = snapshot.query
    var search by remember { mutableStateOf(query.search) }
    var picking by remember { mutableStateOf<String?>(null) }
    var pulled by remember { mutableStateOf(false) }
    var arrived by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    var adult by remember { mutableStateOf(ItchCatalog.adultUnlocked(context)) }
    val signedIn = ItchAccount(context).signedIn()
    var holdFraction by remember { mutableFloatStateOf(0f) }
    var holding by remember { mutableStateOf(false) }
    var holdStart by remember { mutableLongStateOf(0L) }
    var holdDurationMs by remember { mutableLongStateOf(10_000L) }
    var turnedOff by remember { mutableStateOf(false) }
    val grid = remember(query) { itchScroll.getOrPut(query) { LazyGridState() } }
    val pull = rememberPullToRefreshState()

    LaunchedEffect(Unit) {
        ItchCatalog.open(context)
    }
    LaunchedEffect(snapshot.loading) {
        if (!snapshot.loading) pulled = false
    }
    LaunchedEffect(snapshot.sections.isNotEmpty() || snapshot.games.isNotEmpty()) {
        if (snapshot.sections.isNotEmpty() || snapshot.games.isNotEmpty()) {
            kotlinx.coroutines.delay(600L)
            arrived = true
        }
    }
    LaunchedEffect(search) {
        val trimmed = search.trim()
        val now = ItchCatalog.state.value.query
        if (trimmed != now.search) {
            if (trimmed.isNotEmpty()) kotlinx.coroutines.delay(500L)
            ItchCatalog.open(context, now.copy(search = trimmed, feedOnly = trimmed.isNotEmpty()))
        }
    }

    fun show(next: ItchBrowseQuery) {
        ItchCatalog.open(context, next.copy(search = search.trim(), feedOnly = next.feedOnly || search.isNotBlank()))
    }

    fun useTag(tag: String) {
        if (tag in ItchCatalog.adultTags && !adult) return
        show(ItchCatalog.state.value.query.copy(search = "", tag = tag))
    }

    // No visible 18+ switch: holding the tag pill for ten seconds turns adult content on
    // (after the same confirmation as before); holding it again for five turns it back off,
    // and says so. Signed-in accounts only.
    fun adultHold() {
        if (!signedIn) return
        if (adult) {
            ItchAccount(context).setAdult(false)
            adult = false
            ItchCatalog.open(context, ItchCatalog.state.value.query, force = true)
            turnedOff = true
        } else {
            asking = true
        }
    }

    // Time-based, not move-based, so the hold line creeps smoothly under a still finger.
    LaunchedEffect(holding) {
        if (!holding) return@LaunchedEffect
        val start = holdStart
        val duration = holdDurationMs
        while (true) {
            val elapsed = SystemClock.uptimeMillis() - start
            holdFraction = (elapsed / duration.toFloat()).coerceIn(0f, 1f)
            if (elapsed >= duration) break
            delay(16)
        }
    }

    val latestAdultHold by rememberUpdatedState({ adultHold() })
    val holdModifier: Modifier = if (signedIn) {
        Modifier.pointerInput(adult) {
            val slop = 24.dp.toPx()
            val durationMs = if (adult) 5_000L else 10_000L
            awaitPointerEventScope {
                while (true) {
                    val down = awaitPointerEvent(PointerEventPass.Initial).changes
                        .firstOrNull { it.changedToDown() } ?: continue
                    val start = down.uptimeMillis
                    holdStart = start
                    holdDurationMs = durationMs
                    holding = true
                    var last = start
                    var fired = false
                    var done = false
                    while (!done) {
                        val remaining = durationMs - (last - start)
                        val event = if (remaining <= 0) null else withTimeoutOrNull(remaining) {
                            awaitPointerEvent(PointerEventPass.Initial)
                        }
                        if (event == null) {
                            if (!fired) {
                                fired = true
                                holdFraction = 1f
                                latestAdultHold()
                            }
                            val waited = awaitPointerEvent(PointerEventPass.Initial)
                            val change = waited.changes.firstOrNull { it.id == down.id }
                            if (change == null) {
                                done = true
                            } else {
                                change.consume()
                                if (!change.pressed) done = true
                            }
                            continue
                        }
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null) {
                            done = true
                            break
                        }
                        last = change.uptimeMillis
                        val outside = change.position.x !in -slop..(size.width + slop) ||
                            change.position.y !in -slop..(size.height + slop)
                        when {
                            !change.pressed -> {
                                if (fired) change.consume()
                                done = true
                            }
                            outside -> done = true
                            else -> {
                                if (fired) change.consume()
                            }
                        }
                    }
                    holding = false
                    holdFraction = 0f
                }
            }
        }
    } else {
        Modifier
    }

    val pick: (ItchGame) -> Unit = { game ->
        ItchCatalog.rememberGame(context, game)
        onPick(game)
    }
    val sorts = ItchCatalog.sorts.map { it to itchLabel(it) }
    val prices = listOf("any" to "Any price", "price-free" to "Free", "on-sale" to "On sale", "store" to "Paid")
    val genres = listOf("" to "All categories") + ItchCatalog.genres.map { it to itchLabel(it) }

    PinnedPage(page, scrolled = { false }, header = {
        ScreenTitle("Browse itch.io", onBack = onBack, mark = Icons.Itch)
    }) { inner ->
        PullToRefreshBox(
            isRefreshing = pulled,
            onRefresh = {
                pulled = true
                ItchCatalog.open(context, query, force = true)
            },
            modifier = Modifier.fillMaxSize(),
            state = pull,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pull,
                    isRefreshing = pulled,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = inner.calculateTopPadding()),
                )
            },
        ) {
            LazyVerticalGrid(
                GridCells.Adaptive(150.dp),
                Modifier.fillMaxSize(),
                state = grid,
                contentPadding = inner,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                item(key = "head", span = { GridItemSpan(maxLineSpan) }) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassField(value = search, onChange = { search = it }, hint = "Search games, categories, tags", icon = Icons.Find)
                        val typed = ItchCatalog.slug(search)
                        if (typed.length >= 2) {
                            val hits = ItchCatalog.genres.filter { typed in it }.map { true to it } +
                                ItchCatalog.tags.filter { typed in it && it !in ItchCatalog.genres }.map { false to it } +
                                (if (adult) ItchCatalog.adultTags.filter { typed in it }.map { false to it } else emptyList())
                            if (hits.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(hits.take(12)) { (genre, name) ->
                                    GlassButton((if (genre) "Category: " else "Tag: ") + itchLabel(name), icon = Icons.Find) {
                                        search = ""
                                        if (genre) ItchCatalog.open(context, ItchBrowseQuery(genre = name)) else useTag(name)
                                    }
                                }
                            }
                        }
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            item {
                                GlassButton("Discover", tint = if (query.featured) Amber else Ink) {
                                    search = ""
                                    ItchCatalog.open(context, ItchBrowseQuery())
                                }
                            }
                            item {
                                GlassButton(sorts.first { it.first == query.sort }.second, tint = if (query.sort != "popular") Amber else Ink) { picking = "sort" }
                            }
                            item {
                                GlassButton(prices.first { it.first == query.price }.second, tint = if (query.price != "any") Amber else Ink) { picking = "price" }
                            }
                            item {
                                GlassButton(genres.first { it.first == query.genre }.second, tint = if (query.genre.isNotBlank()) Amber else Ink) { picking = "genre" }
                            }
                            item {
                                Box(
                                    holdModifier.drawWithContent {
                                        drawContent()
                                        if (holdFraction > 0f) {
                                            drawRect(
                                                Amber.copy(alpha = 0.6f),
                                                topLeft = Offset(0f, size.height - 3.dp.toPx()),
                                                size = Size(size.width * holdFraction, 3.dp.toPx()),
                                            )
                                        }
                                    }
                                ) {
                                    GlassButton(if (query.tag.isBlank()) "Any tag" else itchLabel(query.tag), tint = if (query.tag.isNotBlank()) Amber else Ink) { picking = "tag" }
                                }
                            }
                        }
                    }
                }

                if (snapshot.error.isNotBlank()) {
                    item(key = "error", span = { GridItemSpan(maxLineSpan) }) {
                        SettingsGroup(null) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(snapshot.error, color = Danger, style = MaterialTheme.typography.bodyMedium)
                                GlassButton("Try again") { ItchCatalog.open(context, query, force = true) }
                            }
                        }
                    }
                }

                if (query.featured) {
                    itchSections.forEach { (key, title, all) ->
                        val list = snapshot.sections[key].orEmpty()
                        if (list.isNotEmpty()) {
                            item(key = "section-$key", span = { GridItemSpan(maxLineSpan) }) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(title, Modifier.weight(1f), color = Ink, style = MaterialTheme.typography.titleMedium)
                                        GlassButton("See all") { show(all) }
                                    }
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                        itemsIndexed(list, key = { _, game -> game.id }) { index, game ->
                                            ItchCatalogCard(game, Modifier.width(156.dp).arrive(!arrived, index)) { pick(game) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    gridItemsIndexed(snapshot.games, key = { _, game -> game.id }) { index, game ->
                        ItchCatalogCard(game, Modifier.animateItem().arrive(!arrived, index)) { pick(game) }
                    }
                }

                if (snapshot.loading) {
                    item(key = "busy", span = { GridItemSpan(maxLineSpan) }) {
                        Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) {
                            CircularProgressIndicator(color = Amber)
                        }
                    }
                } else if (!query.featured && snapshot.error.isBlank() && snapshot.more) {
                    item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                        // a plain list reads on by itself; a filtered search waits to be asked
                        if (query.search.isBlank()) LaunchedEffect(snapshot.page) { ItchCatalog.open(context, query, more = true) }
                        else GlassButton("Search further", Modifier.fillMaxWidth()) { ItchCatalog.open(context, query, more = true) }
                    }
                } else if (!query.featured && snapshot.error.isBlank() && snapshot.games.isEmpty()) {
                    item(key = "none", span = { GridItemSpan(maxLineSpan) }) {
                        Text("Nothing matches", color = InkSoft, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }

    picking?.let { kind ->
        if (kind == "tag") {
            var typed by remember { mutableStateOf("") }
            val slug = typed.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
            val unlocked = if (adult) ItchCatalog.adultTags else emptyList()
            val listed = (unlocked.map { it to "${itchLabel(it)} (18+)" } + ItchCatalog.tags.map { it to itchLabel(it) })
                .filter { slug in it.first }
            val choose: (String) -> Unit = {
                picking = null
                useTag(it)
            }
            GlassDialog("Tag", { picking = null }) {
                GlassField(value = typed, onChange = { typed = it }, hint = "Find or type any itch.io tag", icon = Icons.Find)
                Spacer(Modifier.height(10.dp))
                SettingRow("Any tag", onClick = { choose("") })
                if (slug.isNotEmpty() && ItchCatalog.allowed(slug) && (adult || slug !in ItchCatalog.adultTags) && listed.none { it.first == slug }) {
                    SettingRow("Use \"$slug\"", onClick = { choose(slug) })
                }
                listed.forEach { (value, label) -> SettingRow(label, onClick = { choose(value) }) }
            }
        } else {
            val (title, options, current) = when (kind) {
                "sort" -> Triple("Sort by", sorts, query.sort)
                "price" -> Triple("Price", prices, query.price)
                else -> Triple("Category", genres, query.genre)
            }
            ChoiceDialog(title, options, current, { picking = null }) { picked ->
                picking = null
                show(
                    when (kind) {
                        "sort" -> query.copy(sort = picked, feedOnly = true)
                        "price" -> query.copy(price = picked)
                        else -> query.copy(genre = picked)
                    },
                )
            }
        }
    }

    if (turnedOff) {
        GlassDialog("18+ content is off", { turnedOff = false }) {
            Text("Adult games, tags and search results are hidden again.", color = InkSoft, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(16.dp))
            GlassButton("OK", Modifier.fillMaxWidth()) { turnedOff = false }
        }
    }

    if (asking) {
        GlassDialog("Show adult content?", { asking = false }) {
            Text("These games are for people 18 and over.", color = InkSoft, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(16.dp))
            ButtonRow {
                GlassButton("Cancel") { asking = false }
                AccentButton("I am 18 or over") {
                    ItchAccount(context).setAdult(true)
                    adult = true
                    asking = false
                    ItchCatalog.open(context, ItchCatalog.state.value.query, force = true)
                }
            }
        }
    }
}

@Composable
private fun ItchCatalogCard(game: ItchGame, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    val context = LocalContext.current
    val installs by ItchDownloads.installs(context).collectAsState()
    val installed = installs[remember(game.id) { game.key }]?.finished == true
    val details by produceState(ItchDetails.known(game.id), game.id) {
        if (value == null) value = ItchDetails.cached(context, game)
        if (value == null) {
            kotlinx.coroutines.delay(150L) // a card only flung past asks for nothing
            value = ItchDetails.get(context, game)
        }
    }
    Column(modifier.pressable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(616f / 353f).shadow(14.dp, shape).clip(shape)
                .background(SurfaceInk.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            if (game.image.isNotBlank()) WebArt(listOf(game.image), game.title, Modifier.fillMaxSize())
            else Icon(Icons.Itch, null, Modifier.size(26.dp), tint = InkFaint)
            Box(Modifier.matchParentSize().glassEdge(shape))
        }
        Text(game.title, color = Ink, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            if (installed) "Installed" else if (game.free) "Free" else game.price.ifBlank { "itch.io" },
            color = if (installed || game.free) Amber else InkSoft,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
        )
        Text(
            details?.let { found -> (found.genres + found.tags).distinct().filter { ItchCatalog.adultUnlocked(context) || ItchCatalog.slug(it) !in ItchCatalog.adultTags }.take(3).joinToString(" · ") }.orEmpty().ifBlank { " " },
            color = InkFaint,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A game's own page: art, install, categories, screenshots, what it is about. */
@Composable
private fun ItchDetailsPage(
    page: PaddingValues,
    game: ItchGame,
    onBack: () -> Unit,
    onInstall: () -> Unit,
    onFilter: (ItchBrowseQuery) -> Unit,
) {
    val context = LocalContext.current
    val downloads by ItchDownloads.state.collectAsState()
    var loading by remember(game.id) { mutableStateOf(true) }
    val download = downloads[game.key]
    val installs by ItchDownloads.installs(context).collectAsState()
    val install = installs[game.key]
    val details by produceState<ItchPage?>(ItchDetails.known(game.id), game.id) {
        value = ItchDetails.get(context, game)
        loading = false
    }
    val url = if (game.id.startsWith("https://")) game.id else "https://${game.id}"
    val blocked = details?.let { !ItchCatalog.allowed((it.tags + it.about).joinToString(" ")) } == true

    PinnedPage(page, scrolled = { false }, header = {
        ScreenTitle(game.title, onBack = onBack, mark = Icons.Itch)
    }) { inner ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = inner, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (blocked) {
                item { Text("This game is not available in Orion.", color = InkSoft) }
                return@LazyColumn
            }
            item { StoreBanner(null, listOfNotNull(game.image.takeIf { it.isNotBlank() }), game.title) }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (game.free) "Free" else game.price.ifBlank { "itch.io" },
                        color = if (game.free) Amber else Ink,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    AccentButton(
                        if (install?.finished != true) "Install" else if (install?.program == null) "Choose game exe" else "Installed · Manage",
                        Modifier.fillMaxWidth(),
                        icon = if (install?.finished == true) Icons.Play else Icons.Download,
                        onClick = onInstall,
                    )
                    if (download != null && download.step != ItchDownload.Step.DONE) {
                        Text(
                            itchState(download, install, short = false).orEmpty(),
                            Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            color = if (download.step == ItchDownload.Step.FAILED) Danger else InkSoft,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (download.running || download.step == ItchDownload.Step.PAUSED) {
                            StoreBar(download.progress, Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(6.dp).clip(RoundedCornerShape(3.dp)), Color(0x33FFFFFF))
                        }
                        if (download.running) {
                            Text(
                                if (download.total > 0) "${ItchDownloads.size(download.done)} of ${ItchDownloads.size(download.total)}" else "${ItchDownloads.size(download.done)} downloaded",
                                Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                color = InkFaint,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (download.running || download.step == ItchDownload.Step.PAUSED || download.step == ItchDownload.Step.FAILED) {
                            GlassButton(if (download.running) "Pause" else if (download.step == ItchDownload.Step.FAILED) "Try again" else "Resume") {
                                if (download.running) ItchDownloads.pause(game.key)
                                else {
                                    ItchDownloads.clear(game.key)
                                    ItchDownloads.start(context, game)
                                }
                            }
                        }
                    }
                    GlassButton(if (game.free) "Open on itch.io" else "Buy on itch.io", Modifier.fillMaxWidth(), icon = Icons.Link) {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    }
                }
            }
            details?.let { found ->
                val adult = ItchCatalog.adultUnlocked(context)
                val chips = (found.genres.map { true to it } + found.tags.map { false to it })
                    .filter { adult || ItchCatalog.slug(it.second) !in ItchCatalog.adultTags }
                if (chips.isNotEmpty()) item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(chips) { (genre, name) ->
                            GlassButton(name) {
                                val slug = ItchCatalog.slug(name)
                                onFilter(if (genre && slug in ItchCatalog.genres) ItchBrowseQuery(genre = slug) else ItchBrowseQuery(tag = slug))
                            }
                        }
                    }
                }
                if (found.screenshots.isNotEmpty()) item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(found.screenshots) { shot ->
                            WebArt(listOf(shot), game.title, Modifier.width(260.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)))
                        }
                    }
                }
            }
            item {
                val about = details?.about.orEmpty().ifBlank { game.description }
                if (about.isNotBlank()) Text(about, color = InkSoft, style = MaterialTheme.typography.bodyMedium)
            }
            if (loading) item { CircularProgressIndicator(Modifier.size(24.dp), color = Amber, strokeWidth = 2.dp) }
            details?.info?.takeIf { it.isNotEmpty() }?.let { info ->
                item {
                    SettingsGroup("Details") {
                        info.forEach { (name, value) -> SettingRow(name, detail = value) }
                    }
                }
            }
        }
    }
}

internal fun itchState(download: ItchDownload?, install: ItchInstall?, short: Boolean = true): String? {
    if (download != null) {
        val percent = download.progress?.let { "${(it * 100).toInt()}%" }
        return when (download.step) {
            ItchDownload.Step.WAITING -> "Waiting its turn"
            ItchDownload.Step.PLANNING -> "Asking itch.io…"
            ItchDownload.Step.DOWNLOADING -> {
                val tail = if (download.speed > 0 && !short) {
                    " · ${ItchDownloads.speed(download.speed)}" +
                        if (download.secondsLeft > 0) " · ${com.orion.emu.steam.SteamDownloads.timeLeft(download.secondsLeft)}" else ""
                } else ""
                // With no listed size there is no percentage, so say how much has arrived.
                val amount = percent ?: download.done.takeIf { it > 0 }?.let { ItchDownloads.size(it) }
                listOfNotNull("Downloading", amount).joinToString(" · ") + tail
            }
            ItchDownload.Step.EXTRACTING -> "Extracting files…" + (percent?.let { " · $it" } ?: "")
            ItchDownload.Step.FINISHING -> "Finishing…"
            ItchDownload.Step.OFFLINE -> "Waiting for the network"
            ItchDownload.Step.PAUSED -> "Paused" + (percent?.let { " · $it" } ?: "")
            ItchDownload.Step.FAILED -> download.message ?: "Download failed"
            ItchDownload.Step.DONE -> null
        }
    }
    if (install != null && !install.finished) return "Incomplete install"
    return null
}

@Composable
internal fun ItchGameDialog(
    model: LibraryViewModel,
    host: Host,
    itch: ItchModel,
    game: ItchGame,
    downloads: Map<String, ItchDownload>,
    installs: Map<String, ItchInstall>,
    close: () -> Unit,
    art: com.orion.emu.library.Game? = null,
) {
    val context = LocalContext.current
    val key = game.key
    val download = downloads[key]
    val install = installs[key]
    LaunchedEffect(game.id) { itch.look(game) }
    val look = itch.seen[game.id]
    var chosenUploadId by remember(game.id, look?.uploads) { mutableStateOf(look?.primary?.id) }
    val chosenUpload = look?.uploads?.firstOrNull { it.id == chosenUploadId } ?: look?.primary
    var pickingPackage by remember { mutableStateOf(false) }
    var base by remember { mutableStateOf(ItchDownloads.base(context)) }
    var placing by remember { mutableStateOf(false) }
    var browsing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var forced by remember(game.id) { mutableStateOf<List<ItchUpload>?>(null) }
    var forceNote by remember(game.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun force() {
        forceNote = "Reading…"
        scope.launch {
            try {
                val files = itch.allFiles(game)
                forceNote = if (files.isEmpty()) "itch.io offers no file of this game that can be downloaded here." else null
                forced = files.takeIf { it.isNotEmpty() }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                forceNote = e.message ?: "itch.io did not answer"
            }
        }
    }

    val card = install?.takeIf { it.finished }?.let { done ->
        val folder = File(done.path).canonicalPath + File.separator
        model.games?.firstOrNull { it.program?.canonicalPath?.startsWith(folder) == true }
    }
    val running = download?.running == true

    GlassDialog(game.title, close) {
        StoreBanner(art, listOfNotNull(game.image.takeIf { it.isNotBlank() }), game.title)
        if (running || download?.step == ItchDownload.Step.FAILED || download?.step == ItchDownload.Step.PAUSED || (install != null && !install.finished)) {
            itchState(download, install, short = false)?.let {
                Text(
                    it,
                    Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    color = if (download?.step == ItchDownload.Step.FAILED) Danger else Ink,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (running && download != null) {
                Spacer(Modifier.height(6.dp))
                StoreBar(download.progress, Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), Color(0x33FFFFFF))
                if (download.total > 0) {
                    Text(
                        "${ItchDownloads.size(download.done)} of ${ItchDownloads.size(download.total)}",
                        Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        color = InkFaint,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            forceNote?.let { Text(it, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = InkSoft, style = MaterialTheme.typography.bodySmall) }
            Spacer(Modifier.height(12.dp))
            val failed = download?.step == ItchDownload.Step.FAILED
            // nothing was fetched because there is no Windows package: Force download is the way on, not another try
            val nonePackaged = failed && install == null && itch.account != null &&
                (game.id in itch.unanswered || download?.message?.contains("no supported Windows") == true)
            ButtonRow {
                GlassButton("Close", onClick = close)
                if (running) GlassButton("Pause") { ItchDownloads.pause(key) }
                else if (nonePackaged) AccentButton("Force download", icon = Icons.Download) { force() }
                else AccentButton(if (failed) "Try again" else "Resume", icon = Icons.Download) {
                    ItchDownloads.clear(key)
                    // a fetch already begun keeps its own file, which may be one Force download picked
                    ItchDownloads.start(context, game, if (install != null) null else chosenUpload?.id)
                }
            }
            if (failed && !nonePackaged && itch.account != null) {
                Spacer(Modifier.height(4.dp))
                SettingRow("Choose another file", icon = Icons.Package, onClick = { force() })
            }
            if (!running && install != null) {
                Spacer(Modifier.height(4.dp))
                SettingRow("Delete what was fetched", icon = Icons.Trash, onClick = { removing = true })
            }
        } else if (install?.finished == true) {
            Text("Installed", Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = InkSoft, style = MaterialTheme.typography.bodyMedium)
            if (install.program == null) {
                val exes by produceState<List<String>?>(null, install.path) {
                    value = withContext(Dispatchers.IO) { ItchDownloads.executables(install) }
                }
                var picking by remember(install.path) { mutableStateOf(true) }
                SettingRow("Choose game exe", detail = "The game is added to the library once you pick one.", icon = Icons.Play, onClick = { picking = true })
                val list = exes
                if (picking && list != null) {
                    ChoiceDialog("Choose game exe", list.map { it to it }, null, { picking = false }) { picked ->
                        picking = false
                        ItchDownloads.choose(context, key, picked) { model.refresh() }
                    }
                }
            }
            if (card != null) {
                SettingRow("Open in the library", icon = Icons.Play, onClick = {
                    close()
                    model.open(Screen.GamePage(card.id))
                })
            }
            val used by produceState<Long?>(null, install.path) {
                value = withContext(Dispatchers.IO) { runCatching { File(install.path).walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrNull() }
            }
            used?.let { SettingRow("Space used", value = ItchDownloads.size(it), icon = Icons.Disk, trailing = {}) }
            SettingRow("Uninstall", icon = Icons.Trash, onClick = { removing = true })
            Spacer(Modifier.height(10.dp))
            ButtonRow { GlassButton("Close", onClick = close) }
        } else {
            val missing = missingLink()
            if (missing != null) OfflineNotice("Installing needs the internet.", Modifier.padding(bottom = 6.dp))
            if (itch.account == null) {
                OfflineNotice("Sign in on the itch.io page to download.", Modifier.padding(bottom = 6.dp))
            }
            val unknown = if (game.id in itch.looking) "Reading…" else if (game.id in itch.unanswered || missing != null) "Not known yet" else "…"
            SettingRow(
                "Download",
                value = chosenUpload?.size?.takeIf { it > 0 }?.let { ItchDownloads.size(it) } ?: unknown,
                icon = Icons.Download,
                trailing = {},
            )
            if ((look?.uploads?.size ?: 0) > 1) {
                SettingRow(
                    "Package",
                    value = chosenUpload?.name.orEmpty(),
                    icon = Icons.Package,
                    onClick = { pickingPackage = true },
                )
            } else if (chosenUpload != null) {
                SettingRow("Package", value = chosenUpload.name, icon = Icons.Package, trailing = {})
            }
            SettingRow("Install to", value = itchPlaceName(context, base), icon = Icons.Folder, onClick = { placing = true })
            // no Windows package to offer: Force download takes Install's place
            val nonePackaged = game.id in itch.unanswered && itch.account != null && missing == null
            forceNote?.let { Text(it, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = InkSoft, style = MaterialTheme.typography.bodySmall) }
            Spacer(Modifier.height(10.dp))
            ButtonRow {
                GlassButton("Cancel", onClick = close)
                if (nonePackaged) {
                    AccentButton("Force download", icon = Icons.Download) { force() }
                } else {
                    AccentButton("Install", icon = Icons.Download, enabled = missing == null && itch.account != null) {
                        ItchDownloads.clear(key)
                        ItchDownloads.start(context, game, chosenUpload?.id)
                    }
                }
            }
        }
    }

    if (pickingPackage && look != null) {
        ChoiceDialog(
            "Choose package",
            look.uploads.map { it.id to "${it.name}${if (it.size > 0) " (${ItchDownloads.size(it.size)})" else ""}" },
            chosenUpload?.id,
            { pickingPackage = false },
        ) { picked ->
            chosenUploadId = picked
            pickingPackage = false
        }
    }

    forced?.let { files ->
        ChoiceDialog(
            "Force download",
            files.map { it.id to "${it.name}${if (it.size > 0) " (${ItchDownloads.size(it.size)})" else ""}" },
            null,
            { forced = null },
        ) { picked ->
            forced = null
            ItchDownloads.clear(key)
            ItchDownloads.start(context, game, picked)
        }
    }

    if (placing) {
        val options = (itchPlaces(context) + base).distinct()
        ChoiceDialog(
            "Install to",
            options.map { it to itchPlaceName(context, it) } + (ITCH_CHOOSE to "Choose a folder…"),
            base,
            { placing = false },
            detail = {
                if (it == null) "Private to Orion, and removed with it"
                else if (it == ITCH_CHOOSE) null
                else StorageVolumes.placeLabel(context, File(it))
            },
        ) { picked ->
            placing = false
            val needsAccess = picked != null && picked != ITCH_CHOOSE && "/Android/data/${context.packageName}/files" !in picked
            if (needsAccess && !model.fileAccess) host.requestFileAccess()
            else if (picked == ITCH_CHOOSE) browsing = true
            else {
                base = picked
                ItchDownloads.setBase(context, picked)
            }
        }
    }

    if (browsing) {
        FolderDialog(base, { browsing = false }) {
            base = it
            ItchDownloads.setBase(context, it)
            browsing = false
        }
    }

    if (removing) {
        GlassDialog(if (install?.finished == true) "Uninstall ${game.title}?" else "Delete what was fetched?", { removing = false }) {
            Text(
                if (install?.finished == true) "Its files are deleted from the phone for good, and its card leaves the library. Saves kept inside containers stay."
                else "The files fetched so far are deleted from the phone.",
                Modifier.padding(horizontal = 4.dp),
                color = InkSoft,
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(16.dp))
            ButtonRow {
                GlassButton("Cancel", onClick = { removing = false })
                GlassButton(if (install?.finished == true) "Uninstall" else "Delete", tint = Danger) {
                    removing = false
                    close()
                    ItchDownloads.uninstall(context, key) { model.refresh() }
                }
            }
        }
    }
}
