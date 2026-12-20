package app.mimi.player.ui.public

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mimi.player.core.WorkMediaFacts
import app.mimi.player.ui.press.PressCoverPalette
import app.mimi.player.ui.press.PressPressing
import app.mimi.player.ui.press.PressSleeve
import app.mimi.player.ui.press.PressStyledText
import app.mimi.player.ui.press.PressSurface
import app.mimi.player.ui.press.PressText
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressTintPair
import app.mimi.player.ui.press.PressType
import app.mimi.player.ui.press.SleevePrint
import app.mimi.player.ui.press.pressSurface

@Composable
internal fun HiddenWallCard(
    row: HiddenShelfWork,
    covers: PublicCoverCache,
    edge: Dp,
    edgePx: Int,
    facts: WorkMediaFacts?,
    modifier: Modifier,
    selection: Boolean? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val request = remember(row.artwork, edgePx) { row.artwork?.let { CoverRequest(it, edgePx) } }
    val image by covers.observe(request)
    val tint = hiddenTint(row, covers, request, image)
    val spacing = PressTheme.spacing
    val typography = PressTheme.typography
    val rowStyle = when {
        edge <= 96.dp -> typography.row.copy(fontSize = 13.5.sp, lineHeight = 17.28.sp)
        edge <= 130.dp -> typography.row.copy(fontSize = 15.5.sp, lineHeight = 19.84.sp)
        else -> typography.row
    }
    val selectionSemantics = if (selection == null) Modifier else Modifier.semantics { selected = selection }
    Column(
        modifier.fillMaxWidth().then(selectionSemantics).publicQaTag("mimi.hidden.work.${row.id}")
            .publicPress(onLongClick = onLongClick, onClick = onClick),
    ) {
        val photo = Modifier.publicQaPhotoTag(row.id, image != null, PressTheme.radii.sleeve, space = "hidden")
        val square = Modifier.fillMaxWidth().aspectRatio(1f)
        if (selection == null) {
            PressSleeve(square.then(photo)) { HiddenSleeveArt(row, image, tint) }
        } else Box(square) {
            val face = if (selection) Modifier.selectedSleeveOutline() else
                Modifier.graphicsLayer {
                    alpha = .82f
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
            PressSleeve(Modifier.matchParentSize().then(face).then(photo)) { HiddenSleeveArt(row, image, tint) }
            HiddenSelectionBadge(selection, Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp))
        }
        PressStyledText(row.title, rowStyle, Modifier.padding(top = spacing.s2), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(
            Modifier.padding(top = spacing.s1),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(6.dp).background(tint.tint, CircleShape))
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                PressStyledText(row.trackMeta, typography.time, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (edge > 96.dp) {
                    val captionMeta = remember(row, facts) { row.captionMeta(facts) }
                    PressStyledText(captionMeta, typography.time, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun Modifier.selectedSleeveOutline(): Modifier {
    val ink = PressTheme.colors.ink
    val radius = PressTheme.radii.sleeve
    return drawWithContent {
        drawContent()
        val offset = 4.dp.toPx()
        drawRoundRect(
            color = ink, topLeft = Offset(-offset, -offset),
            size = Size(size.width + 2 * offset, size.height + 2 * offset),
            cornerRadius = CornerRadius(radius.toPx() + offset), style = Stroke(2.dp.toPx()),
        )
    }
}

@Composable
private fun HiddenSelectionBadge(selected: Boolean, modifier: Modifier) {
    val colors = PressTheme.colors
    val face = if (selected) Modifier.background(colors.ink, CircleShape) else
        Modifier.pressSurface(PressSurface.Paper, radius = 12.dp)
    val mark = if (!selected) Modifier else Modifier.drawWithCache {
        // The legacy 6 by 11 dp content box has 2 dp borders on its right and bottom.
        val left = 7.dp.toPx()
        val top = 4.dp.toPx()
        val right = 15.dp.toPx()
        val bottom = 17.dp.toPx()
        val border = 2.dp.toPx()
        val check = Path().apply {
            moveTo(left, bottom - border)
            lineTo(right - border, bottom - border)
            lineTo(right - border, top)
            lineTo(right, top)
            lineTo(right, bottom)
            lineTo(left, bottom)
            close()
        }
        onDrawBehind {
            rotate(45f, pivot = Offset((left + right) / 2f, (top + bottom) / 2f)) {
                drawPath(check, colors.paper)
            }
        }
    }
    Box(modifier.size(24.dp).then(face).then(mark))
}

@Composable
internal fun HiddenResumeCard(
    resume: HiddenResumePresentation,
    covers: PublicCoverCache,
    artworkPrefetchAllowed: Boolean,
    rotationAllowed: Boolean,
    onClick: () -> Unit,
) {
    val value = resume.value
    val row = value.row
    val edgePx = with(LocalDensity.current) { 96.dp.roundToPx() }
    val request = remember(row.artwork, edgePx) { row.artwork?.let { CoverRequest(it, edgePx) } }
    val rotation = rememberDiscRotation(resume.playing && rotationAllowed)
    val image by covers.observe(request, allowSizeFallback = true)
    val tint = hiddenTint(row, covers, request, image)
    LaunchedEffect(covers, request, artworkPrefetchAllowed) {
        if (request != null && artworkPrefetchAllowed) covers.prefetch(listOf(request))
    }
    val spacing = PressTheme.spacing
    Row(
        Modifier.fillMaxWidth().padding(top = spacing.s4).height(112.dp)
            .semantics { contentDescription = "继续收听：${row.title}" }.publicPress(onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(spacing.s4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PressPressing(96.dp, 92.dp, 40.dp, discTop = 2.dp, tint = tint, rotation = { rotation.value }) {
            HiddenSleeveArt(row, image, tint)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.s1)) {
            PressText("继续收听", PressType.Section)
            PressText(row.title, PressType.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(
                Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val trackName = (value.index + 1).toString().padStart(2, '0') + " " + hiddenTrackTitle(value.track)
                val duration = value.track.durationMs
                val clock = hiddenClockTime(value.positionMs) + if (duration > 0L) " / " + hiddenClockTime(duration) else ""
                val timeStyle = PressTheme.typography.time
                PressStyledText(trackName, timeStyle, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                PressStyledText("·", timeStyle)
                PressStyledText(clock, timeStyle, maxLines = 1)
            }
        }
    }
}

private fun hiddenClockTime(positionMs: Long): String {
    val seconds = positionMs.coerceAtLeast(0L) / 1000L
    val hours = if (seconds >= 3_600L) "${seconds / 3_600L}:" else ""
    return hours + twoDigits(seconds / 60L % 60L) + ":" + twoDigits(seconds % 60L)
}

@Composable
internal fun HiddenShelfTrack(hit: HiddenTrackHit, divider: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().height(TrackRowHeight).publicPress(onClick = onClick).publicDivider(divider),
        horizontalArrangement = Arrangement.spacedBy(PressTheme.spacing.s3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PressText(hiddenTrackTitle(hit.track), PressType.Body, Modifier.weight(.58f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        PressText(hit.row.title, PressType.Meta, Modifier.weight(.42f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun hiddenTint(row: HiddenShelfWork, covers: PublicCoverCache, request: CoverRequest?, image: ImageBitmap?): PressTintPair {
    val dark = PressTheme.colors.dark
    return remember(row, covers, request, image, dark) {
        val color = if (image != null) covers.primaryColor(request) else null
        PressCoverPalette.tintFor(row.id, row.work.title, color = color).colors(dark)
    }
}

@Composable
private fun HiddenSleeveArt(row: HiddenShelfWork, image: ImageBitmap?, tint: PressTintPair) {
    if (image == null) SleevePrint(row.print, row.glyph, Modifier.fillMaxSize(), tint)
    else Image(image, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
}
