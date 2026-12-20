package app.mimi.benchmark

import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** External observer: a fresh target process must expose a visible real XL row. */
class RealShelfStartup {
    @Test
    fun cold() {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("mimiProbeRealShelf") == "true")
        val runner = InstrumentationRegistry.getInstrumentation()
        val ui = runner.uiAutomation
        fun read(pfd: ParcelFileDescriptor) =
            ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
        val user = read(ui.executeShellCommand("am get-current-user")).trim().toInt()
        require(user > 0)
        val target = "app.mimi.player.community"
        read(ui.executeShellCommand("input keyevent KEYCODE_HOME"))
        read(ui.executeShellCommand("am force-stop --user $user $target"))
        val goneBy = SystemClock.elapsedRealtime() + 5000
        while (ui.rootInActiveWindow?.packageName == target && SystemClock.elapsedRealtime() < goneBy) {
            SystemClock.sleep(16)
        }
        check(ui.rootInActiveWindow?.packageName != target) { "Previous target window still visible" }
        val label = arguments.getString("mimiExpectedRow") ?: "XL Game 001"
        val timeoutMs = arguments.getString("mimiShelfTimeoutMs")?.toLong() ?: 60_000L
        require(timeoutMs in 5_000..60_000)
        android.os.Trace.beginSection("mimi:probe:launch-public-shelf")
        val start = SystemClock.elapsedRealtimeNanos()
        android.os.Trace.endSection()
        val launch = ui.executeShellCommand("am start -W --user $user -n $target/.MainActivity")
        var visible = false
        while (SystemClock.elapsedRealtimeNanos() - start < timeoutMs * 1_000_000) {
            val root = ui.rootInActiveWindow
            if (
                root?.packageName == target &&
                    root.findAccessibilityNodeInfosByText(label).any {
                        it.isVisibleToUser && sequenceOf(it.text, it.contentDescription).any { value ->
                            value?.lineSequence()?.any { line -> line.trim() == label } == true
                        }
                    }
            ) {
                android.os.Trace.beginSection("mimi:probe:visible-public-row")
                visible = true
                android.os.Trace.endSection()
                break
            }
            SystemClock.sleep(16)
        }
        val elapsed = (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000.0
        runner.sendStatus(
            0,
            Bundle().apply {
                putString("mimiVisibleRow", if (visible) label else "")
                putString("mimiVisibleRowMs", elapsed.toString())
                putString("mimiLaunch", read(launch))
            },
        )
        assertTrue("Expected visible XL row $label", visible)
    }
}
