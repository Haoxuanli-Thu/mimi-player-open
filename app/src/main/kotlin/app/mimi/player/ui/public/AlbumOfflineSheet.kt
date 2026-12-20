package app.mimi.player.ui.public

import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.mimi.player.ui.copy.Copy.Sheets
import app.mimi.player.ui.press.*
import app.mimi.player.ui.queue.paperSheetItem
import app.mimi.player.ui.settings.ConfirmOfflineDelete
import app.mimi.player.ui.settings.systemDivider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun AlbumOfflineSheet(
    album: PublicAlbum,
    covers: PublicCoverCache,
    downloads: AlbumDownloads,
    downloadScope: CoroutineScope = rememberCoroutineScope(),
    printModifier: Modifier = Modifier,
) {
    val job = remember(downloads, album.id) { downloads.open(album.id) }
    DisposableEffect(job) { onDispose { downloads.close(job) } }
    LaunchedEffect(job) { job.load() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val color = publicTint(album)
    val colors = PressTheme.colors
    val edge = with(LocalDensity.current) { 64.dp.roundToPx() }
    val image by covers.observe(coverRequest(album, edge), allowSizeFallback = true)
    Column(
        Modifier.fillMaxWidth().paperSheetItem(0).padding(start = 2.dp, end = 2.dp, top = 2.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.size(96.dp, 64.dp)) {
                PressDisc(60.dp, Modifier.offset(34.dp, 2.dp), tint = color, label = false,
                    isolateBlend = true, causticOpacity = .34f)
                PublicSleeve(album, image, Modifier.size(64.dp), Alignment.TopCenter, printModifier)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                PressText(album.displayTitle, PressType.Row, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (album.game.isNotEmpty() && album.game != album.displayTitle) {
                    PressText(album.game, PressType.Meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val progress = job.progress
        if (progress != null) {
            val ratio = (progress.ready.size.toFloat() / progress.total.coerceAtLeast(1)).coerceIn(0f, 1f)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // The shared baseline extends the meta label below the title's own line box.
                Row(Modifier.fillMaxWidth().height(33.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    PressText(progress.stateLabel, PressType.Meta, Modifier.alignByBaseline())
                    PressText("${(100 * ratio).roundToInt()}%", PressType.Title, Modifier.alignByBaseline())
                }
                val shape = RoundedCornerShape(PressTheme.radii.pill)
                // Both the progress element and its WebKit track carry a 9% ink fill under #sheet.
                val track = colors.ink.copy(alpha = 1f - .91f * .91f)
                Box(Modifier.fillMaxWidth().height(6.dp).background(track, shape)
                    .progressSemantics(ratio).semantics { contentDescription = Sheets.offlineProgress }) {
                    // WebKit snaps the filled length in CSS pixels before device scaling.
                    Box(Modifier.fillMaxHeight().layout { measurable, constraints ->
                        val width = (constraints.maxWidth / density * ratio).roundToInt().dp.roundToPx()
                            .coerceIn(0, constraints.maxWidth)
                        val fill = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                        layout(width, fill.height) { fill.placeRelative(0, 0) }
                    }.background(colors.ink, shape))
                }
            }
            Row(Modifier.fillMaxWidth().drawBehind {
                val stroke = .6.dp.toPx()
                val half = stroke / 2
                drawLine(colors.hair, Offset(0f, half), Offset(size.width, half), stroke)
                drawLine(colors.hair, Offset(0f, size.height - half), Offset(size.width, size.height - half), stroke)
                val x = center.x + half
                drawLine(colors.hair, Offset(x, 14.dp.toPx()), Offset(x, size.height - 14.dp.toPx()), stroke)
            }.padding(vertical = 14.dp)) {
                Count(progress.ready.size, Sheets.downloadedCount, Modifier.weight(1f))
                Count(progress.remaining, Sheets.pendingCount, Modifier.weight(1f).padding(start = 18.dp))
            }
            if (progress.pending || progress.remaining > 0 || progress.error.isNotEmpty()) {
                val label = when {
                    progress.pending -> Sheets.downloadBusy
                    progress.error.isNotEmpty() -> Sheets.retryDownload
                    else -> Sheets.downloadAlbum
                }
                PressPill(label, { downloadScope.launch { job.start() } }, Modifier.fillMaxWidth(),
                    ink = true, enabled = !progress.pending && !job.deleting,
                    icon = { ink, size -> PublicGlyph(PublicIcon.Download, ink, size, Modifier.offset(x = (-1f / 3f).dp)) })
            }
            if (!progress.pending && progress.ready.isNotEmpty()) {
                ConfirmOfflineDelete(false, !job.deleting) {
                    scope.launch {
                        if (job.delete()) Toast.makeText(context, Sheets.deletedOffline, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            if (progress.error.isNotEmpty()) PressText(progress.error, PressType.Meta,
                color = PressTint.Persimmon.colors(colors.dark).deep)
            if (progress.total > 0) TrackDetails(album, progress.ready)
        }
        job.failure?.let { PressText(it, PressType.Meta) }
    }
}

@Composable
private fun Count(count: Int, label: String, modifier: Modifier) {
    val type = PressTheme.typography
    val height = with(LocalDensity.current) { type.title.lineHeight.toDp() + type.meta.lineHeight.toDp() } + 4.dp
    Column(modifier.height(height), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PressStyledText(count.toString(), PressTheme.typography.title.copy(letterSpacing = 0.em))
        PressText(label, PressType.Meta)
    }
}

@Composable
private fun TrackDetails(album: PublicAlbum, ready: Set<String>) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically) {
            PressText(Sheets.downloadDetails, PressType.Section, Modifier.weight(1f))
            val turn = animateFloatAsState(if (expanded) -135f else 45f,
                tween(160, easing = PressSpring.FadeEasing), label = "Track details")
            val ink = PressTheme.colors.sec
            Canvas(Modifier.size(9.dp).offset(y = (1f / 3f).dp)) {
                val edge = 1.dp.toPx()
                rotate(turn.value) {
                    drawRect(ink, Offset(size.width - edge, 0f), size.copy(width = edge))
                    drawRect(ink, Offset(0f, size.height - edge), size.copy(height = edge))
                }
            }
        }
        if (expanded) {
            LazyColumn(Modifier.heightIn(max = LocalConfiguration.current.screenHeightDp.dp * .36f)) {
                itemsIndexed(album.tracks, key = { _, track -> track.id }) { index, track ->
                    val downloaded = track.id in ready
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).systemDivider(index > 0, 0.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        PressText(track.title, PressType.Body, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        PressText(if (downloaded) Sheets.downloaded else Sheets.pending, PressType.Label,
                            color = if (downloaded) publicTint(album).deep else PressTheme.colors.sec)
                    }
                }
            }
        }
    }
}
