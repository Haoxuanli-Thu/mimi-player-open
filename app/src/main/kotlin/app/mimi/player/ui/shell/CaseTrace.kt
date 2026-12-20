package app.mimi.player.ui.shell

import android.os.Trace

/**
 * Gate B markers for the jewel-case trip. Each is an instant async slice named
 * `mimi:<slug>:<phase>`, matching the field renderer's motion markers. Calls are free
 * when tracing is off. All calls run on the UI thread.
 *
 * - `input`: the UI thread handled the interrupting input (second tap, BACK, 收起).
 *   Gate B anchors interruption response to this, not to the route's first tap.
 * - `motion`: the first case frame that reflects the latest open/close/handover.
 * - `end`: the visual settle of that motion.
 *
 * `box-latch` measures the latch itself: `input` on the frame that commits playback
 * (Play + Tick), `motion` on the first later frame that draws any of the player
 * (ground, sleeve or chrome alpha above zero), `end` at landing. Gate B reports
 * latch -> first reveal and fails on any dropped frame in between.
 */
internal object CaseTrace {
    const val OPEN = "box-open"
    const val CLOSE = "box-close"
    const val HANDOVER = "box-handover"
    const val LATCH = "box-latch"

    private var cookie = 0
    private var pendingMotion: String? = null
    private var handoverOpen = false
    private var latch = Latch.IDLE

    private enum class Latch { IDLE, WAITING, REVEALED }

    /** CaseFlight.launch accepted a tap and created a trip. */
    fun opened(fromHandover: Boolean) {
        if (!fromHandover) handoverOpen = false
        latch = Latch.IDLE
        // A handover's first frame is the handover's motion; launch() calls handover() first.
        pendingMotion = if (fromHandover) HANDOVER else OPEN
    }

    /** CaseFlight.reverse started closing the current trip from BACK or 收起. */
    fun closing() = input(CLOSE)

    /** CaseFlight.tap queued a different case. The current trip reverses first. */
    fun handover() {
        handoverOpen = true
        input(HANDOVER)
    }

    /** Call after the trip clock advanced and the frame's pose was published. */
    fun frame() {
        val slug = pendingMotion ?: return
        pendingMotion = null
        mark(slug, "motion")
    }

    /** The trip committed playback (Play + Tick) on this frame. */
    fun latched() {
        latch = Latch.WAITING
        mark(LATCH, "input")
    }

    /** Call once per trip frame, after [latched] may have run, with the player's largest visible alpha. */
    fun revealed(alpha: Float) {
        // O1's reveal threshold: the springs put latch -> alpha .01 at 291 ms by design.
        if (latch != Latch.WAITING || alpha <= .01f) return
        latch = Latch.REVEALED
        mark(LATCH, "motion")
    }

    /** The disc has landed and the player owns it. */
    fun landed() {
        if (latch != Latch.IDLE) mark(LATCH, "end")
        latch = Latch.IDLE
        mark(OPEN, "end")
        if (handoverOpen) {
            handoverOpen = false
            mark(HANDOVER, "end")
        }
    }

    /** The reversed trip reached its closed pose and the case is back in the field. */
    fun closed() = mark(CLOSE, "end")

    private fun input(slug: String) {
        mark(slug, "input")
        pendingMotion = slug
    }

    private fun mark(slug: String, phase: String) {
        if (!Trace.isEnabled()) return
        val name = "mimi:$slug:$phase"
        cookie++
        Trace.beginAsyncSection(name, cookie)
        Trace.endAsyncSection(name, cookie)
    }
}
