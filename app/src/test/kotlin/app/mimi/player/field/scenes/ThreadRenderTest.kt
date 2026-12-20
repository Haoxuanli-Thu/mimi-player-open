package app.mimi.player.field.scenes

import android.graphics.Bitmap
import android.graphics.Color as NativeColor
import android.graphics.Typeface
import android.graphics.Paint
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w424dp-h924dp-480dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThreadRenderTest {
    private val looks = listOf(ShelfScene.Wind, ShelfScene.Garden, ShelfScene.Table,
        ShelfScene.Rail, ShelfScene.Tide, ShelfScene.Pixel)
    private val light = listOf(true, false, false, false, true, true)
    private val scale = Density(3f)
    private val scope = CanvasDrawScope()

    private fun paint(bitmap: Bitmap, index: Int, fraction: Float, tension: Float, time: Float) {
        bitmap.eraseColor(NativeColor.TRANSPARENT)
        scope.draw(scale, LayoutDirection.Ltr, Canvas(bitmap.asImageBitmap()), Size(1188f,48f)) {
            playbackThread(looks[index], fraction, tension, time, light[index])
        }
    }

    @Test fun pauseKeepsTheSameMarkerAndUnknownDurationDoesNotDrawTheUsualCursor() {
        val first = Bitmap.createBitmap(1188,48,Bitmap.Config.ARGB_8888)
        val other = Bitmap.createBitmap(1188,48,Bitmap.Config.ARGB_8888)
        for (i in looks.indices) {
            paint(first,i,.414f,0f,1f)
            paint(other,i,.414f,0f,1f)
            assertTrue(looks[i].name, first.sameAs(other))
            paint(other,i,-1f,0f,1f)
            assertFalse(looks[i].name, first.sameAs(other))
            paint(other,i,.77f,0f,1f)
            assertFalse(looks[i].name, first.sameAs(other))
            paint(other,i,.414f,1f,1f)
            assertFalse(looks[i].name, first.sameAs(other))
            for (edge in listOf(0f,1f)) paint(other,i,edge,1f,0f)
        }
        if (System.getenv("MIMI_THREAD_PROOF") == "1") sampleFrames(first)
    }

    // Optional local visual review using the same production painter. No media file,
    // playback service, access to library data, or network is involved.
    private fun sampleFrames(strip: Bitmap) {
        val dir = File("build/reports/thread-proof").apply { mkdirs() }
        val titles = listOf("风铃回廊","盒中庭院","架前一席","回环木轨","夏日潮汐","像素深处")
        val plates = listOf(0xff593928,0xffc5d5c7,0xffedd8b7,0xffd1b790,0xff16526b,0xff271645)
        val bitmap = Bitmap.createBitmap(1272,1200,Bitmap.Config.ARGB_8888)
        val canvas=android.graphics.Canvas(bitmap)
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface=Typeface.createFromFile(File("src/main/res/font/noto_serif_sc_400.ttf"))
        }
        val copy = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(144) { frame ->
            val paused=frame in 60..101
            val elapsed=if (paused) 60 else if(frame>=102) frame-42 else frame
            val seconds=elapsed/24f
            val fraction=.20f + seconds*.126f
            val tension=when {
                paused -> 1f-((frame-60)/8f).coerceIn(0f,1f)
                frame>=102 -> ((frame-102)/8f).coerceIn(0f,1f)
                else -> 1f
            }
            bitmap.eraseColor(0xff14131a.toInt())
            label.textSize=48f
            label.color=0xfffff4de.toInt()
            canvas.drawText("在播动效",60f,91f,label)
            label.textSize=34f
            label.textAlign=Paint.Align.RIGHT
            val message=if(paused)"已暂停" else "播放中"
            canvas.drawText(message+"     "+(fraction*100f).roundToInt()+"%",1210f,89f,label)
            label.textAlign=Paint.Align.LEFT
            for(i in looks.indices) {
                val y=144f+i*176f
                copy.color=plates[i].toInt()
                canvas.drawRect(0f,y,1272f,y+176f,copy)
                label.color=if(light[i])0xfffdf5ed.toInt() else 0xff231f19.toInt()
                label.textSize=40f
                canvas.drawText(titles[i],63f,y+68f,label)
                paint(strip,i,fraction,tension,seconds)
                canvas.drawBitmap(strip,42f,y+93f,null)
            }
            File(dir,"frame-"+frame.toString().padStart(3,'0')+".png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG,100,it)
            }
        }
    }
}
