package app.mimi.player.ui.press

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PressScreenshotTest {
    private val dock = Rect(60f, 2352f, 1212f, 2532f)

    @Test
    fun finalTrackUnderDockIsHiddenButGameTitlePeekingBelowItIsVisible() {
        assertTrue(capsuleCoversLine(dock, Rect(180f, 2393f, 405f, 2447f)))
        assertFalse(capsuleCoversLine(dock, Rect(72f, 2480f, 355f, 2556f)))
    }

    @Test
    fun textNearRoundedEndIsVisibleWhenAnOuterSampleClearsTheCorner() {
        assertTrue(capsuleCoversLine(dock, Rect(68f, 2430f, 88f, 2454f)))
        assertFalse(capsuleCoversLine(dock, Rect(68f, 2370f, 88f, 2454f)))
    }
}
