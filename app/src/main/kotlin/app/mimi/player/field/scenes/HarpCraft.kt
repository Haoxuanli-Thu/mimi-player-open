package app.mimi.player.field.scenes

import kotlin.math.*

/** The suspension eyes, scroll, string centres and tuning posts are all
 * measured from the same neck and bridge. Positive Z is the decorated face. */
internal class HarpCraft {
    private val ebon = M(0x241e31, .16, .29, wood = .32)
    private val barrel = M(0x443747, .22, .37, wood = .24)
    private val wine = M(0x472e43, .13, .41, wood = .31)
    private val black = M(0x100f1b, .16, .26)
    private val brass = M(0x987050, .71, .31, emission = .047)
    private val gold = M(0xd4ac73, .75, .25, emission = .168)
    private val nickel = M(0x63606d, .78, .29)
    private val silver = M(0xc7c8d4, .78, .24, emission = .115)
    private val pale = M(0xe1e5ec, .5, .29, emission = .157, shadow = false)
    private val pearl = M(0xece4d7, .22, .19, emission = .142, shadow = false)
    private val jade = M(0xa6bcb5, .21, .29, emission = .076)
    private val plum = M(0x2c1c3e, .32, .19)
    private val silkEdge = M(0xffedc4, .21, .29, .79, .17, shadow = false)
    private val zero = V(.0, .0, .0)
    private val out = V(.0, .0, 1.0)
    private val side = V(1.0, .0, .0)
    private val up = V(.0, 1.0, .0)
    private val axis = PI / 2
    private val left = -1.95
    private val right = 1.95
    private fun unit(x: Double) = ((x - left) / (right - left)).coerceIn(.0, 1.0)
    fun neckY(x: Double): Double {
        val t = unit(x)
        return 3.18 - 1.94 * smooth(.07, .75, t) + .54 * smooth(.706, 1.02, t) + .12 * sin(TAU * t)
    }
    fun neckZ(x: Double) = .09 + .35 * sin(PI * unit(x)) - .125 * x
    fun footY(x: Double): Double {
        val t = unit(x)
        return -1.21 + 1.85 * t + .802 * t.pow(4) - .2 * sin(PI * t)
    }
    private fun size(x: Double) = .305 - .157 * unit(x) + .065 * sin(PI * unit(x))
    private fun footZ(x: Double) = .007 + .086 * sin(PI * unit(x))
    private fun neck(x: Double) = V(x, neckY(x), neckZ(x))
    private fun back(x: Double) = V(x, footY(x) - .74 * size(x), footZ(x))
    fun pin(x: Double) = neck(x) + V(.0, -.055, .246)
    fun foot(x: Double) = V(x, footY(x), footZ(x) + .182)

    private fun cubic(a: V, b: V, c: V, d: V, t: Double): V {
        val q = 1 - t
        return a * (q * q * q) + b * (3 * q * q * t) + c * (3 * q * t * t) + d * (t * t * t)
    }

    /** Tapered elliptical sections along a space curve. The thin outer layers
     * of the profile are solid metal and the centre is a lacquered wood rib. */
    private fun Stage.carve(path: (Double) -> V, radius: (Double) -> Double, depth: (Double) -> Double,
                            steps: Int, faces: Int, base: M, rim: M, detail: Boolean) {
        val ring = Array(faces + 1) { j ->
            val a = TAU * j / faces
            V(cos(a), .0, sin(a))
        }
        var last = Array(faces + 1) { zero }
        var prev = Array(faces + 1) { zero }
        var row = Array(faces + 1) { zero }
        var normals = Array(faces + 1) { zero }
        var edgeA = zero
        var edgeB = zero
        for (i in 0..steps) {
            val t = i.toDouble() / steps
            val p = path(t)
            val direction = (path(min(1.0, t + .001)) - path(max(.0, t - .001))).norm()
            val n = V(-direction.y, direction.x, .0).norm()
            val facing = (direction cross n).norm()
            val w = radius(t)
            val h = depth(t)
            for (j in 0..faces) {
                val a = ring[j].x
                val b = ring[j].z
                row[j] = p + n * (a * w) + facing * (b * h)
                normals[j] = (n * (a / w) + facing * (b / h)).norm()
                if (j == 0 || i == 0) continue
                val m = if (j == 1 || j == faces / 2) rim else base
                curve(last[j - 1], last[j], row[j], row[j - 1],
                    prev[j - 1], prev[j], normals[j], normals[j - 1], m)
            }
            if (i == 0 || i == steps) {
                for (j in 1..faces) tri(p, row[j - 1], row[j], rim)
            }
            if (detail) {
                val a = p + n * (w * .822) + facing * (h * .587)
                val b = p - n * (w * .768) + facing * (h * .653)
                if (i > 0) {
                    rod(edgeA, a, .0078, gold)
                    rod(edgeB, b, .0088, silver)
                }
                edgeA = a
                edgeB = b
            }
            val a = last
            last = row
            row = a
            val b = prev
            prev = normals
            normals = b
        }
    }

    private inline fun Stage.filament(steps: Int, r: Double, material: M, path: (Double) -> V) {
        var a = path(.0)
        for (i in 1..steps) {
            val b = path(i.toDouble() / steps)
            rod(a, b, r, material)
            a = b
        }
    }

    private fun Stage.lacquer(major: Boolean, full: Boolean) {
        val n = if (full) 62 else if (major) 28 else 16
        val m = if (full) 16 else 8
        val head: (Double) -> V = { neck(mix(left, right, it)) }
        val chest: (Double) -> V = { back(mix(left, right, it)) }
        val stem: (Double) -> V = { t ->
            cubic(back(left) + V(-.023, -.15, .0), V(-2.31, -.45, .19),
                V(-2.57, 2.22, .395), neck(left) + V(.015, .092, .0), t)
        }
        carve(head, { .163 + .066 * cos(PI * it * 1.05).pow(2) + .046 * sin(PI * it * 2) },
            { .152 + .03 * sin(PI * it) }, n, m, ebon, silver, full)
        carve(chest, { size(mix(left, right, it)) }, { .243 - .138 * it + .043 * sin(PI * it) },
            n, m, barrel, silver, full)
        carve(stem, { .078 + .105 * (1 - it) + .065 * cos(PI * it).pow(10) },
            { .129 + .078 * (1 - it) }, n / 2, m, ebon, silver, full)
        val support: (Double) -> V = { t ->
            cubic(back(left) + V(.265, .051, -.049), V(-2.17, -.48, -.068),
                V(-1.92, 2.986, -.08), neck(-1.746), t)
        }
        carve(support, { .032 + .031 * cos(PI * it).pow(4) }, { .042 },
            if (full) 29 else 9, 6, nickel, gold, false)
        // Strings break over the narrow ivory ridge before sinking into the board.
        filament(if (full) 45 else 17, .027, pearl) { foot(mix(left, right, it)) }
        val bottom = back(left)
        ellipsoid(bottom, .242, .325, .271, wine, roll = -.24)
        ellipsoid(neck(left), .229, .224, .211, nickel)
        ellipsoid(neck(right) + V(-.021, -.211, -.024), .194, .379, .168, ebon, roll = -.25)
        if (!major) return
        // The arch terminates in a carved volute. Its centre becomes an eye
        // for the suspension thread and the point from which the fringe hangs.
        val spiral: (Double) -> V = { t ->
            val phi = 1.947 - 9.36 * t
            val r = .323 * (1 - .858 * t)
            neck(right) + V(.066 + r * cos(phi), -.258 + r * sin(phi), .072 + .143 * t)
        }
        ellipsoid(neck(right) + V(-.034, .0, -.011), .186, .212, .153, ebon)
        carve(spiral, { .117 - .096 * it + .042 * smooth(.21, .0, it) }, { .114 - .096 * it },
            if (full) 84 else 32, if (full) 14 else 8, barrel, silver, full)
        val boss = spiral(1.0)
        ellipsoid(boss, .06, .066, .052, gold)
        ellipsoid(boss + out * .035, .044, .046, .035, plum)
        if (!full) return

        // Flutes follow the two load-bearing ribs, never a flat decal.
        for (k in -1..1) {
            filament(33, if (k == 0) .014 else .007, if (k == 0) silver else gold) { t ->
                val z = .133 + .078 * (1 - t)
                stem(t) + V(.053 * k + .008 * sin(5 * PI * t), .0, z - abs(k) * .009)
            }
        }
        for (i in 0..10) {
            val t = .062 + i * .085
            val p = stem(t) + V(.0, .0, .139 + .08 * (1 - t))
            ellipsoid(p, .021, .04, .018, if (i % 3 == 0) jade else brass, roll = -.11)
        }
        // Silver marquetry follows the upper line through the saddle of the neck.
        for (direction in intArrayOf(-1, 1)) {
            filament(76, .0058, if (direction < 0) gold else pale) { t ->
                val x = mix(-1.87, 1.846, t)
                val y = .079 + .022 * direction * cos(t * TAU * 8)
                neck(x) + V(.0, y, .16 + .031 * sin(PI * t) - y * .11)
            }
        }
        for (i in 0..15) {
            val t = (i + .5) / 16
            val p = head(t) + V(.0, .078, .155 + .032 * sin(PI * t))
            ellipsoid(p, .016, .021, .011, if (i % 2 == 0) pearl else gold)
        }
        // Recessed sound apertures and engraved scallops in the resonator.
        for (i in 0..7) {
            val t = .071 + i * .118
            val x = mix(left, right, t)
            val tilt = atan2(footY(x + .01) - footY(x - .01), .02)
            val p = chest(t) + V(.0, -.012, .244 - .138 * t + .042 * sin(PI * t))
            group(p, roll = tilt, scale = 1.0 - .445 * t) {
                ellipsoid(zero, .164, .092, .024, brass)
                ellipsoid(out * .013, .142, .079, .021, black)
                for (k in -1..1) {
                    ellipsoid(V(.063 * k, .0, .035), .009, if (k == 0) .066 else .051, .006, silver,
                        roll = .48 * k)
                }
                ellipsoid(out * .038, .024, .021, .012, jade)
            }
        }
    }

    private fun Stage.eyes(full: Boolean) {
        val high = neck(left) + V(.0, .289, .0)
        val low = neck(right) + V(.006, .261, .0)
        for (p in arrayOf(high, low)) {
            cylinder(p - up * .104, .069, .187, brass)
            ring(p, .075, .013, silver, pitch = PI / 2)
            rod(p + up * .058, p + up * 23.0, if (full) .0083 else .015, silver)
            if (full) {
                ring(p - up * .092, .087, .014, silver)
                ring(p - up * .124, .095, .009, gold)
                ellipsoid(p + up * .284, .026, .059, .023, jade)
                ellipsoid(p + up * .395, .014, .026, .014, pearl)
            }
        }
    }

    private fun Stage.ribbon(major: Boolean, full: Boolean, movement: Double, delayed: Double) {
        val k = neck(-1.025) + V(.015, .344, .181)
        val light = M(0x9eb9b1, .18, .32, .89, .046, unlit = .245, shadow = false)
        val reverse = M(0xa5b5be, .24, .27, .79, .046, unlit = .227, shadow = false)
        val breeze = .11 * sin(.69 * time) + .22 * movement
        val lag = .16 * sin(.55 * time - 1.02) + .35 * delayed
        val strips = if (full) 7 else 2
        val length = if (full) 46 else if (major) 18 else 9
        val leftTip = V(-1.66 + lag, -.41, -.106)
        val rightTip = V(-.12 + .89 * lag, .043, -.26)
        // Both trains go behind the playing plane. The second loop comes
        // forward over the binding and catches a narrow line of reflected sky.
        satin(k, V(-1.841 + breeze, 2.95, -.22), V(-1.296, .74, -.82),
            leftTip, .148, length, strips, .41, 2.31, light, true)
        satin(k, V(-.261, 2.81, -.15), V(-1.365 + breeze, 1.414, -.63),
            rightTip, .131, length, strips, 1.16, -2.74, reverse, true)
        if (!major) return
        satin(k, k + V(-.65, .451, .03), k + V(-1.137, -.398 + breeze * .19, -.12),
            k, .119, length, strips, .9, 3.53, light)
        satin(k, k + V(1.091, .189, -.29), k + V(.73, -.926 + breeze * .18, .01),
            k, .139, length, strips, 2.81, -3.62, light)
        ellipsoid(k, .132, .116, .09, jade, roll = -.47)
        if (!full) return
        satin(k + V(-.08, .126, .012), k + V(.018, .084, .155),
            k + V(-.026, -.097, .173), k + V(.074, -.114, .04),
            .119, 15, 6, .36, .26, light)
        group(k + out * .148, roll = -.243) {
            ellipsoid(zero, .073, .098, .032, gold)
            ellipsoid(out * .019, .061, .088, .041, plum)
            ellipsoid(V(-.019, .024, .06), .015, .011, .007, pearl)
            ring(zero, .102, .007, pale, pitch = PI / 2)
        }
        // Fraying selvage, crossing behind the bass strings.
        for (i in 0..6) {
            val phase = time * .62 + 2.17 * i
            val tail = if (i % 2 == 0) leftTip else rightTip
            val p = tail + V(.183 * sin(phase), -.16 * cos(phase), -.119)
            val a = V(-1.993 + i * .286, 2.063 + .41 * sin(phase), -.37)
            val b = V(-.73 + .986 * cos(i * 2.2) + breeze, .736, -.345)
            val wire = if (i % 3 == 0) silkEdge else pale.copy(alpha = .48)
            filament(25, .0025, wire) { cubic(k, a, b, p, it) }
        }
        // Two fine chains attached to the knot, with tiny mother of pearl weights.
        for (i in 0..1) {
            val p = k + V(-.4 - i * .083 + .212 * breeze, -1.058 - .24 * i, -.02)
            val a = k + V(-.288 - .12 * i, .098, .18)
            val b = p + V(.11 + .1 * breeze, .49, -.18)
            filament(18, .0052, gold) { cubic(k, a, b, p, it) }
            for (j in 1..4) {
                val h = cubic(k, a, b, p, .58 + .086 * j)
                val r = .012 + .002 * j
                ellipsoid(h, r, r, r, pearl)
            }
            pendant(p, .043)
        }
        val heel = back(left) - up * .201
        for (i in -1..1) {
            val end = heel + V(i * .093 + lag * .35, -.557 + abs(i) * .174, .079)
            rod(heel, end, .0055, silver)
            pendant(end, .036)
        }
    }

    private fun Stage.pendant(p: V, r: Double) {
        ellipsoid(p, .65 * r, .59 * r, .65 * r, gold)
        ellipsoid(p - up * (1.83 * r), r, r * 1.63, r, pearl)
        ellipsoid(p - up * (3.47 * r), .39 * r, .34 * r, .39 * r, brass)
    }

    /** Curled satin with a changing cross-section, rolled edges and split cuts. */
    private fun Stage.satin(a: V, b: V, c: V, d: V, width: Double, steps: Int, strips: Int,
                            seed: Double, twist: Double, material: M, tail: Boolean = false) {
        val grid = Array(steps + 1) { i ->
            val t = i.toDouble() / steps
            val p = cubic(a, b, c, d, t)
            val dir = ((b - a) * ((1 - t) * (1 - t)) + (c - b) * (2 * t * (1 - t)) + (d - c) * (t * t)).norm()
            val across = V(dir.y, -dir.x, .0).norm()
            val theta = if (tail) .76 * sin(2.81 * twist * t + .39 * time + seed) +
                .47 * sin(4.14 * t - .43 * time) else twist * t + .38 * sin(4.43 * t + seed + .28 * time)
            val span = across * cos(theta) + (dir cross across) * sin(theta)
            val upright = dir cross span
            val w = width * (.51 + .49 * smooth(.0, .23, t)) *
                (if (tail) 1.0 else 1.0 - .54 * smooth(.787, 1.0, t))
            Array(strips + 1) { j ->
                val v = (2.0 * j / strips) - 1.0
                val notch = if (tail) .916 * (1 - abs(v)) * smooth(.867, 1.0, t) else .0
                val arc = (1 - v * v) * .323 + .062 * sin(5.47 * v + 6.1 * t + seed) +
                    .049 * sin(v * 7.64) * cos(11.28 * t)
                p + span * (v * w) + upright * (arc * w) - dir * (notch * w)
            }
        }
        var prev = Array(strips + 1) { zero }
        var normals = Array(strips + 1) { zero }
        for (i in 0..steps) {
            val row = grid[i]
            val last = grid[max(0, i - 1)]
            val next = grid[min(steps, i + 1)]
            for (j in 0..strips) {
                val x = row[min(strips, j + 1)] - row[max(0, j - 1)]
                normals[j] = (x cross (next[j] - last[j])).norm()
            }
            if (i > 0) {
                for (j in 1..strips) {
                    curve(last[j - 1], last[j], row[j], row[j - 1],
                        prev[j - 1], prev[j], normals[j], normals[j - 1], material)
                }
                if (strips > 2) {
                    rod(last[0], row[0], .0029, silkEdge)
                    rod(last[strips], row[strips], .0025, pale)
                }
            }
            val old = prev
            prev = normals
            normals = old
        }
    }

    fun instrument(s: Stage, major: Boolean, full: Boolean, movement: Double, delayed: Double) = with(s) {
        lacquer(major, full)
        eyes(full)
        ribbon(major, full, movement, delayed)
    }

    fun post(s: Stage, pin: V, foot: V, amount: Double, selected: Double,
             turn: Double, open: Double): V = with(s) {
        val radius = amount * (.68 + .35 * selected + .28 * selected * open)
        val center = pin + V(.0, .014, .047)
        if (radius < .04) return@with center
        group(center, roll = turn, scale = radius) {
            cylinder(V(.0, .0, -.108), .099, .136, nickel, pitch = axis)
            cylinder(V(.0, .0, -.038), .118, .031, gold, pitch = axis)
            ring(V(.0, .0, -.027), .112, .0086, silver, pitch = axis)
            cylinder(zero, .091, .047, black, pitch = axis)
            ring(out * .022, .068, .009, pale, pitch = axis)
            for (i in 0..11) {
                val a = i * TAU / 12
                val direction = V(sin(a), cos(a), .0)
                val p = direction * .093 + out * .009
                ellipsoid(p, .0054, if (i % 3 == 0) .017 else .01, .0045,
                    if (i % 3 == 0) pearl else gold, roll = -a)
            }
            val widen = selected * smooth(.11, .86, open)
            val iris = .039 + .024 * widen
            cylinder(out * .031, .057, .041, nickel, pitch = axis)
            cylinder(out * .053, iris + .004, .01, gold, pitch = axis)
            ellipsoid(out * .059, iris, iris, .017, plum)
            if (widen < .7) box(out * .077, .042, .005, .002, gold, roll = .664)
        }
        // The winding terminates in a silver guide seated just under the pin.
        val guide = pin - up * (.113 * radius)
        cylinder(guide, .021 * radius, .068 * radius, silver)
        for (i in -1..1) ring(guide + up * (.016 * i * radius), .022 * radius, .0038 * radius, gold)
        group(foot) {
            cylinder(-out * .033, .061 * radius, .128, brass, pitch = axis)
            ring(out * .024, .061 * radius, .007 * radius, silver, pitch = axis)
            ellipsoid(out * .026, .032 * radius, .037 * radius, .024, pearl)
        }
        center + out * (.086 * radius)
    }

    /** The thin pendants are held by the reinforced top edge. Small eyelets
     * stay on that edge as their plaques fan out and change depth. */
    fun label(s: Stage, p: V, source: V, width: Double, song: Int,
              selected: Double, roll: Double, alpha: Double) = with(s) {
        if (alpha < .035 || width < .03) return@with
        val h = width / 3.72
        val a = smooth(.018, .273, alpha)
        val apex = p + V(-sin(roll), cos(roll), .0) * (.5 * h + .037)
        val metal = if (selected > .5) gold else silver
        val edge = metal.copy(alpha = a)
        rod(source, apex, .0069, edge)
        ellipsoid(source, .014, .023, .014, edge)
        group(p, yaw = .189, pitch = -.025, roll = roll) {
            // A slim beveled support catches light on three separate lips.
            box(-out * .023, width + .018, h + .015, .019, edge)
            box(-out * .008, width + .008, h + .009, .009, pearl.copy(alpha = a))
            panel(zero, width, h, M(0xfffcf9, alpha = a, art = inscription(song, 6),
                unlit = .989, shadow = false))
            for (slope in intArrayOf(-1, 1)) {
                val x = slope * (width * .5 + .006)
                box(V(x, .0, -.004), .006, h + .017, .017, edge)
                val y = slope * (.5 * h + .009)
                box(V(.0, y, -.003), width + .013, .005, .013, edge)
            }
            val eye = up * (h * .5 + .035)
            ring(eye, .026, .0058, edge, pitch = axis)
            ellipsoid(eye - up * .025, .017, .021, .016, edge)
            // A spread of individual pick centres follows the sign even at an angle.
            if (alpha > .51) {
                val r = min(.233, max(.168, width * .32))
                pick(zero, r, song)
                pick(side * (width * .336), r, song)
                pick(-side * (width * .336), r, song)
            }
        }
    }

    fun work(s: Stage, g: Int, size: Double, weight: Double) = with(s) {
        if (weight < .03) return@with
        val p = V(.035, -2.021, .23)
        val w = size * weight * .68
        val h = w / 5.11
        for (k in intArrayOf(-1, 1)) {
            val eye = p + V(k * w * .392, h * .5 + .026, .0)
            val a = back(k * .737)
            rod(a, eye, .008, silver)
            ring(eye, .028, .006, gold, pitch = axis)
        }
        group(p, roll = -.024) {
            box(V(.0, .0, -.048), w + .06, h + .042, .068, brass)
            box(V(.0, .0, -.01), w + .022, h + .011, .024, pearl)
            panel(out * .008, w, h, M(0xffffff, art = workLabel(g), unlit = 1.0, shadow = false))
            for (i in intArrayOf(-1, 1)) {
                box(V(i * (.5 * w - .024), .0, .006), .022, h + .029, .041, gold)
            }
            pickGame(zero, .72, g)
        }
    }
}
