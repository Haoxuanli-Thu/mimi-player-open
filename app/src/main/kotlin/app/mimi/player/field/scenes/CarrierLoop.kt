package app.mimi.player.field.scenes

import kotlin.math.*

/** Distances are measured in detents, independently of playback order. The two
 * runs share a semicircle at the far end. There is no separate rear playlist. */
internal class CarrierLoop(val count:Int) {
    val seats=count.coerceIn(11,25)
    val half=seats*.5
    val arcStart=half-2.4
    val turnZ=.58-(arcStart-3.0)*.334
    val hood=count>seats

    fun position(raw:Double):Double {
        if(count==1)return .0
        if(count>=seats)return raw
        val d=raw-count*floor(raw/count+.5)
        // For a short album the empty links join at the rear, leaving the
        // nearest five detents evenly spaced wherever that is possible.
        val end=count*.5
        return d+sign(d)*(half-end)*smooth(min(2.0,end*.65),end,abs(d))
    }

    fun point(q:Double):V {
        val u=q-seats*floor(q/seats+.5)
        val a=abs(u)
        val side=sign(u)
        val start=V(1.305*sin(2.29),.09,2.57+1.305*cos(2.29))
        return when {
            a<=2.0 -> V(1.305*sin(u*1.145),.09,2.57+1.305*cos(u*1.145))
            a<3.0 -> {
                val t=a-2.0
                val h=1.0-t
                val v=start*(h*h*h)+V(.675,.09,1.359)*(3*h*h*t)+
                    V(.718,.09,.83)*(3*h*t*t)+V(.718,.09,.58)*(t*t*t)
                V(v.x*side,v.y,v.z)
            }
            a<=arcStart -> V(.718*side,.09,.58-(a-3.0)*.334)
            else -> {
                val angle=(a-arcStart)*PI*.5/(half-arcStart)
                V(.718*cos(angle)*side,.09,turnZ-.718*sin(angle))
            }
        }
    }
}
