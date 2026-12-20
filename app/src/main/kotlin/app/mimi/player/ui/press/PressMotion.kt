package app.mimi.player.ui.press

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

object PressSpring {
    const val Stiffness = 420f
    const val Damping = 26f
    const val DampingRatio = .634f
    const val CssDurationMillis = 540
    val FadeEasing = CubicBezierEasing(.2f, .9f, .25f, 1f)
    private val cssSamples = floatArrayOf(
        0f, .0242f, .089f, .1763f, .2831f, .3917f, .5048f, .6078f,
        .7065f, .7901f, .8651f, .9246f, .9745f, 1.0113f, 1.0393f, 1.0575f,
        1.069f, 1.0741f, 1.0745f, 1.0715f, 1.0658f, 1.0587f, 1.0504f, 1.0423f,
        1.0339f, 1.0264f, 1.0194f, 1.0134f, 1.0082f, 1.0041f, 1.0007f, .9983f,
        .9964f, .9953f, .9946f, .9944f, .9945f, .9948f, .9953f, .9958f,
        .9965f, .9971f, .9977f, .9982f, .9987f, .9992f, .9995f, .9998f, 1f,
    )

    /** The equally spaced CSS linear() stops for animations with a fixed 2.7.1 duration. */
    val CssEasing = Easing { fraction ->
        val sample = fraction.coerceIn(0f, 1f) * cssSamples.lastIndex
        val low = sample.toInt()
        val high = minOf(low + 1, cssSamples.lastIndex)
        cssSamples[low] + (cssSamples[high] - cssSamples[low]) * (sample - low)
    }

    fun <T> spec(visibilityThreshold: T? = null): SpringSpec<T> =
        spring(dampingRatio = DampingRatio, stiffness = Stiffness, visibilityThreshold = visibilityThreshold)

    /**
     * Launch a new retarget in a sibling coroutine. Animatable snapshots its current velocity before
     * interrupting the previous target. Cancelling the previous job first resets its velocity.
     */
    suspend fun <T, V : androidx.compose.animation.core.AnimationVector> retarget(
        animation: Animatable<T, V>,
        target: T,
        initialVelocity: T = animation.velocity,
        visibilityThreshold: T? = null,
    ) = animation.animateTo(target, spec(visibilityThreshold), initialVelocity)
}

enum class PressHaptic { Tick, Confirm, Edge }

class PressHaptics(private val view: View) {
    fun perform(kind: PressHaptic) {
        view.performHapticFeedback(
            when (kind) {
                PressHaptic.Tick -> HapticFeedbackConstants.CLOCK_TICK
                PressHaptic.Confirm -> HapticFeedbackConstants.CONFIRM
                PressHaptic.Edge -> HapticFeedbackConstants.TEXT_HANDLE_MOVE
            },
        )
    }
}

@Composable
fun rememberPressHaptics(): PressHaptics {
    val view = LocalView.current
    return remember(view) { PressHaptics(view) }
}
