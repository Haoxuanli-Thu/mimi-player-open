package app.mimi.player.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A mounted surface reports when it becomes an opaque full-screen cover.
 * Reveal and return animations release the cover before exposing the surface underneath.
 * Owners may collect [isCovered] independently of Compose to stop their render loops.
 */
class CoverLayer internal constructor(
    private val stack: CoverStack,
    internal val depth: Int,
) : AutoCloseable {
    private val covered = MutableStateFlow(false)
    val isCovered: StateFlow<Boolean> = covered.asStateFlow()
    internal var covering = false
        private set
    internal var opaque = false
        private set
    private var disposed = false

    fun setCovering(fullyCovered: Boolean) = setCovering(fullyCovered, opaque = false)

    // A translucent sheet can suspend playback without actually obscuring the page.
    internal fun setCovering(fullyCovered: Boolean, opaque: Boolean) {
        if (disposed || (covering == fullyCovered && this.opaque == opaque)) return
        covering = fullyCovered
        this.opaque = opaque
        stack.update()
    }

    internal fun child(): CoverLayer = stack.mount(depth + 1)

    internal fun attach() {
        check(!disposed)
        stack.add(this)
    }

    internal fun update(topCover: Int?) {
        covered.value = topCover != null && topCover > depth
    }

    override fun close() {
        if (disposed) return
        disposed = true
        stack.remove(this)
    }
}

internal class CoverStack {
    private val layers = mutableSetOf<CoverLayer>()
    var pageObscured by mutableStateOf(false)
        private set

    fun mount(depth: Int): CoverLayer = CoverLayer(this, depth).also { it.update(top()) }

    fun add(layer: CoverLayer) {
        layers.add(layer)
        update()
    }

    fun remove(layer: CoverLayer) {
        layers.remove(layer)
        update()
    }

    fun update() {
        val top = top()
        pageObscured = layers.any { it.depth > 0 && it.covering && it.opaque }
        for (layer in layers) layer.update(top)
    }

    private fun top(): Int? {
        var depth: Int? = null
        for (layer in layers) {
            if (layer.covering && (depth == null || layer.depth > depth)) depth = layer.depth
        }
        return depth
    }
}
