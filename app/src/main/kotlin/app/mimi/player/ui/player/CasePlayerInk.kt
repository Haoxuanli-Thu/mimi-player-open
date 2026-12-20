package app.mimi.player.ui.player

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The parked field deck has time to print static ink at native resolution before the first tap. */
internal val LocalCaseDeck = compositionLocalOf { false }

@Composable
internal fun rememberCaseInk(
    width: Int,
    height: Int,
    vararg keys: Any?,
    print: (Canvas) -> Unit,
): State<Bitmap?> = key(width, height, *keys) {
    produceState<Bitmap?>(null) {
        if (width <= 0 || height <= 0) return@produceState
        value = withContext(Dispatchers.Default) {
            val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            image.density = Bitmap.DENSITY_NONE
            print(Canvas(image))
            image.prepareToDraw()
            image
        }
    }
}
