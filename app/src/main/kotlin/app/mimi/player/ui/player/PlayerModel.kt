package app.mimi.player.ui.player

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap

/** Data for the selected track. A track change and a playback sample are independently delivered. */
@Immutable
data class PlayerModel(
    val workId: String,
    val trackId: String,
    val title: String,
    val album: String,
    val trackIndex: Int,
    val trackCount: Int,
    val durationMs: Long,
    val albumTitle: String = album,
    val albumIsList: Boolean = false,
    val catalogNumber: String? = null,
    val nextTitle: String? = null,
    val favorite: Boolean = false,
    val cover: ImageBitmap? = null,
    val disc: PlayerDiscArtwork? = null,
    val canGoPrevious: Boolean = trackIndex > 0,
    val canGoNext: Boolean = trackIndex + 1 < trackCount,
    val printedSleeve: Boolean = false,
)

/** Predecoded album artwork and visual bounds in the host window, excluding shadows. */
@Immutable
data class PlayerFlightOrigin(
    val coverBoundsPx: Rect,
    val cover: ImageBitmap?,
    val discBoundsPx: Rect? = null,
    val discAngleDegrees: Float = 0f,
    val disc: PlayerDiscArtwork? = null,
    val motionAlreadyMarked: Boolean = false,
    val takeoffNanos: Long = System.nanoTime(),
    val coverIsPrint: Boolean = false,
)

@Immutable
data class PlayerActions(
    val onClose: () -> Unit,
    val onQueue: (Rect) -> Unit,
    val onAlbum: () -> Unit,
    val onFavorite: () -> Unit,
    val onToggle: () -> Unit,
    val onPrevious: () -> Unit,
    val onNext: () -> Unit,
    val onSeek: (Long) -> Unit,
    val onRepeat: () -> Unit,
    val onSleep: (Rect) -> Unit,
    val onEnableSpectrum: (() -> Unit)? = null,
    val onFlightStarted: () -> Unit = {},
    val onFlightProgress: ((Float) -> Unit)? = null,
    val onFlightFinished: () -> Unit = {},
    val onCollapseProgress: ((Float) -> Unit)? = null,
)
