package app.mimi.player.field.scenes


import android.opengl.GLES30.*
import java.nio.*

internal class Pipeline(v:String,f:String){
    val id=glCreateProgram()
    private val names=HashMap<String,Int>()
    private fun at(n:String) = names.getOrPut(n){glGetUniformLocation(id,n)}
    fun use(){glUseProgram(id)}
    fun i(n:String,k:Int){glUniform1i(at(n),k)}
    fun f(n:String,x:Float){glUniform1f(at(n),x)}
    fun pair(n:String,a:Float,b:Float){glUniform2f(at(n),a,b)}
    fun vec(n:String,v:V){glUniform3f(at(n),v.x.toFloat(),v.y.toFloat(),v.z.toFloat())}
    fun rgb(n:String,color:Int){glUniform3fv(at(n),1,color.rgb(),0)}
    fun rects(n:String,boxes:FloatArray){glUniform4fv(at(n),boxes.size/4,boxes,0)}
    fun mat(n:String,m:FloatArray){glUniformMatrix4fv(at(n),1,false,m,0)}
    init{
        for((kind,source) in listOf(GL_VERTEX_SHADER to v,GL_FRAGMENT_SHADER to f)){
            val shader=glCreateShader(kind)
            glShaderSource(shader,source)
            glCompileShader(shader)
            val ok=IntArray(1)
            glGetShaderiv(shader,GL_COMPILE_STATUS,ok,0)
            check(ok[0]!=0){glGetShaderInfoLog(shader)}
            glAttachShader(id,shader);glDeleteShader(shader)
        }
        glLinkProgram(id)
        val ok=IntArray(1)
        glGetProgramiv(id,GL_LINK_STATUS,ok,0)
        check(ok[0]!=0){glGetProgramInfoLog(id)}
    }
}
internal fun bindTex(unit:Int,id:Int,target:Int=GL_TEXTURE_2D){
    glActiveTexture(GL_TEXTURE0+unit);glBindTexture(target,id)
}
internal fun filter(target:Int=GL_TEXTURE_2D,mip:Boolean=false,linear:Boolean=true){
    glTexParameteri(target,GL_TEXTURE_MIN_FILTER,if(mip)GL_LINEAR_MIPMAP_LINEAR else if(linear)GL_LINEAR else GL_NEAREST)
    glTexParameteri(target,GL_TEXTURE_MAG_FILTER,if(linear)GL_LINEAR else GL_NEAREST)
    glTexParameteri(target,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
    glTexParameteri(target,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
}
internal class SurfaceBuffer(val w:Int,val h:Int,val shadow:Boolean=false) {
    val fbo=IntArray(1)
    val tex=IntArray(2)
    private var samples:GeometrySamples?=null
    val sampleCount get()=samples?.count ?: 1
    init{
        glGenFramebuffers(1,fbo,0)
        glBindFramebuffer(GL_FRAMEBUFFER,fbo[0])
        glGenTextures(2,tex,0)
        if(!shadow){
            val levels=minOf(6,Int.SIZE_BITS-maxOf(w,h).countLeadingZeroBits())
            bindTex(4,tex[0]);filter(mip=true)
            glTexStorage2D(GL_TEXTURE_2D,levels,GL_RGBA8,w,h)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAX_LEVEL,levels-1)
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex[0],0)
        }
        bindTex(5,tex[1]);filter(linear=shadow)
        glTexStorage2D(GL_TEXTURE_2D,1,GL_DEPTH_COMPONENT24,w,h)
        if(shadow){
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_COMPARE_MODE,GL_COMPARE_REF_TO_TEXTURE)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_COMPARE_FUNC,GL_LEQUAL)
            glDrawBuffers(1,intArrayOf(GL_NONE),0)
            glReadBuffer(GL_NONE)
        }
        glFramebufferTexture2D(GL_FRAMEBUFFER,GL_DEPTH_ATTACHMENT,GL_TEXTURE_2D,tex[1],0)
        check(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE){"Framebuffer not complete"}
        glBindFramebuffer(GL_FRAMEBUFFER,0)
    }
    fun enableSampling(){
        check(!shadow && samples==null)
        samples=GeometrySamples.create(w,h)
    }
    fun begin(){
        glBindFramebuffer(GL_FRAMEBUFFER,samples?.framebuffer ?: fbo[0])
        glViewport(0,0,w,h)
        glClear(if(shadow)GL_DEPTH_BUFFER_BIT else GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
    }
    // False requests exactly one replay against our original single-sample textures.
    fun resolve():Boolean{
        val ms=samples ?: return true
        if(ms.resolve(fbo[0],w,h))return true
        ms.release()
        samples=null
        return false
    }
    fun release(){
        samples?.release()
        glDeleteFramebuffers(1,fbo,0)
        glDeleteTextures(2,tex,0)
    }
}
internal class MeshStream(private val kind:Shape){
    val code=kind.ordinal
    val custom=kind==Shape.CUSTOM
    val vao=IntArray(2)
    private val buffers=IntArray(4)
    private var count=0
    private val total=IntArray(2)
    init{
        glGenVertexArrays(2,vao,0);glGenBuffers(4,buffers,0)
        if(!custom){
            val mesh=MeshData(kind)
            val v=mesh.vertices();val f=mesh.faces()
            count=f.size
            val data=directFloats(v.size).apply{put(v);rewind()}
            val indices=ByteBuffer.allocateDirect(2*f.size).order(ByteOrder.nativeOrder()).asShortBuffer().apply{put(f);rewind()}
            glBindBuffer(GL_ARRAY_BUFFER,buffers[0])
            glBufferData(GL_ARRAY_BUFFER,4*v.size,data,GL_STATIC_DRAW)
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER,buffers[1])
            glBufferData(GL_ELEMENT_ARRAY_BUFFER,2*f.size,indices,GL_STATIC_DRAW)
        }
        for(i in 0..1){
            glBindVertexArray(vao[i])
            glBindBuffer(GL_ARRAY_BUFFER,buffers[if(custom)2+i else 0])
            if(!custom)glBindBuffer(GL_ELEMENT_ARRAY_BUFFER,buffers[1])
            val stride=if(custom)RAW else 8
            fun attr(index:Int,n:Int,offset:Int){
                glEnableVertexAttribArray(index)
                glVertexAttribPointer(index,n,GL_FLOAT,false,stride*4,offset*4)
            }
            if(custom){
                for(j in 0..10){glEnableVertexAttribArray(j);glVertexAttribDivisor(j,1)}
                bindPatch(0)
            }else{
                attr(0,3,0);attr(1,3,3);attr(2,2,6)
                for(j in 3..9){glEnableVertexAttribArray(j);glVertexAttribDivisor(j,1)}
                glBindBuffer(GL_ARRAY_BUFFER,buffers[2+i])
                bindAt(0)
            }
        }
        glBindVertexArray(0)
    }
    private fun bindPatch(row:Int){
        val p=row*RAW*4
        for(j in 0..6)glVertexAttribPointer(j,3,GL_FLOAT,false,RAW*4,p+j*12)
        glVertexAttribPointer(10,3,GL_FLOAT,false,RAW*4,p+84)
        for(j in 0..2)glVertexAttribPointer(7+j,4,GL_FLOAT,false,RAW*4,p+96+j*16)
    }
    private fun bindAt(row:Int){
        val offset=row*STEP*4
        for(j in 0..6)glVertexAttribPointer(3+j,4,GL_FLOAT,false,STEP*4,offset+j*16)
    }
    fun push(piece:Packed,index:Int) {
        total[index]=piece.size
        if(piece.size==0)return
        glBindBuffer(GL_ARRAY_BUFFER,buffers[2+index])
        glBufferData(GL_ARRAY_BUFFER,4*piece.size*piece.stride,piece.data(),GL_STREAM_DRAW)
    }
    fun draw(program:Pipeline,index:Int=0,at:Int=0,num:Int=total[index]){
        if(num<1)return
        program.i("kind",code)
        glBindVertexArray(vao[index])
        if(custom){
            if(index==1){glBindBuffer(GL_ARRAY_BUFFER,buffers[3]);bindPatch(at)}
            glDrawArraysInstanced(GL_TRIANGLES,0,6,num)
        }
        else{
            if(index==1){glBindBuffer(GL_ARRAY_BUFFER,buffers[3]);bindAt(at)}
            glDrawElementsInstanced(GL_TRIANGLES,count,GL_UNSIGNED_SHORT,0,num)
        }
    }
}
