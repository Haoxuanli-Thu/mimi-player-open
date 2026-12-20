package app.mimi.player.ui.subtitles

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.mimi.player.core.Job
import app.mimi.player.core.JobCommand
import app.mimi.player.core.SubtitleFormat
import app.mimi.player.ui.press.*
import app.mimi.player.ui.queue.*
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Job.active get() = status == "running" || status == "queued"
private val Job.costText get() = "$" + String.format(Locale.ROOT, "%.4f", cost)
private val Job.stateLabel get() = when (status) {
    "running" -> "进行中"
    "queued" -> "等待中"
    "paused" -> "已暂停"
    "cancelled" -> "已取消"
    "failed" -> "未完成"
    "needs_review" -> "需要处理"
    "done" -> "已保存"
    else -> status
}

@Composable
internal fun SubtitleSheets.JobsBody() {
    val execute = actions()
    val paused = jobs.any { it.status == "paused" }
    val active = jobs.any { it.active }
    fun controlAll(command: JobCommand) {
        execute {
            core.controlAll(command)
            jobs = core.listJobs()
        }
    }
    if (paused || active) {
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PressPill("继续全部", { controlAll(JobCommand.RESUME) }, Modifier.weight(1f), enabled = paused && !busy)
            PressPill("全部暂停", { controlAll(JobCommand.PAUSE) }, Modifier.weight(1f), enabled = active && !busy)
        }
    }
    val card = Modifier.fillMaxWidth().padding(top = 12.dp).sheetRows()
    if (jobs.isEmpty()) {
        Box(card.padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
            PressText("暂无任务", PressType.Section, Modifier.heightIn(min = 24.dp), color = PressTheme.colors.sec)
        }
    } else {
        val rows = jobs.asReversed()
        LazyColumn(card.heightIn(max = (LocalConfiguration.current.screenHeightDp * .65f).dp)) {
            items(rows, key = { it.id }) { job ->
                JobRow(job, job.id != rows.last().id)
            }
        }
    }
}

@Composable
private fun SubtitleSheets.JobRow(job: Job, divider: Boolean) {
    Column(
        Modifier.fillMaxWidth().queueRule(divider, insetStart = 16.dp).padding(horizontal = 16.dp)
            .padding(top = 12.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { detail(job.id) }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                PressText(job.title, PressType.Body)
                PressText(job.projectName, PressType.Meta)
            }
            Column(horizontalAlignment = Alignment.End) {
                PressText(job.stateLabel, PressType.Meta)
                if (job.cost > 0) QueueText(job.costText, style = PressTheme.typography.time)
            }
        }
        if (job.status != "done") {
            val fraction = job.progress.toFloat().coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(6.dp).background(PressTheme.colors.ink.copy(alpha = .09f), CircleShape)
                .semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f) }) {
                Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(PressTheme.colors.ink, CircleShape))
            }
            PressText(job.message.ifBlank {
                when (job.stage) {
                    "recognizing" -> "识别"
                    "translating" -> "翻译"
                    "saving" -> "保存"
                    else -> "等待处理"
                }
            }, PressType.Meta)
        }
        Box(Modifier.align(Alignment.End)) { PrimaryAction(job, small = true) }
    }
}

@Composable
private fun SubtitleSheets.PrimaryAction(job: Job, small: Boolean) {
    val execute = actions()
    val label = when {
        job.status == "done" -> "导出字幕"
        job.active -> if (small) "暂停" else "暂停任务"
        !small -> "继续任务"
        job.status == "failed" || job.status == "needs_review" -> "重试"
        else -> "继续"
    }
    PressPill(label, {
        if (job.status == "done") export(job.id, fromDetail = !small)
        else execute {
            core.control(job.id, if (job.active) JobCommand.PAUSE else JobCommand.RESUME)
            list()
        }
    }, if (small) Modifier else Modifier.fillMaxWidth(), ink = !job.active, small = small, enabled = !busy)
}

@Composable
internal fun SubtitleSheets.JobDetails(job: Job) {
    val execute = actions()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PressText(job.title, PressType.Title)
        PressText(job.projectName, PressType.Meta)
        if (job.message.isNotBlank()) PressText(job.message, PressType.Meta)
        Column(Modifier.fillMaxWidth().sheetRows()) {
            DetailRow("状态", job.stateLabel, first = true)
            DetailRow("已计费用", job.costText, detail = true)
            DetailRow("识别", modelName(job.config?.sttModel.orEmpty().ifBlank { config.sttModel }), detail = true)
            DetailRow("翻译", modelName(job.config?.translationModel.orEmpty().ifBlank { config.translationModel }), detail = true)
            if (job.cueCount > 0) {
                DetailRow("字幕", job.cueCount.toString() + " 条", detail = true)
                DetailRow("保存位置", if (job.hasSidecars) "作品目录 + 应用内" else "应用内 · 可导出", detail = true)
            }
        }
        PrimaryAction(job, small = false)
        if (job.canResegment) PressPill("重新切分", {
            execute { core.control(job.id, JobCommand.RESEGMENT); list() }
        }, Modifier.fillMaxWidth(), enabled = !busy)
        if (!job.active) PressPill("编辑译文", { execute { edit(job.id) } }, Modifier.fillMaxWidth(), enabled = !busy)
        PressPill("更换模型", { settings(true) }, Modifier.fillMaxWidth(), enabled = !busy)
        if (!job.active) PressPill("移除任务记录", {
            execute { core.control(job.id, JobCommand.DELETE); list() }
        }, Modifier.fillMaxWidth(), enabled = !busy)
    }
}

internal val exportFormats = mapOf(
    SubtitleFormat.VTT to "中文 VTT",
    SubtitleFormat.LRC to "中文 LRC",
    SubtitleFormat.BILINGUAL to "中文 + 原文 VTT",
    SubtitleFormat.ORIGINAL to "原文 VTT",
)

@Composable
internal fun SubtitleSheets.ExportBody(id: String) {
    var format by remember { mutableStateOf(config.output) }
    val execute = actions()
    PaperChoiceList(exportFormats.map { SubtitlePreference(it.key.name, it.value) }, format.name, Modifier.choicePadding()) {
        format = SubtitleFormat.valueOf(it)
    }
    // Hidden exports always use the authenticated system document picker.
    Spacer(Modifier.height(8.dp))
    SubtitleFooter {
        PressPill("选择保存位置", { execute { core.export(id, format) } },
            Modifier.fillMaxWidth(), ink = true, enabled = !busy)
    }
}

@Composable
internal fun SubtitleSheets.EditorBody(id: String) {
    val execute = actions()
    val context = LocalContext.current
    val start = draftPage * 10
    val end = minOf(start + 10, draft.size)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            PressText((start + 1).toString() + "–" + end + " / " + draft.size, PressType.Meta)
            PressText("时间轴保持不变", PressType.Meta)
        }
        for (index in start until end) key(index) {
            val cue = draft[index]
            PressText(queueClock(cue.startMs) + " — " + queueClock(cue.endMs), PressType.Meta)
            PressText(cue.original, PressType.Body)
            SubtitleInput(edits[index] ?: cue.text, { text -> edits[index] = text },
                "第 " + (index + 1) + " 条译文", "", lines = 2)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PressPill("上一页", { draftPage-- }, Modifier.weight(1f), enabled = !busy && start > 0)
            PressPill("下一页", { draftPage++ }, Modifier.weight(1f), enabled = !busy && end < draft.size)
        }
        SubtitleFooter {
            PressPill("保存字幕", {
                execute {
                    val changes = edits.toMap()
                    val original = draft
                    val updated = withContext(Dispatchers.Default) {
                        original.mapIndexed { index, cue -> changes[index]?.let { cue.copy(text = it) } ?: cue }
                    }
                    core.saveDraft(id, updated)
                    draftJob = ""
                    edits.clear()
                    paper.dismiss()
                    Toast.makeText(context, "字幕已保存", Toast.LENGTH_SHORT).show()
                }
            }, Modifier.fillMaxWidth(), ink = true, enabled = !busy)
        }
    }
}
