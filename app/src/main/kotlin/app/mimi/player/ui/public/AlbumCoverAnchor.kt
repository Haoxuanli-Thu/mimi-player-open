package app.mimi.player.ui.public

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow

/** The album's source artwork in window pixels, captured before the player flight starts. */
@Immutable
data class AlbumCoverAnchor(
    val sharedKey: String,
    val boundsInWindowPx: Rect,
    val cover: ImageBitmap? = null,
    val discBoundsInWindowPx: Rect? = null,
    val discAngleDegrees: Float = 0f,
    val motionAlreadyMarked: Boolean = false,
    /** The cover bitmap is the 60 dp illustration at the sleeve's upper left. */
    val coverIsPrint: Boolean = false,
) {
    companion object {
        fun key(albumId: String): String = "public-album-cover:$albumId"
    }
}

internal fun LayoutCoordinates.artworkWindowBounds(): Rect? {
    if (boundsInWindow().isEmpty) return null
    val topLeft = localToWindow(Offset.Zero)
    val bottomRight = localToWindow(Offset(size.width.toFloat(), size.height.toFloat()))
    return Rect(topLeft.x, topLeft.y, bottomRight.x, bottomRight.y)
}

internal class CoverPlacement(private val albumId: String) {
    var bounds: Rect? = null

    fun capture(image: ImageBitmap?): AlbumCoverAnchor? =
        bounds?.let { AlbumCoverAnchor(AlbumCoverAnchor.key(albumId), it, image) }
}
