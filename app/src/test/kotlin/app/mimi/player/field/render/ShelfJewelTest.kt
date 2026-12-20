package app.mimi.player.field.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfJewelTest {
    private val data = ShelfJewel.vertices
    private val stride = ShelfJewel.STRIDE

    @Test fun onlyPrintedCoversHaveSeparateNightKeys() {
        val keys = FieldPrintKeys()
        assertEquals("41:work:1", keys.resolve("41:work:1", true))
        val blank = FieldPrintKeys.LIGHT + "41:work:1"
        assertEquals(blank, keys.resolve(blank, false))
        assertEquals(FieldPrintKeys.DARK + "41:work:1", keys.resolve(blank, true))
        assertTrue(keys.resolve(blank, true) === keys.resolve(blank, true))
    }

    @Test fun closedAssemblyMatchesTheOpeningPartsAtRest() {
        val depth = CaseMaterial.LID_TOP - CaseMaterial.TRAY_BACK
        fun checkFace(part: FloatArray, material: Int) {
            val hits = (data.indices step stride).filter { data[it + 8] == material.toFloat() }
            assertEquals(6, hits.size)
            for (i in hits) {
                val u = data[i+6].toInt()
                val v = data[i+7].toInt()
                val j = (if (v == 0) u else 3-u) * 3
                assertEquals(part[j], data[i], .000001f)
                assertEquals(part[j+1], (data[i+1] - .5f) * CaseMaterial.HEIGHT, .000001f)
                assertEquals(part[j+2], data[i+2] * depth, .000001f)
            }
        }
        checkFace(JewelCaseParts.plate, ShelfJewel.GLASS)
        checkFace(JewelCaseParts.booklet, ShelfJewel.COVER)
        checkFace(JewelCaseParts.tray, ShelfJewel.TRAY)
    }

    @Test fun printedEdgesReadInTheSameDirectionAsTheMovingSpine() {
        for (i in data.indices step stride) {
            if (data[i+8] != ShelfJewel.LABEL.toFloat()) continue
            val u = data[i+6]
            val v = data[i+7]
            val side = data[i+3]
            if (side == 0f) {
                assertEquals(data[i] + .5f, u, .00001f)
            } else {
                assertEquals(if (side > 0) 1f-data[i+1] else data[i+1], u, .00001f)
            }
            assertEquals(if (side == 0f) data[i+2] > 0f else data[i+2] < 0f, v == 1f)
        }
    }

    @Test fun visibleFacesWindOutwardAndOnlyGlassBlends() {
        assertEquals(data.size, (ShelfJewel.opaqueCount + ShelfJewel.GLASS_VERTICES) * stride)
        for (i in data.indices step 3 * stride) {
            val j = i + stride
            val k = j + stride
            val ax = data[j] - data[i]
            val ay = data[j+1] - data[i+1]
            val az = data[j+2] - data[i+2]
            val bx = data[k] - data[i]
            val by = data[k+1] - data[i+1]
            val bz = data[k+2] - data[i+2]
            val dot = (ay*bz - az*by)*data[i+3] + (az*bx - ax*bz)*data[i+4] + (ax*by - ay*bx)*data[i+5]
            assertTrue("triangle at $i", dot > 0f)
            assertEquals(i >= ShelfJewel.opaqueCount * stride, data[i+8] == ShelfJewel.GLASS.toFloat())
        }
    }
}
