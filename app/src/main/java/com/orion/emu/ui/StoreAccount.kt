package com.orion.emu.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** One download of a store as the account page lists it: what it says, how far it is, and what can be done with it. */
internal class AccountDownload(
    val id: String, val name: String, val line: String, val fraction: Float?, val running: Boolean, val paused: Boolean, val failed: Boolean,
    val pause: () -> Unit, val resume: () -> Unit, val remove: () -> Unit, val open: (() -> Unit)? = null,
)

/**
 * What a store's page holds once someone is signed in: not the games (they are in the library, next to all the others) but the account,
 * what is being downloaded, and the few settings the store has.
 */
@Composable
internal fun AccountBody(
    inner: PaddingValues, wide: Modifier, store: String, account: String, owned: Int?, installed: Int, reading: String?,
    downloads: List<AccountDownload>, onLibrary: () -> Unit, onRefresh: () -> Unit, onSignOut: () -> Unit,
    extra: LazyListScope.() -> Unit = {},
) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = inner, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            SettingsGroup(store, wide) {
                SettingRow(
                    "Your games", value = owned?.let { "$it" + if (installed > 0) " · $installed installed" else "" } ?: "…", icon = Icons.Gamepad, onClick = onLibrary,
                    detail = reading ?: "They are in the library with all your other games. Tap to see them.",
                )
            }
        }
        if (downloads.isNotEmpty()) item {
            SettingsGroup("Downloads", wide) {
                downloads.forEach { d ->
                    Column(Modifier.fillMaxWidth().then(d.open?.let { open -> Modifier.clickable { open() } } ?: Modifier).padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(d.name, color = Ink, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                        Text(d.line, Modifier.padding(top = 2.dp), color = if (d.failed) Danger else InkSoft, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                        if (d.running || d.paused) StoreBar(d.fraction, Modifier.fillMaxWidth().padding(top = 8.dp).height(4.dp).clip(RoundedCornerShape(2.dp)), Color(0x33FFFFFF))
                        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (d.running) GlassButton("Pause") { d.pause() }
                            else AccentButton(if (d.failed) "Try again" else "Resume", icon = Icons.Download) { d.resume() }
                            GlassButton("Remove", tint = Danger) { d.remove() }
                        }
                    }
                }
            }
        }
        extra()
        item {
            SettingsGroup("Account", wide) {
                SettingRow(account, detail = "Sign out. Installed games stay on the phone.", icon = Icons.Power, onClick = onSignOut)
                if (reading == null) SettingRow("Read the library again", detail = "Finds what you bought since", icon = Icons.Sync, onClick = onRefresh)
                else SettingRow("Reading…", detail = reading, icon = Icons.Sync, trailing = {
                    CircularProgressIndicator(Modifier.size(20.dp), color = Amber, strokeWidth = 2.dp)
                })
            }
        }
    }
}
