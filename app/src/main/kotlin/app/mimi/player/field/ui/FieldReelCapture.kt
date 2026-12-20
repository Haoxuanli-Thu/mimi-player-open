package app.mimi.player.field.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.text.TextLayoutResult

/** On the UI thread, pass the PixelCopy crop origin in window pixels. Present only during QA replay. */
val FieldReelLayoutKey = SemanticsPropertyKey<(Offset) -> List<FieldReelGlyph>>("FieldReelLayout")

/** The text and clip used for one painted glyph, in pixels relative to the capture crop. */
data class FieldReelGlyph(
    val layout: TextLayoutResult,
    val topLeftPx: Offset,
    val slotClipPx: Rect,
)

internal class FieldReelCapture {
    private data class Paint(val layout: TextLayoutResult, val topLeft: Offset, val slotClip: Rect)

    private val painted = ArrayList<Paint>()
    var coordinates: LayoutCoordinates? = null

    fun begin() = painted.clear()

    fun record(layout: TextLayoutResult, topLeft: Offset, left: Float, width: Float, height: Float) {
        painted += Paint(layout, topLeft, Rect(left, 0f, left + width, height))
    }

    fun read(cropOriginInWindowPx: Offset): List<FieldReelGlyph> {
        val canvas = coordinates?.takeIf { it.isAttached } ?: return emptyList()
        fun crop(point: Offset) = canvas.localToWindow(point) - cropOriginInWindowPx
        return painted.map {
            FieldReelGlyph(
                it.layout,
                crop(it.topLeft),
                Rect(crop(it.slotClip.topLeft), crop(it.slotClip.bottomRight)),
            )
        }
    }
}
