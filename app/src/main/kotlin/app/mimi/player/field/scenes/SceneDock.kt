package app.mimi.player.field.scenes

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mimi.player.core.PlaybackState
import kotlinx.coroutines.flow.StateFlow

/** Use the transport work, never the game that happens to be under the finger. */
internal fun playingSource(game: String?, album: String, track: String): String {
    val title = game?.trim().orEmpty()
    val part = album.trim()
    return when {
        title.isBlank() || title == track -> part
        part.isBlank() || part == track || title == part -> title
        part.startsWith(title) -> part
        else -> "$title · $part"
    }
}

/** One work name under a landscape title. A private or standalone album may have
 * no parent game. Never substitute the work being browsed for the one playing. */
internal fun landscapeWork(game: String?, album: String, track: String): String =
    game.orEmpty().trim().ifBlank { album.trim() }.takeUnless { it == track.trim() }.orEmpty()

// Never paint the dock itself. Gaps, the gesture area and every margin show the scene.
@Composable
internal fun SceneDock(
    ui: SceneUi, safe: WindowInsets, samples: StateFlow<PlaybackState>, cut: PlayingCut,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxWidth()
            .windowInsetsPadding(safe.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
    ) {
        val entry = ui.now
        if (entry != null) {
            val motion = rememberThread(samples, cut, entry.enabled, entry.selected)
            NowRow(ui, entry, motion)
        } else Spacer(Modifier.height(5.dp))
        InsetNavigation(ui, Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(56.dp))
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
private fun NowRow(ui: SceneUi, entry: UiKey, motion: ThreadMotion) {
    val ink = glassInk(ui.bottomLight)
    val shadow = glassShadow(ui.bottomLight, LocalDensity.current.density)
    val meta = ui.meta.copy(shadow = shadow)
    val main = ui.song.ifBlank { ui.playingWork }.ifBlank { entry.label }
    val sub = ui.playingWork.takeIf { it.isNotBlank() && it != main }
    Column(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .testTag("scene-player")
            .semantics(mergeDescendants = true) { role = Role.Button }
            .openPlayer(entry)
            .padding(horizontal = 14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp)
                .padding(start = 7.dp, end = 6.dp, top = 3.dp)
                .threadLight(ui.scene, motion, entry.selected),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Box(Modifier.weight(1f)) {
                Column(Modifier.optics(ui.glass, 6, -8f)) {
                    Text(main, style = ui.body.copy(shadow = shadow), fontWeight = FontWeight.SemiBold, color = ink,
                        maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
                    if (sub != null) Text(sub, style = meta, color = ink.copy(alpha = .94f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(Modifier.optics(ui.glass, 7, -9f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Text(ui.status, style = meta, color = ink, maxLines = 1,
                    modifier = Modifier.widthIn(max = 96.dp), overflow = TextOverflow.Ellipsis)
                Canvas(Modifier.size(17.dp)) {
                    val u = size.width / 17f
                    for (side in intArrayOf(-1, 1)) drawLine(ink, center + Offset(0f, -2.4f * u),
                        center + Offset(5.5f * u * side, 2.4f * u), 1.7f * u, StrokeCap.Round)
                }
            }
        }
        Strand(ui, motion)
    }
}
