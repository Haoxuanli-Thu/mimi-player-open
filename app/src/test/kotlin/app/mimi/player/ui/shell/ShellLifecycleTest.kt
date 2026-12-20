package app.mimi.player.ui.shell

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.LocalNativeLaunch
import app.mimi.player.NativeLaunch
import app.mimi.player.core.FakeMimiCore
import app.mimi.player.core.MimiCore
import app.mimi.player.core.TransferCore
import app.mimi.player.core.LibraryStyle
import app.mimi.player.core.Space as CoreSpace
import app.mimi.player.ui.player.LocalPlayerCoverPose
import app.mimi.player.ui.player.PlayerCoverPose
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.preloadPressResources
import app.mimi.player.ui.public.startPublicProjection
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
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
class ShellLifecycleTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun onlyAnOpaquePlayerHidesTheLibraryUnderTheQueue() {
        val stack = CoverStack()
        val page = stack.mount(0).also { it.attach() }
        val player = stack.mount(16).also { it.attach() }
        val overlay = player.child().also { it.attach() }
        overlay.setCovering(true)
        assertTrue(page.isCovered.value)
        assertFalse(stack.pageObscured)

        player.setCovering(true, opaque = true)
        assertTrue(stack.pageObscured)
        player.setCovering(false)
        assertFalse(stack.pageObscured)
        player.setCovering(true, opaque = true)
        player.close()
        assertFalse(stack.pageObscured)
        overlay.close()
        assertFalse(page.isCovered.value)
        page.close()
    }

    @Test
    fun tabSelectionCommitsAfterTheFirstPillPaint() = runBlocking {
        val clock = BroadcastFrameClock()
        val scope = CoroutineScope(coroutineContext + SupervisorJob() + clock)
        val ink = TabInkMotion(0f)
        val start = 1_000_000_000L
        var selected = false
        try {
            ink.choose(scope, 54f, start, MotionTrace(null)) { selected = true }
            clock.sendFrame(start + 8_333_333L)
            yield()
            assertTrue(ink.position > 0f)
            assertFalse(selected)

            ink.painted()
            yield()
            assertFalse(selected)
            clock.sendFrame(start + 16_666_667L)
            yield()
            assertTrue(selected)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun fieldCompositionOrderSurvivesStagingAndParking() {
        val ost = NavEntry(1, Route.Library(Space.Public, Tab.Ost))
        val ambient = NavEntry(2, Route.Library(Space.Public, Tab.Ambient))
        val favorites = NavEntry(3, Route.Library(Space.Public, Tab.Favorites))
        val before = fieldPageOrder(listOf(ost), linkedSetOf(favorites, ambient))
        assertEquals(before, fieldPageOrder(listOf(ost, ambient), setOf(ambient, favorites)))
        assertEquals(before, fieldPageOrder(listOf(ambient), linkedSetOf(favorites, ost)))
        assertEquals(before, fieldPageOrder(listOf(ambient, ost), setOf(favorites)))
        val album = NavEntry(4, Route.Album("album"))
        assertEquals(listOf(album, ost), fieldPageOrder(listOf(album, ost), emptySet()))
    }

    @Test
    fun fieldBandsMatchFullPageGroupAlphaAcrossFrames() {
        val opacity = mutableFloatStateOf(.32f)
        val chrome = Modifier.size(120.dp, 200.dp).drawBehind {
            for (y in listOf(0f, size.height - 40.dp.toPx())) {
                drawRect(Color.Red, Offset(0f, y), Size(size.width, 40.dp.toPx()))
                drawCircle(Color.White, 14.dp.toPx(), Offset(size.width / 2, y + 20.dp.toPx()))
            }
        }
        compose.setContent {
            Row(Modifier.testTag("field.blend").background(Color.Black)) {
                Box(Modifier.graphicsLayer { alpha = opacity.floatValue }.then(chrome))
                Box(Modifier.fieldTabBands(150, 450) { opacity.floatValue }.then(chrome))
            }
        }
        for (fraction in listOf(.32f, .77f, 1f, 0f)) {
            compose.runOnIdle { opacity.floatValue = fraction }
            recordFrame(compose.onNodeWithTag("field.blend")) { file ->
                System.getenv("MIMI_SHELL_CAPTURE_DIR")?.let {
                    file.copyTo(File(it, "field-blend-$fraction.png"), overwrite = true)
                }
                val image = BitmapFactory.decodeFile(file.absolutePath)
                val width = image.width / 2
                val reference = IntArray(width * image.height)
                val strips = IntArray(reference.size)
                image.getPixels(reference, 0, width, 0, 0, width, image.height)
                image.getPixels(strips, 0, width, width, 0, width, image.height)
                image.recycle()
                assertEquals((fraction * 255).toInt().toDouble(),
                    android.graphics.Color.red(reference[10 * width + 10]).toDouble(), 1.0)
                for (i in reference.indices) {
                    if (reference[i] == strips[i]) continue
                    // Skia can round a curved edge by one channel level after translation.
                    val x = i % width
                    val y = i / width
                    val dy = minOf(y + .5, reference.size / width - y - .5) - 60
                    val radius = kotlin.math.hypot(x + .5 - width / 2, dy)
                    val edge = kotlin.math.abs(radius - 42) <= 1
                    val close = (0..24 step 8).all { shift ->
                        val before = reference[i] ushr shift and 255
                        val after = strips[i] ushr shift and 255
                        kotlin.math.abs(before - after) <= 1
                    }
                    assertTrue("Group alpha $fraction at $x,$y", edge && close)
                }
            }
        }
    }

    @Test
    fun cachedDockBlurFollowsAChildLayerTransform() {
        val translation = mutableFloatStateOf(0f)
        compose.setContent {
            val source = rememberGraphicsLayer()
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxSize().drawWithContent {
                    source.record { this@drawWithContent.drawContent() }
                    drawLayer(source)
                }, contentAlignment = Alignment.Center) {
                    Box(Modifier.size(180.dp).graphicsLayer { translationX = translation.floatValue }
                        .background(Color.Red))
                }
                Box(Modifier.fillMaxSize().background(Color.Black))
                TabBackdrop(source, Modifier.size(140.dp, 58.dp).testTag("dock-blur"))
            }
        }
        fun blurredCenter(): Int = recordFrame(compose.onNodeWithTag("dock-blur")) { image ->
            val pixels = checkNotNull(BitmapFactory.decodeFile(image.absolutePath))
            try {
                android.graphics.Color.red(pixels.getPixel(pixels.width / 2, pixels.height / 2))
            } finally {
                pixels.recycle()
            }
        }

        val centered = blurredCenter()
        compose.runOnIdle { translation.floatValue = 900f }
        val moved = blurredCenter()
        assertTrue("The retained blur should follow the moved child: $centered to $moved", centered - moved > 127)
    }

    @Test
    fun tabChromeUsesTheFieldClockThroughSettle() {
        val before = NavEntry(1, Route.Library(Space.Public, Tab.Ost))
        val after = NavEntry(2, Route.Library(Space.Public, Tab.Ambient))
        val page = PageMotion(before)
        val start = 1_000_000_000L
        page.stageFieldTab(after, 1, 3f, token = 2)
        val staged = checkNotNull(page.stagedFieldTab)
        assertFalse(staged.chromeRecorded.isCompleted)
        assertSame(before, page.outgoing)
        assertEquals(1f, page.outgoingAlpha)
        assertEquals(0f, page.incomingAlpha)
        staged.chromeRecorded.complete(Unit)
        val system = page.beginFieldTab(staged, start)

        val intermediate = start + 88_000_000L
        val clock = object : MonotonicFrameClock {
            private var sampled = false

            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                if (!sampled) {
                    sampled = true
                    return onFrame(intermediate)
                }
                assertEquals(system.incomingX(intermediate) / 3f, page.incomingX)
                assertEquals(system.outgoingX(intermediate) / 3f, page.outgoingX)
                assertEquals(system.incomingAlpha(intermediate), page.incomingAlpha)
                assertEquals(system.outgoingAlpha(intermediate), page.outgoingAlpha)
                return onFrame(start + system.durationNanos)
            }
        }
        runBlocking(clock) { page.playFieldTab(system) }
        assertFalse(page.running)
        assertEquals(null, page.outgoing)
        assertSame(after, page.incoming)
        assertEquals(1f, page.incomingAlpha)
    }

    @Test
    fun nativeLayerKeepsTheShelfMountedAndRestoresInputOnBack() {
        val navigator = Navigator()
        var shelfMounted = false
        var shelfInteractive = false
        var playerInteractive = false
        val screens = listOf(
            MimiScreen(matches = { it is Route.Library }) {
                DisposableEffect(entry.id) {
                    shelfMounted = true
                    onDispose { shelfMounted = false }
                }
                val enabled = interactive
                SideEffect { shelfInteractive = enabled }
                BasicText("Native shelf")
            },
            MimiScreen(matches = { it is Route.Player }) {
                val enabled = interactive
                SideEffect { playerInteractive = enabled }
                BasicText("Native player")
            },
        )
        compose.setContent {
            PressTheme(dark = false) {
                MimiApp(
                    navigator = navigator,
                    screens = screens,
                    mode = LibraryMode.Classic,
                )
            }
        }
        compose.runOnIdle {
            assertTrue(shelfInteractive)
            checkNotNull(navigator.push(Route.Player(Space.Public)))
        }
        compose.onNodeWithText("Native player").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(shelfMounted)
            assertFalse(shelfInteractive)
            assertTrue(playerInteractive)
            assertTrue(navigator.back())
        }
        compose.onNodeWithText("Native player").assertDoesNotExist()
        compose.onNodeWithText("Native shelf").assertIsDisplayed()
        compose.runOnIdle { assertTrue(shelfInteractive) }
    }

    @Test
    fun publicAcknowledgmentWaitsForTheHiddenCompositionToLeave() {
        val core = FakeMimiCore()
        runBlocking {
            preloadPressResources(ApplicationProvider.getApplicationContext<Context>())
            core.settings.setLibraryStyle(LibraryStyle.CLASSIC)
            core.hidden.prepare()
            core.hidden.setupPin("012345", "012345")
        }
        val scanState = MutableStateFlow(false)
        val observed = object : MimiCore by core {
            override val transfers = object : TransferCore by core.transfers {
                override val scanning = scanState
            }
        }
        fun hiddenMounted() = scanState.subscriptionCount.value != 0
        val acknowledgments = mutableListOf<Pair<Long, Boolean>>()
        compose.setContent {
            MimiNativeApp(
                core = observed,
                onPublicFrame = { epoch -> acknowledgments.add(epoch to hiddenMounted()) },
            )
        }
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("添加作品").performClick()
        compose.onNodeWithText("添加一部作品").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(hiddenMounted())
            assertTrue(acknowledgments.isEmpty())
        }
        runBlocking { core.hidden.lock() }
        compose.waitUntil(timeoutMillis = 5_000) { acknowledgments.isNotEmpty() }
        compose.runOnIdle {
            assertEquals(listOf(core.hidden.privacy.value.epoch to false), acknowledgments)
            assertFalse(hiddenMounted())
        }
    }

    @Test
    fun nativePinEntryStaysMountedThroughTheAuthenticatedScopeChange() {
        val core = FakeMimiCore()
        runBlocking {
            preloadPressResources(ApplicationProvider.getApplicationContext<Context>())
            core.settings.setLibraryStyle(LibraryStyle.CLASSIC)
            core.hidden.prepare()
            core.hidden.setupPin("012345", "012345")
            core.hidden.lock()
        }
        compose.setContent {
            MimiNativeApp(core)
        }
        compose.onNodeWithContentDescription("设置").performClick()
        compose.onNodeWithText("进入隐藏空间").performClick()
        compose.onNodeWithTag("mimi.unlock.pin").performTextInput("012345")
        compose.onNodeWithTag("mimi.unlock.submit").performClick()
        compose.onNodeWithText("音声库").assertIsDisplayed()
        compose.onNodeWithTag("mimi.unlock.pin").assertDoesNotExist()
        assertEquals(CoreSpace.HIDDEN, core.hidden.privacy.value.space)
    }

    @Test
    fun hiddenWorkAndItsMainSheetsStayNativeWithoutAutoplay() {
        val core = FakeMimiCore()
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
            runCatching { compose.onNodeWithText("QA Album 25").assertIsDisplayed() }.isSuccess
        }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("QA Album 25").performClick()
        compose.mainClock.advanceTimeBy(240)
        compose.onNodeWithTag("mimi.player.hidden").assertIsDisplayed()

        compose.onNodeWithText("选项").performClick()
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithText("曲目信息").assertIsDisplayed()
        compose.onNodeWithText("速度").performClick()
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithContentDescription("1.25 倍").performClick()
        compose.mainClock.advanceTimeBy(700)
        assertEquals(1.25f, core.playback.state.value.speed)

        compose.onNodeWithText("播放选项").assertIsDisplayed()
        compose.onRoot().performTouchInput { click(Offset(5f, 5f)) }
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithText("播放选项").assertDoesNotExist()
        compose.onNodeWithContentDescription("作品选项").performClick()
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithText("移除作品").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithText("确认移除作品？").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithText("确认移除作品？").assertDoesNotExist()
        compose.onNodeWithText("移除作品").assertIsDisplayed()
        assertTrue(core.library.state.value.works.any { it.id == "qa27-24" })
        compose.onRoot().performTouchInput { click(Offset(5f, 5f)) }
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithText("移除作品").assertDoesNotExist()
        compose.onNodeWithTag("mimi.player.hidden").assertIsDisplayed()
        assertFalse(core.playback.state.value.playing)
    }

    @Test
    fun hiddenShelfSelectionHidesTheDockUntilCancelled() {
        val core = FakeMimiCore()
        runBlocking {
            preloadPressResources(ApplicationProvider.getApplicationContext<Context>())
            core.hidden.prepare()
            core.hidden.setupPin("012345", "012345")
            core.settings.setLibraryStyle(LibraryStyle.CLASSIC)
        }
        compose.setContent {
            MimiNativeApp(core)
        }
        val work = compose.onNodeWithTag("mimi.hidden.work.qa27-24")
        val worksTab = compose.onNodeWithTag("mimi.tab.works")
        val nowPlayingTab = compose.onNodeWithTag("mimi.tab.now-playing")
        compose.waitUntil(timeoutMillis = 5_000) { runCatching { work.assertIsDisplayed() }.isSuccess }
        worksTab.assertIsDisplayed()
        nowPlayingTab.assertIsDisplayed()
        work.performTouchInput { longClick(durationMillis = 550L) }
        compose.onNodeWithText("已选 1").assertIsDisplayed()
        worksTab.assertDoesNotExist()
        nowPlayingTab.assertDoesNotExist()
        compose.onNodeWithText("取消").performClick()
        worksTab.assertIsDisplayed()
        nowPlayingTab.assertIsDisplayed()
    }

    @Test
    fun assembledPublicFixtureOpensAndReturnsFromTheNativeQueue() {
        val core = FakeMimiCore()
        runBlocking {
            preloadPressResources(ApplicationProvider.getApplicationContext<Context>())
            core.settings.setLibraryStyle(LibraryStyle.CLASSIC)
            core.playback.play("qa27-0", "qa27-t0-0")
            core.playback.toggle()
        }
        compose.setContent {
            // Idle sleeve sway uses absolute frame time, which differs between JVM runs.
            val pose = if (System.getenv("MIMI_SHELL_CAPTURE_DIR") != null) PlayerCoverPose(-10f, -18f) else null
            CompositionLocalProvider(LocalPlayerCoverPose provides pose) {
                MimiNativeApp(
                    core = core,
                    darkOverride = false,
                )
            }
        }
        compose.waitUntil(timeoutMillis = 5_000) {
            runCatching { compose.onNodeWithTag("mimi.tab.now-playing").assertIsEnabled() }.isSuccess
        }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("mimi.tab.now-playing").performClick()
        compose.mainClock.advanceTimeBy(600)
        capture("shell-queue-player")
        compose.onNodeWithTag("mimi.queue.open").performClick()
        var previous = 0L
        for (time in listOf(64L, 128L, 256L, 800L)) {
            compose.mainClock.advanceTimeBy(time - previous)
            capture("shell-queue-$time")
            previous = time
        }
        compose.onNodeWithTag("mimi.queue.close").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(800)
        capture("shell-queue-return")
        compose.onNodeWithTag("mimi.queue.open").assertIsDisplayed()
        assertEquals("qa27-t0-0", core.playback.state.value.trackId)
    }

    @Test
    fun albumOptionsChangesTheFavoriteAndStartsTheScopedAlbum() {
        val core = FakeMimiCore()
        runBlocking {
            preloadPressResources(ApplicationProvider.getApplicationContext<Context>())
            core.settings.setLibraryStyle(LibraryStyle.CLASSIC)
            core.playback.play("qa27-3", "qa27-t3-0")
            core.playback.toggle()
        }
        compose.setContent {
            MimiNativeApp(core)
        }
        compose.onNodeWithText("QA Game 0").performClick()
        compose.onNodeWithText("QA Album 1").performClick()
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("取消收藏").performClick()
        compose.onNodeWithContentDescription("更多").assertIsDisplayed()
        assertFalse(core.library.state.value.works.first { it.id == "qa27-0" }.favorite)

        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("从头播放").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("从头播放").performClick()
        compose.mainClock.advanceTimeBy(720)
        compose.onNodeWithTag("mimi.player.public").assertIsDisplayed()
        assertEquals("qa27-t0-0", core.playback.state.value.trackId)
    }

    @Test
    fun returningToTheCurrentAlbumAndChangingPrivateEpochPreserveTheBoundary() {
        val navigator = Navigator()
        val shelf = navigator.state.value.page
        val album = navigator.push(Route.Album("open-album"))
        navigator.push(Route.Player(Space.Public))
        assertEquals(album, navigator.push(Route.Album("open-album")))
        assertTrue(navigator.state.value.layers.isEmpty())
        var returnRoute: Pair<NavEntry, NavEntry>? = null
        navigator.beforePagePop = { leaving, target ->
            assertEquals(leaving, navigator.state.value.page)
            returnRoute = leaving to target
        }
        assertTrue(navigator.back())
        assertEquals(album to shelf, returnRoute)

        navigator.enterHidden(epoch = 4)
        navigator.push(Route.Work("old-private-work"))
        navigator.openSettings()
        val generation = navigator.state.value.privacyGeneration
        navigator.enterHidden(epoch = 5)
        assertTrue(navigator.state.value.privacyGeneration > generation)
        assertEquals(Route.Library(Space.Hidden, Tab.Works), navigator.state.value.top.route)
        assertTrue(navigator.state.value.layers.isEmpty())
    }

    @Test
    fun favoritesRebuildOnlyTheFieldWhoseMembershipChanged() = runBlocking {
        val core = FakeMimiCore()
        val context = ApplicationProvider.getApplicationContext<Context>()
        FieldSession(context, core, null).use { fields ->
            val before = core.library.state.value
            val ost = fields.catalog(before, FieldTarget.Ost)
            val favorites = fields.catalog(before, FieldTarget.Favorites)
            core.library.favorite("qa27-0")
            val after = core.library.state.value
            assertSame(ost, fields.catalog(after, FieldTarget.Ost))
            assertNotSame(favorites, fields.catalog(after, FieldTarget.Favorites))
        }
    }

    @Test
    fun privateFieldFavoritesHaveSeparateMemoryAndOldEpochCannotStageAfterLock() = runBlocking {
        val core = FakeMimiCore()
        core.hidden.prepare()
        core.hidden.setupPin("012345", "012345")
        val snapshot = core.library.state.value
        val context = ApplicationProvider.getApplicationContext<Context>()
        FieldSession(context, core, null).use { fields ->
            fields.changeScope(snapshot.space, snapshot.epoch)
            val deck = FieldDeck(fields, snapshot, snapshot.space, snapshot.epoch, selected = true)
            assertEquals(
                FieldTarget.FavoriteWorks,
                deck.library(NavEntry(1, Route.Library(Space.Hidden, Tab.Favorites))),
            )
            assertEquals(null, deck.library(NavEntry(2, Route.Library(Space.Public, Tab.Ost))))
            val works = fields.catalog(snapshot, FieldTarget.Works)
            val favorites = fields.catalog(snapshot, FieldTarget.FavoriteWorks)
            assertTrue(works.key != favorites.key)
            core.hidden.lock()
            val locked = core.library.state.value
            fields.changeScope(locked.space, locked.epoch)
            assertTrue(runCatching { fields.catalog(snapshot, FieldTarget.Works) }.exceptionOrNull() is CancellationException)
        }
    }

    @Test
    fun liveOutgoingPageSurvivesUntilTheTabSpringSettles() {
        val navigator = Navigator()
        val mounted = mutableSetOf<Tab>()
        compose.setContent {
            PressTheme(dark = false) {
                MimiApp(
                    navigator = navigator,
                    screens = listOf(MimiScreen(matches = { it is Route.Library }) { route ->
                        val tab = (route as Route.Library).tab
                        DisposableEffect(tab) {
                            mounted.add(tab)
                            onDispose { mounted.remove(tab) }
                        }
                        Box(Modifier.fillMaxSize().background(PressTheme.colors.canvas)) {
                            BasicText(tab.label, Modifier.testTag("test.page.${tab.name}"), style = PressTheme.typography.display)
                        }
                    }),
                    mode = LibraryMode.ThreeDimensional,
                )
            }
        }
        capture("shell-tab-ost")
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("mimi.tab.ambient").performClick()
        compose.mainClock.advanceTimeBy(32)
        recordFrame(compose.onRoot()) { }
        compose.runOnIdle { assertEquals(setOf(Tab.Ost), mounted) }
        compose.onNodeWithTag("mimi.tab.ost").performClick()
        compose.mainClock.advanceTimeBy(64)
        recordFrame(compose.onRoot()) { }
        compose.mainClock.advanceTimeBy(960)
        compose.runOnIdle { assertEquals(setOf(Tab.Ost), mounted) }
        compose.onNodeWithTag("mimi.tab.ambient").performClick()
        compose.mainClock.advanceTimeBy(64)
        recordFrame(compose.onRoot()) { }
        compose.mainClock.advanceTimeBy(96)
        compose.runOnIdle { assertEquals(setOf(Tab.Ost, Tab.Ambient), mounted) }
        compose.onNodeWithTag("test.page.Ost").assertDoesNotExist()
        compose.onNodeWithTag("test.page.Ambient").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(1000)
        compose.runOnIdle { assertEquals(setOf(Tab.Ambient), mounted) }
        capture("shell-tab-ambient")
    }

    @Test
    fun settingsCanOpenBeforeFullDrawAndRemainsMounted() {
        val navigator = Navigator()
        val scope = CoroutineScope(SupervisorJob())
        val launch = NativeLaunch(startPublicProjection(FakeMimiCore(), scope))
        var mounts = 0
        try {
            compose.setContent {
                CompositionLocalProvider(LocalNativeLaunch provides launch) {
                    PressTheme(dark = false) {
                        MimiApp(
                            navigator = navigator,
                            screens = listOf(MimiScreen(matches = { it is Route.Library }) { }),
                            mode = LibraryMode.Classic,
                            settings = MimiSettings {
                                DisposableEffect(Unit) {
                                    mounts++
                                    onDispose { }
                                }
                            },
                        )
                    }
                }
            }
            compose.runOnIdle {
                assertEquals(0, mounts)
                navigator.openSettings()
            }
            compose.runOnIdle {
                assertEquals(1, mounts)
                navigator.back()
            }
            compose.runOnIdle { launch.drawn.value = true }
            compose.runOnIdle { assertEquals(1, mounts) }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun settingsRetainsTheUnderlyingPageAndReleasesItsCoverOnReturn() {
        val navigator = Navigator()
        var pageMounts = 0
        var settingsMounts = 0
        lateinit var underlay: CoverLayer
        compose.setContent {
            PressTheme(dark = true) {
                MimiApp(
                    navigator = navigator,
                    screens = listOf(MimiScreen(matches = { it is Route.Library }) {
                        DisposableEffect(Unit) {
                            pageMounts++
                            underlay = cover
                            onDispose { }
                        }
                        Box(Modifier.fillMaxSize().background(PressTheme.colors.canvas))
                    }),
                    mode = LibraryMode.Classic,
                    settings = MimiSettings {
                        DisposableEffect(Unit) {
                            settingsMounts++
                            onDispose { }
                        }
                        BasicText("显示", modifier = group(0), style = PressTheme.typography.section)
                    },
                )
            }
        }
        compose.runOnIdle {
            assertEquals(1, settingsMounts)
            assertFalse(underlay.isCovered.value)
            navigator.openSettings()
        }
        compose.waitForIdle()
        compose.runOnIdle { assertTrue(underlay.isCovered.value) }
        capture("shell-settings-open")
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("mimi.settings.back").performClick()
        compose.mainClock.advanceTimeBy(32)
        compose.runOnIdle { assertTrue(underlay.isCovered.value) }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(1, pageMounts)
            assertEquals(1, settingsMounts)
            assertFalse(underlay.isCovered.value)
        }
    }

    private fun capture(name: String) {
        val folder = System.getenv("MIMI_SHELL_CAPTURE_DIR") ?: return
        val file = File(folder, "$name.png")
        val directory = requireNotNull(file.parentFile)
        require(directory.isDirectory || directory.mkdirs())
        compose.onRoot().captureRoboImage(file.absolutePath)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun <T> recordFrame(node: SemanticsNodeInteraction, inspect: (File) -> T): T {
        val image = File.createTempFile("mimi-shell-frame", ".png")
        try {
            node.captureRoboImage(image.absolutePath, RoborazziOptions(taskType = RoborazziTaskType.Record))
            return inspect(image)
        } finally {
            image.delete()
        }
    }
}
