package app.mimi.player.field.scenes

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.max
import org.junit.Assert.*
import org.junit.Test

class SkyLightTest {
    // A local calendar day. No device location, UTC conversion or wall time in the orbit.
    private val midnight = 20803.0 * 86400.0
    private fun at(seconds: Int) = SkyMoment(midnight + seconds)

    @Test fun fullDayHasOnePhysicalDirectionForEveryLitShadow() {
        var previous = at(-1)
        for (second in 0 until 86400) {
            val m = at(second)
            assertEquals(1.0, m.sunDir.length(), 1e-12)
            assertEquals(-1.0, m.sunDir dot m.moonDir, 1e-12)
            assertEquals(0.0, m.moonPath dot m.moonDir, 1e-12)
            assertTrue(m.sunGain * m.moonGain == 0.0)
            assertEquals(if (m.isNight) m.moonDir else m.sunDir, m.keyDir)
            assertEquals(max(m.sunDir.y, m.moonDir.y), m.keyDir.y, 1e-12)
            // There is no shadow at the instant the active hemisphere changes.
            val change = m.keyDir * m.keyGain - previous.keyDir * previous.keyGain
            assertTrue(change.length() < .001)
            assertTrue(abs(m.night - previous.night) < .0004)
            assertTrue(abs(m.exposure - previous.exposure) < .0001)
            assertTrue(m.keyDir.y <= .867)
            previous = m
        }
    }

    @Test fun twilightHasNoOverheadFlashAndLeavesLightToReadBy() {
        for (hour in listOf(7, 19)) {
            val crossing = hour * 3600
            val m = at(crossing)
            assertEquals(.0, m.keyGain, 1e-12)
            assertEquals(.0, asin(m.keyDir.y), 1e-12)
            assertEquals(.5, m.night, 1e-12)
            assertTrue(m.fillGain > 1.0)
            assertEquals(hour == 19, m.isNight)
            for (dt in -30..30) assertTrue(at(crossing + dt).keyDir.y < .002)
            for (dt in listOf(-1800, 1800)) assertTrue(at(crossing + dt).night in .01.. .99)
        }
        assertTrue(at(7 * 3600).sunDir.x > .999)
        assertTrue(at(19 * 3600).sunDir.x < -.999)
        assertEquals(60.0, Math.toDegrees(asin(at(13 * 3600).sunDir.y)), 1e-9)
        assertTrue(at(1 * 3600).moonGain < at(13 * 3600).sunGain * .60)
    }

    @Test fun themeRotationPreservesAltitudeAndWhereLightComesFrom() {
        for (model in listOf(0, 1, 2, 3, 5, 6)) {
            val setting = SkySetting.of(model)
            assertEquals(model == 3 || model == 6, setting.showsSky)
            assertEquals(model == 6, setting.showsBodies)
            assertEquals(model == 5, setting.view == SkyView.ELECTRONIC)
            for (hour in 0..23) {
                val source = at(3600 * hour).keyDir
                val world = setting.toWorld(source)
                assertEquals(source.y, world.y, 1e-12)
                assertEquals(1.0, source dot setting.toSky(world), 1e-12)
            }
        }
    }

    @Test fun theSkyIsContinuousThroughMidnightAndAroundTheLunarMonth() {
        assertTrue((at(-1).moonDir - at(0).moonDir).length() < .0001)
        assertEquals(at(0).starVis, at(-1).starVis, .00001)
        val brightest = (0..29).maxOf { at(it * 86400 + 3600).moonGain }
        val faintest = (0..29).minOf { at(it * 86400 + 3600).moonGain }
        assertTrue(brightest > 5 * faintest)
    }
}
