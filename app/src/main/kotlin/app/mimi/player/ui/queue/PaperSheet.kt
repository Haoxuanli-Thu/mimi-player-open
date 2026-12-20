package app.mimi.player.ui.queue

import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.blurRadiusFromSigma
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

@Composable
fun rememberPaperSheetState(): PaperSheetState {
    PreloadQueueIcons()
    val scope = rememberCoroutineScope()
    return remember(scope) { PaperSheetState(scope) }
}

enum class PaperSheetStyle { Standard, PublicPlayback, SettingsPage, Filters }

@Stable
class PaperSheetState internal constructor(private val scope: CoroutineScope) {
    internal data class Page(
        val title: String,
        val style: PaperSheetStyle,
        val backLabel: String?,
        val body: @Composable () -> Unit,
        val canDismiss: () -> Boolean = { true },
        val footer: (@Composable () -> Unit)? = null,
    )

    internal var page by mutableStateOf<Page?>(null)
        private set
    internal var position by mutableFloatStateOf(1f)
        private set
    internal var backdrop by mutableFloatStateOf(0f)
        private set
    internal var blur by mutableFloatStateOf(0f)
        private set
    internal var contentMillis by mutableIntStateOf(0)
        private set
    internal var replacing by mutableStateOf(false)
        private set
    internal var closing by mutableStateOf(false)
        private set
    internal var heightPx = 1f
    internal var sleepDraftMinutes: Int? = null
    internal var dragging = false
        private set
    private val parents = ArrayDeque<Page>()
    private var velocity = 0f
    private var movement: Job? = null
    private var dim: Job? = null
    private var content: Job? = null
    private var backdropFollowsSpring = false
    private val reducedMotion get() = scope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f
    val isActive: Boolean get() = page != null
    internal val canDismiss: Boolean get() = page?.canDismiss?.invoke() == true

    fun show(
        title: String,
        style: PaperSheetStyle = PaperSheetStyle.Standard,
        backLabel: String? = null,
        content: @Composable () -> Unit,
    ) = show(title, style, backLabel, canDismiss = { true }, content = content)

    /** Guard interactive dismissal while the page is committing an action. */
    fun show(
        title: String,
        style: PaperSheetStyle = PaperSheetStyle.Standard,
        backLabel: String? = null,
        canDismiss: () -> Boolean,
        footer: (@Composable () -> Unit)? = null,
        content: @Composable () -> Unit,
    ) {
        parents.clear()
        show(Page(title, style, backLabel, content, canDismiss, footer))
    }

    /** Replace the body in place and return to its parent when dismissed. */
    fun push(title: String, backLabel: String, content: @Composable () -> Unit) {
        page?.takeUnless { closing }?.let(parents::addLast)
        show(Page(title, page?.style ?: PaperSheetStyle.Standard, backLabel, content))
    }

    /** Full-height settings page with its own sticky action area. */
    internal fun settingsPage(
        title: String,
        backLabel: String,
        nested: Boolean,
        footer: @Composable () -> Unit,
        content: @Composable () -> Unit,
    ) {
        if (nested) page?.takeUnless { closing }?.let(parents::addLast) else parents.clear()
        show(Page(title, PaperSheetStyle.SettingsPage, backLabel, content, footer = footer))
    }

    fun dismiss() = dismiss(velocity)

    fun close() {
        parents.clear()
        dismiss(velocity, force = true)
    }

    /** Discard all sheet content immediately when the host changes space. */
    fun clear() {
        movement?.cancel()
        dim?.cancel()
        content?.cancel()
        parents.clear()
        dragging = false
        backdrop = 0f
        blur = 0f
        finish(1f)
    }

    private fun dismiss(initialVelocity: Float, force: Boolean = false) {
        if (page == null || closing || (!force && !canDismiss)) return
        val parent = parents.removeLastOrNull()
        if (parent != null) {
            show(parent)
            if (dragging) settleDrag(initialVelocity)
        } else {
            transition(to = 1f, initialVelocity)
            if (!backdropFollowsSpring) animateBackdrop(false)
        }
    }

    private fun show(newPage: Page) {
        val hadPage = page != null
        replacing = hadPage && !closing
        page = newPage
        if (!replacing) {
            if (!hadPage) position = 1f
            transition(to = 0f)
            if (!backdropFollowsSpring) animateBackdrop(true)
        }
        content?.cancel()
        contentMillis = if (reducedMotion) 1000 else 0
        val replacement = replacing
        if (!reducedMotion) content = scope.launch {
            val stagger = if (replacement) 0 else 70 + 7 * 45
            frameMillis(PressSpring.CssDurationMillis + stagger) { elapsed ->
                if (replacement && contentMillis == 0 && elapsed > 0) queueTrace("mimi:paper-sheet-replace:motion")
                contentMillis = elapsed
            }
            if (replacement) queueTrace("mimi:paper-sheet-replace:end")
        }
    }

    private fun transition(to: Float, initialVelocity: Float = velocity) {
        movement?.cancel()
        closing = to == 1f
        dragging = false
        if (reducedMotion) {
            finish(to)
            return
        }
        val requestedAt = System.nanoTime()
        val from = position
        val route = if (to == 0f) "paper-sheet-open" else "paper-sheet-close"
        movement = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var frame = withFrameNanos { it }
            val start = frame - (frame - requestedAt).coerceIn(1_000_000L, 8_333_333L)
            val threshold = if (heightPx > 1f) 0.1f / heightPx else 0.0001f
            val spring = TargetBasedAnimation(
                PressSpring.spec(visibilityThreshold = threshold), Float.VectorConverter,
                from, to, AnimationVector1D(initialVelocity),
            )
            var moved = false
            while (true) {
                val scale = scope.coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
                if (scale == 0f) break
                val elapsed = ((frame - start).toDouble() / scale).toLong()
                val next = spring.getValueFromNanos(elapsed)
                if (!moved && next != position) {
                    moved = true
                    queueTrace("mimi:$route:motion")
                }
                position = next
                if (backdropFollowsSpring) followBackdrop()
                velocity = spring.getVelocityVectorFromNanos(elapsed).value
                if (elapsed >= spring.durationNanos || (to == 1f && position >= 1f)) break
                frame = withFrameNanos { it }
            }
            finish(to)
            if (to == 0f) content?.join()
            if (moved) queueTrace("mimi:$route:end")
        }
    }

    private fun finish(to: Float) {
        position = to
        velocity = 0f
        if (backdropFollowsSpring) followBackdrop()
        if (to == 1f) {
            backdropFollowsSpring = false
            page = null
            closing = false
            content?.cancel()
            dim?.cancel()
            backdrop = 0f
            blur = 0f
        }
    }

    private fun animateBackdrop(open: Boolean) {
        dim?.cancel()
        if (reducedMotion) {
            backdrop = if (open) 1f else 0f
            blur = backdrop
            return
        }
        dim = scope.launch {
            AnimationState(backdrop).animateTo(if (open) 1f else 0f, tween(if (open) 320 else 240, easing = PaperFade)) {
                backdrop = value
                if (open) blur = value
            }
        }
    }

    internal fun beginDrag(): Boolean {
        if (!canDismiss || closing || reducedMotion || page?.style == PaperSheetStyle.SettingsPage) return false
        movement?.cancel()
        dim?.cancel()
        dragging = true
        velocity = 0f
        backdropFollowsSpring = true
        followBackdrop()
        return true
    }

    internal fun drag(deltaPx: Float, density: Float) {
        if (!dragging) return
        val px = position * heightPx
        val displacement = if (px < 0f) -(-px / density).pow(1f / 0.7f) * density else px
        val next = displacement + deltaPx
        val resisted = if (next < 0f) -(-next / density).pow(0.7f) * density else next
        position = (resisted / heightPx).coerceAtMost(1f)
        followBackdrop()
    }

    internal fun release(pxPerSecond: Float, density: Float, cancelled: Boolean = false) {
        if (!dragging) return
        if (cancelled || !canDismiss) {
            settleDrag(0f)
            return
        }
        val normalized = pxPerSecond / heightPx
        if (position > 0.45f || pxPerSecond > 900f * density) {
            dismiss(normalized.coerceAtLeast(0f))
        } else {
            settleDrag(normalized)
        }
    }

    private fun settleDrag(initialVelocity: Float) = transition(to = 0f, initialVelocity)

    private fun followBackdrop() {
        val visible = 1f - position.coerceIn(0f, 1f)
        backdrop = visible
        blur = visible
    }
}

/** Apply to the shell's content behind PaperSheetHost, including its queue overlay. */
@Composable
fun Modifier.paperSheetBackdrop(state: PaperSheetState): Modifier {
    val maxSigma = with(LocalDensity.current) { 2.dp.toPx() }
    val blurSteps = remember(maxSigma) {
        List(17) { step ->
            val sigma = maxSigma * step / 16f
            if (sigma <= .5f) null else {
                val radius = blurRadiusFromSigma(sigma)
                BlurEffect(radius, radius, TileMode.Clamp)
            }
        }
    }
    return graphicsLayer { renderEffect = blurSteps[(state.blur * 16f).roundToInt().coerceIn(0, 16)].takeIf { state.backdrop > 0f } }
}

@Composable
fun PaperSheetHost(
    state: PaperSheetState,
    modifier: Modifier = Modifier,
    backEnabled: Boolean = true,
    onCovered: (Boolean) -> Unit = {},
) {
    val notifyCover by rememberUpdatedState(onCovered)
    val page = state.page
    val active = page != null
    DisposableEffect(state) { onDispose { state.clear() } }
    DisposableEffect(state, active) {
        if (active) notifyCover(true)
        onDispose { if (active) notifyCover(false) }
    }
    if (page == null && state.backdrop == 0f) return

    BackHandler(active && backEnabled) { state.dismiss() }
    val colors = PressTheme.colors
    val spacing = PressTheme.spacing
    val radius = PressTheme.radii.sheet
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).clipToBounds(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = state.backdrop }
                .background(colors.ink.copy(alpha = 0.42f)).queueClick(active, state::dismiss)
                .semantics { if (active) contentDescription = "关闭" },
        )
        if (page != null) {
            val compact = page.style == PaperSheetStyle.PublicPlayback
            val fullPage = page.style == PaperSheetStyle.SettingsPage
            val face = if (compact) colors.paper else colors.canvas
            val bodyMargin = when {
                fullPage -> 0.dp
                compact -> 14.dp
                else -> spacing.chromeMargin
            }
            val scroll = key(page) { rememberScrollState() }
            val maxSheetHeight = if (fullPage) maxHeight else maxHeight * 0.88f
            val bodyDrag = remember(state, scroll, density.density) {
                object : NestedScrollConnection {
                    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                        if (source != NestedScrollSource.UserInput) return Offset.Zero
                        if (state.dragging || (available.y > 0f && !scroll.canScrollBackward && state.beginDrag())) {
                            state.drag(available.y, density.density)
                            return Offset(0f, available.y)
                        }
                        return Offset.Zero
                    }

                    override suspend fun onPreFling(available: Velocity): Velocity {
                        if (!state.dragging) return Velocity.Zero
                        state.release(available.y, density.density)
                        return Velocity(0f, available.y)
                    }
                }
            }
            val shape = if (fullPage) RoundedCornerShape(0.dp) else RoundedCornerShape(topStart = radius, topEnd = radius)
            Box(
                Modifier.fillMaxWidth().heightIn(max = maxSheetHeight).onSizeChanged {
                    state.heightPx = (if (fullPage) it.width else it.height).coerceAtLeast(1).toFloat()
                }
                    .graphicsLayer {
                        translationX = if (fullPage) state.position * size.width else 0f
                        translationY = if (fullPage) 0f else state.position * size.height
                    }
                    .drawWithCache {
                        if (fullPage) return@drawWithCache onDrawBehind {
                            drawRect(face, Offset(size.width - 1f, 0f), Size(160.dp.toPx(), size.height))
                        }
                        val spread = 12.dp.toPx()
                        val round = radius.toPx()
                        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = face.toArgb()
                            setShadowLayer(42.dp.toPx(), 0f, -18.dp.toPx(), Color.Black.copy(alpha = 0.45f).toArgb())
                        }
                        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.ink.copy(alpha = 0.1f).toArgb() }
                        val edge = 0.6.dp.toPx()
                        val fill = 160.dp.toPx()
                        onDrawBehind {
                            drawIntoCanvas { canvas ->
                                canvas.nativeCanvas.drawRoundRect(spread, spread, size.width - spread, size.height - spread,
                                    round - spread, round - spread, shadow)
                                canvas.nativeCanvas.drawRoundRect(0f, -edge, size.width, size.height,
                                    round, round, rim)
                            }
                            drawRect(face, Offset(0f, size.height - 1f), Size(size.width, fill))
                        }
                    }.clip(shape).background(face).semantics {
                        if (state.closing) hideFromAccessibility() else paneTitle = page.title
                    }.pointerInput(state) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (state.closing) event.changes.forEach { it.consume() }
                            }
                        }
                    },
            ) {
                Column(if (fullPage) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
                    Box(Modifier.fillMaxWidth().sheetHeaderDrag(state)) {
                        if (!fullPage) Box(Modifier.align(Alignment.TopCenter).offset(x = 2.dp).padding(top = 9.dp).size(40.dp, 4.dp)
                            .background(colors.ter.copy(alpha = 0.45f), RoundedCornerShape(PressTheme.radii.pill)))
                        Row(
                            Modifier.fillMaxWidth().padding(start = spacing.chromeMargin, end = spacing.chromeMargin,
                                top = if (fullPage) 9.dp else spacing.s3, bottom = if (fullPage) 9.dp else 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(spacing.s3),
                        ) {
                            QueueRoundButton(if (page.backLabel == null && !fullPage) QueueIcon.Close else QueueIcon.SheetBack,
                                page.backLabel ?: if (fullPage) "返回" else "关闭", !state.closing && state.canDismiss, state::dismiss)
                            // Match the full-page heading's measured ink position at DPR 3.
                            // Compact sheets lift the title by two device pixels.
                            val titleOffset = when {
                                fullPage -> (-4).dp
                                compact -> (-2f / 3f).dp
                                else -> 0.dp
                            }
                            QueueText(
                                page.title,
                                Modifier.weight(1f).offset(y = titleOffset).semantics { heading() },
                                style = PressTheme.typography.title,
                            )
                        }
                    }
                    if (page.style == PaperSheetStyle.Filters) {
                        Column(Modifier.fillMaxWidth().weight(1f, fill = false)
                            .padding(horizontal = bodyMargin).sheetBodyEntrance(state)) {
                            key(page) { CompositionLocalProvider(LocalSheetMotion provides state) { page.body() } }
                        }
                    } else Column(
                        Modifier.fillMaxWidth().weight(1f, fill = fullPage).nestedScroll(bodyDrag)
                            .verticalScroll(scroll, enabled = !state.closing)
                            .padding(start = bodyMargin, end = bodyMargin,
                                top = when {
                                    fullPage -> 0.dp
                                    compact -> 1.dp
                                    page.footer != null -> 6.dp
                                    else -> 10.dp
                                },
                                bottom = if (fullPage) spacing.s6 else if (page.footer != null) 18.dp else spacing.s4)
                            .sheetBodyEntrance(state),
                    ) {
                        key(page) {
                            CompositionLocalProvider(LocalSheetMotion provides state, LocalSheetScroll provides scroll) {
                                page.body()
                            }
                        }
                    }
                    if (!fullPage) page.footer?.invoke()
                }
                if (fullPage && page.footer != null) {
                    Box(Modifier.align(Alignment.BottomCenter).sheetBodyEntrance(state)) { page.footer.invoke() }
                }
            }
        }
    }
}

internal val LocalSheetMotion = compositionLocalOf<PaperSheetState?> { null }
internal val LocalSheetScroll = compositionLocalOf<ScrollState?> { null }

private fun Modifier.sheetBodyEntrance(state: PaperSheetState): Modifier = if (!state.replacing) this else graphicsLayer {
    val elapsed = state.contentMillis
    val spring = entranceSpring(elapsed)
    alpha = PaperFade.transform((elapsed / 220f).coerceAtMost(1f))
    val fullPage = state.page?.style == PaperSheetStyle.SettingsPage
    translationX = if (fullPage) 18.dp.toPx() * (1f - spring) else 0f
    translationY = if (fullPage) 0f else 10.dp.toPx() * (1f - spring)
    scaleX = if (fullPage) 1f else 0.985f + 0.015f * spring
    scaleY = scaleX
}

@Composable
internal fun Modifier.paperSheetItem(order: Int): Modifier {
    val state = LocalSheetMotion.current ?: return this
    if (state.replacing || order > 7) return this
    return graphicsLayer {
        val elapsed = (state.contentMillis - 70 - order * 45).coerceAtLeast(0)
        alpha = PaperFade.transform((elapsed / 240f).coerceAtMost(1f))
        translationY = 14.dp.toPx() * (1f - entranceSpring(elapsed))
    }
}

private fun Modifier.sheetHeaderDrag(state: PaperSheetState): Modifier = pointerInput(state) {
    val slop = 6.dp.toPx()
    val density = density
    val samples = ArrayDeque<SheetDragSample>()
    awaitEachGesture {
        val down = awaitFirstDown()
        samples.clear()
        samples.addLast(SheetDragSample(down.uptimeMillis, 0f))
        var displacement = Offset.Zero
        var dragging = false
        try {
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (change.isConsumed) break
                if (!change.pressed) {
                    if (dragging) {
                        val first = samples.first()
                        val last = samples.last()
                        val elapsed = last.time - first.time
                        val velocity = if (elapsed > 0L && change.uptimeMillis - last.time <= 80L) {
                            (last.y - first.y) * 1_000f / elapsed
                        } else 0f
                        state.release(velocity, density)
                        change.consume()
                    }
                    break
                }
                val delta = change.positionChange()
                displacement += delta
                for (sample in change.historical) {
                    val y = displacement.y + sample.position.y - change.position.y
                    samples.addLast(SheetDragSample(sample.uptimeMillis, y))
                }
                samples.addLast(SheetDragSample(change.uptimeMillis, displacement.y))
                while (change.uptimeMillis - samples.first().time > 100L) samples.removeFirst()
                if (!dragging) {
                    if (hypot(displacement.x, displacement.y) < slop) continue
                    if (abs(displacement.y) < abs(displacement.x) || !state.beginDrag()) break
                    dragging = true
                } else {
                    state.drag(delta.y, density)
                }
                change.consume()
            }
        } finally {
            if (dragging) state.release(0f, density, cancelled = true)
        }
    }
}

private data class SheetDragSample(val time: Long, val y: Float)
