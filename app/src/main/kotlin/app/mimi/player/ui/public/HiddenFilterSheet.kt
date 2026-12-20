package app.mimi.player.ui.public

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.mimi.player.R
import app.mimi.player.core.Work
import app.mimi.player.ui.press.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun FilterButton(count: Int, open: () -> Unit) {
    Box {
        PressRoundButton(open, selected = count > 0,
            contentDescription = if (count > 0) "筛选，已选 $count 项" else "筛选") { color, size ->
            PressIcon(R.drawable.pr_ic_pr_filter, size, color = color)
        }
        if (count > 0) Box(Modifier.align(Alignment.TopEnd).offset(5.dp, (-5).dp)
            .border(2.dp, PressTheme.colors.canvas, CircleShape).padding(2.dp).pressSurface(PressSurface.Paper)
            .sizeIn(minWidth = 19.dp, minHeight = 19.dp).padding(horizontal = 5.dp), contentAlignment = Alignment.Center) {
            PressStyledText(count.toString(), PressTheme.typography.time.copy(color = PressTheme.colors.ink, letterSpacing = 0.sp))
        }
    }
}

@Composable
internal fun FilterSummary(summary: String, open: () -> Unit, clear: () -> Unit) {
    Row(Modifier.padding(top = 12.dp, bottom = 4.dp).height(34.dp).pressSurface(PressSurface.Paper),
        verticalAlignment = Alignment.CenterVertically) {
        PressText(summary, PressType.Meta, Modifier.weight(1f, fill = false).clickable(onClick = open)
            .padding(start = 16.dp, end = 8.dp), color = PressTheme.colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.width(40.dp).fillMaxHeight().clickable(onClick = clear)
            .semantics { contentDescription = "清除全部筛选" }, contentAlignment = Alignment.Center) {
            PressIcon(R.drawable.pr_ic_pr_close, 14.dp, color = PressTheme.colors.sec)
        }
    }
}

internal class FilterPanel(
    val index: HiddenFilterIndex,
    val selection: HiddenFilters,
    search: Set<String>?,
) {
    val active = index.facets.find { it.id == selection.dimension } ?: index.facets.firstOrNull()
    val choices = active?.let { index.choices(selection, it, search) }.orEmpty()
    val tags = index.tagOptions(selection)
    val results = index.results(selection, search)
    val playable = results.filter { it.tracks.isNotEmpty() }
}

@Composable
internal fun ColumnScope.FilterChips(
    panel: FilterPanel,
    favoritesOnly: Boolean,
    onChange: (HiddenFilters) -> Unit,
) {
    val index = panel.index
    val selection = panel.selection
    val merged = index.classification.mergedContentTags
    var tagLimit by remember { mutableIntStateOf(36) }
    FilterSection("快速筛选") {
        val quickFilters = QuickFilter.entries.filterNot { favoritesOnly && it == QuickFilter.Favorite }
        val chips = quickFilters.map { quick ->
            PressChipItem(quick.label, selection.quick == quick, count = index.quickCounts.getValue(quick).toString())
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 364.dp && panel.results.size < 100 && index.quickCounts.getValue(QuickFilter.All) < 100) {
                PressChips(chips, { onChange(selection.copy(quick = quickFilters[it])) }, inkSelection = true)
            } else FilterRow {
                quickFilters.forEachIndexed { i, quick ->
                    PressChip(quick.label, { onChange(selection.copy(quick = quick)) },
                        inkSelection = true, selected = chips[i].selected, count = chips[i].count)
                }
            }
        }
    }
    val active = panel.active
    if (active != null) FilterSection("分类") {
        FilterRow {
            for (facet in index.facets) {
                PressChip(facet.label, { onChange(selection.copy(dimension = facet.id)) },
                    inkSelection = true, selected = facet.id == active.id, count = selection.values[facet.id]?.size?.toString())
            }
        }
        if (merged && (active.id == "topic" || "topic" in selection.values)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                PressText("匹配方式", PressType.Meta)
                PressSegmented(listOf("同时满足", "任一匹配"), if (selection.allTopics) 0 else 1,
                    { onChange(selection.matchTopics(it == 0)) })
            }
        } else if (active.matchAll && selection.values[active.id]?.let { Unassigned !in it } == true) {
            PressText("匹配方式    多选同时满足", PressType.Meta)
        }
        var query by remember(active.id) { mutableStateOf("") }
        var limit by remember(active.id, query) { mutableIntStateOf(72) }
        if (active.matchAll || panel.choices.size > 8 || query.isNotEmpty()) {
            PressSearch(query, { query = it }, "查找" + active.label)
        }
        val visible by produceState(panel.choices, panel, query) {
            value = if (query.isBlank()) panel.choices else withContext(Dispatchers.Default) {
                val terms = normalizedTag(query).split(Regex("\\s+"))
                panel.choices.filter { option ->
                    val label = normalizedTag(option.label)
                    terms.all { it in label }
                }
            }
        }
        FilterRow {
            for (option in visible.take(limit)) {
                PressChip(option.label, { onChange(selection.toggle(active, option.key, merged)) },
                    inkSelection = true, selected = option.key in selection.values[active.id].orEmpty(), count = option.count.toString())
            }
            if (visible.isEmpty()) PressText(if (query.isBlank()) "没有符合条件的分类" else "没有匹配的分类", PressType.Meta)
        }
        if (visible.size > limit) MoreFilters { limit += 72 }
    }
    if (panel.tags.isNotEmpty()) FilterSection("标签") {
        val shown = remember(panel, tagLimit) {
            panel.tags.filterIndexed { i, tag -> i < tagLimit || tag.key in selection.tags }
        }
        FilterRow {
            for (tag in shown) {
                PressChip(tag.label, { onChange(selection.toggleTag(tag)) },
                    inkSelection = true, selected = tag.key in selection.tags, count = tag.count.toString())
            }
        }
        if (panel.tags.size > shown.size) MoreFilters { tagLimit += 36 }
    }
}

@Composable
private fun FilterSection(label: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PressText(label, PressType.Section)
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterRow(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun ColumnScope.MoreFilters(action: () -> Unit) {
    PressPill("显示更多", action, Modifier.align(Alignment.CenterHorizontally), small = true)
}

@Composable
internal fun FilterFooter(
    panel: FilterPanel,
    favoritesOnly: Boolean,
    onClear: () -> Unit,
    onPlay: (Work) -> Unit,
    onDone: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PressPill("清除", onClear, enabled = panel.selection.count > 0)
        if (!favoritesOnly) PressPill("随机播放", { panel.playable.randomOrNull()?.let(onPlay) },
            enabled = panel.playable.isNotEmpty()) { color, size ->
            PressIcon(R.drawable.pr_ic_pr_shuffle, size, color = color)
        }
        val count = panel.results.size
        PressPill(if (count > 0) "查看 $count 部作品" else "没有符合的作品", onDone, Modifier.weight(1f), ink = true)
    }
}
