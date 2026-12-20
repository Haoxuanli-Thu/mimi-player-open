package app.mimi.player.ui.public

import androidx.compose.runtime.Immutable

@Immutable
data class PublicPlayRequest(
    val albumId: String,
    val trackId: String,
    val resume: Boolean,
)

sealed interface PublicAction {
    data object Back : PublicAction
    data object OpenSettings : PublicAction
    data object ToggleField : PublicAction
    data object ConnectLibrary : PublicAction
    data object TogglePlayback : PublicAction
    data class SetSearch(val open: Boolean) : PublicAction
    data class SelectTab(val tab: PublicTab) : PublicAction
    data class OpenAlbum(val albumId: String, val origin: AlbumCoverAnchor? = null) : PublicAction
    data class OpenGame(val game: String, val initialAlbumId: String? = null) : PublicAction
    data class ToggleFavorite(val albumId: String) : PublicAction
    data class AlbumMore(val albumId: String) : PublicAction
    data class AlbumOffline(val albumId: String) : PublicAction
    data class OpenPlayer(val origin: AlbumCoverAnchor? = null) : PublicAction
    data class PlayAndOpen(val request: PublicPlayRequest) : PublicAction
    data class PlayRecentChain(val albumIds: List<String>) : PublicAction
}

internal fun PublicAlbum.availableTrack(playback: PublicPlayback): String? {
    val current = playback.trackId.takeIf { playback.albumId == id }
    return sequenceOf(current, resumeTrackId)
        .filterNotNull()
        .firstOrNull { candidate -> tracks.any { it.id == candidate } }
        ?: tracks.firstOrNull()?.id
}
