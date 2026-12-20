package app.mimi.player.ui.queue

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressSurface
import app.mimi.player.ui.press.PressSwitch
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressTint
import app.mimi.player.ui.press.pressSurface
import kotlin.math.ceil

private val Speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

@Composable
fun PlaybackSpeedSheet(speed: Float, onSelect: (Float) -> Unit) {
    val spacing = PressTheme.spacing
    val type = PressTheme.typography
    Column(
        Modifier.fillMaxWidth().selectableGroup().choicePadding(),
        verticalArrangement = Arrangement.spacedBy(spacing.s3),
    ) {
        Speeds.chunked(3).forEachIndexed { row, choices ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing.s3)) {
                choices.forEachIndexed { column, value ->
                    val label = sheetNumber(value)
                    ChoiceTile(value == speed, 72.dp, { onSelect(value) },
                        Modifier.weight(1f).paperSheetItem(row * 3 + column).semantics { contentDescription = "$label 倍" }) { color ->
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
                            QueueText(label, style = type.title.copy(lineHeight = type.title.fontSize), color = color)
                            QueueText("×", Modifier.padding(bottom = 4.dp), style = type.time, color = color.copy(alpha = 0.6f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RepeatModeSheet(repeat: Int, onSelect: (Int) -> Unit) {
    val spacing = PressTheme.spacing
    val typography = PressTheme.typography
    Row(
        Modifier.fillMaxWidth().selectableGroup().choicePadding(),
        horizontalArrangement = Arrangement.spacedBy(spacing.s3),
    ) {
        val labels = listOf("顺序播放", "列表循环", "单曲循环")
        val icons = listOf(QueueIcon.Sequential, QueueIcon.Repeat, QueueIcon.RepeatOne)
        val values = listOf(0, 2, 1)
        values.forEachIndexed { index, value ->
            ChoiceTile(repeat == value, 104.dp, { onSelect(value) }, Modifier.weight(1f).paperSheetItem(index)) { color ->
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(spacing.s2)) {
                    QueueGlyph(icons[index], color, 28.dp)
                    QueueText(labels[index], style = typography.meta.copy(lineHeight = typography.meta.fontSize * 1.2f), color = color)
                }
            }
        }
    }
}

data class SubtitlePreference(val id: String, val label: String)

@Composable
fun SubtitlePreferencesSheet(preferences: List<SubtitlePreference>, selectedId: String?, onSelect: (String) -> Unit) {
    val items = remember(preferences) { preferences.filterNot { it.id == "off" } + SubtitlePreference("off", "关闭字幕") }
    PaperChoiceList(items, selectedId ?: "off", Modifier.choicePadding(), topRules = false, onSelect = onSelect)
}

@Composable
internal fun PaperChoiceList(
    items: List<SubtitlePreference>,
    selectedId: String,
    modifier: Modifier = Modifier,
    topRules: Boolean = true,
    onSelect: (String) -> Unit,
) {
    val colors = PressTheme.colors
    val style = PressTheme.typography.body
    Column(modifier.fillMaxWidth().selectableGroup().sheetRows()) {
        items.forEachIndexed { index, item ->
            val selected = selectedId == item.id
            val markScale by animateFloatAsState(
                if (selected) 1.08f else 1f, tween(PressSpring.CssDurationMillis, easing = PressSpring.CssEasing),
                label = "Subtitle mark scale",
            )
            val checkOpacity by animateFloatAsState(
                if (selected) 1f else 0f, tween(160, easing = PaperFade), label = "Subtitle check",
            )
            val markFill by animateColorAsState(
                if (selected) colors.ink else Color.Transparent, tween(200, easing = PaperFade), label = "Subtitle mark face",
            )
            val markBorder by animateColorAsState(
                if (selected) Color.Transparent else colors.hair, tween(200, easing = PaperFade), label = "Subtitle mark border",
            )
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .queueRule(if (topRules) index > 0 else index != items.lastIndex, top = topRules, insetStart = 48.dp)
                    .selectable(selected, interactionSource = null, indication = null,
                        role = Role.RadioButton, onClick = { onSelect(item.id) })
                    .padding(horizontal = PressTheme.spacing.s4),
                horizontalArrangement = Arrangement.spacedBy(PressTheme.spacing.s3),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                QueueText(item.label, Modifier.weight(1f), style = style.copy(
                    lineHeight = style.fontSize * 1.3f, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                ))
                Box(
                    Modifier.size(24.dp).graphicsLayer { scaleX = markScale; scaleY = markScale }
                        .background(markFill, CircleShape).border(1.2.dp, markBorder, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    SheetCheckGlyph(colors.paper, Modifier.size(14.dp).graphicsLayer { alpha = checkOpacity })
                }
            }
        }
    }
}

@Composable
private fun ChoiceTile(
    selected: Boolean,
    height: Dp,
    onClick: () -> Unit,
    modifier: Modifier,
    content: @Composable (Color) -> Unit,
) {
    val colors = PressTheme.colors
    val shape = PressTheme.radii.card
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && !selected) 0.95f else 1f, PressSpring.spec(0.001f), label = "Choice press")
    val lift by animateFloatAsState(
        if (selected) -2f else 0f, tween(PressSpring.CssDurationMillis, easing = PressSpring.CssEasing),
        label = "Choice checked lift",
    )
    val face by animateFloatAsState(
        if (selected) 1f else 0f, tween(240, easing = PaperFade), label = "Choice face",
    )
    val ink by animateColorAsState(
        if (selected) colors.paper else colors.ink, tween(240, easing = PaperFade), label = "Choice text",
    )
    Box(
        modifier.heightIn(min = height).selectable(selected, interaction, indication = null, role = Role.RadioButton, onClick = onClick)
            .graphicsLayer {
                translationY = lift.dp.toPx()
                scaleX = scale
                scaleY = scale
            }
            .pressSurface(
                if (pressed && !selected) PressSurface.Sunk else PressSurface.Paper,
                shape, alternate = PressSurface.Ink, alternateFraction = { face },
            )
            .padding(vertical = PressTheme.spacing.s3, horizontal = PressTheme.spacing.s2),
        contentAlignment = Alignment.Center,
    ) { content(ink) }
}

@Composable
fun PublicMoreSheet(
    hasTracks: Boolean,
    favorite: Boolean,
    onRestart: () -> Unit,
    onFavorite: () -> Unit,
    onOffline: (() -> Unit)? = null,
) {
    val actions = buildList {
        if (hasTracks) add(MenuItem("从头播放", QueueIcon.Restart, onRestart))
        add(MenuItem(if (favorite) "取消收藏" else "收藏专辑", QueueIcon.Heart, onFavorite))
        if (onOffline != null) add(MenuItem("离线下载", QueueIcon.Download, onOffline))
    }
    Column(Modifier.fillMaxWidth()) {
        actions.forEachIndexed { index, item ->
            SheetRow(item.label, item.icon, item.action, Modifier.paperSheetItem(index),
                separator = index != actions.lastIndex, inset = false)
        }
    }
}

data class WorkMenuActions(
    val onClassification: (() -> Unit)? = null,
    val onCatalogEdit: (() -> Unit)? = null,
    val onRefresh: (() -> Unit)? = null,
    val onGenerateSubtitles: (() -> Unit)? = null,
    val onRestoreToPublic: (() -> Unit)? = null,
    val onImportIssues: (() -> Unit)? = null,
    val onRemove: () -> Unit,
)

data class WorkMenuOffline(
    val total: Int,
    val available: Int,
    val seriesAuto: Boolean?,
    val onDownload: () -> Unit,
    val onDelete: () -> Unit,
    val onToggleSeries: () -> Unit,
    val downloadEnabled: Boolean = true,
    val directory: String = "",
)

@Composable
fun WorkMenuSheet(
    workTitle: String,
    workLabel: String,
    actions: WorkMenuActions,
    importIssueCount: Int = 0,
    offline: WorkMenuOffline? = null,
    remoteRefresh: Boolean = false,
    sleeve: @Composable (Modifier) -> Unit,
) {
    val spacing = PressTheme.spacing
    val type = PressTheme.typography
    val colors = PressTheme.colors
    val danger = if (colors.dark) PressTint.Persimmon.dark.tint else PressTint.Persimmon.light.deep
    var confirmation by remember(workTitle) { mutableStateOf<MenuItem?>(null) }
    Row(
        Modifier.fillMaxWidth().paperSheetItem(0).padding(top = spacing.s1, bottom = spacing.s4),
        horizontalArrangement = Arrangement.spacedBy(spacing.s4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val radius = PressTheme.radii.sleeve
        sleeve(Modifier.size(88.dp).pressSurface(PressSurface.Sleeve, radius).clip(RoundedCornerShape(radius)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.s2)) {
            WorkSheetTitle(workTitle)
            QueueText(workLabel, style = type.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    val pending = confirmation
    if (pending != null) {
        BackHandler { confirmation = null }
        QueueText("确认${pending.label}？", Modifier.padding(bottom = spacing.s4), style = type.section)
        RemoveButtons("确认", { confirmation = null }, {
            confirmation = null
            pending.action()
        }, Modifier.fillMaxWidth())
        return
    }
    if (offline != null) OfflineCard(offline, danger) {
        confirmation = MenuItem("删除离线文件", null, offline.onDelete)
    }
    val items = buildList {
        actions.onClassification?.let { add(MenuItem("编辑分类", QueueIcon.Tag, it)) }
        actions.onCatalogEdit?.let { add(MenuItem("名称与标签", QueueIcon.Settings, it)) }
        actions.onGenerateSubtitles?.let { add(MenuItem("补齐中文字幕", QueueIcon.Subtitle, it)) }
        actions.onRefresh?.let {
            add(if (remoteRefresh) MenuItem("更新远程资料库", QueueIcon.Link, it) else MenuItem("刷新文件夹", QueueIcon.Folder, it))
        }
    }
    Column(
        Modifier.fillMaxWidth().paperSheetItem(if (offline == null) 1 else 2),
        verticalArrangement = Arrangement.spacedBy(spacing.s3),
    ) {
        items.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing.s3)) {
                for (item in pair) {
                    Column(
                        Modifier.weight(1f).workButton(item.action, raised = true).padding(spacing.s3),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(spacing.s2),
                    ) {
                        QueueGlyph(requireNotNull(item.icon), colors.ink, spacing.s6)
                        QueueText(item.label, style = type.body)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        if (importIssueCount > 0 && actions.onImportIssues != null) {
            val accent = queueTrackTint()
            Row(
                Modifier.fillMaxWidth().workButton(actions.onImportIssues).heightIn(min = 48.dp).queueRule(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                QueueText("导入提示 · $importIssueCount 项", Modifier.weight(1f), style = type.body, color = accent)
                QueueGlyph(QueueIcon.Forward, accent, spacing.s5)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            actions.onRestoreToPublic?.let {
                WorkTextButton("移回公开资料库", colors.ink) { confirmation = MenuItem("移回公开资料库", null, it) }
            }
            WorkTextButton("移除作品", danger) { confirmation = MenuItem("移除作品", null, actions.onRemove) }
        }
    }
}

@Composable
private fun OfflineCard(offline: WorkMenuOffline, danger: Color, onDelete: () -> Unit) {
    val colors = PressTheme.colors
    val type = PressTheme.typography
    val spacing = PressTheme.spacing
    val context = LocalContext.current
    val complete = offline.total > 0 && offline.available >= offline.total
    val progress by animateFloatAsState(
        (offline.available.toFloat() / offline.total.coerceAtLeast(1)).coerceIn(0f, 1f),
        PressSpring.spec(), label = "Offline progress",
    )
    Column(
        Modifier.fillMaxWidth().paperSheetItem(1).padding(bottom = spacing.s4).sheetRows()
            .padding(horizontal = spacing.s4, vertical = spacing.s2),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = spacing.s3),
            horizontalArrangement = Arrangement.spacedBy(spacing.s3),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                val accent = queueTrackTint()
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = Stroke(spacing.s1.toPx(), cap = StrokeCap.Round)
                    val inset = stroke.width / 2
                    val bounds = Size(size.width - stroke.width, size.height - stroke.width)
                    drawCircle(colors.hair, radius = size.minDimension / 2 - inset, style = stroke)
                    drawArc(accent, -90f, 360f * progress.coerceIn(0f, 1f), false,
                        Offset(inset, inset), bounds, style = stroke)
                }
                if (complete) SheetCheckGlyph(colors.ink, Modifier.size(spacing.s6))
                else QueueGlyph(QueueIcon.Download, colors.ink, spacing.s5)
            }
            Column(Modifier.weight(1f)) {
                QueueText("已下载", style = type.meta)
                QueueText("${offline.available} / ${offline.total}", style = type.section)
            }
            QueuePill(
                when {
                    complete -> "已全部下载"
                    !offline.downloadEnabled -> "下载中…"
                    else -> "下载此作品"
                },
                offline.onDownload, ink = !complete,
                enabled = !complete && offline.downloadEnabled && offline.total > 0,
            )
        }
        if (offline.directory.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().queueRule(top = true).padding(vertical = spacing.s3),
                horizontalArrangement = Arrangement.spacedBy(spacing.s3),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    QueueText("存储位置", style = type.body)
                    QueueText(offline.directory.replaceFirst("Music/", "音乐/"), style = type.meta,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                QueuePill("打开", { openMusicFolder(context, offline.directory) }, small = true)
            }
        }
        offline.seriesAuto?.let { auto ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).queueRule(top = true)
                    .toggleable(auto, role = Role.Switch, onValueChange = { offline.onToggleSeries() }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                QueueText("本系列新作自动离线", Modifier.weight(1f), style = type.body)
                PressSwitch(auto)
            }
        }
        if (offline.available > 0 && offline.downloadEnabled) {
            Box(Modifier.fillMaxWidth().queueRule(top = true), contentAlignment = Alignment.Center) {
                WorkTextButton("删除离线文件", danger, onDelete)
            }
        }
    }
}

@Composable
private fun WorkTextButton(label: String, color: Color, onClick: () -> Unit) {
    Box(Modifier.workButton(onClick).heightIn(min = 48.dp).padding(horizontal = PressTheme.spacing.s2),
        contentAlignment = Alignment.Center) {
        QueueText(label, style = PressTheme.typography.meta, color = color)
    }
}

@Composable
private fun Modifier.workButton(action: () -> Unit, raised: Boolean = false): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .96f else 1f, PressSpring.spec(.001f), label = "Work action")
    val button = clickable(interaction, indication = null, role = Role.Button, onClick = action)
        .graphicsLayer { scaleX = scale; scaleY = scale }
    return if (raised) button.pressSurface(if (pressed) PressSurface.Sunk else PressSurface.Paper, PressTheme.radii.card)
        else button
}

internal fun openMusicFolder(context: Context, directory: String) {
    val document = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$directory")
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(document, DocumentsContract.Document.MIME_TYPE_DIR)
        .putExtra(DocumentsContract.EXTRA_INITIAL_URI, document)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(view)
        return
    } catch (_: ActivityNotFoundException) {
    } catch (_: SecurityException) {
    }
    val clip = ClipData.newPlainText("存储位置", directory)
    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    Toast.makeText(context, "已复制存储路径", Toast.LENGTH_SHORT).show()
}

@Composable
fun RemoveWorkSheet(
    workTitle: String,
    workLabel: String,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
    sleeve: @Composable (Modifier) -> Unit,
) {
    WorkSheetHead(workTitle, workLabel, sleeve, Modifier.paperSheetItem(0))
    RemoveButtons("移除作品", onCancel, onRemove, Modifier.paperSheetItem(1))
}

@Composable
fun SelectionRemoveSheet(count: Int, onCancel: () -> Unit, onRemove: () -> Unit, removing: Boolean = false) {
    val spacing = PressTheme.spacing
    QueueText("从作品库移除 $count 部作品？原文件保留在原位置。",
        Modifier.paperSheetItem(0).padding(bottom = spacing.s4), style = PressTheme.typography.body)
    RemoveButtons(if (removing) "移除中…" else "移除", onCancel, onRemove, Modifier.paperSheetItem(1), enabled = !removing)
}

@Composable
private fun WorkSheetHead(
    title: String,
    label: String,
    sleeve: @Composable (Modifier) -> Unit,
    modifier: Modifier,
) {
    val spacing = PressTheme.spacing
    val type = PressTheme.typography
    val radius = PressTheme.radii.sleeve
    Row(
        modifier.fillMaxWidth().padding(top = spacing.s1, bottom = spacing.s5),
        horizontalArrangement = Arrangement.spacedBy(spacing.s4),
        verticalAlignment = Alignment.Bottom,
    ) {
        sleeve(Modifier.size(128.dp).pressSurface(PressSurface.Sleeve, radius).clip(RoundedCornerShape(radius)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.s2)) {
            QueueText(label, style = type.label)
            WorkSheetTitle(title)
        }
    }
}

@Composable
private fun WorkSheetTitle(title: String) {
    val style = PressTheme.typography.title
    val density = LocalDensity.current
    val measure = rememberTextMeasurer(cacheSize = 1)
    BoxWithConstraints {
        val tracking = with(density) {
            when {
                style.letterSpacing.isEm -> style.fontSize.toPx() * style.letterSpacing.value
                style.letterSpacing.isSp -> style.letterSpacing.toPx()
                else -> 0f
            }
        }
        val width = if (constraints.hasBoundedWidth) {
            (constraints.maxWidth - ceil(tracking).toInt()).coerceAtLeast(0)
        } else Constraints.Infinity
        val visible = remember(title, style, width, measure) {
            val wrapped = measure.measure(title, style, maxLines = 3, constraints = Constraints(maxWidth = width))
            // Keep the last complete line before adding the ellipsis, as the legacy clamp does.
            if (wrapped.lineCount > 2) title.take(wrapped.getLineEnd(1, visibleEnd = true)).trimEnd() + "…" else title
        }
        QueueText(
            visible,
            modifier = if (visible == title) Modifier else Modifier.semantics { contentDescription = title },
            style = style,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RemoveButtons(label: String, onCancel: () -> Unit, onRemove: () -> Unit, modifier: Modifier, enabled: Boolean = true) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PressTheme.spacing.s3)) {
        QueuePill("取消", onCancel, modifier = Modifier.weight(1f), enabled = enabled)
        QueuePill(label, onRemove, modifier = Modifier.weight(1f), ink = true, enabled = enabled)
    }
}

private data class MenuItem(val label: String, val icon: QueueIcon?, val action: () -> Unit)

@Composable
internal fun SheetRow(
    label: String,
    icon: QueueIcon?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    separator: Boolean = true,
    inset: Boolean = true,
    enabled: Boolean = true,
    end: @Composable () -> Unit = {},
) {
    val spacing = PressTheme.spacing
    val colors = PressTheme.colors
    val text = PressTheme.typography.body
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).queueRule(separator, insetStart = if (inset) 48.dp else 0.dp)
            .queueClick(enabled && onClick != null) { onClick?.invoke() }
            .padding(horizontal = if (inset) spacing.s4 else 0.dp)
            .alpha(if (enabled) 1f else 0.4f),
        horizontalArrangement = Arrangement.spacedBy(if (inset) spacing.s3 else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) QueueGlyph(icon, colors.sec, 20.dp)
        QueueText(label, Modifier.weight(1f), style = text.copy(lineHeight = text.fontSize * 1.3f))
        end()
    }
}

@Composable
internal fun Modifier.choicePadding(): Modifier = padding(start = 2.dp, end = 2.dp, top = PressTheme.spacing.s1, bottom = PressTheme.spacing.s2)

@Composable
internal fun Modifier.sheetRows(): Modifier {
    val radius = PressTheme.radii.card
    return pressSurface(PressSurface.Paper, radius).clip(RoundedCornerShape(radius))
}

internal fun sheetNumber(value: Float): String = if (value == value.toInt().toFloat()) value.toInt().toString() else value.toString()
