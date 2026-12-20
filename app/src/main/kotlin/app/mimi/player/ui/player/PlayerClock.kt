package app.mimi.player.ui.player

import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.mimi.player.core.PlaybackState
import kotlin.math.abs

@Stable
internal class PlayerClock(
    initial: PlaybackState,
    private val workId: String,
    private val trackId: String,
    private val trackDuration: Long,
) {
    private var sample = initial
    private var dragging = false
    private var pendingSeek: Long? = null
    private var seekBeganAt = 0L
    private var renderingSince = 0L
    private var sleepDeadline = 0L
    private var nextSleepTick = 0L
    var duration by mutableLongStateOf(0)
        private set
    var position by mutableLongStateOf(0)
        private set
    var playRequested by mutableStateOf(false)
        private set
    var rendering by mutableStateOf(false)
        private set
    val waiting: Boolean get() = playRequested && !rendering
    var repeat by mutableStateOf(initial.repeat)
        private set
    var sleepLeft by mutableLongStateOf(0L)
        private set
    var sleepTotal by mutableLongStateOf(0L)
        private set

    init {
        update(initial, SystemClock.elapsedRealtimeNanos())
    }

    fun update(value: PlaybackState, now: Long) {
        repeat = value.repeat
        sleepTotal = value.sleepMinutes.coerceAtLeast(0) * 60_000L
        if (sleepDeadline != value.sleepUntilMs) {
            sleepDeadline = value.sleepUntilMs
            nextSleepTick = 0L
            tickSleep(now)
        }
        if (value.workId != workId || value.trackId != trackId) {
            sample = value
            duration = trackDuration.coerceAtLeast(0)
            playRequested = false
            rendering = false
            return
        }
        sample = value
        duration = (value.durationMs.takeIf { it > 0 } ?: trackDuration).coerceAtLeast(0)
        playRequested = value.playRequested
        if (!rendering && value.rendering) renderingSince = value.sampledAtElapsedNanos
        rendering = value.rendering
        val sought = pendingSeek
        if (sought != null && value.sampledAtElapsedNanos >= seekBeganAt && abs(value.positionMs - sought) < 750L) {
            pendingSeek = null
        }
        tick(now)
    }

    /** The frame clock drives the sleep countdown and pointer handoff, never media time. */
    fun tick(now: Long) {
        tickSleep(now)
        if (dragging || sample.workId != workId || sample.trackId != trackId) return
        if (pendingSeek != null && now - seekBeganAt <= 750_000_000L && sample.error.isEmpty()) return
        pendingSeek = null
        position = sample.positionMs.coerceIn(0L, duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
    }

    private fun tickSleep(now: Long) {
        if (sleepDeadline == 0L) {
            sleepLeft = 0L
        } else if (now >= nextSleepTick) {
            sleepLeft = (sleepDeadline - System.currentTimeMillis()).coerceAtLeast(0L)
            nextSleepTick = now + 1_000_000_000L
        }
    }

    fun beginSeek(fraction: Float) {
        dragging = true
        dragSeek(fraction)
    }

    fun dragSeek(fraction: Float) {
        if (dragging) position = (duration.toDouble() * fraction.coerceIn(0f, 1f)).toLong()
    }

    fun dragFromDisc(target: Long) {
        dragging = true
        position = target.coerceIn(0L, duration)
    }

    fun finishSeek(onSeek: (Long) -> Unit) {
        dragging = false
        seek(position, onSeek)
    }

    fun cancelSeek() {
        dragging = false
        tick(SystemClock.elapsedRealtimeNanos())
    }

    fun seek(target: Long, onSeek: (Long) -> Unit) {
        if (duration <= 0) return
        position = target.coerceIn(0L, duration)
        pendingSeek = position
        seekBeganAt = SystemClock.elapsedRealtimeNanos()
        onSeek(position)
    }

    fun spectrum(sample: PlayerSpectrumSample?): PlayerSpectrumSample? =
        sample?.takeIf { rendering && it.sampledAtNanos >= renderingSince }

    fun fraction(): Float = if (duration > 0L) (position.toDouble() / duration).toFloat() else 0f
}
