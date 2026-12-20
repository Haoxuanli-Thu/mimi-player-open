package app.mimi.player.gates

import android.app.Activity
import android.app.Instrumentation
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.WindowRecomposerFactory
import androidx.compose.ui.platform.WindowRecomposerPolicy
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.test.platform.app.InstrumentationRegistry
import app.mimi.player.MainActivity
import app.mimi.player.core.LibraryStyle
import app.mimi.player.core.Preferences
import app.mimi.player.core.Space
import app.mimi.player.core.Theme
import app.mimi.player.field.render.FieldReplayFrame
import app.mimi.player.ui.shell.FieldReplayProbe
import java.io.File
import java.util.Base64
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Records synthetic field frames on the same frame grid as the legacy reference. */
@OptIn(InternalComposeUiApi::class)
class FieldFilmstripCapture {
    @Test fun capture() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        val token = args.getString("mimiFieldReplayToken")
        assumeTrue(token != null && token.matches(Regex("[a-f0-9-]{36}")))
        check(Build.HARDWARE in listOf("ranchu", "goldfish") && Process.myUid() / 100_000 == 10)
        val plan = JSONObject(String(Base64.getUrlDecoder().decode(requireNotNull(args.getString("mimiFieldReplayPlan"))), Charsets.UTF_8))
        val key = plan.getString("key")
        require(key.matches(Regex("(public|hidden)/field/(light|dark)/motion/(field-flip|field-lane-change|field-overview)")))
        val hidden = key.startsWith("hidden/")
        val stills = plan.optBoolean("stills")
        val theme = if (key.split('/')[2] == "dark") Theme.DARK else Theme.LIGHT
        val tickValues = plan.getJSONArray("requestedNs")
        val ticks = LongArray(tickValues.length(), tickValues::getLong)
        require(ticks.size == 121 && ticks.indices.all { ticks[it] == (it * 1_000_000_000.0 / 120).roundToLong() })
        val output = File(instrumentation.targetContext.cacheDir, "field-replay-$token")
        check(output.mkdir())

        val probe = FieldReplayProbe.open()
        val worker = HandlerThread("FieldFilmstripCopy").apply { start() }
        val androidUi = AndroidUiDispatcher.Main
        val clock = FieldComposeClock(checkNotNull(androidUi[MonotonicFrameClock]))
        WindowRecomposerPolicy.setFactory(WindowRecomposerFactory { view ->
            view.createLifecycleAwareWindowRecomposer(androidUi + clock)
        })
        var activity: Activity? = null
        var previousSettings: Preferences? = null
        try {
            val component = ComponentName(instrumentation.targetContext.packageName, "app.mimi.player.MainActivity")
            val intent = Intent().setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (!hidden) intent.putExtra("mimi.qa.scenario", "public-ost-field").putExtra("mimi.qa.theme", key.split('/')[2])
            val launched = instrumentation.startActivitySync(intent)
            activity = launched
            if (hidden) {
                val pin = requireNotNull(args.getString("mimiFieldReplayPin"))
                require(pin.matches(Regex("[0-9]{6}")))
                enterHiddenRoom(instrumentation, launched, pin)
                val core = (launched as MainActivity).mimiCore
                checkNotNull(withTimeoutOrNull(20_000L) { core.hidden.privacy.first { it.space == Space.HIDDEN } }) {
                    "The synthetic PIN was submitted but the core did not enter the hidden room"
                }
                previousSettings = core.settings.preferences.value
                core.settings.setTheme(theme)
                core.settings.setLibraryStyle(LibraryStyle.FIELD)
            }
            val renderer = withTimeout(20_000L) { probe.awaitRenderer() }
            val initialPose = withTimeoutOrNull(8_000L) {
                var snapshot = renderer.snapshot()
                while (snapshot == null) {
                    delay(25)
                    snapshot = renderer.snapshot()
                }
                snapshot
            }
            checkNotNull(initialPose) { "The QA field presented a scene token without publishing its pose" }
            delay(8500)
            renderer.setManualFrameClock(true)
            val clockOrigin = System.nanoTime()
            instrumentation.runOnMainSync { clock.manual = true }
            val driver = Gesture(instrumentation, launched, plan.getJSONObject("gesture"))
            val sampler = WindowFrames(instrumentation, launched, Handler(worker.looper), hidden)
            val text = FieldTextEvidence()
            fun recordText(name: String) {
                var result: JSONObject? = null
                instrumentation.runOnMainSync {
                    result = text.capture(launched.window.decorView, Rect(0, 72, 1272, 2628))
                }
                File(output, name).writeText(checkNotNull(result).toString())
            }
            val frames = JSONArray()
            var first: JSONObject? = null
            var latest: FieldReplayFrame? = null
            for ((index, time) in ticks.withIndex()) {
                driver.beforeFrame(index)
                val frame = checkNotNull(probe.stepFrame(time)) { "Missing replay acknowledgement for step $index" }
                check(frame.frameTimeNanos == time)
                instrumentation.waitForIdleSync()
                instrumentation.runOnMainSync { clock.sendFrame(clockOrigin + time) }
                instrumentation.waitForIdleSync()
                if (!stills || index == 0) awaitDraw(instrumentation, launched)
                if (index == 0) {
                    first = pose(frame)
                    val expected = plan.optJSONObject("selection")
                    check(expected == null || first.getJSONObject("selection").getString("itemId") == expected.getString("itemId")) {
                        "The native and legacy field replays start on different tracks"
                    }
                }
                if (!stills || index == 0) {
                    val name = String.format(Locale.ROOT, "%04d.png", index)
                    sampler.save(File(output, name))
                    val record = JSONObject().put("image", name).put("frameTimeNanos", frame.frameTimeNanos)
                        .put("presentedPose", JSONObject().put("overview", frame.frame.overviewPosition)
                            .put("lane", frame.frame.lane).put("row", frame.frame.row)
                            .put("yaw", frame.frame.yaw).put("distance", frame.frame.distance))
                    if (index == 0 || index == ticks.lastIndex) {
                        val sidecar = name.removeSuffix(".png") + ".text.json"
                        recordText(sidecar)
                        record.put("text", sidecar)
                        if (stills && index == 0) {
                            File(output, "floor.json").writeText(JSONObject().put("key", key)
                                .put("source", sampler.source).put("before", checkNotNull(first)).toString())
                        }
                    }
                    frames.put(record)
                }
                latest = frame
                driver.afterFrame(index)
            }
            if (key.endsWith("field-overview")) {
                for (index in ticks.size until 360) {
                    if (checkNotNull(latest).frame.overviewPosition >= .9995f) break
                    latest = checkNotNull(probe.stepFrame((index * 1_000_000_000.0 / 120).roundToLong()))
                }
                check(checkNotNull(latest).frame.overviewPosition >= .9995f) { "The overview did not settle" }
                instrumentation.waitForIdleSync()
                val settledTime = checkNotNull(latest).frameTimeNanos
                if (settledTime > ticks.last()) instrumentation.runOnMainSync { clock.sendFrame(clockOrigin + settledTime) }
                instrumentation.waitForIdleSync()
                awaitDraw(instrumentation, launched)
                sampler.save(File(output, "settled.png"))
                recordText("settled.text.json")
            }
            val beforePose = checkNotNull(first)
            val afterPose = pose(checkNotNull(latest))
            val beforeSelection = beforePose.getJSONObject("selection")
            val afterSelection = afterPose.getJSONObject("selection")
            if (key.endsWith("field-flip")) check(beforeSelection.getString("itemId") != afterSelection.getString("itemId"))
            if (key.endsWith("field-lane-change")) check(beforeSelection.getString("laneId") != afterSelection.getString("laneId"))
            val temporary = File(output, "capture.tmp")
            temporary.writeText(JSONObject().put("key", key).put("source", sampler.source)
                .put("before", beforePose).put("after", afterPose).put("frames", frames).toString())
            check(temporary.renameTo(File(output, "capture.json")))
        } finally {
            probe.close()
            val original = previousSettings
            val launched = activity as? MainActivity
            if (original != null && launched != null) {
                launched.mimiCore.settings.setLibraryStyle(original.libraryStyle)
                launched.mimiCore.settings.setTheme(original.theme)
            }
            activity?.let { opened -> instrumentation.runOnMainSync { opened.finish() } }
            WindowRecomposerPolicy.setFactory(WindowRecomposerFactory.LifecycleAware)
            worker.quitSafely()
        }
    }

    private class FieldComposeClock(private val physical: MonotonicFrameClock) : MonotonicFrameClock {
        private val replay = BroadcastFrameClock()
        @Volatile var manual = false
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R =
            (if (manual) replay else physical).withFrameNanos(onFrame)

        fun sendFrame(time: Long) = replay.sendFrame(time)
    }

    private fun pose(ack: FieldReplayFrame): JSONObject {
        val frame = ack.frame
        val item = checkNotNull(ack.selection) { "The presented field frame has no selected fixture track" }
        val selection = JSONObject().put("laneId", item.laneId).put("workId", item.projectId).put("itemId", item.trackId)
        val projection = JSONObject().put("lane", frame.lane).put("row", frame.row)
            .put("over", frame.overviewPosition).put("yaw", frame.yaw).put("dist", frame.distance)
            .put("width", frame.width).put("height", frame.height).put("visibleSleeves", ack.visibleSleeves)
            .put("frame", JSONObject().put("x0", 0).put("x1", frame.width / 3.0)
                .put("y0", ack.frameTopPx / 3.0).put("y1", ack.frameBottomPx / 3.0))
        return JSONObject().put("selection", selection).put("projection", projection)
    }

    private fun findComposeControl(view: View, predicate: (SemanticsNode) -> Boolean): SemanticsNode? {
        fun find(node: SemanticsNode): SemanticsNode? {
            if (predicate(node)) return node
            return node.children.firstNotNullOfOrNull(::find)
        }
        if (view is ViewRootForTest) find(view.semanticsOwner.unmergedRootSemanticsNode)?.let { return it }
        if (view is ViewGroup) {
            return (0 until view.childCount).firstNotNullOfOrNull { findComposeControl(view.getChildAt(it), predicate) }
        }
        return null
    }

    private suspend fun enterHiddenRoom(instrumentation: Instrumentation, activity: Activity, pin: String) {
        fun find(node: AccessibilityNodeInfo?, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
            if (node == null || !node.isVisibleToUser) return null
            if (predicate(node)) return node
            return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it), predicate) }
        }
        fun label(node: AccessibilityNodeInfo, value: String) = node.text?.toString() == value ||
            node.contentDescription?.toString() == value || node.viewIdResourceName == value
        fun click(node: AccessibilityNodeInfo?): Boolean = generateSequence(node) { it.parent }
            .firstOrNull { it.isClickable }?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        suspend fun await(label: String, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
            val node = withTimeoutOrNull(20_000L) {
                var found = find(instrumentation.uiAutomation.rootInActiveWindow, predicate)
                while (found == null) {
                    delay(120)
                    found = find(instrumentation.uiAutomation.rootInActiveWindow, predicate)
                }
                found
            }
            return checkNotNull(node) { "Hidden field setup could not find $label" }
        }
        check(click(await("the public Settings control") { label(it, "设置") }))
        delay(700)
        var entry: AccessibilityNodeInfo? = null
        repeat(13) {
            if (entry == null) {
                val root = instrumentation.uiAutomation.rootInActiveWindow
                entry = find(root) { label(it, "进入隐藏空间") }
                if (entry == null) {
                    val scroll = find(root) { it.isScrollable }
                    scroll?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    delay(380)
                }
            }
        }
        check(click(entry)) { "Hidden room entry is missing from native Settings" }
        val typed = withTimeoutOrNull(20_000L) {
            var entered = false
            while (!entered) {
                instrumentation.runOnMainSync {
                    val editor = findComposeControl(activity.window.decorView) {
                        it.config.getOrNull(SemanticsProperties.TestTag) == "mimi.unlock.pin"
                    }
                    entered = editor?.config?.getOrNull(SemanticsActions.SetText)?.action?.invoke(AnnotatedString(pin)) == true
                }
                if (!entered) delay(120)
            }
            entered
        }
        check(typed == true) { "Could not enter the synthetic PIN on the tagged native input" }
        instrumentation.waitForIdleSync()
        check(click(await("the native PIN submit control") { label(it, "mimi.unlock.submit") || label(it, "解锁") }))
    }

    private fun awaitDraw(instrumentation: Instrumentation, activity: Activity) {
        val committed = CountDownLatch(1)
        instrumentation.runOnMainSync {
            val root = activity.window.decorView
            root.viewTreeObserver.registerFrameCommitCallback { committed.countDown() }
            root.postInvalidateOnAnimation()
        }
        check(committed.await(5, TimeUnit.SECONDS)) { "Timed out waiting for the Compose frame commit" }
    }

    private inner class Gesture(private val instrumentation: Instrumentation, private val activity: Activity, private val plan: JSONObject) {
        private val pointer = plan.getString("type") == "pointer"
        private var downTime = 0L

        fun beforeFrame(index: Int) {
            if (!pointer) {
                if (index == plan.getInt("beforeFrame")) activateOverview()
                return
            }
            val first = plan.getInt("firstMoveBeforeFrame")
            val last = plan.getInt("lastMoveBeforeFrame")
            if (index in first..last) dispatch(MotionEvent.ACTION_MOVE, index, (index - first + 1).toFloat() / (last - first + 1))
            if (index == plan.getInt("upBeforeFrame")) dispatch(MotionEvent.ACTION_UP, index, 1f)
        }

        fun afterFrame(index: Int) {
            if (pointer && index == plan.getInt("downAfterFrame")) {
                downTime = SystemClock.uptimeMillis()
                dispatch(MotionEvent.ACTION_DOWN, index, 0f)
            }
        }

        private fun dispatch(action: Int, frame: Int, fraction: Float) {
            val x = 3 * (plan.getDouble("xCss") + fraction * plan.getDouble("dxCss"))
            val y = 72 + 3 * (plan.getDouble("yCss") + fraction * plan.getDouble("dyCss"))
            val time = downTime + ((frame - 1).coerceAtLeast(0) * 1000.0 / 120).roundToLong()
            instrumentation.runOnMainSync {
                val origin = IntArray(2)
                activity.window.decorView.getLocationOnScreen(origin)
                val event = MotionEvent.obtain(downTime, time, action, (x - origin[0]).toFloat(), (y - origin[1]).toFloat(), 0)
                try {
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    activity.dispatchTouchEvent(event)
                } finally {
                    event.recycle()
                }
            }
        }

        private fun activateOverview() {
            var clicked = false
            instrumentation.runOnMainSync {
                val decor = activity.window.decorView
                val overview = findComposeControl(decor) {
                    it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("俯瞰全部") == true &&
                        SemanticsActions.OnClick in it.config
                } ?: findComposeControl(decor) {
                    val bounds = it.boundsInWindow
                    val pixel = androidx.compose.ui.geometry.Offset(377 * 3f, 72 + 741 * 3f)
                    bounds.contains(pixel) && bounds.width in 135f..155f && bounds.height in 135f..155f &&
                        SemanticsActions.OnClick in it.config
                }
                clicked = overview?.config?.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true
            }
            check(clicked) { "The app's overview action was unavailable in the settled native field" }
        }
    }

    private class WindowFrames(private val instrumentation: Instrumentation, private val activity: Activity,
        private val handler: Handler, private val hidden: Boolean) {
        var source = "pending"
            private set

        fun save(file: File) {
            if (hidden) {
                check(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            }
            val image = when (source) {
                "app-window-pixel-copy" -> copyWindow()
                "synthetic-hidden-secure-window" -> copyWindow()
                "synthetic-public-composed-screenshot" -> copyComposed()
                else -> {
                    val window = copyWindow()
                    if (hidden) {
                        val colors = HashSet<Int>()
                        for (y in 230..915 step 13) for (x in 36..1236 step 17) colors.add(window.getPixel(x, y))
                        check(colors.size >= 40) { "Secure PixelCopy did not include the synthetic field artwork" }
                        source = "synthetic-hidden-secure-window"
                        window
                    } else {
                        val composed = copyComposed()
                        if (sameField(window, composed)) {
                            source = "app-window-pixel-copy"
                            composed.recycle()
                            window
                        } else {
                            source = "synthetic-public-composed-screenshot"
                            window.recycle()
                            composed
                        }
                    }
                }
            }
            try {
                file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                image.recycle()
            }
        }

        private fun copyWindow(): Bitmap {
            val copy = Bitmap.createBitmap(1272, 2556, Bitmap.Config.ARGB_8888)
            var status = PixelCopy.ERROR_UNKNOWN
            val done = CountDownLatch(1)
            instrumentation.runOnMainSync {
                PixelCopy.request(activity.window, Rect(0, 72, 1272, 2628), copy, { code -> status = code; done.countDown() }, handler)
            }
            check(done.await(5, TimeUnit.SECONDS) && status == PixelCopy.SUCCESS) { "QA PixelCopy failed ($status)" }
            return copy
        }

        private fun copyComposed(): Bitmap {
            check(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE == 0)
            val screen = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            try {
                check(screen.width == 1272 && screen.height == 2772)
                return Bitmap.createBitmap(screen, 0, 72, 1272, 2556)
            } finally {
                screen.recycle()
            }
        }

        private fun sameField(one: Bitmap, other: Bitmap): Boolean {
            var sampled = 0
            var matches = 0
            val colors = HashSet<Int>()
            for (y in 230..915 step 23) for (x in 36..1236 step 29) {
                val a = one.getPixel(x, y)
                val b = other.getPixel(x, y)
                colors.add(b)
                if (intArrayOf(0, 8, 16).all { channel -> abs(((a shr channel) and 255) - ((b shr channel) and 255)) <= 6 }) matches++
                sampled++
            }
            check(colors.size >= 40) { "The composed reference lacks the synthetic field artwork" }
            return matches >= sampled * .98
        }
    }
}
