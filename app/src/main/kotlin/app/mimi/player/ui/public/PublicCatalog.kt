package app.mimi.player.ui.public

import androidx.compose.runtime.Immutable

enum class PublicTab(val title: String, val searchLabel: String) {
    Ost("原声架", "搜索原声"),
    Ambient("环境音", "搜索环境音"),
    Favorites("收藏", "搜索收藏"),
}

enum class PublicOstView(val title: String) {
    Games("按游戏"),
    Albums("全部专辑"),
    Favorites("收藏"),
}

enum class PublicAlbumKind { Ost, Ambient }

/** Artwork in the visible core scope. An empty reference asks core to discover embedded artwork. */
data class PublicCoverSource(val workId: String, val reference: String, val epoch: Long)

@Immutable
data class PublicTrack(
    val id: String,
    val title: String,
    val durationMs: Long = 0,
)

/** The display snapshot of a public work. Callers supply immutable track lists. */
@Immutable
data class PublicAlbum(
    val id: String,
    val title: String,
    val kind: PublicAlbumKind,
    val tracks: List<PublicTrack>,
    val game: String = "",
    val albumOrder: Int = 0,
    val favorite: Boolean = false,
    val cover: PublicCoverSource? = null,
    val remote: Boolean = false,
    val lastPlayedMs: Long = 0,
    val resumeTrackId: String? = null,
) {
    val displayTitle: String get() = title.ifEmpty {
        if (kind == PublicAlbumKind.Ambient) "环境音" else "原声专辑"
    }

    internal val printsSleeve: Boolean get() = cover?.reference.isNullOrEmpty()
    internal val bundledCoverKey: String? get() = bundledTintKey(this)
}

@Immutable
data class PublicPlayback(
    val albumId: String? = null,
    val trackId: String? = null,
    val playing: Boolean = false,
)

internal data class PublicTrackMatch(val album: PublicAlbum, val track: PublicTrack)

internal fun List<PublicAlbum>.byGame(): Map<String, List<PublicAlbum>> =
    groupBy { it.game.ifEmpty { it.displayTitle } }

internal fun PublicAlbum.sceneTitle(game: String): String {
    val title = displayTitle
    if (game.isEmpty() || !title.startsWith(game)) return title
    return title.drop(game.length).trimStart { it.isWhitespace() || it in "·:：-—–_|" }.ifEmpty { title }
}

internal fun PublicAlbum.trackCount(): String =
    "${tracks.size} ${if (kind == PublicAlbumKind.Ambient) "段" else "首"}"

internal fun PublicAlbum.totalDuration(): Long = tracks.sumOf { it.durationMs.coerceAtLeast(0) }

internal fun PublicAlbum.metadata(): String =
    listOfNotNull(trackCount(), totalDuration().takeIf { it > 0 }?.let(::publicDuration)).joinToString(" · ")

internal fun publicDuration(ms: Long): String {
    val positiveMs = ms.coerceAtLeast(0)
    val seconds = positiveMs / 1_000L + if (positiveMs % 1_000L >= 500L) 1 else 0
    val minutes = seconds / 60
    val secondText = twoDigits(seconds % 60)
    return if (minutes >= 60) "${minutes / 60}:${twoDigits(minutes % 60)}:$secondText"
    else "$minutes:$secondText"
}

internal fun twoDigits(value: Long): String = value.toString().padStart(2, '0')

internal fun publicTrackKey(group: String, albumId: String, trackId: String): String =
    "$group:${albumId.length}:$albumId$trackId"

private val ambientTintKeys = mapOf(
    "mimi-ambient/rain" to "rain",
    "mimi-ambient/shore" to "shore",
    "mimi-ambient/room" to "room",
)

private fun bundledTintKey(album: PublicAlbum): String? =
    ambientTintKeys[album.id].takeIf { album.kind == PublicAlbumKind.Ambient }
