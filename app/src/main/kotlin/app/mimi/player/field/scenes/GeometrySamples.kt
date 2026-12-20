package app.mimi.player.field.scenes

import android.opengl.GLES30.*

/** Transient color + depth for the geometry pass only. The EGL window, shadow map and
 * post-process textures stay single sampled. Nothing here survives an EGL context. */
internal class GeometrySamples private constructor(val count:Int) {
    private val names=IntArray(3)
    val framebuffer get()=names[0]
    private val attachments=intArrayOf(GL_COLOR_ATTACHMENT0,GL_DEPTH_ATTACHMENT)

    private fun allocate(w:Int,h:Int):Boolean {
        glGenFramebuffers(1,names,0)
        glGenRenderbuffers(2,names,1)
        if(names.any { it==0 })return false
        glBindFramebuffer(GL_FRAMEBUFFER,framebuffer)
        for(i in attachments.indices){
            glBindRenderbuffer(GL_RENDERBUFFER,names[i+1])
            val format=if(i==0)GL_RGBA8 else GL_DEPTH_COMPONENT24
            glRenderbufferStorageMultisample(GL_RENDERBUFFER,count,format,w,h)
            if(glGetError()!=GL_NO_ERROR)return false
            glFramebufferRenderbuffer(GL_FRAMEBUFFER,attachments[i],GL_RENDERBUFFER,names[i+1])
        }
        if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)return false
        val actual=IntArray(1)
        glGetIntegerv(GL_SAMPLES,actual,0)
        return actual[0]==count && glGetError()==GL_NO_ERROR
    }

    fun resolve(target:Int,w:Int,h:Int):Boolean {
        // A depth resolve requires equal extents, identical depth formats and NEAREST.
        // A driver that rejects the blit must never feed stale depth into AO or focus.
        glBindFramebuffer(GL_READ_FRAMEBUFFER,framebuffer)
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER,target)
        glBlitFramebuffer(0,0,w,h,0,0,w,h,GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT,GL_NEAREST)
        val ok=glGetError()==GL_NO_ERROR
        if(ok)glInvalidateFramebuffer(GL_READ_FRAMEBUFFER,attachments.size,attachments,0)
        glBindFramebuffer(GL_FRAMEBUFFER,0)
        return ok
    }

    fun release(){
        glDeleteFramebuffers(1,names,0)
        glDeleteRenderbuffers(2,names,1)
    }

    companion object {
        private fun supported(format:Int):IntArray {
            val n=IntArray(1)
            glGetInternalformativ(GL_RENDERBUFFER,format,GL_NUM_SAMPLE_COUNTS,1,n,0)
            if(n[0] !in 1..32)return IntArray(0)
            return IntArray(n[0]).also {
                glGetInternalformativ(GL_RENDERBUFFER,format,GL_SAMPLES,it.size,it,0)
            }
        }

        fun create(w:Int,h:Int):GeometrySamples? {
            val color=supported(GL_RGBA8)
            val depth=supported(GL_DEPTH_COMPONENT24)
            if(glGetError()!=GL_NO_ERROR)return null
            // Prefer 2x at native phone resolution. Some tile GPUs expose 4x only.
            // Cap additional RGBA8 + padded D24 storage at 112 MiB before allocation.
            val pixels=w.toLong()*h
            val choices=if(pixels<=1_800_000)intArrayOf(4,2) else intArrayOf(2,4)
            for(count in choices){
                if(count !in color || count !in depth || pixels*count*8>112L*1024*1024)continue
                val result=GeometrySamples(count)
                val ok=result.allocate(w,h)
                glBindRenderbuffer(GL_RENDERBUFFER,0)
                glBindFramebuffer(GL_FRAMEBUFFER,0)
                if(ok)return result
                result.release()
                // Do not retry with larger attachments after a failed allocation.
                glGetError()
                if(count==2)break
            }
            return null
        }
    }
}
