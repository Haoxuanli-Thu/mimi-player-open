package app.mimi.player.ui.subtitles

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import app.mimi.player.core.AiConfig
import app.mimi.player.core.Cue
import app.mimi.player.core.Job
import app.mimi.player.core.MimiCore
import app.mimi.player.ui.copy.Copy
import app.mimi.player.ui.press.*
import app.mimi.player.ui.queue.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One invocation, bound to the paper stack. No keys or translation drafts enter saved state. */
internal class SubtitleSheets(private val owner: MimiCore, val paper: PaperSheetState) {
    val core = owner.subtitles
    var config by mutableStateOf(core.config.value)
    var jobs by mutableStateOf(core.jobs.value)
    var draft by mutableStateOf<List<Cue>>(emptyList())
    val edits = mutableStateMapOf<Int, String>()
    var draftJob = ""
    var draftPage by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
    private val epoch = owner.hidden.privacy.value.epoch

    @Composable
    fun actions(): (suspend () -> Unit) -> Unit {
        val scope = rememberCoroutineScope()
        val context = LocalContext.current
        return { block ->
            if (!busy && owner.hidden.privacy.value.epoch == epoch) {
                busy = true
                scope.launch(Dispatchers.Main.immediate) {
                    try {
                        block()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        Toast.makeText(context, failure.localizedMessage ?: "操作失败", Toast.LENGTH_SHORT).show()
                    } finally {
                        busy = false
                    }
                }
            }
        }
    }

    @Composable
    private fun ObserveJobs() {
        val context = LocalContext.current
        LaunchedEffect(core) {
            try {
                val initial = core.jobs.value
                jobs = core.listJobs()
                config = core.readConfig()
                var first = true
                core.jobs.collect { snapshot ->
                    if (!first || snapshot !== initial) jobs = snapshot
                    first = false
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Toast.makeText(context, failure.localizedMessage ?: "操作失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun settings(nested: Boolean = false) {
        val form = SubtitleForm()
        paper.settingsPage("中文字幕设置", if (nested) "返回上一页" else "返回设置", nested,
            footer = { SettingsFooter(form) },
        ) { SettingsBody(form) }
    }

    fun generate(target: Generation) {
        var mode by mutableStateOf(target.mode)
        paper.show(if (target.whole) "补齐中文字幕" else Copy.Sheets.generateZh) {
            val execute = actions()
            val context = LocalContext.current
            var missing by remember { mutableIntStateOf(-1) }
            LaunchedEffect(Unit) {
                try {
                    config = core.readConfig()
                    jobs = core.listJobs()
                    val existing = target.existing(jobs, config)
                    if (existing != null) detail(existing.id, fromPlayer = true)
                    else missing = if (target.whole) withContext(Dispatchers.Default) { target.missingCount() } else 0
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Toast.makeText(context, failure.localizedMessage ?: "操作失败", Toast.LENGTH_SHORT).show()
                    paper.dismiss()
                }
            }
            GenerateBody(target, config, missing, mode, { mode = it }, { settings(true) }, busy) {
                execute {
                    target.start(core, mode)
                    list()
                }
            }
        }
    }

    fun list() {
        paper.show(Copy.Sheets.subtitleJobs) {
            ObserveJobs()
            JobsBody()
        }
    }

    fun detail(id: String, fromPlayer: Boolean = false) {
        val body: @Composable () -> Unit = {
            ObserveJobs()
            jobs.find { it.id == id }?.let { JobDetails(it) }
        }
        if (fromPlayer) paper.show("任务详情", content = body)
        else paper.push("任务详情", "返回字幕任务", body)
    }

    fun export(id: String, fromDetail: Boolean) {
        paper.push("导出字幕", if (fromDetail) "返回任务详情" else "返回字幕任务") {
            ExportBody(id)
        }
    }

    suspend fun edit(id: String) {
        if (draftJob != id) {
            draft = core.draft(id)
            edits.clear()
            draftJob = id
            draftPage = 0
        }
        paper.push("编辑译文", "返回任务详情") { EditorBody(id) }
    }
}

@Composable
internal fun Section(title: String, snapHeading: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val heading = Modifier.padding(start = 4.dp, bottom = 12.dp)
    PressText(title, PressType.Section, if (snapHeading) heading.heightIn(min = 24.dp) else heading,
        color = PressTheme.colors.sec)
    Column(Modifier.fillMaxWidth().sheetRows(), content = content)
}

@Composable
internal fun DetailRow(label: String, value: String, first: Boolean = false, detail: Boolean = false) {
    SheetRow(label, null, null, separator = false,
        modifier = Modifier.queueRule(!first, top = true, insetStart = if (detail) 16.dp else 48.dp,
            thickness = if (detail) .6.dp else 1.dp)) {
        val type = PressTheme.typography.body
        QueueText(value, Modifier.widthIn(max = 200.dp), type.copy(lineHeight = type.fontSize * 1.3f),
            PressTheme.colors.sec, 1, TextOverflow.Ellipsis)
    }
}

/** Keep the last actions above the viewport edge until their natural position is visible. */
@Composable
internal fun SubtitleFooter(content: @Composable ColumnScope.() -> Unit) {
    val scroll = LocalSheetScroll.current
    val fade = with(LocalDensity.current) { PressTheme.spacing.s5.toPx() }
    val brush = Brush.verticalGradient(listOf(Color.Transparent, PressTheme.colors.canvas), endY = fade)
    Column(
        Modifier.fillMaxWidth().offset {
            val max = scroll?.maxValue ?: 0
            val remaining = if (max == Int.MAX_VALUE) 0 else max - (scroll?.value ?: 0)
            IntOffset(0, -remaining)
        }.testTag("subtitle-actions").background(brush).padding(top = 24.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun GenerateBody(
    target: Generation,
    config: AiConfig,
    missing: Int,
    mode: String,
    setMode: (String) -> Unit,
    settings: () -> Unit,
    busy: Boolean,
    start: () -> Unit,
) {
    val whole = target.whole
    // The bottom-anchored sheet snaps the two fractional section line boxes as a group.
    Column(Modifier.fillMaxWidth().padding(top = if (target.canTranslate) 8.dp else 7.dp)) {
        Section(if (whole) "整部作品" else "当前曲目", snapHeading = true) {
            if (whole) {
                DetailRow("作品", target.work.title, first = true)
                DetailRow("进度", if (missing < 0) "读取中" else "$missing 曲待处理 · 共 " + target.work.tracks.size + " 曲")
            } else {
                DetailRow("曲目", target.track.title, first = true)
                DetailRow("时长", queueClock(target.track.durationMs))
                if (target.canTranslate) {
                    Column(Modifier.queueRule(top = true, insetStart = 48.dp, thickness = 1.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        val style = PressTheme.typography.body
                        QueueText("字幕来源", style = style.copy(lineHeight = style.fontSize * 1.3f))
                        PressSegmented(listOf("翻译现有字幕", "重新识别音频"), if (mode == "translate") 0 else 1,
                            { setMode(if (it == 0) "translate" else "recognize") },
                            equalWidth = true, labelOffsetY = (-1f / 3f).dp)
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        Section("模型组合", snapHeading = true) {
            DetailRow("识别", modelName(config.sttModel), first = true)
            DetailRow("翻译", modelName(config.translationModel))
            DetailRow("语言", languages[config.language] ?: config.language)
            DetailRow("费用控制", "$" + costLabel(config.maxCost) + " / 曲后暂停")
            OptionLink("修改设置", QueueIcon.Settings, settings, separator = false, enabled = missing >= 0 && !busy,
                modifier = Modifier.queueRule(top = true, insetStart = 48.dp, thickness = 1.dp))
        }
        PressText("音频片段或字幕文本会发送至 OpenRouter，按实际用量计费。", PressType.Meta, Modifier.padding(horizontal = 4.dp))
        Spacer(Modifier.height(48.dp))
        SubtitleFooter {
            PressPill(
                if (!whole) "开始生成" else if (missing == 0) "全部已有中文字幕" else "开始补齐",
                start, Modifier.fillMaxWidth(), ink = true,
                enabled = !busy && config.hasKey && missing >= 0 && (!whole || missing > 0),
            )
            if (!config.hasKey) PressPill("填写 API Key", settings, Modifier.fillMaxWidth(), enabled = missing >= 0 && !busy)
        }
    }
}
