package com.orion.emu.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Settle = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/** Material 3 expressive deceleration: a quick start and a long, soft landing. */
internal val EmphasizedEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
/** The curve used for quick in-between states such as a colour change. */
internal val StandardEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/** The first screenful of a list rises into place, one item shortly after the other; [order] says when. */
fun Modifier.arrive(play: Boolean, order: Int): Modifier = composed {
    val begin = remember { play && order < 14 }
    if (!begin) return@composed this
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(order * 30L)
        progress.animateTo(1f, tween(460, easing = Settle))
    }
    graphicsLayer {
        val shown = progress.value.coerceIn(0f, 1f)
        alpha = shown
        translationY = (1f - shown) * 38.dp.toPx()
        val k = 0.955f + 0.045f * shown
        scaleX = k
        scaleY = k
    }
}

/** The small click under the finger when a choice moves. */
@Composable
fun rememberTick(): () -> Unit {
    val view = LocalView.current
    return remember(view) { { if (Feel.haptics(view.context)) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); Unit } }
}

/**
 * A handle at the right edge of a long list: drag it to run through hundreds of games, with the first letter of where
 * you are beside it. It shows itself while the list moves and goes away afterwards.
 */
@Composable
fun FastScroller(state: LazyGridState, count: Int, letter: (Int) -> String, modifier: Modifier = Modifier) {
    var dragging by remember { mutableStateOf(false) }
    var recently by remember { mutableStateOf(false) }
    LaunchedEffect(state.isScrollInProgress, dragging) {
        if (state.isScrollInProgress || dragging) recently = true
        else {
            delay(1200)
            recently = false
        }
    }
    val at by remember(state) {
        derivedStateOf {
            val info = state.layoutInfo
            val last = (info.totalItemsCount - info.visibleItemsInfo.size).coerceAtLeast(1)
            (state.firstVisibleItemIndex.toFloat() / last).coerceIn(0f, 1f)
        }
    }
    val scope = rememberCoroutineScope()
    val tick = rememberTick()
    var dragged by remember { mutableStateOf(0f) }
    AnimatedVisibility(recently, modifier, enter = fadeIn(tween(120)), exit = fadeOut(tween(320))) {
        BoxWithConstraints(Modifier.width(120.dp)) {
            val thumb = 56.dp
            val run = (maxHeight - thumb).coerceAtLeast(1.dp)
            val position = if (dragging) dragged else at
            val wide by animateDpAsState(if (dragging) 9.dp else 5.dp, label = "thumb")
            val index = (position * (count - 1)).toInt().coerceIn(0, (count - 1).coerceAtLeast(0))
            val shown = letter(index)
            LaunchedEffect(shown) { if (dragging) tick() }
            if (dragging) Box(
                Modifier.align(Alignment.TopStart).offset(x = 26.dp, y = run * position).size(52.dp).clip(CircleShape).background(AccentBrush),
                contentAlignment = Alignment.Center,
            ) { Text(shown, color = OnAmber, style = MaterialTheme.typography.titleLarge) }
            Box(
                Modifier.align(Alignment.TopEnd).offset(y = run * position).size(32.dp, thumb)
                    .pointerInput(count, run) {
                        val full = run.toPx()
                        detectVerticalDragGestures(
                            onDragStart = { dragged = at; dragging = true },
                            onDragEnd = { dragging = false },
                            onDragCancel = { dragging = false },
                        ) { change, amount ->
                            change.consume()
                            dragged = (dragged + amount / full).coerceIn(0f, 1f)
                            scope.launch { state.scrollToItem((dragged * (state.layoutInfo.totalItemsCount - 1)).toInt()) }
                        }
                    },
                contentAlignment = Alignment.CenterEnd,
            ) { Box(Modifier.padding(end = 4.dp).width(wide).height(thumb).clip(CircleShape).background(if (dragging) Amber else Color(0x8CFFFFFF))) }
        }
    }
}

private val Ease = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)

/** Page and tab moves ride a near-critical spring: no hard start or stop, a little depth and a shorter travel than the old tweens. */
internal fun forward(): ContentTransform =
    (slideInHorizontally(spring(0.88f, Spring.StiffnessMediumLow)) { it / 9 } + fadeIn(tween(250, delayMillis = 18)) +
        scaleIn(initialScale = 0.985f, animationSpec = tween(280, easing = EmphasizedEasing))) togetherWith
        (slideOutHorizontally(spring(0.88f, Spring.StiffnessMediumLow)) { -it / 18 } + fadeOut(tween(150)) +
            scaleOut(targetScale = 0.992f, animationSpec = tween(180, easing = EmphasizedEasing)))

internal fun backward(): ContentTransform =
    (slideInHorizontally(spring(0.88f, Spring.StiffnessMediumLow)) { -it / 18 } + fadeIn(tween(250, delayMillis = 18)) +
        scaleIn(initialScale = 0.985f, animationSpec = tween(280, easing = EmphasizedEasing))) togetherWith
        (slideOutHorizontally(spring(0.88f, Spring.StiffnessMediumLow)) { it / 9 } + fadeOut(tween(150)) +
            scaleOut(targetScale = 0.992f, animationSpec = tween(180, easing = EmphasizedEasing)))
