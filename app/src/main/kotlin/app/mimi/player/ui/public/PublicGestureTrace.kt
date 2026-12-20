package app.mimi.player.ui.public

import android.os.Trace
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.Dp
import app.mimi.player.BuildConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect

private val enabled = BuildConfig.BUILD_TYPE == "qa" || BuildConfig.BUILD_TYPE == "releasecheck"
internal const val SettingsOpenPressTraceTag = "mimi:settings-open:press"

internal fun Modifier.publicQaTag(id: String): Modifier =
    if (enabled) semantics { testTagsAsResourceId = true }.testTag(id) else this

internal val PublicPhotoRadiusPx = SemanticsPropertyKey<Float>("MimiPhotoRadiusPx")

@Composable
internal fun Modifier.publicQaPhotoTag(albumId: String, decoded: Boolean, radius: Dp, space: String = "public"): Modifier {
    if (!enabled || !decoded) return this
    val radiusPx = with(LocalDensity.current) { radius.toPx() }
    return semantics(mergeDescendants = true) {
        testTagsAsResourceId = true
        this[PublicPhotoRadiusPx] = radiusPx
    }.testTag("mimi.$space.photo.$albumId")
}

@Composable
internal fun Modifier.traceWallFling(state: LazyGridState): Modifier {
    if (!enabled) return this
    return tracePublicScroll(state, "wall-fling") { state.isScrollInProgress }
}

@Composable
internal fun Modifier.traceTrackScroll(state: LazyListState, slug: String): Modifier {
    if (!enabled) return this
    return tracePublicScroll(state, slug) { state.isScrollInProgress }
}

@Composable
private fun Modifier.tracePublicScroll(key: Any, slug: String, isScrolling: () -> Boolean): Modifier {
    val trace = remember(key, slug) { PublicMotionTrace(slug) }
    val connection = remember(trace) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (consumed.y != 0f) trace.motion()
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(trace) {
        snapshotFlow(isScrolling).collect { scrolling ->
            if (!scrolling && trace.active) withFrameNanos { if (!isScrolling()) trace.end() }
        }
    }
    DisposableEffect(trace) { onDispose { trace.end() } }
    return nestedScroll(connection)
}

@Composable
internal fun TracePublicSearch(query: String, renderedQuery: String?) {
    if (!enabled) return
    val trace = remember { PublicMotionTrace("search-type") }
    LaunchedEffect(trace, query, renderedQuery) {
        if (query.isNotBlank()) {
            if (renderedQuery != query) return@LaunchedEffect
            withFrameNanos { trace.motion() }
        } else if (!trace.active) return@LaunchedEffect
        delay(150)
        withFrameNanos { trace.end() }
    }
    DisposableEffect(trace) { onDispose { trace.end() } }
}

private class PublicMotionTrace(slug: String) {
    private val start = "mimi:$slug:motion"
    private val end = "mimi:$slug:end"
    var active = false
        private set

    fun motion() {
        if (active) return
        active = true
        mark(start)
    }

    fun end() {
        if (!active) return
        active = false
        mark(end)
    }

    private fun mark(name: String) {
        Trace.beginSection(name)
        Trace.endSection()
    }
}
