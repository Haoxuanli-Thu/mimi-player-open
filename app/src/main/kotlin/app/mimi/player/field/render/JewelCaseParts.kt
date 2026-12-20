package app.mimi.player.field.render

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Rest geometry in the same centred, y-up, z-toward-camera coordinates as CaseCamera.
 * All points are packed xyz, in case-width units. No pose, projection or artwork is baked in.
 * Both the shelf instance buffer and the opening projection use these same vertices.
 */
internal object JewelCaseParts {
    const val MM = 1f / 142f
    private const val MID_Z = (CaseMaterial.LID_TOP + CaseMaterial.TRAY_BACK) * .5f
    const val HINGE_X = -.5f + .006f
    const val HINGE_Z = (CaseMaterial.LID_TOP + CaseMaterial.LID_BACK) * .5f - MID_Z
    const val CENTER_X = CaseMaterial.DISC_CENTER_X - .5f
    private const val HALF_HEIGHT = CaseMaterial.HEIGHT * .5f
    private const val LID_OUT = CaseMaterial.LID_TOP - MID_Z
    private const val LID_IN = CaseMaterial.LID_BACK - MID_Z
    private const val PLATE_BACK = LID_OUT - 1.1f * MM
    private const val RAIL = CaseMaterial.RIM_WIDTH
    private const val PAGE = CaseMaterial.BOOKLET * .5f
    private const val PAGE_CENTER = LID_IN + .0045f
    private const val PAGE_HALF_THICKNESS = .0035f
    const val PAPER_EDGE_GAIN = .9f

    // Eight corners per solid. Map each face TL, TR, BR, BL. Reading the reverse from
    // its free edge toward the hinge keeps a printed track list upright, not mirrored.
    val outside = intArrayOf(0, 1, 2, 3)
    val inside = intArrayOf(5, 4, 7, 6)
    val walls = arrayOf(
        intArrayOf(4, 5, 1, 0), intArrayOf(1, 5, 6, 2),
        intArrayOf(3, 2, 6, 7), intArrayOf(4, 0, 3, 7),
    )

    // The clear face is thinner than its raised perimeter. Keep the centre open on
    // the inner side so the booklet sits between the rails, not on the outer glass.
    val plate = box(-.5f, .5f, HALF_HEIGHT, LID_OUT, PLATE_BACK)
    val rails = arrayOf(
        box(-.5f, -.5f + RAIL, HALF_HEIGHT, PLATE_BACK, LID_IN),
        box(.5f - RAIL, .5f, HALF_HEIGHT, PLATE_BACK, LID_IN),
        box(-.5f + RAIL, .5f - RAIL, HALF_HEIGHT, PLATE_BACK, LID_IN, HALF_HEIGHT - RAIL),
        box(-.5f + RAIL, .5f - RAIL, -HALF_HEIGHT + RAIL, PLATE_BACK, LID_IN, -HALF_HEIGHT),
    )
    val booklet = box(
        CENTER_X - PAGE, CENTER_X + PAGE, PAGE,
        PAGE_CENTER + PAGE_HALF_THICKNESS, PAGE_CENTER - PAGE_HALF_THICKNESS,
    )

    const val TRAY_Z = CaseMaterial.TRAY_FRONT - MID_Z
    const val CD_RADIUS = CaseMaterial.DISC_DIAMETER * .5f
    const val BORE = CD_RADIUS * .125f
    const val RIM_H = .012f
    const val RIM_W = .02f
    const val FLOOR = TRAY_Z - RIM_H
    const val CD_FRONT = FLOOR + .0015f
    const val CD_BACK = CD_FRONT - 1.2f * MM
    const val CD_LIFT = CaseMaterial.DISC_LIFT
    const val TOOTH_RADIUS = .036f
    const val TOOTH_HEIGHT = .013f
    const val NOTCH = .15f
    val tray = box(-.5f, .5f, HALF_HEIGHT, FLOOR, CaseMaterial.TRAY_BACK - MID_Z)
    // The raised perimeter is split for the thumb. The narrow bevel overhangs the
    // recessed well, so its top and bottom rails are painted before the disc.
    val rim = arrayOf(
        box(-.5f, -.5f + RIM_W, HALF_HEIGHT, TRAY_Z, FLOOR),
        box(.5f - RIM_W, .5f, HALF_HEIGHT, TRAY_Z, FLOOR, NOTCH / 2),
        box(.5f - RIM_W, .5f, -NOTCH / 2, TRAY_Z, FLOOR, -HALF_HEIGHT),
        box(-.5f + RIM_W, .5f - RIM_W, HALF_HEIGHT, TRAY_Z, FLOOR, HALF_HEIGHT - RIM_W),
        box(-.5f + RIM_W, .5f - RIM_W, -HALF_HEIGHT + RIM_W, TRAY_Z, FLOOR, -HALF_HEIGHT),
    )
    val discFace = floatArrayOf(
        CENTER_X - CD_RADIUS, CD_RADIUS, CD_FRONT, CENTER_X + CD_RADIUS, CD_RADIUS, CD_FRONT,
        CENTER_X + CD_RADIUS, -CD_RADIUS, CD_FRONT, CENTER_X - CD_RADIUS, -CD_RADIUS, CD_FRONT,
    )

    // Used by the hub detail pass at bake time. The top and side relief travels
    // with one small texture, rather than twelve draw calls per frame.
    val rosette = Array(12) { index ->
        val angle = index * PI / 6
        val c = cos(angle).toFloat()
        val s = sin(angle).toFloat()
        val points = box(TOOTH_RADIUS - .008f, TOOTH_RADIUS + .008f, .0045f, FLOOR + TOOTH_HEIGHT, FLOOR)
        for (i in points.indices step 3) {
            val x = points[i]
            val y = points[i+1]
            points[i] = CENTER_X + x*c - y*s
            points[i+1] = x*s + y*c
        }
        points
    }
    val knuckles = arrayOf(
        box(-.5f, -.472f, HALF_HEIGHT - .002f, LID_IN, LID_IN - .032f, HALF_HEIGHT - .046f),
        box(-.5f, -.472f, -HALF_HEIGHT + .046f, LID_IN, LID_IN - .032f, -HALF_HEIGHT + .002f),
    )

    private fun box(left: Float, right: Float, top: Float, front: Float, back: Float, bottom: Float = -top) =
        floatArrayOf(
            left, top, front, right, top, front, right, bottom, front, left, bottom, front,
            left, top, back, right, top, back, right, bottom, back, left, bottom, back,
        )
}
