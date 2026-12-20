package app.mimi.player.ui.player

import app.mimi.player.field.scenes.PlayerStrip

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mimi.player.core.Cue
import app.mimi.player.core.MediaCore
import app.mimi.player.core.MimiVideoSurface
import app.mimi.player.core.PlaybackState
import app.mimi.player.ui.press.PressButtonVariant
import app.mimi.player.ui.press.PressDisc
import app.mimi.player.ui.press.PressHaptic
import app.mimi.player.ui.press.PressPaperGrain
import app.mimi.player.ui.press.PressPill
import app.mimi.player.ui.press.PressPrint
import app.mimi.player.ui.press.PressSegmented
import app.mimi.player.ui.press.PressStyledText
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressSleeve
import app.mimi.player.ui.press.PressSurface
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.SleevePrint
import app.mimi.player.ui.press.rememberPressHaptics
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt

enum class HiddenPlayerTab { Cover, Captions, Video }

@Immutable
data class HiddenPlayerModel(
    val track: PlayerModel,
    val captions: List<Cue> = emptyList(),
    val captionStatus: PlayerCaptionStatus = PlayerCaptionStatus.Missing,
    val captionDelayMs: Long = 0L,
    val captionScale: Float = 1f,
    val followCaptions: Boolean = true,
    val captionFocus: Boolean = false,
    val videoAvailable: Boolean = false,
    val captionError: String? = null,
    val playbackStatus: String? = null,
    val playbackError: String? = null,
    val videoFullscreen: Boolean = false,
)

@Immutable
data class HiddenPlayerActions(
    val deck: PlayerActions,
    val onTab: (HiddenPlayerTab) -> Unit,
    val onOptions: () -> Unit,
    val onWorkMenu: () -> Unit,
    val onFullscreenVideo: (() -> Unit)? = null,
    val onGenerateCaptions: (() -> Unit)? = null,
    val onRetryCaptions: (() -> Unit)? = null,
    val onCaptionCopied: (() -> Unit)? = null,
    val onToggleCaptionFocus: (() -> Unit)? = null,
)

/** [videoPane] renders the host-owned playback surface only while the video tab is mounted. */
@Composable
fun HiddenPlayer(
    model: HiddenPlayerModel,
    playback: StateFlow<PlaybackState>,
    tab: HiddenPlayerTab,
    actions: HiddenPlayerActions,
    modifier: Modifier = Modifier,
    covered: Boolean = false,
    windowInsets: WindowInsets = WindowInsets.safeDrawing,
    spectrum: StateFlow<PlayerSpectrumSample?>? = null,
    videoPane: (@Composable (Modifier) -> Unit)? = null,
    media: MediaCore? = null,
    interactive: Boolean = true,
) {
    val colors = PressTheme.colors
    val type = PressTheme.typography
    val spacing = PressTheme.spacing
    val tint = PressTheme.tint
    val viewport = LocalConfiguration.current
    val density = LocalDensity.current.density
    val track = model.track
    val deck = actions.deck
    val reader = if (tab == HiddenPlayerTab.Video && !model.videoAvailable) HiddenPlayerTab.Captions else tab
    val showCover = reader == HiddenPlayerTab.Cover
    val fullscreen = reader == HiddenPlayerTab.Video && model.videoFullscreen
    val clock = remember(track.workId, track.trackId, track.durationMs, playback) {
        PlayerClock(playback.value, track.workId, track.trackId, track.durationMs)
    }
    val caseDisc = LocalDiscHandoff.current
    val fromCase = caseDisc != null
    val stage = remember(track.workId) { PlayerStageState(null, hidden = true) }
    val recordTurn = remember(track.workId) { PlayerRecordTurn() }
    var lastOrdinal by remember(track.workId) { mutableIntStateOf(track.trackIndex) }
    val haptics = rememberPressHaptics()
    val nanos = remember { mutableLongStateOf(0L) }
    val reduced = remember { mutableStateOf(false) }
    val spectrumVisible = interactive && !covered && !model.captionFocus && !fullscreen
    val liveSpectrum = if (media != null && spectrum == null) {
        rememberPlayerSpectrum(media, spectrumVisible, clock.rendering)
    } else null
    val spectrumState = if (spectrumVisible && clock.rendering) spectrum?.collectAsState() ?: liveSpectrum?.sample else null
    val safe = windowInsets.asPaddingValues()
    val focusOpacity = remember { Animatable(1f) }
    var previousFocus by remember(track.workId) { mutableStateOf(model.captionFocus) }

    LaunchedEffect(model.captionFocus) {
        if (previousFocus == model.captionFocus) return@LaunchedEffect
        previousFocus = model.captionFocus
        if ((coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f) == 0f) {
            focusOpacity.snapTo(1f)
        } else {
            focusOpacity.snapTo(.85f)
            focusOpacity.animateTo(1f, tween(175, easing = PressSpring.FadeEasing))
        }
    }

    LaunchedEffect(clock, covered) {
        if (!covered) playback.collect { clock.update(it, SystemClock.elapsedRealtimeNanos()) }
    }
    LaunchedEffect(track.workId, track.trackId, showCover, covered) {
        if (covered || showCover) {
            recordTurn.clear()
        } else if (lastOrdinal != track.trackIndex && (coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f) > 0f) {
            haptics.perform(PressHaptic.Tick)
            recordTurn.start(track.trackIndex - lastOrdinal, stage.angle)
        }
        lastOrdinal = track.trackIndex
    }
    LaunchedEffect(stage, clock, covered, showCover) {
        stage.pause()
        if (covered) return@LaunchedEffect
        reduced.value = (coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f) == 0f
        while (isActive) {
            withFrameNanos {
                val now = SystemClock.elapsedRealtimeNanos()
                clock.tick(now)
                nanos.longValue = now
                stage.onFrame(it, if (fromCase) clock.playRequested else clock.rendering, reduced.value, clock.waiting, caseDisc?.spin ?: 1f)
                recordTurn.advance(it)
            }
        }
    }

    HiddenPlayerPaper(
        modifier.testTag("mimi.player.hidden"),
        if (fullscreen) PaddingValues(0.dp) else safe,
        if (model.captionFocus || fullscreen) 0.dp else spacing.s4,
        showPaper = !fullscreen,
        showCover = showCover,
        contentOpacity = { focusOpacity.value },
    ) {
        if (!model.captionFocus && !fullscreen) {
            Box(Modifier.fillMaxWidth()) {
                PlayerStrip(
                    Modifier.fillMaxWidth().padding(horizontal = spacing.chromeMargin).padding(top = 10.dp), true,
                    { PlayerButton(PlayerIcon.HiddenCollapse, "收起", deck.onClose) },
                    {
                        Column(Modifier.padding(horizontal = spacing.s3), horizontalAlignment = Alignment.CenterHorizontally) {
                            if (!showCover) PressStyledText(track.title, style = type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            PressStyledText(
                                (track.trackIndex + 1).toString() + " / " + track.trackCount + (model.playbackStatus?.let { " · " + it } ?: ""),
                                style = type.time,
                                modifier = Modifier.padding(top = 3.dp),
                                maxLines = 1,
                            )
                        }
                    },
                    { PlayerButton(PlayerIcon.HiddenMore, "作品选项", actions.onWorkMenu) },
                )
                PlayerSpinBubble(stage, Modifier.align(Alignment.TopCenter).offset(y = 18.dp))
            }
            if (!showCover) Row(
                Modifier.fillMaxWidth().padding(start = spacing.margin, top = spacing.s3, end = spacing.s3),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(width = 84.dp, height = 60.dp)) {
                    PressDisc(
                        size = 58.dp,
                        modifier = Modifier.offset(x = 26.dp, y = 1.dp).graphicsLayer {
                            val leaving = recordTurn.leaving
                            val tuck = 1f - recordTurn.reveal
                            translationX = (if (leaving) recordTurn.offsetX else -25f * tuck).dp.toPx()
                            translationY = (if (leaving) recordTurn.offsetY else tuck).dp.toPx()
                            alpha = recordTurn.opacity
                            scaleX = 1f - tuck * (1f - 60f * .94f / 58f)
                            scaleY = scaleX
                        },
                        tint = tint,
                        rotorId = "reader-pressing",
                        rotation = { if (recordTurn.leaving) recordTurn.angle else stage.angle },
                    )
                    SleeveThumbnail(track, Modifier.size(60.dp).graphicsLayer {
                        scaleX = recordTurn.sleeveScale
                        scaleY = scaleX
                    })
                }
                PressStyledText(track.album, type.section, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Clip)
                WorkFavorite(track.favorite, deck.onFavorite)
            }
            val tabs = if (model.videoAvailable) listOf("封面", "双语字幕", "视频") else listOf("封面", "双语字幕")
            PressSegmented(
                options = tabs,
                selectedIndex = reader.ordinal,
                onSelected = { actions.onTab(HiddenPlayerTab.entries[it]) },
                modifier = Modifier.padding(start = spacing.margin, top = spacing.s3),
                selectedFace = PressSurface.SegmentThumbSleeve,
            )
            model.playbackError?.let { error ->
                BasicText(
                    error,
                    Modifier.padding(horizontal = spacing.margin, vertical = 10.dp)
                        .fillMaxWidth().background(colors.paper, RoundedCornerShape(PressTheme.radii.small))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    style = type.meta,
                )
            }
            Spacer(Modifier.height(spacing.s2))
        }

        when (reader) {
            HiddenPlayerTab.Cover -> {
                val palette = remember(colors, tint) {
                    PlayerSceneColors(colors.canvas, colors.paper, colors.sleeve, colors.inset, colors.ink, tint.tint, tint.deep, colors.dark)
                }
                val maximumStage = hiddenStageGeometry(viewport.screenHeightDp.toFloat(), viewport.screenWidthDp.toFloat())
                val record = rememberPlayerDisc(track, hidden = true)
                val preparedCover = rememberPlayerCover(track, (maximumStage.sleeveSize * density).roundToInt(),
                    caseDisc?.seed?.spec?.takeIf { it.workId == track.workId }?.cover)
                val art = remember(preparedCover) { preparedCover?.asAndroidBitmap() }
                val renderer = remember(art, record, palette, density) {
                    PlayerSceneRenderer(palette, density, art, record, causticOpacity = .4f)
                }
                PlayerStage(stage, renderer, clock, deck, density, Modifier.weight(1f))
                PlayerTitles(track) {
                    WorkFavorite(track.favorite, deck.onFavorite, pressTravel = true)
                }
            }
            HiddenPlayerTab.Captions -> PlayerCaptions(
                model.captions, model.captionStatus, model.captionError, clock, model.captionDelayMs, model.captionScale,
                model.followCaptions, covered, deck.onSeek, actions.onGenerateCaptions, actions.onRetryCaptions, actions.onCaptionCopied,
                Modifier.weight(1f).fillMaxWidth(),
                onToggleFocus = actions.onToggleCaptionFocus.takeIf { interactive },
            )
            HiddenPlayerTab.Video -> Column(Modifier.weight(1f).padding(horizontal = if (fullscreen) 0.dp else spacing.margin)) {
                val shape = RoundedCornerShape(PressTheme.radii.sleeve)
                val pane = if (fullscreen) Modifier.fillMaxSize() else {
                    Modifier.padding(top = spacing.s1).fillMaxWidth().aspectRatio(16f / 9f).clip(shape).background(colors.inset)
                }
                val timeline = remember(model.captions) { PlayerCaptionTimeline(model.captions) }
                val cue by remember(timeline, clock, model.captionDelayMs) {
                    derivedStateOf { timeline.activeAt(clock.position - model.captionDelayMs, keepLast = false) }
                }
                Box(pane) {
                    when {
                        covered -> Unit
                        videoPane != null -> videoPane(Modifier.matchParentSize())
                        media != null -> MimiVideoSurface(
                            media, track.workId, track.trackId, captions = model.captions.isNotEmpty(),
                            modifier = Modifier.matchParentSize(),
                        )
                    }
                    if (fullscreen) {
                        HiddenFullscreenControls(
                            clock, track, deck, actions.onFullscreenVideo,
                            model.captions.getOrNull(cue), model.captionScale, safe,
                            { nanos.longValue }, { reduced.value }, enabled = interactive && !covered,
                        )
                    }
                }
                if (!fullscreen) model.captions.getOrNull(cue)?.let { caption ->
                    Column(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        caption.original.takeIf(String::isNotBlank)?.let { BasicText(it, style = type.meta.copy(textAlign = TextAlign.Center)) }
                        BasicText(caption.text, style = type.section.copy(textAlign = TextAlign.Center))
                    }
                }
            }
        }
        if (!model.captionFocus && !fullscreen) {
            Column(Modifier.fillMaxWidth().padding(horizontal = spacing.margin)) {
                PlayerSpectrumStrip(
                    tint.tint, tint.deep, colors.ink, { nanos.longValue }, { clock.spectrum(spectrumState?.value) },
                    { clock.rendering && spectrumVisible }, deck.onEnableSpectrum ?: liveSpectrum?.enable,
                )
                Spacer(Modifier.height(6.dp))
                CaptionMarks(model.captions, model.captionDelayMs, clock)
                PlayerProgress(
                    clock, colors.ink, tint.tint, tint.deep, colors.paper, deck.onSeek,
                    { nanos.longValue }, { reduced.value },
                    minuteTicks = false,
                )
                PlayerTimes(clock, null, Modifier.padding(top = 6.dp), remainingSign = "−")
                HiddenControls(clock, track, deck, actions, reader == HiddenPlayerTab.Video)
            }
        }
    }
}

@Composable
private fun HiddenPlayerPaper(
    modifier: Modifier,
    safe: PaddingValues,
    transportMargin: Dp,
    showPaper: Boolean,
    showCover: Boolean,
    contentOpacity: () -> Float,
    content: @Composable ColumnScope.() -> Unit,
) {
    val paper = PressTheme.colors.canvas
    val tint = PressTheme.tint.tint
    Box(modifier.fillMaxSize().background(if (showPaper) paper else Color.Black)) {
        val look = app.mimi.player.field.scenes.LocalSceneLook.current
        if (showPaper && look != null) app.mimi.player.field.scenes.SceneFinish(look.scene, look.paint, true, Modifier.matchParentSize())
        else if (showPaper) PressPaperGrain(Modifier.matchParentSize().padding(safe))
        if (showCover) {
            // Paper grain is an opaque tile. Tint the whole sheet, including the safe insets.
            Box(Modifier.matchParentSize().background(remember(tint) {
                Brush.verticalGradient(0f to tint.copy(alpha = .22f), .65f to tint.copy(alpha = 0f))
            }))
        }
        Column(
            Modifier.fillMaxSize().graphicsLayer { alpha = contentOpacity() }.padding(
                top = safe.calculateTopPadding(),
                bottom = safe.calculateBottomPadding() + transportMargin,
            ),
            content = content,
        )
    }
}

@Composable
private fun HiddenControls(
    clock: PlayerClock,
    track: PlayerModel,
    deck: PlayerActions,
    actions: HiddenPlayerActions,
    showVideo: Boolean,
) {
    val spacing = PressTheme.spacing
    var sleep by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    var queue by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    Row(
        Modifier.fillMaxWidth().padding(top = spacing.s4),
        horizontalArrangement = Arrangement.spacedBy(spacing.s2, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PressPill("选项", actions.onOptions, small = true) { color, size -> PlayerGlyph(PlayerIcon.Options, color, size) }
        PressPill(
            if (clock.sleepLeft > 0) "定时 " + ((clock.sleepLeft + 59_999L) / 60_000L) else "定时",
            { deck.onSleep(sleep) },
            modifier = Modifier.onGloballyPositioned { sleep = it.boundsInWindow() },
            small = true,
        ) { color, size -> PlayerGlyph(PlayerIcon.HiddenMoon, color, size) }
        PressPill(
            "曲目", { deck.onQueue(queue) },
            modifier = Modifier.testTag("mimi.queue.open").onGloballyPositioned { queue = it.boundsInWindow() },
            small = true,
            responseTraceTag = "mimi:player-to-queue:press",
        ) { color, size -> PlayerGlyph(PlayerIcon.HiddenList, color, size) }
        if (showVideo && actions.onFullscreenVideo != null) {
            PlayerButton(PlayerIcon.Fullscreen, "全屏播放", actions.onFullscreenVideo, modifier = Modifier.width(38.dp))
        }
    }
    PlayerStrip(Modifier.fillMaxWidth().padding(top = spacing.s3), false,
        { PlayerButton(PlayerIcon.HiddenPrevious, "上一曲", deck.onPrevious, PressButtonVariant.Bare, track.canGoPrevious) },
        { PlayerButton(PlayerIcon.Rewind, "后退10秒", { clock.seek(clock.position - 10_000L, deck.onSeek) }, glyphSize = 22.dp) },
        {
            PlayerButton(
                if (clock.playRequested) PlayerIcon.HiddenPause else PlayerIcon.HiddenPlay,
                if (clock.playRequested) "暂停" else "播放",
                deck.onToggle,
                PressButtonVariant.Ink, waiting = clock.waiting,
                glyphSize = 22.dp,
            )
        },
        { PlayerButton(PlayerIcon.Forward, "前进10秒", { clock.seek(clock.position + 10_000L, deck.onSeek) }, glyphSize = 22.dp) },
        { PlayerButton(PlayerIcon.HiddenNext, "下一曲", deck.onNext, PressButtonVariant.Bare, track.canGoNext) },
    )
}

@Composable
private fun SleeveThumbnail(model: PlayerModel, modifier: Modifier) {
    val cover = model.cover
    PressSleeve(modifier) {
        val face = Modifier.fillMaxSize()
        if (cover != null) {
            val publish = LocalPlayerPhotoBounds.current
            val radius = with(LocalDensity.current) { PressTheme.radii.sleeve.toPx() }
            val measured = if (publish == null) face else face.onGloballyPositioned { publish(it.boundsInWindow(), radius) }
            Image(cover, contentDescription = null, modifier = measured, contentScale = ContentScale.Crop)
        } else {
            SleevePrint(
                PressPrint.forWork(model.workId, model.albumTitle, model.catalogNumber),
                PressPrint.firstGlyph(model.albumTitle),
                face,
                PressTheme.tint,
            )
        }
    }
}

@Composable
private fun WorkFavorite(favorite: Boolean, onFavorite: () -> Unit, pressTravel: Boolean = false) {
    PlayerHeart(PlayerIcon.HiddenHeart, favorite, if (favorite) "取消收藏作品" else "收藏作品", onFavorite, pressTravel)
}
