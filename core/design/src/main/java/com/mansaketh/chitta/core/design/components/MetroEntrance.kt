package com.mansaketh.chitta.core.design.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import com.mansaketh.chitta.core.design.theme.Motion
import com.mansaketh.chitta.core.design.theme.rememberMotionEnabled
import kotlinx.coroutines.delay

/*
 * Staggered entry (Windows Phone style, D297): the first few rows of a list swing in from the right one after another
 * when the screen opens. Rows that first appear later (scrolling) do not animate. Off with the Animations switch or the
 * phone's "Remove animations".
 */

/** Remembers whether the entrance already played for this opening of the screen. */
class MetroEntrance {
    var played by mutableStateOf(false)
}

/** Call once per screen; pass [ready] = true when the list has its rows. The entrance is marked played after it has had time to finish. */
@Composable
fun rememberMetroEntrance(ready: Boolean): MetroEntrance {
    val entrance = remember { MetroEntrance() }
    LaunchedEffect(ready) {
        if (ready && !entrance.played) {
            delay((Motion.StaggerMillis + Motion.StaggerStepMillis * Motion.StaggerMax + 100).toLong())
            entrance.played = true
        }
    }
    return entrance
}

/** [rank] is the row's position from the top (0 first). Only the first [Motion.StaggerMax] rows move. */
@Composable
fun Modifier.metroEnter(entrance: MetroEntrance, rank: Int): Modifier {
    val motion = rememberMotionEnabled()
    val run = remember { motion && rank < Motion.StaggerMax && !entrance.played }
    val progress = remember { Animatable(if (run) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (run) {
            delay(rank * Motion.StaggerStepMillis.toLong())
            progress.animateTo(0f, tween(Motion.StaggerMillis, easing = Motion.TurnstileEasing))
        }
    }
    val density = LocalDensity.current.density
    return this.graphicsLayer {
        val v = progress.value
        cameraDistance = Motion.cameraDistancePx(size.width)
        translationX = v * Motion.StaggerShiftDp * density
        rotationY = -v * Motion.StaggerDegrees
        alpha = 1f - v
    }
}
