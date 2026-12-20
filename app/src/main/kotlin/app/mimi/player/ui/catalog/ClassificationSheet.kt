package app.mimi.player.ui.catalog

import android.icu.text.Collator
import android.icu.text.RuleBasedCollator
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.mimi.player.core.LibraryCore
import app.mimi.player.core.Work
import app.mimi.player.ui.press.*
import app.mimi.player.ui.public.hiddenWorkTitle
import app.mimi.player.ui.queue.PaperSheetState
import app.mimi.player.ui.queue.QueueGlyph
import app.mimi.player.ui.queue.QueueIcon
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun PaperSheetState.editClassification(library: LibraryCore, work: Work) {
    val initial = library.classification.value
    if (work.id !in initial.editable || initial.facets.isEmpty()) return
    var saving by mutableStateOf(false)
    var drafts by mutableStateOf<List<FacetDraft>>(emptyList())
    show("编辑分类", canDismiss = { !saving }, footer = {
        val current by library.classification.collectAsState()
        val context = LocalContext.current
        val command = rememberSheetCommand()
        val canSave = !saving && work.id in current.editable && drafts.any { it.selected != it.index.original }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(PressTheme.colors.hair))
        Row(Modifier.padding(horizontal = 21.dp).padding(top = 8.dp, bottom = 30.dp),
            verticalAlignment = Alignment.CenterVertically) {
            PressText(current.status(work.id), PressType.Meta, Modifier.weight(1f),
                color = if (work.id in current.rejected) PressTint.Persimmon.colors(PressTheme.colors.dark).deep else PressTheme.colors.sec)
            PressCatalogButton("保存", {
                if (!saving && work.id in library.classification.value.editable) {
                    saving = true
                    command {
                        try {
                            val changes = classificationEdits(drafts)
                            if (changes.isNotEmpty()) {
                                library.editClassification(work.id, changes)
                                close()
                                Toast.makeText(context, "分类已保存", Toast.LENGTH_SHORT).show()
                            }
                        } finally {
                            saving = false
                        }
                    }
                }
            }, Modifier.widthIn(min = 84.dp), CatalogControl.Footer, enabled = canSave)
        }
    }) {
        LaunchedEffect(Unit) {
            drafts = withContext(Dispatchers.Default) {
                val collator = Collator.getInstance(Locale.CHINA) as RuleBasedCollator
                collator.setNumericCollation(true)
                collator.freeze()
                val order = Comparator<String> { a, b -> collator.compare(a, b) }
                initial.facets.map {
                    FacetDraft(FacetIndex(it, initial.byWork[work.id]?.get(it.id).orEmpty(), order))
                }
            }
        }
        var active by remember { mutableIntStateOf(initial.facets.indexOfFirst { it.id == "topic" }.coerceAtLeast(0)) }
        Column(Modifier.padding(horizontal = 1.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            PressStyledText(hiddenWorkTitle(work), PressTheme.typography.meta.copy(fontSize = 15.sp, lineHeight = 21.sp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                initial.facets.forEachIndexed { i, facet ->
                    PressCatalogButton(facet.label, { active = i }, kind = CatalogControl.Tag, selected = active == i, enabled = !saving)
                }
            }
            drafts.getOrNull(active)?.let { facet ->
                key(facet.index.id) {
                    FacetEditor(facet, !saving) { updated ->
                        if (!saving) drafts = drafts.map { if (it.index === updated.index) updated else it }
                    }
                }
            }
        }
    }
}

@Composable
private fun FacetEditor(facet: FacetDraft, enabled: Boolean, update: (FacetDraft) -> Unit) {
    val suggestions by key(facet) {
        produceState(emptyList<Tag>()) { value = withContext(Dispatchers.Default) { facet.suggestions() } }
    }
    Column(Modifier.fillMaxWidth().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PressStyledText("已选标签", PressTheme.typography.body.copy(
            fontSize = 16.sp, lineHeight = 20.8.sp, fontWeight = FontWeight.Bold), Modifier.padding(top = 2.dp, bottom = (7f / 3f).dp).offset(y = (-1).dp))
        if (facet.selected.isEmpty()) PressText("未标注", PressType.Meta)
        else TagButtons(facet.selected.map(facet::tag), true, enabled) { update(facet.remove(it)) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CatalogField("搜索或新建标签", facet.input, 96, enabled, "搜索或新建标签",
                submit = { if (enabled) update(facet.add()) }, search = true, modifier = Modifier.weight(1f)) {
                update(facet.search(it))
            }
            PressCatalogButton("添加", { update(facet.add()) }, enabled = enabled && facet.canAdd)
        }
        if (suggestions.isNotEmpty()) {
            TagButtons(suggestions.take(facet.limit), false, enabled) { update(facet.select(it)) }
            if (suggestions.size > facet.limit) {
                PressCatalogButton("显示更多", { update(facet.copy(limit = facet.limit + 24)) }, kind = CatalogControl.More, enabled = enabled)
            }
        }
    }
}

@Composable
private fun TagButtons(tags: List<Tag>, selected: Boolean, enabled: Boolean, toggle: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        tags.forEach { tag ->
            val action = if (selected) "移除" else "添加"
            PressCatalogButton(tag.label, { toggle(tag.key) }, Modifier.semantics { contentDescription = "$action ${tag.label}" },
                kind = CatalogControl.Tag, selected = selected, enabled = enabled, icon = { color, size ->
                    Box(Modifier.offset(y = (1f / 3f).dp)) {
                        QueueGlyph(if (selected) QueueIcon.Close else QueueIcon.Plus, color, size)
                    }
                })
        }
    }
}
