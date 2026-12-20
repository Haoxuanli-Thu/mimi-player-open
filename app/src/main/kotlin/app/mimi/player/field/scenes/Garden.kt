package app.mimi.player.field.scenes

import kotlin.math.*

/** The cover, its hinge, the print on the reverse and the tray share one frame.
 *  The case is measured in thirds of a jewel-case width, hinge at the back.
 *  All mechanical motion is a function of the drag, including the pop-up folds. */
internal class Garden : Study {
    private val zero = V(0.0, 0.0, 0.0)
    private val lacquer = M(0x142f35, .32, .19)
    private val edge = M(0x39515a, .68, .15)
    private val brass = M(0xc58a47, .75, .27)
    private val gilt = M(0xffda8d, .68, .2, emission = .11)
    private val pearl = M(0xfff1c9, .44, .18, emission = .18, shadow = false)
    private val glass = M(0xc0e3e6, .31, .11, .21, shadow = false)
    private val gleam = M(0xe1f7f5, .47, .13, .73, shadow = false)
    private val smoked = M(0x72959c, .59, .14, .58, shadow = false)
    private val cypress = M(0x642e24, .12, .44, wood = .37)
    private val shu = M(0xbc4625, .14, .34)
    private val red = M(0xdf5e32, .19, .29)
    private val slate = M(0x203844, .37, .33)
    private val tile = M(0x42616a, .46, .29)
    private val bark = M(0x493331, .04, .86)
    private val stone = M(0x899188, .12, .78)
    private val ink = M(0x0f2936, .23, .44)

    // The same sample always belongs to the same branch, blossom or island.
    // Pausing and reversing the case cannot reshuffle the landscape.
    private val samples = DoubleArray(4096).also {
        val random = java.util.Random(20020412L)
        for (i in it.indices) it[i] = random.nextDouble()
    }
    private fun noise(i: Int) = samples[i and 4095]

    // The sloped title slips and the image reflected in the pond share the
    // same view axis. On lifting the centre sleeve the eye comes in behind it.
    private fun bearing(release: Double) = .09 - .034 * release
    private fun Stage.closeView(release: Double): V {
        val rise = .579 - .012 * release
        val orbit = bearing(release)+(if(wide).49*(1.0-release) else .0)
        val distance = 8.85 - .18 * release
        val reach = distance * cos(rise)
        return V(reach * sin(orbit), distance * sin(rise), reach * cos(orbit))
    }

    override fun draw(s: Stage) {
        with(s) {
            // The departing case owns the same hinge and pop-up as the seated
            // scene. The rack's work and phase can stay fixed until it retires.
            val flight=state.carry
            val picked=flight?.slot
            val focus=flight?.t ?: s.focus
            val work=picked?.game ?: game
            val song=picked?.song ?: offset(0)
            val lift = smooth(.0, .31, focus)
            val turn = smooth(.235, .62, focus)
            val place = smooth(.302, .786, focus)
            val world = smooth(.36, .78, focus)
            val lid = smooth(.416, .844, focus)
            val settle = smooth(.74, 1.0, focus)
            val tilt = 1.815 * lid + .068 * sin(PI * smooth(.69, .986, focus))
            val release = open * settle
            val t = time
            val path = if(picked!=null) gardenPosition(picked,focus)
                else mix(home(0), V(0.0, 1.572, .29), lift) * (1.0 - place) +
                V(0.0, 0.0, .448 * sin(place * PI))
            val scale = mix(homeScale(0) / 3.0, 1.0, smooth(.19, .839, focus))
            val restPitch = (picked?.tilt ?: homePitch(0)) * (1.0 - lift)
            val yaw = (PI / 2) * (1.0 - turn) + (.006 * sin(.35 * t) - .012 * sin(TAU * spin)) * settle
            val pitch = (PI / 2) * (1.0 - turn) + restPitch - .13 * sin(turn * PI)
            // Until the case is level it is the lowest front corner that
            // meets the desk. Rotate about that contact during the last few
            // degrees, then let the four feet carry it as the print unfolds.
            val shelfAmount = 1.0 - smooth(.34, .543, focus)
            val surface = -.166 * smooth(.458, .547, focus)
            val halfSpan = 1.33 * abs(sin(yaw)) + 1.50 * abs(cos(yaw))
            val contact = scale * (.165 * abs(cos(pitch)) + halfSpan * abs(sin(pitch)))
            val rest = surface + contact + .014 * smooth(.613, .477, focus)
            val landing=if(picked!=null)smooth(.428,.929,focus) else smooth(.34,.534,focus)
            val pos = V(path.x, mix(path.y, rest, landing), path.z)
            val reach = smooth(.0, if(picked!=null).257 else .432, focus)
            val follow = mix(shelfAim, pos, reach) + V(.0, .82 * lid, .145 * lid)
            val approach = mix(shelfEye - shelfAim, V(1.79, 4.07, 4.93), reach)
            val close = closeView(release)
            val eye = follow + mix(approach, close, smooth(.274, .882, focus)) +
                V(-1.66, .52, .36) * sin(PI * turn)
            camera(eye, follow, 46.0, -.047 * sin(turn * PI))

            val sky = nc(0xe9deca,0x10192b)
            val floor = nc(0x98afac,0x142d3b)
            val desk = nc(0xf0e5d2,0x332823)
            backdrop(blend(shelfTop, sky, world), blend(shelfBottom, floor, world), .013)
            light(nc(0xffebd2,0xc7deff),
                nf(.993,.76), nf(.535,.421))
            // One continuous opaque work surface. The original rack retires
            // into mist while the wood under the case changes to green silk.
            val haze = blend(shelfTop, nc(0xe6decc,0x172b3b), world)
            val soften = smooth(.185, .514, focus)
            fog(haze, mix(19.6, 8.71, soften) + 2.24 * lid, mix(32.0, 13.72, soften) + 4.3 * lid)
            box(V(0.0, -.21, -26.0), 84.0, .085, 122.0,
                M(blend(desk, floor, world), .084 * world, .782 - .11 * world,
                    wood = .116 * (1.0 - world), shadow = false))
            if (shelfAmount > .001) {
                group(V(.0, surface, .0)) { shelf(shelfAmount) }
                // No mechanism borrows the rear pair while the garden opens.
                for (d in 0..2) {
                    if (!available(d)) continue
                    if (picked==null && d==0)continue
                    if (picked!=null && work==game && song==offset(d))continue
                    val base = home(d) + V(.0, surface, -9.0 * (1.0 - shelfAmount).pow(1.8))
                    val pitchInRow = homePitch(d)
                    if (shelfAmount > .183) {
                        jewel(base, homeScale(d), art(d), pitch = pitchInRow, song = offset(d))
                    } else {
                        val a = shelfAmount / .183
                        val up = V(.0, cos(pitchInRow), sin(pitchInRow))
                        val front = V(.0, -sin(pitchInRow), cos(pitchInRow))
                        box(base, 1.0, .883, .097, M(0x65777b, alpha = a), pitch = pitchInRow)
                        panel(base + front * .051, .92, .854,
                            M(0xffffff, art = art(d), alpha = a, shadow = false), pitch = pitchInRow)
                        panel(base + up * .445, .97, .093, M(0xffffff, art = inscription(offset(d),3),
                            alpha = a, shadow = false), pitch = pitchInRow - PI / 2)
                    }
                }
            }
            if (focus <= .237) {
                jewel(pos, scale * 3.0, cover(work,song), pitch = restPitch, song = song, work = work)
                return
            }
            // In the rack the spine is vertical. Lay the disc flat while
            // carrying that spine around to the far edge, then swing the lid.
            group(pos, pitch = pitch, scale = scale) {
                group(zero, yaw = yaw) {
                    tray()
                    if (lid < .48) {
                        val spine = M(0xffffff, alpha = smooth(.48, .0, lid),
                            art = inscription(song,3,work), unlit = .58, shadow = false)
                        val x = 1.332
                        quad(V(x, -.134, -1.467), V(x, -.134, 1.467),
                            V(x, .118, 1.467), V(x, .118, -1.467), spine)
                    }
                    val hinge = V(.0, .057, -1.414)
                    group(hinge, pitch = PI / 2 - tilt) {
                        coverGlass(lid,work,song)
                    }
                    if (lid > .012) {
                        record(lid, release)
                        val garden = smooth(.551, .921, focus)
                        if (garden > .001) {
                            islands(garden)
                            val tower = smooth(.578, .885, focus)
                            if (tower > .001) group(V(.595, .22 * garden, -.948),
                                yaw = -.213, scale = tower) { pagoda() }
                            val buds = smooth(.605, .952, focus)
                            if (buds > .001) group(V(-.856, .165 * garden, -.857),
                                scale = buds) { cherry() }
                            val arch = smooth(.658, .927, focus)
                            if (arch > .001) group(V(-.111, .061, -.561),
                                yaw = .108, scale = arch) { bridge() }
                            atmosphere(garden)
                        }
                        leaves(smooth(.56, .975, focus), release)
                    }
                }
            }
        }
    }

    private val shale = arrayOf(M(0x49585b, .1, .85), M(0x6b746a, .13, .84),
        M(0x4f6564, .13, .83), M(0x858c78, .14, .73))
    private val moss = arrayOf(M(0x476547, rough = .89), M(0x748544, rough = .84),
        M(0x94a94e, rough = .87), M(0x5a794d, rough = .83))
    private val needles = arrayOf(M(0x17413b, rough = .8), M(0x28604c, rough = .86),
        M(0x457653, rough = .83), M(0x748f52, rough = .8))

    private fun Stage.islands(rise: Double) {
        // Rounded banks are embedded into the pond. Smaller rocks break the
        // water line and conceal the seams between the banks and the bridge.
        fun bank(x: Double, z: Double, rx: Double, rz: Double, h: Double, seed: Int) {
            val center = V(x, .019 + (rise - 1.0) * h, z)
            ellipsoid(center, rx, h, rz, shale[seed % 4])
            ellipsoid(center + V(.0, .035 * rise, .0), rx * .935, h, rz * .949, moss[seed % 4])
            for (i in 0..14) {
                val k = seed * 41 + i
                val a = TAU * (i + .43 * noise(k)) / 15
                val q = .69 + .24 * noise(k + 113)
                val p = V(rx * q * sin(a), h * sqrt(1.0 - q * q) * rise, rz * q * cos(a))
                val size = (.042 + .074 * noise(k + 49)) * rise
                val b = center + p
                val tilt = (noise(k + 92) - .5) * .73
                val radius = size * (.8 + .55 * noise(k + 314))
                ellipsoid(b, radius, .785 * size, size, shale[(k + 1) % 4],
                    yaw = a, roll = tilt)
                if (i % 3 != 0)
                    ellipsoid(b + V(.0, .47 * size, .0), radius * .951, .441 * size, .93 * size,
                        moss[(k + 2) % 4], yaw = a, roll = tilt * .91)
            }
        }
        bank(.662, -.942, .564, .456, .199, 20)
        bank(-.862, -.917, .412, .415, .168, 28)
        bank(.85, -.534, .368, .328, .124, 31)
        bank(-.797, -.472, .307, .329, .092, 33)
        for (side in listOf(-1.0, 1.0)) {
            val x = if (side < 0) -.763 else .695
            group(V(x, .16 * rise, -.478), yaw = side * .328, scale = rise * .913) {
                snowLantern()
            }
            for (i in 0..6) {
                val k = 2452 + i + if (side > 0) 0 else 71
                val p = V(side * (.506 + .69 * noise(k)), .051 * rise,
                    -.373 - .23 * noise(k + 41))
                for (j in 0..5) {
                    val a = j * 1.974
                    val h = (.076 + .194 * noise(k + j * 3)) * rise
                    val q = p + V(.11 * sin(a), h, .067 * cos(a)) * rise
                    val delta = V(.016 * cos(a), .0, -.016 * sin(a))
                    tri(p - delta, q, p + delta, moss[j % 4])
                }
            }
        }
        group(V(1.037, .169 * rise, -.667), scale = rise) { pine() }
        group(V(-.439, .044 * rise, -1.163), yaw = .51, scale = .633 * rise) { pine() }
        for (i in 0..3) {
            val x = -.31 + .143 * i
            val z = -1.24 + .092 * sin(i * .683)
            val r = (.075 + .091 * noise(2666 + i)) * rise
            ellipsoid(V(x, .044, z), .802 * r, .733 * r, r, shale[i], roll = .7 * sin(i * 1.2))
        }
    }

    private fun Stage.pine() {
        val p = V(-.059, .217, .049)
        val q = V(.061, .473, .01)
        val r = V(-.04, .721, -.044)
        rod(zero, p, .033, bark)
        rod(p, q, .026, bark)
        rod(q, r, .019, bark)
        for (i in 0..5) {
            val side = if (i % 2 == 0) -1.0 else 1.0
            val h = i / 5.0
            val base = if (i < 3) mix(p, q, h * 1.93) else mix(q, r, (h - .5) * 2.0)
            val tip = base + V(side * .206 * (1 - .87 * h), .116, .052 * sin(4.26 * i))
            val joint = mix(base, tip, .71) - V(.0, .051, .0)
            rod(base, joint, .014, bark)
            rod(joint, tip, .0086, bark)
            val width = .156 - .042 * h
            ellipsoid(tip, width, .029, .108, needles[0], roll = side * .137)
            for (k in 0..8) {
                val theta = k * 2.39996
                val scale = .43 + .24 * noise(2677 + k + i * 13)
                val offset = V(.73 * width * sin(theta), .014 + .026 * noise(2812 + k * 7 + i),
                    .071 * cos(theta))
                ellipsoid(tip + offset, width * scale, .022, .068, needles[1 + (i + k) % 3],
                    yaw = theta * .51, roll = .22 * side)
                val p0 = tip + offset
                val p1 = p0 + V(.089 * sin(theta), .039, .075 * cos(theta))
                val q0 = V(.021 * cos(theta), .0, -.021 * sin(theta))
                tri(p0 - q0, p1, p0 + q0, needles[1 + (i + k) % 3])
            }
        }
    }

    private val limbs = arrayOf(
        V(-.337, .788, .14), V(-.363, 1.01, -.155), V(-.142, 1.105, .17),
        V(.16, .802, .275), V(.458, 1.001, .142), V(.668, 1.084, -.034),
        V(.294, 1.267, -.157), V(.023, 1.432, -.034), V(-.223, 1.259, .125),
        V(.209, 1.507, .072), V(.359, 1.298, .324)
    )
    private val trunk = arrayOf(
        V(.0, -.082, .0), V(.058, .138, .031), V(-.033, .347, .061),
        V(.072, .614, .055), V(.121, .793, -.024),
        V(.033, .986, .035), V(.044, 1.188, .039)
    )
    private val barkShades = arrayOf(
        M(0x493232, .024, .9, wood = .73), M(0x573936, .014, .78, wood = .92),
        M(0x3e2a2a, .013, .81, wood = .96), M(0x4f3633, .013, .88, wood = .97)
    )
    private val barkFleck = M(0x92614d, .03, .79, shadow = false)
    private val filament = M(0xffbb72, rough = .76, emission = .094, shadow = false)
    private val blossom = intArrayOf(0xb64f63, 0xd27987, 0xe6979b, 0xefaaae, 0xffc8c1, 0xffdcca)
        .mapIndexed { i, c -> M(c, rough = .86, unlit = .16 + i * .024, shadow = i < 4) }
    private val radial = DoubleArray(5) { cos(it * TAU / 5) }
    private val tangent = DoubleArray(5) { sin(it * TAU / 5) }

    private fun Stage.makeTrunk() {
        val radius = doubleArrayOf(.109, .067, .061, .046, .033, .022, .012)
        fun sample(i: Int): V {
            val k = min(i / 3, 5)
            val p = trunk[max(0, k - 1)]
            val a = trunk[k]
            val b = trunk[k + 1]
            val q = trunk[min(k + 2, 6)]
            val f = i / 3.0 - k
            val h = f * f
            return a + ((b - p) * f + (p * 2.0 - a * 5.0 + b * 4.0 - q) * h +
                (a * 3.0 - b * 3.0 + q - p) * (f * h)) * .5
        }
        fun n(i: Int, k: Int): V {
            val a = TAU * k / 9 + .115 * i + .07 * sin(k * 1.7)
            return V(sin(a), .038, cos(a))
        }
        fun point(i: Int, k: Int): V {
            val j = min(i / 3, 5)
            val r = mix(radius[j], radius[j + 1], i / 3.0 - j)
            return sample(i) + n(i, k) * (r * (1.0 + .076 * sin(k * 12.33 + .64 * i)))
        }
        for (i in 0..17) for (j in 0..8) {
            val a = point(i, j)
            val b = point(i, (j + 1) % 9)
            val c = point(i + 1, (j + 1) % 9)
            val d = point(i + 1, j)
            val l = n(i, j)
            val r = n(i, (j + 1) % 9)
            curve(a, b, c, d, l, r, n(i + 1, (j + 1) % 9), n(i + 1, j), barkShades[j % 4])
            if (l.z > .1 && i < 14) {
                val v = .16 + .71 * noise(i * 9 + j)
                val p = mix(a, d, v) + l * .001
                val q = mix(p, mix(b, c, v + .047) + r * .001, .43 + .55 * noise(i * 101 + j))
                tri(p, q, mix(p, q, .343) + V(.0, .0038, .0), barkFleck)
            }
        }
        for (i in 0..5) {
            val a = TAU * i / 6
            val to = V(.208 * sin(a), -.013, .219 * cos(a))
            val mid = to * .427 + V(.013, .052, .031)
            rod(trunk[1], mid, .029, bark)
            rod(mid, to, .016, bark)
        }
    }

    /** The first row of petals is folded, with a shallow cup and yellow
     *  stamens. Deeper in the sprays the same blossoms read as paper silhouettes. */
    private fun Stage.flower(p: V, radius: Double, id: Int, hue: Int, detail: Boolean) {
        val n = V(1.04 * noise(id + 217) - .42, 1.198 * noise(id + 114) - .145,
            .67 + .315 * noise(id + 19)).norm()
        val x = V(n.z, .0, -n.x).norm()
        val y = n cross x
        val angle = noise(148 + id) * TAU
        val a = x * cos(angle) + y * sin(angle)
        val b = y * cos(angle) - x * sin(angle)
        for (j in 0..4) {
            val u = a * radial[j] + b * tangent[j]
            val v = b * radial[j] - a * tangent[j]
            val r = radius * (.86 + .262 * noise(id + 267 * j))
            val head = p + u * (.941 * r) + n * (.237 * r)
            val l = p + u * (.478 * r) + v * (.372 * r)
            val h = p + u * (.49 * r) - v * (.367 * r)
            val m = blossom[(hue + if (j == id % 5) -1 else 0).coerceIn(0, 5)]
            if (detail) {
                val t = head + v * (.22 * r)
                val s = head - v * (.225 * r)
                val centre = n - u * .24
                curve(p, l, t, s, n, n - v * .19, centre - v * .36, centre + v * .36, m)
                tri(p, s, h, m)
                if (r > .045 && id % 2 == 0) {
                    val tip = p + u * (r * .279) + n * (.114 * r)
                    tri(p, tip - v * (.047 * r), tip + v * (.047 * r), filament)
                }
            } else {
                curve(p, l, head, h, n, n + v * .17, n - u * .34, n - v * .17, m)
            }
        }
        if (detail) {
            val q = p + n * (.057 * radius)
            val r = radius * .162
            quad(q + a * r, q + b * r, q - a * r, q - b * r, blossom[0])
        }
    }

    private fun Stage.cherry() {
        makeTrunk()
        for (i in limbs.indices) {
            val breeze = sin(.938 * time + .654 * i)
            val tip = limbs[i] + V(.021 * breeze, .009 * sin(.817 * time + i), .007 * breeze)
            val stem = trunk[when (i) {
                0, 1, 3 -> 2
                2, 4 -> 3
                5, 6 -> 4
                else -> 5
            }]
            val a = mix(stem, tip, .386) + V(.062 * sin(i * 6.7), .064, -.022)
            val b = mix(stem, tip, .714) - V(.018, .072, .022)
            rod(stem, a, .021, bark)
            rod(a, b, .013, bark)
            rod(b, tip, .007, bark)
            val h = .16 + .064 * noise(3024 + i)
            val axis = V(1.0, .413 * sin(i * 4.35), .37 * sin(i * 1.47)).norm()
            // Three sprays per limb, each issuing from an actual woody fork.
            for (branch in -1..1) {
                val seed = 651 + i * 144 + branch * 47
                val p = tip + axis * (h * .65 * branch) +
                    V(.0, .043 * sin(i.toDouble() + branch), .082 * cos(i + branch * 1.8))
                val knuckle = mix(b, p, .519) + V(.038 * branch, .026, -.016)
                rod(b, knuckle, .0047, bark)
                rod(knuckle, p, .0036, bark)
                val u = V(.114 * cos(seed.toDouble()), .075, .086 * sin(i * 3.83 + branch))
                rod(knuckle, p + u * .646, .0026, bark)
                for (j in 0..2) {
                    val s = TAU * j / 3.0 + branch * 2.2 + i
                    val pos = p + V(.074 * sin(s), .042 * cos(s), -.023 - .037 * noise(seed + j))
                    flower(pos, .089 + .026 * noise(seed + j * 7), seed + 13 * j,
                        1 + ((i + j + 1) % 3), false)
                }
                for (j in 0..4) {
                    val id = seed + 9 * j
                    val v = TAU * j / 5.0 + noise(id + 1743) * .72 + i * 2.37
                    val r = .065 + .054 * noise(id + 15)
                    val pos = p + V(r * cos(v), .018 + r * sin(v), .056 + .042 * noise(id + 219))
                    val shade = (3.62 + .76 * sin(v) + 1.34 * noise(id + 78)).toInt()
                    flower(pos, .041 + .027 * noise(id + 37), id, shade, true)
                }
            }
            if (i == 1 || i == 6 || i == 7 || i == 9) continue
            val first = tip + V(.09 * sin(i.toDouble()), .04, .074)
            val len = .132 + noise(1013 + i * 2) * .213
            var prev = first
            for (j in 1..5) {
                val t = j * .2
                val flutter = sin(time * 1.26 + 3.17 * i + .72 * t)
                val p = first + V(.096 * sin(2.51 * t + i) + .063 * flutter * t,
                    -len * t, .037 * t + .039 * sin(t * 4.21))
                rod(prev, p, .0028 - .00027 * j, bark)
                val bud = p + V(.032 * sin(j * 2.15), .017, .018)
                rod(p, bud, .0017, bark)
                flower(bud, .039 - j * .002, 3985 + i * 8 + j, 3 + j % 3, false)
                prev = p
            }
        }
    }

    private fun Stage.atmosphere(rise: Double) {
        // Wind lifts a few of the petals off the tree and deposits them on
        // the record. Endpoints sink below the surface before looping.
        for (i in 0..37) {
            val h = (time * (.092 + .067 * noise(96 + i)) + noise(135 + i)) % 1
            val x = -1.143 + 1.012 * noise(207 + i) + h * .993 +
                .122 * sin(h * 7.03 + i * .61)
            val z = -.961 + .528 * noise(285 + i) + h * 1.24
            val y = max(.029, (1 - h * 1.163) * (1.174 + .58 * noise(335 + i)))
            val r = (.009 + .014 * noise(519 + i)) * smooth(.0, .086, h) * smooth(1.0, .927, h) * rise
            if (r < .0001) continue
            val p = V(x, .023 + (y - .023) * rise, z)
            val a = TAU * h + i
            val turn = smooth(.029, .283, y) * 12.87 * h
            val u = V(cos(a) * cos(turn), sin(turn), -sin(a) * cos(turn))
            val v = V(sin(a), .0, cos(a))
            val n = v cross u
            val q = p + u * r + n * (.29 * r)
            curve(p - u * r, q + v * (.434 * r), q - u * (.27 * r), q - v * (.446 * r),
                n, n + v * .65, n - u * .15, n - v * .65, blossom[4 + i % 2])
        }
        // Fourteen lights by day; nineteen more fade in with the night.
        for (i in 0 until 33) {
            val share = if (i < 14) 1.0 else Night.v
            if (share <= .001) continue
            val t = time * .493
            val x = -1.206 + 2.412 * noise(i + 2339) + .09 * sin(t + i)
            val y = .205 + 1.47 * noise(i + 2531) + .112 * sin(t * 1.48 + i)
            val z = -1.199 + 1.175 * noise(3718 + i) + .062 * sin(t * .8 + i * .86)
            val a = (.46 + .46 * cos(3 * t + i * .938)) * rise * share
            val p = V(x, y * rise, z)
            glow(p, .057 + a * .054, 0xffbe56, a * .401)
            if (a > .095) ellipsoid(p, .0067 * a, .0067 * a, .0067 * a, pearl)
        }
    }

    private fun Stage.pagoda() {
        box(V(.0, -.023, .0), .698, .052, .652, stone)
        box(V(.0, .009, .0), .727, .023, .691, cypress)
        for (i in 0..3)
            box(V(.0, -.017 - .023 * i, .366 + .046 * i), .247 + .009 * i, .03, .054, stone)
        var floor = .02
        for (j in 0..2) {
            val scale = 1.0 - .117 * j
            group(V(.0, floor, .0), scale = scale) { storey(j) }
            floor += .438 * scale
        }
        // Bronze finial with nine rings and a flame-shaped jewel.
        cylinder(V(.0, floor + .043, .0), .073, .056, slate)
        cylinder(V(.0, floor + .079, .0), .046, .027, brass)
        cylinder(V(.0, floor + .226, .0), .008, .344, gilt)
        for (i in 0..8)
            cylinder(V(.0, floor + .112 + .024 * i, .0), .041 - .0025 * i, .009,
                if (i % 3 == 0) gilt else brass)
        ellipsoid(V(.0, floor + .342, .0), .026, .034, .026, gilt)
        ellipsoid(V(.0, floor + .399, .0), .009, .027, .009, pearl)
    }

    private fun Stage.storey(level: Int) {
        val lantern = M(nc(0xffdc93,0xffbb65), .05, .39,
            emission = nf(.443,.935), shadow = false)
        box(V(.0, .014, .0), .637, .031, .637, cypress)
        box(V(.0, .039, .0), .657, .009, .657, red)
        box(V(.0, .152, .0), .389, .211, .389, lantern)
        box(V(.0, .241, .0), .499, .027, .499, cypress)
        box(V(.0, .267, .0), .569, .018, .569, red)
        box(V(.0, .286, .0), .588, .02, .588, cypress)
        box(V(.0, .316, .0), .533, .061, .533, slate)
        for (face in 0..3) group(zero, yaw = face * PI / 2) {
            if (face <= 1) {
                // Interior shoji and exterior balustrades sit at different depths.
                for (i in -5..5) {
                    val width = if (i % 3 == 0) .012 else .005
                    box(V(.033 * i, .143, .198), width, .191, .008, cypress)
                }
                for (y in listOf(.083, .162, .203))
                    box(V(.0, y, .199), .387, .006, .008, cypress)
                for (i in -2..2) {
                    val x = .119 * i
                    box(V(x, .154, .233), .023, .23, .024, shu)
                    box(V(x, .068, .233), .029, .024, .028, edge)
                    box(V(x, .237, .245), .054, .027, .06, red)
                    box(V(x, .263, .264), .093, .017, .074, cypress)
                    box(V(x, .277, .298), .053, .016, .035, gilt)
                }
                box(V(.0, .22, .221), .506, .016, .041, shu)
                for (i in -4..4) {
                    if (level == 0 && face == 0 && abs(i) <= 1) continue
                    val x = .075 * i
                    box(V(x, .076, .298), .012, .085, .012, shu)
                    if (i % 2 == 0)
                        box(V(x, .119, .298), .015, .009, .015, gilt)
                }
                for (sign in listOf(-1.0, 1.0)) {
                    val span = if (level == 0 && face == 0) .168 else .316
                    val center = (.312 - .5 * span) * sign
                    box(V(center, .106, .298), span, .011, .019, red)
                    box(V(center, .078, .298), span, .006, .013, shu)
                }
                if (Night.v > .001) glow(V(.0, .149, .244), .263, 0xff9d46, .33 * Night.v)
            }
            // The eave curves in two directions. Each facet terminates on
            // exactly the same hip as its neighbour, including the upturned tip.
            fun roof(s: Double, t: Double): V {
                val w = mix(.457, .066, t)
                val y = .296 + .227 * t.pow(1.82) + .088 * abs(s).pow(3) * (1.0 - t)
                return V(w * s, y, w)
            }
            fun normal(s: Double, t: Double): V {
                val across = .264 * s * abs(s) * (1.0 - t) / mix(.457, .066, t)
                val slope = .413 * t.pow(.82) - .088 * abs(s).pow(3)
                return V(-across, 1.0, slope / .391 + s * across).norm()
            }
            val n = if (face <= 1) 10 else 6
            for (i in 0 until n) {
                val u = 2.0 * i / n - 1.0
                val v = 2.0 * (i + 1) / n - 1.0
                val a = roof(u, .0)
                val b = roof(v, .0)
                val thickness = V(.0, .027, .0)
                quad(a - thickness, b - thickness, b, a, cypress)
                if (face <= 1) {
                    rod(a, b, .0081, tile)
                    rod(a - thickness, b - thickness, .0043, gilt)
                }
                for (j in 0..2) {
                    val t = j / 3.0
                    val next = (j + 1) / 3.0
                    val p = roof(u, t)
                    val q = roof(u, next)
                    curve(p, roof(v, t), roof(v, next), q, normal(u, t), normal(v, t),
                        normal(v, next), normal(u, next), slate)
                    if (face <= 1) {
                        val rise = V(.0, .002, .0)
                        rod(p + rise, q + rise, if (i == 0) .009 else .0042, tile)
                    }
                    if (i == 0) rod(p, q, .011, tile)
                }
            }
            val corner = roof(-1.0, .0)
            val tip = corner + V(-.023, .039, .023)
            rod(corner, tip, .011, tile)
            ellipsoid(tip, .009, .015, .009, gilt)
            if (face <= 2) {
                rod(corner, corner - V(.0, .065, .0), .0027, brass)
                ellipsoid(corner - V(.0, .079, .0), .014, .018, .014, gilt)
                cylinder(corner - V(.0, .094, .0), .019, .005, brass)
                ellipsoid(corner - V(.0, .103, .0), .005, .009, .005, pearl)
            }
        }
        box(V(.0, .521, .0), .141, .015, .141, tile)
    }

    private fun Stage.bridge() {
        fun beam(u: Double, side: Double, up: Double): V {
            val y = .026 + .154 * (1.0 - u * u)
            return V(u * .512, y + up, side * .115)
        }
        for (i in 0..19) {
            val a = -.95 + .10 * i
            val slope = atan(-.601 * a)
            val point = beam(a, .0, .002)
            box(point, .049 / cos(slope), .022, .281, if (i % 3 == 0) shu else cypress, roll = slope)
        }
        for (side in listOf(-1.0, 1.0)) {
            for (i in 0..8) {
                val u = .25 * i - 1.0
                val foot = beam(u, side, -.037)
                val head = beam(u, side, .144)
                box((foot + head) * .5, .019, .184, .021, shu)
                box(head, .024, .017, .024, slate)
                ellipsoid(head + V(.0, .015, .0), .012, .018, .012, gilt)
                if (i == 8) continue
                val v = u + .25
                rod(beam(u, side, .118), beam(v, side, .118), .0114, red)
                rod(beam(u, side, .058), beam(v, side, .058), .0061, shu)
                val a = beam(u, side, .005)
                val b = beam(v, side, .005)
                val low = V(.0, .036, .0)
                quad(a, b, b - low, a - low, shu)
                rod(a - low, b - low, .0069, brass)
            }
        }
    }

    private fun Stage.snowLantern() {
        val lit = M(0xffd178, .04, .37, emission = nf(.61,1.24), shadow = false)
        cylinder(V(.0, .012, .0), .105, .025, stone)
        cylinder(V(.0, .039, .0), .076, .031, stone)
        cylinder(V(.0, .096, .0), .039, .093, stone)
        box(V(.0, .159, .0), .167, .035, .167, stone)
        box(V(.0, .221, .0), .103, .103, .103, lit)
        for (i in 0..3) group(zero, yaw = i * PI / 2) {
            box(V(.055, .222, .055), .017, .093, .017, slate)
            box(V(.0, .222, .054), .007, .095, .006, edge)
            val top = V(.0, .364, .0)
            val left = V(-.126, .282, .126)
            val right = V(.126, .282, .126)
            val low = V(.0, .023, .0)
            tri(left, right, top, stone)
            quad(left - low, right - low, right, left, tile)
            rod(top, left, .0065, slate)
        }
        cylinder(V(.0, .367, .0), .029, .018, stone)
        ellipsoid(V(.0, .395, .0), .022, .032, .022, stone)
        glow(V(.0, .226, .081), .237, 0xffb144, nf(.33,.64))
    }

    private val spectrum = intArrayOf(0x8babc0, 0x8dcabe, 0xf9e5ae, 0xeac1b1, 0xb7a8ce, 0x8babc0)

    /** Mirror the bridge about the surface and intersect its sight lines
     *  with the pool. Each fragment is displaced by the same passing ripple. */
    private fun Stage.waterReflection(release: Double) {
        val amount = smooth(.681, .921, focus)
        if (amount < .003) return
        val eye = closeView(release) + V(.0, .946, .008)
        fun reflected(p: V): V {
            val t = (p.y - .021) / (eye.y + p.y - .042)
            val q = mix(p, eye, t)
            val warp = .013 * sin(time * 1.412 + 33 * q.z - 7.3 * q.x) +
                .007 * cos(time * 1.796 + 41.7 * q.z + 9.3 * q.x)
            return V(q.x + warp * 1.41, .019, q.z + warp)
        }
        fun arch(u: Double, up: Double) =
            reflected(V(-.099 + .509 * u, .241 - .154 * u * u + up, -.508 - .055 * u))
        val shadow = M(0x153947, .171, .39, .328 * amount, shadow = false)
        val rail = M(0xbb624b, .04, .473, .415 * amount, unlit = .46, shadow = false)
        val glint = M(0xffbb76, .19, .248, .489 * amount, unlit = .74, shadow = false)
        for (i in 0 until 24) {
            val a = i / 12.0 - 1.0
            val b = (i + 1) / 12.0 - 1.0
            quad(arch(a, -.135), arch(b, -.135), arch(b, .0), arch(a, .0), shadow)
            if (i % 6 != 2)
                quad(arch(a, .099), arch(b, .099), arch(b, .125), arch(a, .125), rail)
            if (i % 3 == 0) {
                val p = arch(a, .0)
                val q = arch(a, .132)
                val w = V(.012, .0, .0)
                quad(p - w, p + w, q + w, q - w, rail)
                val cap = arch(a, .154)
                tri(cap - w, cap + w, cap + V(.0, .0, .024), glint)
            }
        }
        for (side in listOf(-.763, .695)) {
            val light = reflected(V(side, .362, -.54))
            for (j in 0..8) {
                val r = (.013 + .066 * noise(1941 + j)) * (.84 + .16 * sin(time + j * 4))
                val q = light + V(.029 * sin(j * 5.9 + time), .0, .024 * (j - 4))
                tri(q - V(r, .0, .0), q + V(r, .0, .0), q + V(.0, .0, .013), glint)
            }
            glow(light + V(.0, .019, .0), .184, 0xffab58, amount * nf(.158,.29))
        }
    }

    private fun Stage.record(lid: Double, release: Double) {
        val center = V(.0, .0, .062)
        val lake = nc(0x2a6e75,0x11354e)
        val refraction = nc(0x679e94,0x40697d)
        val angle = -.576 * phase
        group(center) {
            cylinder(V(.0, -.01, .0), 1.245, .029, M(0x8babb5, .74, .18))
            cylinder(V(.0, .006, .0), 1.188, .012, M(lake, .42, .18))
            ring(V(.0, .006, .0), 1.253, .009, smoked)
            ring(V(.0, .013, .0), 1.237, .005, gleam)
            for (j in 0..71) {
                val a = TAU * j / 72.0
                val b = TAU * (j + 1) / 72.0
                val x = 2.499 + 2.497 * sin(3 * a + .175 * sin(angle * 2))
                val c = blend(spectrum[x.toInt()], spectrum[x.toInt() + 1], x % 1)
                fun p(r: Double, theta: Double) = V(r * sin(theta), .015, r * cos(theta))
                quad(p(1.236, a), p(1.236, b), p(1.079, b), p(1.079, a),
                    M(c, .57, .235, emission = .092, shadow = false))
                val wash = .32 + .24 * sin(2.0 * a + .21 * sin(time * .71))
                quad(p(1.078, a), p(1.078, b), p(.724, b), p(.724, a),
                    M(blend(lake, refraction, wash), .41, .19, shadow = false))
            }
            for (i in 0..7)
                ring(V(.0, .017, .0), 1.092 + .0178 * i, .0018, if (i == 7) gilt else gleam)
            ring(V(.0, .016, .0), .721, .002, smoked)
            ring(V(.0, .016, .0), 1.076, .0036, brass)

            // The lacquered buildings break up in the ripples. Clip each
            // streak to the inner radius of the silvered edge of the disc.
            if (lid > .19) {
                waterReflection(release)
                for (j in 0..88) {
                    val side = if (j % 3 == 0) -1.0 else 1.0
                    val d = noise(1898 + j)
                    val z = -.615 + d * 1.235
                    val x = side * (.567 + .041 * d) + (noise(2058 + j) - .5) * .563 +
                        .026 * sin(time * .78 + 39 * z)
                    val extent = min(.021 + .191 * noise(2225 + j), sqrt(1.092 - z * z) - abs(x))
                    if (extent < .008) continue
                    val hue = when {
                        side < 0 -> if (j % 2 == 0) 0xeab5ad else 0x6da7a1
                        j % 5 == 0 -> 0xffda92
                        j % 2 == 0 -> 0xdda98a
                        else -> 0x123149
                    }
                    val a = (.21 + .15 * cos(13 * z + time)) * smooth(.19, .83, lid)
                    val m = M(hue, .28, .28, a, shadow = false)
                    val p = V(x, .021, z)
                    tri(p - V(extent, .0, .0), p + V(extent, .0, -.013),
                        p + V(-.022, .0, .017 * noise(j)), m)
                }
                for (j in 0..2) {
                    val tick = (time * .264 + j / 3.0) % 1
                    val wave = M(0xc2e2d5, .37, .18, .47 * (1.0 - tick), shadow = false)
                    ring(V(-.445, .022, -.071), .018 + .24 * tick, .0032, wave)
                }
            }
            // Laser markings travel with the record. The water above it stays put.
            group(zero, yaw = angle) {
                for (i in 0..59) {
                    val a = TAU * i / 60
                    val r = 1.203
                    box(V(r * sin(a), .021, r * cos(a)), .006, .005,
                        if (i % 5 == 0) .06 else .024, if (i % 5 == 0) pearl else edge, yaw = a)
                }
                val rise = smooth(.09, .694, lid)
                cylinder(V(.0, .034, .0), .254, .036, edge)
                cylinder(V(.0, .055, .0), .226, .018, brass)
                ring(V(.0, .056, .0), .239, .009, gilt)
                cylinder(V(.0, .07, .0), .205, .021, lacquer)
                val top = .079 + .048 * rise + .065 * release
                cylinder(V(.0, (top + .07) / 2, .0), .157, top - .07, smoked)
                ring(V(.0, top, .0), .152, .016, brass)
                cylinder(V(.0, top - .002, .0), .142, .024, ink)
                ring(V(.0, top + .01, .0), .079, .007, gilt)
                for (j in 0..15) {
                    val a = TAU * j / 16
                    box(V(.119 * sin(a), top + .009, .119 * cos(a)),
                        .023, .026, .053, if (j % 4 == 0) gilt else tile, yaw = a)
                    box(V(.173 * sin(a), .083, .173 * cos(a)), .007, .007, .034, brass, yaw = a)
                }
                ellipsoid(V(.0, top + .009, .0), .059, .027, .059, M(0x82d4c2, .31, .14, emission = .26))
                glow(V(.0, top + .043, .0), .16, 0x9efaef, .12 + .24 * release)
                // The central jewel is a bearing. Only the five title leaves are controls.
            }
        }
    }

    private val kiri = M(0x684735, .04, .518, wood = .97)
    private val hinoki = M(0xb6814f, .097, .419, wood = .86)
    private val clasp = M(0xc49552, .68, .294)
    private val slipTilt = .632

    private fun Stage.leaves(unfold: Double, release: Double) {
        if (unfold < .002) return
        group(V(.0, .0, .07), yaw = bearing(release)) {
            for (i in -2..2) {
                if (!available(i)) continue
                val d = i - spin
                val side = sign(d)
                val dist = abs(d)
                val near = smooth(1.0, .0, dist)
                val pickUp = release * smooth(.5, .0, dist)
                val spread = smooth(.094 * dist, .681 + .131 * dist, unfold)
                val tuck = smooth(2.025, 2.49, dist)
                val size = spread
                if (size < .002) continue

                // Three places on the front lip, two on the banks behind it.
                // The outer cradle turns early to make room for its neighbour.
                // Both the print and the slip move on the same hinge throughout.
                val rear = smooth(1.122, 1.47, dist)
                val swing = sin(PI * (dist - 1.0).coerceIn(.0, 1.0))
                val stop = .902 + .094 * release
                val x = side * if (dist <= 1.0) {
                    stop * mix(dist, smooth(.26, .74, dist), .77)
                } else {
                    mix(stop, .855 + .066 * release, rear) + .142 * swing
                }
                val z = mix(1.541, .311, rear) - .56 * tuck
                val artWidth = .697 + .057 * rear + .116 * near + .321 * pickUp
                val w = .765 + .069 * near + .049 * rear + .012 * pickUp
                val lip = w / 3.74 + .057
                val lift = .061 + .244 * rear - 1.22*tuck
                val hinge = V(x, lift + lip * size * cos(slipTilt), z - lip * size * sin(slipTilt))
                val seat = mix(V(.307 * x, .067, .289 * z), hinge, spread)
                val sway = .008 * sin(time * .917 + d * .719) * spread
                val off = .083 * side * rear

                group(seat, scale = size) {
                    cradle(w, off, lip * cos(slipTilt) + max(.041,lift), near)
                    group(zero, pitch = -slipTilt) { nameSlip(offset(i), w, near, size > .46 && tuck < .1) }
                    group(V(off, .0, .0), pitch = mix(-.676 + sway, -.438, pickUp)) {
                        group(V(.0, .009 + artWidth * .5, .0), scale = artWidth) {
                            leaf(i, near, pickUp)
                            if(size>.46 && tuck<.1)pickFace(V(.0,.0,.036),1.0,1.0,offset(i))
                        }
                    }
                }
            }
        }
    }

    private fun Stage.cradle(w: Double, shift: Double, height: Double, active: Double) {
        val trim = if (active > .6) gilt else clasp
        val rail = w * .408
        box(V(.0, -.009, -.019), w + .026, .042, .037, kiri)
        rod(V(-rail, .0, .0), V(rail, .0, .0), .011, brass)
        for (side in listOf(-1.0, 1.0)) {
            val p = shift + side * .135
            val a = V(p, -.012, -.019)
            val b = V(p, .021 - height, -.246)
            val c = V(p, .021 - height, -.094)
            rod(a, b, .014, kiri)
            rod(b, c, .012, hinoki)
            rod(a, c, .006, brass)
            cylinder(b, .026, .013, clasp)
            box(V(p, .013, -.007), .037, .049, .029, trim)
            rod(V(p - .031, .0, .0), V(p + .031, .0, .0), .016, trim)
            val outer = rail * side
            rod(V(outer - .018, .0, .0), V(outer + .018, .0, .0), .014, trim)
        }
    }

    private fun Stage.nameSlip(song: Int, w: Double, active: Double, selectable: Boolean) {
        val h = w / 3.74
        val mount = M(blend(0x6d4937, 0x934e2f, active), .09, .416, wood = .93)
        val paper = M(0xffffff, rough = .86, wood = .09,
            art = inscription(song, 7), unlit = .96, shadow = false)
        group(V(.0, -.029 - h * .5, .0)) {
            // Thin laminated washi inside an inset hardwood ledge. The clips
            // grip only the blank edge so no glyph or seal is ever obscured.
            box(V(.0, .0, -.012), w + .012, h + .012, .012, mount)
            box(V(.0, .0, -.001), w + .006, h + .006, .005, hinoki)
            panel(V(.0, .0, .004), w, h, paper)
            box(V(.0, -.5 * h - .011, .0), w + .009, .003, .006, clasp)
            for (side in listOf(-1.0, 1.0)) {
                val x = w * .308 * side
                box(V(x, .5 * h + .015, .001), .038, .034, .016, clasp)
                box(V(x, .5 * h + .001, .012), .038, .009, .009, gilt)
                cylinder(V(x, .5 * h + .018, .013), .0062, .006, edge, pitch = PI / 2)
            }
            if(selectable)pickFace(V(.0,.0,.006),w,h,song)
        }
    }

    private fun Stage.leaf(index: Int, active: Double, spread: Double) {
        val accent = blend(0xb4dace, 0xffdaa2, active)
        val foil = M(accent, .61, .225, emission = .092 * active)
        val paper = M(0xfffae8, .09, .6, .36 + .575 * active, wood = .41, shadow = false)
        val cover = M(blend(0xf1f4ef, 0xfffcf5, active), .05, .32,
            .956 + .044 * active, art = art(index), unlit = .714)
        box(V(.0, .0, -.021), 1.0, 1.0, .036, glass)
        panel(V(.0, .0, .0), .947, .958, paper)
        panel(V(.0, .013, .009), .895, .895, cover)
        for (k in listOf(-1.0, 1.0)) {
            box(V(k * .491, .0, .001), .019, 1.0, .041, smoked)
            box(V(k * .479, .0, .022), .01, .964, .008, gleam)
            box(V(k * .455, .013, .015), .006, .913, .005, foil)
            box(V(.0, .494 * k, .0), 1.0, .011, .039, gleam)
            box(V(.0, .013 + .456 * k, .014), .915, .007, .005, foil)
            for (v in listOf(-1.0, 1.0)) {
                val x = k * .491
                val y = v * .49
                tri(V(x, y, .029), V(x - .126 * k, y, .029), V(x, y - .127 * v, .029), foil)
                box(V(x - .044 * k, y - .044 * v, .034), .022, .022, .006, pearl, roll = PI / 4)
            }
        }
        box(V(.0, -.462, .014), .53, .011, .009, foil)
        val film = M(0xcceaf4, .35, .106, .052 - .024 * spread, shadow = false)
        group(V(-.486, .0, .032), yaw = -2.10 * spread) {
            panel(V(.485, .0, .0), .97, .973, film)
            val sheen = M(0xfff8de, .28, .14, .105 - .069 * spread, shadow = false)
            quad(V(.146, .483, .004), V(.324, .483, .004),
                V(.709, -.483, .004), V(.487, -.483, .004), sheen)
            // Seen through the open film, the two left-hand slips must still
            // read as paper. Let the rim reflection recede at grazing incidence.
            val clear = smooth(.46, .817, spread)
            val rim = gleam.copy(alpha = mix(.73, .062, clear))
            box(V(.97, .0, .006), .007, .982, .007, rim)
            for (v in listOf(-.488, .488))
                box(V(.485, v, .006), .977, .007, .007, rim)
            if (spread > .09) {
                val motif = M(0xffebc2, .66, .27, spread * .79, emission = .14, shadow = false)
                // Place the foil flower between the two covers, below the
                // inscription behind it, even at the maximum opening angle.
                val c = V(.265, -.205, .009)
                val engraving = .651
                ring(c, .218 * engraving, .004, motif, pitch = PI / 2)
                ring(c, .201 * engraving, .002, motif, pitch = PI / 2)
                ring(c, .024 * engraving, .0027, motif, pitch = PI / 2)
                // The sleeve bears a gilt impression of the flowering tree.
                // A notch in each broad petal and a separate row of stamens
                // stay legible in the transparent film, even over a dark cover.
                for (k in 0..4) {
                    val a = TAU * k / 5
                    val u = V(sin(a), cos(a), .0) * engraving
                    val v = V(cos(a), -sin(a), .0) * engraving
                    val base = c + u * .034
                    val notch = c + u * .142
                    val tip = c + u * .177
                    for (s in listOf(-1.0, 1.0)) {
                        val edge = c + u * .103 + v * (.053 * s)
                        val lip = tip + v * (.029 * s)
                        quad(base, edge, lip, notch, motif)
                        val pollen = c + u * .061 + v * (.036 * s)
                        rod(c + v * (.012 * s), pollen, .0016, motif)
                        cylinder(pollen, .0058, .001, motif, pitch = PI / 2)
                    }
                    val mark = c + u * .21
                    rod(mark - v * .017, mark + v * .017, .004, motif)
                }
            }
        }
        if (active > .001)
            glow(V(.0, -.45, .063), .246, 0xffd38d, .17 * active)
    }

    private fun Stage.tray() {
        // A thin clear lip around a recessed black-green lacquer tray.
        box(V(.0, -.104, .0), 2.653, .103, 3.0, smoked)
        box(V(.0, -.106, .0), 2.615, .096, 2.968, lacquer)
        box(V(.0, -.064, .0), 2.626, .012, 2.979, brass)
        box(V(.0, -.044, .0), 2.595, .041, 2.953, lacquer)
        for (side in listOf(-1.0, 1.0)) {
            box(V(side * 1.292, -.017, .0), .038, .137, 2.99, edge)
            box(V(side * 1.32, -.015, .0), .014, .156, 2.988, glass)
            box(V(side * 1.322, .061, .0), .012, .013, 2.984, gleam)
            box(V(side * 1.271, .039, .0), .009, .014, 2.96, gilt)
            box(V(.0, -.016, side * 1.461), 2.566, .132, .043, edge)
            box(V(.0, .048, side * 1.47), 2.605, .012, .026, gleam)
            box(V(.0, .034, side * 1.434), 2.551, .009, .012, brass)
            for (x in listOf(-1.145, 1.145)) {
                box(V(x, -.024, side * 1.488), .18, .12, .022, glass)
                box(V(x, -.015, side * 1.498), .126, .067, .007, smoked)
                box(V(x, .018, side * 1.503), .124, .008, .006, gleam)
                box(V(x, -.15, side * 1.31), .236, .03, .258, ink)
            }
        }
        for (i in -2..2) {
            val x = .504 * i
            val r = if (i % 2 == 0) .054 else .047
            rod(V(x - .25, .057, -1.414), V(x + .25, .057, -1.414), r, edge)
            for (d in listOf(-1.0, 1.0)) {
                val end = x + .222 * d
                rod(V(end - .011, .057, -1.414), V(end + .011, .057, -1.414), r + .003, gilt)
            }
        }
        for (x in listOf(-1.293, 1.293))
            rod(V(x - .027, .057, -1.414), V(x + .027, .057, -1.414), .056, brass)

        // Recessed clasp and its spring, visible in silhouette against the desk.
        box(V(.0, -.032, 1.489), .53, .124, .026, lacquer)
        box(V(.0, -.037, 1.506), .476, .073, .016, brass)
        box(V(.0, -.031, 1.518), .401, .047, .01, edge)
        for (i in -8..8)
            box(V(.020 * i, -.03, 1.525), .006, .042, .006, if (i % 4 == 0) gilt else smoked)
    }

    private fun Stage.coverGlass(lid: Double,work:Int,song:Int) {
        val outer = 1.327
        box(V(.0, 1.451, -.062), 2.652, 2.918, .061, glass)
        box(V(.0, 1.462, -.055), 2.548, 2.808, .036, lacquer)
        // UV reads upright in the shelf. The front print stays on the *outside*.
        if (lid < .91) {
            val artwork = M(0xffffff, art = cover(work,song), unlit = .44, shadow = false)
            quad(V(1.28, .121, -.079), V(1.28, 2.866, -.079),
                V(-1.28, 2.866, -.079), V(-1.28, .121, -.079), artwork)
            box(V(.0, .042, -.079), 2.58, .147, .021, edge)
            for (i in 0..7)
                box(V(.0, -.017 + .017 * i, -.094), 2.579, .006, .006, smoked)
        }
        for (j in listOf(-1.0, 1.0)) {
            val x = j * outer
            box(V(x * .99, 1.45, -.027), .026, 2.91, .097, smoked)
            box(V(x, 1.454, .012), .009, 2.895, .013, gleam)
            box(V(x * .964, 1.449, -.024), .027, 2.842, .074, edge)
            box(V(x * .953, 1.453, .011), .013, 2.826, .013, gilt)
            val y = 1.46 + 1.424 * j
            box(V(.0, y, -.027), 2.625, .049, .093, smoked)
            box(V(.0, y + .018 * j, .019), 2.61, .009, .014, gleam)
            box(V(.0, y - .021 * j, .014), 2.538, .012, .01, gilt)
            for (v in listOf(.414, 2.531)) {
                box(V(x * .954, v, .017), .098, .211, .052, glass)
                box(V(x * .928, v, .042), .014, .157, .008, gleam)
                box(V(x * .969, v, .045), .021, .197, .013, smoked)
            }
        }
        if (lid < .11) return
        screenPrint()
        // The last image reflected by the inner glass is the rack itself.
        val ghost = smooth(.124, .39, lid) * smooth(.836, .422, lid)
        if (ghost > .005) {
            for (lane in -4..4) for (row in 0..4) {
                val w = .225 - row * .015
                val x = lane * (w + .027) + .075 * row - .13
                val y = 1.99 - row * .126 - .058 * lane + (lid - .36) * .71
                val tint = M(0xffd8aa, .37, .19, ghost * .36,
                    art = cover(work + lane, row), shadow = false)
                panel(V(x, y, .055 + .001 * row), w, w * .91, tint, roll = -.197)
            }
        }
        quad(V(-1.235, 2.81, .064), V(-.741, 2.81, .064), V(-1.137, .11, .064),
            V(-1.235, .11, .064), M(0xfff2cb, .65, .14, .066, shadow = false))
    }

    private fun Stage.screenPrint() {
        // Dense washes carry the dusk gradient. Gossamer flecks of metal
        // leaf show through the washi without a checkerboard in the sky.
        // Continuous: nc() reads the shared night factor.
        fun pigment(c: Int) = M(c, .043, .812, unlit = .64, wood = .235, shadow = false)
        val high = nc(0x436c78,0x112643)
        val middle = nc(0xecc686,0x475c7c)
        val low = nc(0xffe6bc,0xb0948e)
        val fleck = nc(0xffedb1,0xbacadc)
        val depth = -.025
        for (row in 0..150) {
            val h = (row + .5) / 151.0
            val hue = blend(blend(low, middle, smooth(.465, .768, h)), high, smooth(.612, 1.032, h))
            panel(V(.0, .068 + h * 2.784, depth), 2.526, .01887, pigment(hue))
        }
        for (i in 0..49) {
            val k = i % 10
            val x = (k - 4.5) * .252
            val y = 2.725 - i / 10 * .252
            val m = M(fleck, .136, .81, alpha = .01 + noise(i + 764) * .041,
                wood = .57, unlit = .84, shadow = false)
            panel(V(x, y, depth + .002), .251, .251, m)
        }
        // Gold kirikane cloud ribbons in front of the mountain.
        fun mist(x: Double, y: Double, w: Double, h: Double, z: Double, m: M) {
            panel(V(x, y, z), w, h, m)
            for (side in listOf(-.5, .5))
                cylinder(V(x + side * w, y, z), h * .5, .002, m, pitch = PI / 2)
        }
        val clouds = pigment(nc(0xf9d995,0x92868e))
        mist(-.918, 2.318, .635, .027, .002, clouds)
        mist(-.744, 2.289, .65, .032, .003, clouds)
        mist(-.881, 2.259, .726, .009, .002, clouds)
        mist(-.852, 2.337, .364, .005, .002, pearl)
        mist(-.433, 2.271, .446, .004, .002, pearl)
        mist(-.47, 2.315, .159, .01, .002, pearl)
        mist(.935, 2.394, .6, .022, .002, clouds)
        mist(1.02, 2.423, .405, .033, .003, clouds)
        mist(.978, 2.45, .526, .006, .003, pearl)
        mist(.493, 2.074, .575, .017, .002, clouds)
        mist(.619, 2.05, .527, .027, .003, clouds)
        mist(.541, 2.094, .38, .004, .002, pearl)
        mist(.839, 2.009, .707, .01, .004, clouds)
        mist(-.99, 1.984, .472, .018, .002, pearl)
        for (i in 0..77) {
            val x = 2.41 * (noise(403 + i) - .5)
            val y = 2.044 + .746 * noise(605 + i)
            val r = .0024 + .008 * noise(713 + i).pow(3)
            val col = if (i % 5 == 0) pearl else pigment(fleck)
            tri(V(x - r, y, .004), V(x + r, y + .63 * r, .004),
                V(x, y + r * 1.9, .004), col)
        }

        // Fine dry-brush strokes radiate from the crater. Slope normals fade
        // into the same blue wash at the foot, as on the reverse of a print.
        val rock = nc(0x586d81,0x35445e)
        val light = nc(0x9a9a99,0x758199)
        val frost = nc(0xffeed0,0xd1cfce)
        val ice = nc(0xc4c6c1,0x7b94ac)
        val peak = -.217
        val top = 2.044
        val foot = nc(0xc6bdab,0x7a8192)
        val samples = 94
        fun ridge(i: Int): V {
            val x = mix(-1.263, 1.263, i.toDouble() / samples)
            val d = abs(x - peak)
            val fall = if (x < peak) .716 else .621
            val rough = .006 * sin(x * 104.13) + .006 * sin(x * 42.56) + .017 * (noise(i + 901) - .5)
            val y = top - (max(.0, d - .067)).pow(.763) * fall + rough
            return V(x, y, .009)
        }
        fun slope(x: Double): V {
            val r = x - peak
            val bend = .46 * sin(r * 44.31) + .21 * sin(r * 107.7) + .14 * sin(r * 271.0)
            return V(.582 * tanh(r * 6) + bend, .178 - .193 * bend, .874).norm()
        }
        fun snow(v: V, index: Int): V {
            val u = v.x - peak
            val cap = smooth(.581, .029, abs(u))
            val valley = .14 + .047 * sin(58.6 * u) + .081 * noise(967 + index)
            val depth = (.046 + valley * cap + .092 * noise(index + 1148).pow(4)) * smooth(.608, .281, abs(u))
            return V(v.x + .77 * u * depth, v.y - depth, .013)
        }
        val front = V(.0, .0, 1.0)
        val base = V(-.386, .615, .693)
        for (i in 0 until samples) {
            val a = ridge(i)
            val b = ridge(i + 1)
            val c = V(b.x, .681, a.z)
            val d = V(a.x, .681, a.z)
            val na = slope(a.x)
            val nb = slope(b.x)
            val side = smooth(peak + .195, peak - .214, .5 * (a.x + b.x))
            val hue = blend(rock, light, side * .81)
            val pigment = M(hue, .02, .824, unlit = .467, wood = .53, shadow = false)
            curve(a, b, c, d, na, nb, base, base, pigment)
            val e = snow(a, i)
            val f = snow(b, i + 1)
            if (abs(a.x - peak) < .61) {
                val incline = smooth(-.16, .33, peak - a.x)
                val col = blend(ice, frost, .44 + .49 * incline)
                val drift = M(col, .027, .73, unlit = .693, wood = .275, shadow = false)
                curve(a + V(.0, .0, .004), b + V(.0, .0, .004), f, e,
                    mix(front, na, .224), mix(front, nb, .224), nb, na, drift)
                val r = .28 + .67 * noise(i + 1499)
                val p = mix(e, f, r) + V(.0, .0, .001)
                val run = .024 + .272 * noise(i + 1637).pow(1.52)
                val q = p + V((p.x - peak) * run * 1.45, -run, .001)
                val tip = p + V(.004 + .012 * noise(i + 1788), .004, .0)
                tri(p, q, tip, M(blend(hue, ice, .317 + .31 * noise(i + 1521)),
                    rough = .81, unlit = .741, shadow = false))
                if (i % 3 == 0) {
                    val notch = mix(e, f, .445) + V(.0, .0, .001)
                    val point = mix(notch, a, .804) + V(.0, .0, .005)
                    tri(notch, point, notch + V(.012, .0, .0),
                        M(blend(hue, ice, .67), unlit = .81, shadow = false))
                }
            }
        }
        // A low bank of pearlescent mist breaks the toe of the main slope.
        for (i in 0 until 27) {
            val a = smooth(.0, 8.0, i.toDouble()) * smooth(27.0, .0, i.toDouble())
            val m = M(foot, .053, .822, .31 * a, shadow = false)
            val width = 2.06 - .019 * i
            panel(V(-.092, 1.169 + i * .0131, .016), width, .01348, m)
        }
        for (k in 0..2) {
            val color = when (k) {
                0 -> nc(0x8ba2a1,0x505e78)
                1 -> nc(0x497378,0x2b4963)
                else -> nc(0x234c53,0x142b42)
            }
            val m = M(color, .043, .82, wood = .478, unlit = .524, shadow = false)
            fun line(i: Int): V {
                val x = mix(-1.263, 1.263, i / 50.0)
                val y = 1.143 - .253 * k + abs(x) * .249 + .099 * sin(4 * x + k * 3.3) +
                    .056 * sin(8.7 * x - k * 3.8) + .039 * noise(i + 1427 + k * 66)
                return V(x, y, .019 + .007 * k)
            }
            for (i in 0 until 50) {
                val a = line(i)
                val b = line(i + 1)
                val topN = V(.07, -.19, .94)
                curve(a, b, V(b.x, .07, a.z), V(a.x, .07, a.z),
                    topN, topN, base, base, m)
                if (k == 0 || i == 0 || (i + k) % 7 == 0) continue
                val s = .016 + noise(1766 + i * 3 + k) * (.036 * k)
                val p = a + V(.0, .0, .002)
                val tree = pigment(blend(color, 0x203747, .105))
                for (j in 0..2) {
                    val delta = (.436 - .091 * j) * s
                    val cr = (.18 + .276 * j) * s
                    tri(p + V(-delta, cr - .047, .0),
                        p + V(.0, cr + .273 * s, .0), p + V(delta, cr - .047, .0), tree)
                }
            }
        }
        mist(-.745, 1.195, .92, .013, .026, clouds)
        mist(-.57, 1.16, .842, .007, .026, clouds)
        mist(.62, 1.256, .999, .01, .024, clouds)
        mist(.327, 1.238, .64, .008, .023, clouds)
        // Distant swifts. Each leading edge folds about an elbow before
        // tapering away at the primary feathers.
        val brush = pigment(nc(0x243e48,0xd0c5ab))
        for (i in 0..4) {
            val x = -.708 + .125 * i + .03 * sin(.332 * time + i)
            val y = 2.513 + .027 * sin(time * .419 + i) - abs(i - 2) * .049 + .043 * sin(2.178 * i)
            val length = .042 + .035 * noise(1833 + i)
            val p = V(x, y, .018)
            val v = sin(time * 1.864 + i * 1.335)
            for (wing in listOf(-1.0, 1.0)) {
                val u = wing * length
                val elbow = p + V(u * .458, length * (.327 + .268 * v), .0)
                val q = p + V(u, length * (.419 + .537 * v - .08 * wing), .0)
                val back = elbow - V(.0, .143 * length, .0)
                tri(p, elbow, back, brush)
                tri(elbow, q, back, brush)
                tri(q, back, q - V(.174 * u, .134 * length, .0), brush)
                tri(p, p + V(.176 * u, -.278 * length, .0), p + V(-.103 * u, .0, .0), brush)
            }
        }
        for (v in listOf(-1.0, 1.0)) {
            box(V(v * 1.219, 1.458, .044), .004, 2.696, .005, gilt)
            box(V(.0, 1.458 + 1.348 * v, .044), 2.44, .004, .005, gilt)
            for (u in listOf(-1.0, 1.0)) {
                val x = 1.192 * v
                val y = 1.458 + 1.321 * u
                box(V(x, y, .045), .094, .004, .005, pearl)
                box(V(x, y, .045), .004, .094, .005, pearl)
                box(V(x, y, .046), .027, .027, .004, gilt, roll = PI / 4)
            }
        }
    }
}
