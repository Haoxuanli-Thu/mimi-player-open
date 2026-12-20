package app.mimi.player.ui.public

import app.mimi.player.core.Classification
import app.mimi.player.core.IndexedRows
import app.mimi.player.core.LibrarySnapshot
import app.mimi.player.core.Track
import app.mimi.player.core.Work
import app.mimi.player.core.WorkMediaFacts
import app.mimi.player.ui.press.PressPrint
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private val titlePrefix = Regex("^\\s*[\\[(【（]?\\s*(?:RJ|BJ|VJ)[\\s_-]*\\d{5,}\\s*[\\])】）]?\\s*[-—_:：]*\\s*", RegexOption.IGNORE_CASE)
private val numberPattern = Regex("(?:rj|bj|vj)[\\s_-]*\\d{5,}", RegexOption.IGNORE_CASE)
private val numberSeparator = Regex("[\\s_-]+")
private val queryNumberSeparator = Regex("\\b(rj|bj|vj)[\\s_-]+(?=\\d)")
private val hiddenSearchWhitespace = Regex("[\\s\\p{Z}\\uFEFF]+")

fun hiddenWorkTitle(work: Work): String = work.catalog.shortTitle.ifEmpty {
    work.catalog.titleZh.ifEmpty { work.title.replaceFirst(titlePrefix, "").trim().ifEmpty { work.title } }
}

fun hiddenCatalogNumber(work: Work): String = work.catalog.number.ifEmpty {
    numberPattern.find(Normalizer.normalize(work.title, Normalizer.Form.NFKC))?.value.orEmpty()
}.replace(numberSeparator, "").uppercase(Locale.ROOT)

fun hiddenTrackTitle(track: Track): String = track.displayTitle.ifEmpty { track.title }

internal class HiddenShelfWork(val work: Work, epoch: Long) {
    val id = work.id
    val title = hiddenWorkTitle(work)
    val number = hiddenCatalogNumber(work)
    val artwork = work.artworkSource(epoch)
    val print = PressPrint.forWork(id, title, number)
    val glyph = PressPrint.firstGlyph(title)
    val trackCount = work.tracks.size
    private val captions = work.tracks.count { it.subtitles.isNotEmpty() }
    val trackMeta = "$trackCount 轨"

    fun captionMeta(facts: WorkMediaFacts?): String {
        val count = facts?.captionedTracks ?: captions
        val captions = if (count > 0) "字幕 $count" else "无字幕"
        return " · $captions" + if (facts?.hasVideo == true) " · 视频" else ""
    }
}

internal class HiddenShelfCatalog private constructor(
    private val snapshot: LibrarySnapshot,
    val favoritesOnly: Boolean,
    val rows: IndexedRows<HiddenShelfWork>,
    val resume: HiddenResume?,
) {
    fun filtered(ids: Set<String>) = HiddenShelfCatalog(snapshot, favoritesOnly,
        IndexedRows.from(rows.filter { it.id in ids }, HiddenShelfWork::id), null)

    companion object {
        fun prepare(snapshot: LibrarySnapshot, favorites: Boolean, previous: HiddenShelfCatalog?): HiddenShelfCatalog {
            val old = previous?.takeIf { it.snapshot.epoch == snapshot.epoch && it.favoritesOnly == favorites }
            val changes = old?.let { snapshot.changedWorksSince(it.snapshot) }
            val rows = if (old != null && changes != null && (!favorites || changes.all { (old.rows.row(it.id) != null) == it.favorite })) {
                var updated = old.rows
                for (work in changes) if (updated.row(work.id) != null) {
                    updated = updated.replace(work.id, HiddenShelfWork(work, snapshot.epoch))
                }
                updated
            } else {
                val visible = snapshot.works.asSequence()
                    .filter { !favorites || it.favorite }
                    .map { work ->
                        old?.rows?.row(work.id)?.takeIf { it.work === work } ?: HiddenShelfWork(work, snapshot.epoch)
                    }.toList()
                IndexedRows.from(visible, HiddenShelfWork::id)
            }
            val resume = if (favorites) null else rows.asSequence().mapNotNull { row ->
                val saved = row.work.resume?.takeIf { it.positionMs > 0 } ?: return@mapNotNull null
                val index = row.work.trackIndex(saved.trackId)
                val track = row.work.tracks.getOrNull(index) ?: return@mapNotNull null
                HiddenResume(row, track, index, saved.positionMs)
            }.maxByOrNull { it.row.work.lastPlayedMs }
            return HiddenShelfCatalog(snapshot, favorites, rows, resume)
        }
    }
}

internal data class HiddenResume(val row: HiddenShelfWork, val track: Track, val index: Int, val positionMs: Long)
internal data class HiddenTrackHit(val row: HiddenShelfWork, val track: Track)
internal class HiddenMatches(val rows: IntArray, val tracks: List<HiddenTrackHit>)

/** Candidate works come from the same packed postings used for the public shelf. Track postings
 * are searched only inside a candidate work's range, preserving the rank and track order. */
internal class HiddenSearchIndex private constructor(
    private val rows: List<HiddenShelfWork>,
    private val classification: Classification,
    private val exactWorks: Map<String, Set<Int>>,
    private val workTexts: List<String>,
    private val trackTexts: List<String>,
    private val trackStarts: IntArray,
    private val workNames: SubstringIndex,
    private val worksAndTracks: SubstringIndex,
    private val trackNames: SubstringIndex,
    private val denseRanks: Map<Long, IntArray>,
) {
    suspend fun search(query: String, current: List<HiddenShelfWork>, allowed: Set<String>? = null): HiddenMatches? {
        val exact = searchable(query).trim()
        val terms = exact.split(hiddenSearchWhitespace).filter(String::isNotEmpty)
        if (terms.isEmpty()) return null
        val candidates = worksAndTracks.matches(terms)
        if (candidates.isEmpty()) return HiddenMatches(candidates, emptyList())
        val coroutine = currentCoroutineContext()
        val trackTerms = terms.map { TrackTerm(it, trackNames.matches(listOf(it))) }
            .sortedBy { it.ordinals.size }
        val ranked = terms.singleOrNull()?.exactGram()?.let(denseRanks::get)
            ?: rank(candidates, exact, terms, trackTerms)
        val matches = if (allowed == null) ranked else ranked.filter { current[it].id in allowed }.toIntArray()
        val hits = buildList {
            if (trackTerms.all { it.ordinals.isEmpty() }) return@buildList
            for (workIndex in matches) {
                coroutine.ensureActive()
                val row = current[workIndex]
                visitMatchingTracks(workIndex, trackTerms) { trackIndex ->
                    add(HiddenTrackHit(row, row.work.tracks[trackIndex]))
                    size < 40
                }
                if (size == 40) break
            }
        }
        return HiddenMatches(matches, hits)
    }

    private suspend fun rank(
        candidates: IntArray,
        exact: String,
        terms: List<String>,
        trackTerms: List<TrackTerm>,
    ): IntArray {
        val titleMatches = workNames.matches(terms)
        val exactMatches = exactWorks[exact].orEmpty()
        if (exactMatches.isEmpty() && titleMatches.contentEquals(candidates)) return candidates

        val coroutine = currentCoroutineContext()
        val singleTerm = terms.size == 1
        val ranked = Array(3) { ArrayList<Int>() }
        var nextTitle = 0
        for (workIndex in candidates) {
            coroutine.ensureActive()
            if (titleMatches.getOrNull(nextTitle) == workIndex) {
                ranked[if (workIndex in exactMatches) 0 else 1].add(workIndex)
                nextTitle++
            } else if (singleTerm || visitMatchingTracks(workIndex, trackTerms) { false }) {
                ranked[2].add(workIndex)
            }
        }
        return ranked.flatMap { it }.toIntArray()
    }

    private fun visitMatchingTracks(
        work: Int,
        trackTerms: List<TrackTerm>,
        consume: (Int) -> Boolean,
    ): Boolean {
        val workText = workTexts[work]
        // Every match must appear in the rarest posting not already satisfied by the work.
        // If the work supplies every term, only tracks containing at least one term are hits.
        val required = trackTerms.firstOrNull { it.text !in workText }
        val candidates = if (required == null) trackTerms else listOf(required)
        val start = trackStarts[work]
        val end = trackStarts[work + 1]
        val positions = IntArray(candidates.size) { i ->
            val at = candidates[i].ordinals.binarySearch(start)
            if (at >= 0) at else -at - 1
        }
        var found = false
        while (true) {
            var next = end
            for (i in candidates.indices) next = minOf(next, candidates[i].ordinals.getOrElse(positions[i]) { end })
            if (next >= end) return found
            for (i in candidates.indices) {
                if (candidates[i].ordinals.getOrElse(positions[i]) { end } == next) positions[i]++
            }
            if (required == null || trackTerms.all { it.text in workText || it.text in trackTexts[next] }) {
                found = true
                if (!consume(next - start)) return true
            }
        }
    }

    private class TrackTerm(val text: String, val ordinals: IntArray)

    private fun compatible(current: List<HiddenShelfWork>): Boolean = rows === current ||
        (rows.size == current.size && rows.indices.all { i ->
            val previous = rows[i].work
            val next = current[i].work
            previous === next || (previous.id == next.id && previous.title == next.title &&
                previous.artist == next.artist && previous.game == next.game && previous.catalog == next.catalog &&
                previous.tracks === next.tracks)
        })

    companion object {
        suspend fun prepare(
            rows: List<HiddenShelfWork>, previous: HiddenSearchIndex?, classification: Classification = Classification(),
        ): HiddenSearchIndex {
            if (previous != null && previous.classification === classification && previous.compatible(rows)) return previous
            val coroutine = currentCoroutineContext()
            val count = rows.sumOf { it.trackCount }
            val workTexts = ArrayList<String>(rows.size)
            val trackTexts = ArrayList<String>(count)
            val trackStarts = IntArray(rows.size + 1)
            val exactWorks = HashMap<String, MutableSet<Int>>()
            val workIndex = SubstringIndex.Builder(rows.size)
            val nameIndex = SubstringIndex.Builder(rows.size)
            val trackIndex = SubstringIndex.Builder(count)
            val facets = classification.facets.associateBy { it.id }
            for ((index, row) in rows.withIndex()) {
                coroutine.ensureActive()
                val work = row.work
                exactWorks.getOrPut(searchable(row.title), ::HashSet).add(index)
                if (row.number.isNotEmpty()) exactWorks.getOrPut(searchable(row.number), ::HashSet).add(index)
                val text = searchable(buildString {
                    append(row.title).append(' ').append(row.number).append(' ')
                    append(work.title).append(' ').append(work.artist).append(' ').append(work.game).append(' ')
                    append(work.catalog.titleZh).append(' ').append(work.catalog.titleOriginal).append(' ')
                    work.catalog.tags.forEach { append(it).append(' ') }
                    classification.byWork[work.id]?.forEach { (facet, ids) ->
                        val labels = facets[facet]?.values ?: return@forEach
                        ids.forEach { labels[it]?.let { label -> append(label).append(' ') } }
                    }
                })
                workTexts.add(text)
                nameIndex.add(text)
                trackStarts[index] = trackTexts.size
                val document = buildString {
                    append(text)
                    for (track in work.tracks) {
                        val name = searchable(hiddenTrackTitle(track) + " " + track.title)
                        trackTexts.add(name)
                        trackIndex.add(name)
                        append('\n').append(name)
                    }
                }
                workIndex.add(document)
            }
            trackStarts[rows.size] = trackTexts.size
            val workNames = nameIndex.build()
            val worksAndTracks = workIndex.build()
            return HiddenSearchIndex(rows, classification, exactWorks, workTexts, trackTexts,
                trackStarts, workNames, worksAndTracks, trackIndex.build(),
                worksAndTracks.rankDenseTerms(workNames, exactWorks))
        }
    }
}

private fun searchable(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC)
    .lowercase(Locale.ROOT).replace(queryNumberSeparator, "\$1")
