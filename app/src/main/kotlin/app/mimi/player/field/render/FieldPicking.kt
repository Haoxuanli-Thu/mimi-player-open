package app.mimi.player.field.render

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

internal class FieldAnnotationHits {
    private val items = DoubleArray(24 * 6)
    private var count = 0

    fun clear() { count = 0 }

    fun add(lane: Int, row: Int, x0: Double, x1: Double, y0: Double, y1: Double) {
        val i = count * 6
        items[i] = lane.toDouble()
        items[i + 1] = row.toDouble()
        items[i + 2] = x0
        items[i + 3] = x1
        items[i + 4] = y0
        items[i + 5] = y1
        count++
    }

    fun copyInto(other: FieldAnnotationHits) {
        items.copyInto(other.items, endIndex = count * 6)
        other.count = count
    }

    fun pick(x: Float, y: Float): FieldHit? {
        var distance = Double.POSITIVE_INFINITY
        var best = -1
        for (i in 0 until count * 6 step 6) {
            val x0 = items[i + 2]
            val x1 = items[i + 3]
            if (x < x0 || x > x1 || y < items[i + 4] || y > items[i + 5]) continue
            val next = abs(x - (x0 + x1) / 2)
            if (next < distance) {
                distance = next
                best = i
            }
        }
        return if (best < 0) null else FieldHit(items[best].toInt(), items[best + 1].toInt(), annotation = true)
    }
}

/** Double-buffered ray input. A tap sees only data corresponding to a presented frame. */
internal class FieldPicking {
    private class Capture {
        val view = FloatArray(16)
        val projection = FloatArray(16)
        val sleeves = DoubleArray(FIELD_INSTANCE_LIMIT * STRIDE)
        var count = 0
        var width = 1
        var height = 1
        var overview = 0.0
        val annotations = FieldAnnotationHits()
    }

    private val lock = Any()
    private var next = Capture()
    private var shown = Capture()

    fun publish(state: FieldSimulation, annotations: FieldAnnotationHits) {
        val capture = next
        val camera = state.camera
        capture.width = camera.width
        capture.height = camera.height
        capture.overview = state.overview.value
        camera.view.copyInto(capture.view)
        camera.projection.copyInto(capture.projection)
        annotations.copyInto(capture.annotations)
        val active = state.activeCases
        val data = capture.sleeves
        val eye = camera.eye
        var i = 0
        for (index in active.indices) {
            val s = active[index]
            if (!s.real) continue
            val a = s.tilt.value + state.neighbours.tilt(s.lane, s.row)
            val halfDepth = SLEEVE_DEPTH * state.spanZ(index) / 2
            val pivot = if (a >= 0) halfDepth else -halfDepth
            val co = cos(-a)
            val sin = sin(-a)
            val y = eye[1] - s.y
            val z = eye[2] - s.z - state.offsetZ(index) - pivot
            data[i++] = s.lane.toDouble()
            data[i++] = s.row.toDouble()
            data[i++] = eye[0] - s.lane * LANE - state.offsetX(index) - state.neighbours.shift(s.lane)
            data[i++] = y * co - z * sin
            data[i++] = y * sin + z * co + pivot
            data[i++] = co
            data[i++] = sin
            data[i++] = SLEEVE_HEIGHT * s.grow
            data[i++] = SLEEVE_WIDTH * state.spanX(index) / 2
            data[i++] = halfDepth
        }
        capture.count = i
        synchronized(lock) {
            next = shown
            shown = capture
        }
    }

    fun clear() = synchronized(lock) {
        shown.count = 0
        shown.annotations.clear()
    }

    /** Copy only the tapped instance and its current view basis from the last submitted frame. */
    fun caseCamera(lane: Int, row: Int, left: Float, top: Float): CaseCamera? = synchronized(lock) {
        val frame = shown
        val s = frame.sleeves
        val p = frame.projection
        val v = frame.view
        for (i in 0 until frame.count step STRIDE) {
            if (s[i].toInt() != lane || s[i + 1].toInt() != row) continue
            val h = s[i+7].toFloat()
            val x = -s[i+2].toFloat()
            val y = h/2 - s[i+3].toFloat()
            val z = -s[i+4].toFloat()
            val co = s[i+5].toFloat()
            val sn = s[i+6].toFloat()
            val yx = co*v[4] - sn*v[8]
            val yy = co*v[5] - sn*v[9]
            val yz = co*v[6] - sn*v[10]
            val zx = sn*v[4] + co*v[8]
            val zy = sn*v[5] + co*v[9]
            val zz = sn*v[6] + co*v[10]
            // The field always faces the camera. The non-singular trace gives q.w directly.
            val r = .5f * kotlin.math.sqrt((1f + v[0] + yy + zz).coerceAtLeast(.0001f))
            return@synchronized CaseCamera(
                left + (1f - p[8]) * frame.width / 2, top + (1f + p[9]) * frame.height / 2,
                p[0] * frame.width / 2, x*v[0] + y*yx + z*zx, x*v[1] + y*yy + z*zy,
                x*v[2] + y*yz + z*zz, s[i+8].toFloat()*2f, h, s[i+9].toFloat()*2f,
                v[4], v[5], v[6], (yz - zy)/(4*r), (zx - v[2])/(4*r), (v[1] - yx)/(4*r), r,
            )
        }
        null
    }

    fun pick(x: Float, y: Float): FieldHit? = synchronized(lock) {
        val frame = shown
        if (frame.overview > .12) frame.annotations.pick(x, y)?.let { return@synchronized it }

        val p = frame.projection
        if (frame.count == 0 || p[0] == 0f) return@synchronized null
        val dx = (x / frame.width.toDouble() * 2 - 1 + p[8]) / p[0]
        val dy = (1 - y / frame.height.toDouble() * 2 + p[9]) / p[5]
        val v = frame.view
        val vx = v[0] * dx + v[1] * dy - v[2]
        val vy = v[4] * dx + v[5] * dy - v[6]
        val vz = v[8] * dx + v[9] * dy - v[10]
        val sleeves = frame.sleeves
        var best = -1
        var bestT = Double.POSITIVE_INFINITY
        for (i in 0 until frame.count step STRIDE) {
            if (sleeves[i + 7] <= 0) continue
            val co = sleeves[i + 5]
            val sin = sleeves[i + 6]
            val ry = vy * co - vz * sin
            val rz = vy * sin + vz * co
            var t0 = 0.0
            var t1 = bestT
            for (axis in 0..2) {
                val origin = sleeves[i + 2 + axis]
                val d: Double
                val low: Double
                val high: Double
                when (axis) {
                    0 -> { d = vx; low = -sleeves[i + 8]; high = sleeves[i + 8] }
                    1 -> { d = ry; low = 0.0; high = sleeves[i + 7] }
                    else -> { d = rz; low = -sleeves[i + 9]; high = sleeves[i + 9] }
                }
                if (abs(d) < 1e-6) {
                    if (origin in low..high) continue
                    t1 = -1.0
                    break
                }
                val a = (low - origin) / d
                val b = (high - origin) / d
                t0 = max(t0, min(a, b))
                t1 = min(t1, max(a, b))
                if (t0 > t1) break
            }
            if (t0 <= t1 && t0 < bestT) {
                bestT = t0
                best = i
            }
        }
        if (best < 0) null else FieldHit(sleeves[best].toInt(), sleeves[best + 1].toInt())
    }

    companion object {
        private const val STRIDE = 10
    }
}
