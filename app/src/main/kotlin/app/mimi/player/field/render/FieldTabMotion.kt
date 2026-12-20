package app.mimi.player.field.render

import kotlin.math.abs
import kotlin.math.min

/** Shared by the window and field compositor. X is in physical pixels and time is Choreographer's clock. */
class FieldTabMotion(val startNanos: Long, direction: Int, private val travelPx: Float) {
    private val direction = direction.also { require(it == -1 || it == 1) }
    private val offsets = spring(direction)
    val durationNanos = offsets.lastIndex * STEP_NANOS

    fun incomingX(frameTimeNanos: Long) = sample(frameTimeNanos) * travelPx / TRAVEL
    fun outgoingX(frameTimeNanos: Long) = (sample(frameTimeNanos) / TRAVEL - direction) * travelPx
    fun incomingAlpha(frameTimeNanos: Long) = (1f - direction * sample(frameTimeNanos) / TRAVEL).coerceIn(0f, 1f)
    fun outgoingAlpha(frameTimeNanos: Long) =
        (1f - abs(sample(frameTimeNanos) / TRAVEL - direction) * 1.25f).coerceIn(0f, 1f)

    internal fun finished(frameTimeNanos: Long) = frameTimeNanos - startNanos >= durationNanos

    private fun sample(frameTimeNanos: Long): Float {
        val frame = ((frameTimeNanos - startNanos).toDouble() / STEP_NANOS).coerceIn(0.0, offsets.lastIndex.toDouble())
        val first = frame.toInt()
        val next = min(first + 1, offsets.lastIndex)
        return offsets[first] + (offsets[next] - offsets[first]) * (frame - first).toFloat()
    }

    private companion object {
        const val STEP_NANOS = 8_000_000L
        const val TRAVEL = 54f

        fun spring(direction: Int): FloatArray {
            val positions = FloatArray(502)
            var x = direction * TRAVEL.toDouble()
            var velocity = 0.0
            positions[0] = x.toFloat()
            var count = 1
            for (step in 0 until 500) {
                repeat(8) {
                    velocity += (-420 * x - 26 * velocity) / 1000
                    x += velocity / 1000
                }
                if (abs(x) < .05 && abs(velocity) < 1) break
                positions[count++] = x.toFloat()
            }
            return positions.copyOf(count + 1)
        }
    }
}
