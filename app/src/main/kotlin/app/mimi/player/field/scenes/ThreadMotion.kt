package app.mimi.player.field.scenes

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.mimi.player.core.PlaybackState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.sin

/** Bind only to the transport identity resolved by this library scope. A changing
 * shelf selection is unrelated to the elapsed position of the playing item. */
internal data class PlayingCut(val work: String, val track: String, val durationMs: Long) {
    fun matches(s: PlaybackState) = work.isNotBlank() && track.isNotBlank() &&
        work == s.workId && track == s.trackId

    // Like PlayerClock, never extrapolate media time between decoder samples.
    fun fraction(s: PlaybackState): Float {
        if (!matches(s) || s.error.isNotBlank()) return -1f
        val duration = s.durationMs.takeIf { it > 0 } ?: durationMs
        if (duration <= 0L) return -1f
        return (s.positionMs.coerceIn(0L, duration).toDouble() / duration).toFloat()
    }
}

internal data class StrandPose(val fraction: Float, val tension: Float, val seconds: Float)

internal class ThreadMotion(val previous: StrandPose?, position: Float, running: Boolean) {
    var fraction by mutableFloatStateOf(position)
    var seconds by mutableFloatStateOf(0f)
    val tension = Animatable(if (running && previous == null) 1f else 0f)
    val change = Animatable(if (previous == null) 1f else 0f)
}

// Keep only numbers from the outgoing strand. Never retain a previous title or cover.
private class LastThread { var motion: ThreadMotion? = null }

@Composable
internal fun rememberThread(
    samples: StateFlow<PlaybackState>, cut: PlayingCut, active: Boolean, playing: Boolean,
): ThreadMotion {
    val history = remember(samples) { LastThread() }
    val motion = remember(samples, cut.work, cut.track) {
        val tail = Snapshot.withoutReadObservation {
            history.motion?.let { StrandPose(it.fraction, it.tension.value, it.seconds) }
        }
        ThreadMotion(tail, cut.fraction(samples.value), playing)
    }
    SideEffect { history.motion = motion }
    LaunchedEffect(motion, active, cut.durationMs) {
        if (active) samples.collect { sample ->
            if (cut.matches(sample)) motion.fraction = cut.fraction(sample)
        }
    }
    LaunchedEffect(motion, active) {
        if (!active || coroutineContext[MotionDurationScale]?.scaleFactor == 0f) motion.change.snapTo(1f)
        else if (motion.previous != null) motion.change.animateTo(1f, tween(500, easing = LinearEasing))
    }
    LaunchedEffect(motion, playing, active) {
        val target = if (playing) 1f else 0f
        if (!active || coroutineContext[MotionDurationScale]?.scaleFactor == 0f)
            motion.tension.snapTo(target)
        else motion.tension.animateTo(target, spring(dampingRatio = .78f, stiffness = 195f))
    }
    LaunchedEffect(motion, active, playing) {
        if (!playing || !active || coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (isActive) withFrameNanos { frame ->
            val elapsed = frame - last
            // This phase only animates the light and material, never the cursor.
            if (elapsed >= 30_000_000L) {
                motion.seconds = (motion.seconds + elapsed.coerceAtMost(90_000_000L) * 1e-9f) % 120f
                last = frame
            }
        }
    }
    return motion
}

@Composable
internal fun Strand(ui: SceneUi, motion: ThreadMotion) {
    Canvas(Modifier.fillMaxWidth().height(16.dp)) {
        val t = motion.change.value.coerceIn(0f, 1f)
        val old = motion.previous
        val pull = motion.tension.value.coerceIn(0f, 1f)
        if (old == null || t >= 1f) {
            playbackThread(ui.scene, motion.fraction, pull, motion.seconds, ui.bottomLight)
        } else {
            // The previous strand slips out to the right. Unmask the incoming
            // thread from its left eyelet without inventing a transient progress.
            val width = size.width
            val leave = (t / .50f).coerceAtMost(1f)
            val enter = ((t - .24f) / .76f).coerceIn(0f, 1f)
            clipRect {
                if (leave < 1f) translate(left = width * leave * leave) {
                    playbackThread(ui.scene, old.fraction, old.tension, old.seconds, ui.bottomLight)
                }
                if (enter > 0f) clipRect(right = width * enter * (2f - enter)) {
                    val seat = sin(enter * PI).toFloat() * .42f
                    playbackThread(ui.scene, motion.fraction, maxOf(pull, seat), motion.seconds, ui.bottomLight)
                }
            }
        }
    }
}

/** A raking streak only touches the actual ink. SrcAtop is isolated to this
 * small text layer, so no rectangular tint can land on the surrounding floor. */
internal fun Modifier.threadLight(scene: ShelfScene, motion: ThreadMotion, playing: Boolean): Modifier =
    graphicsLayer {
        val entry = ((motion.change.value - .14f) / .66f).coerceIn(0f, 1f)
        alpha = .35f + entry * .65f
        translationY = (1f - entry) * 2.dp.toPx()
        compositingStrategy = if (playing) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.drawWithCache {
        val light = when (scene) {
            ShelfScene.Pixel -> Color(0xff6fffea)
            ShelfScene.Tide -> Color(0xffb4faff)
            ShelfScene.Garden -> Color(0xffffc1c6)
            else -> Color(0xffffc56b)
        }
        val w = 65.dp.toPx()
        val streak = Brush.linearGradient(listOf(light.copy(alpha=0f), light.copy(alpha=.26f),
            light.copy(alpha=0f)), Offset(0f, 0f), Offset(w, w * .35f))
        onDrawWithContent {
            drawContent()
            if (playing) {
                val u = (motion.seconds % 10f) / 2.6f
                if (u in .001f..1f) translate(left = -w + (size.width + w) * u) {
                    drawRect(streak, size = Size(w, size.height), blendMode = BlendMode.SrcAtop)
                }
            }
        }
    }
