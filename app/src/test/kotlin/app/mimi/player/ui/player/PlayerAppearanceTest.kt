package app.mimi.player.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerAppearanceTest {
    @Test fun persistedIdsAreIndependentAndUnknownValuesFallBackPerAxis() {
        val pairs = discStyles.flatMap { material -> titleLayouts.map { PlayerAppearance(material, it) } }
        assertEquals(9, pairs.size)
        for (pair in pairs) {
            assertEquals(pair, PlayerAppearance.decode(pair.material.id, pair.layout.id))
            assertEquals(pair.copy(material = discStyles.first()), PlayerAppearance.decode(null, pair.layout.id))
            assertEquals(pair.copy(layout = titleLayouts.first()), PlayerAppearance.decode(pair.material.id, "old"))
        }
        assertEquals("black", PlayerAppearance().material.id)
        assertEquals("magazine", PlayerAppearance().layout.id)
    }

    @Test fun japaneseSubtitleKeepsBothParts() {
        val title = "\u96e8\u306e\u591c\u3001\u7720\u308c\u306a\u3044\u3042\u306a\u305f\u3078\u3000\u8033\u3082\u3068\u3067\u56c1\u304f"
        assertEquals(title.replace('\u3000', '\n'), displayTitle(title))
        assertEquals("Solstice", displayTitle("Solstice"))
    }

    @Test fun firstArtworkNeedsNoTransition() {
        val fade = DiscFade(null)
        assertEquals(1f, fade.fraction.value)
        assertEquals(1f, fade.fraction.upperBound)
    }

    @Test fun waitingAndPausedDoNotAdvanceTheRecord() {
        val state = PlayerStageState(null)
        state.onFrame(1L, true, false)
        state.onFrame(50_000_001L, true, false)
        assertEquals(3f, state.angle, .001f)
        state.onFrame(60_000_001L, false, false, waiting = true)
        val start = state.waitAngle
        state.onFrame(80_000_001L, false, false, waiting = true)
        assertTrue(state.waitAngle > start)
        state.onFrame(100_000_001L, false, false)
        assertTrue(state.waitAngle.isNaN())
        state.onFrame(120_000_001L, true, true)
        assertEquals(3f, state.angle, .001f)
        state.onFrame(140_000_001L, false, true, waiting = true)
        assertFalse(state.waitAngle.isNaN())
        assertEquals(-140f, state.waitAngle)
    }

    @Test fun labelStaysInTheViewportAndClearOfTheSleeve() {
        for (width in listOf(320f, 360f, 424f, 600f)) for (room in listOf(195f, 350f, 450f, 900f)) {
            val g = playerStageGeometry(room, width)
            val center = g.discLeft + g.discSize / 2
            val labelRadius = g.discSize * .178f
            assertTrue(center + labelRadius < width)
            assertTrue(center - labelRadius > g.sleeveLeft + g.sleeveSize)
            assertTrue(g.discTop >= 0 && g.discTop + g.discSize <= room)
        }
    }
}
