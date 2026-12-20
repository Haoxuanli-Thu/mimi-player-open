package app.mimi.player.ui.public

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.unbufferedDragInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w424dp-h924dp-xxhdpi")
class PublicWallTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun dragsBothWaysAcrossFullSpanHeaderAndPartialLastRow() {
        lateinit var grid: LazyGridState
        compose.setContent {
            grid = rememberPublicWallState()
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                state = grid,
                modifier = Modifier.size(400.dp, 800.dp).unbufferedDragInput().testTag("wall"),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.height(130.dp)) }
                items(999) { Box(Modifier.height(225.dp)) }
            }
        }
        val wall = compose.onNodeWithTag("wall")
        wall.performTouchInput { swipeUp() }
        val forward = compose.runOnIdle { grid.firstVisibleItemIndex }
        assertTrue(forward > 0)
        wall.performTouchInput { swipeDown() }
        compose.runOnIdle { assertTrue(grid.firstVisibleItemIndex < forward) }
        wall.performScrollToIndex(999)
        compose.runOnIdle { assertEquals(999, grid.layoutInfo.visibleItemsInfo.last().index) }
        wall.performScrollToIndex(0)
        compose.runOnIdle { assertEquals(0, grid.firstVisibleItemIndex) }
    }
}
