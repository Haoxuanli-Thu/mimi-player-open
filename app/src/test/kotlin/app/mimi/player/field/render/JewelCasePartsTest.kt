package app.mimi.player.field.render

import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JewelCasePartsTest {
    private val parts = JewelCaseParts

    @Test fun closedBookletFitsBetweenThePlateAndRails() = with(parts) {
        val left = rails[0][3]
        val right = rails[1][0]
        val top = rails[2][7]
        val bottom = rails[3][1]
        for (i in booklet.indices step 3) {
            assertTrue(booklet[i] > left && booklet[i] < right)
            assertTrue(booklet[i + 1] > bottom && booklet[i + 1] < top)
            assertTrue(booklet[i + 2] < plate[14] && booklet[i + 2] > rails[0][14])
        }
        assertEquals(120f, (booklet[3] - booklet[0]) / MM, .02f)
        assertEquals(booklet[3] - booklet[0], booklet[1] - booklet[7], .00001f)
        assertEquals(.007f, booklet[2] - booklet[14], .00001f)
        assertEquals(rails[0][14] + .0045f, (booklet[2] + booklet[14]) * .5f, .00001f)
    }

    @Test fun innerPageReadsLeftToRightWhenViewedFromInside() = with(parts) {
        for (i in 0..3) {
            val front = 3 * outside[i]
            val back = 3 * inside[i]
            assertEquals(booklet[front] - CENTER_X, CENTER_X - booklet[back], .00001f)
            assertEquals(booklet[front + 1], booklet[back + 1], 0f)
            assertTrue(booklet[front + 2] > booklet[back + 2])
        }
    }

    @Test fun discFitsInsideRecessAndClearsNotch() = with(parts) {
        assertEquals(120f, 2f * CD_RADIUS / MM, .02f)
        assertEquals(.0015f, CD_FRONT - FLOOR, .00001f)
        assertEquals(.0105f, TRAY_Z - CD_FRONT, .00001f)
        assertTrue(CENTER_X - CD_RADIUS > CaseMaterial.HINGE - .5f)
        assertTrue(CENTER_X + CD_RADIUS < .5f - RIM_W)
        assertTrue(CD_RADIUS < CaseMaterial.HEIGHT * .5f)
        assertEquals(NOTCH, rim[1][7] - rim[2][1], .00001f)
        assertEquals(22.72f, CD_LIFT / MM, .001f)
    }

    @Test fun twelveTeethStandThroughTheBoreAndClearTheClosedLid() = with(parts) {
        assertEquals(12, rosette.size)
        assertEquals(15f, 2f * BORE / MM, .002f)
        for (tooth in rosette) {
            for (j in tooth.indices step 3) {
                assertTrue(hypot(tooth[j] - CENTER_X, tooth[j+1]) < BORE)
                assertTrue(tooth[j+2] < rails[0][14])
            }
            assertTrue(tooth[2] > CD_FRONT)
            assertEquals(FLOOR, tooth[14], 0f)
        }
    }

    @Test fun solidFacesShareEachEdgeWithOppositeWinding() = with(parts) {
        val edges = mutableSetOf<Pair<Int, Int>>()
        for (face in listOf(outside, inside, *walls)) {
            for (i in face.indices) assertTrue(edges.add(face[i] to face[(i + 1) % 4]))
        }
        assertEquals(24, edges.size)
        for ((a, b) in edges) assertTrue((b to a) in edges)
    }
}
