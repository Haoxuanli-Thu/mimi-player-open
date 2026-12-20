package app.mimi.player.field.ui

import android.os.Trace
import android.view.Choreographer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import app.mimi.player.BuildConfig
import app.mimi.player.field.render.overviewDropFraction
import app.mimi.player.ui.press.PressTheme
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
internal fun FieldViewport(
    catalog: FieldCatalog,
    overlayMoving: StateFlow<Boolean>,
    readOverlay: (FloatArray) -> Unit,
    interaction: FieldInteraction,
    selected: Position,
    now: FieldNow,
    headBottomPx: Float?,
    chromeTopPx: Float?,
    interactive: Boolean,
    rendering: Boolean,
    reducedMotion: Boolean,
    onOpen: (FieldOpen) -> Unit,
    setViewportFrame: (top: Float, bottom: Float, drop: Float) -> Unit,
    modifier: Modifier,
    entryProgress: () -> Float,
    paintBackdrop: Boolean = true,
    stagePose: FieldStagePose? = null,
    replaySteps: FieldReplaySteps? = null,
    preparedHud: Boolean = false,
    caseFocus: () -> Float = { 0f },
    surface: @Composable (Modifier) -> Unit,
) {
    val density = LocalDensity.current
    val paper = PressTheme.colors.canvas
    val dropPx = with(density) { FieldOverviewDrop.toPx() }
    var stageHeight by remember { mutableIntStateOf(0) }
    var hudHeight by remember { mutableIntStateOf(0) }
    var eyebrowRounding by remember { mutableFloatStateOf(Float.NaN) }
    var overviewPressed by remember(readOverlay, catalog) { mutableStateOf(false) }
    var hudOverview by remember(readOverlay, catalog) { mutableFloatStateOf(0f) }
    var rail by remember(readOverlay, catalog) { mutableFloatStateOf(selected.lane.toFloat()) }
    val overviewAmount = remember(readOverlay, catalog) { { hudOverview } }
    val needlePosition = remember(readOverlay, catalog) { { rail } }

    LaunchedEffect(overlayMoving, readOverlay, catalog, rendering, replaySteps) {
        if (!rendering) return@LaunchedEffect
        val sample = FloatArray(2)
        var lastHudOverview = hudOverview
        fun paint(settled: Boolean) {
            readOverlay(sample)
            val progress = overviewDropFraction(sample[0].toDouble()).toFloat()
            overviewPressed = progress > 0f
            val endpoint = progress == 0f || progress == 1f
            if (abs(progress - lastHudOverview) > .003f || (endpoint && progress != lastHudOverview)) {
                lastHudOverview = progress
                hudOverview = (progress * 1000f).roundToInt() / 1000f
            }
            if (settled || abs(sample[1] - rail) > .001f) rail = sample[1]
        }
        if (replaySteps != null) {
            paint(settled = true)
            replaySteps.collect { paint(settled = !overlayMoving.value) }
            return@LaunchedEffect
        }
        val choreographer = Choreographer.getInstance()
        val paintFrame = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!overlayMoving.value) return
                paint(settled = false)
                if (overlayMoving.value) choreographer.postFrameCallback(this)
            }
        }
        try {
            overlayMoving.collect { moving ->
                choreographer.removeFrameCallback(paintFrame)
                paint(settled = !moving)
                if (moving) choreographer.postFrameCallback(paintFrame)
            }
        } finally {
            choreographer.removeFrameCallback(paintFrame)
        }
    }

    val measuredHead = headBottomPx?.takeIf { it.isFinite() && it > 0f }
    val measuredChrome = chromeTopPx?.takeIf { it.isFinite() }
    val measuredEdges = measuredHead != null && measuredChrome != null
    val sceneTop = measuredHead ?: stageHeight * .16f
    val bottomPaddingPx = density.hudBottomPaddingPx(stageHeight, measuredChrome)
    val hudTop = stageHeight - bottomPaddingPx - hudHeight
    val quarterCssPx = with(density) { .25.dp.toPx() }
    val measuredHud = hudHeight > 0 && eyebrowRounding.isFinite()
    val sceneBottom = if (measuredHud) {
        ((hudTop + eyebrowRounding) / quarterCssPx).roundToInt() * quarterCssPx
    } else 0f
    LaunchedEffect(readOverlay, sceneTop, sceneBottom, dropPx, rendering, stagePose, measuredEdges) {
        if (sceneBottom > sceneTop) {
            if (stagePose != null && measuredEdges) stagePose.frame = FieldStageFrame(sceneTop, sceneBottom, dropPx)
            if (rendering) {
                if (BuildConfig.BUILD_TYPE == "qa" && Trace.isEnabled()) {
                    Trace.setCounter("mimi:field:stage-height-px", stageHeight.toLong())
                    Trace.setCounter("mimi:field:chrome-top-px", measuredChrome?.roundToInt()?.toLong() ?: -1L)
                    Trace.setCounter("mimi:field:hud-height-px", hudHeight.toLong())
                    Trace.setCounter("mimi:field:hud-top-px", hudTop.toLong())
                    Trace.setCounter("mimi:field:scene-top-px", sceneTop.roundToInt().toLong())
                    Trace.setCounter("mimi:field:scene-bottom-px", sceneBottom.roundToInt().toLong())
                }
                setViewportFrame(sceneTop, sceneBottom, dropPx)
            }
        }
    }

    val background = if (paintBackdrop) Modifier.background(paper) else Modifier
    Box(modifier.fillMaxSize().then(background).onSizeChanged { stageHeight = it.height }) {
        surface(Modifier.fillMaxSize())
        Box(
            Modifier.matchParentSize()
                .fieldPaper(paper, sceneTop, hudTop.toFloat(), dropPx, overviewAmount, entryProgress, paintBackdrop)
                .fieldPointers(interaction, interactive),
        )
        Box(Modifier.align(Alignment.BottomCenter).fieldHudBottomPadding(measuredChrome)) {
            val entrance = Modifier.graphicsLayer {
                alpha = if (preparedHud) 1f else entryProgress()
                translationY = kotlin.math.round(caseFocus() * app.mimi.player.field.render.CaseMaterial.HUD_DROP)
            }
            FieldHud(
                catalog, selected, now, interaction, overviewAmount, overviewPressed,
                needlePosition, interactive, reducedMotion, onOpen,
                { eyebrowRounding = it },
                Modifier.onSizeChanged { hudHeight = it.height }.then(entrance),
                settleInitialDigits = preparedHud,
                captureReels = replaySteps != null && rendering,
            )
        }
    }
}

private fun Density.hudBottomPaddingPx(stageHeight: Int, chromeTopPx: Float?): Int =
    max(12.dp.toPx(), stageHeight - (chromeTopPx ?: stageHeight.toFloat()) + 10.dp.toPx()).roundToInt()

private fun Modifier.fieldHudBottomPadding(chromeTopPx: Float?) = layout { measurable, constraints ->
    // The HUD can draw before an onSizeChanged update reaches a newly mounted viewport.
    val padding = if (constraints.hasBoundedHeight) hudBottomPaddingPx(constraints.maxHeight, chromeTopPx) else 12.dp.roundToPx()
    val child = measurable.measure(constraints.offset(vertical = -padding))
    layout(child.width, constraints.constrainHeight(child.height + padding)) {
        child.placeRelative(0, 0)
    }
}

private fun Modifier.fieldPaper(
    paper: Color,
    sceneTop: Float,
    hudTop: Float,
    drop: Float,
    overviewAmount: () -> Float,
    entryProgress: () -> Float,
    paintBackdrop: Boolean,
) = drawWithCache {
    val headFade = 44.dp.toPx()
    val hudFade = 72.dp.toPx()
    val canvasColor = paper.copy(alpha = 0f)
    val topBrush = Brush.verticalGradient(listOf(paper, canvasColor), 0f, headFade)
    val bottomBrush = Brush.verticalGradient(listOf(canvasColor, paper), 0f, hudFade)
    onDrawBehind {
        if (sceneTop > 0f) {
            drawRect(paper, size = Size(size.width, sceneTop))
            translate(top = sceneTop) {
                drawRect(topBrush, size = Size(size.width, headFade))
            }
        }
        if (hudTop > 0f) {
            val bottom = hudTop + drop * overviewAmount()
            translate(top = bottom - hudFade) {
                drawRect(bottomBrush, size = Size(size.width, hudFade))
            }
            drawRect(paper, Offset(0f, bottom), Size(size.width, (size.height - bottom).coerceAtLeast(0f)))
        }
        if (paintBackdrop) {
            val opacity = 1f - entryProgress()
            if (opacity > 0f) drawRect(paper, alpha = opacity)
        }
    }
}
