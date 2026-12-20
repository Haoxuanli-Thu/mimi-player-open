package app.mimi.player.ui.player

import app.mimi.player.field.scenes.PlayerStrip

import android.os.SystemClock
import android.os.Trace
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import app.mimi.player.core.PlaybackState
import app.mimi.player.core.RepeatMode
import app.mimi.player.ui.copy.Copy
import app.mimi.player.ui.press.PressButtonVariant
import app.mimi.player.ui.press.PressHaptic
import app.mimi.player.ui.press.PressRoundButton
import app.mimi.player.ui.press.PressStyledText
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.rememberPressHaptics
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Full-screen public deck, shared by the 立体 and 经典 browsing modes. The host retains the album
 * during the optional flight and supplies its own recorded source bounds in window pixels.
 * [collapseOrigin] resolves the retained page's artwork for the requested work in the same coordinates.
 */
@Composable
fun PublicPlayer(
    model: PlayerModel,
    playback: StateFlow<PlaybackState>,
    actions: PlayerActions,
    modifier: Modifier = Modifier,
    flight: PlayerFlightOrigin? = null,
    covered: Boolean = false,
    windowInsets: WindowInsets = WindowInsets.safeDrawing,
    spectrum: StateFlow<PlayerSpectrumSample?>? = null,
    collapseOrigin: ((workId: String) -> PlayerFlightOrigin?)? = null,
) {
    val colors = PressTheme.colors
    val typography = PressTheme.typography
    val tint = PressTheme.tint
    val density = LocalDensity.current.density
    val screen = LocalConfiguration.current
    val clock = remember(model.workId, model.trackId, model.durationMs, playback) {
        PlayerClock(playback.value, model.workId, model.trackId, model.durationMs)
    }
    val caseDisc = LocalDiscHandoff.current
    val fromCase = caseDisc != null
    val stage = remember(flight, model.workId) { PlayerStageState(flight) }
    val collapse = remember(stage) { PlayerCollapse() }
    val recordTurn = remember(stage) { PlayerRecordTurn() }
    val haptics = rememberPressHaptics()
    val paintNanos = remember { mutableLongStateOf(0L) }
    val reduced = remember { mutableStateOf(false) }
    val onFlightStarted by rememberUpdatedState(actions.onFlightStarted)
    val onFlightProgress by rememberUpdatedState(actions.onFlightProgress)
    val onFlightFinished by rememberUpdatedState(actions.onFlightFinished)
    val onCollapseProgress by rememberUpdatedState(actions.onCollapseProgress)
    val onClose by rememberUpdatedState(actions.onClose)
    val reverseOrigin by rememberUpdatedState(collapseOrigin)
    val liveDensity by rememberUpdatedState(density)
    val deckCovered by rememberUpdatedState(covered)
    val spectrumState = spectrum?.collectAsState()
    val sceneColors = remember(colors, tint) {
        PlayerSceneColors(colors.canvas, colors.paper, colors.sleeve, colors.inset, colors.ink, tint.tint, tint.deep, colors.dark)
    }
    val maximumStage = playerStageGeometry(screen.screenHeightDp.toFloat(), screen.screenWidthDp.toFloat())
    val disc = rememberPlayerDisc(model, hidden = false, borrowed = flight?.disc)
    val caseCover = LocalDiscHandoff.current?.seed?.spec?.takeIf { it.workId == model.workId }?.cover
    val printOnSleeve = caseCover == null && model.cover == null && (model.printedSleeve || flight?.coverIsPrint == true || flight?.cover == null)
    val coverSize = if (printOnSleeve) publicSleevePrintSize else maximumStage.sleeveSize
    val preparedCover = rememberPlayerCover(model, (coverSize * density).roundToInt(), flight?.cover ?: caseCover)
    val cover = remember(preparedCover) { preparedCover?.asAndroidBitmap() }
    val flightCover = remember(flight) { cover }
    val renderer = remember(sceneColors, density, cover, disc, printOnSleeve) {
        PlayerSceneRenderer(sceneColors, density, cover, disc, printOnSleeve)
    }
    var rootOrigin by remember(stage) { mutableStateOf(Offset.Zero) }
    val backgroundGradient = remember(colors.canvas, tint.tint) {
        listOf(srgbMix(colors.canvas, tint.tint, .26f), colors.canvas)
    }

    LaunchedEffect(clock, covered) {
        if (!covered) playback.collect { clock.update(it, SystemClock.elapsedRealtimeNanos()) }
    }
    LaunchedEffect(stage, clock, covered) {
        stage.pause()
        if (covered) return@LaunchedEffect
        reduced.value = (coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f) == 0f
        val scope = currentCoroutineContext()
        while (scope.isActive) {
            withFrameNanos { frame ->
                val time = SystemClock.elapsedRealtimeNanos()
                clock.tick(time)
                paintNanos.longValue = time
                if (collapse.artwork != null) {
                    if (collapse.settling) {
                        val finished = collapse.advance(frame)
                        onCollapseProgress?.invoke(collapse.progress.coerceIn(0f, 1f))
                        if (finished && collapse.committed) {
                            haptics.perform(PressHaptic.Confirm)
                            onClose()
                        }
                    }
                    return@withFrameNanos
                }
                val finished = stage.onFrame(frame, if (fromCase) clock.playRequested else clock.rendering, reduced.value, clock.waiting, caseDisc?.spin ?: 1f)
                recordTurn.advance(frame)
                if (stage.flying && stage.hasStartedFlight) {
                    val progress = stage.coverProgress
                    if (progress > 0f && !stage.flightMotionMarked) {
                        stage.flightMotionMarked = true
                        markPlayerFlight("mimi:album-to-player:motion")
                    }
                    if (stage.leaveSource()) onFlightStarted()
                    onFlightProgress?.invoke(progress)
                }
                if (finished) {
                    onFlightFinished()
                }
                if (stage.hasStartedFlight && !stage.flying && !stage.revealingDisc && !stage.flightEndMarked) {
                    stage.flightEndMarked = true
                    markPlayerFlight("mimi:album-to-player:end")
                }
            }
        }
    }

    val area = windowInsets.asPaddingValues()
    val topInset = area.calculateTopPadding()
    val bottomInset = area.calculateBottomPadding()
    val spacing = PressTheme.spacing
    val contentHeight = screen.screenHeightDp.dp - topInset - bottomInset
    val transportGap = (contentHeight * .026f).coerceIn(spacing.s4, spacing.s6)
    fun changeTrack(direction: Int) {
        if (direction > 0 && !model.canGoNext && clock.repeat != RepeatMode.ALL) return
        if (!stage.flying && collapse.artwork == null && !reduced.value) {
            haptics.perform(PressHaptic.Tick)
            recordTurn.start(direction, stage.angle, disc)
        }
        if (direction > 0) actions.onNext() else actions.onPrevious()
    }
    val drag = if (actions.onCollapseProgress != null) {
        Modifier.collapsePlayer(
            collapse,
            canStart = { !stage.flying && !deckCovered && stage.stageBounds.width > 0f },
            reduced = { reduced.value || fromCase },
            snapshot = {
                val sleeve = stage.sleeveBounds(liveDensity).translate(Offset(stage.sleeveOffset * liveDensity, 0f))
                val rear = stage.discBounds(liveDensity)
                val target = reverseOrigin?.invoke(model.workId)
                recordTurn.clear()
                stage.flattenForCollapse()
                PlayerCollapseArtwork(sleeve, rear, stage.angle, target)
            },
            onProgress = { onCollapseProgress?.invoke(it) },
            onClose = { onClose() },
        )
    } else Modifier
    Box(
        modifier.fillMaxSize().clipToBounds().testTag("mimi.player.public").then(drag).onGloballyPositioned {
            rootOrigin = it.positionInWindow()
            stage.hasLaidOut = true
        },
    ) {
        PlayerDeckSurface(
            topInset = topInset,
            bottomInset = bottomInset,
            bottomSpacing = spacing.s5,
            gradientColors = backgroundGradient,
            opacity = { stage.coverProgress.coerceIn(0f, 1f) * (1f - collapse.progress.coerceIn(0f, 1f)) },
            top = {
                PlayerStrip(
                    Modifier.fillMaxWidth().padding(horizontal = spacing.chromeMargin).padding(top = 10.dp), true,
                    { PlayerButton(PlayerIcon.Collapse, Copy.Player.collapse, actions.onClose) },
                    {
                        PressStyledText(
                            Copy.Player.trackIndex((model.trackIndex + 1).toString(), model.trackCount.toString()),
                            style = typography.meta.copy(color = colors.sec),
                            maxLines = 1,
                        )
                    },
                    { PublicQueueButton(actions.onQueue) },
                )
            },
            stage = {
                // The parked deck may be the same size. A new flight still needs
                // its own measured geometry before taking over the album artwork.
                key(stage) {
                    PlayerStage(
                        stage, renderer, clock, actions, density,
                        Modifier.fillMaxSize().padding(top = spacing.s2),
                        publicSwipe = true,
                        motionReduced = { reduced.value },
                        allowCollapse = actions.onCollapseProgress != null,
                        collapsing = { collapse.artwork != null },
                        recordTurn = recordTurn,
                        onTrackTurn = ::changeTrack,
                    )
                }
            },
            bottom = {
                PlayerTitles(model, actions.onAlbum) {
                    PressRoundButton(
                        onClick = actions.onFavorite,
                        variant = PressButtonVariant.Bare,
                        selected = model.favorite,
                        contentDescription = if (model.favorite) Copy.Player.unfavorite else Copy.Player.favorite,
                    ) { _, size ->
                        PlayerGlyph(PlayerIcon.Heart, if (model.favorite) tint.tint else colors.sec, size, filled = model.favorite)
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = spacing.margin).padding(top = spacing.s2)) {
                    PlayerSpectrumStrip(
                        tint.tint, tint.deep, colors.ink, { paintNanos.longValue }, { clock.spectrum(spectrumState?.value) },
                        { clock.rendering }, actions.onEnableSpectrum,
                    )
                    Spacer(Modifier.height(6.dp))
                    PlayerProgress(
                        clock, colors.ink, tint.tint, tint.deep, colors.paper, actions.onSeek,
                        { paintNanos.longValue }, { reduced.value },
                    )
                    PlayerTimes(clock, model.nextTitle, Modifier.padding(top = 6.dp))
                    Spacer(Modifier.height(transportGap))
                    PublicTransport(clock, model, actions, ::changeTrack)
                }
            },
        )
        if (flight != null || actions.onCollapseProgress != null) {
            Canvas(Modifier.matchParentSize()) {
                val reverse = collapse.artwork
                if (!stage.flying && reverse == null) return@Canvas
                val geometry = stage.geometry ?: return@Canvas
                renderer.stage(geometry)
                if (reverse != null) {
                    drawIntoCanvas { renderer.drawCollapse(it.nativeCanvas, reverse, collapse.progress, rootOrigin) }
                    return@Canvas
                }
                if (flight == null) return@Canvas
                val coverTarget = stage.sleeveBounds(density)
                val discTarget = stage.discBounds(density)
                if (coverTarget.width <= 0) return@Canvas
                drawIntoCanvas { canvas ->
                    val native = canvas.nativeCanvas
                    flight.discBoundsPx?.let {
                        val bounds = flightBounds(it, discTarget, stage.discProgress, rootOrigin)
                        renderer.drawFlatDisc(native, bounds, stage.angle, flight.disc)
                    }
                    renderer.drawFlatCover(
                        native,
                        flightBounds(flight.coverBoundsPx, coverTarget, stage.coverProgress, rootOrigin),
                        coverTarget.width,
                        flightCover,
                    )
                }
            }
        }
        PlayerSpinBubble(stage, Modifier.align(Alignment.TopCenter).offset(y = topInset + 18.dp))
    }
}

private fun markPlayerFlight(name: String) {
    if (Trace.isEnabled()) {
        Trace.beginSection(name)
        Trace.endSection()
    }
}

@Composable
internal fun PlayerStage(
    state: PlayerStageState,
    renderer: PlayerSceneRenderer,
    clock: PlayerClock,
    actions: PlayerActions,
    density: Float,
    modifier: Modifier = Modifier,
    publicSwipe: Boolean = false,
    motionReduced: () -> Boolean = { false },
    allowCollapse: Boolean = false,
    collapsing: () -> Boolean = { false },
    recordTurn: PlayerRecordTurn? = null,
    onTrackTurn: (Int) -> Unit = {},
) {
    val handoff = LocalDiscHandoff.current
    androidx.compose.runtime.DisposableEffect(handoff) {
        handoff?.visible = true
        onDispose { handoff?.visible = false }
    }
    val fade = rememberDiscFade(renderer.discArtwork)
    val liveActions by rememberUpdatedState(actions)
    val reduceMotion by rememberUpdatedState(motionReduced)
    val isCollapsing by rememberUpdatedState(collapsing)
    val turnTrack by rememberUpdatedState(onTrackTurn)
    val haptics = rememberPressHaptics()
    val photoBounds = LocalPlayerPhotoBounds.current
    val capturePose = LocalPlayerCoverPose.current
    Box(
        modifier.fillMaxWidth()
            .onSizeChanged { state.rememberGeometry(it.height, it.width, density) }
            .onGloballyPositioned {
                val at = it.positionInWindow()
                state.stageBounds = Rect(at, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat()))
            },
    ) {
        // Only hits on the sleeve or the exposed part of the disc claim the pointer.
        Canvas(
            Modifier.fillMaxSize().pointerInput(state, clock, density, publicSwipe, allowCollapse) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (state.flying || isCollapsing()) return@awaitEachGesture
                    val point = down.position + state.stageBounds.topLeft
                    val sleeve = state.sleeveBounds(density).translate(Offset(state.sleeveOffset * density, 0f))
                    val disc = state.discBounds(density)
                    val inSleeve = sleeve.contains(point)
                    val spin = !inSleeve && recordTurn?.active != true && clock.duration > 0 && (point - disc.center).getDistance() < disc.width * .49f
                    if (!inSleeve && !spin) return@awaitEachGesture
                    if (spin) state.beginSpin(point - disc.center, clock.position)
                    val velocity = if (inSleeve && publicSwipe) VelocityTracker() else null
                    velocity?.addPosition(down.uptimeMillis, down.position)
                    val sleeveOrigin = if (velocity != null) state.holdSleeve() else 0f
                    var choseAxis = false
                    var swipe = false
                    var moved = false
                    var target = clock.position.toDouble()
                    var movement = Offset.Zero
                    var released = false
                    if (spin || !allowCollapse) down.consume()
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            val delta = (change.position - down.position) / density
                            movement = delta
                            if (allowCollapse && !spin && !choseAxis && delta.y >= 8f && delta.y > abs(delta.x)) break
                            if (change.pressed) velocity?.addPosition(change.uptimeMillis, change.position)
                            if (velocity != null && !choseAxis && delta.getDistance() >= 8f) {
                                choseAxis = true
                                swipe = abs(delta.x) > abs(delta.y)
                                if (!swipe) state.releaseSleeve(0f)
                            }
                            if (swipe && !reduceMotion()) state.dragSleeve(sleeveOrigin, delta.x)
                            if (delta.getDistance() > 4f) moved = true
                            if (moved) {
                                if (spin) {
                                    val radial = change.position + state.stageBounds.topLeft - disc.center
                                    if (radial.getDistance() >= 16f * density) {
                                        val before = (target / 10_000).toLong()
                                        val startedAtEdge = state.spinAtEdge
                                        target = state.spin(radial, target, clock.duration)
                                        if (!startedAtEdge && state.spinAtEdge) haptics.perform(PressHaptic.Edge)
                                        if (before != (target / 10_000).toLong()) haptics.perform(PressHaptic.Tick)
                                        clock.dragFromDisc(target.toLong())
                                    }
                                } else state.tilt(delta)
                            }
                            if (spin || !allowCollapse || choseAxis) change.consume()
                            if (!change.pressed) {
                                released = true
                                break
                            }
                        }
                    } finally {
                        if (spin) {
                            state.releaseSpin()
                            if (moved && released) clock.finishSeek(liveActions.onSeek)
                            else if (moved) clock.cancelSeek()
                        } else {
                            state.settleTilt(tapped = released && !moved)
                            if (velocity != null && (!choseAxis || swipe)) {
                                val outgoing = if (swipe && released) velocity.calculateVelocity().x / density else 0f
                                state.releaseSleeve(outgoing)
                            }
                            if (released && swipe && abs(movement.x) > 60f) {
                                turnTrack(if (movement.x < 0) 1 else -1)
                            }
                        }
                    }
                }
            },
        ) {
            if (state.flying || isCollapsing()) return@Canvas
            val geometry = state.geometry ?: return@Canvas
            renderer.stage(geometry)
            drawIntoCanvas {
                renderer.draw(
                    it.nativeCanvas, capturePose?.pitch ?: state.pitch, capturePose?.yaw ?: state.yaw, capturePose?.land ?: state.land, state.angle,
                    revealProgress = state.revealProgress, revealAlpha = state.revealAlpha,
                    sleeveOffset = state.sleeveOffset,
                    recordTurn = recordTurn,
                    waitAngle = state.waitAngle, fade = fade,
                    handoff = handoff, stageOrigin = state.stageBounds.topLeft,
                    onPhotoBounds = photoBounds?.let { publish ->
                        { rect -> publish(rect.translate(state.stageBounds.topLeft), 0f) }
                    },
                )
            }
        }
    }
}

internal fun trackCountLabel(model: PlayerModel): String =
    (model.trackIndex + 1).toString().padStart(2, '0') + " / " + model.trackCount.toString().padStart(2, '0')

@Composable
internal fun PlayerTimes(
    clock: PlayerClock,
    next: String?,
    modifier: Modifier = Modifier,
    remainingSign: String = "-",
    timeColor: Color = PressTheme.colors.sec,
) {
    val time = PressTheme.typography.time.copy(color = timeColor)
    val elapsed by remember(clock) { derivedStateOf { clock.position / 1000L } }
    val remaining by remember(clock) { derivedStateOf { (clock.duration - clock.position).coerceAtLeast(0L) / 1000L } }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        PressStyledText(
            clockMinutes(elapsed * 1000L),
            modifier = Modifier.widthIn(min = 44.dp).alignByBaseline(),
            style = time,
            maxLines = 1,
        )
        if (next == null) {
            Spacer(Modifier.weight(1f))
        } else {
            Box(
                Modifier.weight(1f).alignByBaseline().padding(horizontal = PressTheme.spacing.s3),
                contentAlignment = Alignment.Center,
            ) {
                PressStyledText(
                    Copy.Player.upNext(next),
                    style = PressTheme.typography.meta.copy(color = PressTheme.colors.sec),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(Modifier.widthIn(min = 44.dp).alignByBaseline(), contentAlignment = Alignment.CenterEnd) {
            PressStyledText(
                if (clock.duration > 0) remainingSign + clockMinutes(remaining * 1000L) else "",
                style = time,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PublicTransport(clock: PlayerClock, model: PlayerModel, actions: PlayerActions, changeTrack: (Int) -> Unit) {
    val colors = PressTheme.colors
    val repeatName = when (clock.repeat) {
        RepeatMode.OFF -> "顺序播放"
        RepeatMode.ONE -> "单曲循环"
        RepeatMode.ALL -> "列表循环"
    }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    PlayerStrip(Modifier.fillMaxWidth(), false,
        {
            PressRoundButton(
                onClick = actions.onRepeat,
                selected = clock.repeat != RepeatMode.OFF,
                contentDescription = Copy.Player.repeatNamed(repeatName),
            ) { color, size ->
                Box(contentAlignment = Alignment.Center) {
                    PlayerGlyph(PlayerIcon.Repeat, color, size)
                    if (clock.repeat == RepeatMode.ONE) BasicText("1", Modifier.align(Alignment.BottomEnd).offset(x = 4.dp, y = 1.dp), style = PressTheme.typography.label.copy(color = color))
                }
            }
        },
        { PlayerButton(PlayerIcon.Previous, Copy.Player.previous, { changeTrack(-1) }, PressButtonVariant.Bare) },
        {
            PlayerButton(
                if (clock.playRequested) PlayerIcon.Pause else PlayerIcon.Play,
                if (clock.playRequested) Copy.Player.pause else Copy.Player.play,
                actions.onToggle,
                PressButtonVariant.Ink, waiting = clock.waiting,
            )
        },
        { PlayerButton(PlayerIcon.Next, Copy.Player.next, { changeTrack(1) }, PressButtonVariant.Bare, model.canGoNext || clock.repeat == RepeatMode.ALL) },
        {
            PressRoundButton(
                onClick = { actions.onSleep(anchor) },
                modifier = Modifier.onGloballyPositioned { anchor = it.boundsInWindow() },
                contentDescription = Copy.Player.sleep,
            ) { color, size ->
                SleepIndicator(clock, color, size, colors.ink)
            }
        },
    )
}

private val sleepRingEasing = CubicBezierEasing(.25f, .1f, .25f, 1f)

@Composable
private fun SleepIndicator(clock: PlayerClock, color: Color, iconSize: Dp, ink: Color) {
    val left = clock.sleepLeft
    val active = left > 0L
    var visible by remember { mutableStateOf(active) }
    if (!active && !visible) {
        PlayerGlyph(PlayerIcon.Moon, color, iconSize)
        return
    }

    val opacity = remember { Animatable(0f) }
    val sweep = remember { Animatable(0f) }
    val fraction = if (active) (left.toFloat() / clock.sleepTotal.coerceAtLeast(left)).coerceIn(0f, 1f) else 0f
    LaunchedEffect(active) {
        if (active) visible = true
        opacity.animateTo(if (active) 1f else 0f, tween(160, easing = sleepRingEasing))
        if (!active) visible = false
    }
    LaunchedEffect(fraction) {
        sweep.animateTo(fraction, tween(600, easing = LinearEasing))
    }
    Box(Modifier.requiredSize(50.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val diameter = size.minDimension
            val scale = diameter / 48f
            val stroke = 2.2f * scale
            val inset = (24f - 21.4f) * scale
            val area = Size(diameter - inset * 2f, diameter - inset * 2f)
            val start = Offset(inset, inset)
            val alpha = opacity.value
            drawArc(ink.copy(alpha = .14f * alpha), -90f, 360f, false, topLeft = start, size = area, style = Stroke(stroke))
            drawArc(ink.copy(alpha = alpha), -90f, 360f * sweep.value, false, topLeft = start, size = area, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        if (active) {
            BasicText(Copy.Player.sleepMinutes(((left + 59_999L) / 60_000L).toString()), style = PressTheme.typography.label.copy(color = color))
        } else {
            PlayerGlyph(PlayerIcon.Moon, color, iconSize)
        }
    }
}

@Composable
internal fun PlayerButton(
    icon: PlayerIcon,
    description: String,
    onClick: () -> Unit,
    variant: PressButtonVariant = PressButtonVariant.Paper,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    glyphSize: Dp? = null,
    waiting: Boolean = false,
) = PressRoundButton(
    onClick = onClick,
    modifier = modifier,
    variant = variant,
    enabled = enabled,
    contentDescription = description,
) { color, size ->
    Box(contentAlignment = Alignment.Center) {
        PlayerGlyph(icon, color, glyphSize ?: size)
        if (waiting) Canvas(Modifier.requiredSize(36.dp)) {
            drawArc(color, -100f, 260f, false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

@Composable
private fun PublicQueueButton(onClick: (Rect) -> Unit) {
    var anchor by remember { mutableStateOf(Rect.Zero) }
    PressRoundButton(
        onClick = { onClick(anchor) },
        modifier = Modifier.testTag("mimi.queue.open").onGloballyPositioned { anchor = it.boundsInWindow() },
        contentDescription = Copy.Player.queueAndMore,
        responseTraceTag = "mimi:player-to-queue:press",
    ) { color, size -> PlayerGlyph(PlayerIcon.Queue, color, size) }
}
