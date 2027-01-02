package com.orion.emu.ui

import android.view.KeyEvent
import kotlinx.coroutines.delay
import androidx.compose.foundation.horizontalScroll
import android.text.format.Formatter
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import com.orion.emu.contents.BundledTurnip
import com.orion.emu.library.PackageDownloads
import com.orion.emu.library.Chip
import com.orion.emu.library.ChipMaker
import com.orion.emu.library.DriverSource
import com.orion.emu.library.PackageSource
import com.orion.emu.library.PackageTask
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import com.orion.emu.i18n.counted
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.orion.emu.contents.ContentProfile
import com.orion.emu.library.Packages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DRIVERS = "GPU drivers"

private fun note(profile: ContentProfile) = "${profile.type} · version code ${profile.verCode}"

/** Lists long enough to want a search. */
private const val SEARCHED = 12

/** Wine, the Direct3D translators, the processor emulators and the graphics drivers: what is there and what can be added. */
@Composable
fun ComponentsScreen(model: LibraryViewModel, host: Host) {
    val tabs = remember { Packages.Kind.entries.map { it.title } + DRIVERS }
    var chosen by rememberSaveable { mutableIntStateOf(0) }
    val kind = Packages.Kind.entries.getOrNull(chosen)
    var shown by remember { mutableStateOf<ContentProfile?>(null) }
    var removing by remember { mutableStateOf<ContentProfile?>(null) }
    var removingDriver by remember { mutableStateOf<Packages.Driver?>(null) }

    var choosingSource by remember { mutableStateOf(false) }
    var typingAddress by remember { mutableStateOf(false) }
    var asked by remember { mutableStateOf<String?>(null) }
    var term by rememberSaveable { mutableStateOf("") }
    val tasks by PackageDownloads.state.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(Unit) { model.lookForPackages() }
    LaunchedEffect(kind) { if (kind == null) model.lookForDrivers() }
    val missing = missingLink()
    OnReconnect {
        if (kind == null) { if (model.driverOffers == null) model.lookForDrivers(again = true) }
        else if (model.offers == null) model.lookForPackages(again = true)
    }
    var choosingDrivers by remember { mutableStateOf(false) }
    val listing by produceState<Packages.Listing?>(null, kind, model.offers, model.packageRevision) {
        value = if (kind == null) null else withContext(Dispatchers.IO) { model.packages.listing(kind, model.offers) }
    }
    val graphics by produceState<Packages.Graphics?>(null, kind, model.packageRevision) {
        if (kind == null) value = withContext(Dispatchers.IO) { model.packages.graphics() }
    }

    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val screen = LocalScreenful.current
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    val page = PaddingValues(
        start = safe.calculateStartPadding(direction) + screen.gutter, end = safe.calculateEndPadding(direction) + screen.gutter,
        top = safe.calculateTopPadding() + 10.dp, bottom = safe.calculateBottomPadding() + 16.dp,
    )
    val wide = Modifier.widthIn(max = 620.dp)

    // what is added, or on its way, goes in above: a list resting at the top shows it instead of holding on to its old first row
    val added = if (kind != null) listing?.installed?.size ?: 0 else graphics?.installed?.size ?: 0
    val onTheWay = tasks.values.count { if (kind != null) it.offer.type in kind.types else it.driver }
    val resting = remember(added, onTheWay) { Snapshot.withoutReadObservation { !list.canScrollBackward } }
    LaunchedEffect(added, onTheWay) { if (resting) list.scrollToItem(0) }

    val turn = { by: Int ->
        val next = (chosen + by).coerceIn(0, tabs.lastIndex)
        if (next != chosen) {
            chosen = next
            term = ""
            scope.launch { list.scrollToItem(0) }
        }
    }
    PadButton(KeyEvent.KEYCODE_BUTTON_L1, "Kinds") { turn(-1) }
    PadButton(KeyEvent.KEYCODE_BUTTON_R1) { turn(1) }
    val pad = LocalPadScope.current
    LaunchedEffect(chosen) {
        if (Pad.active) {
            delay(250)
            pad?.memory?.value = null
            pad?.back = null
            pad?.enter()
        }
    }

    PinnedPage(
        page, scrolled = { list.canScrollBackward },
        header = {
            ScreenTitle("Components", if (screen.shallow) null else "What Orion brings and what you add", wide, onBack = { model.back() })
            Box(wide.fillMaxWidth().glass(CircleShape).padding(3.dp).clip(CircleShape)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    tabs.forEachIndexed { index, title ->
                        Box(
                            Modifier.padStart(index == chosen).pressable(role = Role.Tab) {
                                chosen = index
                                term = ""
                                scope.launch { list.scrollToItem(0) }
                            }.clip(CircleShape).background(if (index == chosen) Color(0x33FFFFFF) else Color.Transparent)
                                .heightIn(min = 34.dp).padding(horizontal = 15.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(title, color = if (index == chosen) Ink else InkSoft, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
                    }
                }
            }
        },
    ) { inner ->
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = inner, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (kind != null) {
                val found = listing
                if (found == null) item { Waiting() } else {
                    if (missing != null) item(key = "offline") { OfflineCard(missing, NEEDS_INTERNET, wide) }
                    // what is on its way stays in sight, whichever list it came from
                    val coming = tasks.values.filter { it.offer.type in kind.types }
                    if (coming.isNotEmpty()) {
                        item(key = "coming") { Heading("Being added", wide) }
                        items(coming, key = { "task ${it.address}" }) { task ->
                            PackageCard(model, kind, task.offer, task, wide, onAsk = { asked = task.address })
                        }
                    }
                    if (found.installed.isNotEmpty()) item(key = "added") {
                        SettingsGroup("Added by you", wide.animateItem()) {
                            found.installed.forEach { profile ->
                                SettingRow(profile.verName, detail = facts(model, kind, profile), onClick = { shown = profile }, icon = Icons.Package, mark = markOf(profile.type), trailing = {
                                    RoundButton(Icons.Trash, "Remove ${profile.verName}", size = 34.dp) { removing = profile }
                                })
                            }
                        }
                    }
                    item(key = "from") {
                        SettingsGroup(null, wide.animateItem()) {
                            SettingRow("Download from", value = model.packageSource.title, icon = Icons.Globe, onClick = { choosingSource = true })
                            SettingRow("Add from a file", detail = "A .wcp package. Add only packages you trust.", icon = Icons.Open, onClick = { host.pickFile { model.readPackage(it) } })
                        }
                    }
                    val offered = found.offered.filter { it.remoteUrl !in tasks }
                    if (model.offers == null) item(key = "none") {
                        SettingsGroup(null, wide.animateItem()) {
                            if (model.lookingForPackages) SettingRow("Asking what there is…", icon = Icons.Globe, trailing = { Spinning() })
                            else SettingRow("The list could not be had", detail = if (missing != null) "It is asked for when you are back online" else "Tap to try again", icon = Icons.NoNetwork, onClick = { model.lookForPackages(again = true) })
                        }
                    } else if (offered.isEmpty()) item(key = "empty") {
                        SettingsGroup(null, wide.animateItem()) { SettingRow("This list has nothing more of this kind", icon = Icons.Globe) }
                    } else {
                        item(key = "to get") { Heading("To download · ${offered.size}", wide) }
                        if (offered.size > SEARCHED) item(key = "search") { GlassField(term, { term = it }, "Search", wide, icon = Icons.Search) }
                        val matching = if (offered.size > SEARCHED) offered.filter { it.verName.contains(term.trim(), ignoreCase = true) } else offered
                        items(matching, key = { it.remoteUrl }) { offer ->
                            PackageCard(model, kind, offer, null, wide, onAsk = {})
                        }
                    }
                }
            } else {
                val found = graphics
                if (found == null) item { Waiting() }
                else {
                    if (missing != null) item(key = "offline") { OfflineCard(missing, NEEDS_INTERNET, wide) }
                    item(key = "phone") { SettingsGroup("This phone", wide.animateItem()) { SettingRow(found.card, detail = "Graphics chip", icon = Icons.Card) } }
                    val coming = tasks.values.filter { it.driver }
                    if (coming.isNotEmpty()) {
                        item(key = "coming") { Heading("Being added", wide) }
                        items(coming, key = { "task ${it.address}" }) { task ->
                            DownloadCard(
                                null, Icons.Card, task.offer.verName, "", task, wide, onGet = { PackageDownloads.start(context, task.offer) },
                                onCancel = { model.cancelPackage(task.address) }, onAsk = {},
                            )
                        }
                    }
                    if (found.installed.isNotEmpty()) item(key = "added") {
                        SettingsGroup("Added by you", wide.animateItem()) {
                            found.installed.forEach { driver ->
                                SettingRow(driver.name, detail = driver.version, icon = Icons.Card, trailing = {
                                    RoundButton(Icons.Trash, "Remove ${driver.name}", size = 34.dp) { removingDriver = driver }
                                })
                            }
                        }
                    }
                    item(key = "from") {
                        SettingsGroup(null, wide.animateItem()) {
                            SettingRow("Download from", value = model.driverSource?.title.orEmpty(), icon = Icons.Globe, onClick = { choosingDrivers = true })
                            SettingRow("Add from a zip file", detail = "A driver packaged for libadrenotools. Add only drivers you trust.", icon = Icons.Open, onClick = { host.pickFile { model.addDriver(it) } })
                        }
                    }
                    item(key = "use") {
                        Text(
                            "An added driver is chosen in a game's or container's settings, under Driver. DXML always uses the phone's own. If games stop starting, choose System again.",
                            wide.fillMaxWidth().padding(horizontal = 16.dp), color = InkFaint, style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    val have = found.installed.mapNotNull { it.from }.toSet()
                    val offered = model.driverOffers?.filter { it.stamp !in have && it.address !in tasks }
                    if (offered == null) item(key = "none") {
                        SettingsGroup(null, wide.animateItem()) {
                            if (model.lookingForDrivers) SettingRow("Asking what there is…", icon = Icons.Globe, trailing = { Spinning() })
                            else SettingRow("The list could not be had", detail = if (missing != null) "It is asked for when you are back online" else "Tap to try again. GitHub answers only so many times an hour.", icon = Icons.NoNetwork, onClick = { model.lookForDrivers(again = true) })
                        }
                    } else if (offered.isEmpty()) item(key = "empty") {
                        SettingsGroup(null, wide.animateItem()) { SettingRow("This source has nothing more", icon = Icons.Globe) }
                    } else {
                        item(key = "to get") { Heading("To download · ${offered.size}", wide) }
                        if (offered.size > SEARCHED) item(key = "search") { GlassField(term, { term = it }, "Search", wide, icon = Icons.Search) }
                        val matching = if (offered.size > SEARCHED) offered.filter { it.name.contains(term.trim(), ignoreCase = true) } else offered
                        items(matching, key = { it.address }) { offer ->
                            val maker = model.driverSource?.maker
                            val fit = when {
                                maker == null -> null
                                maker != Chip.of(found.card).maker -> "for ${maker.title} chips"
                                !offer.suits -> "not made for your chip"
                                maker == ChipMaker.MALI -> "for your chip"
                                else -> null
                            }
                            val line = listOfNotNull(
                                Formatter.formatShortFileSize(context, offer.size).takeIf { offer.size > 0 }, offer.date.takeIf { it.isNotEmpty() },
                                fit, "test build".takeIf { offer.test },
                            ).joinToString(" · ")
                            DownloadCard(null, Icons.Card, offer.name, line, null, wide, onGet = { model.downloadDriver(offer) }, onCancel = {}, onAsk = {})
                        }
                    }
                }
            }
        }
    }

    shown?.let { profile ->
        GlassDialog(profile.verName, { shown = null }) { About(profile) }
    }
    removing?.let { profile ->
        // a Wine that containers still start with is not taken from under them
        val using = model.containers.filter { it.wine == com.orion.emu.contents.ContentsManager.getEntryName(profile) }
        if (using.isNotEmpty()) GlassDialog(
            "${profile.verName} is in use", { removing = null },
            actions = { ButtonRow { AccentButton("OK") { removing = null } } },
        ) {
            val names = using.joinToString(", ") { it.name }
            Text(
                if (using.size == 1) "The container $names runs on it. Give it another Wine first, in Containers, then remove this one."
                else "${using.size} containers ($names) run on it. Give them another Wine first, in Containers, then remove this one.",
                Modifier.padding(horizontal = 6.dp), color = InkSoft,
            )
        }
        else Confirm("Remove ${profile.verName}?", "Its files are deleted. Anything set to use it needs another choice.", "Remove", { removing = null }) { model.removePackage(profile) }
    }
    removingDriver?.let { driver ->
        Confirm("Remove ${driver.name}?", "Containers and games that use it go back to the built-in driver.", "Remove", { removingDriver = null }) { model.removeDriver(driver.id) }
    }
    model.unpacked?.let { waiting ->
        Question(waiting, { model.discardPackage() }) { model.installPackage() }
    }
    asked?.let { address ->
        val waiting = tasks[address]?.asking
        if (waiting != null) Question(waiting, { asked = null; model.cancelPackage(address) }, later = { asked = null }) {
            asked = null
            model.acceptPackage(address)
        }
    }
    if (choosingSource) GlassDialog("Download from", { choosingSource = false }) {
        // Orion's own list stands first; which one is chosen does not change
        PackageSource.entries.sortedByDescending { it == PackageSource.ORION }.forEach { source ->
            val own = source == PackageSource.OWN
            SettingRow(source.title, Modifier.padStart(source == model.packageSource), tag = if (source == PackageSource.ORION) "Official" else null, detail = if (own) model.packages.ownAddress.ifEmpty { source.about } else source.about, trailing = { Tick(source == model.packageSource) }, onClick = {
                choosingSource = false
                term = ""
                if (own) typingAddress = true else model.chooseSource(source)
            })
        }
    }
    if (choosingDrivers) GlassDialog("Download drivers from", { choosingDrivers = false }) {
        // those made for this phone's kind of chip come first; none is held back
        val mine = graphics?.let { Chip.of(it.card).maker }
        DriverSource.entries.sortedBy { it.maker != mine }.forEach { source ->
            SettingRow(source.title, Modifier.padStart(source == model.driverSource), detail = "${source.maker.title} · ${source.about}", trailing = { Tick(source == model.driverSource) }, onClick = {
                choosingDrivers = false
                term = ""
                model.chooseDriverSource(source)
            })
        }
    }
    if (typingAddress) TextDialog("Your own list", model.packages.ownAddress, "https://…/contents.json", "Use", { typingAddress = false }) { typed ->
        typingAddress = false
        if (typed.trim().startsWith("https://")) model.chooseSource(PackageSource.OWN, typed.trim())
        else model.message = "The address has to start with https://"
    }
}

/** The yes or no to a package that has been unpacked. */
@Composable
private fun Question(waiting: Packages.Unpacked, onNo: () -> Unit, later: () -> Unit = onNo, onYes: () -> Unit) {
    GlassDialog(
        "Add ${waiting.profile.type} ${waiting.profile.verName}?", later,
        actions = {
            ButtonRow {
                GlassButton("Don't add", onClick = onNo)
                AccentButton("Add", onClick = onYes)
            }
        },
    ) {
        About(waiting.profile)
        if (waiting.outside.isNotEmpty()) {
            Text(
                "This package also writes files that packages of its kind normally do not. Add it only if you trust where it came from:",
                Modifier.padding(start = 6.dp, end = 6.dp, top = 10.dp), color = Danger, style = MaterialTheme.typography.bodyMedium,
            )
            waiting.outside.forEach { Text(it, Modifier.padding(horizontal = 6.dp), color = InkSoft, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/** The mark of a version Orion brings, by the tab it is listed in and its name. */
private fun bundledMark(kind: Packages.Kind, name: String): Mark? = when (kind) {
    Packages.Kind.WINE -> wineMark(name)
    // the two lists of this tab are told apart by their versions
    Packages.Kind.BOX64 -> Mark.BOX64
    else -> markOf(kind.types.first())
}

/** What a package is, in one line. Reads files: only the installed ones need it. */
private fun facts(model: LibraryViewModel, kind: Packages.Kind, profile: ContentProfile): String =
    (listOfNotNull(profile.type.toString().takeIf { kind.types.size > 1 }) + model.packages.about(profile) + listOfNotNull(profile.variant)).joinToString(" · ")

@Composable
private fun Heading(text: String, modifier: Modifier) = Text(
    com.orion.emu.i18n.Tr.t(text).uppercase(), modifier.fillMaxWidth().padding(start = 16.dp, top = 6.dp), color = InkFaint,
    style = MaterialTheme.typography.labelMedium,
)

/** One package that can be had, or is on its way. */
@Composable
private fun PackageCard(model: LibraryViewModel, kind: Packages.Kind, offer: ContentProfile, task: PackageTask?, modifier: Modifier, onAsk: () -> Unit) {
    val address = offer.remoteUrl
    val size by produceState(0L, address) { value = withContext(Dispatchers.IO) { model.packages.size(address) } }
    val context = LocalContext.current
    val about = remember(offer) { facts(model, kind, offer) }
    val line = listOfNotNull(Formatter.formatShortFileSize(context, size).takeIf { size > 0 }, about.takeIf { it.isNotEmpty() }).joinToString(" · ")
    DownloadCard(markOf(offer.type), Icons.Cube, offer.verName, line, task, modifier, { model.downloadPackage(offer) }, { model.cancelPackage(address) }, onAsk)
}

/** Something to download: what it is, and how far it has come. */
@Composable
private fun DownloadCard(mark: Mark?, icon: ImageVector, title: String, line: String, task: PackageTask?, modifier: Modifier, onGet: () -> Unit, onCancel: () -> Unit, onAsk: () -> Unit) {
    val context = LocalContext.current
    Row(modifier.fillMaxWidth().glass(RoundedCornerShape(18.dp), LocalCard.current).padding(start = 12.dp, end = 12.dp, top = 11.dp, bottom = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        if (mark != null) MarkTile(mark, size = 40.dp) else IconTile(icon)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            // long package names break after a dash, not in the middle of a word
            Text(title.replace("-", "-​"), color = Ink, style = MaterialTheme.typography.bodyLarge)
            if (line.isNotEmpty()) Text(line, color = InkFaint, style = MaterialTheme.typography.bodySmall)
            if (task != null) {
                val state = when (task.step) {
                    PackageTask.Step.WAITING -> "Waiting its turn"
                    PackageTask.Step.DOWNLOADING -> if (task.total > 0) {
                        "${Formatter.formatShortFileSize(context, task.done)} of ${Formatter.formatShortFileSize(context, task.total)}" +
                            if (task.speed > 0) " · ${Formatter.formatShortFileSize(context, task.speed)}/s" else ""
                    } else "Downloading"
                    PackageTask.Step.UNPACKING -> "Unpacking"
                    PackageTask.Step.ASKING -> "Waiting for your yes"
                    PackageTask.Step.FAILED -> task.problem.orEmpty()
                }
                Text(state, Modifier.padding(top = 4.dp), color = if (task.step == PackageTask.Step.FAILED) Danger else Amber, style = MaterialTheme.typography.labelMedium)
                if (task.step == PackageTask.Step.DOWNLOADING && task.total > 0) LinearProgressIndicator(
                    progress = { task.done.toFloat() / task.total }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp), color = Amber, trackColor = Color(0x22FFFFFF),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        AnimatedContent(
            targetState = task?.step,
            transitionSpec = {
                (fadeIn(tween(150)) + scaleIn(initialScale = 0.86f, animationSpec = spring(0.8f, Spring.StiffnessMedium))) togetherWith
                    (fadeOut(tween(100)) + scaleOut(targetScale = 0.86f, animationSpec = tween(120)))
            },
            label = "package_action",
        ) { step ->
            when (step) {
                null -> GlassButton("Get", onClick = onGet)
                PackageTask.Step.WAITING, PackageTask.Step.DOWNLOADING -> RoundButton(Icons.Close, "Cancel $title", size = 34.dp, onClick = onCancel)
                PackageTask.Step.UNPACKING -> Spinning()
                PackageTask.Step.ASKING -> GlassButton("Look", onClick = onAsk)
                PackageTask.Step.FAILED -> {
                    GlassButton("Again", onClick = onGet)
                    Spacer(Modifier.width(8.dp))
                    RoundButton(Icons.Close, "Dismiss", size = 34.dp, onClick = onCancel)
                }
            }
        }
    }
}

@Composable
private fun About(profile: ContentProfile) {
    Column(Modifier.padding(horizontal = 6.dp)) {
        Text(note(profile), color = InkSoft, style = MaterialTheme.typography.bodyMedium)
        if (!profile.desc.isNullOrBlank()) Text(profile.desc, Modifier.padding(top = 8.dp), color = Ink, style = MaterialTheme.typography.bodyMedium)
        val files = profile.fileList.orEmpty()
        if (files.isNotEmpty()) {
            Text(if (files.size == 1) "1 file" else "${files.size} files", Modifier.padding(top = 8.dp, bottom = 2.dp), color = InkFaint, style = MaterialTheme.typography.labelMedium)
            files.take(40).forEach { Text(it.target, color = InkFaint, style = MaterialTheme.typography.bodySmall) }
            if (files.size > 40) Text("and ${files.size - 40} more", color = InkFaint, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Confirm(title: String, text: String, yes: String, onDismiss: () -> Unit, onYes: () -> Unit) {
    GlassDialog(
        title, onDismiss,
        actions = {
            ButtonRow {
                GlassButton("Cancel", onClick = onDismiss)
                GlassButton(yes, tint = Danger) {
                    onDismiss()
                    onYes()
                }
            }
        },
    ) {
        Text(text, Modifier.padding(horizontal = 6.dp), color = InkSoft)
    }
}

@Composable
private fun Spinning() = CircularProgressIndicator(Modifier.size(20.dp), color = Amber, strokeWidth = 2.dp)

@Composable
private fun Waiting() = Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Amber) }

private const val NEEDS_INTERNET = "Downloading needs the internet. What is already on the phone still works."
