package app.mimi.player.ui.player

import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import app.mimi.player.ui.press.PressPrint
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.renderSleevePrint

internal val LocalPlayerPhotoBounds = staticCompositionLocalOf<((Rect, Float) -> Unit)?> { null }

/**
 * The measured resting pose of a reference screenshot, supplied only by capture fixtures and
 * the parked deck's warm-up replay. [land] overrides the landing progress when non-null.
 */
internal data class PlayerCoverPose(val pitch: Float, val yaw: Float, val land: Float? = null)

internal val LocalPlayerCoverPose = staticCompositionLocalOf<PlayerCoverPose?> { null }

@Composable
internal fun rememberPlayerCover(model: PlayerModel, sizePx: Int, sharedCover: ImageBitmap? = null): ImageBitmap? {
    val current = model.cover
    if (current != null && (sharedCover == null || minOf(current.width, current.height) >= minOf(sharedCover.width, sharedCover.height))) {
        return current
    }
    if (sharedCover != null) return sharedCover
    val colors = PressTheme.colors
    val tint = PressTheme.tint
    val serif = PressTheme.resources?.serif ?: Typeface.SERIF
    return key(model.workId, model.albumTitle, model.catalogNumber, sizePx, colors, tint, serif) {
        val fallback by produceState<ImageBitmap?>(null) {
            value = renderSleevePrint(
                PressPrint.forWork(model.workId, model.albumTitle, model.catalogNumber),
                PressPrint.firstGlyph(model.albumTitle),
                sizePx.coerceAtLeast(1),
                colors,
                tint,
                serif,
            )
        }
        fallback
    }
}
