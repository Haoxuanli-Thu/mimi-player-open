package app.mimi.benchmark

import android.content.ComponentName
import android.content.Intent
import android.util.Base64
import android.util.Log
import androidx.benchmark.macro.ExperimentalMacrobenchmarkApi
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test

/** Collects ART rules from verified native UI journeys. Only startup() contributes DEX layout rules. */
@OptIn(ExperimentalMacrobenchmarkApi::class)
class MimiProfile {
    @get:Rule val profile = BaselineProfileRule()
    private val target = "app.mimi.player.community"
    private val arguments = InstrumentationRegistry.getArguments()

    @Test fun startup() = collect(true)
    @Test fun interactions() = collect(false)

    private fun collect(startup: Boolean) {
        val encoded = arguments.getString("mimiProfilePlan")
        assumeNotNull(encoded)
        val plan = JSONObject(String(Base64.decode(encoded, Base64.URL_SAFE), Charsets.UTF_8))
        val name = plan.getString("name")
        require(name.matches(Regex("[A-Za-z0-9_-]{1,64}")))
        profile.collect(
            packageName = target,
            maxIterations = 2,
            stableIterations = 1,
            strictStability = false,
            includeInStartupProfile = startup,
            outputFilePrefix = name,
        ) {
            pressHome()
            val intent = Intent().setComponent(ComponentName(target, "$target.MainActivity"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            plan.optJSONObject("extras")?.let { extras -> extras.keys().forEach { key -> intent.putExtra(key, extras.getString(key)) } }
            startActivityAndWait(intent)
            val steps = plan.getJSONArray("steps")
            for (i in 0 until steps.length()) step(device, steps.getJSONObject(i))
            Log.i("MimiProfile", "Completed $name, ${steps.length()} verified steps")
        }
    }

    private fun step(device: UiDevice, step: JSONObject) {
        val selector = when {
            step.has("res") -> By.res(step.getString("res"))
            step.has("desc") -> By.desc(step.getString("desc"))
            step.has("text") -> By.text(step.getString("text"))
            step.has("contains") -> By.textContains(step.getString("contains"))
            else -> null
        }
        if (selector != null) {
            if (step.has("selected")) selector.selected(step.getBoolean("selected"))
            val node = checkNotNull(device.wait(Until.findObject(selector), step.optLong("timeoutMs", 8000))) {
                "Missing destination $selector in $step"
            }
            if (step.optBoolean("click")) node.click()
        }
        step.optJSONArray("tap")?.let { check(device.click(it.getInt(0), it.getInt(1))) }
        step.optJSONArray("swipe")?.let {
            check(device.swipe(it.getInt(0), it.getInt(1), it.getInt(2), it.getInt(3), (it.getInt(4) / 5).coerceAtLeast(1)))
        }
        if (step.optBoolean("back")) device.pressBack()
        Thread.sleep(step.optLong("waitMs", 180))
    }
}
