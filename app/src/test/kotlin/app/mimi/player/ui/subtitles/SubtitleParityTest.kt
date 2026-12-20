package app.mimi.player.ui.subtitles

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.core.*
import app.mimi.player.ui.press.*
import app.mimi.player.ui.queue.PaperSheetHost
import app.mimi.player.ui.queue.PaperSheetState
import app.mimi.player.ui.queue.rememberPaperSheetState
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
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
class SubtitleParityTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var paper: PaperSheetState
    private val height = mutableIntStateOf(852)

    private fun mount(dark: Boolean = false) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        runBlocking { preloadPressResources(context) }
        compose.setContent {
            PressTheme(dark) {
                paper = rememberPaperSheetState()
                Box(Modifier.size(424.dp, height.intValue.dp).background(PressTheme.colors.canvas).testTag("subtitle-fixture")) {
                    PaperSheetHost(paper)
                }
            }
        }
        compose.waitForIdle()
    }

    private fun click(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    private fun scrollBodyToEnd() {
        // The fixed footer otherwise covers the switch or pagination buttons.
        compose.onNode(hasScrollAction() and !hasAnyAncestor(hasScrollAction()))
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 10000f) }
        compose.waitForIdle()
    }

    @Test fun light() = capture(false)
    @Test fun dark() = capture(true)

    private fun capture(dark: Boolean) {
        val core = subtitleFixture()
        mount(dark)
        val theme = if (dark) "dark" else "light"
        val sheets = SubtitleSheets(core, paper)
        fun snapshot(name: String, h: Int = 852, show: () -> Unit) {
            compose.runOnIdle {
                height.intValue = h
                paper.clear()
                show()
            }
            compose.waitForIdle()
            if (name == "work") compose.waitUntil(5000) {
                compose.onAllNodesWithText("2 曲待处理 · 共 2 曲").fetchSemanticsNodes().isNotEmpty()
            }
            compose.recordPressScreenshot(
                "subtitle-fixture", "hidden/field/$theme/subtitle-tools/$name",
                dockCapsuleTag = "subtitle-actions",
            )
        }
        snapshot("settings") { sheets.settings() }
        click("源语言")
        compose.recordPressScreenshot("subtitle-fixture", "hidden/field/$theme/subtitle-tools/language")
        snapshot("jobs") { sheets.list() }
        snapshot("search", 549) { paper.show("搜索字幕") { CaptionSearch(emptyList()) {} } }
        snapshot("track", 924) { sheets.generate(Generation(work, track, false)) }
        snapshot("work", 924) { sheets.generate(Generation(work, track, true)) }
    }

    @Test fun settingsPreserveChangesAcrossLanguageAndModelPages() {
        val core = subtitleFixture()
        mount()
        compose.runOnIdle { SubtitleSheets(core, paper).settings() }
        compose.onNodeWithContentDescription("API Key").performTextInput("synthetic")
        click("源语言")
        click("韩语")
        click("翻译模型")
        click("通义千问 235B")
        click("LRC")
        scrollBodyToEnd()
        click("生成后显示双语")
        click("保存设置")
        val result = core.subtitles.config.value
        assertEquals("ko", result.language)
        assertTrue(result.hasKey && result.bilingual)
        assertEquals("qwen/qwen3-235b-a22b-2507", result.translationModel)
        assertEquals(SubtitleFormat.LRC, result.output)
    }

    @Test fun startPauseResumeEditAndRemove() {
        val core = subtitleFixture(key = true)
        mount()
        val jobs = core.subtitles
        compose.runOnIdle { SubtitleSheets(core, paper).generate(Generation(work, track, false)) }
        click("重新识别音频")
        click("开始生成")
        val job = jobs.jobs.value.single()
        assertEquals(track.id, job.trackId)
        click("全部暂停")
        assertEquals("paused", jobs.jobs.value.single().status)
        click("继续全部")
        click("暂停")
        assertEquals("paused", jobs.jobs.value.single().status)
        click("继续")
        click("QA Track 1")
        click("暂停任务")
        val lines = List(11) { Cue("c$it", 500L * it, 500L * it + 300, "text", "original") }
        runBlocking { jobs.saveDraft(job.id, lines) }
        click("QA Track 1")
        click("编辑译文")
        compose.onNodeWithContentDescription("第 1 条译文").performTextReplacement("first")
        scrollBodyToEnd()
        click("下一页")
        compose.onNodeWithContentDescription("第 11 条译文").performTextReplacement("last")
        click("保存字幕")
        compose.waitUntil(5000) {
            compose.onAllNodesWithText("任务详情").fetchSemanticsNodes().isNotEmpty()
        }
        val saved = runBlocking { jobs.draft(job.id) }
        assertEquals(lines.first().copy(text = "first"), saved.first())
        assertEquals(lines.last().copy(text = "last"), saved.last())
        click("移除任务记录")
        compose.onNodeWithText("暂无任务").assertExists()
        assertTrue(jobs.jobs.value.isEmpty())
    }

    @Test fun generateWorkAndReopenPendingTrack() {
        val core = subtitleFixture(key = true)
        mount()
        val sheets = SubtitleSheets(core, paper)
        compose.runOnIdle { sheets.generate(Generation(work, track, true)) }
        compose.waitUntil(5000) {
            compose.onAllNodesWithText("2 曲待处理 · 共 2 曲").fetchSemanticsNodes().isNotEmpty()
        }
        click("开始补齐")
        assertEquals(listOf("t", "u"), core.subtitles.jobs.value.map { it.trackId })
        compose.runOnIdle { sheets.generate(Generation(work, track, false)) }
        compose.onNodeWithText("任务详情").assertExists()
        compose.onNodeWithText("开始生成").assertDoesNotExist()
    }

    @Test fun searchSeeksTheOriginalCue() {
        val cue = Cue("1", 1000, 2000, "你好", "Hello")
        var selected: Cue? = null
        mount()
        compose.runOnIdle { paper.show("搜索字幕") { CaptionSearch(listOf(cue)) { selected = it } } }
        compose.onNodeWithContentDescription("搜索字幕").performTextInput("hello")
        compose.waitUntil(5000) { compose.onAllNodesWithText("你好").fetchSemanticsNodes().isNotEmpty() }
        click("你好")
        assertEquals(cue, selected)
    }

    @Test fun completedJobCanExportOriginalOrResegmentWithoutOfferingSidecars() {
        val fake = subtitleFixture(key = true)
        val done = Job("saved", work.id, track.id, "done", 1.0, track.title, canResegment = true)
        val commands = mutableListOf<String>()
        val session = object : MimiCore by fake {
            override val subtitles = object : SubtitlesCore by fake.subtitles {
                override val jobs = MutableStateFlow(listOf(done))
                override suspend fun listJobs() = jobs.value
                override suspend fun export(jobId: String, format: SubtitleFormat) {
                    commands.add(jobId + "/" + format.wire())
                }
                override suspend fun control(jobId: String, command: JobCommand) {
                    commands.add(jobId + "/" + command.wire())
                }
            }
        }
        mount()
        compose.runOnIdle { SubtitleSheets(session, paper).list() }
        click("QA Track 1")
        click("导出字幕")
        compose.onNodeWithText("保存到作品目录").assertDoesNotExist()
        click("原文 VTT")
        click("选择保存位置")
        compose.runOnIdle { paper.dismiss() }
        click("重新切分")
        assertEquals(listOf("saved/original", "saved/resegment"), commands)
    }
}
