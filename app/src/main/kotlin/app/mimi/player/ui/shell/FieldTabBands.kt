package app.mimi.player.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/**
 * The field itself is on a separate surface. Preserve group opacity for the overlapping
 * paper, shadows and controls at either end without blending a screenful of empty pixels.
 * Keep the two display lists stable while the outer layer translates and changes opacity.
 */
@Composable
internal fun Modifier.fieldTabBands(headEnd: Int, hudStart: Int, opacity: () -> Float): Modifier {
    val head = rememberGraphicsLayer()
    val hud = rememberGraphicsLayer()
    return drawWithContent {
        val alpha = opacity()
        head.alpha = alpha
        hud.alpha = alpha
        drawContent()
    }.graphicsLayer().drawWithContent {
        val width = size.width.roundToInt()
        val height = size.height.roundToInt()
        val top = headEnd.coerceIn(0, height)
        val bottom = hudStart.coerceIn(top, height)
        head.clip = true
        hud.clip = true
        head.compositingStrategy = CompositingStrategy.Offscreen
        hud.compositingStrategy = CompositingStrategy.Offscreen
        if (top > 0) {
            head.record(size = IntSize(width, top)) { this@drawWithContent.drawContent() }
            drawLayer(head)
        }
        if (bottom < height) {
            hud.record(size = IntSize(width, height - bottom)) {
                translate(top = -bottom.toFloat()) { this@drawWithContent.drawContent() }
            }
            translate(top = bottom.toFloat()) { drawLayer(hud) }
        }
    }.graphicsLayer()
}
