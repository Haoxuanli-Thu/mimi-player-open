package app.mimi.benchmark

import android.content.ComponentName
import android.content.Intent
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMacrobenchmarkApi
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Use the identical binary and test arguments against each installed candidate. */
@OptIn(ExperimentalMacrobenchmarkApi::class, ExperimentalMetricApi::class)
class MimiStartupTiming {
    @get:Rule val benchmark = MacrobenchmarkRule()
    @Test fun cold() = measure(StartupMode.COLD)
    @Test fun warm() = measure(StartupMode.WARM)

    private fun measure(mode: StartupMode) {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("mimiCompareStartup") == "true")
        val target = "app.mimi.player.community"
        val iterations = args.getString("mimiStartupIterations")?.toInt() ?: 3
        require(iterations in 1..10)
        val settleMs = args.getString("mimiStartupSettleMs")?.toLong() ?: 0L
        require(settleMs in 0..15000)
        benchmark.measureRepeated(
            packageName = target,
            metrics = listOf(
                StartupTimingMetric(),
                TraceSectionMetric("mimi:startup:press-resources", TraceSectionMetric.Mode.First, "pressResources"),
                TraceSectionMetric("mimi:catalog:read-public-index", TraceSectionMetric.Mode.First, "publicIndex"),
                TraceSectionMetric("mimi:catalog:publish-public-index", TraceSectionMetric.Mode.Count, "publicIndexPublishes"),
            ),
            compilationMode = CompilationMode.Ignore(),
            iterations = iterations,
            startupMode = mode,
            setupBlock = { pressHome() },
        ) {
            startActivityAndWait(Intent().setComponent(ComponentName(target, "$target.MainActivity")))
            // Keep the trace open for a late reportFullyDrawn or asynchronous resource marker.
            if (settleMs > 0) android.os.SystemClock.sleep(settleMs)
        }
    }
}
