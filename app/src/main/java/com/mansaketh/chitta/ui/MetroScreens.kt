package com.mansaketh.chitta.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.mansaketh.chitta.core.design.theme.ChittaTheme
import com.mansaketh.chitta.core.design.theme.Motion
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.concurrent.CancellationException

/*
 * The screen stack with Windows Phone style motion (D296, D300, D302).
 * - The main tabs are the bottom layer; every opened screen is a layer above it. The top two layers stay composed, so Back never
 *   rebuilds the screen underneath (Home keeps its scroll position).
 * - A new screen swings in on its left edge; the one under it slides back, shrinks a little and is dimmed (no fade, so the two never show through each other).
 * - Back follows your finger (predictive back): the top screen swings out as you swipe, springs back if you let go early.
 * - With animations off everything happens at once.
 */

private class Layer(val key: String?, initialAway: Float) {
    /** 0 = settled in place, 1 = swung away. */
    val away = Animatable(initialAway)
}

@Composable
fun MetroScreens(
    stack: List<String>,
    motion: Boolean,
    backEnabled: Boolean,
    onPop: () -> Unit,
    content: @Composable (String?) -> Unit,
) {
    val layers = remember { mutableStateListOf<Layer>().apply { add(Layer(null, 0f)); stack.forEach { add(Layer(it, 0f)) } } }

    LaunchedEffect(stack, motion) {
        val want = listOf<String?>(null) + stack
        // Everything under the top one is settled.
        for (i in 0 until layers.size - 1) if (layers[i].away.value != 0f) layers[i].away.snapTo(0f)
        // Back: swing the top screen out, then drop it. A swipe has already moved it part of the way, so only the rest is animated.
        while (layers.size > want.size) {
            val top = layers.last()
            if (motion) {
                val remaining = (Motion.AwayGone - top.away.value) / Motion.AwayGone
                if (remaining < 1f) {
                    // Finishing a swipe: eases in from the held pose, no sudden jump (D303).
                    top.away.animateTo(Motion.AwayGone, tween((Motion.BackCommitMillis * (0.5f + remaining)).toInt(), easing = Motion.BackCommitEasing))
                } else {
                    top.away.animateTo(Motion.AwayGone, tween(Motion.TurnstileOutMillis, easing = Motion.TurnstileEasing))
                }
            }
            layers.removeAt(layers.lastIndex)
        }
        for (i in want.indices) if (i < layers.size && layers[i].key != want[i]) layers[i] = Layer(want[i], 0f)
        // Open: the new screen swings in.
        while (layers.size < want.size) {
            val layer = Layer(want[layers.size], if (motion) Motion.AwayGone else 0f)
            layers.add(layer)
            if (motion) layer.away.animateTo(0f, tween(Motion.TurnstileInMillis, easing = Motion.TurnstileEasing))
        }
        val top = layers.last()
        if (top.away.value != 0f) top.away.animateTo(0f, tween(Motion.TurnstileInMillis, easing = Motion.TurnstileEasing))
    }

    PredictiveBackHandler(enabled = backEnabled) { events ->
        val top = layers.lastOrNull()
        try {
            events.collect { e ->
                if (motion && top != null && layers.size > 1) top.away.snapTo(e.progress * Motion.BackFollow * Motion.AwayGone)
            }
        } catch (c: CancellationException) {
            // Let go early: the screen springs back.
            if (top != null) withContext(NonCancellable) { top.away.animateTo(0f, tween(Motion.ExpandMillis, easing = Motion.ExpandEasing)) }
            throw c
        }
        onPop()
    }

    val page = ChittaTheme.colors.background
    val scrim = ChittaTheme.colors.scrim
    val n = layers.size
    Box(Modifier.fillMaxSize()) {
        for (i in maxOf(0, n - 2) until n) {
            val layer = layers[i]
            key(layer) {
                val isTop = i == n - 1
                val above = layers.getOrNull(i + 1)
                Box(
                    Modifier.fillMaxSize()
                        .graphicsLayer {
                            cameraDistance = Motion.cameraDistancePx(size.width)
                            // How far this screen has been pushed back by the one above it (0 when nothing is above).
                            val behind = 1f - (above?.away?.value ?: 1f).coerceIn(0f, 1f)
                            if (isTop) {
                                transformOrigin = TransformOrigin(0f, 0.5f)
                                rotationY = -Motion.TurnstileDegrees * layer.away.value
                            }
                            val s = 1f - (1f - Motion.BehindScale) * behind
                            scaleX = s; scaleY = s
                            translationX = -Motion.BehindShiftDp * density * behind
                        }
                        .drawWithContent {
                            drawContent()
                            val behind = 1f - (above?.away?.value ?: 1f).coerceIn(0f, 1f)
                            if (behind > 0f) drawRect(scrim.copy(alpha = scrim.alpha * behind))
                        }
                        .background(page)
                        // A screen under another takes no touches and is not read out by TalkBack.
                        .then(if (above != null) Modifier.clearAndSetSemantics { } else Modifier)
                        .pointerInput(Unit) { },
                ) { content(layer.key) }
            }
        }
    }
}
