package app.mimi.player.core

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.videolan.libvlc.util.VLCVideoLayout

internal interface NativeVideoOutput {
    fun attach(view: VLCVideoLayout, workId: String, trackId: String, captions: Boolean)

    fun detach(view: VLCVideoLayout)
}

/** A surface in the player's actual layout. Its lease ends when the composable leaves the tree. */
@Composable
fun MimiVideoSurface(
    media: MediaCore,
    workId: String,
    trackId: String,
    captions: Boolean,
    modifier: Modifier = Modifier,
) {
    val output = media as? NativeVideoOutput ?: return
    val context = LocalContext.current
    val view = remember(context) { VLCVideoLayout(context) }
    AndroidView(factory = { view }, modifier = modifier)
    DisposableEffect(output, view, workId, trackId, captions) {
        output.attach(view, workId, trackId, captions)
        onDispose { output.detach(view) }
    }
}
