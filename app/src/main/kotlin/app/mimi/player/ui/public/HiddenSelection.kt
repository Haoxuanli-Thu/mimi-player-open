package app.mimi.player.ui.public

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.PressPill
import app.mimi.player.ui.press.PressStyledText
import app.mimi.player.ui.press.PressSurface
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.pressSurface
import app.mimi.player.ui.queue.PaperSheetState
import app.mimi.player.ui.queue.SelectionRemoveSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Stable
internal class HiddenSelection(
    private val sheet: PaperSheetState?,
    private val scope: CoroutineScope,
    private val library: () -> HiddenLibraryUi,
    private val clearFocus: () -> Unit,
    private val reportMode: (Boolean) -> Unit,
    private val notice: (String) -> Unit,
) {
    val available: Boolean get() = sheet != null
    var active by mutableStateOf(false)
        private set
    var ids by mutableStateOf(emptySet<String>())
        private set
    var removing by mutableStateOf(false)
        private set
    var visibleCount by mutableIntStateOf(0)
        private set
    private var visibleIdAt: (Int) -> String = { error("No selectable works") }
    private var confirming = false

    fun begin(id: String) {
        if (active || sheet == null || sheet.isActive || library().work(id) == null) return
        ids = setOf(id)
        active = true
        clearFocus()
        reportMode(true)
    }

    fun toggle(id: String) {
        if (!active || removing) return
        ids = if (id in ids) ids - id else ids + id
    }

    fun setVisibleWorks(count: Int, idAt: (Int) -> String) {
        visibleIdAt = idAt
        visibleCount = count
    }

    fun selectAll() {
        if (!active || removing) return
        ids = buildSet(ids.size + visibleCount) {
            addAll(ids)
            repeat(visibleCount) { add(visibleIdAt(it)) }
        }
    }

    fun retainAvailable(available: (String) -> Boolean) {
        if (ids.any { !available(it) }) ids = ids.filterTo(mutableSetOf(), available)
    }

    fun cancel() {
        if (!removing) clear()
    }

    fun confirmRemoval() {
        val removalSheet = sheet ?: return
        val requestedIds = ids
        if (!active || removing || requestedIds.isEmpty() || removalSheet.isActive) return
        confirming = true
        removalSheet.show("移除所选作品", canDismiss = { !removing }) {
            SelectionRemoveSheet(
                requestedIds.size,
                onCancel = removalSheet::dismiss,
                onRemove = { remove(removalSheet, requestedIds) },
                removing = removing,
            )
        }
    }

    fun sheetDismissed() {
        confirming = false
    }

    fun discard() {
        if (confirming) sheet?.close()
        clear()
    }

    private fun remove(removalSheet: PaperSheetState, requestedIds: Set<String>) {
        if (removing || !active || !library().isOpen) return
        removing = true
        scope.launch {
            try {
                if (library().removeSelection(requestedIds)) {
                    confirming = false
                    removalSheet.close()
                    clear()
                    notice("已移除 ${requestedIds.size} 部作品")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (library().isOpen) notice("移除失败")
            } finally {
                removing = false
            }
        }
    }

    private fun clear() {
        ids = emptySet()
        if (active) {
            active = false
            reportMode(false)
        }
        removing = false
    }
}

@Composable
internal fun rememberHiddenSelection(
    library: HiddenLibraryUi,
    sheet: PaperSheetState?,
    onModeChanged: (Boolean) -> Unit,
): HiddenSelection {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    val latestLibrary by rememberUpdatedState(library)
    val latestModeChanged by rememberUpdatedState(onModeChanged)
    val state = remember(library.epoch, sheet, scope, focus, context) {
        HiddenSelection(
            sheet, scope, { latestLibrary }, { focus.clearFocus(force = true) },
            { latestModeChanged(it) }, { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() },
        )
    }
    LaunchedEffect(library.visibleSnapshot) { state.retainAvailable { library.work(it) != null } }
    LaunchedEffect(sheet?.isActive) { if (sheet?.isActive != true) state.sheetDismissed() }
    DisposableEffect(state) { onDispose(state::discard) }
    BackHandler(enabled = state.active && sheet?.isActive != true, onBack = state::cancel)
    return state
}

@Composable
internal fun HiddenSelectionTop(selection: HiddenSelection, topInset: Dp, onCancel: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(
            start = PressTheme.spacing.chromeMargin, end = PressTheme.spacing.chromeMargin,
            top = topInset + 10.dp, bottom = PressTheme.spacing.s2,
        ),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PressPill("取消", onCancel, small = true, enabled = !selection.removing)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            PressStyledText(
                "已选 ${selection.ids.size}",
                style = PressTheme.typography.section.copy(color = PressTheme.colors.ink),
                modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite },
                maxLines = 1,
            )
        }
        PressPill(
            "全选", selection::selectAll,
            Modifier.semantics { contentDescription = "全选当前列表" },
            small = true, enabled = selection.visibleCount > 0 && !selection.removing,
        )
    }
}

@Composable
internal fun HiddenSelectionBottom(
    selection: HiddenSelection,
    onRemove: () -> Unit,
    bottomInset: Dp,
    modifier: Modifier,
) {
    val enabled = selection.ids.isNotEmpty() && !selection.removing
    Box(
        modifier.fillMaxWidth().padding(
            start = PressTheme.spacing.chromeMargin, end = PressTheme.spacing.chromeMargin,
            bottom = bottomInset + PressTheme.sizes.tabsBottom(0.dp),
        ).height(PressTheme.sizes.tabs).semantics { contentDescription = "所选作品操作" },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.matchParentSize().pressSurface(PressSurface.TabPaper))
        PressPill(
            "移除", onRemove,
            Modifier.fillMaxWidth().padding(horizontal = 5.dp).height(50.dp),
            ink = true, enabled = enabled,
        )
    }
}
