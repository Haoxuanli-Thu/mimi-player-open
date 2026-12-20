package app.mimi.player.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Dp
import app.mimi.player.ui.press.PressShadowOutset

private data class PlayerDeckBands(val height: Int, val topEnd: Int, val bottomStart: Int) {
    val disjoint get() = topEnd <= bottomStart
}

/** The stage is empty while the deck fades. Keep exact group opacity where controls overlap the
 * background, and draw the middle gradient directly without a full-window intermediate layer. */
@Composable
internal fun PlayerDeckSurface(
    topInset: Dp,
    bottomInset: Dp,
    bottomSpacing: Dp,
    gradientColors: List<Color>,
    opacity: () -> Float,
    top: @Composable () -> Unit,
    stage: @Composable () -> Unit,
    bottom: @Composable () -> Unit,
) {
    val handoff = LocalDiscHandoff.current
    val cacheBands = LocalCaseDeck.current
    val chrome = if (handoff == null && !cacheBands) Modifier else Modifier.graphicsLayer {
        // Static controls are independent of the moving disc. Keep the band, including
        // its existing shadow outset, until the controls themselves change.
        compositingStrategy = if (cacheBands) androidx.compose.ui.graphics.CompositingStrategy.Offscreen
            else androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
        // Keep the cached texture pixel-aligned once its opacity rounds to fully opaque.
        // Otherwise a sub-0.04 px slide needs a separate filtered, opaque texture program.
        val opacity = handoff?.chrome ?: 1f
        alpha = if (cacheBands && opacity >= 254.5f / 255f) 1f else opacity
        translationY = 18f * (1f - alpha)
    }
    val bands = remember { mutableStateOf(PlayerDeckBands(0, 0, 0)) }
    Layout(
        modifier = Modifier.fillMaxSize()
            .graphicsLayer { alpha = if (bands.value.disjoint) 1f else opacity() }
            .drawWithCache {
                val topY = topInset.toPx()
                val viewport = (size.height - topY - bottomInset.toPx()).coerceAtLeast(1f)
                val gradient = Brush.verticalGradient(gradientColors, startY = topY, endY = topY + viewport * .62f)
                onDrawBehind {
                    val measured = bands.value
                    val fraction = opacity()
                    if (fraction == 1f || !measured.disjoint) {
                        drawRect(gradient, alpha = handoff?.reveal ?: 1f)
                    } else if (fraction > 0f && measured.bottomStart > measured.topEnd) {
                        drawRect(
                            gradient, topLeft = Offset(0f, measured.topEnd.toFloat()),
                            size = Size(size.width, (measured.bottomStart - measured.topEnd).toFloat()), alpha = fraction,
                        )
                    }
                }
            },
        content = {
            Box(
                chrome.deckBand(bands, topInset, bottomInset, gradientColors, opacity, bottom = false)
                    .padding(top = topInset, bottom = PressShadowOutset),
            ) { top() }
            Box(Modifier.fillMaxSize()) {
                app.mimi.player.field.scenes.LocalSceneLook.current?.let { look ->
                    app.mimi.player.field.scenes.SceneFinish(look.scene, look.paint, true,
                        Modifier.matchParentSize().clipToBounds().graphicsLayer { alpha = opacity() })
                }
                stage()
            }
            Column(
                chrome.deckBand(bands, topInset, bottomInset, gradientColors, opacity, bottom = true)
                    .padding(top = PressShadowOutset, bottom = bottomInset + bottomSpacing),
            ) { bottom() }
        },
    ) { children, constraints ->
        val height = constraints.maxHeight
        val outset = PressShadowOutset.roundToPx()
        val loose = constraints.copy(minHeight = 0)
        val head = children[0].measure(loose)
        val stageTop = (head.height - outset).coerceAtLeast(0)
        val deck = children[2].measure(loose.copy(maxHeight = (height - stageTop + outset).coerceAtMost(height)))
        val deckTop = height - deck.height
        val stageHeight = (deckTop + outset - stageTop).coerceIn(0, height - stageTop)
        val scene = children[1].measure(constraints.copy(minHeight = stageHeight, maxHeight = stageHeight))
        bands.value = PlayerDeckBands(height, head.height, deckTop)
        layout(constraints.maxWidth, height) {
            head.place(0, 0)
            scene.place(0, stageTop)
            deck.place(0, deckTop)
        }
    }
}

private fun Modifier.deckBand(
    bands: State<PlayerDeckBands>,
    topInset: Dp,
    bottomInset: Dp,
    gradientColors: List<Color>,
    opacity: () -> Float,
    bottom: Boolean,
): Modifier = graphicsLayer { alpha = if (bands.value.disjoint) opacity() else 1f }
    .drawWithCache {
        val measured = bands.value
        val offset = if (bottom) measured.bottomStart else 0
        val start = topInset.toPx() - offset
        val height = (measured.height - topInset.toPx() - bottomInset.toPx()).coerceAtLeast(1f)
        val gradient = Brush.verticalGradient(gradientColors, startY = start, endY = start + height * .62f)
        onDrawBehind { if (measured.disjoint && opacity() < 1f) drawRect(gradient) }
    }
