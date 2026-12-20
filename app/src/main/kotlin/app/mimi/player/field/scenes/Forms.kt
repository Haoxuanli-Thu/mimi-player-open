package app.mimi.player.field.scenes

import android.opengl.Matrix
import kotlin.math.*
internal const val TAU=6.283185307179586
internal fun mix(a:Double,b:Double,t:Double) = a+(b-a)*t
internal fun mix(a:V,b:V,t:Double) = V(mix(a.x,b.x,t),mix(a.y,b.y,t),mix(a.z,b.z,t))
internal fun smooth(a:Double,b:Double,x:Double):Double {
    if(a==b)return if(x<a)0.0 else 1.0
    val t=((x-a)/(b-a)).coerceIn(0.0,1.0)
    return t*t*(3.0-2.0*t)
}
internal fun blend(a:Int,b:Int,t:Double):Int {
    val u=t.coerceIn(0.0,1.0)
    fun channel(shift:Int):Int = (mix(((a shr shift) and 255).toDouble(),((b shr shift) and 255).toDouble(),u)+.5).toInt() shl shift
    return channel(16) or channel(8) or channel(0)
}
internal data class V(val x:Double,val y:Double,val z:Double){
    operator fun plus(b:V)=V(x+b.x,y+b.y,z+b.z)
    operator fun minus(b:V)=V(x-b.x,y-b.y,z-b.z)
    operator fun unaryMinus()=V(-x,-y,-z)
    operator fun times(k:Double)=V(x*k,y*k,z*k)
    operator fun div(k:Double)=V(x/k,y/k,z/k)
    infix fun dot(b:V)=x*b.x+y*b.y+z*b.z
    infix fun cross(b:V)=V(y*b.z-z*b.y,z*b.x-x*b.z,x*b.y-y*b.x)
    fun length()=sqrt(this dot this)
    fun norm():V { val k=length(); return if(k<1e-12) V(0.0,1.0,0.0) else this/k }
}
internal data class M(val color:Int,val metal:Double=0.0,val rough:Double=.55,val alpha:Double=1.0,
    val emission:Double=0.0,val wood:Double=0.0,val art:Int=-1,val unlit:Double=0.0,val shadow:Boolean=true)
internal interface Study { fun draw(s:Stage) }
internal fun FloatArray.transform(v:V)=V(this[0]*v.x+this[4]*v.y+this[8]*v.z+this[12],
    this[1]*v.x+this[5]*v.y+this[9]*v.z+this[13],
    this[2]*v.x+this[6]*v.y+this[10]*v.z+this[14])
internal fun FloatArray.pose(p:V,w:Double,h:Double,d:Double,yaw:Double,pitch:Double,roll:Double) {
    val cx=cos(pitch);val sx=sin(pitch)
    val cy=cos(yaw);val sy=sin(yaw)
    val cz=cos(roll);val sz=sin(roll)
    this[0]=((cy*cz+sy*sx*sz)*w).toFloat();this[1]=(cx*sz*w).toFloat()
    this[2]=((-sy*cz+cy*sx*sz)*w).toFloat()
    this[4]=((-cy*sz+sy*sx*cz)*h).toFloat();this[5]=(cx*cz*h).toFloat()
    this[6]=((sy*sz+cy*sx*cz)*h).toFloat()
    this[8]=(sy*cx*d).toFloat();this[9]=(-sx*d).toFloat();this[10]=(cy*cx*d).toFloat()
    this[12]=p.x.toFloat();this[13]=p.y.toFloat();this[14]=p.z.toFloat()
    this[3]=0f;this[7]=0f;this[11]=0f;this[15]=1f
}
internal fun FloatArray.identity(){Matrix.setIdentityM(this,0)}
internal fun Int.rgb()=floatArrayOf(((this ushr 16) and 255)/255f,((this ushr 8) and 255)/255f,(this and 255)/255f)
internal class Sheet(val w:Int,val h:Int) {
    val wide = w > h
    var framing = ShelfFraming()
    var bottomReserve = 0.0
    val apertureScale get() = framing.span / (1.0 - bottomReserve)
    val vp=FloatArray(16)
    val view=FloatArray(16)
    val proj=FloatArray(16)
    var eye=V(0.0,3.0,6.0)
    var aim=V(0.0,.45,0.0)
    var towards=(aim-eye).norm()
    fun move(e:V,t:V,fov:Double,roll:Double){
        eye=e; aim=t; towards=(t-e).norm()
        val base=if(abs(towards.y)>.99999)V(0.0,0.0,-1.0) else V(0.0,1.0,0.0)
        val right=(towards cross base).norm()
        val up=(right cross towards)*cos(roll)+right*sin(roll)
        Matrix.setLookAtM(view,0,e.x.toFloat(),e.y.toFloat(),e.z.toFloat(),t.x.toFloat(),t.y.toFloat(),t.z.toFloat(),up.x.toFloat(),up.y.toFloat(),up.z.toFloat())
        Matrix.perspectiveM(proj,0,fov.toFloat(),w.toFloat()/h,.045f,180f)
        if (wide) {
            // Reserve room below the model. Both axes have the same focal length
            // in pixels. Touch, the reflected scene and the sky all share this lens.
            proj[0] /= apertureScale.toFloat()
            proj[5] /= apertureScale.toFloat()
            proj[9] = (framing.drop * (1.0-bottomReserve) - bottomReserve).toFloat()
        }
        Matrix.multiplyMM(vp,0,proj,0,view,0)
    }
    fun depth(p:V):Double = (p-eye) dot towards
}
internal data class Touch(val x:Float,val y:Float,val r:Float,val z:Double,val index:Int,
    val source:Boolean,val lane:Int=-1,val quad:FloatArray?=null){
    // Reciprocal depth varies linearly in screen space. This resolves the front
    // cover even when its centre is further from the finger than the one behind.
    fun depthAt(px:Float,py:Float):Double{
        val p=quad?:return Double.POSITIVE_INFINITY
        for(k in 1..2){
            val i=k*3
            val ax=p[i]-p[0]
            val ay=p[i+1]-p[1]
            val bx=p[i+3]-p[0]
            val by=p[i+4]-p[1]
            val den=ax*by-ay*bx
            if(abs(den)<.0001f)continue
            val u=((px-p[0])*by-(py-p[1])*bx)/den
            val v=(ax*(py-p[1])-ay*(px-p[0]))/den
            if(u>=0f && v>=0f && u+v<=1f)
                return 1.0/((1-u-v)*p[2]+u*p[i+2]+v*p[i+5])
        }
        return Double.POSITIVE_INFINITY
    }
}
internal data class SceneState(val which:Int=0,val lane:Double=1.0,val phase:Double=2.0,val focus:Double=0.0,
        val open:Double=0.0,val seek:Double=0.0,val dark:Boolean=false,val time:Double=0.0,
        val carry:Carry?=null,val inspected:Int=-1,val inspectGame:Int=-1,
        val dial:Double=.0,val pulse:Double=.0,val pressed:Int=-1,
        val keyScroll:Double=floor((phase+1.5)/3.0),
        val pixelZoom:Double=1.0,val pixelPanX:Double=.0,val pixelPanY:Double=.0,
        val pixelRowOffset:Double=.0,
        /** Two-finger drag: the lens slides over the ground plane, in world metres. */
        val panX:Double=.0,val panY:Double=.0,
        val skyLook:Double=.0)

/** The surface reaches the system insets. Keep the touch and render projections identical.
 * Short windows crop the sky and foreground instead of squashing the physical apparatus. */
internal class CameraWindow(model:Int, val height:Int, width:Int=height) {
    private val fitted = (width*2.12).roundToInt().coerceAtMost((height*1.32).roundToInt())
    val virtualHeight=if(width>height)height+2 else maxOf(height+2,fitted)
    val top=((virtualHeight-height)*(if(model==3).36 else .46)).roundToInt().coerceAtLeast(1)
    val bottom=virtualHeight-top-height
}

/** Width multiplier and optical centre for the six landscape cameras.
 * Interpolate continuously through the approach instead of swapping cameras at a detent. */
internal data class ShelfFraming(val span: Double = 1.0, val drop: Double = 0.0) {
    companion object {
        fun at(frame: SceneState, aspect: Double): ShelfFraming {
            if (aspect <= 1.0) return ShelfFraming()
            val near = smooth(.04,.98,frame.focus)
            val open = smooth(.03,.96,frame.open) * near
            val room = when (frame.which) {
                0 -> ShelfFraming(mix(1.0,.912,near) + .07*open, -.019*near)
                1 -> ShelfFraming(mix(1.0,.90,near) + .08*open, -.04*near)
                2 -> ShelfFraming(mix(1.0,.885,near) + .09*open, -.046*near)
                3 -> ShelfFraming(1.0+.08*near, .155*near)
                5 -> ShelfFraming(mix(.77,.68,near), .0)
                6 -> ShelfFraming(mix(.86,.98,near), mix(-.08,-.032,near))
                else -> ShelfFraming()
            }
            // Make space on narrow split screens for both halves of the console.
            val minimum = if(frame.which==5) 1.34 / aspect else 1.03 / aspect
            val gaze = smooth(.0,1.0,frame.skyLook)
            return ShelfFraming(mix(max(room.span,minimum),1.0,gaze),room.drop*(1.0-gaze))
        }
    }
}
