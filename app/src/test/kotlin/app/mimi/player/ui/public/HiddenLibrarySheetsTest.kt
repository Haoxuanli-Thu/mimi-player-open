package app.mimi.player.ui.public

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.core.*
import app.mimi.player.ui.hidden.unlock.HiddenUnlock
import app.mimi.player.ui.press.PressPaperGrain
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.preloadPressResources
import app.mimi.player.ui.press.recordPressScreenshot
import app.mimi.player.ui.queue.PaperSheetHost
import app.mimi.player.ui.queue.PaperSheetState
import app.mimi.player.ui.queue.paperSheetBackdrop
import app.mimi.player.ui.queue.rememberPaperSheetState
import app.mimi.player.ui.shell.InactiveSurface
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableSharedFlow
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w424dp-h924dp-480dpi")
class HiddenLibrarySheetsTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var paper: PaperSheetState

    @Test fun pickerReturnUsesThePendingChallengeAndWaitsForUserAuthentication() {
        val backing = FakeMimiCore()
        val calls = mutableListOf<String>()
        val options = PrivacyOptions(configured = true, biometricAvailable = true,
            biometricEnabled = true, purpose = "import")
        val core = object : MimiCore by backing {
            override val hidden = object : HiddenCore by backing.hidden {
                override suspend fun prepare(workIdsToMove: Set<String>): PrivacyOptions {
                    calls.add("prepare")
                    return options
                }
                override suspend fun unlockBiometric() { calls.add("fingerprint") }
            }
        }
        runBlocking { preloadPressResources(ApplicationProvider.getApplicationContext()) }
        compose.setContent {
            PressTheme(false) {
                HiddenUnlock(core, rememberPaperSheetState(), { calls.add("unlocked") }, {}, options)
            }
        }
        compose.onNodeWithText("验证密码后导入").assertExists()
        compose.runOnIdle { assertEquals(emptyList<String>(), calls) }
        compose.onNodeWithText("使用指纹").performClick()
        compose.runOnIdle { assertEquals(listOf("fingerprint", "unlocked"), calls) }
    }

    @Test fun importAndArchiveActionsReachTransfers() {
        val calls = mutableListOf<String>()
        val core = FakeMimiCore()
        runBlocking {
            core.hidden.prepare()
            core.hidden.setupPin("123456", "123456")
        }
        val events = MutableSharedFlow<Notice>(extraBufferCapacity = 8)
        val progressEvents = MutableSharedFlow<OperationProgress>(extraBufferCapacity = 8)
        val transferSpy = object : TransferCore by core.transfers {
            override val progress = progressEvents
            override suspend fun chooseFolder(mode: ImportMode) { calls.add(mode.name) }
            override suspend fun chooseFiles() { calls.add("files") }
            override suspend fun submitPassword(password: String) { calls.add(password) }
            override suspend fun cancelImport() {
                calls.add("cancel")
                events.emit(Notice.ImportCancelled)
            }
        }
        val wrapped = object : MimiCore by core {
            override val notices = events
            override val transfers = transferSpy
        }
        fixture(false, eventCore = wrapped)
        compose.runOnIdle { paper.show("导入作品") { ImportSheet(transferSpy) } }
        for (button in listOf("添加一部作品", "扫描整个资料库", "音频 / ZIP / 7z / RAR")) {
            compose.onNodeWithText(button).performClick()
        }
        compose.runOnIdle { events.tryEmit(Notice.ArchivePassword("a.zip")) }
        compose.onNodeWithText("a.zip").assertExists()
        compose.onNodeWithContentDescription("密码").performTextInput("test pass")
        compose.onNodeWithText("继续导入").performClick()
        compose.runOnIdle {
            progressEvents.tryEmit(OperationProgress("a.zip", 1572864, 0, 2))
        }
        compose.onNodeWithText("已解压 2 个文件 · 1.5 MB").assertExists()
        compose.onNodeWithText("取消导入").performClick()
        compose.runOnIdle { assertEquals(listOf("PROJECT", "FOLDER", "files", "test pass", "cancel"), calls) }
        compose.onNodeWithText("正在解压").assertDoesNotExist()
        compose.runOnIdle {
            runBlocking { core.hidden.lock() }
            events.tryEmit(Notice.ArchivePassword("stale.zip"))
        }
        compose.onNodeWithText("stale.zip").assertDoesNotExist()
    }

    @Test fun issueDetailsAndClassificationRulesArePreserved() {
        val row = BackendModels.workWithTracks(JSONObject(
            """{"id":"w","importIssues":[{"name":"1.flac","reason":"无法读取"},{"name":"2.mp3","reason":"已跳过"}]}"""
        ), emptyList())
        assertEquals(2, row.importIssueCount)
        assertEquals(listOf(ImportIssue("1.flac", "无法读取"), ImportIssue("2.mp3", "已跳过")), row.importIssues)
        val rules = BackendModels.classification(JSONObject(
            """{"mergedContentTags":true,"facets":[{"id":"topic","match":"all","values":{"k":"K"}}]}"""
        ))
        assertEquals(true, rules.mergedContentTags)
        assertEquals(true, rules.facets.single().matchAll)
    }

    @Test fun lightSheets() = render(false)
    @Test fun darkSheets() = render(true)

    private fun fixture(dark: Boolean, showShelf: Boolean = false, eventCore: MimiCore? = null) {
        val core = runBlocking {
            preloadPressResources(ApplicationProvider.getApplicationContext())
            FakeMimiCore().also {
                it.hidden.prepare()
                it.hidden.setupPin("123456", "123456")
            }
        }
        compose.setContent {
            PressTheme(dark) {
                paper = rememberPaperSheetState()
                if (eventCore != null) ImportEvents(eventCore, paper)
                Box(Modifier.fillMaxSize().testTag("library-fixture")) {
                    Box(Modifier.fillMaxSize().paperSheetBackdrop(paper).background(PressTheme.colors.canvas)
                        .then(if (paper.isActive) InactiveSurface else Modifier)) {
                        PressPaperGrain(Modifier.fillMaxSize())
                        if (showShelf) {
                            var searching by remember { mutableStateOf(false) }
                            HiddenShelf(rememberHiddenLibraryUi(core), favoritesOnly = false, onAction = {
                                if (it is HiddenAction.SetSearch) searching = it.open
                            }, searchOpen = searching, selectionSheet = paper)
                        }
                    }
                    PaperSheetHost(paper)
                }
            }
        }
    }

    @Test @Config(sdk = [35], qualifiers = "w424dp-h852dp-480dpi")
    fun lightFilters() = filters(false)

    @Test @Config(sdk = [35], qualifiers = "w424dp-h852dp-480dpi")
    fun darkFilters() = filters(true)

    private fun filters(dark: Boolean) {
        fixture(dark, showShelf = true)
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("mimi.hidden.work.qa27-24").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasSetTextAction()).performTextInput("s2-no-result-87021")
        compose.waitUntil(15_000) {
            compose.onAllNodesWithText("没有匹配的作品").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("筛选").performClick()
        compose.waitUntil(15_000) {
            compose.onAllNodesWithText("没有符合的作品").fetchSemanticsNodes().isNotEmpty()
        }
        val theme = if (dark) "dark" else "light"
        compose.recordPressScreenshot("library-fixture", "hidden/classic/$theme/filters/sheet")
        compose.onNodeWithText("双语字幕").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText("清除") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("清除").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasText("清除") and isNotEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun render(dark: Boolean) {
        fixture(dark)
        val theme = if (dark) "dark" else "light"
        val transfers = FakeMimiCore().transfers
        compose.runOnIdle { paper.show("导入作品") { ImportSheet(transfers) } }
        compose.recordPressScreenshot("library-fixture", "hidden/classic/$theme/import/sheet")
        compose.runOnIdle {
            paper.show("导入提示") {
                ImportIssuesSheet(listOf(ImportIssue("01.flac", "无法读取音频文件"), ImportIssue("02.mp3", "文件已跳过")))
            }
        }
        compose.recordPressScreenshot("library-fixture", "hidden/classic/$theme/import-issues/sheet")
        compose.onNodeWithText("02.mp3").assertExists()
        compose.onNodeWithText("文件已跳过").assertExists()
    }
}
