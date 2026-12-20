package app.mimi.player.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mimi.player.core.Cue
import app.mimi.player.ui.press.PressButtonVariant
import app.mimi.player.ui.press.PressRoundButton
import app.mimi.player.ui.press.PressTheme

private val videoChrome = Color(0xFF100D14)
private val videoControlsEasing = CubicBezierEasing(.25f, .1f, .25f, 1f)

@Composable
internal fun BoxScope.HiddenFullscreenControls(
    clock: PlayerClock,
    model: PlayerModel,
    actions: PlayerActions,
    onExit: (() -> Unit)?,
    caption: Cue?,
    captionScale: Float,
    safe: PaddingValues,
    frameNanos: () -> Long,
    reduced: () -> Boolean,
    enabled: Boolean,
) {
    var shown by remember { mutableStateOf(true) }
    val opacity = remember { Animatable(1f) }
    LaunchedEffect(shown) {
        if (!shown) opacity.snapTo(0f)
        else if (reduced()) opacity.snapTo(1f)
        else opacity.animateTo(1f, tween(160, easing = videoControlsEasing))
    }
    val toggleLabel = if (shown) "隐藏播放控件" else "显示播放控件"
    Box(
        Modifier.matchParentSize()
            .semantics { contentDescription = toggleLabel }
            .clickable(enabled = enabled, role = Role.Button, interactionSource = null, indication = null) { shown = !shown },
    )

    if (caption != null && (caption.original.isNotBlank() || caption.text.isNotBlank())) {
        val configuration = LocalConfiguration.current
        val bottom = (configuration.screenHeightDp.dp * .04f).coerceIn(12.dp, 32.dp)
        val width = minOf(configuration.screenWidthDp.dp * .88f, 510.dp)
        val type = PressTheme.typography
        Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = bottom).widthIn(max = width)
                .background(videoChrome.copy(alpha = .82f), RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (caption.original.isNotBlank()) {
                BasicText(caption.original, style = type.body.copy(
                    color = Color.White, textAlign = TextAlign.Center, fontSize = 13.5.sp, lineHeight = 20.25.sp,
                ))
            }
            if (caption.text.isNotBlank()) {
                BasicText(caption.text, Modifier.padding(top = 2.dp), style = type.body.copy(
                    color = Color.White, textAlign = TextAlign.Center,
                    fontSize = (19f * captionScale).sp, lineHeight = (27.55f * captionScale).sp,
                ))
            }
        }
    }

    if (shown) {
        val tint = PressTheme.tint
        val fade = remember {
            Brush.verticalGradient(0f to videoChrome.copy(alpha = .88f), .75f to videoChrome.copy(alpha = .58f), 1f to Color.Transparent)
        }
        Column(
            Modifier.align(Alignment.TopCenter).widthIn(max = 860.dp).fillMaxWidth()
                .graphicsLayer { alpha = opacity.value }.background(fade)
                .padding(start = 16.dp, end = 16.dp, top = safe.calculateTopPadding() + 10.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FullscreenVideoButton(PlayerIcon.HiddenPrevious, "上一曲", actions.onPrevious, enabled && model.canGoPrevious)
                FullscreenVideoButton(PlayerIcon.Rewind, "后退10秒", { clock.seek(clock.position - 10_000L, actions.onSeek) }, enabled)
                FullscreenVideoButton(
                    if (clock.playRequested) PlayerIcon.HiddenPause else PlayerIcon.HiddenPlay,
                    if (clock.playRequested) "暂停" else "播放",
                    actions.onToggle, enabled, main = true,
                )
                FullscreenVideoButton(PlayerIcon.Forward, "前进10秒", { clock.seek(clock.position + 10_000L, actions.onSeek) }, enabled)
                FullscreenVideoButton(PlayerIcon.HiddenNext, "下一曲", actions.onNext, enabled && model.canGoNext)
                Spacer(Modifier.weight(1f))
                if (onExit != null) FullscreenVideoButton(PlayerIcon.ExitFullscreen, "退出全屏", onExit, enabled)
            }
            PlayerProgress(clock, Color.White, tint.tint, tint.deep, Color.White, actions.onSeek, frameNanos, reduced, minuteTicks = false)
            PlayerTimes(clock, null, remainingSign = "−", timeColor = Color.White)
        }
    }
}

@Composable
private fun FullscreenVideoButton(icon: PlayerIcon, label: String, onClick: () -> Unit, enabled: Boolean, main: Boolean = false) {
    PressRoundButton(onClick, variant = PressButtonVariant.Bare, enabled = enabled, contentDescription = label) { _, _ ->
        Box(
            Modifier.fillMaxSize().background(if (main) Color.White else videoChrome.copy(alpha = .55f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            PlayerGlyph(icon, if (main) Color(0xFF17131B) else Color.White, 22.dp)
        }
    }
}
