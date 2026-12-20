package app.mimi.player.field.scenes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.HandlerThread
import android.os.Trace
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import app.mimi.player.field.render.FieldEgl
import java.util.concurrent.atomic.AtomicBoolean

/** A single scene, a single EGL owner. The view is clipped with the rest of the page during
 * navigation. The Android controls do not live in a separate, always-on-top surface. */
internal class SceneCanvas(
    context:Context,
    val library:Library,
    scene:ShelfScene,
    start:SceneStatus,
    rows:IntArray,
    dark:Boolean,
    fetch:(String,Int)->Bitmap?,
    val observe:(SceneStatus)->Unit,
    private val failed:()->Unit,
    private val firstFrame:()->Unit,
    val activate:(Int,Int)->Unit={_,_->},
    val inspectWork:(Int)->Unit={_->},
):ViewGroup(context), TextureView.SurfaceTextureListener {
    private val covers=SceneCovers(library.keys,fetch)
    val painter=Painter(context.applicationContext,library,covers,scene.model)
    private val texture=TextureView(context)
    val panel=Panel(this,start,rows,dark)
    private val thread=HandlerThread("ShelfScene").apply{ start() }
    private val queue=Handler(thread.looper)
    private val queued=AtomicBoolean()
    // A running draw owns its snapshot. Keep just one more wake-up for changes arriving
    // during rendering or eglSwapBuffers; it reads the newest state when dispatched.
    private val drawFrame=Runnable {
        queued.set(false)
        render {
            val context=egl ?: return@render
            if(context.hasWindow)drawAndPresent(context)
        }
    }
    private var active=false
    private var hasSurface=false
    @Volatile private var announced=false
    private var firstImageAt=0L
    @Volatile private var pendingArtwork=false
    @Volatile private var closed=false
    @Volatile private var broken=false

    // Only the renderer thread accesses these objects.
    private var egl:FieldEgl?=null
    private var surface:Surface?=null
    init {
        clipChildren=true
        texture.alpha=0f
        texture.surfaceTextureListener=this
        addView(texture)
        addView(panel)
    }

    // The original portrait camera includes sky and table below the action. Crop both
    // with exactly the same transform for hit testing, without stretching a cover.
    private var topCrop=0
    override fun onMeasure(widthSpec:Int,heightSpec:Int){
        val w=MeasureSpec.getSize(widthSpec)
        val h=MeasureSpec.getSize(heightSpec)
        setMeasuredDimension(w,h)
        val crop=CameraWindow(painter.which,h,w)
        val virtual=crop.virtualHeight
        topCrop=crop.top
        val childWidth=MeasureSpec.makeMeasureSpec(w,MeasureSpec.EXACTLY)
        val childHeight=MeasureSpec.makeMeasureSpec(virtual,MeasureSpec.EXACTLY)
        texture.measure(childWidth,MeasureSpec.makeMeasureSpec(h,MeasureSpec.EXACTLY))
        panel.measure(childWidth,childHeight)
    }
    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int){
        texture.layout(0,0,measuredWidth,measuredHeight)
        panel.layout(0,-topCrop,measuredWidth,panel.measuredHeight-topCrop)
    }

    fun glass(boxes:GlassFrame,dp:Float){
        if(painter.glass===boxes && painter.glassDp==dp)return
        painter.glassDp=dp
        painter.glass=boxes
        if(active)requestRender()
    }

    fun update(active:Boolean,dark:Boolean){
        this.active=active
        panel.setDark(dark)
        sync()
    }
    private fun sync(){
        if(active && !closed && !broken && hasSurface && isAttachedToWindow && windowVisibility==View.VISIBLE)
            panel.wake()
        else pauseFrames()
    }
    private fun pauseFrames(){
        panel.stop()
        queue.removeCallbacks(drawFrame)
        queued.set(false)
    }
    override fun onWindowVisibilityChanged(visibility:Int){
        super.onWindowVisibilityChanged(visibility)
        sync()
    }
    override fun onAttachedToWindow(){
        super.onAttachedToWindow()
        sync()
    }
    override fun onDetachedFromWindow(){
        pauseFrames()
        super.onDetachedFromWindow()
    }

    private inline fun render(block:()->Unit){
        if(closed || broken)return
        try { block() }
        catch(e:Exception){ reportFailure(e) }
        catch(e:OutOfMemoryError){ reportFailure(e) }
    }
    private fun drawAndPresent(context:FieldEgl){
        val trace=Trace.isEnabled()
        if(trace)Trace.beginSection("mimi:scene:draw")
        try { painter.draw() } finally { if(trace)Trace.endSection() }
        if(!announced)pendingArtwork=covers.waitingForArtwork()
        if(trace)Trace.beginSection("mimi:scene:swap")
        try { check(context.present()) } finally { if(trace)Trace.endSection() }
    }
    private fun reportFailure(e:Throwable){
        broken=true
        // Never put album names, artwork locations or track IDs in logs.
        android.util.Log.w("ShelfScene","Renderer stopped ("+e.javaClass.simpleName+")")
        dropSurface()
        post { if(!closed){ sync();failed() } }
    }
    private fun dropSurface(){
        runCatching { egl?.close() }
        egl=null
        surface?.release()
        surface=null
    }
    override fun onSurfaceTextureAvailable(st:SurfaceTexture,w:Int,h:Int){
        if(closed)return
        hasSurface=true
        texture.alpha=0f
        queue.post {
            render {
                dropSurface()
                val context=FieldEgl(inspectSampling=false,preferMsaa=false)
                egl=context
                context.initialize()
                val window=Surface(st)
                surface=window
                check(context.attach(window))
                painter.create()
                painter.resize(w,h)
                drawAndPresent(context)
            }
        }
        sync()
    }
    override fun onSurfaceTextureSizeChanged(st:SurfaceTexture,w:Int,h:Int){
        if(w<1 || h<1)return
        queue.removeCallbacks(drawFrame)
        queued.set(false)
        queue.post { render { if(egl!=null)painter.resize(w,h) } }
        requestRender()
    }
    override fun onSurfaceTextureUpdated(st:SurfaceTexture){
        if(closed || broken || !hasSurface || st !== texture.surfaceTexture)return
        if(texture.alpha==0f)texture.alpha=1f
        if(announced)return
        // While staged, the normal animation clock is stopped. Let visible covers upload
        // before revealing, but never block navigation on unavailable artwork.
        val now=android.os.SystemClock.uptimeMillis()
        if(firstImageAt==0L)firstImageAt=now
        if(!active && pendingArtwork && now-firstImageAt<120L){
            requestRender()
            return
        }
        announced=true
        firstFrame()
    }
    override fun onSurfaceTextureDestroyed(st:SurfaceTexture):Boolean {
        hasSurface=false
        pauseFrames()
        if(!queue.post { dropSurface();st.release() })return true
        return false
    }
    fun requestRender(){
        if(!hasSurface || closed || broken || !queued.compareAndSet(false,true))return
        if(!queue.post(drawFrame))queued.set(false)
    }
    fun release(){
        if(closed)return
        closed=true
        pauseFrames()
        queue.post {
            dropSurface()
            covers.close()
            thread.quitSafely()
        }
    }
}
