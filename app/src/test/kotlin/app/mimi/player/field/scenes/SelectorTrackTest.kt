package app.mimi.player.field.scenes

import org.junit.Assert.*
import org.junit.Test

class SelectorTrackTest {
    @Test fun releasingOutsideNeverSelectsTheNearestEntry() {
        for (n in 2..3) {
            val h=72f*n
            fun item(x:Float,y:Float)=SelectorTrack.hit(x,y,66f,h,n)
            assertEquals(-1,item(-.1f,50f))
            assertEquals(-1,item(66f,80f))
            assertEquals(-1,item(33f,-1f))
            assertEquals(-1,item(33f,h))
            assertEquals(0,item(0f,0f))
            assertEquals(n-1,item(65.99f,h-.01f))
            assertEquals(1,item(33f,72f))
        }
    }

    @Test fun glowAndFingertipAgreeOnBothLibraries() {
        for(n in 2..3) {
            val h=72f*n
            for(i in 0 until n) {
                val centre=(i+.5f)*72f
                val p=SelectorTrack.position(centre,h,n)
                assertEquals(i.toFloat(),p,.0001f)
                assertEquals(i,SelectorTrack.hit(33f,centre,66f,h,n))
                assertEquals(1f,SelectorTrack.influence(p,i),.0001f)
            }
            for(y in 0..h.toInt()) {
                val p=SelectorTrack.position(y.toFloat(),h,n)
                val sum=(0 until n).sumOf { SelectorTrack.influence(p,it).toDouble() }
                assertEquals(1.0,sum,.0001)
            }
        }
    }
    @Test fun overscrollClampsAndDoesNotWrap() {
        assertEquals(0f, SelectorTrack.position(-17f,216f,3),0f)
        assertEquals(2f, SelectorTrack.position(240f,216f,3),0f)
        assertEquals(0f, SelectorTrack.position(11f,0f,0),0f)
        assertEquals(-1, SelectorTrack.hit(5f,0f,0f,0f,0))
    }
}
