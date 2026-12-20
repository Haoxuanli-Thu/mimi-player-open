package app.mimi.player.field.scenes

import android.os.SystemClock
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import kotlin.math.*

internal data class SceneStatus(
    val lane:Int, val row:Int, val level:Int,
    val previewLane:Int=-1, val previewRow:Int=-1, val collect:Boolean=false,
    val inTransit:Boolean=false,
)

private fun blendTime(x:Double):Double {
    val a=x.coerceIn(0.0,1.0)
    return a*a*a*(10.0+a*(-15.0+6.0*a))
}

/** All touch coordinates are in the same virtual viewport as the GL camera.
 * Only a confirmed single-pointer release can send a song identity to the host. */
internal class Panel(
    private val owner:SceneCanvas,
    start:SceneStatus,
    remembered:IntArray,
    dark:Boolean,
):View(owner.context) {
    private val lib=owner.library
    private val painter=owner.painter
    private var shot=SceneState(which=painter.which, lane=start.lane.toDouble(),
        phase=start.row.toDouble(), focus=1.0, dark=dark)
    private val recent=IntArray(lib.games.size){remembered[it].coerceIn(lib.games[it].tracks.indices)}
        .apply { this[start.lane]=start.row }
    private var running=false
    private var origin=0L
    private var length=0.0
    private var base=shot
    private var goal=shot
    private var tick0=0L
    private var speed=0.0
    private var gesture=0
    private var caught=false
    private var px=.0f
    private var py=.0f
    private var lastX=.0f
    private var down=shot
    private var wheel=0.0
    private var v:VelocityTracker?=null
    private val hand=resources.displayMetrics.density
    private val clock get()=SystemClock.uptimeMillis()
    private val selected get()=shot.lane.roundToInt().wrap(lib.games.size)
    private val game get()=lib.games[selected]
    private val current get()=shot.phase.roundToInt().wrap(game.tracks.size)
    private var lastAngle=0.0
    private fun angle(x:Float,y:Float)=atan2(x-width*.50,(y-height*(if(shot.which==2).564 else .535))*1.78)
    private var lastPulse=-1
    init{
        isClickable=true
        importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO
        painter.desired=shot
    }
    private var rear:RackSlot?=null
    private var holdOrigin:RackSlot?=null
    private var lifted:RackSlot?=null
    private val sound=SoundCue(painter.which)
    private var liftFrom=SceneState()
    private var liftStart=0L
    private var crossMs=0.0
    private var foldMs=0.0
    private var travelMs=0.0
    private var liftPrepared=false
    private var reverseFrom=.0
    private var selectedRack:RackSlot?=null
    private var onDeck:RackSlot?=null
    private var confirmed=false
    private var anchor:RackFrame?=null
    private var pressed=-1
    private var firstId=-1
    private var secondId=-1
    private var dial:DialGesture?=null
    private var pairX=.0
    private var pairY=.0
    private var pairSpan=.0
    /** Where the two fingers want the lens; the frame clock eases [shot] towards it. */
    private var pairGoal=shot
    private var pairEase=false
    /** Lens reach in metres when the stroke began: one fixed finger-to-ground scale per stroke. */
    private var pairReach=6.0
    private var zoomOn=false
    private var zoomAt=.0
    private var slideOn=false
    private var slideAtX=.0
    private var slideAtY=.0
    private var twoHandled=false
    private var pulseAt=-5000L
    private var ringOffset=0.0
    private var rimGrab=false
    private var contactWheel:DialArea?=null
    private var rimAngle=0.0
    private var rimTravel=0.0
    private fun bearing(a:DialArea,x:Float,y:Float):Double=atan2((y-a.y)/a.ry,(x-a.x)/a.rx)
    private fun grabRim(x:Float,y:Float){
        rimGrab=false
        val a=painter.dialArea?:return
        if(shot.which!=0 || shot.focus<.92 || shot.open>.1)return
        val u=(x-a.x)/a.rx;val v=(y-a.y)/a.ry
        // A mouse can hook a hole from the lower arc. Cases take priority on the far edge.
        if(hypot(u,v) !in .841..1.10 || v<-.12 || fingerOverCase>=0)return
        rimGrab=true
        contactWheel=a
        rimAngle=bearing(a,x,y)
        rimTravel=0.0
    }
    private fun turnRim(x:Float,y:Float){
        val a=contactWheel?:return
        val here=bearing(a,x,y)
        val diff=atan2(sin(here-rimAngle),cos(here-rimAngle))
        rimAngle=here
        if(hypot((x-a.x)/a.rx,(y-a.y)/a.ry)<.26)return
        rimTravel+=diff.coerceIn(-.45,.45)
        ringOffset=rimTravel
        shot=down.copy(phase=down.phase+rimTravel*5.0/TAU)
    }
    private var rebound=0.0
    private var reboundTime=-5000L
    private var keyDrum=shot.keyScroll
    private var drumStart=0.0
    private var keyColumn=0
    private var keyPitch=Pair(1.0,1.0)
    private var pressedGame=-1
    private var fingerOverCase=-1
    private val previews=IntArray(lib.games.size){-1}
    private var moveStep=0
    private val far get()=shot.focus<(if(shot.which==5)PixelMotion.NEAR else .40)
    private val revealed get()=shot.open>.33
    // An empty patch of sky above the harbour is a momentary view, never a selection.
    private var skyLook=.0
    private fun onSky()=shot.which==6 && shot.focus<.02 && pressedGame<0 &&
        py>height*.10f && py<height*.285f && fingerOverCase<0
    private val hold=Runnable{
        if(gesture!=1 || caught || twoHandled)return@Runnable
        if(onSky()){
            gesture=LOOK_AT_SKY
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }else if(rear!=null){
            gesture=17
            highlight(rear!!)
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }else if(fingerOverCase>=0 && !far){
            gesture=20
            pressed=fingerOverCase
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }
    private fun highlight(s:RackSlot){
        rear=s
        shot=shot.copy(inspected=s.song,inspectGame=s.game)
    }
    private fun clearMark(erase:Boolean=false) {
        if(erase) selectedRack?.let{previews[it.game]=-1}
        selectedRack=null
        shot=shot.copy(inspected=-1,inspectGame=-1)
    }
    private fun mark(s:RackSlot){
        selectedRack=s
        previews[s.game]=s.song
        shot=shot.copy(inspected=s.song,inspectGame=s.game)
    }
    private fun restoreMark(){
        if(shot.which>=3||shot.focus>.08||selectedRack!=null)return
        val index=previews[selected]
        if(index>=0)painter.rack?.lookup(selected,index)?.let{mark(it)}
    }
    private fun pulse(){
        pulseAt=clock
    }
    private fun returnRing(){
        // The independently sprung collar returns one detent. Its five repeated stations
        // allow doing this without rewinding the record holders or mechanically winding up.
        val step=TAU/5
        rebound=ringOffset%step
        if(abs(rebound)<.095 && abs(ringOffset)>.2) rebound+=sign(ringOffset)*step
        ringOffset=0.0
        reboundTime=clock
    }
    private fun collar():Double{
        if(gesture==24 || ((gesture==7||gesture==19) && dial?.mode==DialGesture.Mode.TURN))return ringOffset
        val t=(clock-reboundTime)/1000.0
        return if(t>.68)0.0 else rebound*exp(-9.6*t)*(cos(6.9*t)+1.0*sin(6.9*t))
    }
    private fun renderExtras():SceneState {
        val pulse=(1.0-(clock-pulseAt)/980.0).coerceIn(0.0,1.0)
        return shot.copy(dial=collar(),pulse=pulse,pressed=pressed,keyScroll=keyDrum,skyLook=blendTime(skyLook))
    }
    private fun take(s:RackSlot){
        liftPrepared=false
        clearMark(true)
        previews[s.game]=-1
        val different=s.game!=selected
        if(different)rememberSong()
        val shift=(s.game-selected+lib.games.size/2).wrap(lib.games.size)-lib.games.size/2
        val to=shot.lane.roundToInt()+shift
        if(shot.which==1){
            // Keep the actual x, depth, and inspection lift under the finger.
            base=shot.copy(inspected=-1,inspectGame=-1,carry=null)
            liftFrom=base.copy(lane=to.toDouble(),phase=s.song.toDouble(),focus=1.0,open=.0,seek=.0)
            lifted=s
            liftStart=clock
            reverseFrom=.0
            length=.0
            travelMs=1280.0+min(430.0,abs(s.row)*11.0+abs(shift)*48.0)
            advanceLift()
            return
        }
        liftFrom=shot.copy(lane=to.toDouble(),phase=if(different).0 else current.toDouble(),focus=min(.0,shot.focus),
            inspected=-1,inspectGame=-1,carry=null)
        lifted=s.copy(p=s.p.copy(x=0.0))
        liftStart=clock
        length=.0
        base=shot.copy(inspected=-1,inspectGame=-1,carry=null)
        crossMs=if(different)min(910.0,290.0+abs(shift)*126.0) else .0
        foldMs=if(shot.focus>.2)940.0 else .0
        travelMs=(1150.0+min(980.0,abs(s.row)*21.0))
        if(s.row==0 && shot.focus>=-.03)travelMs=.0
        advanceLift()
    }
    private fun advanceLift(){
        var s=lifted?:return
        if(shot.which==1){
            val elapsed=(clock-liftStart).toDouble()
            val t=if(reverseFrom>.0) reverseFrom-elapsed/690.0 else elapsed/travelMs
            if(reverseFrom>.0 && t<=.0){
                shot=base
                lifted=null
                reverseFrom=.0
            }else{
                shot=gardenFrame(base,liftFrom,s,t)
                if(t>=1.0){lifted=null;rememberSong()}
            }
            return
        }
        val age=(clock-liftStart).toDouble()-foldMs
        if(age<.0){
            val k=blendTime(1.0+age/foldMs)
            shot=base.copy(focus=mix(base.focus,.0,k),inspected=s.song,inspectGame=s.game)
            return
        }
        if(age<crossMs){
            val t=blendTime(age/crossMs)
            val g=mix(base.lane,liftFrom.lane,t)
            val a=g.roundToInt().wrap(lib.games.size)
            shot=base.copy(lane=g,focus=liftFrom.focus,inspected=s.song,inspectGame=s.game,phase=if(a==s.game).0 else if(a==base.lane.roundToInt().wrap(lib.games.size))base.phase else recent[a].toDouble())
            return
        }
        if(!liftPrepared){
            liftPrepared=true
            // The rack is now folded back under the lens. Use the displayed position, not a
            // stale slot from the turntable before the flight.
            if(crossMs>0.0 || foldMs>0.0){
                painter.rack?.lookup(s.game,s.song)?.let{
                    s=it.copy(p=it.p.copy(x=.0))
                    lifted=s
                }
            }
        }
        val t=if(travelMs<=.1)1.0 else ((age-crossMs)/travelMs).coerceIn(.0,1.0)
        if(t<1.0){
            shot=liftFrom.copy(focus=mix(liftFrom.focus,.0,smooth(.14,.84,t)),
                phase=if(t<.555)liftFrom.phase else s.song.toDouble(),
                carry=if(s.row==0)null else Carry(s,t))
        }else{
            shot=liftFrom.copy(focus=.0,phase=s.song.toDouble(),carry=null)
            lifted=null
            rememberSong()
            level(1)
        }
    }
    private fun interruptLift(){
        val ref=lifted?:return
        lifted=null
        if(shot.which==1){
            shot=base
            length=.0
            reverseFrom=.0
            return
        }
        shot=liftFrom.copy(phase=ref.song.toDouble(),focus=.0,open=.0,carry=null)
        length=.0;rememberSong()
    }
    private fun reverseGarden(){
        if(reverseFrom>.0)return
        reverseFrom=shot.carry?.t?:.0
        if(reverseFrom<=.0)interruptLift() else liftStart=clock
    }
    private fun applyPose(s:SceneState){
        lifted=null
        removeCallbacks(hold)
        selectedRack=null;onDeck=null;pressed=-1
        keyDrum=PixelMotion.row(s.phase)
        dial=null;ringOffset=.0;rebound=.0;pulseAt=-5000L
        skyLook=.0
        shot=s;goal=s;base=s
        rememberSong()
        length=.0;gesture=0
        publish()
    }

    private var last:SceneStatus?=null
    private fun publish(){
        painter.desired=renderExtras()
        sound.frame(selected,shot.lane,current,shot.focus,shot.open,lifted!=null)
        val flight=lifted
        val cell=if(flight==null)selectedRack else null
        val preview=when {
            flight!=null && shot.which==1 -> SceneStatus(flight.game,flight.song,2,inTransit=true)
            gesture==20 && pressed>=0 -> SceneStatus(selected,current,levelIndex,selected,pressed)
            (gesture==17 || gesture==1 && shot.which!=1) && rear!=null -> SceneStatus(selected,current,levelIndex,rear!!.game,rear!!.song)
            cell!=null -> SceneStatus(selected,current,levelIndex,cell.game,cell.song,true)
            else -> SceneStatus(selected,current,levelIndex)
        }
        if(preview!=last){
            last=preview
            owner.observe(preview)
        }
        owner.requestRender()
    }

    private val levelIndex get()=(shot.focus+shot.open).roundToInt()+if(shot.which<3)1 else 0
    private val frames=Choreographer.getInstance()
    private val timer=object:Choreographer.FrameCallback{
        private var lastFrame=0L
        override fun doFrame(frameTimeNanos:Long){
            if(!running)return
            val now=clock
            val busy=gesture!=0 || skyLook>.0 || lifted!=null || length>.0 || now-reboundTime<690L ||
                now-pulseAt<1000L || shot.which==5 && abs(PixelMotion.row(shot.phase)-keyDrum)>.001
            // At rest only ambient motion (water, sky, flags) remains: 30 fps is enough
            // and keeps the phone cool. All input and springs bypass the idle gate
            // immediately, including the first move.
            painter.calm=!busy
            if(!busy && frameTimeNanos-lastFrame<32_000_000L){
                frames.postFrameCallback(this)
                return
            }
            // Vsync-to-vsync, not the millisecond clock: a steady step for the finger ease.
            val step=if(lastFrame==0L)1/120.0 else ((frameTimeNanos-lastFrame)/1e9).coerceIn(.001,.05)
            lastFrame=frameTimeNanos
            val dt=min((now-tick0)/1000.0,.15)
            tick0=now
            if(gesture==LOOK_AT_SKY)skyLook=min(1.0,skyLook+dt/1.18)
            else if(skyLook>.0)skyLook=max(.0,skyLook-dt/.84)
            if(lifted!=null)advanceLift() else if(length>0){
                val progress=((now-origin)/length).coerceIn(.0,1.0)
                val t=if(speed>.0)1.0-(1.0-progress).pow(2.56) else blendTime(progress)
                val entering=base.lane!=goal.lane && goal.focus>base.focus
                val next=replaceLane(mix(base.lane,goal.lane,if(entering)smooth(.0,.69,t) else t))
                val approach=if(entering)smooth(.52,1.0,t) else t
                shot=next.copy(
                    focus=mix(base.focus,goal.focus,approach),
                    phase=if(base.lane==goal.lane)mix(base.phase,goal.phase,t) else next.phase,
                    open=mix(base.open,goal.open,t),
                    pixelZoom=mix(base.pixelZoom,goal.pixelZoom,t),
                    pixelPanX=mix(base.pixelPanX,goal.pixelPanX,t),
                    pixelPanY=mix(base.pixelPanY,goal.pixelPanY,t),
                    pixelRowOffset=mix(base.pixelRowOffset,goal.pixelRowOffset,t),
                    panX=mix(base.panX,goal.panX,t),panY=mix(base.panY,goal.panY,t),
                    seek=mix(base.seek,goal.seek,t))
                if(progress>=1.0){
                    shot=goal;length=.0;rememberSong()
                    if(shot.which==5 && shot.pixelRowOffset!=.0)shot=shot.copy(pixelRowOffset=.0)
                    if(base.lane!=goal.lane)restoreMark()
                }
            }else if(gesture==12){
                shot=shot.copy(seek=(shot.seek+dt*5.2).coerceAtMost(.42))
            }else if(pairEase && (gesture==7 || gesture==19)){
                // Touch samples land unevenly between frames; the lens follows them once per frame.
                val k=1.0-exp(-step*PAIR_EASE)
                val g=pairGoal
                shot=shot.copy(focus=toward(shot.focus,g.focus,k),open=toward(shot.open,g.open,k),
                    panX=toward(shot.panX,g.panX,k),panY=toward(shot.panY,g.panY,k))
            }
            if(shot.which==5 && gesture!=21){
                val target=PixelMotion.row(shot.phase)
                val diff=target-keyDrum
                keyDrum=if(abs(diff)>.0 && abs(diff)<.001 || abs(diff)>4.0)target else keyDrum+diff*(1-exp(-dt*16.0))
            }
            if((gesture in 2..7 || gesture==21 || gesture==24) && lastPulse!=current){
                if(shot.which==4 && gesture==2)pulse()
                if(lastPulse>=0 && gesture!=3)performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                lastPulse=current
            }
            publish()
            if(running)frames.postFrameCallback(this)
        }
    }
    fun wake(){if(!running){running=true;tick0=clock;frames.postFrameCallback(timer)}}
    fun stop(){
        running=false
        skyLook=.0
        frames.removeFrameCallback(timer)
        removeCallbacks(hold)
        v?.recycle();v=null
        if(gesture!=0 && gesture!=25){
            if(gesture==24 || gesture==7 || gesture==19)returnRing()
            dial=null;pairEase=false;pressed=-1;gesture=0;twoHandled=false;rear=null
            selectedRack=onDeck
            shot=down
        }
        if(gesture==25)gesture=0
        if(shot.which==1 && lifted!=null)interruptLift()
    }
    private fun rememberSong(){recent[selected]=current}
    private fun toward(a:Double,b:Double,k:Double)=if(abs(b-a)<1e-5)b else a+(b-a)*k
    private fun replaceLane(to:Double):SceneState{
        val idx=to.roundToInt().wrap(lib.games.size)
        return if(idx==selected)shot.copy(lane=to)
        else shot.copy(lane=to,phase=recent[idx].toDouble(),open=.0)
    }
    private fun moveTo(dest:SceneState,duration:Int,fling:Boolean=false){
        base=shot;goal=dest
        speed=if(fling)1.0 else .0
        length=duration.toDouble();origin=clock
    }
    fun select(g:Int,i:Int,closeUp:Boolean=true){
        val lane=g.coerceIn(lib.games.indices)
        val row=i.coerceIn(lib.games[lane].tracks.indices)
        clearMark(true)
        rememberSong()
        applyPose(shot.copy(lane=lane.toDouble(),phase=row.toDouble(),focus=if(closeUp)1.0 else min(1.0,shot.focus),
            open=.0,seek=.0,carry=null,pressed=-1,pixelZoom=1.0,pixelPanX=.0,pixelPanY=.0,pixelRowOffset=.0,panX=.0,panY=.0))
    }
    fun setDark(dark:Boolean){
        if(shot.dark==dark)return
        shot=shot.copy(dark=dark)
        goal=goal.copy(dark=dark);base=base.copy(dark=dark)
        down=down.copy(dark=dark);liftFrom=liftFrom.copy(dark=dark)
        painter.desired=renderExtras()
    }
    fun showLevel(i:Int){
        interruptLift()
        val to=i-if(shot.which<3)1 else 0
        val slot=selectedRack
        if(to==1 && slot!=null)collect() else level(to)
    }
    fun collect(){
        val cell=selectedRack?:return
        take(painter.rack?.lookup(cell.game,cell.song)?:cell)
    }
    fun retreat():Boolean{
        when{
            lifted!=null && shot.which==1->reverseGarden()
            lifted!=null->interruptLift()
            selectedRack!=null->clearMark(true)
            abs(shot.panX)+abs(shot.panY)>.002->moveTo(shot.copy(panX=.0,panY=.0),320)
            shot.which==5 && shot.pixelZoom>1.0->level(1)
            shot.open>.01->level(1)
            shot.focus>.02->level(0)
            shot.focus<-.02->level(0)
            else->return false
        }
        return true
    }
    private fun level(step:Int){
        clearMark()
        if(shot.which==4)pulse()
        val to=step.coerceIn(if(shot.which<3)-1 else 0,2)
        val f=to.coerceAtMost(1).toDouble()
        val o=if(to==2)1.0 else .0
        val meters=abs(shot.focus-f)
        val ms=if(meters>.11) min(2220.0,390+meters*(if(shot.which==6)1780 else 1310)) else 1090.0*abs(shot.open-o)
        moveTo(shot.copy(focus=f,open=o,seek=.0,phase=round(shot.phase),lane=round(shot.lane),
            pixelZoom=1.0,pixelPanX=.0,pixelPanY=.0,pixelRowOffset=.0),ms.coerceAtLeast(230.0).toInt())
    }
    private fun nearest(x:Float,y:Float,allowGame:Boolean):Touch?{
        var best:Touch?=null;var score=Double.POSITIVE_INFINITY
        val hits=painter.hits
        for(q in hits){
            if(q.index<0 || (q.source&&!allowGame) || q.lane!=selected)continue
            val z=q.depthAt(x,y)
            if(z<score){score=z;best=q}
        }
        if(best!=null)return best
        for(q in hits){
            if(q.quad!=null || q.index<0 || (q.source&&!allowGame) || q.lane!=selected)continue
            val radius=max(19*hand,q.r)
            val distance=hypot(q.x-x,q.y-y)
            if(distance>radius*1.13f)continue
            val penalty=(distance/radius).toDouble()+.004*q.z
            if(penalty<score){score=penalty;best=q}
        }
        return best
    }
    private fun onRim(x:Float,y:Float,anywhere:Boolean=false):Int?{
        val q=painter.hits.filter{it.index<0}.minByOrNull{hypot(x-it.x,(y-it.y)*.62f)}?:return null
        return if(anywhere||hypot(q.x-x,q.y-y)<hand*16f)-q.index-1 else null
    }
    private fun changeGame(index:Int,focus:Double=shot.focus){
        if(index==selected){if(far)level(1);return}
        rememberSong()
        clearMark()
        val n=lib.games.size
        val diff=(index-selected+n/2).wrap(n)-n/2
        val next=shot.lane.roundToInt()+diff
        val duration=if(focus>shot.focus)min(1470,1030+abs(diff)*88) else min(1080,510+abs(diff)*125)
        // Like a one-finger lane drag, a new work brings the lens back to its own shelf.
        moveTo(replaceLane(next.toDouble()).copy(focus=focus,open=.0,inspected=-1,inspectGame=-1,panX=.0,panY=.0),duration)
    }
    private fun chooseCase(index:Int){
        if(index !in game.tracks.indices || far || twoHandled || caught)return
        owner.activate(selected,index)
        val n=game.tracks.size
        val diff=(index-current+n/2).wrap(n)-n/2
        val aim=round(shot.phase)+diff
        pulse()
        if(diff==0){
            if(shot.which!=5)level(if(revealed)1 else 2)
        }else{
            val ms=when(shot.which){
                4->340
                5->380
                else->(310+abs(diff)*142).coerceAtMost(825)
            }
            // The key bank remains available for changing tracks during playback.
            moveTo(shot.copy(phase=aim,focus=if(shot.which==5)shot.focus else 1.0,
                open=if(shot.which==5).0 else 1.0,seek=.0),ms)
        }
    }
    private fun press(x:Float,y:Float){
        if(caught || twoHandled)return
        val s=rear
        if(s!=null){
            val hit=anchor?.find(x,y)
            if(hit==null || hit.game!=s.game || hit.song!=s.song){
                shot=down
                return
            }
            if(shot.which==1 || confirmed)take(painter.rack?.lookup(s.game,s.song)?:s) else mark(s)
            return
        }
        val item=nearest(x,y,far || shot.which==3)
        if(pressedGame>=0){
            if(item?.source!=true || item.index!=pressedGame)return
            clearMark(true)
            when {
                shot.which==3 && pressedGame==selected->owner.inspectWork(selected)
                shot.which==3->changeGame(pressedGame)
                else->changeGame(pressedGame,1.0)
            }
            return
        }
        if(selectedRack!=null){clearMark(true);return}
        if(far){
            if(shot.which==5 || item?.source==true && item.quad!=null)return
            if(item?.source==true && item.index!=selected)changeGame(item.index,0.0)
            else if(shot.focus<-.28)level(0)
            else if(item!=null || shot.which>=3){
                if(item!=null&&!item.source&&item.index!=current){
                    shot=shot.copy(phase=item.index.toDouble())
                    rememberSong()
                }
                level(1)
            }
        }else if(fingerOverCase>=0 && item?.index==fingerOverCase && !item.source)chooseCase(fingerOverCase)
        else if(revealed)level(1)
    }
    private fun endDrag(to:Double){
        val d=abs(to-shot.phase)
        moveTo(shot.copy(phase=to,seek=.0,open=.0),min(680,218+(d*105).roundToInt()),true)
    }
    private fun grip(e:MotionEvent,canTurn:Boolean){
        val a=painter.dialArea?:DialArea(width*.5,height*.56,width*.45,width*.27)
        dial=DialGesture(a.x,a.y,a.rx,a.ry).also{
            it.begin(e.getX(0).toDouble(),e.getY(0).toDouble(),e.getX(1).toDouble(),e.getY(1).toDouble(),canTurn)
        }
        firstId=e.getPointerId(0);secondId=e.getPointerId(1)
        pairX=(e.getX(0)+e.getX(1))/(2.0*width)-.5
        pairY=(e.getY(0)+e.getY(1))/(2.0*height)-.5
        pairSpan=.0
        zoomOn=false;zoomAt=.0;slideOn=false;slideAtX=.0;slideAtY=.0
    }
    /** A second finger put back down after one lifted carries on from where the lens is heading. */
    private fun regrip(e:MotionEvent){
        grip(e,false)
        down=pairGoal
        gesture=7
    }
    private fun startPair(e:MotionEvent){
        grip(e,shot.which==0 && shot.focus>.90 && !revealed && painter.dialArea!=null)
        pairEase=false
        pairReach=painter.reach.takeIf{it.isFinite() && it>.05}?:6.0
        removeCallbacks(hold)
        rear=null;pressed=-1;pressedGame=-1;fingerOverCase=-1
        clearMark()
        // Cancel any provisional action from the first finger.
        shot=down.copy(inspected=-1,inspectGame=-1)
        if(shot.which==5)keyDrum=drumStart
        gesture=7;twoHandled=true;ringOffset=.0;rebound=.0
        down=shot;pairGoal=shot
    }
    private fun pairMove(e:MotionEvent){
        val a=e.findPointerIndex(firstId);val b=e.findPointerIndex(secondId)
        if(a<0||b<0)return
        val d=dial?:return
        val k=d.update(e.getX(a).toDouble(),e.getY(a).toDouble(),e.getX(b).toDouble(),e.getY(b).toDouble())
        when(k){
            DialGesture.Mode.TURN->{
                ringOffset=d.turn
                shot=down.copy(phase=down.phase+d.turn*5.0/TAU,open=.0)
            }
            DialGesture.Mode.PINCH->{
                if(shot.which==5){
                    val x=(e.getX(a)+e.getX(b))/(2.0*width)-.5
                    val y=(e.getY(a)+e.getY(b))/(2.0*height)-.5
                    shot=PixelMotion.pinch(shot,(d.span-pairSpan)/min(width,height),pairX,pairY,x,y)
                    pairSpan=d.span;pairX=x;pairY=y
                    return
                }
                // Spreading zooms; moving both fingers together slides the view over the scene.
                // Each intent waits for its own slop and clear share of the motion, then starts
                // from zero there: a parallel drag never breathes the zoom, a spread never slides.
                val x=(e.getX(a)+e.getX(b))/(2.0*width)-.5
                val y=(e.getY(a)+e.getY(b))/(2.0*height)-.5
                val tx=(x-pairX)*width;val ty=(y-pairY)*height
                val travel=hypot(tx,ty)
                if(!zoomOn && abs(d.span)>ZOOM_SLOP*min(width,height) && abs(d.span)>ZOOM_SHARE*travel){zoomOn=true;zoomAt=d.span}
                if(!slideOn && travel>SLIDE_SLOP*min(width,height) && travel>SLIDE_SHARE*abs(d.span)){slideOn=true;slideAtX=tx;slideAtY=ty}
                val z=down.focus+down.open+if(zoomOn)(d.span-zoomAt)/(.61*min(width,height)) else .0
                val f=z.coerceIn(if(shot.which<3)-1.0 else .0,1.0)
                // Ground metres at the reach the stroke began with: zooming never drags the slide.
                val sx=if(slideOn)(tx-slideAtX)/width*PAN_ACROSS*pairReach else .0
                val sy=if(slideOn)(ty-slideAtY)/height*PAN_ALONG*pairReach else .0
                val limit=PAN_LIMIT*pairReach
                pairGoal=down.copy(focus=f,open=if(down.open>.0)(z-1.0).coerceIn(.0,1.0) else .0,
                    panX=(down.panX-sx).coerceIn(min(-limit,down.panX),max(limit,down.panX)),
                    panY=(down.panY+sy).coerceIn(min(-limit,down.panY),max(limit,down.panY)))
                pairEase=true
            }
            DialGesture.Mode.PENDING->Unit
        }
    }
    private fun finishPair(cancelled:Boolean){
        val pending=dial?:return
        // A re-gripped pinch that is still inside its slop finishes as the pinch it was.
        val k=if(pairEase)DialGesture.Mode.PINCH else pending.mode
        val zoomed=zoomOn
        dial=null;pairEase=false
        if(cancelled){returnRing();moveTo(down,180,true);return}
        if(shot.which==5){
            // Leave the lens exactly where the fingers stopped. A pinch can
            // also brake a horizontal fling halfway between two machines.
            settlePixel()
            return
        }
        when(k){
            DialGesture.Mode.TURN->{
                returnRing()
                endDrag(round(shot.phase))
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            DialGesture.Mode.PINCH->{
                val g=pairGoal
                val z=g.focus+g.open
                if(zoomed || abs(z-round(z))>.01 || shot.lane!=round(shot.lane) || shot.phase!=round(shot.phase)){
                    level(z.roundToInt())
                    // level() copies the frame on screen; the slide still ends where the fingers left it.
                    goal=goal.copy(panX=g.panX,panY=g.panY)
                }else moveTo(shot.copy(focus=g.focus,open=g.open,panX=g.panX,panY=g.panY),PAIR_SETTLE,true)
            }
            DialGesture.Mode.PENDING->{
                if(abs(shot.phase-round(shot.phase))>.001)endDrag(round(shot.phase))
            }
        }
    }
    private fun settlePixel(){
        val lane=shot.lane.roundToInt().toDouble()
        val target=replaceLane(lane)
        val offset=if(abs(shot.pixelRowOffset)>.0001)
            round((shot.pixelRowOffset+lane-shot.lane)/3.0)*3 else .0
        if(shot.phase!=round(shot.phase) || lane!=shot.lane || shot.pixelRowOffset!=.0)
            moveTo(target.copy(phase=round(target.phase),pixelRowOffset=offset),190,true)
        else rememberSong()
    }
    private fun resolveDrag(dx:Float,dy:Float,w:Float,h:Float):Int{
        val vertical=abs(dy)>abs(dx)*1.08f
        removeCallbacks(hold)
        pressed=-1
        val mode=when{
            rimGrab -> 24
            down.which==5 && down.focus<PixelMotion.NEAR ->if(vertical)22 else 4
            down.which==5 -> if(vertical)21 else 2
            vertical && down.which==2 && down.open<.1 && down.focus>.91 &&
                abs(px-w*.5f)>.155*w && py/h in .34f.. .72f->13
            vertical && rear!=null->17
            vertical && down.which<3 && abs(down.focus)<.04 && abs(px-w*.5f)<.22*w &&
                 py/h in .20f.. .66f->16
            vertical->3
            down.which==3 && pressedGame<0 && (fingerOverCase>=0 || (down.focus>.65 && px/w in .28f.. .72f && py/h in .21f.. .738f))->2
            down.which==3->4
            down.focus<=.33->4
            else->2
        }
        if(mode!=17){
            rear=null
            clearMark()
        }
        if(mode==4 || mode==22)rememberSong()
        return mode
    }
    private fun updateHeld(dy:Float){
        val start=holdOrigin?:return
        val step=-dy/(hand*25)
        // One frozen set of slots for the complete stroke. Never pick against moving art.
        if(abs(step-moveStep)<.62f)return
        moveStep=step.roundToInt()
        val chosen=anchor?.neighbor(start,moveStep)?:return
        if(chosen.song!=rear?.song){
            highlight(chosen)
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }
    override fun performClick():Boolean { super.performClick(); return true }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){
        super.onSizeChanged(w,h,oldw,oldh)
        if(oldw==0 || oldh==0 || (w>h)==(oldw>oldh) || gesture==0)return
        // Never commit a tap, pickup or fling computed in the previous projection.
        removeCallbacks(hold)
        v?.recycle();v=null
        if(gesture==24 || gesture==7 || gesture==19)returnRing()
        dial=null;pairEase=false;pressed=-1;twoHandled=false;rear=null
        if(gesture!=25 && gesture!=LOOK_AT_SKY && lifted==null) {
            selectedRack=onDeck
            shot=down;goal=shot;base=shot;length=.0
        }
        gesture=0
        publish()
    }
    override fun onTouchEvent(event:MotionEvent):Boolean{
        if(!running || width<=0 || height<=0)return false
        val x=event.x;val y=event.y
        val w=width.toFloat();val h=height.toFloat()
        // Slide and fling in the same physical units after a rotation.
        val strideWidth=min(w,h*1.05f)
        val d=hand
        when(event.actionMasked) {
            MotionEvent.ACTION_DOWN->{
                if(skyLook>.0){gesture=25;return true}
                parent?.requestDisallowInterceptTouchEvent(true)
                val flight=lifted!=null
                if(flight && shot.which==1){
                    reverseGarden()
                    gesture=25
                    return true
                }
                if(flight)interruptLift()
                rear=null;holdOrigin=null;anchor=null
                removeCallbacks(hold)
                px=x;py=y;lastX=x;lastPulse=-1
                v?.recycle();v=VelocityTracker.obtain();v?.addMovement(event)
                caught=flight || length>0.0 && (speed>0.0 || abs(shot.lane-goal.lane)>.08 ||
                    abs(shot.phase-goal.phase)>.14 || abs(shot.focus-goal.focus)>.09) ||
                    shot.which==5 && abs(keyDrum-PixelMotion.row(shot.phase))>.12
                length=.0
                down=shot
                rimGrab=false;contactWheel=null
                twoHandled=false;dial=null;pairEase=false;moveStep=0
                confirmed=false;fingerOverCase=-1;pressedGame=-1
                onDeck=selectedRack
                gesture=1
                val item=nearest(x,y,far || shot.which==3)
                if(item?.source==true && (item.quad!=null || shot.which==3 || shot.which==6))
                    pressedGame=item.index
                val visibleRear=shot.which==2&&shot.focus>.87&&shot.open<.08&&py<height*.33f
                if(shot.which<3 && pressedGame<0 && !caught && (shot.focus<.046||visibleRear)&&abs(shot.lane-round(shot.lane))<.079){
                    anchor=painter.rack
                    val hit=anchor?.find(x,y)
                    if(hit!=null){
                        confirmed=hit.game==selectedRack?.game&&hit.song==selectedRack?.song
                        holdOrigin=hit
                        highlight(hit)
                    }
                }
                if(item!=null && !item.source && pressedGame<0)fingerOverCase=item.index
                grabRim(x,y)
                if(shot.which==5){
                    drumStart=keyDrum
                    keyColumn=PixelMotion.column(shot.phase)
                    keyPitch=KeyCarousel.projectedPitch(item,w*shot.pixelZoom)
                    if(!far && !caught)pressed=fingerOverCase
                }
                if(shot.which==4&&!far && fingerOverCase>=0){pressed=fingerOverCase;pulse()}
                lastAngle=angle(x,y)
                if(shot.which==2 && down.focus>.9&&down.open<.18&&rear==null){
                    val notch=onRim(x,y)
                    if(notch!=null){gesture=12;wheel=notch.toDouble();shot=shot.copy(phase=wheel,open=.0)}
                }
                if(rear!=null||fingerOverCase>=0||onSky())postDelayed(hold,380L)
                publish()
            }
            MotionEvent.ACTION_POINTER_DOWN->if(event.pointerCount==2&&!twoHandled && gesture!=25 && gesture!=LOOK_AT_SKY){
                startPair(event)
                publish()
            }else if(event.pointerCount==2 && gesture==19 && pairEase)regrip(event)
            MotionEvent.ACTION_POINTER_UP->{
                // The lifting finger's last sample skids as its contact shrinks: keep the
                // goal from the last move and let the lens finish easing towards it.
                val id=event.getPointerId(event.actionIndex)
                if(gesture==7 && (id==firstId||id==secondId))gesture=19
            }
            MotionEvent.ACTION_MOVE->{
                v?.addMovement(event)
                val dx=x-px;val dy=y-py
                if(gesture==7 && event.pointerCount>=2){
                    pairMove(event)
                }else if(!twoHandled){
                    if((gesture==1 || gesture==20 && shot.which==5) && hypot(dx,dy)>8.5*d)
                        gesture=resolveDrag(dx,dy,w,h)
                    when(gesture){
                        17->updateHeld(dy)
                        24->turnRim(x,y)
                        2->{
                            val pitch=when(shot.which){4->w*.201;5->keyPitch.first;else->strideWidth*.298}
                            shot=shot.copy(phase=down.phase-dx/pitch,open=max(.0,down.open-abs(dx)/(.29*strideWidth)))
                        }
                        3->{
                            val a=down.focus+down.open-dy/(.38*h)
                            val f=a.coerceIn(if(shot.which<3)-1.0 else .0,1.0)
                            shot=shot.copy(focus=f,open=(a-1.0).coerceIn(.0,1.0))
                        }
                        4->{
                            val q=if(down.focus<-.4).146 else if(shot.which==3).58 else .54
                            shot=replaceLane(down.lane-dx/(q*strideWidth)).copy(open=.0,inspectGame=-1,inspected=-1)
                        }
                        12->{
                            wheel=if(py-y>d*78) (wheel+(x-lastX)/(d*30)).coerceIn(.0,(game.tracks.size-1).toDouble())
                                else onRim(x,y,true)?.toDouble()?:wheel
                            shot=shot.copy(phase=round(wheel))
                        }
                        13->{
                            val a=angle(x,y)
                            val step=atan2(sin(a-lastAngle),cos(a-lastAngle)).coerceIn(-.56,.56)
                            shot=shot.copy(phase=shot.phase-step/(TAU/5))
                            lastAngle=a
                        }
                        16->shot=shot.copy(phase=down.phase-dy/(strideWidth*.196))
                        21->{
                            val shift=-dy/keyPitch.second
                            if(PixelMotion.stride(game.tracks.size)==1){
                                shot=shot.copy(phase=down.phase+shift)
                                keyDrum=PixelMotion.row(shot.phase)
                            }else{
                                keyDrum=drumStart+shift
                                shot=shot.copy(phase=keyDrum.roundToInt()*3.0+keyColumn)
                            }
                        }
                        22->{
                            // Positive cabinet numbers lie above the centre.
                            val stride=PixelMotion.stride(lib.games.size)
                            val shift=dy/(strideWidth*.46)*stride
                            shot=replaceLane(down.lane+shift).copy(
                                pixelRowOffset=if(stride==3)down.pixelRowOffset+shift else .0)
                        }
                    }
                }
                lastX=x
            }
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->{
                parent?.requestDisallowInterceptTouchEvent(false)
                v?.computeCurrentVelocity(1000)
                val vx=v?.xVelocity?:.0f;val vy=v?.yVelocity?:.0f
                v?.recycle();v=null
                removeCallbacks(hold)
                val mode=gesture
                gesture=0;pressed=-1
                if(mode==25 || mode==LOOK_AT_SKY)return true
                if(event.actionMasked==MotionEvent.ACTION_CANCEL){
                    if(mode==7 || mode==19)finishPair(true)
                    else {selectedRack=onDeck;moveTo(down,170,true)}
                    publish()
                    return true
                }
                when(mode){
                    1->if(caught) {
                        // Braking a fling settles the nearest slot, never the down-time target.
                        if(shot.which==5)settlePixel()
                        else moveTo(replaceLane(round(shot.lane)).copy(phase=round(shot.phase),focus=round(shot.focus),open=round(shot.open)),210,true)
                    }else if(!twoHandled && hypot(x-px,y-py)<=8.5*d){performClick();press(x,y)}
                    else shot=down
                    2->{
                        val extra=if(abs(vx)>strideWidth*1.2)(-vx*.2/strideWidth).coerceIn(-3.0,3.0) else .0
                        endDrag(round(shot.phase+extra))
                    }
                    3->{
                        val f=shot.focus+shot.open
                        val a=if(abs(vy)>strideWidth*.75)(f-vy*.16/strideWidth) else f
                        if(abs(f-round(f))<.16||abs(vy)>strideWidth*.75)level(a.roundToInt())
                    }
                    4->{
                        val end=round(shot.lane+if(abs(vx)>strideWidth*1.4)-vx*.125/strideWidth else .0)
                        // A new work brings the lens back to its own shelf.
                        val next=replaceLane(end)
                        moveTo(if(end.roundToInt()!=down.lane.roundToInt())next.copy(panX=.0,panY=.0) else next,325,true)
                    }
                    12,13->{endDrag(round(shot.phase));rememberSong()}
                    7,19->finishPair(false)
                    17->rear?.let{mark(it)}
                    16->endDrag(round(shot.phase+if(abs(vy)>strideWidth*1.5)(-vy*.22/strideWidth).coerceIn(-3.0,3.0) else .0))
                    20->Unit
                    24->{returnRing();endDrag(round(shot.phase))}
                    21->{
                        val extra=if(abs(vy)>strideWidth*.98)(-vy*.196/strideWidth).coerceIn(-3.0,3.0) else .0
                        val row=round(keyDrum+extra)
                        endDrag(if(PixelMotion.stride(game.tracks.size)==1)round(shot.phase+extra) else row*3+keyColumn)
                    }
                    22->{
                        val stride=PixelMotion.stride(lib.games.size)
                        val extra=if(abs(vy)>strideWidth*.98)(vy*.155/strideWidth).coerceIn(-2.0,2.0) else .0
                        val anchor=round(down.lane-down.pixelRowOffset)
                        val shift=round((shot.lane-anchor)/stride+extra)*stride
                        moveTo(replaceLane(anchor+shift).copy(pixelRowOffset=if(stride==3)shift else .0),320,true)
                    }
                }
                publish()
            }
        }
        return true
    }
}

/** Screen fraction to lens reach: roughly keeps the ground under the fingers. The reach is
 * read once when the second finger lands, so the slide is stored in world metres. */
private const val LOOK_AT_SKY=26
private const val PAN_ACROSS=.42
private const val PAN_ALONG=.9
private const val PAN_LIMIT=.75      // furthest slide, in lens reaches at the start of the stroke
// Two-finger intent, as shares of the short edge. Each one starts from zero once engaged.
private const val ZOOM_SLOP=.05      // finger distance change before a pinch zooms
private const val ZOOM_SHARE=.35     // ...and it must exceed this share of the midpoint travel
private const val SLIDE_SLOP=.025    // midpoint travel before two fingers slide the view
private const val SLIDE_SHARE=.5     // ...and it must exceed this share of the distance change
private const val PAIR_EASE=22.0     // per second: the lens catches up with the fingers once per frame
private const val PAIR_SETTLE=200    // ms: the remaining catch-up after a pure slide is released
