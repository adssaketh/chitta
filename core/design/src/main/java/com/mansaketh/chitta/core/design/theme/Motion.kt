package com.mansaketh.chitta.core.design.theme

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * The person's own "Animations" switch in Settings (separate from the system setting, master section 7). Provided once at the top of
 * the app; true when nothing provides it, so snapshots and the gallery behave as before.
 */
val LocalAnimationsOn = compositionLocalOf { true }

/**
 * False when the phone's "Remove animations" (or animator duration scale 0) is on, or the person turned Animations off in Settings. Every animation in the app asks this first and
 * jumps straight to its end state when it is false (master section 3, Motion). Follows the setting live: the observer updates
 * the value when the person changes it while the app is open.
 */
@Composable
fun rememberMotionEnabled(): Boolean {
    val resolver = LocalContext.current.contentResolver
    val state: State<Boolean> = remember(resolver) { mutableStateOf(readMotion(resolver)) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { (state as androidx.compose.runtime.MutableState<Boolean>).value = readMotion(resolver) }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return state.value && LocalAnimationsOn.current
}

private fun readMotion(resolver: android.content.ContentResolver): Boolean =
    Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f

/**
 * Named motion specs, so every screen moves the same way. All of them are skipped when [rememberMotionEnabled] is false.
 * Press: a tiny shrink on a spring plus a faint tint. Expand: an ease-out of about 250 ms (master section 3: 150 to 300 ms).
 */
object Motion {
    // Phase 12 (Windows Phone style motion, D296): a press shrinks to 96% and leans away from the touch point.
    const val PressScale = 0.96f
    const val PressTiltDegrees = 14f
    // Turnstile: a screen opened from a main tab swings in on its left edge; the screen underneath steps back and dims.
    const val TurnstileInMillis = 420
    const val TurnstileOutMillis = 320
    const val TurnstileDegrees = 55f
    const val BehindShiftDp = 24f
    const val BehindScale = 0.97f
    /** How far a Back swipe turns the screen at full swipe; the rest plays out when the swipe is let go. */
    const val BackFollow = 0.9f
    /** After release the swing eases in from rest and out to the end, so it carries on instead of jumping (D303). */
    val BackCommitEasing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
    const val BackCommitMillis = 260
    /** Swing value at which a screen is edge-on (90 degrees) and so invisible; screens start and end here so none pops in or out (D304). */
    const val AwayGone = 90f / TurnstileDegrees
    val TurnstileEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    // Staggered entry: the first rows of a list swing in one after another, once per opening of the screen.
    const val StaggerStepMillis = 50
    const val StaggerMillis = 380
    const val StaggerMax = 8
    const val StaggerShiftDp = 56f
    const val StaggerDegrees = 40f
    /** Camera distance for the 3D tilts. Measured against the layer's own width so the perspective is mild at any screen size (a fixed small distance made text stretch and skew). */
    fun cameraDistancePx(layerSizePx: Float): Float = layerSizePx * 4f
    // One curve and a few lengths for everything that moves (D299): sheets 300 ms, tabs 350 in / 250 out, ring 900 ms, everything else 250 ms.
    const val SheetMillis = 300
    const val RingMillis = 900
    const val PressTintAlpha = 0.08f
    const val ExpandMillis = 250
    val ExpandEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

    fun <T> pressSpring() = spring<T>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium)
    fun <T> expandTween() = tween<T>(durationMillis = ExpandMillis, easing = ExpandEasing)
}
