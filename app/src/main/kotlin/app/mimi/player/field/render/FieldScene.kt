package app.mimi.player.field.render

import android.graphics.Typeface

enum class FieldTint { Persimmon, Bottle, Plum, Citron, Cobalt }

data class FieldTrack(
    val id: String,
    val title: String,
    val cover: String? = null,
    val projectId: String? = null,
    val number: Int? = null,
)

data class FieldSection(val start: Int, val cover: String? = null)

data class FieldLane(
    val id: String,
    val title: String,
    val cover: String?,
    val tint: FieldTint,
    val items: List<FieldTrack>,
    val sections: List<FieldSection> = emptyList(),
)

data class FieldSelection(val laneId: String, val trackId: String?, val projectId: String? = null)

/** key identifies the field. Its prefix before '|' separates public and private atlas caches. */
data class FieldScene(
    val key: String,
    val lanes: List<FieldLane>,
    val selection: FieldSelection? = null,
    val instant: Boolean = false,
    val rememberedRows: Map<String, Int> = emptyMap(),
)

data class FieldFonts(val serif: Typeface, val fieldItalic: Typeface, val mono600: Typeface, val mono500: Typeface = mono600)

data class FieldHit(val lane: Int, val row: Int, val annotation: Boolean = false)

data class FieldPoint(val x: Float, val y: Float, val w: Float)

/** Positions the HUD follows from the last presented scene. */
data class FieldOverlayPose(val overview: Float = 0f, val rail: Float = 0f)

/** A deterministic QA tick acknowledged after its frame has been submitted to the window. */
data class FieldReplayFrame(
    val frameTimeNanos: Long,
    val frame: FieldFrame,
    val overlay: FieldOverlayPose,
    val selection: FieldSelection?,
    val frameTopPx: Float,
    val frameBottomPx: Float,
    val visibleSleeves: Int,
)

class FieldFrame internal constructor(
    val lane: Int,
    val row: Int,
    val lanePosition: Float,
    val rowPosition: Float,
    val overviewPosition: Float,
    val overviewTarget: Float,
    val railPosition: Float,
    val width: Int,
    val height: Int,
    val yaw: Float,
    val distance: Float,
    val overviewDepth: Float,
    val maxOverviewDepth: Float,
    val overviewDepthPerDp: Float,
    private val vp: FloatArray,
) {
    /** Transform a world point to stage-local physical pixels. w <= 0 is behind the camera. */
    fun project(x: Float, y: Float, z: Float): FieldPoint {
        val w = vp[3] * x + vp[7] * y + vp[11] * z + vp[15]
        val cx = vp[0] * x + vp[4] * y + vp[8] * z + vp[12]
        val cy = vp[1] * x + vp[5] * y + vp[9] * z + vp[13]
        return FieldPoint((cx / w * .5f + .5f) * width, (.5f - cy / w * .5f) * height, w)
    }
}

/** Writes and reads are serialized only for the small pose copy. The GL thread never allocates a snapshot. */
internal class FieldPresentation {
    private val lock = Any()
    private var valid = false
    private var lane = 0
    private var row = 0
    private var lanePosition = 0f
    private var rowPosition = 0f
    private var overviewPosition = 0f
    private var overviewTarget = 0f
    private var railPosition = 0f
    private var width = 0
    private var height = 0
    private var yaw = 0f
    private var distance = 0f
    private var depth = 0f
    private var maxDepth = 0f
    private var depthPerDp = 0f
    private val vp = FloatArray(16)

    fun publish(state: FieldSimulation) = synchronized(lock) {
        val camera = state.camera
        lane = state.lane
        row = state.row
        lanePosition = state.lanePos.value.toFloat()
        rowPosition = state.rowPos.value.toFloat()
        overviewPosition = state.overview.value.toFloat()
        overviewTarget = state.overviewGoal.toFloat()
        railPosition = state.rail.value.toFloat()
        width = camera.width
        height = camera.height
        yaw = camera.yaw.toFloat()
        distance = camera.distance.toFloat()
        depth = state.overviewDepth.value.toFloat()
        maxDepth = state.maxOverviewDepth.toFloat()
        // Linearize world depth at the camera target, where it follows the finger directly.
        val pitchFactor = kotlin.math.abs(camera.view[9]).coerceAtLeast(.01f)
        depthPerDp = (2 * FieldCamera.TAN_HALF * camera.distance * camera.density / (camera.height * pitchFactor)).toFloat()
        camera.vp.copyInto(vp)
        valid = true
    }

    fun clear() = synchronized(lock) { valid = false }

    fun snapshot(): FieldFrame? = synchronized(lock) {
        if (!valid) null else FieldFrame(lane, row, lanePosition, rowPosition, overviewPosition, overviewTarget,
            railPosition, width, height, yaw, distance, depth, maxDepth, depthPerDp, vp.clone())
    }
}

internal const val SLEEVE_WIDTH = 1.0
internal const val SLEEVE_HEIGHT = 1.0
internal const val SLEEVE_DEPTH = .15
internal const val ROW = .27
internal const val LANE = 1.42
internal const val SECTION_GAP = ROW * 1.7
internal const val ANNOT_HH = .21
internal const val ANNOT_HW = (LANE * 2 - .3) / 2
internal const val FIELD_INSTANCE_LIMIT = 2304

internal fun clamp(value: Double) = value.coerceIn(0.0, 1.0)

internal fun smooth(value: Double): Double {
    val v = clamp(value)
    return v * v * (3 - 2 * v)
}

internal fun back(value: Double): Double {
    val v = clamp(value) - 1
    return 1 + 2.55 * v * v * v + 1.55 * v * v
}

internal class FieldSpring(var value: Double = 0.0, var velocity: Double = 0.0) {
    fun snap(next: Double) {
        value = next
        velocity = 0.0
    }

    // Closed form of a critically damped spring. A changing target keeps the carried velocity.
    fun damp(target: Double, rate: Double, dt: Double) = damp(target, rate, dt, kotlin.math.exp(-rate * dt))

    fun damp(target: Double, rate: Double, dt: Double, decay: Double) {
        val delta = value - target
        val impulse = velocity + rate * delta
        value = target + (delta + impulse * dt) * decay
        velocity = (velocity - rate * impulse * dt) * decay
    }
}
