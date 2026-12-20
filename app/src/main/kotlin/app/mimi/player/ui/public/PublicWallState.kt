package app.mimi.player.ui.public

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.grid.LazyGridLayoutInfo
import androidx.compose.foundation.lazy.grid.LazyGridPrefetchScope
import androidx.compose.foundation.lazy.grid.LazyGridPrefetchStrategy
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.layout.LazyLayoutPrefetchState.PrefetchHandle
import androidx.compose.foundation.lazy.layout.NestedPrefetchScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun rememberPublicWallState() = rememberLazyGridState(
    prefetchStrategy = remember { WallPrefetch() },
)

/** Prepare the next pair of sleeves on each side, including while the wall is at rest.
 * Changing direction alone never cancels work or schedules a second speculative row. */
@OptIn(ExperimentalFoundationApi::class)
private class WallPrefetch : LazyGridPrefetchStrategy {
    private val above = AdjacentLine()
    private val below = AdjacentLine()

    override fun LazyGridPrefetchScope.onVisibleItemsUpdated(layoutInfo: LazyGridLayoutInfo) {
        val visible = layoutInfo.visibleItemsInfo
        val first = visible.firstOrNull { it.row >= 0 }
        val last = visible.lastOrNull { it.row >= 0 }
        above.update(this, if (first != null && first.row > 0) first.row - 1 else -1)
        below.update(this, if (last != null && last.index < layoutInfo.totalItemsCount - 1) last.row + 1 else -1)
    }

    override fun LazyGridPrefetchScope.onScroll(delta: Float, layoutInfo: LazyGridLayoutInfo) = Unit
    override fun NestedPrefetchScope.onNestedPrefetch(firstVisibleItemIndex: Int) = Unit

    private class AdjacentLine {
        private var line = -1
        private var handles = emptyList<PrefetchHandle>()

        fun update(scope: LazyGridPrefetchScope, next: Int) {
            if (line == next) return
            handles.forEach { it.cancel() }
            line = next
            handles = if (next < 0) emptyList() else scope.scheduleLinePrefetch(next)
        }
    }
}
