package app.mimi.player.ui.settings

import app.mimi.player.field.scenes.LocalSceneSelection
import app.mimi.player.field.scenes.ShelfScene

import android.os.Trace
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.annotation.DrawableRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import app.mimi.player.R
import app.mimi.player.sync.SyncRun
import androidx.compose.runtime.collectAsState
import app.mimi.player.ui.player.PlayerStyleChoices
import app.mimi.player.ui.press.PressDisc
import app.mimi.player.ui.press.PressIcon
import app.mimi.player.ui.press.PressRadii
import app.mimi.player.ui.press.PressSegmented
import app.mimi.player.ui.press.PressShadowOutset
import app.mimi.player.ui.press.PressSpacing
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressStyledText
import app.mimi.player.ui.press.PressSurface
import app.mimi.player.ui.press.PressSwitch
import app.mimi.player.ui.press.PressText
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressTint
import app.mimi.player.ui.press.PressType
import app.mimi.player.ui.press.pressSurface
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class SettingsRoom { Public, Hidden }
enum class SettingsTheme { Smart, Light, Dark }
enum class SettingsLibraryStyle { Field, Classic }
enum class SettingsRepeat { Sequential, List, One }
enum class SettingsFingerprint { Loading, Unavailable, Off, On }

@Immutable
data class SettingsOfflineUsage(val bytes: Long, val works: Int) {
    fun label(): String = if (bytes == 0L) "无" else "${sizeLabel()} · $works 部"

    internal fun sizeLabel(): String {
        if (bytes == 0L) return "无"
        val gigabyte = 1024.0 * 1024 * 1024
        val size = if (bytes >= gigabyte) String.format(Locale.ROOT, "%.1f GB", bytes / gigabyte)
        else "${(bytes / (1024.0 * 1024)).roundToLong().coerceAtLeast(1)} MB"
        return size
    }
}

@Immutable
data class SettingsValues(
    val room: SettingsRoom,
    val theme: SettingsTheme,
    val libraryStyle: SettingsLibraryStyle,
    val clickSounds: Boolean,
    val speed: Double,
    val repeat: SettingsRepeat,
    val captionSize: Int = 20,
    val libraryColumns: Int? = null,
    val remoteConnected: Boolean = false,
    val offline: SettingsOfflineUsage? = null,
    val offlineLoading: Boolean = true,
    val transcriptionModel: String = "关闭",
    val translationModel: String = "关闭",
    val subtitleKeyConfigured: Boolean = false,
    val fingerprint: SettingsFingerprint = SettingsFingerprint.Loading,
)

enum class SettingsDestination {
    DevicesAndRoutes,
    OfflineContent,
    SubtitleModels,
    SubtitleJobs,
    ListeningStats,
    ChangePin,
    Fingerprint,
    Licenses,
    OpenHidden,
}

sealed interface SettingsAction {
    data object ChangeRoom : SettingsAction
    data class Theme(val value: SettingsTheme) : SettingsAction
    data class LibraryStyle(val value: SettingsLibraryStyle) : SettingsAction
    data class ClickSounds(val enabled: Boolean) : SettingsAction
    data class Speed(val value: Double) : SettingsAction
    data class Repeat(val value: SettingsRepeat) : SettingsAction
    data class CaptionSize(val value: Int) : SettingsAction
    data class LibraryColumns(val value: Int) : SettingsAction
    data class Open(val destination: SettingsDestination) : SettingsAction
}

/** Content of the shell's persistent page-turn surface. */
@Composable
fun SettingsContent(
    values: SettingsValues,
    onAction: (SettingsAction) -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
    groupModifier: @Composable (Int) -> Modifier = { Modifier },
    onScrolled: (Boolean) -> Unit = {},
    scroll: ScrollState = rememberScrollState(),
    sceneEnabled: Boolean = true,
) {
    val scrollCallback = rememberUpdatedState(onScrolled)
    LaunchedEffect(scroll) {
        snapshotFlow { scroll.value > 0 }.collect { scrollCallback.value(it) }
    }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        Trace.beginSection("Mimi.Settings.Content")
        val availableWidth = maxWidth - PressSpacing.chromeMargin * 2
        val defaultColumns = if (maxWidth >= 600.dp) 3 else 2
        val groups = remember(values, defaultColumns) { settingsGroups(values, defaultColumns) }
        val density = LocalDensity.current
        val hidden = values.room == SettingsRoom.Hidden
        val sectionLineHeight = PressTheme.typography.section.lineHeight
        val sectionPixels = with(density) { sectionLineHeight.toPx() }
        val iconPixels = with(density) { 20.dp.toPx() }
        // Hidden's additional stacked rows accumulate Blink's 1/64px line box rounding.
        val layoutLineHeight = if (hidden) 20.140625.sp else settingsRowLineHeight
        val choicePixels = with(density) { layoutLineHeight.toPx().coerceAtLeast(iconPixels) }
        val positions = remember(groups, hidden, sectionPixels, choicePixels, iconPixels) {
            val choiceRemainder = choicePixels - choicePixels.roundToInt()
            val iconCenterRemainder = (choicePixels - iconPixels) / 2f -
                ((choicePixels.roundToInt() - iconPixels.roundToInt()) / 2f).roundToInt()
            // CSS adds fractional line boxes before snapping each row to physical pixels.
            var fractionalPixels = 0f
            fun correction(height: Float): Int {
                val previous = fractionalPixels.roundToInt()
                fractionalPixels += height - height.roundToInt()
                return fractionalPixels.roundToInt() - previous
            }
            groups.map { group ->
                val headingCorrection = correction(sectionPixels)
                val sheetRemainder = fractionalPixels - fractionalPixels.roundToInt()
                val mixedSheet = group.rows.first() is ChoiceRow && group.rows.last() is LinkRow
                // The clipped sheet with stacked and full-height rows paints its leading
                // paper edge a pixel earlier when the device origin rounds up.
                val leadingPixel = if (hidden && mixedSheet && sheetRemainder < 0f) -1 else 0
                val rowPositions = group.rows.mapIndexed { index, row ->
                    val remainder = fractionalPixels - fractionalPixels.roundToInt()
                    val leading = if (index == 0) leadingPixel else 0
                    if (row is ChoiceRow) RowPosition(
                        correction(choicePixels) - leading,
                        remainder,
                        remainder + iconCenterRemainder,
                        remainder + choiceRemainder - leading,
                    ) else RowPosition(0, remainder, remainder)
                }
                GroupPosition(headingCorrection, leadingPixel, rowPositions)
            }
        }
        Column(
            Modifier.fillMaxWidth().verticalScroll(scroll)
                .padding(start = PressSpacing.chromeMargin, end = PressSpacing.chromeMargin, top = PressSpacing.s1),
        ) {
            SettingsRoomCard(values.room, groupModifier(0)) { onAction(SettingsAction.ChangeRoom) }
            groups.forEachIndexed { index, group ->
                SettingsGroup(group, groupModifier(index + 1), availableWidth, positions[index], hidden, sceneEnabled, onAction)
            }
            Spacer(Modifier.height(PressSpacing.s8 + bottomInset))
        }
        Trace.endSection()
    }
}

private val speeds = listOf(.5, .75, 1.0, 1.25, 1.5, 2.0)
private val captionSizes = listOf(20, 22, 24)
private val columnChoices = listOf(2, 3, 4)
private val settingsRowLineHeight = 20.15.sp

private fun settingsGroups(values: SettingsValues, defaultColumns: Int): List<SettingsGroupModel> = buildList {
    val hidden = values.room == SettingsRoom.Hidden
    add(SettingsGroupModel("外观", buildList {
        add(ChoiceRow("主题", SettingsGlyph.Moon, listOf("智能入夜", "浅色", "深色"), values.theme.ordinal) {
            SettingsAction.Theme(SettingsTheme.entries[it])
        })
        add(ChoiceRow("界面风格", SettingsGlyph.Disc, listOf("黑胶暖纸"), 0, onSelect = null))
        add(ChoiceRow("曲库样式", SettingsGlyph.Stack, listOf("立体", "经典"), values.libraryStyle.ordinal) {
            SettingsAction.LibraryStyle(SettingsLibraryStyle.entries[it])
        })
        if (values.libraryStyle == SettingsLibraryStyle.Field) add(SceneRow)
        if (hidden) {
            add(ChoiceRow("字幕字号", SettingsGlyph.Subtitle, captionSizes.map(Int::toString), captionSizes.indexOf(values.captionSize)) {
                SettingsAction.CaptionSize(captionSizes[it])
            })
        } else {
            add(SwitchRow("点击音效", SettingsGlyph.Sound, values.clickSounds) { SettingsAction.ClickSounds(it) })
        }
    }))
    add(SettingsGroupModel(
        "播放",
        listOf(
            ChoiceRow("播放速度", SettingsGlyph.Play, listOf("0.5×", "0.75×", "1×", "1.25×", "1.5×", "2×"),
                speeds.indexOf(values.speed), mono = true) { SettingsAction.Speed(speeds[it]) },
            ChoiceRow("循环方式", SettingsGlyph.Repeat, listOf("顺序播放", "列表循环", "单曲循环"), values.repeat.ordinal) {
                SettingsAction.Repeat(SettingsRepeat.entries[it])
            },
            AppearanceRow,
        ),
    ))
    if (hidden) {
        add(SettingsGroupModel(
            "字幕与翻译",
            listOf(
                LinkRow("转写模型", SettingsGlyph.Sound, SettingsDestination.SubtitleModels, values.transcriptionModel),
                LinkRow("翻译模型", SettingsGlyph.Subtitle, SettingsDestination.SubtitleModels, values.translationModel),
                LinkRow("模型与 API", SettingsGlyph.Subtitle, SettingsDestination.SubtitleModels,
                    if (values.subtitleKeyConfigured) "已配置" else "未配置"),
                LinkRow("字幕任务", SettingsGlyph.Library, SettingsDestination.SubtitleJobs),
            ),
        ))
    }
    add(SettingsGroupModel("资料库", buildList {
        if (hidden) {
            val columns = values.libraryColumns ?: defaultColumns
            add(ChoiceRow("每行作品数", SettingsGlyph.Grid, columnChoices.map { "$it 列" }, columnChoices.indexOf(columns)) {
                SettingsAction.LibraryColumns(columnChoices[it])
            })
        } else {
            add(LinkRow("设备与线路", SettingsGlyph.Link, SettingsDestination.DevicesAndRoutes,
                if (values.remoteConnected) "已连接" else ""))
        }
        val offlineLabel = values.offline?.label() ?: if (values.offlineLoading) "…" else ""
        add(LinkRow("离线内容", SettingsGlyph.Down, SettingsDestination.OfflineContent, offlineLabel))
    }))
    if (hidden) {
        add(SettingsGroupModel(
            "统计与记录",
            listOf(
                LinkRow("播放统计", SettingsGlyph.Chart, SettingsDestination.ListeningStats),
            ),
        ))
        val fingerprint = when (values.fingerprint) {
            SettingsFingerprint.Loading -> LinkRow("指纹快捷解锁", SettingsGlyph.Lock, value = "…")
            SettingsFingerprint.Unavailable -> LinkRow("指纹快捷解锁", SettingsGlyph.Lock, value = "不可用")
            SettingsFingerprint.Off, SettingsFingerprint.On ->
                SwitchRow("指纹快捷解锁", SettingsGlyph.Lock, values.fingerprint == SettingsFingerprint.On) {
                    SettingsAction.Open(SettingsDestination.Fingerprint)
                }
        }
        add(SettingsGroupModel("安全", listOf(fingerprint, LinkRow("修改密码", SettingsGlyph.Lock, SettingsDestination.ChangePin))))
    }
    add(SettingsGroupModel("关于", listOf(LinkRow("开源组件", SettingsGlyph.Library, SettingsDestination.Licenses))))
}

private data class SettingsGroupModel(val title: String, val rows: List<SettingsRowModel>)
private data class GroupPosition(val extraHeadingHeight: Int, val leadingPixel: Int, val rows: List<RowPosition>)
private data class RowPosition(
    val extraHeight: Int,
    val topRemainder: Float,
    val iconOffsetY: Float,
    val segmentOffsetY: Float = 0f,
)
private sealed interface SettingsRowModel
private data object AppearanceRow : SettingsRowModel
private data object SceneRow : SettingsRowModel
private data class ChoiceRow(
    val label: String,
    val glyph: SettingsGlyph,
    val options: List<String>,
    val selected: Int,
    val mono: Boolean = false,
    val onSelect: ((Int) -> SettingsAction)?,
) : SettingsRowModel

private data class LinkRow(
    val label: String,
    val glyph: SettingsGlyph,
    val destination: SettingsDestination? = null,
    val value: String = "",
) : SettingsRowModel

private data class SwitchRow(
    val label: String,
    val glyph: SettingsGlyph,
    val checked: Boolean,
    val action: (Boolean) -> SettingsAction,
) : SettingsRowModel

@Composable
private fun SettingsGroup(
    group: SettingsGroupModel,
    modifier: Modifier,
    width: Dp,
    position: GroupPosition,
    hidden: Boolean,
    sceneEnabled: Boolean,
    onAction: (SettingsAction) -> Unit,
) {
    Column(Modifier.settingsGroupLayer(modifier).padding(top = PressSpacing.s6)) {
        PressText(
            group.title, PressType.Section,
            Modifier.adjustSettingsHeight(position.extraHeadingHeight)
                .padding(start = PressSpacing.s1, end = PressSpacing.s1, bottom = PressSpacing.s3),
            color = PressTheme.colors.sec,
        )
        Column(
            Modifier.fillMaxWidth()
                .placeSettingsSheet(position.leadingPixel)
                .pressSurface(PressSurface.Paper, radius = PressRadii.card)
                .clip(RoundedCornerShape(PressRadii.card)),
        ) {
            group.rows.forEachIndexed { index, model ->
                val rowPosition = position.rows[index]
                val dividerEndOffset = if (index == 1) position.leadingPixel else 0
                val row = Modifier.settingsHairline(index != 0, rowPosition.topRemainder, hidden, dividerEndOffset)
                    .adjustSettingsHeight(rowPosition.extraHeight)
                when (model) {
                    AppearanceRow -> PlayerStyleChoices(row)
                    SceneRow -> {
                        val choice=LocalSceneSelection.current
                        if(choice!=null){
                            val colors=PressTheme.colors
                            Row(row.fillMaxWidth().padding(horizontal=16.dp,vertical=5.dp),
                                verticalAlignment=Alignment.CenterVertically){
                                SettingsLabel("原声架场景",SettingsGlyph.Stack,Modifier.weight(1f),rowPosition.iconOffsetY)
                                ShelfSceneMenu(ShelfScene.labels,choice.value.ordinal,sceneEnabled,colors.ink,colors.sec,
                                    colors.paper,colors.inset,PressTheme.tint.deep,colors.hair,PressTheme.typography.meta,
                                    onPick = { i -> choice.select(ShelfScene.entries[i]) })
                            }
                        }
                    }
                    is ChoiceRow -> SettingsChoice(model, row, rowPosition, onAction)
                    is LinkRow -> SettingsLink(model, row, (width - 32.dp) * .58f, rowPosition.iconOffsetY, onAction)
                    is SwitchRow -> SettingsToggle(model, row, rowPosition.iconOffsetY, onAction)
                }
            }
        }
    }
}

@Composable
private fun SettingsChoice(row: ChoiceRow, modifier: Modifier, position: RowPosition, onAction: (SettingsAction) -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsLabel(row.label, row.glyph, iconOffsetY = position.iconOffsetY)
        PressSegmented(
            row.options, row.selected, { index -> row.onSelect?.invoke(index)?.let(onAction) },
            Modifier.semantics { contentDescription = row.label }
                .graphicsLayer { translationY = settingsPaintTop(position.segmentOffsetY) },
            equalWidth = true, mono = row.mono, inputEnabled = row.onSelect != null, labelColorDurationMillis = 200,
        )
    }
}

@Composable
private fun SettingsLink(row: LinkRow, modifier: Modifier, maxEndWidth: Dp, iconOffsetY: Float, onAction: (SettingsAction) -> Unit) {
    val value = if (row.destination == SettingsDestination.DevicesAndRoutes) {
        val progress by SyncRun.progress.collectAsState()
        progress?.takeIf { it.running }?.let { "同步 ${it.overall}%" } ?: row.value
    } else row.value
    val interaction = remember { MutableInteractionSource() }
    val highlight by interaction.collectIsPressedAsState()
    val highlightAlpha by animateFloatAsState(if (highlight) .05f else 0f, tween(120, easing = PressSpring.FadeEasing))
    val colors = PressTheme.colors
    val click = if (row.destination == null) Modifier else {
        Modifier.clickable(interaction, indication = null, role = Role.Button) {
            onAction(SettingsAction.Open(row.destination))
        }
    }
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).then(click)
            .drawBehind { if (highlightAlpha > 0f) drawRect(colors.ink, alpha = highlightAlpha) }
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsLabel(row.label, row.glyph, Modifier.weight(1f), iconOffsetY)
        if (value.isNotEmpty() || row.destination != null) {
            Row(Modifier.widthIn(max = maxEndWidth), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (value.isNotEmpty()) PressStyledText(
                    value, modifier = Modifier.weight(1f, fill = false),
                    style = PressTheme.typography.body.copy(color = colors.sec, lineHeight = settingsRowLineHeight),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (row.destination != null) SettingsIcon(SettingsGlyph.Forward, colors.ter, 16.dp)
            }
        }
    }
}

@Composable
private fun SettingsToggle(row: SwitchRow, modifier: Modifier, iconOffsetY: Float, onAction: (SettingsAction) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val highlight by interaction.collectIsPressedAsState()
    val highlightAlpha by animateFloatAsState(if (highlight) .05f else 0f, tween(120, easing = PressSpring.FadeEasing))
    val colors = PressTheme.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(row.checked, interaction, indication = null, role = Role.Switch) { onAction(row.action(it)) }
            .drawBehind { if (highlightAlpha > 0f) drawRect(colors.ink, alpha = highlightAlpha) }
            .padding(start = 16.dp, end = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsLabel(row.label, row.glyph, Modifier.weight(1f), iconOffsetY)
        PressSwitch(row.checked)
    }
}

@Composable
private fun SettingsLabel(label: String, glyph: SettingsGlyph, modifier: Modifier = Modifier, iconOffsetY: Float = 0f) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        val pixelOffset = iconOffsetY.roundToInt().toFloat()
        val iconModifier = if (pixelOffset == 0f) Modifier else Modifier.drawWithContent {
            translate(top = pixelOffset) { this@drawWithContent.drawContent() }
        }
        PressIcon(
            glyph.drawable, 20.dp, iconModifier, color = PressTheme.colors.sec,
        )
        PressStyledText(label, style = PressTheme.typography.body.copy(lineHeight = settingsRowLineHeight))
    }
}

private fun Modifier.adjustSettingsHeight(pixels: Int): Modifier {
    if (pixels == 0) return this
    return layout { child, constraints ->
        val row = child.measure(constraints)
        layout(row.width, constraints.constrainHeight(row.height + pixels)) { row.placeRelative(0, 0) }
    }
}

/** Give the shell's reusable render layer room for paper shadows without changing flow layout. */
private fun Modifier.settingsGroupLayer(motion: Modifier): Modifier {
    if (motion == Modifier) return this
    return layout { child, constraints ->
        val inset = PressShadowOutset.roundToPx()
        val extra = inset * 2
        val layer = child.measure(constraints.offset(extra, extra))
        layout(layer.width - extra, layer.height - extra) {
            layer.placeRelative(-inset, -inset)
        }
    }.then(motion).padding(PressShadowOutset)
}

private fun Modifier.placeSettingsSheet(leadingPixel: Int): Modifier {
    if (leadingPixel == 0) return this
    return layout { child, constraints ->
        val sheet = child.measure(constraints)
        layout(sheet.width, constraints.constrainHeight(sheet.height + leadingPixel)) {
            sheet.placeRelative(0, leadingPixel)
        }
    }
}

@Composable
private fun Modifier.settingsHairline(show: Boolean, topRemainder: Float, hidden: Boolean, endOffset: Int): Modifier {
    if (!show) return this
    val color = PressTheme.colors.hair
    return drawBehind {
        val start = 48.dp.toPx()
        val top = if (hidden) topRemainder.roundToInt().toFloat() else settingsPaintTop(topRemainder)
        // Chromium stores the declared .6px height in 1/64px layout units.
        val bottom = (topRemainder + .59375.dp.toPx()).roundToInt().toFloat() + endOffset
        drawRect(color, topLeft = Offset(start, top), size = Size((size.width - start).coerceAtLeast(0f), (bottom - top).coerceAtLeast(1f)))
    }
}

// The legacy clipped paper panel snaps the first painted edge on the device pixel grid.
private fun settingsPaintTop(offset: Float): Float = (offset + .25f).roundToInt().toFloat()

@Composable
private fun SettingsRoomCard(room: SettingsRoom, modifier: Modifier, onClick: () -> Unit) {
    val toHidden = room == SettingsRoom.Public
    val pageColors = PressTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val pressed = interaction.collectIsPressedAsState()
    val target = if (pressed.value) 1f else 0f
    val travel by animateFloatAsState(target, tween(160, easing = PressSpring.FadeEasing), label = "Room card press")
    val discTravel by animateFloatAsState(
        target, tween(PressSpring.CssDurationMillis, easing = PressSpring.CssEasing), label = "Room card record",
    )
    PressTheme(dark = toHidden, tint = PressTint.Plum) {
        val colors = PressTheme.colors
        Row(
            Modifier.settingsGroupLayer(modifier).fillMaxWidth().heightIn(min = 88.dp)
                .clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
                .graphicsLayer {
                    translationY = 1.dp.toPx() * travel
                    scaleX = 1f - .008f * travel
                    scaleY = scaleX
                }
                .pressSurface(
                    PressSurface.RoomCard, PressRadii.card, PressSurface.RoomCardSunk, shadowColors = pageColors,
                    alternateFraction = { travel },
                )
                .clip(RoundedCornerShape(PressRadii.card))
                .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(90.dp, 58.dp)) {
                PressDisc(
                    50.dp,
                    Modifier.offset(38.dp, 4.dp).graphicsLayer {
                        translationX = 7.dp.toPx() * discTravel
                        rotationZ = 40f * discTravel
                    },
                    label = false, caustic = false,
                )
                Box(Modifier.size(58.dp).pressSurface(PressSurface.RoomSleeve, PressRadii.sleeve),
                    contentAlignment = Alignment.Center) {
                    SettingsIcon(SettingsGlyph.Lock, colors.ink, 22.dp)
                }
            }
            PressText(if (toHidden) "进入隐藏空间" else "锁定隐藏空间", PressType.Section, Modifier.weight(1f))
            Box(
                Modifier.size(46.dp).pressSurface(PressSurface.RoomKey, shadowColors = pageColors),
                contentAlignment = Alignment.Center,
            ) {
                SettingsIcon(SettingsGlyph.Forward, colors.canvas, 18.dp)
            }
        }
    }
}

private enum class SettingsGlyph(@param:DrawableRes val drawable: Int) {
    Moon(R.drawable.pr_ic_moon),
    Disc(R.drawable.pr_ic_disc),
    Stack(R.drawable.pr_ic_stack),
    Grid(R.drawable.pr_ic_grid),
    Subtitle(R.drawable.pr_ic_subtitle),
    Sound(R.drawable.pr_ic_sound),
    Play(R.drawable.pr_ic_play),
    Repeat(R.drawable.pr_ic_repeat),
    Library(R.drawable.pr_ic_library),
    Link(R.drawable.pr_ic_link),
    Down(R.drawable.pr_ic_down),
    Chart(R.drawable.pr_ic_chart),
    Lock(R.drawable.pr_ic_lock),
    Forward(R.drawable.pr_ic_forward),
}

@Composable
private fun SettingsIcon(glyph: SettingsGlyph, color: Color, edge: Dp) {
    PressIcon(glyph.drawable, edge, color = color)
}
