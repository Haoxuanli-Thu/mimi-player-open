package app.mimi.player.ui.catalog

import app.mimi.player.core.Classification
import app.mimi.player.core.ClassificationEdit
import app.mimi.player.core.ClassificationFacet
import java.text.Normalizer

private val separators = Regex("[,，\\r\\n]+")
private val spaces = Regex("[\\s\\p{Z}\\uFEFF]+")
private fun String.trimLabel() = trim { it.isWhitespace() || it == '\uFEFF' }

internal fun splitCatalogTags(text: String) =
    text.split(separators).map { it.trimLabel() }.filter(String::isNotEmpty)

/** HTML maxlength counts UTF-16 code units. Limit the insertion, keeping text after the cursor. */
internal fun limitedInput(previous: String, next: String, limit: Int): String {
    if (next.length <= limit || next.length < previous.length) return next
    val prefix = previous.commonPrefixWith(next)
    val suffix = previous.drop(prefix.length).commonSuffixWith(next.drop(prefix.length))
    val room = limit - prefix.length - suffix.length
    if (room <= 0) return previous
    val inserted = next.substring(prefix.length, prefix.length + room).dropLastWhile(Char::isHighSurrogate)
    return prefix + inserted + suffix
}

private fun normalize(text: String) =
    Normalizer.normalize(text, Normalizer.Form.NFKC).trimLabel().lowercase()

internal fun Classification.status(workId: String): String = when (rejected[workId]) {
    "work_not_found" -> "电脑端找不到这部作品"
    "invalid_tag" -> "有标签未同步"
    else -> if (workId in pending) "待同步" else ""
}

internal data class Tag(val key: String, val label: String, val value: String = key) {
    val normalized = normalize(label)
}

/** Built on a worker dispatcher. Only the selected keys and newly typed tags change on input. */
internal class FacetIndex(facet: ClassificationFacet, assigned: List<String>, comparator: Comparator<String>) {
    val id = facet.id
    val label = facet.label
    val values = facet.values.mapValues { (key, label) -> Tag(key, label) }
    val original = assigned.filter(values::containsKey).toSet()
    val byName = values.values.reversed().associateBy { it.normalized }
    val order = compareBy<Tag, String>(comparator, Tag::label)
    val sorted = values.values.sortedWith(order)
}

internal data class FacetDraft(
    val index: FacetIndex,
    val selected: Set<String> = index.original,
    val created: Map<String, Tag> = emptyMap(),
    val input: String = "",
    val limit: Int = 12,
) {
    private val query = normalize(input)
    private val exact = index.byName[query] ?: created["new:$query"]
    val canAdd = query.isNotEmpty() && (exact == null || exact.key !in selected)

    fun tag(key: String) = created[key] ?: index.values.getValue(key)

    fun suggestions(): List<Tag> {
        val terms = query.split(spaces).filter(String::isNotEmpty)
        val matches = index.sorted.asSequence().filter { tag ->
            tag.key !in selected && terms.all(tag.normalized::contains)
        }.take(limit + 1).toList()
        val extras = created.values.filter { tag ->
            tag.key !in selected && terms.all(tag.normalized::contains)
        }
        return if (extras.isEmpty()) matches else (matches + extras).sortedWith(index.order).take(limit + 1)
    }

    fun search(text: String) = copy(input = text, limit = 12)
    fun select(key: String) = copy(selected = selected + key, input = "", limit = 12)
    fun remove(key: String) = copy(selected = selected - key)
    fun add(): FacetDraft {
        if (!canAdd) return this
        exact?.let { return select(it.key) }
        // The server derives the persistent value from the label. Never send the local draft key.
        val tag = Tag("new:$query", input.trimLabel(), value = "")
        return copy(created = created + (tag.key to tag)).select(tag.key)
    }

    fun changes(): List<ClassificationEdit> = buildList {
        fun edit(key: String, present: Boolean) {
            val tag = tag(key)
            add(ClassificationEdit(index.id, tag.value, tag.label, present))
        }
        for (key in index.original) if (key !in selected) edit(key, false)
        for (key in selected) if (key !in index.original) edit(key, true)
    }
}

internal fun classificationEdits(facets: List<FacetDraft>): List<ClassificationEdit> =
    facets.flatMap { it.changes() }.also { require(it.size <= 64) { "一次最多修改 64 个标签" } }
