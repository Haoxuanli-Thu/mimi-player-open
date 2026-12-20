package app.mimi.player.ui.player

import app.mimi.player.ui.press.PressSpring
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min

internal data class PlayerStageGeometry(
    val sleeveSize: Float,
    val sleeveLeft: Float,
    val sleeveTop: Float,
    val discSize: Float,
    val discLeft: Float,
    val discTop: Float,
    val depth: Float,
)

// The label remains clear of both the sleeve and the right edge, even during projection.
internal fun playerStageGeometry(room: Float, width: Float): PlayerStageGeometry {
    val diameter = min(width * .88f, room * .96f).coerceAtLeast(1f)
    val center = min(width * .74f, width * .52f + diameter * .25f)
    val sleeve = minOf(width * .5f, diameter * .73f, center - diameter * .195f - width * .04f)
    val top = (room - diameter) / 2
    return PlayerStageGeometry(
        sleeveSize = sleeve,
        sleeveLeft = width * .04f,
        sleeveTop = top + (diameter - sleeve) / 2 + diameter * .04f,
        discSize = diameter,
        discLeft = center - diameter / 2,
        discTop = top,
        depth = sleeve * .075f,
    )
}

internal fun hiddenStageGeometry(room: Float, width: Float) = playerStageGeometry(room, width)

internal const val DISC_FLIGHT_DELAY_MS = 40

/** The 2.7.1 cover flight and sleeve return advance in steps of no more than 4 ms. */
internal class PlayerSpring(private val target: Double = 1.0, private val precision: Double = .001) {
    private var position = 0.0
    private var velocity = 0.0
    val progress: Float get() = position.toFloat()
    var isSettled = target == 0.0
        private set

    fun release(position: Float, velocity: Float) {
        this.position = position.toDouble()
        this.velocity = velocity.toDouble()
        isSettled = this.position == target && this.velocity == 0.0
    }

    fun advance(seconds: Double) {
        if (isSettled || seconds <= 0.0) return
        val elapsed = seconds.coerceAtMost(.05)
        val steps = ceil(elapsed / .004).toInt().coerceAtLeast(1)
        val step = elapsed / steps
        repeat(steps) {
            velocity += (PressSpring.Stiffness * (target - position) - PressSpring.Damping * velocity) * step
            position += velocity * step
        }
        if (abs(target - position) < precision && abs(velocity) < precision * 20) {
            position = target
            velocity = 0.0
            isSettled = true
        }
    }
}
