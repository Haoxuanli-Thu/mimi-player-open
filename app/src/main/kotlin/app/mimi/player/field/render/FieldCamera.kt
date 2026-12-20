package app.mimi.player.field.render

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// Pinch can rest at any zoom. Only reclaim the track row's space once overview
// has replaced it, keeping the camera frame and Compose labels in sync.
internal fun overviewDropFraction(overview: Double) = clamp((overview - .5) / .2)

internal class FieldCamera {
    var width = 1
    var height = 1
    var density = 1.0
    val eye = DoubleArray(3)
    val view = FloatArray(16)
    val projection = FloatArray(16)
    val vp = FloatArray(16)
    val target = DoubleArray(3)
    var distance = 8.8
        private set
    var yaw = 0.0
        private set

    private val fit = DoubleArray(3)
    private val bounds = FloatArray(6)
    private val top = FieldSpring()
    private val bottom = FieldSpring()
    private var topGoal = 0.0
    private var bottomGoal = 0.0
    private var drop = 0.0
    private var measured = false
    val headerBottomPx get() = if (measured) topGoal else 0.0
    private var centre = 0.0
    private var freeHeight = 0.0
    private val frustum = FloatArray(6 * 4)
    var minX = 0.0
        private set
    var maxX = 0.0
        private set
    var minZ = 0.0
        private set
    var maxZ = 0.0
        private set

    fun setFrame(topPx: Double, bottomPx: Double, dropPx: Double, reduced: Boolean) {
        topGoal = topPx
        bottomGoal = bottomPx
        drop = dropPx
        if (!measured || reduced) {
            top.snap(topGoal)
            bottom.snap(bottomGoal)
            measured = true
        }
    }

    fun stepFrame(dt: Double): Boolean {
        if (!measured) return false
        top.damp(topGoal, 10.0, dt)
        bottom.damp(bottomGoal, 10.0, dt)
        val limit = .3 * density
        return abs(top.value - topGoal) > limit || abs(bottom.value - bottomGoal) > limit
    }

    fun frameTop() = if (measured) top.value else height * .16
    fun frameBottom(overview: Double) = if (measured) bottom.value + drop * overviewDropFraction(overview) else height * .7

    @JvmOverloads
    fun update(lane: Double, rowZ: Double, overview: Double, laneCount: Int, widestZ: Double, overviewDepth: Double = 0.0) {
        val t = when {
            overview < 0 -> overview * .4
            overview > 1 -> 1 + (overview - 1) * .4
            else -> smooth(overview)
        }
        val y0 = frameTop()
        val y1 = frameBottom(overview)
        centre = (y0 + y1) / 2
        freeHeight = max(y1 - y0, height * .3)
        val x = lane * LANE
        val fitDistance = if (t != 0.0) fitOverview(lane, laneCount, widestZ, overviewDepth) else 8.8
        target[0] = x + (fit[0] - x) * t
        target[1] = .35 + (fit[1] - .35) * t
        target[2] = rowZ + (fit[2] - rowZ) * t
        distance = 8.8 + (fitDistance - 8.8) * t
        yaw = (-19 + 9 * t) * PI / 180
        pose(target, distance, (53 + 15 * t) * PI / 180, yaw)
        for (axis in 0..2) for (side in 0..1) {
            val sign = if (side == 0) 1f else -1f
            val plane = (axis * 2 + side) * 4
            for (column in 0..3) frustum[plane + column] = vp[column * 4 + 3] + sign * vp[column * 4 + axis]
        }
    }

    /** Footprint of the visible frustum on the slab containing all sleeve and shadow vertices. */
    fun measureFootprint() {
        minX = Double.POSITIVE_INFINITY
        maxX = Double.NEGATIVE_INFINITY
        minZ = Double.POSITIVE_INFINITY
        maxZ = Double.NEGATIVE_INFINITY
        for (corner in 0..3) {
            val nx = if (corner and 1 == 0) -1.0 else 1.0
            val ny = if (corner and 2 == 0) -1.0 else 1.0
            val dx = (nx + projection[8]) / projection[0]
            val dy = (ny + projection[9]) / projection[5]
            val vx = view[0] * dx + view[1] * dy - view[2]
            val vy = view[4] * dx + view[5] * dy - view[6]
            val vz = view[8] * dx + view[9] * dy - view[10]
            for (edge in 0..1) {
                val y = if (edge == 0) -1.0 else 2.5
                val t = if (abs(vy) < .001) 120.0 else ((y - eye[1]) / vy).coerceIn(.3, 120.0)
                val x = eye[0] + vx * t
                val z = eye[2] + vz * t
                minX = min(minX, x)
                maxX = max(maxX, x)
                minZ = min(minZ, z)
                maxZ = max(maxZ, z)
            }
        }
    }

    /** A box is outside only if even its closest point is behind one of the six clip planes. */
    fun includes(x0: Double, y0: Double, z0: Double, x1: Double, y1: Double, z1: Double): Boolean {
        for (p in frustum.indices step 4) {
            val a = frustum[p]
            val b = frustum[p + 1]
            val c = frustum[p + 2]
            val x = if (a >= 0) x1 else x0
            val y = if (b >= 0) y1 else y0
            val z = if (c >= 0) z1 else z0
            if (a * x + b * y + c * z + frustum[p + 3] < -.005) return false
        }
        return true
    }

    private fun fitOverview(lane: Double, laneCount: Int, widestZ: Double, depth: Double): Double {
        val n = max(1, laneCount)
        val m = min(n, 7)
        val first = if (n <= 7) 0.0 else lane.coerceIn(3.0, n - 4.0) - 3
        bounds[0] = (first * LANE - SLEEVE_WIDTH / 2).toFloat()
        bounds[1] = ((first + m - 1) * LANE + max(SLEEVE_WIDTH / 2, -.5 + 1.98 * ANNOT_HW)).toFloat()
        bounds[2] = 0f
        bounds[3] = SLEEVE_HEIGHT.toFloat()
        bounds[4] = (-widestZ - SLEEVE_DEPTH / 2 - depth).toFloat()
        val tier = if (n > 1) 1 else 0
        bounds[5] = (max(.17 + 1.3 * 352 / 1024, .4 + .1 * tier + (2 + 2 * tier) * ANNOT_HH) - depth).toFloat()
        fit[0] = (bounds[0].toDouble() + bounds[1]) / 2
        fit[1] = 0.0
        fit[2] = (bounds[4].toDouble() + bounds[5]) / 2
        val aw = max(40 * density, width - 32 * density)
        val ah = max(40 * density, freeHeight - 32 * density)
        var dist = ((bounds[1].toDouble() - bounds[0]) * 1.1 / (2 * TAN_HALF * aw / height)).coerceIn(8.0, 80.0)
        repeat(4) {
            pose(fit, dist, 68 * PI / 180, -10 * PI / 180)
            var x0 = Double.POSITIVE_INFINITY
            var x1 = Double.NEGATIVE_INFINITY
            var y0 = Double.POSITIVE_INFINITY
            var y1 = Double.NEGATIVE_INFINITY
            for (k in 0..7) {
                val x = bounds[k and 1].toDouble()
                val y = bounds[2 + ((k shr 1) and 1)].toDouble()
                val z = bounds[4 + (k shr 2)].toDouble()
                val w = clipW(x, y, z)
                val sx = screenX(x, y, z, w)
                val sy = screenY(x, y, z, w)
                x0 = min(x0, sx)
                x1 = max(x1, sx)
                y0 = min(y0, sy)
                y1 = max(y1, sy)
            }
            val ppu = height / 2.0 * projection[5] / dist
            val ox = ((x0 + x1) / 2 - width / 2.0) / ppu
            val oy = ((y0 + y1) / 2 - centre) / ppu
            for (a in 0..2) fit[a] += view[a * 4] * ox - view[a * 4 + 1] * oy
            dist = (dist * max((x1 - x0) / aw, (y1 - y0) / ah)).coerceIn(8.0, 80.0)
        }
        return dist
    }

    private fun pose(target: DoubleArray, dist: Double, pitch: Double, yaw: Double) {
        eye[0] = target[0] + dist * sin(yaw) * cos(pitch)
        eye[1] = target[1] + dist * sin(pitch)
        eye[2] = target[2] + dist * cos(yaw) * cos(pitch)
        lookAt(target)
        projection[0] = (height.toDouble() / width / TAN_HALF).toFloat()
        projection[5] = (1 / TAN_HALF).toFloat()
        projection[9] = (2 * centre / height - 1).toFloat()
        projection[10] = ((120 + .3) / (.3 - 120)).toFloat()
        projection[11] = -1f
        projection[14] = (2 * 120 * .3 / (.3 - 120)).toFloat()
        for (c in 0..3) for (r in 0..3) {
            val i = c * 4
            vp[i + r] = (projection[r].toDouble() * view[i] + projection[4 + r].toDouble() * view[i + 1] +
                projection[8 + r].toDouble() * view[i + 2] + projection[12 + r].toDouble() * view[i + 3]).toFloat()
        }
    }

    private fun lookAt(target: DoubleArray) {
        var zx = eye[0] - target[0]
        var zy = eye[1] - target[1]
        var zz = eye[2] - target[2]
        val length = sqrt(zx * zx + zy * zy + zz * zz)
        zx /= length
        zy /= length
        zz /= length
        val across = sqrt(zz * zz + zx * zx).let { if (it == 0.0) 1.0 else it }
        val xx = zz / across
        val xz = -zx / across
        val yx = zy * xz
        val yy = zz * xx - zx * xz
        val yz = -zy * xx
        view[0] = xx.toFloat(); view[1] = yx.toFloat(); view[2] = zx.toFloat()
        view[5] = yy.toFloat(); view[6] = zy.toFloat()
        view[8] = xz.toFloat(); view[9] = yz.toFloat(); view[10] = zz.toFloat()
        view[12] = (-(xx * eye[0] + xz * eye[2])).toFloat()
        view[13] = (-(yx * eye[0] + yy * eye[1] + yz * eye[2])).toFloat()
        view[14] = (-(zx * eye[0] + zy * eye[1] + zz * eye[2])).toFloat()
        view[15] = 1f
    }

    fun clipW(x: Double, y: Double, z: Double) = vp[3] * x + vp[7] * y + vp[11] * z + vp[15]

    fun screenX(x: Double, y: Double, z: Double, w: Double = clipW(x, y, z)) =
        ((vp[0] * x + vp[4] * y + vp[8] * z + vp[12]) / w * .5 + .5) * width

    fun screenY(x: Double, y: Double, z: Double, w: Double = clipW(x, y, z)) =
        (.5 - (vp[1] * x + vp[5] * y + vp[9] * z + vp[13]) / w * .5) * height

    companion object {
        val TAN_HALF = tan(34 * PI / 360)
    }
}
