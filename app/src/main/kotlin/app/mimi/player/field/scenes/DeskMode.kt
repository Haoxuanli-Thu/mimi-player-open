package app.mimi.player.field.scenes

import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay

internal const val DESK_IDLE_MS = 15_000L

/** Only a foreground, populated landscape scene owns this clock. Playback reports and
 * renderer frames never extend the deadline. A resting finger counts as interaction. */
internal class DeskMode(val active: Boolean, now: Long) {
    var hidden by mutableStateOf(false)
        private set
    var deadline by mutableLongStateOf(now + DESK_IDLE_MS)
        private set
    fun held() { deadline = Long.MAX_VALUE }
    fun released(now: Long) { deadline = now + DESK_IDLE_MS }
    fun wake(now: Long = SystemClock.uptimeMillis()) {
        hidden = false
        released(now)
    }
    fun check(now: Long) {
        if (active && now >= deadline) hidden = true
    }
}

@Composable
internal fun rememberDeskMode(active: Boolean): DeskMode {
    val mode = remember(active) { DeskMode(active, SystemClock.uptimeMillis()) }
    if (active && !mode.hidden && mode.deadline != Long.MAX_VALUE) {
        LaunchedEffect(mode, mode.deadline) {
            delay((mode.deadline - SystemClock.uptimeMillis()).coerceAtLeast(0L))
            mode.check(SystemClock.uptimeMillis())
        }
    }
    return mode
}

/** Observe the initial pass, including events destined for the embedded GL AndroidView.
 * The visible controls and scene still own their normal, mutually exclusive hit tests. */
internal fun Modifier.deskActivity(mode: DeskMode): Modifier {
    if (!mode.active) return this
    return pointerInput(mode) {
        try {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.any { it.pressed }) mode.held()
                    else mode.released(SystemClock.uptimeMillis())
                }
            }
        } finally {
            mode.released(SystemClock.uptimeMillis())
        }
    }
}
