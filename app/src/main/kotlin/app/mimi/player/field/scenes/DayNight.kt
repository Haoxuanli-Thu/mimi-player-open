package app.mimi.player.field.scenes

import java.util.TimeZone
import kotlin.math.*

/** Night factor of the frame being built: 0 day, 1 night. Written only by the render thread
 * before a theme draws, read by every material switch through nc/nf/nm. */
internal object Night {
    @JvmField var v = 0.0
}
internal fun nc(day: Int, night: Int) = when {
    Night.v <= 0.0 -> day
    Night.v >= 1.0 -> night
    else -> blend(day, night, Night.v)
}
internal fun nf(day: Double, night: Double) = mix(day, night, Night.v)
/** Lamps and glass light up continuously. Textures and shadow flags change at the midpoint. */
internal fun nm(day: M, night: M): M {
    val t = Night.v
    if (t <= 0.0) return day
    if (t >= 1.0) return night
    val late = t >= .5
    return M(blend(day.color, night.color, t), mix(day.metal, night.metal, t), mix(day.rough, night.rough, t),
        mix(day.alpha, night.alpha, t), mix(day.emission, night.emission, t), mix(day.wood, night.wood, t),
        if (late) night.art else day.art, mix(day.unlit, night.unlit, t), if (late) night.shadow else day.shadow)
}

/** Brightness of the finished picture behind the header and footer text, 0..1, measured by the
 * render thread a few times a second; -1 until the first measurement. The interface picks light
 * or dark ink from it, so a bright sunset sky never sits behind white text. */
internal object InkLight {
    @Volatile @JvmField var header = -1f
    @Volatile @JvmField var footer = -1f
    @Volatile @JvmField var caption = -1f
    /** Bands as fractions of the screen height from the top: status bar to header row, and the
     * now-playing lines down to the tab labels. */
    const val HEADER_TOP = .03f; const val HEADER_BOTTOM = .11f
    const val FOOTER_TOP = .87f; const val FOOTER_BOTTOM = .985f
    /** Hysteresis: dark ink above [DARK], light ink below [LIGHT], keep the current ink between. */
    const val DARK = .60f; const val LIGHT = .50f
    fun light(score: Float, current: Boolean) = when {
        score < 0f -> current
        current -> score <= DARK
        else -> score < LIGHT
    }
}

/** Local wall-clock time. Only the time and time zone of the phone are read, never a location. */
internal object DayClock {
    /** Local epoch seconds: seconds since 1970-01-01 00:00 on the phone's own calendar. The
     * framework resets the default time zone when the system one changes, and the wall clock is
     * read every frame, so a new time or zone shows on the next frame. */
    fun local(): Double {
        val ms = System.currentTimeMillis()
        val wall = (ms + TimeZone.getDefault().getOffset(ms)) / 1000.0
        val hour = DebugHour.read()
        return if (hour.isNaN()) wall else floor(wall / 86400.0) * 86400.0 + hour * 3600.0
    }

    /** Test builds only: `adb shell setprop debug.mimi.hour 22.5` pins the scene to that hour of
     * today; an empty value returns to the wall clock. Release builds never read the property. */
    private object DebugHour {
        private val enabled = app.mimi.player.BuildConfig.BUILD_TYPE != "release"
        private var checked = -1_000_000L
        private var value = Double.NaN
        private val getter by lazy {
            runCatching { Class.forName("android.os.SystemProperties").getMethod("get", String::class.java) }.getOrNull()
        }
        fun read(): Double {
            if (!enabled) return Double.NaN
            val now = android.os.SystemClock.uptimeMillis()
            if (now - checked < 500L) return value
            checked = now
            val raw = runCatching { getter?.invoke(null, "debug.mimi.hour") as? String }.getOrNull()
            value = raw?.trim()?.toDoubleOrNull()?.takeIf { it in 0.0..24.0 } ?: Double.NaN
            return value
        }
    }
    /** Days since the 2000-01-06 18:14 UTC new moon, on the synodic month. */
    fun moonAge(local: Double): Double {
        val utcMs = local * 1000.0 - TimeZone.getDefault().getOffset(System.currentTimeMillis())
        val jd = utcMs / 86400000.0 + 2440587.5
        val m = (jd - 2451550.1) / 29.530588853
        return m - floor(m)
    }
}

/** One civil day, one orbit in the local sky (east, up, south). The fixed 07/19
 * crossings are a design choice, independent of geographic latitude. The moon
 * follows twelve hours behind. Its illuminated fraction follows the synodic month. */
internal class SkyMoment(val local: Double) {
    val hours = ((local % 86400.0 + 86400.0) % 86400.0) / 3600.0
    private val angle = PI * (hours - 7.0) / 12.0
    val sunDir = V(cos(angle), sin(angle) * sin(PEAK), sin(angle) * cos(PEAK))
    val moonDir = -sunDir
    // Unit tangent of the orbit. It also fixes the orientation of the moon's terminator.
    val moonPath = V(sin(angle), -cos(angle) * sin(PEAK), -cos(angle) * cos(PEAK))
    val moonAge = DayClock.moonAge(local)
    val moonLight = .5 - .5 * cos(TAU * moonAge)
    private val altitude = sunDir.y
    val sunHigh = max(altitude, .0)
    val moonHigh = max(-altitude, .0)
    val night = 1.0 - smooth(-.17, .17, altitude)
    val isNight = hours < 7.0 || hours >= 19.0
    private val morning = .5 + .5 * sunDir.x
    private val noon = smooth(.0, sin(PEAK), sunHigh)
    private val golden = 1.0 - smooth(.02, .43, sunHigh)
    private val twilight = 1.0 - smooth(.0, .22, abs(altitude))
    private val blueHour = smooth(-.26, -.06, altitude)
    private val moonFill = moonLight * smooth(.0, sin(PEAK), moonHigh)

    // Direct sunlight and moonlight disappear independently at the horizon.
    // Their supports do not overlap, so a single shadow map can serve both.
    // Never interpolate opposite light vectors: that makes a spurious overhead light.
    val sunGain = smooth(.0, .085, sunHigh) * (.54 + .49 * sqrt(sunHigh))
    val moonGain = smooth(.0, .11, moonHigh) * (.075 + .45 * moonLight) * (.63 + .4 * sqrt(moonHigh))
    val keyDir = if (isNight) moonDir else sunDir
    val keyGain = sunGain + moonGain
    val sunColor = blend(blend(0xff8340, 0xffb677, morning), 0xfff7e9, 1.0 - golden)
    val keyColor = if (isNight) blend(0xafc0ed, 0xcbdcff, moonFill) else sunColor

    // Sky fill stays present while the last direct shadows disappear. This is
    // also the light on the unlit side of sleeves, timber and the window recess.
    val fillTint = blend(blend(0xbdceff, 0xcddfff, moonFill),
        blend(blend(0xffc6ab, 0xffe1cc, morning), 0xfffcfa, 1.0 - golden), 1.0 - night)
    val fillGain = mix(.99 + .14 * moonFill, 1.00, 1.0 - night) + twilight * .30
    val exposure = 1.0 + .075 * golden + night * (.095 - .035 * moonFill)

    val zenith = blend(blend(0x484e88, 0x496998, morning), 0x175bc0, sqrt(noon))
    val horizon = blend(blend(0xf2a477, 0xfcd1ac, morning), 0x9bd2f4, smooth(.0, .5, sunHigh))
    val sunGlow = blend(blend(0xff9850, 0xffbf82, morning), 0xfff4de, 1.0 - golden)
    val warm = blend(0x000000, blend(0xff7031, 0xffac62, morning), golden * blueHour)
    val nZenith = blend(0x060f25, 0x152c51, moonFill)
    val nHorizon = blend(blend(0x162953, 0x39547c, moonFill), 0x655578, blueHour)
    val cloudLit = blend(blend(sunColor, 0xffffff, .18 + .68 * noon),
        blend(0x465176, 0x9eafd1, moonFill), night)
    val cloudShade = blend(blend(0x887082, 0xabc3da, sqrt(noon)), blend(0x101c36, 0x253653, moonFill), night)
    val starVis = (1.0 - smooth(-.24, -.025, altitude)) * (1.0 - .47 * moonFill)

    companion object {
        const val PEAK = 60.0 * PI / 180.0
    }
}

/** Only the open harbour has a direct view of the celestial bodies.
 * The veranda admits sky through the bays. Enclosed sets have no sky pass. */
internal enum class SkyView { ROOM, VERANDA, ELECTRONIC, HARBOUR }

internal class SkySetting(val facing: Double, val view: SkyView = SkyView.ROOM,
    val low: Double = 0.0, val high: Double = 0.0, val tile: Double = 1.0,
    val window: Boolean = false, val haze: Double = .0, val room: V = V(.0, .0, .0)) {
    val showsSky = view == SkyView.VERANDA || view == SkyView.HARBOUR
    val showsBodies = view == SkyView.HARBOUR
    private val a = PI - facing * PI / 180.0
    private val c = cos(a); private val s = sin(a)
    fun toSky(w: V) = V(c * w.x + s * w.z, w.y, -s * w.x + c * w.z)
    fun toWorld(k: V) = V(c * k.x - s * k.z, k.y, s * k.x + c * k.z)
    /** A floor-to-ceiling glass wall on the south side of an indoor room: centre, half width
     * along east, half height. Light reaches the set only through its panes. */
    val windowCentre get() = room + toWorld(V(.0, .0, 5.0)) + V(.0, 6.0, .0)
    val windowAcross get() = toWorld(V(24.0, .0, .0))
    val windowUp get() = V(.0, 6.0, .0)
    /** Column-major world-to-sky rotation for GLSL. */
    val basis = floatArrayOf(c.toFloat(), 0f, -s.toFloat(), 0f, 1f, 0f, s.toFloat(), 0f, c.toFloat())

    companion object {
        fun of(which: Int) = when (which) {
            // Aimed down into the room. The window admits moving light, not a strip of sky.
            0 -> SkySetting(220.0, window = true, room = V(-.69, .0, 3.53))
            1 -> SkySetting(205.0, window = true)
            2 -> SkySetting(160.0)
            3 -> SkySetting(100.0, SkyView.VERANDA, 22.0, 52.0, 90.0, haze = .1)
            5 -> SkySetting(.0, SkyView.ELECTRONIC)
            // The harbour looks west over the breakwater.
            6 -> SkySetting(104.0, SkyView.HARBOUR, 46.0, 120.0, 99.0)
            else -> error("Unknown scene $which")
        }
    }
}
