package app.mimi.player.field.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.hypot
import app.mimi.player.ui.player.PlayerDiscArtwork
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Projected rigid parts. The front and back vertices of both slabs share a single camera.
 * The hinge is in case space; moving it after projection would detach the spine in perspective. */
internal class JewelMesh(private val camera: CaseCamera) {
    constructor(origin: FloatArray) : this(CaseCamera.warm(origin))
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val matrix = Matrix()
    private val source = FloatArray(8)
    private val parts = JewelCaseParts
    private val tray = FloatArray(16)
    private val lid = FloatArray(16)
    private val book = FloatArray(16)
    private val slab = FloatArray(16)
    private val face = FloatArray(8)
    private val disc = FloatArray(8)
    private val hub = FloatArray(8)
    private val axis = FloatArray(4)
    private val hole = Path()
    private var side = 0f
    private var c = 1f
    private var s = 0f

    // Warm the exact two passes with the same projection, textures and aperture clip.
    fun draw(
        canvas: Canvas, width: Float, height: Float, time: Float, art: CasePrint,
        record: PlayerDiscArtwork?, target: FloatArray?, angle: Float, waitAngle: Float,
    ) {
        val pose = CaseMotion.sampled(time)
        case(canvas,width,height,pose,art,record,angle,waitAngle)
        contents(canvas,width,height,pose,art,record,target,target,angle,waitAngle)
    }

    private fun pose(width: Float, height: Float, motion: CaseMotion) {
        camera.pose(width,height,motion.lift,motion.turn,motion.shift,motion.recede)
        val radians = motion.lidDegrees * PI / 180
        c = cos(radians).toFloat()
        s = sin(radians).toFloat()
        project(parts.tray,tray)
        side = hypot(tray[2]-tray[0],tray[3]-tray[1])
    }

    private fun project(points: FloatArray, out: FloatArray, hinged: Boolean = false) {
        for (i in 0..7) {
            val x = points[i*3]
            val y = points[i*3+1]
            val z = points[i*3+2]
            if (hinged) {
                val u = x - parts.HINGE_X
                val v = z - parts.HINGE_Z
                camera.project(out,i,parts.HINGE_X + u*c - v*s,y,parts.HINGE_Z + u*s + v*c)
            } else camera.project(out,i,x,y,z)
        }
    }

    private fun detached(m: CaseMotion) =
        m.lidDegrees > 90f && (m.flight > .001f || m.sleeve > .001f)

    /** Behind the player ground. Only the empty shell recedes under the page. */
    fun case(
        canvas: Canvas, width: Float, height: Float, motion: CaseMotion, art: CasePrint,
        record: PlayerDiscArtwork?, angle: Float, waitAngle: Float,
    ) {
        if (motion.reveal >= .9999f && motion.landing == 1f) return
        pose(width,height,motion)
        project(parts.plate,lid,true)
        val lift = motion.lift.coerceIn(0f,1f)
        shadow(canvas,art.shadow,tray,1.18f + .30f*lift,.018f+.092f*lift,.48f-.12f*lift)
        shadow(canvas,art.shadow,tray,1.16f,.024f,.40f)
        if (motion.lid > .2f) shadow(canvas,art.shadow,lid,1.22f,.075f,.32f*motion.lid)
        walls(canvas,tray,art.bevel,art.spine)
        plane(canvas,art.tray,tray)
        for (bar in parts.rim) {
            project(bar,slab)
            walls(canvas,slab,art.bevel)
            plane(canvas,art.bevel,slab)
        }
        val flying = detached(motion)
        if (!flying && record != null && motion.lidDegrees > .5f) {
            disc(canvas,motion,art,record,null,angle,waitAngle)
        } else if (flying) {
            spindle(canvas,art,motion.seatPress)
        }
        for (knuckle in parts.knuckles) {
            project(knuckle,slab,true)
            walls(canvas,slab,art.edge)
            surface(canvas,slab,art.knuckle,art.knuckle)
        }
        if (!flying) booklet(canvas,motion,art,null)
        // Both faces of the booklet are behind the moulded plastic.
        // The outer and inner rims are separated in depth. Only the visible edge
        // of each raised rail is drawn, with narrow light-piped highlights.
        for (rail in parts.rails) {
            project(rail,slab,true)
            walls(canvas,slab,art.edge)
            surface(canvas,slab,art.edge,art.edge,CaseMaterial.EDGE_ALPHA)
        }
        walls(canvas,lid,art.edge)
        val yaw = CaseMaterial.PRESENT_YAW + (CaseMaterial.SPREAD_YAW - CaseMaterial.PRESENT_YAW) * motion.shift
        val incidence = motion.lidDegrees * PI / 180 - yaw
        val grazing = 1.0 - abs(cos(incidence))
        val fresnel = CaseMaterial.LID_F0 + (1.0 - CaseMaterial.LID_F0) * grazing.pow(5)
        val specular = abs(cos(incidence + .29)).pow(CaseMaterial.SPEC_POWER.toDouble())
        val sheen = (.65 + fresnel + .29 * specular).coerceAtMost(1.0).toFloat()
        surface(canvas,lid,art.glass,art.glass,sheen)
    }

    /** Foreground pass, opaque and above the fading ground. The player takes both at once. */
    fun contents(
        canvas: Canvas, width: Float, height: Float, motion: CaseMotion, art: CasePrint,
        record: PlayerDiscArtwork?, target: FloatArray?, sleeve: FloatArray?, angle: Float, waitAngle: Float,
    ) {
        if (!detached(motion)) return
        pose(width,height,motion)
        if (record != null) disc(canvas,motion,art,record,target,angle,waitAngle)
        booklet(canvas,motion,art,sleeve)
    }

    private fun spindle(canvas: Canvas, art: CasePrint, press: Float) {
        for (i in 0..3) {
            val dx = if (i == 0 || i == 3) -parts.BORE else parts.BORE
            val dy = if (i < 2) parts.BORE else -parts.BORE
            camera.project(hub,i,parts.CENTER_X+dx,dy,parts.FLOOR+parts.TOOTH_HEIGHT+press)
        }
        plane(canvas,art.hub,hub)
    }

    private fun disc(
        canvas: Canvas, m: CaseMotion, art: CasePrint, record: PlayerDiscArtwork,
        target: FloatArray?, angle: Float, waiting: Float,
    ) {
        val k = m.flight.coerceIn(0f,1f)
        val raised = m.raised.coerceIn(0f,1f)
        val z = parts.CD_FRONT + parts.CD_LIFT * m.raised.coerceAtLeast(0f) + m.seatPress
        // Lift along the line of sight through the hub. Raising a tilted plane
        // along case Z alone pushes the near rim past the lip in projection.
        camera.project(axis,0,parts.CENTER_X,0f,parts.CD_FRONT)
        camera.project(axis,1,parts.CENTER_X,0f,z)
        val arc = side * .12f * sin(k * PI).toFloat()
        for (i in 0..3) {
            camera.project(disc,i,parts.discFace[3*i],parts.discFace[3*i+1],z)
            val j = i*2
            disc[j] += axis[0] - axis[2]
            disc[j+1] += axis[1] - axis[3]
            if (target != null) {
                disc[j] += (target[j]-disc[j])*k
                disc[j+1] += (target[j+1]-disc[j+1])*k - arc
            }
        }
        val radius = hypot(disc[2]-disc[0],disc[3]-disc[1])*.5f
        for (j in 0..7) {
            val center = .5f*(disc[j]+disc[(j+4)%8])
            val offset = if (j%2==0) .014f+.024f*raised else .021f+.065f*raised
            face[j] = center + (disc[j]-center)*(1.035f+.17f*raised) + offset*radius
        }
        plane(canvas,art.discShadow,face,(.42f-.12f*raised)*(1f-k))
        if (k < .95f) spindle(canvas,art,m.seatPress)
        if (!transform(canvas,1000f,1000f,disc)) return
        if (k < .999f) {
            hole.rewind()
            hole.addCircle(500f,500f,62.5f*(1f-k),Path.Direction.CW)
            canvas.clipOutPath(hole)
        }
        record.draw(canvas,1000f,angle,paint,1f)
        if (!waiting.isNaN()) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 9f
            paint.color = -1
            canvas.drawArc(304f,304f,696f,696f,waiting,88f,false,paint)
            paint.style = Paint.Style.FILL
        }
        canvas.restore()
    }

    private fun booklet(canvas: Canvas, m: CaseMotion, art: CasePrint, target: FloatArray?) {
        val k = if (target == null) 0f else m.sleeve.coerceIn(0f,1f)
        val bx = parts.CENTER_X - parts.HINGE_X
        val bz = (parts.booklet[2]+parts.booklet[14])*.5f - parts.HINGE_Z
        val x = parts.HINGE_X + bx*c - bz*s
        val z = parts.HINGE_Z + bx*s + bz*c
        // Flip around the page centre as it lifts free of the hinge.
        val rotation = m.lidDegrees * PI / 180 * (1f-k)
        val cc = cos(rotation).toFloat()
        val ss = sin(rotation).toFloat()
        val arc = sin(PI*k).toFloat()
        for (i in 0..7) {
            val dx = parts.booklet[i*3] - parts.CENTER_X
            val dz = parts.booklet[i*3+2] - parts.HINGE_Z - bz
            camera.project(book,i,x + dx*cc - dz*ss,parts.booklet[i*3+1],z + dx*ss + dz*cc)
            if (target != null) {
                val j = i*2
                book[j] += (target[j%8]-book[j])*k
                book[j+1] += (target[j%8+1]-book[j+1])*k - .10f*side*arc
            }
        }
        if (k > 0f) shadow(canvas,art.shadow,book,1.19f,.04f,.38f*arc)
        walls(canvas,book,art.pages)
        surface(canvas,book,art.booklet,art.liner)
    }

    private fun shadow(canvas: Canvas, texture: Bitmap, quad: FloatArray, spread: Float, depth: Float, opacity: Float) {
        val x = (quad[0]+quad[4])*.5f
        val y = (quad[1]+quad[5])*.5f
        for (i in 0..3) {
            face[2*i] = x + (quad[2*i]-x)*spread + side*depth*.32f
            face[2*i+1] = y + (quad[2*i+1]-y)*spread + side*depth
        }
        plane(canvas,texture,face,opacity)
    }

    private fun surface(canvas: Canvas, slab: FloatArray, front: Bitmap, back: Bitmap, alpha: Float = 1f) {
        val forward = (slab[2]-slab[0])*(slab[7]-slab[1]) >= (slab[3]-slab[1])*(slab[6]-slab[0])
        if (forward) plane(canvas,front,slab,alpha)
        else {
            for (i in 0..3) {
                val j = parts.inside[i]*2
                face[2*i] = slab[j]
                face[2*i+1] = slab[j+1]
            }
            plane(canvas,back,face,alpha)
        }
    }

    private fun walls(canvas: Canvas, slab: FloatArray, texture: Bitmap, spine: Bitmap? = null) {
        for (edge in 0..3) {
            val a = edge*2
            val b = (a+2)%8
            if ((slab[b]-slab[a])*(slab[a+9]-slab[a+1]) -
                (slab[b+1]-slab[a+1])*(slab[a+8]-slab[a]) > 0f) continue
            face[0]=slab[a]; face[1]=slab[a+1]
            face[2]=slab[b]; face[3]=slab[b+1]
            face[4]=slab[b+8]; face[5]=slab[b+9]
            face[6]=slab[a+8]; face[7]=slab[a+9]
            // Read the top label from the back edge toward the lid, just as on the shelf.
            if (spine != null && edge == 0) {
                for (i in 0..3) {
                    val j = parts.walls[0][i]*2
                    face[2*i] = slab[j]
                    face[2*i+1] = slab[j+1]
                }
            }
            plane(canvas,if (spine != null && edge != 2) spine else texture,face)
        }
    }

    private fun plane(canvas: Canvas, bitmap: Bitmap, dst: FloatArray, alpha: Float = 1f) {
        if (alpha <= 0f) return
        if (transform(canvas, bitmap.width.toFloat(), bitmap.height.toFloat(), dst)) {
            paint.alpha = (255f * alpha).toInt().coerceIn(0, 255)
            canvas.drawBitmap(bitmap, 0f, 0f, paint)
            canvas.restore()
        }
    }

    private fun transform(canvas: Canvas, w: Float, h: Float, dst: FloatArray): Boolean {
        source[2] = w; source[4] = w; source[5] = h; source[7] = h
        if (!matrix.setPolyToPoly(source, 0, dst, 0, 4)) return false
        canvas.save()
        canvas.concat(matrix)
        return true
    }
}
