package com.orion.emu.ui

import androidx.compose.runtime.mutableStateOf
import android.graphics.Bitmap
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Size
import coil.transform.Transformation
import com.orion.emu.library.FrameTrim
import com.orion.emu.library.Picture

/** A picture from the library, or a lettered placeholder in the game's own colour. */
@Composable
fun GameArt(
    picture: Picture?,
    title: String,
    modifier: Modifier = Modifier,
    scale: ContentScale = ContentScale.Crop,
    alignment: Alignment = Alignment.Center,
    showTitle: Boolean = true,
) {
    Box(modifier) {
        if (picture == null) Placeholder(title, showTitle)
        else {
            val context = LocalContext.current
            val key = "${picture.file.path}#${picture.version}"
            // what this place showed last stays up while a newer picture of the same kind is read
            var shown by remember(picture.file.path) { mutableStateOf<String?>(null) }
            val request = remember(key) {
                // a picture's file is named after what it is
                val cuts = when (picture.file.name) {
                    "logo" -> listOf(CutLogo)
                    "hero" -> listOf(CutFrame, CutEmpty)
                    else -> listOf(CutFrame)
                }
                ImageRequest.Builder(context).data(picture.file).memoryCacheKey(key).placeholderMemoryCacheKey(shown ?: key)
                    .size(1200, 1200).scale(coil.size.Scale.FIT).precision(coil.size.Precision.INEXACT)
                    .transformations(cuts).crossfade(320).build()
            }
            // the lettered face stays under a cover until the cover is there, so the tile is never empty in between
            if (shown == null && picture.file.name != "logo") Placeholder(title, showTitle)
            AsyncImage(request, title, Modifier.fillMaxSize(), contentScale = scale, alignment = alignment, onSuccess = { shown = key })
        }
    }
}

@Composable
private fun Placeholder(title: String, showTitle: Boolean) {
    val hue = (title.hashCode().and(0x7FFFFFFF) % 360).toFloat()
    Box(
        Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color.hsv(hue, 0.34f, 0.27f), Color.hsv((hue + 40f) % 360f, 0.45f, 0.08f)))),
        contentAlignment = Alignment.Center,
    ) {
        if (showTitle) Text(
            title, Modifier.padding(12.dp), color = OnArt, style = MaterialTheme.typography.titleMedium.copy(shadow = OnArtHalo),
            textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Cuts off the black frame some covers come with, so that the art itself reaches the card's rounded corners. */
private object CutFrame : Transformation {
    override val cacheKey = "cut-frame"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap = input.without(FrameTrim.find(input.width, input.height, input::getPixel))
}

/** Cuts a logo to its lettering, so that it is as large as its place allows and starts where the text under it starts. */
private object CutLogo : Transformation {
    override val cacheKey = "cut-logo"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap = input.without(FrameTrim.margins(input.width, input.height, input::getPixel, FrameTrim::ink))
}

/** Brings the little there is of a mostly black background up to fill its place. */
private object CutEmpty : Transformation {
    override val cacheKey = "cut-empty"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap = input.without(FrameTrim.emptiness(input.width, input.height, input::getPixel))
}

private fun Bitmap.without(frame: FrameTrim.Frame?): Bitmap =
    if (frame == null) this else Bitmap.createBitmap(this, frame.left, frame.top, width - frame.left - frame.right, height - frame.top - frame.bottom)

/** A picture from the network, trying each address until one answers. */
@Composable
fun WebArt(urls: List<String>, title: String, modifier: Modifier = Modifier, scale: ContentScale = ContentScale.Crop, onFailed: () -> Unit = {}) {
    var index by remember(urls) { mutableIntStateOf(0) }
    var arrived by remember(urls) { mutableStateOf(false) }
    Box(modifier) {
        if (!arrived) Placeholder(title, showTitle = index >= urls.size)
        val url = urls.getOrNull(index)
        if (url != null) {
            val context = LocalContext.current
            val request = remember(url) { ImageRequest.Builder(context).data(url).transformations(CutFrame).build() }
            AsyncImage(request, title, Modifier.fillMaxSize(), contentScale = scale, onSuccess = { arrived = true }, onError = {
                index++
                if (index >= urls.size) onFailed()
            })
        }
    }
}

/** A band of light that sweeps across while something is on its way. */
fun Modifier.shimmer(active: Boolean): Modifier = if (!active) this else composed {
    val sweep by rememberInfiniteTransition(label = "shimmer").animateFloat(
        -1f, 2f, infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart), label = "sweep",
    )
    drawWithContent {
        drawContent()
        val x = size.width * sweep
        drawRect(Brush.linearGradient(listOf(Color.Transparent, Color(0x40FFFFFF), Color.Transparent), Offset(x - size.width / 2, 0f), Offset(x, size.height / 3)))
    }
}
