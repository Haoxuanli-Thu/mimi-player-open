package app.mimi.player.field.render

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal class FieldCase(
    val lane: Int,
    val row: Int,
    val real: Boolean,
    val z: Double,
    val cover: String?,
    val label: TextKey?,
) {
    val seed = ((lane * 73856093) xor (row * 19349663)) and 1023
    val lift = FieldSpring()
    val tilt = FieldSpring()
    var y = 0.0
    var grow = 0.0
    var steppedAt = Double.NEGATIVE_INFINITY

    /** Bounds enclose both the tilted sleeve and the separate floor shadow quad. */
    fun inView(camera: FieldCamera, fillerHeight: Double): Boolean {
        val x = lane * LANE
        val lean = abs(tilt.value)
        val sineBound = min(1.0, lean)
        val height = max(.001, grow) * if (real) SLEEVE_HEIGHT else fillerHeight
        val tiltRise = SLEEVE_DEPTH * sineBound
        val zReach = height * sineBound + SLEEVE_DEPTH * 1.5
        val sleeveY0 = y - tiltRise - if (lean > PI / 2) height else 0.0

        val shadowX = x + .16 + y * .4
        val shadowZ = z - .06 - y * .3 + tilt.value * .4
        val shadowHalfX = abs(SLEEVE_WIDTH + .22 + y * .5) / 2
        val shadowHalfZ = abs(SLEEVE_DEPTH + .2 + lean * .9 + y * .5) / 2
        return camera.includes(
            min(x - SLEEVE_WIDTH / 2, shadowX - shadowHalfX),
            min(sleeveY0, .002),
            min(z - zReach, shadowZ - shadowHalfZ),
            max(x + SLEEVE_WIDTH / 2, shadowX + shadowHalfX),
            max(y + height + tiltRise, .002),
            max(z + zReach, shadowZ + shadowHalfZ),
        )
    }
}

internal data class TextKey(val kind: AtlasKind, val id: String, val title: String, val number: Int)
internal enum class AtlasKind { Label, Title, Glyph }

internal class FieldSimulation {
    val neighbours = CaseNeighbours()
    private class SavedSelection(val selection: FieldSelection, val indices: Map<String, Int>, val rows: IntArray)

    val camera = FieldCamera()
    var key: String? = null
        private set
    private val emptyLayout = FieldLayout(FieldScene("", emptyList()))
    private var layout = emptyLayout
    val lanes get() = layout.lanes
    val cases get() = layout.cases
    val titles get() = layout.titles
    val glyphs get() = layout.glyphs
    val expanded get() = layout.expanded
    private val windowCases = ArrayList<FieldCase>(FIELD_INSTANCE_LIMIT)
    private val windowSpanX = FloatArray(FIELD_INSTANCE_LIMIT)
    private val windowSpanZ = FloatArray(FIELD_INSTANCE_LIMIT)
    private val windowOffsetX = DoubleArray(FIELD_INSTANCE_LIMIT)
    private val windowOffsetZ = DoubleArray(FIELD_INSTANCE_LIMIT)
    val activeCases: List<FieldCase> get() = if (expanded) windowCases else cases
    var merged = false
        private set
    private val saved = mutableMapOf<String, SavedSelection>()
    var lane = 0
        private set
    var row = 0
        private set
    var clock = 0.0
        private set
    var selectedAt = 0.0
        private set
    var bootAt = 0.0
        private set
    var waveAt = -10.0
        private set
    private var waveUp = false
    private val pulseLanes = IntArray(6)
    private val pulseRows = IntArray(6)
    private val pulseTimes = DoubleArray(6)
    private val pulseDistances = DoubleArray(6)
    private val pulseStrengths = DoubleArray(6)
    private var pulseFirst = 0
    private var pulseCount = 0
    private var lastInput = 0.0
    var reduced = false
    var laneGoal = 0.0
    var rowGoal = 0.0
    var overviewGoal = 0.0
    var depthGoal = 0.0
    var laneDrag = false
    var rowDrag = false
    var overviewDrag = false
    var depthDrag = false
    var railDrag = false
    val lanePos = FieldSpring()
    val rowPos = FieldSpring()
    val overview = FieldSpring()
    val overviewDepth = FieldSpring()
    val maxOverviewDepth get() = if (expanded) layout.overviewDepthLimit(lanePos.value) else 0.0
    val rail = FieldSpring()
    val spineLight = FieldSpring()
    private var project: String? = null
    private var track: String? = null
    private var playing = false
    private var current: FieldCase? = null
    var litCase: FieldCase? = null
        private set
    var streaming = false
        private set
    private var streamAt = -10.0
    var ambient = false
        private set

    fun forgetScene() {
        key = null
        layout = emptyLayout
        windowCases.clear()
        saved.clear()
        project = null
        track = null
        current = null
        litCase = null
        playing = false
        spineLight.snap(0.0)
        pulseFirst = 0
        pulseCount = 0
        clearDrag()
    }

    @JvmOverloads
    fun mount(scene: FieldScene, prepared: FieldLayout = FieldLayout(scene), assemblyLead: Double = 0.0): Boolean {
        val oldKey = key
        val same = oldKey == scene.key && lanes.isNotEmpty()
        save()
        val scopeChanged = oldKey?.substringBefore('|') != scene.key.substringBefore('|')
        if (scopeChanged) {
            // Restore public selection after crossing spaces and clear the private history when leaving it.
            if (oldKey?.substringBefore('|') == "hidden") saved.keys.removeAll { it.substringBefore('|') == "hidden" }
            litCase = null
            spineLight.snap(0.0)
        }
        val priorLitCase = litCase
        key = scene.key
        layout = prepared
        windowCases.clear()
        merged = false
        litCase = priorLitCase?.let { layout.caseAt(it.lane, it.row) }
        val restored = saved[scene.key]
        if (restored != null) {
            for ((id, index) in restored.indices) {
                val current = layout.laneIds[id] ?: continue
                val row = restored.rows[index]
                if (row >= 0) layout.remembered[current] = row
            }
        }
        updateNow()
        val wanted = scene.selection ?: restored?.selection
        val direct = wanted?.let { layout.laneIds[it.laneId] }
        val owned = wanted?.let { layout.locate(it.projectId ?: it.laneId, it.trackId) }
        lane = direct ?: owned?.lane ?: current?.lane ?: 0
        val selectedLane = lanes.getOrNull(lane)
        val foundRow = owned?.takeIf { it.lane == lane }?.row
        val defaultRow = if (wanted == null && current?.lane == lane) current?.row ?: 0 else 0
        row = (foundRow ?: layout.remembered.getOrNull(lane)?.takeIf { it >= 0 } ?: defaultRow)
            .coerceIn(0, max(0, (selectedLane?.items?.size ?: 0) - 1))
        if (selectedLane != null) layout.remembered[lane] = row
        laneGoal = lane.toDouble()
        rowGoal = row.toDouble()
        overviewGoal = 0.0
        depthGoal = 0.0
        lanePos.snap(laneGoal)
        rowPos.snap(rowGoal)
        overview.snap(0.0)
        overviewDepth.snap(0.0)
        rail.snap(laneGoal)
        clearDrag()
        pulseFirst = 0
        pulseCount = 0
        selectedAt = clock - if (same) 2 else 0
        bootAt = clock - if (same || scene.instant) 3.0 else assemblyLead
        lastInput = clock
        waveAt = -10.0
        waveUp = false
        streamAt = -10.0
        streaming = false
        return scopeChanged
    }

    private fun save() {
        val oldKey = key ?: return
        val selected = lanes.getOrNull(lane) ?: return
        val item = selected.items[row]
        saved[oldKey] = SavedSelection(FieldSelection(selected.id, item.id, item.projectId), layout.laneIds, layout.remembered)
    }

    fun select(nextLane: Int, nextRow: Int, ripple: Boolean) {
        if (lanes.isEmpty()) return
        val l = nextLane.coerceIn(0, lanes.lastIndex)
        val r = nextRow.coerceIn(0, lanes[l].items.lastIndex)
        if (l == lane && r == row) return
        if (l != lane && (layout.hasGaps(l) || layout.hasGaps(lane))) {
            rowPos.value = layout.rowAtZ(l, rowZ(lane, rowPos.value))
        }
        lane = l
        row = r
        selectedAt = clock
        layout.remembered[l] = r
        if (ripple) pulse()
    }

    fun pulse() {
        if (reduced) return
        val next = (pulseFirst + pulseCount) % pulseTimes.size
        pulseLanes[next] = lane
        pulseRows[next] = row
        pulseTimes[next] = clock
        if (pulseCount == pulseTimes.size) pulseFirst = (pulseFirst + 1) % pulseTimes.size
        else pulseCount++
    }

    fun touch() { lastInput = clock }

    fun clearDrag() {
        laneDrag = false
        rowDrag = false
        overviewDrag = false
        depthDrag = false
        railDrag = false
    }

    fun setNow(project: String?, track: String?, playing: Boolean) {
        if (this.project != project || this.track != track) {
            this.project = project
            this.track = track
            updateNow()
        }
        this.playing = playing
    }

    private fun updateNow() { current = layout.locate(project, track) }

    fun rowZ(lane: Int, row: Double) = layout.rowZ(lane, row)

    fun rememberedRow(lane: Int): Int = max(0, layout.remembered[lane])

    fun coverAt(lane: Int, z: Double): String? {
        if (lane !in lanes.indices) return null
        val last = layout.laneStart(lane) + lanes[lane].items.lastIndex
        return cases[min(layout.lowerAtZ(lane, z), last)].cover
    }

    fun spanX(index: Int) = if (merged) windowSpanX[index] else 1f
    fun spanZ(index: Int) = if (merged) windowSpanZ[index] else 1f
    fun offsetX(index: Int) = if (merged) windowOffsetX[index] else 0.0
    fun offsetZ(index: Int) = if (merged) windowOffsetZ[index] else 0.0

    fun step(dt: Double): Boolean {
        clock += dt
        val fast = if (reduced) 3 else 1
        if (!laneDrag) lanePos.damp(laneGoal, 9.0 * fast, dt)
        if (!rowDrag) rowPos.damp(rowGoal, 12.0 * fast, dt)
        if (!overviewDrag) overview.damp(overviewGoal, 7.0, dt)
        val depthLimit = if (expanded) maxOverviewDepth else 0.0
        if (expanded) depthGoal = depthGoal.coerceIn(0.0, depthLimit)
        if (!depthDrag) overviewDepth.damp(depthGoal, 9.0, dt)
        if (expanded) {
            val depth = overviewDepth.value.coerceIn(0.0, depthLimit)
            if (depth != overviewDepth.value) overviewDepth.snap(depth)
        }
        val framing = camera.stepFrame(dt)
        updateCamera()
        selectWindow()
        val playingCase = if (playing) current else null
        spineLight.damp(if (playingCase != null) 1.0 else 0.0, 6.0, dt)
        if (playingCase != null) litCase = playingCase
        while (pulseCount > 0 && clock - pulseTimes[pulseFirst] >= 3.2) {
            pulseFirst = (pulseFirst + 1) % pulseTimes.size
            pulseCount--
        }
        for (i in 0 until pulseCount) {
            val p = (pulseFirst + i) % pulseTimes.size
            val age = clock - pulseTimes[p]
            pulseDistances[p] = age * 9
            pulseStrengths[p] = .05 * smooth(age / .15) * exp(-age * 1.4)
        }
        val quiet = clock - lastInput
        val idle = if (reduced) 0.0 else clamp((quiet - 3) / 4) * clamp((50 - quiet) / 5)
        val boot = clock - bootAt
        val over = overview.value
        var busy = framing || abs(lanePos.value - laneGoal) > .001 || abs(rowPos.value - rowGoal) > .001 ||
            abs(over - overviewGoal) > .001 || abs(overviewDepth.value - depthGoal) > .001 ||
            pulseCount > 0 || boot < 2.5 || laneDrag || rowDrag || overviewDrag || depthDrag
        val aim = laneGoal.coerceIn(0.0, max(0, lanes.size - 1).toDouble())
        if (reduced) rail.snap(aim) else rail.damp(aim, if (railDrag) 50.0 else 14.0, dt)
        busy = busy || abs(rail.value - aim) > .002
        if (railDrag || abs(lanePos.velocity) > 5) streamAt = clock
        val wasStreaming = streaming
        streaming = clock - streamAt < .12
        busy = busy || wasStreaming && !streaming
        val cur = rowPos.value
        val fillOut = smooth(over / .75)
        val t = clock - selectedAt
        val tiltRate = if (reduced) 60.0 else 15.0
        val liftRate = if (reduced) 60.0 else 20.0
        val tiltDecay = exp(-tiltRate * dt)
        val liftDecay = exp(-liftRate * dt)
        val breatheFast = clock * PI / 4
        val breatheSlow = clock * PI * 2 / 13
        val active = activeCases
        for (index in active.indices) {
            val sleeve = active[index]
            val inLane = sleeve.lane == lane
            val selected = inLane && sleeve.row == row && sleeve.real
            var tiltGoal = 0.0
            if (inLane && over < .999) {
                val d = cur - sleeve.row
                tiltGoal = .5 * smooth((d - .3) / .45) - .07 * smooth((-d - .2) / 1.2)
                if (d > .3) tiltGoal -= min(.1, (d - 1) * .012)
            } else if (sleeve.lane in lanes.indices && over < .999) {
                val r = rememberedRow(sleeve.lane)
                tiltGoal = .5 * smooth((r - sleeve.row - .3) / .45) * .9
            }
            if (selected) tiltGoal = -.2 * smooth((t - .1) / .5)
            tiltGoal *= 1 - over
            var liftGoal = if (selected) (.05 * smooth(t / .1) + .4 * smooth((t - .12) / .34) +
                .06 * smooth((t - .46) / 1.1)) * (1 - over) else 0.0
            if (selected && rowDrag) liftGoal *= .45
            if (expanded && sleeve.steppedAt.isFinite() && clock - sleeve.steppedAt > .5) {
                sleeve.tilt.snap(tiltGoal)
                sleeve.lift.snap(liftGoal)
            } else {
                sleeve.tilt.damp(tiltGoal, tiltRate, dt, tiltDecay)
                sleeve.lift.damp(liftGoal, liftRate, dt, liftDecay)
            }
            sleeve.steppedAt = clock
            busy = busy || abs(sleeve.tilt.value - tiltGoal) > .002 || abs(sleeve.lift.value - liftGoal) > .002
            var ripple = 0.0
            for (i in 0 until pulseCount) {
                val p = (pulseFirst + i) % pulseTimes.size
                val dx = (sleeve.lane - pulseLanes[p]) * 3.2
                val dr = (sleeve.row - pulseRows[p]).toDouble()
                val phase = sqrt(dr * dr + dx * dx) - pulseDistances[p]
                ripple += pulseStrengths[p] * cos(phase * .62) * exp(-(phase * phase) / (3.2 * 3.2))
            }
            val breathe = if (idle == 0.0) 0.0 else idle *
                (.012 * sin(breatheFast + sleeve.row * .3 - sleeve.lane * .45) +
                    .005 * sin(breatheSlow - sleeve.row * .17 + sleeve.lane * .3))
            sleeve.y = sleeve.lift.value + ripple + breathe
            val dx = (sleeve.lane - lane) * 2.6
            val dr = (sleeve.row - row).toDouble()
            val grow = if (reduced || boot >= layout.latestAssembly) 1.0 else {
                val distance = sqrt(dr * dr + dx * dx)
                back((boot - .05 - (if (expanded) min(25.0, distance) else distance) * .028) / .62)
            }
            sleeve.grow = if (sleeve.real) grow else grow * (1 - fillOut)
        }
        if (over > .1 && !waveUp) {
            waveUp = true
            waveAt = clock
        } else if (over < .04) waveUp = false
        busy = busy || clock - waveAt < 1.6 && over > .05 ||
            abs(spineLight.value - (if (playingCase != null) 1 else 0)) > .002
        ambient = idle > 0 || over > .9 && !reduced
        return busy
    }

    fun updateCamera() {
        camera.update(lanePos.value, rowZ(lane, rowPos.value), overview.value, lanes.size, layout.widestZ, overviewDepth.value)
    }

    private fun selectWindow() {
        if (!expanded) return
        camera.measureFootprint()
        windowCases.clear()
        merged = false
        val start = max(layout.firstLane, floor((camera.minX - 1.8) / LANE).toInt())
        val end = min(layout.lastLane, ceil((camera.maxX + 1.8) / LANE).toInt())
        if (end < start) return
        val laneStride = (end - start + LANE_BUDGET) / LANE_BUDGET
        val laneCount = (end - start) / laneStride + 1
        val rowBudget = FIELD_INSTANCE_LIMIT / laneCount
        val front = camera.maxZ + 1.8
        val back = camera.minZ - 1.8
        var l = start
        while (l <= end) {
            val first = layout.lowerAtZ(l, front)
            val last = min(layout.laneEnd(l), layout.lowerAtZ(l, back) + 1)
            if (last > first) {
                val rowStride = (last - first + rowBudget - 1) / rowBudget
                val adjacentX = (min(l + laneStride - 1, end) - l) * LANE
                val offsetX = adjacentX / 2
                val spanX = (1 + adjacentX / SLEEVE_WIDTH).toFloat()
                merged = merged || spanX > 1f
                var i = first
                while (i < last) {
                    val index = windowCases.size
                    val sleeve = cases[i]
                    val behindZ = if (rowStride == 1) 0.0 else sleeve.z - cases[min(i + rowStride, last) - 1].z
                    val spanZ = (1 + behindZ / SLEEVE_DEPTH).toFloat()
                    windowOffsetX[index] = offsetX
                    windowOffsetZ[index] = -behindZ / 2
                    windowSpanX[index] = spanX
                    windowSpanZ[index] = spanZ
                    merged = merged || spanZ > 1f
                    windowCases.add(sleeve)
                    i += rowStride
                }
            }
            l += laneStride
        }
    }

    private companion object {
        const val LANE_BUDGET = 32
    }
}

private val cjk = Regex("[\\u2E80-\\u9FFF\\uF900-\\uFAFF\\uFF00-\\uFFEF\\u3000-\\u303F\\uAC00-\\uD7AF]")
private val uppercase = Regex("[A-Z]")
private val letter = Regex("[A-Za-z]")
private val endsWithLetter = Regex("[A-Za-z]$")

internal fun clipAnnotation(text: String): String {
    var units = 0.0
    val out = StringBuilder()
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        val ch = String(Character.toChars(cp))
        val w = when {
            cjk.matches(ch) -> 1.0
            ch == " " -> .3
            uppercase.matches(ch) -> .72
            else -> .56
        }
        if (units + w > 11) {
            val at = out.lastIndexOf(' ')
            if (endsWithLetter.containsMatchIn(out) && letter.matches(ch) && at > out.length * .4) out.setLength(at)
            break
        }
        units += w
        out.append(ch)
        i += Character.charCount(cp)
    }
    return out.toString().removeSuffix("…").trimEnd()
}
