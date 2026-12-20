package app.mimi.player.field.scenes

import app.mimi.player.core.PlaybackState
import org.junit.Assert.*
import org.junit.Test

class ThreadProgressTest {
    private val cut = PlayingCut("album", "recording", 100_000)
    private val sample = PlaybackState("album", "recording", 35_000, 70_000, playing = true)

    @Test fun decoderWinsAndSeekCanGoBackwards() {
        assertEquals(.50f, cut.fraction(sample), 0f)
        assertEquals(.10f, cut.fraction(sample.copy(positionMs = 7_000)), 0f)
        assertEquals(.35f, cut.fraction(sample.copy(durationMs = 0)), .0001f)
    }

    @Test fun neverReuseAnotherRecordingsPosition() {
        assertEquals(-1f, cut.fraction(sample.copy(workId = "other")), 0f)
        assertEquals(-1f, cut.fraction(sample.copy(trackId = "other")), 0f)
        assertEquals(-1f, cut.copy(durationMs = 0).fraction(sample.copy(durationMs = 0)), 0f)
        assertEquals(-1f, cut.fraction(sample.copy(error = "unavailable")), 0f)
    }

    @Test fun freezeWithoutEstimatingElapsedTime() {
        for (s in listOf(sample.copy(paused=true), sample.copy(buffering=true),
            sample.copy(preparingAudio=true), sample.copy(ended=true))) {
            assertFalse(s.sceneReading().playing)
            assertEquals(.5f, cut.fraction(s), 0f)
        }
        assertTrue(sample.sceneReading().playing)
    }

    @Test fun absoluteEndpointsNeverWrapOrOverflow() {
        assertEquals(0f,cut.fraction(sample.copy(positionMs = -1)),0f)
        assertEquals(1f,cut.fraction(sample.copy(positionMs = Long.MAX_VALUE)),0f)
    }
}
