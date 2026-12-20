package app.mimi.player.field.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel

/** Connects the presented frame to the HUD during an instrumented lossless capture. */
class FieldReplaySteps {
    private class Step(val timeNanos: Long, val applied: CompletableDeferred<Unit>)

    private val steps = Channel<Step>()

    /** Call after a manual GLES swap. Returns after the HUD samples that rendered pose. */
    suspend fun afterSwap(frameTimeNanos: Long) {
        val applied = CompletableDeferred<Unit>()
        steps.send(Step(frameTimeNanos, applied))
        applied.await()
    }

    internal suspend fun collect(applyPose: (Long) -> Unit) {
        for (step in steps) {
            try {
                applyPose(step.timeNanos)
                step.applied.complete(Unit)
            } catch (error: Throwable) {
                step.applied.completeExceptionally(error)
                throw error
            }
        }
    }
}
