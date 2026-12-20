package app.mimi.player

import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.lifecycleScope
import app.mimi.player.core.LibraryStyle
import app.mimi.player.ui.press.preloadPressResources
import app.mimi.player.ui.public.PublicProjection
import app.mimi.player.ui.public.startPublicProjection
import app.mimi.player.ui.shell.FieldGate
import app.mimi.player.ui.shell.MimiNativeApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.future.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Scoped to this activity. A real placement still controls ReportDrawnWhen in the shell. */
internal class NativeLaunch(val projection: StateFlow<PublicProjection>) {
    val drawn = mutableStateOf(false)
}

internal val LocalNativeLaunch = staticCompositionLocalOf<NativeLaunch?> { null }

fun installNativeRoot(activity: MainActivity) {
    if (BuildConfig.BUILD_TYPE == "qa" && activity.intent.getStringExtra("mimi.qa.scenario") == "public-ost-field") {
        val dark = activity.intent.getStringExtra("mimi.qa.theme") == "dark"
        val classic = activity.intent.getStringExtra("mimi.qa.library") == "classic"
        activity.setContent { FieldGate(dark, classic) }
        return
    }
    val launch = NativeLaunch(startPublicProjection(activity.mimiCore, activity.lifecycleScope))
    activity.fullyDrawnReporter.addOnReportDrawnListener {
        // The reporter runs during draw. Let this frame reach HWUI before starting the store.
        activity.window.decorView.post(activity::onNativeDrawn)
        launch.drawn.value = true
    }
    activity.lifecycleScope.launch {
        val cookie = System.identityHashCode(activity)
        android.os.Trace.beginAsyncSection("mimi:startup:press-resources", cookie)
        try {
            withContext(Dispatchers.IO) { preloadPressResources(activity.applicationContext) }
        } finally {
            android.os.Trace.endAsyncSection("mimi:startup:press-resources", cookie)
        }
        // The navigator remembers the saved tab at construction. A cache miss must never
        // hold up the shell for the canonical JSON read. A 3D launch needs only the core rows.
        if (activity.startupIndexHit.await()) {
            val prefs = activity.mimiCore.settings.preferences.value
            if (prefs.libraryStyle == LibraryStyle.CLASSIC || !prefs.publicFieldVisible) {
                launch.projection.first { it.loaded }
            }
        }
        activity.setContent {
            CompositionLocalProvider(LocalNativeLaunch provides launch) {
                MimiNativeApp(activity.mimiCore, onPublicFrame = activity::acknowledgePublicFrame)
            }
        }
    }
}
