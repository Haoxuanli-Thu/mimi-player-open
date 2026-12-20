package app.mimi.player.ui.queue

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mimi.player.ui.press.PressSegmented
import app.mimi.player.ui.press.PressSurface
import app.mimi.player.ui.press.PressSwitch
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.pressSurface
import kotlin.math.abs

data class PlayOptionsModel(
    val speed: Float = 1f,
    val repeat: Int = 0,
    val sleepSecondsRemaining: Int = 0,
    val subtitleName: String,
    val subtitleDelaySeconds: Float = 0f,
    val hasCues: Boolean = false,
    val followsCaptions: Boolean = true,
    val loopStartMillis: Long? = null,
    val loopEndMillis: Long? = null,
    val loopAvailable: Boolean = true,
)

data class PlayOptionsActions(
    val onSpeed: () -> Unit,
    val onRepeat: () -> Unit,
    val onSleep: () -> Unit,
    val onTrackInfo: () -> Unit,
    val onEditTrack: () -> Unit,
    val onSubtitle: () -> Unit,
    val onGenerateSubtitles: () -> Unit,
    val onSubtitleJobs: () -> Unit,
    val onSearchSubtitles: () -> Unit,
    val onFollow: (Boolean) -> Unit,
    val onDelay: (Float) -> Unit,
    val onResetDelay: () -> Unit,
    val onLoop: () -> Unit,
)

@Composable
fun PlayOptionsSheet(model: PlayOptionsModel, actions: PlayOptionsActions) {
    val spacing = PressTheme.spacing
    val type = PressTheme.typography
    val colors = PressTheme.colors
    Column(
        Modifier.fillMaxWidth().choicePadding(),
        verticalArrangement = Arrangement.spacedBy(spacing.s6),
    ) {
        Row(Modifier.fillMaxWidth().paperSheetItem(0), horizontalArrangement = Arrangement.spacedBy(spacing.s3)) {
            OptionTile("速度", "${sheetNumber(model.speed)}×", QueueIcon.Play, actions.onSpeed, Modifier.weight(1f))
            val repeatName = when (model.repeat) { 1 -> "单曲循环"; 2 -> "列表循环"; else -> "顺序播放" }
            OptionTile("循环", repeatName, QueueIcon.Repeat, actions.onRepeat, Modifier.weight(1f))
            val sleep = if (model.sleepSecondsRemaining > 0) {
                "剩余 ${(model.sleepSecondsRemaining + 59) / 60} 分钟"
            } else "关闭"
            OptionTile("定时", sleep, QueueIcon.Moon, actions.onSleep, Modifier.weight(1f))
        }
        OptionsGroup("曲目", 1) {
            OptionLink("曲目信息", QueueIcon.Music, actions.onTrackInfo)
            OptionLink("编辑曲目显示名", QueueIcon.Tag, actions.onEditTrack, separator = false)
        }
        OptionsGroup("字幕", 2) {
            OptionLink("字幕版本", QueueIcon.Subtitle, actions.onSubtitle, model.subtitleName)
            OptionLink("生成中文字幕", QueueIcon.Plus, actions.onGenerateSubtitles)
            OptionLink("字幕任务", QueueIcon.Library, actions.onSubtitleJobs)
            OptionLink("搜索字幕", QueueIcon.Search, actions.onSearchSubtitles, enabled = model.hasCues)
            SheetRow(
                "自动跟随", QueueIcon.Down, onClick = null,
                modifier = Modifier.toggleable(model.followsCaptions, role = Role.Switch, onValueChange = actions.onFollow),
            ) {
                PressSwitch(model.followsCaptions)
            }
            Column(
                Modifier.fillMaxWidth().padding(spacing.s4),
                verticalArrangement = Arrangement.spacedBy(spacing.s3),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.s3 / 2)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.s3)) {
                        QueueGlyph(QueueIcon.Repeat, colors.sec, 20.dp)
                        QueueText("字幕校时", style = type.body.copy(lineHeight = type.body.fontSize * 1.3f))
                    }
                    val seconds = model.subtitleDelaySeconds
                    val delay = when {
                        seconds > 0f -> "延后 ${sheetNumber(seconds)} 秒"
                        seconds < 0f -> "提前 ${sheetNumber(abs(seconds))} 秒"
                        else -> "同步"
                    }
                    QueueText(delay, Modifier.padding(start = 34.dp), color = colors.sec, style = type.time.copy(letterSpacing = 0.sp))
                }
                PressSegmented(
                    listOf("提前 0.5 秒", "重置", "延后 0.5 秒"), selectedIndex = -1,
                    onSelected = { when (it) { 0 -> actions.onDelay(-0.5f); 1 -> actions.onResetDelay(); 2 -> actions.onDelay(0.5f) } },
                    equalWidth = true, enabled = model.hasCues, buttonPadding = spacing.s1,
                )
            }
        }
        OptionsGroup("片段循环", 3) {
            val start = model.loopStartMillis
            val end = model.loopEndMillis
            val label = when { start == null -> "设置起点"; end == null -> "设置终点"; else -> "清除循环" }
            SheetRow("A-B 循环", QueueIcon.Repeat, onClick = null, separator = false) {
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.s2), verticalAlignment = Alignment.CenterVertically) {
                    if (start != null) {
                        val position = queueClock(start) + if (end != null) " — ${queueClock(end)}" else ""
                        QueueText(position, style = type.time, color = colors.sec)
                    }
                    QueuePill(label, actions.onLoop, small = true, enabled = model.loopAvailable)
                }
            }
        }
    }
}

@Composable
private fun OptionTile(label: String, value: String, icon: QueueIcon, action: () -> Unit, modifier: Modifier) {
    val spacing = PressTheme.spacing
    val type = PressTheme.typography
    val colors = PressTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val depth by animateFloatAsState(if (pressed) 1f else 0f, tween(160, easing = PaperFade), label = "Play option press")
    Column(
        modifier.clickable(interaction, indication = null, role = Role.Button, onClick = action).graphicsLayer {
            translationY = depth.dp.toPx()
            scaleX = 1f - depth * 0.03f
            scaleY = scaleX
        }.pressSurface(PressSurface.Paper, PressTheme.radii.card, PressSurface.Sunk) { pressed }
            .padding(horizontal = spacing.s4, vertical = spacing.s3),
        verticalArrangement = Arrangement.spacedBy(spacing.s1),
    ) {
        Box(Modifier.padding(bottom = spacing.s2).size(30.dp).pressSurface(PressSurface.ChipPressed),
            contentAlignment = Alignment.Center) {
            QueueGlyph(icon, colors.sec, 16.dp)
        }
        QueueText(label, style = type.meta.copy(lineHeight = type.meta.fontSize * 1.2f), color = colors.sec)
        QueueText(value, style = type.row.copy(letterSpacing = 0.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun OptionsGroup(title: String, order: Int, content: @Composable () -> Unit) {
    val spacing = PressTheme.spacing
    Column(Modifier.fillMaxWidth().paperSheetItem(order), verticalArrangement = Arrangement.spacedBy(spacing.s3)) {
        QueueText(title, Modifier.padding(horizontal = spacing.s1), style = PressTheme.typography.section, color = PressTheme.colors.sec)
        Column(Modifier.fillMaxWidth().sheetRows()) { content() }
    }
}

@Composable
internal fun OptionLink(
    label: String,
    icon: QueueIcon,
    action: () -> Unit,
    value: String? = null,
    separator: Boolean = true,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val colors = PressTheme.colors
    val text = PressTheme.typography.body
    SheetRow(label, icon, action, modifier = modifier, separator = separator, enabled = enabled) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PressTheme.spacing.s2)) {
            if (value != null) QueueText(
                value, Modifier.fillMaxWidth(0.58f).wrapContentWidth(Alignment.End),
                style = text.copy(lineHeight = text.fontSize * 1.3f), color = colors.sec,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            QueueGlyph(QueueIcon.Forward, colors.ter, 16.dp)
        }
    }
}
