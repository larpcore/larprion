package com.orion.emu.ui

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.orion.emu.i18n.Text
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import com.orion.emu.library.Option

/** DLL load-order overrides, stored as "name=order" parts joined by ';' (the dllOverrides field). */
private val DLL_OVERRIDES = Option("dllOverrides")

private val OVERRIDE_ORDERS = listOf(
    "native" to "Native only",
    "builtin" to "Wine's only",
    "native,builtin" to "Native, then Wine's",
    "builtin,native" to "Wine's, then native",
    "disabled" to "Disabled",
)

/** The DLLs that are usually overridden; every one of them gets a row with a switch. */
private val DLL_COMMON = listOf(
    "version", "winmm", "dinput", "dinput8", "dsound", "xinput1_3", "msacm32", "dbghelp",
    "quartz", "msvfw32", "usp10", "riched20", "riched32", "comctl32", "shlwapi", "wintrust",
    "urlmon", "mscoree", "dxdiagn", "igd10umd32",
)

/** DLLs Orion's own layers manage; overriding them here would fight DXVK/VKD3D and the wincomponents. */
private val OVERRIDE_OWNED = setOf(
    "d3d8", "d3d9", "d3d10", "d3d10_1", "d3d10core", "d3d11", "d3d12", "d3d12core", "ddraw", "dxgi", "wined3d", "vkd3d",
)

private fun parseOverrides(raw: String): LinkedHashMap<String, String> {
    val entries = LinkedHashMap<String, String>()
    raw.split(';').forEach {
        val at = it.indexOf('=')
        if (at > 0) entries[it.substring(0, at).trim()] = it.substring(at + 1).trim()
    }
    return entries
}

private fun renderOverrides(entries: Map<String, String>): String =
    entries.entries.joinToString(";") { "${it.key}=${it.value}" }

private fun orderLabel(order: String): String =
    OVERRIDE_ORDERS.firstOrNull { it.first.equals(order, true) }?.second ?: order

/** The "DLL overrides" settings row and its editor dialog, shared by the container and the game page. */
@Composable
fun SetupEditor.DllOverridesEditor() {
    val value = this[DLL_OVERRIDES]
    val count = parseOverrides(value).size
    SettingRow(
        "DLL overrides", icon = Icons.Pencil,
        detail = "Load the game's own copy of a DLL instead of Wine's",
        value = if (count == 0) "None" else "$count",
        own = own(DLL_OVERRIDES),
        onClick = {
            dialog = {
                var adding by remember { mutableStateOf("") }
                GlassDialog(
                    "DLL overrides", ::close, scrolls = false,
                    actions = { ButtonRow { AccentButton("Done", onClick = ::close) } },
                ) {
                    Text("On loads the game's or the program's own DLL first; off leaves Wine's in place.", Modifier.padding(bottom = 6.dp), color = InkSoft, style = MaterialTheme.typography.bodyMedium)
                    GlassField(adding, { adding = it }, "Add a DLL by name, e.g. winmm", icon = Icons.Pencil)
                    if (adding.trim().removeSuffix(".dll").lowercase() in OVERRIDE_OWNED) Text("Orion's graphics layers manage that one themselves.", Modifier.padding(top = 4.dp), color = Amber, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(6.dp))
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        val entries = parseOverrides(this@DllOverridesEditor[DLL_OVERRIDES])
                        val listed = (DLL_COMMON + entries.keys).distinct()
                        items(listed, key = { it.lowercase() }) { dll ->
                            val known = dll in DLL_COMMON
                            val on = entries.containsKey(dll)
                            SettingRow(
                                dll, icon = Icons.Package,
                                detail = if (on) orderLabel(entries.getValue(dll)) else if (known) null else "Added by hand; tap to remove",
                                onClick = if (!known && on) ({ set(DLL_OVERRIDES, renderOverrides(parseOverrides(this@DllOverridesEditor[DLL_OVERRIDES]).apply { remove(dll) })) }) else null,
                                trailing = { Toggle(on) { want ->
                                    val next = parseOverrides(this@DllOverridesEditor[DLL_OVERRIDES])
                                    if (want) next[dll] = "native,builtin" else next.remove(dll)
                                    set(DLL_OVERRIDES, renderOverrides(next))
                                } },
                            )
                        }
                        if (adding.trim().isNotEmpty() && adding.trim().removeSuffix(".dll").lowercase() !in OVERRIDE_OWNED &&
                            listed.none { it.equals(adding.trim().removeSuffix(".dll"), true) }) {
                            item {
                                SettingRow("Add \"${adding.trim().removeSuffix(".dll")}\"", icon = Icons.Add, onClick = {
                                    val next = parseOverrides(this@DllOverridesEditor[DLL_OVERRIDES])
                                    next[adding.trim().removeSuffix(".dll").lowercase()] = "native,builtin"
                                    set(DLL_OVERRIDES, renderOverrides(next))
                                    adding = ""
                                })
                            }
                        }
                    }
                }
            }
        },
    )
}

