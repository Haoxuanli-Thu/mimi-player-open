package app.mimi.player.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.PressDisc
import app.mimi.player.ui.press.PressTheme
import kotlinx.coroutines.isActive

/** The 22 dp pressing inside the navigation capsule. The host owns the tab's hit target and label. */
@Composable
fun MiniPlayer(
    playing: Boolean,
    modifier: Modifier = Modifier,
    covered: Boolean = false,
    rotorId: String? = null,
) {
    val tint = PressTheme.tint
    var angle by remember { mutableFloatStateOf(0f) }
    val halo = remember(tint) {
        Brush.radialGradient(
            0f to tint.tint.copy(alpha = .4f),
            .6f to tint.tint.copy(alpha = .22f),
            1f to tint.tint.copy(alpha = 0f),
        )
    }
    LaunchedEffect(playing, covered) {
        if (!playing || covered || (coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f) == 0f) return@LaunchedEffect
        var previous = 0L
        while (isActive) {
            withFrameNanos { now ->
                if (previous != 0L) angle = (angle + (now - previous) * (360f / 5_400_000_000f)) % 360f
                previous = now
            }
        }
    }
    Box(modifier.size(22.dp), contentAlignment = Alignment.Center) {
        if (playing) Canvas(Modifier.matchParentSize()) {
            drawCircle(halo, radius = (size.minDimension / 2f) + 12.dp.toPx())
            drawCircle(tint.tint.copy(alpha = .22f), radius = (size.minDimension / 2f) + 3.dp.toPx())
        }
        PressDisc(
            size = 22.dp, tint = tint, label = false, caustic = false,
            isolateBlend = true, rotorId = rotorId, rotation = { angle },
        )
    }
}
