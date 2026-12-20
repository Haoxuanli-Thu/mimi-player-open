package app.mimi.player.field.render

import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** One copy of the GL camera, in its eye space. No JNI or matrix inversion per vertex. */
internal class CaseCamera(
    private val cx: Float, private val cy: Float, private val focal: Float,
    private val x0: Float, private val y0: Float, private val z0: Float,
    private val w: Float, private val h: Float, private val d: Float,
    private val upX: Float, private val upY: Float, private val upZ: Float,
    private val a: Float, private val b: Float, private val c: Float, private val r: Float,
) {
    private var lens = focal
    private var x = 0f
    private var y = 0f
    private var z = 0f
    private var xx = 0f; private var xy = 0f; private var xz = 0f
    private var yx = 0f; private var yy = 0f; private var yz = 0f
    private var zx = 0f; private var zy = 0f; private var zz = 0f

    fun pose(width: Float, height: Float, lift: Float, turn: Float, shift: Float, recede: Float = 0f) {
        val display = minOf(width, height * .84f)
        lens = mix(focal, height * .5f / kotlin.math.tan(CaseMaterial.FOV * Math.PI.toFloat() / 360f), turn)
        val face = lens * w / (display * CaseMaterial.PRESENT_WIDTH)
        val spread = lens * w / (display * CaseMaterial.SPREAD_WIDTH)
        val yawOpen = CaseMaterial.SPREAD_YAW
        val depth = mix(face, spread + sin(yawOpen) * w * .5f, shift) + recede * CaseMaterial.RECEDE_BACK * w
        // Position the common hinge line, rather than centring the wider, unfolded box.
        val tx = mix((width * .5f - cx) * face / lens,
            (width * CaseMaterial.SPREAD_X - cx) * spread / lens + cos(yawOpen) * w * .5f, shift)
        val ty = mix((cy - height * CaseMaterial.PRESENT_Y) * face / lens,
            (cy - height * CaseMaterial.SPREAD_Y) * spread / lens, shift) - recede * CaseMaterial.RECEDE_DROP * w
        val toward = 1f - lift * CaseMaterial.LIFT_TOWARD / sqrt(x0*x0 + y0*y0 + z0*z0)
        val rise = lift * CaseMaterial.LIFT_Y
        val arc = CaseMaterial.ARC * sin(Math.PI.toFloat() * turn.coerceIn(0f,1f))
        x = mix(x0 * toward + upX * rise, tx, turn)
        y = mix(y0 * toward + upY * rise, ty, turn) + arc
        z = mix(z0 * toward + upZ * rise, -depth, turn)

        // q0 = field orientation × local tilt. The presentation yaw is about the camera's Y.
        val tilt = CaseMaterial.LIFT_TILT * lift * .5f
        val ct = cos(tilt); val st = sin(tilt)
        val ax = a*ct + r*st; val ay = b*ct + c*st
        val az = c*ct - b*st; val aw = r*ct - a*st
        val yaw = mix(CaseMaterial.PRESENT_YAW, yawOpen, shift) * .5f
        val pitch = CaseMaterial.PITCH * .5f
        val bx = cos(yaw) * sin(pitch)
        val by = sin(yaw) * cos(pitch)
        val bz = -sin(yaw) * sin(pitch)
        val bw = cos(yaw) * cos(pitch)
        val dot = (ax*bx + ay*by + az*bz + aw*bw).coerceIn(-1f, 1f)
        val angle = acos(kotlin.math.abs(dot))
        val den = sin(angle)
        val l = if (angle < .001f) 1f-turn else sin((1f-turn)*angle)/den
        val m = (if (angle < .001f) turn else sin(turn*angle)/den) * if (dot < 0) -1 else 1
        val u = l*ax + m*bx; val v = l*ay + m*by; val t = l*az + m*bz; val q = l*aw + m*bw
        val sh = mix(h / CaseMaterial.HEIGHT, w, turn)
        val sd = mix(d / (CaseMaterial.LID_TOP - CaseMaterial.TRAY_BACK), w, turn)
        xx = (1-2*(v*v+t*t))*w; xy = 2*(u*v+q*t)*w; xz = 2*(u*t-q*v)*w
        yx = 2*(u*v-q*t)*sh; yy = (1-2*(u*u+t*t))*sh; yz = 2*(v*t+q*u)*sh
        zx = 2*(u*t+q*v)*sd; zy = 2*(v*t-q*u)*sd; zz = (1-2*(u*u+v*v))*sd
    }

    fun project(dst: FloatArray, i: Int, u: Float, v: Float, depth: Float) {
        val f = lens / -(z + u*xz + v*yz + depth*zz)
        dst[i*2] = cx + f * (x + u*xx + v*yx + depth*zx)
        dst[i*2+1] = cy - f * (y + u*xy + v*yy + depth*zy)
    }

    companion object {
        /** Synthetic camera for the startup shader pass, which precedes GL surface creation. */
        fun warm(origin: FloatArray): CaseCamera {
            val width = (origin[2] - origin[0]).coerceAtLeast(1f)
            return CaseCamera(
                (origin[0]+origin[2])*.5f, (origin[1]+origin[5])*.5f, 8f*width,
                0f, 0f, -8f, 1f, 1f, .15f, 0f, 1f, 0f, -.31f, .12f, .04f, .942f,
            )
        }
    }

    private fun mix(start: Float, end: Float, fraction: Float) = start + (end - start) * fraction
}
