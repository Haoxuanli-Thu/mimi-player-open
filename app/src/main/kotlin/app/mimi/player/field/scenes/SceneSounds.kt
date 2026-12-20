package app.mimi.player.field.scenes

import app.mimi.player.R

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import android.util.Log
import kotlin.math.abs
import kotlin.math.sign

/**
 * Scene interaction sounds, one material set per theme (素纸清音 has none). Sonification
 * usage, so the pool never takes audio focus or rides the media stream. While music plays
 * only the light detent tick sounds; everything else stays silent until playback stops.
 * Follows the 点击音效 preference.
 */
internal object SceneSounds {
    @Volatile var playing = false
    @Volatile var enabled = true
    private var pool: SoundPool? = null
    private val ids = HashMap<String, Int>()
    private val ready = HashSet<Int>()
    private val variants = HashMap<String, Int>()
    private var lastTick = 0L
    private var rotate = 0
    private val jitter = java.util.Random(7)

    fun load(context: Context) {
        if (pool != null) return
        val ctx = context.applicationContext
        val p = SoundPool.Builder().setMaxStreams(4).setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        ).build()
        p.setOnLoadCompleteListener { _, id, status -> if (status == 0) synchronized(ready) { ready += id } }
        for ((key, res) in SOUNDS) {
            ids[key] = p.load(ctx, res, 1)
            // tide_tick0, tide_tick1 ... rotate so a run of detents never repeats one sample.
            Regex("(.+_tick)\\d").matchEntire(key)?.let { variants[it.groupValues[1]] = (variants[it.groupValues[1]] ?: 0) + 1 }
        }
        pool = p
    }

    fun theme(which: Int) = when (which) {
        0 -> "table"; 1 -> "garden"; 2 -> "rail"; 3 -> "wind"; 5 -> "pixel"; 6 -> "tide"; else -> null
    }

    /** One detent. Rate limited; quieter and lighter while music plays or while flicking fast. */
    fun tick(which: Int) {
        val theme = theme(which) ?: return
        val now = SystemClock.uptimeMillis()
        val gap = now - lastTick
        if (gap < 40L) return
        lastTick = now
        val count = variants["${theme}_tick"] ?: 0
        val name = if (count > 0) "${theme}_tick${(rotate++) % count}" else "${theme}_tick"
        val fast = if (gap < 90L) .72f else 1f
        val volume = (if (playing) .30f else .52f) * fast
        emit(name, volume, volume, 1f + (jitter.nextFloat() - .5f) * .07f)
    }

    /** Any other event. Silent while music plays. `pan` is -1 (left) .. 1 (right). */
    fun cue(which: Int, event: String, pan: Double = .0, gain: Float = .72f) {
        if (playing) return
        val theme = theme(which) ?: return
        val left = (gain * (1.0 - .35 * pan.coerceAtLeast(.0))).toFloat()
        val right = (gain * (1.0 + .35 * pan.coerceAtMost(.0))).toFloat()
        emit("${theme}_$event", left, right, 1f + (jitter.nextFloat() - .5f) * .03f)
    }

    private fun emit(name: String, left: Float, right: Float, rate: Float) {
        if (!enabled) return
        val p = pool ?: return
        val id = ids[name] ?: return
        if (synchronized(ready) { id !in ready }) return
        p.play(id, left, right, 1, 0, rate)
        if (app.mimi.player.BuildConfig.BUILD_TYPE != "release") Log.d("SceneSounds", "$name ${"%.2f".format(left)}/${"%.2f".format(right)} playing=$playing")
    }
}

/** Turns successive scene states into sound events. One per renderer, primed silently. */
internal class SoundCue(private val which: Int) {
    private var primed = false
    private var laneIndex = 0
    private var lane = .0
    private var row = 0
    private var focus = .0
    private var open = .0
    private var carrying = false

    fun frame(laneIndex: Int, lane: Double, row: Int, focus: Double, open: Double, carrying: Boolean) {
        if (!primed) {
            primed = true
            this.laneIndex = laneIndex; this.lane = lane; this.row = row
            this.focus = focus; this.open = open; this.carrying = carrying
            return
        }
        when {
            laneIndex != this.laneIndex -> SceneSounds.cue(which, "lane", sign(lane - this.lane))
            row != this.row -> SceneSounds.tick(which)
        }
        // A case opening also changes the level; the latch wins over the camera move.
        val opened = this.open < .5 && open >= .5
        val closed = this.open >= .5 && open < .5
        if (opened) SceneSounds.cue(which, "open")
        if (closed) SceneSounds.cue(which, "close")
        if (which == 6) {
            // The eye crosses the waterline near focus .61 (see Tide.draw).
            if (this.focus < .61 && focus >= .61) SceneSounds.cue(which, "splash", gain = .62f)
            if (this.focus >= .61 && focus < .61) SceneSounds.cue(which, "surface", gain = .62f)
        } else if (!opened && !closed && abs(open - this.open) < .02) {
            if (this.focus < .5 && focus >= .5) SceneSounds.cue(which, "near", gain = .6f)
            if (this.focus >= .5 && focus < .5) SceneSounds.cue(which, "back", gain = .6f)
        }
        if (!this.carrying && carrying) SceneSounds.cue(which, "pick")
        if (this.carrying && !carrying) SceneSounds.cue(which, "seat")
        this.laneIndex = laneIndex; this.lane = lane; this.row = row
        this.focus = focus; this.open = open; this.carrying = carrying
    }
}

/** Original synthesized sounds, generated by runtime/scene-sounds/sounds/synth.py. */
private val SOUNDS = listOf(
        "garden_back" to R.raw.sfx_garden_back,
        "garden_close" to R.raw.sfx_garden_close,
        "garden_lane" to R.raw.sfx_garden_lane,
        "garden_near" to R.raw.sfx_garden_near,
        "garden_open" to R.raw.sfx_garden_open,
        "garden_pick" to R.raw.sfx_garden_pick,
        "garden_seat" to R.raw.sfx_garden_seat,
        "garden_tick" to R.raw.sfx_garden_tick,
        "pixel_back" to R.raw.sfx_pixel_back,
        "pixel_close" to R.raw.sfx_pixel_close,
        "pixel_lane" to R.raw.sfx_pixel_lane,
        "pixel_near" to R.raw.sfx_pixel_near,
        "pixel_open" to R.raw.sfx_pixel_open,
        "pixel_pick" to R.raw.sfx_pixel_pick,
        "pixel_seat" to R.raw.sfx_pixel_seat,
        "pixel_tick" to R.raw.sfx_pixel_tick,
        "rail_back" to R.raw.sfx_rail_back,
        "rail_close" to R.raw.sfx_rail_close,
        "rail_lane" to R.raw.sfx_rail_lane,
        "rail_near" to R.raw.sfx_rail_near,
        "rail_open" to R.raw.sfx_rail_open,
        "rail_pick" to R.raw.sfx_rail_pick,
        "rail_seat" to R.raw.sfx_rail_seat,
        "rail_tick" to R.raw.sfx_rail_tick,
        "table_back" to R.raw.sfx_table_back,
        "table_close" to R.raw.sfx_table_close,
        "table_lane" to R.raw.sfx_table_lane,
        "table_near" to R.raw.sfx_table_near,
        "table_open" to R.raw.sfx_table_open,
        "table_pick" to R.raw.sfx_table_pick,
        "table_seat" to R.raw.sfx_table_seat,
        "table_tick" to R.raw.sfx_table_tick,
        "tide_back" to R.raw.sfx_tide_back,
        "tide_close" to R.raw.sfx_tide_close,
        "tide_lane" to R.raw.sfx_tide_lane,
        "tide_near" to R.raw.sfx_tide_near,
        "tide_open" to R.raw.sfx_tide_open,
        "tide_pick" to R.raw.sfx_tide_pick,
        "tide_seat" to R.raw.sfx_tide_seat,
        "tide_splash" to R.raw.sfx_tide_splash,
        "tide_surface" to R.raw.sfx_tide_surface,
        "tide_tick0" to R.raw.sfx_tide_tick0,
        "tide_tick1" to R.raw.sfx_tide_tick1,
        "tide_tick2" to R.raw.sfx_tide_tick2,
        "wind_back" to R.raw.sfx_wind_back,
        "wind_close" to R.raw.sfx_wind_close,
        "wind_lane" to R.raw.sfx_wind_lane,
        "wind_near" to R.raw.sfx_wind_near,
        "wind_open" to R.raw.sfx_wind_open,
        "wind_pick" to R.raw.sfx_wind_pick,
        "wind_seat" to R.raw.sfx_wind_seat,
        "wind_tick0" to R.raw.sfx_wind_tick0,
        "wind_tick1" to R.raw.sfx_wind_tick1,
        "wind_tick2" to R.raw.sfx_wind_tick2,
)
