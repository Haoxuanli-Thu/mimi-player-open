package app.mimi.player.ui.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.core.Cue
import app.mimi.player.core.FakeMimiCore
import app.mimi.player.core.Kind
import app.mimi.player.core.LibraryStyle
import app.mimi.player.core.MediaCore
import app.mimi.player.core.NativeVideoOutput
import app.mimi.player.core.PlaybackState
import app.mimi.player.core.SpectrumStatus
import app.mimi.player.core.Track
import app.mimi.player.core.Work
import app.mimi.player.ui.copy.Copy
import app.mimi.player.ui.press.PressColors
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressTint
import app.mimi.player.ui.press.awaitPressSurfaceBakes
import app.mimi.player.ui.press.preloadPressIcons
import app.mimi.player.ui.press.preloadPressResources
import app.mimi.player.ui.press.warmPressSurfaces
import app.mimi.player.ui.shell.HiddenVideoFullscreenEffect
import app.mimi.player.ui.shell.MimiNativeApp
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.videolan.libvlc.util.VLCVideoLayout
import app.mimi.player.ui.press.parityDirectory

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w424dp-h852dp-480dpi")
class PlayerParityTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun publicPaused() = capturePublicPaused(dark = false)

    @Test
    fun publicPausedDark() = capturePublicPaused(dark = true)

    @Test
    fun hiddenDiscUsesTheShortLabelAsItsGrooveSeed() {
        val model = PlayerModel("work", "track", "Track", "A🌙BCDEFGHI", 0, 12, 1_000L)
        val colors = PressColors.Light
        val tint = PressTint.Persimmon.colors(false)
        val hidden = playerDiscSpec(model, hidden = true, colors, tint, 300f, 3f)
        val public = playerDiscSpec(model, hidden = false, colors, tint, 300f, 3f)

        assertEquals("A🌙BCDEFG", hidden.album)
        assertEquals(hidden.album, hidden.grooveSeedKey)
        assertEquals("00 / 12", hidden.label)
        assertEquals(model.workId, public.grooveSeedKey)
        assertEquals("01 / 12", public.label)
    }

    @Test
    fun captionBackgroundTogglesFocusAndCueStillSeeks() {
        val cues = listOf(Cue("cue", 1_000L, 2_000L, "Caption text", ""))
        val sample = PlaybackState(workId = "work", trackId = "track", durationMs = 5_000L)
        val clock = PlayerClock(sample, "work", "track", 5_000L)
        val seeks = mutableListOf<Long>()
        var focused = false
        compose.setContent {
            PressTheme(dark = false) {
                PlayerCaptions(
                    cues, PlayerCaptionStatus.Ready, null, clock, 0L, 1f,
                    follows = false, covered = false, onSeek = seeks::add,
                    onGenerate = null, onRetry = null, onCopy = null,
                    modifier = Modifier.fillMaxSize().testTag("caption-reader"),
                    onToggleFocus = { focused = !focused },
                )
            }
        }

        compose.onNodeWithText("Caption text").performTouchInput { click() }
        compose.onNodeWithTag("caption-reader").performTouchInput { click(Offset(center.x, 12f)) }

        compose.runOnIdle {
            assertEquals(listOf(1_000L), seeks)
            assertTrue(focused)
        }
        compose.onNodeWithTag("caption-reader").performTouchInput { click(Offset(center.x, 12f)) }
        compose.runOnIdle {
            assertEquals(listOf(1_000L), seeks)
            assertTrue(!focused)
        }
    }

    @Test
    fun spectrumDenialKeepsPermissionActionAndPlaybackOwnsCapture() {
        val changes = mutableListOf<Pair<Boolean, Boolean>>()
        var grant = false
        val media = object : MediaCore by FakeMimiCore().media {
            override val spectrumPermission = MutableStateFlow(false)

            override suspend fun setSpectrum(on: Boolean, ask: Boolean): SpectrumStatus {
                changes += on to ask
                if (ask && grant) spectrumPermission.value = true
                return SpectrumStatus(permission = spectrumPermission.value, running = on && spectrumPermission.value)
            }
        }
        val playing = mutableStateOf(false)
        val visible = mutableStateOf(true)
        val start = true to false
        val stop = false to false
        compose.setContent {
            PressTheme(dark = false) {
                val spectrum = rememberPlayerSpectrum(media, visible.value, playing.value)
                val tint = PressTheme.tint
                PlayerSpectrumStrip(
                    tint.tint, tint.deep, PressTheme.colors.ink, { 0L }, { spectrum.sample?.value },
                    { playing.value && visible.value }, spectrum.enable,
                )
            }
        }

        compose.onNodeWithText(Copy.Player.showSpectrum).performClick()
        compose.onNodeWithText(Copy.Player.showSpectrum).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(listOf(true to true, stop), changes)
            grant = true
        }
        compose.onNodeWithText(Copy.Player.showSpectrum).performClick()
        compose.onNodeWithText(Copy.Player.showSpectrum).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(listOf(true to true, stop, true to true, stop), changes)
            playing.value = true
        }
        compose.runOnIdle {
            assertEquals(start, changes.last())
            playing.value = false
        }
        compose.runOnIdle {
            assertEquals(stop, changes.last())
            playing.value = true
        }
        compose.runOnIdle {
            assertEquals(start, changes.last())
            visible.value = false
        }
        compose.runOnIdle { assertEquals(stop, changes.last()) }
    }

    @Test
    fun fullscreenVideoResizesTheMountedSurfaceAndRestoresInline() {
        val track = PlayerModel("work", "track", "Track", "Album", 0, 1, 10_000L)
        val playback = MutableStateFlow(PlaybackState(workId = track.workId, trackId = track.trackId, durationMs = track.durationMs))
        val fullscreen = mutableStateOf(false)
        var attachments = 0
        var detachments = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            PressTheme(dark = false) {
                HiddenPlayer(
                    HiddenPlayerModel(track, videoAvailable = true, videoFullscreen = fullscreen.value),
                    playback, HiddenPlayerTab.Video,
                    HiddenPlayerActions(idleActions(), {}, {}, {}, onFullscreenVideo = { fullscreen.value = !fullscreen.value }),
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    videoPane = { modifier ->
                        DisposableEffect(Unit) {
                            attachments++
                            onDispose { detachments++ }
                        }
                        Box(modifier.testTag("video-surface"))
                    },
                )
            }
        }
        compose.mainClock.advanceTimeByFrame()
        val surface = compose.onNodeWithTag("video-surface")
        val viewport = compose.onNodeWithTag("mimi.player.hidden")
        val inlineBounds = surface.fetchSemanticsNode().boundsInRoot
        val viewportBounds = viewport.fetchSemanticsNode().boundsInRoot
        assertTrue(inlineBounds.height < viewportBounds.height)

        compose.onNodeWithContentDescription("全屏播放").performTouchInput { click() }
        compose.mainClock.advanceTimeBy(32L)
        assertEquals(viewportBounds, surface.fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithContentDescription("隐藏播放控件").performClick()
        compose.mainClock.advanceTimeBy(32L)
        compose.onNodeWithContentDescription("退出全屏").assertDoesNotExist()
        compose.onNodeWithContentDescription("显示播放控件").performClick()
        compose.mainClock.advanceTimeBy(175L)
        compose.onNodeWithContentDescription("退出全屏").performTouchInput { click() }
        compose.mainClock.advanceTimeBy(32L)
        assertEquals(inlineBounds, surface.fetchSemanticsNode().boundsInRoot)
        compose.runOnIdle {
            assertEquals(1, attachments)
            assertEquals(0, detachments)
        }
    }

    @Test
    fun fullscreenKeepsOrientationAcrossTracksAndReleasesEachEntryOnExit() {
        val requests = mutableListOf<Triple<String, String, Boolean>>()
        val media = object : MediaCore by FakeMimiCore().media {
            override suspend fun fullscreen(workId: String, trackId: String, enabled: Boolean) {
                requests += Triple(workId, trackId, enabled)
            }
        }
        val trackId = mutableStateOf("first")
        val fullscreen = mutableStateOf(true)
        val mounted = mutableStateOf(true)
        compose.setContent {
            if (mounted.value) HiddenVideoFullscreenEffect(media, "work", trackId.value, fullscreen.value) { throw it }
        }
        compose.runOnIdle {
            assertEquals(listOf(Triple("work", "first", true)), requests)
            trackId.value = "second"
        }
        compose.runOnIdle {
            assertEquals(1, requests.size)
            fullscreen.value = false
        }
        compose.runOnIdle {
            assertEquals(Triple("work", "first", false), requests.last())
            fullscreen.value = true
        }
        compose.runOnIdle {
            assertEquals(Triple("work", "second", true), requests.last())
            mounted.value = false
        }
        compose.runOnIdle { assertEquals(Triple("work", "second", false), requests.last()) }
    }

    @Test
    fun publicTransportKeepsItsMarginInsideTheNavigationBar() {
        val model = PlayerModel("work", "track", "Track", "Album", 0, 1, 1_000L)
        val playback = MutableStateFlow(PlaybackState(workId = model.workId, trackId = model.trackId, durationMs = model.durationMs))
        compose.mainClock.autoAdvance = false
        compose.setContent {
            PressTheme(dark = false) {
                PublicPlayer(
                    model, playback, idleActions(),
                    windowInsets = WindowInsets(top = 24.dp, bottom = 48.dp),
                )
            }
        }
        val root = compose.onNodeWithTag("mimi.player.public").fetchSemanticsNode().boundsInRoot
        val play = compose.onNodeWithContentDescription(Copy.Player.play).fetchSemanticsNode().boundsInRoot
        assertEquals((48f + 20f) * 3f, root.bottom - play.bottom, 1f)
    }

    @Test
    fun publicAlbumPlayControlOpensTheNativeDeck() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val core = FakeMimiCore()
        runBlocking {
            preloadPressResources(context)
            core.settings.setLibraryStyle(LibraryStyle.CLASSIC)
            core.playback.play("qa27-0", "qa27-t0-0")
            core.playback.toggle()
        }
        compose.setContent {
            MimiNativeApp(
                core = core,
                darkOverride = false,
            )
        }
        compose.onNodeWithText("QA Game 0").performClick()
        compose.onNodeWithText("QA Album 1").performClick()
        compose.mainClock.advanceTimeBy(800L)
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("继续播放").assertIsDisplayed().performTouchInput { click() }
        compose.mainClock.advanceTimeBy(1_500L)
        compose.onNodeWithTag("mimi.player.public").assertIsDisplayed()
        compose.onNodeWithTag("mimi.queue.open").assertIsDisplayed()
        assertEquals("qa27-t0-0", core.playback.state.value.trackId)
        assertTrue(core.playback.state.value.playing)
    }

    @Test
    fun publicFlightLeavesTheSourceAndHandsOffToTheDeck() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val artwork = context.assets.open("ambient/rain.png").use { BitmapFactory.decodeStream(it).asImageBitmap() }
        val model = PlayerModel("qa27-0", "qa27-t0-0", "QA Track 1", "QA Album 1", 0, 26, 35_500)
        val playback = MutableStateFlow(PlaybackState(workId = model.workId, trackId = model.trackId, durationMs = model.durationMs))
        val tint = PressTint.Citron.colors(dark = false)
        val palette = PressColors.Light
        val disc = runBlocking {
            val resources = preloadPressResources(context)
            preparePlayerDisc(
                PlayerDiscSpec(model.workId, model.albumTitle, "01 / 26", tint.tint, tint.deep, palette.paper, palette.ink, palette.canvas, 550f, 3f),
                resources.mono600,
            )
        }
        val cover = Rect(72f, 126f, 456f, 510f)
        val origin = PlayerFlightOrigin(cover, artwork, cover.translate(Offset(155f, 0f)), disc = disc, takeoffNanos = 1L)
        var sourceLeaves = 0
        var handoffs = 0
        var queueOpened = false
        var progress = 0f
        compose.mainClock.autoAdvance = false
        compose.setContent {
            PressTheme(dark = false, tint = PressTint.Citron) {
                PublicPlayer(
                    model.copy(disc = disc),
                    playback,
                    idleActions().copy(
                        onFlightStarted = { sourceLeaves++ },
                        onFlightProgress = { progress = it },
                        onFlightFinished = { handoffs++ },
                        onQueue = { queueOpened = true },
                    ),
                    flight = origin,
                )
            }
        }
        compose.mainClock.advanceTimeByFrame()
        capture("mimi.player.public", "public-flight-takeoff.png")
        compose.mainClock.advanceTimeBy(64)
        capture("mimi.player.public", "public-flight-middle.png")
        compose.runOnIdle {
            assertEquals(1, sourceLeaves)
            assertEquals(0, handoffs)
            assertTrue(progress > .08f)
        }
        compose.mainClock.advanceTimeBy(144)
        capture("mimi.player.public", "public-flight-handoff.png")
        compose.mainClock.advanceTimeBy(650)
        capture("mimi.player.public", "public-flight-settled.png")
        compose.onNodeWithTag("mimi.queue.open").performClick()
        compose.runOnIdle {
            assertEquals(1, sourceLeaves)
            assertEquals(1, handoffs)
            assertTrue(queueOpened)
        }
    }

    @Test
    fun downwardPullRestoresOrClosesThePublicDeck() {
        val model = PlayerModel("work", "track", "Track", "Album", 0, 1, 10_000L)
        val playback = MutableStateFlow(PlaybackState(workId = model.workId, trackId = model.trackId, durationMs = model.durationMs))
        var sources = 0
        var closes = 0
        val progress = mutableListOf<Float>()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            PressTheme(dark = false) {
                PublicPlayer(
                    model, playback,
                    idleActions().copy(onClose = { closes++ }, onCollapseProgress = { progress.add(it) }),
                    collapseOrigin = { work ->
                        assertEquals(model.workId, work)
                        sources++
                        PlayerFlightOrigin(Rect(72f, 132f, 456f, 516f), null)
                    },
                )
            }
        }
        compose.mainClock.advanceTimeBy(160)
        val deck = compose.onNodeWithTag("mimi.player.public")
        deck.performTouchInput { swipe(Offset(120f, 600f), Offset(120f, 900f), durationMillis = 400L) }
        compose.mainClock.advanceTimeBy(1_200)
        compose.runOnIdle {
            assertEquals(1, sources)
            assertEquals(0, closes)
            assertTrue(progress.any { it > .1f })
            assertEquals(0f, progress.last(), .001f)
        }
        deck.performTouchInput { swipe(Offset(120f, 600f), Offset(120f, 1_400f), durationMillis = 500L) }
        compose.mainClock.advanceTimeBy(1_200)
        compose.runOnIdle {
            assertEquals(2, sources)
            assertEquals(1, closes)
            assertEquals(1f, progress.last(), .001f)
        }
    }

    private fun capturePublicPaused(dark: Boolean) {
        val track = Track("qa27-t0-0", "QA Track 1", durationMs = 35_500)
        val next = Track("qa27-t0-1", "QA Track 2", durationMs = 36_000)
        val work = Work("qa27-0", "QA Album 1", Kind.OST, game = "QA Game 0", tracks = listOf(track, next), favorite = true)
        val core = FakeMimiCore(works = listOf(work), nowNanos = SystemClock::elapsedRealtimeNanos)
        runBlocking {
            core.playback.play(work.id, track.id)
            core.playback.toggle()
        }
        val c = if (dark) PressColors.Dark else PressColors.Light
        val tint = PressTint.Citron.colors(dark)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val artwork = context.assets.open("ambient/rain.png").use { BitmapFactory.decodeStream(it).asImageBitmap() }
        val disc = runBlocking {
            val resources = preloadPressResources(context)
            preloadPressIcons(context, *PlayerIcon.entries.map { it.resource }.toIntArray())
            preparePlayerDisc(
                PlayerDiscSpec(work.id, work.title, "01 / 26", tint.tint, tint.deep, c.paper, c.ink, c.canvas, 550f, 3f),
                resources.mono600,
            )
        }
        val model = PlayerModel(
            work.id, track.id, track.title, work.title + " · " + work.game, 0, 26,
            track.durationMs, albumTitle = work.title, nextTitle = next.title, favorite = true, cover = artwork, disc = disc,
        )
        var queueOrigin: Rect? = null
        var favoriteToggled = false
        var nextChanges = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            PressTheme(dark = dark, tint = PressTint.Citron) {
                PublicPlayer(
                    model, core.playback.state,
                    idleActions().copy(
                        onQueue = { queueOrigin = it },
                        onFavorite = { favoriteToggled = true },
                        onNext = { nextChanges++ },
                    ),
                )
            }
        }
        compose.mainClock.advanceTimeBy(1_500)
        compose.waitForIdle()
        runBlocking { awaitPressSurfaceBakes() }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag("mimi.queue.open").assertIsDisplayed()
        compose.onNodeWithText("QA Track 1").assertIsDisplayed()
        val root = compose.onNodeWithTag("mimi.player.public").fetchSemanticsNode().boundsInRoot
        val counter = compose.onNodeWithText(Copy.Player.trackIndex("1", "26")).fetchSemanticsNode().boundsInRoot
        val upNext = compose.onNodeWithText(Copy.Player.upNext(next.title)).fetchSemanticsNode().boundsInRoot
        val timeLeft = compose.onNodeWithText("-00:35").fetchSemanticsNode().boundsInRoot
        assertEquals(root.center.x, counter.center.x, 1f)
        assertEquals(root.center.x, upNext.center.x, 1f)
        assertEquals(root.right - 72f, timeLeft.right, 1f)
        capture("mimi.player.public", if (dark) "public-dark-paused.png" else "public-paused.png")
        compose.onNodeWithContentDescription(Copy.Player.unfavorite).performTouchInput { click() }
        compose.onNodeWithTag("mimi.queue.open").performClick()
        compose.onNodeWithContentDescription(Copy.Player.next).performTouchInput { click() }
        compose.runOnIdle {
            assertTrue(favoriteToggled)
            assertEquals(1, nextChanges)
            val bounds = checkNotNull(queueOrigin)
            assertTrue(bounds.center.x > 1_000f)
            assertEquals(138f, bounds.width, .5f)
        }
    }

    @Test
    fun hiddenCaptions() {
        val track = PlayerModel("hidden-fixture", "h-track-1", "最初のトラック", "試験作品", 0, 2, 35_500)
        val model = HiddenPlayerModel(
            track = track,
            captions = listOf(Cue("first", 0, 4_000, "第一行字幕", "はじめの字幕"), Cue("second", 4_000, 10_000, "第二行字幕")),
            captionStatus = PlayerCaptionStatus.Ready,
            followCaptions = false,
        )
        val playback = MutableStateFlow(PlaybackState(workId = track.workId, trackId = track.trackId, durationMs = track.durationMs))
        runBlocking { warmPressSurfaces(3f) }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            PressTheme(dark = true, tint = PressTint.Plum) {
                HiddenPlayer(model, playback, HiddenPlayerTab.Captions, HiddenPlayerActions(idleActions(), {}, {}, {}))
            }
        }
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        runBlocking { awaitPressSurfaceBakes() }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("第一行字幕").assertIsDisplayed()
        compose.onNodeWithText("はじめの字幕").assertIsDisplayed()
        capture("mimi.player.hidden", "hidden-captions.png")
    }

    @Test
    fun hiddenMissingCaptionsKeepTheDeckInsideTheNavigationBar() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cover = context.assets.open("ambient/rain.png").use { BitmapFactory.decodeStream(it).asImageBitmap() }
        val track = PlayerModel("qa27-24", "qa27-t24-0", "QA Track 1", "QA Album 25", 0, 26, 35_500, favorite = true, cover = cover)
        val playback = MutableStateFlow(PlaybackState(workId = track.workId, trackId = track.trackId, durationMs = track.durationMs))
        val bottomInset = mutableStateOf(0.dp)
        var generated = false
        runBlocking {
            preloadPressResources(context)
            warmPressSurfaces(3f)
        }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            PressTheme(dark = true, tint = PressTint.Persimmon) {
                HiddenPlayer(
                    HiddenPlayerModel(track),
                    playback, HiddenPlayerTab.Captions,
                    HiddenPlayerActions(idleActions(), {}, {}, {}, onGenerateCaptions = { generated = true }),
                    windowInsets = WindowInsets(bottom = bottomInset.value),
                )
            }
        }
        compose.mainClock.advanceTimeBy(160L)
        compose.onNodeWithText("此曲目无字幕").assertIsDisplayed()
        compose.onNodeWithText("−00:35").assertIsDisplayed()
        capture("mimi.player.hidden", "hidden-missing-captions.png")
        compose.onNodeWithText("生成中文字幕").performClick()
        compose.runOnIdle {
            assertTrue(generated)
            bottomInset.value = 48.dp
        }
        compose.mainClock.advanceTimeByFrame()
        val root = compose.onNodeWithTag("mimi.player.hidden").fetchSemanticsNode().boundsInRoot
        val play = compose.onNodeWithContentDescription(Copy.Player.play).fetchSemanticsNode().boundsInRoot
        assertEquals((48f + 16f) * 3f, root.bottom - play.bottom, 1f)
    }

    @Test
    fun seekOwnsPositionUntilRelease() {
        val now = SystemClock.elapsedRealtimeNanos().coerceAtLeast(1L)
        val sample = PlaybackState(
            workId = "work", trackId = "track", durationMs = 100_000,
            positionMs = 10_000, sampledAtElapsedNanos = now, playing = true, speed = 1.5f,
        )
        val clock = PlayerClock(sample, "work", "track", 100_000)
        clock.tick(now + 2_000_000_000L)
        assertEquals(10_000L, clock.position)
        clock.beginSeek(.75f)
        clock.update(sample.copy(positionMs = 8_000L, sampledAtElapsedNanos = now + 2_000_000_000L), now + 2_000_000_000L)
        assertEquals(75_000L, clock.position)
        var dispatched = -1L
        clock.finishSeek { dispatched = it }
        assertEquals(75_000L, dispatched)
        clock.update(sample.copy(positionMs = 75_000, sampledAtElapsedNanos = now + 3_000_000_000L), now + 3_000_000_000L)
        assertEquals(75_000L, clock.position)
    }

    @Test
    fun seekMagnifierFollowsAndReleasesThePointer() {
        val magnifier = ScrubMagnifier()
        val step = 14f
        val inset = 2.4f
        val finger = 44 * step + inset
        var nanos = 1_000_000_000L
        magnifier.update(finger, step, inset, 3f) { nanos }
        assertTrue(magnifier.needsFrames)
        nanos += 120_000_000L
        magnifier.update(finger, step, inset, 3f) { nanos }
        assertEquals(10f, magnifier.extra(44), .001f)
        assertEquals(0f, magnifier.extra(0), .001f)
        assertEquals(false, magnifier.needsFrames)
        magnifier.update(Float.NaN, step, inset, 3f) { nanos }
        assertTrue(magnifier.needsFrames)
        nanos += 120_000_000L
        magnifier.update(Float.NaN, step, inset, 3f) { nanos }
        assertEquals(0f, magnifier.extra(44), .001f)
        assertEquals(false, magnifier.needsFrames)
    }

    @Test
    fun captionOverlapAndGapRetainTheRightLine() {
        val timeline = PlayerCaptionTimeline(
            listOf(
                Cue("long", 0L, 20_000L, "first"),
                Cue("short", 5_000L, 7_000L, "second"),
                Cue("last", 22_000L, 23_000L, "third"),
            ),
        )
        assertEquals(1, timeline.activeAt(6_000, keepLast = true))
        assertEquals(0, timeline.activeAt(8_000, keepLast = true))
        assertEquals(1, timeline.activeAt(21_000, keepLast = true))
        assertEquals(-1, timeline.activeAt(21_000, keepLast = false))
    }

    @Test
    fun flightReusesTheMeasuredStageAndDelaysTheDisc() {
        val from = Rect(72f, 144f, 456f, 528f)
        val stage = PlayerStageState(
            PlayerFlightOrigin(from, null, discBoundsPx = from.translate(Offset(150f, 0f)), takeoffNanos = 991_666_667L),
        )
        stage.rememberGeometry(1300, 1272, 3f)
        stage.stageBounds = Rect(0f, 192f, 1272f, 1492f)
        stage.hasLaidOut = true
        assertEquals(false, stage.onFrame(1_000_000_000L, playing = false, reduced = false))
        assertTrue(stage.coverProgress > .01f)
        assertEquals(0f, stage.discProgress)

        val initialTarget = stage.sleeveBounds(3f)
        stage.rememberGeometry(900, 1080, 3f)
        stage.stageBounds = Rect(0f, 192f, 1080f, 1092f)
        assertTrue(stage.sleeveBounds(3f).width < initialTarget.width)
        var now = 1_000_000_000L
        var finished = false
        while (now < 2_000_000_000L && !finished) {
            now += 8_333_333L
            finished = stage.onFrame(now, playing = false, reduced = false)
        }
        assertTrue(finished)
        assertEquals(false, stage.flying)
        assertEquals(1f, stage.discProgress)
    }

    @Test
    fun coverOnlyFlightRevealsTheRecordAfterTheSleeveLands() {
        val from = Rect(72f, 144f, 456f, 528f)
        val stage = PlayerStageState(PlayerFlightOrigin(from, null, takeoffNanos = 991_666_667L))
        stage.rememberGeometry(1300, 1272, 3f)
        stage.stageBounds = Rect(0f, 192f, 1272f, 1492f)
        stage.hasLaidOut = true
        var now = 1_000_000_000L
        while (now < 2_000_000_000L && stage.flying) {
            stage.onFrame(now, playing = false, reduced = false)
            now += 8_333_333L
        }
        assertEquals(false, stage.flying)
        assertTrue(stage.revealingDisc)
        assertEquals(0f, stage.revealAlpha)
        stage.onFrame(now + 200_000_000L, playing = false, reduced = false)
        assertTrue(stage.revealingDisc)
        assertEquals(1f, stage.revealAlpha)
        stage.onFrame(now + 540_000_000L, playing = false, reduced = false)
        assertEquals(false, stage.revealingDisc)
        assertEquals(1f, stage.revealProgress)
    }

    @Test
    fun videoSurfaceDetachesWhenCovered() {
        val track = PlayerModel("video-work", "video-track", "動画", "作品", 0, 1, 35_500)
        val state = MutableStateFlow(PlaybackState(workId = track.workId, trackId = track.trackId, durationMs = track.durationMs))
        val attached = mutableStateOf<VLCVideoLayout?>(null)
        val covered = mutableStateOf(false)
        val media = object : MediaCore by FakeMimiCore().media, NativeVideoOutput {
            override fun attach(view: VLCVideoLayout, workId: String, trackId: String, captions: Boolean) {
                assertEquals(track.workId, workId)
                assertEquals(track.trackId, trackId)
                attached.value = view
            }

            override fun detach(view: VLCVideoLayout) {
                if (attached.value === view) attached.value = null
            }
        }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            PressTheme(dark = true) {
                HiddenPlayer(
                    HiddenPlayerModel(track, videoAvailable = true),
                    state, HiddenPlayerTab.Video, HiddenPlayerActions(idleActions(), {}, {}, {}),
                    covered = covered.value,
                    media = media,
                )
            }
        }
        compose.mainClock.advanceTimeBy(150)
        compose.runOnIdle {
            val view = checkNotNull(attached.value)
            assertEquals(16.0 / 9.0, view.width.toDouble() / view.height, .01)
            covered.value = true
        }
        compose.mainClock.advanceTimeBy(150)
        compose.runOnIdle { assertEquals(null, attached.value) }
    }

    @Test
    fun recordScrubStopsAtTheTrackEdge() {
        val stage = PlayerStageState(null)
        stage.beginSpin(Offset(100f, 0f), positionMs = 10_000L)
        val target = stage.spin(Offset(0f, 100f), position = 10_000.0, duration = 17_000L)
        assertEquals(16_999.0, target, .1)
        assertEquals(SpinReadout(17, 7), stage.spinReadout)
        assertTrue(stage.spinAtEdge)
        assertTrue(stage.spinReadoutVisible)
        stage.releaseSpin()
        assertEquals(false, stage.spinReadoutVisible)
    }

    @Test
    fun trackChangeFadesTheOutgoingRecordThenRevealsTheReplacement() {
        val turn = PlayerRecordTurn()
        val start = 1_000_000_000L
        turn.start(-1, 40f, now = start)
        turn.advance(start + 120_000_000L)
        assertTrue(turn.leaving)
        assertTrue(turn.offsetX < 0f)
        assertTrue(turn.angle < 40f)
        assertTrue(turn.opacity in 0f..1f && turn.opacity < 1f)
        turn.advance(start + 259_000_000L)
        assertEquals(false, turn.leaving)
        assertEquals(0f, turn.opacity, .001f)
        assertEquals(0f, turn.reveal, .001f)
        turn.advance(start + 437_000_000L)
        assertEquals(1f, turn.opacity, .001f)
        assertTrue(turn.reveal > 0f)
        turn.advance(start + 800_000_000L)
        assertEquals(false, turn.active)
        assertEquals(1f, turn.sleeveScale, .001f)
    }

    @Test
    fun sleeveSwipeUsesResistanceAndCanCatchTheReturn() {
        val stage = PlayerStageState(null)
        val origin = stage.holdSleeve()
        stage.dragSleeve(origin, -100f)
        assertEquals(-45f, stage.sleeveOffset, .001f)
        stage.releaseSleeve(0f)
        var frame = 1_000_000_000L
        stage.onFrame(frame, playing = false, reduced = false)
        frame += 8_333_333L
        stage.onFrame(frame, playing = false, reduced = false)
        val caught = stage.holdSleeve()
        assertTrue(caught in -45f..0f)
        frame += 8_333_333L
        stage.onFrame(frame, playing = false, reduced = false)
        assertEquals(caught, stage.sleeveOffset, .001f)
        stage.releaseSleeve(-200f)
        repeat(140) {
            frame += 8_333_333L
            stage.onFrame(frame, playing = false, reduced = false)
        }
        assertEquals(0f, stage.sleeveOffset, .001f)
    }

    @Test
    fun reducedMotionSleeveSettlesWithoutSway() {
        val stage = PlayerStageState(null)
        var frame = 1_000_000_000L
        stage.onFrame(frame, playing = false, reduced = true)
        assertEquals(0f, stage.yaw, .001f)
        repeat(180) {
            frame += 8_333_333L
            stage.onFrame(frame, playing = false, reduced = true)
        }
        assertEquals(-10f, stage.pitch, .01f)
        assertEquals(-18f, stage.yaw, .01f)
    }

    @Test
    fun spectrumClearsOnPauseAndStaysFlatWithoutRealSamples() {
        val tint = PressTint.Citron.colors(dark = false)
        val renderer = PlayerSpectrumRenderer(tint.tint, tint.deep, PressColors.Light.ink)
        val bitmap = Bitmap.createBitmap(240, 56, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val nanos = 1_000_000_000L
        assertEquals(false, renderer.needsFrames)
        val sound = PlayerSpectrumSample(FloatArray(32) { .8f }, nanos)
        renderer.draw(canvas, 240f, 56f, sound, nanos, true)
        assertTrue(renderer.needsFrames)
        renderer.draw(canvas, 240f, 56f, sound, nanos, false)
        assertEquals(false, renderer.needsFrames)
        renderer.draw(canvas, 240f, 56f, null, nanos + 8_333_333L, true)
        assertEquals(false, renderer.needsFrames)
        renderer.draw(canvas, 240f, 56f, sound, nanos + 600_000_000L, true)
        assertEquals(false, renderer.needsFrames)
    }

    private fun idleActions() = PlayerActions(
        onClose = {}, onQueue = {}, onAlbum = {}, onFavorite = {}, onToggle = {},
        onPrevious = {}, onNext = {}, onSeek = {}, onRepeat = {}, onSleep = {},
    )

    private fun capture(tag: String, file: String) {
        val output = parityDirectory("player/compose/$file")
        val folder = checkNotNull(output.parentFile)
        check(folder.isDirectory || folder.mkdirs())
        compose.onNodeWithTag(tag).captureRoboImage(output.absolutePath)
    }
}
