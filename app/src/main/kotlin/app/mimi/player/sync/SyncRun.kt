package app.mimi.player.sync

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Lifetime belongs to the process worker. Leaving Settings only detaches a reader. */
class SyncRun private constructor(
    private var pairing: String?,
    private var automaticContext: Context? = null,
    private val scheduled: Boolean = false,
) {
    val automaticCheck = automaticContext != null
    @Volatile private var fallback: SyncNotifications? = null
    private val meter = SyncMeter(SystemClock.elapsedRealtime())

    fun phase(phase: Phase, done: Long = 0, total: Long = 1) {
        meter.update(phase, done, total, SystemClock.elapsedRealtime())
        // A conditional check stays silent until the server returns a changed catalogue.
        if (phase == Phase.CATALOG) automaticContext?.let { context ->
            automaticContext = null
            attach(context, this)
        }
    }

    fun begin(step: Phase) = phase(step)
    fun available(works: Int, tracks: Int) = meter.available(works, tracks)
    fun paired() { pairing = null }

    fun finish(error: Exception?) {
        if (error == null) paired()
        meter.finish(error?.let(::syncReason).orEmpty(), SystemClock.elapsedRealtime())
    }

    private fun fallback(context: Context) {
        val publisher = SyncNotifications(context.applicationContext)
        publisher.prepare()
        fallback = publisher
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val mutable = MutableStateFlow<SyncProgress?>(null)
        val progress = mutable.asStateFlow()
        private var current: SyncRun? = null
        val retryCode get() = current?.pairing
        @JvmStatic fun active() = mutable.value?.running == true
        internal val details = MutableStateFlow(false)

        @JvmStatic
        fun start(context: Context, pairing: String?): SyncRun? =
            SyncRun(pairing).takeIf { attach(context, it) }

        @JvmStatic
        fun automatic(context: Context, scheduled: Boolean) =
            SyncRun(null, context.applicationContext, scheduled)

        @Synchronized
        internal fun notifyWithoutService(context: Context) {
            if (active()) current?.fallback(context)
        }

        @Synchronized
        private fun attach(context: Context, run: SyncRun): Boolean {
            if (active()) return false
            current = run
            mutable.value = run.meter.sample(SystemClock.elapsedRealtime())
            if (run.scheduled) {
                // JobScheduler owns this worker. A background FGS start is restricted.
                run.fallback(context)
            } else {
                try {
                    context.startForegroundService(Intent(context, SyncForegroundService::class.java))
                } catch (failure: RuntimeException) {
                    Log.w("MimiSync", "Foreground service unavailable", failure)
                    run.fallback(context)
                }
            }
            scope.launch {
                var last: SyncProgress? = null
                do {
                    delay(250)
                    val next = run.meter.sample(SystemClock.elapsedRealtime())
                    if (next != last) {
                        run.fallback?.publish(next)
                        mutable.value = next
                        last = next
                    }
                } while (next.running)
            }
            return true
        }

        @JvmStatic
        fun handleIntent(intent: Intent?) {
            if (intent?.action == SyncForegroundService.SHOW && mutable.value != null) details.value = true
        }

        @Synchronized
        fun dismiss() {
            if (mutable.value?.running != true) {
                current = null
                mutable.value = null
            }
        }
    }
}
