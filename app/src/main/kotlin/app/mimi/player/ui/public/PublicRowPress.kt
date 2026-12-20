package app.mimi.player.ui.public

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.PressSpring
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

internal fun Modifier.publicPress(
    pressedScale: Float = .97f,
    travel: Dp = 0.dp,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier {
    val indication = RowPress(pressedScale, travel)
    return if (onLongClick == null) clickable(
        interactionSource = null, indication = indication, role = Role.Button, onClick = onClick,
    ) else combinedClickable(
        interactionSource = null, indication = indication, role = Role.Button,
        onLongClick = onLongClick, onClick = onClick,
    )
}

private data class RowPress(val pressedScale: Float, val travel: Dp) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        RowPressNode(interactionSource, pressedScale, travel)
}

/** Clickable creates this node and its interaction source on first interaction. */
private class RowPressNode(
    private val interactions: InteractionSource,
    private val pressedScale: Float,
    private val travel: Dp,
) : Modifier.Node(), DrawModifierNode {
    private val hasTravel = travel > 0.dp
    private val spec = if (hasTravel) tween<Float>(160, easing = PressSpring.FadeEasing) else PressSpring.spec<Float>()
    private lateinit var animation: Animatable<Float, AnimationVector1D>

    override fun onAttach() {
        animation = Animatable(1f)
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            var startedAt = 0L
            interactions.interactions.collectLatest { event ->
                when (event) {
                    is PressInteraction.Press -> {
                        startedAt = SystemClock.uptimeMillis()
                        moveTo(pressedScale)
                    }
                    is PressInteraction.Release -> {
                        if (!hasTravel) {
                            val held = SystemClock.uptimeMillis() - startedAt
                            delay((90L - held).coerceAtLeast(0L))
                        }
                        moveTo(1f)
                    }
                    is PressInteraction.Cancel -> moveTo(1f)
                    else -> Unit
                }
            }
        }
    }

    private fun moveTo(target: Float) {
        coroutineScope.launch { animation.animateTo(target, spec) }
    }

    override fun ContentDrawScope.draw() {
        val factor = animation.value
        if (factor == 1f) {
            drawContent()
            return
        }
        val translationY = if (hasTravel) travel.toPx() * (1f - factor) / (1f - pressedScale) else 0f
        val pivot = center
        withTransform({
            translate(top = translationY)
            scale(factor, factor, pivot = pivot)
        }) { this@draw.drawContent() }
    }
}
