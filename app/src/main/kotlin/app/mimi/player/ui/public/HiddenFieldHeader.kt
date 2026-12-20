package app.mimi.player.ui.public

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mimi.player.R
import app.mimi.player.ui.press.PressIcon
import app.mimi.player.ui.press.PressRoundButton
import app.mimi.player.ui.press.PressSearch
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressSurface
import app.mimi.player.ui.press.PressText
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressType
import app.mimi.player.ui.press.pressSurface

@Composable
internal fun HiddenFieldHeader(
    favoritesOnly: Boolean,
    topInset: Dp,
    gearRotation: State<Float>?,
    searching: Boolean,
    query: String,
    onQuery: (String) -> Unit,
    menuOpen: Boolean,
    onMenu: (Boolean) -> Unit,
    onAction: (HiddenAction) -> Unit,
    interactive: Boolean,
    modifier: Modifier,
) {
    val spacing = PressTheme.spacing
    val gap = when (LocalConfiguration.current.screenWidthDp) {
        in 0..369 -> spacing.s1
        in 370..399 -> spacing.s2
        else -> spacing.s3
    }
    val focusManager = LocalFocusManager.current
    fun closeSearch() {
        focusManager.clearFocus()
        onAction(HiddenAction.SetSearch(false))
    }
    BackHandler(enabled = interactive && (menuOpen || searching)) {
        if (menuOpen) onMenu(false) else closeSearch()
    }
    Row(
        modifier.fillMaxWidth().padding(top = topInset + spacing.s5),
        horizontalArrangement = Arrangement.spacedBy(gap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Only the space left of the lock changes. Keep the measured edge fixed even during a reversal.
        val expanded = animateFloatAsState(if (searching) 1f else 0f, PressSpring.spec(), label = "field search")
        Row(
            Modifier.weight(1f).graphicsLayer {
                val fraction = if (searching) expanded.value else 1f - expanded.value
                transformOrigin = TransformOrigin(1f, .5f)
                scaleX = .86f + .14f * fraction
                alpha = fraction.coerceIn(0f, 1f)
            },
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (searching) {
                val focus = remember { FocusRequester() }
                PressSearch(
                    query, onQuery, "搜索作品", Modifier.weight(1f),
                    onClear = if (gap == spacing.s3) ({ onQuery("") }) else null, onSearch = { focusManager.clearFocus() },
                    inputModifier = Modifier.focusRequester(focus)
                        .semantics { contentDescription = "搜索音声、曲目、编号或分类" }
                        .publicQaTag("mimi.hidden.search.input"),
                    searchIcon = R.drawable.pr_ic_pr_search,
                )
                LaunchedEffect(focus) { focus.requestFocus() }
                PressRoundButton({ onAction(HiddenAction.OpenFilters) }, contentDescription = "筛选") { color, size ->
                    PressIcon(R.drawable.pr_ic_pr_filter, size, color = color)
                }
                PressRoundButton(::closeSearch, contentDescription = "关闭搜索") { color, size ->
                    PressIcon(R.drawable.pr_ic_pr_close, size, color = color)
                }
            } else {
                PressText(if (favoritesOnly) "收藏" else "音声库", PressType.Display,
                    Modifier.weight(1f).offset(y = (-.5).dp).semantics { heading() },
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                PressRoundButton({ onMenu(!menuOpen) }, selected = menuOpen, contentDescription = "更多") { color, size ->
                    PressIcon(R.drawable.pr_ic_pr_more, size, color = color)
                }
                PublicRound(PublicIcon.Search, "搜索") { onAction(HiddenAction.SetSearch(true)) }
            }
        }
        PressRoundButton({ onAction(HiddenAction.Lock) }, contentDescription = "锁定") { color, size ->
            PressIcon(R.drawable.pr_ic_pr_lock, size, color = color)
        }
        PressRoundButton(
            { onAction(HiddenAction.OpenSettings) }, contentDescription = "设置",
            responseTraceTag = SettingsOpenPressTraceTag,
        ) { color, size ->
            PublicGlyph(PublicIcon.Settings, color, size, Modifier.graphicsLayer { rotationZ = gearRotation?.value ?: 0f })
        }
    }
}

@Composable
internal fun HiddenFieldMenu(
    open: Boolean,
    favoritesOnly: Boolean,
    topInset: Dp,
    dismiss: () -> Unit,
    onAction: (HiddenAction) -> Unit,
) {
    val spacing = PressTheme.spacing
    val diameter = PressTheme.sizes.roundButton
    val origin = TransformOrigin(.5f, 0f)
    // Use the same secure window, outside the measured header and below its one-tap lock.
    AnimatedVisibility(
        visible = open,
        modifier = Modifier.padding(top = topInset + spacing.s5 + diameter),
        enter = EnterTransition.None, exit = ExitTransition.None,
    ) {
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { dismiss() } }) {
            Column(
                Modifier.align(Alignment.TopEnd)
                    .padding(top = spacing.s2, end = spacing.margin + (diameter + spacing.s3) * 2)
                    .width(168.dp)
                    .animateEnterExit(
                        enter = fadeIn(PressSpring.spec()) + scaleIn(PressSpring.spec(), .94f, origin),
                        exit = fadeOut(PressSpring.spec()) + scaleOut(PressSpring.spec(), .94f, origin),
                    )
                    .pressSurface(PressSurface.Paper, PressTheme.radii.card)
                    .padding(vertical = spacing.s2),
            ) {
                if (!favoritesOnly) FieldMenuItem("添加作品", { onAction(HiddenAction.Import) }) {
                    PressIcon(R.drawable.pr_ic_pr_plus, 20.dp, color = PressTheme.colors.ink)
                }
                FieldMenuItem("列表视图", { onAction(HiddenAction.ToggleField) }) {
                    PublicGlyph(PublicIcon.List, PressTheme.colors.ink, 20.dp)
                }
            }
        }
    }
}

@Composable
private fun FieldMenuItem(label: String, action: () -> Unit, icon: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(PressTheme.sizes.roundButton).publicPress(onClick = action)
            .padding(horizontal = PressTheme.spacing.s4),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PressTheme.spacing.s3),
    ) {
        icon()
        PressText(label, PressType.Body)
    }
}
