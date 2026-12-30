package com.orion.emu.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.orion.emu.i18n.Text

/** Catalog UI shell. A real package will be offered only after the remote manifest has a verified release. */
@Composable
fun ModsCatalogScreen(model: LibraryViewModel, padding: PaddingValues) {
    val list = rememberLazyListState()
    val wide = Modifier.widthIn(max = 620.dp)
    PinnedPage(padding, scrolled = { list.canScrollBackward }, header = {
        ScreenTitle("Mods Catalog", modifier = wide, onBack = { model.back() })
    }) { inner ->
        LazyColumn(
            Modifier.fillMaxSize(), state = list, contentPadding = inner,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item {
                SettingsGroup("Available game tools", wide) {
                    SettingRow(
                        "Tomb Raider (2013) GOTY", icon = Icons.Package, value = "In development", trailing = {},
                        detail = "TR Reboot mod installer · no downloadable package yet",
                    )
                }
            }
            item {
                Text(
                    "Orion downloads optional mod tools from the Mods Catalog, keeping them out of the main app. Downloads will appear here only after a tool has a published release and passes install/restore testing.",
                    modifier = wide.padding(horizontal = 16.dp),
                    color = InkSoft,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
