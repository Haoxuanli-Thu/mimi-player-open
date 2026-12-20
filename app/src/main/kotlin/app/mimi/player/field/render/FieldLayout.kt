package app.mimi.player.field.render

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Scene index prepared once on a worker. Only the renderer mutates the cases' animation state. */
internal class FieldLayout(scene: FieldScene) {
    val lanes = scene.lanes.filter { it.items.isNotEmpty() }
    val laneIds = lanes.mapIndexed { index, lane -> lane.id to index }.toMap()
    val remembered = IntArray(lanes.size) { scene.rememberedRows[lanes[it].id] ?: -1 }
    val titles = lanes.mapIndexed { index, lane -> TextKey(AtlasKind.Title, lane.id, lane.title, index + 1) }
    val glyphs = lanes.mapIndexed { index, lane -> TextKey(AtlasKind.Glyph, lane.id, clipAnnotation(lane.title), index + 1) }
    private val tracks = HashMap<String, MutableMap<String, FieldCase>>()
    private val gaps = lanes.map(::sectionGaps)
    private val side = if (lanes.size <= 4) 1 else if (lanes.size <= 8) 2 else 3
    val firstLane = -side
    val lastLane = lanes.lastIndex + side
    private val firstCase = IntArray(lanes.size + 2 * side + 1)
    val cases: List<FieldCase>
    val widestZ = lanes.indices.maxOfOrNull { -rowZ(it, (min(lanes[it].items.size, 24) - 1).toDouble()) } ?: 0.0
    private val laneDepths = DoubleArray(lanes.size) { -rowZ(it, lanes[it].items.lastIndex.toDouble()) }
    val expanded: Boolean
    val latestAssembly: Double

    init {
        val pad = if (lanes.size <= 4) 1 else 3
        val minRows = ((lanes.maxOfOrNull { it.items.size } ?: 1) + pad).coerceIn(4, 18)
        cases = buildList {
            for (l in firstLane..lastLane) {
                firstCase[l + side] = size
                val lane = lanes.getOrNull(l)
                val rows = lane?.items?.size ?: 0
                var section = 0
                for (r in 0 until max(minRows, rows + pad)) {
                    val track = lane?.items?.getOrNull(r)
                    if (lane != null) {
                        while (section + 1 < lane.sections.size && lane.sections[section + 1].start <= r) section++
                    }
                    val owner = track?.projectId ?: lane?.id
                    val cover = track?.cover ?: lane?.sections?.getOrNull(section)?.cover ?: lane?.cover
                    val label = if (track == null) null else TextKey(
                        AtlasKind.Label, "$owner|${track.id}", track.title, track.number?.takeIf { it != 0 } ?: r + 1,
                    )
                    val sleeve = FieldCase(l, r, track != null, rowZ(l, r.toDouble()), cover, label)
                    add(sleeve)
                    if (track != null) {
                        val projectId = track.projectId ?: lane.id
                        tracks.getOrPut(projectId, ::HashMap)[track.id] = sleeve
                        if (projectId != lane.id) tracks.getOrPut(lane.id, ::HashMap).putIfAbsent(track.id, sleeve)
                    }
                }
            }
            firstCase[firstCase.lastIndex] = size
        }
        expanded = cases.size > LEGACY_CASE_LIMIT
        val maxRows = max(minRows, (lanes.maxOfOrNull { it.items.size } ?: 0) + pad)
        val across = (lanes.size + side - 1) * 2.6
        latestAssembly = if (expanded) 2.5 else .67 + .028 * sqrt(maxRows.toDouble() * maxRows + across * across)
    }

    fun locate(project: String?, track: String?): FieldCase? = tracks[project]?.get(track)

    fun caseAt(lane: Int, row: Int): FieldCase? {
        if (lane !in firstLane..lastLane || row < 0) return null
        val i = firstCase[lane + side] + row
        return if (i < firstCase[lane + side + 1]) cases[i] else null
    }

    fun rowZ(lane: Int, row: Double): Double {
        val g = gaps.getOrNull(lane) ?: return -row * ROW
        val lower = floor(row)
        val a = g[lower.toInt().coerceIn(0, g.lastIndex)]
        val b = g[ceil(row).toInt().coerceIn(0, g.lastIndex)]
        return -(row * ROW + SECTION_GAP * (a + (b - a) * clamp(row - lower)))
    }

    fun hasGaps(lane: Int) = gaps.getOrNull(lane) != null

    fun rowAtZ(lane: Int, z: Double): Double {
        val g = gaps.getOrNull(lane) ?: return -z / ROW
        var lo = -z / ROW - SECTION_GAP / ROW * g.last() - 1
        var hi = -z / ROW + 1
        repeat(30) {
            val mid = (lo + hi) / 2
            if (rowZ(lane, mid) > z) lo = mid else hi = mid
        }
        return (lo + hi) / 2
    }

    fun laneStart(lane: Int) = firstCase[lane + side]
    fun laneEnd(lane: Int) = firstCase[lane + side + 1]

    fun overviewDepthLimit(lane: Double): Double {
        if (lanes.isEmpty()) return 0.0
        // Consider the lane centers inside the same seven-lane window used by the overview camera.
        val first = if (lanes.size <= 7) 0.0 else lane.coerceIn(3.0, lanes.size - 4.0) - 3
        val end = floor(first + min(lanes.size, 7) - 1).toInt()
        var deepest = 0.0
        for (index in ceil(first).toInt()..end) deepest = max(deepest, laneDepths[index])
        return max(0.0, deepest - widestZ)
    }

    /** Global case index of the first position at this depth or farther back. */
    fun lowerAtZ(lane: Int, z: Double): Int {
        var lo = laneStart(lane)
        var hi = laneEnd(lane)
        while (lo < hi) {
            val middle = (lo + hi) ushr 1
            if (cases[middle].z > z) lo = middle + 1 else hi = middle
        }
        return lo
    }

    private fun sectionGaps(lane: FieldLane): IntArray? {
        if (lane.sections.size < 2) return null
        var section = 0
        return IntArray(lane.items.size) { row ->
            while (section + 1 < lane.sections.size && lane.sections[section + 1].start <= row) section++
            section
        }
    }

    companion object {
        private const val LEGACY_CASE_LIMIT = 2048
    }
}
