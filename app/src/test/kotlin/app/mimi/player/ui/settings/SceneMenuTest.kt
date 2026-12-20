package app.mimi.player.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The selector stays fixed while the list expands, collapses or changes label. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w424dp-h924dp-480dpi")
class SceneMenuTest {

    @get:Rule
    val compose = createComposeRule()

    private class Host(selected: Int, enabled: Boolean) {
        val selected = mutableIntStateOf(selected)
        val enabled = mutableStateOf(enabled)
        val picks = mutableListOf<Int>()
    }

    private fun mount(initial: Int, enabled: Boolean = true, follow: Boolean = false): Host {
        val host = Host(initial, enabled)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.padding(24.dp), contentAlignment = Alignment.TopStart) {
                    ShelfSceneMenu(
                        labels = LABELS,
                        selected = host.selected.intValue,
                        enabled = host.enabled.value,
                        ink = INK,
                        muted = MUTED,
                        paper = PAPER,
                        inset = INSET,
                        accent = ACCENT,
                        hair = HAIR,
                        textStyle = STYLE,
                        onPick = { index ->
                            host.picks += index
                            if (follow) host.selected.intValue = index
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        return host
    }

    private fun anchor(): SemanticsNodeInteraction = compose.onNodeWithTag(ANCHOR)

    private fun item(index: Int): SemanticsNodeInteraction = compose.onNodeWithTag("shelf-scene-$index")

    private fun anchorBounds(): DpRect = anchor().getUnclippedBoundsInRoot()

    private fun assertClosed() {
        for (i in LABELS.indices) item(i).assertDoesNotExist()
    }

    private fun open() {
        anchor().performClick()
        compose.waitForIdle()
        for (i in LABELS.indices) item(i).assertExists().assertHasClickAction()
        item(LABELS.size).assertDoesNotExist()
    }

    private fun assertOnlySelected(index: Int?) {
        for (i in LABELS.indices) {
            if (i == index) item(i).assertIsSelected() else item(i).assert(notSelected)
        }
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    @Test
    fun anchorExposesContractSemanticsAndStaysCollapsedUntilTapped() {
        val host = mount(initial = 2)

        anchor()
            .assertExists()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.DropdownList))
            .assertContentDescriptionEquals("原声架场景")
            .assert(state(LABELS[2]))
            .assertIsEnabled()
            .assertHasClickAction()
        compose.onAllNodesWithText(LABELS[2]).assertCountEquals(0)
        assertClosed()

        host.selected.intValue = 5
        settle()
        anchor().assert(state(LABELS[5]))
        assertClosed()
        assertTrue(host.picks.isEmpty())
    }

    @Test
    fun outOfRangeSelectionReportsUnselectedAndAnyPickNotifies() {
        val host = mount(initial = -1)
        anchor().assert(state("未选择"))

        host.selected.intValue = LABELS.size
        compose.waitForIdle()
        anchor().assert(state("未选择"))

        open()
        assertOnlySelected(null)
        item(3).performClick()
        compose.waitForIdle()
        assertClosed()
        assertEquals(listOf(3), host.picks)
    }

    @Test
    fun tapExpandsEightTaggedItemsWithSingleSelectionAndFixedAnchor() {
        val host = mount(initial = 4)
        val before = anchorBounds()

        open()
        assertOnlySelected(4)
        assertEquals(before, anchorBounds())
        assertTrue(host.picks.isEmpty())
    }

    @Test
    fun pickingDifferentItemInvokesOnPickExactlyOnceAndCloses() {
        val host = mount(initial = 1)
        val before = anchorBounds()

        open()
        item(6).performClick()
        compose.waitForIdle()

        assertClosed()
        settle()
        assertEquals(listOf(6), host.picks)
        assertEquals(before, anchorBounds())
    }

    @Test
    fun pickingSameItemClosesWithoutCallback() {
        val host = mount(initial = 3)

        open()
        item(3).performClick()
        compose.waitForIdle()

        assertClosed()
        settle()
        assertTrue(host.picks.isEmpty())
        anchor().assert(state(LABELS[3]))
    }

    @Test
    fun disabledAnchorIsInertAndCannotOpen() {
        val host = mount(initial = 0, enabled = false)

        anchor()
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
            .assert(state(LABELS[0]))
        anchor().performTouchInput { click() }
        settle()

        assertClosed()
        assertTrue(host.picks.isEmpty())
    }

    @Test
    fun losingEnabledWhileOpenDismissesAndReenablingDoesNotReopen() {
        val host = mount(initial = 2)

        open()
        host.enabled.value = false
        settle()
        assertClosed()
        anchor()
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))

        host.enabled.value = true
        settle()
        assertClosed()
        anchor().assertIsEnabled().assertHasClickAction()
        assertTrue(host.picks.isEmpty())

        open()
        assertOnlySelected(2)
    }

    @Test
    fun anchorStays144x48ForShortAndFiveCharacterSelections() {
        assertEquals(1, LABELS[0].length)
        assertEquals(5, LABELS[2].length)
        assertEquals(5, LABELS[7].length)

        val host = mount(initial = 0)
        anchor().assertWidthIsEqualTo(144.dp).assertHeightIsEqualTo(48.dp)
        val reference = anchorBounds()

        for (index in listOf(2, 6, 5, 7, 0)) {
            host.selected.intValue = index
            compose.waitForIdle()
            anchor()
                .assert(state(LABELS[index]))
                .assertWidthIsEqualTo(144.dp)
                .assertHeightIsEqualTo(48.dp)
            assertEquals(reference, anchorBounds())
        }

        host.selected.intValue = 2
        compose.waitForIdle()
        open()
        assertEquals(reference, anchorBounds())
    }

    @Test
    fun eightConsecutiveSwitchesEachNotifyOnceAndKeepAnchorFixed() {
        val host = mount(initial = 0, follow = true)
        val reference = anchorBounds()
        val route = listOf(1, 2, 3, 4, 5, 6, 7, 0)
        var current = 0

        route.forEachIndexed { step, target ->
            open()
            assertOnlySelected(current)
            item(target).performClick()
            compose.waitForIdle()

            assertClosed()
            assertEquals(step + 1, host.picks.size)
            assertEquals(target, host.picks.last())
            anchor()
                .assert(state(LABELS[target]))
                .assertWidthIsEqualTo(144.dp)
                .assertHeightIsEqualTo(48.dp)
            assertEquals(reference, anchorBounds())
            current = target
        }

        settle()
        assertEquals(route, host.picks)
    }

    private companion object {
        const val ANCHOR = "shelf-scene-selector"

        val LABELS = listOf("雨", "海边", "深夜咖啡馆", "晨", "旧城黄昏", "林间小径", "星", "冬日暖炉旁")

        val INK = Color(0xFF1B1B1F)
        val MUTED = Color(0xFF6B6B73)
        val PAPER = Color(0xFFF7F4EE)
        val INSET = Color(0xFFECE8E0)
        val ACCENT = Color(0xFF3F6FD8)
        val HAIR = Color(0x1F000000)
        val STYLE = TextStyle(fontSize = 14.sp)

        val notSelected = SemanticsMatcher("is not selected") { node ->
            node.config.getOrElse(SemanticsProperties.Selected) { false } != true
        }

        fun state(text: String): SemanticsMatcher =
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)
    }
}
