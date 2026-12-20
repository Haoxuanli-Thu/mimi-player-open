package app.mimi.player.field.render

/** GL-thread values used by both the instanced draw and the matching ray-pick snapshot. */
internal class CaseNeighbours {
    var hero: FieldHit? = null
    var amount = 0.0

    fun shift(lane: Int): Double {
        val selected = hero ?: return 0.0
        return (lane - selected.lane).coerceIn(-1, 1) * CaseMaterial.RETREAT_PUSH * amount
    }

    fun tilt(lane: Int, row: Int): Double {
        val selected = hero ?: return 0.0
        if (lane != selected.lane || row >= selected.row) return 0.0
        return amount * CaseMaterial.RETREAT_LEAN
    }
}
