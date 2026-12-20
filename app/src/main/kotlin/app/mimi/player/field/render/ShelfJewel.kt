package app.mimi.player.field.render

/** One immutable, closed assembly for every shelf slot. Depth and height are normalized
 * exactly as in CaseCamera.pose at lift=0. The opaque pass can reject hidden surfaces early.
 * The lid is a separate, last six vertices so it can blend over the inset booklet. */
internal object ShelfJewel {
    const val STRIDE = 9
    const val GLASS_VERTICES = 6
    const val COVER = 0
    const val BACK = 1
    const val LABEL = 2
    const val TRAY = 3
    const val EDGE = 4
    const val BEVEL = 5
    const val PAGES = 6
    const val PIN = 7
    const val GLASS = 8
    private const val DEPTH = CaseMaterial.LID_TOP - CaseMaterial.TRAY_BACK
    private val triangles = intArrayOf(3, 2, 1, 3, 1, 0)
    val vertices = assemble()
    val opaqueCount = vertices.size / STRIDE - GLASS_VERTICES

    private fun assemble(): FloatArray = with(JewelCaseParts) {
        val packed = FloatArray(64 * 6 * STRIDE)
        var n = 0
        fun face(part: FloatArray, material: Int, side: Int = -1) {
            val corners = when (side) {
                -1 -> outside
                -2 -> inside
                else -> walls[side]
            }
            for (i in triangles) {
                val j = corners[i] * 3
                packed[n++] = part[j]
                packed[n++] = .5f + part[j+1] / CaseMaterial.HEIGHT
                packed[n++] = part[j+2] / DEPTH
                packed[n++] = when (side) { 1 -> 1f; 3 -> -1f; else -> 0f }
                packed[n++] = when (side) { 0 -> 1f; 2 -> -1f; else -> 0f }
                packed[n++] = when (side) { -1 -> 1f; -2 -> -1f; else -> 0f }
                // Side labels run along the long edge, like JewelMesh.walls.
                val uv = when (side) { 1 -> (4-i)%4; 3 -> (6-i)%4; else -> i }
                packed[n++] = if (uv == 1 || uv == 2) 1f else 0f
                packed[n++] = if (uv >= 2) 1f else 0f
                packed[n++] = material.toFloat()
            }
        }

        // Most of the tray is hidden behind the paper. Submit the page first.
        face(booklet, COVER)
        for (i in walls.indices) face(booklet, PAGES, i)
        for (i in walls.indices) face(plate, EDGE, i)
        val railSides = intArrayOf(3, 1, 0, 2)
        for ((i, rail) in rails.withIndex()) {
            face(rail, EDGE)
            face(rail, EDGE, railSides[i])
        }
        for (pin in knuckles) {
            face(pin, PIN)
            for (i in walls.indices) face(pin, EDGE, i)
        }
        val rimSides = intArrayOf(3, 1, 1, 0, 2)
        for ((i, bar) in rim.withIndex()) {
            face(bar, BEVEL)
            face(bar, BEVEL, rimSides[i])
        }
        face(tray, TRAY)
        for (i in walls.indices) face(tray, if (i == 2) BEVEL else LABEL, i)
        face(tray, BACK, -2)
        face(plate, GLASS)
        packed.copyOf(n)
    }
}
