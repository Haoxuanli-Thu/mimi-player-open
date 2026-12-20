package app.mimi.player.ui.shell

import android.content.Context
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.core.FakeMimiCore
import app.mimi.player.core.Kind
import app.mimi.player.core.LibraryStyle
import app.mimi.player.ui.press.preloadPressResources
import app.mimi.player.ui.queue.QueueActions
import app.mimi.player.ui.queue.QueueOverlay
import app.mimi.player.ui.queue.QueueOverlayState
import app.mimi.player.ui.queue.rememberQueueOverlayState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w424dp-h924dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OstRouteTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun backCancelsQueueBeforeFirstViewportIsPrepared() {
        lateinit var queue: QueueOverlayState
        lateinit var back: OnBackPressedDispatcher
        var playerClosed = false
        compose.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            BackHandler { playerClosed = true }
            queue = rememberQueueOverlayState()
            QueueOverlay(queue, null, QueueActions(onPlay = {}), onCovered = {}, sleeve = {})
        }
        compose.runOnIdle { queue.open() }
        compose.runOnIdle {
            assertTrue(queue.handlesBack)
            back.onBackPressed()
            queue.markPrepared()
            assertFalse(playerClosed)
            assertFalse(queue.isActive)
        }
        compose.runOnIdle {
            back.onBackPressed()
            assertTrue(playerClosed)
        }
    }

    @Test
    fun queueDuringAlbumFlightReturnsToSamePlayerAndAlbum() = exerciseOst(FakeMimiCore(), dark = false)

    @Test
    fun darkXlSettingsAndQueueReturnToTheSelectedTrack() {
        val group = FakeMimiCore.fixture().filter { it.kind == Kind.OST }.take(3)
        val album = group.first()
        val track = album.tracks.first()
        val works = List(1_000) { index ->
            when (index) {
                0 -> album.copy(tracks = List(1_000) { ordinal ->
                    track.copy(id = "qa27-t0-$ordinal", title = "QA Track ${ordinal + 1}")
                })
                1, 2 -> group[index]
                else -> album.copy(
                    id = "album-$index", title = "Album $index", game = "Game $index",
                    tracks = listOf(track.copy(id = "track-$index")),
                )
            }
        }
        exerciseOst(FakeMimiCore(works), dark = true)
    }

    private fun exerciseOst(core: FakeMimiCore, dark: Boolean) {
        runBlocking {
            preloadPressResources(ApplicationProvider.getApplicationContext<Context>())
            core.settings.setLibraryStyle(LibraryStyle.CLASSIC)
        }
        compose.setContent {
            MimiNativeApp(core, darkOverride = dark)
        }
        compose.waitUntil(timeoutMillis = 10_000) {
            runCatching { compose.onNodeWithText("QA Game 0").assertIsDisplayed() }.isSuccess
        }
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithTag("mimi.settings.back").assertIsDisplayed().performClick()
        compose.onNodeWithText("QA Game 0").performClick()
        compose.onNodeWithText("QA Album 1").performClick()
        compose.onNodeWithText("QA Track 2").assertIsDisplayed()
        compose.onNodeWithTag("mimi.queue.open").assertDoesNotExist()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("QA Track 2").performClick()
        compose.mainClock.advanceTimeBy(736)
        compose.onNodeWithTag("mimi.queue.open").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(1_200)
        compose.onNodeWithTag("mimi.queue.tracks").assertIsDisplayed()
        compose.onNodeWithTag("mimi.queue.close").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(1_200)
        compose.onNodeWithTag("mimi.queue.open").assertIsDisplayed()
        compose.onNodeWithContentDescription("收起").performClick()
        compose.mainClock.advanceTimeBy(800)
        compose.onNodeWithText("QA Track 2").assertIsDisplayed()
        assertEquals("qa27-t0-1", core.playback.state.value.trackId)
    }
}
