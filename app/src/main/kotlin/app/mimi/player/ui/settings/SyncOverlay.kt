package app.mimi.player.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.mimi.player.core.RemoteCore
import app.mimi.player.sync.Phase
import app.mimi.player.sync.SyncNotifications
import app.mimi.player.sync.SyncProgress
import app.mimi.player.sync.SyncRun
import app.mimi.player.sync.duration
import app.mimi.player.ui.press.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Only a deliberate tap in the notification shade or the devices page opens a dialog. */
@Composable
internal fun SyncDetailsDialog(remote: RemoteCore) {
    val show by SyncRun.details.collectAsState()
    if (!show) return
    val state by SyncRun.progress.collectAsState()
    val p = state ?: return
    val scope = rememberCoroutineScope()
    val permission = rememberSyncPermission()
    var retryError by remember(p.phase) { mutableStateOf("") }
    fun close() { SyncRun.details.value = false }
    Dialog(onDismissRequest = ::close) {
        var entered by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { entered = true }
        val scale = animateFloatAsState(if (entered) 1f else .93f, PressSpring.spec(), label = "sync")
        Column(
            Modifier.fillMaxWidth().graphicsLayer { scaleX = scale.value; scaleY = scale.value }
                .pressSurface(PressSurface.Paper, 26.dp).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            PressText("电脑资料库", PressType.Meta, color = PressTheme.colors.sec)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                PressText(p.phase.title, PressType.Title, Modifier.weight(1f))
                if (p.running) PressText("${p.overall}%", PressType.Section)
            }
            if (p.running) ProgressBar(p)
            SyncNotificationHint(permission)
            if (p.phase == Phase.COMPLETE) {
                PressText(p.summary, PressType.Body)
            } else {
                if (p.reason.isNotEmpty()) PressText(p.reason, PressType.Body)
                if (retryError.isNotEmpty()) PressText(retryError, PressType.Meta)
                PressText(if (p.available > 0) "${p.available} 部作品已可播放"
                    else "本地作品可继续播放", PressType.Body)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PressPill(if (p.running) "后台同步" else if (p.phase == Phase.FAILED) "关闭" else "完成", {
                    close()
                    SyncRun.dismiss()
                }, Modifier.weight(1f), ink = p.phase != Phase.FAILED)
                if (p.phase == Phase.FAILED) {
                    PressPill("重试", {
                        permission.start {
                            scope.launch {
                                try {
                                    val code = SyncRun.retryCode
                                    if (code != null) remote.pair(code) else remote.sync()
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    retryError = "请检查设备连接"
                                }
                            }
                        }
                    }, Modifier.weight(1f), ink = true)
                }
            }
        }
    }
}

@Composable
private fun ProgressBar(p: SyncProgress) {
    val fill = PressTheme.tint.deep
    val line = PressTheme.colors.hair
    val fraction = animateFloatAsState(p.overall / 100f, PressSpring.spec(), label = "phase")
    Canvas(Modifier.fillMaxWidth().height(6.dp)) {
        val start = Offset(0f, center.y)
        drawLine(line, start, Offset(size.width, center.y), size.height, StrokeCap.Round)
        if (fraction.value > 0) drawLine(fill, start,
            Offset(size.width * fraction.value.coerceAtMost(1f), center.y), size.height, StrokeCap.Round)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        PressText(p.count, PressType.Meta)
        if (p.speed > 0) PressText(p.rate, PressType.Meta)
    }
    p.eta?.let { PressText("本阶段还需约 ${duration(it)}", PressType.Meta, color = PressTheme.colors.sec) }
}

@Composable
internal fun SyncStatusRow(progress: SyncProgress) {
    Column(Modifier.fillMaxWidth().pressSurface(PressSurface.Paper, PressRadii.card)
        .clickable(role = Role.Button) { SyncRun.details.value = true }.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PressText(progress.phase.title, PressType.Body, Modifier.weight(1f))
            if (progress.running) PressText("${progress.overall}%", PressType.Meta)
        }
        if (progress.running) ProgressBar(progress)
        else PressText(progress.reason.ifEmpty { progress.summary }, PressType.Meta)
    }
}

internal class SyncPermission(val notifications: SyncNotifications) {
    var pending: (() -> Unit)? by mutableStateOf(null)
    var blocked by mutableStateOf(false)
    var declined = false
    lateinit var start: (() -> Unit) -> Unit
}

@Composable
internal fun rememberSyncPermission(): SyncPermission {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val permission = remember(context) { SyncPermission(SyncNotifications(context)) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permission.declined = !granted
        permission.blocked = !granted || !permission.notifications.enabled
        val action = permission.pending
        permission.pending = null
        action?.invoke()
    }
    DisposableEffect(activity, permission) {
        val lifecycle = (activity as? ComponentActivity)?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permission.blocked = !permission.notifications.enabled &&
                    (permission.declined || SyncRun.active() ||
                        activity?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == true ||
                        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    permission.start = { action ->
        if (permission.pending == null) {
            val name = Manifest.permission.POST_NOTIFICATIONS
            if (context.checkSelfPermission(name) == PackageManager.PERMISSION_DENIED &&
                !permission.declined && activity?.shouldShowRequestPermissionRationale(name) != true) {
                permission.pending = action
                request.launch(name)
            } else {
                permission.blocked = !permission.notifications.enabled
                action()
            }
        }
    }
    return permission
}

@Composable
internal fun SyncNotificationHint(permission: SyncPermission) {
    if (permission.blocked) {
        PressText("通知已关闭，点此开启同步提醒", PressType.Meta,
            Modifier.fillMaxWidth().clickable(role = Role.Button) { permission.notifications.openSettings() }
                .padding(vertical = 8.dp),
            color = PressTheme.tint.deep, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
