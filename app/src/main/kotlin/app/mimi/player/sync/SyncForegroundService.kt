package app.mimi.player.sync

import android.app.Service
import android.content.Intent
import android.os.PowerManager
import android.content.pm.ServiceInfo
import android.util.Log
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class SyncForegroundService : Service() {
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private var observer: Job? = null
    private lateinit var wake: PowerManager.WakeLock
    private val notifications by lazy { SyncNotifications(this) }

    override fun onCreate() {
        super.onCreate()
        wake = getSystemService(PowerManager::class.java)!!
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MIMI:LibrarySync")
        wake.acquire(6 * 60 * 60 * 1000L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        observer?.cancel()
        val initial = SyncRun.progress.value ?: SyncProgress()
        notifications.prepare()
        try {
            startForeground(SyncNotifications.ID, notifications.build(initial), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (failure: RuntimeException) {
            // Foreground eligibility may have changed between the request and this callback.
            Log.w("MimiSync", "Cannot promote library sync", failure)
            SyncRun.notifyWithoutService(applicationContext)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        observer = scope.launch {
            var last = initial
            val result = SyncRun.progress.first { progress ->
                if (progress?.running != true) return@first true
                if (progress != last) {
                    notifications.publish(progress)
                    last = progress
                }
                false
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            if (result != null) notifications.publish(result)
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf(startId) }
    override fun onBind(intent: Intent?) = null

    override fun onDestroy() {
        scope.cancel()
        if (wake.isHeld) wake.release()
        super.onDestroy()
    }

    companion object {
        const val SHOW = "app.mimi.player.SYNC_DETAILS"
    }
}
