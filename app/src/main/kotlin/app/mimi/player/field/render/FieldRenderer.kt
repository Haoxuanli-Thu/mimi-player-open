package app.mimi.player.field.render

import android.content.Context
import android.graphics.PixelFormat
import android.opengl.EGL14.EGL_CONTEXT_LOST
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.Trace
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import app.mimi.player.BuildConfig
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

private const val ROOM_SCENE_CACHE_SIZE = 3
private const val NO_FRAME_TIME = -1L

/** Own this in the field host across navigation. A surface may be installed and removed repeatedly. */
class FieldRenderer(
    context: Context,
    fonts: FieldFonts? = null,
    private val coverSource: FieldCoverSource,
    private val onReady: () -> Unit = {},
    private val onError: (Throwable) -> Unit = {},
) : Closeable {
    private val mainHandler = Handler(context.mainLooper)
    private val picking = FieldPicking()
    private val closed = AtomicBoolean()
    private val generation = AtomicLong()
    private val nextSceneToken = AtomicLong()
    private val sceneSignals = Any()
    @Volatile private var invalidatedThrough = 0L
    private val readyToken = MutableStateFlow(0L)
    private val presentedToken = MutableStateFlow(0L)
    val sceneReady: StateFlow<Long> = readyToken.asStateFlow()
    val presentedScene: StateFlow<Long> = presentedToken.asStateFlow()
    private val inbox = Inbox()
    private val handler = AtomicReference<Handler>()
    private val drainPosted = AtomicBoolean()
    private val presentation = FieldPresentation()
    private val overlay = MutableStateFlow(FieldOverlayPose())
    val overlayPose: StateFlow<FieldOverlayPose> = overlay.asStateFlow()
    private val poseBits = AtomicLong()
    private val movingOverlay = MutableStateFlow(false)
    val overlayMoving: StateFlow<Boolean> = movingOverlay.asStateFlow()
    private val replay = MutableStateFlow<FieldReplayFrame?>(null)
    val replayFrames: StateFlow<FieldReplayFrame?> = replay.asStateFlow()
    private val qa = BuildConfig.BUILD_TYPE == "qa" || BuildConfig.BUILD_TYPE == "releasecheck"
    private lateinit var loop: Loop

    private val drain = Runnable {
        while (inbox.poll()) {
            try {
                val action = inbox.action
                if (action != null) loop.action()
                else loop.move(Move.entries[inbox.kind], inbox.a, inbox.b, inbox.c)
            } catch (error: RuntimeException) {
                loop.fail(error)
            }
        }
        drainPosted.set(false)
        if (inbox.hasPending()) scheduleDrain()
    }
    private val thread = object : HandlerThread("MimiFieldGL", Process.THREAD_PRIORITY_DISPLAY) {
        override fun onLooperPrepared() {
            val ownHandler = Handler(Looper.myLooper()!!)
            loop = Loop(fonts)
            handler.set(ownHandler)
            scheduleDrain()
        }
    }.apply { start() }

    fun setScene(scene: FieldScene) { requestScene(scene, autoPresent = true) }

    /** Build the scene and warm its first view while the current scene stays presented. */
    fun prepareScene(scene: FieldScene): Long = requestScene(scene, autoPresent = false)

    /** Prepare an adjacent scene without changing the live request or either presentation signal. */
    fun prewarmScene(scene: FieldScene) {
        val scope = invalidatedThrough
        send { queueIdleScene(scene, scope) }
    }

    /** The host calls this at its swap boundary. A pending token waits until its first view is ready. */
    fun presentScene(token: Long) = send { armScene(token) }

    /** For same-room tab changes, acknowledge a valid composite while the outgoing field is still visible. */
    fun stageTabScene(token: Long) = send { armScene(token, retainOutgoing = true) }

    /** Start moving both colors after the shell has the matching chrome ready, using its shared clock. */
    fun beginTabBlend(token: Long, motion: FieldTabMotion) = send { startTabBlend(token, motion) }

    /** The host masks the surface before crossing a privacy scope. Its EGL context remains attached. */
    fun invalidateScene() {
        val cutoff = synchronized(sceneSignals) {
            val next = nextSceneToken.incrementAndGet()
            invalidatedThrough = next
            readyToken.value = 0L
            presentedToken.value = 0L
            next
        }
        send { clearScenes(cutoff) }
    }

    private fun requestScene(scene: FieldScene, autoPresent: Boolean): Long {
        val token = nextSceneToken.incrementAndGet()
        val request = SceneRequest(token, scene)
        send { queueScene(request, autoPresent) }
        return token
    }

    private fun signalScene(flow: MutableStateFlow<Long>, token: Long) = synchronized(sceneSignals) {
        if (token > invalidatedThrough) flow.value = token
    }

    fun setNow(project: String?, track: String?, playing: Boolean) = send {
        state.setNow(project, track, playing)
        refresh()
    }

    fun refreshTheme(dark: Boolean) = send {
        if ((palette.dark == 1f) != dark) {
            paletteBefore = palette
            palette = FieldPalette(dark)
            themeStart = if (state.reduced || covered) state.clock - 5 else state.clock
            refresh()
        }
    }

    fun setFonts(fonts: FieldFonts) = send {
        if (faces != fonts) {
            faces = fonts
            gl?.atlases?.setFonts(fonts)
            refresh()
        }
    }

    fun suspendRendering() = send {
        suspended = true
        state.clearDrag()
        park()
    }

    fun resumeRendering() = send {
        if (suspended) {
            suspended = false
            refresh()
        }
    }

    /** Cover and suspension are independent holds. Both must clear before the renderer wakes. */
    fun setCovered(covered: Boolean) = send {
        if (this.covered != covered) {
            this.covered = covered
            if (covered) park() else refresh()
        }
    }

    fun setViewportFrame(top: Float, bottom: Float, overviewDrop: Float) = send(Move.Frame, top, bottom, overviewDrop)

    fun setReducedMotion(reduced: Boolean) = send {
        if (state.reduced != reduced) {
            state.reduced = reduced
            refresh()
        }
    }

    /** Selection changes the sleeve pose and title. Gesture commands drive the independent camera axes. */
    fun select(lane: Int, row: Int, ripple: Boolean = true) = send(Move.Select, lane.toFloat(), row.toFloat(), if (ripple) 1f else 0f)
    fun pulseSelection() = send(Move.Pulse)
    fun setLaneTarget(target: Float) = send(Move.LaneTarget, target)
    fun setRowTarget(target: Float) = send(Move.RowTarget, target)
    fun setOverviewTarget(target: Float) = send(Move.OverviewTarget, target)
    fun setLaneDrag(position: Float) = send(Move.LaneDrag, position)
    fun setLaneDrag(position: Float?) = setLaneDrag(position ?: Float.NaN)
    fun setRowDrag(position: Float) = send(Move.RowDrag, position)
    fun setRowDrag(position: Float?) = setRowDrag(position ?: Float.NaN)
    fun setOverviewDrag(position: Float) = send(Move.OverviewDrag, position)
    fun setOverviewDrag(position: Float?) = setOverviewDrag(position ?: Float.NaN)
    fun releaseLane(target: Float, velocity: Float) = send(Move.LaneRelease, target, velocity)
    fun releaseRow(target: Float, velocity: Float) = send(Move.RowRelease, target, velocity)
    fun releaseOverview(target: Float, velocity: Float) = send(Move.OverviewRelease, target, velocity)

    /** XL overview depth, in world units back from the legacy front edge. */
    fun setOverviewDepthDrag(depth: Float) = send(Move.DepthDrag, depth)
    fun setOverviewDepthDrag(depth: Float?) = setOverviewDepthDrag(depth ?: Float.NaN)
    fun releaseOverviewDepth(target: Float, velocity: Float) = send(Move.DepthRelease, target, velocity)
    fun stopRowVelocity() = send(Move.StopRow)
    fun setStreaming(streaming: Boolean) = send(Move.Rail, if (streaming) 1f else 0f)
    fun touch() = send(Move.Touch)

    fun snapshot(): FieldFrame? = presentation.snapshot()

    internal fun caseCamera(hit: FieldHit, left: Float, top: Float) = picking.caseCamera(hit.lane, hit.row, left, top)

    internal fun retreatCases(amount: Float) = send(Move.RetreatCases, amount)

    internal fun liftCase(hit: FieldHit?, returning: FieldHit? = null) = send {
        retiring = returning
        lifted = hit
        state.neighbours.hero = hit ?: returning
        if (state.neighbours.hero == null) state.neighbours.amount = 0.0
        refresh()
    }

    fun setManualFrameClock(enabled: Boolean) {
        if (qa) send { useManualClock(enabled) }
    }

    /** Offsets may start at zero. The test owns frame cadence, input injection, and pixel capture. */
    suspend fun stepFrame(frameTimeNanos: Long): FieldReplayFrame? {
        if (!qa || closed.get()) return null
        val completion = CompletableDeferred<FieldReplayFrame?>()
        send { completion.complete(stepManualFrame(frameTimeNanos)) }
        return withTimeoutOrNull(5_000L) { completion.await() }
    }

    /** Read [overview, rail] from one presented frame. The caller supplies a reusable two-float array. */
    fun readOverlay(out: FloatArray) {
        val bits = poseBits.get()
        out[0] = Float.fromBits((bits ushr 32).toInt())
        out[1] = Float.fromBits(bits.toInt())
    }

    fun pick(x: Float, y: Float): FieldHit? = picking.pick(x, y)

    internal fun surfaceCreated(surface: Surface, density: Float): Long {
        val id = generation.incrementAndGet()
        synchronized(sceneSignals) { presentedToken.value = 0L }
        send {
            if (generation.get() == id) {
                egl?.detach()
                surfaceId = id
                surfaceWidth = 0
                surfaceHeight = 0
                window = surface
                state.camera.density = density.toDouble()
                refresh()
            }
        }
        return id
    }

    internal fun surfaceChanged(id: Long, width: Int, height: Int) = send {
        if (surfaceId == id) {
            surfaceWidth = width
            surfaceHeight = height
                prelink()
            refresh()
        }
    }

    internal fun surfaceDestroyed(id: Long) {
        if (generation.compareAndSet(id, id + 1)) synchronized(sceneSignals) { presentedToken.value = 0L }
        send {
            if (surfaceId == id) {
                window = null
                egl?.detach()
                park()
                picking.clear()
            }
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            inbox.add(action = { closeLoop() })
            scheduleDrain()
        }
    }

    private fun send(command: Loop.() -> Unit) {
        if (closed.get()) return
        inbox.add(action = command)
        scheduleDrain()
    }

    private fun send(move: Move, a: Float = 0f, b: Float = 0f, c: Float = 0f) {
        if (closed.get()) return
        inbox.add(move.ordinal, a, b, c)
        scheduleDrain()
    }

    private fun scheduleDrain() {
        val ready = handler.get() ?: return
        if (drainPosted.compareAndSet(false, true)) ready.post(drain)
    }

    private enum class Motion(val traceLabel: String) {
        Flip("field-flip"),
        Lane("field-lane-change"),
        Overview("field-overview"),
        Rail("field-rail"),
        OverviewPan("field-overview-pan"),
        Pinch("field-overview-pinch"),
    }

    private enum class Move {
        Frame, RetreatCases, Select, Pulse, LaneTarget, RowTarget, OverviewTarget, LaneDrag, RowDrag,
        OverviewDrag, LaneRelease, RowRelease, OverviewRelease, DepthDrag, DepthRelease, StopRow, Rail, Touch,
    }

    /** FIFO for scene/lifecycle messages and primitive gesture samples. Numeric messages reuse the ring storage. */
    private class Inbox {
        private var kinds = IntArray(256)
        private var numbers = FloatArray(256 * 3)
        private var actions = arrayOfNulls<Loop.() -> Unit>(256)
        private var head = 0
        private var count = 0
        var kind = -1
            private set
        var a = 0f
            private set
        var b = 0f
            private set
        var c = 0f
            private set
        var action: (Loop.() -> Unit)? = null
            private set

        @Synchronized
        fun add(kind: Int = -1, a: Float = 0f, b: Float = 0f, c: Float = 0f, action: (Loop.() -> Unit)? = null) {
            if (count == kinds.size) grow()
            val i = (head + count) and kinds.lastIndex
            kinds[i] = kind
            numbers[i * 3] = a
            numbers[i * 3 + 1] = b
            numbers[i * 3 + 2] = c
            actions[i] = action
            count++
        }

        @Synchronized
        fun poll(): Boolean {
            if (count == 0) {
                action = null
                return false
            }
            kind = kinds[head]
            a = numbers[head * 3]
            b = numbers[head * 3 + 1]
            c = numbers[head * 3 + 2]
            action = actions[head]
            actions[head] = null
            head = (head + 1) and kinds.lastIndex
            count--
            return true
        }

        @Synchronized
        fun hasPending() = count != 0

        private fun grow() {
            val nextKinds = IntArray(count * 2)
            val nextNumbers = FloatArray(count * 6)
            val nextActions = arrayOfNulls<Loop.() -> Unit>(count * 2)
            for (i in 0 until count) {
                val next = (head + i) and kinds.lastIndex
                nextKinds[i] = kinds[next]
                numbers.copyInto(nextNumbers, i * 3, next * 3, next * 3 + 3)
                nextActions[i] = actions[next]
            }
            kinds = nextKinds
            numbers = nextNumbers
            actions = nextActions
            head = 0
        }
    }

    private class SceneRequest(val token: Long, val scene: FieldScene)

    private class IndexedScene(val scene: FieldScene, val layout: FieldLayout, val warmup: FieldWarmup) {
        fun matches(other: FieldScene) = scene.key == other.key && scene.lanes === other.lanes && scene.selection == other.selection
    }

    private class PreparedScene(val request: SceneRequest, val indexed: IndexedScene) {
        var ready = false
        var holdOld = false
    }

    private inner class Loop(var faces: FieldFonts?) : Choreographer.FrameCallback {
        private val choreographer = Choreographer.getInstance()
        private val workers = FieldAtlasWorkers()
        val state = FieldSimulation()
        var egl: FieldEgl? = null
        var gl: FieldGl? = null
        var palette = FieldPalette(false)
        var paletteBefore = palette
        var themeStart = -10.0
        var window: Surface? = null
        var surfaceId = 0L
        var surfaceWidth = 0
        var surfaceHeight = 0
        var covered = false
        var lifted: FieldHit? = null
        var retiring: FieldHit? = null
        var suspended = false
        private var dirty = true
        private var scheduled = false
        private var readyReported = false
        private var failed = false
        private var canRecoverContext = true
        private var manualClock = false
        private var tracedSampling = false
        private var lastManualTick = -1L
        private var lastPresentedTick = -1L
        private var gpuTiming: FieldGpuTiming? = null
        private var checkedGpuTiming = false
        private var lastNs = NO_FRAME_TIME
        private var ambientParity = false
        private var motion: Motion? = null
        private var motionStarted = false
        private var motionNeedsStep = false
        private var motionCookie = 0
        private var pendingScene: SceneRequest? = null
        private var preparedScene: PreparedScene? = null
        private val queuedWarmup = LinkedHashMap<String, FieldScene>(ROOM_SCENE_CACHE_SIZE)
        private val cachedScenes = LinkedHashMap<String, IndexedScene>(ROOM_SCENE_CACHE_SIZE)
        private val artworkWarmup = ArrayDeque<IndexedScene>(ROOM_SCENE_CACHE_SIZE)
        private var indexing: FieldScene? = null
        private var activeSceneToken = 0L
        private var armedToken = 0L
        private var retainOnArm = false
        private var stagedTabToken = 0L
        private var stagedTabPresented = false
        private var tabMotion: FieldTabMotion? = null
        private var tabBlendPresented = false

        fun move(move: Move, a: Float, b: Float, c: Float) {
            val value = a.toDouble()
            when (move) {
                Move.RetreatCases -> state.neighbours.amount = value
                Move.Frame -> {
                    state.camera.setFrame(value, b.toDouble(), c.toDouble(), state.reduced)
                    if (qa && Trace.isEnabled()) {
                        Trace.setCounter("mimi:field:viewport-top-milli-px", (value * 1000).toLong())
                        Trace.setCounter("mimi:field:viewport-bottom-milli-px", (b * 1000).toLong())
                        Trace.setCounter("mimi:field:viewport-drop-milli-px", (c * 1000).toLong())
                    }
                }
                Move.Select -> {
                    val lane = a.toInt()
                    val row = b.toInt()
                    if (state.lane != lane) markMotion(laneMotion())
                    else if (state.row != row) markMotion(Motion.Flip)
                    state.select(lane, row, c != 0f)
                }
                Move.Pulse -> state.pulse()
                Move.LaneTarget -> {
                    if (state.laneGoal != value) markMotion(laneMotion(), startCameraSpring())
                    state.laneGoal = value
                }
                Move.RowTarget -> {
                    if (state.rowGoal != value) markMotion(Motion.Flip, startCameraSpring())
                    state.rowGoal = value
                }
                Move.OverviewTarget -> {
                    if (state.overviewGoal != value) markMotion(Motion.Overview, startCameraSpring())
                    aimOverview(value)
                }
                Move.LaneDrag -> {
                    state.laneDrag = a.isFinite()
                    if (state.laneDrag) {
                        markMotion(laneMotion())
                        state.laneGoal = value
                        state.lanePos.snap(value)
                    } else state.lanePos.velocity = 0.0
                }
                Move.RowDrag -> {
                    state.rowDrag = a.isFinite()
                    if (state.rowDrag) {
                        markMotion(Motion.Flip)
                        state.rowGoal = value
                        state.rowPos.snap(value)
                    } else state.rowPos.velocity = 0.0
                }
                Move.OverviewDrag -> {
                    state.overviewDrag = a.isFinite()
                    if (state.overviewDrag) {
                        markMotion(Motion.Pinch)
                        state.overview.snap(value)
                        state.overviewGoal = clamp(value)
                    } else state.overview.velocity = 0.0
                }
                Move.LaneRelease -> {
                    if (state.laneGoal != value || b != 0f) startCameraSpring()
                    state.laneDrag = false
                    state.laneGoal = value
                    state.lanePos.velocity = b.toDouble()
                }
                Move.RowRelease -> {
                    if (state.rowGoal != value || b != 0f) startCameraSpring()
                    state.rowDrag = false
                    state.rowGoal = value
                    state.rowPos.velocity = b.toDouble()
                }
                Move.OverviewRelease -> {
                    if (state.overviewGoal != value || b != 0f) startCameraSpring()
                    aimOverview(value)
                    state.overview.velocity = b.toDouble()
                }
                Move.DepthDrag -> {
                    state.depthDrag = a.isFinite() && state.expanded
                    if (state.depthDrag) {
                        markMotion(Motion.OverviewPan)
                        state.depthGoal = value.coerceIn(0.0, state.maxOverviewDepth)
                        state.overviewDepth.snap(state.depthGoal)
                    } else state.overviewDepth.velocity = 0.0
                }
                Move.DepthRelease -> {
                    if (state.expanded && (state.depthGoal != value || b != 0f)) startCameraSpring()
                    state.depthDrag = false
                    state.depthGoal = value.coerceIn(0.0, state.maxOverviewDepth)
                    state.overviewDepth.velocity = if (state.expanded) b.toDouble() else 0.0
                }
                Move.StopRow -> state.rowPos.velocity = 0.0
                Move.Rail -> state.railDrag = a != 0f
                Move.Touch -> state.touch()
            }
            refresh()
        }

        private fun startCameraSpring(): Boolean {
            if (state.laneDrag || state.rowDrag || state.overviewDrag || state.depthDrag || state.railDrag ||
                !state.lanePos.atRest(state.laneGoal) || !state.rowPos.atRest(state.rowGoal) ||
                !state.overview.atRest(state.overviewGoal) || !state.overviewDepth.atRest(state.depthGoal)) return false
            // The first presented frame establishes time zero for a new motion from rest.
            lastNs = NO_FRAME_TIME
            return true
        }

        private fun FieldSpring.atRest(target: Double) = abs(value - target) < .001 && abs(velocity) < .01

        private fun aimOverview(target: Double) {
            state.overviewDrag = false
            state.overviewGoal = clamp(target)
            if (state.overviewGoal == 0.0) {
                state.depthGoal = 0.0
                state.depthDrag = false
            }
        }

        fun queueScene(request: SceneRequest, autoPresent: Boolean) {
            if (request.token <= invalidatedThrough || request.token != nextSceneToken.get()) return
            pendingScene = request
            preparedScene = null
            armedToken = if (autoPresent) request.token else 0L
            retainOnArm = false
            queuedWarmup.remove(request.scene.key)
            val cached = cachedScenes.remove(request.scene.key)
            if (cached != null) {
                artworkWarmup.remove(cached)
                if (cached.matches(request.scene)) {
                    if (Trace.isEnabled()) Trace.setCounter("mimi:field:cache-hit", request.token)
                    acceptScene(request, cached)
                }
            }
            buildPendingScene()
            prelink()
        }

        fun queueIdleScene(scene: FieldScene, scope: Long) {
            val active = state.key ?: return
            if (scope != invalidatedThrough || active == scene.key ||
                active.substringBefore('|') != scene.key.substringBefore('|')) return
            val cached = cachedScenes[scene.key]
            if (cached?.matches(scene) == true) {
                if (cached !in artworkWarmup) artworkWarmup.addLast(cached)
                wake()
                return
            }
            if (indexing?.let { it.key == scene.key && it.lanes === scene.lanes && it.selection == scene.selection } == true) return
            if (queuedWarmup.size >= ROOM_SCENE_CACHE_SIZE && scene.key !in queuedWarmup) {
                queuedWarmup.remove(queuedWarmup.keys.first())
            }
            queuedWarmup[scene.key] = scene
            buildPendingScene()
        }

        fun armScene(token: Long, retainOutgoing: Boolean = false) {
            if (token <= invalidatedThrough || token != nextSceneToken.get()) return
            if (pendingScene?.token == token || preparedScene?.request?.token == token) {
                armedToken = token
                retainOnArm = retainOutgoing
                refresh()
            }
        }

        fun startTabBlend(token: Long, move: FieldTabMotion) {
            if (token != stagedTabToken || token != activeSceneToken || token <= invalidatedThrough || tabMotion != null) return
            tabMotion = move
            // The staged buffer is the start pose. Advance against the same tick as the shell chrome.
            lastNs = move.startNanos
            if (Trace.isEnabled()) Trace.setCounter("mimi:field:tab-start-ns", move.startNanos)
            refresh()
        }

        private fun buildPendingScene() {
            if (indexing != null) return
            val request = pendingScene?.takeIf { it.token > invalidatedThrough && it.token == nextSceneToken.get() }
            val scene = request?.scene ?: queuedWarmup.entries.firstOrNull()?.let { queuedWarmup.remove(it.key) } ?: return
            val width = surfaceWidth
            val height = surfaceHeight
            val density = state.camera.density
            val scope = invalidatedThrough
            indexing = scene
            workers.scene.execute {
                try {
                    val layout = FieldLayout(scene)
                    val indexed = IndexedScene(scene, layout, FieldWarmup(scene, layout, width, height, density))
                    send { finishIndex(indexed, scope) }
                } catch (error: RuntimeException) {
                    send {
                        indexing = null
                        if (request != null && pendingScene === request && request.token > invalidatedThrough &&
                            request.token == nextSceneToken.get()) fail(error) else buildPendingScene()
                    }
                }
            }
        }

        private fun finishIndex(indexed: IndexedScene, scope: Long) {
            indexing = null
            if (scope == invalidatedThrough) {
                val request = pendingScene
                if (request != null && request.token == nextSceneToken.get() && indexed.matches(request.scene)) {
                    acceptScene(request, indexed)
                } else if (indexed.scene.key != state.key) {
                    rememberIdleScene(indexed)
                }
            }
            buildPendingScene()
        }

        private fun rememberIdleScene(scene: IndexedScene) {
            val key = scene.scene.key
            if (cachedScenes.size >= ROOM_SCENE_CACHE_SIZE && key !in cachedScenes) {
                val oldest = cachedScenes.remove(cachedScenes.keys.first())
                if (oldest != null) artworkWarmup.remove(oldest)
            }
            val replaced = cachedScenes.put(key, scene)
            if (replaced != null) artworkWarmup.remove(replaced)
            artworkWarmup.addLast(scene)
            wake()
        }

        private fun acceptScene(request: SceneRequest, indexed: IndexedScene) {
            pendingScene = null
            val prepared = PreparedScene(request, indexed)
            val active = state.key
            if (active != null && active.substringBefore('|') != request.scene.key.substringBefore('|')) {
                endTabBlend()
                gl?.atlases?.reset()
                queuedWarmup.clear()
                cachedScenes.clear()
                artworkWarmup.clear()
                prepared.holdOld = true
            }
            preparedScene = prepared
            if (gl?.warmFirstView(indexed.warmup, state.clock, palette, enqueue = false) == true) markReady(prepared)
            refresh()
        }

        private fun markReady(prepared: PreparedScene) {
            prepared.ready = true
            val token = prepared.request.token
            signalScene(readyToken, token)
            if (Trace.isEnabled()) Trace.setCounter("mimi:field:ready-scene", token)
        }

        private fun warmAdjacent(gl: FieldGl) {
            val next = artworkWarmup.firstOrNull() ?: return
            if (pendingScene != null || preparedScene != null || state.laneDrag || state.rowDrag ||
                state.overviewDrag || state.depthDrag || state.railDrag || state.streaming) return
            if (gl.warmFirstView(next.warmup, state.clock, palette)) {
                artworkWarmup.removeFirst()
                if (artworkWarmup.isNotEmpty()) wake()
            }
        }

        private fun openPreparedScene(gl: FieldGl, egl: FieldEgl, frameTime: Long): Int {
            val prepared = preparedScene ?: return 0
            val token = prepared.request.token
            if (token <= invalidatedThrough || token != nextSceneToken.get()) return 0
            if (!prepared.ready) {
                if (!gl.warmFirstView(prepared.indexed.warmup, state.clock, palette)) return 0
                markReady(prepared)
            }
            if (armedToken != token) return 0
            val retain = retainOnArm && activeSceneToken > invalidatedThrough && !prepared.holdOld
            val snapshotDraws = if (retain) {
                egl.beginFrame(surfaceWidth, surfaceHeight)
                val draws = drawScene(gl, frameTime, retainClip = true)
                gl.tabComposite.capture(surfaceWidth, surfaceHeight)
                draws
            } else {
                endTabBlend()
                0
            }
            // Keep the last field buffer during the incoming assembly's invisible opening.
            val lead = if (!retain && activeSceneToken > invalidatedThrough && !prepared.holdOld) .09 else 0.0
            preparedScene = null
            activeSceneToken = token
            armedToken = 0L
            retainOnArm = false
            stagedTabToken = if (retain) token else 0L
            stagedTabPresented = false
            tabMotion = null
            tabBlendPresented = false
            state.mount(prepared.request.scene, prepared.indexed.layout, lead)
            publishOverlay(0f, state.rail.value.toFloat(), newScene = true)
            paletteBefore = palette
            themeStart = state.clock - 5
            dirty = true
            return snapshotDraws
        }

        fun clearScenes(cutoff: Long) {
            if ((pendingScene?.token ?: 0L) <= cutoff) pendingScene = null
            if ((preparedScene?.request?.token ?: 0L) <= cutoff) preparedScene = null
            if (armedToken <= cutoff) armedToken = 0L
            queuedWarmup.clear()
            cachedScenes.clear()
            artworkWarmup.clear()
            if (activeSceneToken > cutoff) return
            park()
            releaseSceneGraphics()
            activeSceneToken = 0L
            state.forgetScene()
            picking.clear()
            presentation.clear()
            replay.value = null
            publishOverlay(0f, 0f, newScene = true)
            val context = egl
            if (context?.hasWindow == true && generation.get() == surfaceId && window?.isValid == true) {
                context.clear(surfaceWidth, surfaceHeight, palette.bg)
            }
            refresh()
        }

        fun markMotion(next: Motion, needsStep: Boolean = false) {
            if (!Trace.isEnabled()) return
            // Lane and overview commands also update the selected row in the same input event.
            val active = motion
            if (active != null && active.ordinal >= next.ordinal) {
                if (active == next && !needsStep) motionNeedsStep = false
                return
            }
            if (active != null && motionStarted) trace(active, "end")
            motion = next
            motionStarted = false
            motionNeedsStep = needsStep
            motionCookie++
            tracePose("input")
        }

        fun laneMotion() = when {
            state.railDrag -> Motion.Rail
            state.expanded && state.overview.value > .5 -> Motion.OverviewPan
            else -> Motion.Lane
        }

        fun refresh() {
            dirty = true
            wake()
        }

        private fun wake() {
            if (manualClock || scheduled || !canDraw() || waitingForTabStart()) return
            scheduled = true
            if (dirty && !movingOverlay.value) movingOverlay.value = true
            choreographer.postFrameCallback(this)
        }

        private fun canDraw() = !closed.get() && !failed && !covered && !suspended &&
            (activeSceneToken > invalidatedThrough || preparedScene != null) &&
            generation.get() == surfaceId && window?.isValid == true && surfaceWidth > 0 && surfaceHeight > 0

        private fun waitingForTabStart() = stagedTabToken != 0L && stagedTabPresented &&
            tabMotion == null && preparedScene == null && egl?.hasWindow == true

        fun park() {
            if (scheduled) choreographer.removeFrameCallback(this)
            scheduled = false
            lastNs = NO_FRAME_TIME
            movingOverlay.value = false
            gpuTiming?.reset()
            motion?.let { if (motionStarted) trace(it, "end") }
            motion = null
            motionStarted = false
        }

        override fun doFrame(frameTimeNanos: Long) {
            scheduled = false
            renderFrame(frameTimeNanos)
        }

        fun useManualClock(enabled: Boolean) {
            if (manualClock == enabled) return
            if (scheduled) choreographer.removeFrameCallback(this)
            scheduled = false
            manualClock = enabled
            lastManualTick = -1L
            lastPresentedTick = -1L
            lastNs = NO_FRAME_TIME
            replay.value = null
            if (!enabled) refresh()
        }

        fun stepManualFrame(frameTime: Long): FieldReplayFrame? {
            if (!manualClock || frameTime < 0L || frameTime <= lastManualTick || !canDraw()) return null
            lastManualTick = frameTime
            renderFrame(frameTime, force = true)
            if (lastPresentedTick != frameTime) return null
            val pose = presentation.snapshot() ?: return null
            val lane = state.lanes.getOrNull(pose.lane)
            val item = lane?.items?.getOrNull(pose.row)
            return FieldReplayFrame(
                frameTimeNanos = frameTime,
                frame = pose,
                overlay = FieldOverlayPose(pose.overviewPosition, pose.railPosition),
                selection = if (lane != null) FieldSelection(lane.id, item?.id, item?.projectId ?: lane.id) else null,
                frameTopPx = state.camera.frameTop().toFloat(),
                frameBottomPx = state.camera.frameBottom(state.overview.value).toFloat(),
                visibleSleeves = gl?.instanceCount ?: 0,
            ).also {
                replay.value = it
            }
        }

        private fun renderFrame(frameTimeNanos: Long, force: Boolean = false) {
            if (!canDraw()) {
                park()
                return
            }
            if (!force && waitingForTabStart()) {
                lastNs = NO_FRAME_TIME
                return
            }
            Trace.beginSection("mimi:field:frame")
            try {
                drawFrame(frameTimeNanos, force)
            } catch (error: FieldEglException) {
                if (error.error == EGL_CONTEXT_LOST && canRecoverContext) {
                    canRecoverContext = false
                    releaseGraphics()
                    refresh()
                } else fail(error)
            } catch (error: RuntimeException) {
                fail(error)
            } finally {
                Trace.endSection()
            }
        }

        fun prelink() {
            if (gl != null || covered || suspended || surfaceWidth <= 0 || surfaceHeight <= 0 ||
                pendingScene == null && preparedScene == null && activeSceneToken == 0L) return
            graphics()
        }

        private fun graphics(): FieldGl {
            if (egl == null) FieldEgl(qa).also { egl = it; it.initialize() }
            return gl ?: FieldGl(FieldAtlases(coverSource, workers, { callback ->
                send { callback(); refresh() }
            }, faces)).also { gl = it }
        }

        private fun endTabBlend() {
            if (stagedTabToken != 0L) gl?.tabComposite?.discard()
            stagedTabToken = 0L
            stagedTabPresented = false
            tabMotion = null
        }

        private fun drawScene(gl: FieldGl, frameTime: Long, retainClip: Boolean = false): Int {
            val move = tabMotion
            val offset = move?.incomingX(frameTime) ?: 0f
            val count = gl.draw(state, paletteBefore, palette, themeStart, offset, retainClip)
            if (stagedTabToken == 0L) return count
            gl.tabComposite.draw(
                move?.outgoingX(frameTime) ?: 0f,
                move?.outgoingAlpha(frameTime) ?: 1f,
                move?.incomingAlpha(frameTime) ?: 0f,
                palette.bg,
            )
            return count + 1
        }

        private fun drawFrame(frameTime: Long, force: Boolean) {
            val gl = graphics()
            val egl = checkNotNull(egl)
            val surface = window ?: return
            if (!egl.hasWindow) {
                if (!egl.attach(surface)) return
                tracedSampling = false
                stagedTabPresented = false
                try {
                    surface.setFrameRate(120f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS)
                } catch (_: IllegalArgumentException) {
                    // Surface replacement can race the rate hint. The next attachment sends its own hint.
                }
            }
            val dt = if (lastNs == NO_FRAME_TIME) 0.0 else ((frameTime - lastNs) / 1_000_000_000.0).coerceIn(0.0, .05)
            lastNs = frameTime
            val camera = state.camera
            camera.width = surfaceWidth
            camera.height = surfaceHeight
            val profiling = qa && Trace.isEnabled()
            if (profiling && !checkedGpuTiming) {
                checkedGpuTiming = true
                gpuTiming = FieldGpuTiming.create()
                Trace.setCounter("mimi:field:gpu-supported", if (gpuTiming == null) 0L else 1L)
            }
            val timer = if (profiling) gpuTiming else null
            timer?.poll()
            val changedAtlas: Boolean
            val busy: Boolean
            val snapshotDraws: Int
            val prepareCpu = if (profiling) Debug.threadCpuTimeNanos() else -1L
            if (profiling) Trace.beginSection("mimi:field:prepare")
            try {
                changedAtlas = gl.atlases.upload()
                snapshotDraws = openPreparedScene(gl, egl, frameTime)
                warmAdjacent(gl)
                if (activeSceneToken <= invalidatedThrough || preparedScene?.holdOld == true) {
                    if (gl.atlases.hasUploads) wake() else lastNs = NO_FRAME_TIME
                    return
                }
                val move = tabMotion
                val frozen = stagedTabToken != 0L && move == null
                val sceneDt = when {
                    frozen -> 0.0
                    move != null -> minOf(dt, ((frameTime - move.startNanos) / 1_000_000_000.0).coerceAtLeast(0.0))
                    else -> dt
                }
                if (move?.finished(frameTime) == true) endTabBlend()
                val moving = state.step(sceneDt)
                val fading = gl.prepare(state, palette, sceneDt, lifted, retiring)
                busy = !frozen && (moving || fading || state.clock - themeStart < 2 || move != null) || gl.atlases.hasUploads
            } finally {
                if (profiling) {
                    Trace.endSection()
                    traceCpu("mimi:field:prepare-cpu-ns", prepareCpu)
                }
            }
            ambientParity = !ambientParity
            if (force || dirty || changedAtlas || busy || motion != null || ambientParity && state.ambient) {
                val submitCpu = if (profiling) Debug.threadCpuTimeNanos() else -1L
                if (profiling) Trace.beginSection("mimi:field:submit")
                val timed = timer?.begin(frameTime) == true
                try {
                    egl.beginFrame(camera.width, camera.height)
                    val draws = drawScene(gl, frameTime)
                    egl.resolve(camera.width, camera.height)
                    if (profiling) {
                        if (!tracedSampling) {
                            Trace.setCounter("mimi:field:draw-msaa-samples", egl.drawSamples.toLong())
                            Trace.setCounter("mimi:field:window-msaa-samples", egl.windowSamples.toLong())
                            tracedSampling = true
                        }
                        Trace.setCounter("mimi:field:frame-id", frameTime)
                        Trace.setCounter("mimi:field:draw-calls", (draws + snapshotDraws).toLong())
                        Trace.setCounter("mimi:field:visible-sleeves", gl.instanceCount.toLong())
                    }
                } finally {
                    if (timed) timer?.end()
                    if (profiling) {
                        Trace.endSection()
                        traceCpu("mimi:field:submit-cpu-ns", submitCpu)
                    }
                }
                val swapCpu = if (profiling) Debug.threadCpuTimeNanos() else -1L
                if (profiling) Trace.beginSection("mimi:field:swap")
                val presented = try {
                    activeSceneToken > invalidatedThrough && generation.get() == surfaceId && egl.present()
                } finally {
                    if (profiling) {
                        Trace.endSection()
                        traceCpu("mimi:field:swap-cpu-ns", swapCpu)
                    }
                }
                if (!presented || activeSceneToken <= invalidatedThrough || generation.get() != surfaceId) {
                    park()
                    return
                }
                canRecoverContext = true
                lastPresentedTick = frameTime
                dirty = false
                if (stagedTabToken == activeSceneToken && tabMotion == null) stagedTabPresented = true
                val firstSceneFrame = presentedToken.value != activeSceneToken
                if (firstSceneFrame && Trace.isEnabled()) Trace.setCounter("mimi:field:presented-scene", activeSceneToken)
                val tab = tabMotion
                if (!tabBlendPresented && tab != null && frameTime > tab.startNanos) {
                    tabBlendPresented = true
                    if (profiling) Trace.setCounter("mimi:field:tab-first-blend", activeSceneToken)
                }
                picking.publish(state, gl.annotationHits)
                val overview = state.overview.value.toFloat()
                val rail = state.rail.value.toFloat()
                presentation.publish(state)
                publishOverlay(overview, rail)
                val railGoal = state.laneGoal.coerceIn(0.0, maxOf(0, state.lanes.lastIndex).toDouble())
                movingOverlay.value = state.overviewDrag || state.railDrag ||
                    abs(state.overview.value - state.overviewGoal) > .001 || abs(state.rail.value - railGoal) > .001
                if (firstSceneFrame) signalScene(presentedToken, activeSceneToken)
                if (!readyReported && state.lanes.isNotEmpty()) {
                    readyReported = true
                    mainHandler.post { if (!closed.get()) onReady() }
                }
                traceMotion(busy, dt)
            }
            val waitingForTabMotion = stagedTabToken != 0L && tabMotion == null
            if (busy || !waitingForTabMotion && state.ambient || motion != null) wake() else lastNs = NO_FRAME_TIME
        }

        private fun traceCpu(label: String, start: Long) {
            val end = Debug.threadCpuTimeNanos()
            if (start >= 0L && end >= start) Trace.setCounter(label, end - start)
        }

        private fun traceMotion(busy: Boolean, dt: Double) {
            val type = motion ?: return
            if (!motionStarted) {
                if (motionNeedsStep && dt == 0.0) return
                trace(type, "motion")
                tracePose("first")
                motionStarted = true
            }
            val settled = when (type) {
                Motion.Flip -> !state.rowDrag && state.rowPos.atRest(state.rowGoal)
                Motion.Lane, Motion.Rail -> !state.laneDrag && !state.railDrag &&
                    state.lanePos.atRest(state.laneGoal)
                Motion.Overview, Motion.Pinch -> !state.overviewDrag &&
                    state.overview.atRest(state.overviewGoal)
                Motion.OverviewPan -> !state.depthDrag && !state.laneDrag && !state.railDrag &&
                    state.overviewDepth.atRest(state.depthGoal) && state.lanePos.atRest(state.laneGoal)
            }
            // Selection lift, ripple and atlas fades can keep changing visible pixels after the camera settles.
            if (settled && !busy) {
                trace(type, "end")
                tracePose("settle")
                motion = null
                motionStarted = false
            }
        }

        private fun trace(type: Motion, phase: String) {
            val name = "mimi:${type.traceLabel}:$phase"
            Trace.beginAsyncSection(name, motionCookie)
            Trace.endAsyncSection(name, motionCookie)
        }

        private fun tracePose(phase: String) {
            val tag = "mimi:field:pose:$phase"
            Trace.setCounter("$tag:lane", state.lane.toLong())
            Trace.setCounter("$tag:row", state.row.toLong())
            Trace.setCounter("$tag:overview-milli", (state.overview.value * 1000).toLong())
            Trace.setCounter("$tag:pan-x-milli", (state.lanePos.value * LANE * 1000).toLong())
            Trace.setCounter("$tag:pan-y-milli", (state.overviewDepth.value * 1000).toLong())
            Trace.setCounter("$tag:sleeves", (gl?.instanceCount ?: 0).toLong())
        }

        private fun publishOverlay(overview: Float, rail: Float, newScene: Boolean = false) {
            val bits = (overview.toRawBits().toLong() shl 32) or (rail.toRawBits().toLong() and 0xffffffffL)
            poseBits.set(bits)
            if (newScene || overlay.subscriptionCount.value > 0) {
                val previous = overlay.value
                if (overview != previous.overview || abs(rail - previous.rail) > .001f) overlay.value = FieldOverlayPose(overview, rail)
            }
        }

        fun fail(error: Throwable) {
            if (failed) return
            failed = true
            park()
            releaseGraphics()
            picking.clear()
            presentation.clear()
            mainHandler.post { if (!closed.get()) onError(error) }
        }

        private fun releaseSceneGraphics() {
            gpuTiming?.release()
            gpuTiming = null
            checkedGpuTiming = false
            stagedTabToken = 0L
            stagedTabPresented = false
            tabMotion = null
            preparedScene?.ready = false
            gl?.release()
            gl = null
        }

        private fun releaseGraphics() {
            releaseSceneGraphics()
            egl?.close()
            egl = null
        }

        fun closeLoop() {
            park()
            workers.close()
            releaseGraphics()
            picking.clear()
            presentation.clear()
            thread.quitSafely()
        }
    }
}

/** A window target for the session-owned renderer. Detaching the view leaves the EGL context and atlases intact. */
class FieldSurfaceView(context: Context, private val renderer: FieldRenderer) : SurfaceView(context), SurfaceHolder.Callback {
    private var token = 0L

    init {
        if (Build.VERSION.SDK_INT >= 34) setSurfaceLifecycle(SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT)
        holder.setFormat(PixelFormat.RGBA_8888)
        holder.addCallback(this)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        token = renderer.surfaceCreated(holder.surface, resources.displayMetrics.density)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        renderer.surfaceChanged(token, width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        renderer.surfaceDestroyed(token)
    }
}
