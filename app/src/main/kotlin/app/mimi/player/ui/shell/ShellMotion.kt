package app.mimi.player.ui.shell

import android.os.Trace
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import app.mimi.player.field.render.FieldTabMotion
import app.mimi.player.ui.press.PressSpring
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal const val TabTravel = 54f
internal val PressFade = PressSpring.FadeEasing

internal class MotionTrace(private val name: String?) {
    private var started = false

    fun changed(phase: String = "motion") {
        if (started) return
        started = true
        mark(phase)
    }

    fun settled() {
        if (started) mark("end")
    }

    private fun mark(phase: String) {
        if (name == null || !Trace.isEnabled()) return
        Trace.beginSection("mimi:$name:$phase")
        Trace.endSection()
    }
}

/** Launch the dock spring from the click instead of waiting for the new page composition. */
@Stable
internal class TabInkMotion(start: Float) {
    var position by mutableFloatStateOf(start)
        private set
    private var target = start
    private var velocity = 0f
    private var flight: Job? = null
    private var selection: Job? = null
    private var firstPaint: MotionTrace? = null
    private var selectionPaint: CompletableDeferred<Unit>? = null
    private var takeoff = start

    fun synchronize(scope: CoroutineScope, next: Float) {
        if (selection?.isActive != true) move(scope, next)
    }

    fun choose(scope: CoroutineScope, next: Float, tapNanos: Long, trace: MotionTrace, select: () -> Unit) {
        if (next == target) {
            if (selection?.isActive != true) select()
            return
        }
        val painted = CompletableDeferred<Unit>()
        move(scope, next, tapNanos, trace, painted)
        selection = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            painted.await()
            // Let the frame that moved the dock finish before navigation invalidates the deck.
            withFrameNanos { }
            select()
        }
    }

    private fun move(
        scope: CoroutineScope,
        next: Float,
        tapNanos: Long? = null,
        trace: MotionTrace? = null,
        painted: CompletableDeferred<Unit>? = null,
    ) {
        if (next == target) return
        flight?.cancel()
        selection?.cancel()
        target = next
        takeoff = position
        firstPaint = trace
        selectionPaint = painted
        if (next == takeoff && velocity == 0f) {
            // A second tap can retarget before the first frame has moved the pill.
            painted?.complete(Unit)
            selectionPaint = null
            firstPaint = null
            return
        }
        val animation = TargetBasedAnimation(
            PressSpring.spec(.05f), Float.VectorConverter, takeoff, next, AnimationVector1D(velocity),
        )
        flight = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
            if (scale > 0f) {
                var frame = withFrameNanos { it }
                val start = tapNanos?.takeIf { it <= frame } ?: frame
                while (true) {
                    val age = ((frame - start) / scale.toDouble()).toLong()
                    if (animation.isFinishedFromNanos(age)) break
                    velocity = animation.getVelocityVectorFromNanos(age).value
                    position = animation.getValueFromNanos(age)
                    frame = withFrameNanos { it }
                }
            }
            position = next
            velocity = 0f
        }
    }

    fun painted() {
        if (position == takeoff) return
        firstPaint?.changed("pill")
        firstPaint = null
        selectionPaint?.complete(Unit)
        selectionPaint = null
    }
}

@Stable
internal class SettingsMotion(initiallyOpen: Boolean) {
    val position = Animatable(if (initiallyOpen) 0f else 1f)
    val gear = Animatable(if (initiallyOpen) 90f else 0f)
    val groupAge = Animatable(810f)
    var settledOpen by mutableStateOf(initiallyOpen)
        private set
    private var velocity = 0f

    suspend fun slide(opening: Boolean, classic: Boolean, cover: CoverLayer) {
        val target = if (opening) 0f else 1f
        if (position.value == target) {
            velocity = 0f
            cover.setCovering(opening)
            settledOpen = opening
            return
        }
        settledOpen = false

        val trace = MotionTrace(if (opening) "settings-open" else "settings-close")
        val start = position.value
        position.updateBounds(
            lowerBound = if (opening && !classic) 0f else null,
            upperBound = if (opening) null else 1f,
        )
        position.animateTo(target, PressSpring.spec(.0005f), initialVelocity = velocity) {
            this@SettingsMotion.velocity = this.velocity
            if (value.coerceIn(0f, 1f) != start.coerceIn(0f, 1f)) trace.changed()
        }
        velocity = 0f
        cover.setCovering(opening)
        settledOpen = opening
        trace.settled()
    }

    suspend fun turnGear(opening: Boolean) {
        gear.animateTo(
            if (opening) 90f else 0f,
            tween(PressSpring.CssDurationMillis, easing = PressSpring.CssEasing),
        )
    }

    suspend fun enterGroups() {
        groupAge.snapTo(0f)
        groupAge.animateTo(810f, tween(810, easing = LinearEasing))
    }
}

@Stable
internal class StagedFieldTab(val token: Long, val direction: Int, val density: Float) {
    val chromeRecorded = CompletableDeferred<Unit>()
}

@Stable
internal class PageMotion(initial: NavEntry) {
    var incoming by mutableStateOf(initial)
        private set
    var outgoing by mutableStateOf<NavEntry?>(null)
        private set
    var incomingReady by mutableStateOf(true)
        private set
    var running by mutableStateOf(false)
        private set
    var direction by mutableStateOf(0)
        private set
    private var offset by mutableStateOf(Animatable(0f))
    private var fade by mutableStateOf(Animatable(1f))
    private var revealingScene by mutableStateOf(false)
    private var age by mutableStateOf(Animatable(900f))
    private var outgoingStart = 0f
    private var outgoingOpacity = 1f
    private var incomingStart = 0f
    private var velocity = 0f
    var stagedFieldTab by mutableStateOf<StagedFieldTab?>(null)
        private set
    private var fieldTabMotion by mutableStateOf<FieldTabMotion?>(null)
    private var fieldFrame by mutableLongStateOf(0L)
    private var fieldTrace: MotionTrace? = null
    val fieldTabWaiting: Boolean get() = stagedFieldTab != null && fieldTabMotion == null
    val arrivalsAge: Float get() = fieldTabMotion?.let { (fieldFrame - it.startNanos) / 1_000_000f }
        ?: if (fieldTabWaiting) 0f else age.value
    val incomingX: Float get() = fieldTabMotion?.let { it.incomingX(fieldFrame) / requireNotNull(stagedFieldTab).density }
        ?: if (fieldTabWaiting) direction * TabTravel else offset.value
    val outgoingX: Float get() = fieldTabMotion?.let { it.outgoingX(fieldFrame) / requireNotNull(stagedFieldTab).density }
        ?: if (fieldTabWaiting) 0f else (offset.value - incomingStart + outgoingStart)
    val incomingAlpha: Float get() = when {
        !running -> 1f
        fieldTabWaiting -> 0f
        fieldTabMotion != null -> fieldTabMotion!!.incomingAlpha(fieldFrame)
        direction != 0 -> (1f - direction * offset.value / TabTravel).coerceIn(0f, 1f)
        else -> fade.value
    }
    val outgoingAlpha: Float get() = when {
        revealingScene -> 1f
        fieldTabWaiting -> 1f
        fieldTabMotion != null -> fieldTabMotion!!.outgoingAlpha(fieldFrame)
        direction != 0 -> (outgoingOpacity * (1f - kotlin.math.abs(offset.value - incomingStart) / TabTravel * 1.25f))
            .coerceIn(0f, 1f)
        else -> 0f
    }

    fun stageFieldTab(target: NavEntry, tabDirection: Int, density: Float, token: Long) {
        val previous = incoming
        outgoing = previous
        incoming = target
        incomingReady = true
        running = true
        direction = tabDirection
        fieldTrace = MotionTrace(tabMotionName(previous, target))
        stagedFieldTab = StagedFieldTab(token, tabDirection, density)
    }

    fun beginFieldTab(tab: StagedFieldTab, startNanos: Long): FieldTabMotion {
        check(stagedFieldTab === tab)
        val motion = FieldTabMotion(startNanos, tab.direction, TabTravel * tab.density)
        fieldFrame = startNanos
        fieldTabMotion = motion
        return motion
    }

    suspend fun playFieldTab(motion: FieldTabMotion) {
        val end = motion.startNanos + motion.durationNanos
        while (fieldTabMotion === motion && fieldFrame < end) {
            fieldFrame = withFrameNanos { it }.coerceIn(motion.startNanos, end)
            if (fieldFrame > motion.startNanos) fieldTrace?.changed()
        }
        if (fieldTabMotion !== motion) return
        fieldTrace?.settled()
        fieldTrace = null
        fieldTabMotion = null
        stagedFieldTab = null
        outgoing = null
        running = false
        direction = 0
        offset = Animatable(0f)
        velocity = 0f
    }

    /** Source-over needs an opaque base for the whole blend, including the first frame.
     * Translating either full-screen plane would also expose the paper around the edges. */
    suspend fun revealScene(target: NavEntry) {
        if (incoming == target) return
        outgoing = incoming
        incoming = target
        incomingReady = true
        direction = 0
        incomingStart = 0f
        outgoingStart = 0f
        velocity = 0f
        offset = Animatable(0f)
        fade = Animatable(0f)
        running = true
        revealingScene = true
        try {
            fade.animateTo(1f, tween(145, easing = PressFade))
        } finally {
            outgoing = null
            running = false
            revealingScene = false
        }
    }

    suspend fun show(
        target: NavEntry,
        tabDirection: Int,
        traceName: String?,
        incomingPresented: Boolean = false,
    ) {
        if (target == incoming) return
        val previous = if (incomingReady) incoming else outgoing ?: incoming
        if (previous == target) {
            // A tap returned to the displayed page before the pending mount.
            incoming = target
            incomingReady = true
            outgoing = null
            direction = 0
            running = false
            fieldTabMotion = null
            stagedFieldTab = null
            fieldTrace = null
            offset = Animatable(0f)
            velocity = 0f
            return
        }
        val startX = if (incomingReady) incomingX else outgoingX
        val startAlpha = if (incomingReady) incomingAlpha else outgoingAlpha
        fieldTabMotion = null
        stagedFieldTab = null
        fieldTrace = null
        outgoingStart = startX
        outgoingOpacity = startAlpha
        direction = tabDirection
        incomingStart = if (direction == 0) 0f else outgoingStart + direction * TabTravel
        offset = Animatable(incomingStart)
        fade = Animatable(.85f)
        age = Animatable(if (direction != 0) 0f else 900f)
        outgoing = previous.takeIf { direction != 0 }
        incoming = target
        incomingReady = direction == 0 || incomingPresented
        running = true

        val trace = MotionTrace(traceName)
        if (direction != 0) {
            coroutineScope {
                val firstMovingFrame = CompletableDeferred<Unit>()
                launch {
                    firstMovingFrame.await()
                    withFrameNanos { }
                    incomingReady = true
                }
                launch { age.animateTo(900f, tween(900, easing = LinearEasing)) }
                offset.animateTo(0f, PressSpring.spec(.05f), initialVelocity = velocity) {
                    this@PageMotion.velocity = this.velocity
                    if (value != incomingStart && !firstMovingFrame.isCompleted) {
                        trace.changed()
                        firstMovingFrame.complete(Unit)
                    }
                }
                firstMovingFrame.complete(Unit)
                incomingReady = true
                outgoing = null
                running = false
            }
        } else {
            val first = fade.value
            fade.animateTo(1f, tween(175, easing = PressFade)) {
                if (value != first) trace.changed()
            }
        }
        outgoing = null
        running = false
        velocity = 0f
        trace.settled()
    }
}

internal fun cssSpringRemaining(ageMillis: Float): Float =
    1f - PressSpring.CssEasing.transform(ageMillis / PressSpring.CssDurationMillis)

internal fun tabMotionName(previous: NavEntry, next: NavEntry): String? {
    val from = (previous.route as? Route.Library)?.tab ?: return null
    val to = (next.route as? Route.Library)?.tab ?: return null
    return tabMotionName(from, to)
}

internal fun tabMotionName(from: Tab, to: Tab): String? =
    if (from == to) null else "tabs-${from.name.lowercase()}-${to.name.lowercase()}"
