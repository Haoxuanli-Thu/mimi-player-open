package app.mimi.player.ui.press

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.semantics.SemanticsPropertyKey
import kotlin.math.abs

internal val LocalPressRotorEvidence = staticCompositionLocalOf { false }
internal val PressRotorEvidenceKey = SemanticsPropertyKey<PressRotorPhase>("PressRotorPhase")

internal class PressRotorPhase(private val id: String, private val labelFraction: Float) {
    var coordinates: LayoutCoordinates? = null
    var appliedAngle: Float? = null

    fun snapshot(): PressRotorSnapshot? {
        val layout = coordinates?.takeIf { it.isAttached } ?: return null
        val angle = appliedAngle?.takeIf { it.isFinite() } ?: return null
        val width = layout.size.width.toFloat()
        val height = layout.size.height.toFloat()
        val topLeft = layout.localToRoot(Offset.Zero)
        val topRight = layout.localToRoot(Offset(width, 0f))
        val bottomLeft = layout.localToRoot(Offset(0f, height))
        val bottomRight = layout.localToRoot(Offset(width, height))
        if (abs(topRight.y - topLeft.y) > .01f || abs(bottomLeft.x - topLeft.x) > .01f ||
            abs(bottomRight.x - topRight.x) > .01f || abs(bottomRight.y - bottomLeft.y) > .01f ||
            topRight.x <= topLeft.x || bottomLeft.y <= topLeft.y
        ) return null

        return PressRotorSnapshot(id, angle % 360f, Rect(topLeft, bottomRight), labelFraction)
    }
}

internal data class PressRotorSnapshot(val id: String, val angle: Float, val bounds: Rect, val labelFraction: Float)
