package app.mimi.player.field.render

import android.opengl.GLES30.*
import androidx.compose.ui.graphics.Color
import app.mimi.player.ui.press.PressColors
import app.mimi.player.ui.press.PressTint
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal class FieldPalette(isDark: Boolean) {
    private val colors = if (isDark) PressColors.Dark else PressColors.Light
    val dark = if (isDark) 1f else 0f
    val bg = colors.canvas.rgb()
    val paper = colors.paper.rgb()
    val ink = colors.ink.rgb()
    val inset = colors.inset.rgb()
    val sec = colors.sec.rgb()
    val hair = colors.hair.rgb()
    private val tints = FieldTint.entries.map { PressTint.valueOf(it.name).colors(isDark).tint.rgb() }

    fun tint(lane: FieldLane?) = if (lane == null) sec else tints[lane.tint.ordinal]

    private fun Color.rgb() = floatArrayOf(red, green, blue)
}

internal class FieldGl(val atlases: FieldAtlases) {
    private val finish = ShelfFinish()
    private val floor = Program(FieldShaders.FLOOR_VS, FieldShaders.FLOOR_FS)
    private val shadow = Program(FieldShaders.SHADOW_VS, FieldShaders.SHADOW_FS)
    private val cases = Program(FieldShaders.CASE_VS, FieldShaders.CASE_FS)
    private val mergedCases = Program(mergedCaseShader(), FieldShaders.CASE_FS)
    private val mergedShadow = Program(mergedShadowShader(), FieldShaders.SHADOW_FS)
    private val plate = Program(FieldShaders.TYPE_VS, FieldShaders.TYPE_FS)
    private val glyph = Program(FieldShaders.GLYPH_VS, FieldShaders.GLYPH_FS)
    val tabComposite = FieldTabComposite()
    private val programs = arrayOf(floor, shadow, cases, mergedShadow, mergedCases, plate, glyph)
    private val vaos = IntArray(5).also { glGenVertexArrays(it.size, it, 0) }
    private val buffers = IntArray(7).also { glGenBuffers(it.size, it, 0) }
    private val instanceBuffer get() = buffers[4]
    private val titleBuffer get() = buffers[5]
    private val glyphBuffer get() = buffers[6]

    private var frame = 0L
    private val instanceData = floats(FIELD_INSTANCE_LIMIT * INSTANCE_FLOATS)
    private var visibleInstances = 0
    val instanceCount get() = visibleInstances
    private val floorData = floats(12)
    private val translatedVp = FloatArray(16)
    private var drawVp = translatedVp
    private var drawnHeaderPx = 0
    private var floorX = 0f
    private var floorZ = 0f
    private val plateData = floats(8 * 8)
    private val glyphData = floats(24 * 12)
    val annotationHits = FieldAnnotationHits()
    private val plateSlots = arrayOfNulls<FieldAtlas.Slot>(8)
    private val plateLanes = IntArray(8)
    private var plates = 0

    init {
        val quad = floatArrayOf(-.5f, -.5f, .5f, -.5f, .5f, .5f, -.5f, -.5f, .5f, .5f, -.5f, .5f)
        val corners = FloatArray(18) { if (it % 3 == 2) 0f else quad[it / 3 * 2 + it % 3] }
        staticBuffer(buffers[0], ShelfJewel.vertices)
        staticBuffer(buffers[1], quad)
        staticBuffer(buffers[2], FloatArray(quad.size) { quad[it] * 280 })
        staticBuffer(buffers[3], corners)

        glBindVertexArray(vaos[CASES])
        glBindBuffer(GL_ARRAY_BUFFER, buffers[0])
        attrib(0, 3, ShelfJewel.STRIDE, 0)
        attrib(1, 3, ShelfJewel.STRIDE, 3)
        attrib(2, 2, ShelfJewel.STRIDE, 6)
        attrib(3, 1, ShelfJewel.STRIDE, 8)
        glBindBuffer(GL_ARRAY_BUFFER, instanceBuffer)
        for (i in 0..3) attrib(4 + i, 4, INSTANCE_FLOATS, i * 4, true)
        attrib(8, 2, INSTANCE_FLOATS, 16, true)
        attrib(9, 1, INSTANCE_FLOATS, 18, true)

        glBindVertexArray(vaos[SHADOW])
        glBindBuffer(GL_ARRAY_BUFFER, buffers[1])
        attrib(0, 2, 2, 0)
        glBindBuffer(GL_ARRAY_BUFFER, instanceBuffer)
        attrib(4, 4, INSTANCE_FLOATS, 0, true)
        attrib(5, 4, INSTANCE_FLOATS, 4, true)
        attrib(8, 2, INSTANCE_FLOATS, 16, true)

        glBindVertexArray(vaos[PLATE])
        glBindBuffer(GL_ARRAY_BUFFER, buffers[3])
        attrib(0, 3, 3, 0)
        glBindBuffer(GL_ARRAY_BUFFER, titleBuffer)
        attrib(4, 4, 8, 0, true)
        attrib(5, 4, 8, 4, true)

        glBindVertexArray(vaos[GLYPH])
        glBindBuffer(GL_ARRAY_BUFFER, buffers[3])
        attrib(0, 3, 3, 0)
        glBindBuffer(GL_ARRAY_BUFFER, glyphBuffer)
        for (i in 0..2) attrib(4 + i, 4, 12, i * 4, true)

        glBindVertexArray(vaos[FLOOR])
        glBindBuffer(GL_ARRAY_BUFFER, buffers[2])
        attrib(0, 2, 2, 0)
        glBindVertexArray(0)

        configureSleeves(cases)
        configureSleeves(mergedCases)
        glUseProgram(plate.id)
        plate.integer("uTitles", 2)
        plate.pair("uSlotGrid", atlases.titles.gridX, atlases.titles.gridY)
        glUseProgram(glyph.id)
        glyph.integer("uGlyphs", 3)
        glyph.scalar("uSlots", atlases.glyphs.gridY)
        val error = glGetError()
        check(error == GL_NO_ERROR) { "Field GL setup failed (0x${error.toString(16)})" }
    }

    private fun configureSleeves(program: Program) {
        glUseProgram(program.id)
        program.integer("uCovers", 0)
        program.integer("uAtlas", 1)
        program.integer("uThumbs", 4)
        program.integer("uFinish", ShelfFinish.UNIT)
        program.pair("uSlotGrid", atlases.labels.gridX, atlases.labels.gridY)
    }

    fun warmFirstView(view: FieldWarmup, clock: Double, palette: FieldPalette, enqueue: Boolean = true): Boolean {
        var ready = true
        val nextFrame = frame + 1
        for (i in view.fullCovers.indices) {
            val key = atlases.prints.resolve(view.fullCovers[i], palette.dark == 1f)
            if (enqueue) atlases.covers.request(key, 100.0 - i, clock, nextFrame, stream = false, warmup = true)
            if (!atlases.covers.resolved(key)) ready = false
        }
        for (i in view.fullCovers.size until view.covers.size) {
            val key = atlases.prints.resolve(view.covers[i], palette.dark == 1f)
            if (atlases.covers.ready(key) != null) continue
            if (enqueue) atlases.thumbs.request(key, 100.0 - i, clock, nextFrame, stream = false, warmup = true)
            if (!atlases.thumbs.resolved(key)) ready = false
        }
        if (atlases.hasFonts && view.title != null) {
            if (enqueue) atlases.titles.request(view.title, 100.0, clock, nextFrame, stream = false, warmup = true)
            if (!atlases.titles.resolved(view.title)) ready = false
        }
        if (enqueue) {
            atlases.covers.dispatch(2)
            atlases.thumbs.dispatch(2)
            atlases.titles.dispatch(2)
        }
        return ready
    }

    private var liftedCase: FieldHit? = null
    private var returningCase: FieldHit? = null

    private fun hidden(lane: Int, row: Int) =
        (liftedCase?.lane == lane && liftedCase?.row == row) || (returningCase?.lane == lane && returningCase?.row == row)

    fun prepare(state: FieldSimulation, palette: FieldPalette, dt: Double, lifted: FieldHit? = null, returning: FieldHit? = null): Boolean {
        returningCase = returning
        liftedCase = lifted
        frame++
        val clock = state.clock
        val streaming = state.streaming
        val focus = state.lanePos.value
        val cursor = state.rowPos.value
        val fillH = if (state.lanes.size <= 4) .6f else .76f
        val fillOut = smooth(state.overview.value / .75)
        val fillGhost = if (state.lanes.size <= 4) .4 else 0.0
        val filler = max(fillOut, fillGhost).toFloat()
        val picked = clamp((clock - state.selectedAt) / .4).toFloat()
        var fading = false
        val active = state.activeCases
        val fullResolution = !state.expanded || state.camera.height / (2 * FieldCamera.TAN_HALF * state.camera.distance) > 128
        instanceData.clear()
        visibleInstances = 0
        for (i in active.indices) {
            val sleeve = active[i]
            val l = sleeve.lane
            val distance = abs(l - focus)
            val lane = state.lanes.getOrNull(l)
            val row = sleeve.row
            if (hidden(l, row)) continue
            val coverKey = sleeve.cover?.let { atlases.prints.resolve(it, palette.dark == 1f) }
            val layer = if (sleeve.real && fullResolution && distance < 4.5) {
                atlases.covers.request(coverKey, -distance, clock, frame, streaming)
            } else null
            val thumb = if (sleeve.real && layer == null) {
                if (state.expanded) atlases.thumbs.request(coverKey, -distance, clock, frame, false)
                else atlases.thumbs.ready(coverKey)
            } else null
            val label = if (sleeve.real && distance < 2.2 && atlases.hasFonts && lane != null &&
                abs(row - if (l == state.lane) cursor else state.rememberedRow(l).toDouble()) < 13
            ) atlases.labels.request(sleeve.label, -distance - abs(row - cursor) * .01, clock, frame, streaming) else null
            if (label != null) {
                label.shown = min(1.0, label.shown + dt * 3.5)
                fading = fading || label.shown < 1
            }
            val spanX = state.spanX(i)
            val spanZ = state.spanZ(i)
            if (spanX == 1f && spanZ == 1f && !sleeve.inView(state.camera, fillH.toDouble())) continue
            visibleInstances++
            val selected = l == state.lane && row == state.row
            instanceData.put((l * LANE + state.offsetX(i) + state.neighbours.shift(l)).toFloat()).put((sleeve.z + state.offsetZ(i)).toFloat())
                .put(sleeve.y.toFloat()).put((sleeve.tilt.value + state.neighbours.tilt(l, row)).toFloat())
            instanceData.put(sleeve.grow.toFloat()).put(layer?.index?.toFloat() ?: -1f)
                .put(label?.index?.toFloat() ?: -1f).put(label?.shown?.toFloat() ?: 0f)
            instanceData.put(palette.tint(lane)).put(if (sleeve.real) clamp(1 - distance).toFloat() else 0f)
            instanceData.put(if (sleeve.real) 0f else fillH)
                .put(if (!sleeve.real) filler else if (selected) picked else 0f)
                .put(thumb?.index?.toFloat() ?: -1f)
                .put(if (!sleeve.real) sleeve.seed.toFloat() else if (sleeve === state.litCase) state.spineLight.value.toFloat() else 0f)
                .put(spanX).put(spanZ).put(label?.u1?.toFloat() ?: 0f)
        }
        instanceData.flip()
        plates = 0
        val plateStart = max(0, ceil(focus - 3.5).toInt())
        val plateEnd = min(state.lanes.lastIndex, floor(focus + 3.5).toInt())
        if (atlases.hasFonts) for (l in plateStart..plateEnd) {
            val distance = abs(l - focus)
            if (distance > 3.5) continue
            val slot = atlases.titles.request(state.titles[l], -distance, clock, frame, streaming) ?: continue
            slot.shown = min(1.0, slot.shown + dt * 3)
            fading = fading || slot.shown < 1
            plateSlots[plates] = slot
            plateLanes[plates++] = l
        }
        if (state.expanded) prefetchWindow(state, fullResolution, palette) else pumpThumbnails(state, palette)
        if (!streaming) atlases.covers.dispatch(2)
        atlases.labels.dispatch(if (state.reduced) 24 else 6)
        atlases.titles.dispatch(if (state.reduced) 8 else 2)
        if (state.overview.value > .02) atlases.glyphs.dispatch(2)
        return fading
    }

    private fun prefetchWindow(state: FieldSimulation, fullResolution: Boolean, palette: FieldPalette) {
        val projectedLane = (state.lanePos.value + state.lanePos.velocity * .18).roundToInt().coerceIn(0, state.lanes.lastIndex)
        val projectedDepth = state.camera.target[2] -
            (state.rowPos.velocity * ROW * (1 - smooth(state.overview.value)) + state.overviewDepth.velocity) * .18
        for (offset in -3..3) {
            val lane = projectedLane + offset
            val priority = .75 - abs(offset)
            val cover = state.coverAt(lane, projectedDepth)?.let { atlases.prints.resolve(it, palette.dark == 1f) }
            atlases.thumbs.request(cover, priority, state.clock, frame, false)
            if (fullResolution && !state.streaming && abs(offset) <= 2) {
                atlases.covers.request(cover, priority, state.clock, frame, false)
            }
        }
        atlases.thumbs.dispatch(2)
    }

    private fun pumpThumbnails(state: FieldSimulation, palette: FieldPalette) {
        if (!atlases.thumbs.idle() || !atlases.thumbs.canAdd() || state.lanes.isEmpty()) return
        val from = state.lanePos.value.roundToInt().coerceIn(0, state.lanes.lastIndex)
        fun pending(key: String?) =
            key?.let { atlases.prints.resolve(it, palette.dark == 1f) }?.takeIf { atlases.thumbs.missing(it) }
        fun missing(index: Int): String? {
            val lane = state.lanes.getOrNull(index) ?: return null
            pending(lane.cover)?.let { return it }
            for (section in lane.sections) pending(section.cover)?.let { return it }
            for (item in lane.items) pending(item.cover)?.let { return it }
            return null
        }
        for (d in state.lanes.indices) {
            val key = missing(from - d) ?: if (d > 0) missing(from + d) else null
            if (key == null) continue
            atlases.thumbs.request(key, -d.toDouble(), state.clock, frame, false)
            atlases.thumbs.dispatch(1)
            break
        }
    }

    fun draw(
        state: FieldSimulation,
        before: FieldPalette,
        after: FieldPalette,
        themeStart: Double,
        offsetPx: Float = 0f,
        retainClip: Boolean = false,
    ): Int {
        val camera = state.camera
        drawVp = camera.vp
        if (offsetPx != 0f) {
            camera.vp.copyInto(translatedVp)
            val clipX = 2 * offsetPx / camera.width
            for (column in 0..12 step 4) translatedVp[column] += clipX * translatedVp[column + 3]
            drawVp = translatedVp
        }
        val themeMix = clamp((state.clock - themeStart) / .9).toFloat()
        glViewport(0, 0, camera.width, camera.height)
        val a = before.bg
        val b = after.bg
        glClearColor(a[0] + (b[0] - a[0]) * themeMix, a[1] + (b[1] - a[1]) * themeMix, a[2] + (b[2] - a[2]) * themeMix, 1f)
        glColorMask(true, true, true, true)
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        // Keep the header on opaque paper while independently composited page layers crossfade.
        if (!retainClip) drawnHeaderPx = ceil(camera.headerBottomPx).toInt()
        val header = drawnHeaderPx.coerceIn(0, camera.height)
        val clipped = header > 0 || offsetPx != 0f
        if (clipped) {
            val left = ceil(max(0f, offsetPx)).toInt()
            val right = floor(min(camera.width.toFloat(), camera.width + offsetPx)).toInt()
            glEnable(GL_SCISSOR_TEST)
            glScissor(left, 0, (right - left).coerceAtLeast(0), camera.height - header)
        }
        // Match the WebGL drawing buffer's alpha:false contract. Source alpha still blends RGB.
        glColorMask(true, true, true, false)
        glEnable(GL_DEPTH_TEST)
        glDepthFunc(GL_LEQUAL)
        glDisable(GL_CULL_FACE)

        use(floor, state, before, after, themeStart)
        positionFloor(state)
        glBindVertexArray(vaos[FLOOR])
        glDrawArrays(GL_TRIANGLES, 0, 6)

        streamBuffer(instanceBuffer, instanceData)
        glEnable(GL_BLEND)
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
        glDepthMask(false)
        use(if (state.merged) mergedShadow else shadow, state, before, after, themeStart)
        glBindVertexArray(vaos[SHADOW])
        glDrawArraysInstanced(GL_TRIANGLES, 0, 6, visibleInstances)
        glDepthMask(true)
        glDisable(GL_BLEND)
        glEnable(GL_CULL_FACE)

        use(if (state.merged) mergedCases else cases, state, before, after, themeStart)
        atlases.covers.bind()
        atlases.labels.bind()
        atlases.thumbs.bind()
        finish.bind()
        glBindVertexArray(vaos[CASES])
        glDrawArraysInstanced(GL_TRIANGLES, 0, ShelfJewel.opaqueCount, visibleInstances)
        // Glass is premultiplied and depth-tested against every instance, including neighbours.
        glEnable(GL_BLEND)
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        glDrawArraysInstanced(GL_TRIANGLES, ShelfJewel.opaqueCount, ShelfJewel.GLASS_VERTICES, visibleInstances)
        glDisable(GL_BLEND)

        var drawCalls = 4
        val titles = placards(state, after)
        if (titles > 0) {
            drawCalls++
            glEnable(GL_BLEND)
            glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
            glDepthMask(false)
            glDisable(GL_CULL_FACE)
            use(plate, state, before, after, themeStart)
            atlases.titles.bind()
            plate.scalar("uDpr", camera.density.toFloat())
            streamBuffer(titleBuffer, plateData)
            glBindVertexArray(vaos[PLATE])
            glDrawArraysInstanced(GL_TRIANGLES, 0, 6, titles)
            glDepthMask(true)
            glDisable(GL_BLEND)
            glEnable(GL_CULL_FACE)
        }

        val glyphs = annotations(state)
        if (glyphs > 0) {
            drawCalls++
            glEnable(GL_BLEND)
            glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
            glDepthMask(false)
            glDisable(GL_CULL_FACE)
            use(glyph, state, before, after, themeStart)
            atlases.glyphs.bind()
            streamBuffer(glyphBuffer, glyphData)
            glBindVertexArray(vaos[GLYPH])
            glDrawArraysInstanced(GL_TRIANGLES, 0, 6, glyphs)
            glDepthMask(true)
            glDisable(GL_BLEND)
            glEnable(GL_CULL_FACE)
        }

        glBindVertexArray(0)
        if (clipped) glDisable(GL_SCISSOR_TEST)
        return drawCalls
    }

    private fun positionFloor(state: FieldSimulation) {
        val target = state.camera.target
        val x = if (state.expanded) (target[0] / 128).roundToInt() * 128f else 0f
        val z = if (state.expanded) (target[2] / 128).roundToInt() * 128f else 0f
        if (floorX == x && floorZ == z) return
        floorX = x
        floorZ = z
        val left = x - 140
        val right = x + 140
        val back = z - 140
        val front = z + 140
        floorData.clear()
        floorData.put(left).put(back).put(right).put(back).put(right).put(front)
        floorData.put(left).put(back).put(right).put(front).put(left).put(front)
        floorData.flip()
        glBindBuffer(GL_ARRAY_BUFFER, buffers[2])
        glBufferSubData(GL_ARRAY_BUFFER, 0, floorData.remaining() * Float.SIZE_BYTES, floorData)
    }

    private fun placards(state: FieldSimulation, palette: FieldPalette): Int {
        val blend = smooth(state.overview.value / .4)
        val boot = clamp((state.clock - state.bootAt - .4) / .6)
        if (blend >= .999 || boot <= 0) return 0
        val rowFade = (1 - smooth((state.rowPos.value - 1.8) / 2.2)) * (1 - state.neighbours.amount)
        plateData.clear()
        var count = 0
        for (i in 0 until plates) {
            val slot = plateSlots[i] ?: continue
            val l = plateLanes[i]
            val distance = abs(l - state.lanePos.value)
            val opacity = (1 - smooth(distance / 3.2) * .92) * slot.shown * boot * (1 - blend) * rowFade
            if (opacity < .01) continue
            plateData.put((l * LANE).toFloat()).put(slot.index.toFloat()).put(opacity.toFloat()).put(slot.lines.toFloat())
            plateData.put(palette.tint(state.lanes[l])).put(clamp(1 - distance).toFloat())
            count++
        }
        plateData.flip()
        return count
    }

    private fun annotations(state: FieldSimulation): Int {
        annotationHits.clear()
        val progress = smooth(state.overview.value)
        if (progress < .02 || state.lanes.isEmpty() || !atlases.hasFonts) return 0
        glyphData.clear()
        val centre = state.lanePos.value
        val low = max(0, floor(centre - 7).toInt())
        val high = min(state.lanes.lastIndex, ceil(centre + 7).toInt())
        val camera = state.camera
        var count = 0
        for (l in low..high) {
            val slot = atlases.glyphs.request(state.glyphs[l], -abs(l - centre), state.clock, frame, state.streaming) ?: continue
            val wave = if (state.reduced) 1.0 else clamp((state.clock - state.waveAt - .05 - abs(l - state.lane) * .05) / .62)
            if (wave <= 0) continue
            val selected = l == state.lane
            val stamp = if (state.reduced) 1.0 else .86 + .14 * back(wave)
            val aspect = (slot.u1 - slot.u0) * 1024 / 128
            val hh0 = min(ANNOT_HH, ANNOT_HW / aspect)
            val hh = hh0 * stamp
            val hw = hh * aspect
            val cx = l * LANE - .5 + hh0 * aspect * .98
            val cz = .4 + hh0 + (l and 1) * (2 * hh0 + .1) - state.overviewDepth.value
            val defocus = if (selected) 0.0 else (abs(cx - state.lane * LANE) * .16 + .12).coerceIn(0.0, .85)
            val alpha = smooth(wave) * progress * (1 - state.neighbours.amount)
            glyphData.put(cx.toFloat()).put(.003f).put(cz.toFloat()).put(alpha.toFloat())
                .put(hw.toFloat()).put(hh.toFloat()).put(slot.index.toFloat()).put(if (selected) 1f else 0f)
                .put(slot.u0.toFloat()).put(slot.u1.toFloat()).put(defocus.toFloat()).put(0f)
            count++
            if (alpha > .35) {
                val x0 = camera.screenX(cx - hw, 0.0, cz + hh)
                val y0 = camera.screenY(cx - hw, 0.0, cz + hh)
                val x1 = camera.screenX(cx + hw, 0.0, cz - hh)
                val y1 = camera.screenY(cx + hw, 0.0, cz - hh)
                val xPad = 6 * camera.density
                val yPad = 8 * camera.density
                annotationHits.add(l, state.rememberedRow(l),
                    min(x0, x1) - xPad, max(x0, x1) + xPad, min(y0, y1) - yPad, max(y0, y1) + yPad)
            }
        }
        glyphData.flip()
        // All requests above share a bounded background rasterization budget.
        atlases.glyphs.dispatch(2)
        return count
    }

    private fun use(p: Program, state: FieldSimulation, a: FieldPalette, b: FieldPalette, start: Double) {
        glUseProgram(p.id)
        val camera = state.camera
        p.matrix("uVP", drawVp)
        p.triple("uEye", camera.eye[0].toFloat(), camera.eye[1].toFloat(), camera.eye[2].toFloat())
        p.triple("uSel", (state.lane * LANE).toFloat(), .5f, state.rowZ(state.lane, state.rowPos.value).toFloat())
        p.scalar("uTime", state.clock.toFloat())
        p.scalar("uThemeStart", start.toFloat())
        p.scalar("uDarkA", a.dark)
        p.scalar("uDarkB", b.dark)
        val fog = camera.distance * (1.0 - CaseMaterial.FOG_PULL * state.neighbours.amount)
        p.scalar("uFogNear", (fog * .95).toFloat())
        p.scalar("uFogFar", (fog * 2.3).toFloat())
        p.rgb("uBgA", a.bg); p.rgb("uBgB", b.bg)
        p.rgb("uPaperA", a.paper); p.rgb("uPaperB", b.paper)
        p.rgb("uInkA", a.ink); p.rgb("uInkB", b.ink)
        p.rgb("uInsetA", a.inset); p.rgb("uInsetB", b.inset)
        p.rgb("uSecA", a.sec); p.rgb("uSecB", b.sec)
        p.rgb("uHairA", a.hair); p.rgb("uHairB", b.hair)
    }

    fun release() {
        tabComposite.release()
        finish.release()
        atlases.release()
        glDeleteBuffers(buffers.size, buffers, 0)
        glDeleteVertexArrays(vaos.size, vaos, 0)
        for (program in programs) glDeleteProgram(program.id)
    }

    companion object {
        private const val FLOOR = 0
        private const val SHADOW = 1
        private const val CASES = 2
        private const val PLATE = 3
        private const val GLYPH = 4
        private const val INSTANCE_FLOATS = 19
    }
}

/** Retains one resolved outgoing color buffer, with no pixel transfer to the CPU. */
internal class FieldTabComposite {
    private val program = Program(TAB_VS, TAB_FS)
    private val texture = IntArray(1)
    private val target = IntArray(1)
    private val priorTarget = IntArray(1)
    private var width = 0
    private var height = 0

    private fun resize(width: Int, height: Int) {
        if (this.width == width && this.height == height) return
        if (texture[0] == 0) {
            glGenTextures(1, texture, 0)
            glGenFramebuffers(1, target, 0)
        }
        bindTexture()
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, null)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, priorTarget, 0)
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, target[0])
        glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture[0], 0)
        val status = glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER)
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, priorTarget[0])
        check(status == GL_FRAMEBUFFER_COMPLETE) { "Field tab snapshot framebuffer is incomplete" }
        this.width = width
        this.height = height
    }

    fun capture(width: Int, height: Int) {
        resize(width, height)
        glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, priorTarget, 0)
        val source = priorTarget[0]
        glBindFramebuffer(GL_READ_FRAMEBUFFER, source)
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, target[0])
        glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL_COLOR_BUFFER_BIT, GL_NEAREST)
        glBindFramebuffer(GL_FRAMEBUFFER, source)
    }

    fun draw(outgoingX: Float, outgoingAlpha: Float, incomingAlpha: Float, paper: FloatArray) {
        glDisable(GL_DEPTH_TEST)
        glDisable(GL_CULL_FACE)
        glEnable(GL_BLEND)
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        glColorMask(true, true, true, false)
        bindTexture()
        glUseProgram(program.id)
        program.integer("uOutgoing", 5)
        program.scalar("uOffset", outgoingX / width)
        program.pair("uAlpha", outgoingAlpha, incomingAlpha)
        program.rgb("uPaper", paper)
        glBindVertexArray(0)
        glDrawArrays(GL_TRIANGLES, 0, 3)
        glDisable(GL_BLEND)
    }

    private fun bindTexture() {
        glActiveTexture(GL_TEXTURE5)
        glBindTexture(GL_TEXTURE_2D, texture[0])
    }

    fun discard() {
        if (texture[0] == 0) return
        glDeleteFramebuffers(1, target, 0)
        glDeleteTextures(1, texture, 0)
        target[0] = 0
        texture[0] = 0
        width = 0
        height = 0
    }

    fun release() {
        discard()
        glDeleteProgram(program.id)
    }

    private companion object {
        const val TAB_VS = """#version 300 es
out vec2 uv;
void main() {
    uv = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
    gl_Position = vec4(2.0 * uv - 1.0, 0.0, 1.0);
}"""
        const val TAB_FS = """#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D uOutgoing;
uniform vec2 uAlpha;
uniform float uOffset;
uniform vec3 uPaper;
out vec4 color;
void main() {
    float x = uv.x - uOffset;
    float oldAlpha = uAlpha.x * step(0.0, x) * step(x, 1.0);
    float paperAlpha = (1.0 - oldAlpha) * (1.0 - uAlpha.y);
    vec3 oldColor = texture(uOutgoing, vec2(x, uv.y)).rgb;
    color = vec4(oldColor * oldAlpha + uPaper * paperAlpha, oldAlpha + paperAlpha);
}"""
    }
}

// Only the XL fallback program consumes spans. Normal scenes continue to use the original shader strings.
private fun mergedCaseShader() = FieldShaders.CASE_VS
    .replace("out vec3 vWorld;", "layout(location=8) in vec2 iSpan;\nout vec3 vWorld;")
    .replace("vec3(W, h * grow, D)", "vec3(W * iSpan.x, h * grow, D * iSpan.y)")
    .replace("D * .5 : -D * .5;", "D * .5 * iSpan.y : -D * .5 * iSpan.y;")

private fun mergedShadowShader() = FieldShaders.SHADOW_VS
    .replace("out vec2 vQ;", "layout(location=8) in vec2 iSpan;\nout vec2 vQ;")
    .replace("vec2 off =", "size *= iSpan;\n  vec2 off =")

private class Program(vertex: String, fragment: String) {
    val id = glCreateProgram()
    private val locations = HashMap<String, Int>()

    init {
        attach(GL_VERTEX_SHADER, vertex)
        attach(GL_FRAGMENT_SHADER, fragment)
        glLinkProgram(id)
        val status = IntArray(1)
        glGetProgramiv(id, GL_LINK_STATUS, status, 0)
        check(status[0] == GL_TRUE) { "Field shader link failed: ${glGetProgramInfoLog(id)}" }
    }

    private fun attach(type: Int, source: String) {
        val shader = glCreateShader(type)
        try {
            glShaderSource(shader, source)
            glCompileShader(shader)
            val status = IntArray(1)
            glGetShaderiv(shader, GL_COMPILE_STATUS, status, 0)
            check(status[0] == GL_TRUE) { "Field shader compile failed: ${glGetShaderInfoLog(shader)}" }
            glAttachShader(id, shader)
        } finally {
            glDeleteShader(shader)
        }
    }

    private inline fun Int.valid(write: (Int) -> Unit) { if (this >= 0) write(this) }
    private fun location(name: String) = locations.getOrPut(name) { glGetUniformLocation(id, name) }
    fun integer(name: String, value: Int) = location(name).valid { glUniform1i(it, value) }
    fun scalar(name: String, value: Float) = location(name).valid { glUniform1f(it, value) }
    fun pair(name: String, x: Float, y: Float) = location(name).valid { glUniform2f(it, x, y) }
    fun triple(name: String, x: Float, y: Float, z: Float) = location(name).valid { glUniform3f(it, x, y, z) }
    fun quad(name: String, x: Float, y: Float, z: Float, w: Float) = location(name).valid { glUniform4f(it, x, y, z, w) }
    fun rgb(name: String, rgb: FloatArray) = location(name).valid { glUniform3fv(it, 1, rgb, 0) }
    fun matrix(name: String, values: FloatArray) = location(name).valid { glUniformMatrix4fv(it, 1, false, values, 0) }
}

private fun floats(count: Int): FloatBuffer = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

private fun staticBuffer(id: Int, data: FloatArray) {
    val buffer = floats(data.size)
    buffer.put(data)
    buffer.flip()
    glBindBuffer(GL_ARRAY_BUFFER, id)
    glBufferData(GL_ARRAY_BUFFER, data.size * 4, buffer, GL_STATIC_DRAW)
}

private fun streamBuffer(id: Int, data: FloatBuffer) {
    glBindBuffer(GL_ARRAY_BUFFER, id)
    glBufferData(GL_ARRAY_BUFFER, data.remaining() * 4, data, GL_DYNAMIC_DRAW)
}

private fun attrib(location: Int, size: Int, stride: Int, offset: Int, instance: Boolean = false) {
    glEnableVertexAttribArray(location)
    glVertexAttribPointer(location, size, GL_FLOAT, false, stride * 4, offset * 4)
    if (instance) glVertexAttribDivisor(location, 1)
}
