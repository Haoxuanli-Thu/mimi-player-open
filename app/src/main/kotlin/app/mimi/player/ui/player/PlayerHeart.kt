package app.mimi.player.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressTheme

@Composable
internal fun PlayerHeart(
    icon: PlayerIcon,
    favorite: Boolean,
    description: String,
    onClick: () -> Unit,
    pressTravel: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var pointerDown by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        if (pointerDown || pressed) .92f else 1f,
        tween(120, easing = PressSpring.FadeEasing),
        label = "Heart press",
    )
    val colors = PressTheme.colors
    val tint = PressTheme.tint.tint
    Box(
        Modifier.size(PressTheme.sizes.roundButton)
            .semantics {
                contentDescription = description
                selected = favorite
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val start = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (start.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                    pointerDown = true
                    try {
                        while (true) {
                            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == start.id } ?: break
                            if (!change.pressed) break
                        }
                    } finally {
                        pointerDown = false
                    }
                }
            }
            .clickable(interaction, indication = null, role = Role.Button, onClick = onClick)
            .graphicsLayer {
                val traveling = pressTravel && pointerDown
                val amount = scale * if (traveling) .97f else 1f
                scaleX = amount
                scaleY = amount
                translationY = if (traveling) 1.dp.toPx() else 0f
            },
        contentAlignment = Alignment.Center,
    ) {
        PlayerGlyph(icon, if (favorite) tint else colors.sec, 22.dp, filled = favorite)
    }
}
