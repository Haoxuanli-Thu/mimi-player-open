package app.mimi.player.field.scenes

import app.mimi.player.R

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.opengl.GLES30.*
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Keeps only the physical signs visible on the set. Glyph rasterization stays on the GL
 * thread and is done once per card, never once per frame. No paths or song data leave the app. */
internal class Inscriptions(ctx:Context,private val library:Library) {
    private val letters=Lettering(ctx.resources.getFont(R.font.noto_serif_sc_400),
        ctx.resources.getFont(R.font.jetbrains_mono_600))
    private val bitmaps=Array(3){Bitmap.createBitmap(W shr it,H shr it,Bitmap.Config.ARGB_8888)}
    private val surfaces=Array(3){level->
        Canvas(bitmaps[level]).apply { if(level==0)scale(W/352f,H/160f) }
    }
    private val filtered=Paint(Paint.FILTER_BITMAP_FLAG)
    private val buffer=ByteBuffer.allocateDirect(W*H*4).order(ByteOrder.nativeOrder())
    private val map=IntArray(library.count*8+library.games.size+SIGNS){-1}
    private val keys=IntArray(CAP){-1}
    private val touched=LongArray(CAP)
    private var stamp=1L
    private var frame=1L
    private val texture=IntArray(1)
    init{
        glGenTextures(1,texture,0)
        bind()
        glTexStorage3D(GL_TEXTURE_2D_ARRAY,bitmaps.size,GL_RGBA8,W,H,CAP)
        filter(GL_TEXTURE_2D_ARRAY,true)
        glTexParameteri(GL_TEXTURE_2D_ARRAY,GL_TEXTURE_MAX_LEVEL,bitmaps.lastIndex)
    }
    fun bind()=bindTex(6,texture[0],GL_TEXTURE_2D_ARRAY)
    fun begin(){frame=stamp+1}
    private val namePaint=Paint(Paint.ANTI_ALIAS_FLAG).apply{
        typeface=ctx.resources.getFont(R.font.noto_serif_sc_400)
        textAlign=Paint.Align.CENTER
        color=0xff392d29.toInt()
    }
    private fun work(title:String){
        val c=surfaces[0]
        bitmaps[0].eraseColor(0)
        val save=c.save()
        c.scale(1f,160f/75f)
        namePaint.textSize=34f
        val count=namePaint.breakText(title,true,344f,null)
        val fit=if(count<title.length){
            namePaint.textSize=27f
            android.text.TextUtils.ellipsize(title,android.text.TextPaint(namePaint),343f,android.text.TextUtils.TruncateAt.END).toString()
        }else title
        c.drawText(fit,176f,37.5f-(namePaint.ascent()+namePaint.descent())/2f,namePaint)
        c.restoreToCount(save)
    }
    fun work(g:Int)=print(0,8,g.wrap(library.games.size))
    fun print(song:Int,style:Int,g:Int):Int{
        val tg=library.games[g]
        val i=song.wrap(tg.tracks.size)
        val section=if(style==4)tg.tracks[i].group else -1
        val key=if(style==8)8*library.count+g else style*library.count+library.starts[g]+(if(style==4)section else i)
        var slot=map[key]
        if(slot<0){
            slot=0
            for(s in 1 until CAP) if(touched[s]<touched[slot])slot=s
            // Never overwrite a visible inscription in the same draw pass.
            if(touched[slot]>=frame)return -1
            if(keys[slot]>=0)map[keys[slot]]=-1
            keys[slot]=key
            map[key]=slot
            if(style==8)work(tg.name)
            else if(style==4)letters.draw(surfaces[0],tg.sections[section].name,section+1,0)
            else letters.draw(surfaces[0],tg.tracks[i].title,i+1,style)
            bind()
            for(level in bitmaps.indices){
                val b=bitmaps[level]
                if(level>0 && style==8)b.eraseColor(0)
                if(level>0)surfaces[level].drawBitmap(bitmaps[level-1],null,Rect(0,0,b.width,b.height),filtered)
                buffer.clear();b.copyPixelsToBuffer(buffer);buffer.flip()
                glTexSubImage3D(GL_TEXTURE_2D_ARRAY,level,0,0,slot,b.width,b.height,1,GL_RGBA,GL_UNSIGNED_BYTE,buffer)
            }
        }
        touched[slot]=++stamp
        return (if(style==8)7000 else 6000)+slot
    }
    private val signPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply{
        typeface=ctx.resources.getFont(R.font.noto_serif_sc_400)
        textAlign=Paint.Align.CENTER
    }
    /** Tide: painted shop signs. The lambda draws in texel space (528 x 160) and is
     * called only when the sign is not resident. Transparent pixels stay transparent. */
    fun sign(id:Int,draw:(Canvas,Paint)->Unit):Int{
        val key=8*library.count+library.games.size+id
        var slot=map[key]
        if(slot<0){
            slot=0
            for(s in 1 until CAP) if(touched[s]<touched[slot])slot=s
            if(touched[slot]>=frame)return -1
            if(keys[slot]>=0)map[keys[slot]]=-1
            keys[slot]=key
            map[key]=slot
            bitmaps[0].eraseColor(0)
            val c=surfaces[0]
            val save=c.save()
            c.scale(352f/W,1f)
            signPaint.reset();signPaint.isAntiAlias=true
            signPaint.typeface=namePaint.typeface;signPaint.textAlign=Paint.Align.CENTER
            draw(c,signPaint)
            c.restoreToCount(save)
            bind()
            for(level in bitmaps.indices){
                val b=bitmaps[level]
                if(level>0){b.eraseColor(0);surfaces[level].drawBitmap(bitmaps[level-1],null,Rect(0,0,b.width,b.height),filtered)}
                buffer.clear();b.copyPixelsToBuffer(buffer);buffer.flip()
                glTexSubImage3D(GL_TEXTURE_2D_ARRAY,level,0,0,slot,b.width,b.height,1,GL_RGBA,GL_UNSIGNED_BYTE,buffer)
            }
        }
        touched[slot]=++stamp
        return 7000+slot
    }
    companion object{ const val W=528;const val H=160;const val CAP=88;const val SIGNS=1700 }
}

internal data class DialArea(val x:Double,val y:Double,val rx:Double,val ry:Double)
