package app.mimi.player.field.ui

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sign

internal data class MotionFrame(
    var lane: Float,
    var row: Float,
    var overview: Float,
    var depth: Float = 0f,
    var maxDepth: Float = 0f,
    var depthPerDp: Float = 0f,
)

internal data class MotionHit(val position: Position, val annotation: Boolean)

/** Drag positions use NaN to release direct control while retaining the current target. */
internal interface FieldMotion {
    fun frame(): MotionFrame?
    fun overviewPosition(fallback: Float): Float = frame()?.overview ?: fallback
    fun pick(x: Float, y: Float): MotionHit?
    fun select(position: Position, ripple: Boolean)
    fun pulseSelection()
    fun touch()
    fun stopRowVelocity()
    fun setLaneTarget(target: Float)
    fun setRowTarget(target: Float)
    fun setOverviewTarget(target: Float)
    fun setLaneDrag(position: Float)
    fun setRowDrag(position: Float)
    fun setOverviewDrag(position: Float)
    fun setOverviewDepthDrag(depth: Float)
    fun releaseLane(target: Float, velocity: Float)
    fun releaseRow(target: Float, velocity: Float)
    fun releaseOverview(target: Float, velocity: Float)
    fun releaseOverviewDepth(target: Float, velocity: Float)
    fun setRailDragging(dragging: Boolean)
}

internal enum class FieldFeedback { Tick, Confirm }
internal enum class RailKey { Previous, Next, First, Last }

internal class FieldInteraction(
    private val catalog: FieldCatalog,
    private val motion: FieldMotion,
    private val memory: FieldMemory,
    private val now: () -> FieldNow,
    private val onSelection: (Position) -> Unit,
    private val feedback: (FieldFeedback) -> Unit,
    private val onPlay: (FieldPlay) -> Unit,
    initial: Position? = null,
    saveInitial: Boolean = true,
) {
    private val remembered = memory.restore(catalog)
    private val hiddenGeneration = memory.hiddenGeneration
    private val rows = rowsForCatalog()
    private val dragBuffer = Drag()
    private val pinchBuffer = Pinch()
    private var drag: Drag? = null
    private var pinch: Pinch? = null
    private var railTarget = Float.NaN
    private var lastRailTick = -100L
    private var overviewGoal = 0f
    private var locatedTrack: FieldNow? = null
    private var locatedPosition: Position? = null

    var selected = initial ?: catalog.initialPosition(remembered, locateNow())
        private set

    var selectionIsRailPreview = false
        private set

    val rememberedRows: Map<String, Int> get() = buildMap {
        rows.forEachIndexed { lane, row ->
            if (row >= 0) put(catalog.lanes[lane].id, row)
        }
    }
    val isReturning: Boolean get() = remembered != null

    init {
        if (saveInitial) rememberSelection()
    }

    fun begin(x: Float, y: Float) {
        dragBuffer.start(x, y, motion.frame(), selected)
        drag = dragBuffer
        motion.stopRowVelocity()
        motion.touch()
    }

    fun move(x: Float, y: Float, timeMs: Long, width: Float) {
        val current = drag ?: return
        val dx = x - current.x
        val dy = y - current.y
        if (current.axis == null && hypot(dx, dy) > 9f) {
            current.axis = when {
                overviewPosition() > .5f -> Axis.Pan
                abs(dy) > abs(dx) * 1.1f -> Axis.Row
                else -> Axis.Lane
            }
        }
        current.samples.push(timeMs, x, y)
        when (val axis = current.axis) {
            Axis.Row -> {
                val row = rubberBand(current.row - dy / RowPitch, maxRow(selected.lane))
                current.position = row
                motion.setRowDrag(row)
                choose(selected.lane, row.roundToInt())
            }
            Axis.Lane, Axis.Pan -> {
                val lane = rubberBand(current.lane - dx / lanePitch(width, axis), catalog.lanes.lastIndex)
                current.position = lane
                motion.setLaneDrag(lane)
                if (axis == Axis.Pan && current.maxDepth > 0f) {
                    val depth = (current.depth - dy * current.depthPerDp).coerceIn(0f, current.maxDepth)
                    if (!current.depthDragging || depth != current.depthPosition) {
                        current.depthPosition = depth
                        current.depthDragging = true
                        motion.setOverviewDepthDrag(depth)
                    }
                }
            }
            null -> Unit
        }
        motion.touch()
    }

    fun end(x: Float, y: Float, width: Float, density: Float, tapped: Boolean) {
        val current = drag ?: return
        drag = null
        when (val axis = current.axis) {
            Axis.Row -> {
                val velocity = (-current.samples.velocityY() / RowPitch).coerceIn(-40f, 40f)
                val row = (current.position + velocity * .16f).roundToInt().coerceIn(0, maxRow(selected.lane))
                motion.releaseRow(row.toFloat(), velocity * .6f)
                choose(selected.lane, row)
            }
            Axis.Lane, Axis.Pan -> {
                val velocity = -current.samples.velocityX() / lanePitch(width, axis)
                val lead = if (axis == Axis.Lane && abs(velocity) > .55f) sign(velocity) * .5f else velocity * .25f
                var lane = (current.position + lead).roundToInt()
                if (axis == Axis.Lane) lane = lane.coerceIn(floor(current.lane).toInt() - 1, ceil(current.lane).toInt() + 1)
                lane = lane.coerceIn(catalog.lanes.indices)
                motion.releaseLane(lane.toFloat(), velocity * .5f)
                if (current.depthDragging) {
                    val depthSpeed = -current.samples.velocityY() * current.depthPerDp
                    val depth = (current.depthPosition + depthSpeed * .25f).coerceIn(0f, current.maxDepth)
                    motion.releaseOverviewDepth(depth, depthSpeed * .5f)
                }
                changeRow(lane, rowFor(lane))
            }
            null -> if (tapped) tap(x * density, y * density)
        }
        motion.touch()
    }

    fun beginPinch(span: Float) {
        if (drag?.depthDragging == true) motion.setOverviewDepthDrag(Float.NaN)
        drag = null
        motion.setRowDrag(Float.NaN)
        motion.setLaneDrag(Float.NaN)
        val position = overviewPosition()
        pinchBuffer.start(span, position)
        pinch = pinchBuffer
        motion.setOverviewDrag(position)
        motion.touch()
    }

    fun movePinch(span: Float, timeMs: Long) {
        val current = pinch ?: return
        val raw = current.startOverview - 1.15f * ln(span.coerceAtLeast(8f) / current.startSpan)
        val position = when {
            raw < 0f -> -.12f * (1f - 1f / (1f - raw * 5f))
            raw > 1f -> 1f + .12f * (1f - 1f / (1f + (raw - 1f) * 5f))
            else -> raw
        }
        current.samples.push(timeMs, position, 0f)
        current.position = position
        overviewGoal = position.coerceIn(0f, 1f)
        motion.setOverviewDrag(position)
        motion.touch()
    }

    fun endPinch(timeMs: Long) {
        val current = pinch ?: return
        pinch = null
        val velocity = current.samples.velocityX(timeMs - 99).coerceIn(-2.5f, 2.5f)
        overviewGoal = (current.position + velocity * .08f).coerceIn(0f, 1f)
        motion.releaseOverview(overviewGoal, velocity)
        motion.touch()
    }

    fun toggleOverview() = setOverview(overviewGoal < .5f)

    private fun setOverview(on: Boolean) {
        if (pinch != null) {
            pinch = null
            motion.releaseOverview(if (on) 1f else 0f, 0f)
        }
        overviewGoal = if (on) 1f else 0f
        motion.setOverviewTarget(overviewGoal)
        motion.touch()
        feedback(FieldFeedback.Tick)
    }

    fun beginRail(x: Float, width: Float, timeMs: Long) {
        if (catalog.lanes.size < 2) return
        railTarget = selected.lane.toFloat()
        motion.setRailDragging(true)
        moveRail(x, width, timeMs)
    }

    fun moveRail(x: Float, width: Float, timeMs: Long) {
        if (railTarget.isNaN()) return
        val span = width - 2 * RailPadding
        val target = if (span > 0f) ((x - RailPadding) / span).coerceIn(0f, 1f) * catalog.lanes.lastIndex else 0f
        railTarget = target
        motion.setLaneTarget(target)
        val lane = target.roundToInt()
        if (lane != selected.lane) {
            val row = rowFor(lane)
            motion.setRowTarget(row.toFloat())
            choose(lane, row, quiet = true, railPreview = true)
            if (timeMs - lastRailTick > 45) {
                lastRailTick = timeMs
                feedback(FieldFeedback.Tick)
            }
        }
        motion.touch()
    }

    fun endRail() {
        val target = railTarget
        if (target.isNaN()) return
        railTarget = Float.NaN
        val lane = target.roundToInt()
        motion.setRailDragging(false)
        motion.setLaneTarget(lane.toFloat())
        changeRow(lane, rowFor(lane), quiet = true)
        motion.pulseSelection()
        feedback(FieldFeedback.Confirm)
        motion.touch()
    }

    fun railKey(key: RailKey) {
        goLane(when (key) {
            RailKey.Previous -> selected.lane - 1
            RailKey.Next -> selected.lane + 1
            RailKey.First -> 0
            RailKey.Last -> catalog.lanes.lastIndex
        })
    }

    fun goLane(lane: Int) {
        val target = lane.coerceIn(catalog.lanes.indices)
        motion.setLaneTarget(target.toFloat())
        changeRow(target, rowFor(target))
        motion.touch()
    }

    fun scroll(horizontal: Float, vertical: Float, zoom: Boolean) {
        if (zoom) {
            overviewGoal = (overviewGoal + vertical.coerceIn(-40f, 40f) * .012f).coerceIn(0f, 1f)
            motion.setOverviewTarget(overviewGoal)
        } else if (abs(horizontal) > abs(vertical)) {
            goLane(selected.lane + sign(horizontal).toInt())
        } else {
            changeRow(selected.lane, (selected.row + sign(vertical).toInt()).coerceIn(0, maxRow(selected.lane)))
        }
        motion.touch()
    }

    fun play(fromSleeve: Boolean) {
        val track = catalog.lanes[selected.lane].tracks[selected.row]
        onPlay(FieldPlay(track.projectId, track.item.id, fromSleeve))
    }

    private fun tap(x: Float, y: Float) {
        val hit = motion.pick(x, y) ?: return
        val overview = overviewPosition()
        if (hit.annotation && overview > .12f) {
            setOverview(false)
            goLane(hit.position.lane)
        } else if (!hit.annotation && overview <= .5f) {
            val track = catalog.lanes[hit.position.lane].tracks[hit.position.row]
            onPlay(FieldPlay(track.projectId, track.item.id, fromSleeve = true))
        } else if (!hit.annotation) {
            if (overview > .5f) setOverview(false)
            motion.setLaneTarget(hit.position.lane.toFloat())
            changeRow(hit.position.lane, hit.position.row)
        }
    }

    private fun overviewPosition() = motion.overviewPosition(overviewGoal)

    private fun lanePitch(width: Float, axis: Axis): Float {
        val o = overviewPosition().coerceIn(0f, 1f)
        val smooth = o * o * (3f - 2f * o)
        return (if (axis == Axis.Pan) width / 5f else width * (.62f - .42f * smooth)).coerceAtLeast(1f)
    }

    private fun maxRow(lane: Int) = catalog.lanes[lane].tracks.lastIndex

    private fun locateNow(): Position? {
        val track = now()
        val previous = locatedTrack
        if (previous == null || previous.projectId != track.projectId || previous.trackId != track.trackId) {
            locatedTrack = track
            locatedPosition = catalog.find(track.projectId, track.trackId)
        }
        return locatedPosition
    }

    private fun rowFor(lane: Int): Int {
        val rememberedRow = rows[lane]
        val row = if (rememberedRow >= 0) rememberedRow else locateNow()?.takeIf { it.lane == lane }?.row ?: 0
        return row.coerceIn(0, maxRow(lane))
    }

    private fun rowsForCatalog(): IntArray {
        val previous = remembered ?: return IntArray(catalog.lanes.size) { -1 }
        if (previous.catalog === catalog) return previous.rows
        return IntArray(catalog.lanes.size) { lane ->
            val oldLane = previous.catalog.laneIndex(catalog.lanes[lane].id)
            if (oldLane >= 0) previous.rows[oldLane] else -1
        }
    }

    private fun changeRow(lane: Int, row: Int, quiet: Boolean = false) {
        motion.setRowTarget(row.toFloat())
        choose(lane, row, quiet)
    }

    private fun choose(lane: Int, row: Int, quiet: Boolean = false, railPreview: Boolean = false) {
        val position = catalog.position(lane, row.coerceIn(0, maxRow(lane)))
        if (selected == position) return
        val laneChanged = selected.lane != lane
        selected = position
        selectionIsRailPreview = railPreview
        rememberSelection()
        motion.select(position, ripple = !railPreview)
        if (!quiet) feedback(if (laneChanged) FieldFeedback.Confirm else FieldFeedback.Tick)
        onSelection(position)
    }

    fun rememberSelection() {
        rows[selected.lane] = selected.row
        memory.save(catalog, selected, rows, hiddenGeneration)
    }

    private enum class Axis { Row, Lane, Pan }

    private class Drag {
        var x = 0f
        var y = 0f
        var row = 0f
        var lane = 0f
        var depth = 0f
        var maxDepth = 0f
        var depthPerDp = 0f
        var axis: Axis? = null
        var position = 0f
        var depthPosition = 0f
        var depthDragging = false
        val samples = Samples(windowMs = 90, minKept = 2)

        fun start(x: Float, y: Float, frame: MotionFrame?, selected: Position) {
            this.x = x
            this.y = y
            row = frame?.row ?: selected.row.toFloat()
            lane = frame?.lane ?: selected.lane.toFloat()
            depth = frame?.depth ?: 0f
            maxDepth = frame?.maxDepth ?: 0f
            depthPerDp = frame?.depthPerDp ?: 0f
            axis = null
            position = 0f
            depthPosition = depth
            depthDragging = false
            samples.reset()
        }
    }

    private class Pinch {
        var startSpan = 0f
        var startOverview = 0f
        var position = 0f
        val samples = Samples(capacity = 8)

        fun start(span: Float, overview: Float) {
            startSpan = span.coerceAtLeast(8f)
            startOverview = overview.coerceIn(0f, 1f)
            position = overview
            samples.reset()
        }
    }

    private class Samples(
        private val capacity: Int = 32,
        private val windowMs: Int = Int.MAX_VALUE,
        private val minKept: Int = 0,
    ) {
        private val times = LongArray(capacity)
        private val xs = FloatArray(capacity)
        private val ys = FloatArray(capacity)
        private var first = 0
        private var count = 0

        fun reset() {
            first = 0
            count = 0
        }

        fun push(time: Long, x: Float, y: Float) {
            if (count == capacity) removeOldest()
            val index = (first + count) % capacity
            times[index] = time
            xs[index] = x
            ys[index] = y
            count++
            while (count > minKept && time - times[first] > windowMs) removeOldest()
        }

        fun velocityX(after: Long = Long.MIN_VALUE) = velocity(xs, after)
        fun velocityY() = velocity(ys, Long.MIN_VALUE)

        private fun velocity(values: FloatArray, after: Long): Float {
            while (count > 0 && times[first] < after) removeOldest()
            if (count < 2) return 0f
            val last = (first + count - 1) % capacity
            val elapsed = times[last] - times[first]
            return if (elapsed > 0) (values[last] - values[first]) * 1000f / elapsed else 0f
        }

        private fun removeOldest() {
            first = (first + 1) % capacity
            count--
        }
    }

    private companion object {
        const val RowPitch = 46f
        fun rubber(distance: Float) = .55f * (1f - 1f / (distance * .9f + 1f))
        fun rubberBand(position: Float, max: Int): Float = when {
            position < 0f -> -rubber(-position)
            position > max -> max + rubber(position - max)
            else -> position
        }
    }
}

internal const val RailPadding = 8f
