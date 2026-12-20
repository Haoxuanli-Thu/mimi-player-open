package app.mimi.player.field.scenes

import kotlin.math.*

/**
 * The front of the row is a chain stored under the last few records. Distances
 * along the two feeder bends and the circular guide are measured in case widths.
 * Each pin stays one link behind the preceding one even when the user reverses.
 */
internal class Track : Study {
    private val rail = Rail()
    private var circuit=CarrierLoop(1)
    private val zero = V(0.0, 0.0, 0.0)
    private val up = V(0.0, 1.0, 0.0)
    private val bronze = M(0x825128, .66, .31)
    private val brass = M(0xcc9349, .72, .28)
    private val leaf = M(0xf6cb81, .69, .21, emission=.09, shadow=false)
    private val celadon = M(0x8ac3ac, .13, .18)
    private val lip = M(0xbeebd2, .20, .15, shadow=false)
    private val enamel = M(0x1a514b, .20, .18)
    private val lacquer = M(0x132f2d, .25, .21)
    private val slot = M(0x11201f, .12, .41, shadow=false)
    private val shu = M(0xb63820, .15, .22, emission=.09)
    private val wood = M(0x633821, .03, .43, wood=.89)
    private val glint = M(0xfff2cc, .50, .16, emission=.38, shadow=false)
    private val clearEdge = M(0xe7fff5, .31, .14, alpha=.49, shadow=false)
    // The diagonal of a rotating carriage sole needs 0.44 of radial clearance
    // in addition to the outer ceramic radius of 0.856.
    private val radius = 1.305
    private val centre = 2.57
    private val angle = 1.145
    private val step = radius * angle
    private val start = .03
    private fun bend(a: Double) = V(radius*sin(a), .09, centre+radius*cos(a))

    /** One small lookup per feeder avoids varying the chain speed on cubic bends. */
    private class Guide(p: V, a: V, b: V, q: V) {
        private val points = Array(81) { i ->
            val t = i/80.0
            val k = 1.0-t
            p*(k*k*k) + a*(3.0*k*k*t) + b*(3.0*k*t*t) + q*(t*t*t)
        }
        private val distance = DoubleArray(points.size).also {
            for (i in 1 until points.size) it[i] = it[i-1] + (points[i]-points[i-1]).length()
        }
        val length = distance.last()
        fun point(x: Double): V {
            val at = distance.binarySearch(x)
            if (at >= 0) return points[at]
            val i = (-at-1).coerceIn(1, points.lastIndex)
            return mix(points[i-1], points[i], (x-distance[i-1])/(distance[i]-distance[i-1]))
        }
    }

    private val feed = Guide(V(0.0,.09,start), V(0.0,.09,.78),
        bend(angle*2.0)+V(cos(angle*2.0),0.0,-sin(angle*2.0))*.66, bend(angle*2.0))
    private val takeUp = Guide(bend(-angle*2.0),
        bend(-angle*2.0)-V(cos(angle*2.0),0.0,sin(angle*2.0))*.54,
        V(-.70,.09,.74), V(-.70,.09,.04))
    private val nose = feed.length + 2.0*step
    private val end = nose + 2.0*step + takeUp.length
    private val linkCount = 47
    // The first case left on the rack is centred at z = -.96. Stop the
    // chain short of its lower lip, including the brass hinge radius.
    private val tail = -.79-start
    private val link = (end-tail)/linkCount
    private fun path(x: Double): V = when {
        x < 0.0 -> V(0.0,.09,start+x)
        x < feed.length -> feed.point(x)
        x < nose+2.0*step -> bend((nose-x)/radius)
        else -> takeUp.point(x-nose-2.0*step)
    }
    private fun heading(x: Double): Double {
        val t = path(x+.014)-path(x-.014)
        // A sleeve has no preferred direction. Fold the angle back into its front hemisphere.
        return atan2(t.x*sign(t.z), abs(t.z))
    }

    override fun draw(s: Stage) = with(s) {
        val f = focus.coerceIn(0.0,1.0)
        val release = smooth(.012,.207,f)
        val travel = smooth(.109,.969,f)
        val settle = smooth(.702,1.0,f)
        if(circuit.count!=count)circuit=CarrierLoop(count)
        val connect=smooth(.51,.875,f)
        val opening = smooth(.0,.94,open)*settle*(1.0-seek)
        val key = smooth(.0,.93,f)
        val orbit = sin(PI*travel)
        val sun = nc(0xe8dfc7,0x152e35)
        backdrop(blend(shelfTop, nc(0xd1d6c1,0x122735), key),
            blend(shelfBottom, nc(0xe4dac0,0x0e1d26), key), .011)
        light(nc(0xffedd5,0xbde7fa), nf(1.0,.80), nf(.52,.38))

        // The viewer follows the selected shoe through the first bend, then
        // centres on the water. The last few degrees at the front expose the hinges.
        val shoulderPan = .70*smooth(.147,.326,f)*smooth(.79,.44,f)
        val rearView = settle*(1.0-opening)
        val target = mix(shelfAim, V(.002,.518,centre-.074), travel) +
            V(shoulderPan, .21*orbit, .31*orbit) +
            V(.0,.132,-.108)*rearView +
            V(-.058,.35,.695)*opening
        val shoulder = mix(shelfEye-shelfAim, V(-.34,7.16,6.65), key) +
            V(.21,3.20,-.19)*orbit + V(0.0,.42,-.19)*(seek*settle)
        val offsetEye = mix(shoulder,V(.21,4.17,5.49), opening)
        val fov = 46.0 + 2.5*orbit - 1.5*opening + 1.27*sin(PI*smooth(.177,.60,f))
        // Move the plane of focus back along the same ray. The first rack
        // spines stay sharp without moving the lens when a finger lands.
        val yawWide=if(wide)-.77*travel*(1.0-opening*.93) else .0
        val orbitArm=V(offsetEye.x*cos(yawWide)+offsetEye.z*sin(yawWide),offsetEye.y,
            offsetEye.z*cos(yawWide)-offsetEye.x*sin(yawWide))
        camera(target+orbitArm,target-orbitArm.norm()*(1.11*rearView),fov,-.044*orbit)
        fog(sun, mix(18.0,offsetEye.length()+.61+.76*rearView,key),
            mix(40.0,offsetEye.length()+4.22+2.11*rearView,key))
        shelf(1.0-smooth(.42,.81,f), .39*smooth(.0,.36,f))
        if (f <= .001) {
            for (d in 0..2) if(available(d))jewel(home(d),homeScale(d),art(d),pitch=homePitch(d),song=offset(d))
            return@with
        }

        // Concealed drawer first, chain second, porcelain last. The rim cannot
        // rise until the tray clears the existing edge of the record shelf.
        val slide = smooth(.036,.461,f)
        table(slide)
        val guide = smooth(.043,.209,f)
        val head = mix(1.295,end,travel)
        if (guide > .001 && connect<.97) tracks(guide,slide,head)
        val raise = smooth(.45,.79,f)
        if (raise > .0001) group(V(0.0,-.341*(1.0-raise),centre)) { basin(raise) }
        val bamboo = smooth(.629,.916,f)
        if (bamboo > .0001) group(V(-.251,-.718*(1.0-bamboo),centre-.887)) { spout(bamboo) }

        val deck = -.157*(1.0-release)
        // The spaced shelf initially places the fifth shoe behind the fixed
        // guide. Feed that last link out of the rack as the risers withdraw.
        val inlet = if (f<.39) mix(min(tail,home(2).z-.102-start),tail,smooth(.18,.39,f)) else tail
        val links = ceil((head-inlet)/link).toInt().coerceIn(1,linkCount)
        val pins = Array(links+1) { i -> path(max(inlet,head-i*link))+up*deck }
        if(connect<.97)for (i in 0 until links) {
            val lock = smooth(0.0,.94,head-i*link)*release
            rail.slat(this,pins[i+1],pins[i],i,lock,pins.getOrNull(i+2),pins.getOrNull(i-1))
        }
        if(connect>.001)returnPath(connect)
        val n=min(count,circuit.seats)
        for (d in -(n/2)..(n-1)/2) {
            if(abs(d)<=2 || connect>.001)carriage(d,release,travel,settle,opening,connect)
        }
    }

    /** The same running distance drives both the sole and the bottom hinge. */
    private fun Stage.carriage(d:Int, release:Double, travel:Double, settle:Double, opening:Double, connect:Double) {
        val rise=if(d in -2..-1)SleeveFeed.rise(state.which,d,focus) else 1.0
        if(rise<=.0)return
        val q=circuit.position(d-spin)
        val n=abs(q)
        val behind=smooth(1.92,3.13,n)*connect
        val hero=smooth(.94,.0,n)
        val display=hero*settle
        val lid=opening*smooth(.53,.0,n)
        val rear=abs(d)>2
        val startPose=if(rear)circuit.point(q)-up*1.26 else home(d)
        val pitch0=if(rear).0 else homePitch(d)
        val width=mix(1.0,.934,travel)
        val first=startPose.z-start-.4425*sin(pitch0)
        val advance=when(d){-2->.45;-1->.07;else->.0}
        val along=mix(first,nose-step*q.coerceIn(-2.0,2.0),travel)+advance*sin(PI*travel)
        val foot=if(rear)circuit.point(q) else mix(path(along),circuit.point(q),connect)
        val axis=mix(V(startPose.x,.09,first+start),foot,release)
        val stand=if(rear)1.0 else smooth(.01+.018*(d+2),.246+.015*(d+2),focus)
        val hinge=smooth(.24,.74,travel)
        val stow=smooth(.15,.91,opening)*smooth(.56,.95,n)*(1.0-behind)
        val drift=atan2(foot.x,foot.z-centre)
        val swivel=mix(heading(along.coerceAtMost(feed.length)),.65*sin(1.45*drift),
            smooth(feed.length-.58,feed.length+.52,along))
        val face=-.234*sin(q*1.64)+.071*q
        val yaw=mix(mix(mix(swivel*release,face,settle),sign(q)*1.1,stow),-.07*axis.x,behind)
        val pitch=mix(pitch0*(1.0-stand)-(.139+.237*hinge+.047*hero)*stand-
            .075*lid+.032*sin(travel*PI*2.0)*stand+.163*stow,-.142,behind)
        val lift=max(.035,mix(.035,.256+.031*display,hinge)+.146*lid-.024*stow-.103*behind)
        val below=if(rear)1.35*(1.0-connect) else SleeveFeed.clearance*(1.0-rise)
        val root=V(axis.x,.145-.157*(1.0-release)-below,axis.z)
        val baseY=mix(startPose.y-.4425*cos(pitch0),root.y+lift,release)
        val hidden=circuit.hood && n>circuit.half-.47
        if(release>.008 && !hidden) {
            // The same carriage, clamp and insert pass through both bends.
            rail.shoe(this,root,yaw,width,lift,display)
        }
        if(hidden)return
        val hingePos=V(root.x,baseY,root.z)
        group(hingePos,yaw=yaw,pitch=pitch) {
            val slide = .455*lid
            if (slide > .002) {
                box(V(.5*slide,-.022,-.029),.57+slide,.046,.103,bronze)
                box(V(.5*slide,.003,-.029),.52+slide,.011,.098,leaf)
                for (side in intArrayOf(-1,1))
                    cylinder(V(slide+.231*side,.009,-.026),.024,.025,brass)
            }
            val mid = V(slide,width*.4425,0.0)
            if (lid < .001) {
                val reachable=focus>.78 && (!circuit.hood || foot.z>circuit.turnZ+.63)
                // No change in the case mould, no second lower placard and no
                // blank spine at the handover. Only perspective changes its size.
                jewel(mid,width,art(d),song=if(reachable || focus<.19)offset(d) else -1,
                    detail=true,printSpine=connect<.01)
            } else group(mid, scale=width) { opened(d,lid) }
            if(connect>.001){
                val visible=!circuit.hood || foot.z>circuit.turnZ+.63
                // Hinge around the case edge; emergence cannot rotate through the cover.
                group(V(.0,width*.883*(1.0-connect),.0),scale=connect){
                    hingedTitle(offset(d),width,behind,visible && focus>.85)
                }
            }
        }
    }

    /** One physical return joins both sides. Only libraries longer than this
     * cabinet reload a carrier, fully behind the solid rear storage arch. */
    private fun Stage.returnPath(amount:Double){
        val run=circuit
        val rear=run.turnZ
        group(V(.0,-.46*(1.0-amount),.0)){
            val l=3.15-rear
            box(V(.0,-.141,2.04-l*.5),2.83,.269,l,wood)
            for(side in intArrayOf(-1,1)){
                box(V(side*1.385,.012,2.04-l*.5),.061,.074,l,bronze)
                box(V(side*1.38,.054,2.04-l*.5),.016,.009,l,leaf)
            }
            val total=run.seats*8
            for(k in 0 until total){
                val a=run.point(k/8.0)
                val b=run.point((k+1)/8.0)
                val tangent=(b-a).norm()
                val out=V(tangent.z,.0,-tangent.x)
                for(side in intArrayOf(-1,1)){
                    val shift=out*(.176*side)-up*.051
                    rod(a+shift,b+shift,.023,brass)
                }
            }
            // Links advance by the same fractional detent as the cases, in either direction.
            for(k in 0 until run.seats*4){
                val a=run.point(k*.25-spin)
                val b=run.point(k*.25-spin+.25)
                val v=b-a
                box((a+b)*.5,.419,.053,v.length()*.965,if(k%4==0)bronze else lacquer,yaw=atan2(v.x,v.z))
                if(k%4==0)cylinder(a+up*.027,.067,.045,leaf)
            }
            if(run.hood){
                box(V(.0,.626,rear-.375),2.18,1.33,1.41,wood)
                box(V(.0,1.317,rear-.375),2.26,.093,1.51,lacquer)
                box(V(.0,1.379,rear-.375),2.27,.028,1.51,brass)
                for(k in -8..8)box(V(k*.119,.66,rear+.346),.044,1.23,.035,bronze)
                // A pearl paper insert keeps dark ink legible throughout twilight.
                box(V(.0,1.403,rear-.35),1.816,.431,.033,M(nc(0xffedca,0xd5c3a6),rough=.55,
                    unlit=nf(.28,.81)),pitch=-PI*.5)
                panel(V(.0,1.424,rear-.35),1.802,.393,M(0xffffff,art=workLabel(game),unlit=1.0),pitch=-PI*.5)
            }
        }
    }

    // Continuous races under the brass rollers. The unoccupied half is
    // visible while the lead shoe is still crossing the front.
    private val way = Array(69) { i ->
        val x = mix(tail,end,i/68.0)
        val tangent = (path(x+.024)-path(x-.024)).norm()
        val normal = V(tangent.z,.0,-tangent.x)
        val p = path(x) - up*.09
        doubleArrayOf(-.31,-.29,-.255,-.233,.233,.255,.29,.31).map { p+normal*it }
    }
    private fun Stage.tracks(guide: Double,slide: Double,head: Double) {
        val etched = M(0x103530,.19,.28,shadow=false)
        val through = .036*(1.0-guide)
        val rise = up*.002
        for (i in 0 until way.lastIndex) {
            val a = way[i]
            val b = way[i+1]
            // Keep the races flush with the drawer as it clears the desk.
            val h = up*(.0035-through-.083*(1.0-slide))
            val offset = h+V(0.0,0.0,(.19-centre)*(1.0-slide))
            val crown = offset+rise
            quad(a[0]+offset,a[7]+offset,b[7]+offset,b[0]+offset,etched)
            for (j in intArrayOf(1,5)) {
                quad(a[j]+crown,a[j+1]+crown,b[j+1]+crown,b[j]+crown,bronze)
                quad(a[j+1]+crown,a[j+2]+crown,b[j+2]+crown,b[j+1]+crown,brass)
            }
            if (mix(tail,end,i/68.0) < head-.21) continue
            // The centre channel contains pairs of transverse rollers set
            // below the underside of the slats, exposed as the chain retracts.
            val n = (a[7]-a[0]).norm()
            val k = n*.052
            val p = (a[7]+a[0])*.5+crown
            val q = (b[7]+b[0])*.5+crown
            quad(p+k,p-k,q-k,q+k,slot)
            rod(p+k,q+k,.003,brass)
            rod(p-k,q-k,.003,brass)
            if (i%2==0) {
                val origin = p+up*.0045
                rod(origin-n*.213,origin+n*.213,.012,bronze)
                for (dir in intArrayOf(-1,1)) {
                    val x = n*dir.toDouble()
                    rod(origin+x*.069,origin+x*.171,.014,brass)
                    rod(origin+x*.084,origin+x*.094,.0146,leaf)
                    cylinder(origin+x*.20,.021,.019,leaf)
                    cylinder(origin+x*.20+up*.011,.010,.005,slot)
                }
            }
        }
        val dock = smooth(.375,.53,focus)
        if (dock <= .001) return
        group(V(-.70,-.28*(1.0-dock),-.056)) {
            box(V(0.0,.09,.002),.70,.18,.229,lacquer)
            box(V(0.0,.181,.0),.69,.018,.221,brass)
            box(V(0.0,.194,.0),.654,.011,.198,enamel)
            box(V(0.0,.073,.118),.619,.124,.012,slot)
            for (i in -1..1) box(V(.19*i,.199,.0),.039,.007,.039,leaf,yaw=PI*.25)
            for (side in intArrayOf(-1,1)) {
                box(V(side*.33,.089,.0),.052,.19,.308,bronze)
                cylinder(V(side*.33,.19,.105),.019,.027,leaf)
            }
        }
    }

    private fun Stage.table(slide: Double) {
        val under = nc(0xddcbb4,0x152728)
        box(V(0.0,-.643,-9.5),44.0,.051,45.0,M(under,.02,.73,wood=.48,shadow=false))
        if (slide <= .001) return
        val z = mix(.19,centre,slide)
        for (side in intArrayOf(-1,1)) {
            val px = side*.72
            box(V(px,-.246,z-1.04),.12,.159,2.73,wood)
            box(V(px,-.266,z-1.04),.126,.045,2.69,bronze)
        }
        group(V(0.0,-.083*(1.0-slide),z),scale=1.054) {
            cylinder(V(0.0,-.564,.0),1.166,.044,slot)
            cylinder(V(0.0,-.531,.0),1.221,.030,bronze)
            cylinder(V(0.0,-.391,.0),1.247,.253,wood)
            ring(V(0.0,-.496,.0),1.247,.014,brass)
            ring(V(0.0,-.341,.0),1.247,.012,bronze)
            cylinder(V(0.0,-.258,0.0),1.476,.080,wood)
            cylinder(V(0.0,-.203,0.0),1.514,.037,brass)
            cylinder(V(0.0,-.126,0.0),1.581,.136,lacquer)
            cylinder(V(0.0,-.055,0.0),1.606,.037,bronze)
            cylinder(V(0.0,-.029,0.0),1.589,.024,brass)
            cylinder(V(0.0,-.011,0.0),1.571,.021,enamel)
            ring(V(0.0,-.061,0.0),1.600,.012,leaf)
            ring(V(0.0,-.183,0.0),1.577,.009,brass)
            ring(V(0.0,-.005,0.0),1.545,.008,leaf)
            ring(V(0.0,.005,0.0),.873,.010,bronze)
            // Same track coordinates govern the front brass detents and the slider.
            val marks = min(count, 151)
            for (step in 0 until marks) {
                val i = if (marks == 1) 0 else (step.toLong() * (count - 1) / (marks - 1)).toInt()
                val a = scaleAngle(i)
                val fifth = (i+1)%5==0 || i==0 || i==count-1
                val edge = polar(a,1.582,-.121)
                val height = if (fifth) .094 else .058
                box(edge,if (fifth) .014 else .007,height,.008,leaf,yaw=a)
                if (fifth) box(polar(a,1.587,-.12),.022,.017,.006,leaf,yaw=a)
                if(focus>.87 && open<.22)pickRim(edge,i)
            }
            val at=scaleAngle(offset(0))
            group(polar(at,1.592,-.118),yaw=at) {
                box(zero,.156,.133,.019,bronze)
                box(V(0.0,0.0,.011),.143,.117,.008,shu)
                for (side in intArrayOf(-1,1))
                    cylinder(V(side*.056,0.0,.018),.009,.011,leaf,pitch=PI/2)
                box(V(0.0,.003,.018),.056,.056,.007,leaf,roll=PI/4)
                box(V(0.0,.003,.023),.034,.034,.005,shu,roll=PI/4)
            }
        }
    }

    private fun polar(a: Double, r: Double, h: Double) = V(r*sin(a),h,r*cos(a))

    /** The little kakehi is the only clock in the mechanism. A drop forms,
     * breaks off, accelerates and makes two ripples where it hits the basin. */
    private fun Stage.spout(rise: Double) {
        val cane = M(0xaba65a,.07,.47,wood=.66)
        val grain = M(0x776737,.03,.58,wood=.72)
        val knot = M(0x5d572b,.17,.44)
        val skin = M(0xd6bb71,.08,.42)
        val rope = M(0x463229,.05,.66)
        cylinder(V(.0,.053,.0),.095,.107,lacquer)
        ring(V(.0,.093,.0),.087,.011,brass)
        cylinder(V(.0,.19,.0),.068,.176,bronze)
        cylinder(V(.0,.232,.0),.071,.043,brass)
        cylinder(V(.0,.431,.0),.054,.371,cane)
        cylinder(V(.0,.433,.0),.058,.018,knot)
        cylinder(V(.0,.444,.0),.059,.007,skin)
        for (i in 0..4) {
            val a = i*.54-1.08
            rod(polar(a,.054,.265),polar(a+.01,.054,.572),.0014,grain)
        }
        group(V(0.0,.591,-.112),yaw=.104,pitch=.114) {
            val len = .581
            rod(zero,V(.0,.0,len-.072),.066,cane)
            for (z in doubleArrayOf(.018,.235,.249)) {
                ring(V(.0,.0,z),.066,.0056,knot,pitch=PI/2)
                ring(V(.0,.0,z+.006),.066,.003,skin,pitch=PI/2)
            }
            // The cut is oblique. The inner face and pale end grain are
            // separate rings so the lip still reads at a grazing angle.
            fun cut(a: Double, r: Double, dz: Double=.0) =
                V(cos(a)*r,sin(a)*r,len-.032-sin(a)*.046+dz)
            for (i in 0 until 20) {
                val a = TAU*i/20.0
                val b = TAU*(i+1)/20.0
                val p = cut(a,.066)
                val q = cut(b,.066)
                quad(p,q,V(q.x,q.y,len-.094),V(p.x,p.y,len-.094),cane)
                quad(p,cut(a,.049),cut(b,.049),q,skin)
                quad(cut(a,.049),cut(a,.049,-.03),cut(b,.049,-.03),cut(b,.049),grain)
                tri(cut(a,.049,-.030),V(.0,.0,len-.062),cut(b,.049,-.030),slot)
                if (i%2==0) rod(V(p.x,p.y,.026),p,.0013,if (i%4==0) skin else grain)
            }
            for (i in 0..3) ring(V(.0,.0,.091+i*.014),.067,.007,rope,pitch=PI/2)
            for (i in intArrayOf(-1,1))
                rod(V(i*.051,-.058,.078),V(-i*.051,.057,.164),.0055,rope)
        }
        if (rise < .97) return
        val cycle = (time*.55)%1.0
        val fall = smooth(.0,.11,cycle)
        val growth = smooth(.355,1.0,cycle)
        val r = .006+.010*growth
        val droplet = M(0xb6e3df,.44,.073,.74,emission=.12,shadow=false)
        val spigot = V(.061,.46,.466)
        ellipsoid(spigot-up*(r*.64),r,r*1.5,r,droplet)
        if (fall < 1.0) {
            val bead = spigot-up*(.02+.139*fall*fall)
            ellipsoid(bead,.012,.021,.012,droplet)
            ellipsoid(bead+V(-.006,.009,.006),.004,.006,.004,glint)
        }
        for (i in 0..1) {
            val t = (cycle-.106-.095*i)/.602
            if (t <= .0 || t >= 1.0) continue
            val echo = .026+.287*sqrt(t)
            ring(V(.061,.306,.466),echo,.0039*(1.0-t)+.0008,
                M(0xe0fff0,.27,.14,alpha=.68*(1.0-t),shadow=false))
        }
    }

    /** A celadon insert carried on its own lift. The glaze runs from a darker
     * foot through a milky rim. Two inlaid carp travel below the meniscus. */
    private fun Stage.basin(raise: Double) {
        cylinder(V(0.0,.079,0.0),.817,.152,lacquer)
        ring(V(0.0,.122,0.0),.818,.014,brass)
        cylinder(V(0.0,.179,0.0),.834,.068,enamel)
        cylinder(V(0.0,.215,0.0),.843,.033,celadon)
        cylinder(V(0.0,.249,0.0),.852,.047,M(0x70ac96,.18,.21))
        ring(V(0.0,.27,0.0),.835,.021,celadon)
        ring(V(0.0,.293,0.0),.836,.010,leaf)
        ring(V(0.0,.297,0.0),.810,.014,lip)
        val normal = nc(0x154c48,0x10333e)
        val edge = nc(0x669f89,0x2e7881)
        for (i in 0..13) {
            val t = i/13.0
            val tint = blend(edge,normal,t.pow(.58))
            cylinder(V(0.0,.269+i*.00058,0.0),.803-.049*i,.004,
                M(tint,.12,.28,emission=nf(.03,.14),shadow=false))
        }
        val rotor = -phase*angle
        group(zero,yaw=rotor) {
            for (i in 0 until 50) {
                val a = TAU*i/50.0
                val major = i%5 == 0
                box(polar(a,.753,.281),if (major) .012 else .006,.002,
                    if (major) .075 else .032,if (major) leaf else celadon,yaw=a)
            }
            for (i in 0 until 10) {
                val a = TAU*i/10.0
                val shade = if (i%2==0) 0x67ae95 else 0x97ccb0
                val material = M(shade,.23,.23,unlit=.26,shadow=false)
                val x = polar(a,.14,.281)
                val y = polar(a+.16,.197,.281)
                val z = polar(a-.16,.197,.281)
                val petal = polar(a,.326,.281)
                quad(x,y,petal,z,material)
                tri(x,polar(a+.065,.205,.282),petal,leaf)
            }
        }
        for (k in 0..1) {
            val a = rotor + k*PI + .94 + .18*sin(.61*time+k)
            val fish = polar(a,.504,.288)
            val yaw = a+.064*cos(.97*time+k)
            ellipsoid(fish+V(.019,-.006,-.017),.157,.001,.048,
                M(0x082e2c,alpha=.43,shadow=false),yaw=yaw)
            group(fish,yaw=yaw) { carp(k) }
        }
        val water = M(nc(0x75baa9,0x4bb2c3),.12,.102,.141,emission=.08,shadow=false)
        cylinder(V(0.0,.298,0.0),.803,.008,water)
        // Thin broken crests are generated in water coordinates. They continue
        // independently when the mechanical train is at rest.
        for (i in 0..4) {
            val a = (i*.2+.162*time)%1.0
            val r = .184+.56*a
            val tint = M(0xe1ffef,.38,.15,alpha=.23*sin(a*PI),emission=.14,shadow=false)
            val offset = .13*sin(time*.9+i*1.1)
            for (j in 0 until 32) {
                val b = j*TAU/32.0+offset
                val w = .002+.006*(.5+.5*sin(b*5.0+i))
                val u = b+TAU/32.0
                val v = r+.012*sin(3.0*b+offset)
                val next = r+.012*sin(3.0*u+offset)
                quad(polar(b,v,.3032),polar(b,v+w,.3032),polar(u,next+w,.3032),
                    polar(u,next,.3032),tint)
            }
        }
        // Oblique window reflections broken by travelling capillary waves.
        for (i in 0 until 37) {
            val p = i*.0349-.647
            val z = -.13+.605*sin(3.31*i+time*.14)
            val x = p-.082*cos(2.31*i+time*.68)
            if (hypot(x,z)>.698) continue
            val r = .016+.036*(.5+.5*sin(.91*time+4.58*i))
            val sparkle = (.5+.5*sin(1.07*time+1.31*i)).pow(3.0)
            val m = M(0xb9efda,.31,.11,alpha=.095+.31*sparkle,emission=.128,shadow=false)
            val patch = V(x,.3041,z)
            val l = V(r,.0,r*(.21+.124*sin(i*.78+time)))
            val n = V(-.002,.0,.004+.005*sparkle)
            quad(patch-l,patch+n,patch+l,patch-n,m)
            if (sparkle > .56) glow(patch+up*.005,.048,0xc0fff7,(sparkle-.56)*.48)
        }
        for (i in 0..3) {
            val a = .662+1.572*i+.014*cos(.61*time+i)
            val t = .575+.056*sin(1.12*time+1.91*i)
            val material = M(0xf0fff2,.36,.24,alpha=.142,shadow=false)
            for (j in 0..10) {
                val b = a+j*.049
                val c = b+.048
                val h = .023*sin(PI*j/11.0)
                val v = t+.018*sin(6.0*b+time)
                val u = t+.018*sin(6.0*c+time)
                quad(polar(b,v,.3037),polar(b,v+h,.3037),polar(c,u+h,.3037),polar(c,u,.3037),material)
            }
        }
        // Polished steps, slip clutch and a counterbalanced pointer.
        cylinder(V(0.0,.317,0.0),.161,.034,bronze)
        cylinder(V(0.0,.338,0.0),.148,.019,brass)
        cylinder(V(0.0,.351,0.0),.135,.012,enamel)
        ring(V(0.0,.355,0.0),.139,.005,leaf)
        group(V(0.0,.361,0.0), yaw=rotor) {
            for (i in 0 until 10) {
                val a = i*TAU/10.0
                val p = polar(a,.111,.0)
                box(p,.009,.009,.027,leaf,yaw=a)
            }
            rod(V(0.0,.0,-.217),V(0.0,.0,.318),.012,brass)
            cylinder(V(0.0,.002,-.209),.041,.021,leaf)
            cylinder(V(0.0,.015,-.209),.026,.009,shu)
            tri(V(0.0,.012,.409),V(.033,.012,.292),V(-.033,.012,.292),leaf)
            cylinder(V(0.0,.012,0.0),.076,.041,bronze)
            cylinder(V(0.0,.035,0.0),.067,.012,leaf)
            ellipsoid(V(0.0,.048,0.0),.052,.027,.052,shu)
            ellipsoid(V(-.018,.07,.007),.009,.004,.006,glint)
        }
        if (Night.v > .001) glow(V(-.06,.422,-.07),.91,0x64e7c9,.13*raise*Night.v)
    }

    // Faceted lacquer carp. The contour is curved about the centre of the
    // bowl; only its tail is free to deflect in the flow.
    private fun Stage.carp(number: Int) {
        val cream = M(0xffeec8,.21,.24,emission=.16,shadow=false)
        val red = M(0xf04c21,.15,.25,emission=.24,shadow=false)
        val ink = M(0x102d37,.15,.19,shadow=false)
        val common = if (number==0) cream else ink
        val spots = if (number==0) red else cream
        val beat = sin(2.52*time+number*3.6)
        val flanks = doubleArrayOf(.011,.033,.047,.050,.041,.028,.018,.011)
        fun point(i: Int, side: Double): V {
            val x = .159-.041*i
            val y = .008*(1.0-abs(side))
            val z = -x*x+.023*beat*smooth(3.0,8.0,i.toDouble())
            return V(x,y,z+flanks[i]*side)
        }
        for (side in intArrayOf(-1,1)) {
            val k = side.toDouble()
            for (i in 0..6) {
                val mat = if (i==1 || i==4 && k>0.0 || i==5 && k<0.0) spots else common
                quad(point(i,0.0),point(i,k),point(i+1,k),point(i+1,0.0),mat)
            }
            val tip = V(-.224,.002,.071*k+.039*beat-.033)
            quad(point(7,0.0),point(7,k),tip,V(-.181,.001,.028*beat-.021),cream)
            tri(point(2,k),point(4,k),point(4,k)+V(-.047,0.0,k*.053),cream)
            val fin = point(4,k)+V(-.047,0.0,k*.053)
            for (j in 1..3) {
                val ray = M(0xdbab6e,.17,.35,.67,shadow=false)
                rod(point(3,k),mix(fin,point(4,k),j*.215),.0013,ray)
                rod(point(7,k),mix(tip,V(-.181,.001,.028*beat-.021),j*.23),.0015,ray)
            }
            val eye = point(1,k*.75)+up*.004
            ellipsoid(eye,.009,.004,.007,ink)
            ellipsoid(eye+V(-.002,.004,-.002),.002,.001,.002,glint)
            rod(point(0,k),point(0,k)+V(-.021,.001,.026*k),.0016,leaf)
            for (i in 1..4) {
                val p = point(i,.48*k)
                rod(p+up*.002,p+up*.002+V(-.012,.0,.006*k),.0012,glint)
            }
        }
        tri(point(2,0.0),point(5,0.0),point(6,0.0)+V(0.0,.001,.012),leaf)
    }

    private val spectrum = intArrayOf(0xeab790,0xffefbf,0xaee2c4,0x91c7de,0xb5b8d6,0xeec0d1)
    private fun Stage.opened(d: Int, lid: Double) {
        val rise = smooth(.025,.28,lid)
        val swing = smooth(.127,1.0,lid)
        val hinge = V(-.486,0.0,.055*rise)
        // Turning the cover around an actual edge keeps the spine and the
        // paper insert together. The spindle and the record remain on the shoe.
        group(hinge,yaw=-2.735*swing) {
            val cover = V(.486,0.0,.012*rise)
            jewel(cover,1.0,art(d),song=offset(d),printSpine=false)
            if (swing > .01) {
                val print = M(0xfff6e7,rough=.58,art=art(d),unlit=.67,shadow=false)
                panel(V(.503,0.0,-.049),.812,.809,print,yaw=PI)
                for (k in intArrayOf(-1,1)) {
                    box(V(.50,.412*k,-.053),.84,.009,.008,clearEdge)
                    box(V(.501+.37*k,-.409,-.058),.068,.019,.009,lip)
                    box(V(.501+.37*k,.409,-.058),.068,.019,.009,lip)
                }
            }
        }
        if (rise < .002) return
        pick(zero,.448,offset(d))
        val tray = M(0x19302e,.27,.18)
        val smoke = M(0xbddfd4,.38,.14,.45,shadow=false)
        val hub = V(.041,0.0,0.0)
        box(V(.0,.0,-.055),.994,.872,.054,tray)
        box(V(.0,.0,-.088),1.002,.883,.018,smoke)
        for (side in intArrayOf(-1,1)) {
            box(V(.0,.43*side,-.018),.99,.016,.056,smoke)
            box(V(.487*side,.0,-.018),.014,.86,.056,smoke)
            cylinder(V(-.482,.392*side,.023),.016,.061,leaf)
            box(V(-.462,.405*side,.026),.063,.019,.052,bronze)
            box(V(.011,side*.422,.011),.97,.004,.009,lip)
            box(V(.478*side,.0,.011),.003,.846,.008,lip)
            for (dir in intArrayOf(-1,1)) {
                val p = V(.041+dir*.362,.353*side,-.024)
                ring(p,.043,.0038,smoke,pitch=PI/2)
                for (i in 0 until 5) {
                    val a = i*TAU/5.0+.24
                    val inner = p + V(.022*sin(a),.022*cos(a),.004)
                    ellipsoid(inner,.006,.013,.002,if (i==2) leaf else celadon,roll=-a)
                }
                cylinder(p+V(.0,.0,.004),.007,.005,leaf,pitch=PI/2)
            }
        }
        cylinder(V(-.482,.0,.018),.013,.742,bronze)
        if (swing > .59) {
            // The tray's paper spine is the one place with enough room for
            // a full title and version. Keep the five enamel numbers unobstructed.
            panel(V(-.432,-.018,.006),.606,.093,
                M(0xfffcf2,art=inscription(offset(d),3),unlit=.95,shadow=false),roll=-PI/2)
            box(V(-.435,.342,.009),.061,.056,.003,shu)
            box(V(-.435,.342,.012),.025,.025,.004,leaf,roll=PI*.25)
        }
        group(hub,roll=.41*lid) {
            cylinder(V(.0,.0,-.024),.423,.011,slot,pitch=PI/2)
            ring(V(0.0,0.0,-.017),.421,.009,smoke,pitch=PI/2)
            val spinLight = time*.192 + lid
            fun disc(a: Double,r: Double,z: Double) = V(cos(a)*r,sin(a)*r,z)
            for (i in 0 until 288) {
                val a = i*TAU/288.0
                val b = (i+1)*TAU/288.0
                val t = (a*3.0+spinLight)%TAU/TAU*6.0
                val k = floor(t).toInt()
                val rainbow = blend(spectrum[k],spectrum[(k+1)%6],t-k)
                val tint = blend(0x5c7372,rainbow,.607+.389*cos(2.0*a+spinLight))
                val streak = abs(cos(a+.49*spinLight+.31)).pow(55.0)
                val shine = .117+.192*streak+.024*sin(i*2.348)
                val foil = M(blend(tint,0xf1fff5,streak*.38),.68,.165,emission=shine,shadow=false)
                quad(disc(a,.084,-.009),disc(a,.405,-.009),disc(b,.405,-.009),
                    disc(b,.084,-.009),foil)
            }
            for (r in doubleArrayOf(.121,.126,.131,.372,.378,.393,.403))
                ring(V(.0,.0,-.006),r,.0018,clearEdge,pitch=PI/2)
            for (i in 0 until 72) {
                val a = i*TAU/72.0
                box(disc(a,.102,.001),.012,.001+i%4*.00065,.001,if (i%3==0) bronze else smoke,roll=a)
            }
            cylinder(V(.0,.0,-.003),.111,.011,smoke,pitch=PI/2)
            cylinder(V(.0,.0,.008),.065,.026,enamel,pitch=PI/2)
            for (i in 0 until 12) {
                val a = i*PI/6.0
                box(disc(a,.049,.024),.037,.014,.018,celadon,roll=a)
            }
            cylinder(V(.0,.0,.024),.026,.012,leaf,pitch=PI/2)
            cylinder(V(.0,.0,.032),.019,.007,shu,pitch=PI/2)
        }
    }
}
