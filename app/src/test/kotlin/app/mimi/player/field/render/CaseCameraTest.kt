package app.mimi.player.field.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaseCameraTest {
    private val camera = CaseCamera(
        636f, 1386f, 4000f, 0f, .8f, -8f, 1f, 1f, .15f,
        0f, 1f, 0f, 0f, 0f, 0f, 1f,
    )
    private val points = FloatArray(8)

    @Test fun lodExtentsAndPresentationShareTheSameCamera() {
        camera.pose(1272f, 2772f, 0f, 0f, 0f)
        camera.project(points, 0, -.5f, CaseMaterial.HEIGHT * .5f, 0f)
        camera.project(points, 1, .5f, -CaseMaterial.HEIGHT * .5f, 0f)
        assertEquals(386f, points[0], .01f)
        assertEquals(736f, points[1], .01f)
        assertEquals(500f, points[2] - points[0], .01f)
        assertEquals(500f, points[3] - points[1], .01f)
        camera.pose(1272f, 2772f, 1f, 1f, 0f)
        camera.project(points, 0, -.5f, 0f, 0f)
        camera.project(points, 1, .5f, 0f, 0f)
        camera.project(points, 2, 0f, 0f, 0f)
        camera.project(points, 3, 0f, 0f, -.08f)
        assertEquals(636f, points[4], .01f)
        assertEquals(2772f * CaseMaterial.PRESENT_Y, points[5], .01f)
        assertTrue(points[2] - points[0] in 925f..990f)
        assertTrue(kotlin.math.abs(points[6] - points[4]) > 15f)
    }

    @Test fun shiftedPoseLeavesRoomForTheHingeAndKeepsTheDiscInFront() {
        camera.pose(1272f, 2772f, 1f, 1f, 1f)
        camera.project(points, 0, -.5f, 0f, 0f)
        assertEquals(1272f * CaseMaterial.SPREAD_X, points[0], .02f)
        assertEquals(2772f * CaseMaterial.SPREAD_Y, points[1], .02f)
        val r = CaseMaterial.DISC_DIAMETER / 2f
        for (i in 0..1) {
            val z = i * CaseMaterial.DISC_LIFT
            camera.project(points, 2*i, -r, 0f, z)
            camera.project(points, 2*i+1, r, 0f, z)
        }
        assertTrue(points.all { it.isFinite() })
        assertTrue((points[0] + points[2]) * .5f > 636f)
        assertTrue(points[6] - points[4] > points[2] - points[0])
    }
}
