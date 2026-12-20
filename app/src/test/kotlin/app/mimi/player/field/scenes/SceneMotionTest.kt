package app.mimi.player.field.scenes

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class SceneMotionTest {
    private val rack=SceneState(which=1,lane=3.0,phase=17.0)
    private val near=SceneState(which=5,lane=2.0,phase=14.0,focus=1.0)

    @Test fun gardenStartsAtContactAndKeepsItsIdentityUntilTheRackRetires(){
        for(row in listOf(0,6,37))for(lane in listOf(3,4)){
            val slot=RackSlot(lane,17+row,row,V((lane-3)*1.47,.66,-.35-.328*row),-.09)
            val end=rack.copy(lane=lane.toDouble(),phase=slot.song.toDouble(),focus=1.0)
            val origin=if(row==37)rack.copy(focus=-1.0)else rack
            assertEquals(slot.p,gardenPosition(slot,.0))
            assertTrue(gardenPosition(slot,.02).y>slot.p.y)
            assertTrue(gardenPosition(slot,.15).y-.45>1.0)
            for(i in 0..99){
                val t=i/100.0
                val frame=gardenFrame(origin,end,slot,t)
                assertEquals(slot,frame.carry?.slot)
                assertEquals(if(i<55)origin.lane else end.lane,frame.lane,1e-9)
                assertEquals(if(i<55)origin.phase else end.phase,frame.phase,1e-9)
                assertEquals(.0,frame.open,.0)
            }
            // At the first landscape folds the case is still on its approach.
            assertTrue(abs(gardenPosition(slot,.56).z)>.01 || row==0)
            assertEquals(end,gardenFrame(origin,end,slot,1.0))
            assertEquals(origin,gardenFrame(origin,end,slot,.0).copy(carry=null))
        }
    }

    @Test fun zoomPinsTheFingerThenPansWithoutChangingWorkOrTrack(){
        val enlarged=PixelMotion.pinch(near,.25,.13,.2,.13,.2)
        assertTrue(enlarged.pixelZoom>1.0)
        assertEquals(.13,.13*enlarged.pixelZoom+enlarged.pixelPanX,1e-8)
        assertEquals(.2,.2*enlarged.pixelZoom+enlarged.pixelPanY,1e-8)
        val moved=PixelMotion.pinch(enlarged,.0,.13,.2,.21,.29)
        assertEquals(enlarged.pixelPanX+.08,moved.pixelPanX,1e-8)
        assertEquals(enlarged.pixelPanY+.09,moved.pixelPanY,1e-8)
        assertEquals(near.phase,moved.phase,.0)
        assertEquals(near.lane,moved.lane,.0)
        assertEquals(.0,moved.open,.0)
    }

    @Test fun shrinkingCanReachTheArrayAndReverseAtEitherStop(){
        fun pinch(s:SceneState,d:Double)=PixelMotion.pinch(s,d,.0,.0,.0,.0)
        val max=pinch(near,6.0)
        assertEquals(2.5,max.pixelZoom,1e-8)
        assertTrue(pinch(max,-.01).pixelZoom<max.pixelZoom)
        val partial=pinch(near,-.15)
        assertTrue(partial.focus>PixelMotion.NEAR && partial.focus<1.0)
        val far=pinch(partial,-1.0)
        assertEquals(.0,far.focus,.0)
        assertEquals(1.0,far.pixelZoom,.0)
        assertTrue(pinch(far,.02).focus>.0)
    }

    @Test fun verticalRowsKeepTheColumnEvenAcrossNegativeIndices(){
        for(i in -200..200){
            val phase=i*.125
            val col=PixelMotion.column(phase)
            assertTrue(col in -1..1)
            assertEquals(phase.roundToInt(),PixelMotion.row(phase).toInt()*3+col)
            assertEquals(col,PixelMotion.column(phase+3))
        }
        for(n in listOf(2,3,9,114,5000))assertTrue(PixelMotion.stride(n)%n!=0)
    }

    @Test fun capPitchUsesProjectedEdges(){
        val hit=Touch(150f,115f,0f,3.0,0,false,0,
            floatArrayOf(80f,176f,.3f,220f,176f,.3f,220f,54f,.3f,80f,54f,.3f))
        val (dx,dy)=KeyCarousel.projectedPitch(hit,1000.0)
        assertEquals(156.0,dx,1e-8)
        assertEquals(136.0,dy,1e-8)
    }
}
