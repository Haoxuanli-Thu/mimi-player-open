package app.mimi.player.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mimi.player.BuildConfig
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.R
import app.mimi.player.ui.press.PressIcon
import app.mimi.player.ui.press.PressStyledText
import app.mimi.player.ui.press.PressSurface
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.mixPressColor
import kotlinx.coroutines.launch
import app.mimi.player.ui.press.pressSurface
import kotlin.math.ceil
import kotlin.math.roundToInt

@Composable
internal fun currentTabsBottom(): Dp {
    val density = LocalDensity.current
    val bottom = WindowInsets.safeDrawing.getBottom(density)
    return with(density) { bottom.toDp() } + PressTheme.sizes.tabsBottom(0.dp)
}

@Composable
internal fun MimiTabs(
    space: Space,
    selected: Tab,
    onSelected: (Tab) -> Unit,
    nowPlaying: MimiNowPlaying?,
    backdrop: GraphicsLayer,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val tabs = Tab.inSpace(space)
    val inset = 5.dp
    val gap = 2.dp
    val capsuleHeight = PressTheme.sizes.tabs
    val chromeMargin = PressTheme.spacing.chromeMargin
    val bottom = currentTabsBottom()
    val evidence = if (BuildConfig.BUILD_TYPE == "qa" && visible) Modifier.testTag("mimi.tabs.capsule") else Modifier

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .padding(start = chromeMargin, end = chromeMargin, bottom = bottom)
            .height(capsuleHeight)
            .then(evidence)
            .selectableGroup(),
    ) {
        val ordinaryWidth = (maxWidth - inset * 2 - gap * (tabs.size - 1)) / (tabs.size + .35f)
        val selectedWidth = ordinaryWidth * 1.35f
        val inkTarget = inset + (ordinaryWidth + gap) * tabs.indexOf(selected)
        val tabSpring = tween<Float>(PressSpring.CssDurationMillis, easing = PressSpring.CssEasing)
        val inkSpring = PressSpring.spec(.05f)
        val ink = remember { TabInkMotion(inkTarget.value) }
        val animations = rememberCoroutineScope()
        LaunchedEffect(inkTarget) { ink.synchronize(animations, inkTarget.value) }
        val inkWidth = animateFloatAsState(selectedWidth.value, inkSpring, label = "tab ink width")

        TabBackdrop(backdrop, Modifier.matchParentSize())
        Box(Modifier.matchParentSize().pressSurface(PressSurface.TabPaper))
        Box(
            Modifier.matchParentSize().padding(inset).pressSurface(PressSurface.TabChannel),
        )
        Box(
            Modifier.align(Alignment.TopStart).width(inkWidth.value.dp).height(capsuleHeight - inset * 2)
                .graphicsLayer {
                    translationX = ink.position.dp.toPx()
                    translationY = inset.toPx()
                    ink.painted()
                }
                .pressSurface(PressSurface.Ink),
        )
        val weights = tabs.map { tab ->
            animateFloatAsState(if (tab == selected) 1.35f else 1f, tabSpring, label = "tab width")
        }
        Layout(
            modifier = Modifier.matchParentSize().padding(inset),
            content = {
                for (tab in tabs) {
                    TabCell(
                        tab = tab,
                        chosen = tab == selected,
                        pressTraceName = tab.takeUnless { it == Tab.NowPlaying }?.let { tabMotionName(selected, it) },
                        enabled = tab != Tab.NowPlaying || nowPlaying != null,
                        onClick = {
                            if (tab == Tab.NowPlaying) {
                                nowPlaying?.onOpen?.invoke()
                            } else {
                                val destination = inset + (ordinaryWidth + gap) * tabs.indexOf(tab)
                                ink.choose(animations, destination.value, System.nanoTime(), MotionTrace(tabMotionName(selected, tab))) {
                                    onSelected(tab)
                                }
                            }
                        },
                        nowPlaying = if (tab == Tab.NowPlaying) nowPlaying else null,
                    )
                }
            },
        ) {
            measurables, constraints ->
            val gapPx = gap.roundToPx()
            val width = (constraints.maxWidth - gapPx * (measurables.size - 1)).coerceAtLeast(0)
            val total = weights.sumOf { it.value.toDouble() }.toFloat()
            var x = 0f
            val placeables = measurables.mapIndexed { index, child ->
                val right = x + width * weights[index].value / total
                val measured = child.measure(Constraints.fixed(right.roundToInt() - x.roundToInt(), constraints.maxHeight))
                x = right
                measured
            }
            layout(constraints.maxWidth, constraints.maxHeight) {
                var left = 0
                for (tab in placeables) {
                    tab.place(left, 0)
                    left += tab.width + gapPx
                }
            }
        }
    }
}

@Composable
private fun TabCell(
    tab: Tab,
    chosen: Boolean,
    pressTraceName: String?,
    enabled: Boolean,
    onClick: () -> Unit,
    nowPlaying: MimiNowPlaying?,
    modifier: Modifier = Modifier,
) {
    val colors = PressTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressTrace = remember(pressed, pressTraceName) { MotionTrace(pressTraceName) }
    val scale = animateFloatAsState(
        if (pressed) .84f else 1f,
        animationSpec = if (pressed) tween(90, easing = PressFade) else PressSpring.spec(),
        label = "tab press",
    )
    val foreground by animateColorAsState(
        if (chosen) colors.paper else mixPressColor(colors.ink, colors.sec, .88f),
        animationSpec = tween(200, easing = PressFade),
        label = "tab ink color",
    )
    val pop = remember { Animatable(1f) }
    val popScope = rememberCoroutineScope()

    Row(
        modifier
            .testTag(tab.testTag)
            .semantics { contentDescription = nowPlaying?.let { "${tab.label}：${it.title}" } ?: tab.label }
            .selectable(
                selected = chosen,
                enabled = enabled,
                role = Role.Tab,
                interactionSource = interaction,
                indication = null,
                onClick = {
                    if (nowPlaying == null) popScope.launch {
                        pop.snapTo(0f)
                        pop.animateTo(1f, tween(PressSpring.CssDurationMillis, easing = LinearEasing))
                    }
                    onClick()
                },
            ),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val motion = Modifier.graphicsLayer {
            val activePop = !pressed && pop.value < 1f
            if (activePop) {
                val t = PressSpring.CssEasing.transform(pop.value).coerceIn(0f, 1f)
                val lift = if (t <= .55f) t / .55f else (1f - t) / .45f
                scaleX = if (t <= .55f) .8f + .32f * lift else 1f + .12f * lift
                translationY = -lift.dp.toPx()
            } else {
                scaleX = scale.value
                translationY = if (chosen) (-.5).dp.toPx() else 0f
            }
            if (pressed && scaleX != 1f) pressTrace.changed("press")
            scaleY = scaleX
            alpha = when {
                !enabled -> .45f
                chosen || nowPlaying != null -> 1f
                else -> .82f
            }
        }
        if (nowPlaying != null) nowPlaying.icon(motion.size(22.dp))
        else PressIcon(tab.iconResource, 20.dp, motion, color = foreground)
        if (chosen) TabLabel(tab.label, foreground)
    }
}

@Composable
private fun TabLabel(label: String, color: Color) {
    var shown by remember(label) { mutableStateOf(false) }
    val progress = animateFloatAsState(if (shown) 1f else 0f, tween(420, easing = PressFade), label = "tab label")
    LaunchedEffect(label) { shown = true }
    PressStyledText(
        text = label,
        modifier = Modifier.graphicsLayer {
            val p = progress.value
            alpha = p
            translationX = (-6).dp.toPx() * (1f - p)
        },
        style = PressTheme.typography.meta.copy(
            color = color,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 13.5.sp,
            letterSpacing = (-1f + 1.4f * progress.value).sp,
        ),
        maxLines = 1,
    )
}

@Composable
internal fun TabBackdrop(source: GraphicsLayer, modifier: Modifier) {
    val layer = rememberGraphicsLayer()
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier
            .clip(CircleShape)
            .onGloballyPositioned { origin = it.positionInRoot() }
            .drawWithCache {
                val radius = 20.dp.toPx()
                // RenderEffect takes a radius in pixels. Allow 3.5 sigma around the
                // capsule, trimming whole 16px blocks to keep the downsample origin.
                val sigma = .57735f * radius + .5f
                val oldMargin = ceil(radius * 3f).toInt()
                val trim = (oldMargin - ceil(3.5f * sigma).toInt()).coerceAtLeast(0) / 16
                val margin = oldMargin - trim * 16
                val captureSize = IntSize(
                    ceil(size.width).toInt() + margin * 2,
                    ceil(size.height).toInt() + margin * 2,
                )
                layer.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
                layer.colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.5f) })
                val sourcePosition = origin
                layer.record(this, layoutDirection, captureSize) {
                    translate(margin - sourcePosition.x, margin - sourcePosition.y) { drawLayer(source) }
                }
                onDrawBehind {
                    translate(-margin.toFloat(), -margin.toFloat()) { drawLayer(layer) }
                }
            },
    )
}

private val Tab.iconResource: Int
    get() = when (this) {
        Tab.NowPlaying -> R.drawable.pr_ic_tab_disc
        Tab.Ost -> R.drawable.pr_ic_tab_stack
        Tab.Ambient -> R.drawable.pr_ic_tab_waves
        Tab.Works -> R.drawable.pr_ic_tab_library
        Tab.Favorites -> R.drawable.pr_ic_tab_heart
    }

private val Tab.testTag: String
    get() = if (this == Tab.NowPlaying) "mimi.tab.now-playing" else "mimi.tab.${name.lowercase()}"
