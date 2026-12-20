package app.mimi.player.field.scenes

import kotlin.math.*

/** Hinged cypress bed and the five independently swivelling record carriages. */
internal class Rail {
    private val up = V(0.0, 1.0, 0.0)
    private val brass = M(0xc58c48, metal=.70, rough=.28)
    private val gold = M(0xf1c783, metal=.68, rough=.21, shadow=false)
    private val worn = M(0x936132, metal=.63, rough=.36)
    private val bronze = M(0x513628, metal=.55, rough=.38)
    private val patina = M(0x224745, metal=.33, rough=.32)
    private val enamel = M(0x144543, metal=.16, rough=.19, shadow=false)
    private val glaze = M(0x83bcb1, metal=.09, rough=.18, shadow=false)
    private val shadowLine = M(0x1a1b18, rough=.68, shadow=false)
    private val ivory = M(0xffefcc, rough=.32, emission=.22, unlit=.20, shadow=false)
    private val endGrain = M(0x78472d, rough=.58, wood=.76)
    private val edge = M(0xc98c50, rough=.40, wood=.8)
    private val timber = intArrayOf(
        0xe2af70, 0xcf8e51, 0xda9e62, 0xe7b474, 0xd69958, 0xdeaa69, 0xc88d54,
        0xe4ae66, 0xdba463, 0xd3985b, 0xe1a566
    ).map { M(it, rough=.43, wood=.94) }

    // Offset two adjoining centre lines by one unit and intersect them.
    // Both planks use this same section at the hinge, even partway through a turn.
    private fun section(n: V, delta: V?): V {
        if (delta == null) return n
        val length = hypot(delta.x, delta.z)
        if (length < .00001) return n
        val other = V(delta.z / length, 0.0, -delta.x / length)
        return (n + other) / max(1.7, 1.0 + (n dot other))
    }

    fun slat(
        s: Stage, a: V, b: V, index: Int, release: Double, prev: V? = null, next: V? = null
    ) {
        val len = hypot(b.x - a.x, b.z - a.z)
        if (len < .002) return
        val t = V((b.x - a.x) / len, 0.0, (b.z - a.z) / len)
        val n = V(t.z, 0.0, -t.x)
        val na = section(n, prev?.let { a - it })
        val nb = section(n, next?.let { it - b })
        val inset = t * min(.0034, len * .08)
        val start = a + inset
        val finish = b - inset
        val wood = timber[Math.floorMod(index * 7, timber.size)]

        // Eight-sided section. The first UV axis crosses the bed along the wood fibres.
        fun profile(o: V, side: V) = arrayOf(
            o - side*.282 + up*.034, o + side*.282 + up*.034,
            o + side*.296 + up*.017, o + side*.296 - up*.043,
            o + side*.277 - up*.065, o - side*.277 - up*.065,
            o - side*.296 - up*.043, o - side*.296 + up*.017
        )
        val pa = profile(start, na)
        val pb = profile(finish, nb)
        for (i in 0..7) {
            val j = (i + 1) and 7
            val finishMat = when (i) {
                0 -> wood
                1, 7 -> edge
                2, 6 -> patina
                3, 5 -> worn
                else -> bronze
            }
            s.quad(pb[i], pb[j], pa[j], pa[i], finishMat)
        }
        for (i in 0..2) {
            val j = (8 - i) and 7
            s.quad(pa[j], pa[i+1], pa[i+2], pa[7-i], endGrain)
            s.quad(pb[7-i], pb[i+2], pb[i+1], pb[j], endGrain)
        }

        val sideDir = na.norm()
        val seam = sideDir cross up
        val axle = (a + b) * .5 - up*.066
        for (sign in -1..1 step 2) {
            val k = sign.toDouble()
            val left = na * k
            val right = nb * k
            val out = sideDir * k
            // Half-round brass bearing surface, glazed rebate and one fine outside bead.
            val ra = a + up*.0358
            val rb = b + up*.0358
            val inside = if (sign > 0) .092 else .152
            val outside = .244 - inside
            s.quad(rb+right*inside, rb+right*outside, ra+left*outside, ra+left*inside, enamel)
            s.rod(ra+left*.116+up*.008, rb+right*.116+up*.008, .0112, brass)
            s.rod(ra+left*.150, rb+right*.150, .0032, gold)

            // The strap moves with its plank. The screw sits on the bisector of both.
            val xa = start + left*.297
            val xb = finish + right*.297
            val x0 = if (sign > 0) xa else xb
            val x1 = if (sign > 0) xb else xa
            s.quad(x0+up*.008, x1+up*.008, x1-up*.033, x0-up*.033, brass)
            val pin = a + left*.296 - up*.0125
            s.rod(pin-out*.007, pin+out*.006, .026, bronze)
            s.rod(pin+out*.005, pin+out*.011, .0175, gold)
            val seat = pin + out*.0114
            s.rod(seat-seam*.010, seat+seam*.010, .0019, shadowLine)

            // Paired rollers are fixed to the moving bed, tangent to the table
            // at world y=.001 when the link centre reaches y=.09.
            s.rod(axle+n*(.219*k), axle+n*(.280*k), .023, bronze)

            // Small stone lozenges mark every fifth joint.
            if (index % 5 == 0) {
                val q = (a+b)*.5 + (left+right)*.124 + up*.0355
                s.quad(q-n*.023, q+t*.042, q+n*.023, q-t*.042, worn)
                val gem = q + up*.0012
                s.quad(gem-n*.014, gem+t*.029, gem+n*.014, gem-t*.029, glaze)
            }
        }
        hinge(s, a, sideDir, index, release)
        if (next == null) hinge(s, b, nb.norm(), index + 1, release)
    }

    private fun hinge(s: Stage, p: V, side: V, index: Int, release: Double) {
        // A quarter-turn captive key locks the bend. No time-based motion during reversal.
        val turn = smooth(.16, .92, release) * (if (index % 2 == 0) .5 else -.5) * PI
        val slot = side * (.015*cos(turn)) + (side cross up) * (.015*sin(turn))
        s.cylinder(p+up*.034, .044, .012, bronze)
        s.cylinder(p+up*.041, .037, .006, brass)
        s.rod(p+up*.043, p+up*.050, .022, gold)
        s.rod(p+up*.0504-slot, p+up*.0504+slot, .0023, shadowLine)
    }

    fun shoe(
        s: Stage, p: V, yaw: Double, w: Double, lift: Double, active: Double
    ) {
        val h = max(.029, lift)
        val spread = smooth(.035, .118, h)
        val depth = mix(.132, .261, spread)
        val lacquer = M(blend(0x134542, 0xa03520, smooth(.25, .87, active)),
            metal=.11, rough=.23, shadow=false)
        s.group(p, yaw=yaw) {
            // The saddle can turn on its own thrust bearing independently of the track.
            val radius = depth * .482
            s.cylinder(V(0.0,.003,0.0), radius, .008, bronze)
            s.cylinder(V(0.0,.008,0.0), radius*.91, .005, gold)
            s.box(V(0.0,.0085,0.0), .862*w, .017, depth*.89, patina)
            s.box(V(0.0,.014,depth*.437), .847*w, .008, .012, brass)
            s.box(V(0.0,.015,-depth*.418), .838*w, .006, .011, worn)
            // Continuous felt line along the pivot of the tilting jewel.
            s.box(V(0.0,h-.017,0.0), .946*w, .019, depth, timber[3])
            s.box(V(0.0,h-.010,-.052*w), .919*w, .013, .017, shadowLine)
            s.box(V(0.0,h-.005,0.0), .914*w, .010, .029, patina)
            s.box(V(0.0,h-.020,depth*.5), .941*w, .009, .006, brass)
            s.box(V(0.0,h-.011,depth*.5), .934*w, .005, .006, gold)
            for (sign in -1..1 step 2) {
                val k = sign.toDouble()
                val x = k * w * .409
                // Bent brass keeps hold the lower clear corner of the case.
                s.box(V(x,h-.008,.061*w), .073*w, .025, .021, worn)
                s.box(V(x,h+.006,.063*w), .058*w, .019, .014, brass)
                s.rod(V(x-.029*w,h+.016,.063*w), V(x+.029*w,h+.016,.063*w), .0055, gold)
                s.rod(V(x,h+.005,.068*w), V(x,h+.005,.073*w), .006, lacquer)
                if (h > .038) scissor(s, k, w, depth, h, lacquer)
            }
        }
    }

    private fun scissor(s: Stage, sign: Double, w: Double, depth: Double, h: Double, cap: M) {
        val dy = h - .037
        val mid = .016 + dy*.5
        val x = sign * .223 * w
        val z = depth*.408
        // Both bars retain their length. The end rollers slide in the two brass channels.
        val length = max(.390, .393*w)
        val dx = min(sqrt(max(.0001, length*length - dy*dy)), .400*w)
        val angle = atan2(dy, dx) * sign
        val halfWidth = .011 * smooth(.038, .075, h)
        if (halfWidth < .00012) return
        val out = x + dx*.5*sign
        val inside = x - dx*.5*sign
        val front = V(x,mid,z)
        val bar = hypot(dx, dy)
        s.box(V(x,mid,-z), bar, halfWidth*1.8, .014, worn, roll=angle)
        s.box(V(x,mid,-z+.016), bar, halfWidth*1.8, .014, bronze, roll=-angle)
        s.box(V(x,mid,z-.016), bar, halfWidth*2.0, .014, worn, roll=-angle)
        s.box(front, bar, halfWidth*2.0, .014, brass, roll=angle)
        s.box(V(x,mid,z+.0077), bar*.86, halfWidth*.45, .002, gold, roll=angle)
        s.rod(V(x,mid,-z), front, halfWidth*.83, bronze)
        val r = halfWidth*1.12
        for (end in 0..1) {
            val y = if (end == 0) .016 else h-.021
            s.rod(V(out,y,z-.023), V(out,y,z+.011), r, gold)
            s.rod(V(inside,y,z-.023), V(inside,y,z+.011), r, brass)
        }
        s.rod(V(x,mid,z+.006), V(x,mid,z+.013), r*1.83, bronze)
        s.rod(V(x,mid,z+.012), V(x,mid,z+.017), r*1.52, gold)
        s.rod(V(x,mid,z+.016), V(x,mid,z+.020), r*.89, cap)
    }
}
