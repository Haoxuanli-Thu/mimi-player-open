package app.mimi.player.ui.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlin.math.abs

private const val CollapseTravel = 520f

internal data class PlayerCollapseArtwork(
    val sleeve: Rect,
    val disc: Rect,
    val angle: Float,
    val target: PlayerFlightOrigin?,
)

internal class PlayerCollapse {
    private val returning = PlayerSpring(target = 0.0)
    private val closing = PlayerSpring()
    private var spring: PlayerSpring? = null
    private var lastFrame = 0L
    var artwork by mutableStateOf<PlayerCollapseArtwork?>(null)
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var committed = false
        private set
    val settling: Boolean get() = spring != null

    fun hold(snapshot: () -> PlayerCollapseArtwork): Float {
        if (artwork == null) artwork = snapshot()
        spring = null
        return progress
    }

    fun drag(offset: Float, deltaDp: Float) {
        progress = (offset + deltaDp / CollapseTravel).coerceIn(0f, 1f)
    }

    fun release(commit: Boolean, velocityDpPerSecond: Float, now: Long) {
        committed = commit
        lastFrame = now
        spring = (if (commit) closing else returning).also { it.release(progress, velocityDpPerSecond / CollapseTravel) }
    }

    fun advance(now: Long): Boolean {
        val current = spring ?: return false
        current.advance((now - lastFrame) / 1e9)
        lastFrame = now
        progress = current.progress
        if (!current.isSettled) return false
        spring = null
        if (!committed) artwork = null
        return true
    }
}

internal fun Modifier.collapsePlayer(
    collapse: PlayerCollapse,
    canStart: () -> Boolean,
    reduced: () -> Boolean,
    snapshot: () -> PlayerCollapseArtwork,
    onProgress: (Float) -> Unit,
    onClose: () -> Unit,
): Modifier = pointerInput(collapse) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = true)
        if (!canStart() || collapse.committed) return@awaitEachGesture
        val still = reduced()
        val samples = VelocityTracker()
        samples.addPosition(down.uptimeMillis, down.position)
        var offset = 0f
        var accepted = !still && collapse.artwork != null
        if (accepted) offset = collapse.hold(snapshot)
        var traveled = 0f
        var lastMove = down.uptimeMillis
        var released = false
        try {
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (change.isConsumed) break
                val delta = (change.position - down.position) / density
                if (!accepted && delta.getDistance() >= 8f) {
                    if (delta.y <= abs(delta.x)) break
                    accepted = true
                    if (!still) offset = collapse.hold(snapshot)
                }
                if (change.pressed && change.position != change.previousPosition) {
                    samples.addPosition(change.uptimeMillis, change.position)
                    lastMove = change.uptimeMillis
                }
                if (accepted) {
                    traveled = delta.y + offset * CollapseTravel
                    if (!still) {
                        collapse.drag(offset, delta.y)
                        onProgress(collapse.progress)
                    }
                    change.consume()
                }
                if (!change.pressed) {
                    released = true
                    val velocity = if (change.uptimeMillis - lastMove <= 80L) samples.calculateVelocity().y / density else 0f
                    val commit = traveled > 0f && (traveled / CollapseTravel > .45f || velocity > 900f)
                    if (accepted && still && commit) onClose()
                    if (accepted && !still) collapse.release(commit, velocity, System.nanoTime())
                    break
                }
            }
        } finally {
            if (accepted && !still && !released) collapse.release(false, 0f, System.nanoTime())
        }
    }
}
