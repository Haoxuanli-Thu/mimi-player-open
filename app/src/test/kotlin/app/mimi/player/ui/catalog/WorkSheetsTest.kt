package app.mimi.player.ui.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.core.*
import app.mimi.player.ui.press.*
import app.mimi.player.ui.queue.*
import java.io.File
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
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
@Config(sdk = [35], qualifiers = "zh-rCN-w424dp-h924dp-480dpi")
class WorkSheetsTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var paper: PaperSheetState
    private val track = Track("hid-rain-1", "开场", 252000, "本篇/", "FLAC", "雨声",
        name = "01.flac", audioInfo = AudioDetails("flac", "FLAC", 48000, 2, 0, 252000, bits = 24))
    private val work = Work("hid-rain", "RJ012345 雨夜的图书馆", Kind.ASMR, tracks = listOf(track),
        catalog = Catalog("雨夜的图书馆", number = "RJ012345", tags = listOf("雨声", "深夜")))
    private val base = FakeMimiCore(listOf(work))
    private var saved: Catalog? = null
    private var renamed: String? = null
    private var edits: List<ClassificationEdit>? = null
    private val calls = mutableListOf<String>()
    private var instant = false
    private val library = object : LibraryCore by base.library {
        override val classification = MutableStateFlow(Classification(
            facets = listOf(ClassificationFacet("topic", "题材", mapOf("rain" to "雨声", "night" to "深夜", "room" to "室内"))),
            byWork = mapOf(work.id to mapOf("topic" to listOf("rain", "night"))), editable = setOf(work.id)))
        override suspend fun updateCatalog(workId: String, catalog: Catalog) {
            assertEquals(work.id, workId)
            saved = catalog
        }
        override suspend fun renameTrack(workId: String, trackId: String, title: String) {
            assertEquals(work.id, workId)
            assertEquals(track.id, trackId)
            renamed = title
        }
        override suspend fun editClassification(workId: String, changes: List<ClassificationEdit>) {
            assertEquals(work.id, workId)
            edits = changes
        }
    }
    private val core = object : MimiCore by base {
        override val notices = MutableSharedFlow<Notice>(extraBufferCapacity = 2)
        override val transfers = object : TransferCore by base.transfers {
            override suspend fun convertAudio(workId: String, trackId: String) {
                calls += "convert:$workId:$trackId"
                if (instant) notices.emit(Notice.Converted)
            }
            override suspend fun restoreAudio(workId: String, trackId: String) { calls += "restore:$workId:$trackId" }
            override suspend fun cancelImport() { calls += "cancel" }
        }
        override val media = object : MediaCore by base.media {
            override suspend fun audioDetails(workId: String, trackId: String): AudioDetails {
                calls += "probe:$workId:$trackId"
                return track.audioInfo!!
            }
        }
    }

    private fun mount(dark: Boolean = false) {
        runBlocking { preloadPressResources(ApplicationProvider.getApplicationContext()) }
        compose.setContent {
            PressTheme(dark) {
                val state = rememberPaperSheetState()
                SideEffect { paper = state }
                Box(Modifier.fillMaxSize().background(PressTheme.colors.canvas).testTag("screen")) {
                    PaperSheetHost(state)
                }
            }
        }
        compose.waitForIdle()
    }

    private fun open(action: PaperSheetState.() -> Unit) {
        compose.runOnIdle { paper.clear(); paper.action() }
        compose.waitForIdle()
    }

    private fun waitForChoices() {
        compose.waitUntil(15000) { compose.onAllNodesWithContentDescription("添加 室内").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun capture(dark: Boolean) {
        val folder = System.getenv("W3_SHOTS") ?: return
        mount(dark)
        val theme = if (dark) "dark" else "light"
        fun shot(key: String) = compose.recordPressScreenshot("screen", "$key/$theme", File(folder))
        open { editCatalog(library, work, track) }
        shot("hidden-track-edit")
        open { editCatalog(library, work) }
        shot("hidden-catalog-edit")
        open { trackInfo(core, work.id, track.id) { track } }
        shot("hidden-track-info")
        open { editClassification(library, work) }
        waitForChoices()
        shot("hidden-classification")
    }

    @Test fun light() = capture(false)
    @Test fun dark() = capture(true)

    @Test fun submitsCatalogAndClearsTrackName() {
        mount()
        open { editCatalog(library, work) }
        compose.onNodeWithContentDescription("标签").performTextReplacement("风, 雨，夜\n雪")
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle { assertEquals(work.catalog.copy(tags = listOf("风", "雨", "夜", "雪")), saved) }
        open { editCatalog(library, work, track) }
        compose.onNodeWithContentDescription("显示名").performTextClearance()
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle { assertEquals("", renamed) }
    }

    @Test fun submitsClassificationOnlyWhenEditableAndChanged() {
        mount()
        open { editClassification(library, work) }
        waitForChoices()
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.onNodeWithContentDescription("添加 室内").performClick()
        compose.onNodeWithContentDescription("移除 雨声").performClick()
        val editable = library.classification.value
        compose.runOnIdle { library.classification.value = editable.copy(editable = emptySet()) }
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.runOnIdle { library.classification.value = editable }
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle {
            assertEquals(listOf(ClassificationEdit("topic", "rain", "雨声", false),
                ClassificationEdit("topic", "room", "室内", true)), edits)
            library.classification.value = Classification()
        }
        open { editClassification(library, work) }
        compose.runOnIdle { assertFalse(paper.isActive) }
    }

    @Test fun trackInfoReturnsToPlaybackOptions() {
        mount()
        open {
            show("播放选项") {}
            trackInfo(core, work.id, track.id) { track }
        }
        compose.onNodeWithContentDescription("返回播放选项").performClick()
        compose.onNodeWithText("播放选项").assertExists()
    }

    @Test fun synchronousCompletionDismissesProgressAndCachedDetailsSkipProbe() {
        mount()
        instant = true
        open { trackInfo(core, work.id, track.id) { track } }
        compose.onNodeWithText("生成 FLAC 兼容副本").performClick()
        compose.waitForIdle()
        compose.runOnIdle {
            assertFalse(paper.isActive)
            assertEquals(listOf("convert:${work.id}:${track.id}"), calls)
        }
    }

    @Test fun probesOnceConvertsCancelsAndRestores() {
        mount()
        open { trackInfo(core, work.id, track.id) { track.copy(audioInfo = null) } }
        compose.onNodeWithText("24 bit").assertExists()
        val right = compose.onNodeWithTag("screen").fetchSemanticsNode().boundsInRoot.right
        val value = compose.onNodeWithText("01.flac").fetchSemanticsNode().boundsInRoot
        assertTrue("Short details must align to the trailing edge", value.left > right * .75f)
        compose.onNodeWithText("生成 FLAC 兼容副本").performClick()
        compose.onNodeWithText("取消转换").performClick()
        compose.runOnIdle { core.notices.tryEmit(Notice.ImportCancelled) }
        compose.waitForIdle()
        open { trackInfo(core, work.id, track.id) { track.copy(converted = true) } }
        compose.onNodeWithText("恢复原始音频").performClick()
        compose.runOnIdle {
            val ids = "${work.id}:${track.id}"
            assertEquals(listOf("probe:$ids", "convert:$ids", "cancel", "restore:$ids"), calls)
        }
    }
}
