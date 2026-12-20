package app.mimi.player.field.scenes

import kotlin.math.*

/** Keep the source rack, including its row numbering, intact until it is out of view.
 * Reversing the clock retraces the same path, even for a different work. */
internal fun gardenFrame(origin:SceneState, target:SceneState, slot:RackSlot, t:Double):SceneState {
    if(t>=1.0)return target
    val rack=if(t<.55)origin else target
    return rack.copy(focus=mix(min(.0,origin.focus),t,smooth(.0,.25,t)),
        open=.0,seek=.0,carry=Carry(slot,t))
}

internal fun gardenPosition(slot:RackSlot,t:Double):V {
    val clear=smooth(.0,.212,t)
    val travel=smooth(.145,.805,t)
    val p=slot.p
    // Lift straight out of the slot before traversing the neighbouring spines.
    val high=mix(p.y,1.78,clear)+.16*sin(PI*travel)
    return V(p.x*(1-travel),high,p.z*(1-travel)+.39*sin(PI*travel))
}

internal object PixelMotion {
    const val NEAR=.50
    private const val MAX_ZOOM=2.5

    // A complete three-column turn in a three-title library would have no effect.
    fun stride(size:Int)=if(size<=3)1 else 3
    fun row(phase:Double)=floor((phase+1.5)/3.0)
    fun column(phase:Double)=phase.roundToInt()-3*row(phase).toInt()

    /** Midpoints are screen fractions relative to the centre. Integrate the last
     * span, so reversing at either limit never has to undo overshoot first. */
    fun pinch(s:SceneState,span:Double,oldX:Double,oldY:Double,x:Double,y:Double):SceneState {
        val distance=(s.focus+ln(s.pixelZoom)+span*2.2).coerceIn(.0,1.0+ln(MAX_ZOOM))
        val zoom=exp(max(.0,distance-1.0))
        val ratio=zoom/s.pixelZoom
        val edge=(zoom-1.0)*.5
        fun pan(offset:Double,from:Double,to:Double)=
            (to+(offset-from)*ratio).coerceIn(-edge,edge)
        return s.copy(focus=min(1.0,distance),open=.0,pixelZoom=zoom,
            pixelPanX=pan(s.pixelPanX,oldX,x),pixelPanY=pan(s.pixelPanY,oldY,y))
    }
}

/** Negative offsets are neighbours on the listening mechanism, never physical
 * front slots. Both halves of this handoff travel under the opaque shelf.
 * All distances are functions of focus so a reversal retraces the same path. */
internal object SleeveFeed {
    const val clearance = 1.54

    fun rackDrop(which: Int, row: Int, rows: Int, focus: Double): Double {
        val offset = row - rows
        if ((which != 0 && which != 2) || offset !in -2..-1 || offset < -(rows / 2)) return .0
        val lag = if (offset == -2) .036 else .0
        return smooth(.052 + lag, .192 + lag, focus)
    }

    fun rise(which: Int, offset: Int, focus: Double): Double {
        if (offset >= 0) return 1.0
        if (offset < -2) return .0
        return when (which) {
            0 -> if (offset == -2) smooth(.408, .632, focus) else smooth(.234, .428, focus)
            2 -> if (offset == -2) smooth(.256, .452, focus) else smooth(.214, .398, focus)
            else -> .0
        }
    }
}
