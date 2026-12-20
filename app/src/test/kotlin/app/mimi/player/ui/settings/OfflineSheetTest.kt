package app.mimi.player.ui.settings

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.core.*
import app.mimi.player.ui.press.*
import app.mimi.player.ui.public.*
import app.mimi.player.ui.queue.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w424dp-h924dp-480dpi")
class OfflineSheetTest {
    @get:Rule val compose = createComposeRule()

    @Test fun offlineClearRequiresConfirmationAndClosesAfterSuccess() {
        var calls = 0
        var closed = false
        val remote = object : RemoteCore by FakeMimiCore().remote {
            override suspend fun offlineUsage() = OfflineUsage(1024 * 1024, 1)
            override suspend fun clearOffline(): OfflineUsage {
                calls++
                return OfflineUsage(0, 0)
            }
        }
        compose.setContent { PressTheme(false) { OfflineManager(remote) { closed = true } } }
        compose.onNodeWithText("1 MB").assertExists()
        compose.onNodeWithText("全部删除").performClick()
        compose.runOnIdle { assertEquals(0, calls) }
        compose.onNodeWithText("再点一次确认删除").performClick()
        compose.runOnIdle {
            assertEquals(1, calls)
            assertTrue(closed)
        }
    }

    @Test fun albumDeleteExpiresAfterThreeSeconds() {
        var calls = 0
        compose.setContent { PressTheme(false) { ConfirmOfflineDelete(false, true) { calls++ } } }
        compose.onNodeWithText("删除离线文件").performClick()
        compose.mainClock.advanceTimeBy(3100)
        compose.onNodeWithText("删除离线文件").performClick()
        compose.runOnIdle { assertEquals(0, calls) }
        compose.onNodeWithText("再点一次确认删除").performClick()
        compose.runOnIdle { assertEquals(1, calls) }
    }

    @Test fun light() = capture(false)
    @Test fun dark() = capture(true)

    private fun capture(dark: Boolean) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        runBlocking { preloadPressResources(context) }
        val fake = FakeMimiCore()
        val album = PublicAlbum("qa-album", "QA Album", PublicAlbumKind.Ost, listOf(
            PublicTrack("a", "Track A"), PublicTrack("b", "Track B"), PublicTrack("c", "Track C"),
        ), game = "QA Game", remote = true)
        val covers = PublicCoverCache { null }
        val downloads = AlbumDownloads(object : RemoteCore by fake.remote {
            override suspend fun workStatus(workId: String) = OfflineStatus(3, listOf("a"), false)
        })
        lateinit var sheet: PaperSheetState
        var tall by mutableStateOf(false)
        compose.setContent {
            PressTheme(dark) {
                sheet = rememberPaperSheetState()
                Box(Modifier.size(424.dp, if (tall) 924.dp else 852.dp)
                    .background(PressTheme.colors.canvas).testTag("system-sheet")) {
                    PaperSheetHost(sheet)
                }
            }
        }
        val theme = if (dark) "dark" else "light"
        fun snap(key: String, show: PaperSheetState.() -> Unit) {
            compose.runOnIdle { sheet.clear() }
            compose.runOnIdle { show.invoke(sheet) }
            compose.recordPressScreenshot("system-sheet", key, parityDirectory("offline/compose"))
        }
        val base = "public/field/$theme"
        snap("$base/offline/manager") { show("离线内容") { OfflineManager(fake.remote) {} } }
        compose.runOnIdle { tall = true }
        snap("$base/public-offline") {
            show("离线下载", PaperSheetStyle.PublicPlayback) {
                AlbumOfflineSheet(album, covers, downloads,
                    printModifier = Modifier.sleeveTextForParity(PressPrint.firstGlyph(album.displayTitle)))
            }
        }
    }
}
