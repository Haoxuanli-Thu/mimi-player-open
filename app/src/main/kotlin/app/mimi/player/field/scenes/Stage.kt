package app.mimi.player.field.scenes

import android.opengl.Matrix
import kotlin.math.*

internal class Stage(val lib:Library,val view:Sheet,private val labels:Inscriptions,private val covers:SceneCovers) {
    val geometry=Batch(view)
    var dialProjection:DialArea?=null
    fun inscription(song:Int,style:Int=0,g:Int=game)=labels.print(song,style,g.wrap(games))
    fun dialArea(c:V,radius:Double){
        var left=1e6;var top=1e6;var right=-1e6;var bottom=-1e6
        for(i in 0 until 48){
            val a=i*TAU/48.0
            val v=pos(c+V(cos(a)*radius,0.0,sin(a)*radius))
            val z=view.depth(v)
            if(z<.01)return
            val vp=view.vp.transform(v)
            val x=view.w*.5*(1+vp.x/z);val y=view.h*.5*(1-vp.y/z)
            left=min(left,x);top=min(top,y);right=max(right,x);bottom=max(bottom,y)
        }
        if(right-left>1 && bottom-top>1)dialProjection=DialArea((left+right)*.5,(top+bottom)*.5,(right-left)*.5,(bottom-top)*.5)
    }
    var state=SceneState()
    val wide get()=view.wide
    val time get()=state.time
    val overview get()=if(state.which<3)(-state.focus).coerceIn(.0,1.0) else 0.0
    val focus get()=state.focus.coerceIn(0.0,1.0)
    val phase get()=state.phase
    val spin get()=phase-floor(phase+.5)
    val open get()=state.open.coerceIn(0.0,1.0)
    val seek get()=state.seek
    val lane get()=state.lane
    val games get()=lib.games.size
    val game get()=lane.roundToInt().wrap(games)
    val count get()=lib.games[game].tracks.size
    val dark get()=state.dark
    /** How much of the shared dome a theme shows this frame (the tide hides it under water). */
    var skyOpen=1.0
    fun offset(d:Int)=(phase.roundToInt()+d).wrap(count)
    fun workLabel(gameIndex:Int)=labels.work(gameIndex)
    fun sign(id:Int,draw:(android.graphics.Canvas,android.graphics.Paint)->Unit)=labels.sign(id,draw)
    fun available(d:Int)=d in -(count/2)..(count-1)/2
    fun hasWork(d:Int)=d in -(games/2)..(games-1)/2
    fun art(d:Int)=covers.layer(lib.games[game].tracks[offset(d)].art)
    fun cover(g:Int,i:Int):Int {val a=lib.games[g.wrap(games)].tracks;return covers.layer(a[i.wrap(a.size)].art)}
    fun size(g:Int)=lib.games[g.wrap(games)].tracks.size
    var sky=0xf3ebdb;var ground=0xe8d9c2
    var grainAmount=.01f
    var sun=V(-.5,.8,.48).norm()
    var directGain=1.0
    var tint=0xfff6e0
    var power=1f
    var fill=.5f
    var mist=0xe9ddcc;var fogMin=80f;var fogMax=200f
    /** Tide: 1 shades art -21 as mirrored water and asks the painter for a reflected pass. */
    var seaMode=0
    fun backdrop(top:Int,bottom:Int,grain:Double=.012){sky=top;ground=bottom;grainAmount=grain.toFloat()}
    fun light(direction:V,color:Int=0xfff5e1,intensity:Double=1.0,ambient:Double=.49){
        sun=direction.norm()
        light(color,intensity,ambient)
    }
    fun light(color:Int,intensity:Double,ambient:Double){
        tint=color;power=intensity.toFloat();fill=ambient.toFloat()
    }
    // Hold the picked direction through a dawn/dusk handover until the finger lifts.
    var skyTarget:V?=null
    var lightCentre=V(.0,.0,.0)
    /** Last clear ground heading of the lens; the Stage lives as long as the surface. */
    private var heading=V(.0,.0,-1.0)
    fun camera(eye:V,target:V,fov:Double=46.0,roll:Double=0.0){
        if(state.which<3)advanceInspection()
        val a=overview
        var e=mix(eye,V(-3.54,27.2,6.12),a)
        var aim=mix(target,V(0.0,.03,-5.31),a)
        run{
            // Slide eye and aim together across the ground, along the screen's own
            // right and forward, so the scene follows the two fingers. The slide is in
            // world metres: zooming never drags it. A lens looking almost straight down
            // has no reliable forward, so it leans on the last clear heading instead.
            val fx=aim.x-e.x;val fz=aim.z-e.z
            val flat=sqrt(fx*fx+fz*fz)
            val sure=smooth(.04,.16,flat/max((aim-e).length(),1e-6))
            var hx=heading.x;var hz=heading.z
            if(sure>.0){hx=mix(hx,fx/flat,sure);hz=mix(hz,fz/flat,sure)}
            val n=sqrt(hx*hx+hz*hz)
            if(n<1e-3){hx=heading.x;hz=heading.z} else {hx/=n;hz/=n}
            // reset()'s placeholder lens is replaced by the theme's own a moment later.
            if(sure>=1.0 && !(eye===shelfEye && target===shelfAim))heading=V(hx,.0,hz)
            if(state.panX!=.0 || state.panY!=.0){
                val shift=V(-hz*state.panX+hx*state.panY,.0,hx*state.panX+hz*state.panY)
                e=e+shift;aim=aim+shift
            }
        }
        state.carry?.takeUnless { state.which==1 }?.let{c->
            // Only a committed pickup moves the lens. While browsing the tip of
            // the finger and the physical address of a spine share one camera.
            val follow=smooth(.012,.267,c.t)*(1.0-smooth(.65,.991,c.t))
            val distance=abs(c.slot.p.z-RackSlot.front.z)
            val span=(distance/14.0).coerceIn(.0,1.0)
            val arm=mix(e-aim,V(-1.17,3.57+span*1.83,4.26+span*.88),follow)
            aim=mix(aim,c.pos+V(.0,-.129,-.046),follow)
            e=aim+arm
        }
        lightCentre=aim
        val targetDir=skyTarget
        if(targetDir==null){view.move(e,aim,fov,roll);return}
        val t=state.skyLook
        val look=(aim-e).norm()
        val yaw=atan2(look.x,-look.z)
        val delta=atan2(targetDir.x,-targetDir.z)-yaw
        val turn=atan2(sin(delta),cos(delta))
        // Lift above the eaves before turning. At low angles the sea stays in
        // the bottom of the frame, at noon the lens is looking high above it.
        val pan=yaw+turn*smooth(.15,1.0,t)
        val high=asin(targetDir.y.coerceIn(.0,1.0))
        val pitch=mix(asin(look.y),max(.145,high-.054),t)+sin(PI*t)*abs(turn)*.18
        val dir=V(sin(pan)*cos(pitch),sin(pitch),-cos(pan)*cos(pitch))
        view.move(e,e+dir*(aim-e).length(),mix(fov,26.0,t),roll*(1.0-t))
    }
    fun fog(color:Int,near:Double,far:Double) {
        val a=overview
        mist=color;fogMin=mix(near,29.6,a).toFloat();fogMax=mix(far,49.0,a).toFloat()
    }
    val hits=ArrayList<Touch>(64)
    val slots=ArrayList<RackSlot>(1024)
    private val stack=Array(48){FloatArray(16)}
    private var level=0
    private val local=FloatArray(16)
    private val world=FloatArray(16)
    private val origin=V(0.0,0.0,0.0)
    fun reset(frame:SceneState){
        state=frame;dialProjection=null;seaMode=0;skyOpen=1.0
        if(view.wide)view.framing=ShelfFraming.at(frame,view.w.toDouble()/view.h)
        level=0;stack[0].identity();hits.clear();slots.clear();geometry.clear()
        backdrop(shelfTop,shelfBottom);light(V(-.52,.9,.47));fog(shelfTop,32.0,85.0)
        camera(shelfEye,shelfAim)
    }
    fun group(p:V,yaw:Double=0.0,pitch:Double=0.0,roll:Double=0.0,scale:Double=1.0,body:()->Unit){
        local.pose(p,scale,scale,scale,yaw,pitch,roll)
        Matrix.multiplyMM(stack[level+1],0,stack[level],0,local,0)
        level++;body();level--
    }
    private fun place(kind:Shape,p:V,w:Double,h:Double,d:Double,m:M,yaw:Double,pitch:Double,roll:Double){
        if(m.alpha<=.001)return
        local.pose(p,w,h,d,yaw,pitch,roll)
        if(level==0){geometry.shape(kind,local,m);return}
        Matrix.multiplyMM(world,0,stack[level],0,local,0)
        geometry.shape(kind,world,m)
    }
    fun box(p:V,w:Double,h:Double,d:Double,m:M,yaw:Double=0.0,pitch:Double=0.0,roll:Double=0.0)=
        place(Shape.BOX,p,w,h,d,m,yaw,pitch,roll)
    fun ellipsoid(p:V,rx:Double,ry:Double,rz:Double,m:M,yaw:Double=0.0,pitch:Double=0.0,roll:Double=0.0)=
        place(Shape.BALL,p,rx,ry,rz,m,yaw,pitch,roll)
    fun cylinder(p:V,r:Double,h:Double,m:M,pitch:Double=0.0,roll:Double=0.0)=
        place(Shape.TUBE,p,r,h,r,m,0.0,pitch,roll)
    fun ring(p:V,r:Double,tube:Double,m:M,pitch:Double=0.0,roll:Double=0.0)=
        place(Shape.RING,p,r,tube,r,m,0.0,pitch,roll)
    fun panel(p:V,w:Double,h:Double,m:M,yaw:Double=0.0,pitch:Double=0.0,roll:Double=0.0)=
        place(Shape.PANEL,p,w,h,1.0,m,yaw,pitch,roll)
    fun glow(p:V,r:Double,color:Int,alpha:Double){
        place(Shape.GLOW,p,2*r,2*r,2*r,M(color,alpha=alpha,shadow=false),.0,.0,.0)
    }
    fun rod(a:V,b:V,r:Double,m:M){
        val dir=b-a
        val len=dir.length()
        if(len<.000001 || r<.000001 || m.alpha<=.001)return
        val y=dir/len
        val x=if(abs(y.x)<.96) V(0.0,y.z,-y.y).norm() else V(y.z,0.0,-y.x).norm()
        val z=x cross y
        val mid=(a+b)*.5
        local[0]=(x.x*r).toFloat();local[1]=(x.y*r).toFloat();local[2]=(x.z*r).toFloat()
        local[4]=dir.x.toFloat();local[5]=dir.y.toFloat();local[6]=dir.z.toFloat()
        local[8]=(z.x*r).toFloat();local[9]=(z.y*r).toFloat();local[10]=(z.z*r).toFloat()
        local[12]=mid.x.toFloat();local[13]=mid.y.toFloat();local[14]=mid.z.toFloat()
        local[3]=0f;local[7]=0f;local[11]=0f;local[15]=1f
        if(level==0)geometry.shape(Shape.ROD,local,m) else {
            Matrix.multiplyMM(world,0,stack[level],0,local,0);geometry.shape(Shape.ROD,world,m)
        }
    }
    fun pos(v:V)=if(level==0)v else stack[level].transform(v)
    fun tri(a:V,b:V,c:V,m:M)=geometry.patch(pos(a),pos(b),pos(c),null,m)
    fun quad(a:V,b:V,c:V,d:V,m:M)=geometry.patch(pos(a),pos(b),pos(c),pos(d),m)
    fun dir(v:V):V{
        if(level==0)return v
        val m=stack[level]
        return V(m[0]*v.x+m[4]*v.y+m[8]*v.z,m[1]*v.x+m[5]*v.y+m[9]*v.z,m[2]*v.x+m[6]*v.y+m[10]*v.z)
    }
    fun curve(a:V,b:V,c:V,d:V,na:V,nb:V,nc:V,nd:V,m:M)=geometry.curve(pos(a),pos(b),pos(c),pos(d),dir(na),dir(nb),dir(nc),dir(nd),m)
    fun pick(p:V,r:Double,song:Int)=project(p,r,song.wrap(count),false)
    fun pickFace(center:V,w:Double,h:Double,index:Int,work:Boolean=false){
        val face=FloatArray(12)
        for(i in 0..3){
            val pos=pos(center+V(if(i==1 || i==2)w*.5 else -w*.5,if(i>=2)h*.5 else -h*.5,.0))
            val depth=view.depth(pos)
            if(depth<=.05)return
            val point=view.vp.transform(pos)
            face[i*3]=(view.w*.5*(1+point.x/depth)).toFloat()
            face[i*3+1]=(view.h*.5*(1-point.y/depth)).toFloat()
            face[i*3+2]=(1/depth).toFloat()
        }
        hits.add(Touch((face[0]+face[6])*.5f,(face[1]+face[7])*.5f,.0f,
            view.depth(pos(center)),index,work,game,face))
    }
    fun ticket(song:Int,width:Double,style:Int=7,selectable:Boolean=true){
        val h=width/3.74
        box(V(.0,.0,-.006),width+.016,h+.014,.012,bronzeEdge)
        panel(V(.0,.0,.002),width,h,M(0xffffff,art=inscription(song,style),unlit=.98,shadow=false))
        if(selectable)pickFace(V(.0,.0,.005),width,h,song)
    }
    fun pickGame(p:V,r:Double,g:Int)=project(p,r,g.wrap(games),true)
    fun pickRim(p:V,i:Int)=project(p,.097,-1-i,false)
    // Map the sampled front detents to physical rows, retaining both endpoints.
    fun scaleAngle(i:Int) = if(count<=1).0 else asin((i.toDouble()/(count-1)*2.0-1.0)*.921)
    private fun project(p:V,r:Double,id:Int,isGame:Boolean){
        val v=pos(p)
        val z=view.depth(v)
        if(z<=.05)return
        val vp=view.vp.transform(v)
        val sc=stack[level]
        val radius=(view.w*.5*view.proj[0]*r*sqrt(sc[0]*sc[0]+sc[1]*sc[1]+sc[2]*sc[2])/z).toFloat()
        val x=(view.w*.5*(1+vp.x/z)).toFloat()
        val y=(view.h*.5*(1-vp.y/z)).toFloat()
        if(x in -radius..view.w+radius && y in -radius..view.h+radius)hits.add(Touch(x,y,radius,z,id,isGame,game))
    }

    /** Rigid clear polystyrene, matte insert, tinted hinge, hinge knuckles, printed top spine. */
    fun jewel(p:V,w:Double,art:Int,yaw:Double=0.0,pitch:Double=0.0,roll:Double=0.0,song:Int=-1,detail:Boolean=true,work:Int=game,printSpine:Boolean=true){
        if(w<.0004)return
        group(p,yaw,pitch,roll,w) {
            if(work==game && song>=0)pickFace(V(.0,.0,.056),1.0,.886,song)
            box(origin,1.0,.883,.095,M(0x454a50,.29,.26))
            panel(V(.028,.0,.048),.921,.861,M(0xffffff,rough=.49,art=art,unlit=.73))
            if(detail){
                val silver=M(0xb4bdbe,.48,.19)
                val glass=M(0xc4e0e7,.1,.085,.135,shadow=false)
                val ink=M(0x16191d,.22,.32)
                box(V(-.467,.0,.05),.052,.876,.009,ink)
                for(i in 0..6)box(V(-.49+i*.007,0.0,.055),.00165,.857,.002,silver)
                for(side in intArrayOf(-1,1)){
                    val y=.436*side
                    box(V(.0,y,.014),1.003,.011,.081,silver)
                    box(V(.0,y*.986,.055),.983,.004,.004,M(0xeaf8fd,.3,.10))
                    box(V(.494*side,.0,.017),.009,.884,.082,silver)
                    box(V(-.479,.354*side,.028),.046,.109,.059,M(0x73747a,.48,.22))
                    box(V(.472,.269*side,.057),.018,.054,.005,M(0x9d9d9c,.6,.22))
                }
                panel(V(.02,.0,.056),.945,.86,glass)
                if(printSpine)panel(V(.0,.443,.0),.978,.087,if(song>=0)M(0xffffff,art=inscription(song,3,work),unlit=.91,shadow=false) else M(0xebe3d0),pitch=-PI/2)
                box(V(-.45,.444,.0),.05,.002,.087,M(0xb64725))
            }
            if(work==game && song>=0)shelfJacket(song)
        }
    }

    val shelfTop get()=nc(0xf2eada,0x211b17)
    val shelfBottom get()=nc(0xf4ebda,0x181312)
    val shelfEye=V(-1.79,3.55,4.40)
    val shelfAim=V(.02,.232,-.316)

    private val pulls=DoubleArray(lib.count)
    private var previousInspection:SceneState?=null
    private var spinePrints=0
    private var cardPrints=0
    private var sectionPrints=0
    private val shelfSpread get()=1.0-smooth(.035,.963,overview)
    private val shelfInterval get()=mix(.328,.30,smooth(.01,.105,focus))
    private val readingRack get()=state.carry==null && focus<.046
    private val readingRear get()=state.carry==null && state.which==2 && focus>.87 && open<.08
    private val bronzeEdge=M(0xb48a53,.64,.31,shadow=false)
    private val pearlEdge=M(0xd4dddc,.33,.26,shadow=false)
    private val inkEdge=M(0x252b2e,.23,.38,shadow=false)
    private val spineMetal=M(0x706c65,.51,.32)
    private val lacquerEdge=M(0x8e3827,.27,.23,shadow=false)
    private val tabs=intArrayOf(0x983e27,0x246657,0x845132,0x39486f,0x965851,0x22607a)

    // The positions of the slats never depend on a pointer event. Only the envelope
    // of the selected case and its two immediate neighbours changes as it is lifted.
    private fun advanceInspection(){
        val old=previousInspection
        if(old===state)return
        previousInspection=state
        val g=state.inspectGame
        val k=state.inspected
        val index=if(g in lib.games.indices && k in 0 until size(g) && state.carry==null)
            lib.starts[g]+k else -1
        val dt=time-(old?.time?:time)
        val gain=if(old==null || old.which!=state.which || dt<=.0 || dt>.29)1.0 else 1.0-exp(-24.5*dt)
        for(i in pulls.indices){
            val dest=if(index==i)1.0 else .0
            if(pulls[i]==dest)continue
            val n=mix(pulls[i],dest,gain)
            pulls[i]=if(abs(n-dest)<.002)dest else n
        }
    }

    private fun pitchStep(row:Double):Double=.017*row.coerceIn(.0,9.0)

    /** One transform for the regular field, the five detachable carriers and ray picking.
     * The overview retains the packed rows. On approach their front ends fan out over
     * the steps. Each game keeps its own album on the hinge in front. */
    private fun address(g:Int,k:Int,j:Int,x:Double,z:Double):RackSlot{
        val active=g==game
        val detaches=active && j in -2..2
        val d=j-(if(active)spin else .0)
        val front=smooth(-.93,-.04,d)
        val spread=shelfSpread
        val stagger=mix(.084-.245*d,-.35-.175*d,front)
        val step=mix(.055-.273*d,-.35-shelfInterval*d,front)
        val at=mix(stagger,step,spread)
        val h=mix(.45,mix(-.219,.45,front)+pitchStep(d),spread)-
            .314*smooth(2.06,2.50,-d)*spread
        val tilt=mix(-.08,mix(-.207,RackSlot.frontTilt,front),spread)
        val start=lib.starts[g]
        val n=size(g)
        val pull=pulls[start+k]
        val room=pulls[start+(k+1).wrap(n)]-pulls[start+(k-1).wrap(n)]
        val cant=tilt-.057*pull*spread
        val space=room*mix(.013,.055,spread)
        val p=V(x,h+.414*pull,z+at+space+.018*pull*spread)
        val opening=when {
            detaches -> 1.0-smooth(.012,.144,focus)
            state.which==2 -> 1.0
            else -> 1.0-smooth(.15,.59,focus)
        }
        val jacket=spread*opening
        val track=lib.games[g].tracks[k]
        val tab=if(lib.games[g].sections.size>1 && (j>=0 || pull>.0)) {
            val here=if(track.index==0)1.0 else pull
            here*opening*mix(.59,1.0,spread)
        } else .0
        return RackSlot(g,k,j,p,cant,jacket,pull,tab)
    }

    private fun currentSlot(d:Int)=address(game,offset(d),d,1.47*(lane.roundToInt()-lane),.0)
    fun home(d:Int):V {
        val flight=state.carry
        if(flight!=null && state.which!=1 && d!=0 && d==flight.slot.row && flight.t<.555)
            return V(.0,-1.6,flight.slot.p.z)
        val drop=if(flight!=null && state.which!=1 && d==0)1.35*smooth(.22,.51,flight.t) else .0
        return currentSlot(d).p-V(.0,drop,.0)
    }
    fun homePitch(d:Int):Double=currentSlot(d).tilt
    fun homeScale(d:Int):Double=1.0

    /** Called in the actual case group. Its spine moves with the album as each
     * of the three mechanisms takes over, even when the transition is reversed. */
    private fun shelfJacket(song:Int){
        if(state.which>=3 || focus>.15)return
        val carried=state.carry
        if(carried!=null && state.which!=1 && carried.slot.song==song){
            if(pos(origin).y<-.6)return
            val start=carried.slot
            val toFront=smooth(.16,.94,carried.t)
            val recede=1.0-smooth(.01,.467,carried.t)
            val arrival=currentSlot(0)
            dressRack(start.copy(jacket=mix(start.jacket,1.0,toFront),lift=start.lift*recede,
                tab=mix(start.tab,arrival.tab,toFront)),1.0,true)
            return
        }
        val row=(song-offset(0)+min(2,count/2)).wrap(count)-min(2,count/2)
        if(row !in -2..2)return
        val s=currentSlot(row)
        if(readingRack){
            val axis=dir(V(.0,1.0,.0))
            slots.add(s.copy(p=pos(origin),tilt=atan2(axis.z,axis.y)))
        }
        dressRack(s,1.0,true)
    }

    private fun nearbyPrint(s:RackSlot)=s.row in 0..4 && abs(s.game-game)<=2
    private fun visibleInk():Boolean{
        val p=pos(V(.0,.43,.0))
        val depth=view.depth(p)
        if(depth<.05)return false
        val clip=view.vp.transform(p)
        return abs(clip.x)<depth+1.04 && abs(clip.y)<depth+.54
    }

    // A narrow folded shell adds real thickness at the back while preserving the
    // position of the original clear front and print. The inclined ivory slip
    // sits inside a nickel channel and can be read along the row from above.
    private fun dressRack(s:RackSlot,alpha:Double,detail:Boolean){
        val a=s.jacket
        val g=s.game
        val k=s.song
        val j=s.row
        val local=g==game
        val onScreen=visibleInk()
        val selected=s.lift>.024
        val high=selected || (local && (if(readingRear)j in 3..12 else j in -2..10))
        val paper=alpha>.88 && onScreen && (overview<.59 || selected)
        val section=lib.games[g].tracks[k].group
        val hue=tabs[(section+g)%tabs.size]
        if(a>.01){
            val cap=s.crown
            val body=nc(0x42454a,0x29262d)
            box(V(.0,.0,-.051-.003*a),.998,.878,.006*a,M(body,.22,.35,alpha))
            group(cap.centre,pitch=cap.pitch){
                val thick=cap.d
                box(origin,cap.w,cap.h,thick,M(0x8d9595,.44,.32,alpha))
                val plate=if(paper && high && spinePrints<13){
                    spinePrints++
                    inscription(k,3,g)
                }else if(paper && nearbyPrint(s))inscription(k,3,g) else -1
                panel(V(.002,.006,.0),.960,thick*.965,
                    M(if(plate<0)0xe7dfcc else 0xffffff,art=plate,unlit=.96,shadow=false,alpha=alpha),pitch=-PI/2)
                if(detail && alpha>.92){
                    box(V(-.489,.008,.0),.015,.005,thick*.95,M(hue,.28,.31,shadow=false))
                    box(V(.49,.008,.0),.011,.005,thick*.93,if(selected)bronzeEdge else inkEdge)
                    box(V(.0,.006,thick*.486),.995,.003,.003,pearlEdge)
                }
            }
            if(detail && alpha>.92){
                // Join the inclined print to the slim case. Both the hit plane
                // and the tapered metal cheek use the same crown geometry.
                val rear=cap.centre+V(.0,sin(cap.pitch),-cos(cap.pitch))*(cap.d*.5)
                val front=cap.centre-V(.0,sin(cap.pitch),-cos(cap.pitch))*(cap.d*.5)
                val heel=(rear.y-.439).coerceAtLeast(.001)
                box(V(.0,.439+.5*heel,rear.z),.997,heel,.005,spineMetal)
                for(side in -1..1 step 2){
                    val x=side*.499
                    quad(V(x,.438,rear.z),rear.copy(x=x),front.copy(x=x),V(x,.438,front.z),spineMetal)
                }
                box(V(-.5,.0,-.054*a),.004,.864,.005*a,spineMetal)
                box(V(-.5,.0,-.031*a),.007,.879,.009,pearlEdge)
            }
        }
        if(s.tab>.02 && alpha>.8){
            val label=s.divider
            val frame=M(hue,.29,.31,shadow=false)
            box(V(-.51,.379,-.037),.04,.225*s.tab,.061,bronzeEdge)
            box(V(-.533,.448,-.038),.022,.178*s.tab,.042,frame)
            group(label.centre,pitch=label.pitch){
                box(origin,label.w,label.h,label.d,frame)
                val marker=pos(origin)
                val where=view.vp.transform(marker)
                val depth=view.depth(marker)
                val onShelf=abs(where.x)<depth*1.07 && abs(where.y)<depth*.84
                if((onShelf || selected) && (overview<.59 || selected) && sectionPrints<5){
                    sectionPrints++
                    panel(V(.0,.0,.0102),label.w*.941,label.h*.903,
                        M(0xffffff,art=inscription(k,4,g),unlit=.96,shadow=false))
                }else{
                    box(V(.0,.0,.01),label.w*.83,label.h*.104,.002,bronzeEdge)
                }
            }
        }
        if(s.lift>.027){
            val plate=s.card
            if(plate.w<.002)return
            val size=plate.w/.864*.74
            val pick=if(onScreen && cardPrints<2){
                cardPrints++
                inscription(k,0,g)
            }else if(paper && nearbyPrint(s))inscription(k,3,g) else -1
            group(plate.centre,pitch=plate.pitch,scale=size){
                box(origin,.864,.394,.019,lacquerEdge)
                box(V(.0,.0,.0095),.85,.382,.003,bronzeEdge)
                panel(V(.0,.0,.012),.827,.37,M(0xffffff,art=pick,unlit=.972,shadow=false))
                for(side in -1..1 step 2){
                    box(V(side*.425,.065,.0),.018,.104,.030,bronzeEdge)
                    rod(V(side*.425,.070,.013),V(side*.425,.070,.018),.006,pearlEdge)
                }
            }
        }
    }

    fun shelf(fade:Double=1.0,part:Double=0.0){
        if(fade<.002)return
        spinePrints=0
        cardPrints=0
        sectionPrints=0
        val opacity=fade.coerceIn(.0,1.0)
        val ground=nc(0xf0e5d2,0x332823)
        val retire=(1.0-opacity).pow(1.8)
        val hidden=if(opacity<.16)opacity/.16 else 1.0
        val tray=M(nc(0xb68a5d,0x4a3829),.05,.59,hidden,wood=.72)
        val baseZ=-retire*9.0
        val originLane=lane.roundToInt()
        val lateral=lane-originLane
        val front=readingRack
        val rear=readingRear
        box(V(0.0,-.092,-20.10),60.0,.18,44.0,M(ground,rough=.78,alpha=opacity,wood=.17,shadow=false))
        box(V(0.0,-.058,1.90),38.0,.016,.015,M(nc(0xc6aa78,0xa27642),.55,.35,opacity))
        if(state.which==2 && focus<.35)
            box(V(.0,-.198,8.95),60.0,.012,14.35,M(ground,rough=.87,unlit=.52,alpha=opacity,shadow=false))
        for(i in -min(10,games/2) until min(11,(games+1)/2)){
            val g=(originLane+i).wrap(games)
            val x=(i-lateral)*1.47+sign(i.toDouble())*(part+retire*3.25)
            val rows=size(g)
            val selectedRow=if(i==0)phase.roundToInt() else 0
            val end=min(rows,160)
            val hue=tabs[g%tabs.size]
            val nearby=abs(i)<=2
            val edge=M(nc(0x636871,0x43454c),.23,.36,hidden)
            val neutral=M(0xd4dbdc,.44,.2,hidden)
            val ink=M(0x202324,.17,.32,hidden)
            val opening=1.0-smooth(.012,.235,focus)
            for(j in 0 until end){
                val k=(selectedRow+j).wrap(rows)
                val d=j-(if(i==0)spin else .0)
                val retract=if(i==0 && j in 1..2)smooth(.012,.14,focus) else .0
                val stair=pitchStep(d)*shelfSpread*(1.0-retract)
                // Nine shallow risers reveal the front strips. A single long
                // plank supports the remaining rank, including multi-disc sets.
                if(j in 1..10 && stair>.002){
                    val pitch=mix(.175,shelfInterval,shelfSpread)
                    val depth=pitch
                    val len=if(j==10)depth*(end-10) else depth
                    val mid=baseZ-.35-pitch*d-(len-depth)*.5
                    box(V(x,stair*.5-.001,mid),1.069,stair+.002,len-.001,tray)
                }
                if(i==0 && j in 0..2 && available(j))continue
                // The poster owns the apron, including every frame of a manual lift.
                val drop=if(i==0 && j>=rows-2)SleeveFeed.rackDrop(state.which,j,rows,focus) else .0
                if(drop>=1.0)continue
                if(g==state.carry?.slot?.game && k==state.carry?.slot?.song)continue
                val seat=address(g,k,j,x,baseZ)
                val raw=if(drop>.0)seat.copy(p=seat.p-V(.0,SleeveFeed.clearance*drop,.0)) else seat
                val detailed=nearby && j<14 && overview<.85 || raw.lift>.024
                val clad=nearby && j<18 || raw.lift>.024
                val slot=if(clad)raw else raw.copy(jacket=.0)
                if(front || rear)slots.add(slot)
                val p=slot.p
                val pitch=slot.tilt
                val normal=V(.0,-sin(pitch),cos(pitch))
                val up=V(.0,cos(pitch),sin(pitch))
                box(p,1.0,.883,.103,edge,pitch=pitch)
                panel(p+normal*.052+V(.024,.0,.0),.919,.852,
                    M(0xffffff,art=cover(g,k),alpha=hidden,unlit=.68),pitch=pitch)
                if(slot.jacket<=.01 && (detailed || j<29 || overview>.1)){
                    val spine=p+up*.443
                    panel(spine,.987,.092,M(0xffffff,art=if(nearby && j in 0..5)inscription(k,3,g) else -1,
                        unlit=.61,alpha=hidden),pitch=pitch-PI/2)
                    if(j<29)panel(spine+up*.001+V(-.457,.0,.0),.064,.093,M(hue,alpha=hidden),pitch=pitch-PI/2)
                }
                if(detailed){
                    box(p+normal*.052+V(-.465,.0,.0),.039,.861,.009,ink,pitch=pitch)
                    for(side in -1..1 step 2){
                        box(p+normal*.052+V(.491*side,.0,.0),.008,.882,.009,neutral,pitch=pitch)
                        box(p+normal*.052+up*(.43*side),.997,.012,.008,neutral,pitch=pitch)
                    }
                }
                if(slot.jacket>.01 || slot.tab>.02 || slot.lift>.027)
                    group(p,pitch=pitch){dressRack(slot,hidden,detailed)}
                if(i!=0 && j in 0..5)pickGame(p,.54,g)
            }
            if(i!=0 && opacity>.75)pickGame(V(x,.4,.02),.56,g)
            // A permanent hinged album per work. Its position depends on the
            // continuous lateral offset and is reversible through the half step.
            if(opening>.001 && opacity>.01) {
                val delta=i-lateral
                albumEasel(x,baseZ,g,delta,opening*opacity,cover(g,0),abs(delta)<2.65)
            }
        }
    }
}
