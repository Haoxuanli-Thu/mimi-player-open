package app.mimi.player.field.scenes

import kotlin.math.*

/** The flooded conservatory. One world space for the quay, the sash and the keyboard. */
internal class Tide : Study {
    private val noise = java.util.Random(0x5ea71deL).let { r -> DoubleArray(8192) { r.nextDouble() } }
    private fun n(i: Int) = noise[i and 8191]
    private val brass = M(0xe6ac60,.74,.23,art=-22)
    private val silver = M(0xc9d8d6,.67,.18)
    private val enamel = M(0x16475b,.35,.29,art=-22)
    private val copper = M(0x985841,.60,.39,art=-22)
    private val rubber = M(0x0d2a36,.18,.52)
    private val foam = M(0xc7fbff,unlit=.86,shadow=false)
    private val lamp = M(0xffedb0,emission=.52,unlit=.85,shadow=false)

    override fun draw(s: Stage): Unit = with(s) {
        val f = focus.coerceIn(0.0,1.0)
        val depth = (1.0 - smooth(.0,1.0,f)).pow(1.44)
        val dive = smooth(.12,.84,f)
        val bob = sin(.76*time)
        val eye = V(16.8*depth.pow(1.32) + .050*sin(.43*time),
            mix(9.35,-2.74,dive) + (.034+.065*depth)*bob, 9.54 + depth*42.21 - (if(wide) 2.05*smooth(.48,.98,f) else .0))
        val aim = V(.0, mix(2.26,-3.37,smooth(.015,.89,f)),mix(-.2,-.97,f))
        val wet = smooth(1.16,-.96,eye.y)
        val sky = nc(0x005ad6,0x07102e)
        val air = nc(0xa8e7f8,0x365680)
        val pool = nc(0x187b9c,0x063654)
        backdrop(blend(sky,nc(0x6fefe7,0x135e79),wet),
            blend(air,0x09243b,wet),.009)
        light(blend(nc(0xffefd2,0xadccff),
            nc(0xfff2d1,0x93eafa),wet),
            nf(1.13,.76), nf(.56,.31))
        camera(eye,aim,mix(49.0,45.0,f),.008*bob+.029*sin(f*PI))
        fog(blend(air,pool,wet),mix(33.0,10.18,wet),mix(174.0,25.0,wet))
        // The shared dome shows above the surface; underwater the old pool gradient remains.
        skyOpen = 1.0-wet
        if(eye.y > -1.12) summerSky(eye)
        // Above the surface the sea reflects a mirrored pass of the whole set.
        seaMode = if(eye.y > .14) 1 else 0
        geometry.waterFirst = seaMode==1
        val here = lane.roundToInt()
        val slip = lane - here
        // The inner harbour runs on a circle. Even at the seam the neighbours stay put.
        // The architecture has a fixed minimum span. Advance the catalogue through
        // these positions instead of drawing thousands of coincident buildings.
        val bays=games.coerceAtMost(18)
        for(i in -(bays/2) until (bays+1)/2) {
            val a = (i-slip)*TAU/bays
            val p = V(49.0*sin(a),0.0,49.0*(cos(a)-1.0))
            val gap = eye.z-p.z
            val x = p.x-eye.x + gap*eye.x/(eye.z-aim.z)
            if(i!=0 && (wet>.96 || abs(x) > 11.7+(if(wide)max(.247,.49*view.w/view.h*view.apertureScale) else .247)*gap)) continue
            val g = (here+i).wrap(games)
            val name = lib.games[g].work
            // Default schools take their colourway from the work's name, not its position,
            // so adding a work never repaints its neighbours.
            val v = TideHouses.variant(name)
            group(p,yaw=a) {
                if(abs(i)>2) distantSchool(g,v)
                else {
                    val detailed = abs(i-slip)<.89
                    school(g,v,detailed,eye.y)
                    if(f<.54) bridge()
                    // Set on the seaward side of each jetty, in the same coordinate
                    // system as its school. The poster and enamel sign move together.
                    if(eye.y>-.6) quaySign(g)
                    if(seaMode==1) shoreFoam(f<.54)
                    if(i==0 && f>.245) conservatory()
                }
                if(gap>22.0) pickGame(V(.0,2.6,-1.7),6.25,g)
            }
        }
        if(eye.y > -1.15) {
            if(eye.z>21.0) quay(eye)
            if(seaMode==1) mirroredSea(wet) else sea(eye,wet)
        }
        if(eye.y < -.02) underside(eye)
        if(abs(eye.y) < 1.85) crossing(eye)
        if(eye.y < 1.20) plankton(eye,wet)
    }

    /** Every layer of the quay sign sits at least 0.035 apart. Plates 0.0035 apart equal the depth
     * step at the overview distance and traded pixels every frame. */
    private fun Stage.quaySign(g:Int) {
        val ivory=M(0xe4d8ba,rough=.52,unlit=.46,shadow=false)
        // Unlit glass by day. A tiny emissive dot re-sampled into the low bloom mip flickers.
        val globe=nm(M(0xf1e8d0,.08,.32,shadow=false),lamp)
        group(V(.0,1.55,4.28),yaw=.23){
            for(side in intArrayOf(-1,1)){
                val x=side*4.01
                cylinder(V(x,-.74,.0),.124,3.43,enamel)
                cylinder(V(x,.986,.0),.154,.076,brass)
                cylinder(V(x,1.12,.0),.08,.213,globe)
                ring(V(x,-.37,.0),.162,.04,copper)
            }
            box(V(.0,.0,.0),8.64,1.97,.16,enamel)
            box(V(.0,.0,.11),8.42,1.802,.06,brass)
            panel(V(.0,.0,.175),8.31,1.69,ivory)
            panel(V(-3.32,.0,.215),1.565,1.565,M(0xffffff,art=cover(g,0),unlit=.99,shadow=false))
            panel(V(.797,.0,.215),6.47,1.367,M(0xffffff,art=workLabel(g),unlit=1.0,shadow=false))
            pickFace(V(.0,.0,.225),8.64,1.97,g,true)
        }
    }

    /** A few large faces. Waves, reflection, glints and transparency are per pixel. */
    private fun Stage.mirroredSea(wet:Double) {
        val deep=nc(0x005c98,0x061737)
        box(V(.0,-12.14,-20.0),240.0,.30,230.0,M(deep,unlit=.88,shadow=false))
        val sea=(1.0-smooth(.73,1.0,wet)).coerceAtMost(.99)
        val water=M(0x0b5c80,alpha=sea,shadow=false,art=-21)
        val rows=doubleArrayOf(-116.0,-60.0,-21.0,4.0,22.0,64.0)
        if(state.skyLook>.0) {
            // During the turn, the camera can see open sea behind the quay.
            quad(V(-122.0,.0,64.0),V(150.0,.0,64.0),V(150.0,.0,212.0),V(-122.0,.0,212.0),water)
            outerBay()
        }
        for(k in 0 until rows.size-1) {
            val a=rows[k];val b=rows[k+1]
            quad(V(-96.0,.0,a),V(96.0,.0,a),V(96.0,.0,b),V(-96.0,.0,b),water)
        }
    }

    /** Foam where the façade, the bridge piers and the sign posts stand in the water. */
    private fun Stage.shoreFoam(withBridge:Boolean) {
        val lace=M(0xffffff,alpha=.99,unlit=1.0,shadow=false,art=-25)
        fun strip(x0:Double,x1:Double,z:Double,reach:Double) {
            val steps=max(1,((x1-x0)/1.1).roundToInt())
            for(k in 0 until steps) {
                val a=mix(x0,x1,k/steps.toDouble()); val b=mix(x0,x1,(k+1)/steps.toDouble())
                val wobble=.10*sin(a*1.7+time*.6)
                quad(V(a,.03,z),V(b,.03,z),V(b,.03,z+reach+wobble),V(a,.03,z+reach),lace)
            }
        }
        fun collar(c:V,r:Double,reach:Double) {
            for(k in 0 until 14) {
                val a=k*TAU/14; val b=(k+1)*TAU/14
                val u=V(sin(a),.0,cos(a)); val w=V(sin(b),.0,cos(b))
                val y=V(.0,.03,.0)
                quad(c+u*r+y,c+w*r+y,c+w*(r+reach)+y,c+u*(r+reach)+y,lace)
            }
        }
        strip(-6.62,-1.62,.03,1.05)
        strip(1.62,6.62,.03,1.05)
        for(side in listOf(-1.0,1.0)) collar(V(side*1.70,.0,.0),.19,.36)
        val yaw=.23
        for(side in listOf(-1.0,1.0)) collar(V(side*4.01*cos(yaw),.0,4.28-side*4.01*sin(yaw)),.124,.42)
        if(withBridge) group(V(8.02,.0,-3.03),yaw=PI/games.coerceAtMost(18)) {
            for(i in listOf(-1,1)) {
                strip(i*1.43-.28,i*1.43+.28,.51,.6)
                group(V(.0,.0,.0),yaw=PI) { strip(-i*1.43-.28,-i*1.43+.28,.51,.6) }
            }
        }
    }

    private fun Stage.summerSky(eye: V) {
        // An azimuth-fixed cloud bank slides much more slowly than the arc of roofs.
        val yaw = .313+.038*sin(lane*TAU/games)
        val right = V(cos(yaw),.0,-sin(yaw))
        val forward = V(-sin(yaw),.0,-cos(yaw))
        val origin = V(16.8,.0,51.75)
        fun horizon(u:Double,y:Double,d:Double) = origin+right*u+forward*d+V(.0,y,.0)
        // Sun, moon, stars and both cloud decks now belong to the shared dome (SkyDome).
        if(eye.z>24.0) group(origin,yaw=yaw) { inlet() }
        val red=M(0xd94937,rough=.67)
        val white=M(0xfff3d6,unlit=.51,shadow=false)
        val navy=M(0x154c65,shadow=false)
        group(horizon(-19.0,3.05,112.0),yaw=yaw) {
            for(i in 0..4) cylinder(V(.0,.721*i,.0),.41-.015*i,.73,if(i%2==0) white else red)
            cylinder(V(.0,3.28,.0),.67,.176,navy)
            cylinder(V(.0,3.73,.0),.354,.83,lamp)
            cylinder(V(.0,4.18,.0),.51,.16,red)
            rod(V(.0,4.26,.0),V(.0,4.81,.0),.04,navy)
            glow(V(.0,3.7,.4),1.32,0xffe993,.43)
        }
        for(i in 0..1) {
            val d=86.4+i*17.0
            val u=13.18+i*5.41+(yaw-.313)*d+.34*sin(.11*time+lane)+.19*cos(time*.041+i)
            group(horizon(u,.095,d),yaw=yaw-.13,roll=.052*sin(1.29*time+i),scale=if(i==0) 1.0 else .61) {
                ellipsoid(V(.0,.01,.0),1.28,.239,.362,navy)
                box(V(.0,.152,.0),2.32,.15,.64,white)
                rod(V(-.27,.21,.0),V(-.27,3.61,.0),.027,navy)
                tri(V(-.21,3.48,.0),V(.99,.57,.0),V(-.21,.43,.0),white)
                tri(V(-.35,3.18,.0),V(-.4,.59,.0),V(-1.06,.47,.0),if(i==0) red else white)
                rod(V(-.24,3.57,.0),V(.0,3.53,.0),.041,red)
            }
        }
        val day = 1.0-Night.v
        if(eye.z<20.0 || day<.002) return
        val gull = M(0xfef7de,emission=.17,unlit=.84,shadow=false,alpha=day)
        val wingTip=M(0x33568a,unlit=.67,shadow=false,alpha=day)
        for(i in 0..4) {
            val p = horizon(-2.3+1.4*i+1.5*sin(time*.106+i*.2),12.8+.88*i+sin(.6*time+i),58.0+.5*i)
            val wing = .37+.27*n(i+38)
            ellipsoid(p,.060,.042,.154,gull)
            for(v in listOf(-1.0,1.0)) {
                fun feather(j:Int):V{
                    val u=j*.20
                    return p+right*(wing*v*u)+V(.0,.148*sin(PI*u)+.19*sin(time*2.34+i)*u,.134*u*u)
                }
                for(k in 0..4) {
                    val a=feather(k)
                    val b=feather(k+1)
                    val d=V(.0,.085,-.086)
                    quad(a,b,b-d*(.8-.2*k),a-d*(1.0-.20*k),if(k==4) wingTip else gull)
                }
            }
        }
    }

    /** Headlands on the seaward side of the pier when the lens turns east.
     * The far bank hides the end of the water mesh, the nearer two break into islets. */
    private fun Stage.outerBay() {
        val origin=V(16.8,.0,51.75)
        for(layer in 0..2){
            val radius=141.0-layer*18
            val rock=M(nc(intArrayOf(0x697c98,0x405e79,0x294959)[layer],0x0b192d),rough=.91,shadow=false)
            val pine=M(nc(0x294f43,0x091924),shadow=false)
            fun point(i:Int):V{
                val az=.20+(i-64)*.011
                val theta=az+layer*.53
                val hills=1.7*sin(theta*17.0)+.9*sin(theta*41.0)+.32*sin(theta*111.0)
                val h=12.8-layer*4.4+hills+.52*n(342+i+layer*200)
                val r=radius+3.6*sin(theta*7)
                return origin+V(r*sin(az),h,r*cos(az))
            }
            var a=point(0)
            for(i in 1..128){
                val b=point(i)
                val u=a+V(-.2,-a.y-.3,-1.1)
                val v=b+V(-.2,-b.y-.3,-1.1)
                quad(a,b,v,u,rock)
                if(layer==2){
                    val h=.31+.66*n(520+i)
                    val span=V(.33,.0,.0)
                    val root=(a+b)*.5-V(.0,.18,.04)
                    tri(root-span,root+V(.0,h,.0),root+span,pine)
                }
                a=b
            }
        }
    }

    private fun Stage.inlet() {
        val slate=M(nc(0x184f64,0x092338),shadow=false)
        val paint=M(nc(0xffdfaf,0x748494),shadow=false)
        val oxide=M(nc(0xae4b36,0x453e60),shadow=false)
        val forest=M(nc(0x155246,0x051628),shadow=false)
        // Dense green hills rise on either side of the valley. Ridges deliberately
        // have different frayed silhouettes and different slopes toward the sun.
        for(level in 0..2) {
            val d=137.0-16.4*level
            fun ridge(j:Int):V {
                val x=j*.925
                val height=6.4+1.5*level+7.8*exp(-((x+19.4-level*2.0)/10.8).pow(2))+
                    9.7*exp(-((x-24.8)/9.8).pow(2))+sin(.46*x+level)*1.34+.59*cos(x*1.07+level)
                // The far ridge must meet the optical horizon even at the low saddle.
                // Otherwise a setting disc is clipped across empty air above the pass.
                val saddle=if(level==0)10.46+.58*sin(x*.57)+.29*cos(x*1.44) else 1.3
                return V(x,max(saddle,height-4.05*level)+n(792+j+level*96), -d)
            }
            for(i in -37..36) {
                val p=ridge(i)
                val q=ridge(i+1)
                val base=V(p.x-2.24,.09,p.z+1.28)
                val tip=V(q.x-2.24,.09,q.z+1.28)
                val green=blend(0x215a69,0x56897a,.29+.5*n(704+i))
                val c=blend(0x385981,green,level*.5)
                val surface=M(nc(c,0x11203b),rough=.9,shadow=false)
                quad(p,q,tip,base,surface)
                if(level==0 || abs(i)>30) continue
                val k=3500+i+level*101
                for(j in 0..2) {
                    val a=mix(p,q,j/3.0)
                    val h=.55+n(k+j*141)*1.26
                    val b=V(.0,h,.0)
                    val e=V(.48+.27*n(k+81),.0,-.01)
                    val root=a+V(.0,-.42,.0)
                    tri(root-e,root+b,root+e,if(j==1) forest else surface)
                }
            }
        }
        for(i in 0..32) {
            val x=n(2225+i)*53.0-26.5
            val y=.73+n(3024+i)*4.5+1.71*cos(x*.31)
            val width=1.01+n(272+i)*2.17
            val h=1.48+n(519+i)*3.18
            group(V(x,y,-102.1+n(2290+i)*4.72),yaw=n(388+i)-.6) {
                val roof=if(i%4==1) oxide else slate
                box(V(.0,.0,.0),width,h,2.27,if(i%3==0) paint else M(0x8cafa6,shadow=false))
                for(j in listOf(-1,1)) box(V(.0,.5*h+.21,.64*j),width+.42,.143,1.57,roof,pitch=.389*j)
                for(j in -1..1) {
                    box(V(j*width*.29,.21*h,1.15),width*.153,.46,.05,if(j==0) nm(slate,lamp) else slate)
                }
                if(i%4==0) rod(V(.0,.5*h,.0),V(.0,.5*h+1.87,.0),.039,slate)
            }
        }
        // A two-car local train crosses the hillside behind the school.
        val deck=8.63
        box(V(-15.1,deck-.27,-96.2),26.2,.34,1.28,slate)
        for(i in 0..8) {
            val x=-27.6+3.1*i
            box(V(x,4.27,-96.2),.51,8.45,.73,slate)
            rod(V(x,6.58,-95.92),V(x+1.48,deck-.37,-95.92),.119,slate)
            rod(V(x,6.58,-95.92),V(x-1.48,deck-.37,-95.92),.119,slate)
            if(i%2==0) {
                rod(V(x,deck,-96.79),V(x,deck+1.89,-96.79),.038,slate)
                rod(V(x,deck+1.78,-96.83),V(x,deck+1.78,-95.69),.035,slate)
            }
        }
        rod(V(-28.0,deck+1.66,-96.28),V(-2.1,deck+1.66,-96.28),.021,slate)
        for(car in 0..1) {
            group(V(-17.31+3.56*car+3.9*sin(.097*time),deck+.62,-96.18)) {
                box(V(.0,.0,.0),3.47,.922,.94,paint)
                box(V(.0,.46,.0),3.54,.125,.97,slate)
                box(V(.0,-.241,.0),3.48,.153,.95,oxide)
                box(V(.0,-.54,.0),3.24,.20,.74,slate)
                box(V(-.44,.579,.0),.86,.136,.72,paint)
                for(i in -4..4) box(V(i*.365,.117,.478),.242,.398,.031,nm(slate,lamp))
                if(car==1) {
                    rod(V(.27,.56,.0),V(.65,.81,.0),.025,slate)
                    rod(V(.65,.81,.0),V(.35,1.05,.0),.025,slate)
                }
            }
        }
        for(x in listOf(13.1,23.18)) {
            val p=V(x,8.14,-106.0)
            for(s in listOf(-1,1)) {
                val top=p+V(.23*s,7.47,.0)
                rod(p+V(1.621*s,-3.29,.0),top,.066,slate)
                for(j in -3..6) {
                    val f=1.03-.13*j
                    rod(p+V(f*s,j*1.05,.0),p+V(-(f-.13)*s,(j+1)*1.05,.0),.034,slate)
                }
                for(j in 0..2) {
                    val tip=p+V(1.63*s,4.31+1.16*j,.0)
                    rod(tip,p+V(.0,4.27+1.16*j,.0),.051,slate)
                    rod(tip,p+V(.0,4.91+1.16*j,.0),.046,slate)
                }
            }
        }
        for(k in 0..2) for(i in 0..10) {
            fun wire(j:Int)=V(14.73+.916*j,12.44+k*1.16-.85*sin(PI*j/11),-106.0)
            rod(wire(i),wire(i+1),.019,slate)
        }
    }

    private fun Stage.distantSchool(index:Int, g:Int) {
        // g is the colourway seed from TideHouses.variant; index addresses the catalogue.
        val h = 2.2 + min(4.0,.037*size(index)) + n(g)*.9
        val white=M(nc(0xece3c7,0x384b61),shadow=false)
        val roof=M(nc(0x487687,0x101f39),shadow=false)
        box(V(.0,h*.5-1,-3.2),12.4,h+2.0,6.2,white)
        box(V(.0,h,-3.2),13.25,.35,6.8,roof)
        for(y in listOf(h*.38,h*.78)) {
            box(V(.0,y,-6.39),11.53,h*.23,.18,roof)
            for(i in -4..4) {
                if(n(i+48*g)>.56) box(V(i*1.22,y,-6.51),.81,h*.2,.12,nm(white,lamp))
            }
        }
        box(V(2.83,h+.88,-4.5),3.3,1.8,3.2,white)
        box(V(2.83,h+1.82,-4.5),3.68,.15,3.6,roof)
        rod(V(2.8,h,-4.5),V(2.8,h+4.2,-4.5),.055,roof)
        box(V(.0,1.4,-1.4),17.6,.44,1.5,roof)
    }

    private fun Stage.school(index:Int, g:Int, detailed:Boolean, yEye:Double) {
        // index addresses catalogue data; g only seeds the colourway and variations.
        val masonry=when(g%4) { 0->0xc78b69; 1->0xeddcc6; 2->0xc3dcca; else->0xf2e4c6 }
        val cornice=when(g%4) { 0->0xffe5c5; 1->0xc9e1db; 2->0xd7d3b7; else->0xfff6d9 }
        val ivory = M(nc(masonry,0x4a6775),rough=.81,art=-22)
        val edge = M(nc(cornice,0x83b2be),rough=.66,art=-22)
        val deep = M(nc(0x28607a,0x0e2537))
        val ledge = M(nc(if(g%4==0) 0x755958 else 0x578e96,0x27546a),.22,.46)
        val faded = M(nc(0x488795,0x172f44),rough=.48,art=-20)
        val h = if(size(index)>53) 7.87 else 5.52
        val wall = 6.38
        if(yEye > -.96) {
            box(V(.0,h*.5+.24,-3.1),wall*2,h-.48,6.2,ivory)
            box(V(.0,h+.12,-3.07),13.35,.24,6.84,ledge)
            box(V(.0,h+.28,-3.08),13.53,.105,7.0,edge)
            box(V(.0,h+.38,-.12),12.94,.26,.18,ivory)
            val floors=if(h>7) 3 else 2
            for(j in 0 until floors) {
                val y = 1.86+j*2.34
                box(V(.0,y,.052),12.47,1.67,.19,deep)
                box(V(.0,y-.86,.21),13.07,.12,.59,edge)
                box(V(.0,y+1.03,.23),13.1,.155,.68,ivory)
                box(V(.0,y+.95,.51),13.08,.074,.069,ledge)
                box(V(.0,y+.48,.17),12.7,.06,.07,edge)
                for(i in -7..7) {
                    val x=.826*i
                    val sunlit = n(17*j+i+53*g)
                    val color=nc(blend(0x145079,0x81d7de,sunlit),blend(0x0a2038,0x32728a,sunlit))
                    val glass=if(sunlit>.68) nm(M(color,.26,.11,emission=.08,unlit=.27),lamp) else M(color,.26,.11,emission=.08,unlit=.27)
                    panel(V(x,y-.13,.166),.76,1.11,glass)
                    if(detailed || i%2==0) {
                        box(V(x-.411,y,.202),if(i%3==-1 || i%3==2) .16 else .063,1.78,.11,edge)
                    }
                    if(detailed && (focus<.47 || j<2 && abs(i)<=5))
                        bayWindow(x,y,17*j+i+53*g,sunlit,edge)
                }
                for(side in listOf(-1,1)) {
                    box(V(side*wall,y,-3.1),.18,1.6,5.61,deep)
                    box(V(side*(wall+.09),y-.88,-3.1),.37,.12,6.45,edge)
                    for(i in 1..5) box(V(side*(wall+.095),y,-i*1.04),.11,1.7,.098,edge)
                }
            }
            val sign = if(g%2==0) 1.0 else -1.0
            if(g%3!=0) {
                val tile=M(nc(if(g%3==1) 0xbd6444 else 0x315574,0x213247),.22,.47)
                group(V(sign*2.04,h+.33,-3.52)) {
                    val a=V(-4.2,.0,2.38)
                    val b=V(4.2,.0,2.38)
                    val c=V(-4.2,.0,-2.38)
                    val d=V(4.2,.0,-2.38)
                    val e=V(-2.67,1.27,.0)
                    val f=V(2.67,1.27,.0)
                    quad(e,f,b,a,tile)
                    quad(e,f,d,c,tile)
                    tri(a,c,e,tile)
                    tri(b,d,f,tile)
                    rod(e,f,.076,ledge)
                    rod(a,e,.056,ledge)
                    rod(b,f,.056,ledge)
                    for(k in -9..9) rod(V(k*.281,1.26,.0),V(k*.281,.0,2.38),.026,tile)
                }
            }
            if(g%2==0) {
                // An external fire stair zigzags down the end of the next wing.
                for(k in 0 until floors) {
                    val y=.48+k*2.34
                    for(side in listOf(-1.0,1.0)) {
                        val x=side*6.74
                        box(V(x,y,-3.35),.79,.14,5.58,ledge)
                        val flip=if(k%2==0) 1.0 else -1.0
                        for(step in 0..10) {
                            box(V(x,y+.21*step,-3.35+flip*(.37*step-1.85)),.75,.095,.409,edge)
                            if(step%5==0) {
                                val foot=V(x+.39*side,y+.21*step,-3.35+flip*(.37*step-1.85))
                                rod(foot,foot+V(.0,.71+.007*step,.0),.030,ledge)
                            }
                        }
                        rod(V(x+.32*side,y-.11,-3.35-flip*1.85),
                            V(x+.32*side,y+2.22,-3.35+flip*2.18),.079,ledge)
                        rod(V(x+.39*side,y+.71,-3.35-flip*1.85),
                            V(x+.39*side,y+2.88,-3.35+flip*1.85),.044,ledge)
                    }
                }
            }
            if(detailed) {
                if(focus<.44) rooftop(sign,h,g)
                for(i in -8..8) rod(V(i*.78,h+.35,.03),V(i*.78,h+1.20,.03),.028,deep)
                for(y in listOf(h+.76,h+1.20)) rod(V(-6.29,y,.03),V(6.29,y,.03),.034,ledge)
                for(i in listOf(-1.0,1.0)) {
                    rod(V(i*6.26,-.56,.39),V(i*6.26,h+.34,.39),.078,ledge)
                    for(j in 1..floors) cylinder(V(i*6.26,2.34*j-.4,.39),.111,.13,edge)
                }
                // Sun-bleached steel rooftop water tank and its service ladder.
                group(V(sign*3.44,h+.31,-3.71)) {
                    for(i in listOf(-1,1)) for(k in listOf(-1,1))
                        rod(V(i*.72,.0,k*.72),V(i*.72,1.54,k*.72),.056,deep)
                    for(i in listOf(-1,1))
                        rod(V(i*.72,.06,.73),V(-i*.72,1.57,.73),.047,deep)
                    cylinder(V(.0,2.14,.0),1.12,1.59,edge)
                    cylinder(V(.0,2.98,.0),1.17,.12,silver)
                    cylinder(V(.0,3.11,.0),.39,.17,ledge)
                    for(i in 0..2) cylinder(V(.0,1.39+.73*i,.0),1.16,.067,ledge)
                    for(i in 0 until 17) {
                        val a=PI*(i/16.0-.47)
                        val p=V(1.115*sin(a),.0,1.115*cos(a))
                        rod(p+V(.0,1.42,.0),p+V(.0,2.84,.0),.015,ledge)
                        cylinder(p+V(.0,2.89,.0),.037,.029,copper)
                    }
                    rod(V(-.87,2.86,.87),V(-.87,.1,.87),.088,ledge)
                    rod(V(-.87,.1,.87),V(-.87,.1,2.33),.088,ledge)
                    for(i in listOf(-1,1)) rod(V(i*.27,.0,1.22),V(i*.27,3.25,1.22),.032,deep)
                    for(i in 1..9) rod(V(-.27,i*.35,1.22),V(.27,i*.35,1.22),.031,deep)
                }
            }
            group(V(-3.52*sign,h,-1.21)) {
                box(V(.0,1.33,.0),3.34,3.45,2.85,ivory)
                box(V(.0,3.09,.0),3.82,.16,3.36,ledge)
                box(V(.0,3.23,.0),3.92,.12,3.43,edge)
                rod(V(-.93,3.29,.0),V(-.93,4.69,.0),.047,deep)
                rod(V(-1.92,4.53,.0),V(.01,4.53,.0),.036,deep)
                if(detailed) {
                    for(k in -3..3) rod(V(-.93+.31*k,4.53,-.34),V(-.93+.31*k,4.53,.34),.024,deep)
                    cylinder(V(.0,1.58,1.48),1.054,.16,enamel,PI*.5)
                    cylinder(V(.0,1.58,1.575),.934,.052,nm(edge,lamp),PI*.5)
                    ring(V(.0,1.58,1.59),1.011,.023,brass,PI*.5)
                    ring(V(.0,1.58,1.605),.725,.0068,copper,PI*.5)
                    for(k in 0..59) {
                        if(k%5==0)continue
                        val a=k*TAU/60
                        box(V(.864*sin(a),1.58+.864*cos(a),1.614),.014,.054,.017,enamel,roll=-a)
                    }
                    for(k in 0..11) {
                        val a = k*TAU/12
                        box(V(.81*sin(a),1.58+.81*cos(a),1.611),.047,if(k%3==0) .18 else .103,.02,enamel,roll=-a)
                    }
                    val pin=V(.0,1.58,1.63)
                    rod(pin,pin+V(.50,-.16,.0),.046,enamel)
                    rod(pin,pin+V(-.47,.56,.0),.037,enamel)
                    rod(pin,pin+V(.15,.70,.0),.018,copper)
                    cylinder(pin,.092,.07,brass,PI*.5)
                    rod(pin,pin+V(.67*sin(time*.105),.67*cos(time*.105),.05),.013,copper)
                    for(k in listOf(-1.0,1.0)) {
                        box(V(1.491*k,1.581,1.467),.11,2.83,.165,edge)
                        box(V(1.68*k,1.551,.0),.064,2.10,1.61,deep)
                        for(j in 0..11)box(V(1.729*k,.616+.169*j,.0),.11,.062,1.64,ledge,roll=.5*k)
                    }
                    rod(V(1.18,3.15,.0),V(1.18,5.77,.0),.037,silver)
                    val flag = M(0xf25239,rough=.73)
                    for(i in 0..9) {
                        fun ribbon(j:Int,d:Double) = V(1.18-.19*j,5.57-.025*j+.071*sin(.79*j-time*3.1)+d,
                            .115*sin(.91*j-time*3.22))
                        val strip=if(i==2 || i==5) edge else flag
                        quad(ribbon(i,.0),ribbon(i+1,.0),ribbon(i+1,-.46+.027*(i+1)),ribbon(i,-.46+.027*i),strip)
                    }
                }
            }
        }
        harbourBase(index,detailed,yEye,ivory)
    }

    /** Shared by every house: the waterline sill, the drowned piers and one lamp per track. */
    private fun Stage.harbourBase(g:Int, detailed:Boolean, yEye:Double, ivory:M) {
        val deep = M(nc(0x28607a,0x0e2537))
        val faded = M(nc(0x488795,0x172f44),rough=.48,art=-20)
        // Each tiny underwater light is one track. The central bay remains open through the dive.
        box(V(.0,.45,.075),13.35,.36,.62,ivory)
        for(side in listOf(-1.0,1.0)) {
            box(V(side*(4.04+shutterTravel()),-3.53,-.41),4.84,7.84,.85,faded)
            box(V(side*(4.08+shutterTravel()),-2.64,.041),4.35,5.15,.12,deep)
            if(yEye > -.86 || !detailed) {
                val count = size(g)
                val tall = ceil(count/20.0).toInt()
                for(j in 0 until tall) {
                    for(i in 0..9) {
                        val k = i + (if(side>0) 10 else 0) + 20*j
                        if(k>=count) break
                        val day = M(blend(0x1691a1,0xbaf8e9,n(k+29)),unlit=.56,emission=.25)
                        val pane = if(k%4!=1) nm(day,lamp) else day
                        panel(V(side*(2.18+i*.416),-.49-.794*j,.114),.341,.596,pane)
                    }
                }
            }
        }
        if(detailed) {
            sash()
            if(focus>.30) {
                box(V(.0,-9.33,-.44),12.91,4.24,.93,faded)
                if(focus<.86) facadeWeeds()
                box(V(.0,-6.44,-.48),3.7,2.03,.85,enamel)
                box(V(.0,-7.33,.11),12.98,.22,.41,enamel)
                for(k in -3..3) {
                    box(V(1.94*k,-9.81,.02),.36,4.92,.54,faded)
                    box(V(1.94*k,-7.61,.047),.48,.48,.53,enamel)
                }
                for(side in listOf(-1.0,1.0)) {
                    val x=side*1.35
                    box(V(x,-6.53,.126),.18,1.64,.41,enamel)
                    rod(V(x,-7.07,.23),V(x,-6.07,.61),.064,brass)
                    cylinder(V(x,-6.089,.643),.076,.031,brass,PI*.5)
                }
            }
        }
    }

    private fun Stage.bayWindow(x:Double,y:Double,seed:Int,sun:Double,edge:M) {
        val sash=M(nc(0xabcac2,0x4e6e74),.38,.33,art=-22)
        val bronze=M(0x425969,.39,.24)
        val linen=M(nc(0xffdfad,0xac986c),rough=.67,unlit=.23)
        val day=nc(0xc7fbff,0xffcd80)
        val glint=M(day,alpha=.29,unlit=.86,shadow=false)
        val slat=n((seed+501)/3*7)
        box(V(x,y-.65,.221),.782,.052,.108,sash)
        box(V(x+.039,y-.10,.218),.035,1.19,.105,bronze)
        box(V(x+.05,y-.10,.271),.012,1.19,.011,sash)
        box(V(x+.086,y-.109,.262),.081,.031,.046,edge)
        panel(V(x,y+.62,.174),.755,.169,M(blend(0x193345,0x6f9fb0,sun),rough=.21))
        if(slat>.47) {
            val rows=2+((.15*sun+.85*slat)*5.0).toInt()
            for(k in 0..rows) {
                val v=y+.373-.077*k
                box(V(x,v,.184),.735,.049,.037,linen,pitch=.46)
            }
            rod(V(x+.28,y+.409,.201),V(x+.28,y+.21-.079*rows,.201),.005,edge)
        } else {
            // Tiny vaulted classroom interiors with silhouettes behind the glass.
            if(sun<.61) {
                box(V(x-.102,y-.415,.183),.47,.039,.025,bronze)
                for(k in listOf(-1,1))
                    box(V(x-.1+.179*k,y-.541,.187),.021,.25,.021,bronze)
                box(V(x+.17,y-.324,.186),.226,.113,.028,bronze)
                box(V(x+.121,y-.486,.186),.019,.28,.031,bronze)
            } else {
                val a=V(x-.34,y+.371,.188)
                val b=a+V(.13+.18*sun,.0,.0)
                quad(a,b,b+V(-.092,-.94,.0),a+V(.0,-1.019,.0),M(0xdad7bf,alpha=.69))
            }
        }
        val d=.032+n(seed+931)*.15
        quad(V(x+.01,y+.42,.211),V(x+.01+d,y+.42,.211),
            V(x+.35,y-.14,.211),V(x+.35-d,y-.14,.211),glint)
        box(V(x,y-.758,.226),.767,.022,.071,edge)
        if(sun<.25) {
            val trail=M(0x9a684a,alpha=.53,shadow=false)
            for(j in 0..2) {
                val p=V(x+.116*j-.067,y-.93,.013)
                tri(p,p+V(.063,.0,.0),p+V(.028,-.294*n(seed+j),.0),trail)
            }
        }
    }

    private fun Stage.rooftop(side:Double,h:Double,g:Int) {
        val ceramic=M(0xe9dec0,rough=.62,art=-22)
        val pipe=M(0x578b8a,.48,.42,art=-22)
        // Split outdoor heat exchangers, fluted grills and a braided pipe run.
        group(V(1.11*side,h+.34,-.40)) {
            for(i in 0..1) {
                val x=i*1.27*side
                box(V(x,.46,.0),1.15,.88,.57,ceramic)
                cylinder(V(x-.079,.456,.30),.331,.048,rubber,PI*.5)
                for(k in -4..4) {
                    val w=sqrt(.118-.0052*k*k)
                    rod(V(x-.079-w,.456+.071*k,.33),V(x-.079+w,.456+.071*k,.33),.012,pipe)
                }
                for(k in 0..4) box(V(x+.402,.393+.061*k,.29),.173,.031,.017,pipe)
                cylinder(V(x-.079,.456,.349),.068,.031,ceramic,PI*.5)
                rod(V(x,.0,.0),V(x,.44,-.71),.055,copper)
            }
            for(k in 0..2) rod(V(-2.7,.31+k*.075,.0),V(.0,.31+k*.075,.0),.031,pipe)
        }
        for(k in 0..3) {
            val x=side*(if(k<2) -5.58+k*1.08 else 1.72*k)
            group(V(x,h+.44,.17)) {
                box(V(.0,.0,.0),1.33,.266,.51,M(0xad744c,art=-22))
                leafSpray(870+g*13+k,.81,if(k==0) 1.58 else .70,61)
            }
        }
        for(i in 0..3) {
            val x=-5.17+i*3.12
            val y=if(i==1 || i==2) h-2.34 else h
            group(V(x,y-.12,.57)) { vine(319+i,1.31+.91*n(i),16) }
        }
    }

    private fun Stage.leafSpray(seed:Int,w:Double,h:Double,count:Int) {
        val shade=nc(0x184a50,0x083448)
        val green=nc(0x659344,0x37755d)
        val lit=nc(0xe5e788,0x4d9571)
        for(k in 0 until count) {
            val r=seed+6*k
            val x=(n(r)*2.0-1)*w
            val y=h*n(r+1)*sqrt(1.0-.89*x*x/(w*w))
            val z=(n(r+2)-.5)*w*.62
            val p=V(x+.05*sin(time*1.31+3.6*x)*y,y,z)
            val apex=p+V((n(r+3)-.51)*.33,.094+.153*n(r+4),.05)
            val c=blend(shade,green,min(1.0,.19+.72*y/h+.29*n(r+5)))
            val edge=blend(c,lit,n(r+4)*y/h)
            if(k%3==1) rod(V(x*.32,.0,.0),p,.013,M(shade))
            val a=V(.084,.052,.031)
            quad(p-a,apex,p+a,p+V(.0,-.128,.04),M(edge,rough=.73,unlit=.36))
        }
    }

    private fun Stage.vine(seed:Int,h:Double,count:Int) {
        var p=V(.0,.0,.0)
        for(j in 1..count) {
            val y=j.toDouble()/count
            val q=V(.094*sin(y*6.3+seed)+.054*sin(time+y*4.7),-h*y,.04*sin(j*.95))
            rod(p,q,.012,M(0x3e6952))
            val v=if(j%2==0) 1.0 else -1.0
            val a=q+V(v*(.058+.10*n(j+seed)),-.128,.085)
            val c=nc(blend(0x3d6955,0xb5c969,n(j+seed+2)),0x2b6352)
            quad(q,q+V(v*.113,.0,.04),a,q+V(-.014*v,-.094,.037),M(c,unlit=.24))
            p=q
        }
    }

    private fun Stage.facadeWeeds() {
        for(side in listOf(-1.0,1.0)) group(V(side*2.21,-.05,.16)) {
            vine(if(side>0) 17 else 106,1.74,19)
            for(k in 0..4) {
                val x=side*(.064+.112*k)
                val y=-3.6-.47*k
                val paint=M(0xb8cfc3,.17,.43,art=-20)
                box(V(x,y,.044),.049,.55,.044,paint)
                box(V(x,y-.26,.044),.34,.069,.092,paint)
            }
        }
    }

    // The frame and both masonry piers share their travel through the dive.
    private fun Stage.shutterTravel() = if(wide) 3.70*smooth(.40,.994,focus)
        else .39*smooth(.61,.994,focus)

    private fun Stage.sash() {
        val frame=M(nc(0x6cb0ae,0x326574),.46,.28,art=-20)
        val rim=M(0xbaeeeb,.39,.21,art=-22)
        for(i in listOf(-1.0,1.0)) {
            group(V(i*shutterTravel(),.0,.0)){
                box(V(i*1.70,-2.83,-.007),.25,6.34,.38,frame)
                box(V(i*1.589,-2.77,.06),.082,6.20,.53,enamel)
                box(V(i*1.551,-2.77,.257),.042,6.16,.057,rim)
                box(V(i*1.573,-2.77,.337),.028,6.16,.034,brass)
                for(j in 1..6) cylinder(V(i*1.593,-.823*j,.342),.028,.025,silver,PI*.5)
            }
            box(V(i*.753,-.239,.09),.053,.97,.27,frame)
        }
        val extra=if(wide)7.30*smooth(.40,.994,focus) else .0
        box(V(.0,-.759,.026),3.37+extra,.108,.42,enamel)
        box(V(.0,-.718,.236),3.28+extra,.051,.038,rim)
        box(V(.0,-.804,.234),3.24+extra,.025,.031,brass)
        box(V(.0,-5.99,-.06),3.8+extra,.46,1.4,frame)
        // Same circular amber window catch is visible from the pier and inside the room.
        cylinder(V(.0,-.75,.259),.166,.081,enamel,PI*.5)
        ring(V(.0,-.75,.309),.131,.022,brass,PI*.5)
        cylinder(V(.0,-.75,.318),.088,.041,lamp,PI*.5)
        glow(V(.0,-.75,.36),.52,0xffcf67,.39)
        if(focus>.46) windowCatch()
    }

    private fun Stage.bolt(p:V,r:Double,a:Double=.0) {
        cylinder(p,r,.48*r,brass,PI*.5)
        cylinder(p+V(.0,.0,.25*r),.736*r,.26*r,silver,PI*.5)
        box(p+V(.0,.0,.404*r),1.18*r,.136*r,.068*r,rubber,roll=a)
    }

    private fun Stage.barnacles(seed:Int,p:V,r:Double,nShells:Int) {
        for(k in 0 until nShells) {
            val a=2.4*k
            val s=sqrt(k.toDouble())*r*1.32
            val v=p+V(s*cos(a),s*sin(a)*.56,.0)
            val size=r*(.47+.67*n(seed+3*k))
            val m=M(blend(0x897854,0xffefd1,n(seed+3*k+1)),rough=.65,unlit=.21)
            val q=v+V(.04*size,.14*size,.71*size)
            ellipsoid(v,size,size*.87,.94*size,m,roll=a)
            cylinder(q,.46*size,.49*size,rubber,PI*.5)
            for(j in 0..4) {
                val d=V(cos(1.257*j+a),sin(1.257*j+a),.0)
                rod(v+d*(.93*size),q+d*(.51*size),.146*size,m)
            }
        }
    }

    private fun Stage.windowCatch() {
        val aged=M(nc(0xa87d47,0x426960),.59,.31,art=-22)
        val glass=M(0x8ae9ef,.18,.092,alpha=.322,emission=.095,shadow=false)
        group(V(.0,-.75,.348)) {
            // Gasketed ship's lantern with a domed lens, machine-turned bezel and guard.
            cylinder(V(.0,.0,-.072),.208,.079,enamel,PI*.5)
            ring(V(.0,.0,-.031),.198,.009,brass,PI*.5)
            ring(V(.0,.0,-.012),.163,.013,aged,PI*.5)
            ring(V(.0,.0,.001),.125,.007,copper,PI*.5)
            for(k in 0 until 12) {
                val a=k*TAU/12
                bolt(V(.176*cos(a),.176*sin(a),-.006),.011,a+.26)
            }
            ellipsoid(V(.0,.0,.0),.107,.107,.067,glass)
            for(k in -1..1) {
                val x=k*.054
                val extent=sqrt(.117*.117-x*x)
                for(j in -7..6) {
                    fun guard(v:Int)=V(x,extent*sin(v*PI/14),.005+.628*extent*cos(v*PI/14))
                    rod(guard(j),guard(j+1),.0036,aged)
                }
            }
            for(j in -7..6) {
                fun arc(k:Int)=V(.117*sin(k*PI/14),.0,.007+.075*cos(k*PI/14))
                rod(arc(j),arc(j+1),.005,brass)
            }
            ellipsoid(V(-.037,.048,.061),.023,.006,.004,foam,roll=.71)
            for(s in listOf(-1.0,1.0)) {
                val wing=V(s*.481,.0,-.071)
                val end=V(s*.153,.0,-.071)
                val thick=V(.0,.092,.0)
                quad(end+thick,wing+thick*.27,wing-thick*.27,end-thick,aged)
                for(k in -1..1) rod(end+V(.0,.041*k,.011),wing+V(.0,.012*k,.01),.005,brass)
                cylinder(wing,.044,.046,enamel,PI*.5)
                bolt(wing+V(.0,.0,.027),.026,s*.55)
                for(k in 0..3) box(V(s*(.91+.052*k),.0,-.059),.023,.101,.114,aged)
                rod(V(.87*s,-.072,-.068),V(1.132*s,-.072,-.068),.024,copper)
                for(k in 0..2) {
                    val at=V((.83+.153*k)*s,.054,-.083)
                    bolt(at,.017,s*.81)
                }
            }
            glow(V(.0,.0,.087),.33,0xf7cc6a,.33)
        }
        for(s in listOf(-1.0,1.0)) {
            rod(V(.754*s,-.653,.213),V(.754*s,.0,.213),.014,brass)
            box(V(1.451*s,-.774,.265),.148,.247,.104,enamel)
            for(k in listOf(-1,1)) bolt(V(1.457*s,-.774+.071*k,.327),.019,s*k)
            for(k in 0..2) {
                cylinder(V(1.508*s,-1.21+.063*k,.262),.043,.057,if(k==1) aged else silver)
            }
            group(V(1.34*s,-.826,.239),scale=.49) { vine(if(s<0) 388 else 192,.811,9) }
        }
        barnacles(213,V(-1.292,-.733,.27),.024,9)
        barnacles(128,V(1.409,-.791,.336),.021,7)
        barnacles(486,V(.572,-.771,.29),.014,4)
    }

    private fun Stage.bridge() {
        // The chord between two neighbouring classroom wings.
        val post = M(0x385f72,.28,.49)
        val cap = M(0xf1dfc3,.16,.45)
        val girder = M(nc(0x468c9f,0x23587a),.34,.34)
        group(V(8.02,.0,-3.03),yaw=PI/games.coerceAtMost(18)) {
            box(V(.0,1.16,.0),5.8,.34,1.77,post)
            box(V(.0,1.37,.0),5.9,.14,1.81,cap)
            for(i in listOf(-1,1)) {
                box(V(i*1.43,-.72,.0),.56,3.48,1.02,girder)
                box(V(.0,2.76,i*.78),6.2,.15,.16,girder)
                rod(V(-3.10,1.91,i*.78),V(3.10,1.91,i*.78),.033,cap)
                for(k in -3..3) {
                    rod(V(k*.97,1.33,i*.78),V(k*.97,2.76,i*.78),.052,girder)
                    if(k<3) rod(V(k*.97,if(k%2==0) 1.36 else 2.74,i*.78),
                        V((k+1)*.97,if(k%2==0) 2.74 else 1.36,i*.78),.052,girder)
                }
            }
        }
    }

    private fun Stage.quay(eye:V) {
        val drain = M(nc(0x345365,0x102231),.43,.37,art=-22)
        val rope = M(nc(0xdfba81,0x545970),rough=.83)
        val post = M(nc(0x827e76,0x273746),rough=.76,art=-22)
        val cable = M(0x122330,.23,.44)
        val slide = lane - floor(lane)
        if(eye.z>31.9) {
            box(V(10.2,.53,34.14),41.0,.52,2.25,M(0x575c60,rough=.91,art=-22))
            for(k in 0..4) box(V(10.2,.82,33.26+.43*k),41.0,.11,.40,
                M(nc(0x89553c,0x253146),wood=.94))
            for(y in listOf(1.48,2.55)) rod(V(-14.0,y,33.12),V(32.0,y,33.12),.069,drain)
            for(k in -1..1) {
                val x=12.99+(k-slide)*15.36
                if(abs(x-10.25)<6.9) group(V(x,.87,33.61),yaw=-.26,roll=-.018,scale=1.27) { bicycle() }
            }
            for(i in -3..7) {
                val x=8.64+(i-4.0*slide)*3.84
                if(abs(x-10.5)>7.4) continue
                cylinder(V(x,1.68,33.12),.094,1.82,drain)
                cylinder(V(x,.98,33.12),.151,.24,copper)
                cylinder(V(x,2.58,33.12),.120,.091,brass)
                for(j in 0..3) cylinder(V(x,1.71+.094*j,33.12),.102,.042,if(j%2==0) copper else rope)
                box(V(x,.91,33.12),.38,.064,.38,drain)
                for(s in listOf(-1,1)) cylinder(V(x+.136*s,.969,33.236),.031,.052,brass)
                if(i%4!=0) continue
                group(V(x,1.93,33.42),roll=-.185) {
                    val life = M(0xf55932,.07,.33,art=-22)
                    val band = M(0xffefcf,.04,.47,art=-22)
                    ring(V(.0,.0,.0),.557,.156,life,PI*.5)
                    for(j in 0..3) {
                        val a=TAU*(j+.5)/4
                        group(V(.557*sin(a),.557*cos(a),.0),roll=-a) {
                            rod(V(-.112,.0,.0),V(.112,.0,.0),.168,band)
                        }
                    }
                    var old=V(.0,.749,.0)
                    for(j in 1..36) {
                        val a=TAU*j/36
                        val r=.727+.020*cos(a*4)
                        val next=V(sin(a)*r,cos(a)*r,.012)
                        rod(old,next,.016,rope)
                        old=next
                    }
                    for(k in -2..2) rod(V(.017*k,.38,.163),V(.017*k,.718,.163),.013,rope)
                    var oldKnot=V(.0,.43,.159)
                    for(j in 0..27) {
                        val q=j*.27
                        val next=V(.069*sin(q),.52+.054*cos(q),.164+.011*q)
                        rod(oldKnot,next,.016,rope)
                        oldKnot=next
                    }
                    for(j in 0..1) {
                        var end=oldKnot
                        for(k in 1..11) {
                            val p=V(.07*sin(k*.34+time*.64+j),.51-k*(.042+.018*j),.197+.045*cos(k*.36+j))
                            rod(end,p,.016,rope)
                            end=p
                        }
                    }
                }
            }
        }
        if(eye.z>24.0) {
            for(i in -1..1) {
                val x=1.35+14.1*(i-slide)
                if(abs(x-5.29)<10.0) group(V(x,.0,18.35),yaw=.32) { causeway() }
            }
        }
        // Ceramic insulators, three independently sagging lines, a lower service feed.
        for(i in -1..2) {
            val x=3.37+(i-slide)*15.6
            if(x>17.3 || x< -15.0) continue
            val z=26.1
            if(x> -1.0) {
                cylinder(V(x,7.24,z),.119,16.9,post)
                for(y in listOf(14.89,13.51)) {
                    box(V(x,y,z),2.12,.095,.102,drain)
                    for(j in listOf(-1,1)) {
                        rod(V(x,y-.56,z),V(x+j*.79,y,z),.039,drain)
                        cylinder(V(x+j*.86,y+.143,z),.094,.195,silver)
                        cylinder(V(x+j*.86,y+.186,z),.107,.037,foam)
                    }
                }
                cylinder(V(x+.248,12.50,z),.242,1.12,drain)
                cylinder(V(x+.248,13.10,z),.273,.10,silver)
                for(k in 0..8) cylinder(V(x+.248,12.06+.112*k,z),.252,.023,post)
                rod(V(x-.24,11.91,z),V(x+.624,11.91,z),.062,drain)
                for(k in 0..2) {
                    val t=x-.063+k*.211
                    for(j in 0..2) cylinder(V(t,13.14+j*.066,z),.065-.009*j,.044,silver)
                    var p=V(t,13.29,z)
                    for(j in 1..11) {
                        val u=j/11.0
                        val q=V(mix(t,x+.86,u)+.24*sin(6.28*u),13.26+.56*u+.11*sin(3.14*u),z+.23*sin(3.14*u))
                        rod(p,q,.016,cable)
                        p=q
                    }
                }
                for(k in 0..1) {
                    val y=10.33+.68*k
                    cylinder(V(x,y,z),.137,.126,drain)
                    box(V(x+.228,y,z),.43,.053,.088,drain)
                    cylinder(V(x+.427,y+.056,z),.054,.133,silver)
                }
                rod(V(x-.107,.48,z+.096),V(x-.107,11.89,z+.096),.026,drain)
                for(k in 0..9) {
                    val y=1.28+.124*k
                    cylinder(V(x,y,z),.135,.115,if(k%2==1) brass else cable)
                }
                for(k in 0..3) {
                    val a=V(x-.13,10.32+.27*k,z+.16)
                    var p=a
                    for(l in 1..16) {
                        val theta=l*TAU/16
                        val q=a+V(.214*sin(theta),.28*(cos(theta)-1.0),.031)
                        rod(p,q,.016,cable)
                        p=q
                    }
                }
                for(j in 0..4) cylinder(V(x,8.92+j*.86,z),.134,.077,drain)
            }
            for(j in 0..3) {
                fun line(k:Int):V {
                    val u=k/16.0
                    val sag=4.0*u*(1-u)
                    return V(x+(if(j%2==0) -.86 else .86)+15.6*u,
                        (if(j<=1) 15.13 else 13.75)-sag*(if(j%2==1) 1.55 else .99),
                        z+.21*sag*sin(.6*time+.2*j))
                }
                for(k in 0..15) rod(line(k),line(k+1),if(j%2==0) .022 else .014,cable)
            }
        }
    }

    private fun Stage.bicycle() {
        val blue=M(0x65b9ba,.51,.27,art=-22)
        val chrome=M(0xd3dfd6,.75,.21)
        val saddle=M(0x934328,.33,.34,art=-22)
        val hub=V(-.13,.325,.0)
        val seat=V(-.311,.89,.0)
        val stem=V(.32,.714,.0)
        for(s in listOf(-1.0,1.0)) {
            val center=V(.552*s,.362,.0)
            ring(center,.327,.033,rubber,PI*.5)
            ring(center,.296,.011,chrome,PI*.5)
            ring(center,.312,.006,creamTyre,PI*.5)
            cylinder(center,.046,.118,chrome,PI*.5)
            for(k in 0..17) {
                val a=TAU*k/18.0
                val p=center+V(.296*cos(a),.296*sin(a),.0)
                rod(center+V(.025*sin(a),-.025*cos(a),if(k%2==0) -.04 else .04),p,.0037,chrome)
            }
            for(k in -8..7) {
                fun f(j:Int)=center+V(.383*sin(j*.162),.383*cos(j*.162),.0)
                rod(f(k),f(k+1),.018,blue)
            }
            for(k in listOf(-1,1)) {
                val o=V(.0,.0,.059*k)
                rod(center+o,(if(s<0) seat else stem)+o,.016,blue)
                if(s<0) rod(center+o,hub+o,.013,blue)
            }
        }
        rod(seat,hub,.024,blue)
        rod(hub,stem,.026,blue)
        rod(V(.279,.558,.0),V(-.214,.582,.0),.019,blue)
        rod(stem,V(.256,1.037,.0),.022,chrome)
        rod(V(.255,1.048,-.207),V(.255,1.048,.207),.017,chrome)
        rod(V(.259,1.052,.201),V(.133,1.041,.217),.026,saddle)
        rod(V(.259,1.052,-.201),V(.133,1.041,-.217),.026,saddle)
        ellipsoid(seat,.161,.047,.093,saddle,roll=-.068)
        ring(hub+V(.0,.0,.072),.10,.013,chrome,PI*.5)
        for(k in listOf(-1,1)) {
            val p=hub+V(.067*k,-.154*k,.1*k)
            rod(hub,p,.016,chrome)
            box(p,.106,.037,.105,rubber)
            rod(hub+V(.0,.093*k,.073),V(-.552,.35+.042*k,.073),.008,rubber)
        }
        box(V(-.64,.784,.0),.42,.028,.18,chrome)
        rod(V(-.81,.784,.0),V(-.55,.362,.045),.013,chrome)
        cylinder(V(-.85,.769,.0),.043,.062,M(0xea6245,.41,.21),roll=PI*.5)
        val wicker=M(0xb98549,.14,.57,art=-22)
        for(k in 0..4) {
            val x=.551
            val y=.802+.053*k
            val w=.152+.012*k
            for(s in listOf(-1,1)) {
                rod(V(x-w,y,s*w),V(x+w,y,s*w),.009,wicker)
                rod(V(x+s*w,y,-w),V(x+s*w,y,w),.009,wicker)
            }
        }
        for(k in -4..4)for(s in listOf(-1,1))
            rod(V(.551+.037*k,.796,.153*s),V(.551+.049*k,1.022,.201*s),.007,wicker)
        group(V(.53,.854,.0)) { leafSpray(4913,.239,.41,53) }
        for(i in 0..4) {
            val p=V(.37+.082*i,1.16+.117*n(333+i),.176*n(409+i))
            for(j in 0..5) {
                val a=j*TAU/6
                ellipsoid(p+V(.04*sin(a),.04*cos(a),.0),.018,.035,.021,creamTyre,roll=-a)
            }
            ellipsoid(p+V(.0,.0,.016),.026,.026,.021,brass)
        }
    }
    private val creamTyre=M(0xffedbb,rough=.58)

    private fun Stage.causeway() {
        val amber=M(0xf4963f,.22,.39,art=-22)
        val cement=M(0x7b8986,rough=.88,art=-22)
        val paint=M(0xcbd4be,.31,.33,art=-22)
        box(V(-2.24,-.403,.0),5.4,.951,1.65,cement,roll=-.068)
        for(i in 0..4) {
            val p=V(-4.18+1.11*i,.29-.066*i,.0)
            cylinder(p,.054,1.33,paint)
            cylinder(p+V(.0,.637,.0),.074,.086,amber)
        }
        for(y in listOf(.211,.713))
            rod(V(-4.63,y+.22,.0),V(.62,y-.09,.0),.058,paint)
        group(V(-.9,.0,.16),roll=.091) {
            cylinder(V(.0,1.18,.0),.062,2.43,amber)
            cylinder(V(.0,2.32,.0),.384,.086,amber,PI*.5)
            cylinder(V(.0,2.32,.062),.338,.074,M(0x96c2cc,.79,.13),PI*.5)
            panel(V(.0,2.36,.114),.414,.046,M(0xf1faff,alpha=.68),roll=.51)
            box(V(.0,1.53,.0),.263,.406,.142,paint)
            for(i in 0..2)box(V(.0,1.38+.12*i,.079),.17,.041,.041,amber,roll=.32)
            for(i in 0..5) cylinder(V(.0,.141+i*.134,.0),.073,.098,if(i%2==0) rubber else brass)
        }
        group(V(-1.63,.146,-.15)) { leafSpray(2817,.883,.851,84) }
        for(k in 0..3) {
            val j=(k*.225+time*.122)%1.0
            ring(V(.251,.037,.0),.34+j*.74,.014,M(0xb8fef9,alpha=.56*(1-j),unlit=.91,shadow=false))
        }
    }

    /** Intersect rays to the mirrored façade with the water, then shear the reflected
     * windows separately in strips. The reflection foreshortens with the diving camera. */
    private fun Stage.sea(eye:V,wet:Double) {
        val deep=nc(0x005c98,0x061737)
        val aqua=nc(0x28d9ce,0x096277)
        val sea=1.0-smooth(.73,1.0,wet)
        box(V(.0,-12.14,-20.0),240.0,.30,230.0,M(deep,unlit=.88,shadow=false))
        for(i in 0..42) {
            val z=if(i==0) -116.0 else -23.0+i*2.0
            val back=if(i==0) -21.0 else z+2.0
            val c=blend(deep,aqua,smooth(-28.0,40.0,z)*.89)
            val a=mix(.92,.65,smooth(-8.0,6.0,z))*sea
            quad(V(-96.0,.0,z),V(96.0,.0,z),V(96.0,.0,back),V(-96.0,.0,back),
                M(c,rough=.19,alpha=a,unlit=.85,shadow=false,art=-21))
        }
        if(eye.y<.12) return
        val count = if(eye.y>5.0) 537 else 278
        val wind = atan2(eye.x,eye.z)
        val look = V(-sin(wind),.0,-cos(wind))
        val right = V(cos(wind),.0,-sin(wind))
        val att=smooth(.12,2.0,eye.y)
        val glitter=nc(0xffffdb,0xbaffff)
        for(i in 0 until count) {
            val k=i*9+41
            val d=mix(max(1.15,eye.y*1.41),eye.z*1.18,n(k).pow(1.61))
            val u=n(k+1)+lane*8.9/d+.003*sin(.81*time+k)
            val across=(u-floor(u)-.5)*.54
            val p=V(eye.x,.030+.013*sin(k+.53*time),eye.z)+look*d+right*(across*d)
            val specular=smooth(.125,.0,abs(across-.11))
            val t=(.5+.5*sin(5.9*k+time*(.79+2.4*n(k+3)))).pow(2.8)
            val white=(specular*(.4+t)+n(k+6)*.53)
            val alpha=att*(.22+min(.76,white*.71))
            val color=if(white>.69) glitter else if(n(k+8)>.37)
                blend(aqua,nc(0xb3fdfe,0x64abb9),white) else deep
            val skin=M(color,alpha=alpha,emission=if(white>.88) .53 else .0,unlit=1.0,shadow=false)
            val a=(.061+n(k+4)*.52)*(1.0+.83*t)
            val b=.031+n(k+2)*.143
            val r=right*(a*.5)
            val l=look*(b*.5)
            quad(p-r,p+l+r*.4,p+r,p-l-r*.29,skin)
            if(white>1.01 && t>.66 && i%3!=1) {
                val flash=V(p.x,p.y+.076,p.z)
                glow(flash,.68*t,glitter,.52*att)
                val glint=M(glitter,unlit=1.0,alpha=t*att,emission=.65,shadow=false)
                panel(flash,.016,.279*t,glint,wind,roll=-.12)
                panel(flash,.42*t,.015,glint,wind,roll=-.12)
            }
        }
    }

    private fun Stage.underside(eye:V) {
        // As the surface goes overhead, looking up through it still catches daylight.
        val clear=nc(0xc2fff4,0x5fa1c4)
        val deep=nc(0x32b7c8,0x0d426c)
        val strength=smooth(-.02,-.76,eye.y)
        val p=V(.0,.0,.0)
        val half=V(13.0,.0,.0)
        val behind=V(.0,.0,eye.z+.42)
        quad(p-half,p+half,p+half+behind,p-half+behind,
            M(deep,unlit=1.0,alpha=strength,shadow=false,art=-21))
        val rows=if(eye.z>10.0) 17 else 6
        for(i in 0 until rows) {
            val z=.23+i*.52
            for(k in 0..7) {
                val x=7.0*n(1931+8*i+k)-3.0
                val w=.3+.99*n(2271+8*i+k)
                val surface=V(x,-.023,z+.24*sin(1.7*x+.83*time+.27*i))
                val a=V(w,.0,.085*sin(time*.49+k))
                val b=V(.0,.0,.041+.18*n(512+i+k))
                quad(surface-a,surface+b,surface+a,surface-b,
                    M(clear,unlit=1.0,alpha=strength*(.16+.61*n(i+5*k)),shadow=false))
            }
        }
    }

    private fun Stage.crossing(eye:V) {
        val edge=smooth(1.85,.54,abs(eye.y))
        val depth=2.6
        val centre=V(eye.x*(1-depth/eye.z),.0,eye.z-depth)
        fun lip(i:Int,drop:Double,shift:Double):V {
            val x=(i-22)*.042
            return centre+V(x,.041*sin(x*6.73+time*1.29)+.012*sin(x*19.0-time)-drop,
                .19*cos(5.3*x+time)+shift)
        }
        for(i in 0..43) {
            for(k in 0..2) {
                val tint=when(k){0->0xf0ffed;1->0x75efe4;else->0x1e8cb7}
                val lower=when(k){0->.018;1->.051;else->.12}
                val upper=when(k){0->.0;1->.018;else->.051}
                val water=M(tint,unlit=.91,alpha=edge*(.82-.21*k),shadow=false)
                quad(lip(i,upper,.0),lip(i+1,upper,.0),lip(i+1,lower,-.02),lip(i,lower,-.02),water)
            }
            if(i%6==1) glow(lip(i,.0,.051),.31,0xa2fffc,edge*.25)
        }
    }

    private fun Stage.conservatory() {
        val close=focus>.45
        val oak=M(nc(0x315c69,0x172940),rough=.37,wood=.65,art=-20)
        val steel=M(nc(0x348790,0x154054),.36,.34,art=-22)
        val paint=M(nc(0x9cdbcc,0x235a68),.25,.39,art=-20)
        box(V(.0,-6.02,-3.45),10.6,.28,7.1,oak)
        box(V(.0,-.051,-3.46),10.6,.22,7.1,paint)
        // The opposite window opens onto the sunlit water beyond the building.
        val top=nc(0xc3fff4,0x3abba9)
        val bottom=nc(0x064f79,0x041933)
        for(i in 0..37) {
            val v=i/37.0
            val colour=blend(top,bottom,v.pow(.80))
            panel(V(.0,.31-v*8.2,-8.65),13.3,.228,M(colour,unlit=1.0,emission=.17,shadow=false))
        }
        glow(V(1.71,-.69,-7.45),4.2,nc(0xffefba,0x71fffa),.40)
        box(V(.0,-5.06,-6.64),10.5,1.79,.29,oak)
        box(V(.0,-4.13,-6.49),10.7,.12,.54,paint)
        for(k in -2..2) {
            val x=.49+1.94*k
            box(V(x,-2.16,-6.51),.13,4.10,.25,steel)
            box(V(x+.066,-2.15,-6.37),.028,4.10,.048,paint)
            box(V(x-.967,-2.14,-6.58),.042,4.10,.078,steel)
        }
        for(h in listOf(-.43,-1.62,-3.83)) {
            box(V(.0,h,-6.45),10.6,.097,.27,steel)
            box(V(.0,h+.05,-6.42),10.6,.031,.25,paint)
        }
        if(close) {
            shafts()
            fish()
            manuscript()
            if(focus>.59) musicRoom()
            // The current lifts the hem of the old window curtain.
            val linen=M(nc(0xe6fbe8,0x6faeb7),alpha=.31,unlit=.45,shadow=false)
            fun cloth(i:Int,j:Int):V {
                val t=j/10.0
                return V(-2.91+i*.127 + t*t*(.45+.38*sin(2.37*t-.81*time)),
                    -.19-3.04*t+.24*sin(i*.29+.78*time)*t*t,
                    -5.42+.17*sin(i*1.48+2.9*t)+t*.46*sin(time*.71+4.7*t))
            }
            for(i in 0..8) {
                for(j in 0..9) quad(cloth(i,j),cloth(i+1,j),cloth(i+1,j+1),cloth(i,j+1),linen)
                rod(cloth(i,10),cloth(i+1,10),.018,paint)
            }
        }
        piano(close)
        rail(close)
    }

    private fun Stage.musicRoom() {
        val wood=M(nc(0x584f43,0x132c42),.17,.49,wood=.82,art=-20)
        val frame=M(nc(0x377980,0x153843),.26,.44,art=-22)
        val paper=M(nc(0xb6d6c4,0x87aaa6),rough=.58,art=-20)
        // Panelling, suspended conduit and high vent visible through the bay.
        for(i in -7..7) {
            box(V(.39*i,-.207,-3.28),.018,.053,6.15,frame)
            box(V(.39*i,-5.856,-3.28),.017,.042,6.15,frame)
            box(V(.39*i,-4.96,-6.28),.336,1.39,.14,wood)
        }
        for(i in 0..3) {
            box(V(.0,-.213,-.83-1.42*i),7.5,.107,.126,frame)
            rod(V(-3.33,-.289,-.92-1.42*i),V(3.33,-.289,-.92-1.42*i),.027,brass)
        }
        for(side in listOf(-1.0,1.0)) {
            group(V(1.82*side,-5.829,-4.95),yaw=-.19*side) {
                box(V(.0,.721,.0),1.41,1.47,.62,wood)
                for(k in 0..2) box(V(.0,.23+.53*k,.334),1.27,.421,.119,frame)
                for(k in 0..2) rod(V(-.118,.273+.53*k,.454),V(.118,.273+.53*k,.454),.028,brass)
                for(k in -5..5) {
                    val h=.521+.264*n(619+k)
                    val c=when(k%3){0->paper;1->frame;else->wood}
                    box(V(.102*k,1.465+h*.5,.09),.091,h,.412,c)
                    box(V(.102*k,1.59,.302),.076,.027,.027,brass)
                }
                box(V(.0,2.327,.0),1.42,.077,.64,wood)
                for(k in listOf(-1,1))box(V(.69*k,1.91,.0),.078,.91,.638,wood)
                box(V(.0,2.39,.0),1.49,.053,.72,frame)
            }
            // Abandoned pupil's chair with a bentwood seat and tubular legs.
            group(V(1.48*side,-5.79,-2.61),yaw=.34*side,roll=-.07*side) {
                box(V(.0,.846,.0),.84,.079,.854,wood)
                for(k in listOf(-1,1)) {
                    rod(V(.43*k,.0,.39),V(.373*k,.864,.32),.044,frame)
                    rod(V(.421*k,.0,-.36),V(.365*k,1.73,-.456),.044,frame)
                }
                box(V(.0,1.662,-.459),.87,.299,.061,wood,pitch=-.154)
                for(k in listOf(-1,1))cylinder(V(.328*k,1.629,-.419),.022,.054,brass,PI*.5)
            }
        }
        // Blades of eelgrass pick up the window light behind the moving holders.
        for(i in 0..32) {
            val side=if(i%2==0) -1.0 else 1.0
            val x=side*(.85+1.21*n(i+730))
            val z=-1.61-2.5*n(i+761)
            val h=1.23+1.54*n(i+889)
            val c=M(blend(0x135666,0x458b74,n(311+i)),rough=.36,art=-20)
            fun point(k:Int):V {
                val v=k*.1
                return V(x+v*.31*sin(v*4.61+time*.71+i),-5.86+h*v,z+v*.136*cos(v*6.19+time*.36+i))
            }
            for(j in 0..9) {
                val a=point(j)
                val b=point(j+1)
                val d=V(.032+.027*n(701+i),.0,.012)
                quad(a,b,b+d*(.90-.09*j),a+d*(1.0-.09*j),c)
            }
        }
    }

    private fun Stage.shafts() {
        // Refract the same distant source through the surface into the conservatory.
        // The horizontal component is scaled by the air-to-water index ratio.
        val dx=sun.x/1.333
        val dz=sun.z/1.333
        val depthScale=5.6/sqrt(1.0-dx*dx-dz*dz)
        val beam=directGain*smooth(.0,.33,sun.y)
        val shaft=nc(0xfff6c9,0x71f3ff)
        for(k in 0..6) {
            val x=2.1-k*.694+.16*sin(.57*time+k)
            val z=-1.92-.53*k
            val width=.08+.61*n(3108+k)
            val steer=.036*sin(.41*time+2*k)
            fun ray(u:Double,y:Double):V =
                V(x+width*u*(1.0+y*1.7)-(dx*depthScale+steer)*y,-.16-y*5.6,z-dz*depthScale*y)
            for(i in -5..4) for(j in 0..6) {
                val a=i*.2
                val h=j/7.0
                val edge=cos((i+.5)*PI*.1)
                val brightness=(.152+.045*sin(time*.73+k))*edge*edge*(1.0-.77*h)
                quad(ray(a,h),ray(a+.2,h),ray(a+.2,h+1.0/7),ray(a,h+1.0/7),
                    M(shaft,alpha=brightness*beam,unlit=1.0,emission=.30,shadow=false))
            }
            for(i in 0..7) {
                val t=(time*.029+n(5263+i*17+k))%1.0
                val q=ray(.91*sin(i+.443*time),.75-t*.64)
                val r=.003+.006*n(4190+i*k)
                ellipsoid(q,r,r,r,M(shaft,alpha=.48*beam,emission=.41,unlit=.91,shadow=false))
            }
        }
        // Refracted ribbons on the submerged side of the lintel and on the far panes.
        for(i in 0..18) {
            val x=5.8*n(730+i)-2.9
            val y=-.42-2.7*n(821+i)
            fun lace(k:Int):V {
                val q=.49*k+i
                return V(x+.109*k,y+.062*sin(q+time*.73)+.046*cos(q*2.2-time*.68),-6.32)
            }
            for(j in 0..7) {
                val p=lace(j)
                val q=lace(j+1)
                val d=V(.0,.006+.031*n(i*8+j),.0)
                quad(p,q,q-d,p-d*.81,M(0xacffff,alpha=(.12+.19*n(i*21+j))*(.26+.74*beam),unlit=1.0,shadow=false))
            }
        }
        glow(V(1.20-dx,-1.05,-1.35-dz),1.85,shaft,.22*beam)
    }

    private fun Stage.fish() {
        val koi=M(nc(0xf7953d,0xe7aa5a),emission=.09,unlit=.45)
        val glint=M(nc(0xfff4ce,0xc6e7f7),emission=.10,unlit=.43)
        val shadow=M(0x287484,rough=.31)
        for(i in 0..12) {
            val a=time*.105+n(i+293)*.93+.24*i
            val p=V(2.68*cos(a),-1.17-.86*n(i+300)+.23*sin(2.1*a)+.15*open*sin(i*1.64),-4.63+.91*sin(a))
            val w=.072+.132*n(i+271)
            group(p,yaw=atan2(-.91*cos(a),-2.68*sin(a)),roll=.10*sin(a*2.0),scale=w) {
                val body=if(i%4==0) koi else if(i%3==0) glint else shadow
                val tail=V(-.90,.0,.34*sin(time*5.8+i))
                ellipsoid(V(.06,.0,.0),.86,.301,.17,body)
                ellipsoid(V(.12,-.139,.0),.694,.171,.149,glint)
                tri(V(.12,.24,.0),V(-.38,.40,.0),V(-.49,.14,.0),body)
                tri(tail+V(-.47,.33,.0),tail+V(-.23,.0,.0),V(-.48,.077,.0),body)
                tri(tail+V(-.42,-.30,.0),tail+V(-.23,.0,.0),V(-.48,-.077,.0),body)
                tri(tail+V(-.23,.0,.0),V(-.48,-.083,.0),V(-.48,.083,.0),body)
                for(s in listOf(-1,1)) {
                    val cheek=V(.49,.069,.15*s)
                    ellipsoid(cheek,.069,.065,.023,brass)
                    ellipsoid(cheek+V(.013,.003,.02*s),.045,.041,.017,rubber)
                    val fin=V(-.30,-.21,.23*s)
                    tri(V(.14,.0,.173*s),fin,V(-.24,-.033,.172*s),body)
                    rod(V(.14,.0,.173*s),fin,.011,glint)
                    for(j in -2..1) {
                        fun gill(k:Int)=V(.24+.039*k*k,k*.093,.175*s)
                        rod(gill(j),gill(j+1),.011,if(i%4==0) copper else shadow)
                    }
                }
            }
        }
    }

    private fun Stage.manuscript() {
        val paper=M(nc(0xffedc9,0x8fb5ac),alpha=.94,rough=.82,unlit=.49)
        val ink=M(0x315360,unlit=.33)
        group(V(-.58+.12*sin(time*.29),-1.77+.13*cos(time*.74),-4.72),
            yaw=.5+.23*sin(time*.55),pitch=-.21,roll=-.37+.17*sin(time*.47)) {
            fun page(x:Double,y:Double)=V(x,y,.097*cos(6*x-.94*time)+.13*y*y)
            for(i in -4..3) {
                val x=i*.082
                quad(page(x,.45),page(x+.082,.45),page(x+.082,-.45),page(x,-.45),paper)
            }
            for(j in -1..1) {
                val y=.231*j
                for(k in -2..2) {
                    val h=y+.029*k
                    for(i in -2..1) {
                        val d=V(.0,.0,.022)
                        rod(page(.136*i,h)+d,page(.136*(i+1),h)+d,.003,ink)
                    }
                }
                for(k in -2..2) {
                    val head=page(.105*k,y+.038*sin(1.7*k+j))+V(.0,.0,.026)
                    ellipsoid(head,.021,.014,.013,ink,roll=.36)
                    rod(head+V(.017,.0,.0),head+V(.017,.089,.0),.0042,ink)
                }
            }
        }
    }

    private fun Stage.piano(detail:Boolean) {
        val teak=M(nc(0x533937,0x152632),.12,.34,wood=.82,art=-20)
        val black=M(0x0c2230,.24,.23,art=-20)
        box(V(.0,-5.64,-.42),3.37,1.41,1.69,teak)
        box(V(.0,-5.02,.45),3.33,.124,.138,enamel)
        box(V(.0,-5.09,.517),3.24,.018,.023,brass)
        box(V(.0,-4.90,-.521),3.20,.25,.21,teak)
        box(V(.0,-4.764,-.42),3.15,.025,.034,brass)
        for(side in listOf(-1,1)) {
            box(V(side*1.563,-4.94,.021),.176,.29,.936,teak)
            box(V(side*1.546,-4.79,.018),.085,.013,.88,brass)
            cylinder(V(side*1.546,-4.901,.492),.041,.021,silver,PI*.5)
        }
        if(!detail) return
        val red=M(0xa93a29,rough=.81)
        box(V(.0,-4.818,-.379),3.05,.053,.046,red)
        val played=offset(0)%17-8
        val edge=M(0xdacab1,.06,.38,art=-20)
        val ebony=M(0x294655,.21,.34,art=-20)
        for(i in -10..10) {
            val x=i*.14
            val sunk=if(i==played) .066*open else .0
            val ivory=M(blend(0xf5e5c5,0xbee6df,n(480+i)),rough=.36,art=-20)
            val wear=.0031*sin(i*2.90)
            group(V(x,-4.928-sunk*.5+wear,.026),pitch=sunk,roll=.007*sin(1.97*i)) {
                box(V(.0,-.009,.0),.135,.113,.779,ivory)
                box(V(.0,.055,-.006),.134,.019,.779,ivory)
                box(V(.0,-.018,.393),.129,.083,.017,edge)
                box(V(.0,.036,.399),.131,.021,.015,ivory)
                for(k in 0..3) {
                    val t=k*PI/8
                    val u=(k+1)*PI/8
                    val a=V(.0,cos(t),sin(t))
                    val b=V(.0,cos(u),sin(u))
                    val r=V(.066,.0,.0)
                    val p=V(.0,.042,.383)+a*.023
                    val q=V(.0,.042,.383)+b*.023
                    curve(p-r,p+r,q+r,q-r,a,a,b,b,ivory)
                }
                for(k in 0..1) {
                    val p=V(.116*n(i+87*k)-.058,.065,.158+.144*n(i+141*k))
                    tri(p,p+V(.003,.0,.003),p+V(.007,.0,.084*n(771+i+k)),edge)
                }
            }
            if(i<10 && ((i+21)%7) !in listOf(2,6)) {
                box(V(x+.069,-4.827,-.118),.077,.089,.52,black)
                box(V(x+.069,-4.774,-.12),.063,.025,.486,black)
                box(V(x+.069,-4.804,.135),.067,.093,.032,black,pitch=-.37)
                for(k in listOf(-1,1)) box(V(x+.069+.033*k,-4.774,-.119),.009,.021,.481,ebony,roll=.41*k)
            }
            if(i==played) glow(V(x,-4.835,.338),.21,0xffc975,.62*open)
        }
        for(i in 0..3) {
            fun crest(k:Int):V {
                val u=.094*k
                return V(-1.46+u,-4.85,-.263+.18*i+.086*sin(u*4.7+time*.64+i)+.056*cos(11*u-time+i))
            }
            for(j in 0..30) {
                val p=crest(j)
                val q=crest(j+1)
                val depth=V(.0,.0,.012+.062*n(53*i+j))
                quad(p,q,q+depth,p+depth*.44,M(0xbcffff,unlit=.95,alpha=.33,shadow=false))
            }
        }
        soundboard(played)
        metronome()
        musicStack()
    }

    /** The hinged front panel is open a hand's width, showing the hammers and strings. */
    private fun Stage.soundboard(played:Int) {
        val walnut=M(nc(0x723e27,0x241d2c),.19,.33,wood=1.0,art=-20)
        val ebony=M(0x102630,.23,.36,art=-22)
        val felt=M(0xd9af84,.04,.77)
        val string=M(0xdfb678,.67,.28,unlit=.19)
        box(V(.0,-5.361,.456),3.08,.487,.062,ebony)
        box(V(.0,-5.594,.49),3.19,.081,.139,walnut)
        rod(V(-1.54,-5.56,.563),V(1.54,-5.56,.563),.009,brass)
        for(i in -10..10) {
            val x=i*.14
            val up=if(i==played) open else .0
            val y=-5.27+.044*up
            for(k in -1..1) {
                val a=V(x+.024*k,-5.137,.512)
                rod(a,a+V(.014*i,-.36,.0),.0029,string)
            }
            cylinder(V(x,-5.156,.508),.023,.041,copper,PI*.5)
            cylinder(V(x,-5.156,.533),.012,.023,brass,PI*.5)
            box(V(x,y-.114,.53),.021,.228,.022,walnut)
            box(V(x,y,.546),.076,.05,.039,walnut,pitch=.16-.5*up)
            ellipsoid(V(x,y+.024,.541),.039,.029,.022,felt)
            box(V(x,-5.45,.543),.088,.05,.039,brass)
            cylinder(V(x,-5.45,.569),.012,.029,ebony,PI*.5)
        }
        for(s in listOf(-1.0,1.0)) {
            box(V(1.46*s,-5.336,.521),.11,.495,.119,walnut)
            box(V(.823*s,-5.336,.541),.059,.468,.094,walnut)
            for(j in 0..2) {
                val x=(1.43+.029*j)*s
                rod(V(x,-5.51,.587),V(x,-5.159,.587),.007,string)
            }
            for(x in listOf(.823,1.46))for(y in listOf(-5.16,-5.50))
                bolt(V(x*s,y,.59),.021,.37*x*s)
            var p=V(.147*s,-5.24,.616)
            for(k in 1..17) {
                val q=k/17.0
                val a=V((.147+.666*q)*s,-5.24+.111*sin(q*PI)-.083*q,.612)
                rod(p,a,.012,string)
                p=a
            }
            barnacles(if(s<0) 459 else 778,V(s*1.322,-5.576,.571),.022,6)
        }
        // Inlaid lyre on an oval escutcheon.
        val crest=V(.0,-5.309,.593)
        group(crest) {
            cylinder(V(.0,.0,.0),.195,.034,walnut,PI*.5)
            ring(V(.0,.0,.02),.179,.009,brass,PI*.5)
            cylinder(V(.0,.0,.023),.155,.014,ebony,PI*.5)
            for(k in -3..3) rod(V(k*.017,-.061,.041),V(k*.017,.076,.041),.0025,string)
            rod(V(-.087,.073,.053),V(.087,.073,.053),.009,brass)
            rod(V(-.057,-.106,.052),V(.057,-.106,.052),.011,brass)
            for(s in listOf(-1,1)) {
                var p=V(.0,-.102,.055)
                for(k in 1..16) {
                    val v=k/16.0
                    val a=V((.078*sin(v*2)+.028*sin(v*6.43))*s,-.10+.193*v,.055)
                    rod(p,a,.0115,brass)
                    p=a
                }
                ellipsoid(p,.019,.023,.014,string)
            }
        }
    }

    private fun Stage.metronome() {
        val lacquer=M(nc(0x984c2a,0x452837),.16,.31,wood=.91,art=-22)
        val dial=M(0xe6d7a6,.22,.48,art=-20)
        group(V(-1.172,-4.783,-.621),yaw=.275,scale=.81) {
            box(V(.0,.047,.0),.517,.086,.39,lacquer)
            box(V(.0,.101,.0),.488,.021,.357,brass)
            for(s in listOf(-1.0,1.0)) {
                quad(V(-.074,.863,s*.083),V(.074,.863,s*.083),V(.237,.107,s*.175),V(-.237,.107,s*.175),lacquer)
                quad(V(s*.074,.863,.083),V(s*.074,.863,-.083),V(s*.237,.107,-.175),V(s*.237,.107,.175),lacquer)
                rod(V(s*.074,.863,.09),V(s*.237,.107,.178),.009,brass)
            }
            box(V(.0,.872,.0),.16,.023,.177,brass)
            box(V(.0,.897,.0),.137,.027,.166,lacquer)
            quad(V(-.053,.826,.096),V(.053,.826,.096),V(.121,.27,.168),V(-.121,.27,.168),rubber)
            quad(V(-.031,.803,.103),V(.031,.803,.103),V(.086,.297,.167),V(-.086,.297,.167),dial)
            for(k in 0..19) {
                val y=.327+.023*k
                val len=if(k%4==0) .041 else .021
                box(V(-.064+.0025*k,y,.17-.00296*k),len,.004,.008,enamel)
            }
            val angle=.24*sin(2.73*time+phase*.75)
            group(V(.0,.25,.191),roll=angle) {
                rod(V(.0,.0,.0),V(.0,.576,.0),.009,silver)
                box(V(.0,.41+.028*open,.0),.083,.06,.042,brass)
                box(V(.0,.41+.028*open,.024),.071,.006,.015,enamel)
            }
            bolt(V(.0,.237,.214),.043)
            rod(V(-.25,.131,.0),V(-.304,.131,.0),.018,brass)
            ring(V(-.33,.131,.0),.047,.012,brass,PI*.5)
        }
    }

    private fun Stage.musicStack() {
        val ivory=M(0xddd1a2,.11,.57,art=-20)
        val cover=M(0x8c3b2f,.15,.37,art=-22)
        for(k in 0..3) {
            val y=-4.742+k*.096
            group(V(1.22,y,-.68),yaw=-.29+.77*n(533+k)) {
                box(V(.0,.0,.0),.552,.073,.333,ivory)
                for(s in listOf(-1,1)) box(V(.0,s*.042,.0),.578,.012,.359,if(k%2==0) cover else enamel)
                for(j in 0..2) box(V(.0,-.022+.019*j,.169),.512,.003,.007,copper)
                box(V(-.289,.0,.0),.021,.087,.363,enamel)
                box(V(.153,.0,.184),.036,.173,.008,if(k==3) cover else brass,roll=.12)
            }
        }
        // A forked tuning key resting on the scores.
        group(V(1.19,-4.356,-.608),yaw=.21,roll=.093,scale=.92) {
            rod(V(-.221,.0,.0),V(-.051,.0,.0),.017,brass)
            ellipsoid(V(-.221,.0,.0),.023,.026,.024,silver)
            for(s in listOf(-1,1)) {
                rod(V(-.058,.0,.0),V(-.019,.0,s*.057),.014,silver)
                rod(V(-.019,.0,s*.057),V(.247,.0,s*.057),.014,silver)
            }
        }
    }

    private fun Stage.slot(q:Double):V {
        val f=min(2.05,abs(q))
        val turn=smooth(1.94,3.39,abs(q))
        // After the second upper berth the bogie rounds an opaque piano upright.
        // The contact point and the roller keep travelling past the edge of the lens.
        if(wide) return V(1.953*q.coerceIn(-2.57,2.57),
            -3.37+.062*f+.102*f*f+.19*turn,-1.01-.175*f*f-3.08*turn)
        return V(1.859*tanh(q*1.13)-.429*sign(q)*smooth(1.12,2.24,f)+3.64*sign(q)*turn,
            -3.37+.254*f+.251*f*f+.55*smooth(1.10,2.0,f)+.26*turn,-1.01-.61*f*f-1.32*turn)
    }

    private fun width(q:Double)=1.0-.28*smooth(.0,1.04,abs(q))-.105*smooth(1.04,2.25,abs(q))
    private fun Stage.guide(q:Double)=slot(q)+V(.0,-width(q)*1.03-.247,-.058)

    private fun Stage.rail(detail:Boolean) {
        for(side in listOf(-1.0,1.0)) {
            val cap=guide(2.46*side)
            group(V(2.82*side,-1.57,-2.31)){
                box(V(.0,.0,.0),1.06,2.65,.39,enamel)
                box(V(.0,.0,.2),.81,2.52,.025,rubber)
                for(k in -2..2)box(V(.165*k,.0,.245),.069,2.48,.063,copper)
                for(k in -1..1 step 2){
                    box(V(.0,k*1.136,.26),1.08,.104,.105,brass)
                    cylinder(V(-.333*side,1.182*k,.321),.026,.065,silver,pitch=PI*.5)
                }
            }
            val anchor=V(1.94*side+.49,-1.62,-6.39)
            rod(cap,anchor,.041,brass)
            cylinder(anchor,.109,.155,enamel,PI*.5)
            cylinder(anchor+V(.0,.0,.086),.082,.031,brass,PI*.5)
        }
        for(i in -30..29) {
            val q=i*.11
            val p=guide(q)
            val next=guide(q+.11)
            val raised=V(.0,.038,.087)
            rod(p,next,.059,enamel)
            rod(p+raised,next+raised,.018,brass)
            if(i%2==0) rod(p+V(.0,-.055,.047),p+V(.0,.035,.055),.013,silver)
        }
        for(i in -4..4) {
            if(!available(i))continue
            val local=i-spin
            val d0=abs(local)
            val edge=(if(local<.0)count/2 else (count-1)/2)+.5
            val seam=if(count<7)smooth(edge-.49,edge,d0) else .0
            val q=mix(local,sign(local)*3.51,seam)
            val d=abs(q)
            if(d>=3.47)continue
            val front=smooth(.91,.04,d)
            val press=open*front
            val lift=sin(.99*time+.89*(phase+q))*.033 + .145*open*(1-front)
            val p=slot(q)+V(.0,lift-.206*press,.061*front+.156*press)
            val w=width(q)
            val angle=-.476*tanh(q*1.23)+.041*sin(time*.67+q)
            val cart=guide(q)
            group(cart,yaw=angle,scale=w) {
                cylinder(V(.0,.0,.034),.113,.163,rubber,PI*.5)
                cylinder(V(.0,.0,.128),.088,.049,brass,PI*.5)
                cylinder(V(.0,.0,.156),.046,.019,silver,PI*.5)
                box(V(.0,.0,.167),.043,.01,.008,enamel,roll=.74*phase)
            }
            if(w>.4) rod(cart,p+V(.0,-.79*w,.0),.044*w,silver)
            group(p,yaw=angle,pitch=-.065+.083*press,roll=.029*sin(.69*time+q*1.35),scale=w) {
                if(d<2.32)pickFace(V(.0,-.015,.158),1.57,1.68,offset(i))
                capsule(i,press,front,detail)
            }
        }
    }

    private fun Stage.capsule(i:Int,press:Double,front:Double,detail:Boolean) {
        val mint=M(0x94d8d4,.37,.17,alpha=.66,shadow=false)
        val lining=M(0x0b485c,.31,.32)
        box(V(.0,-.018,.022),1.51,1.637,.166,lining)
        box(V(.0,-.013,.104),1.475,1.608,.019,silver)
        panel(V(.0,.061,.117),1.415,1.415,M(0xffffff,art=art(i),unlit=.94))
        panel(V(.0,-.621,.133),1.414,.352,M(0xffffff,art=inscription(offset(i),6),unlit=.98,shadow=false))
        if(!detail) return
        val slide=smooth(.045,.95,press)
        if(press>.01) {
            group(V(.0,1.21*slide,-.109),roll=-.85*slide-.07*time) {
                disc(i,slide)
                pick(V(.0,.0,.0),.67,offset(i))
            }
        }
        // True rounded, bevelled acrylic cross-section, with polished seams at the bends.
        val edge=M(0x96edfa,.14,.089,.37,shadow=false)
        val lustre=M(0xcfecf3,.37,.079,.61,emission=.11,shadow=false)
        val pane=M(0xbbe6e3,.16,.087,.086,shadow=false)
        val steps=if(front>.25) 11 else 5
        val points=4*(steps+1)
        fun rim(j:Int,r:Double,z:Double):V {
            val k=(j/ (steps+1))%4
            val a=(k+(j%(steps+1)).toDouble()/steps)*PI*.5
            return V((if(k<2) .704 else -.704)+r*sin(a),
                (if(k==1 || k==2) -.793 else .793)+r*cos(a),z)
        }
        for(j in 0 until points) {
            val a=rim(j,.143,.109)
            val b=rim(j+1,.143,.109)
            val c=rim(j+1,.091,.176)
            val d=rim(j,.091,.176)
            fun normal(k:Int,r:Double):V {
                val v=(rim(k,.14,.0)-rim(k,.0,.0)).norm()
                return (v*(1.0-r)+V(.0,.0,r)).norm()
            }
            quad(rim(j,.129,-.162),rim(j+1,.129,-.162),b,a,edge)
            curve(a,b,c,d,normal(j,.18),normal(j+1,.18),normal(j+1,.84),normal(j,.84),
                if(j%4!=2) lustre else mint)
            quad(d,c,c*.898+V(.0,.0,.0179),d*.898+V(.0,.0,.0179),edge)
            rod(c,d,.0057,if(j%5==2) foam else silver)
            if(front>.40) {
                rod(a,b,.0034,foam)
                rod(rim(j,.076,.173),rim(j+1,.076,.173),.0035,enamel)
            }
        }
        panel(V(.0,.0,.174),1.475,1.657,pane)
        for(side in listOf(-1.0,1.0)) {
            // The lid rotates back, the two latch pins retract, then the disc lifts.
            val release=smooth(.0,.25,press)
            val x=side*(.479+release*.12)
            rod(V(x-.236,.85,-.051),V(x+.236,.85,-.051),.041,brass)
            for(k in 0..1) {
                val y=if(k==0) -.65 else .65
                cylinder(V(.781*side,y,.161),.033,.023,brass,PI*.5)
                bolt(V(.781*side,y,.177),.022,.31+k)
            }
            for(k in -3..3) {
                box(V(.774*side,k*.109,.157),if(k==0) .063 else .031,.007,.019,silver)
            }
            box(V(.732*side,-.006,.153),.017,1.526,.034,silver)
            box(V(.75*side-.004,.44,.184),.011,.46,.009,foam)
            if(front>.47) {
                val xEdge=.813*side
                for(k in 0..9) {
                    val y=-.663+.129*k+.036*sin(time*.87+k*.81)
                    rod(V(xEdge,y,.117),V(xEdge,y+.047,.138),.006,foam)
                }
                for(h in listOf(-.557,.562)) {
                    box(V(.824*side,h,.047),.048,.142,.228,enamel)
                    box(V(.812*side,h,.165),.062,.126,.024,brass)
                    for(k in -2..2) box(V(.809*side,h+k*.019,.182),.041,.004,.008,copper)
                }
            }
        }
        group(V(.0,.823,-.151),pitch=-1.47*smooth(.0,.29,press)) {
            box(V(.0,.036,.026),1.43,.074,.16,silver)
            box(V(.0,.079,.026),1.29,.024,.137,lining)
            box(V(.0,.068,.109),1.31,.023,.012,brass)
        }
        val light=blend(0x7cffe6,0xffcd6f,front)
        val led=M(light,emission=.39,unlit=.84)
        cylinder(V(.0,-.883,.153),.070,.036,enamel,PI*.5)
        cylinder(V(.0,-.883,.177),.046,.022,led,PI*.5)
        ring(V(.0,-.883,.188),.058,.006,brass,PI*.5)
        if(front>.42) {
            for(side in listOf(-1,1)) {
                for(k in 0..12) {
                    val x=side*(.124+.029*k)
                    val h=.008+.018*(.5+.5*cos(1.13*k+1.5*time))
                    box(V(x,-.866,.181),.005,h,.007,silver)
                }
            }
        }
        glow(V(.0,-.883,.199),.287,light,.32+.24*front)
        // The sky moves over the glass, leaving the paper and the serial number readable.
        val shift=.076*sin(.78*time+i)
        fun streak(u:Double,d:Double,alpha:Double) {
            val p=V(-.702,.221+u+shift,.185)
            val q=V(-.29-u-shift,.759,.185)
            quad(p,q,q+V(d,.0,.0),p-V(.0,d,.0),
                M(0xf5ffff,alpha=alpha,unlit=.96,shadow=false))
        }
        streak(.0,.102,.116)
        streak(.129,.022,.197)
        streak(-.038,.014,.098)
        glow(V(.68,.849,.192),.239,0xdbffff,.413)
    }

    private fun Stage.disc(i:Int,slide:Double) {
        val base=M(0xaccad0,.72,.155)
        cylinder(V(.0,.0,.0),.726,.032,base,PI*.5)
        ring(V(.0,.0,.015),.724,.008,silver,PI*.5)
        // Optical interference bands shift with the motion of the carrier.
        val dyes=intArrayOf(0x96d9fa,0x93ffe9,0xffffb5,0xffcc96,0xffb1cf,0xd9baff)
        for(k in 0 until 256) {
            val a=k*TAU/256
            val b=(k+1)*TAU/256
            val theta=2.5*a+time*.072
            val index=floor(6.0*theta/TAU).toInt()
            val frac=6.0*theta/TAU-index
            val hue=blend(dyes[index.wrap(6)],dyes[(index+1).wrap(6)],frac)
            val diffraction=abs(cos(theta-.33)).pow(5.0)
            val color=blend(0x90aeb9,hue,.29+.70*diffraction)
            val foil=M(color,.71,.16,unlit=.33,emission=.15+.23*diffraction)
            fun edge(t:Double,r:Double)=V(r*cos(t),r*sin(t),.018)
            quad(edge(a,.314),edge(a,.696),edge(b,.696),edge(b,.314),foil)
        }
        for(k in 0..2) ring(V(.0,.0,.022),.669+.014*k,.0029,silver,PI*.5)
        cylinder(V(.0,.0,.025),.315,.015,enamel,PI*.5)
        cylinder(V(.0,.0,.035),.298,.014,M(0xffffff,art=art(i),unlit=.93),PI*.5)
        ring(V(.0,.0,.041),.304,.007,brass,PI*.5)
        cylinder(V(.0,.0,.048),.112,.015,silver,PI*.5)
        cylinder(V(.0,.0,.061),.083,.019,rubber,PI*.5)
        ring(V(.0,.0,.072),.077,.009,brass,PI*.5)
        glow(V(-.49,.51,.051),.311,0xf6ffef,.42*slide)
    }

    private fun Stage.plankton(eye:V,wet:Double) {
        val gold=nc(0xffeac3,0xb1ffef)
        val front=smooth(.02,.95,wet)
        for(k in 0..96) {
            val h=(time*.019+n(1304+k))%1.0
            val x=(n(1103+k)-.5)*4.36+.188*sin(k+time*.45)
            val z=.97-n(k+1508)*6.6
            val p=V(x,-5.92+h*5.74,z)
            val strength=front*(.53+.44*sin(1.31*k+time*.59))
            val r=.003+n(756+k)*.0087
            val color=if(k%3==1) gold else 0xcfebf7
            ellipsoid(p,r,r,r,M(color,unlit=.85,emission=.59,alpha=strength,shadow=false))
            if(k%4==0) glow(p,r*7.9,color,.34*strength)
        }
        val extra=if(open>.01) 22 else 0
        for(i in 0 until 36+extra) {
            val stream=i>=36
            val h=if(stream) (open*1.17+.89*n(i+533)+time*.057)%1.0 else
                (n(i+332)+time*(.067+.083*n(i+703)))%1.0
            val side=if(i%2==0) 1.0 else -1.0
            val x=side*(if(stream) .36+.45*n(693+i) else .75+.72*n(294+i))
            val z=if(stream) -.55+.56*n(i+818) else 1.02-2.45*n(i+586)
            val alpha=front*smooth(.0,.095,h)*smooth(1.0,.813,h)*(if(stream) open else 1.0)
            val r=(.017+.052*n(601+i).pow(2.03))*alpha
            if(r<.005) continue
            val y=if(stream) -2.74+2.29*h else -4.95+4.69*h
            val p=V(x+.16*sin(h*9+i)+.046*cos(phase*1.4),y,z)
            bubble(p,r)
        }
        if(abs(eye.y)<1.2) {
            for(i in 0..24) {
                val h=(n(110+i)+time*.136)%1.0
                val p=V(eye.x*.77+n(i+49)-.53,-1.91+h*1.93,eye.z-2.61-.52*n(i))
                bubble(p,.019*(.4+n(141+i)))
            }
        }
    }

    private fun Stage.bubble(p:V,r:Double) {
        val glass=M(0x8be8fa,.26,.07,.158,shadow=false)
        ellipsoid(p,r,r*.97,r,glass)
        val shine=p+V(-.39*r,.54*r,.74*r)
        ellipsoid(shine,.27*r,.121*r,.069*r,foam,roll=.55)
        if(r>.029) {
            ring(p,r*.952,r*.042,M(0xedfffb,alpha=.62,unlit=.94,shadow=false),PI*.5)
            val base=p+V(.35*r,-.68*r,.53*r)
            ellipsoid(base,.29*r,.062*r,.083*r,foam,roll=.43)
            glow(shine,r*1.98,0xcaffff,.31)
        }
    }
}
