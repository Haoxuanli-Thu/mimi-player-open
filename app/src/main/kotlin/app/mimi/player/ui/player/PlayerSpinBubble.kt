package app.mimi.player.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressTheme
import kotlin.math.abs

@Composable
internal fun PlayerSpinBubble(stage: PlayerStageState, modifier: Modifier) {
    val colors = PressTheme.colors
    val start = with(LocalDensity.current) { (-8).dp.roundToPx() }
    val fade = tween<Float>(140, easing = PressSpring.FadeEasing)
    AnimatedVisibility(
        visible = stage.spinReadoutVisible,
        modifier = modifier.clearAndSetSemantics { hideFromAccessibility() },
        enter = fadeIn(fade) + slideInVertically(PressSpring.spec()) { start } + scaleIn(PressSpring.spec(), initialScale = .94f),
        exit = fadeOut(fade) + slideOutVertically(PressSpring.spec()) { start } + scaleOut(PressSpring.spec(), targetScale = .94f),
    ) {
        Box(
            Modifier.height(36.dp).shadow(8.dp, CircleShape).background(colors.ink, CircleShape)
                .padding(horizontal = PressTheme.spacing.s4),
            contentAlignment = Alignment.Center,
        ) {
            val readout = stage.spinReadout
            val sign = if (readout.deltaSeconds < 0) "−" else "+"
            BasicText(
                clockMinutes(readout.elapsedSeconds * 1000L) + "  " + sign + clockMinutes(abs(readout.deltaSeconds) * 1000L),
                style = PressTheme.typography.time.copy(color = colors.paper, fontSize = 13.sp, lineHeight = 13.sp, letterSpacing = .4.sp),
                maxLines = 1,
            )
        }
    }
}
