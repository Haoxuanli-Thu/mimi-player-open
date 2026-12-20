package app.mimi.player.field.render

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Bounded first-view working set prepared alongside the scene index. */
internal class FieldWarmup(scene: FieldScene, layout: FieldLayout, width: Int, height: Int, density: Double) {
    val covers: List<String>
    val fullCovers: List<String>
    val title: TextKey?

    init {
        val selection = scene.selection
        val item = selection?.let { layout.locate(it.projectId ?: it.laneId, it.trackId) }
        val lane = selection?.let { layout.laneIds[it.laneId] } ?: item?.lane ?: 0
        title = layout.titles.getOrNull(lane)
        if (layout.lanes.isEmpty()) {
            covers = emptyList()
            fullCovers = emptyList()
        } else {
            val row = item?.takeIf { it.lane == lane }?.row ?: max(0, layout.remembered[lane])
            val selectedZ = layout.rowZ(lane, row.toDouble())
            val camera = FieldCamera().apply {
                this.width = max(1, width)
                this.height = max(1, height)
                this.density = density
                update(lane.toDouble(), selectedZ, 0.0, layout.lanes.size, layout.widestZ)
                measureFootprint()
            }
            val left = max(0, min(lane - 3, floor((camera.minX - 1.0) / LANE).toInt()))
            val right = min(layout.lanes.lastIndex, max(lane + 3, ceil((camera.maxX + 1.0) / LANE).toInt()))
            val front = max(selectedZ + 2, camera.maxZ + 1.0)
            val back = min(selectedZ - 4, camera.minZ - 1.0)
            val keys = LinkedHashSet<String>()
            layout.caseAt(lane, row)?.cover?.let(keys::add)
            val distance = max(lane - left, right - lane)
            for (d in 0..distance) {
                collect(layout, lane - d, left, right, front, back, keys)
                if (d != 0) collect(layout, lane + d, left, right, front, back, keys)
                if (keys.size >= COVER_BUDGET) break
            }
            covers = keys.toList()
            fullCovers = covers.take(8)
        }
    }

    private fun collect(layout: FieldLayout, lane: Int, left: Int, right: Int, front: Double, back: Double, keys: MutableSet<String>) {
        if (keys.size >= COVER_BUDGET || lane !in left..right) return
        val first = layout.lowerAtZ(lane, front)
        val last = min(layout.laneEnd(lane), layout.lowerAtZ(lane, back) + 1)
        for (i in first until last) {
            val sleeve = layout.cases[i]
            if (sleeve.real) sleeve.cover?.let(keys::add)
            if (keys.size >= COVER_BUDGET) return
        }
    }

    private companion object {
        const val COVER_BUDGET = 64
    }
}
