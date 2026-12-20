package app.mimi.player.ui.queue

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mimi.player.R
import app.mimi.player.ui.press.PressButtonVariant
import app.mimi.player.ui.press.PressDisc
import app.mimi.player.ui.press.PressIcon
import app.mimi.player.ui.press.PressPill
import app.mimi.player.ui.press.PressRoundButton
import app.mimi.player.ui.press.PressSegmented
import app.mimi.player.ui.press.PressStyledText
import app.mimi.player.ui.press.PressSurface
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.preloadPressIcons
import app.mimi.player.ui.press.pressHash

internal enum class QueueIcon(@param:DrawableRes val resource: Int) {
    Close(R.drawable.pr_ic_close),
    Back(R.drawable.pr_ic_pr_back),
    SheetBack(R.drawable.pr_ic_back),
    Moon(R.drawable.pr_ic_moon),
    Play(R.drawable.pr_ic_play),
    PlayAll(R.drawable.pr_ic_q_play),
    Shuffle(R.drawable.pr_ic_q_shuffle),
    Sound(R.drawable.pr_ic_q_sound),
    Sequential(R.drawable.pr_ic_repeat_seq),
    Repeat(R.drawable.pr_ic_repeat),
    RepeatOne(R.drawable.pr_ic_repeat_one),
    Music(R.drawable.pr_ic_music),
    Tag(R.drawable.pr_ic_tag),
    Subtitle(R.drawable.pr_ic_subtitle),
    Plus(R.drawable.pr_ic_plus),
    Library(R.drawable.pr_ic_library),
    Search(R.drawable.pr_ic_search),
    Down(R.drawable.pr_ic_down),
    Forward(R.drawable.pr_ic_forward),
    Folder(R.drawable.pr_ic_folder),
    Link(R.drawable.pr_ic_link),
    Trash(R.drawable.pr_ic_trash),
    Restart(R.drawable.pr_ic_pub_restart),
    Heart(R.drawable.pr_ic_heart),
    Settings(R.drawable.pr_ic_settings),
    Download(R.drawable.pr_ic_pub_dl),
}

private val QueueIconResources = QueueIcon.entries.map { it.resource }.toIntArray()

internal suspend fun warmQueueIcons(context: Context) = preloadPressIcons(context, *QueueIconResources)

@Composable
internal fun PreloadQueueIcons() {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(context) { warmQueueIcons(context) }
}

@Composable
internal fun QueueGlyph(icon: QueueIcon, color: Color, size: Dp) {
    PressIcon(icon.resource, size, color = color)
}

private val SheetCheckPath = PathParser().parsePathString("M5 12l4 4L20 5").toPath()

@Composable
internal fun SheetCheckGlyph(color: Color, modifier: Modifier) {
    Canvas(modifier) {
        scale(size.width / 24f, size.height / 24f, Offset.Zero) {
            drawPath(SheetCheckPath, color, style = Stroke(2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
internal fun QueueText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle,
    color: Color = style.color,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    PressStyledText(text, if (color == style.color) style else style.copy(color = color), modifier, maxLines, overflow)
}

@Composable
internal fun QueueRoundButton(
    icon: QueueIcon,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    bare: Boolean = false,
    modifier: Modifier = Modifier,
    responseTraceTag: String? = null,
) {
    PressRoundButton(
        onClick = onClick,
        modifier = modifier,
        variant = if (bare) PressButtonVariant.Bare else PressButtonVariant.Paper,
        inputEnabled = enabled,
        contentDescription = description,
        responseTraceTag = responseTraceTag,
    ) { color, size -> QueueGlyph(icon, color, size) }
}

@Composable
internal fun QueuePill(
    text: String,
    onClick: () -> Unit,
    icon: QueueIcon? = null,
    modifier: Modifier = Modifier,
    ink: Boolean = false,
    small: Boolean = false,
    enabled: Boolean = true,
    inputEnabled: Boolean = true,
) {
    PressPill(
        text = text, onClick = onClick, modifier = modifier, ink = ink, small = small,
        enabled = enabled,
        inputEnabled = inputEnabled,
        icon = if (icon == null) null else { color, size -> QueueGlyph(icon, color, size) },
    )
}

@Composable
internal fun QueueSegment(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    equal: Boolean = false,
    selectedFace: PressSurface = PressSurface.SegmentThumb,
) {
    val spacing = PressTheme.spacing
    PressSegmented(
        labels, selected, onSelect, modifier,
        equalWidth = equal, inputEnabled = enabled, buttonPadding = if (equal) spacing.s2 else spacing.s3,
        selectedFace = selectedFace,
    )
}

@Composable
internal fun QueueDisc(key: String, modifier: Modifier) {
    PressDisc(size = 88.dp, modifier = modifier, label = false, seed = pressHash(key), isolateBlend = true)
}

@Composable
internal fun queueTrackTint(): Color = if (PressTheme.colors.dark) PressTheme.tint.tint else PressTheme.tint.deep
