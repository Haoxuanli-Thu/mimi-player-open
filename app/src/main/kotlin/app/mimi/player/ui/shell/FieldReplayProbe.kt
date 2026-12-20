package app.mimi.player.ui.shell

import androidx.compose.runtime.staticCompositionLocalOf
import app.mimi.player.BuildConfig
import app.mimi.player.field.render.FieldRenderer
import app.mimi.player.field.render.FieldReplayFrame
import app.mimi.player.field.ui.FieldReplaySteps
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout

internal val LocalFieldReplayProbe = staticCompositionLocalOf<FieldReplayProbe?> { null }

/** Process-local attachment for the synthetic public field instrumentation fixture. */
internal class FieldReplayProbe private constructor() : AutoCloseable {
    private val connection = MutableStateFlow<FieldRenderer?>(null)
    val hudSteps = FieldReplaySteps()

    fun attach(renderer: FieldRenderer) {
        if (active.value === this) connection.value = renderer
    }

    fun detach(renderer: FieldRenderer) {
        if (connection.compareAndSet(renderer, null)) renderer.setManualFrameClock(false)
    }

    suspend fun awaitRenderer(): FieldRenderer = withTimeout(20_000L) {
        val renderer = connection.filterNotNull().first()
        renderer.presentedScene.first { it != 0L }
        renderer
    }

    suspend fun stepFrame(timeNanos: Long): FieldReplayFrame? {
        val renderer = awaitRenderer()
        val frame = renderer.stepFrame(timeNanos) ?: return null
        withTimeout(5_000L) { hudSteps.afterSwap(frame.frameTimeNanos) }
        return frame
    }

    override fun close() {
        active.compareAndSet(this, null)
        connection.value?.let(::detach)
    }

    companion object {
        private val active = MutableStateFlow<FieldReplayProbe?>(null)
        val current = active.asStateFlow()

        fun open(): FieldReplayProbe {
            check(BuildConfig.BUILD_TYPE == "qa")
            val probe = FieldReplayProbe()
            check(active.compareAndSet(null, probe)) { "A field replay probe is already attached" }
            return probe
        }
    }
}
