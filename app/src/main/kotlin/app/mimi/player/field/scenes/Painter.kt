package app.mimi.player.field.scenes

import android.app.ActivityManager
import android.content.Context
import android.opengl.GLES30.*
import android.opengl.Matrix
import android.os.SystemClock
import android.os.Trace
import kotlin.math.*

internal class Painter(val ctx:Context, val lib:Library, private val books:SceneCovers, val which:Int) {
    private lateinit var stage:Stage
    private lateinit var lettering:Inscriptions
    private lateinit var build:Pipeline
    private lateinit var depth:Pipeline
    private lateinit var sky:Pipeline
    private lateinit var grade:Pipeline
    private lateinit var grid:Array<MeshStream>
    private lateinit var shade:SurfaceBuffer
    private var rt:SurfaceBuffer?=null
    private var mirror:SurfaceBuffer?=null
    private val mirrored=FloatArray(16)
    private val flip=FloatArray(16).also{Matrix.setIdentityM(it,0);it[5]=-1f}
    private val allowSampling=ctx.getSystemService(ActivityManager::class.java)?.isLowRamDevice==false
    private val art:Study = when(which) {
        0 -> Table()
        1 -> Garden()
        2 -> Track()
        3 -> Wind()
        5 -> Pixel()
        6 -> Tide()
        else -> error("Unavailable shelf model")
    }
    private val setting=SkySetting.of(which)
    private val dome=SkyDome(setting)
    private var moment=SkyMoment(DayClock.local())
    private var local=0.0
    private val mainPort=IntArray(4)
    private val mirrorPort=IntArray(4)
    private val lightSpace=FloatArray(16)
    private val modelView=FloatArray(16)
    private val projection=FloatArray(16)
    private var viewportW=1
    private var viewportH=1
    private var crop=CameraWindow(which,1)
    @Volatile var glass=GlassFrame()
    @Volatile var glassDp=ctx.resources.displayMetrics.density
    @Volatile var reservedBottomPx=0
    private var lastLayoutNanos=0L
    @Volatile var desired=SceneState()
    /** Nothing under the finger and no spring running: ambient motion only. */
    @Volatile var calm=false
    private var shadowAge=Int.MAX_VALUE
    private var mirrorAge=Int.MAX_VALUE
    @Volatile var hits=listOf<Touch>()
    @Volatile var rack:RackFrame?=null
    @Volatile var dialArea:DialArea?=null
    /** Eye-to-aim distance of the last frame's lens: scales a two-finger slide into ground metres. */
    @Volatile var reach=6.0
    private var clock=0L
    fun create() {
        glDisable(GL_CULL_FACE)
        glEnable(GL_DEPTH_TEST)
        glDepthFunc(GL_LEQUAL)
        glClearColor(0f,0f,0f,1f)
        build=Pipeline(Shaders.vs,Shaders.fs)
        depth=Pipeline(Shaders.vs,Shaders.shadowFS)
        sky=Pipeline(Shaders.fullscreen,Shaders.gradient)
        grade=Pipeline(Shaders.fullscreen,Shaders.tone)
        grade.use();grade.i("scene",4);grade.i("depthTex",5)
        grade.i("waterMirror",0)
        build.use();build.i("covers",0);build.i("shade",3);build.i("labels",6);build.i("mirror",7)
        build.i("mirrorPass",0);build.i("seaMode",0)
        build.i("pass",0)
        depth.use();depth.i("pass",1)
        dome.create()
        books.createGL()
        lettering=Inscriptions(ctx,lib)
        grid=Array(Shape.entries.size){MeshStream(Shape.entries[it])}
        shade=SurfaceBuffer(2048,2048,true)
        checkGLError("init")
        rt=null;mirror=null
        clock=SystemClock.elapsedRealtimeNanos()
    }
    private fun checkGLError(where:String){
        val e=glGetError()
        check(e==GL_NO_ERROR){ "$where GL error: $e" }
    }
    fun resize(w:Int,h:Int){
        if(w<1 || h<1)return
        viewportW=w;viewportH=h
        if(rt!=null && rt?.w==scaled(w) && rt?.h==scaled(h))return
        hits=emptyList();rack=null;dialArea=null
        shadowAge=Int.MAX_VALUE;mirrorAge=Int.MAX_VALUE
        crop=CameraWindow(which,h,w)
        stage=Stage(lib,Sheet(w,crop.virtualHeight),lettering,books)
        lastLayoutNanos=0L
        output(w,h)
    }
    private fun output(w:Int,h:Int){
        val sw=scaled(w);val sh=scaled(h)
        if(rt?.w!=sw||rt?.h!=sh){
            rt?.release()
            rt=SurfaceBuffer(sw,sh).also { if(allowSampling)it.enableSampling() }
            mirror?.release()
            mirror=if(which==6)SurfaceBuffer(maxOf(1,sw/2),maxOf(1,sh/2)) else null
            shadowAge=Int.MAX_VALUE;mirrorAge=Int.MAX_VALUE
        }
    }
    private fun lighting(s:Stage){
        val center=s.lightCentre
        val sun=s.sun
        val eye=center+sun*16.0
        val up=if(abs(sun.y)>.97)V(.0,.0,1.0) else V(.0,1.0,.0)
        Matrix.setLookAtM(modelView,0,eye.x.toFloat(),eye.y.toFloat(),eye.z.toFloat(),center.x.toFloat(),center.y.toFloat(),center.z.toFloat(),up.x.toFloat(),up.y.toFloat(),up.z.toFloat())
        // Stable shadows: the map grows or shrinks in a few half-metre steps and slides only
        // in whole texels, so its edges hold still on the ground while the lens slides or zooms.
        val bounds=(ceil(mix(7.6,4.6,s.focus)/.5)*.5).toFloat()
        Matrix.orthoM(projection,0,-bounds,bounds,-bounds,bounds,.1f,42f)
        Matrix.multiplyMM(lightSpace,0,projection,0,modelView,0)
        // Orthographic, so w=1: column 3 is where the world origin lands. Snapping it to the
        // texel grid is a pre-multiplied translation that removes the fractional part.
        val texel=2f/2048
        lightSpace[12]=round(lightSpace[12]/texel)*texel
        lightSpace[13]=round(lightSpace[13]/texel)*texel
    }
    fun draw(){
        val output=rt ?: return
        local=DayClock.local()
        moment=SkyMoment(local)
        Night.v=moment.night
        val animation=(SystemClock.elapsedRealtimeNanos()-clock)/1e9
        val q=desired.copy(time=animation,dark=moment.isNight)
        if(stage.wide){
            val now=SystemClock.elapsedRealtimeNanos()
            val target=(reservedBottomPx.toDouble()/viewportH).coerceIn(.0,.26)*(1.0-q.skyLook)
            val alpha=if(lastLayoutNanos==0L)1.0 else 1.0-exp(-(now-lastLayoutNanos)*1e-8)
            val v=stage.view
            v.bottomReserve=if(abs(target-v.bottomReserve)<.0002)target else mix(v.bottomReserve,target,alpha)
            lastLayoutNanos=now
        }
        books.beginFrame(q.dark)
        lettering.begin()
        if(q.skyLook<=.0)stage.skyTarget=null
        else if(stage.skyTarget==null)stage.skyTarget=setting.toWorld(moment.keyDir)
        stage.reset(q)
        if(setting.view!=SkyView.ELECTRONIC){
            stage.sun=setting.toWorld(moment.keyDir).norm()
            stage.directGain=moment.keyGain
        }
        val s=stage
        val batch=s.geometry
        val view=s.view
        // Reserve slots for the current work first. Covered titles never starve the
        // selected item, even with many thousands of virtual sleeve addresses.
        s.art(0)
        for(i in 1..4){s.art(i);s.art(-i)}
        for(i in 1..4){s.cover(s.game+i,0);s.cover(s.game-i,0)}
        art.draw(s)
        reach=(view.aim-view.eye).length()
        if(q.which!=1)q.carry?.let{s.carryCase(it)}
        if(setting.view!=SkyView.ELECTRONIC)applySky(s,moment)
        batch.arrange()
        lighting(s)
        for(i in grid.indices){
            grid[i].push(batch.opaque[i],0)
            grid[i].push(batch.ordered[i],1)
        }
        glDisable(GL_BLEND)
        glEnable(GL_DEPTH_TEST)
        glDepthMask(true)
        glDisable(GL_CULL_FACE)
        // At rest the lens and the light hold still, so shadows and the water mirror
        // refresh every other frame; any touch or spring brings them back to every frame.
        if(!calm || shadowAge>=1){
            glColorMask(false,false,false,false)
            shade.begin()
            depth.use()
            depth.mat("lightVP",lightSpace)
            glEnable(GL_POLYGON_OFFSET_FILL)
            glPolygonOffset(1.1f,1.45f)
            for(i in grid.indices)if(i!=6)grid[i].draw(depth)
            glDisable(GL_POLYGON_OFFSET_FILL)
            glColorMask(true,true,true,true)
            shadowAge=0
        }else shadowAge++
        if(setting.showsSky && s.skyOpen>.001)dome.advance(local,1.0,0)
        val reflect=s.seaMode==1 && mirror!=null
        if(reflect){
            if(!calm || mirrorAge>=1){drawMirror(mirror!!,s);mirrorAge=0} else mirrorAge++
        }else mirrorAge=Int.MAX_VALUE
        drawGeometry(output,s,reflect)
        if(!output.resolve())drawGeometry(output,s,reflect)
        if(Trace.isEnabled()){
            Trace.setCounter("mimi:scene:samples",output.sampleCount.toLong())
            Trace.setCounter("mimi:scene:alpha-runs",batch.runs.toLong())
        }
        finish(output,s)
        inkProbe()
        hits=s.hits.toList()
        dialArea=s.dialProjection
        rack=if(s.slots.isEmpty())null else RackFrame(view.vp,view.w,view.h,s.slots.toList())
    }
    /** The water reflects the world above y=0, seen from the real camera through a mirror.
     * Half resolution; the water shader perturbs and softens it per pixel. */
    private fun drawMirror(target:SurfaceBuffer,s:Stage){
        val batch=s.geometry
        val view=s.view
        target.begin()
        val bottom=scaled(crop.bottom)/2;val wide=target.w;val tall=scaled(crop.virtualHeight)/2
        glViewport(0,-bottom,wide,tall)
        Matrix.multiplyMM(mirrored,0,view.vp,0,flip,0)
        mirrorPort[0]=0;mirrorPort[1]=-bottom;mirrorPort[2]=wide;mirrorPort[3]=tall
        // The mirrored camera sees the dome from below the water: the same sky, reflected.
        dome.draw(s,mirrored,V(view.eye.x,-view.eye.y,view.eye.z),local,moment,mirrorPort,true)
        glEnable(GL_DEPTH_TEST)
        books.bind();lettering.bind()
        bindTex(3,shade.tex[1])
        build.use()
        with(build) {
            mat("vp",mirrored);mat("camera",view.view);mat("lightVP",lightSpace)
            f("time",s.time.toFloat());f("nocturne",moment.night.toFloat())
            f("power",s.power);f("fill",s.fill)
            vec("key",s.sun);rgb("tint",s.tint);vec("eye",V(view.eye.x,-view.eye.y,view.eye.z))
            rgb("fogTint",s.mist);pair("falloff",s.fogMin,s.fogMax)
            i("mirrorPass",1);i("seaMode",0)
        }
        roomLight(build)
        for(i in grid.indices)if(i!=6)grid[i].draw(build)
        glDepthMask(false)
        glEnable(GL_BLEND)
        glBlendFunc(GL_SRC_ALPHA,GL_ONE_MINUS_SRC_ALPHA)
        for(i in 0 until batch.runs)grid[batch.kinds[i]].draw(build,1,batch.starts[i],batch.sizes[i])
        glBlendFunc(GL_ONE,GL_ONE)
        grid[6].draw(build)
        glDisable(GL_BLEND)
        glDepthMask(true)
        glDisable(GL_DEPTH_TEST)
        build.i("mirrorPass",0)
        bindTex(7,target.tex[0])
        glGenerateMipmap(GL_TEXTURE_2D)
    }
    private fun drawGeometry(output:SurfaceBuffer,s:Stage,reflect:Boolean=false){
        val batch=s.geometry
        val view=s.view
        output.begin()
        val bottom=scaled(crop.bottom);val tall=scaled(crop.virtualHeight)
        glViewport(0,-bottom,output.w,tall)
        mainPort[0]=0;mainPort[1]=-bottom;mainPort[2]=output.w;mainPort[3]=tall
        dome.draw(s,view.vp,view.eye,local,moment,mainPort,false)
        glEnable(GL_DEPTH_TEST)
        books.bind();lettering.bind()
        bindTex(3,shade.tex[1])
        build.use()
        with(build) {
            mat("vp",view.vp);mat("camera",view.view);mat("lightVP",lightSpace)
            f("time",s.time.toFloat());f("nocturne",moment.night.toFloat())
            f("power",s.power);f("fill",s.fill)
            vec("key",s.sun);rgb("tint",s.tint);vec("eye",view.eye)
            rgb("fogTint",s.mist);pair("falloff",s.fogMin,s.fogMax)
            i("mirrorPass",0);i("seaMode",if(reflect)1 else 0)
            pair("mirrorSize",output.w.toFloat(),output.h.toFloat())
        }
        roomLight(build)
        if(reflect)bindTex(7,mirror!!.tex[0])
        for(i in grid.indices)if(i!=6)grid[i].draw(build)
        glDepthMask(false)
        glEnable(GL_BLEND)
        glBlendFunc(GL_SRC_ALPHA,GL_ONE_MINUS_SRC_ALPHA)
        for(i in 0 until batch.runs)grid[batch.kinds[i]].draw(build,1,batch.starts[i],batch.sizes[i])
        glBlendFunc(GL_ONE,GL_ONE)
        grid[6].draw(build)
        glDisable(GL_BLEND)
        glDepthMask(true)
        glDisable(GL_DEPTH_TEST)
        glBindVertexArray(0)
    }
    /** The sun or moon is the key light: its direction, colour and strength. The theme's own
     * day and night values set the base; the hour sets the angle and the warmth. */
    private fun applySky(s:Stage,m:SkyMoment){
        s.tint=blend(s.tint,m.keyColor,.90)
        s.power=(s.power*m.keyGain).toFloat()
        s.fill=(s.fill*m.fillGain).toFloat()
        if(setting.showsSky && s.skyOpen>0.0)s.mist=blend(s.mist,blend(m.horizon,m.nHorizon,m.night),.55*s.skyOpen)
    }
    private fun roomLight(p:Pipeline){
        p.f("direct",stage.directGain.toFloat())
        val tint=if(setting.view==SkyView.ELECTRONIC)nc(0xffeaff,0xc3c7ff).rgb() else moment.fillTint.rgb()
        glUniform3f(glGetUniformLocation(p.id,"skyFill"),tint[0],tint[1],tint[2])
        p.i("windowOn",if(setting.window)1 else 0)
        if(setting.window){
            p.vec("winC",setting.windowCentre);p.vec("winU",setting.windowAcross);p.vec("winV",setting.windowUp)
            p.pair("winGrid",16f,4f)
        }
    }
    private var inkFrame=0
    private var inkBuffer:java.nio.ByteBuffer?=null
    /** Every 20th frame, read the finished picture behind the header and footer text and publish a
     * brightness score: half the mean, half the 80th percentile, so a small bright sun counts. */
    private fun inkProbe(){
        if(inkFrame++%20!=0)return
        InkLight.header=band(InkLight.HEADER_TOP,InkLight.HEADER_BOTTOM)
        InkLight.footer=band(InkLight.FOOTER_TOP,InkLight.FOOTER_BOTTOM,footer=true)
    }
    private val inkHistogram=IntArray(64)
    private fun band(top:Float,bottom:Float,footer:Boolean=false):Float{
        val y0=(viewportH*(1f-bottom)).toInt().coerceIn(0,viewportH-1)
        val y1=(viewportH*(1f-top)).toInt().coerceIn(y0+1,viewportH)
        // Reuse the footer readback. A reflection at a far corner shouldn't set
        // the ink colour of a centred title, nor should the title change the tabs.
        val label=if(footer && stage.wide)glass.captionArea() else null
        val start=min(y0,label?.top?.toInt()?:y0).coerceAtLeast(0)
        val rows=max(y1,label?.bottom?.toInt()?:y1).coerceAtMost(viewportH)-start
        val need=viewportW*rows*4
        val buf=inkBuffer?.takeIf{it.capacity()>=need} ?: java.nio.ByteBuffer.allocateDirect(need).also{inkBuffer=it}
        buf.clear()
        glReadPixels(0,start,viewportW,rows,GL_RGBA,GL_UNSIGNED_BYTE,buf)
        if(footer) {
            InkLight.caption=if(label==null)-1f else score(buf,
                label.left.toInt().coerceAtLeast(0),label.right.toInt().coerceAtMost(viewportW),
                (label.top.toInt()-start).coerceAtLeast(0),(label.bottom.toInt()-start).coerceAtMost(rows))
        }
        return score(buf,0,viewportW,y0-start,y1-start)
    }
    private fun score(buf:java.nio.ByteBuffer,x0:Int,x1:Int,y0:Int,y1:Int):Float{
        inkHistogram.fill(0)
        var sum=0.0;var n=0
        for(y in y0 until y1 step 3)for(x in x0 until x1 step 3){
            val i=(y*viewportW+x)*4
            val r=buf.get(i).toInt() and 255;val g=buf.get(i+1).toInt() and 255;val b=buf.get(i+2).toInt() and 255
            val l=(r*54+g*183+b*19) shr 8
            sum+=l;n++;inkHistogram[l shr 2]++
        }
        if(n==0)return -1f
        var seen=0;var p80=63
        for(k in 0 until 64){seen+=inkHistogram[k];if(seen>=n*.8){p80=k;break}}
        return ((sum/n/255.0)*.5+(p80*4+2)/255.0*.5).toFloat()
    }
    private fun finish(output:SurfaceBuffer,s:Stage){
        val view=s.view
        glBindFramebuffer(GL_FRAMEBUFFER,0)
        glViewport(0,0,viewportW,viewportH)
        bindTex(4,output.tex[0])
        glGenerateMipmap(GL_TEXTURE_2D)
        bindTex(5,output.tex[1])
        grade.use()
        grade.i("edgeFilter",if(output.sampleCount>1)0 else 1)
        grade.pair("pixel",1f/output.w,1f/output.h)
        grade.f("grain",s.grainAmount)
        grade.f("exposure",if(setting.view==SkyView.ELECTRONIC)1f else moment.exposure.toFloat())
        grade.f("glassDp",glassDp)
        val optics=glass
        grade.rects("glassRect[0]",optics.rects)
        grade.pair("glassGap",optics.bottom,optics.top)
        grade.f("focusPoint",(view.aim-view.eye).length().toFloat())
        val limits=when(which){3->.34;5->.36;6->.22;else->.51}
        val lens=if(which<3)mix(.19,limits,s.focus)*(1.0-.92*s.overview) else mix(.06,limits,s.focus)
        grade.f("lens",(lens*(1.0-s.state.skyLook)).toFloat())
        glDrawArrays(GL_TRIANGLES,0,3)
    }
    /** The scene renders at 85% of the screen and the grade pass scales it up:
     * about 28% fewer shaded pixels, text on spines and signs stays legible. */
    private fun scaled(px:Int)=maxOf(1,(px*RENDER_SCALE).roundToInt())
}

private const val RENDER_SCALE=.85f
