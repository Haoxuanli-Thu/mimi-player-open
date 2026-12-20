package app.mimi.player.field.scenes

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class SleeveFeedTest {
    @Test fun transferOnlyHappensAfterTheRackSleeveDisappears() {
        for (size in listOf(1,2,3,4,5,6,42,114,160,1800)) {
            for (which in 0..2) for (offset in -2..-1) {
                if (offset < -(size / 2)) continue
                var old = 0.0
                for (step in 0..1000) {
                    val focus = step / 1000.0
                    val drop = SleeveFeed.rackDrop(which,size + offset,size,focus)
                    val rise = SleeveFeed.rise(which,offset,focus)
                    assertTrue(drop in .0..1.0 && rise in .0..1.0)
                    assertTrue(rise == .0 || drop == 1.0)
                    assertTrue(rise >= old && abs(rise - old) < .012)
                    if (focus <= .20) assertEquals(.0,rise,.0)
                    if (which == 1) assertTrue(drop == .0 && rise == .0)
                    old = rise
                }
                assertEquals(if (which == 1) .0 else 1.0,old,.0)
            }
        }
    }

    @Test fun noBorrowedSlotsOnTheApronOrInSmallLibraries() {
        for (size in 1..7) for (row in 0 until size) for (which in 0..2) {
            val borrowed = row >= size - minOf(2, size / 2) && which != 1
            assertEquals(if (borrowed) 1.0 else .0,SleeveFeed.rackDrop(which,row,size,1.0),.0)
            for (focus in listOf(-1.0, .0, .025)) {
                assertEquals(.0,SleeveFeed.rackDrop(which,row,size,focus),.0)
                assertEquals(.0,SleeveFeed.rise(which,-1,focus),.0)
                assertEquals(.0,SleeveFeed.rise(which,-2,focus),.0)
                assertEquals(1.0,SleeveFeed.rise(which,0,focus),.0)
            }
        }
    }
}
