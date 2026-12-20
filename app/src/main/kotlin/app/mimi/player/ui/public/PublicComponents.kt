package app.mimi.player.ui.public

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.PressColors
import app.mimi.player.ui.press.PressCoverPalette
import app.mimi.player.ui.press.PressPill
import app.mimi.player.ui.press.PressPrint
import app.mimi.player.ui.press.PressRoundButton
import app.mimi.player.ui.press.PressStyledText
import app.mimi.player.ui.press.PressSurface
import app.mimi.player.ui.press.PressText
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressTintPair
import app.mimi.player.ui.press.PressType
import app.mimi.player.ui.press.SleevePrint
import app.mimi.player.ui.press.pressSurface

internal val AlbumCoverSize = 128.dp
internal val PublicSleevePrintSize = 60.dp
internal val SceneCoverSize = 48.dp
internal val TrackRowHeight = 44.dp
internal val PublicCurrentDotSize = 8.dp
private val TrackNumberWidth = 22.dp
private val WavePhases = floatArrayOf(0f, 1f / 3f, 2f / 3f, 1f / 6f)
private val cssEaseInOut = CubicBezierEasing(.42f, 0f, .58f, 1f)

internal enum class PublicIcon(val path: String, val filled: Boolean = false) {
    Back("M19 12H5 M11 6l-6 6 6 6"),
    Search("M16 10a6 6 0 1 1-12 0 6 6 0 0 1 12 0 M15 15l6 6"),
    Settings("M9 3h6l1 3 3 1 2 5-2 5-3 1-1 3H9l-1-3-3-1-2-5 2-5 3-1z M15 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0"),
    List("M4.9 4.5h2.7A1.4 1.4 0 0 1 9 5.9v2.7A1.4 1.4 0 0 1 7.6 10H4.9A1.4 1.4 0 0 1 3.5 8.6V5.9a1.4 1.4 0 0 1 1.4-1.4z M4.9 14h2.7A1.4 1.4 0 0 1 9 15.4v2.7a1.4 1.4 0 0 1-1.4 1.4H4.9a1.4 1.4 0 0 1-1.4-1.4v-2.7A1.4 1.4 0 0 1 4.9 14z M12.5 7.25h8M12.5 16.75h8"),
    Field("M5.7 11h12.6a2.2 2.2 0 0 1 2.2 2.2v5.1a2.2 2.2 0 0 1-2.2 2.2H5.7a2.2 2.2 0 0 1-2.2-2.2v-5.1A2.2 2.2 0 0 1 5.7 11z M6 7.5h12M8.5 4h7"),
    Heart("M20.8 4.6a5.5 5.5 0 0 0-7.8 0L12 5.7l-1.1-1.1a5.5 5.5 0 0 0-7.8 7.8L12 21l8.8-8.6a5.5 5.5 0 0 0 0-7.8"),
    More("M5 11v2 M12 11v2 M19 11v2"),
    Download("M12 4v11M7 11l5 5 5-5M5 20h14"),
    Shuffle("M3 6h3c4 0 7 12 11 12h4m-4-4 4 4-4 4M3 18h3c1.2 0 2.3-1 3.3-2.5m4.9-7C15.1 7 16 6 17 6h4m-4-4 4 4-4 4"),
    Play("M7.5 4.8v14.4L19.4 12z", filled = true),
    Pause("M7 5h3.4v14H7zM13.6 5H17v14h-3.6z", filled = true),
}

@Composable
internal fun PublicGlyph(
    icon: PublicIcon,
    color: Color,
    iconSize: Dp,
    modifier: Modifier = Modifier,
    filled: Boolean = icon.filled,
) {
    val path = remember(icon) { PathParser().parsePathString(icon.path).toPath() }
    Canvas(modifier.size(iconSize)) {
        scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
            if (filled) drawPath(path, color)
            if (!icon.filled) {
                drawPath(path, color, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

@Composable
internal fun PublicRound(
    icon: PublicIcon,
    description: String,
    color: Color = Color.Unspecified,
    filled: Boolean = icon.filled,
    iconSize: Dp? = null,
    onClick: () -> Unit,
) {
    PressRoundButton(onClick = onClick, contentDescription = description) { ink, size ->
        PublicGlyph(icon, if (color == Color.Unspecified) ink else color, iconSize ?: size, filled = filled)
    }
}

@Composable
internal fun PublicTopBar(
    topInset: Dp,
    backLabel: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val spacing = PressTheme.spacing
    val canvas = PressTheme.colors.canvas
    Row(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(0f to canvas, .62f to canvas, 1f to canvas.copy(alpha = 0f)))
            .padding(start = spacing.chromeMargin, end = spacing.chromeMargin, top = topInset + 10.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PublicRound(PublicIcon.Back, backLabel, onClick = onBack)
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.s3), content = actions)
    }
}

@Composable
internal fun PublicSleeve(
    album: PublicAlbum,
    image: ImageBitmap?,
    modifier: Modifier,
    printAlignment: Alignment = Alignment.TopStart,
    printModifier: Modifier = Modifier,
) {
    val radius = PressTheme.radii.sleeve
    Box(modifier.publicQaPhotoTag(album.id, image != null, radius)
        .pressSurface(PressSurface.Sleeve, radius).clip(RoundedCornerShape(radius))) {
        if (image != null) {
            Image(image, contentDescription = null, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        } else if (album.printsSleeve) {
            SleevePrint(
                PressPrint.forWork(album.id, album.displayTitle),
                PressPrint.firstGlyph(album.displayTitle),
                Modifier.align(printAlignment).wrapContentSize(Alignment.TopStart, unbounded = true)
                    .size(PublicSleevePrintSize).then(printModifier),
                publicTint(album),
            )
        }
    }
}

@Composable
internal fun publicTint(album: PublicAlbum): PressTintPair {
    val coverKey = album.bundledCoverKey
    return PressCoverPalette.tintFor(album.id, album.displayTitle, coverKey)
        .colors(PressTheme.colors == PressColors.Dark)
}

@Composable
internal fun Modifier.publicCurrentDot(album: PublicAlbum): Modifier {
    val tint = publicTint(album).tint
    return drawBehind {
        val radius = PublicCurrentDotSize.toPx() / 2f
        val x = if (layoutDirection == LayoutDirection.Ltr) radius else size.width - radius
        drawCircle(tint, radius, Offset(x, center.y))
    }
}

internal fun Modifier.publicClick(onClick: () -> Unit): Modifier =
    clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onClick)

@Composable
internal fun Modifier.publicDivider(visible: Boolean): Modifier {
    if (!visible) return this
    val hair = PressTheme.colors.hair
    return drawBehind {
        val thickness = .6.dp.toPx()
        drawRect(hair, topLeft = Offset(0f, size.height - thickness), size = Size(size.width, thickness))
    }
}

@Composable
internal fun PublicTrackRow(
    track: PublicTrack,
    number: Int,
    current: Boolean,
    playing: Boolean,
    tint: PressTintPair,
    divider: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = PressTheme.colors
    val typography = PressTheme.typography
    val rowColor = if (current) tint.deep else colors.ink
    val time = typography.time.copy(color = if (current) tint.deep else colors.sec)
    Row(
        modifier.fillMaxWidth().height(TrackRowHeight).publicPress(onClick = onClick).publicDivider(divider)
            .semantics { if (current) selected = true },
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(TrackNumberWidth), contentAlignment = Alignment.CenterStart) {
            if (current) Wave(rowColor, playing) else PressStyledText(twoDigits(number.toLong()), style = time)
        }
        PressStyledText(
            text = track.title,
            modifier = Modifier.weight(1f),
            style = typography.body.copy(
                color = rowColor,
                lineHeight = typography.body.fontSize * 1.3f,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        PressStyledText(trackTime(track.durationMs), style = time)
    }
}

@Composable
private fun Wave(color: Color, playing: Boolean) {
    val progress: State<Float>? = if (playing) {
        rememberInfiniteTransition(label = "current track")
            .animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "wave")
    } else null
    Canvas(Modifier.size(12.5.dp, 12.dp)) {
        val width = 2.dp.toPx()
        for ((index, phase) in WavePhases.withIndex()) {
            val fraction = progress?.let { (it.value + phase) % 1f } ?: 0f
            val height = size.height * (.4f + .6f * cssEaseInOut.transform(1f - kotlin.math.abs(2f * fraction - 1f)))
            drawRoundRect(
                color, Offset(index * 3.5.dp.toPx(), (size.height - height) * .5f),
                Size(width, height), CornerRadius(width * .5f),
            )
        }
    }
}

private fun trackTime(ms: Long): String {
    if (ms <= 0) return "—"
    val seconds = ms / 1_000L
    val minutes = seconds / 60
    val time = "${twoDigits(minutes % 60)}:${twoDigits(seconds % 60)}"
    return if (minutes >= 60) "${minutes / 60}:$time" else time
}

@Composable
internal fun EmptyShelf(
    tab: PublicTab,
    view: PublicOstView,
    searching: Boolean,
    onClear: () -> Unit,
    onAction: (PublicAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = when {
        searching && tab == PublicTab.Favorites -> "没有匹配的收藏"
        searching -> "没有匹配的曲目或专辑"
        tab == PublicTab.Favorites -> "还没有收藏"
        tab == PublicTab.Ambient -> "暂无环境音"
        view == PublicOstView.Favorites -> "还没有收藏的原声"
        else -> "暂无游戏原声"
    }
    PublicEmpty(title, modifier) {
        when {
            searching -> PressPill("清除搜索", onClear)
            tab == PublicTab.Favorites -> {
                PressPill("浏览原声", { onAction(PublicAction.SelectTab(PublicTab.Ost)) }, ink = true)
                PressPill("浏览环境音", { onAction(PublicAction.SelectTab(PublicTab.Ambient)) })
            }
            tab == PublicTab.Ost && view != PublicOstView.Favorites ->
                PressPill("连接远程资料库", { onAction(PublicAction.ConnectLibrary) })
        }
    }
}

@Composable
internal fun PublicEmpty(
    title: String,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val spacing = PressTheme.spacing
    Column(
        modifier.fillMaxWidth().padding(top = 64.dp, bottom = spacing.s6),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        PressText(title, PressType.Section, color = PressTheme.colors.sec)
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.s3), content = actions)
    }
}
