package app.mimi.player.ui.subtitles

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.mimi.player.core.AiConfig
import app.mimi.player.core.SubtitleFormat
import app.mimi.player.ui.press.*
import app.mimi.player.ui.queue.*
import kotlinx.coroutines.CancellationException

internal class SubtitleForm {
    var values by mutableStateOf<AiConfig?>(null)
    var key by mutableStateOf("")
    var cost by mutableStateOf("")
}

@Composable
internal fun SubtitleSheets.SettingsFooter(form: SubtitleForm) {
    val execute = actions()
    val context = LocalContext.current
    val color = PressTheme.colors.canvas
    Box(
        Modifier.fillMaxWidth().padding(horizontal = PressTheme.spacing.chromeMargin)
            .background(Brush.verticalGradient(0f to Color.Transparent, .27f to color, 1f to color))
            .testTag("subtitle-actions").padding(top = 24.dp, bottom = 4.dp),
    ) {
        PressPill("保存设置", {
            execute {
                val values = checkNotNull(form.values)
                config = core.saveConfig(values.patch(form.cost, form.key))
                form.key = ""
                paper.dismiss()
                Toast.makeText(context, "字幕设置已保存", Toast.LENGTH_SHORT).show()
            }
        }, Modifier.fillMaxWidth(), ink = true, enabled = !busy && form.values != null)
    }
}

@Composable
internal fun SubtitleSheets.SettingsBody(form: SubtitleForm) {
    val context = LocalContext.current
    val execute = actions()
    LaunchedEffect(form) {
        if (form.values == null) {
            try {
                config = core.readConfig()
                form.cost = costLabel(config.maxCost)
                form.values = config
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Toast.makeText(context, failure.localizedMessage ?: "操作失败", Toast.LENGTH_SHORT).show()
                paper.dismiss()
            }
        }
    }
    val values = form.values ?: return
    Column(
        Modifier.fillMaxWidth().padding(horizontal = PressTheme.spacing.chromeMargin).padding(top = 8.dp, bottom = 84.dp),
    ) {
        Section("OpenRouter", snapHeading = true) {
            Field("API Key", form.key, { form.key = it }, if (config.hasKey) "已保存" else "sk-or-…", KeyboardType.Password)
            Row(
                Modifier.fillMaxWidth().queueRule(top = true, insetStart = 16.dp, thickness = 1.dp)
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            ) {
                PressText(if (config.hasKey) "已配置" else "未配置", PressType.Meta)
                PressPill("检查连接", {
                    execute {
                        core.checkConnection(form.key) { saved ->
                            config = saved
                            form.key = ""
                        }
                        Toast.makeText(context, "连接正常", Toast.LENGTH_SHORT).show()
                    }
                }, small = true, enabled = !busy, labelOffsetY = (-1f / 3f).dp)
            }
        }
        Spacer(Modifier.height(41.dp))
        Section("模型组合", snapHeading = true) {
            ModelField.entries.forEach { field ->
                OptionLink(field.label, QueueIcon.Subtitle, { model(form, field) }, modelName(field.read(values)),
                    separator = false, enabled = !busy,
                    modifier = Modifier.queueRule(field != ModelField.Speech, top = true, insetStart = 48.dp, thickness = 1.dp))
            }
            OptionLink("源语言", QueueIcon.Subtitle, {
                paper.push("源语言", "返回字幕设置") {
                    PaperChoiceList(
                        languages.map { SubtitlePreference(it.key, it.value) }, values.language,
                        Modifier.padding(horizontal = PressTheme.spacing.chromeMargin, vertical = 4.dp),
                    ) {
                        form.values = values.copy(language = it)
                        paper.dismiss()
                    }
                }
            }, languages[values.language] ?: values.language, separator = false, enabled = !busy,
                modifier = Modifier.queueRule(top = true, insetStart = 48.dp, thickness = 1.dp))
        }
        Spacer(Modifier.height(42.dp))
        Section("输出与费用", snapHeading = true) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    QueueGlyph(QueueIcon.Subtitle, PressTheme.colors.sec, 20.dp)
                    val style = PressTheme.typography.body
                    QueueText("默认导出格式", style = style.copy(lineHeight = style.fontSize * 1.3f))
                }
                PressSegmented(listOf("VTT", "LRC"), if (values.output == SubtitleFormat.LRC) 1 else 0,
                    { form.values = values.copy(output = if (it == 1) SubtitleFormat.LRC else SubtitleFormat.VTT) },
                    equalWidth = true)
            }
            SheetRow("生成后显示双语", QueueIcon.Subtitle, null,
                Modifier.queueRule(top = true, insetStart = 48.dp, thickness = 1.dp)
                    .toggleable(values.bilingual, role = Role.Switch) { form.values = values.copy(bilingual = it) },
                separator = false,
            ) { PressSwitch(values.bilingual, modifier = Modifier.offset(x = 2.dp)) }
            Field("单曲费用暂停线（美元）", form.cost, { form.cost = it }, "", KeyboardType.Decimal)
            Field("人名与术语", values.glossary, { form.values = values.copy(glossary = it) }, "原文 = 中文", lines = 3)
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    update: (String) -> Unit,
    hint: String,
    keyboard: KeyboardType = KeyboardType.Text,
    lines: Int = 1,
) {
    Column(
        Modifier.fillMaxWidth().queueRule(keyboard != KeyboardType.Password, top = true, insetStart = 16.dp, thickness = 1.dp)
            .padding(horizontal = 16.dp).padding(top = 26.dp, bottom = 30.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PressText(label, PressType.Meta)
        SubtitleInput(value, update, label, hint, keyboard = keyboard, lines = lines)
    }
}

private fun SubtitleSheets.model(form: SubtitleForm, field: ModelField) {
    val values = checkNotNull(form.values)
    val selected = field.read(values)
    fun choose(id: String) {
        form.values = field.set(values, id)
        paper.dismiss()
    }
    paper.push("选择" + field.label, "返回字幕设置") {
        val context = LocalContext.current
        var custom by remember { mutableStateOf(selected) }
        Column(Modifier.padding(horizontal = PressTheme.spacing.chromeMargin, vertical = 4.dp)) {
            PaperChoiceList(field.presets.map { SubtitlePreference(it, modelName(it)) }, selected, onSelect = ::choose)
            Spacer(Modifier.height(24.dp))
            Section("自定义模型 ID") {
                SubtitleInput(custom, { custom = it }, "自定义模型 ID", "provider/model", Modifier.padding(16.dp))
            }
            PressPill("使用此模型", {
                val id = custom.trim()
                if (modelPattern.matches(id)) choose(id)
                else Toast.makeText(context, "请输入 provider/model 格式的模型 ID", Toast.LENGTH_SHORT).show()
            }, Modifier.padding(top = 16.dp).fillMaxWidth(), ink = true)
        }
    }
}
