package app.mimi.player.field.ui

import android.app.Instrumentation
import android.content.ComponentName
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the foreground public field with input delivered by Android's input dispatcher. */
@RunWith(AndroidJUnit4::class)
class FieldPhysicalInputTest {
    private data class Selection(val game: String, val track: String?)
    private data class Point(val x: Float, val y: Float)

    @Test fun publicFieldRespondsToPhysicalGestures() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("mimiFieldPhysicalSmoke") == "true")
        check(Build.HARDWARE in listOf("ranchu", "goldfish") && Process.myUid() >= 100_000) {
            "Use the dedicated QA emulator user"
        }
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(
            Intent().setComponent(ComponentName(context.packageName, "app.mimi.player.MainActivity"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("mimi.qa.scenario", "public-ost-field")
                .putExtra("mimi.qa.theme", "light"),
        )
        try {
            val initial = awaitSelection(instrumentation, "initial public fixture") {
                it.game == "QA Game 0" && it.track == "QA Track 1"
            }
            // Let the shell finish mounting adjacent, parked field pages before delivering input.
            delay(4000)

            val gestures = PhysicalGestures(instrumentation)
            val start = Point(636f, 928f)
            gestures.swipe(start, Point(636f, 493f))
            val flipped = awaitSelection(instrumentation, "track flip from $initial") {
                it.game == initial.game && it.track != null && it.track != initial.track
            }

            gestures.swipe(start, Point(186f, 928f))
            val changedLane = awaitSelection(instrumentation, "lane swipe from $flipped") {
                it.game != flipped.game && it.track != null
            }

            gestures.tap(overviewButton(instrumentation))
            awaitSelection(instrumentation, "overview after eye tap") {
                it.game == changedLane.game && it.track == null
            }
            gestures.tap(overviewButton(instrumentation))
            awaitSelection(instrumentation, "floor after second eye tap") { it == changedLane }

            gestures.pinch(start)
            awaitSelection(instrumentation, "overview after pinch") {
                it.game == changedLane.game && it.track == null
            }
            gestures.tap(overviewButton(instrumentation))
            awaitSelection(instrumentation, "floor after pinch check") { it == changedLane }

            println("Public physical field passed. Flip $initial to $flipped. Lane $flipped to $changedLane. Eye and pinch overview passed.")
            verifyShell(instrumentation, gestures)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
        Unit
    }

    private suspend fun verifyShell(instrumentation: Instrumentation, gestures: PhysicalGestures) {
        val downs = AtomicInteger()
        FieldPointerAudit.onDown = { downs.incrementAndGet() }
        try {
            val blank = Point(636f, 1610f)
            val tabs = listOf(
                "ost" to gameName,
                "ambient" to Regex("雨声|海岸|室内底噪"),
                "favorites" to Regex("QA Album [0-9]+"),
            )
            for ((tab, laneName) in tabs) {
                fun isTab(node: AccessibilityNodeInfo) = node.viewIdResourceName?.endsWith("mimi.tab.$tab") == true
                fun activeLane(): String? = fieldLabel(instrumentation.uiAutomation.rootInActiveWindow, FieldLaneLabelTag)
                    ?.takeIf(laneName::matches)
                val target = awaitNode(instrumentation, "dock tab $tab", ::isTab)
                if (activeLane() == null) gestures.tap(target.touchCentre())
                awaitValue("selected dock and presented field after $tab") {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    val selected = findFresh(root, ::isTab)?.isSelected == true
                    if (selected && activeLane() != null) activeOverview(root) else null
                }
                val previous = downs.get()
                gestures.tap(blank)
                awaitValue("blank tap delivered to $tab") { downs.get().takeIf { it == previous + 1 } }
                check(activeLane() != null) { "Blank tap left the $tab field" }
            }
        } finally {
            FieldPointerAudit.onDown = null
        }

        // Favorites resolves to an album. Open it with the title itself, then return to the same lane.
        val title = awaitNode(instrumentation, "clickable field title") {
            it.viewIdResourceName?.endsWith(FieldLaneLabelTag) == true && it.isClickable
        }
        val selected = title.text?.toString()
        gestures.tap(title.touchCentre())
        awaitNode(instrumentation, "album back control") { it.contentDescription?.toString() == "返回" }
        gestures.back()
        awaitValue("return from field title") {
            val root = instrumentation.uiAutomation.rootInActiveWindow
            activeOverview(root)?.takeIf { fieldLabel(root, FieldLaneLabelTag) == selected }
        }

        val settings = awaitNode(instrumentation, "settings control") {
            it.contentDescription?.toString() == "设置"
        }
        gestures.tap(settings.touchCentre())
        awaitNode(instrumentation, "settings page") { it.text?.toString() == "设置" }
        gestures.tap(Point(28f, 900f))
        awaitNode(instrumentation, "settings after blank paper tap") { it.text?.toString() == "设置" }
        gestures.back()
        overviewButton(instrumentation)

        val playerTab = awaitNode(instrumentation, "now playing dock control") {
            it.viewIdResourceName?.endsWith("mimi.tab.now-playing") == true
        }
        gestures.tap(playerTab.touchCentre())
        fun sleepControl(node: AccessibilityNodeInfo) = node.contentDescription?.toString() == "睡眠定时"
        awaitNode(instrumentation, "player sleep control", ::sleepControl)
        gestures.tap(Point(28f, 900f))
        gestures.tap(awaitNode(instrumentation, "player after blank paper tap", ::sleepControl).touchCentre())

        fun sleepTitle(node: AccessibilityNodeInfo) = node.text?.toString() == "睡眠定时"
        val sheetHeader = awaitNode(instrumentation, "sleep sheet heading", ::sleepTitle).touchCentre()
        gestures.swipe(sheetHeader, Point(sheetHeader.x, (sheetHeader.y + 570f).coerceAtMost(2570f)))
        awaitValue("sleep sheet dismissed by physical drag") {
            val root = instrumentation.uiAutomation.rootInActiveWindow
            findFresh(root, ::sleepControl)?.takeIf { findFresh(root, ::sleepTitle) == null }
        }
        gestures.back()
        overviewButton(instrumentation)
        println("Warm-deck shell passed. Three dock tabs and blank field taps, settings Back, player opening, and sheet drag dismissal.")
    }

    private suspend fun awaitNode(
        instrumentation: Instrumentation,
        phase: String,
        matches: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo = awaitValue(phase) { findFresh(instrumentation.uiAutomation.rootInActiveWindow, matches) }

    private suspend fun <T : Any> awaitValue(phase: String, read: () -> T?): T {
        val result = withTimeoutOrNull(10_000L) {
            while (true) {
                read()?.let { return@withTimeoutOrNull it }
                delay(100)
            }
            error("Unreachable")
        }
        return checkNotNull(result) { "Physical input did not reach $phase" }
    }

    private fun AccessibilityNodeInfo.touchCentre(): Point {
        val bounds = Rect().also { getBoundsInScreen(it) }
        check(!bounds.isEmpty) { "Control has no touch bounds" }
        return Point(bounds.exactCenterX(), bounds.exactCenterY())
    }

    private suspend fun awaitSelection(
        instrumentation: Instrumentation,
        phase: String,
        accepted: (Selection) -> Boolean,
    ): Selection {
        var observed: Selection? = null
        val selection = withTimeoutOrNull(10_000L) {
            while (true) {
                val root = instrumentation.uiAutomation.rootInActiveWindow
                val game = fieldLabel(root, FieldLaneLabelTag)?.takeIf(gameName::matches)
                val track = fieldLabel(root, FieldTrackLabelTag)?.takeIf(trackName::matches)
                val current = game?.let { Selection(it, track) }
                if (current != null) {
                    observed = current
                    if (accepted(current)) return@withTimeoutOrNull current
                }
                delay(100)
            }
            error("Unreachable")
        }
        return checkNotNull(selection) { "No endpoint for $phase. Last field selection $observed" }
    }

    private fun fieldLabel(root: AccessibilityNodeInfo?, tag: String): String? = find(root) {
        it.viewIdResourceName?.endsWith(tag) == true && it.refresh() && it.isVisibleToUser
    }?.text?.toString()

    private suspend fun overviewButton(instrumentation: Instrumentation): Point =
        awaitValue("active overview button") {
            activeOverview(instrumentation.uiAutomation.rootInActiveWindow)
        }.touchCentre()

    private fun activeOverview(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? = findFresh(root) {
        it.viewIdResourceName?.endsWith(FieldOverviewButtonTag) == true
    }?.takeIf { it.isClickable && it.isEnabled }

    private fun find(node: AccessibilityNodeInfo?, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (node == null || !node.isVisibleToUser) return null
        if (matches(node)) return node
        for (index in 0 until node.childCount) find(node.getChild(index), matches)?.let { return it }
        return null
    }

    private fun findFresh(root: AccessibilityNodeInfo?, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? =
        find(root) { matches(it) && it.refresh() && it.isVisibleToUser && matches(it) }

    private class PhysicalGestures(private val instrumentation: Instrumentation) {
        fun back() {
            check(instrumentation.uiAutomation.injectInputEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK), true))
            check(instrumentation.uiAutomation.injectInputEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK), true))
        }

        fun tap(point: Point) {
            val down = SystemClock.uptimeMillis()
            inject(down, MotionEvent.ACTION_DOWN, point)
            SystemClock.sleep(35)
            inject(down, MotionEvent.ACTION_UP, point)
        }

        fun swipe(start: Point, end: Point) {
            val down = SystemClock.uptimeMillis()
            inject(down, MotionEvent.ACTION_DOWN, start)
            for (step in 1..24) {
                SystemClock.sleep(12)
                val fraction = step / 24f
                val point = Point(start.x + (end.x - start.x) * fraction, start.y + (end.y - start.y) * fraction)
                inject(down, MotionEvent.ACTION_MOVE, point)
            }
            inject(down, MotionEvent.ACTION_UP, end)
        }

        fun pinch(centre: Point) {
            fun left(radius: Float) = Point(centre.x - radius, centre.y)
            fun right(radius: Float) = Point(centre.x + radius, centre.y)
            val down = SystemClock.uptimeMillis()
            inject(down, MotionEvent.ACTION_DOWN, left(230f))
            SystemClock.sleep(16)
            inject(down, secondPointer(MotionEvent.ACTION_POINTER_DOWN), left(230f), right(230f))
            for (step in 1..20) {
                SystemClock.sleep(12)
                val radius = 230f - 160f * step / 20f
                inject(down, MotionEvent.ACTION_MOVE, left(radius), right(radius))
            }
            inject(down, secondPointer(MotionEvent.ACTION_POINTER_UP), left(70f), right(70f))
            inject(down, MotionEvent.ACTION_UP, left(70f))
        }

        private fun secondPointer(action: Int): Int = action or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

        private fun inject(down: Long, action: Int, vararg points: Point) {
            val pointers = Array(points.size) { index ->
                MotionEvent.PointerProperties().apply {
                    id = index
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                }
            }
            val coordinates = Array(points.size) { index ->
                MotionEvent.PointerCoords().apply {
                    x = points[index].x
                    y = points[index].y
                    pressure = 1f
                    size = 1f
                }
            }
            val event = MotionEvent.obtain(
                down, SystemClock.uptimeMillis(), action, points.size, pointers, coordinates,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
            )
            try {
                check(instrumentation.uiAutomation.injectInputEvent(event, true)) {
                    "Input dispatcher rejected action ${event.actionMasked}"
                }
            } finally {
                event.recycle()
            }
        }
    }

    private companion object {
        val gameName = Regex("QA Game [0-9]+")
        val trackName = Regex("QA Track [0-9]+")
    }
}
