package app.mimi.player.field.render

import android.opengl.EGL14.*
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30.*
import android.view.Surface

internal class FieldEgl(private val inspectSampling: Boolean, private val preferMsaa: Boolean = true) {
    private var display: EGLDisplay = EGL_NO_DISPLAY
    private var context: EGLContext = EGL_NO_CONTEXT
    private var pbuffer: EGLSurface = EGL_NO_SURFACE
    private var window: EGLSurface = EGL_NO_SURFACE
    private lateinit var config: EGLConfig
    private var windowMsaa = false
    private val msaa = IntArray(3)
    private var width = 0
    private var height = 0
    val hasWindow get() = window != EGL_NO_SURFACE
    var windowSamples = -1
        private set
    var drawSamples = -1
        private set

    fun initialize() {
        display = eglGetDisplay(EGL_DEFAULT_DISPLAY)
        check(display != EGL_NO_DISPLAY) { "No EGL display" }
        requireEgl(eglInitialize(display, IntArray(2), 0, IntArray(2), 0), "initialize")
        val sampled = if (preferMsaa) chooseConfig(4) else null
        config = sampled ?: checkNotNull(chooseConfig(0)) { "No RGBA8 OpenGL ES 3 EGL config" }
        windowMsaa = sampled != null
        requireEgl(eglBindAPI(EGL_OPENGL_ES_API), "bind ES API")
        context = eglCreateContext(display, config, EGL_NO_CONTEXT, intArrayOf(EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE), 0)
        requireEgl(context != EGL_NO_CONTEXT, "create context")
        pbuffer = eglCreatePbufferSurface(display, config, intArrayOf(EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE), 0)
        requireEgl(pbuffer != EGL_NO_SURFACE, "create retained surface")
        requireEgl(eglMakeCurrent(display, pbuffer, pbuffer, context), "make retained surface current")
    }

    private fun chooseConfig(samples: Int): EGLConfig? {
        val attributes = intArrayOf(
            EGL_RENDERABLE_TYPE, 0x40, // EGL_OPENGL_ES3_BIT_KHR
            EGL_SURFACE_TYPE, EGL_WINDOW_BIT or EGL_PBUFFER_BIT,
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
            EGL_DEPTH_SIZE, 24, EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0, EGL_SAMPLES, samples,
            EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(32)
        val count = IntArray(1)
        requireEgl(eglChooseConfig(display, attributes, 0, configs, 0, configs.size, count, 0), "choose config")
        val value = IntArray(1)
        // EGL attributes are lower bounds. Use the actual four-sample format before considering other configs.
        return configs.take(count[0].coerceAtMost(configs.size)).filterNotNull().firstOrNull { candidate ->
            eglGetConfigAttrib(display, candidate, EGL_SAMPLES, value, 0) && value[0] == samples
        }
    }

    fun attach(surface: Surface): Boolean {
        detach()
        if (!surface.isValid) return false
        window = try {
            eglCreateWindowSurface(display, config, surface, intArrayOf(EGL_NONE), 0)
        } catch (error: IllegalArgumentException) {
            if (!surface.isValid) return false
            throw error
        }
        if (window == EGL_NO_SURFACE) {
            val error = eglGetError()
            if (error == EGL_BAD_NATIVE_WINDOW || error == EGL_BAD_SURFACE) return false
            throw FieldEglException("create window surface", error)
        }
        if (!eglMakeCurrent(display, window, window, context)) {
            val error = eglGetError()
            detach()
            if (error == EGL_BAD_NATIVE_WINDOW || error == EGL_BAD_SURFACE) return false
            throw FieldEglException("make window surface current", error)
        }
        requireEgl(eglSwapInterval(display, 1), "set vsync interval")
        if (inspectSampling) {
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            windowSamples = boundSamples()
            drawSamples = -1
        }
        return true
    }

    fun detach() {
        if (!hasWindow) return
        requireEgl(eglMakeCurrent(display, pbuffer, pbuffer, context), "return to retained surface")
        eglDestroySurface(display, window)
        window = EGL_NO_SURFACE
    }

    fun beginFrame(w: Int, h: Int) {
        if (windowMsaa) {
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
        } else if (w != width || h != height) {
            if (msaa[0] == 0) {
                glGenFramebuffers(1, msaa, 0)
                glGenRenderbuffers(2, msaa, 1)
            }
            glBindFramebuffer(GL_FRAMEBUFFER, msaa[0])
            glBindRenderbuffer(GL_RENDERBUFFER, msaa[1])
            glRenderbufferStorageMultisample(GL_RENDERBUFFER, 4, GL_RGBA8, w, h)
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, msaa[1])
            glBindRenderbuffer(GL_RENDERBUFFER, msaa[2])
            glRenderbufferStorageMultisample(GL_RENDERBUFFER, 4, GL_DEPTH_COMPONENT24, w, h)
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, msaa[2])
            check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) { "Field 4× MSAA buffer is incomplete" }
            width = w
            height = h
        } else glBindFramebuffer(GL_FRAMEBUFFER, msaa[0])
        if (inspectSampling && drawSamples < 0) drawSamples = boundSamples()
    }

    private fun boundSamples(): Int = IntArray(1).also { glGetIntegerv(GL_SAMPLES, it, 0) }[0]

    fun resolve(w: Int, h: Int) {
        if (!windowMsaa) {
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0)
            glBlitFramebuffer(0, 0, w, h, 0, 0, w, h, GL_COLOR_BUFFER_BIT, GL_NEAREST)
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
        }
    }

    fun present(): Boolean {
        if (eglSwapBuffers(display, window)) return true
        val error = eglGetError()
        if (error == EGL_BAD_SURFACE || error == EGL_BAD_NATIVE_WINDOW) {
            detach()
            return false
        }
        throw FieldEglException("swap", error)
    }

    fun clear(w: Int, h: Int, color: FloatArray) {
        if (w <= 0 || h <= 0) return
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glColorMask(true, true, true, true)
        glClearColor(color[0], color[1], color[2], 1f)
        glClear(GL_COLOR_BUFFER_BIT)
        present()
    }

    fun close() {
        if (display == EGL_NO_DISPLAY) return
        if (context != EGL_NO_CONTEXT) {
            if (msaa[0] != 0) {
                glDeleteFramebuffers(1, msaa, 0)
                glDeleteRenderbuffers(2, msaa, 1)
            }
            eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)
            if (window != EGL_NO_SURFACE) eglDestroySurface(display, window)
            if (pbuffer != EGL_NO_SURFACE) eglDestroySurface(display, pbuffer)
            eglDestroyContext(display, context)
        }
        // EGL_DEFAULT_DISPLAY is process-wide and may be shared with Android's UI renderer.
        eglReleaseThread()
        eglTerminate(display)
        display = EGL_NO_DISPLAY
        context = EGL_NO_CONTEXT
        pbuffer = EGL_NO_SURFACE
        window = EGL_NO_SURFACE
    }

    private fun requireEgl(success: Boolean, operation: String) {
        if (!success) throw FieldEglException(operation, eglGetError())
    }
}

internal class FieldEglException(operation: String, val error: Int) :
    IllegalStateException("Field EGL $operation failed (0x${error.toString(16)})")
