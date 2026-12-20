package app.mimi.player.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.PressColors
import app.mimi.player.ui.press.PressSpring
import kotlinx.coroutines.delay
import kotlin.math.hypot
import kotlin.coroutines.coroutineContext

internal data class HiddenEntryVeil(val epoch: Long, val boundsInRoot: Rect)

@Composable
internal fun HiddenRoomVeil(entry: HiddenEntryVeil, onFinished: () -> Unit) {
    val finish by rememberUpdatedState(onFinished)
    val radiusProgress = remember(entry) { Animatable(0f) }
    val opacity = remember(entry) { Animatable(1f) }
    var localOrigin by remember { mutableStateOf(Offset.Zero) }
    var holdsInput by remember(entry) { mutableStateOf(true) }
    LaunchedEffect(entry) {
        if (coroutineContext[MotionDurationScale]?.scaleFactor != 0f) {
            radiusProgress.animateTo(1f, tween(PressSpring.CssDurationMillis, easing = PressSpring.CssEasing))
            delay(160)
            holdsInput = false
            opacity.animateTo(0f, tween(360, easing = PressSpring.FadeEasing))
        }
        finish()
    }
    Canvas(
        Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
            .clipToBounds()
            .onGloballyPositioned { localOrigin = it.positionInRoot() }
            .graphicsLayer { alpha = opacity.value }
            .then(if (holdsInput) InactiveSurface else Modifier),
    ) {
        val center = entry.boundsInRoot.center - localOrigin
        val reach = hypot(maxOf(center.x, size.width - center.x), maxOf(center.y, size.height - center.y))
        val radius = ((reach + 4.dp.toPx()) * radiusProgress.value).coerceAtLeast(0f)
        drawCircle(PressColors.Dark.canvas, radius, center)
    }
}
