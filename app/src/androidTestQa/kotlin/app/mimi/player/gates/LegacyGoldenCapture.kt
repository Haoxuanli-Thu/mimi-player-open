package app.mimi.player.gates

import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Copies only the instrumented test fixture's app window. The window flags stay intact. */
class LegacyGoldenCapture {
    @Test fun copyFixtureWindow() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val arguments = InstrumentationRegistry.getArguments()
        val session = arguments.getString("mimiGoldenSession")
        assumeTrue(session?.matches(Regex("[a-z0-9-]{8,64}")) == true)
        val prefix = "golden-$session"
        check(Build.HARDWARE in listOf("ranchu", "goldfish") && Process.myUid() >= 100_000)
        val context = instrumentation.targetContext
        val launch = Intent().setComponent(ComponentName(context.packageName, "app.mimi.player.MainActivity"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(launch)
        val copyVideo = arguments.getString("mimiGoldenVideo") == "true"
        val directory = context.cacheDir
        val ready = File(directory, "$prefix.ready")
        val command = File(directory, "$prefix.command")
        val worker = HandlerThread("GoldenWindowCopy").apply { start() }
        val handler = Handler(worker.looper)
        try {
            ready.writeText("ready")
            val cutoff = System.nanoTime() + TimeUnit.MINUTES.toNanos(8)
            while (System.nanoTime() < cutoff && !activity.isDestroyed) {
                if (!command.exists()) {
                    Thread.sleep(25)
                    continue
                }
                val nonce = command.readText().trim()
                command.delete()
                if (nonce == "stop") return
                require(nonce.matches(Regex("[a-z0-9-]{8,64}")))
                var bitmap: Bitmap? = null
                var result = PixelCopy.ERROR_UNKNOWN
                var secure = false
                val done = CountDownLatch(1)
                instrumentation.runOnMainSync {
                    val window = activity.window
                    secure = window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
                    val decor = window.decorView
                    val target = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
                    bitmap = target
                    PixelCopy.request(window, target, { code -> result = code; done.countDown() }, handler)
                }
                check(done.await(5, TimeUnit.SECONDS)) { "Timed out copying the QA window" }
                val image = requireNotNull(bitmap)
                val file = File(directory, "$prefix-$nonce.png")
                val videoLayers = JSONArray()
                if (copyVideo && result == PixelCopy.SUCCESS) {
                    val surfaces = mutableListOf<SurfaceView>()
                    instrumentation.runOnMainSync { visibleSurfaces(activity.window.decorView, surfaces) }
                    for (surface in surfaces) {
                        var overlay: Bitmap? = null
                        var copyResult = PixelCopy.ERROR_UNKNOWN
                        val position = IntArray(2)
                        val copied = CountDownLatch(1)
                        instrumentation.runOnMainSync {
                            surface.getLocationInWindow(position)
                            if (!surface.holder.surface.isValid || surface.width <= 0 || surface.height <= 0) {
                                copied.countDown()
                            } else {
                                val target = Bitmap.createBitmap(surface.width, surface.height, Bitmap.Config.ARGB_8888)
                                overlay = target
                                PixelCopy.request(surface, target, { code -> copyResult = code; copied.countDown() }, handler)
                            }
                        }
                        check(copied.await(5, TimeUnit.SECONDS)) { "Timed out copying the synthetic video surface" }
                        overlay?.let { layer ->
                            if (copyResult == PixelCopy.SUCCESS) Canvas(image).drawBitmap(layer, position[0].toFloat(), position[1].toFloat(), null)
                            videoLayers.put(JSONObject().put("code", copyResult).put("width", layer.width).put("height", layer.height))
                            layer.recycle()
                        }
                    }
                }
                if (result == PixelCopy.SUCCESS) FileOutputStream(file).use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                val status = File(directory, "$prefix-$nonce.json")
                val temp = File(directory, "$prefix-$nonce.tmp")
                temp.writeText(JSONObject().put("code", result).put("secure", secure)
                    .put("width", image.width).put("height", image.height).put("videoSurfaces", videoLayers).toString())
                check(temp.renameTo(status))
                image.recycle()
            }
        } finally {
            ready.delete()
            command.delete()
            worker.quitSafely()
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    private fun visibleSurfaces(view: View, output: MutableList<SurfaceView>) {
        if (!view.isShown) return
        if (view is SurfaceView) output.add(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) visibleSurfaces(view.getChildAt(index), output)
    }
}
