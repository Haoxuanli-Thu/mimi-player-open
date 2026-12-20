package app.mimi.player.field.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.core.FakeMimiCore
import app.mimi.player.core.Kind
import app.mimi.player.core.Track
import app.mimi.player.core.Work
import app.mimi.player.ui.player.MiniPlayer
import app.mimi.player.ui.press.*
import app.mimi.player.ui.public.*
import app.mimi.player.ui.shell.MimiNowPlaying
import app.mimi.player.ui.shell.MimiTabs
import app.mimi.player.ui.shell.Space
import app.mimi.player.ui.shell.Tab
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w424dp-h924dp-480dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FieldLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Before fun fonts() {
        runBlocking { preloadPressResources(ApplicationProvider.getApplicationContext()) }
    }

    private data class Case(
        val hidden: Boolean = true,
        val dark: Boolean = false,
        val overview: Boolean = false,
        val long: Boolean = true,
        val playing: Boolean = true,
        val zoom: Float = if (overview) 1f else 0f,
    ) {
        val name = listOf(if (hidden) "hidden" else "public", if (dark) "dark" else "light",
            if (overview) "overview" else "floor", if (long) "long" else "short",
            if (playing) "playing" else "idle").joinToString("-")
        val title = if (long) "雨音の図書館と眠れない夜のための朗読会・星降る街の小さな喫茶店で過ごす静かな時間" else "雨夜"
        val song = if (long) "旅途的终点，在雨夜里静静聆听窗外的风声与钟摆的声音，直到第一束晨光洒落" else "晨光"
    }

    private var current by mutableStateOf(Case())
    private var top = 0f
    private var bottom = 0f
    private var open: FieldOpen? = null
    private val actions = mutableListOf<HiddenAction>()
    private val plays = mutableListOf<FieldPlay>()

    @Composable
    private fun Fixture(c: Case) {
        val tracks = remember { List(12) { Track("t$it", c.song, 3525000) } }
        val albums = remember {
            List(8) { i ->
                FieldAlbum("a$i", if (i == 0) c.title else "星降る街 $i",
                    tracks.map { FieldItem(it.id, it.title, it.durationMs) }, artist = "夜間文庫")
            }
        }
        val core = remember {
            val works = albums.map { Work(it.id, it.title, if (c.hidden) Kind.ASMR else Kind.OST, tracks = tracks) }
            FakeMimiCore(works).also {
                runBlocking {
                    if (c.hidden) {
                        it.hidden.prepare()
                        it.hidden.setupPin("123456", "123456")
                    }
                    if (c.playing) it.playback.play("a0", "t0", 86000)
                }
            }
        }
        val catalog = remember { FieldCatalog.create(if (c.hidden) FieldLibrary.Works else FieldLibrary.Soundtracks, albums) }
        val now = FieldNow("a0", "t0", c.playing)
        var head by remember { mutableFloatStateOf(0f) }
        var searching by remember { mutableStateOf(false) }
        val interaction = remember {
            val motion = Proxy.newProxyInstance(FieldMotion::class.java.classLoader, arrayOf(FieldMotion::class.java)) { _, _, _ -> null }
            FieldInteraction(catalog, motion as FieldMotion, FieldMemory(), { now }, {}, {}, { plays += it })
        }
        val field: @Composable () -> Unit = {
            val moving = remember { MutableStateFlow(false) }
            val overlay: (FloatArray) -> Unit = remember { { it[0] = c.zoom } }
            FieldViewport(catalog, moving, overlay, interaction, interaction.selected, now, head, 2328f,
                true, true, true, { open = it }, { t, b, _ -> top = t; bottom = b },
                Modifier.fillMaxSize().padding(top = 24.dp, bottom = 48.dp), { 1f },
                preparedHud = true, surface = {})
        }
        PressTheme(dark = c.dark) {
            Box(Modifier.fillMaxSize().testTag("fixture")) {
                PressPaperGrain(Modifier.matchParentSize())
                if (c.hidden) {
                    HiddenFieldShelf(rememberHiddenLibraryUi(core), false, {
                        actions += it
                        if (it is HiddenAction.SetSearch) searching = it.open
                    }, searchOpen = searching, fieldContent = field, fieldSelected = true,
                        topInset = 24.dp, onFieldHeaderBottomInWindowPx = { head = it - 72f })
                } else {
                    val cache = remember { PublicCoverCache { null } }
                    DisposableEffect(cache) { onDispose { cache.close() } }
                    PublicShelf(PublicTab.Ost, emptyList(), PublicPlayback("a0", "t0", c.playing), cache, {},
                        fieldContent = field, fieldSelected = true, topInset = 24.dp,
                        onFieldHeaderBottomInWindowPx = { head = it - 72f })
                }
                MimiTabs(if (c.hidden) Space.Hidden else Space.Public, if (c.hidden) Tab.Works else Tab.Ost, {},
                    if (c.playing) MimiNowPlaying(c.title, {}) { MiniPlayer(true, it) } else null,
                    rememberGraphicsLayer(), true, Modifier.align(Alignment.BottomCenter).padding(bottom = 48.dp))
            }
        }
    }

    private fun settle() {
        repeat(5) {
            compose.mainClock.advanceTimeBy(160)
            compose.waitForIdle()
        }
    }

    private fun mount() {
        compose.mainClock.autoAdvance = false
        compose.setContent { key(current) { Fixture(current) } }
        settle()
    }

    @Test fun playbackIsDockOnlyOnTheField() {
        mount()
        compose.onNodeWithText("继续收听").assertDoesNotExist()
        compose.onNodeWithContentDescription("暂停").assertIsDisplayed()
        Assert.assertEquals(198f, top, 1f)
        compose.runOnIdle { current = current.copy(playing = false) }
        settle()
        Assert.assertEquals(198f, top, 1f)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun partialPinchKeepsTrackControlsOpaqueAndActionable() {
        current = Case(hidden = false, long = false)
        mount()
        fun ink(node: SemanticsNodeInteraction): Float {
            val file = File.createTempFile("mimi-field", ".png")
            val pixels = try {
                node.captureRoboImage(file.absolutePath, RoborazziOptions(taskType = RoborazziTaskType.Record))
                checkNotNull(android.graphics.BitmapFactory.decodeFile(file.absolutePath)).asImageBitmap().toPixelMap()
            } finally {
                file.delete()
            }
            return (0 until pixels.height).minOf { y ->
                (0 until pixels.width).minOf { x -> pixels[x, y].red }
            }
        }
        val pause = compose.onNodeWithContentDescription("暂停")
        val title = compose.onNodeWithText(current.song, useUnmergedTree = true)
        val buttonInk = ink(pause)
        val titleInk = ink(title)
        // Pinch release may settle anywhere below the overview threshold.
        for (zoom in listOf(.0875f, .4f)) {
            compose.runOnIdle { current = current.copy(zoom = zoom) }
            settle()
            Assert.assertEquals(buttonInk, ink(pause), .03f)
            Assert.assertEquals(titleInk, ink(title), .03f)
            pause.assertIsEnabled().performClick()
            Assert.assertEquals(FieldPlay("a0", "t0", false), plays.last())
        }
    }

    @Test fun listStillShowsResume() {
        val core = FakeMimiCore(listOf(Work("a", "雨夜", Kind.ASMR, tracks = listOf(Track("t", "晨光", 120000)))))
        runBlocking {
            core.hidden.prepare()
            core.hidden.setupPin("123456", "123456")
            core.playback.play("a", "t", 86000)
        }
        compose.setContent {
            PressTheme(dark = false) {
                HiddenShelf(rememberHiddenLibraryUi(core), false, {}, artworkPrefetchAllowed = false)
            }
        }
        compose.waitUntil(7000) { compose.onAllNodesWithText("继续收听").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("继续收听").assertIsDisplayed()
    }

    @Test fun menuDispatchesBothActionsAndSearchKeepsLockAccessible() {
        mount()
        fun tap(label: String) {
            compose.onNodeWithContentDescription(label).performClick()
            settle()
        }
        tap("更多")
        compose.onNodeWithText("添加作品").assertIsDisplayed().performClick()
        settle()
        Assert.assertEquals(HiddenAction.Import, actions.last())
        tap("更多")
        compose.onNodeWithText("列表视图").assertIsDisplayed().performClick()
        settle()
        Assert.assertEquals(HiddenAction.ToggleField, actions.last())
        tap("搜索")
        compose.onNodeWithContentDescription("搜索音声、曲目、编号或分类").assertIsFocused().performTextInput("雨")
        settle()
        compose.onNodeWithContentDescription("锁定").assertIsDisplayed()
        compose.onNodeWithContentDescription("设置").assertIsDisplayed()
        tap("筛选")
        Assert.assertEquals(HiddenAction.OpenFilters, actions.last())
        tap("关闭搜索")
        compose.onNodeWithContentDescription("搜索音声、曲目、编号或分类").assertDoesNotExist()
        compose.onNodeWithContentDescription("筛选").assertDoesNotExist()
        tap("锁定")
        Assert.assertEquals(HiddenAction.Lock, actions.last())
    }

    @Test fun fixedTitleAndTrackOpenTheSelectedWorkOrAlbum() {
        mount()
        val frame = bottom
        Assert.assertTrue(frame > top)
        for (hidden in listOf(true, false)) for (long in listOf(true, false)) {
            compose.runOnIdle { current = current.copy(hidden = hidden, long = long) }
            settle()
            val title = compose.onNodeWithText(current.title, useUnmergedTree = true)
            val click = title.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.OnClick]
            Assert.assertEquals(if (hidden) "打开作品" else "打开专辑", click.label)
            val track = compose.onNodeWithText(current.song, useUnmergedTree = true)
            for (node in listOf(title, track)) {
                val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                node.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
                Assert.assertEquals(1, layouts.single().lineCount)
                Assert.assertEquals(long, layouts.single().isLineEllipsized(0))
            }
            compose.onNodeWithText("/ 12 · 58:45").assertIsDisplayed()
            Assert.assertEquals(frame, bottom, 1f)
            title.performTouchInput { click() }
            settle()
            Assert.assertEquals(if (hidden) FieldOpen.Work("a0", "t0") else FieldOpen.Album("a0"), open)
        }
    }

    @Test fun captureMatrix() {
        val path = System.getenv("MIMI_LAYOUT_CAPTURE")
        Assume.assumeNotNull(path)
        val output = File(path!!).apply { mkdirs() }
        compose.mainClock.autoAdvance = false
        compose.setContent { key(current) { Fixture(current) } }
        val choices = listOf(true, false)
        for (hidden in choices) for (long in choices) for (playing in choices)
            for (overview in choices.reversed()) for (dark in choices.reversed()) {
                val c = Case(hidden, dark, overview, long, playing)
                compose.runOnIdle { current = c }
                settle()
                runBlocking { awaitPressSurfaceBakes() }
                compose.mainClock.advanceTimeBy(64)
                compose.waitForIdle()
                val root = compose.onNodeWithTag("fixture")
                root.captureRoboImage(File(output, c.name + ".png").absolutePath)
                val lines = compose.onAllNodesWithText("继续收听").fetchSemanticsNodes()
                File(output, c.name + ".txt").writeText("$top,$bottom,${lines.size},${root.fetchSemanticsNode().boundsInRoot}")
            }
    }
}
