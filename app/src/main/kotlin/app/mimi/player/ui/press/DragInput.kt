package app.mimi.player.ui.press

import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.platform.LocalView

/** Deliver drag samples without waiting for Android's next batched input frame.
 * Compose still owns touch slop, cancellation, velocity and nested scrolling. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Modifier.unbufferedDragInput(): Modifier {
    val view = LocalView.current
    return motionEventSpy { event ->
        if (event.actionMasked == MotionEvent.ACTION_DOWN && event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) {
            view.requestUnbufferedDispatch(event)
        }
    }
}
