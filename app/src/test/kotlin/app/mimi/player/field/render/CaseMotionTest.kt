package app.mimi.player.field.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaseMotionTest {
    private fun CaseMotion.run(seconds: Double, hz: Int = 120, discReady: Boolean = true): Int {
        var plays = 0
        repeat((seconds * hz).toInt()) { if (advance(1f / hz, discReady)) plays++ }
        return plays
    }

    @Test fun hingeOvershootsOnceThenSettles() {
        val motion = CaseMotion()
        var peak = 0f
        var turns = 0
        var last = 0f
        var rising = true
        repeat(240) {
            motion.advance(1f / 120)
            val lid = motion.lidDegrees
            peak = maxOf(peak, lid)
            if (rising && lid < last - 1e-3f) { rising = false; turns++ } else if (!rising && lid > last + 1e-3f) { rising = true; turns++ }
            last = lid
        }
        assertTrue("peak $peak", peak in 140f..144f)
        assertTrue("direction changes $turns", turns <= 2)
        assertEquals(135f, motion.lidDegrees, .1f)
        assertTrue(motion.opened)
    }

    @Test fun lidShutsAndCaseLandsWithoutPassingThrough() {
        for (hz in listOf(60, 120, 144)) {
            val motion = CaseMotion()
            motion.run(1.6, hz)
            motion.reverse()
            var rebound = 0f
            var press = 0f
            var frame = 0
            while (!motion.closed && frame < hz * 4) {
                motion.advance(1f / hz)
                frame++
                assertTrue("lid ${motion.lidDegrees} at $hz Hz", motion.lid >= 0f)
                assertTrue("lift ${motion.lift} at $hz Hz", motion.lift >= 0f)
                if (frame > hz * .62f) rebound = maxOf(rebound,motion.lidDegrees)
                press = minOf(press,motion.seatPress)
            }
            assertTrue("bounce $rebound", rebound > 0f && rebound < 2f)
            assertTrue("seat $press", press in -.004f..-.00001f)
            assertTrue(motion.closed)
        }
    }

    @Test fun opaqueOwnershipChangesOnceAndOnlyAfterBothArrive() {
        val motion = CaseMotion()
        var swaps = 0
        var previous = 0f
        repeat(480) { frame ->
            if (frame == 240) motion.reverse()
            motion.advance(1f / 120)
            if (previous != motion.landing) swaps++
            previous = motion.landing
            if (motion.landing == 1f) assertTrue(motion.flight >= .999f && motion.sleeve >= .999f)
            else assertEquals(0f, motion.landing)
        }
        assertEquals(2, swaps)
    }

    @Test fun onePlayAndNoneOnReverseAcrossRefreshRates() {
        for (hz in listOf(60, 90, 120, 144)) {
            val motion = CaseMotion()
            assertEquals(1, motion.run(2.0, hz))
            assertTrue(motion.opened)
            assertEquals(1f, motion.reveal, 1e-3f)
            motion.reverse()
            assertEquals(0, motion.run(2.0, hz))
            assertTrue(motion.closed)
            assertEquals(0f, motion.lid, 1e-3f)
        }
    }

    @Test fun sameMotionAtAnyRefreshRate() {
        val reference = CaseMotion().also { it.run(.5, 120) }
        for (hz in listOf(60, 90, 144)) {
            val motion = CaseMotion().also { it.run(.5, hz) }
            assertEquals(reference.lid, motion.lid, 2e-3f)
            assertEquals(reference.turn, motion.turn, 2e-3f)
            assertEquals(reference.lift, motion.lift, 2e-3f)
        }
    }

    @Test fun closingBeforeTheLatchNeverPlays() {
        val motion = CaseMotion()
        assertEquals(0, motion.run(.25))
        motion.reverse()
        assertEquals(0, motion.run(2.0))
        assertFalse(motion.committed)
        assertTrue(motion.closed)
    }

    @Test fun reverseKeepsVelocity() {
        val motion = CaseMotion()
        motion.run(.12)
        val before = motion.turn
        motion.reverse()
        motion.advance(1f / 120)
        // Turn's close target arrives later; even lift, already retargeted, must not snap back in one frame.
        assertTrue(motion.turn > before)
        val lift = motion.lift
        motion.advance(1f / 120)
        assertTrue(motion.lift >= lift - .02f)
    }

    @Test fun landingHandsBackByFlightNotByCommand() {
        val motion = CaseMotion()
        motion.run(2.0)
        assertEquals(1f, motion.landing, 1e-3f)
        motion.reverse()
        motion.advance(1f / 120)
        assertTrue("landing ${motion.landing}", motion.landing > .9f)
        motion.run(1.0)
        assertEquals(0f, motion.landing, 1e-3f)
    }

    @Test fun chromeLeavesBeforeTheGroundOnClose() {
        for (handover in listOf(false, true)) {
            val motion = CaseMotion()
            motion.run(2.0)
            motion.reverse(handover)
            var worst = 0f
            while (!motion.closed) {
                motion.advance(1f / 120)
                if (motion.reveal < .5f) worst = maxOf(worst, motion.chrome)
            }
            // A handover runs the return at half the offsets, so its ground waits only .05 s (was .57 with no wait).
            assertTrue("chrome $worst over a half-gone ground, handover=$handover", worst < (if (handover) .35f else .2f))
        }
    }

    @Test fun handoverReturnsFaster() {
        fun closeTime(handover: Boolean): Int {
            val motion = CaseMotion()
            motion.run(.5)
            motion.reverse(handover)
            var frames = 0
            while (!motion.closed) { motion.advance(1f / 120); frames++ }
            return frames
        }
        assertTrue(closeTime(true) < closeTime(false))
    }

    @Test fun lidWaitsForTheDisc() {
        val motion = CaseMotion()
        assertEquals(0, motion.run(1.0, discReady = false))
        assertEquals(0f, motion.lid, 1e-4f)
        assertTrue(motion.turn > .95f)
        assertEquals(1, motion.run(.2))
    }

    @Test fun directPathCommitsAlmostAtOnce() {
        val motion = CaseMotion(direct = true)
        assertEquals(1, motion.run(.12))
    }

    @Test fun reducedMotionCrossFadesOnly() {
        val motion = CaseMotion(reduced = true)
        assertTrue(motion.advance(1f / 120))
        assertEquals(1f, motion.flight, 1e-4f)
        assertEquals(0f, motion.lid, 1e-4f)
        assertEquals(0f, motion.turn, 1e-4f)
        motion.run(.08)
        assertTrue(motion.reveal in .05f..0.95f)
        motion.run(1.0)
        assertTrue(motion.opened)
        motion.reverse()
        motion.run(.1)
        assertEquals(1f, motion.flight, 1e-4f)
        motion.run(1.5)
        assertTrue(motion.closed)
    }
}
