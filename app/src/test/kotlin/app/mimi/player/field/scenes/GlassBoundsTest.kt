package app.mimi.player.field.scenes

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.*
import org.junit.Test

class GlassBoundsTest {
    @Test fun titleMeterIgnoresTheRailAndDisappearsWithTheText() {
        val boxes=FloatArray(GLASS_COUNT*4)
        floatArrayOf(450f,60f,350f,12f).copyInto(boxes,8*4)
        assertNull(GlassFrame(boxes).captionArea())
        floatArrayOf(450f,114f,80f,18f).copyInto(boxes,6*4)
        val title=GlassFrame(boxes).captionArea()!!
        assertTrue(title.left>370f && title.right<530f)
        floatArrayOf(450f,92f,110f,14f).copyInto(boxes,7*4)
        val both=GlassFrame(boxes).captionArea()!!
        assertTrue(both.left<title.left && both.top<title.top && both.top>72f)
        assertEquals(title.bottom,both.bottom,0f)
    }
    @Test fun topKeyConvertsToFramebufferSpaceWithoutTouchPadding() {
        val key = opticalRect(Rect(24f, 90f, 168f, 234f), 2772f, 6f)
        assertEquals(Rect(30f, 2544f, 162f, 2676f), key)
        assertEquals(132f, key.width, 0f)
    }

    @Test fun navigationNeverBlursTheGestureStripOrSideMargins() {
        val channel = opticalRect(Rect(24f, 2526f, 1248f, 2694f), 2772f, 15f)
        assertEquals(Rect(39f, 93f, 1233f, 231f), channel)
        assertTrue(channel.left > 0 && channel.top > 78)
    }

    @Test fun onlyLettersGetSoftMarginsAndEmptyBoundsStayOff() {
        val text = opticalRect(Rect(63f, 2364f, 417f, 2472f), 2772f, -30f)
        assertEquals(Rect(33f, 270f, 447f, 438f), text)
        assertEquals(Rect.Zero, opticalRect(Rect.Zero, 2772f, -30f))
        assertEquals(Rect.Zero, opticalRect(Rect(0f,0f,4f,4f), 2772f, 3f))
    }
}
