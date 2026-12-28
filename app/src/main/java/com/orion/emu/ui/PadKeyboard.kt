package com.orion.emu.ui

import android.view.KeyEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.orion.emu.i18n.Text

/**
 * The controller's own keyboard, shown only while a controller is the input in use: the cross or stick moves
 * between the keys, A presses one, B (or Done) closes. Typing stays in the field that opened it.
 */
@Composable
fun PadKeyboardDialog(onInput: (String) -> Unit, onBackspace: () -> Unit, onClose: () -> Unit, onDone: () -> Unit) {
    var shift by remember { mutableStateOf(false) }
    PadButton(KeyEvent.KEYCODE_BUTTON_B, "Close keyboard") { onClose() }
    GlassDialog("Keyboard", onClose, actions = {
        ButtonRow {
            AccentButton("Done", onClick = onDone)
        }
    }) {
        fun letter(c: Char): String = if (shift) c.uppercaseChar().toString() else c.toString()
        fun pressLetter(c: Char) {
            onInput(letter(c))
            shift = false
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                "1234567890".forEachIndexed { index, c ->
                    PadKey(c.toString(), Modifier.weight(1f).padStart(index == 0)) { onInput(c.toString()) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                "qwertyuiop".forEach { c ->
                    PadKey(letter(c), Modifier.weight(1f)) { pressLetter(c) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                "asdfghjkl'".forEach { c ->
                    PadKey(letter(c), Modifier.weight(1f)) { pressLetter(c) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                PadKey("Shift", Modifier.weight(1.5f), lit = shift) { shift = !shift }
                "zxcvbnm".forEach { c ->
                    PadKey(letter(c), Modifier.weight(1f)) { pressLetter(c) }
                }
                PadKey(",", Modifier.weight(1f)) { onInput(",") }
                PadKey(".", Modifier.weight(1f)) { onInput(".") }
                PadKey("Bksp", Modifier.weight(1.5f)) { onBackspace() }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                PadKey("Space", Modifier.weight(3f)) { onInput(" ") }
                listOf("-", "_", "/", "@", ":").forEach { s ->
                    PadKey(s, Modifier.weight(1f)) { onInput(s) }
                }
            }
        }
    }
}

@Composable
private fun PadKey(label: String, modifier: Modifier = Modifier, lit: Boolean = false, press: () -> Unit) {
    val tint = if (lit) Amber else Ink
    Box(
        modifier.height(48.dp).pressable { press() }.glass(CircleShape).padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = tint, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}
