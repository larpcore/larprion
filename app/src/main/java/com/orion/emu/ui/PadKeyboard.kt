package com.orion.emu.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.preference.PreferenceManager
import com.orion.emu.i18n.Text
import kotlinx.coroutines.delay

/** Where the controller keyboard's look is kept (see Controls on the home screen). */
object PadKeyboardPrefs {
    const val SIZE = "pad_keyboard_size"
    const val POSITION = "pad_keyboard_position"
    const val SIDE = "pad_keyboard_side"
    const val OPACITY = "pad_keyboard_opacity"
}

/**
 * The controller's own keyboard, shown only while a controller is the input in use: the cross or stick moves
 * between the keys, A presses one, B (or Done) closes. Typing stays in the field (or game) that opened it.
 * Its size, position and opacity are the home screen's Controls settings.
 */
@Composable
fun PadKeyboardDialog(onInput: (String) -> Unit, onBackspace: () -> Unit, onClose: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { PreferenceManager.getDefaultSharedPreferences(context) }
    val size = remember { prefs.getFloat(PadKeyboardPrefs.SIZE, 0.9f) }.coerceIn(0.4f, 1.3f)
    // below full size the gaps and lettering shrink with the keys, so the labels still fit
    val shrink = size.coerceAtMost(1f)
    val position = remember { prefs.getInt(PadKeyboardPrefs.POSITION, 2) }.coerceIn(0, 2)
    val side = remember { prefs.getInt(PadKeyboardPrefs.SIDE, 1) }.coerceIn(0, 2)
    val opacity = remember { prefs.getFloat(PadKeyboardPrefs.OPACITY, 0.92f) }.coerceIn(0.4f, 1f)
    var shift by remember { mutableStateOf(false) }
    PadButton(KeyEvent.KEYCODE_BUTTON_B, "Close keyboard") { onClose() }

    val pad = remember { PadScope() }
    DisposableEffect(pad) {
        val previous = Pad.page
        Pad.page = pad
        onDispose { Pad.page = previous }
    }
    LaunchedEffect(Pad.active) {
        if (Pad.active) {
            delay(150)
            if (!pad.focused || pad.start != null) pad.enter()
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalPadScope provides pad, LocalDensity provides Density(density.density, density.fontScale * shrink)) {
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onClose() } }
                    .padding(12.dp)
                    .focusRequester(pad.whole).onFocusChanged { pad.focused = it.hasFocus }.focusGroup(),
                // -1, 0, 1: left, middle, right and top, center, bottom
                contentAlignment = BiasAlignment(side - 1f, position - 1f),
            ) {
                val shape = RoundedCornerShape(20.dp)
                Column(
                    Modifier.widthIn(max = (560 * size).dp).fillMaxWidth()
                        .pointerInput(Unit) { detectTapGestures {} }
                        .background(SheetFill.copy(alpha = opacity), shape)
                        .border(1.dp, InkFaint.copy(alpha = 0.35f * opacity), shape)
                        .padding(horizontal = (14 * shrink).dp, vertical = (12 * shrink).dp),
                    verticalArrangement = Arrangement.spacedBy((8 * shrink).dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Keyboard", Modifier.weight(1f).padding(start = 4.dp), color = Ink, style = MaterialTheme.typography.titleMedium)
                        AccentButton("Done", onClick = onDone)
                    }
                    fun letter(c: Char): String = if (shift) c.uppercaseChar().toString() else c.toString()
                    fun pressLetter(c: Char) {
                        onInput(letter(c))
                        shift = false
                    }
                    val keyHeight = (42 * size).dp
                    val gap = (5 * shrink).dp
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        "1234567890".forEachIndexed { index, c ->
                            PadKey(c.toString(), Modifier.weight(1f).padStart(index == 0), keyHeight) { onInput(c.toString()) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        "qwertyuiop".forEach { c ->
                            PadKey(letter(c), Modifier.weight(1f), keyHeight) { pressLetter(c) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        "asdfghjkl'".forEach { c ->
                            PadKey(letter(c), Modifier.weight(1f), keyHeight) { pressLetter(c) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
                        PadKey("Shift", Modifier.weight(1.5f), keyHeight, lit = shift) { shift = !shift }
                        "zxcvbnm".forEach { c ->
                            PadKey(letter(c), Modifier.weight(1f), keyHeight) { pressLetter(c) }
                        }
                        PadKey(",", Modifier.weight(1f), keyHeight) { onInput(",") }
                        PadKey(".", Modifier.weight(1f), keyHeight) { onInput(".") }
                        PadKey("Bksp", Modifier.weight(1.5f), keyHeight) { onBackspace() }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
                        PadKey("Space", Modifier.weight(3f), keyHeight) { onInput(" ") }
                        listOf("-", "_", "/", "@", ":").forEach { s ->
                            PadKey(s, Modifier.weight(1f), keyHeight) { onInput(s) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PadKey(label: String, modifier: Modifier = Modifier, height: androidx.compose.ui.unit.Dp = 42.dp, lit: Boolean = false, press: () -> Unit) {
    val tint = if (lit) Amber else Ink
    Box(
        modifier.height(height).pressable { press() }.glass(RoundedCornerShape(12.dp)).padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = tint, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}
