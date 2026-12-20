package app.mimi.player.field.scenes

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Label typography for library textures. Paints an opaque 352x160 region at the canvas origin;
 * the bitmap is later texture-mapped to its physical aspect. Styles: 0 washi card (2.2),
 * 1 cyber key legend (4.8), 2 satin instrument plate (2.2), 3 ivory spine (6.5).
 * Render once per (title, number, style) and cache. Not thread-safe: paints are reused.
 */
internal class Lettering(private val serif: Typeface, private val mono: Typeface) {
    private class Title(val main: String, val variant: String)

    private val serifBold: Typeface = Typeface.create(serif, Typeface.BOLD)
    private val monoBold: Typeface = Typeface.create(mono, Typeface.BOLD)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val fm = Paint.FontMetrics()
    private val bounds = Rect()
    private val box = RectF()
    private val path = Path()
    private var fitA = ""
    private var fitB = ""
    private var fitSize = 0f
    private var seed = 1

    private val washiShade = shade(0f, 0f, W, CARD_H, longArrayOf(0xFFF8F1E1L, 0xFFF0E4CBL, 0xFFF6EEDDL), null)
    private val plateShade = shade(0f, 0f, W, CARD_H, longArrayOf(0xFF0A0F1CL, 0xFF17243BL, 0xFF0B1322L, 0xFF141F35L, 0xFF080C16L), null)
    private val sheenShade = shade(W * 0.15f, 0f, W * 0.75f, CARD_H, longArrayOf(0x00FFFFFFL, 0x22E8F0FFL, 0x00FFFFFFL), null)
    private val pearlShade = shade(0f, 54f, 0f, 140f, longArrayOf(0xFFFBFAF4L, 0xFFDCE6ECL, 0xFFF3EADCL), null)
    private val cyberShade = shade(0f, 0f, 0f, W / 4.8f, longArrayOf(0xFFF8FBFFL, 0xFFE2EDF9L), null)
    private val spineShade = shade(0f, 0f, 0f, W / 7.78f, longArrayOf(0xFFDFCEAAL, 0xFFF8F1DFL, 0xFFF1E6CEL, 0xFFD8C59EL), floatArrayOf(0f, 0.3f, 0.72f, 1f))
    private val dots = FloatArray(1000).also { a -> for (i in 0 until 500) { a[2 * i] = 3.5f + (i % 50) * 7f; a[2 * i + 1] = 3.5f + (i / 50) * 7f } }

    fun draw(c: Canvas, title: String, number: Int, style: Int) {
        val kind = when (style) { 5 -> 1; in 0..3 -> style; else -> 0 }
        val h = if(style==7 || style==6) W / 3.74f else W / RATIO[kind]
        val t = parse(title)
        val n = number.coerceAtLeast(0).toString().padStart(2, '0')
        seed = title.hashCode() * 31 + number
        val saved = c.save()
        c.clipRect(0f, 0f, W, CARD_H)
        c.scale(1f, CARD_H / h)
        fill.shader = null; fill.color = col(BASE[kind])
        c.drawRect(0f, 0f, W, h + 1f, fill)
        if(style==7) gardenLeaf(c,t,n,h) else if (style==6) ivory(c,t,n,h) else if (style==5) keyPrint(c,t,n,h) else when (kind) { 0 -> washi(c, t, n, h); 1 -> legend(c, t, n, h); 2 -> plate(c, t, n, h); else -> spine(c, t, n, h) }
        c.restoreToCount(saved)
        fill.shader = null; text.shader = null
    }

    private val nacre=shade(0f,0f,W,CARD_H,longArrayOf(0xffcaccd0L,0xfff6f4efL,
        0xfff2efe6L,0xffccd7d6L,0xffece7e6L),null)

    private fun ivory(c:Canvas,t:Title,n:String,h:Float) = slip(c,t,n,h,true)
    private fun gardenLeaf(c:Canvas,t:Title,n:String,h:Float) = slip(c,t,n,h,false)

    /** Narrow ticket, with a single fine rule rather than nested box outlines. */
    private fun slip(c:Canvas,t:Title,n:String,h:Float,pearl:Boolean){
        fill.shader=if(pearl)nacre else washiShade
        c.drawRect(0f,0f,W,h,fill)
        fill.shader=null
        line.color=if(pearl)0x1b82989f else 0x258c6540
        line.strokeWidth=.6f
        for(i in 1..24){
            val y=4.4f*i
            c.drawLine(0f,y,W,if(pearl)y-28 else y,line)
        }
        val ink=if(pearl)0xff2c333e.toInt() else 0xff392c21.toInt()
        val accent=if(pearl)0xff3e6765.toInt() else 0xffa15039.toInt()
        // The edition is part of the readable title. A tiny detached badge used to
        // make a variation and its original appear to share exactly the same label.
        val text=if(t.variant.isEmpty())t.main else t.main+" · "+t.variant
        val title=if(text.length>9 && cjk(text) && '-' in t.main){
            val part=t.main.substringAfterLast('-').ifBlank{t.main}
            if(t.variant.isBlank())part else part+" · "+t.variant
        }else text
        line.color=accent
        line.strokeWidth=3.2f
        c.drawLine(12f,23f,12f,h-23f,line)
        titleBlock(c,title,25f,4f,W-37f,h-8f,serif,1f,38.5f,25f,true,ink,.010f)
    }

    private fun washi(c: Canvas, t: Title, n: String, h: Float) {
        fill.shader = washiShade; c.drawRect(0f, 0f, W, h, fill); fill.shader = null
        line.strokeWidth = 0.45f; line.color = col(0x14805A32L)
        var y = 2f
        while (y < h) { c.drawLine(0f, y, W, y, line); y += 3.6f }            // laid lines of the su screen
        line.strokeWidth = 0.8f; line.color = col(0x18805A32L)
        var x = 19f
        while (x < W) { c.drawLine(x, 0f, x, h, line); x += 27f }             // chain lines
        for (i in 0 until 42) {                                               // kozo fibres, stable per title
            val fx = rnd() * W; val fy = rnd() * h; val len = 6f + rnd() * 20f
            val a = rnd() * 3.1416f; val bend = (rnd() - 0.5f) * 7f
            val ex = fx + cos(a) * len; val ey = fy + sin(a) * len
            path.reset(); path.moveTo(fx, fy); path.quadTo((fx + ex) / 2f + bend, (fy + ey) / 2f - bend, ex, ey)
            line.color = if (i % 3 == 0) col(0x50B0915FL) else col(0x8CFFFCF2L); line.strokeWidth = 0.4f + rnd() * 0.7f
            c.drawPath(path, line)
        }
        fill.color = col(0x807A5634L)
        repeat(7) { c.drawCircle(16f + rnd() * (W - 32f), 14f + rnd() * (h - 28f), 0.5f + rnd() * 0.8f, fill) }
        line.strokeWidth = 1.3f; line.color = col(0xB09C6A3CL)
        box.set(8f, 7f, W - 11f, h - 10f); c.drawRect(box, line)                // asymmetric warm border
        line.strokeWidth = 0.6f; line.color = col(0x809C6A3CL)
        box.set(12f, 11f, W - 15f, h - 14f); c.drawRect(box, line)
        line.strokeWidth = 2.6f; line.color = col(0xFF8E5A2EL)
        path.reset(); path.moveTo(8f, 40f); path.lineTo(8f, 7f); path.lineTo(58f, 7f); c.drawPath(path, line)
        path.reset(); path.moveTo(W - 11f, h - 34f); path.lineTo(W - 11f, h - 10f); path.lineTo(W - 46f, h - 10f); c.drawPath(path, line)
        val nw = drawNum(c, n, 25f, 36f, 120f, 27f, col(0xFF614735L), Paint.Align.LEFT)
        var ruleEnd = W - 26f
        if (t.variant.isNotEmpty()) ruleEnd -= 10f + tag(c, t.variant, W - 26f, 36f, 33f, W * 0.53f, col(0xFFAD4934L), col(0xFFFFF4E4L), serif, -2f)
        line.strokeWidth = 1f; line.color = col(0x909C6A3CL)
        if (ruleEnd > nw + 50f) c.drawLine(nw + 32f, 34f, ruleEnd, 34f, line)
        titleBlock(c, t.main, 25f, 54f, W - 50f, h - 74f, serif, 1f, 30f, 22f, true, col(0xFF332319L), 0.009f)
    }

    /** On a small physical key the unique fragment matters more than the shared file prefix.
     * The CRT always retains the unabridged library title, including version metadata. */
    private fun keyPrint(c: Canvas,t:Title,n:String,h:Float){
        fill.shader=cyberShade
        c.drawRect(0f,0f,W,h,fill)
        fill.shader=null
        val keyWidth=if(n.length<3)73f else 88f
        fill.color=0xff221738.toInt()
        c.drawRoundRect(3f,3f,keyWidth,h-3,7f,7f,fill)
        drawNum(c,n,keyWidth*.5f+1,h*.5f,keyWidth-10,42f,0xfff4ffff.toInt(),Paint.Align.CENTER)
        val raw=t.main
        val suffix=if(cjk(raw))raw.substringAfterLast('-').ifBlank{raw}
                   else if('_' in raw)raw.substringAfter('_').ifBlank{raw} else raw
        val semantic=when{
            t.variant.isNotBlank() -> suffix+"·"+t.variant
            suffix.length>10 && '_' in suffix -> suffix.substringAfterLast('_')
            suffix.length>11 && suffix.any{it.isUpperCase()} -> {
                val p=suffix.indexOfLast{it.isUpperCase()}
                if(p<3)suffix else suffix.substring(p)
            }
            else->suffix
        }
        val mark=semantic.ifBlank { raw }
        val east=cjk(mark)
        titleBlock(c,mark,keyWidth+8f,0f,W-keyWidth-11f,h,
                   if(east)serif else monoBold,if(east)1f else .94f,44f,29f,true,
                   0xff101837.toInt(),if(east).024f else .008f)
    }

    private fun legend(c: Canvas, t: Title, n: String, h: Float) {
        fill.shader = cyberShade; c.drawRect(0f, 0f, W, h, fill); fill.shader = null
        line.strokeWidth = 1f; line.color = col(0x3C7F9CC4L); c.drawPoints(dots, line)
        line.strokeWidth = 0.8f; line.color = col(0x909FB8D6L)
        c.drawLine(0f, 1f, W, 1f, line); c.drawLine(0f, h - 1f, W, h - 1f, line)
        for (k in 0 until 3) {                                                // CMY registration ticks
            fill.color = col(CMY[k]); c.drawRect(W - 30f + k * 7f, 2f, W - 25f + k * 7f, 4.5f, fill)
        }
        face(monoBold, 1f)
        val keyW = (text.measureText(n) * 0.36f + 22f).coerceIn(64f, 124f)
        box.set(6f, 6f, 6f + keyW, h - 6f); fill.color = col(0xFF132A4CL); c.drawRoundRect(box, 7f, 7f, fill)
        line.strokeWidth = 1.2f; line.color = col(0x8098C4F0L); c.drawLine(12f, 9.5f, keyW, 9.5f, line)
        drawNum(c, n, 6f + keyW / 2f, h / 2f + 1f, keyW - 14f, 38f, col(0xFFFFFFFFL), Paint.Align.CENTER)
        var right = W - 8f
        if (t.variant.isNotEmpty()) right -= 6f + tag(c, t.variant, W - 8f, h / 2f, 24f, W * 0.3f, col(0xFFE23B78L), col(0xFFFFFFFFL), monoBold, 0f)
        val x0 = 16f + keyW
        titleBlock(c, t.main, x0, 5f, right - x0 - 6f, h - 10f, monoBold, 0.88f, 34f, 14f, true, col(0xFF0A1A33L), 0.025f)
    }

    private fun plate(c: Canvas, t: Title, n: String, h: Float) {
        fill.shader = plateShade; c.drawRect(0f, 0f, W, h, fill)
        fill.shader = sheenShade; c.drawRect(0f, 0f, W, h, fill); fill.shader = null
        line.strokeWidth = 0.6f
        var y = 3f
        while (y < h) { line.color = ((6 + (rnd() * 14f).toInt()) shl 24) or 0xFFFFFF; c.drawLine(0f, y, W, y, line); y += 4.2f }
        box.set(4f, 4f, W - 4f, h - 4f); line.strokeWidth = 1.2f; line.color = col(0x40E6EEF5L); c.drawRoundRect(box, 7f, 7f, line)
        box.set(9f, 9f, W - 9f, h - 9f); line.strokeWidth = 0.8f; line.color = col(0x8C9DB39AL); c.drawRoundRect(box, 5f, 5f, line)
        for (k in 0 until 4) {                                                // rivets
            val rx = if (k % 2 == 0) 17f else W - 17f; val ry = if (k < 2) 17f else h - 17f
            fill.color = col(0xFF263248L); c.drawCircle(rx, ry, 3f, fill)
            fill.color = col(0xB0D6DEE6L); c.drawCircle(rx - 0.8f, ry - 0.9f, 1.1f, fill)
        }
        fill.color = col(0xFF9DB39AL); box.set(28f, 22f, 31f, 46f); c.drawRoundRect(box, 1.5f, 1.5f, fill)
        val nw = drawNum(c, n, 38f, 34f, 120f, 30f, col(0xFFB9CFB3L), Paint.Align.LEFT)
        var ruleEnd = W - 32f
        if (t.variant.isNotEmpty()) ruleEnd -= 10f + tag(c, t.variant, W - 30f, 34f, 26f, W * 0.5f, col(0xFF9DB39AL), col(0xFF0B1322L), serifBold, 0f)
        line.strokeWidth = 0.8f; line.color = col(0x609DB39AL)
        if (ruleEnd > nw + 66f) c.drawLine(nw + 48f, 35f, ruleEnd, 35f, line)
        text.shader = pearlShade
        titleBlock(c, t.main, 30f, 54f, W - 60f, h - 74f, serifBold, 1f, 48f, 22f, true, col(0xFFFFFFFFL), 0.02f)
        text.shader = null
    }

    private fun spine(c: Canvas, t: Title, n: String, h: Float) {
        fill.shader = spineShade; c.drawRect(0f, 0f, W, h, fill); fill.shader = null
        // Leave unprinted paper along both folded edges. A quiet column of figures
        // replaces the old solid badge so that repeated jackets read as a collection.
        line.color=col(0x64855B3BL)
        line.strokeWidth=.82f
        c.drawLine(8f,4f,W-8f,4f,line)
        c.drawLine(8f,h-4f,W-8f,h-4f,line)
        val nw=if(n.length>2)45f else 36f
        drawNum(c,n,12f+nw*.5f,h*.5f,nw-4f,16.5f,col(0xff665344L),Paint.Align.CENTER)
        line.color=col(0x90977857L)
        line.strokeWidth=1.25f
        val bar=14f+nw
        c.drawLine(bar,h*.28f,bar,h*.72f,line)
        var right=W-14f
        if(t.variant.isNotBlank()){
            face(serif,1f)
            text.textSize=14.4f
            val maxW=96f
            val short=middleFit(t.variant,maxW-12f)
            val width=text.measureText(short)+12f
            box.set(right-width,h*.5f-9.4f,right,h*.5f+9.4f)
            line.color=0xffbd7b68.toInt();line.strokeWidth=1f
            c.drawRoundRect(box,2f,2f,line)
            text.color=0xff953820.toInt()
            text.getTextBounds(short,0,short.length,bounds)
            c.drawText(short,box.left+6f,h*.5f-bounds.exactCenterY(),text)
            right-=width+7f
        }
        titleBlock(c,t.main,bar+10f,6f,right-bar-13f,h-12f,serif,1f,20.25f,15.95f,false,
            0xff261b13.toInt(),0.016f)
    }

    /** Splits a trailing version marker into a stamp; cross-script brackets/slashes are translations: keep primary. */
    private fun parse(raw: String): Title {
        var main = raw.replace(SPACES, " ").trim()
        var variant = ""
        for (rx in arrayOf(BRACKET, DASH)) {
            val m = rx.find(main) ?: continue
            val head = main.substring(0, m.range.first).trim()
            val inner = m.groupValues[1].trim()
            if (head.isEmpty() || inner.none { it.isLetterOrDigit() }) continue
            val crossScript = cjk(head) != cjk(inner)
            if (variant.isEmpty() && VARIANT.containsMatchIn(inner) && (!crossScript || STRONG.containsMatchIn(inner))) { main = head; variant = inner }
            else if (crossScript) main = head
        }
        val parts = main.split(SLASH, 2)
        if (parts.size == 2 && parts[0].isNotBlank() && cjk(parts[0]) != cjk(parts[1])) main = parts[0].trim()
        return Title(main, variant)
    }

    private fun titleBlock(c: Canvas, s: String, x: Float, top: Float, w: Float, h: Float, tf: Typeface, scaleX: Float,
                           maxSize: Float, minSize: Float, twoLines: Boolean, color: Int, weight: Float) {
        if (s.isEmpty() || w < 8f) return
        face(tf, scaleX)
        fit(s, w * (1f - weight), h, maxSize, minSize, twoLines)
        text.textSize = fitSize; text.color = color
        text.style = Paint.Style.FILL_AND_STROKE; text.strokeWidth = fitSize * weight
        text.getFontMetrics(fm)
        val mid = top + h / 2f - (fm.ascent + fm.descent) / 2f
        if (fitB.isEmpty()) c.drawText(fitA, x, mid, text)
        else { val gap = fitSize * 0.54f; c.drawText(fitA, x, mid - gap, text); c.drawText(fitB, x, mid + gap, text) }
        text.style = Paint.Style.FILL; text.strokeWidth = 0f
    }

    /** Largest size for one or two balanced lines; below minSize keeps head line + suffix-preserving tail. */
    private fun fit(s: String, w: Float, h: Float, maxSize: Float, minSize: Float, twoLines: Boolean) {
        val full = max(text.measureText(s), 1f)
        fitA = s; fitB = ""; fitSize = min(min(maxSize, h / 1.25f), 100f * w / full)
        if (twoLines && fitSize < maxSize * 0.9f) {
            val k = bestBreak(s, full)
            if (k > 0) {
                val a = s.substring(0, k).trimEnd(); val b = s.substring(k).trimStart()
                val two = min(min(maxSize, h / 2.3f), 100f * w / max(max(text.measureText(a), text.measureText(b)), 1f))
                if (two > fitSize * 1.1f) { fitA = a; fitB = b; fitSize = two }
            }
        }
        if (fitSize >= minSize) return
        fitSize = minSize; text.textSize = minSize; fitB = ""
        if (!twoLines) { fitA = middleFit(s, w); return }
        var cut = safe(s, text.breakText(s, true, w, null))
        if (cut >= s.length || cut <= 0) { fitA = middleFit(s, w); return }
        for (i in cut downTo 1) {
            if (text.measureText(s, 0, i) < w * 0.6f) break
            if (canBreak(s, i)) { cut = i; break }
        }
        fitA = s.substring(0, cut).trimEnd()
        fitB = middleFit(s.substring(cut).trimStart(), w)
    }

    private fun bestBreak(s: String, full: Float): Int {
        var best = -1
        var bestScore = Float.MAX_VALUE
        for (i in 1 until s.length) {
            if (!canBreak(s, i)) continue
            val left = text.measureText(s, 0, i)
            val score = max(left, full - left) * (if (s[i] == ' ' || s[i - 1] in SEPS) 0.96f else 1f)
            if (score < bestScore) { bestScore = score; best = i }
        }
        return if (best < 0 && s.length >= 12) safe(s, text.breakText(s, true, full / 2f, null)) else best
    }

    private fun canBreak(s: String, i: Int): Boolean {
        if (i <= 0 || i >= s.length) return false
        val a = s[i - 1]; val b = s[i]
        if (b.isLowSurrogate() || b in NO_START) return false
        return b == ' ' || a in SEPS || isCjk(a) || isCjk(b)
    }

    /** Middle truncation that keeps the distinguishing tail, snapped to token boundaries when possible. */
    private fun middleFit(s: String, w: Float): String {
        if (text.measureText(s) <= w) return s
        val room = w - text.measureText(ELL)
        if (room <= 0f) return ELL
        var tail = -1
        for (i in s.length - 1 downTo 1) {
            if (s[i - 1] !in SEPS) continue
            if (text.measureText(s, i, s.length) > room * (if (tail < 0) 0.72f else 0.6f)) break
            tail = i
        }
        if (tail < 0) tail = s.length - text.breakText(s, false, room * 0.55f, null)
        tail = safe(s, tail)
        val head = min(tail, safe(s, text.breakText(s, true, max(0f, room - text.measureText(s, tail, s.length)), null)))
        return s.substring(0, head).trimEnd(*SEPS) + ELL + s.substring(tail).trimStart(*SEPS)
    }

    private fun tag(c: Canvas, label: String, right: Float, cy: Float, h: Float, maxW: Float, bg: Int, fg: Int, tf: Typeface, tilt: Float): Float {
        face(tf, if (tf == monoBold) 0.9f else 1f)
        val pad = h * 0.36f
        val avail = maxW - 2f * pad
        text.textSize = h * 0.64f
        val raw = text.measureText(label)
        if (raw > avail) text.textSize = max(h * 0.44f, text.textSize * avail / raw)
        val s = middleFit(label, avail)
        val w = text.measureText(s) + 2f * pad
        val left = right - w
        c.save(); c.rotate(tilt, left + w / 2f, cy)
        box.set(left, cy - h / 2f, right, cy + h / 2f); fill.color = bg; c.drawRoundRect(box, h * 0.16f, h * 0.16f, fill)
        box.inset(h * 0.09f, h * 0.09f); line.color = fg; line.alpha = 150; line.strokeWidth = h * 0.04f
        c.drawRoundRect(box, h * 0.1f, h * 0.1f, line)
        text.color = fg; text.textAlign = Paint.Align.CENTER
        text.style = Paint.Style.FILL_AND_STROKE; text.strokeWidth = text.textSize * 0.015f
        text.getTextBounds(s, 0, s.length, bounds)
        c.drawText(s, left + w / 2f, cy - bounds.exactCenterY(), text)
        text.textAlign = Paint.Align.LEFT; text.style = Paint.Style.FILL; text.strokeWidth = 0f
        c.restore()
        return w
    }

    /** Numbers are never truncated: they shrink to fit width instead. */
    private fun drawNum(c: Canvas, n: String, x: Float, cy: Float, w: Float, maxSize: Float, color: Int, align: Paint.Align): Float {
        face(monoBold, 1f)
        val size = min(maxSize, 100f * w / max(text.measureText(n), 1f))
        text.textSize = size; text.color = color; text.textAlign = align
        text.style = Paint.Style.FILL_AND_STROKE; text.strokeWidth = size * 0.04f
        text.getTextBounds(n, 0, n.length, bounds)
        c.drawText(n, x, cy - bounds.exactCenterY(), text)
        val drawn = text.measureText(n)
        text.textAlign = Paint.Align.LEFT; text.style = Paint.Style.FILL; text.strokeWidth = 0f
        return drawn
    }

    private fun face(tf: Typeface, scaleX: Float) { text.typeface = tf; text.textScaleX = scaleX; text.textSize = 100f; text.shader?.let { } }
    private fun rnd(): Float { seed = seed * 1103515245 + 12345; return ((seed ushr 9) and 0x7FFF) / 32768f }
    private fun safe(s: String, i: Int): Int = i.coerceIn(0, s.length).let { if (it in 1 until s.length && s[it].isLowSurrogate()) it - 1 else it }
    private fun cjk(s: String): Boolean = s.any { isCjk(it) }
    private fun isCjk(ch: Char): Boolean = ch.code.let { it in 0x3000..0x9FFF || it in 0xAC00..0xD7AF || it in 0xF900..0xFAFF }
    private fun col(argb: Long): Int = argb.toInt()
    private fun shade(x0: Float, y0: Float, x1: Float, y1: Float, colors: LongArray, stops: FloatArray?): LinearGradient =
        LinearGradient(x0, y0, x1, y1, IntArray(colors.size) { colors[it].toInt() }, stops, Shader.TileMode.CLAMP)

    private companion object {
        const val W = 352f
        const val CARD_H = 160f
        const val ELL = "…"
        const val NO_START = "、。，．・ー）」』】〕！？!?,.:;…～"
        val RATIO = floatArrayOf(2.2f, 4.8f, 2.2f, 7.78f)
        val BASE = longArrayOf(0xFFF4EBD8L, 0xFFF0F6FDL, 0xFF0C1424L, 0xFFF3E9D2L)
        val CMY = longArrayOf(0xFF3EC6F0L, 0xFFF0569BL, 0xFFF5CF3AL)
        val SEPS = charArrayOf(' ', '_', '-', '.', '/', '·', '・', '~', '～', '–', '—', '|')
        val SPACES = Regex("\\s+")
        val BRACKET = Regex("""\s*[(（\[［【〔]\s*([^()（）\[\]［］【】〔〕]+?)\s*[)）\]］】〕]\s*$""")
        val DASH = Regex("""\s+[-–—~～]+\s*([^-–—~～]+?)\s*$""")
        val SLASH = Regex("""\s+[/／|｜]\s+""")
        val VARIANT = Regex("""(?i)\b(ver|version|arr|arrange[ds]?|arrangement|re-?mix|mix|edit|piano|acoustic|inst|instrumental|off ?vocal|karaoke|live|cover|orchestral?|music ?box|variation|remaster(ed)?|extended|short)\b|編曲|编曲|八音盒|音乐盒|音樂盒|オルゴール|变奏|變奏|钢琴|鋼琴|ピアノ|伴奏|纯音乐|純音樂|アレンジ|改编|改編|弾き語り|版$""")
        val STRONG = Regex("""(?i)(ver\.?|version|arr\.?|arrange[ds]?|re-?mix|mix|edit|inst\.?|instrumental|off ?vocal|karaoke|music ?box|版|編曲|编曲|变奏|變奏|八音盒|オルゴール|伴奏|アレンジ)\s*$""")
    }
}
