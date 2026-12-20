package app.mimi.player.field.scenes

import android.opengl.Matrix
import kotlin.math.*

/** A rack of cable-fed candy monitors. The lens is the datum for both the
 *  picture tube and the folding contact board that grows out of its raster. */
internal class Pixel : Study {
    private val pink = 0xff9ec7
    private val mint = 0x8ae6e0
    private val butter = 0xffedac
    private val violet = 0xbca6ff
    private val shell = intArrayOf(pink, mint, violet, butter, 0xffbdb6, 0x91dbff)
    private val night = M(0x231e3a, .22, .34)
    private val ink = M(0x241940, .06, .38)
    private val rubber = M(0x50305f, .12, .43)
    private val rim = M(0x997cb5, .53, .21)
    private val cream = M(0xfff3d9, .12, .22)
    private val silver = M(0xd9dbff, .74, .19)
    private val brass = M(0xffc57b, .6, .19)
    private val hot = M(0xf43181, .13, .23, emission = .07)
    private val frost = M(0xfffcff, .11, .22, emission = .38, shadow = false)
    private val glint = M(0xfffeff, .13, .13, .64, emission = .48, shadow = false)
    private val forward = V(.0, .0, 1.0)
    private val dial = PI * .5
    private val segments = intArrayOf(63, 6, 91, 79, 102, 109, 125, 7, 127, 111)
    private val heart = intArrayOf(54, 127, 127, 62, 28, 8)
    private val star = intArrayOf(8, 8, 28, 127, 28, 8, 8)
    private val music = intArrayOf(7, 13, 9, 9, 59, 59, 48)
    private val spectrum = intArrayOf(0x68def5, 0x9361f5, 0xff84d2, 0xffca94, 0xfdf8ce, 0x57e4cc)
    private val circle = Array(72) { i -> V(cos(i*TAU/72), sin(i*TAU/72), .0) }
    private val specks = DoubleArray(2048).also {
        val rng = java.util.Random(241196)
        for (i in it.indices) it[i] = rng.nextDouble()
    }
    private fun lamp(color: Int, amount: Double = .52) =
        M(color, .04, .26, emission = amount, unlit = .83, shadow = false)

    private fun Stage.tunedSong(): Int = if (state.pressed in 0 until count) state.pressed else offset(0)

    override fun draw(s: Stage) = with(s) {
        val zoom = smooth(.0, .95, focus)
        val approach = smooth(.02, .52, focus)
        val spread = smooth(.32, .91, focus)
        val pulse = sin(PI * open)
        val haze = blend(blend(0x7f60a0, 0x443466, zoom), 0x1c1335, Night.v)
        backdrop(nc(0x312054,0x100a27), nc(0x936cac,0x241149), .008)
        fog(haze, mix(13.4, 8.8, zoom), mix(29.0, 14.3, zoom))
        // The cabinet is lit by its fixed service lights and the neighbouring tubes.
        light(V(3.8,5.6,6.6), nc(0xfff0f8,0xd8d4ff), nf(.94,.72), nf(.51,.36))
        directGain=nf(.94,.72)
        val range = mix(12.55, 7.96, approach) + .236 * spread - .095 * pulse
        val aim = V(-.072 + zoom * .01, (if(wide).0 else -.287) * zoom, 0.0)
        // Shift the optical centre before any geometry or hit faces are built.
        // Use the same virtual frame as hit testing.
        val fov=atan(tan(24.0*PI/180)/state.pixelZoom)*360/PI
        camera(aim + V(0.0, 0.0, range), aim, fov, mix(-.112, .092, zoom))
        if(state.pixelPanX!=.0 || state.pixelPanY!=.0){
            view.proj[8]=(-2*state.pixelPanX).toFloat()
            view.proj[9]+=(2*state.pixelPanY).toFloat()
            Matrix.multiplyMM(view.vp,0,view.proj,0,view.view,0)
        }

        well(zoom)
        val page = floor(lane + .5).toInt()
        val slide = lane - page
        // Wide screens follow one continuous bank. Portrait folds the channels over three rails.
        // The join between successive tiers is always outside the frustum.
        for (n in 9 downTo 0) {
            for (side in -1..1 step 2) {
                if (n == 0 && side == 1) continue
                val index = side * n
                val delta = index - slide
                val dist = abs(delta)
                if (dist > 9.0 || !hasWork(index)) continue
                val g = ((page + index) % games + games) % games
                val selected = n == 0
                val weight = smooth(1.22, .0, dist)
                val column = delta + state.pixelRowOffset
                val axis = column - floor((column + 1.5) / 3.0) * 3.0
                val x = if(wide)delta * (3.08+dist*.08) else axis * (2.41 + dist * .176) + .21 * sin(1.63 * delta)
                val y = if(wide).44*sin(delta*1.42) else delta * (1.005 + .02 * dist) + .09 * sin(delta * 2.24)
                val z = -.918 * dist - 1.73 * smooth(.0, 1.3, dist)
                val fly = if (selected) zoom else .0
                val retire = if (selected) .0 else zoom
                val pos = V(x * (1.0 + .15 * retire), y * (1.0 + .18 * retire),
                    z - 1.65 * retire + .048 * sin(time * .99 + g))
                val yaw = if(wide) -.11*fly-.45*tanh(delta*.52) else -.27 - axis * .32 + .074 * sin(delta * 3.4) + .081 * fly
                val pitch = mix(.171 - .15 * sin(delta * 1.73), .104, fly)
                val roll = .044 * sin(delta * 2.44) - .038 + .015 * cos(time * .78 + g)
                val mod = sin(PI * (open - .06 * dist).coerceIn(.0, 1.0))
                val tone = blend(shell[(g * 5 + 1) % shell.size], pink, weight)
                val coverId = if (selected) cover(g, tunedSong()) else cover(g, 0)
                group(pos, yaw, pitch, roll) {
                    if (focus < PixelMotion.NEAR) {
                        // Use the actual tube fascia and the full title plate.
                        val tubeScale=if(selected)1.0-.09*smooth(.411,.818,focus) else 1.0
                        group(if(selected && wide)V(-1.515*spread,.23*spread,-.11*spread) else if(selected)V(.0,spread*1.296,-.092*spread) else V(.0,.0,.0),
                            pitch=if(selected)-.079*smooth(.489,1.0,focus) else .0,scale=tubeScale){
                            pickFace(V(.0,.0,.0),2.55,2.15,g,true)
                        }
                        group(V(.0,-1.16,.39),pitch=-.1){
                            box(V(.0,.0,-.031),2.24,.53,.062,rubber)
                            panel(V(.0,.0,.002),2.17,.471,M(0xffe4f8,unlit=.95))
                            panel(V(.0,.0,.006),2.14,.454,M(0xffffff,art=workLabel(g),unlit=1.0,shadow=false))
                            pickFace(V(.0,.0,.01),2.24,.53,g,true)
                        }
                    }
                    if (selected) {
                        console(coverId, tone, spread, weight, pulse)
                    } else {
                        cableRack(g, tone, weight, mod, retire)
                        tube(coverId, tone, weight, mod, false, retire)
                    }
                }
            }
        }
        motes(zoom)
    }

    /** Square tubing and stepped bus bars in the service shaft behind the tubes. */
    private fun Stage.well(zoom: Double) {
        val conduit = M(nc(0x725495,0x291e54), .29, .31)
        val back = M(nc(0x432b63,0x130d29), .1, .72)
        for (side in -1..1 step 2) {
            for (i in 0..3) {
                val x = side * (1.1 + i * 1.68) + .16 * sin(lane * .32 + i)
                val z = -12.5 + i * 1.25 - 2.4 * zoom
                val hue = if ((side + i) % 2 == 0) mint else pink
                box(V(x, .0, z), 1.12, 32.0, .46, back)
                cylinder(V(x + .51, .0, z + .19), .095, 31.0, conduit)
                box(V(x - .49, .0, z + .26), .044, 32.0, .07, lamp(hue, nf(.31,.54)))
                for (j in -4..4) {
                    val y = 2.99 * j + .36 * i - .45 * sin(lane * .24)
                    box(V(x, y, z + .31), 1.29, .17, .23, conduit)
                    box(V(x + .44, y + .16, z + .33), .096, .117, .087, lamp(hue))
                }
            }
        }
    }

    private fun Stage.cableRack(g: Int, tone: Int, weight: Double, pulse: Double, retire: Double) {
        val led = blend(tone, 0xfffcf6, pulse * .74)
        val y = if ((g and 1) == 0) 1.0 else -1.0
        val wire = M(blend(0x47305c, tone, .48), .23, .31, shadow = false)
        box(V(.0, .0, -1.05), 1.25, 1.32, .53, rubber)
        cylinder(V(.0, .0, -1.99), .235, 1.62, rim, pitch = dial)
        for (i in -1..1 step 2) {
            val a = V(i * .78, .68 * y, -.84)
            val b = V(i * .76, 1.87 * y, -1.02)
            val c = V(i * 1.19, 1.84 * y, -1.91)
            val d = V(i * .11, .04 * y, -2.27)
            if (weight < .94) conduit(a, b, c, d, .037 * (1.0 - weight), wire, 12)
            box(V(.685 * i, .0, -.98), .078, 1.56, .12, lamp(tone, .26))
        }
        if (retire < .77 || pulse > .01) {
            glow(V(.0, .96 * y, -.76), 1.75, led,
                (.22 + .21 * weight) * (1.0 - retire) + .41 * pulse)
        }
    }

    private fun cubic(a: V, b: V, c: V, d: V, t: Double): V {
        val s = 1.0 - t
        return a * (s*s*s) + b * (3.0*s*s*t) + c * (3.0*s*t*t) + d * (t*t*t)
    }

    private fun Stage.conduit(a: V, b: V, c: V, d: V, r: Double, m: M, steps: Int) {
        var p = a
        for (i in 1..steps) {
            val q = cubic(a, b, c, d, i.toDouble() / steps)
            rod(p, q, r, m)
            p = q
        }
    }

    private fun Stage.motes(zoom: Double) {
        for (i in 0..89) {
            val k = i * 5
            val x = (specks[k] - .5) * 9.8 + .125 * sin(time * .52 + i)
            val y = (specks[k + 1] * 17.0 + time * (.052 + .14 * specks[k + 2])) % 17.0 - 8.5
            val away = max(smooth(1.36, 1.66, abs(x)), smooth(2.39, 2.77, abs(y)))
            if (away < .01) continue
            val p = V(x, y, -6.0 * specks[k + 3] - zoom * .78)
            val col = shell[i % shell.size]
            val twinkle = .5 + .5 * cos(2.17 * time + 29.0 * specks[k + 4])
            val r = (.018 + specks[k + 4] * .058) * (.65 + twinkle * .42) * away
            val m = lamp(blend(col, 0xffffff, twinkle * .45), .58)
            if (i % 4 == 1) {
                panel(p, r * 3.0, r * .44, m)
                panel(p, r * .44, r * 3.0, m)
                glow(p, r * 5.0, col, .25 * twinkle)
            } else {
                box(p, r, r, r, m, yaw = time * .35 + i, roll = time * .47)
            }
        }
    }

    // Rounded front profile in counter-clockwise order. Adjacent rings may
    // change both corner radius and section, including the return of a lip.
    private val arcs = Array(5) { step ->
        Array((step + 1) * 4) { i ->
            val a = (i / (step + 1) + (i % (step + 1)).toDouble() / max(1, step)) * (PI / 2.0)
            V(cos(a), sin(a), .0)
        }
    }
    private fun contour(p: V, w: Double, h: Double, r: Double, step: Int): Array<V> =
        Array((step + 1) * 4) { i ->
            val q = i / (step + 1)
            val x = if (q == 0 || q == 3) w * .5 - r else r - w * .5
            val y = if (q <= 1) h * .5 - r else r - h * .5
            V(p.x + x, p.y + y, p.z) + arcs[step][i] * r
        }

    private fun Stage.band(base: Array<V>, top: Array<V>, m: M,
                           startAngle: Double, endAngle: Double) {
        val radial = arcs[base.size / 4 - 1]
        val cs = cos(startAngle)
        val ce = cos(endAngle)
        val z0 = forward * sin(startAngle)
        val z1 = forward * sin(endAngle)
        var j = base.lastIndex
        var n0 = radial[j] * cs + z0
        var n1 = radial[j] * ce + z1
        for (i in base.indices) {
            val b = radial[i] * cs + z0
            val t = radial[i] * ce + z1
            curve(base[j], base[i], top[i], top[j], n0, b, t, n1, m)
            n0 = b
            n1 = t
            j = i
        }
    }

    private fun Stage.bevel(p: V, w: Double, h: Double, r: Double, inset: Double, rise: Double,
                            m: M, step: Int = 2) {
        val slices = if (step >= 3) 3 else 1
        var base = contour(p, w, h, r, step)
        var from = if (rise > .0) .045 else 2.16
        for (s in 1..slices) {
            val angle = dial * s / slices
            val trim = inset * (1.0 - cos(angle))
            val to = if (rise > .0) angle else PI - angle
            val next = contour(p + V(.0, .0, rise * sin(angle)),
                w - 2 * trim, h - 2 * trim, max(.01, r - trim), step)
            band(base, next, m, from, to)
            base = next
            from = to
        }
    }

    /** p is on the *front* face. The tube end caps are tangent to the three straight runs. */
    private fun Stage.mould(p: V, w: Double, h: Double, depth: Double, r: Double, m: M) {
        val c = p - V(.0, .0, depth * .5)
        box(c, w - r * 2, h, depth, m)
        for (i in -1..1 step 2) {
            box(c + V(i * (w - r) * .5, .0, .0), r, h - r * 2, depth, m)
            for (j in -1..1 step 2) {
                cylinder(c + V(i * (.5 * w - r), j * (.5 * h - r), .0), r, depth, m, pitch = dial)
            }
        }
    }

    private fun Stage.glyph(p: V, pitch: Double, rows: IntArray, m: M) {
        for (j in rows.indices) {
            val y = ((rows.size - 1) * .5 - j) * pitch
            var i = 0
            while (i < 7) {
                if (rows[j] and (64 shr i) == 0) { i++; continue }
                val start = i++
                while (i < 7 && rows[j] and (64 shr i) != 0) i++
                val x = ((i + start - 1) * .5 - 3.0) * pitch
                panel(p + V(x, y, .0), (i - start) * pitch, pitch * .98, m)
            }
        }
    }

    /** Two seven-segment positions per drum, including the leading zero. */
    private fun Stage.clockPair(p: V, number: Int, height: Double, m: M) {
        val w = height * .48
        val stroke = .107 * height
        for (i in 0..1) {
            val digit = if (i == 0) number % 10 else (number / 10) % 10
            val a = segments[digit]
            val x = p.x + (.5 - i) * height * .756
            for (k in 0..6) {
                if (a and (1 shl k) == 0) continue
                val along = k == 0 || k == 3 || k == 6
                val dx = if (along) .0 else if (k < 3) w / 2 else -w / 2
                val dy = when (k) { 0 -> .5; 3 -> -.5; 6 -> .0; 1, 5 -> .25; else -> -.25 }
                panel(V(x + dx, p.y + dy * height, p.z),
                    if (along) w * .86 else stroke, if (along) stroke else height * .415, m)
            }
        }
    }

    private fun Stage.tube(artId: Int, tone: Int, weight: Double, pulse: Double,
                           main: Boolean, retreat: Double) {
        val pastel = blend(tone, 0xfff3e6, .197)
        val plastic = M(pastel, .095, .244, emission = .031 + .063 * pulse)
        val deep = M(blend(tone, 0x482975, .54), .19, .27)
        val back = M(blend(tone, 0x675278, .46), .14, .32)
        val lit = blend(tone, 0xfff8f3, .23 + .62 * pulse)
        val glass = V(-.207, .0, .0)
        // Tapered bell, seam, forward fascia and two lips around the phosphor.
        mould(V(.0, .0, -.275), 2.49, 2.066, .63, .237, back)
        mould(V(.0, .0, -.228), 2.536, 2.13, .075, .224, deep)
        mould(V(.0, .0, -.074), 2.61, 2.212, .168, .209, plastic)
        bevel(V(.0, .0, -.074), 2.61, 2.212, .209, .053, .048, plastic, if (main) 4 else 2)
        mould(V(.0, .0, -.026), 2.506, 2.108, .051, .158, plastic)
        mould(glass + V(.0, .0, -.009), 1.992, 1.992, .042, .176, deep)
        bevel(glass + V(.0, .0, -.004), 1.987, 1.987, .176, .042, .037,
            M(blend(pastel, 0xffdae6, .42), .27, .23), if (main) 4 else 1)
        bevel(glass + V(.0, .0, .032), 1.906, 1.906, .134, .064, -.026, night, if (main) 4 else 2)
        val shade = mix(.77, 1.0, weight)
        val mask = if (main) .35 * smooth(.23, .8, open) else .0
        val screen = M(blend(0x75649b, 0xffffff, shade - .48 * retreat - mask),
            .025, .26, art = artId, unlit = .95, emission = .008 + .048 * pulse, shadow = false)
        panel(glass + V(.0, .0, .004), 1.802, 1.802, screen)
        if (main) {
            faceplate(glass, pulse)
            fittings(pastel)
            if (open > .028) pressing(glass)
        } else {
            if (retreat < .76) {
                val scan = M(0x2f1944, alpha = .16, shadow = false)
                for (i in -9..9) panel(glass + V(.0, i * .091, .008), 1.768, .011, scan)
                panel(glass + V(-.72, .687, .017), .011, .26, glint, roll = -.39)
            }
            for (i in 0..5) {
                box(V(1.25, .46 - i * .119, -.568), .009, .059, .39, night)
            }
        }

        val channelColor = if (main) 0x45e3ca else blend(violet, mint, .57)
        val x = .995
        val heartbeat = .51 + .26 * sin(time * 3.52 + 1.24 * weight) + .28 * pulse +
            if (main) .45 * state.pulse else .0
        mould(V(x, .712, -.005), .356, .349, .03, .071, night)
        if (main) {
            matrixHeart(x, heartbeat)
        } else {
            val keyLight = blend(0xf82e6a, tone, .36)
            glyph(V(x, .71, .003), .032 + heartbeat * .003, heart, lamp(keyLight, .33))
            glow(V(x, .714, .05), .38, keyLight, heartbeat * (.26 - .23 * retreat))
        }
        for (i in 0..5) {
            val y = .414 - i * .061
            if (main) {
                mould(V(x, y, -.021), .28, .031, .015, .014, rubber)
                panel(V(x, y - .014, -.019), .254, .006, cream)
                panel(V(x, y + .007, -.019), .25, .009, night)
            } else {
                box(V(x, y, -.019), .284, .029, .02, deep)
            }
        }
        for (i in 0..1) {
            val y = -.242 - i * .453
            val r = if (i == 0) .181 else .15
            val col = if (i == 0) channelColor else if (main) 0xffc35e else butter
            val a = if (main) -.46 * phase + i * 1.38 + open * .86 else i * 1.1 + .37
            cylinder(V(x, y, -.017), r * 1.09, .038, deep, pitch = dial)
            cylinder(V(x, y, .032), r, .075, if (main) rubber else rim, pitch = dial)
            cylinder(V(x, y, .087), r * .814, .076, M(col, .18, .18), pitch = dial)
            box(V(x + .49 * r * sin(a), y + .49 * r * cos(a), .13),
                .018, r * .53, .009, ink, roll = -a)
            if (main) {
                ring(V(x, y, .126), .703 * r, .006, cream, pitch = dial)
                ring(V(x, y, .111), .8 * r, .009, silver, pitch = dial)
                ring(V(x, y, .064), .99 * r, .009, rim, pitch = dial)
                ellipsoid(V(x, y, .127), .66 * r, .66 * r, .013,
                    M(col, .2, .123, .29, emission = .027, shadow = false))
                for (k in -8..8) {
                    val theta = k * .304
                    val major = k % 4 == 0
                    box(V(x + .897 * r * sin(theta), y + .897 * r * cos(theta), .075),
                        if (major) .012 else .005, if (major) .022 else .014, .009,
                        if (major) cream else silver, roll = -theta)
                }
                box(V(x + .633 * r * sin(a), y + .633 * r * cos(a), .138),
                    .007, .162 * r, .006, frost, roll = -a)
            }
        }
        if (retreat < .72 || pulse > .15) {
            glow(glass + V(-.59, .54, .08), 1.36, lit, .091 * (1.0 - retreat) + .083 * pulse)
            glow(glass + V(.32, -.82, .04), .66, mint, .085 + .18 * pulse)
        }
    }

    private fun Stage.matrixHeart(x: Double, heartbeat: Double) {
        val col = blend(0xff2167, 0x35eeba, smooth(.2, .5, open))
        bevel(V(x, .712, -.005), .351, .343, .071, .018, .012, rubber, 3)
        for (i in 0..6) {
            val meter = (1.53 + 4.37 * (.5 + .5 * sin(time * 5.4 + i * .89)) +
                .98 * sin(i * 2.26 - time * 6.8)).roundToInt().coerceIn(1, 7)
            for (j in 0..6) {
                val lit = if (open >= .39) (6 - j) < meter else (j < 6 && heart[j] and (64 shr i) != 0)
                val tone = when {
                    open >= .39 && (6 - j) == meter - 1 -> 0xfec977
                    open < .39 && i == 1 && j == 1 -> 0xff9dba
                    else -> col
                }
                panel(V(x + (i - 3) * .0357, .713 + (3 - j) * .0357, .002), .0298, .0298,
                    if (lit) lamp(tone, .123 + .21 * heartbeat) else M(0x382444, unlit = .45))
            }
        }
        panel(V(x, .769, .005), .287, .139, M(0xbadfff, .06, .1, .071, shadow = false))
        glow(V(x, .713, .042), .349, col, .14 + heartbeat * .24)
    }

    private fun spectral(h: Double): Int {
        val k = (h - floor(h)) * spectrum.size
        val i = k.toInt().coerceIn(0, spectrum.lastIndex)
        return blend(spectrum[i], spectrum[(i + 1) % spectrum.size], k - i)
    }

    /** The screen is the closed face of a top-loading deck. Two travelling
     *  forks lift the clear pressing. The cover stays put under its data band. */
    private fun Stage.pressing(glass: V) {
        val travel = smooth(.052, .872, open) + .053 * sin(smooth(.66, 1.0, open) * PI)
        val tilt = smooth(.22, .89, open)
        val centre = glass + V(.117 * tilt, .036 * tilt, mix(-.184, .674, travel))
        val yaw = -.257 * tilt
        val pitch = -.21 * tilt
        val east = V(cos(yaw), .0, -sin(yaw))
        val north = V(sin(yaw) * sin(pitch), cos(pitch), cos(yaw) * sin(pitch))
        val normal = east cross north
        val spinAngle = time * .94 + phase * .38 + tilt * 1.09
        val ice = M(0x7ebacf, .4, .145, .346, emission = .053, shadow = false)
        for (s in -1..1 step 2) {
            val socket = glass + V(.574*s, -.777, -.078 + .131 * travel)
            val tip = centre + east * (.489*s) - north * .687 - normal * .053
            val mid = mix(socket, tip, .52) + V(.117*s, -.099 * travel, .0)
            rod(socket, mid, .043, rubber)
            rod(socket, mix(socket, mid, .74), .035, silver)
            rod(mid, tip, .037, brass)
            ellipsoid(mid, .044, .044, .044, rim)
            cylinder(socket, .071, .076, rubber, pitch = dial)
            cylinder(socket + V(.0, .0, .048), .042, .026, silver, pitch = dial)
        }
        group(centre, yaw, pitch) {
            for (s in -1..1 step 2) {
                val grip = V(.489*s, -.687, -.012)
                group(grip, roll = .617 * s) {
                    mould(V(.0, -.005, .027), .213, .079, .105, .029, night)
                    mould(V(.0, -.016, .038), .175, .049, .077, .019, silver)
                    panel(V(.0, -.014, .04), .081, .013, lamp(mint, .14))
                }
            }
            ring(V(.0, .0, -.026), .837, .022, silver, pitch = dial)
            ring(V(.0, .0, -.005), .854, .014, ice, pitch = dial)
            ring(V(.0, .0, .005), .814, .009, frost, pitch = dial)
            val azimuth = .721 + .237 * sin(time * .7) + phase * .12
            for (j in circle.indices) {
                val k = (j + 1) % circle.size
                val a = circle[j]
                val b = circle[k]
                val angle = j * TAU / circle.size - azimuth
                val flash = abs(cos(angle)).pow(7.0)
                val silk = abs(sin(angle * 2.0)).pow(19.0)
                val clear = M(blend(0x9ec4fd, 0xffbedd, flash), .22, .11,
                    .16 + flash * .142 + silk * .065, emission = .036, shadow = false)
                val tone = angle / PI + sin(angle * 2.0) * .139
                val inner = M(spectral(tone), .39, .17, .42 + .29 * flash,
                    emission = .087 + .13 * silk, shadow = false)
                val outer = M(spectral(tone + .11), .54, .128, .63 + .23 * flash,
                    emission = .056 + .22 * flash, shadow = false)
                val bevel = M(spectral(tone + .227), .23, .128, .76, emission = .11, shadow = false)
                quad(a * .202, a * .63, b * .63, b * .202, clear)
                quad(a * .63, a * .708, b * .708, b * .63, inner)
                quad(a * .708, a * .813, b * .813, b * .708, outer)
                quad(a * .816, a * .838, b * .838, b * .816, bevel)
            }
            for (j in 0..4) ring(V(.0, .0, .004), .625 + .045 * j, .00235, glint, pitch = dial)
            ring(V(.0, .0, .003), .242, .006, ice, pitch = dial)
            ring(V(.0, .0, .0), .199, .015, brass, pitch = dial)
            cylinder(V(.0, .0, -.014), .196, .068, rubber, pitch = dial)
            cylinder(V(.0, .0, .031), .169, .044, silver, pitch = dial)
            ring(V(.0, .0, .058), .146, .013, hot, pitch = dial)
            cylinder(V(.0, .0, .054), .143, .022, ink, pitch = dial)
            glyph(V(.0, .0, .075), .027, heart, lamp(0xff357e, .29))
            ellipsoid(V(.0, .0, .069), .137, .137, .038,
                M(0xff8fb9, .26, .096, .218, shadow = false))
            group(V(.0, .0, .011), roll = spinAngle) {
                for (i in 0..7) {
                    val theta = i * TAU / 8.0
                    val radial = V(cos(theta), sin(theta), .0)
                    box(radial * .224, .022, .009, .009, cream, roll = theta)
                    if (i % 2 == 0) {
                        for (n in 0..4) {
                            val phi = theta + .018 * n
                            box(V(cos(phi), sin(phi), .0) * .767,
                                if (n % 3 == 0) .067 else .043, .005, .0025, night, roll = phi)
                        }
                    } else {
                        group(radial * .759, roll = theta - dial) {
                            glyph(V(.0, .0, .0), .013, if (i % 4 == 1) star else music, frost)
                        }
                    }
                }
            }
            for (s in -1..1 step 2) {
                val p = V(cos(azimuth) * .79 * s, sin(azimuth) * .79 * s, .035)
                glow(p, .42, if (s == 1) mint else pink, .43 * tilt)
            }
        }
    }

    private fun Stage.faceplate(center: V, pulse: Double) {
        // A shallow doubly-curved cover, keeping the phosphor print below it sharp.
        val glaze = M(0xa7eaff, .13, .127, .063, shadow = false)
        fun surface(x: Double, y: Double): V {
            val bulge = (1.0 - x*x) * (1.0 - y*y)
            return center + V(.893 * x, .893 * y, .014 + .048 * bulge)
        }
        val mesh = Array(9) { j -> Array(9) { i -> surface(i * .25 - 1.0, j * .25 - 1.0) } }
        val faceNormals = Array(9) { j -> Array(9) { i ->
            val x = i * .25 - 1.0
            val y = j * .25 - 1.0
            V(.109 * x * (1.0-y*y), .109 * y * (1.0-x*x), 1.0).norm()
        } }
        for (j in 0..7) for (i in 0..7) {
            curve(mesh[j][i], mesh[j][i+1], mesh[j+1][i+1], mesh[j+1][i],
                faceNormals[j][i], faceNormals[j][i+1], faceNormals[j+1][i+1], faceNormals[j+1][i], glaze)
        }
        val raster = M(0x321341, alpha = .18, shadow = false)
        for (i in -39..39) panel(center + V(.0, .022 * i, .006), 1.774, .0028, raster)
        val scanY = ((time * .145) % 1.0 - .5) * -1.72
        panel(center + V(.0, scanY, .009), 1.769, .018, M(mint, alpha = .085, emission = .6, shadow = false))
        val shine = M(0xf6ffff, .12, .15, .135, emission = .21, shadow = false)
        quad(surface(-.96, .19), surface(-.96, .66), surface(-.63, .967), surface(-.23, .967), shine)
        quad(surface(-.96, .076), surface(-.96, .129), surface(-.181, .967), surface(-.13, .967), shine)
        panel(surface(-.903, .67), .015, .245, glint)
        panel(surface(-.81, .904), .138, .014, glint)
        panel(surface(.83, -.941), .107, .009, glint)
        val skip = smooth(.246, .495, abs(spin)) * smooth(.26, .72, focus)
        if (skip > .002) {
            for (i in 0..5) {
                val x = .21 * sin(i * 7.32 + phase * 21.0)
                val y = .735 * sin(i * 3.72 + phase * .311)
                panel(center + V(x, y, .017), .97 + .259 * sin(i + 1.0), .004 + .024 * skip,
                    M(if (i % 2 == 0) mint else pink, alpha = skip * .28, emission = .56, shadow = false))
            }
        }
        val rise = smooth(.085, .43, focus) * smooth(.78, .38, focus)
        if (rise > .0) {
            val line = M(0xa6ffff, alpha = .81 * rise, emission = .65, shadow = false)
            for (j in -7..7) {
                panel(center + V(.113 * j, .0, .064), .005, 1.76, line)
                panel(center + V(.0, .113 * j, .064), 1.76, .005, line)
            }
        }
        if (pulse > .01) {
            val y = mix(-.847, .846, open)
            panel(center + V(.0, y, .01), 1.772, .025, M(mint, alpha = .53 * pulse, emission = .67, shadow = false))
            glow(center + V(.0, y, .08), 1.32, mint, .213 * pulse)
        }
    }

    private fun Stage.fittings(tone: Int) {
        val bright = M(blend(tone, 0xffffff, .41), .26, .18)
        for (i in -1..1 step 2) {
            for (j in -1..1 step 2) {
                val pt = V(if (i < 0) -1.176 else 1.157, .951 * j, -.016)
                cylinder(pt, .036, .026, rim, pitch = dial)
                panel(pt + V(.0, .0, .015), .043, .009, night, roll = j * 1.09)
                panel(pt + V(.0, .0, .015), .009, .043, night, roll = j * 1.09)
            }
            for (j in 0..9) {
                val y = .684 - j * .142
                box(V(1.249 * i, y, -.58), .012, .07, .38, rubber)
                box(V(1.256 * i, y + .035, -.58), .009, .014, .384, bright)
            }
            box(V(1.273 * i, .0, -.256), .015, 1.725, .023, lamp(mint))
        }
        for (j in -6..6) {
            box(V(.108 * j, 1.036, -.564), .051, .014, .412, rubber)
        }
        box(V(.0, 1.103, -.169), 1.866, .012, .024, bright)
        for (i in -1..1 step 2) {
            val x = .88 * i
            cylinder(V(x, 1.06, -.535), .14, .092, rubber)
            cylinder(V(x, 1.125, -.535), .109, .063, silver)
            cylinder(V(x, 1.193, -.535), .087, .1, if (i < 0) hot else M(mint, .24, .24))
            for (j in 0..2) ring(V(x, 1.177 + .041 * j, -.535), .088, .008, cream)
        }
    }

    private fun Stage.console(id: Int, tone: Int, spread: Double, weight: Double, pulse: Double) {
        val lift = smooth(.208, .59, focus)
        val hinge = smooth(.489, 1.0, focus)
        val reach = smooth(.411, .818, focus)
        val station = if(wide)V(-1.515 * spread, .23*spread, -.11*spread) else V(.0, spread * 1.296, -.092 * spread)
        val tubeScale = 1.0 - .09 * reach
        group(station, pitch = -.079 * hinge, scale = tubeScale) {
            cableRack(game, tone, weight, pulse, spread)
            tube(id, tone, weight, pulse, true, .0)
            lightguides(spread, pulse)
            if (reach > .0) readout(reach)
        }
        if (lift <= .0) return

        // The contact board crosses the convex lens on its normal before
        // rotating. The stops and pins are attached to the two moving parts.
        val scale = mix(.666, 1.0, reach)
        val edge = if(wide)V(1.515*spread,1.01*scale,.08) else V(-.207 * (1.0 - reach), mix(1.151 * scale, -.19, spread),
            -.24 + .49 * lift - .142 * hinge)
        val angle = (if(wide)-.355 else -.59) * hinge - .027 * pulse
        if (spread > .09) {
            for (side in -1..1 step 2) {
                val a = if(wide)station+V(.93,.54*side,-.52) else station + V(.915 * side, -(.973 + .481 * reach) * tubeScale, -.174)
                val b = if(wide)edge+V(-.94,-1.151+.54*side,-.42) else edge + V(.915 * side * scale, -.063, -.104)
                rod(a, b, .066, silver)
                rod(a, mix(a, b, .52), .081, rubber)
                rod(mix(a, b, .76), b, .083, brass)
            }
        }
        group(edge, pitch = angle, scale = scale) {
            group(V(.0, -1.151, .0)) {
                keybed()
                KeyCarousel.draw(this)
            }
        }
    }

    /** The same contact drives the picture tube and its folding vacuum-fluorescent strip.
     *  Both remain readable while the pressing sits on the two forks in front of the tube. */
    private fun Stage.readout(reach: Double) {
        val song = tunedSong()
        val held = state.pressed in 0 until count
        val color = if (held) 0xffb078 else 0x56f1dd
        group(V(.0, mix(-.762, -1.286, reach), mix(-.231, -.057, reach))) {
            mould(V(.0, .0, -.049), 2.504, .489, .36, .106, rubber)
            mould(V(.0, .0, -.017), 2.488, .472, .054, .094, M(0xe578a5, .15, .23))
            bevel(V(.0, .0, -.017), 2.484, .471, .094, .023, .023, M(0xffb1cd, .16, .22), 3)
            mould(V(.0, .0, .006), 2.439, .428, .027, .071, night)
            val lcd = M(0xe6f0fc, rough = .31, emission = .011, art = inscription(song, 1),
                unlit = .991, shadow = false)
            panel(V(-.249, .0, .011), 1.816, .378, lcd)
            bevel(V(-.249, .0, .024), 1.843, .404, .043, .017, -.014, rubber, 3)
            box(V(.709, .0, .01), .013, .32, .011, rim)
            // The legend carries the track number. The neighbouring drum shows
            // the duration from the same library entry, even during a hold.
            val ms = lib.games[game].tracks[song].ms.coerceAtLeast(0L)
            val seconds = (ms / 1000L + if(ms % 1000L >= 500L) 1 else 0).coerceAtMost(359999).toInt()
            val digits = lamp(color, .125 + .32 * state.pulse)
            mould(V(.951, .0, .012), .427, .209, .012, .047, M(0x0d142c, .07, .26))
            if(seconds < 3600) {
                clockPair(V(.843, .0, .016), seconds / 60, .127, digits)
                clockPair(V(1.058, .0, .016), seconds % 60, .127, digits)
                for (i in -1..1 step 2) panel(V(.951, .026 * i, .016), .014, .015, digits)
            } else {
                clockPair(V(.818, .0, .016), seconds / 3600, .084, digits)
                clockPair(V(.951, .0, .016), seconds / 60 % 60, .084, digits)
                clockPair(V(1.084, .0, .016), seconds % 60, .084, digits)
                for (i in -1..1 step 2) for(j in -1..1 step 2)
                    panel(V(.951 + .066*j, .017*i, .016), .009, .011, digits)
            }
            panel(V(.949, -.122, .016), .291, .008, lamp(color, .16))
            val glass = M(0x8dc6ff, .04, .109, .062, shadow = false)
            panel(V(-.013, .108, .022), 2.327, .113, glass)
            glow(V(.952, .0, .056), .333, color, .071 + .124 * state.pulse)
        }
    }

    private fun Stage.lightguides(spread: Double, pulse: Double) {
        // Each optical loop returns to a jack behind the cabinet. Sweeping
        // a single jacket keeps the surface continuous around the bends.
        for (i in -1..1 step 2) {
            val a = V(.88 * i, 1.205, -.535)
            val h = (if (i > 0) -.192 else -.029) * spread - .06 * i + .033 * cos(time * .67 + i)
            val b = V(.865 * i, 1.876 + h, -.478)
            val c = V(1.412 * i, 1.848 + h, -.437)
            val top = V(1.502 * i, 1.41 + h * .53, -.717)
            val e = V(1.409 * i, .674, -1.373)
            val end = V(.68 * i, .563, -1.176)
            fun path(t: Double) = if (t < .5) cubic(a, b, c, top, t * 2.0)
                else cubic(top, top * 2.0 - c, e, end, t * 2.0 - 1.0)
            val tint = if (i < 0) 0xff4989 else 0x37ded2
            val fibre = M(tint, .18, .193, emission = .128, shadow = false)
            val sheath = M(blend(tint, 0xffffff, .26), .24, .12, .38, shadow = false)
            val collar = M(0x89639a, .48, .226)
            val steps = 30
            var p = a
            var right = V(1.0, .0, .0)
            var lastNormal = Array(10) { right }
            var lastRing = Array(10) { p }
            for (k in 0..steps) {
                val t = k.toDouble() / steps
                val q = path(t)
                val tangent = (path(t + .0001) - path(t - .0001)).norm()
                val up = (tangent cross right).norm()
                right = (up cross tangent).norm()
                val normal = Array(10) { j ->
                    right * cos(TAU * j / 10) + up * sin(TAU * j / 10)
                }
                val surface = Array(10) { j -> q + normal[j] * .079 }
                if (k != 0) {
                    val dir = (q - p).norm()
                    rod(p - dir * .006, q + dir * .006, .054, fibre)
                    for (j in 0..9) {
                        val l = (j + 1) % 10
                        curve(lastRing[j], lastRing[l], surface[l], surface[j],
                            lastNormal[j], lastNormal[l], normal[l], normal[j], sheath)
                    }
                    rod(lastRing[8], surface[8], .0035, cream)
                }
                if (k == 3 || k == 14 || k == 22) {
                    rod(q - tangent * .026, q + tangent * .026, .086, collar)
                    rod(q - tangent * .014, q + tangent * .014, .088, silver)
                }
                p = q
                lastNormal = normal
                lastRing = surface
            }
            val travel = when {
                pulse > .012 -> open
                state.pulse > .012 -> 1.0 - state.pulse
                else -> (time * .175 + .31 * i + 1.0) % 1.0
            }
            val ball = path(travel)
            rod(path(travel - .012), path(travel + .012), .079, lamp(blend(tint, 0xffffff, .46), .22))
            glow(ball, .422, tint, .284 + .43 * max(pulse, state.pulse))
        }
    }

    /** Full-width cartridge aperture. The rolling keys own all geometry above the
     *  .028 contact plane within ±1.17 x ±1.02. Only the side bearings protrude. */
    private fun Stage.keybed() {
        val plastic = M(0xec7ea6, .112, .234, emission = .043)
        val bottom = M(0x9567b7, .27, .221)
        mould(V(.0, .0, -.186), 2.546, 2.226, .119, .201, bottom)
        mould(V(.0, .0, -.158), 2.621, 2.267, .044, .188, night)
        mould(V(.0, .0, -.058), 2.648, 2.302, .115, .176, plastic)
        bevel(V(.0, .0, -.058), 2.648, 2.302, .176, .046, .064, plastic, 4)
        mould(V(.0, .0, .006), 2.558, 2.212, .065, .131, plastic)
        mould(V(.0, .0, .014), 2.408, 2.12, .016, .099, rubber)
        bevel(V(.0, .0, .013), 2.401, 2.107, .078, .022, .014, rim, 3)
        mould(V(.0, .0, .028), 2.356, 2.062, .019, .048, M(0x241e40, .32, .27))
        for (i in -1..1 step 2) {
            val x = .918 * i
            cylinder(V(x, 1.134, -.094), .08, .367, silver, roll = dial)
            cylinder(V(x, 1.134, -.094), .086, .209, rubber, roll = dial)
            cylinder(V(x, 1.134, -.094), .087, .068, brass, roll = dial)
            box(V(1.316 * i, .0, -.176), .012, 1.67, .022, lamp(if (i == 1) mint else pink))
            for (j in -1..1 step 2) {
                val centre = V(1.191 * i, 1.051 * j, .016)
                cylinder(centre, .027, .021, silver, pitch = dial)
                panel(centre + V(.0, .0, .012), .036, .009, night, roll = i * .68)
            }
            bearing(i)
        }
        mould(V(.0, -1.076, .017), 1.816, .053, .018, .023, night)
        val tick = tunedSong().toDouble() / max(1, count - 1)
        for (i in -15..15) {
            val q = (i + 15) / 30.0
            val flash = .24 + .156 * sin(i * .76 - time * 3.2 + phase)
            val col = if (q <= tick + .002) mint else if (i % 5 == 0) pink else 0x936cab
            panel(V(i * .056, -1.076, .021), .038, .028, lamp(col, flash))
        }
        for (i in -4..4) box(V(.103 * i, -1.148, -.107), .054, .012, .067, rubber)
    }

    /** A knurled thumb roller follows the actual belt travel, including fractional rows.
     *  The stationary chevrons on either side of it are recessed in the cabinet. */
    private fun Stage.bearing(side: Int) {
        val x = side * 1.238
        val led = if (side < 0) 0xff638f else 0x5fe1d7
        val rotation = state.keyScroll * .68 / .123
        mould(V(x, .0, .019), .109, .347, .034, .047, rubber)
        cylinder(V(x, .0, -.017), .12, .087, ink, roll = dial)
        for (s in -1..1 step 2) {
            cylinder(V(x + .044 * s, .0, -.017), .122, .006, rim, roll = dial)
        }
        for (j in 0..15) {
            val a = j * TAU / 16 + rotation
            val y = sin(a) * .123
            val z = cos(a) * .123 - .017
            if (z < .014) continue
            box(V(x, y, z), .079, .015, .011, if (j % 4 == 0) brass else rim, pitch = -a)
        }
        for (up in -1..1 step 2) {
            mould(V(x, up * .338, .014), .09, .232, .023, .039, night)
            for (index in 0..2) {
                val t = (.5 + .5 * cos(TAU * (state.keyScroll - up * index / 3.0)))
                val dye = blend(0x68496c, led, .61 + .32 * t)
                val y = up * (.279 + index * .057)
                for (half in -1..1 step 2) {
                    box(V(x + half * .013, y, .021), .039, .011, .006,
                        lamp(dye, .165 + state.pulse * .23), roll = -.651 * half * up)
                }
            }
        }
    }
}
