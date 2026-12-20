package app.mimi.player.field.scenes

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val SeatInset: Dp = 3.5.dp

private val SeatSpring = spring<Float>(dampingRatio = 0.68f, stiffness = 720f)
private val LocalSeatSource = compositionLocalOf<MutableInteractionSource?> { null }
private val LocalSeatPressed = compositionLocalOf<State<Boolean>?> { null }

private fun ShelfScene?.decorates(): Boolean = this != null && this != ShelfScene.Native

@Composable
internal fun Modifier.lensSurface(
    role: GlassRole,
    lightInk: Boolean,
    pressed: Boolean = false,
    depth: State<Float>? = null,
): Modifier {
    val scene = LocalSceneLook.current?.scene
    if (scene == null || !scene.decorates()) return this
    val seat = if (role == GlassRole.Thumb && depth == null) LocalSeatPressed.current else null
    val press = depth ?: animateFloatAsState(
        targetValue = if (pressed || seat?.value == true) 1f else 0f,
        animationSpec = SeatSpring,
        label = "lensDepth",
    )
    return drawWithCache {
        onDrawBehind {
            relief(role, scene, lightInk, ornate = true, press = press.value.coerceIn(0f, 1f))
        }
    }
}

@Composable
internal fun SeatGroup(selected: Int, content: @Composable () -> Unit) {
    val source = remember(selected) { MutableInteractionSource() }
    val pressed = key(source) { source.collectIsPressedAsState() }
    CompositionLocalProvider(
        LocalSeatSource provides source,
        LocalSeatPressed provides pressed,
        content = content,
    )
}

@Composable
internal fun rememberSeatSource(caption: Boolean, selected: Boolean): MutableInteractionSource {
    val local = remember { MutableInteractionSource() }
    val shared = LocalSeatSource.current
    return if (caption && selected && shared != null) shared else local
}

internal fun Modifier.seatContents(depth: State<Float>, selectedCaption: Boolean): Modifier =
    this then SeatElement(depth, selectedCaption)

private data class SeatElement(val depth: State<Float>, val caption: Boolean) :
    ModifierNodeElement<SeatNode>() {
    override fun create() = SeatNode(depth, caption)
    override fun update(node: SeatNode) {
        node.depth = depth
        node.caption = caption
        node.invalidateDraw()
    }
}

private class SeatNode(var depth: State<Float>, var caption: Boolean) :
    Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    override fun ContentDrawScope.draw() {
        if (!currentValueOf(LocalSceneLook)?.scene.decorates()) return drawContent()
        val rest = if (caption) 0.60f else 0.35f
        val dy = (rest + 1.65f * depth.value.coerceIn(0f, 1f)).dp.toPx()
        val canvas = drawContext.canvas
        canvas.save()
        try {
            canvas.translate(0f, dy)
            drawContent()
        } finally {
            canvas.restore()
        }
    }
}

@Composable
internal fun Modifier.seatedAction(lit: Boolean, lightInk: Boolean, down: Boolean): Modifier {
    if (!LocalSceneLook.current?.scene.decorates()) return this
    val depth = animateFloatAsState(if (down) 1f else 0f, SeatSpring, label = "actionDepth")
    return lensSurface(if (lit) GlassRole.Thumb else GlassRole.Key, lightInk, down, depth)
        .seatContents(depth, selectedCaption = false)
}
