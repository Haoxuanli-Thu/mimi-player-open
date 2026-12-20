package app.mimi.player.ui.public

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import app.mimi.player.ui.press.PressCoverPalette
import app.mimi.player.ui.press.PressTint

/** The live tab uses the active cover's primary color once its prepared bitmap is available. */
@Composable
fun rememberPublicNowPlayingTint(album: PublicAlbum, cover: ImageBitmap?): PressTint {
    val bundled = album.bundledCoverKey
    val source = album.cover
    if (source == null || !PressCoverPalette.shouldExtract(bundled)) {
        return PressCoverPalette.tintFor(album.id, album.displayTitle, bundled)
    }
    val cacheKey = remember(source) { source.nowPlayingPaletteKey() }
    val primary by key(source) {
        val cached = remember(cacheKey) { PressCoverPalette.cached(cacheKey)?.p1 }
        produceState(cached, cover) {
            if (value == null && cover != null) value = PressCoverPalette.extract(cover.asAndroidBitmap(), cacheKey).p1
        }
    }
    return remember(album.id, album.displayTitle, bundled, primary) {
        PressCoverPalette.tintFor(album.id, album.displayTitle, bundled, primary)
    }
}

private fun PublicCoverSource.nowPlayingPaletteKey(): String =
    if (reference.isEmpty()) "public-tab:$epoch:work:$workId" else "public-tab:$epoch:cover:$reference"
