package app.mimi.player.ui.records

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mimi.player.core.LibrarySnapshot
import app.mimi.player.core.Listening
import app.mimi.player.core.MimiCore
import app.mimi.player.core.Period
import app.mimi.player.core.Space
import app.mimi.player.ui.press.PressSegmented
import app.mimi.player.ui.press.PressStyledText
import app.mimi.player.ui.press.PressText
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressType
import app.mimi.player.ui.public.hiddenWorkTitle
import app.mimi.player.ui.queue.PaperSheetState
import app.mimi.player.ui.queue.PaperSheetStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

private val listeningPeriods = listOf(Period.TODAY, Period.WEEK, Period.ALL)

internal fun PaperSheetState.showRecords(core: MimiCore) {
    if (core.hidden.privacy.value.space != Space.HIDDEN) return
    show("收听", PaperSheetStyle.SettingsPage) {
        RecordsBody(core)
    }
}

private fun Period.label() = when (this) {
    Period.TODAY -> "今天"
    Period.WEEK -> "近7天"
    Period.MONTH -> "本月"
    Period.ALL -> "累计"
}

@Composable
internal fun RecordsBody(core: MimiCore) {
    val privacy = core.hidden.privacy.collectAsState().value
    if (privacy.space != Space.HIDDEN) return
    key(core, privacy.epoch) {
        val periods = listeningPeriods
        var period by remember { mutableStateOf(Period.TODAY) }
        var listening by remember { mutableStateOf<Listening?>(null) }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        val scope = rememberCoroutineScope()
        fun load(requested: Period) {
            if (busy || core.hidden.privacy.value != privacy) return
            busy = true
            error = null
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    listening = core.stats.listening(requested)
                    period = requested
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error = failure.message
                } finally {
                    busy = false
                }
            }
        }
        LaunchedEffect(Unit) { load(period) }
        val spacing = PressTheme.spacing
        Column(
            Modifier.fillMaxWidth().padding(horizontal = spacing.chromeMargin)
                .padding(top = spacing.s2, bottom = spacing.s3),
            verticalArrangement = Arrangement.spacedBy(spacing.s6),
        ) {
            PressSegmented(
                remember(periods) { periods.map { it.label() } },
                periods.indexOf(period),
                { load(periods[it]) },
                Modifier.semantics { contentDescription = "统计时间范围" },
                enabled = !busy,
                buttonPadding = spacing.s3,
                roundLabelAdvance = true,
            )
            error?.let { PressText(it, PressType.Meta, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            ListeningRecords(listening, core.library.state.collectAsState().value)
        }
    }
}

internal data class Figure(val amount: String, val unit: String)

internal fun durationFigures(ms: Long): List<Figure> {
    val minutes = ms / 60_000
    return buildList {
        if (minutes >= 60) add(Figure((minutes / 60).toString(), "时"))
        if (minutes % 60 > 0) add(Figure((minutes % 60).toString(), "分"))
        if (minutes == 0L) add(Figure((ms / 1000).toString(), "秒"))
    }
}

@Composable
internal fun Reading(label: String, amount: String?, unit: String, divider: Boolean = false) {
    Reading(label, amount?.let { listOf(Figure(it, unit)) }, divider)
}

@Composable
private fun Reading(label: String, figures: List<Figure>?, divider: Boolean = false) {
    val colors = PressTheme.colors
    val spacing = PressTheme.spacing
    val meta = PressTheme.typography.meta
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp)
            .drawBehind {
                if (divider) drawRect(colors.hair, size = Size(size.width, .6.dp.toPx()))
            }
            .padding(vertical = spacing.s2)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(spacing.s3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PressText(label, PressType.Body, Modifier.weight(1f), color = colors.sec)
        Row {
            if (figures == null) PressText("—", PressType.Numeral)
            figures?.forEach { figure ->
                PressText(figure.amount, PressType.Numeral, Modifier.alignByBaseline())
                if (figure.unit.isNotEmpty()) {
                    PressStyledText(
                        figure.unit,
                        modifier = Modifier.alignByBaseline().padding(start = 2.dp, end = spacing.s1),
                        style = meta.copy(lineHeight = meta.fontSize),
                        roundAdvance = true,
                    )
                }
            }
        }
    }
}

internal data class RankedWork(val title: String, val count: Int)

internal fun Listening.visibleRanking(library: LibrarySnapshot): List<RankedWork> =
    top.mapNotNull { entry ->
        val work = library.work(entry.workId) ?: return@mapNotNull null
        RankedWork(hiddenWorkTitle(work), entry.count)
    }

@Composable
private fun ListeningRecords(stats: Listening?, library: LibrarySnapshot) {
    val ranking = remember(stats, library) { stats?.visibleRanking(library).orEmpty() }
    val spacing = PressTheme.spacing
    val colors = PressTheme.colors
    Column {
        Reading("收听时长", stats?.let { durationFigures(it.milliseconds) })
        Reading("已听曲目", stats?.tracks?.toString(), "曲", divider = true)
        if (stats == null || ranking.isNotEmpty()) {
            Reading("单部最多播放", ranking.firstOrNull()?.count?.toString(), "次", divider = true)
        }
    }
    Column {
        PressText("最常听", PressType.Section)
        if (stats != null && ranking.isEmpty()) {
            PressText("这段时间暂无播放记录。", PressType.Meta, Modifier.padding(top = spacing.s1))
        }
        val peak = (ranking.maxOfOrNull { it.count } ?: 1).coerceAtLeast(1)
        for (work in ranking) {
            Row(
                Modifier.fillMaxWidth().padding(top = spacing.s4, bottom = spacing.s2),
                horizontalArrangement = Arrangement.spacedBy(spacing.s3),
            ) {
                PressStyledText(
                    work.title,
                    modifier = Modifier.weight(1f).alignByBaseline(),
                    style = PressTheme.typography.body.copy(lineHeight = 20.15.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                PressStyledText("${work.count} 次", modifier = Modifier.alignByBaseline(), style = PressTheme.typography.time)
            }
            Box(Modifier.fillMaxWidth().background(colors.ink.copy(alpha = .09f), CircleShape)) {
                Box(Modifier.widthIn(min = 6.dp).fillMaxWidth(work.count.toFloat() / peak)
                    .height(6.dp).background(colors.ink, CircleShape))
            }
        }
    }
}
