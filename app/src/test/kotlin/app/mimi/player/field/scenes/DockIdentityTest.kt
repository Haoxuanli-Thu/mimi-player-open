package app.mimi.player.field.scenes

import org.junit.Assert.assertEquals
import org.junit.Test

class DockIdentityTest {
    @Test fun landscapeCreditsOnlyThePlayingWorkOnce() {
        assertEquals("Game",landscapeWork(" Game ","Album","Song"))
        assertEquals("Album",landscapeWork(null,"Album","Song"))
        assertEquals("",landscapeWork("Game","Album"," Game "))
        assertEquals("",landscapeWork(null,"Song","Song"))
        assertEquals("",landscapeWork(null,"","Song"))
    }
    @Test fun workAndGroupAreNotTheBrowsedLaneOrTheSong() {
        assertEquals("Game · Group",playingSource("Game","Group","Track"))
        assertEquals("Game",playingSource("Game","Game","Track"))
        assertEquals("Game",playingSource("Game","Track","Track"))
        assertEquals("Game · Group",playingSource("Game","Game · Group","Track"))
        assertEquals("Group",playingSource(null,"Group","Track"))
    }
}
