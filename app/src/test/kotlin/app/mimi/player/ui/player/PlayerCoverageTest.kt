package app.mimi.player.ui.player

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.core.FakeMimiCore
import app.mimi.player.core.PlaybackState
import app.mimi.player.ui.press.LocalPressRotorEvidence
import app.mimi.player.ui.press.PressColors
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressTint
import app.mimi.player.ui.press.awaitPressSurfaceBakes
import app.mimi.player.ui.press.parityDirectory
import app.mimi.player.ui.press.preloadPressResources
import app.mimi.player.ui.press.recordPressScreenshot
import app.mimi.player.ui.press.warmPressSurfaces
import app.mimi.player.ui.public.PublicAlbum
import app.mimi.player.ui.public.PublicAlbumKind
import app.mimi.player.ui.public.PublicAlbumPage
import app.mimi.player.ui.public.PublicCoverCache
import app.mimi.player.ui.public.PublicCoverSource
import app.mimi.player.ui.public.PublicPlayback
import app.mimi.player.ui.public.PublicTrack
import app.mimi.player.ui.queue.PaperSheetHost
import app.mimi.player.ui.queue.PaperSheetState
import app.mimi.player.ui.queue.PaperSheetStyle
import app.mimi.player.ui.queue.PlayOptionsActions
import app.mimi.player.ui.queue.PlayOptionsModel
import app.mimi.player.ui.queue.PlayOptionsSheet
import app.mimi.player.ui.queue.PlaybackSpeedSheet
import app.mimi.player.ui.queue.RepeatModeSheet
import app.mimi.player.ui.queue.paperSheetBackdrop
import app.mimi.player.ui.queue.rememberPaperSheetState
import app.mimi.player.ui.shell.QueueControls
import app.mimi.player.ui.shell.WorkSleepTimerSheet
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val FixtureTag = "mimi.player.coverage"
private const val LongAlbum = "极长的专辑标题用于验证中文与 English 在窄屏上的折行位置"
private val publicStates = listOf("paused", "paused-no-cover", "repeat", "sleep")
private val hiddenStates = listOf("captions", "cover", "long-title", "options", "speed", "sleep")

private data class PlayerCapture(
    val variant: String,
    val key: String,
    val pose: PlayerCoverPose?,
    val equivalentKey: String? = null,
)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w424dp-h852dp-480dpi")
class PlayerCoverageTest {
    @get:Rule val compose = createComposeRule()

    @Test fun publicLight() = record(hidden = false, dark = false)
    @Test fun publicDark() = record(hidden = false, dark = true)
    @Test fun hiddenLight() = record(hidden = true, dark = false)
    @Test fun hiddenDark() = record(hidden = true, dark = true)

    private fun record(hidden: Boolean, dark: Boolean) {
        val revision = System.getenv("MIMI_PLAYER_CAPTURE_SHA")
        assumeTrue(!revision.isNullOrBlank())
        requireNotNull(revision).also { require(it.matches(Regex("[a-f0-9]{7,40}"))) }
        val root = checkNotNull(System.getenv("MIMI_BUILD_ROOT"))
        val output = parityDirectory("native-captures/$revision")
        val reference = System.getenv("MIMI_PLAYER_REFERENCE_SIDECARS")?.let(::File)
            ?: File(root, "goldens/2.7.1-sidecars")
        val context = ApplicationProvider.getApplicationContext<Context>()
        val imageBytes = context.assets.open("ambient/rain.png").use { it.readBytes() }
        val photo = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size).asImageBitmap()
        val source = PublicCoverSource("qa27-0", "ambient/rain.png", 0L)
        val album = PublicAlbum(
            "qa27-0", "QA Album 1", PublicAlbumKind.Ost,
            List(26) { index -> PublicTrack("qa27-t0-$index", "QA Track ${index + 1}", 35_500L) },
            game = "QA Game 0", favorite = true, cover = source, resumeTrackId = "qa27-t0-0",
        )
        val covers = PublicCoverCache { imageBytes }
        val states = if (hidden) hiddenStates else publicStates
        val pressTint = if (hidden) PressTint.Persimmon else PressTint.Citron
        val models = runBlocking {
            val fonts = preloadPressResources(context)
            warmPressSurfaces(3f)
            if (!hidden) {
                covers.prefetchCover(source, 384)
                covers.prefetchCover(source, 1_056)
            }
            val colors = if (dark) PressColors.Dark else PressColors.Light
            val tint = pressTint.colors(dark)
            val geometry = if (hidden) hiddenStageGeometry(852f, 424f) else playerStageGeometry(852f, 424f)
            val decks = states.associateWith { playerModel(hidden, it, photo, album) }
            val stageModel = decks.getValue(if (hidden) "cover" else "paused")
            val disc = preparePlayerDisc(playerDiscSpec(stageModel, hidden, colors, tint, geometry.discSize, 3f), fonts.mono600)
            decks.mapValues { (_, model) -> model.copy(disc = disc) }
        }
        val space = if (hidden) "hidden" else "public"
        val theme = if (dark) "dark" else "light"
        val captures = states.flatMap { variant ->
            val classicKey = "$space/classic/$theme/player/$variant"
            val fieldKey = "$space/field/$theme/player/$variant"
            val classicPose = readSleevePose(reference, classicKey)
            val fieldPose = readSleevePose(reference, fieldKey)
            if (classicPose == fieldPose) {
                listOf(PlayerCapture(variant, classicKey, classicPose, equivalentKey = fieldKey))
            } else {
                listOf(PlayerCapture(variant, classicKey, classicPose), PlayerCapture(variant, fieldKey, fieldPose))
            }
        }
        var scenario by mutableStateOf(captures.first())
        val photograph = AtomicReference<Pair<Rect, Float>?>()
        val recordPhoto: (Rect, Float) -> Unit = { rect, radius -> photograph.set(rect to radius) }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            PressTheme(dark = dark, tint = pressTint) {
                key(scenario.key) {
                    CompositionLocalProvider(
                        LocalPlayerPhotoBounds provides recordPhoto,
                        LocalPlayerCoverPose provides scenario.pose,
                        LocalPressRotorEvidence provides true,
                    ) {
                        PlayerFixture(hidden, scenario.variant, models.getValue(scenario.variant), album, covers)
                    }
                }
            }
        }
        for (capture in captures) {
            compose.runOnIdle {
                if (capture != scenario) {
                    photograph.set(null)
                    scenario = capture
                }
            }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(1_600L)
            compose.waitForIdle()
            runBlocking { awaitPressSurfaceBakes() }
            compose.mainClock.advanceTimeBy(160L)
            val key = capture.key
            compose.recordPressScreenshot(FixtureTag, key, output)
            val text = JSONObject(File(output, "$key.text.json").readText())
            check(text.getInt("width") == 1272 && text.getInt("height") == 2556)
            val regions = JSONArray()
            if (capture.variant != "paused-no-cover") photograph.get()?.let { (rect, radius) ->
                regions.put(JSONObject()
                    .put("x", rect.left.toDouble()).put("y", rect.top.toDouble())
                    .put("width", rect.width.toDouble()).put("height", rect.height.toDouble())
                    .put("radius", radius.toDouble()))
            }
            File(output, "$key.photos.json").writeText(JSONObject()
                .put("width", 1272).put("height", 2556).put("regions", regions).toString())
            val stateFile = File(output, "$key.state.json")
            val captureState = JSONObject(stateFile.readText())
            capture.pose?.let { pose ->
                captureState.put("sleevePose", JSONObject()
                    .put("pitchDeg", pose.pitch.toDouble()).put("yawDeg", pose.yaw.toDouble())
                    .put("source", "matched-legacy-reference"))
            }
            stateFile.writeText(captureState.toString())
            capture.equivalentKey?.let { equivalentKey ->
                for (suffix in listOf(".png", ".text.json", ".photos.json", ".state.json")) {
                    val equivalent = File(output, "$equivalentKey$suffix")
                    val folder = checkNotNull(equivalent.parentFile)
                    check(folder.isDirectory || folder.mkdirs())
                    File(output, "$key$suffix").copyTo(equivalent, overwrite = true)
                }
            }
        }
    }
}

private fun readSleevePose(reference: File, key: String): PlayerCoverPose? {
    val state = File(reference, "$key.state.json").takeIf(File::isFile) ?: return null
    val pose = JSONObject(state.readText()).optJSONObject("sleevePose") ?: return null
    val pitch = pose.getDouble("pitchDeg").toFloat()
    val yaw = pose.getDouble("yawDeg").toFloat()
    require(pitch.isFinite() && yaw.isFinite())
    return PlayerCoverPose(pitch, yaw)
}

private val overlayStates = setOf("repeat", "sleep", "speed", "options")

private fun playerModel(hidden: Boolean, state: String, photo: ImageBitmap, album: PublicAlbum): PlayerModel =
    if (hidden) {
        val title = if (state == "long-title" || state in overlayStates) LongAlbum else "QA Album 25"
        PlayerModel("qa27-24", "qa27-t24-0", "QA Track 1", title, 0, 26, 35_500L, favorite = true, cover = photo)
    } else {
        PlayerModel(
            album.id, "qa27-t0-0", "QA Track 1", "QA Album 1 · QA Game 0", 0, 26, 35_500L,
            albumTitle = album.title, nextTitle = "QA Track 2", favorite = true,
            cover = photo.takeUnless { state == "paused-no-cover" },
        )
    }

@Composable
private fun PlayerFixture(hidden: Boolean, state: String, model: PlayerModel, album: PublicAlbum, covers: PublicCoverCache) {
    val sheet = rememberPaperSheetState()
    val recordPhoto = LocalPlayerPhotoBounds.current
    val overlay = state in overlayStates
    val playback = remember(model.workId) {
        MutableStateFlow(PlaybackState(workId = model.workId, trackId = model.trackId, durationMs = model.durationMs))
    }
    val deck = remember {
        PlayerActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {})
    }
    LaunchedEffect(sheet, state) { if (overlay) showPlayerChoice(sheet, state, hidden) }
    Box(Modifier.fillMaxSize().background(PressTheme.colors.canvas).testTag(FixtureTag)) {
        val backdrop = Modifier.fillMaxSize().paperSheetBackdrop(sheet)
            .then(if (overlay) Modifier.semantics { hideFromAccessibility() } else Modifier)
        Box(backdrop) {
            if (hidden) {
                HiddenPlayer(
                    HiddenPlayerModel(model), playback,
                    if (state == "cover") HiddenPlayerTab.Cover else HiddenPlayerTab.Captions,
                    HiddenPlayerActions(deck, {}, {}, {}, onGenerateCaptions = {}),
                    windowInsets = WindowInsets(0, 0, 0, 0),
                )
            } else if (overlay) {
                val radius = with(androidx.compose.ui.platform.LocalDensity.current) { PressTheme.radii.sleeve.toPx() }
                PublicAlbumPage(
                    album, PublicPlayback(album.id, model.trackId), covers, {}, { false },
                    onCoverAnchorChanged = { anchor ->
                        if (anchor?.cover != null) recordPhoto?.invoke(anchor.boundsInWindowPx, radius)
                    },
                )
            } else {
                PublicPlayer(model, playback, deck, windowInsets = WindowInsets(0, 0, 0, 0))
            }
        }
        PaperSheetHost(sheet)
    }
}

private fun showPlayerChoice(sheet: PaperSheetState, state: String, hidden: Boolean) {
    val style = if (hidden) PaperSheetStyle.Standard else PaperSheetStyle.PublicPlayback
    val back = if (hidden) "返回播放选项" else "返回正在播放"
    when (state) {
        "repeat" -> sheet.show("循环方式", style, back) { RepeatModeSheet(0) { } }
        "sleep" -> {
            val id = if (hidden) "qa27-24" else "qa27-0"
            val work = FakeMimiCore.fixture().first { it.id == id }
            sheet.show("睡眠定时", style, back) {
                WorkSleepTimerSheet(work, QueueControls(PlaybackState())) { }
            }
        }
        "speed" -> sheet.show("播放速度", style, back) { PlaybackSpeedSheet(1f) { } }
        "options" -> sheet.show("播放选项", style) {
            PlayOptionsSheet(PlayOptionsModel(subtitleName = "关闭"), PlayOptionsActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}))
        }
    }
}
