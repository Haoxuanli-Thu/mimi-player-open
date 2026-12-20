package app.mimi.player.ui.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RenderNode
import android.graphics.Shader
import androidx.annotation.WorkerThread
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
import app.mimi.player.field.render.CasePrint
import app.mimi.player.field.render.JewelMesh
import app.mimi.player.ui.press.PressColors
import app.mimi.player.ui.press.PressTint
import app.mimi.player.ui.press.PressTintPair

/** Record into the shared startup HWUI pass on its background worker. */
@WorkerThread
fun recordPlayerHwuiWarmup(canvas: Canvas, density: Float) {
    val art = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply {
        eraseColor(PressTint.Citron.light.deep.toArgb())
        prepareToDraw()
    }
    val stage = playerStageGeometry(room = 165f, width = 222f)
    val columnWidth = 120f * density
    // Reuse the live renderer for the masked path, gradient shadow and reflection.
    val spectrumTint = PressTint.Citron.light
    PlayerSpectrumRenderer(spectrumTint.tint, spectrumTint.deep, PressColors.Light.ink).draw(
        canvas, columnWidth * 2f, 56f * density,
        PlayerSpectrumSample(FloatArray(32) { .6f }, 1L), 1L, playing = true,
    )
    recordRestingSpectrum(canvas, density)
    recordCaseSpectrumWarmup(canvas, density)
    recordSpinningCircles(canvas, density)
    for ((index, colors) in listOf(PressColors.Light, PressColors.Dark).withIndex()) {
        val tint = PressTint.Citron.colors(colors.dark)
        val scene = PlayerSceneColors(colors.canvas, colors.paper, colors.sleeve, colors.inset, colors.ink, tint.tint, tint.deep, colors.dark)
        val spec = PlayerDiscSpec(
            "warmup", "MIMI", "01", tint.tint, tint.deep, colors.paper, colors.ink, colors.canvas, 88f, density,
        )
        val materials = discStyles.map { rasterizePlayerDisc(spec.copy(material = it.id)) }
        val disc = materials.first()
        val renderer = PlayerSceneRenderer(scene, density, art, disc)
        renderer.stage(stage)
        if (index == 0) recordCaseWarmup(canvas, density, art, tint, materials, renderer)

        canvas.save()
        canvas.translate(index * columnWidth, 0f)
        canvas.clipRect(0f, 0f, columnWidth, 240f * density)
        canvas.drawColor(colors.canvas.toArgb())
        // The player deck blends its center gradient directly, outside the controls' layers.
        val gradient = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 0f, columnWidth, tint.tint.toArgb(), colors.canvas.toArgb(), Shader.TileMode.CLAMP)
            alpha = 143
        }
        canvas.drawRect(0f, 0f, columnWidth, columnWidth, gradient)
        canvas.drawMiniPlayer(density, tint)
        val cover = Rect(5f * density, 18f * density, 72f * density, 85f * density)
        val record = Rect(40f * density, 3f * density, 132f * density, 95f * density)
        // Exercise flat, perspective, translucent and waiting draws on the shared HWUI context.
        for (style in materials) {
            renderer.drawFlatDisc(canvas, record, 23f, style, .6f)
        }
        renderer.drawFlatCover(canvas, cover, stage.sleeveSize * density, art)

        canvas.translate(0f, 96f * density)
        canvas.scale(.58f, .58f)
        renderer.draw(canvas, pitch = 0f, yaw = 0f, land = 0f, angle = 23f)
        // The first flight frames can precede prepared AGSL artwork and use a printed sleeve.
        val loading = PlayerSceneRenderer(scene, density, art, discArtwork = null, printOnSleeve = true)
        loading.stage(stage)
        loading.draw(canvas, pitch = -5f, yaw = -9f, land = .5f, angle = 23f, revealProgress = .6f, revealAlpha = .7f)
        canvas.translate(0f, 108f * density)
        renderer.draw(canvas, pitch = -10f, yaw = -18f, land = 1f, angle = 23f, waitAngle = 30f)
        canvas.restore()
    }
}

/**
 * The jewel-case trip draws one perspective mesh over the dimmed field at screen size. Ganesh picks
 * ops from device geometry (atlas vs tessellated stroke paths, circle vs DI-ellipse under the poly
 * matrix), so a miniature mesh warms the wrong programs. Sample every stage of the 1.06 s timeline
 * at phone size, centred on the 720 px warm-up column, for each disc material.
 */
private fun recordCaseWarmup(
    canvas: Canvas,
    density: Float,
    art: Bitmap,
    tint: PressTintPair,
    materials: List<PlayerDiscArtwork>,
    renderer: PlayerSceneRenderer,
) {
    val width = 424f * density
    val height = 924f * density
    val column = 240f * density
    val print = CasePrint(art, "MIMI", tint.tint.toArgb(), 256)
    // A field sleeve left of centre, and the player's tilted landing quad.
    val sleeve = floatArrayOf(
        .30f * width, .40f * height, .52f * width, .40f * height, .52f * width, .50f * height, .30f * width, .50f * height,
        .31f * width, .395f * height, .53f * width, .395f * height, .53f * width, .495f * height, .31f * width, .495f * height,
    )
    val landing = floatArrayOf(.16f * width, .24f * height, .84f * width, .25f * height, .82f * width, .55f * height, .18f * width, .54f * height)
    val square = floatArrayOf(.2f * width, .3f * height, .8f * width, .3f * height,
        .8f * width, .3f * height + .6f * width, .2f * width, .3f * height + .6f * width)
    val overlay = Paint().apply { color = android.graphics.Color.BLACK }
    canvas.save()
    canvas.clipRect(0f, 0f, column, column)
    canvas.translate(column / 2f - width / 2f, column / 2f - height * .455f)
    for ((m, material) in materials.withIndex()) {
        val mesh = JewelMesh(sleeve.copyOf())
        // lift, face, lid at 30 and 95 degrees (front and liner), disc raised, flight, landing fade.
        for (time in floatArrayOf(.06f, .2f, .47f, .6f, .68f, .78f, .93f)) {
            overlay.alpha = (125 * minOf(1f, time / .26f)).toInt()
            canvas.drawRect(0f, 0f, width, height, overlay)
            val waiting = if ((m + (time * 100).toInt()) % 2 == 0) Float.NaN else 30f * m
            mesh.draw(canvas, width, height, time, print, material, landing.takeIf { time > .7f }, 23f + 40f * m, waiting)
        }
        // Reverse hands the disc back from the player's flat disc. An axis-aligned square target
        // makes the disc transform a similarity, which Skia draws with circle ops, not paths.
        for ((k, time) in floatArrayOf(.78f, .93f, 1f).withIndex()) {
            mesh.draw(canvas, width, height, time, print, material, square, 23f + 40f * m,
                if (k == 1) 30f else Float.NaN)
        }
    }
    canvas.restore()
    // The player page fades in over the trip. If it composites through an offscreen layer, its
    // fills, text and textures need the layer's render-target variants as well.
    val page = RenderNode("Case player fade").apply {
        setPosition(0, 0, column.toInt(), column.toInt())
        setUseCompositingLayer(true, null)
        setAlpha(.35f)
    }
    val pageCanvas = page.beginRecording()
    try {
        pageCanvas.drawColor(PressColors.Light.canvas.toArgb())
        renderer.draw(pageCanvas, pitch = -6f, yaw = -11f, land = .7f, angle = 23f)
        renderer.drawFlatDisc(pageCanvas, Rect(0f, 0f, column / 2f, column / 2f), 23f, materials.last(), .8f)
        val label = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = PressColors.Light.ink.toArgb()
            textSize = 15f * density
        }
        pageCanvas.drawText("MIMI 01 : 12", 8f * density, column - 12f * density, label)
    } finally {
        page.endRecording()
    }
    canvas.drawRenderNode(page)
}

// MiniPlayer draws its pressing directly into the dock before the player opens.
private fun Canvas.drawMiniPlayer(density: Float, tint: PressTintPair) {
    val r = 11f * density
    val cx = 27f * density
    val cy = 26f * density
    val mini = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(cx, cy, r,
            intArrayOf(tint.tint.copy(alpha = .4f).toArgb(), tint.tint.copy(alpha = .22f).toArgb(),
                tint.tint.copy(alpha = 0f).toArgb()), floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP)
    }
    drawCircle(cx, cy, r + 12 * density, mini)
    mini.shader = null
    mini.color = tint.tint.copy(alpha = .22f).toArgb()
    drawCircle(cx, cy, r + 3 * density, mini)
    save()
    rotate(23f, cx, cy)
    mini.shader = RadialGradient(cx, cy, r,
        intArrayOf(tint.tint.copy(alpha = .74f).toArgb(), tint.tint.copy(alpha = .82f).toArgb(),
            tint.deep.copy(alpha = .9f).toArgb()), floatArrayOf(0f, .8f, 1f), Shader.TileMode.CLAMP)
    mini.alpha = 255
    drawCircle(cx, cy, r, mini)
    mini.shader = null
    mini.style = Paint.Style.STROKE
    mini.strokeWidth = .0035f * r
    drawCircle(cx, cy, .72f * r, mini)
    restore()
}

/**
 * Records spin while playing: the now-playing chip and dock discs draw gradient circles under a
 * rotation once playback runs, first seen when a case trip reverses onto the field. Skia keys
 * circle programs by the gradient's stop layout and the local matrix class, so draw each
 * layout upright and turned, filled and stroked, opaque and faded.
 */
private fun recordSpinningCircles(canvas: Canvas, density: Float) {
    val r = 24f * density
    val ink = PressColors.Light.ink.toArgb()
    val deep = PressTint.Citron.light.deep.toArgb()
    val tint = PressTint.Citron.light.tint.toArgb()
    val layouts = listOf(
        intArrayOf(tint, deep) to null,
        intArrayOf(tint, deep, ink) to floatArrayOf(0f, .7f, 1f),
        intArrayOf(tint, deep, ink, deep, tint) to floatArrayOf(0f, .3f, .55f, .8f, 1f),
    )
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    canvas.save()
    canvas.translate(r * 2f, r * 2f)
    for ((colors, stops) in layouts) {
        paint.shader = RadialGradient(0f, 0f, r, colors, stops, Shader.TileMode.CLAMP)
        for (turn in floatArrayOf(0f, 23f)) {
            canvas.save()
            canvas.rotate(turn)
            for (alpha in intArrayOf(255, 140)) {
                paint.alpha = alpha
                paint.style = Paint.Style.FILL
                canvas.drawCircle(0f, 0f, r, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = r * .02f
                canvas.drawCircle(0f, 0f, r * .8f, paint)
            }
            canvas.restore()
        }
        canvas.translate(r * 2.2f, 0f)
    }
    paint.shader = null
    paint.style = Paint.Style.FILL
    for (turn in floatArrayOf(0f, 23f)) {
        canvas.rotate(turn)
        paint.color = ink
        canvas.drawCircle(0f, 0f, r * .3f, paint)
        paint.alpha = 140
        canvas.drawCircle(0f, 0f, r * .14f, paint)
    }
    canvas.restore()
}

/**
 * The player's spectrum strip starts drawing at the latch, usually with no live samples: flat
 * bars whose small blurred mask Skia rasterizes and uploads, and a different program set from the
 * live bars above. Draw that resting state at the strip's real width in both themes, directly and
 * under the chrome's modulated alpha.
 */
private fun recordRestingSpectrum(canvas: Canvas, density: Float) {
    val width = 374f * density
    val height = 56f * density
    for (colors in listOf(PressColors.Light, PressColors.Dark)) {
        val tint = PressTint.Citron.colors(colors.dark)
        for (playing in booleanArrayOf(true, false)) {
            PlayerSpectrumRenderer(tint.tint, tint.deep, colors.ink).draw(canvas, width, height, null, 1L, playing)
        }
        val faded = RenderNode("Spectrum chrome fade").apply {
            setPosition(0, 0, width.toInt(), height.toInt())
            setAlpha(.4f)
            setHasOverlappingRendering(false)
        }
        val inner = faded.beginRecording()
        try {
            PlayerSpectrumRenderer(tint.tint, tint.deep, colors.ink).draw(inner, width, height, null, 1L, true)
        } finally {
            faded.endRecording()
        }
        canvas.drawRenderNode(faded)
    }
}
