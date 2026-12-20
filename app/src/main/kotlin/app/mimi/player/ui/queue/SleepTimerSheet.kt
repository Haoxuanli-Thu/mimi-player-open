package app.mimi.player.ui.queue

import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mimi.player.ui.press.PressHaptic
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressSurface
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.blurRadiusFromSigma
import app.mimi.player.ui.press.pressSurface
import app.mimi.player.ui.press.rememberPressHaptics
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.sin

private const val MaxSleepMinutes = 180
private val PresetMinutes = listOf(15, 30, 45, 60, 90)
private val RulerTickWidth = 12.dp
private val RulerScrollEasing = CubicBezierEasing(0.4f, 0f, 0f, 1f)

/** Pass zero to [onSetMinutes] to cancel an active timer. */
@Composable
fun SleepTimerSheet(
    lastMinutes: Int,
    remainingSeconds: Int,
    configuredMinutes: Int,
    onSetMinutes: (Int) -> Unit,
) {
    val haptics = rememberPressHaptics()
    val scope = rememberCoroutineScope()
    val spacing = PressTheme.spacing
    val density = LocalDensity.current
    val tickWidthPx = with(density) { RulerTickWidth.roundToPx() }
    val sheet = LocalSheetMotion.current
    val active = remainingSeconds > 0
    val initial = remember {
        (if (active && configuredMinutes > 0) configuredMinutes else sheet?.sleepDraftMinutes ?: lastMinutes)
            .coerceIn(1, MaxSleepMinutes)
    }
    val ruler = rememberLazyListState(initial - 1)
    var requested by remember { mutableStateOf<Int?>(null) }
    var scrollJob by remember { mutableStateOf<Job?>(null) }
    val rulerMinute by remember(ruler) {
        derivedStateOf {
            val layout = ruler.layoutInfo
            val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
            val nearest = layout.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - center) }
            (nearest?.index ?: ruler.firstVisibleItemIndex) + 1
        }
    }
    val minutes = requested ?: rulerMinute
    fun select(value: Int) {
        val next = value.coerceIn(1, MaxSleepMinutes)
        if (minutes == next) return
        haptics.perform(if (next % 5 == 0) PressHaptic.Confirm else PressHaptic.Tick)
        sheet?.sleepDraftMinutes = next
        scrollJob?.cancel()
        requested = next
        scrollJob = scope.launch {
            try {
                val index = next - 1
                if (coroutineContext[MotionDurationScale]?.scaleFactor != 0f) {
                    val distance = ((index - ruler.firstVisibleItemIndex) * tickWidthPx - ruler.firstVisibleItemScrollOffset).toFloat()
                    // The legacy CSS-pixel smooth scroll lasts sqrt(distance) / 60 seconds.
                    val duration = (sqrt(abs(distance) / density.density) * (1000f / 60f)).roundToInt()
                    if (duration > 0) ruler.animateScrollBy(distance, tween(duration, easing = RulerScrollEasing))
                }
                if (ruler.firstVisibleItemIndex != index || ruler.firstVisibleItemScrollOffset != 0) {
                    ruler.scrollToItem(index)
                }
            } finally {
                if (requested == next) requested = null
            }
        }
    }
    LaunchedEffect(ruler) {
        var previous = initial
        snapshotFlow { rulerMinute to requested }.collect { (value, target) ->
            if (target == null && value != previous) {
                sheet?.sleepDraftMinutes = value
                haptics.perform(if (value % 5 == 0) PressHaptic.Confirm else PressHaptic.Tick)
            }
            previous = value
        }
    }

    Column(
        Modifier.fillMaxWidth().padding(top = 2.dp, bottom = spacing.s1),
        verticalArrangement = Arrangement.spacedBy(spacing.s5),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val total = (configuredMinutes.takeIf { it > 0 } ?: (remainingSeconds + 59) / 60) * 60f
        val fraction = if (active) remainingSeconds / total.coerceAtLeast(1f) else minutes / MaxSleepMinutes.toFloat()
        BoxWithConstraints(Modifier.fillMaxWidth().paperSheetItem(0), contentAlignment = Alignment.Center) {
            val dialSize = minOf(232.dp, (maxWidth + spacing.chromeMargin * 2) * 0.64f)
            SleepDial(
                if (active) queueClock(remainingSeconds * 1000L) else minutes.toString(),
                if (active) "后停止播放" else "分钟", fraction.coerceIn(0f, 1f), active, Modifier.size(dialSize),
            )
        }

        val tint = PressTheme.tint.tint
        BoxWithConstraints(Modifier.fillMaxWidth().paperSheetItem(1)) {
            val gutter = ((maxWidth - RulerTickWidth) / 2).coerceAtLeast(0.dp)
            LazyRow(
                modifier = Modifier.fillMaxWidth().height(58.dp)
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithCache {
                        val fade = Brush.horizontalGradient(
                            0f to Color.Transparent, 0.22f to Color.Black,
                            0.78f to Color.Black, 1f to Color.Transparent,
                        )
                        onDrawWithContent {
                            drawContent()
                            drawRect(fade, blendMode = BlendMode.DstIn)
                        }
                    }.onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    val delta = when (event.key) {
                        Key.DirectionLeft -> -1
                        Key.DirectionRight -> 1
                        Key.PageDown -> -5
                        Key.PageUp -> 5
                        else -> return@onKeyEvent false
                    }
                    select(minutes + delta)
                    true
                }.focusable().semantics {
                    contentDescription = "定时时长（分钟）"
                    progressBarRangeInfo = ProgressBarRangeInfo(minutes.toFloat(), 1f..MaxSleepMinutes.toFloat(), MaxSleepMinutes - 2)
                    setProgress { select(it.roundToInt()); true }
                },
                state = ruler,
                flingBehavior = rememberSnapFlingBehavior(ruler),
                contentPadding = PaddingValues(horizontal = gutter),
            ) {
                items(MaxSleepMinutes) { index -> SleepMinuteTick(index + 1) }
            }
            Box(Modifier.align(Alignment.TopCenter).width(3.dp).height(34.dp).drawWithCache {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = tint.toArgb()
                    setShadowLayer(8.7.dp.toPx(), 0f, 0f, tint.copy(alpha = 0.6f).toArgb())
                }
                val radius = size.width / 2f
                onDrawBehind {
                    drawIntoCanvas { it.nativeCanvas.drawRoundRect(0f, 0f, size.width, size.height, radius, radius, paint) }
                }
            })
        }

        Row(
            Modifier.paperSheetItem(2),
            horizontalArrangement = Arrangement.spacedBy(spacing.s2),
        ) {
            PresetMinutes.forEach { preset ->
                SleepPreset(preset, minutes == preset, { select(preset) })
            }
        }

        Row(Modifier.fillMaxWidth().paperSheetItem(3), horizontalArrangement = Arrangement.spacedBy(spacing.s3)) {
            if (active) QueuePill("关闭定时", { onSetMinutes(0) }, modifier = Modifier.weight(1f))
            QueuePill(
                (if (active) "重新定时" else "开始定时") + " · $minutes 分钟",
                {
                    haptics.perform(PressHaptic.Confirm)
                    sheet?.sleepDraftMinutes = minutes
                    onSetMinutes(minutes)
                },
                modifier = Modifier.weight(1f), ink = true,
            )
        }
    }
}
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SleepDial(label: String, unit: String, fraction: Float, active: Boolean, modifier: Modifier) {
    val colors = PressTheme.colors
    val type = PressTheme.typography
    val tint = PressTheme.tint.tint
    val sweep = remember { Animatable(0f) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(fraction, active) {
        if (first && coroutineContext[MotionDurationScale]?.scaleFactor != 0f) delay(120)
        first = false
        val timing = if (active) tween<Float>(950, easing = LinearEasing)
        else tween<Float>(PressSpring.CssDurationMillis, easing = PressSpring.CssEasing)
        sweep.animateTo(fraction, timing)
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().drawWithCache {
            val factor = size.width / 220f
            val dialCenter = Offset(size.width / 2f, size.height / 2f)
            val ticks = DialTicks.map { (start, end, long) ->
                Triple(start * factor, end * factor, long)
            }
            val radius = 88f * factor
            val arcTop = dialCenter - Offset(radius, radius)
            val arcSize = Size(2f * radius, 2f * radius)
            val stroke = Stroke(12f * factor, cap = StrokeCap.Round)
            val arcRect = RectF(arcTop.x, arcTop.y, arcTop.x + arcSize.width, arcTop.y + arcSize.height)
            val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = tint.toArgb()
                style = Paint.Style.STROKE
                strokeWidth = stroke.width
                strokeCap = Paint.Cap.ROUND
                // The SVG rotates the arc and its drop shadow together by -90 degrees.
                setShadowLayer(blurRadiusFromSigma(10f * factor), 4f * factor, 0f, tint.copy(alpha = 0.55f).toArgb())
            }
            onDrawBehind {
                ticks.forEach { (start, end, long) ->
                    drawLine(if (long) colors.ter else colors.hair, start, end,
                        (if (long) 1.6f else 1.2f) * factor, cap = StrokeCap.Round)
                }
                drawCircle(colors.ink.copy(alpha = 0.08f), radius, style = stroke)
                val angle = sweep.value.coerceIn(0f, 1f) * 360f
                if (angle > 0f) drawIntoCanvas { it.nativeCanvas.drawArc(arcRect, -90f, angle, false, arcPaint) }
            }
        }) { }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            QueueText(label, style = type.numeral)
            QueueText(unit, style = type.meta)
        }
    }
}

private val DialTicks = List(60) { index ->
    val angle = index * PI / 30 - PI / 2
    val long = index % 5 == 0
    fun point(radius: Int) = Offset(
        ((110 + cos(angle) * radius) * 10).roundToInt() / 10f,
        ((110 + sin(angle) * radius) * 10).roundToInt() / 10f,
    )
    Triple(point(if (long) 99 else 101), point(106), long)
}

@Composable
private fun SleepMinuteTick(minute: Int) {
    val colors = PressTheme.colors
    val labeled = minute % 10 == 0
    val long = minute % 5 == 0
    Box(Modifier.width(RulerTickWidth).height(58.dp), contentAlignment = Alignment.TopCenter) {
        Canvas(Modifier.fillMaxSize()) {
            val strokeWidth = (if (labeled) 2.dp else 1.4.dp).toPx()
            val strokeHeight = (if (labeled) 26.dp else if (long) 20.dp else 12.dp).toPx()
            drawRoundRect(
                color = if (labeled) colors.sec else colors.ter.copy(alpha = if (long) 1f else 0.7f),
                topLeft = Offset((size.width - strokeWidth) / 2f, 6.dp.toPx()),
                size = Size(strokeWidth, strokeHeight),
                cornerRadius = CornerRadius(strokeWidth / 2f),
            )
        }
        if (labeled) Box(Modifier.padding(top = 38.dp).wrapContentWidth(unbounded = true)) {
            QueueText(minute.toString(), color = colors.sec, style = PressTheme.typography.time.copy(letterSpacing = 0.sp),
                maxLines = 1)
        }
    }
}

@Composable
private fun SleepPreset(minutes: Int, isSelected: Boolean, onClick: () -> Unit) {
    val type = PressTheme.typography
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.94f else 1f, PressSpring.spec(0.001f), label = "Sleep preset press")
    val face by animateFloatAsState(
        if (isSelected) 1f else 0f, tween(220, easing = PaperFade), label = "Sleep preset face",
    )
    Row(
        Modifier.height(PressTheme.sizes.smallPill).semantics { selected = isSelected }
            .clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .pressSurface(
                if (pressed && !isSelected) PressSurface.Sunk else PressSurface.Paper,
                alternate = PressSurface.ChipPressed, alternateFraction = { face },
            )
            .padding(horizontal = PressTheme.spacing.s3),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        QueueText(minutes.toString(), style = type.body.copy(
            lineHeight = 38.sp, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
        ))
        QueueText("分", style = type.meta.copy(
            lineHeight = type.meta.fontSize, color = PressTheme.colors.ink.copy(alpha = 0.7f),
        ))
    }
}
