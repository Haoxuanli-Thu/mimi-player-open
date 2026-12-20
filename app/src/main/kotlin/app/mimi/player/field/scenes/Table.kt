package app.mimi.player.field.scenes

import kotlin.math.*

/** A low keyaki bench at the front of the stacks. Dimensions are in case widths.
 *  The tree is on its own swivel foot at the back left of the water stone. */
internal class Table : Study {
    private val centre = V(-.69, 0.0, 3.53)
    private val root = V(-1.426, .164, -1.252)
    private val zero = V(0.0, 0.0, 0.0)
    private val brass = M(0xb77a40, .68, .27)
    private val gilt = M(0xffd18a, .7, .21, emission = .09)
    private val lightGold = M(0xffe8b6, .52, .18, emission = .24, shadow = false)
    private val black = M(0x241b1d, .19, .34)
    private val urushi = M(0x69241a, .19, .22, wood = .45)
    private val jade = M(0x225956, .11, .20)
    private val bottle = M(0x123639, .18, .23)
    private val celadon = M(0x96cabb, .12, .14)
    private val pearl = M(0xfaf5cf, .38, .17)
    private val shadow = M(0x0b2427, rough = .77, alpha = .38, shadow = false)
    private val moss = intArrayOf(0x223d28, 0x3b5126, 0x576d29, 0x819132, 0xc3ad49)
    private val maple by lazy { TableMaple() }
    private val sample = DoubleArray(2048).also {
        val random = java.util.Random(4717L)
        for (i in it.indices) it[i] = random.nextDouble()
    }
    private fun rand(i: Int) = sample[i and 2047]
    private fun radial(r: Double, a: Double, y: Double) = V(r * sin(a), y, r * cos(a))
    private val plane = .232
    private val dialR = 1.587
    private val seatR = 1.444
    private val aperture = .106
    private val pitchStep = TAU / 15.0
    private val fixedStop = pitchStep * 2.0

    override fun draw(s: Stage) = with(s) {
        val reach = smooth(.03, .95, focus)
        val flight = sin(PI * reach)
        val close = smooth(.53, 1.0, focus)
        val lifted = close * smooth(.0, .86, open)
        val mist = nc(0xf1e3cd,0x182230)
        backdrop(blend(shelfTop, mist, reach),
            blend(shelfBottom, nc(0xd9c4a4,0x11191f), reach), .018)
        light(nc(0xffefd8,0xc5e2ff),
            nf(1.06,.82), nf(.52,.36))
        val subject = centre + V(.0, .76 + .34 * lifted, .05 + .93 * lifted)
        val aim = mix(shelfAim, subject, reach) + V(.065, .59, .17) * flight
        val view = mix(shelfEye - shelfAim, if(wide)V(1.87*(1.0-lifted),3.45,6.10) else V(.04, 4.37 - .89 * lifted, 6.85 - .80 * lifted), reach)
        camera(aim + view + V(-.03, -.69, -.95) * flight, aim, 46.0, .024 * flight)
        fog(mist, mix(12.5, 8.48 - 1.66 * lifted, reach), mix(35.0, 13.05 - 2.1 * lifted, reach))
        shelf()
        group(centre) {
            bench()
            // This datum stays fixed while the outer brass plate recoils.
            dialArea(V(.0, plane, .0), dialR)
            dial()
            group(V(.0, .017, .0), scale = .842) {
                vessel()
                if (focus > .045) {
                    pond()
                    island(V(-1.22, .234, .62), .143, 13)
                    island(V(1.226, .214, .54), .168, 82)
                    island(V(1.16, .221, -.65), .216, 128)
                }
            }
            if (Night.v > .001) fireflies(close * (1.0 - lifted) * Night.v)
            group(root, yaw = 1.64 * (1.0 - smooth(.13, .83, focus))) {
                cylinder(V(.0, -.048, .0), .266, .095, bottle)
                ring(zero, .26, .013, brass)
                island(V(.0, .0, .0), .255, 53)
                if (focus > .035) maple.draw(this)
            }
        }
        for (i in -2..2) if(available(i))place(i)
    }

    /** A continuous path through five detents. The rear handoff dips out of sight
     *  at exactly the half-step where the library changes the fifth sleeve. */
    private fun Stage.place(i: Int) {
        val feed = SleeveFeed.rise(state.which, i, focus)
        if (feed <= .0) return
        val d = i - spin
        val side = abs(d)
        val a = d * TAU / min(5,count).coerceAtLeast(1)
        val hero = smooth(.92, .0, side)
        val back = smooth(1.20, 2.10, abs(a)*5.0/TAU)
        val tuck = if(count>5)smooth(2.04,2.49,side) else .0
        val lag = abs(i) * .049 + (if (i > 0) .054 else .0)
        // The previous two cases emerge on their own carriers after the poster folds.
        val lift = when (i) {
            -1 -> smooth(.201, .371, focus)
            -2 -> smooth(.421, .634, focus)
            else -> smooth(.008 + lag, .244 + lag, focus)
        }
        val out = if (i == -1) smooth(.198, .918, focus) else smooth(.128 + lag, .821 + lag, focus)
        val land = smooth(.533 + lag, .839 + lag, focus)
        val join = smooth(.51, .92, focus)
        val release = smooth(.02, .72, open) * hero * join
        val hinge = smooth(.184, .965, open) * hero * join
        val saddleWidth = .822 + .237 * hero - .016 * back
        val caseWidth = saddleWidth
        val w = mix(homeScale(i), caseWidth, out)
        val y = .377 + .215 * back - 1.37 * tuck - .025 * seek
        val yaw = -(.52 - .17 * back) * sin(a)
        val pitch = -.205 - .043 * hero - .228 * release
        val base = centre + V(.97 * sin(a), y, .73 * cos(a) - .042)
        val axial = -sin(-pitch) * w * .432
        val high = cos(pitch) * w * .446 + abs(sin(pitch)) * w * .044
        val goal = base + V(axial * sin(yaw), high, axial * cos(yaw))
        val pickup = home(i)
        val arc = sin(out * PI)
        val move = mix(pickup, goal, out)
        val crest = when (i) {
            0 -> 1.384
            -1 -> .572 + .44 * smooth(.425, .58, focus)
            else -> 1.152
        }
        val height = mix(mix(pickup.y, crest, lift), goal.y, land)
        val nudge = when (i) { -2 -> -.15; -1 -> .075; 0 -> .0; else -> .20 } * arc
        val pose = V(move.x + nudge + .485 * w * hinge, height + .36 * release - SleeveFeed.clearance * (1.0 - feed),
            move.z + .631 * release + .069 * sin(PI * release))
        val tilt = if (i == -2) out * smooth(.41, .56, focus) else out
        val lean = mix(homePitch(i), pitch, tilt) + (.234 * lift * (1.0 - out) - .065 * arc)
        val turn = yaw * out - .205 * arc + .027 * release
        val roll = -.047 * arc + .012 * sin(release * PI)
        // Five carriers stay on the race even while a sleeve changes at the
        // back. Only the sleeve tucks completely out of view at the handoff.
        if (focus > .17) {
            val emerge = smooth(.17 + lag, .59 + lag, focus)
            val shoe = base + V(.0,1.37*tuck-.261*(1.0-emerge)-SleeveFeed.clearance*(1.0-feed),.0)
            group(shoe, yaw = yaw, scale = saddleWidth) {
                saddle((shoe.y - .148) / saddleWidth)
            }
        }
        if (w > .001 && tuck * join < .999) {
            group(pose, turn, lean, roll, w) {
                jewel(zero, 1.0, art(i), song = offset(i))
                val lip = smooth(.57 + lag, .791 + lag, focus) * (1.0 - .08*release) * (1.0 - tuck)
                if (lip > .005) indexTab(offset(i) + 1, lip, hero)
                if (i == 0 && hinge < .001) {
                    val spark = sin(PI * out).pow(2.0) + .13 * sin(PI * release)
                    if (spark > .001) {
                        val glint = V(.457 - out*.89, .446, .056)
                        glow(glint, .114, 0xffd59a, .38 * spark)
                        glow(glint, .036, 0xfffbef, .65 * spark)
                    }
                }
                if (hinge > .0001) {
                    inner(hinge, art(i))
                    if (hinge > .68) pick(V(-.92, .0, .19), .432, offset(i))
                }
            }
        }
    }

    private fun Stage.indexTab(number: Int, rise: Double, hero: Double) {
        // Mount the slip on the upper fold so the two rear positions stay readable.
        group(V(.0, .413 + .071*rise, .061),pitch=-.33,scale=rise) {
            box(V(.0,-.049,-.052),.86,.016,.046,brass)
            ticket(number-1,.915-.105*hero,7,rise>.72)
            for(side in intArrayOf(-1,1))box(V(side*.443,-.113,.009),.023,.039,.015,gilt)
        }
    }

    private fun Stage.saddle(depth: Double) {
        for (k in -1..1 step 2) {
            val x = .314 * k
            if (depth > .082) {
                cylinder(V(x, -(depth+.028)*.5, .0), .039, depth-.028, bottle)
                cylinder(V(x, -depth, .0), .06, .022, jade)
                ring(V(x, -depth + .012, .0), .053, .005, brass)
            }
            cylinder(V(x, -.067, .0), .055, .043, brass)
            ring(V(x, -.068, .0), .054, .004, gilt)
            box(V(x, -.023, .0), .115, .042, .195, black)
            box(V(x, .009, .074), .09, .07, .019, brass, pitch = -.203)
            box(V(x, .041, .067), .092, .008, .022, gilt)
            box(V(x, .034, -.066), .108, .107, .029, urushi, pitch = -.203)
            ellipsoid(V(x, .012, .084), .012, .012, .005, gilt)
        }
        box(V(.0, -.028, .0), .893, .04, .122, urushi)
        box(V(.0, -.042, .0), .874, .008, .128, brass)
        box(V(.0, -.016, .064), .855, .003, .002, gilt)
    }

    private fun Stage.bench() {
        val slab = M(nc(0xaa6943,0x583832), .06, .42, wood = .91)
        val end = M(nc(0x87412c,0x492923), .12, .32, wood = .90)
        val edge = M(nc(0xe6a865,0x93613d), .07, .38, wood = .66)
        box(V(.0, -.061, -.043), 31.0, .174, 3.605, slab)
        box(V(.0, .025, -1.835), 31.0, .008, .019, end)
        box(V(.0, .028, -1.811), 31.0, .007, .012, gilt)
        box(V(.0, .017, 1.753), 31.0, .02, .025, edge, pitch = -.49)
        box(V(.0, .002, 1.768), 31.0, .012, .008, gilt)
        box(V(.0, -.037, 1.751), 31.0, .056, .058, end)
        box(V(.0, -.078, 1.737), 31.0, .018, .074, black)
        box(V(.0, -.096, 1.745), 31.0, .023, .074, urushi, pitch = .16)
        box(V(.0, -.116, 1.731), 31.0, .006, .088, brass)
        box(V(.0, -.139, 1.718), 31.0, .037, .096, end)
        box(V(.0, -.162, 1.707), 31.0, .012, .085, edge)
        box(V(.0, -.27, 1.639), 31.0, .237, .099, black)
        box(V(.0, -.379, 1.695), 31.0, .028, .071, end)
        box(V(.0, -.402, 1.704), 31.0, .009, .062, brass)
        if (focus < .18) return
        val tatami = M(nc(0xd9c6a3,0x2a2727), rough = .94, wood = .45, unlit = .43, shadow = false)
        val border = M(nc(0xb89e75,0x302721), rough = .87, unlit = .37, shadow = false)
        box(V(.0, -1.23, .0), 22.0, .057, 13.0, tatami)
        box(V(.0, -1.201, 2.04), 22.0, .003, .066, border)
        for (offset in -1..1 step 2) {
            box(V(.0, -1.198, 2.04 + .019*offset), 22.0, .002, .002, tatami)
        }
        // The apron is cut through on two intersecting sixty-degree grids.
        // Twin rails keep the small hexagonal rosettes clear of the top moulding.
        for (k in -7..7) {
            val p = V(k * .239, -.266, 1.704)
            for (i in 0..5) {
                val a = (i + .5) * TAU / 6.0
                val b = a + TAU / 6.0
                fun slat(t: Double, r: Double) = p + V(cos(t)*r, sin(t)*r, .0)
                rod(slat(a, .093), slat(b, .093), .007, end)
                rod(slat(a, .093), p + V(.0, .0, .012), .004, edge)
            }
            rod(p + V(-.12, .0, .0), p + V(.12, .0, .0), .005, end)
            ellipsoid(p + V(.0, .0, .016), .011, .011, .006, brass)
        }
        // Set the two legs back under the apron so that the strip of mat in
        // front remains unbroken behind the album name and track count.
        group(V(.0, .0, -.554)) { benchFeet(end) }
    }
    private fun Stage.benchFeet(end: M) {
        for (side in -1..1 step 2) {
            val x = side * 1.035
            box(V(x, -.692, 1.514), .174, .858, .219, end, roll = .057 * side)
            box(V(x - .009 * side, -.444, 1.52), .238, .084, .264, urushi)
            box(V(x - .009 * side, -.483, 1.52), .24, .009, .265, brass)
            val foot = x + .024 * side
            box(V(foot, -1.073, 1.514), .202, .064, .241, urushi)
            box(V(foot, -1.101, 1.514), .203, .011, .242, brass)
            box(V(foot, -1.127, 1.514), .219, .046, .256, end)
            box(V(foot, -1.172, 1.514), .193, .054, .231, black)
            for (k in 0..11) {
                val spread = k / 11.0
                val shade = M(0x31211c, alpha = .016 * (1.0 - .8 * spread), rough = 1.0, unlit = .94, shadow = false)
                ellipsoid(V(foot + .044*spread, -1.196, 1.52 - .025*spread),
                    .117+.148*spread, .003, .113+.128*spread, shade)
            }
        }
    }

    // One sector of the pierced brass wheel. Four of the samples land exactly
    // on the corners of its annular sector. The other sixteen span the circular
    // inner and outer edges and the two radial seams between adjoining sectors.
    private class Bore(val edge: V, val lip: V, val seat: V, val normal: V)
    private val hole by lazy {
        val centre = V(.0, .0, seatR)
        val inside = 1.306
        Array(21) { k ->
            val a = k * TAU / 20.0
            val edge = when {
                k <= 4 -> radial(dialR, k * pitchStep / 8.0, plane)
                k < 6 -> radial(mix(dialR, inside, .5), pitchStep * .5, plane)
                k <= 14 -> radial(inside, (10-k) * pitchStep / 8.0, plane)
                k < 16 -> radial(mix(inside, dialR, .5), -pitchStep * .5, plane)
                else -> radial(dialR, (k-20)*pitchStep / 8.0, plane)
            }
            Bore(edge, centre + radial(aperture, a, plane),
                centre + radial(aperture-.012, a, .146), radial(-1.0, a, .14).norm())
        }
    }
    private val dialBronze = M(0x784127, .64, .37)
    private val dialShadow = M(0x1b2629, .48, .28)
    private val blackJade = M(0x0c292a, .23, .21)
    private val copper = M(0x9c5735, .64, .24)
    private val pearlShell = arrayOf(
        M(0xafd0bf, .37, .18, emission = .07),
        M(0xffe9c9, .42, .22, emission = .07),
        M(0xe2c2bc, .35, .18, emission = .09),
        M(0xc0ddd9, .45, .23, emission = .06)
    )
    private val seal = M(0xb32d19, .14, .12, emission = .12)

    private fun Stage.dial() {
        // The five bays have identical inlays down to the shell colour.
        // Discarding whole steps on release therefore causes no visible jump.
        val travel = state.dial % (TAU / 5.0)
        val active = smooth(.0, .69, abs(sin(travel * 2.5)))
        val face = nm(M(0xc58b4a, .73, .33, wood = .046), M(0xb78449, .68, .32, emission = .117, wood = .04))
        val wall = nm(dialBronze, M(0x895d3a, .62, .37, emission = .05))

        // The stationary lacquer foot is below the water and supports both
        // races. Its two bright edges remain useful references during a drag.
        cylinder(V(.0, .06, .0), 1.551, .068, black)
        cylinder(V(.0, .089, .0), 1.573, .057, bottle)
        ring(V(.0, .058, .0), 1.555, .006, brass)
        ring(V(.0, .075, .0), 1.568, .007, gilt)
        ring(V(.0, .108, .0), 1.574, .012, dialShadow)
        ring(V(.0, .121, .0), 1.575, .005, brass)
        ring(V(.0, .20, .0), 1.294, .029, blackJade)
        ring(V(.0, .229, .0), 1.296, .007, copper)

        // In XZ the local +Z axis points down screen. Positive Y rotations
        // move that point right, so the clockwise dial angle is negated here.
        // The carousel uses phase alone and cannot follow the spring back.
        group(zero, yaw = -travel) {
            ring(V(.0, .131, .0), 1.565, .019, blackJade)
            ring(V(.0, .157, .0), 1.564, .025, dialBronze)
            ring(V(.0, .18, .0), 1.584, .006, gilt)
            ring(V(.0, .202, .0), 1.563, .028, jade)
            ring(V(.0, .225, .0), 1.584, .009, brass)
            ring(V(.0, plane, .0), 1.578, .006, lightGold)
            ring(V(.0, plane, .0), 1.561, .009, blackJade)
            ring(V(.0, plane, .0), 1.311, .007, lightGold)
            ring(V(.0, plane, .0), 1.327, .004, copper)
            for (i in 0 until 15) {
                val a = (i + .5) * pitchStep
                group(zero, yaw = a) {
                    // The fingertip actually enters the cavity. Its back and
                    // front edges occlude different amounts of the lining.
                    for (k in 0 until hole.lastIndex) {
                        val u = hole[k]
                        val v = hole[k+1]
                        quad(u.edge, v.edge, v.lip, u.lip, face)
                        curve(u.lip, v.lip, v.seat, u.seat, u.normal, v.normal, v.normal, u.normal, wall)
                    }
                    cylinder(V(.0, .142, seatR), .098, .01, dialShadow)
                    cylinder(V(.0, .148, seatR), .088, .004, blackJade)
                    ring(V(.0, .149, seatR), .089, .0036, copper)
                    ring(V(.0, plane, seatR), aperture, .007, gilt)
                    ring(V(.0, plane, seatR), aperture + .013, .0024, dialBronze)
                    for (j in -2..2) {
                        val b = j * pitchStep / 5.0
                        val h = if (j == 0) .034 else .017
                        box(radial(1.59, b, .201), .009, h, .004,
                            if (j == 0) lightGold else brass, yaw = b)
                        val g = pitchStep / 10.0 - .0016
                        val inner = 1.555
                        val outer = 1.567
                        val y = plane + .009
                        quad(radial(outer,b-g,y), radial(outer,b+g,y), radial(inner,b+g,y), radial(inner,b-g,y),
                            pearlShell[((i%3)*5 + j + 2) % 4])
                    }
                }
                group(radial(seatR, i*pitchStep, plane), yaw = i*pitchStep) {
                    if (i % 3 == 0) {
                        // A red bead in a chased bezel marks home. Its matching
                        // point on the foot never moves with the brass wheel.
                        cylinder(V(.0, .003, .0), .071, .007, blackJade)
                        ring(V(.0, .009, .0), .063, .006, gilt)
                        ring(V(.0, .01, .0), .054, .004, pearl)
                        ellipsoid(V(.0, .012, .0), .052, .024, .052, seal)
                        ellipsoid(V(-.013, .033, .014), .012, .004, .006, pearl)
                        glow(V(.0, .043, .0), .116, 0xff9e40, .105 + .28 * active)
                    } else {
                        // Small shell lozenges in pairs form an arrow feather.
                        val hue = pearlShell[if (i%3 == 1) 0 else 3]
                        for (side in -1..1 step 2) {
                            val a = V(.0, .002, -.067)
                            val b = V(side * .063, .002, .044)
                            val v = V(side * .025, .004, -.023)
                            val w = V(side * .014, .004, .016)
                            tri(a, b, v, if (side < 0) hue else pearlShell[1])
                            tri(a, w, b, if (side < 0) pearlShell[1] else hue)
                        }
                    }
                }
            }
        }
        // Spring-loaded index against the lower race. The plunger lifts as
        // a track passes, then sits back down on the exact integer phase.
        val rise = .012 * sin(PI * spin).pow(2.0)
        group(V(.0, .0, 1.602)) {
            box(V(.0, .057, .0), .122, .058, .084, bottle)
            box(V(.0, .091, .0), .115, .011, .079, brass)
            cylinder(V(.0, .113 + rise, .0), .032, .042, dialBronze)
            ellipsoid(V(.0, .139 + rise, -.004), .029, .023, .027, lightGold)
            tri(V(-.041, .084, .043), V(.0, .049, .043), V(.041, .084, .043), gilt)
        }
        group(radial(dialR+.056, fixedStop, .0), yaw = fixedStop) {
            fingerStop()
        }
    }

    // A separate cast-brass stop bridges the moving wheel. It is bolted into
    // the wood through a stepped plinth, with a dark pad on the striking face.
    private val arch = arrayOf(
        V(.0, .242, .011), V(.0, .291, .011), V(-.004, .323, -.007),
        V(-.011, .343, -.055), V(-.022, .349, -.132), V(-.035, .343, -.206),
        V(-.043, .325, -.261), V(-.046, .312, -.282)
    )
    private val stopRings by lazy {
        val widths = doubleArrayOf(.045, .048, .049, .043, .032, .032, .037, .039)
        Array(arch.size) { i ->
            val tangent = (arch[min(arch.lastIndex, i+1)] - arch[max(0,i-1)]).norm()
            val up = (V(1.0, .0, .0) cross tangent).norm()
            val side = (tangent cross up).norm()
            Array(13) { k ->
                val t = k * TAU / 12.0
                val p = arch[i] + up * (.022 * cos(t)) + side * (widths[i] * sin(t))
                val n = (up * (cos(t) / .022) + side * (sin(t) / widths[i])).norm()
                Pair(p, n)
            }
        }
    }
    private fun Stage.fingerStop() {
        cylinder(V(.0, .051, .0), .086, .043, bottle)
        ring(V(.0, .068, .0), .082, .006, gilt)
        cylinder(V(.0, .09, .0), .059, .039, black)
        cylinder(V(.0, .181, .009), .044, .173, brass)
        ring(V(.0, .123, .009), .045, .008, gilt)
        ring(V(.0, .229, .009), .046, .007, gilt)
        cylinder(V(.0, .25, .009), .048, .028, dialBronze)
        for (i in 0 until arch.lastIndex) {
            for (j in 0 until 12) {
                val a = stopRings[i][j]
                val b = stopRings[i][j+1]
                val c = stopRings[i+1][j+1]
                val d = stopRings[i+1][j]
                val m = when (j) { 0, 11 -> gilt; in 4..7 -> dialBronze; else -> brass }
                curve(a.first,b.first,c.first,d.first,a.second,b.second,c.second,d.second,m)
            }
        }
        ellipsoid(arch.last(), .04, .021, .027, brass, pitch = -.4)
        ellipsoid(V(-.043, .298, -.275), .04, .02, .029, blackJade)
        cylinder(V(-.009, .364, -.051), .032, .015, dialBronze)
        cylinder(V(-.009, .372, -.051), .023, .006, gilt)
        box(V(-.009, .376, -.051), .035, .003, .005, black, yaw = -.59)
        ellipsoid(V(-.026, .37, -.15), .016, .005, .047, pearlShell[0], yaw = .18)
    }

    private val profile = arrayOf(
        Triple(1.125, .073, 0x173337),
        Triple(1.298, .088, 0x1c4141),
        Triple(1.408, .128, 0x265651),
        Triple(1.486, .192, 0x296862),
        Triple(1.526, .263, 0x528e80),
        Triple(1.535, .316, 0x8ac4b1),
        Triple(1.521, .342, 0xbcdcca),
        Triple(1.472, .334, 0x85bdad),
        Triple(1.443, .237, 0x367b77),
        Triple(1.382, .133, 0x1c5957)
    )
    private val turned by lazy {
        Array(profile.size) { j ->
            val (r, h) = profile[j]
            Array(97) { i -> radial(r, i * TAU / 96.0, h) }
        }
    }
    private val glazes by lazy {
        Array(profile.size - 1) { j ->
            val color = blend(profile[j].third, profile[j+1].third, .58)
            Array(96) { i ->
                val flow = .025 * sin(i * .59 + j * .23) + .026 * rand(i + 143) + .017
                M(blend(color, 0xc3e1cd, flow), .14, .204 + .038 * rand(i))
            }
        }
    }
    private fun Stage.vessel() {
        // Only the shoulder and the inner wall stand above the dial housing.
        for (j in 4 until glazes.size) {
            for (i in 0 until 96) {
                quad(turned[j][i], turned[j][i+1], turned[j+1][i+1], turned[j+1][i], glazes[j][i])
            }
        }
        ring(V(.0, .289, .0), 1.531, .0065, gilt)
        ring(V(.0, .32, .0), 1.529, .01, celadon)
        ring(V(.0, .339, .0), 1.515, .012, gilt)
        ring(V(.0, .341, .0), 1.484, .005, pearl)
        ring(V(.0, .327, .0), 1.47, .006, jade)
        ring(V(.0, .297, .0), 1.458, .004, celadon)
        cylinder(V(.0, .113, .0), 1.396, .044, M(nc(0x164c4b,0x0b2e3b), .06, .43, wood = .27))
        cylinder(V(.0, .137, .0), 1.337, .004, M(nc(0x1b5b58,0x0e3943), .08, .51, wood = .48))
        cylinder(V(.0, .141, .0), 1.167, .004, M(nc(0x236862,0x15404c), .09, .48, wood = .42))
        ring(V(.0, .143, .0), 1.095, .005, jade)
        ring(V(.0, .145, .0), 1.03, .002, M(0x8ea387, .37, .44))
        ring(V(.0, .268, .0), 1.445, .009, M(0xc1ecdd, .32, .10, .51, shadow = false))
    }

    private fun Stage.island(p: V, r: Double, seed: Int) {
        val stone = M(0x303e40, rough = .8, wood = .42)
        val slate = M(0x435456, rough = .73, wood = .55)
        group(p, yaw = rand(seed) * 4.4, scale = r) {
            ellipsoid(V(.0, .05, .0), 1.04, .591, .82, stone, roll = .25)
            ellipsoid(V(.43, .37, -.21), .63, .76, .46, slate, roll = -.49)
            ellipsoid(V(-.38, .337, .119), .776, .47, .601, M(moss[1], rough = .92, wood = .87))
            for (i in 0 until 29) {
                val a = i * 2.40
                val t = .975 * sqrt(rand(i + seed))
                val h = sqrt(1.0 - t*t)
                val c = V(-.38 + .735 * t * sin(a), .34 + h*.463, .119 + .567 * t * cos(a))
                val rr = .081 + rand(i + seed + 23) * .174
                val green = blend(moss[1], moss[3], .73*rand(seed+i+51))
                ellipsoid(c, rr, rr * .243, rr*1.16, M(green, rough = .95, wood = .86),
                    yaw = a, pitch = .654 * t)
                if (i % 2 == 0) {
                    val tip = c + V(rr*.37, rr*.713, .0)
                    rod(c, tip, .006, M(moss[2]))
                    ellipsoid(tip, .016, .027, .016, M(moss[4]), roll = -.42)
                }
            }
            for (i in 0..13) {
                val a = i * 2.407
                val h = .51 + .84 * rand(seed + i)
                val base = V(.39, .52, .28)
                val bent = base + radial(.33, a, h * .61)
                val width = radial(.047, a + PI*.5, .0)
                quad(base - width * .34, bent - width, bent + width, base + width * .34, M(moss[1]))
                tri(bent - width, base + radial(.955, a, h*.79), bent + width, M(moss[3]))
            }
        }
    }

    private val waterSkin = M(0x409794, .27, .109, .124, wood = .23, shadow = false)
    private val floats = arrayOf(V(-.15, .278, 1.306), V(-.907, .278, .739),
        V(.848, .278, .915), V(1.065, .278, -.29), V(-1.114, .278, -.33))
    private fun Stage.fireflies(strength: Double) {
        if (strength <= .001) return
        for (i in 0..8) {
            val a = time * (.49 + rand(i)*.25) + i*2.94
            val p = V(-1.32 + 2.64*rand(i+451) + .113*sin(a), 1.268 + .927*rand(i+340) +
                .136*sin(a*1.35), -.473 + .481*cos(a))
            val pulse = strength * (.5 + .5*cos(a*2.64)).pow(2.0)
            glow(p, .092, 0xffa33b, .52 * pulse)
            glow(p, .021, 0xffec84, pulse)
        }
    }
    private fun Stage.pond() {
        koi(1)
        koi(-1)
        // The surface is shallow enough for the moving shadow of each koi to
        // read through the glaze. The caustics travel on the floor, below the fish.
        cylinder(V(.0, .266, .0), 1.449, .002, waterSkin)
        for (i in 0..24) {
            val seed = rand(i+231)
            val azimuth = mix(-2.1, 2.1, seed)
            val broad = .017 + .045 * rand(i+322)
            val r = .539 + .723 * rand(i+721)
            val a = .843 * time + i * 4.359
            fun stripe(t: Double, k: Double): V {
                val radius = r + .034 * sin(a + 5.5*t) + k * broad * sin(PI*t)
                return radial(radius, azimuth + t * .365 + .045 * cos(a), .151)
            }
            for (j in 0..4) {
                val u = j * .20
                val v = u + .20
                val luminance = .042 + (.5+.5*sin(a+5.5*u)) * .109
                quad(stripe(u, 1.0), stripe(v, 1.0), stripe(v, -1.0), stripe(u, -1.0),
                    M(0xa4ead4, .02, .28, luminance, unlit = .55, shadow = false))
            }
        }
        val shine = nc(0xe5ffed,0x92dce3)
        // Broken reflections of the shoji strips on the near surface.
        for (i in 0..98) {
            val a = -1.37 + 2.74 * rand(i + 453)
            val r = .706 + .697 * rand(i + 537)
            val h = (.5 + .5 * sin(11.8*a + 23.1*r + time * 2.11)).pow(3.0)
            val p = radial(r, a + .016 * sin(.82*time + .5*i), .275)
            val j = V((.011 + .074 * rand(i + 288)) * (.32 + h), .0, .003)
            val k = V(.0, .0, .002 + .009 * rand(i + 186))
            quad(p - j, p + k, p + j, p - k, M(shine, .37, .16, .092 + h*.58, .24, shadow = false))
            if (i % 8 == 0) glow(p, .054, shine, .298 * h)
        }
        for (i in floats.indices) {
            val p = floats[i] + radial(.027, .36 * time + i*2.7, .002 * cos(time * 2.35 + i))
            val a = 1.885 * i + .414 * sin(time*.69 + i)
            ripple(p, if (i == 0) .155 else .193, .451 * time + .334 * i)
            group(p, yaw = a, pitch = .035 * cos(a), scale = if (i == 2) .068 else .052) {
                maple.drift(this, i)
            }
        }
        val drop = (.116 * time + .187) % 1.0
        val end = V(.453, .277, .978)
        if (drop < .8) {
            val t = drop * 1.25
            val p = mix(V(1.17, 2.13, -.915), end, t) +
                V(.269 * sin(16.32*t), .076 * sin(17.1*t), .37 * sin(3.85*t)) * (1.0 - t)
            group(p, 8.3*t, .68*sin(t*19.1), .57*cos(t*16.7), .063) {
                maple.drift(this, 4)
            }
        } else {
            val t = (drop - .8) * 5.0
            group(end, yaw = 6.64 + t*.44, scale = .063 * smooth(1.0, .70, t)) {
                maple.drift(this, 4)
            }
            ripple(end, .253, t)
        }
        if (open > .002 && open < .998) ripple(V(.0, .276, .84), .562, open)
    }

    private fun Stage.ripple(p: V, maxR: Double, phase: Double) {
        for (j in 0..1) {
            val k = (phase + j*.50) % 1.0
            val r = maxR * (.129 + .871*k)
            val ink = M(0xc9f9e2, .14, .17, .605 * sin(PI*k).pow(1.5), emission = .19, shadow = false)
            val segments = if (maxR > .2) 32 else 19
            for (i in 0 until segments) {
                val a = i * TAU / segments
                val b = (i + 1) * TAU / segments
                val w = .0028 + .0021 * cos(2.0 * a - phase * PI)
                quad(p + radial(r+w, a, .0), p + radial(r+w, b, .0),
                    p + radial(r-w, b, .0), p + radial(r-w, a, .0), ink)
            }
        }
    }

    private val body = doubleArrayOf(.016, .056, .081, .096, .102, .105, .096, .082, .064, .043, .027, .019)
    private val shiro = M(0xfbf0ce, .06, .35, emission = .115)
    private val beni = M(0xe44718, .062, .33, emission = .125)
    private val sumi = M(0x253738, .12, .34)
    private val fin = M(0xffedc6, .06, .42, .83, .13, shadow = false)
    private val rib = M(0xcfab78, .13, .41, .82, shadow = false)
    private fun Stage.koi(side: Int) {
        val clock = time * (if (side > 0) .427 else .365) + (if (side > 0) 1.864 else -.49)
        fun path(t: Double): V {
            val x = side * (.582 + .341 * sin(t))
            val r = 1.168 + .106 * cos(t)
            return V(x, .206 + .006 * sin(2.21*t), sqrt(r*r - x*x))
        }
        val heading = path(clock + .04) - path(clock - .04)
        val beat = time * 5.328 + side * 3.76
        group(path(clock), yaw = -atan2(heading.z, heading.x), scale = if (side > 0) .427 else .381) {
            ellipsoid(V(.0, -.128, -.024), .398, .008, .092, shadow)
            fun spine(x: Double) = V(x, .017 * cos(x*4.8), (.52 - x).pow(2.0) * .121 * sin(beat + x*5.39))
            fun ringAt(i: Int): Array<V> {
                val p = spine(.459 - .073 * i)
                val r = body[i]
                return Array(9) { k ->
                    val a = TAU * k / 9.0
                    p + V(.0, .94 * r * cos(a), r * sin(a))
                }
            }
            var prev = ringAt(0)
            for (i in 1..body.lastIndex) {
                val next = ringAt(i)
                for (j in 0 until 9) {
                    val l = (j + 1) % 9
                    val mark = if (side > 0) {
                        (i in 1..3 && j in 0..1) || (i in 2..4 && j == 8) ||
                            (i in 5..7 && (j == 8 || j == 7)) || (i in 6..8 && j < 2) || i == 10
                    } else {
                        (i in 2..3 && (j < 1 || j > 7)) || (i in 5..6 && (j < 2 || j > 5)) ||
                            (i in 8..9 && j > 6)
                    }
                    val darkPatch = side < 0 && ((i == 7 && j == 0) || (i == 4 && j > 6) || (i == 9 && j < 2))
                    val m = if (darkPatch) sumi else if (mark) beni else shiro
                    quad(prev[j], next[j], next[l], prev[l], m)
                }
                prev = next
            }
            val tail = spine(-.339)
            for (k in -1..1 step 2) {
                val eye = spine(.311) + V(.0, .047, k * .068)
                ellipsoid(eye, .021, .022, .021, gilt)
                ellipsoid(eye + V(.005, .008, k*.008), .015, .015, .015, sumi)
                ellipsoid(eye + V(.009, .017, k*.015), .004, .005, .006, pearl)
                rod(spine(.446) + V(.0, .0, k*.018), spine(.422) + V(.024, -.001, k*.076), .003, shiro)
                val origin = spine(.186) + V(.0, -.001, k*.076)
                val tip = spine(.039) + V(.032*sin(beat), -.012, k*(.205 + .019*cos(beat)))
                val heel = spine(-.032) + V(.0, -.031, k*.142)
                quad(origin, tip + V(.057, .006, -.019*k), tip, heel, fin)
                rod(origin, tip, .0035, rib)
                rod(origin, mix(tip, heel, .5), .003, rib)
                val fork = spine(-.605) + V(.0, .005, k*.125)
                val notch = spine(-.511)
                quad(tail + V(.0, .0, k*.02), fork + V(.062, .0, .0), fork, notch, fin)
                tri(tail, tail + V(.0, .0, k*.02), notch, shiro)
                rod(tail, fork, .0038, rib)
                rod(tail, mix(fork, notch, .5), .003, rib)
            }
            tri(spine(.148) + V(.0, .088, .0), spine(.03) + V(.0, .125, .0),
                spine(-.259) + V(.0, .031, .0), fin)
        }
    }

    /** The lifted sleeve hinges along its actual left edge. Both sides of the
     *  booklet, the recess, pressed foil, retainer and teeth are separate pieces. */
    private fun Stage.inner(t: Double, id: Int) {
        val glass = M(0xc4eaf1, .34, .12, .33, shadow = false)
        val nickel = M(0xa3bec4, .68, .18)
        val print = M(0xffffff, rough = .6, art = id, unlit = .31)
        val hub = M(0x162329, .23, .37)
        val opening = smooth(.0, .24, t)
        val pop = smooth(.69, 1.0, t)
        group(V(-.477, .0, .054), yaw = -2.87 * t) {
            box(V(.477, .0, .008), .946, .872, .016, glass)
            panel(V(.477, .0, .018), .891, .836, print)
            for (k in -1..1 step 2) {
                box(V(.477, k * .432, .008), .957, .008, .035, nickel)
                box(V(.477, k * .426, .025), .949, .003, .004, pearl)
                box(V(.477 + k * .468, .0, .008), .014, .865, .029, glass)
                rod(V(.0, k * .353, .008), V(.0, k * .426, .008), .014, nickel)
            }
            group(V(.476, .0, -.004), yaw = PI) {
                panel(zero, .889, .823, pearl)
                panel(V(.0, .0, .002), .839, .787, print)
                for (k in -1..1 step 2) {
                    for (j in -1..1 step 2) {
                        box(V(.373 * k, .411 * j, .005), .098, .033, .009, glass)
                    }
                }
            }
        }
        if (opening < .118) return
        group(V(.0, .0, .05 + .015 * opening)) {
            box(zero, .967, .862, .015, hub)
            for (k in -1..1 step 2) {
                box(V(.0, k * .42, .011), .934, .007, .008, nickel)
                box(V(k * .465, .0, .01), .008, .84, .008, nickel)
            }
            for (k in 0..7) box(V(-.458 + .0067 * k, .0, .011), .0019, .811, .004, M(0x677275, .43, .33))
            for (k in -1..1 step 2) for (j in -1..1 step 2) {
                box(V(.023 + k*.402, .358*j, .018), .037, .067, .015, black)
                box(V(.023 + k*.402, .362*j, .025), .028, .047, .009, glass)
            }
            ring(V(.024, .0, .009), .412, .009, black, PI * .5)
            group(V(.024, .0, .018 + .055 * pop), pitch = -.125 * pop, roll = .107 * pop) {
                cylinder(zero, .403, .008, nickel, PI * .5)
                val hues = intArrayOf(0xfcf2da, 0x83bacc, 0x6d7391, 0xb5a2bf, 0xa6c0c1, 0xfcf2da)
                fun pt(a: Double, r: Double) = V(sin(a) * r, cos(a) * r, .005)
                for (i in 0 until 104) {
                    val a = i * TAU / 104.0
                    val b = (i + 1) * TAU / 104.0
                    val band = (a * 2.0 + .257 * sin(time*.713) + 3.21 * pop + 2.0) % TAU
                    val f = band * 5.0 / TAU
                    val shine = (.5 + .5 * cos(band)).pow(18.0)
                    val dark = (.5+.5*sin(band*2.0+.7)).pow(7.0)
                    val tint = blend(hues[f.toInt()], hues[f.toInt() + 1], f % 1.0)
                    val color = blend(tint, 0x455768, .45*dark)
                    quad(pt(a, .071), pt(a, .399), pt(b, .399), pt(b, .071),
                        M(blend(color, 0xfffbf0, shine), .57, .19, emission = .078 * shine, unlit = .86, shadow = false))
                }
                ring(V(.0, .0, .006), .393, .003, pearl, PI * .5)
                ring(V(.0, .0, .006), .381, .0018, nickel, PI * .5)
                val engraving = M(0xd4e8f2, .67, .195, .357, shadow = false)
                for (r in doubleArrayOf(.181, .193, .198, .34, .361, .366, .372))
                    ring(V(.0, .0, .006), r, .0013, engraving, PI * .5)
                ring(V(.0, .0, .006), .153, .004, pearl, PI * .5)
                cylinder(V(.0, .0, .008), .147, .004, print, PI * .5)
                cylinder(V(.0, .0, .012), .083, .008, nickel, PI * .5)
                cylinder(V(.0, .0, .017), .066, .005, hub, PI * .5)
                for (k in 0..11) {
                    val a = k * TAU / 12.0
                    box(V(.036 * sin(a), .036 * cos(a), .023), .012, .035, .01, nickel, roll = -a)
                }
                glow(V(.184, .284, .025), .148, 0xfff6d9, .213 * pop)
            }
        }
    }
}

/** The maple is built once. Each spray pivots at a real branch collar. Opposite
 *  pairs of petioles, folded blades and the taper of the wood survive the turn
 *  from the end-on view in the aisle to the front view over the bowl. */
private class TableMaple {
    private data class Face(val a: V, val b: V, val c: V, val d: V?, val material: M)
    private data class Line(val a: V, val b: V, val r: Double, val material: M)
    private class Part(val base: V) {
        val faces = ArrayList<Face>()
        val twigs = ArrayList<Line>()
        fun draw(s: Stage) {
            for (f in faces) {
                if (f.d == null) s.tri(f.a, f.b, f.c, f.material)
                else s.quad(f.a, f.b, f.c, f.d, f.material)
            }
            for (t in twigs) s.rod(t.a, t.b, t.r, t.material)
        }
    }

    private val zero = V(.0, .0, .0)
    private val random = java.util.Random(19371112L)
    private fun u() = random.nextDouble()
    private val trunk = Part(zero)
    private val sprays = ArrayList<Part>()
    private val fallen = Array(5) { Part(zero) }
    private val colors = intArrayOf(0x701721, 0x961113, 0xc42914, 0xdc3419, 0xe85416, 0xf27e1c, 0xffb52e)
    private val wood = M(0x522d20, rough = .82, wood = .72)
    private val tipWood = M(0x793522, rough = .7)
    private val petiole = M(0xb3431d, rough = .67, shadow = false)
    private val taper = doubleArrayOf(.47, .72, .91, 1.075, .91, .72, .47)

    init {
        val stem = arrayOf(
            V(.0, .02, .0), V(-.024, .284, .034), V(.068, .507, .04), V(.018, .701, .017),
            V(-.037, .887, -.012), V(.101, 1.081, .017), V(.149, 1.231, .057), V(.072, 1.439, .096),
            V(.154, 1.573, .087), V(.343, 1.709, .039), V(.614, 1.765, -.008), V(.799, 1.879, -.056),
            V(1.021, 1.924, -.102), V(1.278, 1.909, -.157), V(1.522, 1.978, -.211),
            V(1.781, 2.017, -.193), V(2.027, 1.956, -.178), V(2.218, 1.98, -.136),
            V(2.472, 1.885, -.056), V(2.685, 1.834, -.027)
        )
        branch(stem, doubleArrayOf(.136, .114, .09, .087, .075, .071, .073, .061, .064,
            .055, .048, .043, .038, .035, .028, .026, .022, .016, .011, .006), 9, 2)
        for (i in 0..4) {
            val a = i * TAU / 5.0
            val side = V(cos(a), .0, sin(a))
            branch(arrayOf(stem[1], side * .11 + V(.0, .177, .0), side * .255 + V(.0, .061, .0)),
                doubleArrayOf(.054, .042, .012), 5, 1)
        }
        fun fork(i: Int, a: V, b: V, c: V): V {
            branch(arrayOf(stem[i], a, b, c), doubleArrayOf(.023, .015, .009, .005), 6, 2)
            return c
        }
        val low = fork(7, V(.257, 1.469, .028), V(.454, 1.512, -.117), V(.691, 1.429, -.139))
        val left = fork(8, V(-.051, 1.679, .101), V(-.075, 1.872, .104), V(.053, 2.028, .156))
        val up = fork(9, V(.453, 1.953, -.069), V(.645, 2.12, -.063), V(.826, 2.178, -.025))
        val forked = fork(12, V(1.198, 2.129, -.047), V(1.395, 2.235, .054), V(1.655, 2.29, .046))
        val fan = fork(14, V(1.668, 1.888, -.084), V(1.899, 1.872, .099), V(2.077, 1.741, .138))
        val top = fork(16, V(2.131, 2.081, -.297), V(2.276, 2.216, -.339), V(2.56, 2.235, -.364))
        val down = fork(17, V(2.301, 1.806, -.103), V(2.478, 1.693, -.154), V(2.585, 1.538, -.157))
        spray(low, V(.967, 1.474, -.165), 2)
        spray(low, V(.733, 1.297, -.009), 1)
        spray(stem[7], V(-.24, 1.292, .16), 1)
        spray(left, V(-.189, 2.23, .246), 2)
        spray(left, V(.407, 2.147, .308), 3)
        spray(stem[9], V(.201, 1.927, .359), 2)
        spray(up, V(.502, 2.347, .055), 2)
        spray(up, V(1.126, 2.352, -.089), 3)
        spray(up, V(.973, 2.014, .226), 3)
        spray(forked, V(1.328, 2.463, .206), 4)
        spray(forked, V(1.968, 2.381, .159), 5)
        spray(forked, V(1.815, 2.134, .336), 4)
        spray(stem[13], V(1.443, 1.706, -.106), 3)
        spray(fan, V(1.866, 1.619, .286), 2)
        spray(fan, V(2.266, 1.587, .292), 1)
        spray(top, V(2.263, 2.396, -.37), 5)
        spray(top, V(2.937, 2.213, -.266), 5)
        spray(stem[18], V(2.626, 2.046, .109), 4)
        spray(stem.last(), V(2.969, 1.832, .034), 3)
        spray(down, V(2.439, 1.387, -.183), 2)
        spray(down, V(2.845, 1.449, -.033), 3)
        spray(stem[8], V(.141, 1.802, -.133), 1)
        spray(up, V(.745, 2.384, -.298), 3)
        spray(forked, V(1.458, 2.304, -.318), 4)
        spray(top, V(2.374, 2.095, -.154), 3)
        spray(low, V(.52, 1.358, .147), 2)
        for (i in fallen.indices) {
            val f = fallen[i]
            f.twigs.add(Line(V(.0, .01, -.46), zero, .023, petiole))
            leaf(f, zero, V(.0, .0, 1.0), .08, colors[if (i == 2) 6 else 2 + i%3], true)
        }
    }

    // Catmull–Rom centreline. Slightly noncircular sections and continuous ridges
    // keep the old wood from reading as a stack of joined straight dowels.
    private fun branch(path: Array<V>, radius: DoubleArray, sections: Int, subdivisions: Int) {
        fun sample(i: Int) = path[i.coerceIn(0, path.lastIndex)]
        fun point(i: Int, t: Double): V {
            val a = sample(i-1)
            val b = sample(i)
            val c = sample(i+1)
            val d = sample(i+2)
            return (b * 2.0 + (c-a) * t + (a*2.0-b*5.0+c*4.0-d) * (t*t) +
                (b*3.0-a-c*3.0+d) * (t*t*t)) * .5
        }
        val bark = Array(sections) { M(blend(0x372020, 0x895038, u()*.59), rough = .85, wood = .8) }
        val fissure = M(0x422620, rough = .91, shadow = false)
        var last: Array<V>? = null
        var z = V(.0, .0, 1.0)
        for (k in 0..(path.lastIndex * subdivisions)) {
            val i = min(k / subdivisions, path.lastIndex-1)
            val t = k.toDouble() / subdivisions - i
            val p = point(i, t)
            val r = mix(radius[i], radius[i+1], t)
            val axis = (point(i,t+.002) - point(i,t-.002)).norm()
            val u = (axis cross z).norm()
            z = (u cross axis).norm()
            val ring = Array(sections) { j ->
                val a = j * TAU / sections + .17 * sin(k * .54)
                val radiusHere = r * (1.0 + .082 * sin(j*2.465 + k*.245))
                p + (u * sin(a) + z * cos(a)) * radiusHere
            }
            val previous = last
            if (previous != null) {
                for (j in ring.indices) {
                    val h = (j + 1) % sections
                    trunk.faces.add(Face(previous[j], previous[h], ring[h], ring[j], bark[j]))
                    if (sections == 9 && j % 2 == 0 && r > .027) {
                        val a = mix(previous[j], previous[h], .30 + .14 * cos((k-1)*.72+j))
                        val b = mix(ring[j], ring[h], .30 + .14 * cos(k*.72+j))
                        trunk.twigs.add(Line(a, b, .052*r, fissure))
                    }
                }
            }
            last = ring
        }
    }

    private fun spray(base: V, end: V, shade: Int) {
        val spray = Part(base)
        val tip = end - base
        val elbow = tip * .49 + V((u()-.5)*.076, .045 * (u()-.27), (u()-.5)*.116)
        spray.twigs.add(Line(zero, elbow, .006, wood))
        spray.twigs.add(Line(elbow, tip, .0045, tipWood))
        val initial = u() * TAU
        for (i in 0..4) {
            val anchor = if (i == 0) elbow * .61 else mix(elbow, tip, (i-1)/3.0)
            val a = initial + i*1.447
            val r = .061 + u()*.063
            val joint = anchor + V(sin(a)*r, (u()-.44)*.14, cos(a)*r)
            spray.twigs.add(Line(anchor, joint, .00266, tipWood))
            for (side in -1..1 step 2) {
                val turn = a + side * (1.072 + u() * .55)
                val size = .094 + .065*u()
                val stem = joint + V(.028 * sin(turn), .012, .028 * cos(turn))
                val blade = V(sin(turn), (u()-.697) * 1.39, cos(turn)).norm() * size
                val hue = (shade + (u()*3.92-1.43).roundToInt()).coerceIn(0, colors.lastIndex)
                spray.twigs.add(Line(joint, stem, .00153, petiole))
                leaf(spray, stem, blade, (u()-.5)*1.49, colors[hue], false)
            }
        }
        sprays.add(spray)
    }

    private fun leaf(part: Part, p: V, main: V, twist: Double, color: Int, resting: Boolean) {
        val y = V(.0, 1.0, .0)
        val width = (y cross main).norm() * main.length()
        val height = (main cross width).norm() * main.length()
        val across = width * cos(twist) + height * sin(twist)
        val n = height * cos(twist) - width * sin(twist)
        val light = M(blend(color, 0xffaf46, .17), rough = .62, emission = .095, unlit = .25)
        val shade = M(color, rough = .67, emission = .048, unlit = .16)
        for (j in -3..3) {
            val a = j * .612
            val axis = main * cos(a) + across * sin(a)
            val side = (across * cos(a) - main * sin(a)) * (.146 * taper[j+3])
            val mid = p + axis * (.385 * taper[j+3])
            val v = p + axis * taper[j+3] + n * (if (resting) .051 else -.107 + u()*.084)
            if (abs(j) == 3) {
                part.faces.add(Face(p - side * .74, p + side * .74, v, null, shade))
            } else {
                val low = mid - n * (if (resting) .0 else .047)
                part.faces.add(Face(p, low - side, v, null, light))
                part.faces.add(Face(p, v, low + side, null, shade))
            }
        }
    }

    fun draw(s: Stage) {
        trunk.draw(s)
        for (i in sprays.indices) {
            val spray = sprays[i]
            val a = 1.57*s.time + spray.base.x*1.845 + .192*i
            val flex = .023*sin(a) + .015*sin(2.9*a) + .042*sin(PI*s.open) + .027*sin(PI*s.focus)
            s.group(spray.base, yaw = -.72 * flex, pitch = flex * .48, roll = flex) { spray.draw(s) }
        }
    }
    fun drift(s: Stage, i: Int) = fallen[i].draw(s)
}
