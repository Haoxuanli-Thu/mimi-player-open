package app.mimi.player.field.scenes

import kotlin.math.*

internal fun Stage.albumEasel(
    x: Double,
    baseZ: Double,
    g: Int,
    delta: Double,
    opening: Double,
    coverLayer: Int,
    detail: Boolean
) {
    val open = smooth(0.0, 1.0, opening)
    if (open <= 0.002) return

    val rise = 1.0 - smooth(0.0, 1.05, abs(delta))
    val tilt = mix(-1.48, mix(-1.18, -0.63, rise), smooth(0.10, 0.90, open))
    val sink = (1.0 - open) * 0.34

    val w = 0.79
    val artW = 0.764
    val bandH = 0.156
    val lblW = 0.72
    val lblH = lblW / 4.74
    val rim = 0.0125
    val h = rim * 2.0 + bandH + artW
    val hingeY = 0.04
    val hingeZ = 0.90
    val propY = 0.40
    val propZ = -0.014
    val strutLen = 0.39
    val shoeY = 0.018

    val ct = cos(tilt)
    val st = sin(tilt)
    val pivY = hingeY + propY * ct - propZ * st
    val pivZ = hingeZ + propY * st + propZ * ct
    val dy = pivY - shoeY
    val shoeZ = pivZ - sqrt(max(0.0, strutLen * strutLen - dy * dy))

    val brass = M(if (dark) 0xc9a35f else 0xb78e46, metal = 0.82, rough = 0.28)
    val darkBrass = M(if (dark) 0x7c6238 else 0x70562e, metal = 0.74, rough = 0.38)
    val tray = M(if (dark) 0x24211e else 0xdfd8cb, metal = 0.05, rough = 0.32)
    val paper = M(if (dark) 0xeee7da else 0xfaf6ee, rough = 0.78, unlit = 0.28)
    val frosted = M(if (dark) 0xd8e0ea else 0xf2f6fb, metal = 0.06, rough = 0.22, alpha = 0.38, shadow = false)
    val bevel = M(if (dark) 0xcad6e4 else 0xeaf1f8, metal = 0.08, rough = 0.14, alpha = 0.26, shadow = false)
    val coverMat = M(0xffffff, art = coverLayer, unlit = 0.94)
    val labelMat = M(0xffffff, art = workLabel(g), unlit = 1.0, shadow = false)

    group(V(x, -sink, baseZ)) {
        for (side in -1..1 step 2) {
            val sx = side * 0.245
            box(V(sx, 0.0085, 0.51), 0.022, 0.017, 0.84, darkBrass)
            rod(V(sx, shoeY, shoeZ), V(sx, pivY, pivZ), 0.006, brass)
            if (detail) {
                box(V(sx, 0.027, hingeZ), 0.026, 0.040, 0.032, darkBrass)
                box(V(sx, shoeY, shoeZ), 0.032, 0.020, 0.042, brass)
            }
        }
        rod(V(-0.265, hingeY, hingeZ), V(0.265, hingeY, hingeZ), 0.0065, brass)
        if (detail) {
            rod(V(-0.245, shoeY, shoeZ), V(0.245, shoeY, shoeZ), 0.0042, darkBrass)
        }

        group(V(0.0, hingeY, hingeZ), pitch = tilt) {
            val bandY = rim + bandH * 0.5
            val coverY = rim + bandH + artW * 0.5
            box(V(0.0, h * 0.5, -0.004), w - 0.014, h - 0.014, 0.012, tray)
            panel(V(0.0, coverY, 0.0032), artW, artW, coverMat)
            panel(V(0.0, bandY, 0.0030), artW, bandH, paper)
            panel(V(0.0, bandY, 0.0042), lblW, lblH, labelMat)

            if (detail) {
                box(V(0.0, h - rim * 0.5, 0.003), w, rim, 0.019, frosted)
                box(V(0.0, rim * 0.5, 0.003), w, rim, 0.019, frosted)
                box(V(-w * 0.5 + 0.0065, h * 0.5, 0.003), 0.013, h - rim * 2.0, 0.019, frosted)
                box(V(w * 0.5 - 0.0065, h * 0.5, 0.003), 0.013, h - rim * 2.0, 0.019, frosted)

                box(V(0.0, h - 0.0135, 0.011), w - 0.014, 0.0085, 0.0038, bevel, pitch = 0.55)
                box(V(0.0, 0.0135, 0.011), w - 0.014, 0.0085, 0.0038, bevel, pitch = -0.55)
                box(V(0.0, rim + bandH, 0.0044), artW, 0.0032, 0.0014, brass)

                box(V(w * 0.5 + 0.002, h * 0.54, 0.005), 0.0065, 0.064, 0.0095, brass)
                box(V(w * 0.5 - 0.003, h * 0.54, 0.0105), 0.009, 0.016, 0.0036, darkBrass)

                for (side in -1..1 step 2) {
                    val sx = side * 0.245
                    cylinder(V(sx, 0.0, 0.0), 0.0105, 0.036, brass, roll = PI * 0.5)
                    box(V(sx, propY, propZ + 0.002), 0.022, 0.024, 0.010, darkBrass)
                }
            }
            if (opening > 0.55) pickFace(V(0.0, h * 0.5, 0.012), w, h, g, true)
        }
    }
}

internal fun Stage.hingedTitle(
    song: Int,
    width: Double,
    curve: Double,
    selectable: Boolean
) {
    val tw = 0.872 * width
    val th = tw / 4.65
    val caseH = 0.883 * width
    val zFront = 0.056 * width
    val caseD = 0.095 * width
    val zMid = zFront - caseD * 0.5
    val clipX = 0.34 * width
    val hingeY = caseH + 0.008
    val hingeZ = zFront
    val liftY = 0.003 + th * 0.5
    val pitch = mix(-.39, -1.15, smooth(.0, 1.0, curve))

    val brass = M(if (dark) 0xc9a35f else 0xb78e46, metal = 0.82, rough = 0.28)
    val darkBrass = M(if (dark) 0x7c6238 else 0x70562e, metal = 0.74, rough = 0.38)

    for (side in -1..1 step 2) {
        box(V(side * clipX, caseH + 0.0025, zMid), 0.034 * width, 0.005, caseD + 0.008, darkBrass)
    }
    rod(V(-clipX - 0.022 * width, hingeY, hingeZ), V(clipX + 0.022 * width, hingeY, hingeZ), 0.0035, brass)

    group(V(0.0, hingeY, hingeZ), pitch = pitch) {
        for (side in -1..1 step 2) {
            cylinder(V(side * clipX, 0.0, 0.0), 0.0052, 0.030 * width, brass, roll = PI * 0.5)
        }
        box(V(0.0, liftY, 0.0016), tw + 0.014, th + 0.010, 0.0032, darkBrass)
        box(V(0.0, 0.003 + th + 0.004, 0.0082), tw + 0.014, 0.0055, 0.0164, brass)
        group(V(0.0, liftY, 0.0096)) {
            // One inscription and a single front face at every detent.
            panel(V(.0,.0,.002),tw,th,M(0xffffff,art=inscription(song,7),unlit=.98,shadow=false))
            if(selectable)pickFace(V(.0,.0,.005),tw,th,song)
        }
    }
}
