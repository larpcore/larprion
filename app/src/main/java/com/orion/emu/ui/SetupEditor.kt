package com.orion.emu.ui

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.orion.emu.library.Choice
import com.orion.emu.library.EnvNames
import com.orion.emu.library.Option
import com.orion.emu.library.Setup
import com.orion.emu.library.SetupChoices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A settings page's state: what is set, the dialog that is open, and where changes go. Every change is stored at once. */
class SetupEditor(initial: Setup, val choices: SetupChoices, private val store: (Setup, Map<String, String?>) -> Unit) {
    var setup by mutableStateOf(initial)
        private set
    var dialog by mutableStateOf<(@Composable () -> Unit)?>(null)

    operator fun get(option: Option): String = setup[option]

    private fun apply(change: Pair<Setup, Map<String, String?>>) {
        setup = change.first
        if (change.second.isNotEmpty()) store(change.first, change.second)
    }

    fun set(option: Option, value: String) = apply(setup.with(option, value))

    fun reset(option: Option) = apply(setup.reset(option))

    fun close() {
        dialog = null
    }

    /** The way back to the container's value, where a game has its own. */
    fun own(option: Option): (() -> Unit)? = if (setup.overridden(option)) ({ reset(option) }) else null

    /** What a choice's second line says. */
    fun note(option: Option, value: String, note: String?): String? =
        listOfNotNull(note, "As the container has it".takeIf { setup.isGame && setup.inherited(option) == value }).joinToString(" · ").ifEmpty { null }
}

const val SIZE_CUSTOM_VALUE = "custom"

/** One of a few values. [custom] adds a line for a value typed by hand. */
class Custom(val title: String, val hint: String, val line: String, val accept: (String) -> String?)

@Composable
fun SetupEditor.Pick(
    title: String,
    option: Option,
    from: List<Choice>,
    detail: String? = null,
    notes: Map<String, String> = emptyMap(),
    custom: Custom? = null,
    label: (String) -> String = { value -> from.firstOrNull { it.value == value }?.label ?: value },
    icon: ImageVector? = null,
    mark: Mark? = null,
    variable: String? = EnvNames.line(EnvNames.of(option)),
    onPick: ((String) -> Unit)? = null,
    onCustom: (() -> Unit)? = null,
    /** Greyed out and unclickable, for options another selection has replaced (e.g. FEXCore while Box64EC is chosen). */
    enabled: Boolean = true,
) {
    val value = this[option]
    // SettingRow is drawn dimmed as a whole when disabled, and gets no click (or container-reset) at all
    androidx.compose.foundation.layout.Box(Modifier.graphicsLayer { alpha = if (enabled) 1f else 0.45f }) {
    SettingRow(title, detail = detail, value = label(value), own = if (enabled) own(option) else null, icon = icon, mark = mark, variable = variable, onClick = if (!enabled) null else ({
        dialog = {
            var typing by remember { mutableStateOf(false) }
            if (typing && custom != null) TextDialog(custom.title, value.takeIf { v -> from.none { it.value == v } }.orEmpty(), custom.hint, "Use it", ::close) { text ->
                custom.accept(text)?.let { set(option, it) }
                close()
            } else GlassDialog(title, ::close) {
                // a value that is not among the offered ones, typed or from an older save, can still be seen
                val shown = if (from.any { it.value == this@Pick[option] }) from else from + Choice(this@Pick[option], label(this@Pick[option]))
                shown.forEach { choice ->
                    SettingRow(choice.label, Modifier.padStart(choice.value == this@Pick[option]), detail = note(option, choice.value, notes[choice.value]), onClick = {
                        if (choice.value == SIZE_CUSTOM_VALUE && onCustom != null) {
                            close()
                            onCustom()
                        } else if (onPick != null) onPick(choice.value)
                        else {
                            set(option, choice.value)
                            close()
                        }
                    }, trailing = { Tick(choice.value == this@Pick[option]) })
                }
                if (custom != null) SettingRow(custom.line, onClick = { typing = true })
            }
        }
        })
    )
    }
}

@Composable
fun Tick(chosen: Boolean) {
    if (chosen) Icon(Icons.Check, "Chosen", Modifier.size(20.dp), tint = Amber) else Spacer(Modifier.size(20.dp))
}

@Composable
fun SetupEditor.Switch(title: String, option: Option, detail: String? = null, on: String = "1", off: String = "0", icon: ImageVector? = null, variable: String? = EnvNames.line(EnvNames.of(option))) {
    val checked = this[option] == on
    val flip = { set(option, if (checked) off else on) }
    SettingRow(title, detail = detail, own = own(option), icon = icon, variable = variable, onClick = flip, trailing = { Toggle(checked) { flip() } })
}

/** One of a long list, found by typing. */
@Composable
fun SetupEditor.PickFromMany(title: String, option: Option, from: List<Choice>, detail: String? = null, icon: ImageVector? = null, variable: String? = EnvNames.line(EnvNames.of(option))) {
    val value = this[option]
    SettingRow(title, detail = detail, value = from.firstOrNull { it.value == value }?.label ?: value, own = own(option), icon = icon, variable = variable, onClick = {
        dialog = {
            var term by remember { mutableStateOf("") }
            val found = remember(term) { from.filter { it.label.contains(term.trim(), ignoreCase = true) } }
            GlassDialog(title, ::close, scrolls = false) {
                GlassField(term, { term = it }, "Search", icon = Icons.Search)
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(found, key = { it.value }) { choice ->
                        SettingRow(choice.label, detail = note(option, choice.value, null), onClick = {
                            set(option, choice.value)
                            close()
                        }, trailing = { Tick(choice.value == this@PickFromMany[option]) })
                    }
                }
            }
        }
    })
}

/** The processor cores something may run on; at least one stays chosen. */
@Composable
fun SetupEditor.Cores(title: String, option: Option, detail: String? = null, icon: ImageVector? = null) {  // sets no variable: the cores go to the process's affinity
    fun chosen() = this[option].split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 0 until choices.processors }.toSortedSet()
    val now = chosen()
    SettingRow(title, detail = detail, value = if (now.size >= choices.processors) "All" else "${now.size} of ${choices.processors}", own = own(option), icon = icon, onClick = {
        dialog = {
            GlassDialog(title, ::close, actions = { ButtonRow { AccentButton("Done", onClick = ::close) } }) {
                val active = chosen()
                // fixed cells, never a flow: toggling a core must not move any other chip
                val hasPresets = choices.performanceCpuList.isNotEmpty() && choices.performanceCpuList != choices.allCpuList
                if (hasPresets) {
                    val perfSelected = active.joinToString(",") == choices.performanceCpuList
                    val allSelected = active.size >= choices.processors
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CorePreset("Performance cores", if (perfSelected) Icons.Check else Icons.Bolt, perfSelected, Modifier.weight(1f)) {
                            set(option, choices.performanceCpuList)
                        }
                        CorePreset("All cores", if (allSelected) Icons.Check else Icons.Cpu, allSelected, Modifier.weight(1f)) {
                            set(option, choices.allCpuList)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
                (0 until choices.processors).chunked(2).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { core ->
                            val on = core in active
                            val speed = choices.coreSpeeds.getOrNull(core)
                            CoreTile(core, speed, on, Modifier.weight(1f)) {
                                val next = chosen().apply { if (on) remove(core) else add(core) }
                                if (next.isNotEmpty()) set(option, next.joinToString(","))
                            }
                        }
                        repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
    })
}

/** A core in the picker: fixed height and a tick slot that is always there, so nothing shifts when it is ticked. */
@Composable
private fun CoreTile(core: Int, speed: String?, on: Boolean, modifier: Modifier = Modifier, toggle: () -> Unit) {
    val tint = if (on) Amber else InkSoft
    Row(
        modifier.height(44.dp).pressable { toggle() }.glass(CircleShape, CardBase).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(17.dp), contentAlignment = Alignment.Center) {
            if (on) Icon(Icons.Check, "Chosen", Modifier.size(17.dp), tint = Amber)
        }
        Text(if (speed != null) "$core · $speed GHz" else "Core $core", color = tint, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** A core preset in the picker: half the dialog wide, whatever is chosen. */
@Composable
private fun CorePreset(label: String, icon: ImageVector, chosen: Boolean, modifier: Modifier = Modifier, pick: () -> Unit) {
    val tint = if (chosen) Amber else InkSoft
    Row(
        modifier.height(44.dp).pressable { pick() }.glass(CircleShape, CardBase).padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(17.dp), tint = tint)
        Spacer(Modifier.width(6.dp))
        Text(label, color = tint, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
    }
}

/** Vulkan extensions kept from games: the ticked ones are hidden. */
@Composable
fun SetupEditor.HiddenExtensions(option: Option, driver: String) {
    fun hidden() = this[option].split(',').filter { it.isNotEmpty() }.toSet()
    val count = hidden().size
    SettingRow("Hidden Vulkan extensions", detail = "For a game that trips over one", value = if (count == 0) "None" else "$count", own = own(option), icon = Icons.EyeOff, variable = EnvNames.line(EnvNames.of(option)), onClick = {
        dialog = {
            var term by remember { mutableStateOf("") }
            val all by produceState<List<String>?>(null, driver) { value = withContext(Dispatchers.IO) { choices.extensions(driver) } }
            GlassDialog(
                "Hidden Vulkan extensions", ::close, scrolls = false,
                actions = {
                    ButtonRow {
                        if (hidden().isNotEmpty()) GlassButton("Hide none") { set(option, "") }
                        AccentButton("Done", onClick = ::close)
                    }
                },
            ) {
                GlassField(term, { term = it }, "Search", icon = Icons.Search)
                Spacer(Modifier.height(8.dp))
                val list = all
                if (list == null) CircularProgressIndicator(Modifier.padding(24.dp).align(Alignment.CenterHorizontally).size(28.dp), color = Amber)
                else if (list.isEmpty()) Text("The driver lists no extensions.", Modifier.padding(14.dp), color = InkSoft, style = MaterialTheme.typography.bodyMedium)
                else {
                    // the ones already hidden come first, as they were when the list was opened
                    val first = remember(list) { hidden() }
                    val found = remember(term, list) { list.filter { it.contains(term.trim(), ignoreCase = true) }.sortedBy { it !in first } }
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(found, key = { it }) { name ->
                            val off = name in hidden()
                            SettingRow(name.removePrefix("VK_"), onClick = {
                                set(option, (if (off) hidden() - name else hidden() + name).joinToString(","))
                            }, trailing = { Tick(off) })
                        }
                    }
                }
            }
        }
    })
}
