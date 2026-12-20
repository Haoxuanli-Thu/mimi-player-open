package app.mimi.player.ui.public

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.PressDisc
import app.mimi.player.ui.press.PressPill
import app.mimi.player.ui.press.PressText
import app.mimi.player.ui.press.PressType
import app.mimi.player.ui.press.pressHash
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.isActive

@Composable
internal fun RecentAlbums(
    albums: List<PublicAlbum>,
    playback: PublicPlayback,
    onAction: (PublicAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(top = 18.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PressText("最近常听", PressType.Section, Modifier.offset(y = ShelfHeadingOffset).semantics { heading() })
            PressPill("连播", { onAction(PublicAction.PlayRecentChain(albums.map { it.id })) },
                ink = true, small = true, icon = { color, size -> PublicGlyph(PublicIcon.Play, color, size) })
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 14.dp).height(176.dp)) {
            val diameter = 152.dp
            val step = ((maxWidth - diameter) / 4).coerceAtLeast(0.dp)
            for ((index, album) in albums.asReversed().withIndex()) key(album.id) {
                val current = playback.albumId == album.id
                val rotation = rememberDiscRotation(current && playback.playing)
                val title = album.displayTitle
                PressDisc(
                    size = diameter,
                    modifier = Modifier.offset(x = step * index, y = 6.dp)
                        .publicPress(pressedScale = .985f, travel = 2.dp) {
                            album.availableTrack(playback)?.let {
                                onAction(PublicAction.PlayAndOpen(PublicPlayRequest(album.id, it, resume = true)))
                            }
                        }
                        .semantics { contentDescription = "播放 $title" },
                    tint = publicTint(album),
                    label1 = title.substring(0, title.offsetByCodePoints(0, minOf(9, title.codePointCount(0, title.length)))),
                    label2 = album.trackCount(),
                    seed = pressHash(album.id),
                    rotation = { rotation.value },
                    isolateBlend = true,
                    causticOpacity = .34f,
                    rotorId = if (current) "disc-0" else null,
                )
            }
        }
    }
}

@Composable
internal fun rememberDiscRotation(spinning: Boolean): State<Float> {
    val rotation = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(spinning) {
        if (!spinning) return@LaunchedEffect
        val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        if (scale <= 0f) return@LaunchedEffect
        val start = withFrameNanos { it }
        val from = rotation.floatValue
        val nanosPerDegree = 15_000_000f * scale // 5.4 seconds per revolution in 2.7.1
        while (isActive) withFrameNanos { frame ->
            rotation.floatValue = (from + (frame - start) / nanosPerDegree) % 360f
        }
    }
    return rotation
}
