package app.mimi.player.field.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mimi.player.R
import app.mimi.player.BuildConfig
import app.mimi.player.ui.press.PressButtonVariant
import app.mimi.player.ui.press.PressRoundButton
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressStyledText
import app.mimi.player.ui.press.PressSurface
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.pressSurface
import kotlinx.coroutines.delay
import kotlin.math.floor
import kotlin.math.roundToInt

internal val FieldOverviewDrop = 50.dp
internal const val FieldLaneLabelTag = "mimi.field.selected-lane"
internal const val FieldTrackLabelTag = "mimi.field.selected-track"
internal const val FieldOverviewButtonTag = "mimi.field.active-overview"

@Composable
internal fun FieldHud(
    catalog: FieldCatalog,
    selected: Position,
    now: FieldNow,
    interaction: FieldInteraction,
    overviewAmount: () -> Float,
    overviewPressed: Boolean,
    railPosition: () -> Float,
    inputEnabled: Boolean,
    reducedMotion: Boolean,
    onOpen: (FieldOpen) -> Unit,
    onEyebrowRounding: (Float) -> Unit,
    modifier: Modifier = Modifier,
    settleInitialDigits: Boolean = false,
    captureReels: Boolean = false,
) {
    val lane = catalog.lanes[selected.lane]
    val track = lane.tracks[selected.row]
    val section = track.section
    val live = now.playing && now.projectId == track.projectId && now.trackId == track.item.id
    val colors = PressTheme.colors
    val type = PressTheme.typography
    val tint = PressTheme.tint
    val spacing = PressTheme.spacing
    val drop = FieldOverviewDrop
    val labels = type.label.fieldText((type.label.fontSize.value * 1.2f).sp)
    val title = type.title.fieldText(type.title.lineHeight)
    val meta = type.meta.fieldText((type.meta.fontSize.value * 1.2f).sp).copy(letterSpacing = 0.sp)
    val laneDigits = counterDigits(catalog.lanes.size)
    val trackCount = section?.count ?: lane.tracks.size
    val trackDigits = counterDigits(trackCount)
    val number = (track.number ?: (selected.row + 1)).toString().padStart(trackDigits, '0')
    val subtitle = (section?.title ?: lane.subtitle).takeIf(String::isNotEmpty)?.let { "· $it" }.orEmpty()
    val trackMeta = listOf("/ ${trackCount.toString().padStart(trackDigits, '0')}", formatTrackTime(track.item.durationMs))
        .filter(String::isNotEmpty).joinToString(" · ")
    var reveal by remember(lane.id, lane.title, inputEnabled) { mutableStateOf(false) }

    val previousLane = remember { arrayOf(lane.id) }
    val laneChanged = previousLane[0] != lane.id && !interaction.selectionIsRailPreview
    val sectionMotion = entrance(subtitle, section != null && !laneChanged, reducedMotion, 360)
    SideEffect { previousLane[0] = lane.id }
    val titleMotion = entrance(lane.title, laneChanged, reducedMotion, 460)
    val laneTag = if (BuildConfig.BUILD_TYPE == "qa") Modifier.testTag(FieldLaneLabelTag) else Modifier
    val trackTag = if (BuildConfig.BUILD_TYPE == "qa") Modifier.testTag(FieldTrackLabelTag) else Modifier
    val overviewTag = if (BuildConfig.BUILD_TYPE == "qa" && inputEnabled) {
        Modifier.testTag(FieldOverviewButtonTag)
    } else Modifier

    Column(modifier.padding(horizontal = spacing.margin).fillMaxWidth()) {
        if (reveal) FullTitle(lane.title, reducedMotion) { reveal = false }
        if (catalog.lanes.size > 1) {
            val railDrop = remember(drop, overviewAmount) { Modifier.fieldDrop(drop, overviewAmount) }
            FieldRail(
                catalog, selected.lane, interaction, railPosition, inputEnabled, reducedMotion, railDrop,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(spacing.s2)) {
            Row(
                modifier = Modifier.fillMaxWidth().fieldDrop(drop, overviewAmount).layout { measurable, constraints ->
                    val lineBox = maxOf(labels.lineHeight.toPx(), meta.lineHeight.toPx())
                    val height = lineBox.roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
                    val row = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
                    // Recover the CSS fraction when the row matches the rounded line box.
                    onEyebrowRounding(if (row.height == lineBox.roundToInt()) row.height - lineBox else 0f)
                    layout(row.width, row.height) { row.placeRelative(0, 0) }
                },
                verticalAlignment = Alignment.Bottom,
            ) {
                PressStyledText(catalog.library.counter, labels.copy(color = colors.sec), Modifier.alignByBaseline(), maxLines = 1)
                Spacer(Modifier.size(spacing.s2, 0.dp))
                Odometer(
                    (selected.lane + 1).toString().padStart(laneDigits, '0'),
                    labels, colors.ink, reducedMotion, Modifier.alignByBaseline(),
                    durationMillis = 520,
                    settleInitial = settleInitialDigits,
                    captureReel = captureReels,
                )
                PressStyledText(
                    " / ${catalog.lanes.size.toString().padStart(laneDigits, '0')}",
                    labels.copy(color = colors.ink), Modifier.alignByBaseline(), maxLines = 1,
                )
                // Keep the meta baseline even when the next work has no artist or catalog number.
                PressStyledText(
                    subtitle,
                    meta.copy(color = colors.sec),
                    Modifier.alignByBaseline().weight(1f, fill = false).fieldEntrance(sectionMotion),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            PressStyledText(
                lane.title, title.copy(color = colors.ink),
                laneTag.fillMaxWidth()
                    // The stationary overview button shares this row at the end of the drop.
                    .padding(end = PressTheme.sizes.roundButton + spacing.s3)
                    .fieldEntrance(titleMotion) { drop.toPx() * overviewAmount() }
                    .combinedClickable(
                        enabled = inputEnabled, role = Role.Button, interactionSource = null, indication = null,
                        onClickLabel = catalog.library.openLabel, onClick = { onOpen(catalog.open(selected)) },
                        onLongClickLabel = "显示完整标题", onLongClick = { reveal = true },
                    ),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = spacing.s3),
                horizontalArrangement = Arrangement.spacedBy(spacing.s3),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Keep the slot while panning in overview, without shaping invisible track titles.
                if (overviewPressed) {
                    Spacer(Modifier.weight(1f).height(PressTheme.sizes.largeRoundButton))
                } else {
                    Row(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(spacing.s2),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PressRoundButton(
                            onClick = { interaction.play(fromSleeve = false) },
                            variant = PressButtonVariant.Ink,
                            inputEnabled = inputEnabled,
                            contentDescription = if (live) "暂停" else "播放 ${track.item.title}",
                        ) { color, size -> FieldIcon(if (live) R.drawable.pr_ic_fill_pause else R.drawable.pr_ic_fill_play, color, size) }
                        val digitSize = type.title.fontSize
                        Odometer(number, type.numeral.copy(fontSize = digitSize).fieldText(digitSize), tint.deep, reducedMotion,
                            settleInitial = settleInitialDigits, captureReel = captureReels)
                        PressStyledText(
                            track.item.title, style = type.row.fieldText(type.row.lineHeight).copy(color = colors.ink, letterSpacing = 0.sp),
                            modifier = trackTag.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        PressStyledText(
                            trackMeta, style = type.label.fieldText(type.label.fontSize).copy(color = colors.sec, letterSpacing = 0.sp),
                            maxLines = 1,
                        )
                    }
                }
                PressRoundButton(
                    onClick = { traceFieldInput("mimi:field:overview-click", interaction::toggleOverview) },
                    modifier = overviewTag,
                    selected = overviewPressed,
                    inputEnabled = inputEnabled,
                    contentDescription = "俯瞰全部",
                ) { color, size -> FieldIcon(R.drawable.pr_ic_field_overview, color, size) }
            }
        }
    }
}

private fun Modifier.fieldDrop(distance: Dp, overviewAmount: () -> Float) = graphicsLayer {
    translationY = distance.toPx() * overviewAmount()
}

// Place the temporary label above the rail. Its height never enters the camera's measured HUD.
@Composable
private fun FullTitle(text: String, reducedMotion: Boolean, dismiss: () -> Unit) {
    val progress = remember { Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(reducedMotion) {
        if (reducedMotion) progress.snapTo(1f) else progress.animateTo(1f, PressSpring.spec())
        delay(3500)
        if (!reducedMotion) progress.animateTo(0f, PressSpring.spec())
        dismiss()
    }
    val spacing = PressTheme.spacing
    PressStyledText(
        text, PressTheme.typography.row,
        Modifier.fillMaxWidth().layout { measurable, constraints ->
            val label = measurable.measure(constraints)
            layout(label.width, 0) { label.placeRelative(0, -label.height) }
        }.graphicsLayer {
            alpha = progress.value.coerceIn(0f, 1f)
            translationY = spacing.s2.toPx() * (1f - progress.value)
        }.pressSurface(PressSurface.Paper, PressTheme.radii.card)
            .padding(spacing.s4).clearAndSetSemantics { },
    )
}

private fun Modifier.fieldEntrance(progress: State<Float>, offsetY: GraphicsLayerScope.() -> Float = { 0f }) = graphicsLayer {
    val remaining = 1f - progress.value
    alpha = 1f - remaining
    translationY = offsetY() + 10.dp.toPx() * remaining
    val blur = 3.dp.toPx() * remaining
    renderEffect = if (blur > .01f) BlurEffect(blur, blur, TileMode.Decal) else null
}

@Composable
private fun entrance(value: String, allow: Boolean, reducedMotion: Boolean, duration: Int): State<Float> {
    val previous = remember { arrayOf(value) }
    val animate = remember(value) { previous[0] != value && allow && !reducedMotion }
    val progress = remember(value) { if (animate) Animatable(0f) else null }
    SideEffect { previous[0] = value }
    if (progress == null) return remember { mutableFloatStateOf(1f) }
    LaunchedEffect(progress, reducedMotion) {
        if (reducedMotion) progress.snapTo(1f)
        else progress.animateTo(1f, tween(duration, easing = PressSpring.FadeEasing))
    }
    return progress.asState()
}

private fun TextStyle.fieldText(leading: androidx.compose.ui.unit.TextUnit) = copy(
    lineHeight = leading,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

// A field deck uses two type roles for its ten digits. Share only these measurements
// across mounted and staged shelves; all titles and playback data remain route-local.
internal val LocalFieldDigitMeasurer = androidx.compose.runtime.staticCompositionLocalOf<TextMeasurer?> { null }

@Composable
private fun Odometer(
    text: String,
    style: TextStyle,
    color: Color,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
    durationMillis: Int = PressSpring.CssDurationMillis,
    settleInitial: Boolean = false,
    captureReel: Boolean = false,
) {
    val density = LocalDensity.current
    val measurer = LocalFieldDigitMeasurer.current ?: rememberTextMeasurer(cacheSize = 10)
    val glyphs = remember(measurer, style) {
        List(10) { measurer.measure(it.toString(), style, softWrap = false, maxLines = 1) }
    }
    val tracking = with(density) {
        when {
            style.letterSpacing.isEm -> style.letterSpacing.value * style.fontSize.toPx()
            style.letterSpacing.isSp -> style.letterSpacing.toPx()
            else -> 0f
        }
    }
    val centeringWidths = remember(glyphs, tracking) {
        FloatArray(glyphs.size) { index ->
            val digit = glyphs[index]
            // CSS includes the negative trailing spacing when it centers the track reel.
            if (tracking < 0f) digit.getLineRight(0) - digit.getLineLeft(0) + tracking else digit.size.width.toFloat()
        }
    }
    val slotWidth = with(density) { style.fontSize.toPx() * .62f }
    val slotHeight = with(density) { style.lineHeight.toPx() }
    val rolls = text.mapIndexed { index, char ->
        val digit = char.digitToInt()
        key(index) {
            val roll = remember { Animatable(if (reducedMotion || settleInitial) digit.toFloat() else 0f) }
            LaunchedEffect(digit, text.length, reducedMotion) {
                val target = digit.toFloat()
                if (reducedMotion) roll.snapTo(target)
                else if (roll.value != target) {
                    roll.animateTo(target, tween(durationMillis, (text.lastIndex - index) * 40, PressSpring.CssEasing))
                }
            }
            roll.asState()
        }
    }
    val capture = if (captureReel) remember { FieldReelCapture() } else null
    val canvasModifier = if (capture != null) {
        Modifier.onGloballyPositioned { capture.coordinates = it }
    } else Modifier
    Layout(
        modifier = modifier.clearAndSetSemantics {
            contentDescription = text
            if (capture != null) this[FieldReelLayoutKey] = { origin ->
                capture.read(origin)
            }
        },
        content = {
            Canvas(canvasModifier) {
                capture?.begin()
                for (index in text.indices) {
                    val roll = if (reducedMotion) text[index].digitToInt().toFloat() else rolls[index].value
                    val left = slotWidth * index
                    clipRect(left, 0f, left + slotWidth, slotHeight) {
                        val visible = floor(roll).toInt()
                        for (digit in maxOf(0, visible)..minOf(9, visible + 1)) {
                            val glyph = glyphs[digit]
                            val x = left + (slotWidth - centeringWidths[digit]) / 2f
                            val y = (digit - roll) * slotHeight + (slotHeight - glyph.size.height) / 2f
                            val origin = Offset(x, y)
                            drawText(glyph, color = color, topLeft = origin)
                            capture?.record(glyph, origin, left, slotWidth, slotHeight)
                        }
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val width = slotWidth.times(text.length).roundToInt().coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = slotHeight.roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
        val reel = measurables.single().measure(Constraints.fixed(width, height))
        val zero = glyphs[0]
        val baseline = ((slotHeight - zero.size.height) / 2f + zero.firstBaseline).roundToInt()
        layout(width, height, mapOf(FirstBaseline to baseline)) { reel.placeRelative(0, 0) }
    }
}

@Composable
private fun FieldRail(
    catalog: FieldCatalog,
    selected: Int,
    interaction: FieldInteraction,
    railPosition: () -> Float,
    enabled: Boolean,
    reducedMotion: Boolean,
    modifier: Modifier,
) {
    val dim = PressTheme.colors.ter
    val paper = PressTheme.colors.canvas
    val tint = PressTheme.tint.deep
    val rowText = PressTheme.typography.row
    val text = rowText.fieldText(rowText.lineHeight).copy(
        color = PressTheme.colors.ink,
        letterSpacing = 0.sp,
    )
    val count = catalog.lanes.size
    val lastIndex = count - 1
    val paintedSelection by rememberUpdatedState(selected)
    val paintedTint by rememberUpdatedState(tint)
    val name = catalog.lanes[selected].title
    var dragging by remember { mutableStateOf(false) }
    var tipX by remember { mutableFloatStateOf(0f) }
    var tipLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val alpha by animateFloatAsState(
        if (dragging) 1f else 0f, tween(140, easing = PressSpring.FadeEasing), label = "field rail tip",
    )
    Box(
        modifier.fillMaxWidth().height(44.dp)
            .railPointers(interaction, enabled) {
                if (!it.isNaN()) tipX = it
                dragging = !it.isNaN()
            }
            .onKeyEvent {
                if (!enabled || it.type != KeyEventType.KeyDown) return@onKeyEvent false
                val key = when (it.key) {
                    Key.DirectionLeft, Key.DirectionDown -> RailKey.Previous
                    Key.DirectionRight, Key.DirectionUp -> RailKey.Next
                    Key.MoveHome -> RailKey.First
                    Key.MoveEnd -> RailKey.Last
                    else -> return@onKeyEvent false
                }
                interaction.railKey(key)
                true
            }
            .focusable(enabled)
            .semantics {
                contentDescription = "切换专辑"
                stateDescription = "${selected + 1} / $count $name"
                progressBarRangeInfo = ProgressBarRangeInfo((selected + 1).toFloat(), 1f..count.toFloat(), count - 2)
                if (enabled) setProgress {
                    interaction.goLane(it.roundToInt() - 1)
                    true
                }
            },
    ) {
        Box(Modifier.matchParentSize().drawWithCache {
            val pad = RailPadding.dp.toPx()
            val span = (size.width - pad * 2f).coerceAtLeast(0f)
            val pitch = 6.dp.toPx()
            val base = size.height - 14.dp.toPx()
            val ticks = if (span / lastIndex >= pitch) count else (floor(span / pitch).toInt() + 1).coerceIn(2, 60)
            val width = 1.5.dp.toPx()
            val short = 7.dp.toPx()
            val tall = 16.dp.toPx()
            val needle = 20.dp.toPx()
            val radius = 1.25.dp.toPx()
            val marks = FloatArray(ticks) { i -> (pad + i * span / (ticks - 1) - width / 2f).roundToInt().toFloat() }
            onDrawBehind {
                for (x in marks) drawRect(dim, Offset(x, base - short), Size(width, short))
                val selectedX = (pad + paintedSelection * span / lastIndex - width / 2f).roundToInt().toFloat()
                drawRect(paintedTint, Offset(selectedX, base - tall), Size(width, tall))
                val x = pad + railPosition().coerceIn(0f, lastIndex.toFloat()) * span / lastIndex
                drawRoundRect(
                    paintedTint, Offset(x - radius, base - needle), Size(radius * 2f, needle), CornerRadius(radius),
                )
            }
        })
        val showTip by remember(reducedMotion) { derivedStateOf { dragging || !reducedMotion && alpha > 0f } }
        if (showTip) BasicText(
            name,
            Modifier
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Int.MAX_VALUE))
                    layout(constraints.maxWidth, 0) {
                        val x = (tipX - placeable.width / 2f).roundToInt().coerceIn(0, constraints.maxWidth - placeable.width)
                        placeable.place(x, 10.dp.roundToPx() - placeable.height)
                    }
                }
                .graphicsLayer { this.alpha = if (reducedMotion) (if (dragging) 1f else 0f) else alpha }
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .drawWithCache {
                    val halos = listOf(2.dp, 5.dp, 9.dp, 14.dp).map { Shadow(paper, blurRadius = it.toPx()) }
                    onDrawWithContent {
                        tipLayout?.let { glyphs ->
                            for (halo in halos) drawText(glyphs, color = paper, shadow = halo)
                        }
                        drawContent()
                    }
                }
                .clearAndSetSemantics { },
            style = text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            onTextLayout = { tipLayout = it },
        )
    }
}

@Composable
private fun FieldIcon(resource: Int, color: Color, size: Dp) {
    Image(painterResource(resource), null, Modifier.size(size), colorFilter = ColorFilter.tint(color))
}
