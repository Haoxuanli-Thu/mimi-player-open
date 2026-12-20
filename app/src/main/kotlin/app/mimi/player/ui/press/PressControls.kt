package app.mimi.player.ui.press

import app.mimi.player.field.scenes.LocalSceneLook
import app.mimi.player.field.scenes.sceneButtonFace

import android.os.Trace
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mimi.player.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class PressButtonVariant { Paper, Ink, Bare }
typealias PressControlIcon = @Composable (color: Color, size: Dp) -> Unit

@Composable
fun PressRoundButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: PressButtonVariant = PressButtonVariant.Paper,
    selected: Boolean = false,
    enabled: Boolean = true,
    contentDescription: String,
    down: Boolean = false,
    inputEnabled: Boolean = true,
    responseTraceTag: String? = null,
    icon: PressControlIcon,
) {
    val colors = PressTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed = interaction.collectIsPressedAsState()
    val pointer = remember { PressPointerFeedback() }
    val active = down || (enabled && inputEnabled && (pressed.value || pointer.down))
    val bare = variant == PressButtonVariant.Bare
    val ink = variant == PressButtonVariant.Ink || selected
    val diameter = if (variant == PressButtonVariant.Ink) PressSizes.largeRoundButton else PressSizes.roundButton
    val iconSize = when (variant) {
        PressButtonVariant.Paper -> 20.dp
        PressButtonVariant.Ink -> 26.dp
        PressButtonVariant.Bare -> 22.dp
    }
    val face = if (ink) PressSurface.Ink else PressSurface.Paper
    val activeFace = when {
        variant == PressButtonVariant.Ink -> PressSurface.InkSunk
        selected -> PressSurface.Ink
        else -> PressSurface.Sunk
    }
    val look = LocalSceneLook.current
    val surface = if (look != null) Modifier.sceneButtonFace(ink, active)
        else if (bare) Modifier else Modifier.pressSurface(face, alternate = activeFace) {
        active
    }
    val input = if (inputEnabled) {
        Modifier.semantics {
            this.contentDescription = contentDescription
            if (selected) this.selected = true
        }.watchPressPointer(enabled, pointer)
            .clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        Modifier.clearAndSetSemantics { hideFromAccessibility() }
    }
    Box(
        modifier = modifier
            .size(diameter)
            .then(input)
            // Themed seats move the glyph inside a fixed rim. Keep the classic
            // press animation and the shared disabled treatment unchanged.
            .then(if (look == null || !enabled)
                Modifier.pressTravel(active, inputEnabled && pointer.scaled, enabled, responseTraceTag = responseTraceTag)
            else Modifier)
            .then(surface),
        contentAlignment = Alignment.Center,
    ) {
        icon(when {
            look != null && ink -> look.paint.face
            ink && !bare -> colors.paper
            else -> colors.ink
        }, iconSize)
    }
}

@Composable
fun PressPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    ink: Boolean = false,
    small: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
    down: Boolean = false,
    inputEnabled: Boolean = true,
    responseTraceTag: String? = null,
    labelOffsetY: Dp = 0.dp,
    icon: PressControlIcon? = null,
) {
    val colors = PressTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed = interaction.collectIsPressedAsState()
    val pointer = remember { PressPointerFeedback() }
    val active = down || (enabled && inputEnabled && (pressed.value || pointer.down))
    val inkFace = ink || selected
    val inkColor = if (inkFace) colors.paper else colors.ink
    val style = if (small) PressTheme.typography.meta else PressTheme.typography.body
    val face = if (inkFace) PressSurface.Ink else PressSurface.Paper
    val activeFace = when {
        ink -> PressSurface.InkSunk
        selected -> PressSurface.Ink
        else -> PressSurface.Sunk
    }
    val input = if (inputEnabled) {
        Modifier.semantics { if (selected) this.selected = true }
            .watchPressPointer(enabled, pointer)
            .clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        Modifier.clearAndSetSemantics { hideFromAccessibility() }
    }
    Row(
        modifier = modifier
            .height(if (small) PressSizes.smallPill else PressSizes.pill)
            .then(input)
            .pressTravel(active, inputEnabled && pointer.scaled, enabled, sinkScale = .98f, responseTraceTag = responseTraceTag)
            .pressSurface(face, alternate = activeFace) { active }
            .padding(horizontal = if (small) 16.dp else 22.dp),
        horizontalArrangement = Arrangement.spacedBy(if (small) 6.dp else 8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.invoke(inkColor, if (small) 16.dp else 18.dp)
        PressStyledText(text, style = style.copy(color = inkColor, fontWeight = FontWeight.Medium, lineHeight = style.fontSize),
            modifier = if (labelOffsetY == 0.dp) Modifier else Modifier.offset(y = labelOffsetY),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Outlined controls retained in the vinyl catalog forms (library-catalog.css and classification.css). */
internal enum class CatalogControl { Save, Footer, Tag, Action, More }

@Composable
internal fun PressCatalogButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: CatalogControl = CatalogControl.Action,
    enabled: Boolean = true,
    selected: Boolean? = null,
    icon: PressControlIcon? = null,
) {
    val colors = PressTheme.colors
    val source = remember { MutableInteractionSource() }
    val pointer = remember { PressPointerFeedback() }
    val pressed = source.collectIsPressedAsState()
    val active = enabled && (pressed.value || pointer.down)
    val submit = kind == CatalogControl.Save
    val primary = submit || kind == CatalogControl.Footer
    val border = if (kind == CatalogControl.Tag) 2.dp else 1.dp
    val inset = when (kind) {
        CatalogControl.Save -> 19.dp
        CatalogControl.Footer -> 15.dp
        CatalogControl.Tag -> 12.dp
        else -> 13.dp
    }
    // The vinyl forms inherit the default --p1 accent from public-artwork-tones.css.
    val fill = when {
        primary -> Color(0xFF5C36BF)
        kind == CatalogControl.More -> Color.Transparent
        else -> colors.paper
    }
    val ink = if (primary) Color.White else colors.ink
    val shape = CircleShape
    Row(
        modifier.heightIn(min = if (kind == CatalogControl.Footer) 48.dp else 44.dp)
            .semantics { if (selected != null) this.selected = selected }
            .watchPressPointer(enabled, pointer)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .pressTravel(active, enabled && pointer.scaled, enabled = true, sinkScale = .98f)
            .alpha(if (enabled) 1f else .45f)
            .background(fill, shape)
            .border(border, mixPressColor(colors.paper, colors.ink, .23f), shape)
            .padding(horizontal = inset, vertical = if (submit) 10.5.dp else 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PressStyledText(
            text, PressTheme.typography.body.copy(color = ink, fontWeight = FontWeight.SemiBold,
                fontSize = if (submit) 18.sp else 16.sp, lineHeight = if (submit) 22.5.sp else 20.sp),
            Modifier.weight(1f, fill = false),
        )
        icon?.invoke(ink, 15.dp)
    }
}

@Composable
fun PressChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    count: String? = null,
    down: Boolean = false,
    inkSelection: Boolean = false,
    icon: PressControlIcon? = null,
) = PressChipBody(PressChipItem(text, selected, enabled, count, down, icon), onClick, modifier,
    snapWidth = false, inkSelection = inkSelection)

@Immutable
data class PressChipItem(
    val text: String,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    val count: String? = null,
    val down: Boolean = false,
    val icon: PressControlIcon? = null,
)

/** A chip strip uses CSS inline-flex geometry, with cumulative edges snapped to device pixels. */
@Composable
fun PressChips(
    items: List<PressChipItem>,
    onClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    spacing: Dp = PressSpacing.s2,
    inkSelection: Boolean = false,
) {
    val density = LocalDensity.current
    val typography = PressTheme.typography
    val measurer = rememberTextMeasurer()
    val widths = remember(items, density, typography, measurer, spacing) {
        with(density) {
            var edge = 0f
            items.map { item ->
                val start = edge.roundToInt()
                val label = measurer.measure(item.text, typography.meta.copy(fontWeight = chipFontWeight(item)),
                    softWrap = false, maxLines = 1)
                // Android truncates each glyph advance to 1/64 px. With a row of full-width
                // Han chips this can move the last shared boundary across a rounding midpoint.
                val fullWidth = inkSelection && item.text.all { it in '\u4e00'..'\u9fff' }
                val labelWidth = if (fullWidth) typography.meta.fontSize.toPx() * item.text.length
                    else label.getLineRight(0) - label.getLineLeft(0)
                edge += 30.dp.toPx() + labelWidth
                if (item.icon != null) edge += 20.dp.toPx()
                if (item.count != null) {
                    val count = measurer.measure(item.count, typography.time.copy(letterSpacing = 0.sp),
                        softWrap = false, maxLines = 1)
                    val countWidth = if (fullWidth && item.count.all { it in '0'..'9' })
                        typography.time.fontSize.toPx() * .6f * item.count.length
                    else count.getLineRight(0) - count.getLineLeft(0)
                    edge += 6.dp.toPx() + countWidth
                }
                val width = edge.roundToInt() - start
                val next = edge + spacing.toPx()
                val gap = next.roundToInt() - edge.roundToInt()
                edge = next
                width.toDp() to gap.toDp()
            }
        }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        items.forEachIndexed { index, item ->
            val (width, gap) = widths[index]
            PressChipBody(item, { onClick(index) }, Modifier.width(width), snapWidth = true, inkSelection = inkSelection)
            if (index < items.lastIndex) Spacer(Modifier.width(gap))
        }
    }
}

private fun chipFontWeight(item: PressChipItem): FontWeight =
    if (item.selected) FontWeight.SemiBold else FontWeight.Medium

@Composable
private fun PressChipBody(
    item: PressChipItem,
    onClick: () -> Unit,
    modifier: Modifier,
    snapWidth: Boolean,
    inkSelection: Boolean = false,
) {
    val colors = PressTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed = interaction.collectIsPressedAsState()
    val pointer = remember { PressPointerFeedback() }
    val ink = inkSelection && item.selected
    val activeFace = when {
        ink -> PressSurface.Ink
        item.selected -> PressSurface.ChipSelected
        else -> PressSurface.ChipPressed
    }
    val isPressed = item.down || (item.enabled && (pressed.value || pointer.down))
    val relief by animateFloatAsState(
        if (item.selected || isPressed) 1f else 0f,
        tween(120, easing = PressSpring.FadeEasing),
        label = "Chip paper relief",
    )
    val color = when {
        ink -> colors.paper
        item.selected || isPressed -> colors.ink
        else -> mixPressColor(colors.ink, colors.sec, .55f)
    }
    Row(
        modifier = modifier
            .height(PressSizes.chip)
            .watchPressPointer(item.enabled, pointer)
            .toggleable(item.selected, interaction, indication = null, enabled = item.enabled, role = Role.Button) { onClick() }
            .pressTravel(active = false, scaled = pointer.scaled, enabled = item.enabled)
            .pressSurface(PressSurface.Paper, alternate = activeFace, alternateFraction = { relief })
            .then(if (snapWidth) Modifier.keepChipGlyphAdvance() else Modifier)
            .padding(horizontal = 15.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item.icon?.invoke(color, 14.dp)
        PressStyledText(
            item.text, style = PressTheme.typography.meta.copy(
                color = color, fontWeight = chipFontWeight(item),
                lineHeight = 13.5.sp,
            ), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        item.count?.let {
            PressStyledText(it, style = PressTheme.typography.time.copy(letterSpacing = 0.sp,
                color = if (ink) colors.paper.copy(alpha = .68f) else colors.sec), maxLines = 1)
        }
    }
}

private fun Modifier.keepChipGlyphAdvance(): Modifier = layout { child, constraints ->
    // Two child advances can round up separately even when the outer box rounds down.
    val width = constraints.maxWidth
    val measured = child.measure(constraints.copy(minWidth = 0, maxWidth = width + 2))
    layout(width, measured.height) { measured.placeRelative((width - measured.width) / 2, 0) }
}

private data class SegmentBounds(val x: Float, val width: Int)

@Composable
fun PressSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    equalWidth: Boolean = false,
    mono: Boolean = false,
    inputEnabled: Boolean = true,
    buttonPadding: Dp = if (equalWidth) 4.dp else 16.dp,
    labelColorDurationMillis: Int = 0,
    selectedFace: PressSurface = PressSurface.SegmentThumb,
    roundLabelAdvance: Boolean = false,
    labelOffsetY: Dp = 0.dp,
) {
    val colors = PressTheme.colors
    val typography = PressTheme.typography
    val bounds = remember(options, equalWidth) { mutableStateMapOf<Int, SegmentBounds>() }
    val target = bounds[selectedIndex]
    val density = LocalDensity.current
    Row(
        modifier = modifier
            .then(if (equalWidth) Modifier.fillMaxWidth() else Modifier)
            .selectableGroup()
            .pressSurface(PressSurface.SegmentTrack)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box {
            if (target != null) {
                val left by animateFloatAsState(target.x, PressSpring.spec(.05f), label = "Segment position")
                val width by animateFloatAsState(target.width.toFloat(), PressSpring.spec(.05f), label = "Segment width")
                Box(
                    Modifier
                        .graphicsLayer {
                            translationX = left
                            scaleX = width / target.width
                            transformOrigin = TransformOrigin(0f, .5f)
                        }
                        .width(with(density) { target.width.toDp() })
                        .height(PressSizes.segment)
                        .pressSurface(selectedFace),
                )
            }
            Row(
                modifier = if (equalWidth) Modifier.fillMaxWidth() else Modifier,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                options.forEachIndexed { index, option ->
                    val isSelected = selectedIndex == index
                    val targetColor = when {
                        isSelected -> colors.ink
                        colors.dark -> mixPressColor(colors.sec, colors.ink, .30f)
                        else -> colors.sec
                    }
                    val labelColor = if (labelColorDurationMillis > 0) {
                        animateColorAsState(targetColor, tween(labelColorDurationMillis, easing = PressSpring.FadeEasing)).value
                    } else targetColor
                    val style = if (mono) {
                        typography.time.copy(color = labelColor)
                    } else {
                        typography.meta.copy(
                            color = labelColor, lineHeight = 13.5.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    }
                    val input = if (inputEnabled) {
                        Modifier.selectable(isSelected, enabled = enabled, role = Role.RadioButton) { onSelected(index) }
                    } else {
                        Modifier.semantics { selected = isSelected }
                    }
                    Box(
                        modifier = Modifier
                            .then(if (equalWidth) Modifier.weight(1f) else Modifier)
                            .height(PressSizes.segment)
                            .onPlaced { coordinates ->
                                if (coordinates.size.width > 0) {
                                    bounds[index] = SegmentBounds(coordinates.positionInParent().x, coordinates.size.width)
                                }
                            }
                            .then(input)
                            .graphicsLayer { alpha = if (enabled) 1f else .4f }
                            .padding(horizontal = buttonPadding),
                        contentAlignment = Alignment.Center,
                    ) {
                        PressStyledText(
                            option, style = style, maxLines = 1, overflow = TextOverflow.Clip,
                            modifier = if (labelOffsetY == 0.dp) Modifier else Modifier.offset(y = labelOffsetY),
                            roundAdvance = roundLabelAdvance,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PressSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val track by animateFloatAsState(
        if (checked) 1f else 0f, tween(durationMillis = 160, easing = PressSpring.FadeEasing),
        label = "Switch track",
    )
    val offset by animateFloatAsState(
        if (checked) 20f else 0f,
        tween(durationMillis = PressSpring.CssDurationMillis, easing = PressSpring.CssEasing),
        label = "Switch knob",
    )
    val interaction = if (onCheckedChange != null) {
        Modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .size(PressSizes.switchWidth, PressSizes.switchHeight)
            .then(interaction)
            .pressSurface(PressSurface.SwitchTrack, alternate = PressSurface.SwitchTrackOn, alternateFraction = { track }),
    ) {
        Box(
            Modifier
                .offset(3.dp, 3.dp)
                .graphicsLayer { translationX = offset.dp.toPx() }
                .size(24.dp)
                .pressSurface(PressSurface.SwitchKnobOff, alternate = PressSurface.SwitchKnobOn) { checked },
        )
    }
}

@Composable
fun PressSearch(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onClear: (() -> Unit)? = null,
    onSearch: (() -> Unit)? = null,
    clearDescription: String = "清除搜索",
    inputModifier: Modifier = Modifier,
    @DrawableRes searchIcon: Int = R.drawable.pr_ic_search,
) {
    val colors = PressTheme.colors
    val style = PressTheme.typography.body
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(PressSizes.search)
            .pressSurface(PressSurface.Paper)
            .drawWithCache {
                val line = 1.5.dp.toPx()
                onDrawBehind {
                    if (focused) {
                        drawRoundRect(
                            colors.ink, topLeft = Offset(-line / 2, -line / 2),
                            size = androidx.compose.ui.geometry.Size(size.width + line, size.height + line),
                            cornerRadius = CornerRadius((size.height + line) / 2), style = Stroke(line),
                        )
                    }
                }
            }
            .padding(start = 16.dp, end = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PressIcon(searchIcon, 18.dp, color = colors.sec)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = inputModifier.weight(1f).onFocusChanged { focused = it.hasFocus },
            textStyle = style,
            singleLine = true,
            cursorBrush = SolidColor(colors.ink),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke() }),
            decorationBox = { content ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) PressStyledText(placeholder, style = style.copy(color = colors.sec), maxLines = 1)
                    content()
                }
            },
        )
        if (onClear != null && value.isNotEmpty()) {
            PressRoundButton(
                onClick = onClear,
                modifier = Modifier.size(38.dp),
                variant = PressButtonVariant.Bare,
                contentDescription = clearDescription,
            ) { color, _ -> PressIcon(R.drawable.pr_ic_close, 16.dp, color = color) }
        }
    }
}

@Composable
private fun Modifier.pressTravel(
    active: Boolean,
    scaled: Boolean,
    enabled: Boolean,
    sinkScale: Float = 1f,
    responseTraceTag: String? = null,
): Modifier {
    if (!enabled) return drawWithCache {
        val margin = PressShadowOutset.toPx()
        val layer = Rect(-margin, -margin, size.width + margin, size.height + margin)
        val paint = Paint().apply { alpha = .38f }
        onDrawWithContent {
            drawIntoCanvas { canvas ->
                canvas.saveLayer(layer, paint)
                drawContent()
                canvas.restore()
            }
        }
    }
    val depth by animateFloatAsState(
        if (active) 1f else 0f, tween(durationMillis = 120, easing = PressSpring.FadeEasing), label = "Paper sink",
    )
    val fingerScale by animateFloatAsState(
        if (scaled) .94f else 1f, PressSpring.spec(.0005f), label = "Paper rebound",
    )
    val response = responseTraceTag?.let { remember(it) { PressResponseTrace(it) } }
    return graphicsLayer {
        translationY = depth.dp.toPx()
        scaleX = (1f + (sinkScale - 1f) * depth) * fingerScale
        scaleY = scaleX
        response?.update(active || scaled, translationY, scaleX)
    }
}

private class PressResponseTrace(private val tag: String) {
    private var recorded = false
    private var translation = 0f
    private var scale = 1f

    fun update(armed: Boolean, translation: Float, scale: Float) {
        if (!armed) recorded = false
        if (armed && !recorded && (this.translation != translation || this.scale != scale)) {
            Trace.beginSection(tag)
            Trace.endSection()
            recorded = true
        }
        this.translation = translation
        this.scale = scale
    }
}

private class PressPointerFeedback {
    var down by mutableStateOf(false)
    var scaled by mutableStateOf(false)
}

private fun Modifier.watchPressPointer(enabled: Boolean, feedback: PressPointerFeedback): Modifier {
    if (!enabled) return this
    return pointerInput(feedback) {
        val slop = 10.dp.toPx()
        coroutineScope {
            var release: Job? = null
            try {
                awaitEachGesture {
                    val start = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (start.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                    release?.cancel()
                    feedback.down = true
                    feedback.scaled = true
                    var remaining = 0L
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == start.id } ?: break
                        if (change.isConsumed || (change.position - start.position).getDistance() > slop) break
                        if (!change.pressed) {
                            remaining = (90 - (change.uptimeMillis - start.uptimeMillis)).coerceAtLeast(0)
                            break
                        }
                    }
                    feedback.down = false
                    if (remaining == 0L) {
                        feedback.scaled = false
                    } else {
                        release = launch {
                            delay(remaining)
                            feedback.scaled = false
                        }
                    }
                }
            } finally {
                feedback.down = false
                feedback.scaled = false
            }
        }
    }
}
