package app.mimi.player.ui.player

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.mimi.player.ui.press.blurRadiusFromSigma
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal fun srgbMix(a: Color, b: Color, t: Float): Color = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = a.alpha + (b.alpha - a.alpha) * t,
)

internal data class PlayerSceneColors(
    val canvas: Color,
    val paper: Color,
    val sleeve: Color,
    val inset: Color,
    val ink: Color,
    val tint: Color,
    val deep: Color,
    val dark: Boolean,
)

internal const val publicSleevePrintSize = 60f

/** Artwork lives in device-resolution textures. The viewport draws projected planes from a center-depth pivot. */
internal class PlayerSceneRenderer(
    private val colors: PlayerSceneColors,
    private val density: Float,
    private val cover: Bitmap?,
    val discArtwork: PlayerDiscArtwork?,
    private val printOnSleeve: Boolean = false,
    private val causticOpacity: Float = .46f,
) {
    private val waitArc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = android.graphics.Color.WHITE
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val contactShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.Transparent.toArgb()
    }
    private val contactShadowRgb = if (colors.dark) 0 else 0x2E1A0A
    private val contactShadowRadius = blurRadiusFromSigma(15f * density)
    private var contactShadowAlpha = -1
    private val flightShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.Transparent.toArgb()
        setShadowLayer(
            blurRadiusFromSigma(11f * density), -3f * density, 10f * density,
            colors.ink.copy(alpha = .26f).toArgb(),
        )
    }
    private var flightShadowAlpha = (255f * .26f).roundToInt()
    private val flightClip = Path()
    private var flightSide = 0f
    private val matrix = Matrix()
    private val local = FloatArray(8)
    private val quad = FloatArray(8)
    private val output = RectF()
    private val pressingBlend = if (colors.dark) BlendMode.SCREEN else BlendMode.MULTIPLY
    private var left = 0f
    private var top = 0f
    private var side = 0f
    private var thickness = 0f
    private var discX = 0f
    private var discY = 0f
    private var discSide = 0f
    private var ox = 0f
    private var oy = 0f
    private var cx = 1f
    private var cy = 1f
    private var sx = 0f
    private var sy = 0f
    private var staticGloss: LinearGradient? = null
    private var glint: LinearGradient? = null
    private var rimFinish: LinearGradient? = null
    private var caustic: RadialGradient? = null
    private var discFill: RadialGradient? = null
    private val highlight = if (colors.dark) {
        srgbMix(srgbMix(colors.sleeve, colors.tint, .24f), Color.White, .15f)
    } else {
        srgbMix(srgbMix(colors.paper, colors.tint, .1f), Color.White, .26f)
    }
    private val unlit = if (colors.dark) {
        srgbMix(srgbMix(colors.paper, colors.deep, .22f), Color.Black, .52f)
    } else {
        srgbMix(srgbMix(colors.inset, colors.deep, .2f), colors.ink, .32f)
    }

    fun stage(box: PlayerStageGeometry) {
        val newSide = box.sleeveSize * density
        val newDisc = box.discSize * density
        if (side != newSide) {
            // CSS gradient line spans the two extreme projections through the sleeve center.
            val halfLength = (.61566f + .78801f) * newSide / 2f
            val center = newSide / 2f
            staticGloss = LinearGradient(
                center - .61566f * halfLength, center - .78801f * halfLength,
                center + .61566f * halfLength, center + .78801f * halfLength,
                intArrayOf(0x1AFFFFFF, 0x00FFFFFF, 0x00140A00, 0x17140A00),
                floatArrayOf(0f, .38f, .64f, 1f), Shader.TileMode.CLAMP,
            )
            glint = LinearGradient(
                0f, 0f, newSide * .5f, 0f,
                intArrayOf(0x00FFFFFF, 0x38FFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP,
            )
            val rimDepth = (box.depth + 1.2f) * density
            val seam = .7f * density / rimDepth
            rimFinish = LinearGradient(
                0f, 0f, 0f, rimDepth,
                intArrayOf(
                    0x80FFFFFF.toInt(), 0x80FFFFFF.toInt(), 0x00FFFFFF,
                    0x003C2412, 0x213C2412, 0x213C2412, 0x003C2412,
                    0x003C2412, 0x1A3C2412, 0x1A3C2412, 0x003C2412, 0x003C2412,
                ),
                floatArrayOf(
                    0f, .9f * density / rimDepth, 2.2f * density / rimDepth,
                    .34f, .34f, .34f + seam, .34f + seam,
                    .67f, .67f, .67f + seam, .67f + seam, 1f,
                ), Shader.TileMode.CLAMP,
            )
        }
        if (discSide != newDisc) {
            caustic = RadialGradient(
                newDisc * .45f, newDisc * .6f, newDisc * .65f,
                intArrayOf(
                    colors.tint.copy(alpha = causticOpacity).toArgb(),
                    colors.tint.copy(alpha = causticOpacity * (.43f / .46f)).toArgb(),
                    colors.tint.copy(alpha = 0f).toArgb(),
                ),
                floatArrayOf(0f, .63f, 1f), Shader.TileMode.CLAMP,
            )
            discFill = RadialGradient(
                newDisc / 2f, newDisc / 2f, newDisc / 2f,
                colors.tint.copy(alpha = .8f).toArgb(), colors.deep.copy(alpha = .9f).toArgb(),
                Shader.TileMode.CLAMP,
            )
        }
        side = newSide
        discSide = newDisc
        left = box.sleeveLeft * density
        top = box.sleeveTop * density
        thickness = box.depth * density
        discX = box.discLeft * density
        discY = box.discTop * density
        ox = left + side / 2
        oy = top + side / 2
    }

    private fun project(index: Int, x: Float, y: Float, z: Float) {
        val dx = x - ox
        val dy = y - oy
        val dz = z + thickness / 2
        val u = cy * dx + sy * dz
        val w = -sy * dx + cy * dz
        val v = cx * dy - sx * w
        val depth = sx * dy + cx * w - thickness / 2
        val distance = 1100f * density
        val scale = distance / (distance - depth)
        quad[index] = ox + u * scale
        quad[index + 1] = oy + v * scale
    }

    private fun setPlane(x: Float, y: Float, width: Float, height: Float, z: Float) {
        project(0, x, y, z)
        project(2, x + width, y, z)
        project(4, x + width, y + height, z)
        project(6, x, y + height, z)
        local[2] = width
        local[4] = width
        local[5] = height
        local[7] = height
        matrix.setPolyToPoly(local, 0, quad, 0, 4)
    }

    fun draw(
        canvas: Canvas, pitch: Float, yaw: Float, land: Float, angle: Float,
        revealProgress: Float = 1f, revealAlpha: Float = 1f,
        sleeveOffset: Float = 0f,
        recordTurn: PlayerRecordTurn? = null,
        waitAngle: Float = Float.NaN,
        handoff: DiscHandoff? = null,
        stageOrigin: Offset = Offset.Zero,
        fade: DiscFade? = null,
        onPhotoBounds: ((Rect) -> Unit)? = null,
    ) {
        if (side <= 0 || discSide <= 0) return
        val pitchRad = Math.toRadians(pitch.toDouble())
        val yawRad = Math.toRadians(yaw.toDouble())
        cx = cos(pitchRad).toFloat()
        cy = cos(yawRad).toFloat()
        sx = sin(pitchRad).toFloat()
        sy = sin(yawRad).toFloat()
        // Publish the exact two window-space destinations even while the field
        // overlay owns both surfaces. Never draw a translucent duplicate behind it.
        if (handoff?.inFlight == true && handoff.landing == 0f) {
            setPlane(discX, discY, discSide, discSide, -thickness - 3f * density)
            handoff.target(quad, stageOrigin.x, stageOrigin.y, angle, waitAngle, discArtwork)
            setPlane(left, top, side, side, 0f)
            val theta = -5f * land * Math.PI / 180.0
            val cosZ = cos(theta).toFloat()
            val sinZ = sin(theta).toFloat()
            val ox = left + side * .5f
            val oy = top + side * .5f
            for (i in 0..6 step 2) {
                val x = quad[i] - ox
                val y = quad[i+1] - oy
                handoff.sleeveQuad[i] = stageOrigin.x + ox + cosZ*x - sinZ*y
                handoff.sleeveQuad[i+1] = stageOrigin.y + oy + sinZ*x + cosZ*y
            }
            return
        }
        val contact = (.3f + (hypot(yaw + 18f, pitch + 10f) * .005f).coerceAtMost(.12f)) * land
        if (contact > 0f) {
            val inner = side - 16f * density
            val center = inner / 2f
            canvas.save()
            canvas.translate(left + (13f - yaw * .55f) * density, top + (22f - pitch * .35f) * density)
            canvas.scale((cy / .95106f).coerceIn(.78f, 1.08f), (cx / .98481f).coerceIn(.8f, 1.08f), center, center)
            val alpha = (255 * contact * if (colors.dark) .78f else .62f).roundToInt()
            if (contactShadowAlpha != alpha) {
                contactShadowAlpha = alpha
                contactShadow.setShadowLayer(contactShadowRadius, 0f, 0f, (alpha shl 24) or contactShadowRgb)
            }
            canvas.drawRoundRect(0f, 0f, inner, inner, 3f * density, 3f * density, contactShadow)
            canvas.restore()
        }

        val turn = recordTurn?.takeIf { it.active }
        val recordAlpha = turn?.opacity ?: revealAlpha
        if (recordAlpha > 0f) {
            val leaving = turn?.takeIf { it.leaving }
            val tucked = 1f - (turn?.reveal ?: revealProgress)
            val tuckedScale = (side * .94f / discSide).coerceIn(.3f, 1f)
            val size = discSide * (1f - tucked * (1f - tuckedScale))
            val x = discX + (discSide - size) / 2f + tucked * (left + side / 2f - discX - discSide / 2f) + (leaving?.offsetX ?: 0f) * density
            val y = discY + (discSide - size) / 2f + tucked * (top + side / 2f - discY - discSide / 2f) + (leaving?.offsetY ?: 0f) * density
            setPlane(x, y, size, size, -thickness - 3f * density)
            handoff?.target(quad, stageOrigin.x, stageOrigin.y, angle, waitAngle, discArtwork)
            if (handoff?.inFlight != true || handoff.landing > 0f) {
                canvas.save()
                canvas.concat(matrix)
                canvas.scale(size / discSide, size / discSide)
                val mix = if (leaving == null) fade?.fraction?.value?.coerceIn(0f, 1f) ?: 1f else 1f
                if (mix < 1f) fade?.previous?.let { drawDisc(canvas, discSide, angle, it, opacity = recordAlpha * (1f - mix)) }
                drawDisc(
                    canvas, discSide, leaving?.angle ?: angle,
                    artwork = if (leaving == null) discArtwork else leaving.disc,
                    opacity = recordAlpha * mix,
                )
                if (!waitAngle.isNaN() && leaving == null) {
                    waitArc.strokeWidth = discSide * .009f
                    waitArc.alpha = (255 * recordAlpha).roundToInt()
                    canvas.drawArc(discSide * .304f, discSide * .304f, discSide * .696f, discSide * .696f,
                        waitAngle, 88f, false, waitArc)
                }
                canvas.restore()
            }
        }
        val shiftedLeft = left + sleeveOffset * density
        canvas.save()
        canvas.rotate(-5f * land, shiftedLeft + side / 2f, top + side / 2f)
        val thud = turn?.sleeveScale ?: 1f
        if (thud != 1f) {
            canvas.save()
            canvas.scale(thud, thud, shiftedLeft + side / 2f, top + side / 2f)
        }
        setPlane(shiftedLeft, top, side, side, -thickness)
        canvas.save()
        canvas.concat(matrix)
        paint.color = unlit.toArgb()
        canvas.drawRect(0f, 0f, side, side, paint)
        canvas.restore()

        // A CSS perspective at these tilt limits exposes at most one rim on each axis.
        if (sx < 0f) drawRim(canvas, shiftedLeft, false, true) else if (sx > 0f) drawRim(canvas, shiftedLeft, false, false)
        if (sy < 0f) drawRim(canvas, shiftedLeft, true, false) else if (sy > 0f) drawRim(canvas, shiftedLeft, true, true)

        setPlane(shiftedLeft, top, side, side, 0f)
        if (cover != null && !printOnSleeve && onPhotoBounds != null) {
            onPhotoBounds(Rect(
                minOf(quad[0], quad[2], quad[4], quad[6]),
                minOf(quad[1], quad[3], quad[5], quad[7]),
                maxOf(quad[0], quad[2], quad[4], quad[6]),
                maxOf(quad[1], quad[3], quad[5], quad[7]),
            ))
        }
        canvas.save()
        canvas.concat(matrix)
        drawCover(canvas, cover, side, side, printEdge = if (printOnSleeve) publicSleevePrintSize * density else 0f)
        drawGloss(canvas)
        canvas.restore()
        if (thud != 1f) canvas.restore()
        canvas.restore()
    }

    private fun drawRim(canvas: Canvas, left: Float, vertical: Boolean, near: Boolean) {
        val overlap = .5f * density
        val lip = .6f * density
        val length = side + 2f * overlap
        val depth = thickness + 2f * lip
        val x = when {
            !vertical -> left - overlap
            near -> left
            else -> left + side
        }
        val y = when {
            vertical -> top - overlap
            near -> top
            else -> top + side
        }
        val endX = if (vertical) x else x + length
        val endY = if (vertical) y + length else y
        project(0, x, y, lip)
        project(2, endX, endY, lip)
        project(4, endX, endY, lip - depth)
        project(6, x, y, lip - depth)
        local[2] = length
        local[4] = length
        local[5] = depth
        local[7] = depth
        if (!matrix.setPolyToPoly(local, 0, quad, 0, 4)) return
        val direction = if (near) -1f else 1f
        val lit = if (vertical) direction * (-.42f * cy - sy * (.58f * sx + .7f * cx))
        else direction * (-.58f * cx + .7f * sx)
        val mix = (100f * (.2f + 1.05f * lit.coerceAtLeast(0f))).roundToInt().coerceAtMost(100) / 100f
        canvas.save()
        canvas.concat(matrix)
        paint.color = srgbMix(unlit, highlight, mix).toArgb()
        canvas.drawRect(0f, 0f, length, depth, paint)
        paint.shader = rimFinish
        canvas.drawRect(0f, 0f, length, depth, paint)
        paint.shader = null
        canvas.restore()
    }

    private fun drawGloss(canvas: Canvas) {
        paint.color = Color.White.toArgb()
        paint.shader = staticGloss
        canvas.drawRect(0f, 0f, side, side, paint)
        val frontX = sy
        val frontY = -sx * cy
        val gx = frontX + .227f
        val gy = frontY + .313f
        val proximity = sqrt(gx * gx + gy * gy)
        val strength = .12f + .88f * exp(-(proximity * proximity) / .1152f)
        val offset = (.25f - gx * 1.7f - gy * .6f) * side
        canvas.save()
        canvas.clipRect(0f, 0f, side, side)
        canvas.translate(offset, 0f)
        canvas.rotate(16f, side * .25f, side * .5f)
        paint.shader = glint
        paint.alpha = (strength * 255f).toInt()
        canvas.drawRect(0f, -side * .4f, side * .5f, side * 1.4f, paint)
        canvas.restore()
        paint.shader = null
        paint.alpha = 255
        val hair = .7f * density
        paint.color = 0x6BFFFFFF
        canvas.drawRect(0f, 0f, side, hair, paint)
        paint.color = 0x38FFFFFF
        canvas.drawRect(0f, 0f, hair, side, paint)
        paint.color = 0x381E1004
        canvas.drawRect(0f, side - hair, side, side, paint)
        paint.color = 0x331E1004
        canvas.drawRect(side - hair, 0f, side, side, paint)
    }

    private fun drawCover(canvas: Canvas, image: Bitmap?, w: Float, h: Float, alpha: Int = 255, printEdge: Float = 0f) {
        if (image == null || printEdge > 0f) {
            paint.color = colors.sleeve.toArgb()
            paint.alpha = alpha
            canvas.drawRect(0f, 0f, w, h, paint)
        }
        if (image == null) return
        if (printEdge > 0f) {
            val edge = printEdge.coerceAtMost(minOf(w, h))
            output.set(0f, 0f, edge, edge)
            canvas.drawBitmap(image, null, output, paint)
            return
        }
        val imageScale = maxOf(w / image.width, h / image.height)
        val width = image.width * imageScale
        val height = image.height * imageScale
        output.set((w - width) / 2f, (h - height) / 2f, (w + width) / 2f, (h + height) / 2f)
        paint.alpha = alpha
        canvas.save()
        canvas.clipRect(0f, 0f, w, h)
        canvas.drawBitmap(image, null, output, paint)
        canvas.restore()
    }

    fun drawFlatCover(canvas: Canvas, bounds: Rect, landingSide: Float, image: Bitmap?, opacity: Float = 1f) {
        if (bounds.width <= 0 || bounds.height <= 0 || landingSide <= 0 || opacity <= 0) return
        val radius = 3f * density
        if (flightSide != landingSide) {
            flightSide = landingSide
            flightClip.rewind()
            flightClip.addRoundRect(0f, 0f, landingSide, landingSide, radius, radius, Path.Direction.CW)
        }
        canvas.save()
        canvas.translate(bounds.left, bounds.top)
        canvas.scale(bounds.width / landingSide, bounds.height / landingSide)
        val spread = 6f * density
        val shadowAlpha = (255f * .26f * opacity).roundToInt()
        if (flightShadowAlpha != shadowAlpha) {
            flightShadowAlpha = shadowAlpha
            flightShadow.setShadowLayer(
                blurRadiusFromSigma(11f * density), -3f * density, 10f * density,
                (shadowAlpha shl 24) or (colors.ink.toArgb() and 0xFFFFFF),
            )
        }
        canvas.drawRect(spread, spread, landingSide - spread, landingSide - spread, flightShadow)
        canvas.clipPath(flightClip)
        val printEdge = if (printOnSleeve) publicSleevePrintSize * density else 0f
        drawCover(canvas, image ?: cover, landingSide, landingSide, (255f * opacity).roundToInt(), printEdge)
        canvas.restore()
    }

    fun drawFlatDisc(canvas: Canvas, bounds: Rect, angle: Float, disc: PlayerDiscArtwork?, opacity: Float = 1f) {
        if (discSide <= 0 || bounds.width <= 0 || opacity <= 0) return
        canvas.save()
        canvas.translate(bounds.left, bounds.top)
        val scale = bounds.width / discSide
        canvas.scale(scale, scale)
        drawDisc(canvas, discSide, angle, disc ?: discArtwork, causticAlpha = .4f, opacity = opacity)
        canvas.restore()
    }

    fun drawCollapse(canvas: Canvas, artwork: PlayerCollapseArtwork, progress: Float, windowOrigin: Offset) {
        val fade = (1f - 1.4f * progress).coerceIn(0f, 1f)
        val discTarget = artwork.target?.discBoundsPx?.takeUnless { it.isEmpty }
        val coverTarget = artwork.target?.coverBoundsPx?.takeUnless { it.isEmpty }
        val disc = discTarget?.let { flightBounds(artwork.disc, it, progress, windowOrigin) }
            ?: artwork.disc.translate(-windowOrigin)
        val sleeve = coverTarget?.let { flightBounds(artwork.sleeve, it, progress, windowOrigin) }
            ?: artwork.sleeve.translate(Offset(0f, 24f * density * progress) - windowOrigin)
        drawFlatDisc(canvas, disc, artwork.angle, disc = null, opacity = if (discTarget == null) fade else 1f)
        drawFlatCover(canvas, sleeve, artwork.sleeve.width, image = null, opacity = if (coverTarget == null) fade else 1f)
    }

    private fun drawDisc(
        canvas: Canvas,
        size: Float,
        angle: Float,
        artwork: PlayerDiscArtwork? = discArtwork,
        causticAlpha: Float = causticOpacity,
        opacity: Float = 1f,
    ) {
        val r = size / 2f
        paint.color = colors.tint.copy(alpha = causticAlpha).toArgb()
        if (artwork == null) {
            paint.blendMode = pressingBlend
            paint.alpha = (opacity * 255f).toInt()
            paint.shader = caustic
            canvas.drawCircle(size * .45f, size * .6f, size * .65f, paint)
            paint.shader = discFill
            canvas.drawCircle(r, r, r, paint)
            paint.shader = null
            paint.color = colors.paper.copy(alpha = opacity).toArgb()
            canvas.drawCircle(r, r, r * .3f, paint)
            paint.color = colors.canvas.copy(alpha = opacity).toArgb()
            canvas.drawCircle(r, r, r * .024f, paint)
            paint.blendMode = null
            return
        }
        paint.alpha = (opacity * 95f).toInt()
        paint.shader = caustic
        canvas.drawCircle(size * .45f, size * .6f, size * .65f, paint)
        paint.shader = null
        artwork.draw(canvas, size, angle, paint, opacity)
    }
}
