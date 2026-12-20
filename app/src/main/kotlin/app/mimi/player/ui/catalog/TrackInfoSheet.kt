package app.mimi.player.ui.catalog

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mimi.player.core.*
import app.mimi.player.ui.press.*
import app.mimi.player.ui.copy.Copy
import app.mimi.player.ui.queue.PaperSheetState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal fun trackTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    val prefix = if (seconds >= 3600) "${seconds / 3600}:" else ""
    return prefix + (seconds / 60 % 60).toString().padStart(2, '0') + ":" + (seconds % 60).toString().padStart(2, '0')
}

internal fun trackRows(track: Track, info: AudioDetails?, probing: Boolean) = buildList {
    val duration = track.durationMs.takeIf { it > 0 } ?: info?.durationMs?.takeIf { track.cueSource.isEmpty() && it > 0 }
    add("文件" to track.sourceName.ifEmpty { track.name })
    add("文件夹" to track.folder.ifEmpty { "作品根目录" })
    add("时长" to (duration?.let(::trackTime) ?: "—"))
    add("编码" to (info?.codec?.ifEmpty { null } ?: if (probing) "读取中" else "—"))
    add("声道" to when (val count = info?.channels ?: 0) {
        0 -> "—"
        1 -> "单声道"
        2 -> "双声道"
        else -> "$count 声道"
    })
    add("采样率" to (info?.sampleRate?.takeIf { it > 0 }?.let { "$it Hz" } ?: "—"))
    add("位深" to (info?.bits?.takeIf { it > 0 }?.let { "$it bit" } ?: "—"))
    if (track.cueSource.isNotEmpty()) {
        add("CUE" to track.cueSource)
        add("分轨" to "${trackTime(track.clipStartMs)} — ${trackTime(track.clipEndMs)}")
    }
}

internal fun PaperSheetState.trackInfo(core: MimiCore, workId: String, trackId: String, current: () -> Track?) {
    push(Copy.Sheets.trackInfo, "返回播放选项") {
        val track = current()
        if (track == null) {
            LaunchedEffect(Unit) { close() }
            return@push
        }
        val command = rememberSheetCommand()
        val context = LocalContext.current
        var busy by remember { mutableStateOf(false) }
        var info by remember(track) { mutableStateOf(track.audioInfo) }
        var status by remember(track) { mutableStateOf(track.mediaError) }
        var probing by remember(track) { mutableStateOf(info?.codec.isNullOrEmpty() && status.isEmpty()) }
        LaunchedEffect(track) {
            if (!probing) return@LaunchedEffect
            try {
                info = core.media.audioDetails(workId, trackId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                info = null
                status = failure.localizedMessage ?: "读取失败"
            } finally {
                probing = false
            }
        }
        val title = info?.title?.takeIf { it.isNotEmpty() && track.cueSource.isEmpty() } ?: track.title
        Column(Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PressText(title, PressType.Title)
            if (track.format.isNotEmpty()) PressText(track.format, PressType.Label)
        }
        Spacer(Modifier.height(PressTheme.spacing.s4 + PressTheme.spacing.s6 - (1f / 3f).dp))
        TrackDetails(trackRows(track, info, probing))
        if (status.isNotEmpty()) PressText(status, PressType.Meta)
        Spacer(Modifier.height(PressTheme.spacing.s8 + PressTheme.spacing.s6))
        PressPill(if (track.converted) "恢复原始音频" else "生成 FLAC 兼容副本", {
            if (!busy) {
                busy = true
                command {
                    try {
                        if (track.converted) {
                            core.transfers.restoreAudio(workId, trackId)
                            Toast.makeText(context, "已恢复原始音频", Toast.LENGTH_SHORT).show()
                        } else {
                            conversionProgress(core, workId, track) { trackInfo(core, workId, trackId, current) }
                        }
                    } finally {
                        busy = false
                    }
                }
            }
        }, Modifier.padding(horizontal = 4.dp, vertical = 5.dp).fillMaxWidth(), enabled = !busy)
    }
}

@Composable
private fun TrackDetails(rows: List<Pair<String, String>>) {
    val colors = PressTheme.colors
    val body = PressTheme.typography.body.copy(lineHeight = 20.15.sp)
    Column(Modifier.fillMaxWidth().pressSurface(PressSurface.Paper, PressTheme.radii.card)) {
        rows.forEachIndexed { index, (name, value) ->
            Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).drawBehind {
                val inset = 16.dp.toPx()
                if (index > 0) drawRect(colors.hair, Offset(inset, 0f), Size(size.width - inset, 1.dp.toPx()))
            }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                PressStyledText(name, modifier = Modifier.align(Alignment.CenterStart), style = body)
                // PressStyledText shrink-wraps the glyphs inside its CSS line box.
                // Align that box too, otherwise short values start at the 66% column boundary.
                PressStyledText(value, modifier = Modifier.align(Alignment.CenterEnd)
                    .fillMaxWidth(.66f).wrapContentWidth(Alignment.End),
                    style = body.copy(color = colors.sec, textAlign = TextAlign.End))
            }
        }
    }
}

private fun PaperSheetState.conversionProgress(core: MimiCore, workId: String, track: Track, retry: () -> Unit) {
    show("生成兼容副本") {
        val context = LocalContext.current
        val command = rememberSheetCommand()
        var fraction by remember { mutableFloatStateOf(0f) }
        LaunchedEffect(core) {
            // A cached conversion can finish before the command's acknowledgement.
            val completion = async(start = CoroutineStart.UNDISPATCHED) {
                core.notices.first { it == Notice.Converted || it == Notice.ImportCancelled || it is Notice.Error }
            }
            val progress = launch(start = CoroutineStart.UNDISPATCHED) {
                core.transfers.progress.collect { event ->
                    fraction = if (event.total > 0) (event.completed.toFloat() / event.total).coerceIn(0f, 1f) else 0f
                }
            }
            try {
                core.transfers.convertAudio(workId, track.id)
                val message = when (val notice = completion.await()) {
                    Notice.Converted -> "已切换到 FLAC 兼容副本"
                    is Notice.Error -> notice.message
                    else -> "已取消"
                }
                close()
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                clear()
                retry()
                Toast.makeText(context, failure.localizedMessage ?: "音频转换失败", Toast.LENGTH_SHORT).show()
            } finally {
                progress.cancel()
                completion.cancel()
            }
        }
        PressText(track.title, PressType.Body)
        val ink = PressTheme.colors.ink
        Box(Modifier.padding(vertical = 12.dp).fillMaxWidth().height(6.dp).background(ink.copy(alpha = .09f), CircleShape)
            .semantics { contentDescription = "转换进度" }) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(ink, CircleShape))
        }
        PressPill("取消转换", { command { core.transfers.cancelImport() } }, Modifier.fillMaxWidth())
    }
}
