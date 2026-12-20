package app.mimi.player.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import app.mimi.player.R
import app.mimi.player.ui.press.PressIcon
import app.mimi.player.ui.press.preloadPressIcons

private val filledHeartStroke = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)

internal enum class PlayerIcon(val resource: Int, val filledPath: String? = null) {
    Collapse(R.drawable.pr_ic_down),
    Queue(R.drawable.pr_ic_pub_list),
    Heart(
        R.drawable.pr_ic_heart,
        "M20.84 4.61a5.5 5.5 0 0 0-7.78 0L12 5.67l-1.06-1.06a5.5 5.5 0 0 0-7.78 7.78l1.06 1.06L12 21.23l7.78-7.78 1.06-1.06a5.5 5.5 0 0 0 0-7.78z",
    ),
    Play(R.drawable.pr_ic_fill_play),
    Pause(R.drawable.pr_ic_fill_pause),
    Previous(R.drawable.pr_ic_fill_prev),
    Next(R.drawable.pr_ic_fill_next),
    Repeat(R.drawable.pr_ic_repeat),
    Moon(R.drawable.pr_ic_moon),
    Fullscreen(R.drawable.pr_ic_expand),
    ExitFullscreen(R.drawable.pr_ic_minimize),
    HiddenCollapse(R.drawable.pr_ic_pr_down),
    HiddenMore(R.drawable.pr_ic_pr_more),
    HiddenList(R.drawable.pr_ic_pr_list),
    HiddenMoon(R.drawable.pr_ic_pr_moon),
    HiddenHeart(R.drawable.pr_ic_pr_heart, "M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10z"),
    HiddenPlay(R.drawable.pr_ic_pr_play),
    HiddenPause(R.drawable.pr_ic_pr_pause),
    HiddenPrevious(R.drawable.pr_ic_pr_prev),
    HiddenNext(R.drawable.pr_ic_pr_next),
    Options(R.drawable.pr_ic_pr_gear),
    Rewind(R.drawable.pr_ic_pr_r10),
    Forward(R.drawable.pr_ic_pr_f10),
}

@Composable
internal fun PlayerGlyph(icon: PlayerIcon, color: Color, size: Dp, filled: Boolean = false) {
    val pathData = icon.filledPath
    if (filled && pathData != null) {
        val path = remember(pathData) { PathParser().parsePathString(pathData).toPath() }
        Canvas(Modifier.size(size)) {
            scale(this.size.width / 24f, this.size.height / 24f, Offset.Zero) {
                drawPath(path, color)
                drawPath(path, color, style = filledHeartStroke)
            }
        }
    } else {
        PressIcon(drawable = icon.resource, size = size, color = color)
    }
}

@Composable
internal fun PreloadPlayerIcons() {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(context) {
        preloadPressIcons(context, *PlayerIcon.entries.map { it.resource }.toIntArray())
    }
}
