package app.mimi.player.ui.press

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Trace
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import app.mimi.player.R
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import kotlin.math.abs
import kotlin.math.floor

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w424dp-h924dp-480dpi")
class PressParityTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun lightRest() = capture(dark = false, pressed = false)

    @Test
    fun darkRest() = capture(dark = true, pressed = false)

    @Test
    fun lightPressed() = capture(dark = false, pressed = true)

    @Test
    fun darkPressed() = capture(dark = true, pressed = true)

    @Test
    fun segmentRetargetsAndSwitchChanges() {
        val selected = mutableStateOf(0)
        val checked = mutableStateOf(false)
        compose.setContent {
            PressTheme(dark = false) {
                Row {
                    PressSegmented(listOf("浅色", "深色"), selected.value, { selected.value = it })
                    PressSwitch(checked.value, { checked.value = it }, Modifier.testTag("switch"))
                }
            }
        }
        compose.onNodeWithText("深色").performClick()
        compose.onNodeWithText("浅色").performClick()
        compose.onNodeWithTag("switch").performClick()
        assertEquals(0, selected.value)
        assertEquals(true, checked.value)
    }

    @Test
    fun retargetKeepsVelocityWhenTheTargetReverses() {
        val position = Animatable(0f)
        lateinit var retarget: (Float) -> Unit
        compose.setContent {
            val scope = rememberCoroutineScope()
            SideEffect {
                retarget = { target -> scope.launch { PressSpring.retarget(position, target) } }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { retarget(1f) }
        compose.mainClock.advanceTimeBy(48)
        val beforeReverse = compose.runOnIdle { position.value }
        compose.runOnIdle {
            assertTrue("The first target gave the spring positive velocity", position.velocity > 0f)
            retarget(0f)
        }
        compose.mainClock.advanceTimeBy(16)
        assertTrue("The spring keeps advancing briefly after reversal", compose.runOnIdle { position.value } > beforeReverse)

        compose.mainClock.advanceTimeBy(800)
        assertEquals(0f, compose.runOnIdle { position.value }, .001f)
    }

    @Test
    fun fixedDurationSpringMatchesTheCssCurveAt120Hz() {
        // Reference stops from press-core.css at f05f4f6, independent of the native easing.
        val duration = 540
        val stops = doubleArrayOf(
            0.0, 0.0242, 0.089, 0.1763, 0.2831, 0.3917, 0.5048, 0.6078,
            0.7065, 0.7901, 0.8651, 0.9246, 0.9745, 1.0113, 1.0393, 1.0575,
            1.069, 1.0741, 1.0745, 1.0715, 1.0658, 1.0587, 1.0504, 1.0423,
            1.0339, 1.0264, 1.0194, 1.0134, 1.0082, 1.0041, 1.0007, 0.9983,
            0.9964, 0.9953, 0.9946, 0.9944, 0.9945, 0.9948, 0.9953, 0.9958,
            0.9965, 0.9971, 0.9977, 0.9982, 0.9987, 0.9992, 0.9995, 0.9998,
            1.0,
        )
        assertEquals(duration, PressSpring.CssDurationMillis)
        for (frame in 0..65) {
            val progress = (frame * 1000.0 / 120 / duration).coerceIn(0.0, 1.0)
            val sample = progress * stops.lastIndex
            val low = floor(sample).toInt()
            val high = minOf(low + 1, stops.lastIndex)
            val legacy = stops[low] + (stops[high] - stops[low]) * (sample - low)
            assertEquals("Frame $frame", legacy.toFloat(), PressSpring.CssEasing.transform(progress.toFloat()), .000001f)
        }
    }

    @Test
    @Config(shadows = [PressResponseTraceShadow::class])
    fun quickTapKeepsTheSpringPressedUntilTheHoldElapses() {
        PressResponseTraceShadow.responses.set(0)
        var clicks = 0
        compose.setContent {
            PressTheme(dark = false) {
                Box(Modifier.size(96.dp).background(Color.White).testTag("press-motion"), contentAlignment = Alignment.Center) {
                    PressRoundButton(
                        { clicks++ }, contentDescription = "按钮", modifier = Modifier.testTag("paper-button"),
                        responseTraceTag = PressResponseTraceShadow.tag,
                    ) { _, _ ->
                        Box(Modifier.size(36.dp).background(Color.Red))
                    }
                }
            }
        }
        fun markerWidth(): Int {
            val image = captureTestImage("press-motion")
            val width = (0 until image.width).count { x -> image.getPixel(x, image.height / 2) == android.graphics.Color.RED }
            image.recycle()
            return width
        }
        val idleWidth = markerWidth()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("paper-button").performTouchInput {
            down(center)
            advanceEventTime(8)
            up()
        }
        compose.mainClock.advanceTimeBy(64)
        assertEquals(1, clicks)
        assertTrue("A released quick tap still compresses the button", markerWidth() < idleWidth)
        assertEquals(1, PressResponseTraceShadow.responses.get())
        compose.mainClock.advanceTimeBy(640)
        assertEquals(idleWidth, markerWidth())
        assertEquals(1, PressResponseTraceShadow.responses.get())
    }

    @Test
    fun cachedFaceBlendHasAnOpaqueMidpoint() {
        val blend = mutableStateOf(0f)
        compose.setContent {
            PressTheme(dark = false) {
                Box(Modifier.size(120.dp, 86.dp).background(Color.Cyan).testTag("face-blend"), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(80.dp, 46.dp).pressSurface(PressSurface.Paper, alternate = PressSurface.Ink,
                        alternateFraction = { blend.value }))
                }
            }
        }
        compose.waitForIdle()
        runBlocking { awaitPressSurfaceBakes() }
        fun pixelAt(fraction: Float): Int {
            compose.runOnIdle { blend.value = fraction }
            val image = captureTestImage("face-blend")
            val pixel = image.getPixel(image.width / 2, image.height / 2 + 30)
            image.recycle()
            return pixel
        }
        val paper = pixelAt(0f)
        val ink = pixelAt(1f)
        val midpoint = pixelAt(.5f)
        for (shift in listOf(16, 8, 0)) {
            val expected = ((paper ushr shift and 255) + (ink ushr shift and 255)) / 2f
            assertTrue(abs((midpoint ushr shift and 255) - expected) <= 1f)
        }
    }

    @Test
    fun chipFaceEasesBetweenTheCachedPaperAndInset() {
        val held = mutableStateOf(false)
        compose.setContent {
            PressTheme(dark = false) {
                Box(Modifier.size(120.dp, 70.dp).background(Color.White).testTag("chip-motion"),
                    contentAlignment = Alignment.Center) {
                    PressChip("全部", {}, Modifier.width(100.dp), down = held.value)
                }
            }
        }
        compose.waitForIdle()
        runBlocking { awaitPressSurfaceBakes() }
        fun redChannel(): Int {
            val image = captureTestImage("chip-motion")
            val color = image.getPixel(image.width * 3 / 4, image.height / 2)
            image.recycle()
            return android.graphics.Color.red(color)
        }

        val paper = redChannel()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { held.value = true }
        val samples = List(6) {
            compose.mainClock.advanceTimeByFrame()
            redChannel()
        }
        compose.mainClock.advanceTimeBy(128)
        val inset = redChannel()
        assertTrue(
            "The chip face should transition from $paper to $inset. Samples: $samples",
            samples.any { it in (inset + 1) until paper },
        )

        compose.runOnIdle { held.value = false }
        val releaseSamples = List(12) {
            compose.mainClock.advanceTimeByFrame()
            redChannel()
        }
        assertTrue("The chip face should ease back to $paper. Samples: $releaseSamples",
            releaseSamples.any { it in (inset + 1) until paper })
        assertEquals(paper, releaseSamples.last())
    }

    @Test
    fun iconTintUpdatesWithoutChangingTheDrawable() {
        val tint = mutableStateOf(Color.Red)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        runBlocking { preloadPressIcons(context, R.drawable.pr_ic_play) }
        compose.setContent {
            Box(Modifier.size(48.dp).background(Color.White).testTag("icon-tint"), contentAlignment = Alignment.Center) {
                PressIcon(R.drawable.pr_ic_play, 24.dp, color = tint.value)
            }
        }
        fun contains(color: Int): Boolean {
            val image = captureTestImage("icon-tint")
            val pixels = IntArray(image.width * image.height)
            image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
            image.recycle()
            return color in pixels
        }
        assertTrue(contains(android.graphics.Color.RED))
        compose.runOnIdle { tint.value = Color.Green }
        assertTrue(contains(android.graphics.Color.GREEN))
    }

    @Test
    fun oddSizedBitmapKeepsTheWebViewPalette() {
        val bitmap = Bitmap.createBitmap(syntheticPressCover(247, 179), 247, 179, Bitmap.Config.ARGB_8888)
        val palette = try {
            runBlocking { PressCoverPalette.extract(bitmap) }
        } finally {
            bitmap.recycle()
        }
        assertEquals(
            listOf(0x3ec962, 0xc79d39, 0x9ac337),
            listOf(palette.p1, palette.p2, palette.p3).map { it.toArgb() and 0xffffff },
        )
    }

    @Test
    fun rotorSidecarUsesTheAppliedPhaseAndPhysicalLabelBounds() {
        compose.setContent {
            PressTheme(dark = false) {
                CompositionLocalProvider(LocalPressRotorEvidence provides true) {
                    Box(Modifier.size(120.dp).testTag("rotor-fixture"), contentAlignment = Alignment.Center) {
                        PressDisc(100.dp, caustic = false, rotorId = "disc-0", rotation = { 45f })
                    }
                }
            }
        }
        val output = parityDirectory("press")
        compose.recordPressScreenshot("rotor-fixture", "rotor", output)
        val rotor = JSONObject(File(output, "rotor.state.json").readText()).getJSONArray("rotors").getJSONObject(0)
        val label = rotor.getJSONObject("label")
        assertTrue(rotor.getBoolean("phaseVerified"))
        assertEquals(45.0, rotor.getDouble("angleDeg"), .01)
        assertEquals(180.0, label.getDouble("cx"), .01)
        assertEquals(180.0, label.getDouble("cy"), .01)
        assertEquals(45.0, label.getDouble("rx"), .01)
        assertEquals(45.0, label.getDouble("ry"), .01)
    }

    @Test
    fun discLabelCentersTheSameGlyphsAfterSvgWhitespaceCollapse() {
        val label = mutableStateOf(" \tQA  Album ")
        compose.setContent {
            PressTheme(dark = false) {
                Box(Modifier.size(180.dp).testTag("disc-label"), contentAlignment = Alignment.Center) {
                    PressDisc(152.dp, label1 = label.value, caustic = false, seed = 7L)
                }
            }
        }
        val padded = captureTestImage("disc-label")
        compose.runOnIdle { label.value = "QA Album" }
        val collapsed = captureTestImage("disc-label")
        try {
            assertTrue(padded.sameAs(collapsed))
        } finally {
            padded.recycle()
            collapsed.recycle()
        }
    }

    @Test
    fun dockSidecarKeepsItsLabelsAndTextInRoundedCorners() {
        compose.setContent {
            PressTheme(dark = false) {
                Box(Modifier.size(160.dp, 100.dp).testTag("dock-fixture")) {
                    val style = PressTheme.typography.body.copy(fontSize = 8.sp, lineHeight = 10.sp)
                    PressStyledText("Covered", style, Modifier.align(Alignment.Center))
                    PressStyledText("L", style, Modifier.offset(21.dp, 30.dp))
                    Box(Modifier.align(Alignment.Center).size(120.dp, 40.dp).testTag("dock"),
                        contentAlignment = Alignment.Center,
                    ) {
                        PressStyledText("Active", style = style)
                    }
                }
            }
        }
        val output = parityDirectory("press")
        compose.recordPressScreenshot("dock-fixture", "dock", output, dockCapsuleTag = "dock")
        val lines = JSONObject(File(output, "dock.text.json").readText()).getJSONArray("lines")
        assertEquals(setOf("L", "Active"), (0 until lines.length()).map { lines.getJSONObject(it).getString("text") }.toSet())
    }

    private fun captureTestImage(tag: String): android.graphics.Bitmap {
        val output = parityDirectory("press")
        check(output.isDirectory || output.mkdirs())
        val file = File(output, "$tag.png")
        compose.onNodeWithTag(tag).captureRoboImage(file.absolutePath)
        return checkNotNull(BitmapFactory.decodeFile(file.absolutePath))
    }

    private fun capture(dark: Boolean, pressed: Boolean) {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        runBlocking {
            preloadPressResources(context)
            preloadPressIcons(context, *fixtureIcons.values.toIntArray())
        }
        var composed = false
        compose.setContent {
            PressTheme(dark) {
                ComponentMatrix(dark, pressed)
                SideEffect { composed = true }
            }
        }
        compose.waitUntil(timeoutMillis = 5_000) { composed }
        compose.waitForIdle()
        runBlocking { awaitPressSurfaceBakes() }
        compose.waitForIdle()
        val theme = if (dark) "dark" else "light"
        val state = if (pressed) "pressed" else "rest"
        compose.recordPressScreenshot("press-fixture", "press/$theme/$state")
    }
}

@Composable
private fun ComponentMatrix(dark: Boolean, pressed: Boolean) {
    val colors = PressTheme.colors
    Box(Modifier.size(424.dp, 852.dp).background(colors.canvas).testTag("press-fixture")) {
        PressPaperGrain(Modifier.matchParentSize())
        FixtureRow(24, 66) {
            PressRoundButton({}, contentDescription = "循环", down = pressed, icon = fixtureIcon("repeat"))
            PressRoundButton({}, variant = PressButtonVariant.Ink, contentDescription = "播放", down = pressed, icon = fixtureIcon("play"))
            PressRoundButton({}, variant = PressButtonVariant.Bare, contentDescription = "返回", down = pressed, icon = fixtureIcon("back"))
            PressRoundButton({}, selected = true, contentDescription = "收藏", down = pressed, icon = fixtureIcon("heart"))
            PressRoundButton({}, enabled = false, contentDescription = "关闭", down = pressed, icon = fixtureIcon("close"))
        }
        FixtureRow(106, 46) {
            PressPill("播放全部", {}, ink = true, down = pressed, icon = fixtureIcon("play"))
            PressPill("随机", {}, down = pressed, icon = fixtureIcon("shuffle"))
            PressPill("更多", {}, small = true, enabled = false, down = pressed)
        }
        FixtureRow(168, 38) {
            PressPill("确定", {}, ink = true, small = true, down = pressed, icon = fixtureIcon("check"))
            PressPill("已选择", {}, small = true, selected = true, down = pressed)
            PressPill("取消", {}, small = true, down = pressed, icon = fixtureIcon("close"))
        }
        FixtureRow(222, 34) {
            PressChips(
                listOf(
                    PressChipItem("全部", count = "12", down = pressed),
                    PressChipItem("收藏", selected = true, count = "3", down = pressed),
                    PressChipItem("无字幕", enabled = false),
                ),
                onClick = {}, spacing = 12.dp,
            )
        }
        FixtureRow(272, 42) {
            PressSegmented(listOf("浅色", "智能入夜", "深色"), if (pressed) 2 else 0, {})
            PressSwitch(checked = false)
            PressSwitch(checked = true)
        }
        FixtureRow(330, 44) {
            PressSearch(if (pressed) "钢琴" else "", {}, "搜索作品和曲目", onClear = {})
        }
        FixtureRow(398, 112) {
            val plum = PressTint.Plum.colors(dark)
            PressPressing(108.dp, 106.dp, 30.dp, tint = plum) {
                SleevePrint(PressPrint.Sun, "夜", Modifier.matchSized(108.dp).sleeveTextForParity("夜"), tint = plum)
            }
            PressDisc(106.dp, tint = PressTint.Bottle.colors(dark), label = false)
            PressSleeve(Modifier.size(106.dp)) {
                SleevePrint(PressPrint.Moon, "海", Modifier.matchSized(106.dp).sleeveTextForParity("海"), tint = PressTint.Cobalt.colors(dark))
            }
        }
        PressText("原声架", PressType.Display, Modifier.offset(24.dp, 536.dp).semantics { heading() })
        PressText("夏日与海边的钢琴小夜曲", PressType.Title, Modifier.offset(24.dp, 586.dp).width(235.dp))
        PressText("最近常听", PressType.Section, Modifier.offset(24.dp, 660.dp).semantics { heading() })
        PressText("夏日小夜曲 · Piano Session", PressType.Row, Modifier.offset(24.dp, 690.dp))
        PressText("一场与夏天有关的梦，和很久以前的约定。", PressType.Body, Modifier.offset(24.dp, 720.dp).width(158.dp))
        InlineFixtureCopy(770) {
            PressText("十二首 · 48 分钟", PressType.Meta, Modifier.alignByBaseline())
        }
        InlineFixtureCopy(800) {
            PressText("a01 09:42", PressType.Label, Modifier.alignByBaseline())
            Spacer(Modifier.width(4.dp))
            PressStyledText("09:42 / 12:00", PressTheme.typography.time, Modifier.alignByBaseline())
        }
        PressText("42", PressType.Numeral, Modifier.offset(300.dp, 795.dp))
    }
}

@Composable
private fun InlineFixtureCopy(y: Int, content: @Composable RowScope.() -> Unit) {
    Row(Modifier.offset(24.dp, y.dp)) {
        PressStyledText(
            "", PressTheme.typography.body.copy(fontSize = 16.sp, lineHeight = 24.sp),
            Modifier.alignByBaseline(),
        )
        content()
    }
}

@Composable
private fun FixtureRow(y: Int, height: Int, content: @Composable () -> Unit) {
    Box(Modifier.offset(24.dp, y.dp).size(376.dp, height.dp), contentAlignment = Alignment.CenterStart) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            content()
        }
    }
}

private fun Modifier.matchSized(edge: Dp): Modifier = size(edge)

private val fixtureIcons = mapOf(
    "repeat" to R.drawable.pr_ic_repeat,
    "play" to R.drawable.pr_ic_play,
    "back" to R.drawable.pr_ic_back,
    "heart" to R.drawable.pr_ic_heart,
    "close" to R.drawable.pr_ic_close,
    "shuffle" to R.drawable.pr_ic_shuffle,
    "check" to R.drawable.pr_ic_check,
)

private fun fixtureIcon(name: String): PressControlIcon = { color: Color, size: Dp ->
    PressIcon(fixtureIcons.getValue(name), size, color = color)
}

@Implements(Trace::class)
class PressResponseTraceShadow {
    companion object {
        const val tag = "mimi:qa:press"
        val responses = AtomicInteger()

        @JvmStatic
        @Implementation
        fun beginSection(name: String) {
            if (name == tag) responses.incrementAndGet()
        }

        @JvmStatic
        @Implementation
        fun endSection() = Unit
    }
}
