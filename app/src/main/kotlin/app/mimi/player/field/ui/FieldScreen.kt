package app.mimi.player.field.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import app.mimi.player.field.render.FieldRenderer
import app.mimi.player.field.render.FieldScene
import app.mimi.player.field.render.FieldSurfaceView
import app.mimi.player.ui.press.PressHaptic
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressTint
import app.mimi.player.ui.press.rememberPressHaptics

/**
 * Fill the viewport behind the owning route's page head and tab bar. Both edge coordinates are
 * relative to this viewport in physical pixels. Covered and search-parked fields retain their
 * surface and camera. [active] is false while the owning route is searching.
 * With [sharedSurface], the host owns the surface and activates [preparedScene] after prewarming.
 * Only the [presented] route reads its live pose and sends drawing or gesture commands.
 */
@Composable
fun FieldScreen(
    renderer: FieldRenderer,
    memory: FieldMemory,
    catalog: FieldCatalog,
    now: FieldNow,
    dark: Boolean,
    headBottomPx: Float?,
    chromeTopPx: Float?,
    onPlay: (FieldPlay) -> Unit,
    onOpen: (FieldOpen) -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    covered: Boolean = false,
    inputEnabled: Boolean = active && !covered,
    reducedMotion: Boolean = false,
    instant: Boolean = false,
    sharedSurface: Boolean = false,
    presented: Boolean = true,
    stagePose: FieldStagePose? = null,
    preparedScene: FieldScene? = null,
    replaySteps: FieldReplaySteps? = null,
    animateHudEntry: Boolean = !sharedSurface,
    caseFocus: () -> Float = { 0f },
    onRestingSelection: ((String, String) -> Unit)? = null,
) {
    if (catalog.isEmpty) return
    val currentNow by rememberUpdatedState(now)
    val play by rememberUpdatedState(onPlay)
    val haptics by rememberUpdatedState(rememberPressHaptics())
    val ownsScene by rememberUpdatedState(!sharedSurface || presented)
    val motion = remember(renderer) { RendererMotion(renderer) { ownsScene } }
    val readOverlay = remember(renderer) { renderer::readOverlay }
    val prepared = preparedScene?.takeIf { it.key == catalog.key }?.selection
    val selection = remember(renderer, catalog, memory, prepared) { mutableStateOf<Position?>(null) }
    val interaction = remember(renderer, catalog, memory, prepared) {
        FieldInteraction(
            catalog, motion, memory, { currentNow }, { selection.value = it },
            { haptics.perform(if (it == FieldFeedback.Confirm) PressHaptic.Confirm else PressHaptic.Tick) },
            { if (ownsScene) play(it) }, catalog.position(prepared), saveInitial = !sharedSurface,
        )
    }
    val selected = selection.value ?: interaction.selected
    val tint = catalog.lanes[selected.lane].color
    val resting by rememberUpdatedState(onRestingSelection)
    if (onRestingSelection != null) LaunchedEffect(catalog, selected, presented, active) {
        if (presented && active) {
            // Don't decode large covers for the tracks crossed in a fling.
            kotlinx.coroutines.delay(135)
            val track = catalog.lanes[selected.lane].tracks[selected.row]
            resting?.invoke(track.projectId, track.item.id)
        }
    }
    if (!sharedSurface) {
        val scene = remember(catalog, interaction, instant) {
            catalog.scene(interaction.selected, interaction.rememberedRows, instant || interaction.isReturning)
        }
        DisposableEffect(renderer, scene) {
            renderer.refreshTheme(dark)
            renderer.setScene(scene)
            onDispose { renderer.suspendRendering() }
        }
        LaunchedEffect(renderer, scene, covered) { renderer.setCovered(covered) }
        LaunchedEffect(renderer, now) { renderer.setNow(now.projectId, now.trackId, now.playing) }
        LaunchedEffect(renderer, dark) { renderer.refreshTheme(dark) }
        LaunchedEffect(renderer, reducedMotion) { renderer.setReducedMotion(reducedMotion) }
    } else {
        LaunchedEffect(interaction, presented) {
            if (presented) interaction.rememberSelection()
        }
    }

    PressTheme(dark = dark, tint = tint.pressTint()) {
        FieldSearchStage(active, reducedMotion, { if (sharedSurface) presented else renderer.snapshot() != null }, modifier, stagePose) { stage, running ->
            if (!sharedSurface) {
                LaunchedEffect(renderer, interaction, running) {
                    if (running) renderer.resumeRendering() else renderer.suspendRendering()
                }
            }
            val live = running && ownsScene
            val entryProgress: () -> Float = if (animateHudEntry) {
                val entry = remember(interaction) { Animatable(if (reducedMotion) 1f else 0f) }
                LaunchedEffect(entry, live, reducedMotion) {
                    if (reducedMotion) entry.snapTo(1f)
                    else if (live && entry.value < 1f) entry.animateTo(1f, tween(520, easing = PressSpring.FadeEasing))
                }
                remember(entry) { { entry.value } }
            } else {
                { 1f }
            }
            FieldViewport(
                catalog, renderer.overlayMoving, readOverlay, interaction, selected, now, headBottomPx, chromeTopPx,
                inputEnabled && live && !covered, live && !covered, reducedMotion,
                onOpen, renderer::setViewportFrame, stage, entryProgress, paintBackdrop = !sharedSurface,
                stagePose = stagePose, replaySteps = replaySteps, preparedHud = !animateHudEntry, caseFocus = caseFocus,
            ) { surfaceModifier ->
                if (!sharedSurface) AndroidView(factory = { FieldSurfaceView(it, renderer) }, modifier = surfaceModifier)
            }
        }
    }
}

private class RendererMotion(private val renderer: FieldRenderer, private val ownsScene: () -> Boolean) : FieldMotion {
    private val frame = MotionFrame(0f, 0f, 0f)
    private val overlay = FloatArray(2)

    override fun frame(): MotionFrame? = renderer.snapshot()?.let {
        frame.lane = it.lanePosition
        frame.row = it.rowPosition
        frame.overview = it.overviewPosition
        frame.depth = it.overviewDepth
        frame.maxDepth = it.maxOverviewDepth
        frame.depthPerDp = it.overviewDepthPerDp
        frame
    }

    override fun overviewPosition(fallback: Float): Float {
        renderer.readOverlay(overlay)
        return overlay[0]
    }

    override fun pick(x: Float, y: Float): MotionHit? =
        if (ownsScene()) renderer.pick(x, y)?.let { MotionHit(Position(it.lane, it.row), it.annotation) } else null

    private inline fun send(command: FieldRenderer.() -> Unit) {
        if (ownsScene()) renderer.command()
    }

    override fun select(position: Position, ripple: Boolean) = send { select(position.lane, position.row, ripple) }
    override fun pulseSelection() = send { pulseSelection() }
    override fun touch() = send { touch() }
    override fun stopRowVelocity() = send { stopRowVelocity() }
    override fun setLaneTarget(target: Float) = send { setLaneTarget(target) }
    override fun setRowTarget(target: Float) = send { setRowTarget(target) }
    override fun setOverviewTarget(target: Float) = send { setOverviewTarget(target) }
    override fun setLaneDrag(position: Float) = send { setLaneDrag(position) }
    override fun setRowDrag(position: Float) = send { setRowDrag(position) }
    override fun setOverviewDrag(position: Float) = send { setOverviewDrag(position) }
    override fun setOverviewDepthDrag(depth: Float) = send { setOverviewDepthDrag(depth) }
    override fun releaseLane(target: Float, velocity: Float) = send { releaseLane(target, velocity) }
    override fun releaseRow(target: Float, velocity: Float) = send { releaseRow(target, velocity) }
    override fun releaseOverview(target: Float, velocity: Float) = send { releaseOverview(target, velocity) }
    override fun releaseOverviewDepth(target: Float, velocity: Float) = send { releaseOverviewDepth(target, velocity) }
    override fun setRailDragging(dragging: Boolean) = send { setStreaming(dragging) }
}

private fun FieldColor.pressTint() = when (this) {
    FieldColor.Persimmon -> PressTint.Persimmon
    FieldColor.Bottle -> PressTint.Bottle
    FieldColor.Plum -> PressTint.Plum
    FieldColor.Citron -> PressTint.Citron
    FieldColor.Cobalt -> PressTint.Cobalt
}
