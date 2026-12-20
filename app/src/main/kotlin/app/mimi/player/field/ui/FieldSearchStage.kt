package app.mimi.player.field.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.PressSpring
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

data class FieldStageFrame(val topPx: Float, val bottomPx: Float, val overviewDropPx: Float)

/** Route-local measurements and search transform for the app-level field surface. */
@Stable
class FieldStagePose {
    var alpha by mutableFloatStateOf(1f)
        private set
    var translationYPx by mutableFloatStateOf(0f)
        private set
    var frame by mutableStateOf<FieldStageFrame?>(null)
        internal set

    internal fun update(visibility: Float, travelPx: Float) {
        alpha = visibility.coerceIn(0f, 1f)
        translationYPx = (1f - visibility) * travelPx
    }
}

@Composable
internal fun FieldSearchStage(
    active: Boolean,
    reducedMotion: Boolean,
    hasPresentedFrame: () -> Boolean,
    modifier: Modifier,
    stagePose: FieldStagePose? = null,
    content: @Composable (Modifier, Boolean) -> Unit,
) {
    val visibility = remember { Animatable(if (active) 1f else 0f) }
    val reduce by rememberUpdatedState(reducedMotion)
    val hasFrame by rememberUpdatedState(hasPresentedFrame)
    var viewportHeight by remember { mutableIntStateOf(0) }
    var parkedHeight by remember { mutableIntStateOf(0) }
    var waitingForViewport by remember { mutableStateOf(!active) }
    val density = LocalDensity.current
    val imeTolerance = with(density) { 24.dp.roundToPx() }
    val searchTravelPx = with(density) { 14.dp.toPx() }

    LaunchedEffect(active, stagePose, searchTravelPx) {
        val spring = tween<Float>(PressSpring.CssDurationMillis, easing = PressSpring.CssEasing)
        suspend fun snap(to: Float) {
            visibility.snapTo(to)
            stagePose?.update(to, searchTravelPx)
        }
        suspend fun fade(to: Float) {
            visibility.animateTo(to, spring) { stagePose?.update(value, searchTravelPx) }
        }
        if (active) {
            if (waitingForViewport) {
                snap(0f)
                // Keep the same buffer and HUD layout until the keyboard leaves the viewport.
                withTimeoutOrNull(700L) {
                    snapshotFlow { viewportHeight }.first { it >= parkedHeight - imeTolerance }
                }
            }
            parkedHeight = 0
            waitingForViewport = false
            if (!reduce && hasFrame() && visibility.value < 1f) fade(1f)
            else snap(1f)
        } else {
            val wasShowing = !waitingForViewport
            waitingForViewport = true
            if (parkedHeight == 0) parkedHeight = viewportHeight
            if (wasShowing && !reduce && hasFrame()) {
                snap(1f)
                fade(0f)
            } else snap(0f)
        }
    }

    Box(modifier.fillMaxSize().onSizeChanged { viewportHeight = it.height }) {
        val size = if (parkedHeight > 0) {
            Modifier.fillMaxWidth()
                .wrapContentHeight(Alignment.Top, unbounded = true)
                .requiredHeight(with(density) { parkedHeight.toDp() })
        } else Modifier
        val live = active && !waitingForViewport
        val stage = if (!live || visibility.isRunning) {
            size.graphicsLayer {
                val progress = visibility.value
                alpha = progress.coerceIn(0f, 1f)
                translationY = (1f - progress) * searchTravelPx
            }
        } else size
        val semantics = if (live) Modifier else Modifier.semantics { hideFromAccessibility() }
        content(stage.then(semantics), live)
    }
}
