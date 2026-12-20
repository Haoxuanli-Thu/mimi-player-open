package app.mimi.player.field.ui

import android.os.Trace
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.util.fastFirstOrNull
import app.mimi.player.BuildConfig
import app.mimi.player.ui.press.unbufferedDragInput

/** Optional instrumentation witness that a real down reached the active field. */
internal object FieldPointerAudit {
    @Volatile
    var onDown: (() -> Unit)? = null
}

@Composable
internal fun Modifier.fieldPointers(interaction: FieldInteraction, enabled: Boolean): Modifier {
    if (!enabled) return this
    return unbufferedDragInput().pointerInput(interaction) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val scale = density
            val width = size.width / scale
            var pinching = false
            var touchedByMultiplePointers = false
            var released = false
            var lastTime = down.uptimeMillis
            var last = down.position
            down.consume()
            traceFieldInput("mimi:field:pointer-down") {
                if (BuildConfig.BUILD_TYPE == "qa") FieldPointerAudit.onDown?.invoke()
                interaction.begin(last.x / scale, last.y / scale)
            }
            try {
                do {
                    val event = awaitPointerEvent()
                    val changes = event.changes
                    var first: PointerInputChange? = null
                    var second: PointerInputChange? = null
                    var primary: PointerInputChange? = null
                    lastTime = changes.firstOrNull()?.uptimeMillis ?: lastTime
                    for (index in changes.indices) {
                        val change = changes[index]
                        lastTime = maxOf(lastTime, change.uptimeMillis)
                        if (change.id == down.id) primary = change
                        if (change.pressed) {
                            if (first == null) first = change
                            else if (second == null) second = change
                        }
                    }
                    if (first != null && second != null) {
                        val span = (first.position - second.position).getDistance() / scale
                        if (!pinching && !touchedByMultiplePointers) {
                            pinching = true
                            touchedByMultiplePointers = true
                            interaction.beginPinch(span)
                        } else if (pinching && event.type == PointerEventType.Move) {
                            interaction.movePinch(span, lastTime)
                        }
                    } else if (pinching) {
                        pinching = false
                        interaction.endPinch(lastTime)
                    } else if (!touchedByMultiplePointers && primary != null) {
                        last = primary.position
                        if (primary.pressed && event.type == PointerEventType.Move) {
                            if (primary.position != primary.previousPosition) {
                                interaction.move(last.x / scale, last.y / scale, lastTime, width)
                            }
                        } else if (!primary.pressed && primary.previousPressed) {
                            released = true
                            interaction.end(last.x / scale, last.y / scale, width, scale, tapped = !primary.isConsumed)
                        }
                    }
                    for (index in changes.indices) changes[index].consume()
                } while (first != null)
            } finally {
                if (pinching) interaction.endPinch(lastTime)
                if (!released && !touchedByMultiplePointers) {
                    interaction.end(last.x / scale, last.y / scale, width, scale, tapped = false)
                }
            }
        }
    }.pointerInput(interaction) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type != PointerEventType.Scroll) continue
                val change = event.changes.firstOrNull() ?: continue
                val delta = change.scrollDelta
                interaction.scroll(delta.x / density, delta.y / density, event.keyboardModifiers.isCtrlPressed)
                change.consume()
            }
        }
    }
}

internal fun interface RailTipPosition {
    fun update(position: Float)
}

internal fun Modifier.railPointers(
    interaction: FieldInteraction,
    enabled: Boolean,
    tipPosition: RailTipPosition,
): Modifier {
    if (!enabled) return this
    return pointerInput(interaction) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val width = size.width / density
            down.consume()
            traceFieldInput("mimi:field:rail-down") {
                interaction.beginRail(down.position.x / density, width, down.uptimeMillis)
                tipPosition.update(down.position.x)
            }
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.fastFirstOrNull { it.id == down.id } ?: break
                    change.consume()
                    if (!change.pressed) break
                    if (change.position != change.previousPosition) {
                        interaction.moveRail(change.position.x / density, width, change.uptimeMillis)
                        tipPosition.update(change.position.x)
                    }
                }
            } finally {
                interaction.endRail()
                tipPosition.update(Float.NaN)
            }
        }
    }
}

internal inline fun traceFieldInput(name: String, action: () -> Unit) {
    Trace.beginSection(name)
    try {
        action()
    } finally {
        Trace.endSection()
    }
}
