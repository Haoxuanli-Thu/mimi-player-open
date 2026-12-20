package app.mimi.player.field.render

import android.opengl.GLES30.*
import android.os.Trace

/** QA draw timings. A full ring skips sampling until the GPU retires an older query. */
internal class FieldGpuTiming private constructor(private val queries: IntArray) {
    private val frames = LongArray(queries.size)
    private val value = IntArray(1)
    private var read = 0
    private var queued = 0

    fun poll() {
        if (queued == 0) return
        glGetQueryObjectuiv(queries[read], GL_QUERY_RESULT_AVAILABLE, value, 0)
        if (value[0] == 0) return
        glGetIntegerv(GPU_DISJOINT, value, 0)
        if (value[0] != 0) {
            queued = 0
            Trace.setCounter("mimi:field:gpu-disjoint", frames[read])
            return
        }
        glGetQueryObjectuiv(queries[read], GL_QUERY_RESULT, value, 0)
        // Android exposes the unsigned 32-bit query getter. Saturated durations are invalid.
        val duration = value[0].toLong() and 0xffffffffL
        if (duration > 0L && duration < 0xffffffffL) {
            Trace.setCounter("mimi:field:gpu-frame-id", frames[read])
            Trace.setCounter("mimi:field:gpu-ns", duration)
        }
        read = (read + 1) % queries.size
        queued--
    }

    fun begin(frameId: Long): Boolean {
        if (queued == queries.size) return false
        if (queued == 0) glGetIntegerv(GPU_DISJOINT, value, 0)
        val write = (read + queued) % queries.size
        frames[write] = frameId
        glBeginQuery(TIME_ELAPSED, queries[write])
        return true
    }

    fun end() {
        glEndQuery(TIME_ELAPSED)
        queued++
    }

    fun reset() { queued = 0 }

    fun release() = glDeleteQueries(queries.size, queries, 0)

    companion object {
        private const val TIME_ELAPSED = 0x88BF
        private const val GPU_DISJOINT = 0x8FBB
        private const val QUERY_COUNTER_BITS = 0x8864

        fun create(): FieldGpuTiming? {
            val extensions = glGetString(GL_EXTENSIONS).orEmpty()
            if ("GL_EXT_disjoint_timer_query" !in extensions) return null
            val value = IntArray(1)
            glGetQueryiv(TIME_ELAPSED, QUERY_COUNTER_BITS, value, 0)
            if (glGetError() != GL_NO_ERROR || value[0] == 0) return null
            val ids = IntArray(8)
            glGenQueries(ids.size, ids, 0)
            if (glGetError() == GL_NO_ERROR && ids.all { it != 0 }) return FieldGpuTiming(ids)
            glDeleteQueries(ids.size, ids, 0)
            return null
        }
    }
}
