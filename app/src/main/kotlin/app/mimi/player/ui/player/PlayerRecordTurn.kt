package app.mimi.player.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.mimi.player.ui.press.PressSpring

private const val OutgoingFadeMs = 259f
private const val IncomingFadeMs = 178f

internal class PlayerRecordTurn {
    private data class Departure(val direction: Int, val angle: Float, val disc: PlayerDiscArtwork?)

    private var departure by mutableStateOf<Departure?>(null)
    private var elapsed by mutableFloatStateOf(0f)
    private var started = 0L
    private var lastFrame = 0L
    private val sleeveSpring = PlayerSpring(precision = .0005)
    var sleeveScale by mutableFloatStateOf(1f)
        private set

    val active: Boolean get() = departure != null
    val leaving: Boolean get() = active && elapsed < OutgoingFadeMs
    val disc: PlayerDiscArtwork? get() = departure?.disc
    private val move: Float
        get() = PressSpring.CssEasing.transform(
            ((if (leaving) elapsed else elapsed - OutgoingFadeMs) / PressSpring.CssDurationMillis).coerceIn(0f, 1f),
        )
    val offsetX: Float get() = 230f * (departure?.direction ?: 0) * move
    val offsetY: Float get() = 20f * move
    val angle: Float get() = (departure?.angle ?: 0f) + 200f * (departure?.direction ?: 0) * move
    val reveal: Float get() = if (!active || leaving) 1f else move
    val opacity: Float
        get() = when {
            !active -> 1f
            leaving -> 1f - PressSpring.FadeEasing.transform((elapsed / OutgoingFadeMs).coerceIn(0f, 1f))
            else -> PressSpring.FadeEasing.transform(((elapsed - OutgoingFadeMs) / IncomingFadeMs).coerceIn(0f, 1f))
        }

    fun start(direction: Int, angle: Float, disc: PlayerDiscArtwork? = null, now: Long = System.nanoTime()) {
        departure = Departure(if (direction < 0) -1 else 1, angle, disc)
        elapsed = 0f
        started = now
        lastFrame = now
        sleeveSpring.release(sleeveScale, -1.5f)
    }

    fun advance(now: Long) {
        if (!active) return
        if (now < started) {
            started = now
            lastFrame = now
        }
        elapsed = (now - started) / 1_000_000f
        sleeveSpring.advance((now - lastFrame) / 1e9)
        sleeveScale = sleeveSpring.progress
        lastFrame = now
        if (elapsed >= OutgoingFadeMs + PressSpring.CssDurationMillis) clear()
    }

    fun clear() {
        departure = null
        sleeveScale = 1f
    }
}
