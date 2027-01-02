package com.orion.emu.ui

import androidx.compose.foundation.layout.Row
import com.orion.emu.core.StringUtils
import com.orion.emu.library.OrionFolder
import java.io.File
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import com.orion.emu.i18n.counted
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.orion.emu.steam.SteamDownloads
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** What the Steam line says under its name: how to begin, or what the signed-in account has. */
private fun steamLine(steam: SteamModel): String {
    if (steam.account == null) return "Sign in to bring your games into the library"
    steam.reading?.let { return it }
    val games = steam.games ?: return "Loading your library…"
    val here = games.count { it.id in steam.installed }
    // the account's name beside this line already says that someone is signed in
    return counted(games.size, "game", "games") + if (here > 0) " · $here installed" else ""
}

@Composable
fun SettingsScreen(model: LibraryViewModel, host: Host, landscape: Boolean, padding: PaddingValues) {
    var online by remember { mutableStateOf(model.library.onlineArt) }
    var trailers by remember { mutableIntStateOf(model.library.trailers) }
    var sky by remember { mutableStateOf(false) }
    var credits by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf(false) }
    var logRevision by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val logs = remember(logRevision) { File(OrionFolder(context).path(), "logs").listFiles { file -> file.isFile }.orEmpty().toList() }
    val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty() }

    val steam: SteamModel = viewModel()
    val gog: GogModel = viewModel()
    val epic: EpicModel = viewModel()
    val itch: ItchModel = viewModel()
    val installs by SteamDownloads.installs.collectAsState()
    LaunchedEffect(installs) { steam.reload() }

    val list = rememberLazyListState()
    PinnedPage(padding, scrolled = { list.canScrollBackward }, header = { ScreenTitle("Settings", modifier = Modifier.widthIn(max = 620.dp)) }) { inner ->
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = inner, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            SettingsGroup("Store accounts", Modifier.widthIn(max = 620.dp)) {
                SettingRow("Steam", detail = steamLine(steam), value = steam.account, icon = Icons.Steam, onClick = { model.open(Screen.Steam) })
                SettingRow(
                    "GOG", icon = Icons.Gog, onClick = { model.open(Screen.Gog) }, value = gog.account,
                    detail = gog.reading ?: gog.games?.takeIf { gog.account != null && it.isNotEmpty() }?.let { counted(it.size, "game", "games") }
                        ?: "Sign in to bring your games into the library",
                )
                SettingRow(
                    "Epic Games", icon = Icons.Epic, onClick = { model.open(Screen.Epic) }, value = epic.account,
                    detail = epic.reading ?: epic.games?.takeIf { epic.account != null && it.isNotEmpty() }?.let { counted(it.size, "game", "games") }
                        ?: "Sign in to bring your games into the library",
                )
                SettingRow(
                    "itch.io", icon = Icons.Itch, onClick = { model.open(Screen.Itch) }, value = itch.account,
                    detail = itch.reading ?: itch.games?.takeIf { itch.account != null && it.isNotEmpty() }?.let { counted(it.size, "game", "games") }
                        ?: "Sign in or browse free Windows games",
                )
            }
        }
        item {
            SettingsGroup("Files", Modifier.widthIn(max = 620.dp)) {
                SettingRow(
                    "File manager", icon = Icons.Folder,
                    detail = "The phone's files and the containers' drives; install drivers and packages",
                    onClick = { model.open(Screen.Files(-1)) },
                )
            }
        }
        item {
            SettingsGroup("Wine", Modifier.widthIn(max = 620.dp)) {
                SettingRow(
                    "Containers", detail = "Create, copy, delete and set up",
                    value = model.containers.size.toString(), onClick = { model.open(Screen.Containers) },
                    icon = Icons.Wine,
                )
                SettingRow("Components", detail = "Wine, Direct3D, emulator and graphics packages", onClick = { model.open(Screen.Components) }, icon = Icons.Package)
                SettingRow("Orion settings", detail = "Playing, mouse, presets, sound and files", onClick = { model.open(Screen.Preferences) }, icon = Icons.Sliders)
                SettingRow("Backup and restore", detail = "Back up to a .zip: settings, library, system files, sign-ins and saves", onClick = { model.open(Screen.Backup) }, icon = Icons.Save)
            }
        }
        item {
            SettingsGroup("Covers and trailers", Modifier.widthIn(max = 620.dp)) {
                SettingRow("Find covers online", detail = "Sends game names to Steam, GOG and SteamGridDB", trailing = {
                    Toggle(online) {
                        online = it
                        model.library.onlineArt = it
                    }
                }, icon = Icons.Globe)
                Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconTile(Icons.Film)
                        Spacer(Modifier.width(12.dp))
                        Text("Play trailers on game pages", color = Ink, style = MaterialTheme.typography.bodyLarge)
                    }
                    Spacer(Modifier.height(10.dp))
                    Segmented(listOf("Never", "Wi-Fi", "Always"), trailers, Modifier.fillMaxWidth()) {
                        trailers = it
                        model.library.trailers = it
                    }
                }
                SettingRow(
                    "Look for missing covers", icon = Icons.Sync, onClick = if (model.coverSearch != null) null else ({ model.refetchAll() }),
                    detail = model.coverSearch?.let { "Looking… $it" } ?: "Games without a store cover are searched for again",
                )
            }
        }
        item {
            SettingsGroup("Appearance", Modifier.widthIn(max = 620.dp)) {
                val theme = ThemeStore.config
                SettingRow(
                    "Theme and appearance", icon = Icons.Palette,
                    detail = if (theme.material3) "Material 3 · ${theme.material3Style} · ${theme.material3Mode} appearance"
                    else "${theme.preset} glass theme${if (theme.liquidGlass) " with liquid-glass bar" else ""}${if (theme.motionBlur) ", motion blur on" else ""}",
                    onClick = { model.open(Screen.ThemeSettings) },
                )
                SettingRow(
                    "Motion blur",
                    detail = if (theme.material3) "Available in Glass mode" else "The whole UI smears briefly while screens and tabs change",
                    icon = Icons.Bolt, enabled = !theme.material3,
                    trailing = {
                        Toggle(theme.motionBlur, enabled = !theme.material3) { on -> ThemeStore.modify(context) { it.copy(motionBlur = on).asCustom() } }
                    },
                )
            }
        }
        item {
            SettingsGroup("Downloads", Modifier.widthIn(max = 620.dp)) {
                val context = androidx.compose.ui.platform.LocalContext.current
                var faster by remember { mutableStateOf(com.orion.emu.library.Downloader.parallel) }
                SettingRow("Faster downloads", detail = "Uses several connections for big files. May not help on every network", trailing = {
                    Toggle(faster) {
                        faster = it
                        com.orion.emu.library.Downloader.choose(context, it)
                    }
                }, icon = Icons.Sync)
            }
        }
        item {
            SettingsGroup("Modding", Modifier.widthIn(max = 620.dp)) {
                SettingRow(
                    "Mod manager", icon = Icons.Package,
                    detail = "Import mod tools and manage installed mods",
                    onClick = { model.open(Screen.ModManager) },
                )
            }
        }
        item {
            SettingsGroup("Privacy and security", Modifier.widthIn(max = 620.dp)) {
                SettingRow("What Orion shares", detail = if (com.orion.emu.library.Reports.available) "No account, no ads, no tracking; crash reports only if you agree" else "No account, no ads, no tracking", onClick = { sharing = true }, icon = Icons.Shield)
                if (com.orion.emu.library.Reports.available) SettingRow(
                    "Crash reports", icon = Icons.Shield, onClick = { reporting = true },
                    detail = "Help fix crashes by sending a small report",
                    value = when (com.orion.emu.library.Reports.consent(context)) {
                        com.orion.emu.library.Reports.Consent.YES -> "On"
                        com.orion.emu.library.Reports.Consent.NO -> "Off"
                        else -> "Not asked"
                    },
                )
                SettingRow(
                    "Log manager",
                    icon = Icons.Log,
                    detail = "Detects failing features and prepares scrubbed reports to paste for fixes",
                    onClick = { model.open(Screen.LogManager) },
                )
                SettingRow(
                    "Logs on this phone", icon = Icons.Trash,
                    detail = if (logs.isEmpty()) "None" else "${counted(logs.size, "file", "files")}, ${StringUtils.formatBytes(logs.sumOf { it.length() })}. They may show file names; look before sharing one.",
                    onClick = if (logs.isEmpty()) null else ({ clearing = true }),
                    trailing = if (logs.isEmpty()) ({}) else null,
                )
            }
        }
        item {
            SettingsGroup("About", Modifier.widthIn(max = 620.dp)) {
                SettingRow("Orion Emu", detail = "Free software under the GNU GPL, version 3", value = version, trailing = {}, icon = Icons.About)
                val waiting = model.updateCount
                SettingRow(
                    "Updates", icon = Icons.Download, onClick = { model.open(Screen.Updates) },
                    detail = model.updateStatus ?: when {
                        model.update != null -> "Orion ${model.update?.name} is ready"
                        waiting > 0 -> "$waiting waiting: system files and packages"
                        else -> "Orion looks each time it starts and when it goes online"
                    },
                    value = if (waiting > 0) "$waiting new" else null,
                )
                SettingRow("Snowfall", detail = "Snow drifting over the screens; off when the phone saves battery", trailing = {
                    Toggle(model.snowfall) { model.showSnowfall(it) }
                }, icon = Icons.Sun)
                SettingRow("Orion in the sky", detail = "Where it stands now, and a whole day of it", icon = Icons.Constellation, onClick = { sky = true })
                SettingRow("Credits and licences", detail = "Built on Winlator; game detection adapted from DroidDeck", onClick = { credits = true }, icon = Icons.Heart)
                var clearingCache by remember { mutableStateOf(false) }
                var cleared by remember { mutableStateOf<String?>(null) }
                SettingRow("Clear cache", detail = cleared ?: "Temporary files, and covers and info of games not installed", onClick = { clearingCache = true }, icon = Icons.Trash)
                if (clearingCache) GlassDialog(
                    "Clear cache?", { clearingCache = false },
                    actions = {
                        ButtonRow {
                            GlassButton("Cancel") { clearingCache = false }
                            GlassButton("Clear", tint = Danger) {
                                clearingCache = false
                                cleared = "Clearing…"
                                model.clearCache { cleared = it }
                            }
                        }
                    },
                ) { SettingRow("Installed games, saves and downloads stay", detail = "Covers and info come back when you see them again", trailing = {}) }
            }
        }
    }

    }

    if (sky) SkyDialog { sky = false }
    if (reporting) ReportsDialog { reporting = false }
    if (sharing) GlassDialog("What Orion shares", { sharing = false }, actions = { ButtonRow { GlassButton("Close") { sharing = false } } }) {
        SHARING.forEach { (name, text) -> SettingRow(name, detail = text, trailing = {}) }
    }
    if (clearing) GlassDialog(
        "Delete the logs?", { clearing = false },
        actions = {
            ButtonRow {
                GlassButton("Cancel") { clearing = false }
                GlassButton("Delete", tint = Danger) {
                    logs.forEach { it.delete() }
                    logRevision++
                    clearing = false
                }
            }
        },
    ) {
        Note("Deleted from the Orion folder: ${counted(logs.size, "log file", "log files")}. Games and saves are not touched.")
    }
    if (credits) GlassDialog("Credits and licences", { credits = false }) {
        CREDITS.forEach { (name, text) -> SettingRow(name, detail = text, trailing = {}) }
        Note("The full notices are in the NOTICE file that comes with Orion's source.")
    }
}

/** What leaves the phone, and what stays on it. Every line here has to stay true to the code: change both together. */
private val SHARING = listOf(
    "Orion itself" to "Orion's developers collect nothing. There is no Orion account, and no ads, analytics or tracking in the app. The one exception is a crash report, below, and only if you agree.",
    "Crash reports" to "Only if you agree, once (you can change it in Settings). When Orion or a game stops unexpectedly, a small report goes to Orion's developers: what went wrong, the last log lines, the Orion version, the phone's model, chip and Android version, and the Wine and driver versions. Sign-ins, names, addresses, files and your library are never in it. You can read the next report before it is sent. Builds without a report address, and everything before you agree, send nothing.",
    "Steam" to "Only once you sign in, to list, download and save your games. Orion keeps Steam's sign-in token, encrypted by a key that cannot leave the phone, and never your password.",
    "GOG" to "Only once you sign in, to list and download the games you own. Orion keeps GOG's sign-in token, encrypted by a key that cannot leave the phone, and never your password.",
    "Epic Games" to "Only once you sign in, to list and download the games you own. Orion keeps Epic's sign-in token, encrypted by a key that cannot leave the phone, and never your password. Epic's own page handles the password.",
    "Game names" to "Looking for covers sends a game's name to Steam, GOG and SteamGridDB. The switch under Covers and trailers turns it off.",
    "Trailers" to "A trailer from YouTube is loaded from YouTube only when you play it; the setting under Covers and trailers can keep them off.",
    "Component lists" to "Lists of Wine, driver and layout packages are read from GitHub. Packages come from community sources and are not reviewed by Orion: they run on your phone like any app, so take them only from sources you trust.",
    "Microphone" to "Off until you turn it on in Orion settings and allow it. It is then open only while a game is recording from it, and Android shows its green dot while it is. The in-game menu mutes it.",
    "All files access" to "Needed to keep games and saves in the Orion folder you choose, and to open the programs you pick.",
    "Games" to "A game runs like a program on a PC and can reach the internet by itself. Orion cannot see or filter what it sends.",
    "Backups" to "A backup is a file in the Orion folder on the phone, with your library, container settings and Orion's settings. It holds no sign-in and is never sent anywhere; you decide where a copy goes.",
    "Logs" to "The logs in the Orion folder stay on the phone, and Orion never sends those files. The Wine log is off unless you turn it on. A crash report, if you agreed to them, holds only the last few hundred lines of a run that went wrong.",
)

private val CREDITS = listOf(
    "Orion Emu" to "Free software under the GNU General Public License, version 3, without warranty",
    "Winlator" to "BrunoSX, and the forks by coffincolors and Pipetto-crypto · MIT",
    "DroidDeck" to "Source of the adapted game detection · GPL-3.0",
    "GameNative" to "The way the phone's microphone reaches games (a pipe PulseAudio reads as a source), adapted from its microphone component · by utkarshdalal and contributors · GPL-3.0",
    "Madeira Dock" to "Starts Steam games through Valve's own client · by 125hz · GPL-3.0",
    "BCD" to "Includes work from BCD by thebcd69 (https://github.com/thebcd69/bcd-games) · GPL-3.0",
    "BCD's Epic and GOG work" to "How GOG and Epic Games sign-in, libraries and downloads work, learned from BCD's BCDGOG and BCDEpic sources · GPL-3.0; Orion's code is its own",
    "Porthole authors" to "How Steam's cloud saves are read and written, from BCD: wamei, intraducine and David Brookes · GPL-3.0-or-later",
    "JavaSteam" to "Steam sign-in, library and downloads · MIT",
    "ZXing and SpongyCastle" to "QR codes and cryptography · Apache-2.0 and MIT",
    "DXML" to "Direct3D 8 to 11 on Vulkan, built for Arm Mali graphics · zlib",
    "DXVK and D8VK" to "Direct3D 8 to 11 on Vulkan · zlib",
    "VKD3D-Proton" to "Direct3D 12 on Vulkan · LGPL-2.1",
    "Wine and Proton" to "Windows compatibility layer · LGPL-2.1 or later",
    "FEXCore and Box64" to "x86 and x64 emulation · MIT",
    "Component logos" to "The Wine, Box64 and FEX logos belong to their projects",
    "Component lists" to "Builds that The412Banner, nicholasx417 (WinNative) and StevenMXZ publish",
    "Downloadable Vulkan wrappers" to "Wrappers Orion fetches from their own releases when a game uses one, not bundled: GameNative's (utkarshdalal and contributors), FristOneRR's, and leegao's bionic-vulkan-wrapper",
    "Mesa wrapper and bcn_layer" to "Vulkan driver wrapper and texture conversion, from Pipetto-crypto and leegao, adapted for Orion · MIT",
    "cnc-ddraw and dxwrapper" to "DirectDraw for older games · MIT and zlib",
    "libadrenotools and Mesa Turnip" to "Other graphics drivers · BSD-2-Clause and MIT",
    "Banners Turnip" to "The Adreno drivers Orion brings, built by The412Banner with work by whitebelyash, DVD, Max, DroidDeck, Vauzi-17 and others · MIT and GPL-3.0",
    "PanVK" to "Mali driver from Mesa, built by zenithblue-oss, GunaCharanTeja, faux123, FristOneRR and The412Banner",
    "Adreno driver downloads" to "Published by The412Banner, StevenMXZ, whitebelyash, WinNative, Weab-chan and faux123",
    "nGlide" to "3dfx Glide for older games · freeware by Zeus Software",
    "Orion FG, built on ZeroFG" to "Frame generation: the frames between the game's own · ZeroFG by hy300leosquizz and contributors · Apache-2.0 or GPL-2.0-or-later, used under Apache-2.0; changed for Orion (Orion FG: half-precision shaders, cost tiers and pacing for Mali and Adreno)",
    "Snapdragon GSR, NVIDIA NIS and AMD FSR 1" to "Screen upscaling and sharpening · BSD-3-Clause and MIT",
    "PulseAudio and Oboe" to "Sound · LGPL-2.1 or later and Apache-2.0",
    "SONiVOX EAS wavetable" to "MIDI instruments, © 1993 Sonic Network, Inc. · CC BY 3.0",
    "OpenXR SDK and Vulkan validation layer" to "The Khronos Group · Apache-2.0",
    "Inter" to "Typeface · SIL Open Font License 1.1",
)

@Composable
private fun Note(text: String) {
    Text(text, Modifier.padding(start = 4.dp, top = 10.dp), color = InkFaint, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun SkyDialog(close: () -> Unit) {
    val context = LocalContext.current
    val observer = remember { Astronomy.observer() }
    val now = remember { System.currentTimeMillis() }
    fun clock(time: Long?) = time?.let { android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(it)) } ?: "never"
    GlassDialog("Orion tonight", close, actions = { ButtonRow { GlassButton("Close", onClick = close) } }) {
        SettingRow("Now", value = orionWhere(now, observer).replaceFirstChar { it.uppercase() }, icon = Icons.Constellation, trailing = {})
        SettingRow("Rises next", value = clock(orionNext(now, observer, rising = true)), icon = Icons.Sun, trailing = {})
        SettingRow("Sets next", value = clock(orionNext(now, observer, rising = false)), icon = Icons.Drop, trailing = {})
        SettingRow("Watch a whole day", detail = "The Earth's turning, in 16 seconds", icon = Icons.Sync, onClick = {
            close()
            SkyClock.lapse = true
        })
        SettingRow("Watch a year of parallax", detail = "How the near stars shift, enlarged 40,000 times", icon = Icons.Target, onClick = {
            close()
            SkyClock.parallax = true
        })
        Note(
            "Seen from about ${observer.place}, going by the phone's time zone. Places, brightness, colour and tilt are those " +
                "of the Hipparcos catalogue for this minute. The figure is set high on the screen to leave the words clear, and " +
                "the lines are only the usual way of joining it up.",
        )
    }
}
