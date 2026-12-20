package app.mimi.player.field.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Typeface
import android.opengl.GLES30.*
import android.opengl.GLUtils

/** One small atlas per GL context. No covers or work-specific strings are stored here.
 * The left half is the transparent plate, the upper right the tray. The last row
 * holds the extruded edge materials. UVs are inset to avoid mip bleed. */
internal class ShelfFinish {
    private val name = IntArray(1)

    init {
        val atlas = Bitmap.createBitmap(1024, 512, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(atlas)
        fun stamp(src: Bitmap, x: Int, y: Int) {
            canvas.drawBitmap(src, x.toFloat(), y.toFloat(), null)
            src.recycle()
        }
        with(CasePaint(upload = false)) {
            stamp(lidPrint(512, dark = false), 0, 0)
            stamp(trayPrint(384, "", Typeface.SERIF), 512, 0)
            stamp(edgePrint(), 512, 448)
            stamp(bevelPrint(), 576, 448)
            stamp(pagesPrint(), 640, 448)
            stamp(knucklePrint(), 704, 448)
        }
        glGenTextures(1, name, 0)
        bind()
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, 4)
        GLUtils.texImage2D(GL_TEXTURE_2D, 0, atlas, 0)
        glGenerateMipmap(GL_TEXTURE_2D)
        atlas.recycle()
    }

    fun bind() {
        glActiveTexture(GL_TEXTURE0 + UNIT)
        glBindTexture(GL_TEXTURE_2D, name[0])
    }

    fun release() = glDeleteTextures(1, name, 0)

    companion object {
        const val UNIT = 5
    }
}
