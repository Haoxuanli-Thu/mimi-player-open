package app.mimi.player.ui.player

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import app.mimi.player.core.MediaCore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class PlayerSpectrumInput(
    val sample: State<PlayerSpectrumSample?>?,
    val enable: (() -> Unit)?,
)

@Composable
internal fun rememberPlayerSpectrum(media: MediaCore, visible: Boolean, playing: Boolean): PlayerSpectrumInput {
    val permission by media.spectrumPermission.collectAsState()
    val scope = rememberCoroutineScope()
    val control = remember(media) { Mutex() }
    val capture = visible && playing && permission
    val frames = remember(media) {
        media.spectrum.map { levels ->
            PlayerSpectrumSample(
                FloatArray(levels.size) { (levels[it] / 100f).coerceIn(0f, 1f) },
                SystemClock.elapsedRealtimeNanos(),
            )
        }.flowOn(Dispatchers.Default)
    }
    LaunchedEffect(media, capture) {
        if (!capture) return@LaunchedEffect
        try {
            control.withLock { media.setSpectrum(true) }
            awaitCancellation()
        } finally {
            withContext(NonCancellable) {
                control.withLock { runCatching { media.setSpectrum(false) } }
            }
        }
    }
    val enable = remember(media, visible, permission) {
        if (!visible || permission) null else ({
            scope.launch {
                control.withLock {
                    if (media.spectrumPermission.value) return@withLock
                    try {
                        media.setSpectrum(true, ask = true)
                    } finally {
                        // A grant is asynchronous. The visible playback effect owns capture after it arrives.
                        withContext(NonCancellable) { runCatching { media.setSpectrum(false) } }
                    }
                }
            }
            Unit
        })
    }
    return PlayerSpectrumInput(if (capture) frames.collectAsState(null) else null, enable)
}
