package app.mimi.player.ui.public

import java.text.Normalizer
import java.util.BitSet
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class PublicSearchIndex private constructor(
    private val source: List<PublicAlbum>,
    private val locale: Locale,
    private val albumNames: SubstringIndex,
    private val trackNames: SubstringIndex,
    private val trackAlbums: IntArray,
    private val trackPositions: IntArray,
) {
    suspend fun search(albums: List<PublicAlbum>, query: String): PublicMatches {
        val terms = normalize(query, locale).split(searchWhitespace).filter(String::isNotEmpty)
        if (terms.isEmpty()) return PublicMatches()
        val albumMatches = albumNames.matches(terms)
        if (albumMatches.isEmpty()) return PublicMatches(albumMatches)
        val trackMatches = buildList {
            trackNames.visitMatches(terms) { index ->
                val album = albums[trackAlbums[index]]
                add(PublicTrackMatch(album, album.tracks[trackPositions[index]]))
                size < 40
            }
        }
        return PublicMatches(albumMatches, trackMatches)
    }

    private fun canReuse(albums: List<PublicAlbum>, locale: Locale): Boolean =
        this.locale == locale && source.size == albums.size && source.indices.all { i ->
            val before = source[i]
            val after = albums[i]
            before === after || (before.id == after.id && before.title == after.title &&
                before.game == after.game && before.tracks == after.tracks)
        }

    companion object {
        suspend fun prepare(albums: List<PublicAlbum>, previous: PublicSearchIndex?): PublicSearchIndex {
            val locale = Locale.getDefault()
            if (previous != null && previous.canReuse(albums, locale)) return previous
            val job = currentCoroutineContext()
            val trackCount = albums.sumOf { it.tracks.size }
            val albumNames = SubstringIndex.Builder(albums.size)
            val trackNames = SubstringIndex.Builder(trackCount)
            val trackAlbums = IntArray(trackCount)
            val trackPositions = IntArray(trackCount)
            var trackOrdinal = 0
            for ((albumIndex, album) in albums.withIndex()) {
                job.ensureActive()
                val names = buildString {
                    append(normalize(album.game, locale))
                    append('\n')
                    append(normalize(album.title, locale))
                    for ((trackIndex, track) in album.tracks.withIndex()) {
                        val name = normalize(track.title, locale)
                        trackNames.add(name)
                        trackAlbums[trackOrdinal] = albumIndex
                        trackPositions[trackOrdinal++] = trackIndex
                        append('\n')
                        append(name)
                    }
                }
                albumNames.add(names)
            }
            return PublicSearchIndex(albums, locale, albumNames.build(), trackNames.build(), trackAlbums, trackPositions)
        }
    }

}

internal class PublicMatches(
    val albums: IntArray? = null,
    val tracks: List<PublicTrackMatch> = emptyList(),
) {
    val hasTerms: Boolean get() = albums != null
}

/** A packed UTF-16 gram points to sorted document ordinals in catalog order. */
internal class SubstringIndex private constructor(
    private val names: List<String>,
    private val postings: Map<Long, Posting>,
) {
    suspend fun matches(terms: List<String>): IntArray {
        terms.singleOrNull()?.exactGram()?.let { return postings[it]?.ordinals ?: noOrdinals }
        val plan = matching(terms) ?: return noOrdinals
        if (plan.verify.isEmpty()) {
            if (plan.required.isEmpty()) return plan.base.ordinals
            val baseBits = plan.base.bits
            if (baseBits != null && plan.required.all { it.bits != null }) {
                val common = baseBits.clone() as BitSet
                for (posting in plan.required) common.and(checkNotNull(posting.bits))
                if (common == baseBits) return plan.base.ordinals
                var ordinal = common.nextSetBit(0)
                return IntArray(common.cardinality()) {
                    ordinal.also { ordinal = common.nextSetBit(ordinal + 1) }
                }
            }
        }
        val result = OrdinalList()
        visit(plan) { result.add(it); true }
        return result.toArray()
    }

    suspend fun visitMatches(terms: List<String>, next: (Int) -> Boolean) {
        matching(terms)?.let { visit(it, next) }
    }

    private suspend fun visit(plan: MatchPlan, next: (Int) -> Boolean) {
        val coroutine = currentCoroutineContext()
        for ((index, id) in plan.base.ordinals.withIndex()) {
            if ((index and 63) == 0) coroutine.ensureActive()
            if (plan.required.all { id in it } && plan.verify.all { it in names[id] } && !next(id)) return
        }
    }

    private fun matching(terms: List<String>): MatchPlan? {
        val required = LinkedHashMap<Long, Posting>()
        val verify = ArrayList<String>()
        for (term in terms) {
            if (term.isEmpty()) return null
            val width = term.gramWidth()
            if (width != term.length) verify.add(term)
            for (start in 0..term.length - width) {
                val gram = term.gram(start, width)
                required[gram] = postings[gram] ?: return null
            }
        }
        val base = required.values.minByOrNull { it.ordinals.size } ?: return null
        return MatchPlan(base, required.values.filter { it !== base }, verify)
    }

    /** Save ordering for dense exact grams while the catalog is prepared. */
    suspend fun rankDenseTerms(
        workNames: SubstringIndex,
        exactNames: Map<String, Set<Int>>,
    ): Map<Long, IntArray> {
        val coroutine = currentCoroutineContext()
        val exactGrams = exactNames.entries.mapNotNull { (name, ordinals) ->
            name.exactGram()?.let { it to ordinals }
        }.toMap()
        return buildMap {
            for ((gram, posting) in postings) {
                if (posting.bits == null) continue
                coroutine.ensureActive()
                val title = workNames.postings[gram]?.ordinals ?: noOrdinals
                val exact = exactGrams[gram].orEmpty()
                val combined = posting.ordinals
                if (exact.isEmpty() && (title.isEmpty() || title.size == combined.size)) {
                    put(gram, combined)
                    continue
                }
                val ranked = IntArray(combined.size)
                var exactAt = 0
                var titleAt = title.count { it in exact }
                var trackAt = title.size
                var nextTitle = 0
                for (ordinal in combined) {
                    when {
                        title.getOrNull(nextTitle) != ordinal -> ranked[trackAt++] = ordinal
                        ordinal in exact -> {
                            ranked[exactAt++] = ordinal
                            nextTitle++
                        }
                        else -> {
                            ranked[titleAt++] = ordinal
                            nextTitle++
                        }
                    }
                }
                put(gram, ranked)
            }
        }
    }

    private class MatchPlan(val base: Posting, val required: List<Posting>, val verify: List<String>)

    private class Posting(val ordinals: IntArray, documentCount: Int) {
        val bits = if (ordinals.size >= 64 && ordinals.size >= documentCount / 16) {
            BitSet(documentCount).apply { ordinals.forEach { set(it) } }
        } else null

        operator fun contains(ordinal: Int) = bits?.get(ordinal) ?: (ordinals.binarySearch(ordinal) >= 0)
    }

    class Builder(expectedDocuments: Int) {
        private val names = ArrayList<String>(expectedDocuments)
        private val postings = HashMap<Long, OrdinalList>()

        fun add(name: String) {
            val ordinal = names.size
            names.add(name)
            for (start in name.indices) {
                if (name[start].isSearchWhitespace()) continue
                var ascii = true
                for (width in 1..minOf(MAX_ASCII_GRAM_LENGTH, name.length - start)) {
                    val letter = name[start + width - 1]
                    if (letter.isSearchWhitespace()) break
                    ascii = ascii && letter.code < 128
                    if (width > MAX_GRAM_LENGTH && !ascii) break
                    postings.getOrPut(name.gram(start, width), ::OrdinalList).add(ordinal)
                }
            }
        }

        fun build(): SubstringIndex = SubstringIndex(names, postings.mapValues { Posting(it.value.toArray(), names.size) })
    }
}

private class OrdinalList {
    private var values = IntArray(4)
    private var size = 0

    fun add(ordinal: Int) {
        if (size > 0 && values[size - 1] == ordinal) return
        if (size == values.size) values = values.copyOf(size * 2)
        values[size++] = ordinal
    }

    fun toArray(): IntArray = if (size == 0) noOrdinals else values.copyOf(size)
}

private const val MAX_GRAM_LENGTH = 3
private const val MAX_ASCII_GRAM_LENGTH = 5
private val noOrdinals = IntArray(0)
private val searchWhitespace = Regex("[\\s\\p{Z}\\uFEFF]+")
private fun normalize(value: String, locale: Locale): String =
    Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(locale)

private fun Char.isSearchWhitespace(): Boolean =
    this == ' ' || this == '\t' || this == '\r' || this == '\n'

private fun String.gram(start: Int, width: Int): Long {
    if (width > MAX_GRAM_LENGTH) {
        var ascii = 0L
        for (i in start until start + width) ascii = (ascii shl 8) or this[i].code.toLong()
        return (width.toLong() shl 48) or ascii
    }
    var key = width.toLong()
    for (i in start until start + width) key = (key shl 16) or this[i].code.toLong()
    return key
}

private fun String.gramWidth(): Int =
    if (length > MAX_GRAM_LENGTH && all { it.code < 128 }) minOf(length, MAX_ASCII_GRAM_LENGTH)
    else minOf(length, MAX_GRAM_LENGTH)

internal fun String.exactGram(): Long? =
    if (isNotEmpty() && gramWidth() == length && none { it.isSearchWhitespace() }) gram(0, length) else null
