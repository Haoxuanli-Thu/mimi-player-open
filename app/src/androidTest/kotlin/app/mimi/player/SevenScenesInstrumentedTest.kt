package app.mimi.player

import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.TextureView
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.mimi.player.field.scenes.*
import app.mimi.player.field.ui.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in, isolated and audio-free. Uses the QA manifest's empty Activity so that neither a
 * real catalogue nor a media session is opened. All Android input traverses the clipped view.
 */
@RunWith(AndroidJUnit4::class)
class SevenScenesInstrumentedTest {
    private val device = InstrumentationRegistry.getInstrumentation()

    private fun launch(block: (ComponentActivity) -> Unit) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("mimiScenes") == "true")
        assumeTrue(BuildConfig.BUILD_TYPE == "qa" && Build.HARDWARE in setOf("goldfish","ranchu"))
        assumeTrue(Process.myUid() >= 100000)
        val host = device.startActivitySync(Intent(device.targetContext, ComponentActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as ComponentActivity
        try { block(host) } finally { device.runOnMainSync { host.finish() } }
    }

    private fun eventually(label:String, condition:()->Boolean) {
        val deadline=SystemClock.uptimeMillis()+12000
        while (SystemClock.uptimeMillis()<deadline) {
            if(condition())return
            SystemClock.sleep(55)
        }
        fail("Timeout waiting for $label")
    }

    private fun set(host:ComponentActivity,scene:ShelfScene,catalog:FieldCatalog,block:(SceneCanvas,AtomicReference<SceneStatus>)->Unit) {
        val first=SceneStatus(0,0,if(scene.model<3)2 else 1)
        val status=AtomicReference(first)
        val failed=AtomicBoolean(false)
        val latched=AtomicBoolean(false)
        lateinit var view:SceneCanvas
        val index=Library(catalog)
        device.runOnMainSync {
            view=SceneCanvas(host,index,scene,first,IntArray(index.games.size),false,
                fetch={_,_->null},observe=status::set,failed={failed.set(true)},firstFrame={latched.set(true)})
            val height=(host.resources.displayMetrics.widthPixels*1.39).roundToInt()
            val root=FrameLayout(host)
            root.addView(view,ViewGroup.LayoutParams.MATCH_PARENT,height)
            host.setContentView(root)
            view.update(true,false)
        }
        try {
            eventually(scene.code+" first image"){
                assertFalse("renderer stopped on "+scene.code,failed.get())
                var ready=false
                device.runOnMainSync {
                    val texture=view.getChildAt(0) as TextureView
                    ready=latched.get() && texture.alpha>0 && texture.isAvailable
                }
                ready
            }
            block(view,status)
            assertFalse("renderer stopped on "+scene.code,failed.get())
        } finally {
            device.runOnMainSync {
                view.release()
                (view.parent as? ViewGroup)?.removeView(view)
            }
        }
    }

    @Test fun tinyCollectionsAndLongLibrariesDrawWithoutDuplicatingAnInvalidSelection()=launch { host->
        val sizes=listOf(1,2,3,4,5000)
        val albums=List(180) { i->
            FieldAlbum("w$i","作品 $i",List(sizes.getOrNull(i) ?: 1) { j->
                FieldItem("t$j",if(j%2==0)"同名曲" else "水面光影の向こうへ · 夜行列車の窓辺 (instrumental)",if(j==1) 7_200_000 else 140_000)
            })
        }
        val catalog=FieldCatalog.create(FieldLibrary.Soundtracks,albums)
        for(scene in ShelfScene.entries.drop(1))set(host,scene,catalog) { view,status->
            val trace=mutableSetOf<Long>()
            fun checkFrame(){
                device.runOnMainSync{
                    val tex=view.getChildAt(0) as TextureView
                    val image=checkNotNull(tex.getBitmap(48,64))
                    val colors=IntArray(48*64)
                    image.getPixels(colors,0,48,0,0,48,64)
                    image.recycle()
                    assertTrue(scene.code+" produced a flat surface",colors.distinct().size>100)
                    trace.add(checkNotNull(tex.surfaceTexture).timestamp)
                }
            }
            checkFrame()
            for((lane,size) in sizes.withIndex()){
                val old=view.painter.hits
                device.runOnMainSync{view.panel.select(lane,size-1)}
                eventually("new poses on "+scene.code) {
                    status.get().row==size-1 && status.get().lane==lane && view.painter.hits!==old
                }
                SystemClock.sleep(175)
                checkFrame()
                val slots=view.painter.hits.filter{!it.source && it.index>=0}
                assertTrue(scene.code+" index outside real collection",slots.all{it.index<size})
            }
            assertTrue(scene.code+" stopped advancing",trace.size>=3)
            device.runOnMainSync {
                view.update(true,true)
                view.panel.select(179,0)
                view.panel.showLevel(0)
            }
            eventually(scene.code+" overview"){status.get().level==0 && status.get().lane==179}
            SystemClock.sleep(1050)
            checkFrame()
        }
    }

    @Test fun twoFingersDialInBothDirectionsAndPinchWithoutStartingPlayback()=launch {host->
        val catalog=FieldCatalog.create(FieldLibrary.Soundtracks,listOf(FieldAlbum("a","A",
            List(114){FieldItem("t$it","标题 $it",1000)})))
        set(host,ShelfScene.Table,catalog){view,status->
            eventually("dial projection"){view.painter.dialArea!=null}
            fun pair(turn:Double,shrink:Boolean=false){
                val dial=checkNotNull(view.painter.dialArea)
                val start=SystemClock.uptimeMillis()
                val props=Array(2){i->MotionEvent.PointerProperties().apply{id=3+i;toolType=MotionEvent.TOOL_TYPE_FINGER}}
                fun send(mask:Int,n:Int,t:Double) {
                    val radius=if(shrink) .80-.69*t else .71
                    val coords=Array(n){i->
                        val a=i*PI+turn*t
                        MotionEvent.PointerCoords().apply{
                            x=(dial.x+radius*dial.rx*cos(a)).toFloat()
                            y=(dial.y+radius*dial.ry*sin(a)+view.panel.top).toFloat()
                            pressure=1f;size=1f
                        }
                    }
                    val time=SystemClock.uptimeMillis()
                    val e=MotionEvent.obtain(start,time,mask,n,props,coords,0,0,1f,1f,0,0,InputDevice.SOURCE_TOUCHSCREEN,0)
                    var consumed=false
                    device.runOnMainSync{consumed=view.dispatchTouchEvent(e)}
                    e.recycle()
                    assertTrue("motion not routed",consumed)
                }
                send(MotionEvent.ACTION_DOWN,1,0.0)
                send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),2,0.0)
                for(k in 1..21){
                    SystemClock.sleep(13)
                    send(MotionEvent.ACTION_MOVE,2,k/21.0)
                }
                send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),2,1.0)
                send(MotionEvent.ACTION_UP,1,1.0)
                SystemClock.sleep(800)
            }
            pair(2*PI/5)
            assertEquals(1,status.get().row)
            assertEquals(2,status.get().level)
            pair(-4*PI/5)
            assertEquals(113,status.get().row)
            pair(0.0,true)
            assertEquals(113,status.get().row)
            assertEquals(1,status.get().level)
        }
    }

    /** Two fingers moving together slide the lens over the scene and it stays there. */
    @Test fun holdingTheHarbourSkyOnlyTurnsTheLens()=launch {host->
        val catalog=FieldCatalog.create(FieldLibrary.Soundtracks,listOf(
            FieldAlbum("bay","海岸",listOf(FieldItem("t","夕凪",1000)))))
        set(host,ShelfScene.Tide,catalog){view,status->
            device.runOnMainSync{assertTrue(view.panel.retreat())}
            eventually("harbour"){view.painter.desired.focus==.0}
            SystemClock.sleep(700)
            val initial=status.get()
            for(release in listOf(MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL)){
                val start=SystemClock.uptimeMillis()
                fun send(action:Int){
                    val event=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,view.width*.51f,view.height*.16f,0)
                    device.runOnMainSync{view.dispatchTouchEvent(event)}
                    event.recycle()
                }
                send(MotionEvent.ACTION_DOWN)
                eventually("sky view"){view.painter.desired.skyLook>.99}
                assertEquals(initial,status.get())
                send(release)
                eventually("return to harbour"){view.painter.desired.skyLook==.0}
                assertEquals(initial,status.get())
            }
        }
    }

    @Test fun twoFingerDragSlidesTheViewInEveryTheme()=launch {host->
        val catalog=FieldCatalog.create(FieldLibrary.Soundtracks,List(6){g->FieldAlbum("w$g","作品 $g",
            List(12){FieldItem("t$it","标题 $it",1000)})})
        for(scene in ShelfScene.entries.drop(1)){
            if(scene==ShelfScene.Pixel)continue  // the pixel cabinet already pans inside its own zoom
            set(host,scene,catalog){view,status->
                device.runOnMainSync{view.panel.select(2,4)}
                eventually(scene.code+" near"){status.get().lane==2 && status.get().row==4}
                SystemClock.sleep(1400)
                fun anchor()=view.painter.hits.filter{!it.source && it.index>=0}.minByOrNull{it.z}
                val before=checkNotNull(anchor()){scene.code+" no hit"}
                val level=status.get().level
                val width=view.width.toFloat()
                val props=Array(2){i->MotionEvent.PointerProperties().apply{id=3+i;toolType=MotionEvent.TOOL_TYPE_FINGER}}
                val start=SystemClock.uptimeMillis()
                fun send(mask:Int,n:Int,t:Float){
                    val coords=Array(n){i->MotionEvent.PointerCoords().apply{
                        x=width*(.35f+.3f*i)+width*.22f*t
                        y=view.panel.top+view.height*.55f
                        pressure=1f;size=1f
                    }}
                    val e=MotionEvent.obtain(start,SystemClock.uptimeMillis(),mask,n,props,coords,0,0,1f,1f,0,0,InputDevice.SOURCE_TOUCHSCREEN,0)
                    device.runOnMainSync{view.dispatchTouchEvent(e)}
                    e.recycle()
                }
                send(MotionEvent.ACTION_DOWN,1,0f)
                send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),2,0f)
                for(k in 1..20){SystemClock.sleep(14);send(MotionEvent.ACTION_MOVE,2,k/20f)}
                send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),2,1f)
                send(MotionEvent.ACTION_UP,1,1f)
                // The lens eases after the fingers once per frame; give it time to settle.
                SystemClock.sleep(1500)
                val after=checkNotNull(view.painter.hits.firstOrNull{it.index==before.index && it.lane==before.lane && !it.source}){scene.code+" lost the box"}
                assertTrue(scene.code+" did not follow the fingers: ${before.x} -> ${after.x}",after.x-before.x>width*.05f)
                assertEquals(scene.code+" changed work",2,status.get().lane)
                assertEquals(scene.code+" changed track",4,status.get().row)
                // A parallel drag keeps the finger distance, so it must not zoom.
                assertEquals(scene.code+" zoomed while sliding",level,status.get().level)
            }
        }
    }
}
