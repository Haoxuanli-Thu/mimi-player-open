package app.mimi.player.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import app.mimi.player.ui.press.PressColors
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressTintPair

/** While an album is visible, pass the returned artwork to PlayerModel.disc before entering the player. */
@Composable
fun rememberPreparedPublicPlayerDisc(model: PlayerModel): PlayerDiscArtwork? {
    PreloadPlayerIcons()
    return rememberPlayerDisc(model, hidden = false)
}

@Composable
internal fun rememberPlayerDisc(
    model: PlayerModel,
    hidden: Boolean,
    borrowed: PlayerDiscArtwork? = null,
): PlayerDiscArtwork? {
    val colors = PressTheme.colors
    val tint = PressTheme.tint
    val mono = PressTheme.resources?.mono600
    val density = LocalDensity.current.density
    val screen = LocalConfiguration.current
    val width = screen.screenWidthDp.toFloat()
    val height = screen.screenHeightDp.toFloat()
    val geometry = if (hidden) hiddenStageGeometry(height, width) else playerStageGeometry(height, width)
    val style = PlayerStyles.current()
    val base = playerDiscSpec(model, hidden, colors, tint, geometry.discSize, density)
    val incoming = LocalDiscHandoff.current?.seed?.takeIf {
        it.spec.workId == base.workId && it.spec.label == base.label
    }
    val spec = base.withPlayerStyle(model, style, incoming?.spec?.album)
    val seed = incoming?.takeIf {
        it.spec.material == spec.material && it.spec.ringTitle == spec.ringTitle
    }
    val warmed = model.disc?.takeIf { it.spec == spec && it.mono == mono }
        ?: borrowed?.takeIf { it.spec == spec && it.mono == mono }
        ?: seed?.takeIf { it.spec.copy(cover = spec.cover) == spec && it.mono == mono }
    // Keep the last texture on screen while a new style is prepared. Never carry artwork across works.
    return key(model.workId) {
        val disc by produceState(warmed ?: seed, spec, mono, warmed) {
            value = warmed ?: preparePlayerDisc(spec, mono)
        }
        warmed ?: disc ?: seed
    }
}

/** Keep the field's lettering when the player redraws the disc at its landing size. */
internal fun PlayerDiscSpec.withPlayerStyle(model: PlayerModel, style: PlayerAppearance, caseTitle: String?) = copy(
    album = caseTitle ?: album,
    ringTitle = style.layout.inscription(caseTitle ?: model.title),
    material = style.material.id,
    cover = model.cover,
)

internal fun playerDiscSpec(
    model: PlayerModel,
    hidden: Boolean,
    colors: PressColors,
    tint: PressTintPair,
    sizeDp: Float,
    density: Float,
): PlayerDiscSpec {
    val label = trackCountLabel(model)
    val albumLabel = model.albumTitle
    return PlayerDiscSpec(
        model.workId, albumLabel, label,
        tint.tint, tint.deep, colors.paper, colors.ink, colors.canvas, sizeDp, density,
        grooveSeedKey = if (hidden) albumLabel else model.workId,
    )
}

// Set the starting blend before the first draw of a new texture. Resetting it in a
// launched coroutine can expose the incoming material for one frame before the fade.
internal class DiscFade(outgoing: PlayerDiscArtwork?) {
    val fraction = Animatable(if (outgoing == null) 1f else 0f).apply { updateBounds(0f, 1f) }
    var previous by mutableStateOf(outgoing)
}

private class LastDisc(var value: PlayerDiscArtwork? = null)

@Composable
internal fun rememberDiscFade(artwork: PlayerDiscArtwork?): DiscFade {
    val last = remember(artwork?.spec?.workId, artwork?.spec?.label) { LastDisc() }
    val fade = remember(last, artwork) { DiscFade(last.value) }
    SideEffect { last.value = artwork }
    LaunchedEffect(fade) {
        if (fade.previous != null) {
            fade.fraction.animateTo(1f, PressSpring.spec())
            fade.previous = null
        }
    }
    return fade
}
