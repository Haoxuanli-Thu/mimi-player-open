package app.mimi.benchmark

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.roundToLong
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Real two-finger events for the field overview path. Coordinates are display pixels. */
internal fun pinchField(x: Float, y: Float, start: Float, end: Float, durationMs: Long) {
    val input = InstrumentationRegistry.getInstrumentation().uiAutomation
    require(x > start && x > end && y > 0 && start > 0 && end > 0 && durationMs in 80..900)
    val down = SystemClock.uptimeMillis()
    val properties = Array(2) { index -> MotionEvent.PointerProperties().apply {
        id = index
        toolType = MotionEvent.TOOL_TYPE_FINGER
    } }
    val centerY = y
    val coordinates = Array(2) { MotionEvent.PointerCoords().apply { pressure = 1f; size = 1f; this.y = centerY } }
    fun emit(action: Int, count: Int, distance: Float) {
        coordinates[0].x = x - distance
        coordinates[1].x = x + distance
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, count, properties, coordinates,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try { check(input.injectInputEvent(event, true)) { "Android rejected the two-finger gesture" } }
        finally { event.recycle() }
    }
    val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
    emit(MotionEvent.ACTION_DOWN, 1, start)
    emit(MotionEvent.ACTION_POINTER_DOWN or second, 2, start)
    val steps = 12
    for (step in 1..steps) {
        val expected = down + (durationMs * step.toDouble() / steps).roundToLong()
        SystemClock.sleep((expected - SystemClock.uptimeMillis()).coerceAtLeast(0L))
        emit(MotionEvent.ACTION_MOVE, 2, start + (end - start) * step / steps)
    }
    emit(MotionEvent.ACTION_POINTER_UP or second, 2, end)
    emit(MotionEvent.ACTION_UP, 1, end)
}

class GateGestureSmoke {
    @Test fun pinch() {
        val params = InstrumentationRegistry.getArguments().getString("mimiGatePinch")
        assumeTrue(params != null)
        val values = requireNotNull(params).split(',').map(String::toFloat)
        require(values.size == 5)
        pinchField(values[0], values[1], values[2], values[3], values[4].toLong())
    }
}
