package app.mimi.benchmark

import android.content.ComponentName
import android.content.Intent
import android.view.KeyCharacterMap
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMacrobenchmarkApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.util.Base64

/** Launches one real interaction and lets AndroidX record FrameTimingMetric and Perfetto. */
@OptIn(ExperimentalMacrobenchmarkApi::class)
class GateBenchmark {
    @get:Rule val benchmark = MacrobenchmarkRule()

    @Test fun gatePath() {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.containsKey("mimiGatePackage"))
        val packageName = requireNotNull(arguments.getString("mimiGatePackage"))
        val activity = requireNotNull(arguments.getString("mimiGateActivity"))
        val expected = json(arguments.getString("mimiGateExpected"))
        val destination = when {
            expected.has("description") -> By.desc(expected.getString("description"))
            expected.has("text") -> By.text(expected.getString("text"))
            else -> By.res(expected.getString("resourceId"))
        }
        if (expected.has("selected")) destination.selected(expected.getBoolean("selected"))
        val iterations = arguments.getString("mimiGateIterations")?.toInt() ?: 5
        val gesture = json(arguments.getString("mimiGateInput"))
        val extras = json(arguments.getString("mimiGateExtras"))
        val preparation = JSONArray(decode(arguments.getString("mimiGatePrepare"), "[]"))
        val settleMs = arguments.getString("mimiGateSettleMs")?.toLong() ?: 1_400L
        val component = requireNotNull(ComponentName.unflattenFromString(activity))
        require(component.packageName == packageName)
        require(iterations in 1..80 && settleMs in 1..15_000)

        benchmark.measureRepeated(
            packageName = packageName,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Ignore(),
            iterations = iterations,
            startupMode = null,
            setupBlock = {
                pressHome()
                val intent = Intent().setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                extras.keys().forEach { name -> intent.putExtra(name, extras.getString(name)) }
                startActivityAndWait(intent)
                for (i in 0 until preparation.length()) {
                    val step = preparation.getJSONObject(i)
                    perform(device, step)
                    Thread.sleep(step.optLong("waitMs", 650L))
                }
            },
            measureBlock = {
                perform(device, gesture)
                Thread.sleep(settleMs)
                val matched = device.wait(Until.hasObject(destination), 1_000L) ||
                    expected.optString("resourceId").takeIf(String::isNotEmpty)?.let { device.hasObject(By.desc(it)) } == true
                check(matched) { "Expected UI destination $expected" }
            },
        )
    }

    private fun decode(encoded: String?, fallback: String): String =
        encoded?.let { String(Base64.getUrlDecoder().decode(it), Charsets.UTF_8) } ?: fallback

    private fun json(encoded: String?): JSONObject = JSONObject(decode(encoded, "{}"))

    private fun perform(device: UiDevice, gesture: JSONObject) {
        val sequence = gesture.optJSONArray("sequence")
        if (sequence != null) {
            require(sequence.length() in 1..30)
            for (index in 0 until sequence.length()) {
                val step = sequence.getJSONObject(index)
                require(!step.has("sequence"))
                perform(device, step)
                Thread.sleep(step.optLong("waitMs", 70L))
            }
            return
        }
        if (gesture.has("text")) {
            val text = gesture.getString("text")
            require(text.matches(Regex("[a-zA-Z0-9 _-]{1,100}")))
            val events = requireNotNull(KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray()))
            val input = InstrumentationRegistry.getInstrumentation().uiAutomation
            events.forEach { check(input.injectInputEvent(it, true)) { "Android rejected a synthetic search key" } }
            return
        }
        val pinch = gesture.optJSONArray("pinch")
        if (pinch != null) {
            pinchField(pinch.getDouble(0).toFloat(), pinch.getDouble(1).toFloat(), pinch.getDouble(2).toFloat(),
                pinch.getDouble(3).toFloat(), pinch.getLong(4))
            return
        }
        val tap = gesture.optJSONArray("tap")
        if (tap != null) {
            check(device.click(tap.getInt(0), tap.getInt(1))) { "The benchmark tap was rejected" }
            return
        }
        val swipe = gesture.getJSONArray("swipe")
        check(device.swipe(swipe.getInt(0), swipe.getInt(1), swipe.getInt(2), swipe.getInt(3),
            (swipe.getInt(4) / 5).coerceAtLeast(1))) { "The benchmark swipe was rejected" }
    }
}
