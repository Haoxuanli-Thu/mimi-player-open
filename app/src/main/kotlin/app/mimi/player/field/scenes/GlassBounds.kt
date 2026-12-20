package app.mimi.player.field.scenes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned

/** Keys 0..4, recessed navigation 5, soft text regions 6..8. Immutable copies
 * are published only when a control moves, appears or leaves this shelf. */
internal const val GLASS_COUNT = 9

internal fun opticalRect(box: Rect, height: Float, inset: Float): Rect {
    if (height <= 0f || box.isEmpty || box.width <= 2f * inset || box.height <= 2f * inset) return Rect.Zero
    return Rect(box.left + inset, height - box.bottom + inset,
        box.right - inset, height - box.top - inset)
}

internal class GlassFrame(val rects: FloatArray = FloatArray(4 * GLASS_COUNT)) {
    // Framebuffer coordinates measured by Compose, excluding the feathered outer margin.
    // A missing subtitle contributes no area. The long time rail is a separate region.
    fun captionArea(): Rect? {
        if(rects[27]<=0f || rects[26]<=0f)return null
        var left=Float.MAX_VALUE;var right=-Float.MAX_VALUE
        var low=Float.MAX_VALUE;var high=-Float.MAX_VALUE
        for(i in 6..7) {
            val k=i*4
            if(rects[k+3]<=0f || rects[k+2]<=0f)continue
            val halfWidth=rects[k+2]*.91f
            val halfHeight=rects[k+3]*.56f
            left=minOf(left,rects[k]-halfWidth);right=maxOf(right,rects[k]+halfWidth)
            low=minOf(low,rects[k+1]-halfHeight);high=maxOf(high,rects[k+1]+halfHeight)
        }
        return Rect(left,low,right,high)
    }
    var bottom = 0f
        private set
    var top = Float.MAX_VALUE
        private set

    init {
        for (i in 0 until GLASS_COUNT) {
            val y = rects[4*i + 1]
            val half = rects[4*i + 3]
            if (half <= 0f) continue
            if (i in 5..7) bottom = maxOf(bottom, y + half)
            else top = minOf(top, y - half)
        }
    }
}

internal class GlassBounds(
    private val dp: Float,
    private val changed: (GlassFrame) -> Unit,
) {
    private var host: LayoutCoordinates? = null
    private val nodes = arrayOfNulls<LayoutCoordinates>(GLASS_COUNT)
    private val insets = FloatArray(GLASS_COUNT)
    private val boxes = Array(GLASS_COUNT) { Rect.Zero }
    var values = GlassFrame()
        private set

    fun attach(parent: LayoutCoordinates) {
        host = parent
        for (i in nodes.indices) if (nodes[i] != null) measure(i)
    }

    fun place(index: Int, node: LayoutCoordinates?, inset: Float) {
        nodes[index] = node
        insets[index] = inset * dp
        measure(index)
    }

    private fun measure(index: Int) {
        val root = host ?: return
        val node = nodes[index]
        val rect = if (node != null && node.isAttached && root.isAttached)
            opticalRect(root.localBoundingBoxOf(node, clipBounds = false), root.size.height.toFloat(), insets[index])
        else Rect.Zero
        if (boxes[index] == rect) return
        boxes[index] = rect
        val offset = 4 * index
        values = GlassFrame(values.rects.copyOf().apply {
            this[offset] = rect.center.x
            this[offset+1] = rect.center.y
            this[offset+2] = rect.width * .5f
            this[offset+3] = rect.height * .5f
        })
        changed(values)
    }
}

@Composable
internal fun Modifier.optics(bounds: GlassBounds, index: Int, inset: Float = 0f): Modifier {
    DisposableEffect(bounds, index) { onDispose { bounds.place(index, null, 0f) } }
    return onGloballyPositioned { bounds.place(index, it, inset) }
}
