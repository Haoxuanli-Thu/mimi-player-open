package app.mimi.player.ui.shell

import android.graphics.Typeface
import android.os.Trace
import app.mimi.player.BuildConfig
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import app.mimi.player.core.Work
import kotlinx.coroutines.CancellationException
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import app.mimi.player.core.MimiCore
import app.mimi.player.field.render.*
import app.mimi.player.field.ui.FieldPlay
import app.mimi.player.ui.player.*
import app.mimi.player.ui.press.PressHaptic
import app.mimi.player.ui.press.rememberPressHaptics
import app.mimi.player.ui.press.PressPrint
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.renderSleevePrint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val CASE_PARKED_ID = Long.MIN_VALUE + 1
internal val LocalCaseFlight = staticCompositionLocalOf<CaseFlight?> { null }

internal class CaseTrip(
    val hit: FieldHit,
    val request: FieldPlay,
    val mesh: JewelMesh,
    val play: (FieldPlay) -> Unit,
    val offset: Offset,
    val display: FieldDisplay,
    val handover: Boolean,
    val direct: Boolean,
) {
    var cancelPress: (() -> Unit)? = null
    fun abortPress() {
        cancelPress?.invoke()
        cancelPress = null
    }

    val motion = CaseMotion(direct, delay = if (handover) CaseMotion.HANDOVER_DELAY else 0f)
    val handoff = DiscHandoff(request.projectId, request.trackId)
    var closing by mutableStateOf(false)
    var mounted = false
    var present: (() -> Boolean)? = null
    var seated by mutableStateOf(false)
    var assets: CaseAssets? = null
    var print by mutableStateOf<CasePrint?>(null)
    // Publish one generation for the draw and layer readers, never recompose on a spring tick.
    var generation by mutableIntStateOf(0)
    private var elapsed = 0.0

    fun tick(dt: Float, ready: Boolean, retiring: Boolean): Boolean {
        val play = motion.advance(dt, discReady = ready)
        elapsed += dt
        generation++
        if (!retiring && BuildConfig.BUILD_TYPE == "qa" && Trace.isEnabled()) {
            Trace.setCounter("mimi:box:ms", (elapsed * 1000).toLong())
            Trace.setCounter("mimi:box:ready", if (ready) 1L else 0L)
            Trace.setCounter("mimi:box:lift", (motion.lift * 1000).toLong())
            Trace.setCounter("mimi:box:turn", (motion.turn * 1000).toLong())
            Trace.setCounter("mimi:box:shift", (motion.shift * 1000).toLong())
            Trace.setCounter("mimi:box:lid", (motion.lid * 1000).toLong())
            Trace.setCounter("mimi:box:flight", (motion.flight * 1000).toLong())
        }
        return play
    }

    val playerAlpha get() = observe().reveal
    val retreat get() = observe().retreat
    fun observe(): CaseMotion {
        generation
        return motion
    }
    fun close(retiring: Boolean) {
        abortPress()
        motion.reverse(retiring)
        handoff.inFlight = true
        closing = true
    }
}

/** Owned by a single library/permission epoch. No cover or queued tap survives a room change. */
internal class CaseFlight(val session: FieldSession, val navigator: Navigator, val core: MimiCore) {
    var trip by mutableStateOf<CaseTrip?>(null)
        private set
    var returning by mutableStateOf<CaseTrip?>(null)
        private set
    var selection by mutableStateOf<FieldPlay?>(null)
    var prepared by mutableStateOf<CaseAssets?>(null)
    var jacket by mutableStateOf<Pair<FieldPlay, CasePrint>?>(null)
    val retreat get() = maxOf(trip?.retreat ?: 0f, returning?.retreat ?: 0f).coerceIn(0f, 1f)

    fun launch(display: FieldDisplay, point: Offset, request: FieldPlay, play: (FieldPlay) -> Unit) {
        if (!request.fromSleeve) return play(request)
        val position = display.catalog.find(request.projectId, request.trackId) ?: return play(request)
        val hit = FieldHit(position.lane, position.row)
        val camera = session.renderer.caseCamera(hit, point.x, point.y) ?: return play(request)
        val previous = trip
        if (previous != null) {
            if (previous.hit == hit || previous.motion.flying) return
            CaseTrace.handover()
            previous.close(true)
            if (previous.mounted) {
                previous.mounted = false
                navigator.popFieldPlayer()
            }
            if (previous.assets != null) returning = previous
        }
        val now = core.playback.state.value
        val direct = now.workId == request.projectId && now.trackId == request.trackId && now.playRequested
        selection = request
        trip = CaseTrip(hit, request, JewelMesh(camera), play, point, display, previous != null, direct).also {
            if (now.workId != request.projectId || now.trackId != request.trackId) {
                it.cancelPress = core.playback.pressTrack(request.projectId, request.trackId)
            }
        }
        CaseTrace.opened(previous != null)
    }

    fun tap(point: Offset, size: Offset) {
        val current = trip ?: return
        if (current.motion.flying) return
        val scale = 1f - CaseMaterial.RETREAT * retreat
        val local = point - current.offset
        val pivot = (size - current.offset * 2f) / 2f
        val field = pivot + (local - pivot) / scale
        val hit = session.renderer.pick(field.x, field.y) ?: return
        if (hit.annotation || hit == current.hit) return
        val track = current.display.catalog.lanes.getOrNull(hit.lane)?.tracks?.getOrNull(hit.row) ?: return
        launch(current.display, current.offset, FieldPlay(track.projectId, track.item.id, true), current.play)
    }

    fun reverse(): Boolean {
        val journey = trip ?: return false
        if (journey.closing) return true
        val now = core.playback.state.value
        if (!journey.handoff.inFlight && (!journey.handoff.measured || !journey.handoff.visible ||
            now.workId != journey.request.projectId || now.trackId != journey.request.trackId)) {
            journey.abortPress()
            trip = null
            return false
        }
        CaseTrace.closing()
        journey.close(false)
        return true
    }

    fun finish(journey: CaseTrip) {
        journey.abortPress()
        if (returning === journey) returning = null
        if (trip === journey) trip = null
    }
}

@Composable
internal fun CaseHost(core: MimiCore, navigator: Navigator, content: @Composable () -> Unit) {
    val deck = LocalFieldDeck.current ?: return content()
    val flight = remember(deck.session, navigator, deck.epoch, deck.scope) {
        if (deck.session.custom) null else CaseFlight(deck.session, navigator, core)
    }
    if (flight != null) {
        val renderer = deck.session.renderer
        DisposableEffect(flight) {
            navigator.beforePlayerPop = flight::reverse
            onDispose {
                flight.trip?.abortPress()
                navigator.beforePlayerPop = null
                renderer.liftCase(null)
            }
        }
    }
    CompositionLocalProvider(LocalCaseFlight provides flight) {
        Box(Modifier.fillMaxSize()) {
            if (flight != null) PrepareSelected(flight, deck)
            content()
            if (flight == null) return@Box
            val renderer = deck.session.renderer
            val trip = flight.trip
            val old = flight.returning
            val assets = flight.prepared?.takeIf { it.request == trip?.request }
            val ready = trip?.assets ?: assets
            val print = ready?.print ?: flight.jacket?.takeIf { it.first == trip?.request }?.second
            val lifted = trip?.takeIf { print != null && !it.seated }?.hit
            val returning = old?.takeUnless { it.seated }?.hit
            LaunchedEffect(lifted, returning) { renderer.liftCase(lifted, returning) }
            if (old != null) key(old) { RenderCase(flight, old, old.assets?.print, old.assets, retiring = true) }
            if (trip != null) key(trip) { RenderCase(flight, trip, print, ready, retiring = false) }
        }
    }
}

@Composable
private fun RenderCase(owner: CaseFlight, trip: CaseTrip, print: CasePrint?, assets: CaseAssets?, retiring: Boolean) {
    val current by rememberUpdatedState(assets)
    SideEffect { trip.print = print }
    if (assets != null) SideEffect {
        trip.assets = assets
        trip.handoff.seed = assets.model.disc
    }
    val haptics = rememberPressHaptics()
    val handoff = trip.handoff
    val closing = trip.closing
    val nav = owner.navigator
    val stack by nav.state.collectAsState()
    val library = stack.page == trip.display.entry
    val player = stack.top.route is Route.Player
    LaunchedEffect(library, player) {
        if (!library || (!player && trip.mounted && !trip.closing)) owner.finish(trip)
    }
    LaunchedEffect(print, closing) {
        val reduced = (coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f) == 0f
        if (reduced || print == null) {
            if (!reduced && !closing) kotlinx.coroutines.delay(700)
            if (owner.trip === trip && !trip.closing) {
                trip.cancelPress = null
                trip.play(trip.request)
            }
            owner.finish(trip)
            return@LaunchedEffect
        }
        val motion = trip.motion
        var spread = Float.NEGATIVE_INFINITY
        var last = System.nanoTime()
        while (true) {
            val frame = withFrameNanos { it }
            val dt = ((frame - last) / 1e9f).coerceIn(0f, .08f)
            last = frame
            if (dt <= 0f) continue
            val commit = trip.tick(dt, current != null, retiring)
            if (!retiring && kotlin.math.abs(spread - owner.retreat) > .002f) {
                spread = owner.retreat
                owner.session.renderer.retreatCases(spread)
            }
            handoff.spin = motion.spin
            handoff.chrome = motion.chrome.coerceIn(0f, 1f)
            handoff.reveal = motion.reveal.coerceIn(0f, 1f)
            // Keep one apparent disc. The measured player contributes its occluding sleeve at rest.
            handoff.landing = motion.landing
            CaseTrace.frame()
            if (commit && !trip.closing && owner.trip === trip) {
                if (!trip.direct) haptics.perform(PressHaptic.Tick)
                trip.cancelPress = null
                trip.play(trip.request)
                trip.mounted = nav.state.value.top.route is Route.Player
                CaseTrace.latched()
            }
            CaseTrace.revealed(maxOf(handoff.reveal, handoff.chrome))
            if (closing && motion.reveal < .003f && trip.mounted) {
                trip.mounted = false
                nav.popFieldPlayer()
            }
            // GL presents independently of HWUI. Put the instanced sleeve back under the
            // detailed one during the last millimetres of settle, before removing the mesh.
            if (closing && !trip.seated && motion.turn < .02f && motion.lift < .045f) {
                trip.seated = true
            }
            if (motion.settled) {
                if (closing) {
                    if (!retiring) CaseTrace.closed()
                    owner.finish(trip)
                } else {
                    handoff.spin = 1f
                    if (owner.trip === trip && !trip.closing) {
                        if (!trip.mounted && nav.state.value.top == trip.display.entry) {
                            trip.mounted = trip.present?.invoke() == true
                        }
                        trip.present = null
                        if (!trip.mounted) owner.finish(trip) else handoff.inFlight = false
                        CaseTrace.landed()
                    }
                }
                break
            }
        }
    }
    if (handoff.inFlight && !retiring) BackHandler { owner.reverse() }
    if (handoff.inFlight && print != null) {
        val input = if (retiring) Modifier else Modifier.pointerInput(trip) {
            detectTapGestures { owner.tap(it, Offset(size.width.toFloat(), size.height.toFloat())) }
        }
        Canvas(Modifier.fillMaxSize().then(input)) {
            val canvas = drawContext.canvas.nativeCanvas
            val pose = trip.observe()
            if (retiring) trip.mesh.case(canvas, size.width, size.height, pose, print,
                assets?.model?.disc, handoff.angle, handoff.waiting)
            if (!handoff.measured || handoff.landing < 1f || retiring) {
                trip.mesh.contents(canvas, size.width, size.height, pose, print,
                    handoff.artwork ?: assets?.model?.disc, handoff.corners.takeIf { handoff.measured },
                    handoff.sleeveQuad.takeIf { handoff.measured }, handoff.angle, handoff.waiting)
            }
        }
    }
}

/** Keep a single warm set of textures for the currently focused record, never a mesh per row. */
internal data class CaseAssets(val request: FieldPlay, val work: Work, val model: PlayerModel, val print: CasePrint) {
    val queue = PlayerQueueSource(work.tracks)
}

@Composable
private fun PrepareSelected(owner: CaseFlight, deck: FieldDeck) {
    val request = owner.selection ?: return
    val work = deck.snapshot.work(request.projectId) ?: return
    val epoch = deck.epoch
    val colors = PressTheme.colors
    val fonts = PressTheme.resources
    val style = PlayerStyles.current()
    val density = LocalDensity.current.density
    val width = LocalConfiguration.current.screenWidthDp
    val height = LocalConfiguration.current.screenHeightDp
    val title = work.fieldTitle
    LaunchedEffect(owner, request, work.cover, work.title, title, work.tracks, colors, fonts, style, width, height, density) {
        val tint = work.pressingTint().colors(colors.dark)
        val cover = withContext(Dispatchers.IO) {
            try {
                if (work.cover.isBlank()) null else owner.session.cover("$epoch:${work.id}", 768)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
        }
        val model = modelFor(work, work.trackIndex(request.trackId), cover?.asImageBitmap()) ?: return@LaunchedEffect
        val geo = playerStageGeometry(height.toFloat(), width.toFloat())
        val spec = playerDiscSpec(model, work.kind == app.mimi.player.core.Kind.ASMR, colors, tint, geo.discSize, density)
            .withPlayerStyle(model, style, title)
        val print = withContext(Dispatchers.Default) {
            val sleeve = cover ?: renderSleevePrint(PressPrint.forWork(work.id, title, model.catalogNumber),
                PressPrint.firstGlyph(title), 768, colors, tint, fonts?.serif ?: Typeface.SERIF).asAndroidBitmap()
            CasePrint(sleeve, title, tint.tint.toArgb(), dark = colors.dark,
                tracks = work.tracks, trackIndex = model.trackIndex, spineTitle = model.title,
                layout = style.layout.id, serif = fonts?.serif ?: Typeface.SERIF)
        }
        // A cache miss can lift the printed case immediately. Only the latch waits for the disc.
        if (owner.selection == request) owner.jacket = request to print
        val disc = preparePlayerDisc(spec, fonts?.mono600)
        if (owner.selection == request) owner.prepared = CaseAssets(request, work, model.copy(disc = disc), print)
    }
}
