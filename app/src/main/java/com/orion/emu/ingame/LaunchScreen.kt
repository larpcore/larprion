package com.orion.emu.ingame

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.orion.emu.ui.Amber
import com.orion.emu.ui.GlassButton
import com.orion.emu.ui.Ink
import com.orion.emu.ui.InkSoft
import com.orion.emu.ui.Night
import com.orion.emu.ui.OnArt
import com.orion.emu.ui.OnArtHalo
import com.orion.emu.ui.OnArtSoft
import com.orion.emu.ui.LocalTheme
import com.orion.emu.ui.ThemeBackground
import com.orion.emu.ui.glass
import kotlinx.coroutines.delay
import java.io.File

/** What is shown while a game starts or ends. */
data class Launch(val title: String, val hero: File?, val logo: File?, val status: String)

/**
 * The game's own art over the whole screen, with its name and what is happening in the bottom left, in a pane of glass like the menu's.
 * After a long wait a button offers the menu, for a touch screen that has no back key to press.
 */
@Composable
fun LaunchScreen(launch: Launch, onMenu: () -> Unit = {}) {
    val drift = remember { Animatable(0f) }
    LaunchedEffect(launch.hero) { drift.animateTo(1f, tween(24_000, easing = LinearEasing)) }
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(40_000)
        slow = true
    }
    Box(
        // nothing underneath is touched while this is up
        Modifier.fillMaxSize().background(Night).clickable(remember { MutableInteractionSource() }, indication = null) {},
    ) {
        if (launch.hero != null) {
            AsyncImage(
                launch.hero, null,
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = 1f + drift.value * 0.06f
                    scaleY = scaleX
                },
                contentScale = ContentScale.Crop,
            )
        } else {
            // no hero art: the Material 3 background, custom picture or gradient shows through
            ThemeBackground(LocalTheme.current)
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.38f to Color.Transparent, 1f to Color(0xF2000000))))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xA6000000), 0.55f to Color.Transparent)))

        val onArt = launch.hero != null
        Column(
            Modifier.align(Alignment.BottomStart).windowInsetsPadding(WindowInsets.displayCutout)
                .padding(start = 32.dp, end = 32.dp, bottom = 26.dp).widthIn(max = 460.dp),
        ) {
            if (launch.logo != null) {
                AsyncImage(launch.logo, launch.title, Modifier.widthIn(max = 260.dp).height(78.dp), contentScale = ContentScale.Fit, alignment = Alignment.BottomStart)
            } else {
                Text(
                    launch.title, color = if (onArt) OnArt else Ink,
                    style = if (onArt) MaterialTheme.typography.displaySmall.copy(shadow = OnArtHalo) else MaterialTheme.typography.displaySmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.glass(CircleShape, Color(0x73000000)).padding(start = 14.dp, end = 18.dp, top = 9.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(17.dp), color = Amber, strokeWidth = 2.5.dp, trackColor = Color(0x33FFFFFF), strokeCap = StrokeCap.Round)
                Spacer(Modifier.width(11.dp))
                Crossfade(launch.status, label = "status") {
                    Text(it, color = OnArt, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (slow) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlassButton("Open the menu", onArt = true, onClick = onMenu)
                    Spacer(Modifier.width(10.dp))
                    Text("Taking long?", color = if (onArt) OnArtSoft else InkSoft, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
