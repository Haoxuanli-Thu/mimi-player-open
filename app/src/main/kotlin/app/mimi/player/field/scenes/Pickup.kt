package app.mimi.player.field.scenes

import android.opengl.Matrix
import kotlin.math.*

/** Each projecting part uses the same local face for drawing and picking. */
internal data class RackFace(val centre:V,val w:Double,val h:Double,val d:Double,val pitch:Double)
internal data class RackSlot(
    val game:Int,val song:Int,val row:Int,val p:V,val tilt:Double,
    val jacket:Double=.0,val lift:Double=.0,val tab:Double=.0
){
    // The fine jewel case and its invisible grasp envelope intentionally differ.
    val back get()=.052+.006*jacket
    val grasp get()=.052+.070*jacket
    val fingerRest get()=RackFace(V(.0,.444+.029*jacket,-.029*jacket),1.007,.013,
        .10+.087*jacket,.266*jacket)
    val crown get()=RackFace(V(.0,.445+.024*jacket,-.008*jacket),1.002,.006,
        .10+.013*jacket,.39*jacket)
    val card get()=smooth(.027,.82,lift).let { a ->
        RackFace(V(.0,.201,.058+.029*a),.864*a,.394*a,.019*a,-.078)
    }
    val divider get()=RackFace(V(-.592,.378+.152*tab,-.022),.226*tab,.085*tab,.011*tab,-.77)
    companion object {
        val front=V(.0,.45,-.35)
        const val frontTilt=-.063
    }
}
internal data class Carry(val slot:RackSlot,val t:Double){
    val traverse=smooth(.234,.797,t)
    val raised=smooth(.0,.238,t)*(1.0-smooth(.758,1.0,t))
    private val rest=mix(slot.p,RackSlot.front,traverse)
    val pos=rest.copy(y=mix(rest.y,1.58+.132*sin(PI*traverse),raised))
    val angle=mix(slot.tilt,RackSlot.frontTilt,traverse)-.16*raised
}
/** A touch is unprojected through the actual lens, not mapped to a guessed screen row. */
internal class RackFrame(matrix:FloatArray,val w:Int,val h:Int,val slots:List<RackSlot>){
    private val projection=matrix.copyOf()
    private val inverse=FloatArray(16)
    init{ Matrix.invertM(inverse,0,matrix,0) }
    private fun ray(x:Float,y:Float,z:Float):V {
        val v=floatArrayOf(2*x/w-1f,1f-2*y/h,z,1f)
        val out=FloatArray(4)
        Matrix.multiplyMV(out,0,inverse,0,v,0)
        return V((out[0]/out[3]).toDouble(),(out[1]/out[3]).toDouble(),(out[2]/out[3]).toDouble())
    }
    fun lookup(game:Int,song:Int):RackSlot?=slots.firstOrNull{it.game==game && it.song==song}
    fun find(x:Float,y:Float):RackSlot? {
        val a=ray(x,y,-1f)
        val d=(ray(x,y,1f)-a).norm()
        var first: RackSlot?=null
        var closest=1e6
        for(slot in slots){
            val p=a-slot.p
            val c=cos(slot.tilt);val s=sin(slot.tilt)
            val py=c*p.y+s*p.z
            val pz=c*p.z-s*p.y
            val dy=c*d.y+s*d.z
            val dz=c*d.z-s*d.y
            var hitMin=.0
            var hitMax=closest
            fun slab(q:Double,v:Double,half:Double):Boolean{
                if(abs(v)<1e-10)return abs(q)<=half
                val near=(-half-q)/v
                val far=(half-q)/v
                hitMin=max(hitMin,min(near,far))
                hitMax=min(hitMax,max(near,far))
                return hitMax>=hitMin
            }
            fun consider(){
                if(a.y+hitMin*d.y>=-.004 && hitMin<closest){first=slot;closest=hitMin}
            }
            fun part(f:RackFace){
                if(f.w<.002)return
                hitMin=.0
                hitMax=closest
                if(!slab(p.x-f.centre.x,d.x,f.w*.5))return
                val y=py-f.centre.y
                val z=pz-f.centre.z
                val co=cos(f.pitch)
                val si=sin(f.pitch)
                if(slab(co*y+si*z,co*dy+si*dz,f.h*.5) &&
                    slab(co*z-si*y,co*dz-si*dy,f.d*.5))consider()
            }
            if(slab(p.x,d.x,.501) && slab(py,dy,.445) &&
                slab(pz+(slot.grasp-.057)*.5,dz,(slot.grasp+.057)*.5))consider()
            if(slot.jacket>.01){part(slot.crown);part(slot.fingerRest)}
            if(slot.lift>.027)part(slot.card)
            if(slot.tab>.01)part(slot.divider)
        }
        return first?:nearestSpine(x,y)
    }

    // A hit that lands on air between two thin cases must not go to a different
    // column. Check the local distance to their two projected top corners.
    private fun nearestSpine(x:Float,y:Float):RackSlot? {
        fun screen(p:V):V{
            val m=projection
            val depth=m[3]*p.x+m[7]*p.y+m[11]*p.z+m[15]
            if(depth<=.05)return V(-1e7,-1e7,.0)
            val point=projection.transform(p)
            return V(w*(.5+.5*point.x/depth),h*(.5-.5*point.y/depth),.0)
        }
        val pointer=V(x.toDouble(),y.toDouble(),.0)
        var best=w*.029
        var choice:RackSlot?=null
        for(slot in slots){
            val centre=slot.p+V(.0,.445*cos(slot.tilt),.445*sin(slot.tilt))
            if(centre.y<.01)continue
            val l=screen(centre-V(.48,.0,.0))
            val dir=screen(centre+V(.48,.0,.0))-l
            val length=dir dot dir
            if(length<1.0)continue
            val t=((pointer-l) dot dir)/length
            if(t<-.035||t>1.035)continue
            val dist=(pointer-l-dir*t.coerceIn(.0,1.0)).length()
            if(dist<best){best=dist;choice=slot}
        }
        return choice
    }
    fun neighbor(s:RackSlot,step:Int):RackSlot{
        val row=slots.filter{it.game==s.game}.sortedBy{it.row}
        val ix=row.indexOfFirst{it.song==s.song}
        return if(ix<0)s else row[(ix+step).coerceIn(row.indices)]
    }
}

internal fun Stage.carryCase(f:Carry){
    val p=f.pos
    val yaw=sin(f.traverse*PI)*.246
    val side=sin(f.t*TAU)*.036
    val glow=M(0xffd68d,.24,.22,alpha=.92*f.raised,emission=.4,shadow=false)
    // The raised sleeve always has the same cover, identifier and printed spine as the row hit.
    jewel(p,1.0,cover(f.slot.game,f.slot.song),yaw,f.angle,side,f.slot.song)
    if(f.raised>.001) group(p,yaw,f.angle,side){
        for(i in listOf(-1,1)){
            box(V(.0,.444*i,.018),1.003,.008,.063,glow)
            box(V(.499*i,.0,.014),.011,.891,.069,glow)
            box(V(.0,-.453,.019*i),.91,.013,.012,M(0xa26525,.72,.18,f.raised))
        }
        glow(V(-.49,.434,.097),.28,0xffcb78,.48*f.raised)
    }
}
