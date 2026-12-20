package app.mimi.player.ui.player

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** One handoff per field launch. The player publishes its actual projected quad (window px)
 * directly from the draw pass, so the flight also lands correctly with custom insets and fonts. */
internal class DiscHandoff(val workId: String, val trackId: String) {
    val corners = FloatArray(8)
    val sleeveQuad = FloatArray(8)
    var measured = false
    var visible = false
    var spin = 0f
    var chrome by androidx.compose.runtime.mutableFloatStateOf(0f)
    // The parked deck must not acquire audio samples or redraw an invisible strip.
    val controlsVisible by androidx.compose.runtime.derivedStateOf { chrome >= .01f }
    var reveal by androidx.compose.runtime.mutableFloatStateOf(0f)
    var inFlight by mutableStateOf(true)
    var landing by androidx.compose.runtime.mutableFloatStateOf(0f)
    var angle = 0f
    var waiting = Float.NaN
    var seed: PlayerDiscArtwork? = null
    var artwork: PlayerDiscArtwork? = null

    fun target(quad: FloatArray, x: Float, y: Float, turn: Float, arc: Float, disc: PlayerDiscArtwork?) {
        for (i in 0..7) corners[i] = quad[i] + if (i % 2 == 0) x else y
        angle = turn
        waiting = arc
        artwork = disc
        measured = true
    }
}

internal val LocalDiscHandoff = compositionLocalOf<DiscHandoff?> { null }
