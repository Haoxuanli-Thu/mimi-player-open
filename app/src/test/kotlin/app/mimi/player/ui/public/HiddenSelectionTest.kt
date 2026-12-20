package app.mimi.player.ui.public

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.core.FakeMimiCore
import app.mimi.player.core.LibraryCore
import app.mimi.player.core.MimiCore
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.preloadPressResources
import app.mimi.player.ui.queue.PaperSheetHost
import app.mimi.player.ui.queue.rememberPaperSheetState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w424dp-h852dp-480dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HiddenSelectionTest {
    @get:Rule val compose = createComposeRule()
    private val modeChanges = mutableListOf<Boolean>()
    private val ordinaryActions = mutableListOf<HiddenAction>()
    private var back: (() -> Unit)? = null

    @Test
    fun holdingAWorkSelectsItAndRemovingTwoUpdatesTheLibrary() {
        val core = openLibrary()
        holdFirstWork()
        work("qa27-24").performTouchInput { click() }
        compose.onNodeWithText("已选 0").assertIsDisplayed()
        compose.onNodeWithText("移除").assertIsNotEnabled()
        work("qa27-24").performTouchInput { click() }
        work("qa27-25").performTouchInput { click() }
        compose.onNodeWithText("已选 2").assertIsDisplayed()
        work("qa27-25").assertIsSelected()
        compose.onNodeWithText("移除").performTouchInput { click() }
        compose.onNodeWithText("从作品库移除 2 部作品？原文件保留在原位置。").assertIsDisplayed()
        compose.onAllNodesWithText("移除").onLast().performTouchInput { click() }

        compose.waitUntil(7_000) {
            val state = core.library.state.value
            state.work("qa27-24") == null && state.work("qa27-25") == null
        }
        compose.onNodeWithText("已选 2").assertDoesNotExist()
        work("qa27-24").assertDoesNotExist()
        work("qa27-25").assertDoesNotExist()
        work("qa27-26").assertIsDisplayed()
        assertEquals(listOf(true, false), compose.runOnIdle { modeChanges.toList() })
        assertTrue(compose.runOnIdle { ordinaryActions.isEmpty() })
    }

    @Test
    fun backExitsSelectionWithoutRemovingTheWork() {
        val core = openLibrary()
        holdFirstWork()
        compose.runOnIdle { checkNotNull(back).invoke() }
        compose.onNodeWithText("已选 1").assertDoesNotExist()
        assertNotNull(core.library.state.value.work("qa27-24"))
        work("qa27-24").performTouchInput { click() }
        assertEquals(listOf(HiddenAction.OpenWork("qa27-24")), compose.runOnIdle { ordinaryActions.toList() })
    }

    @Test
    fun removalFailureKeepsSelectionAndBackCannotDismissWhileBusy() {
        val removalStarted = CompletableDeferred<Set<String>>()
        val finishRemoval = CompletableDeferred<Unit>()
        val core = openLibrary { fake ->
            object : MimiCore by fake {
                override val library = object : LibraryCore by fake.library {
                    override suspend fun removeBatch(workIds: Set<String>) {
                        removalStarted.complete(workIds)
                        finishRemoval.await()
                        error("Fixture removal failed")
                    }
                }
            }
        }
        holdFirstWork()
        compose.onNodeWithText("移除").performTouchInput { click() }
        compose.onAllNodesWithText("移除").onLast().performTouchInput { click() }
        compose.waitUntil(7_000) { removalStarted.isCompleted }
        assertEquals(setOf("qa27-24"), runBlocking { removalStarted.await() })
        compose.onNodeWithText("移除中…").assertIsNotEnabled()
        compose.runOnIdle { checkNotNull(back).invoke() }
        compose.onNodeWithText("移除所选作品").assertIsDisplayed()

        finishRemoval.complete(Unit)
        compose.waitUntil(7_000) { compose.onAllNodesWithText("移除中…").fetchSemanticsNodes().isEmpty() }
        compose.onAllNodesWithText("移除").onLast().assertIsEnabled()
        compose.onAllNodesWithText("取消").onLast().performTouchInput { click() }
        compose.onNodeWithText("已选 1").assertIsDisplayed()
        work("qa27-24").assertIsSelected()
        assertNotNull(core.library.state.value.work("qa27-24"))
    }

    private fun holdFirstWork() {
        work("qa27-24").performTouchInput { longClick(durationMillis = 550L) }
        compose.onNodeWithText("已选 1").assertIsDisplayed()
        work("qa27-24").assertIsSelected()
    }

    private fun work(id: String) = compose.onNodeWithTag("mimi.hidden.work.$id")

    private fun openLibrary(wrap: (FakeMimiCore) -> MimiCore = { it }): FakeMimiCore {
        val fake = runBlocking {
            preloadPressResources(ApplicationProvider.getApplicationContext())
            FakeMimiCore().also {
                it.hidden.prepare()
                it.hidden.setupPin("123456", "123456")
            }
        }
        val core = wrap(fake)
        compose.setContent {
            val dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            SideEffect { back = dispatcher::onBackPressed }
            PressTheme(dark = false) {
                val sheet = rememberPaperSheetState()
                Box(Modifier.fillMaxSize()) {
                    HiddenShelf(
                        rememberHiddenLibraryUi(core), favoritesOnly = false, onAction = ordinaryActions::add,
                        selectionSheet = sheet, onSelectionModeChanged = modeChanges::add,
                    )
                    PaperSheetHost(sheet)
                }
            }
        }
        compose.waitUntil(7_000) { work("qa27-24").isDisplayed() }
        return fake
    }
}
