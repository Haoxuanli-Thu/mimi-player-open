package app.mimi.player.field.render

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RadialGradient
import app.mimi.player.core.Track
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.annotation.WorkerThread

/** Single-copy materials. All lettering, rim embossing, translucent ribs and shadows are baked
 * away from RenderThread. The moving mesh uses only filtered bitmap draws. */
internal class CasePrint @WorkerThread constructor(cover: Bitmap?, title: String, tint: Int, size: Int = 768, dark: Boolean = false,
    tracks: List<Track> = emptyList(), trackIndex: Int = 0,
    layout: String = "magazine", serif: Typeface = Typeface.SERIF, spineTitle: String = title,
) : CasePaint(upload = true) {
    val tray = trayPrint(size, spineTitle, serif)
    val glass = lidPrint(size, dark)
    val edge = edgePrint()
    val bevel = bevelPrint()
    val pages = pagesPrint()
    val knuckle = knucklePrint()

    val hub = texture(160) {
        p.color = 0xff101116.toInt()
        drawCircle(500f,500f,496f,p)
        p.color = 0xff41454b.toInt()
        drawCircle(500f,500f,144f,p)
        p.color = 0xff27292e.toInt()
        drawCircle(500f,501f,110f,p)
        val scale = 500f / JewelCaseParts.BORE
        for (tooth in JewelCaseParts.rosette) {
            val path = Path()
            for (i in 0..3) {
                val x = 500f + (tooth[3*i] - JewelCaseParts.CENTER_X)*scale
                val y = 500f - tooth[3*i+1]*scale
                if (i == 0) path.moveTo(x,y) else path.lineTo(x,y)
            }
            path.close()
            save()
            translate(0f,38f)
            p.color = 0xff33353d.toInt()
            drawPath(path,p)
            translate(0f,-38f)
            p.color = 0xff575b62.toInt()
            drawPath(path,p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 10f
            p.color = 0xff90949b.toInt()
            drawPath(path,p)
            p.style = Paint.Style.FILL
            restore()
        }
    }

    val booklet = texture(size) {
        rect(0f,0f,1000f,1000f,tint.toLong())
        if (cover != null) image(cover,0f,0f,1000f,1000f,255)
        else label(title.take(1),500f,561f,940f,178f,serif,Color.WHITE,Paint.Align.CENTER)
        gradient(0f,0f,40f,0f,0x68000000,0x24fff5df,0x00000000)
        stroke(6f,0f,6f,1000f,0x46ffffff,3f)
    }

    val liner = texture(size) {
        val paper = if (dark) 0xff342928 else 0xfff5ebdb
        val ink = if (dark) 0xfff9eed9.toInt() else 0xff2c2421.toInt()
        val accent = if (dark) 0xffffb681.toInt() else 0xffaa4020.toInt()
        rect(0f,0f,1000f,1000f,paper)
        grain(if (dark) 44 else 20)
        gradient(0f,0f,64f,0f,0x470e0603,0x12000000,0x0dffffff,0x00000000)
        gradient(945f,0f,55f,0f,0x00000000,0x36000000)
        val type = if (layout == "minimal") Typeface.DEFAULT else serif
        val italic = Typeface.create(type,Typeface.ITALIC)
        if (layout == "ring") {
            val arc = Path().apply { addCircle(500f,147f,109f,Path.Direction.CW) }
            p.textAlign = Paint.Align.LEFT
            p.color = ink
            p.typeface = serif
            p.textSize = 45f
            val text = TextUtils.ellipsize(title,p,640f,TextUtils.TruncateAt.END).toString()
            drawTextOnPath(text,arc,514f-p.measureText(text)*.5f,0f,p)
            label((trackIndex+1).toString().padStart(2,'0'),500f,182f,179f,85f,serif,accent,Paint.Align.CENTER)
        } else {
            label(title,72f,147f,846f,if (layout == "minimal") 64f else 82f,
                if (layout == "minimal") Typeface.DEFAULT_BOLD else italic,ink)
            if (tracks.isNotEmpty()) label("${trackIndex+1}  /  ${tracks.size}",77f,202f,812f,30f,Typeface.MONOSPACE,accent)
        }
        val top = if (layout == "ring") 279f else 239f
        stroke(73f,top,921f,top,0x60777168,2f)
        val start = trackIndex / 12 * 12
        val rows = minOf(12,tracks.size - start)
        val step = minOf(79f,(941f-top)/maxOf(1,rows))
        for (j in 0 until rows) {
            val index = j + start
            val track = tracks[index]
            val y = top + (j+.83f)*step
            val color = if (index == trackIndex) accent else ink
            val font = if (index == trackIndex) Typeface.create(type,Typeface.BOLD) else type
            label((index+1).toString().padStart(2,'0'),72f,y,100f,35f,Typeface.MONOSPACE,accent)
            label(track.displayTitle.ifBlank { track.title },181f,y,586f,minOf(47f,step*.75f),font,color)
            val sec = track.durationMs / 1000
            if (sec > 0) label("${sec/60}:${(sec%60).toString().padStart(2,'0')}",919f,y,139f,29f,Typeface.MONOSPACE,color,Paint.Align.RIGHT)
        }
        for (y in floatArrayOf(235f,714f)) {
            rect(948f,y,11f,67f,0x89201817,5f)
            rect(950f,y+2,5f,61f,0xffb6b3ac,2f)
            rect(950f,y+5,2f,41f,0xffffffff)
        }
        // Page curl and the two thin sheets underneath.
        val fold = Path().apply { moveTo(0f,920f); quadTo(22f,981f,78f,1000f); lineTo(0f,1000f); close() }
        p.shader = LinearGradient(0f,1000f,53f,947f,0xff8b8071.toInt(),0xfff6eddb.toInt(),Shader.TileMode.CLAMP)
        drawPath(fold,p)
        p.shader = null
    }

    val spine = Bitmap.createBitmap(size, maxOf(20,size/12),Bitmap.Config.ARGB_8888).also { bitmap ->
        val c = Canvas(bitmap)
        c.scale(bitmap.width/1000f,bitmap.height/85f)
        c.drawColor(CaseMaterial.SPINE.toInt())
        c.rect(0f,0f,35f,85f,tint.toLong())
        c.label((trackIndex+1).toString().padStart(2,'0'),61f,53f,88f,36f,Typeface.MONOSPACE,0x9e241f1a.toInt())
        c.label(spineTitle,155f,59f,810f,42f,serif,0xff241f1a.toInt())
        c.stroke(0f,4f,1000f,4f,0x6e392916,4f)
        bitmap.prepareToDraw()
    }
    val shadow = texture(128) {
        for (i in 0..28) {
            val x = i * 5f
            rect(x,x,1000f-2*x,1000f-2*x,0x0b0d0b12,86f)
        }
    }
    val discShadow = texture(128) {
        // Premultiply the quadratic penumbra once at print time, in a 1.2-radius quad.
        var previous = 0f
        for (i in 1..32) {
            val t = i / 32f
            val opacity = t * t
            p.color = 0xff0c0810.toInt()
            p.alpha = (255f * (opacity - previous) / (1f - previous)).toInt().coerceIn(0,255)
            drawCircle(500f,500f,500f * (1.16f - .36f * t) / 1.2f,p)
            previous = opacity
        }
    }
}

/** Both the instanced shelf and the opening case use these same physical finishes.
 * GL uploads the atlas itself, so only the moving case requests an HWUI upload. */
internal open class CasePaint(private val upload: Boolean) {
    protected val p = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    protected fun texture(edge: Int, draw: Canvas.() -> Unit): Bitmap {
        val b = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.scale(edge / 1000f, edge / 1000f)
        draw.invoke(c)
        if (upload) b.prepareToDraw()
        return b
    }

    protected fun Canvas.rect(x: Float, y: Float, w: Float, h: Float, color: Long, corner: Float = 0f) {
        p.color = color.toInt()
        drawRoundRect(x, y, x+w, y+h, corner, corner, p)
    }

    protected fun Canvas.image(bitmap: Bitmap?, x: Float, y: Float, w: Float, h: Float, alpha: Int) {
        if (bitmap == null) return
        val scale = maxOf(w / bitmap.width, h / bitmap.height)
        p.shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply {
                setScale(scale, scale)
                postTranslate(x + (w - bitmap.width*scale)/2, y + (h - bitmap.height*scale)/2)
            })
        }
        p.alpha = alpha
        drawRect(x, y, x+w, y+h, p)
        p.shader = null
    }

    protected fun Canvas.gradient(x: Float, y: Float, dx: Float, dy: Float, vararg colors: Long) {
        p.alpha = 255
        p.shader = LinearGradient(x,y,x+dx,y+dy,IntArray(colors.size){colors[it].toInt()},null,Shader.TileMode.CLAMP)
        drawRect(0f,0f,1000f,1000f,p)
        p.shader = null
    }

    protected fun Canvas.stroke(x: Float, y: Float, endX: Float, endY: Float, color: Long, width: Float) {
        p.color = color.toInt()
        p.strokeWidth = width
        drawLine(x,y,endX,endY,p)
    }

    protected fun Canvas.label(text: String, x: Float, y: Float, width: Float, size: Float,
                             font: Typeface, color: Int, align: Paint.Align = Paint.Align.LEFT) {
        p.typeface = font
        p.textAlign = align
        p.textSize = size
        p.color = color
        val line = TextUtils.ellipsize(text.replace('\n', ' '), p, width, TextUtils.TruncateAt.END)
        drawText(line.toString(),x,y,p)
    }

    protected fun Canvas.grain(strength: Int) {
        val seed = java.util.Random(310)
        val points = FloatArray(18000) { seed.nextFloat()*1000f }
        p.strokeWidth = 1.7f
        p.color = strength shl 24
        drawPoints(points,p)
    }

    fun trayPrint(size: Int, title: String, serif: Typeface) = texture(size) {
        rect(0f,0f,1000f,1000f,0xff19191c,12f)
        gradient(0f,0f,600f,1000f,0x22cad2dd,0x00000000,0x16000000)
        for (i in 0..3) {
            save()
            rotate(i * 90f,500f,500f)
            gradient(0f,16f,0f,46f,0xb5000000,0x48000000,0x00000000)
            restore()
        }
        // Ribbed spine, back inlay and the two hinge bearings.
        rect(12f,12f,55f,976f,0xff252930,6f)
        for (j in 0..8) rect(17f+j*5.4f,18f,1.8f,964f,0x92909aa6)
        rect(19f,80f,37f,840f,CaseMaterial.SPINE,3f)
        save()
        translate(38f,500f); rotate(-90f)
        label(title,0f,9f,792f,27f,serif,0xff262126.toInt(),Paint.Align.CENTER)
        restore()
        for (y in floatArrayOf(22f,931f)) {
            rect(6f,y,62f,47f,0xff0b0d12,8f)
            rect(13f,y+6,46f,30f,0xff737882,6f)
            rect(13f,y+10,46f,4f,0xddf4ffff)
        }
        save()
        translate(CaseMaterial.DISC_CENTER_X*1000f,500f)
        scale(1f,1f/CaseMaterial.HEIGHT)
        p.shader = RadialGradient(0f,0f,433f,
            intArrayOf(0xff242429.toInt(),0xff202127.toInt(),0xff0a0a0c.toInt(),0xff66686e.toInt(),0xff17171a.toInt()),
            floatArrayOf(0f,.91f,.978f,.989f,1f), Shader.TileMode.CLAMP)
        p.alpha = 255
        drawCircle(0f,0f,433f,p)
        p.shader = null
        p.color = 0xff0c0d10.toInt()
        drawCircle(0f,0f,66f,p)
        p.color = 0xff222329.toInt()
        drawCircle(0f,0f,48f,p)
        restore()
        for (x in floatArrayOf(92f,967f)) {
            rect(x-23f,417f,46f,166f,0x99000000,22f)
            rect(x-18f,421f,36f,156f,0xff303138,16f)
            rect(x-14f,428f,6f,138f,0x668d939c,3f)
        }
    }

    fun lidPrint(size: Int, dark: Boolean) = texture(size.coerceAtMost(640)) {
        val smoke = if (dark) CaseMaterial.SMOKE else CaseMaterial.SMOKE_LIGHT
        rect(0f,0f,1000f,1000f,(smoke and 0xffffffL) or 0x13000000,12f)
        p.shader = LinearGradient(0f,0f,828f,351f,
            intArrayOf(0x6fd7edff,0x0ad7edff,0x46ecfaff,0x06ffffff,0x03ffffff,0x48b7d0e8,0x12ffffff),
            floatArrayOf(0f,.23f,.32f,.325f,.67f,.93f,1f),Shader.TileMode.CLAMP)
        p.alpha = 255
        drawRoundRect(0f,0f,1000f,1000f,14f,14f,p)
        p.shader = null
        val random = java.util.Random(42)
        repeat(85) {
            val x=random.nextFloat()*1000f
            val y=random.nextFloat()*1000f
            stroke(x,y,x+random.nextFloat()*49f,y-14f,0x22ffffff,1.1f)
        }
        rect(2f,2f,995f,6f,0xcfffffff)
        rect(3f,7f,6f,986f,0x9886bace)
        rect(989f,6f,9f,987f,0xb798b2c3)
        rect(3f,989f,993f,8f,0x6884a7bb)
        stroke(9f,12f,990f,12f,0x80ffffff,2f)
        stroke(14f,6f,14f,989f,0x770a2c44,2f)
        for (x in floatArrayOf(198f,724f)) for (y in floatArrayOf(8f,955f)) {
            rect(x,y,105f,37f,0x63334955,8f)
            rect(x+3,y,99f,32f,0xa8b4ccd6,7f)
            rect(x+6,y+3,91f,5f,0xeaffffff,3f)
            rect(x+12,y+22,81f,4f,0x9affffff,2f)
        }
    }
    fun edgePrint() = texture(64) {
        rect(0f,0f,1000f,1000f,0xff39414b)
        gradient(0f,0f,0f,1000f,0xffeaf8ff,0xff829aa9,0xff37404a,0xff93a7b4,0xffdcecf7)
        rect(0f,28f,1000f,40f,0xbaffffff)
        rect(0f,910f,1000f,40f,0x8affffff)
    }
    fun bevelPrint() = texture(64) {
        gradient(0f,0f,0f,1000f,0xff818288,0xff42434a,0xff2b2d33,0xff393b41,0xff141518)
        rect(0f,0f,1000f,85f,0xffb4b5b9)
    }
    fun pagesPrint() = texture(32) {
        rect(0f,0f,1000f,1000f,0xffded7c8)
        for (i in 0..4) rect(0f,i*200f,1000f,55f,0x87585244)
    }
    fun knucklePrint() = texture(64) {
        gradient(0f,0f,1000f,0f,0xff53626a,0xffd5e8f0,0xffa4bbc6,0xff455260)
        rect(65f,100f,870f,120f,0xcfffffff,42f)
        p.color = 0xff42484b.toInt()
        drawCircle(500f,560f,235f,p)
        p.color = 0xffc0c8c7.toInt()
        drawCircle(500f,560f,131f,p)
    }
}
