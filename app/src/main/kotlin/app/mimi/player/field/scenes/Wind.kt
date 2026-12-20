package app.mimi.player.field.scenes

import kotlin.math.*

/** 江戸風鈴。The gallery follows the works, the little travelling rail follows the songs. */
internal class Wind : Study {
    private val seed = kotlin.random.Random(7077)
    private val noise = DoubleArray(4096) { seed.nextDouble() }
    private fun n(i:Int) = noise[i and 4095]
    private val zero = V(0.0,0.0,0.0)
    private val sides = doubleArrayOf(-1.0,1.0)
    private val silk = M(0xbc2e19, rough=.7)
    private val pearl = M(0xfff2ce, rough=.24, unlit=.3)
    private val gilt = M(0xf8bc55,.74,.22,emission=.09)
    private val bronze = M(0x976537,.7,.32)
    private val black = M(0x211926,.22,.27)
    private val ink = M(0x122737,.12,.37)
    private val tints = intArrayOf(0x66dacf,0xfab864,0x88b7ed,0xff8d76,0xbdeab0,0xc3a3ea,0x69d4f3)
    private val dyes = intArrayOf(0x0d505b,0x934228,0x274273,0x9b2632,0x357050,0x583668,0x156684)
    private val wood = M(0x713622,rough=.5,wood=.87)
    private val cedar = M(0xad5830,rough=.41,wood=.76)
    private val lacquer = M(0x972e1d,rough=.27,wood=.23)
    private val soot = M(0x382328,rough=.36,wood=.7)
    private fun pigment(i:Int) = ((i%7)+7)%7
    private var lastGame=-1
    private var lastTime=-1.0
    private var lastPhase=.0
    private var impulseTime=-10.0
    private var impulse=.0
    private val lastPeg=HashMap<Int,Int>()
    private var eyePos=zero
    private var towards=zero
    private var horizontal=zero
    private var vertical=zero
    private var aperture=.0
    private var horizontalSpan=.54
    private fun visible(p:V,r:Double):Boolean {
        val d=p-eyePos
        val z=towards dot d
        return z> -r && abs(d dot horizontal)<z*aperture*horizontalSpan+r*1.24 &&
            abs(d dot vertical)<z*aperture+r*1.38
    }
    private fun Stage.ripple(distance:Double):Double {
        val age=time-impulseTime-.129*distance
        if(age<=.0 || age>3.8) return .0
        return impulse*sin(age*8.24)*exp(-2.03*age-.11*distance)
    }
    private fun air(day:Int,night:Int) = nc(day,night)
    private fun Stage.dust(c:Int,opacity:Double=1.0) =
        M(c,alpha=opacity,unlit=1.0,shadow=false)

    override fun draw(s:Stage) { with(s) {
        val f = smooth(.0,1.0,focus)
        val o = f*open
        val drift = .014*sin(.53*time)
        backdrop(air(0x559bcb,0x071333),air(0xe1f5e0,0x2a5369),.0075)
        light(nc(0xffe5ad,0xb7daff),nf(1.25,.81),nf(.59,.34))
        fog(nc(0xbbe5db,0x17304e),mix(nf(7.2,6.8),nf(3.62,3.65),f),mix(nf(39.0,38.0),nf(16.8,16.0),f))
        val eye = mix(V(1.17+drift,1.55,7.20),V(1.969+drift,2.09-.07*o,3.342+.11*o),f)
        val look = mix(V(.30,2.17,0.0),V(-.006,2.225-.025*o,.018),f)
        val fov=mix(75.0,53.5,f)
        camera(eye,look,fov,-.014+.021*f+drift*.18)
        eyePos=eye
        towards=(look-eye).norm()
        horizontal=(towards cross V(.0,1.0,.0)).norm()
        vertical=horizontal cross towards
        aperture=tan(fov*PI/360)
        horizontalSpan=if(wide) max(.54,view.w.toDouble()/view.h*view.apertureScale) else .54
        val dt=time-lastTime
        if(lastGame!=game || dt<.0 || dt>.56) {
            impulse=.0
        } else if(dt>.0001) {
            val velocity=(phase-lastPhase)/dt
            if(abs(velocity)>.65 && time-impulseTime>.267) {
                impulse=(-velocity*.215).coerceIn(-1.0,1.0)
                impulseTime=time
            }
        }
        lastTime=time
        lastPhase=phase
        lastGame=game
        lastPeg[game]=offset(0)
        val travel = lane-floor(lane+.5)
        garden(f)
        gallery(travel,f)
        canopies(travel,f)
        rail(travel,f)
        lintel(travel,f)
        motes(f)
    } }

    // Longitudinal boards, low rails around the engawa and bracketed transverse girders.
    private fun Stage.gallery(travel:Double,f:Double) {
        val length = 62.0
        box(V(0.0,-.143,-23.5),5.95,.25,length,soot)
        for(j in -9..9) {
            val x=j*.306
            box(V(x,-.044,-23.5),.302,.09,length,
                M(blend(0x6b3226,0xb2673f,n(104+j)),rough=.25,wood=1.0))
            if(f<.95) for(k in 0..3) {
                val z=5.75-k*6.16-2.9*n(411+j)+3.08*(lane-2*floor(lane*.5))
                box(V(x,.001,z),.301,.002,.006,soot)
                for(sign in sides) cylinder(V(x+sign*.108,.003,z-.034),.007,.004,bronze)
            }
        }
        for(sign in sides) {
            box(V(sign*2.48,.133,-23.5),.25,.26,length,wood)
            box(V(sign*2.47,.289,-23.5),.30,.073,length,soot)
            box(V(sign*2.5,3.86,-23.5),.38,.34,length,wood)
            box(V(sign*2.5,3.69,-23.5),.43,.06,length,soot)
            box(V(sign*2.34,3.622,-23.5),.024,.032,length,bronze)
            box(V(sign*1.66,4.32,-23.5),3.75,.16,length,soot,roll=-sign*.153)
            for(j in 0..7) {
                val a=.18+j*.404
                box(V(sign*a,4.47-a*.153,-23.5),.113,.14,length,wood)
            }
        }
        box(V(-2.46,.92,-23.5),.176,.137,length,lacquer)
        box(V(-2.46,.993,-23.5),.203,.055,length,soot)
        box(V(-2.36,.95,-23.5),.014,.02,length,bronze)
        box(V(-2.46,.47,-23.5),.11,.066,length,lacquer)
        box(V(2.68,1.99,-23.5),.08,3.58,length,M(air(0xf2d5a0,0xffb25f),unlit=.68))
        for(j in 0..10) box(V(2.617,.34+.304*j,-23.5),.047,.029,length,wood)
        val last = if(f>.94) 7 else 16
        for(i in -2..last) {
            val z=1.43-3.08*(i-travel)
            if(z>7.2) continue
            val close = z > -11.5
            val bay = game+i
            for(sign in sides) {
                val x=sign*2.46
                box(V(x,1.949,z),.25,3.85,.254,lacquer)
                box(V(x-sign*.122,1.898,z+.108),.012,3.57,.019,cedar)
                box(V(x,.174,z),.36,.34,.366,soot)
                box(V(x,.36,z),.317,.075,.319,bronze)
                box(V(x,3.63,z),.52,.21,.49,soot)
                box(V(x-sign*.12,3.77,z),.99,.125,.326,cedar)
                if(close) {
                    // Open asanoha transom on the deep side of the veranda.
                    if(i in 0..3){
                        val beam=V(x,3.168,z-1.54)
                        for(k in -3..3){
                            val c=beam+V(.0,.0,k*.386)
                            for(j in 0..5){
                                val a=j*PI/3
                                val b=a+PI/3
                                val u=c+V(.0,.195*cos(a),.195*sin(a))
                                val v=c+V(.0,.195*cos(b),.195*sin(b))
                                rod(u,v,.011,cedar)
                                rod(c,u,.006,wood)
                                rod(c+(u-c)*.52,v,.0041,bronze)
                            }
                        }
                        for(k in sides)box(beam+V(.0,k*.228,.0),.09,.052,3.08,wood)
                    }
                    box(V(x,3.477,z),.38,.103,.365,cedar)
                    box(V(x,3.418,z),.294,.045,.289,bronze)
                    box(V(x,1.045,z),.30,.076,.312,black)
                    box(V(x,1.106,z),.283,.028,.292,bronze)
                    for(j in 0..2) {
                        box(V(x-sign*(.22+.21*j),3.704+.082*j,z),
                            .189,.165,.34,lacquer)
                        cylinder(V(x-sign*(.22+.21*j),3.714+.082*j,z+.179),.032,.032,gilt,pitch=PI/2)
                    }
                    box(V(x-sign*.285,3.476,z),.788,.119,.132,wood,roll=-sign*.726)
                    box(V(x-sign*.284,3.45,z+.067),.74,.014,.012,bronze,roll=-sign*.726)
                    box(V(x,3.545,z+.252),.102,.102,.021,bronze,roll=PI/4)
                    for(j in 1..6)
                        box(V(sign*(j*.39-.12),4.296-j*.052,z),.084,.29,.187,cedar)
                }
                for(j in 0..(if(close)4 else 1)) {
                    box(V(sign*1.69,4.187,z-j*.616),3.47,.147,.112,
                        if(j==0) cedar else wood,roll=-sign*.153)
                }
            }
            box(V(0.0,3.968,z),5.79,.225,.296,wood)
            box(V(0.0,3.852,z),5.53,.049,.31,cedar)
            if(close) {
                box(V(0.0,3.906,z+.151),4.68,.018,.012,bronze)
                box(V(0.0,3.91,z),.375,.342,.328,black)
                cylinder(V(0.0,3.916,z+.166),.129,.035,bronze,pitch=PI/2)
                ring(V(0.0,3.916,z+.19),.107,.009,gilt,pitch=PI/2)
                for(k in 0..4) {
                    val a=k*TAU/5
                    ellipsoid(V(.052*sin(a),3.916+.052*cos(a),z+.189),.024,.041,.01,gilt,roll=-a)
                }
                for(k in 1..11) {
                    box(V(2.601,1.979,z-.25667*k),.06,3.46,if(k%4==0) .059 else .025,wood)
                    box(V(-2.467,.676,z-.25667*k),.064,.397,.067,lacquer)
                }
            }
            if(z<3.88) {
                lamp(1.991,3.01,z,close)
                if((bay and 1)==0) lamp(-2.075,2.97,z,close)
            }
            if(z > -15.0) sunlight(z,bay)
        }
        // Carry the mist past the last bay so the sky gradient never shows through as a rectangle.
        panel(V(.0,2.1,-53.88),13.0,7.0,dust(air(0xbbe5db,0x17304e)))
        if(f<.84) {
            val z= -21.23
            val post=M(0xa83221,rough=.42,unlit=.38)
            for(side in sides) {
                box(V(1.36*side,1.37,z),.203,2.77,.199,post,roll=side*.054)
                box(V(1.422*side,.25,z),.258,.473,.252,soot,roll=side*.054)
                box(V(1.63*side,2.911,z),.896,.131,.381,black,roll=side*.13)
                box(V(1.613*side,2.797,z),.86,.113,.316,post,roll=side*.122)
            }
            box(V(.0,2.853,z),2.429,.13,.382,black)
            box(V(.0,2.743,z),2.437,.113,.315,post)
            box(V(.0,2.246,z),3.68,.145,.12,post)
            box(V(.0,2.494,z),.331,.407,.165,soot)
            val haze=air(0xfff1b4,0xf6af54)
            glow(V(.18,1.32,z-.87),3.2,haze,nf(.147,.133))
        }
    }

    private fun Stage.sunlight(z:Double,k:Int) {
        // Intersect the sunward posts' shafts with the floor. The roof cuts
        // the light off closer to the rail as the source climbs.
        val across=-sun.x
        val strength=directGain*smooth(.015,.25,across)
        if(strength<.002)return
        val ray=air(0xffdf99,0xadcfff)
        val edgeX=-2.32
        val run=min(4.71,3.52*across/max(.025,sun.y))
        val slope=sun.z/max(.015,across)
        for(j in 0..2) {
            val a=z-.25-j*.73
            val b=a-.59
            val far=edgeX+run
            val dz=run*slope
            quad(V(edgeX,.007,b),V(far,.007,b-dz),V(far,.007,a-dz),V(edgeX,.007,a),
                dust(ray,.15*strength))
            if(j==0) {
                val h=run*sun.y/across
                quad(V(edgeX,h,b),V(edgeX,h,a),V(far,.03,a-dz),V(far,.03,b-dz),
                    dust(ray,.038*strength))
            }
        }
        for(j in 0..15) {
            val key=k*71+j*3
            val x=edgeX+n(key)*run
            val u=z-.35-(x-edgeX)*slope-n(key+1)*2.11
            val r=.045+.16*n(key+2)
            quad(V(x-r,.011,u),V(x,.011,u-.062),V(x+r,.011,u-.064),V(x+.03,.011,u+.014),
                dust(0x192132,.107*strength))
        }
        for(j in 0..4) {
            val x=1.91-j*.055
            val l=.55+.515*n(k*29+j)
            val h=.013+j*.0002
            quad(V(x,h,z-.1),V(x+.031,h,z),V(x+.088,h,z+l),V(x+.028,h,z+l*.86),dust(0xffc56e,.11*strength))
        }
    }

    /** Project the mirror image onto the varnish, keeping the reflection on the boards as the eye moves. */
    private fun Stage.reflection(p:V,w:Double,h:Double,yaw:Double,m:M,roll:Double=.0) {
        if(focus>.86 || p.z>1.73 || p.z< -15.0) return
        fun foot(q:V):V {
            val k=(eyePos.y-.005)/(eyePos.y+q.y)
            return V(mix(eyePos.x,q.x,k),.005,mix(eyePos.z,q.z,k))
        }
        if(!visible(foot(p),.85)) return
        val x=V(cos(yaw),.0,-sin(yaw))
        val y=V(.0,1.0,.0)
        val u=(x*cos(roll)+y*sin(roll))*(w*.5)
        val v=(y*cos(roll)-x*sin(roll))*(h*.5)
        val material=m.copy(alpha=m.alpha*smooth(-15.0,-3.0,p.z)*smooth(.86,.52,focus))
        quad(foot(p+v-u),foot(p+v+u),foot(p-v+u),foot(p-v-u),material)
    }

    private fun Stage.lamp(x:Double,y:Double,z:Double,close:Boolean) {
        val amber = air(0xffc966,0xff9933)
        val p=V(x,y,z)
        rod(V(x,3.91,z),p+V(0.0,.26,0.0),.017,bronze)
        cylinder(p,.168,.463,M(amber,emission=nf(.22,.7),unlit=.67))
        for(s in sides) {
            cylinder(p+V(0.0,s*.239,0.0),.188,.049,black)
            if(close) {
                cylinder(p+V(0.0,s*.206,0.0),.171,.017,bronze)
                cylinder(p+V(0.0,s*.274,0.0),.099,.032,bronze)
            }
        }
        if(close) {
            for(j in 0..7) {
                val a=j*TAU/8
                box(p+V(.17*cos(a),0.0,.17*sin(a)),.013,.43,.013,wood)
            }
            for(j in -2..2) cylinder(p+V(0.0,.075*j,0.0),.169,.005,bronze)
            rod(p+V(0.0,-.258,0.0),p+V(0.0,-.49,0.0),.018,silk)
            ellipsoid(p+V(0.0,-.34,0.0),.042,.05,.042,gilt)
        }
        if(z> -18.0) glow(p+V(-.065,0.0,.173),.83,amber,smooth(-18.0,-3.0,z)*nf(.17,.61))
        reflection(p,.34,.79,.0,dust(amber,nf(.16,.34)))
        reflection(p,.126,1.29,.0,dust(amber,.117))
    }

    // Three real wooden tablets on the beam's sliding dovetail. Outer tablets turn into the room.
    private fun Stage.lintel(travel:Double,f:Double) {
        val yaw=atan2(-towards.x,-towards.z)
        // Keep the sign rail on the viewer's side of the oblique bell rail.
        val depthToRail=3.16-f*(.54+1.06*smooth(.0,.225,abs(travel)))
        val signY=eyePos.y+(3.415+.019*f-eyePos.y)*depthToRail/(3.16+.10*f)
        val center=V(eyePos.x,signY,eyePos.z)-V(sin(yaw),.0,cos(yaw))*depthToRail
        val span=2.0*aperture*((center-eyePos) dot towards)*view.w/view.h
        val beamY=.132*span
        group(center,yaw=yaw) {
            val face=.027*span
            val darkHinoki=M(0x8a4525,rough=.46,wood=.82,unlit=.28)
            box(V(.0,beamY,-.008*span),5.98,.043*span,.07*span,darkHinoki)
            box(V(.0,beamY+.022*span,-.008*span),5.98,.009*span,.083*span,soot)
            box(V(.0,beamY-.023*span,-.008*span),5.98,.009*span,.078*span,cedar)
            box(V(.0,beamY-.014*span,face),5.98,.0025*span,.003*span,gilt)
            box(V(.0,beamY+.012*span,face),5.98,.002*span,.003*span,bronze)
            for(side in sides) {
                val x=side*.374*span
                val post=4.106-center.y-beamY
                box(V(x,beamY+.5*post,-.01*span),.041*span,post,.049*span,wood)
                box(V(x,beamY+.032*span,-.01*span),.07*span,.013*span,.061*span,cedar)
                box(V(x,beamY+.045*span,-.01*span),.048*span,.014*span,.058*span,bronze)
                box(V(x,beamY,face),.022*span,.022*span,.009*span,soot,roll=PI/4)
                cylinder(V(x,beamY,face+.006*span),.007*span,.007*span,gilt,pitch=PI/2)
            }
            for(i in -2..2) {
                val q=i-travel
                if(abs(q)>1.56 || !hasWork(i)) continue
                val g=(game+i).wrap(games)
                val side=smooth(.0,.98,abs(q))
                val w=mix(.312,.268,side)
                val h=mix(.088,.083,side)
                val u=.345*q
                val v=-.011*side
                val depth=-.045*side
                val swing=-.24*side*sign(q)
                val tilt=.21+.08*(1.0-f)+.038*sin(TAU*q)
                for(s in sides) {
                    val x=s*w*.355
                    val ear=h*.503
                    val end=V(x*cos(swing)+u+ear*sin(tilt)*sin(swing),v+ear*cos(tilt),
                        depth-x*sin(swing)+ear*sin(tilt)*cos(swing))*span
                    val peg=V(end.x,beamY-.014*span,face+.008*span)
                    // Fold the silk over the lower bead before it slopes back to the tablet.
                    val fold=peg-V(.0,.017*span,.0)
                    val axis=V(.0114*span,.0,.0)
                    val strap=M(0xb92e17,rough=.71,unlit=.46)
                    quad(peg-axis,peg+axis,fold+axis,fold-axis,strap)
                    quad(fold-axis,fold+axis,end+axis,end-axis,strap)
                    for(edge in sides) {
                        val rim=axis*(edge*.81)+V(.0,.0,.0014*span)
                        rod(peg+rim,fold+rim,.0011*span,gilt)
                        rod(fold+rim,end+rim,.0011*span,gilt)
                    }
                    box(peg+V(.0,.008*span,-.003*span),.025*span,.021*span,.014*span,bronze)
                    box(peg+V(.0,.008*span,.004*span),.021*span,.016*span,.003*span,soot)
                    cylinder(peg+V(.0,.008*span,.006*span),.0041*span,.004*span,gilt,pitch=PI/2)
                    box(end,.025*span,.009*span,.022*span,bronze,yaw=swing,pitch=tilt)
                    box(end+V(.0,.004*span,.0),.029*span,.003*span,.024*span,gilt,yaw=swing,pitch=tilt)
                }
                group(V(u,v,depth)*span,yaw=swing,pitch=tilt,scale=span) {
                    val stain=blend(0x71251c,0x433032,side)
                    val frame=M(stain,rough=.34,wood=.54)
                    val maple=M(blend(air(0xffe9b5,0xffda93),air(0xe8c797,0xe9b574),side),
                        rough=.68,wood=.47,unlit=.76)
                    box(zero,w,h,.035,frame)
                    box(V(.0,.0,.018),w-.012,h-.012,.007,gilt)
                    box(V(.0,.0,.023),w-.020,h-.020,.006,soot)
                    box(V(.0,.0,.027),w-.032,h-.029,.005,maple)
                    val lettering=w-.065-.017*side
                    panel(V(.009*side*sign(q),-.001,.0304),lettering,lettering/4.74,
                        M(0xffffff,art=workLabel(g),unlit=1.0,shadow=false))
                    for(s in sides) {
                        val x=(w*.5-.012)*s
                        box(V(x,.0,.029),.008,h-.032,.004,bronze)
                        for(t in sides) {
                            val y=(h*.5-.012)*t
                            box(V(x,y,.032),.014,.014,.004,gilt,roll=PI/4)
                            cylinder(V(x,y,.035),.0034,.003,black,pitch=PI/2)
                        }
                        val edge=(w*.5-.024)*s
                        if(side>.48 && s*q<.0) {
                            // Chiselled brass yamagata pointing outwards on the exposed end.
                            val arrow=sign(q)
                            val back=s*(w*.5-.027)
                            for(t in sides) {
                                fun point(dx:Double,dy:Double,z:Double)=V(back+arrow*dx,t*dy,z)
                                quad(point(-.002,.024,.031),point(.007,.024,.031),
                                    point(.025,.0,.031),point(.014,.0,.031),ink)
                                quad(point(.001,.021,.032),point(.006,.021,.032),
                                    point(.022,.0,.032),point(.016,.0,.032),
                                    if(t>0) gilt else bronze)
                                quad(point(.001,.021,.033),point(.002,.021,.033),
                                    point(.017,.0,.033),point(.016,.0,.033),pearl)
                            }
                        } else {
                            cylinder(V(edge,.0,.031),.006,.004,bronze,pitch=PI/2)
                            cylinder(V(edge,.0,.034),.003,.003,gilt,pitch=PI/2)
                        }
                        if(side<.6) {
                            val x0=w*.409*s
                            rod(V(x0,-h*.451,.012),V(x0,-h*.644,.012),.0024,silk)
                            ellipsoid(V(x0,-h*.655,.012),.0051,.007,.0051,gilt)
                        }
                    }
                    // Touch the projected board, including its exposed corners.
                    pickFace(V(.0,.0,.034),w,h,g,true)
                }
            }
        }
    }

    // Distant bells occupy consecutive bays. Lower strings are omitted down the centre aisle.
    private fun Stage.canopies(travel:Double,f:Double) {
        val last=if(f>.93) 6 else 15
        for(i in -1..last) {
            val q=i-travel
            val z= -3.08*q
            val g=((game+i)%games+games)%games
            val songs=size(g)
            val perSide=(2+sqrt(songs.toDouble())*.32).roundToInt().coerceIn(2,6)
            val full=z > -7.0
            val m=if(z > -20) perSide else min(3,perSide)
            for(s in sides) {
                val x=s*1.811
                rod(V(x,3.848,z+1.512),V(x,3.848,z-1.571),.028,soot)
                for(j in 0 until m) {
                    val u=z+1.222-(j+.1)*2.91/m
                    val limit=if(s<.0) -5.09 else -1.56
                    val deploy=smooth(limit,limit-.61,u)
                    if(deploy<.02) continue
                    val seq = j+if(s<0) 0 else m
                    val idx=seq*songs/(2*m+5)
                    val key=g*145+seq*9
                    val y=mix(3.845,3.245+.27*n(key)-.11*(j%2),deploy)
                    val scale=(.382+.073*n(key+1))*deploy
                    val yaw=.05-s*.674+.17*sin(time*.82+key)
                    distant(V(x,y,u),yaw,scale,cover(g,idx),key,full)
                }
            }
            val deploy=smooth(-1.55,-2.28,z)
            if(deploy<.02) continue
            val width = if(z > -20) 5 else 3
            for(j in 0 until width) {
                val x=(j-(width-1)*.5)*2.80/(width-1)
                val y=mix(3.85,3.449+.12*cos(j*2.64+g),deploy)
                val pos=V(x,y,z-1.419)
                val seq=(2*m+j)*songs/(2*m+width)
                distant(pos,.21,.338*deploy,cover(g,seq),g*42+j+18,full)
            }
        }
    }

    private fun Stage.distant(p:V,yaw:Double,a:Double,image:Int,key:Int,close:Boolean) {
        if(!visible(p,.84)) return
        val k=pigment(key)
        val wind=sin(2.22*time-.59*p.x+.73*p.z)+.33*sin(3.81*time+key)+ripple(abs(p.z)+1.65)
        val v=p+V(.042*wind,.0,.017*wind)
        rod(V(p.x,3.875,p.z),v,.009,silk)
        ellipsoid(v,.395*a,.34*a,.395*a,M(tints[k],.16,.15,.461,.12,unlit=.29,shadow=false))
        cylinder(v+V(0.0,-.204*a,0.0),.305*a,.027*a,M(dyes[k],rough=.23,alpha=.59))
        if(close) {
            ellipsoid(v+V(-.151*a,.102*a,.32*a),a*.079,a*.042,a*.045,dust(0xfffee7,.86),roll=.41)
            ellipsoid(v+V(.088*a,-.03*a,.344*a),a*.043,a*.042,a*.033,pearl,roll=.35)
            cylinder(v+V(0.0,.32*a,0.0),.072*a,.127*a,gilt)
        }
        val h=.83+.283*n(key+3)
        reflection(v+V(.17*wind*a,-.911*a,.0),.294*a,h*a,yaw,
            M(0xf7ded2,alpha=nf(.073,.163),art=image,unlit=.89,shadow=false),.165*wind)
        group(v, yaw=yaw+.163*wind,roll=.165*wind,scale=a) {
            val width=.324
            rod(V(0.0,.049,0.0),V(0.0,-.535,0.0),.011,bronze)
            panel(V(0.0,-.50-h*.5,0.0),width,h,M(blend(tints[k],0xffeed5,.69),unlit=.52))
            panel(V(0.0,-.855,.009),width-.031,width-.031,M(0xffffff,art=image,unlit=.72,alpha=.57))
            if(close) panel(V(0.0,-.415-h,.009),width,.117,M(dyes[k],unlit=.38))
        }
    }

    private fun Stage.rail(travel:Double,f:Double) {
        val yaw=.242+.29*f
        val lineY=3.709
        // Each set of pegs belongs to its own 3.08 m bay. They pass the eye with the columns.
        for(b in -2..2) group(V(0.0,lineY,-3.08*(b-travel)),yaw=.242) {
            box(zero,4.91,.076,.082,soot)
            box(V(0.0,-.017,.042),4.86,.011,.008,bronze)
            for(s in sides) {
                cylinder(V(2.17*s,.144,.0),.016,.276,bronze)
                cylinder(V(2.17*s,.04,.0),.059,.084,gilt)
            }
        }
        for(b in -1..1) for(d in -2..2) {
            if(!hasWork(b))continue
            val g=(game+b).wrap(games)
            val total=size(g)
            if(d !in -(total/2)..(total-1)/2)continue
            val bay=b-travel
            val depth=-3.08*bay
            val delta = if(b==0) d-spin else d.toDouble()
            val u=delta+bay*5.0
            val x=.894*u+f*((-.222+.241*open)*tanh(u*1.36)-.048*smooth(.0,.91,abs(u)))+.58*depth*tan(yaw)
            if(abs(x)>2.438 || abs(u)>2.76) continue
            val dist=abs(delta)
            val centre=smooth(1.13,.0,dist)
            val song=if(b==0) offset(d) else ((lastPeg[g]?:0)+d).wrap(total)
            val image=cover(g,song)
            val scale=.738+.283*centre-.021*centre*f
            // Pay out the lead strings as they round the nearer post, clearing the name beam.
            val drop=f*smooth(.0,.21,abs(bay))*max(.0,depth*.84+.30*x)*.383
            val length=lineY-(2.493+.227*f+.102*sin(u*2.286)+.143*dist)+drop
            val wave=time*2.08-u*.8
            val gust=(sin(wave)+.42*sin(wave*1.74+1.54))*(.63+.38*cos(.721*time-.29*u))+ripple(dist)
            val breeze=mix(1.0-.683*centre,.41-.353*centre,f)
            val reveal=if(b==0) open*centre*f else .0
            val roll=.067*gust*breeze+.056*sin(reveal*TAU)
            val pitch=.041*breeze*cos(wave)+.052*sin(reveal*PI)
            val turn=yaw+.154*gust*breeze-.068*u+.087*sin(reveal*TAU)
            val peg = V(x*cos(.242),lineY,depth-x*sin(.242))
            if(!visible(peg-V(.0,.96,.0),if(f>.76) .59 else .84)) continue
            val swing=V(cos(turn)*sin(roll),-cos(roll),-sin(turn)*sin(roll))
            val paper=peg+swing*(length+.91*scale)
            reflection(paper,.584*scale,1.057*scale,turn,dust(0xffce7f,.063),roll)
            reflection(paper,.511*scale,.511*scale,turn,M(0xfff2ca,alpha=.119,art=image,unlit=.83,shadow=false),roll)
            ring(peg,.058,.012,gilt,pitch=PI/2)
            group(peg,yaw=turn,pitch=pitch,roll=roll) {
                val r=length-.414*scale
                rod(zero,V(.0,-r,.0),.0104,silk)
                if(dist < 1.58) {
                    if(dist<.825 && f>.2) {
                        val turns=13
                        fun braid(a:Double)=V(.0099*sin(a),-r*a/(PI*turns),.0099*cos(a))
                        for(j in 0 until turns*6) {
                            rod(braid(j*PI/6),braid((j+1)*PI/6),.0028,if(j%12<6) gilt else pearl)
                        }
                    } else rod(V(.008,.0,.002),V(.008,-r,.002),.0031,pearl)
                    for(j in 0..3) cylinder(V(0.0,-r+.028+j*.015,0.0),.014,.009,if(j%2==0) gilt else silk)
                }
                group(V(.0,-length,.0),scale=scale) {
                    val k=pigment(song+3*g)
                    val detailed=dist<.825
                    val full=f>.34 && detailed
                    val active=b==0
                    if(active && dist<2.32) {
                        val seed=lib.starts[g]+song
                        chimeLife(song+g*5,seed,.411,time,Night.v>.5)
                    }
                    glass(k,detailed,full,reveal)
                    if(active) pick(zero,.412,song)
                    val swish=.167*breeze*sin(wave-.56)+.083*breeze*gust
                    group(V(.0,-.08,.0),roll=swish+.098*sin(reveal*TAU),pitch=.098*breeze*sin(wave-.79)) {
                        rod(zero,V(.0,-.408,.0),.008,silk)
                        ellipsoid(V(.0,-.136,.0),.061,.106,.061,gilt)
                        if(full) {
                            ring(V(.0,-.135,.0),.061,.0034,bronze)
                            ring(V(.0,-.145,.0),.061,.0024,pearl)
                            ring(V(.0,-.067,.0),.046,.0031,bronze)
                            ring(V(.0,-.205,.0),.046,.0031,bronze)
                            for(j in 0..7) {
                                val a=j*TAU/8
                                ellipsoid(V(.051*sin(a),-.105,.051*cos(a)),.007,.021,.007,bronze)
                            }
                        }
                        cylinder(V(.0,-.266,.0),.023,.054,bronze)
                        ellipsoid(V(.0,-.309,.0),.038,.043,.038,silk)
                        group(V(.0,-.386,.0),yaw=.227*breeze*sin(wave-.67),roll=.073*breeze*sin(wave-.81)) {
                            tanzaku(k,image,song,g,detailed,full,reveal,breeze,wind=wave)
                            if(active) {
                                pickFace(V(.0,-.51,.022),.556,1.018,song)
                            }
                        }
                    }
                }
            }
        }
    }

    // Map decorations onto the blown dome, including the small distortions left by the pontil.
    private fun skin(a:Double,b:Double,h:Double=.0):V {
        val c=cos(b)
        val r=(.411+.0031*sin(3*a+b)+.0017*cos(7*a-2*b)+h)*c
        return V(r*sin(a),(.388+h)*sin(b)+.0023*sin(4*a)*c,r*cos(a))
    }
    private fun enamel(x:Double,y:Double,lift:Double):V {
        val b=asin(y.coerceIn(-.571,.99))
        val a=asin((x/cos(b)).coerceIn(-.98,.98))
        return skin(a,b,lift)
    }
    private fun Stage.dome(a:V,b:V,c:V,d:V,m:M) {
        fun normal(p:V)=V(p.x,p.y*1.122,p.z).norm()
        curve(a,b,c,d,normal(a),normal(b),normal(c),normal(d),m)
    }
    private fun Stage.blossom(k:Int,large:Boolean) {
        val azalea=if(k%3==0) 0xf64051 else if(k%3==1) 0xe17467 else 0x578ad5
        val pastel=blend(azalea,0xfffce0,.52)
        val stem=dust(0x784032)
        val mirror=if(k%2==0) 1.0 else -1.0
        fun on(x:Double,y:Double,h:Double)=enamel(mirror*x,y,h)
        fun flower(x:Double,y:Double,r:Double,col:Int) {
            val center=on(x,y,.011)
            for(j in 0..4) {
                val a=j*TAU/5+1.443
                fun petal(t:Double,b:Double)=on(x+r*t*cos(a+b),y+r*t*sin(a+b),.015)
                val tip=petal(1.0,.0)
                val m=dust(blend(col,0xfff7e3,.105*j))
                quad(center,petal(.712,-.644),tip,petal(.712,.644),m)
                tri(center,petal(.537,-.13),petal(.521,.095),dust(0xf8d566))
            }
            ellipsoid(center+V(.0,.0,.006),.015,.015,.015,dust(0xfff0b6))
        }
        for(i in 0..8) {
            fun twig(t:Double,d:Double)=on(-.839+1.548*t,-.361+.547*t*t+d,.008)
            val a=i/9.0
            val b=(i+1.0)/9.0
            quad(twig(a,.0),twig(b,.0),twig(b,.032-.022*b),twig(a,.032-.022*a),stem)
        }
        flower(.122,-.062,.234,azalea)
        flower(-.374,-.215,.161,0xffeecb)
        if(large) {
            flower(.509,.169,.143,pastel)
            flower(-.316,.366,.093,0xffedc2)
        }
    }
    private fun Stage.glass(k:Int,detailed:Boolean,full:Boolean,reveal:Double) {
        val blue=blend(tints[k],0x90f1e9,.37)
        val darkBlue=dyes[k]
        val clear=air(0xe6ffff,0xb0eeff)
        run {
            val slices=if(detailed)56 else 32
            val rows=if(detailed)16 else 10
            // One continuous, double-sided blown surface. Only the rolled edge
            // carries glass thickness, avoiding coincident transparent passes.
            run {
                val count=slices
                val levels=rows
                val da=TAU/count
                val db=2.145/levels
                for(i in 0 until count) {
                    val a=i*da
                    fun pt(u:Double,b:Double)=skin(u,b)
                    var p=pt(a,-.612)
                    var q=pt(a+da,-.612)
                    val side=abs(sin(a+.5*da))
                    val rim=side.pow(9.0)
                    for(j in 1..levels) {
                        val b=-.612+j*db
                        val u=pt(a,b)
                        val v=pt(a+da,b)
                        val band=.5+.5*cos(b*6.0+.46*sin(a*3.0))
                        val env=blend(blend(darkBlue,blue,.56+band*.39),clear,
                            (.31+.19*sin(3*a+b))*cos(b)+smooth(.63,1.52,b)*.84+rim*.55)
                        val opacity=.089+rim*.185+.038*band
                        dome(u,v,q,p,M(env,.14,.34,opacity,.038,unlit=.68,shadow=false))
                        p=u
                        q=v
                    }
                }
            }
        }
        if(!detailed) {
            if(k%3==1)blossom(k,false)
            ellipsoid(skin(-.588,.451,.009),.056,.013,.013,dust(0xfffbe1,.86),roll=.712)
        }
        // The lip is one rolled glass profile, with softly varying incident
        // light baked around its circumference. No stacked subpixel rings.
        val rimTone=blend(blue,clear,.37)
        val da=TAU/64.0
        for(j in 0 until 64){
            fun lip(a:Double,b:Double):V {
                val v=skin(a,-.612)
                return v+V(sin(a)*cos(b),sin(b),cos(a)*cos(b))*.012
            }
            val a=j*da
            for(m in 0..4){
                val b=TAU*m/5
                val tint=blend(darkBlue,rimTone,.58+.23*sin(b)+.11*cos(a*3))
                quad(lip(a,b),lip(a+da,b),lip(a+da,b+TAU/5),lip(a,b+TAU/5),
                    M(tint,rough=.59,alpha=.46,unlit=.91,shadow=false))
            }
        }
        if(detailed) {
            fun gleam(a:Double,b:Double,deltaA:Double,deltaB:Double,w:Double,color:Int,alpha:Double,steps:Int=10) {
                val h=.014
                fun pt(u:Double,s:Double):V {
                    val r=w*s*sin(PI*u).coerceAtLeast(.0).pow(.61)
                    return skin(a+u*deltaA-r*deltaB,b+u*deltaB+r*deltaA,h)
                }
                for(i in 0 until steps) {
                    val u=i.toDouble()/steps
                    val v=(i+1.0)/steps
                    quad(pt(u,-1.0),pt(v,-1.0),pt(v,1.0),pt(u,1.0),dust(color,alpha))
                }
            }
            // The long white crescent is the garden opening. Amber posts reflect in the opposite arc.
            val white=air(0xfffee6,0xe8fbff)
            val shift=.012*sin(time*.72)
            gleam(-1.24+shift,-.16,.51,1.28,.113,clear,.36)
            gleam(-1.19+shift,-.025,.327,.966,.032,white,.93)
            gleam(-.909+shift,.38,.36,.52,.047,white,.76)
            gleam(-.99,.94,1.64,.17,.012,white,.81)
            gleam(.58,.799,.52,-.57,.094,0xffbe74,.39)
            gleam(1.418,-.31,-.12,.887,.025,white,.82)
            gleam(.284,-.505,1.04,.131,.017,clear,.87)
            gleam(-1.392,-.556,1.64,.012,.018,white,.36)
            gleam(-1.37,-.439,.615,.027,.018,blue,.74)
            if(full) {
                // Reflected row of furin in the upper shoulder of the glass.
                for(j in 0..5) {
                    val t=j/5.0
                    val a=1.09-.697*t
                    val b=.193+.451*sqrt(t)
                    val r=.067-.044*t
                    val col=if(j%2==0) 0xffc176 else 0xef7545
                    gleam(a,b-.126,.018,.631,.009,col,.42,5)
                    gleam(a-r,b,r*2,.023,.41,white,.59,5)
                    gleam(a-.006,b-r*1.03,-.046,-2.46*r,.137,col,.64,4)
                }
                for(j in 0..15) {
                    val a=n(j+21)*2.66-1.33
                    val b=.389+n(j+48)*.83
                    val r=.0013+.0032*n(j+68)
                    ellipsoid(skin(a,b,.012),r,r*1.38,r,dust(white,.76))
                }
            }
            if(k==1 || k==5)blossom(k,false)
            for(j in 0..5) {
                val x=.483+.09*sin(j*1.26)
                val y=.126+j*.095
                val p=enamel(x,y,.016)
                val r=.008+.013*n(j+639)
                ring(p,r,.0021,dust(white,.85),pitch=PI/2)
                ellipsoid(p+V(-.36*r,.44*r,.007),.0029,.0029,.0029,dust(white))
            }
            for(side in sides) {
                glow(V(side*.216,-.215,.25),.181+.043*reveal,clear,.29+.37*reveal)
            }
            glow(skin(-.804,.648,.017),.128,white,.49)
        }
        cylinder(V(.0,.387,.0),.057,.062,M(blue,.2,.13,.62,shadow=false))
        cylinder(V(.0,.411,.0),.052,.019,bronze)
        cylinder(V(.0,.425,.0),.044,.012,gilt)
        if(detailed) {
            ring(V(0.0,.371,.0),.108,.0038,dust(clear,.53))
            ring(V(0.0,.375,.0),.095,.0026,dust(0xffe3a9,.71))
            ring(V(.0,.467,.0),.042,.008,silk,pitch=PI/2)
            ellipsoid(V(.0,.518,.0),.027,.031,.027,gilt)
            rod(V(.0,.395,.0),V(.0,-.09,.0),.006,silk)
            rod(V(.008,.395,.0),V(.008,-.09,.0),.0025,pearl)
        }
    }

    private fun Stage.tanzaku(k:Int,image:Int,song:Int,g:Int,detailed:Boolean,full:Boolean,
                              reveal:Double,breeze:Double,wind:Double) {
        val color=dyes[k]
        val cream=air(0xffefd0,0xf9dfac)
        val sheet=M(cream,rough=.98,unlit=.657,alpha=.973)
        val dyed=M(color,rough=.80,unlit=.41)
        val foil=M(0xffd77a,.53,.32,unlit=.54)
        // Leave a flat window for the print. The exposed margins and wet lower edge can flex.
        val curl=.031+.024*breeze*sin(wind-1.66)
        val twist=.017*(.18+.82*breeze)*sin(wind-1.21)
        fun point(x:Double,y:Double,h:Double=.0):V {
            val v=smooth(.936,1.124,y)
            val edge=smooth(.232,.293,abs(x))
            val bend=sin(wind-2.63*y)
            val z=v*(curl+twist*x*4.0)+edge*(.012+.007*bend)+h
            return V(x+v*.014*breeze*bend,-y+.007*edge*bend+.012*v*v,z)
        }
        fun paperNormal(x:Double,y:Double):V {
            val t=((y-.936)/.188).coerceIn(.0,1.0)
            val e=((abs(x)-.232)/.061).coerceIn(.0,1.0)
            val dx=smooth(.936,1.124,y)*twist*4.0+sign(x)*e*(1.0-e)*(.012+.007*sin(wind-2.63*y))*98.36
            val dy=t*(1.0-t)*(curl+twist*x*4.0)*31.915
            return V(-dx,dy,1.0).norm()
        }
        if(reveal>.002) for(s in sides) {
            // Three folded leaves on either side of the tanzaku become a little byōbu.
            var p=V(.286*s,-.16,-.015)
            for(i in 0..2) {
                val a=PI*(1.0-reveal)+(.29+.11*i)*reveal*(if(i==1) -1 else 1)
                val dir=V(s*cos(a),.0,-sin(a))
                val front=V(s*sin(a),.0,cos(a))
                val next=p+dir*.102
                val rise=.029*i
                val v=V(.0,-.758+rise,.0)
                val u=V(.0,rise,.0)
                val paper=M(blend(color,0x26344e,i*.16),rough=.89,unlit=.51)
                quad(p+u,next+u,next+v,p+v,paper)
                rod(p+u,p+v,.0039,foil)
                rod(p+u,next+u,.0039,foil)
                rod(p+v,next+v,.0039,foil)
                if(i==2) rod(next+u,next+v,.0039,foil)
                fun at(x:Double,y:Double) = p+dir*x+V(.0,-y,.0)+front*.004
                for(j in 0..4) {
                    val base=.332+.068*j-.051*i
                    val x=.022+.024*(j%3)
                    quad(at(.0,base),at(x,base-.039),at(.103,base-.052),at(x,base-.026),foil)
                    tri(at(x+.009,base-.03),at(.095,base-.016),at(.101,base+.009),foil)
                }
                if(i==1) {
                    val center=at(.052,.12)
                    for(j in 0..13) {
                        val a0=j*TAU/14
                        val a1=(j+1.0)*TAU/14
                        tri(center,at(.052+.040*cos(a0),.12+.04*sin(a0)),at(.052+.04*cos(a1),.12+.04*sin(a1)),foil)
                    }
                }
                p=next
            }
        }
        val xs=doubleArrayOf(-.287,-.265,-.236,.236,.265,.287)
        val rows=doubleArrayOf(.0,.09,.193,.4,.602,.698,.829,.945,.968,.996,1.015,1.037,1.059)
        for(i in 1 until rows.size) for(j in 1 until xs.size) {
            val a=xs[j-1]
            val b=xs[j]
            val u=rows[i-1]
            val v=rows[i]
            val m=when {
                i>=8 && i<12 -> dyed
                j==1 || j==5 -> M(blend(cream,0xffbd66,.24),rough=.78,unlit=.67)
                else -> sheet
            }
            curve(point(a,u),point(b,u),point(b,v),point(a,v),
                paperNormal(a,u),paperNormal(b,u),paperNormal(b,v),paperNormal(a,v),m)
        }
        panel(V(.0,-.431,.005),.526,.526,foil)
        panel(V(.0,-.431,.008),.513,.513,ink)
        panel(V(.0,-.431,.011),.502,.502,M(0xffffff,art=image,rough=.73,unlit=.86))
        panel(V(.0,-.82,.014),.524,.141,M(0xffffff,art=inscription(song,7,g),rough=.9,unlit=.93))
        ring(V(.0,-.061,.008),.028,.008,gilt,pitch=PI/2)
        cylinder(V(.0,-.061,.007),.021,.009,ink,pitch=PI/2)
        rod(V(.0,.032,.0),V(.0,-.063,.025),.007,silk)
        for(y in doubleArrayOf(.147,.697,.94,1.036)) {
            quad(point(-.273,y,.004),point(.273,y,.004),point(.273,y+.006,.004),point(-.273,y+.006,.004),foil)
        }
        if(!detailed) {
            for(i in -3..3) {
                val x=i*.069
                val y=.992
                quad(point(x-.017,y,.009),point(x,y-.019,.009),point(x+.017,y,.009),point(x,y+.019,.009),foil)
            }
            return
        }
        for(s in sides) {
            val x=s*.270
            for(j in 1 until rows.size) {
                val a=rows[j-1]
                val b=rows[j]
                quad(point(x,a,.004),point(x+.003,a,.004),point(x+.003,b,.004),point(x,b,.004),foil)
            }
            // Small two-colour agemaki knot fixed through the eyelet.
            fun knot(t:Double,d:Double):V =
                V(s*(.009+.064*sin(PI*t)), -.036+.028*sin(TAU*t)+d,.024+.019*t)
            for(i in 0..8) {
                val a=i/9.0
                val b=(i+1.0)/9.0
                rod(knot(a,.0),knot(b,.0),.0065,silk)
                if(full) rod(knot(a,.005),knot(b,.005),.0023,foil)
            }
            rod(V(.0,-.038,.041),V(s*.039,-.112,.026),.004,silk)
            ellipsoid(V(s*.039,-.112,.026),.008,.011,.008,gilt)
            for(j in 0..2) {
                val a=.217-j*.039
                panel(V(s*a,-.078,.008),.022,.022,if(j==1) foil else dyed,roll=PI*.25)
            }
        }
        ellipsoid(V(.0,-.035,.049),.014,.013,.012,gilt)
        // A narrow seigaiha hem leaves the printed title unobstructed.
        for(col in -2..2) {
            val x=.104*col
            val y=1.006
            for(j in 0..(if(full) 2 else 1)) {
                val r=.050-.014*j
                val mat=if(j==1) dust(0xfff4cc,.69) else foil
                fun curve(t:Double,w:Double) = point(x+(r+w)*cos(t),y-(r+w)*sin(t),.007)
                for(i in 0..7) {
                    val a=i*PI/8
                    val b=(i+1.0)*PI/8
                    quad(curve(a,.0),curve(b,.0),curve(b,.0034),curve(a,.0034),mat)
                }
            }
        }
        val petals=(song%9)+1
        for(i in 0 until petals) {
            val x=(i-(petals-1)*.5)*.029
            val y=1.021
            quad(point(x-.007,y,.008),point(x,y-.009,.008),point(x+.007,y,.008),point(x,y+.009,.008),foil)
        }
        if(full) {
            for(i in 0..83) {
                val x=(n(i*7)-.5)*.539
                val y=.008+n(i*7+1)*.127
                tri(point(x,y,.003),point(x+.007,y-.001,.003),point(x+.014,y+.005,.003),dust(0xbb894d,.38))
            }
            glow(V(-.268,-.231,.027),.136,0xffe29a,.221)
        }
    }

    private fun Stage.garden(f:Double) {
        // The garden is fixed outside the moving gallery. Wrap its remote ends behind the camera.
        fun passing(z:Double,period:Double=18.48):Double {
            val shifted=z+3.08*lane
            return shifted-period*ceil((shifted-5.76)/period)
        }
        val pool=air(0x287477,0x123652)
        box(V(-8.9,-.55,-18.0),13.0,.299,56.0,M(pool,.21,.115,unlit=.27))
        box(V(-8.9,-.678,-18.0),13.0,.27,56.0,soot)
        val disk=V(-8.13,5.28,-7.63)
        val aureole=air(0xffedad,0xc7f3ff)
        ellipsoid(disk,.616,.616,.616,dust(aureole))
        glow(disk+V(.49,.0,.47),3.02,aureole,.88)
        val base=air(0x154d48,0x0d2843)
        val lime=air(0xb0d345,0x3e918a)
        val sky=air(0x4d9c86,0x215f78)
        // Bamboos beyond the pond.
        for(i in 0..44) {
            val z=passing(5.31-i*.64,27.72)
            val x=-8.12-n(i*5)*3.15
            val tint=blend(base,sky,n(327+i))
            val step=n(i+294)-.5
            rod(V(x,-.68,z),V(x+.8*step,8.2,z+step*1.9),.026+.058*n(240+i),M(tint))
        }
        for(i in 0..23) {
            val b=127*i
            val x= -5.52-2.65*n(b)
            val z=passing(5.38-i*.827)
            val y=1.32+n(b+2)*4.31
            val p=V(x,y,z)
            if(!visible(p,2.6)) continue
            val bark=M(air(0x463d2a,0x1e2738))
            val tint=blend(base,lime,.19+.59*n(b+8))
            val crown=blend(tint,sky,.14+.48*n(b+7))
            val tall=V(-.56*n(b+25),1.019,n(b+51)-.5)
            val fork=p-tall
            rod(V(x-.42,-.53,z-.35),fork,.11+.051*n(b+8),bark)
            rod(fork,p,.074,bark)
            rod(fork,fork+V(.707,.827,-.395),.041,bark)
            ellipsoid(p,1.18,.513,1.51,M(crown,rough=.97),roll=.145)
            ellipsoid(p+V(.678,.103,.816),.828,.326,1.176,M(tint,rough=.97),roll=.195)
            ellipsoid(p+V(.82,-.31,-.633),.858,.329,.837,M(tint,rough=.97),roll=-.16)
            // Split sprays of narrow leaves catch the light at the edge of the canopy.
            for(j in 0..47) {
                val key=b+j*5
                val a=n(key)*TAU
                val pp=p+V(.318+1.47*sin(a),n(key+1)*.758-.448,1.664*cos(a))
                val color=blend(base,if(j%4==0) sky else lime,.19+.8*n(key+4))
                val v=V(.063+n(key+2)*.268,n(key+3)*.288-.13,.12*sin(a))
                val w=V(-.043,.055,.028)
                val stem=pp-v*.319
                val tip=pp+v+V(.0,.021*sin(.81*time+key*.35),.0)
                val fold=pp+v*.27+V(.0,.037,.0)
                quad(stem,pp+w,tip,fold,M(color,unlit=.43,shadow=false))
                quad(stem,fold,tip,pp-w,M(blend(color,base,.32),unlit=.31,shadow=false))
            }
        }
        for(i in 0..31) {
            val p=V(-3.31-1.61*n(i*21),-.176,passing(n(i*21+1)*15.11-11.0))
            val r=.235+.51*n(25+i)
            ellipsoid(p,r,.56*r,.872*r,M(air(0x364b44,0x1a263e)))
            if(i%2==0) {
                ellipsoid(p+V(.0,r*.414,.0),r*.897,r*.408,r*.894,M(blend(base,lime,.438)))
            }
            val a=p+V(.2,-.211,.4)
            val u=a+V(.0,.0,.119+.268*cos(i*.34+time))
            quad(a,u,u+V(.045,.0,.0),a+V(.045,.0,.0),dust(air(0xb6ffff,0x80d9ef),.451))
        }
        for(i in 0..6) {
            val z=passing(2.23-i*2.47)
            val p=V(-3.713,.468,z)
            if(!visible(p,1.37)) continue
            val leaf=M(blend(base,sky,n(218+i)))
            for(j in 0..3) {
                val b=i*43+j*5
                val v=p+V(.23*n(b),n(b+2)*.32,n(b+1)*1.45-.71)
                ellipsoid(v,.495,.394,.379,leaf)
                val flower=blend(0x7779d3,0xef9ed6,n(b+3))
                for(k in 0..4) {
                    val a=k*TAU/5
                    ellipsoid(v+V(.33+.11*cos(a),.28+.071*sin(a),.145*sin(a)),.089,.093,.091,
                        M(blend(flower,0xdbe8ff,n(b+4+k)*.58),rough=.94))
                }
            }
        }
        for(i in 0..4) {
            val p=V(-3.847,.0,1.79-i*6.16+3.08*(lane-2*floor(lane*.5)))
            if(!visible(p+V(.0,1.0,.0),1.23)) continue
            val stone=M(air(0x828473,0x385173),rough=.96)
            val aged=M(air(0x515948,0x2b4664),rough=.97)
            val lamp=air(0xffda7f,0xff983f)
            cylinder(p+V(.0,.475,.0),.138,1.52,stone)
            cylinder(p+V(.0,1.068,.0),.229,.152,aged)
            box(p+V(.0,1.18,.0),.596,.118,.596,stone)
            box(p+V(.0,1.418,.0),.364,.39,.364,M(lamp,unlit=.95,emission=.46))
            for(a in sides) for(b in sides) {
                box(p+V(a*.182,1.433,b*.182),.078,.468,.078,aged)
                tri(p+V(.0,1.931,.0),p+V(.475*a,1.65,-.475*b),p+V(.475*a,1.65,.475*b),aged)
                tri(p+V(.0,1.931,.0),p+V(-.475*a,1.65,.475*b),p+V(.475*a,1.65,.475*b),stone)
            }
            cylinder(p+V(.0,1.937,.0),.114,.073,aged)
            ellipsoid(p+V(.0,2.05,.0),.085,.131,.085,stone)
            glow(p+V(.211,1.416,.2),.85,lamp,nf(.2,.73))
        }
        val branch=M(air(0x443223,0x182231))
        val from=V(-3.842,3.425,passing(-1.75))
        val to=from+V(1.074,-.395,-2.198)
        rod(from,to,.038,branch)
        for(i in 0..7) {
            val center=mix(from,to,i/7.0)
            val endpoint=center+V(.491*n(i+53),-.62*n(i+42),-.72)
            rod(center,endpoint,.013,branch)
            for(j in 0..3) {
                val b=i*71+j*9
                val node=mix(center,endpoint,(j+1.0)/4.0)
                val p=node+V(.052,.047+.044*n(b+4),if(j%2==0) -.111 else .143)
                rod(node,p,.0041,branch)
                val color=blend(base,lime,.25+.73*n(b+6))
                maple(p,.133+.081*n(b+2),color,1.1+.63*n(b),-.48-1.74*n(b+1)+.09*sin(time*1.23-i))
            }
        }
        if(f>.15) glow(V(-3.044,2.8,-5.42),2.37,aureole,nf(.117,.054)*f)
    }

    private fun Stage.maple(p:V,r:Double,c:Int,yaw:Double,roll:Double) {
        group(p,yaw=yaw,roll=roll,scale=r) {
            for(i in -2..2) {
                val a=i*.681
                val u=V(sin(a),cos(a),.0)
                val v=V(cos(a),-sin(a),.0)
                val h=1.0-.139*abs(i)
                val axis=u*h+V(.0,.0,.168)
                val m=M(c,rough=.97,unlit=.49,shadow=false)
                quad(zero,u*.476-v*.183,axis,u*.476+v*.208,m)
                tri(zero,axis,u*.406+v*.027+V(.0,.0,.095),dust(blend(c,0xffdc72,.69)))
            }
        }
    }

    private fun Stage.motes(f:Double) {
        for(i in 0..61) {
            val b=41*i
            val a=TAU*n(b)+time*(.51+.36*n(b+1))
            val x=-2.47+4.6*n(b+2)+.31*cos(a)
            val z=1.21-12.7*n(b+3)+.17*sin(a)
            val y=.48+3.04*n(b+4)+.193*sin(a)
            val p=V(x,y,z)
            val r=.004+.012*n(b+5)
            val amount=.47+.413*sin(a*1.74)
            val col=if(i%3==1) nc(0xffdf78,0x79ffce) else 0xffdf78
            val shown=if(i%3==0) 1.0 else Night.v
            if(shown>.001) {
                ellipsoid(p,r*.58,r*.58,r*.58,dust(col,amount*shown))
                glow(p,.15,col,amount*shown*nf(.28,.65))
            }
        }
        for(i in 0..6) {
            val t=(time*.053+n(i+240))%1.0
            val x=-3.04+4.94*t+.26*sin(i+t*19)
            val y=3.38-3.36*t+.42*sin(i+t*11.2)
            val z=-1.17-8.33*n(i+643)+.48*cos(20*t)
            val color=blend(0x7d9f3d,0xd88431,n(i+469))
            maple(V(x,y,z),.073+f*.033,color,t*15.1+i,t*23.7+i)
        }
    }
}
