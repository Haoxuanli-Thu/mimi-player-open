package app.mimi.player.field.scenes

import org.junit.Assert.*
import org.junit.Test

class LandscapeDeskTest {
    @Test fun idleAndWakeRepeatWithoutPlayerUpdatesExtendingTheDeadline() {
        val state=DeskMode(true,75L)
        state.check(15_074L)
        assertFalse(state.hidden)
        state.check(15_075L)
        assertTrue(state.hidden)
        state.held()
        state.released(26_100L)
        assertTrue(state.hidden) // a drag by itself must not wake the controls
        state.wake(26_101L)
        assertFalse(state.hidden)
        state.check(41_100L)
        assertFalse(state.hidden)
        state.check(41_101L)
        assertTrue(state.hidden)
    }

    @Test fun theLastFingerStartsANewIntervalAndPortraitNeverHides() {
        val state=DeskMode(true,0L)
        state.held()
        state.check(90_000L)
        assertFalse(state.hidden)
        state.released(90_000L)
        state.check(104_999L)
        assertFalse(state.hidden)
        state.check(105_000L)
        assertTrue(state.hidden)
        val portrait=DeskMode(false,0L)
        portrait.check(600_000L)
        assertFalse(portrait.hidden)
    }

    @Test fun sameViewportForPickingAndDrawingAcrossAllSixThemes() {
        for(i in listOf(0,1,2,3,5,6)) {
            val frame=CameraWindow(i,1272,2772)
            assertEquals(1,frame.top)
            assertEquals(1,frame.bottom)
            assertEquals(1274,frame.virtualHeight)
            for(j in 0..100) {
                val pose=SceneState(which=i,focus=j/100.0)
                val camera=ShelfFraming.at(pose,2772.0/1272)
                assertTrue(camera.span in .65..1.2)
                assertTrue(camera.drop in -.2.. .2)
                assertEquals(ShelfFraming(),ShelfFraming.at(pose,.46))
                assertEquals(1.0,ShelfFraming.at(pose.copy(skyLook=1.0),2.18).span,1e-6)
            }
        }
    }
}
