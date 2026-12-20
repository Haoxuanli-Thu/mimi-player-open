package app.mimi.player.ui.queue

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.DocumentsContract
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.core.Download
import app.mimi.player.core.FakeMimiCore
import app.mimi.player.core.Kind
import app.mimi.player.core.LibraryCore
import app.mimi.player.core.LibraryStyle
import app.mimi.player.core.MimiCore
import app.mimi.player.core.OfflineStatus
import app.mimi.player.core.RemoteCore
import app.mimi.player.core.Track
import app.mimi.player.core.Work
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.preloadPressResources
import app.mimi.player.ui.shell.MimiNativeApp
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
class RemoteWorkMenuTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun localWorkRequiresConfirmationAndOmitsUnavailableRows() {
        val calls = mutableListOf<String>()
        compose.setContent {
            PressTheme(false) {
                Column {
                    WorkMenuSheet(
                        "本地作品", "2 轨 · 13:45 · 本地",
                        WorkMenuActions(
                            onRefresh = { calls.add("refresh") },
                            onRestoreToPublic = { calls.add("restore") },
                            onRemove = { calls.add("remove") },
                        ),
                    ) { Box(it) }
                }
            }
        }
        compose.onNodeWithText("存储位置").assertDoesNotExist()
        compose.onNodeWithText("导入提示", substring = true).assertDoesNotExist()
        compose.onNodeWithText("刷新文件夹").performClick()
        for (label in listOf("移回公开资料库", "移除作品")) {
            compose.onNodeWithText(label).performClick()
            compose.onNodeWithText("取消").performClick()
            compose.onNodeWithText(label).performClick()
            compose.onNodeWithText("确认").performClick()
        }
        assertEquals(listOf("refresh", "restore", "remove"), calls)
    }

    @Test
    fun openUsesDocumentIdAndCopiesTheActualPathWhenNoManagerHandlesIt() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val path = "Music/MIMI/.隐藏/星 #1"
        val context = object : ContextWrapper(app) {
            override fun startActivity(intent: Intent) {
                assertEquals(Intent.ACTION_VIEW, intent.action)
                assertEquals(DocumentsContract.Document.MIME_TYPE_DIR, intent.type)
                assertEquals("primary:$path", DocumentsContract.getDocumentId(intent.data!!))
                throw ActivityNotFoundException()
            }
        }
        openMusicFolder(context, path)
        val clip = app.getSystemService(ClipboardManager::class.java).primaryClip!!
        assertEquals(path, clip.getItemAt(0).text)
    }

    @Test
    fun hiddenRemoteMenuKeepsOfflineActionsScopedToItsWork() {
        val work = Work(
            id = "remote-work",
            title = "Remote work",
            kind = Kind.ASMR,
            tracks = List(3) { index -> Track("track-$index", "Track $index", 35_500L) },
            remote = true,
            remoteSeries = true,
            remoteOnly = true,
        )
        val fake = FakeMimiCore(listOf(work))
        val calls = mutableListOf<Pair<String, String>>()
        val downloadEvents = MutableSharedFlow<Download>(extraBufferCapacity = 1)
        var status = OfflineStatus(work.tracks.size, listOf(work.tracks.first().id), auto = false, directory = "Music/MIMI/.隐藏/Remote work")
        val core = object : MimiCore by fake {
            override val library = object : LibraryCore by fake.library {
                override suspend fun refresh(workId: String) {
                    calls.add("refresh" to workId)
                    fake.library.refresh(workId)
                }
            }
            override val remote = object : RemoteCore by fake.remote {
                override val downloads = downloadEvents

                override suspend fun workStatus(workId: String): OfflineStatus {
                    calls.add("status" to workId)
                    return status
                }

                override suspend fun download(workId: String) {
                    calls.add("download" to workId)
                }

                override suspend fun deleteOffline(workId: String): OfflineStatus {
                    calls.add("delete" to workId)
                    status = status.copy(offlineTrackIds = emptyList())
                    return status
                }

                override suspend fun toggleSeries(workId: String): OfflineStatus {
                    calls.add("series" to workId)
                    status = status.copy(auto = !status.auto)
                    return status
                }
            }
        }
        runBlocking {
            preloadPressResources(ApplicationProvider.getApplicationContext<Context>())
            core.hidden.prepare()
            core.hidden.setupPin("012345", "012345")
            core.settings.setLibraryStyle(LibraryStyle.CLASSIC)
        }
        compose.setContent {
            MimiNativeApp(core)
        }
        compose.waitUntil(timeoutMillis = 5_000) {
            runCatching { compose.onNodeWithText(work.title).assertIsDisplayed() }.isSuccess
        }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText(work.title).performClick()
        compose.mainClock.advanceTimeBy(240)
        compose.onNodeWithContentDescription("作品选项").performClick()
        compose.mainClock.advanceTimeBy(950)
        fun progress(text: String) = compose.onNode(hasText(text) and hasAnySibling(hasText("已下载")))
        progress("1 / 3").assertIsDisplayed()
        compose.onNodeWithText("音乐/MIMI/.隐藏/Remote work").assertIsDisplayed()
        compose.onNodeWithText("下载此作品").performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("下载中…").assertIsNotEnabled()
        compose.runOnIdle {
            val completed = status.copy(offlineTrackIds = work.tracks.map(Track::id))
            assertTrue(downloadEvents.tryEmit(Download("other-work", status = completed)))
        }
        compose.mainClock.advanceTimeByFrame()
        progress("1 / 3").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(downloadEvents.tryEmit(Download(work.id, trackIds = listOf("track-0", "track-1"))))
        }
        compose.mainClock.advanceTimeByFrame()
        progress("2 / 3").assertIsDisplayed()
        compose.runOnIdle {
            status = status.copy(offlineTrackIds = work.tracks.map(Track::id))
            assertTrue(downloadEvents.tryEmit(Download(work.id, status = status)))
        }
        compose.mainClock.advanceTimeByFrame()
        progress("3 / 3").assertIsDisplayed()
        compose.onNodeWithText("已全部下载").assertIsNotEnabled()
        compose.onNodeWithText("删除离线文件").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(480)
        compose.onNodeWithText("取消").performClick()
        compose.mainClock.advanceTimeBy(480)
        progress("3 / 3").assertIsDisplayed()
        compose.onNodeWithText("删除离线文件").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(480)
        compose.onNodeWithText("确认").performClick()
        compose.mainClock.advanceTimeBy(480)
        progress("0 / 3").assertIsDisplayed()
        compose.onNodeWithText("本系列新作自动离线").performClick()
        compose.mainClock.advanceTimeBy(480)
        compose.onNodeWithText("本系列新作自动离线").assertIsOn()
        compose.onNodeWithText("更新远程资料库").performClick()
        compose.mainClock.advanceTimeBy(700)
        progress("0 / 3").assertDoesNotExist()
        assertEquals(listOf("status", "download", "delete", "series", "refresh").map { it to work.id }, calls)
    }
}
