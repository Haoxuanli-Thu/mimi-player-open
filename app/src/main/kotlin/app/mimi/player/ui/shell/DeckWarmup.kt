package app.mimi.player.ui.shell

import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.media.ImageReader
import android.os.Trace
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.dp
import app.mimi.player.field.render.FieldHwuiWarmup
import app.mimi.player.ui.player.DiscHandoff
import app.mimi.player.ui.player.LocalPlayerCoverPose
import app.mimi.player.ui.player.PlayerCoverPose
import app.mimi.player.ui.player.PlayerDiscArtwork
import app.mimi.player.ui.press.PressDisc
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

/** Visual classes whose real deck has already been drawn once on the shared Skia context. */
private val warmedDecks = mutableStateSetOf<Any>()

/**
 * Host the player deck in one stable Layout -> Box structure, whether it is visible or parked.
 * Visible ([park] false) places it normally. Parked measures without placing, except for
 * one idle frame per visual class ([warmKey]). On that frame the deck is placed two widths
 * outside the window, never drawn to it, handed a mid-reveal [DiscHandoff] so it draws its
 * case path, and its real display list is replayed off-screen in the trip's variants. Skia
 * then holds every program the trip uses before the first tap, instead of compiling them
 * mid-flight.
 */
@Composable
internal fun ParkedDeck(
    park: Boolean,
    warmKey: Any?,
    seed: PlayerDiscArtwork?,
    modifier: Modifier = Modifier,
    content: @Composable (warm: DiscHandoff?) -> Unit,
) {
    val pending = park && warmKey != null && warmKey !in warmedDecks
    var recorded by remember { mutableStateOf<RenderNode?>(null) }
    // While pending, the parked player draws its case path mid-reveal: the ground at reveal
    // alpha, the rising sleeve, and the chrome on a sub-pixel slide. The real case seed matters:
    // it switches the sleeve to the case cover and the disc to its artwork. Hold it until the
    // replay is done: the captured node references the deck's live child display lists, so
    // withdrawing the handoff after capture would re-record them at rest before the replay.
    val warm = if (pending) remember(seed) { midReveal(seed) } else null
    val handoff by rememberUpdatedState(warm)
    if (pending) LaunchedEffect(warmKey) {
        try {
            FieldHwuiWarmup.finished.first { it }
            // A deck that is never drawn within a few frames is not worth a frame loop.
            val deck = recordedDeck { recorded }
            if (deck != null) {
                // Replay on the main thread so no child node is re-recorded while another
                // renderer syncs it. A failed replay still counts: never retry every frame.
                renderDeck(deck) {
                    // Then landed: full ground, sleeve and chrome. The children re-record from
                    // the handoff's state within a frame; the captured node replays them as they are.
                    val landed = handoff ?: return@renderDeck false
                    landed.reveal = 1f
                    landed.chrome = 1f
                    landed.landing = 1f
                    repeat(2) { withFrameNanos { } }
                    true
                }
            }
            warmedDecks += warmKey!!
        } finally {
            recorded?.discardDisplayList()
            recorded = null
        }
    }
    val capture = if (pending) Modifier.drawWithContent {
        if (recorded != null || !drawContext.canvas.nativeCanvas.isHardwareAccelerated) return@drawWithContent
        val width = size.width.roundToInt()
        val height = size.height.roundToInt()
        if (width <= 0 || height <= 0) return@drawWithContent
        val node = RenderNode("Parked player deck").apply { setPosition(0, 0, width, height) }
        val previous = drawContext.canvas
        drawContext.canvas = Canvas(node.beginRecording())
        try {
            drawContent()
        } finally {
            drawContext.canvas = previous
            node.endRecording()
        }
        recorded = node
    } else Modifier
    // A covered deck rests flat and unlanded, but the trip reveals it tilted and landed: a
    // perspective matrix and the landed glint, gloss, rim and contact shadow. The provider always
    // stays in place so the deck keeps its state when the capture pose is withdrawn.
    val pose = if (warm != null) InFlightPose else LocalPlayerCoverPose.current
    Layout(content = {
        Box(capture) {
            CompositionLocalProvider(LocalPlayerCoverPose provides pose) { content(warm) }
            if (warm != null) TurnedDockDisc()
        }
    }, modifier = modifier) { children, constraints ->
        val deck = children.single().measure(constraints)
        layout(deck.width, deck.height) {
            when {
                !park -> deck.place(0, 0)
                // Off-window for the capture frame only: no touch reaches it and nothing shows.
                pending -> deck.place(-deck.width * 2, 0)
            }
        }
    }
}

/**
 * The dock's pressing as it starts to spin when the latch plays: the face's offscreen
 * vinyl-opacity layer with the body's radial gradient drawn under rotation. Recorded with the
 * deck, it replays in every variant; the dock itself first turns it only after the tap.
 */
@Composable
private fun TurnedDockDisc() {
    PressDisc(
        size = 22.dp, modifier = Modifier.offset(17.3.dp, 41.7.dp),
        label = false, caustic = false, isolateBlend = true, rotation = { 23f },
    )
}

/** The stage's resting tilt in flight (PlayerStageState's sway targets), fully landed. */
private val InFlightPose = PlayerCoverPose(pitch = -10f, yaw = -18f, land = 1f)

private fun midReveal(disc: PlayerDiscArtwork?) = DiscHandoff(disc?.spec?.workId.orEmpty(), "").apply {
    seed = disc
    reveal = .43f
    chrome = .43f
    landing = .5f
    spin = .3f
}

private suspend fun recordedDeck(current: () -> RenderNode?): RenderNode? {
    repeat(12) {
        current()?.let { return it }
        withFrameNanos { }
    }
    return current()
}

/**
 * One variant per frame, each in its own warm-up section, so input is handled in between.
 * Skia keys programs by geometry alignment, matrix class and texture filtering, not only by op:
 * the trip fades the chrome on a sub-pixel slide, the close fades the deck in place, and the
 * reveal scales and turns the disc. Rest-state pixels alone would leave those programs to
 * compile mid-flight. After the first pass, [landed] may change the deck and ask for a second.
 *
 * One renderer and one node tree serve both passes. HWUI deletes a node's display list when it
 * loses its last parent, so [root] is recorded once to draw [moved], [moved] always holds the
 * deck, and the variants only change [moved]'s properties.
 */
private suspend fun renderDeck(deck: RenderNode, landed: suspend () -> Boolean) {
    val reader = ImageReader.newInstance(deck.width, deck.height, PixelFormat.RGBA_8888, 2)
    val root = RenderNode("Deck warmup").apply { setPosition(0, 0, deck.width, deck.height) }
    val moved = RenderNode("Deck warmup motion").apply {
        setPosition(0, 0, deck.width, deck.height)
        setHasOverlappingRendering(false)
        pivotX = deck.width / 2f
        pivotY = deck.height / 2f
    }
    val renderer = HardwareRenderer()
    try {
        renderer.setOpaque(true)
        renderer.setSurface(reader.surface)
        renderer.setContentRoot(root)
        moved.beginRecording().drawRenderNode(deck)
        moved.endRecording()
        root.beginRecording().drawRenderNode(moved)
        root.endRecording()
        replay(renderer, reader, moved)
        if (landed()) replay(renderer, reader, moved)
    } catch (failure: RuntimeException) {
        android.util.Log.w("MimiShell", "Could not pre-draw the parked player deck", failure)
    } finally {
        renderer.destroy()
        root.discardDisplayList()
        moved.discardDisplayList()
        reader.close()
    }
}

private suspend fun replay(renderer: HardwareRenderer, reader: ImageReader, moved: RenderNode) {
    // Rest and landing: straight into the window.
    moved.pose(alpha = 1f)
    frame(renderer, reader)
    // The close and interrupt: modulated alpha in place, unfiltered.
    moved.pose(alpha = .5f)
    frame(renderer, reader)
    // The chrome fade: modulated alpha on a sub-pixel slide.
    moved.pose(alpha = .35f, x = .37f, y = 7.41f)
    frame(renderer, reader)
    // The reveal and spin: scaled and turned.
    moved.pose(alpha = .7f, scale = .94f, turn = 3.3f)
    frame(renderer, reader)
}

private fun RenderNode.pose(alpha: Float, x: Float = 0f, y: Float = 0f, scale: Float = 1f, turn: Float = 0f) {
    setAlpha(alpha)
    translationX = x
    translationY = y
    scaleX = scale
    scaleY = scale
    rotationZ = turn
}

private suspend fun frame(renderer: HardwareRenderer, reader: ImageReader) {
    withFrameNanos { }
    Trace.beginSection("mimi:hwui:warmup-deck")
    try {
        renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        reader.acquireLatestImage()?.close()
    } finally {
        Trace.endSection()
    }
}
