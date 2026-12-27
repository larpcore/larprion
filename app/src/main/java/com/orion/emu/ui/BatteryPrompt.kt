package com.orion.emu.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.orion.emu.epic.EpicDownloads
import com.orion.emu.gog.GogDownloads
import com.orion.emu.itch.ItchDownloads
import com.orion.emu.steam.SteamDownloads

/** Asked once, at the first game download: may Orion work without battery limits, so that the phone does not stop it? */
@SuppressLint("BatteryLife")
@Composable
fun BatteryPrompt() {
    val context = LocalContext.current
    val steam by SteamDownloads.state.collectAsState()
    val gog by GogDownloads.state.collectAsState()
    val epic by EpicDownloads.state.collectAsState()
    val itch by ItchDownloads.state.collectAsState()
    val downloading = steam.values.any { it.running } || gog.values.any { it.running } || epic.values.any { it.running } || itch.values.any { it.running }
    val memory = remember { context.getSharedPreferences("orion_battery", 0) }
    var asking by remember { mutableStateOf(false) }

    LaunchedEffect(downloading) {
        val power = context.getSystemService(PowerManager::class.java)
        if (downloading && !memory.getBoolean("asked", false) && !power.isIgnoringBatteryOptimizations(context.packageName)) asking = true
    }
    if (!asking) return

    fun answered() {
        memory.edit().putBoolean("asked", true).apply()
        asking = false
    }
    GlassDialog(
        "Keep downloads going?", { answered() },
        actions = {
            ButtonRow {
                GlassButton("Not now") { answered() }
                AccentButton("Allow") {
                    answered()
                    runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))) }
                }
            }
        },
    ) {
        Text(
            "Some phones stop long downloads to save battery. You can let Orion run without that limit.",
            Modifier.padding(8.dp), color = InkSoft, style = MaterialTheme.typography.bodyMedium,
        )
    }
}
