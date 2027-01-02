package com.orion.emu.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import android.util.LruCache
import com.orion.emu.library.StorageVolumes
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import com.orion.emu.epic.EpicAuth
import com.orion.emu.epic.EpicCatalog
import com.orion.emu.epic.EpicDownload
import com.orion.emu.library.LibraryShow
import com.orion.emu.epic.EpicDownloads
import com.orion.emu.epic.EpicInstall
import com.orion.emu.epic.EpicItem
import com.orion.emu.library.ArtFinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

/** Epic: signing in, and the games the account owns. */
@Composable
fun EpicScreen(model: LibraryViewModel, host: Host) {
    val epic: EpicModel = viewModel()
    // what was read or signed in here shows up among the library's games
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { model.refresh() } }
    LaunchedEffect(epic.message) {
        epic.message?.let {
            model.message = it
            epic.message = null
        }
    }
    val missing = missingLink()
    OnReconnect { if (epic.account != null && epic.games.isNullOrEmpty()) epic.refresh() }
    val context = LocalContext.current
    val downloads by EpicDownloads.state.collectAsState()
    val installs by EpicDownloads.installs(context).collectAsState()
    // a game that has just been put on the phone has its card at once
    val finished = downloads.values.count { it.step == EpicDownload.Step.DONE }
    LaunchedEffect(finished) { if (finished > 0) model.refresh() }
    // an installed game that is behind Epic's newest build says so
    LaunchedEffect(epic.games, installs.size) { epic.checkUpdates(installs) }

    var leaving by remember { mutableStateOf(false) }
    var browserOpen by remember { mutableStateOf(false) }

    val screen = LocalScreenful.current
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    val page = PaddingValues(
        start = safe.calculateStartPadding(direction) + screen.gutter, end = safe.calculateEndPadding(direction) + screen.gutter,
        top = safe.calculateTopPadding() + 10.dp, bottom = safe.calculateBottomPadding() + 16.dp,
    )
    val wide = Modifier.widthIn(max = 620.dp)
    val account = epic.account

    Box(Modifier.fillMaxSize()) {
        PinnedPage(page, scrolled = { false }, header = {
            ScreenTitle("Epic Games", modifier = if (account == null) wide else Modifier, onBack = { model.back() }, mark = Icons.Epic.takeIf { account != null })
        }) { inner ->
            if (account == null) LazyColumn(Modifier.fillMaxSize(), contentPadding = inner, horizontalAlignment = Alignment.CenterHorizontally) {
                item {
                    Column(wide, horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Epic, null, Modifier.padding(top = 8.dp, bottom = 18.dp).size(if (screen.shallow) 48.dp else 76.dp), tint = Ink)
                        if (missing != null) {
                            OfflineCard(missing, "Signing in to Epic needs the internet.")
                            Spacer(Modifier.height(10.dp))
                        }
                        if (epic.reading != null) Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = Amber, strokeWidth = 2.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(epic.reading.orEmpty(), color = InkSoft, style = MaterialTheme.typography.bodyMedium)
                        }
                        SettingsGroup("Sign in") {
                            SettingRow("With Epic's sign-in page", detail = "Opens Epic's own page. Orion never sees your password.", icon = Icons.Key, onClick = { epic.signingIn = true })
                            SettingRow("With your phone's browser", detail = "Use Chrome or your default browser if Epic's in-app page gives an error, then paste the code it shows.", icon = Icons.Globe, onClick = { browserOpen = true })
                        }
                        Spacer(Modifier.height(10.dp))
                        EpicNote(
                            "Orion keeps only Epic's sign-in token, locked to this phone, never your password. Orion is not made or endorsed by Epic.",
                        )
                    }
                }
            } else AccountBody(
                inner, wide, "Epic Games", account, epic.games?.size, installs.values.count { it.finished }, epic.reading,
                downloads.values.filter { it.running || it.step == EpicDownload.Step.PAUSED || it.step == EpicDownload.Step.FAILED }.map { d ->
                    val item = epic.games?.firstOrNull { it.id == d.app }
                    AccountDownload(
                        d.app, d.name, epicState(d, installs[d.app], false).orEmpty(), d.progress, d.running, d.step == EpicDownload.Step.PAUSED, d.step == EpicDownload.Step.FAILED,
                        { EpicDownloads.pause(d.app) }, { item?.let { EpicDownloads.clear(d.app); EpicDownloads.start(context, it) } },
                        { EpicDownloads.uninstall(context, d.app) { model.refresh() } },
                    )
                },
                { model.showLibrary(LibraryShow.EPIC) }, { epic.refresh() }, { leaving = true },
            )
        }
        if (epic.signingIn) EpicSignIn(
            onCode = { epic.signedInWithCode(it) },
            onStep = {
                epic.signingIn = false
                epic.message = "Epic wants a step finished on epicgames.com first (${it.lowercase().replace('_', ' ')}). Do that in a browser, then sign in here."
            },
            onBrowser = {
                epic.signingIn = false
                browserOpen = true
            },
            onClose = { epic.signingIn = false },
        )
    }

    if (browserOpen) EpicBrowserSignInDialog(
        host = host,
        onCode = {
            browserOpen = false
            epic.signedInWithCode(it)
        },
        onStep = {
            browserOpen = false
            epic.message = "Epic wants a step finished on epicgames.com first (${it.lowercase().replace('_', ' ')}). Finish that in your browser, then paste the new code."
        },
        onDismiss = { browserOpen = false },
    )

    if (leaving) GlassDialog("Sign out of Epic?", { leaving = false }) {
        EpicNote("Orion forgets the sign-in and the list of your games.")
        Spacer(Modifier.height(16.dp))
        ButtonRow {
            GlassButton("Cancel", onClick = { leaving = false })
            AccentButton("Sign out") {
                leaving = false
                epic.signOut()
            }
        }
    }
}

@Composable
private fun EpicNote(text: String) {
    Text(text, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = InkFaint, style = MaterialTheme.typography.bodySmall)
}

/**
 * Epic's own sign-in page, over the screen. It ends on a redirect page whose text is a small JSON holding a one-time code; Orion reads
 * that text from that page only (nothing else is ever read) and never sees the password.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun EpicSignIn(onCode: (String) -> Unit, onStep: (String) -> Unit, onBrowser: () -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    var loading by remember { mutableStateOf(true) }
    var blockedCode by remember { mutableStateOf<Int?>(null) }
    Column(Modifier.fillMaxSize().background(if (LocalTheme.current.material3) MaterialTheme.colorScheme.surface else Color(0xFF101014)).padding(safe)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(Icons.Close, "Close the sign-in", onClick = onClose)
            Spacer(Modifier.width(12.dp))
            Text("Sign in to Epic Games", color = Ink, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (loading) CircularProgressIndicator(Modifier.size(20.dp), color = Amber, strokeWidth = 2.dp)
        }
        if (blockedCode != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).glass(RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Epic rejected the in-app page (HTTP ${blockedCode}). Use your phone's browser instead.",
                    Modifier.weight(1f),
                    color = InkSoft,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.width(10.dp))
                AccentButton("Open browser", onClick = onBrowser)
            }
        }
        AndroidView(
            modifier = Modifier.fillMaxWidth().weight(1f),
            factory = { context ->
                val frame = android.widget.FrameLayout(context)
                fun setup(webView: WebView) = webView.apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.setSupportMultipleWindows(true)
                    settings.javaScriptCanOpenWindowsAutomatically = true
                    // the page is moved and zoomed by the fingers on it, whatever the screen beneath does with a drag
                    setOnTouchListener { view, event ->
                        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) view.parent?.requestDisallowInterceptTouchEvent(true)
                        false
                    }
                    settings.setSupportZoom(true)
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                }
                val main = setup(WebView(context))
                main.webViewClient = object : WebViewClient() {
                    private var done = false
                    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                        loading = true
                    }
                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                        val code = errorResponse.statusCode
                        val path = request.url.path.orEmpty()
                        if (request.url.host?.endsWith("epicgames.com") == true && (code == 403 || code >= 500) && (request.isForMainFrame || path.startsWith("/id/api/auth"))) {
                            Log.w("EpicSignIn", "Epic web error $code on $path")
                            blockedCode = code
                        }
                    }
                    override fun onPageFinished(view: WebView, url: String) {
                        loading = false
                        if (done || !EpicAuth.isRedirectPage(url)) return
                        view.evaluateJavascript("document.body ? document.body.innerText : ''") { quoted ->
                            // the script's answer is a JSON string literal
                            val text = runCatching { JSONArray("[" + quoted + "]").getString(0) }.getOrNull().orEmpty()
                            when (val page = EpicAuth.page(text)) {
                                is EpicAuth.Page.Code -> if (!done) { done = true; onCode(page.code) }
                                is EpicAuth.Page.Corrective -> if (!done) { done = true; onStep(page.action) }
                                EpicAuth.Page.Other -> Unit
                            }
                        }
                    }
                }
                main.webChromeClient = object : WebChromeClient() {
                    override fun onCreateWindow(view: WebView, dialog: Boolean, userGesture: Boolean, resultMsg: android.os.Message): Boolean {
                        val popup = setup(WebView(context))
                        popup.webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean = request.url.scheme?.lowercase() != "https"
                        }
                        popup.webChromeClient = object : WebChromeClient() {
                            override fun onCloseWindow(window: WebView) {
                                frame.removeView(window)
                                window.destroy()
                            }
                        }
                        frame.addView(popup)
                        (resultMsg.obj as WebView.WebViewTransport).webView = popup
                        resultMsg.sendToTarget()
                        return true
                    }
                }
                frame.tag = true
                frame.addView(main)
                // wait until cookies finish clearing so removeAllCookies never deletes session cookies mid-load
                CookieManager.getInstance().removeAllCookies {
                    CookieManager.getInstance().flush()
                    if (frame.tag == true) main.loadUrl(EpicAuth.loginUrl)
                }
                frame
            },
            onRelease = {
                it.tag = false
                for (i in 0 until it.childCount) (it.getChildAt(i) as? WebView)?.destroy()
            },
        )
    }
}

@Composable
private fun EpicBrowserSignInDialog(host: Host, onCode: (String) -> Unit, onStep: (String) -> Unit, onDismiss: () -> Unit) {
    var pasted by remember { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    val submit = {
        when (val parsed = EpicAuth.parseInput(pasted)) {
            is EpicAuth.Page.Code -> onCode(parsed.code)
            is EpicAuth.Page.Corrective -> onStep(parsed.action)
            EpicAuth.Page.Other -> invalid = true
        }
    }
    GlassDialog("Sign in with your browser", onDismiss) {
        SettingsGroup(null) {
            SettingRow(
                "1. Open Epic's sign-in page",
                detail = "Sign in there until Epic shows JSON with authorizationCode.",
                icon = Icons.Globe,
                onClick = {
                    runCatching { host.activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(EpicAuth.loginUrl))) }
                },
            )
        }
        Spacer(Modifier.height(10.dp))
        EpicNote("2. Copy the code or the whole JSON text from that page and paste it below:")
        Spacer(Modifier.height(6.dp))
        GlassField(pasted, { pasted = it; invalid = false }, "Paste code or JSON", icon = Icons.Key, onDone = submit)
        if (invalid) {
            Spacer(Modifier.height(6.dp))
            Text("No valid authorizationCode found in that text.", Modifier.padding(horizontal = 8.dp), color = Danger, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(16.dp))
        ButtonRow {
            GlassButton("Cancel", onClick = onDismiss)
            AccentButton("Sign in", enabled = pasted.isNotBlank(), onClick = submit)
        }
    }
}

@Composable
private fun EpicTile(game: EpicItem, download: EpicDownload?, install: EpicInstall?, behind: Boolean, modifier: Modifier, open: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.pressable(onClick = open)) {
        Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f).shadow(12.dp, shape).clip(shape)) {
            Cover(game, Modifier.fillMaxSize())
            if (download?.running == true) EpicBar(download, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp), Color(0x99000000))
            Box(Modifier.matchParentSize().glassEdge(shape))
        }
        Text(game.title ?: game.id, Modifier.padding(start = 4.dp, top = 8.dp, end = 4.dp), color = Ink, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val line = if (behind && install?.finished == true && download?.running != true) "Update available" else epicState(download, install, short = true)
        if (line != null) Text(
            line, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = when {
                download?.step == EpicDownload.Step.FAILED -> Danger
                download?.running == true || install?.finished == true || behind -> Amber
                else -> InkSoft
            },
        )
    }
}

@Composable
private fun EpicBar(download: EpicDownload, modifier: Modifier, track: Color) {
    val at = download.progress
    if (at != null) LinearProgressIndicator({ at }, modifier, color = Amber, trackColor = track, gapSize = 0.dp, drawStopIndicator = {})
    else LinearProgressIndicator(modifier, color = Amber, trackColor = track)
}

/** What a game's download or install says in a few words; null when there is nothing to say. */
internal fun epicState(download: EpicDownload?, install: EpicInstall?, short: Boolean = false): String? {
    val percent = download?.progress?.let { " ${(it * 100).toInt()} %" }.orEmpty()
    return when {
        download?.step == EpicDownload.Step.WAITING -> if (download.resumed) "Resuming where it stopped" else "Waiting its turn"
        download?.step == EpicDownload.Step.PLANNING -> "Asking Epic"
        download?.step == EpicDownload.Step.OFFLINE -> "Waiting for the network"
        download?.step == EpicDownload.Step.CHECKING -> (if (short) "Checking" else "Checking files") + (download.progress?.let { " ${(it * 100).toInt()} %" }.orEmpty())
        download?.step == EpicDownload.Step.DOWNLOADING -> {
            val moving = download.speed > 0
            val first = if (short) percent.trim().ifEmpty { "Starting" } else "Downloading" + percent.ifEmpty { " …" }
            first + (if (moving && !short) " · ${EpicDownloads.speed(download.speed)}" else "") +
                (if (moving && download.secondsLeft > 0) " · ${com.orion.emu.steam.SteamDownloads.timeLeft(download.secondsLeft, short)}" else "")
        }
        download?.step == EpicDownload.Step.FINISHING -> "Finishing"
        download?.step == EpicDownload.Step.FAILED -> if (short) "Failed" else download.message ?: "The download failed"
        download?.step == EpicDownload.Step.PAUSED -> "Paused$percent"
        download?.step == EpicDownload.Step.DONE && !short && download.message != null -> download.message
        install?.finished == true -> "Installed"
        install != null -> "Paused"
        else -> null
    }
}

private const val CHOOSE = "?"

/** The places a new game can go: Orion's own storage, the phone's, and any SD card or USB drive. */
private fun places(context: android.content.Context): List<String?> = StorageVolumes.storePlaces(context, "Epic")

private fun placeName(context: android.content.Context, path: String?): String = StorageVolumes.storePlaceName(context, path, "Epic", CHOOSE)

/** One Epic game: install it, watch it come, open it in the library, take it off the phone. */
@Composable
internal fun EpicGameDialog(
    model: LibraryViewModel, host: Host, epic: EpicModel, game: EpicItem, downloads: Map<String, EpicDownload>, installs: Map<String, EpicInstall>, close: () -> Unit, art: com.orion.emu.library.Game? = null,
) {
    val context = LocalContext.current
    val download = downloads[game.id]
    val install = installs[game.id]
    // what Epic says about the game now: its newest build and its sizes
    LaunchedEffect(game.id) { epic.look(game) }
    val look = epic.seen[game.id]
    val dlcs by produceState(emptyList<EpicItem>(), game.id) { value = epic.dlcOf(game) }
    var extras by remember { mutableStateOf(false) }
    val behind = install?.finished == true && look != null && look.build != install.build
    var base by remember { mutableStateOf(EpicDownloads.base(context)) }
    var placing by remember { mutableStateOf(false) }
    var browsing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val card = install?.takeIf { it.finished }?.let { done ->
        val folder = File(done.path).canonicalPath + File.separator
        model.games?.firstOrNull { it.program?.canonicalPath?.startsWith(folder) == true }
    }
    val running = download?.running == true
    GlassDialog(game.title ?: game.id, close) {
        StoreBanner(art, listOfNotNull(game.wide, game.tall), game.title ?: game.id)
        if (running || download?.step == EpicDownload.Step.FAILED || download?.step == EpicDownload.Step.PAUSED || (install != null && !install.finished)) {
            epicState(download, install)?.let {
                Text(it, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = if (download?.step == EpicDownload.Step.FAILED) Danger else Ink, style = MaterialTheme.typography.bodyMedium)
            }
            if (running && download != null) {
                Spacer(Modifier.height(6.dp))
                EpicBar(download, Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), Color(0x33FFFFFF))
                if (download.total > 0) Text(
                    "${EpicDownloads.size(download.done)} of ${EpicDownloads.size(download.total)}", Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    color = InkFaint, style = MaterialTheme.typography.bodySmall,
                )
            }
            Spacer(Modifier.height(12.dp))
            ButtonRow {
                if (running) GlassButton("Pause") { EpicDownloads.pause(game.id) }
                else AccentButton(if (install != null) "Resume" else "Try again", icon = Icons.Download) {
                    EpicDownloads.clear(game.id)
                    EpicDownloads.start(context, game)
                }
                GlassButton("Close", onClick = close)
            }
            if (!running && install != null) {
                Spacer(Modifier.height(4.dp))
                SettingRow("Delete what was fetched", icon = Icons.Trash, onClick = { removing = true })
            }
        } else if (install?.finished == true) {
            Text(
                "Installed" + install.build.takeIf { it.isNotBlank() }?.let { " · version ${it.take(40)}" }.orEmpty(),
                Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = InkSoft, style = MaterialTheme.typography.bodyMedium,
            )
            install.antiCheat?.let {
                Text(
                    "This game carries $it. Orion cannot run online anti-cheat, so online play may not start.",
                    Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = Danger, style = MaterialTheme.typography.bodySmall,
                )
            }
            if (card != null) SettingRow("Open in the library", icon = Icons.Play, onClick = {
                close()
                model.open(Screen.GamePage(card.id))
            })
            val offline = missingLink() != null
            if (behind) SettingRow(
                "Update", icon = Icons.Sync, detail = "A newer build is on Epic: ${look!!.build.take(24)}",
                onClick = if (missingLink() != null) null else ({
                    EpicDownloads.clear(game.id)
                    EpicDownloads.start(context, game, verify = true)
                }),
            )
            val used by produceState<Long?>(null, install.path) {
                value = withContext(Dispatchers.IO) { runCatching { File(install.path).walkTopDown().filter { it.isFile }.sumOf { it.length() } }.getOrNull() }
            }
            used?.let { SettingRow("Space used", value = EpicDownloads.size(it), icon = Icons.Disk, trailing = {}) }
            look?.takeIf { !behind }?.let { SettingRow("Newest build", value = "You have it", icon = Icons.Check, trailing = {}) }
            if (dlcs.isNotEmpty()) {
                val got = dlcs.count { installs[it.id]?.finished == true }
                SettingRow("Extra content", value = "$got of ${dlcs.size} installed", icon = Icons.Package, onClick = { extras = true })
            }
            SettingRow(
                "Update or repair", icon = Icons.Sync, detail = if (offline) "Needs the internet" else "Checks every file against Epic's list and fetches only what changed or is damaged",
                onClick = if (offline) null else ({
                    EpicDownloads.clear(game.id)
                    EpicDownloads.start(context, game, verify = true)
                }),
            )
            SettingRow("Uninstall", icon = Icons.Trash, onClick = { removing = true })
            Spacer(Modifier.height(10.dp))
            ButtonRow { GlassButton("Close", onClick = close) }
        } else {
            val missing = missingLink()
            if (missing != null) OfflineNotice("Installing needs the internet.", Modifier.padding(bottom = 6.dp))
            if (missing == null && remember { context.getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered }) Text(
                "You are on mobile data or a metered network. A game can be many gigabytes.",
                Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = Danger, style = MaterialTheme.typography.bodySmall,
            )
            val reading = game.id in epic.looking
            val unknown = if (reading) "Reading…" else if (game.id in epic.unanswered || missing != null) "Not known yet" else "…"
            SettingRow("Download", value = look?.let { EpicDownloads.size(it.download) } ?: unknown, icon = Icons.Download, trailing = {})
            SettingRow("Space needed", value = look?.let { EpicDownloads.size(it.disk) } ?: unknown, icon = Icons.Disk, trailing = {})
            look?.let { SettingRow("Version", value = it.build.take(24), icon = Icons.Fork, trailing = {}) }
            if (dlcs.isNotEmpty()) SettingRow("Extra content", value = "${dlcs.size} owned", detail = "Install the game first, then add it here", icon = Icons.Package, trailing = {})
            SettingRow("Install to", value = placeName(context, base), icon = Icons.Folder, onClick = { placing = true })
            Text(
                "Orion reads the game's files from Epic and puts them on the phone. The game's own installer is not used.",
                Modifier.padding(horizontal = 8.dp, vertical = 6.dp), color = InkFaint, style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(10.dp))
            ButtonRow {
                GlassButton("Cancel", onClick = close)
                AccentButton("Install", icon = Icons.Download, enabled = missing == null) {
                    EpicDownloads.clear(game.id)
                    EpicDownloads.start(context, game)
                }
            }
        }
    }

    if (extras && install != null) EpicExtrasDialog(epic, game, dlcs, downloads, installs, install.path) { extras = false }
    if (placing) {
        val options = (places(context) + base).distinct()
        ChoiceDialog(
            "Install to", options.map { it to placeName(context, it) } + (CHOOSE to "Choose a folder…"), base, { placing = false },
            detail = { if (it == null) "Private to Orion, and removed with it" else if (it == CHOOSE) null else StorageVolumes.placeLabel(context, java.io.File(it)) },
        ) { picked ->
            placing = false
            val needsAccess = picked != null && picked != CHOOSE && "/Android/data/${context.packageName}/files" !in picked
            if (needsAccess && !model.fileAccess) host.requestFileAccess()
            else if (picked == CHOOSE) browsing = true
            else {
                base = picked
                EpicDownloads.setBase(context, picked)
            }
        }
    }
    if (browsing) FolderDialog(base, { browsing = false }) {
        base = it
        EpicDownloads.setBase(context, it)
        browsing = false
    }
    if (removing) GlassDialog(if (install?.finished == true) "Uninstall ${game.title ?: game.id}?" else "Delete what was fetched?", { removing = false }) {
        EpicNote(
            if (install?.finished == true) "Its files are deleted from the phone for good, and its card leaves the library. Saves kept inside containers stay."
            else "The files fetched so far are deleted from the phone.",
        )
        Spacer(Modifier.height(16.dp))
        ButtonRow {
            GlassButton("Cancel", onClick = { removing = false })
            GlassButton(if (install?.finished == true) "Uninstall" else "Delete", tint = Danger) {
                removing = false
                close()
                EpicDownloads.uninstall(context, game.id) { model.refresh() }
            }
        }
    }
}

/** A game's cover, kept in the cache; the first picture that can be had of those Epic gives. */
@Composable
private fun Cover(game: EpicItem, modifier: Modifier) {
    val context = LocalContext.current
    val urls = EpicCatalog.coverUrls(game)
    // the cache is shared with the other stores, so the key says whose it is
    val key = "epic-" + game.id
    val picture by produceState<Bitmap?>(covers.get(key), key) {
        value = covers.get(key) ?: withContext(Dispatchers.IO) {
            val file = File(File(context.cacheDir, "epic-art").apply { mkdirs() }, "$key.jpg")
            if (!file.isFile && urls.isNotEmpty()) runCatching { ArtFinder.download(urls, file) }
            if (file.isFile) decode(file, 600)?.also { covers.put(key, it) } else null
        }
    }
    Box(modifier.background(SurfaceInk.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
        if (picture == null) Icon(Icons.Epic, null, Modifier.size(28.dp), tint = InkFaint)
        picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

/** The extra content (DLC) the account owns for a game: each can be put in the game's folder, or its files checked again. */
@Composable
private fun EpicExtrasDialog(
    epic: EpicModel, game: EpicItem, dlcs: List<EpicItem>, downloads: Map<String, EpicDownload>, installs: Map<String, EpicInstall>, folder: String, close: () -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(dlcs) { dlcs.forEach { epic.look(it) } }
    GlassDialog("Extra content", close) {
        Text(game.title ?: game.id, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), color = InkSoft, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(6.dp))
        dlcs.forEach { dlc ->
            val download = downloads[dlc.id]
            val done = installs[dlc.id]?.finished == true
            val size = epic.seen[dlc.id]?.let { EpicDownloads.size(it.download) }
            val state = when {
                download?.running == true -> download.progress?.let { "Downloading ${(it * 100).toInt()} %" } ?: "Asking Epic"
                download?.step == EpicDownload.Step.FAILED -> "Failed"
                done -> "Installed"
                else -> size ?: "Install"
            }
            SettingRow(
                dlc.title ?: dlc.id, value = state, icon = if (done) Icons.Check else Icons.Package,
                detail = if (download?.step == EpicDownload.Step.FAILED) download.message else if (done) (download?.message ?: "Tap to check its files again") else null,
                onClick = if (download?.running == true || missingLink() != null) null else ({
                    EpicDownloads.clear(dlc.id)
                    EpicDownloads.start(context, dlc, verify = done, into = folder)
                }),
            )
        }
        Spacer(Modifier.height(10.dp))
        ButtonRow { GlassButton("Close", onClick = close) }
    }
}
