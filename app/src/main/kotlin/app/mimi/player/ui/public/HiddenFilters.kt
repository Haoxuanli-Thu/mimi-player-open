package app.mimi.player.ui.public

import app.mimi.player.core.Classification
import app.mimi.player.core.ClassificationFacet
import app.mimi.player.core.Work
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

internal const val Unassigned = "@unassigned"
internal enum class QuickFilter(val label: String) {
    All("全部"), Captioned("双语字幕"), Uncaptioned("无字幕"), Favorite("收藏")
}

internal data class HiddenFilters(
    val quick: QuickFilter = QuickFilter.All,
    val tags: Map<String, String> = emptyMap(),
    val values: Map<String, Set<String>> = emptyMap(),
    val dimension: String = "",
    val allTopics: Boolean = true,
) {
    val count get() = tags.size + values.values.sumOf { it.size } + if (quick == QuickFilter.All) 0 else 1

    fun clear() = HiddenFilters(dimension = dimension, allTopics = allTopics)

    fun toggleTag(tag: FilterOption) = copy(tags = if (tag.key in tags) tags - tag.key else tags + (tag.key to tag.label))

    fun toggle(facet: ClassificationFacet, key: String, merged: Boolean): HiddenFilters {
        val selected = values[facet.id].orEmpty()
        val next = when {
            key in selected -> selected - key
            !requiresAll(facet, merged) -> selected + key
            key == Unassigned -> setOf(key)
            else -> selected - Unassigned + key
        }
        return copy(values = if (next.isEmpty()) values - facet.id else values + (facet.id to next))
    }

    fun matchTopics(all: Boolean): HiddenFilters {
        val selected = values["topic"].orEmpty()
        return copy(allTopics = all, values = if (all && selected.size > 1)
            values + ("topic" to selected - Unassigned) else values)
    }

    fun requiresAll(facet: ClassificationFacet, merged: Boolean) =
        if (merged && facet.id == "topic") allTopics else facet.matchAll

    fun summary(facets: List<ClassificationFacet>) = buildList {
        values.forEach { (id, keys) ->
            val facet = facets.find { it.id == id } ?: return@forEach
            add(facet.label + "：" + keys.joinToString("、") { facet.values[it] ?: "未标注" })
        }
        if (tags.isNotEmpty()) add("标签：" + tags.values.joinToString("、"))
        if (quick != QuickFilter.All) add(quick.label)
    }.joinToString(" · ")
}

internal data class FilterOption(val key: String, val label: String, val count: Int)

internal fun normalizedTag(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFKC).trim().lowercase(Locale.ROOT)

private val numericParts = Regex("[0-9]+|[^0-9]+")

/** Match the catalog's zh-CN numeric collation, including numbered installments. */
private fun Collator.compareLabels(left: String, right: String): Int {
    val a = numericParts.findAll(left).iterator()
    val b = numericParts.findAll(right).iterator()
    while (a.hasNext() && b.hasNext()) {
        val first = a.next().value
        val second = b.next().value
        val delta = if (first[0] in '0'..'9' && second[0] in '0'..'9') {
            val x = first.trimStart('0')
            val y = second.trimStart('0')
            if (x.length != y.length) x.length - y.length else x.compareTo(y)
        } else compare(first, second)
        if (delta != 0) return delta
    }
    return a.hasNext().compareTo(b.hasNext())
}

/** Quick counts and tags use the whole tab. Facet choices reflect the other selections. */
internal class HiddenFilterIndex(
    private val pool: List<Work>,
    val classification: Classification,
    private val captioned: Set<String>,
) {
    private val tags = pool.associate { work -> work.id to work.catalog.tags.map(::normalizedTag).toSet() }
    private val used = HashSet<String>()
    private val assigned = classification.byWork.mapValues { (_, byFacet) ->
        buildMap<String, Set<String>> {
            for (facet in classification.facets) {
                val valid = byFacet[facet.id]?.filterTo(linkedSetOf()) { it in facet.values }.orEmpty()
                if (valid.isNotEmpty()) {
                    put(facet.id, valid)
                    used.add(facet.id)
                }
            }
        }
    }
    val facets = classification.facets.filter { it.id in used }
    val quickCounts = mapOf(
        QuickFilter.All to pool.size,
        QuickFilter.Favorite to pool.count { it.favorite },
        QuickFilter.Captioned to pool.count { it.id in captioned },
        QuickFilter.Uncaptioned to pool.count { it.id !in captioned },
    )
    private val labels = linkedMapOf<String, String>()
    private val counts = buildMap<String, Int> {
        for (work in pool) for (tag in work.catalog.tags) {
            val key = normalizedTag(tag)
            labels.putIfAbsent(key, tag)
            put(key, getOrDefault(key, 0) + 1)
        }
    }
    private val sortedTags = options(labels, counts, emptySet())

    fun valid(filters: HiddenFilters): HiddenFilters {
        val selection = buildMap<String, Set<String>> {
            filters.values.forEach { (id, keys) ->
                val facet = facets.find { it.id == id } ?: return@forEach
                val valid = keys.filterTo(linkedSetOf()) { it == Unassigned || it in facet.values }
                if (valid.size > 1 && filters.requiresAll(facet, classification.mergedContentTags)) valid.remove(Unassigned)
                if (valid.isNotEmpty()) put(id, valid)
            }
        }
        return filters.copy(values = selection)
    }

    fun results(filters: HiddenFilters, search: Set<String>? = null, except: String? = null): List<Work> {
        val required = facets.filter { it.id != except && it.id in filters.values }
        return pool.filter { work ->
            (search == null || work.id in search) &&
                when (filters.quick) {
                    QuickFilter.All -> true
                    QuickFilter.Favorite -> work.favorite
                    QuickFilter.Captioned -> work.id in captioned
                    QuickFilter.Uncaptioned -> work.id !in captioned
                } && tags.getValue(work.id).containsAll(filters.tags.keys) && required.all { facet ->
                    val selected = filters.values.getValue(facet.id)
                    val actual = assigned[work.id]?.get(facet.id)
                    when {
                        actual == null -> Unassigned in selected
                        filters.requiresAll(facet, classification.mergedContentTags) -> actual.containsAll(selected)
                        else -> actual.any { it in selected }
                    }
                }
        }
    }

    fun tagOptions(filters: HiddenFilters): List<FilterOption> {
        if (filters.tags.keys.all { it in counts }) return sortedTags
        val missing = filters.tags.filterKeys { it !in counts }
        return sortedTags + options(missing, emptyMap(), missing.keys)
    }

    fun choices(filters: HiddenFilters, facet: ClassificationFacet, search: Set<String>? = null): List<FilterOption> {
        val selected = filters.values[facet.id].orEmpty()
        val intersect = filters.requiresAll(facet, classification.mergedContentTags) && Unassigned !in selected
        val counts = mutableMapOf<String, Int>()
        for (work in results(filters, search, facet.id)) {
            val values = assigned[work.id]?.get(facet.id) ?: setOf(Unassigned)
            if (intersect && !values.containsAll(selected)) continue
            for (key in values) counts[key] = counts.getOrDefault(key, 0) + 1
        }
        return options(facet.values, counts, selected)
    }

    private fun options(names: Map<String, String>, counts: Map<String, Int>, selected: Set<String>): List<FilterOption> {
        val order = Collator.getInstance(Locale.CHINA)
        return (counts.keys + selected).map { FilterOption(it, names[it] ?: "未标注", counts[it] ?: 0) }
            .sortedWith(compareBy<FilterOption> { it.key == Unassigned }.thenByDescending { it.count }
                .thenComparator { a, b -> order.compareLabels(a.label, b.label) })
    }
}
