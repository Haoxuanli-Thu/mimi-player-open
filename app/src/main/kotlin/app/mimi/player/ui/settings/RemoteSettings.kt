package app.mimi.player.ui.settings

import android.net.Uri
import app.mimi.player.sync.SyncRun
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.mimi.player.R
import app.mimi.player.RemoteQuality
import app.mimi.player.core.RemoteCore
import app.mimi.player.core.RemoteStatus
import app.mimi.player.ui.copy.Copy.Settings
import app.mimi.player.ui.press.*
import app.mimi.player.ui.queue.PaperSheetState
import app.mimi.player.ui.queue.PaperSheetStyle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun PaperSheetState.showRemoteSettings(remote: RemoteCore) {
    show(Settings.devices, PaperSheetStyle.SettingsPage) { RemoteSettings(remote) }
}

@Composable
internal fun RemoteSettings(remote: RemoteCore) {
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    var status by remember { mutableStateOf<RemoteStatus?>(null) }
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    val context = LocalContext.current
    var qualityRevision by remember { mutableIntStateOf(0) }
    val permission = rememberSyncPermission()
    val progress by SyncRun.progress.collectAsState()
    val syncing = progress?.running == true
    suspend fun request(action: suspend () -> Unit) {
        error = null
        try {
            action()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "无法连接资料库"
        }
    }

    LaunchedEffect(remote) {
        launch {
            remote.syncEvents.collect { result ->
                val updated = result.status
                if (updated == null) {
                    error = result.error
                } else {
                    error = null
                    status = updated.copy(connected = true, url = updated.url.ifEmpty { status?.url.orEmpty() })
                    code = ""
                }
            }
        }
        launch {
            SyncRun.progress.map { it?.running }.distinctUntilChanged().collect { running ->
                if (running == false) request { status = remote.status() }
            }
        }
        request { status = remote.status() }
    }

    fun send(sync: Boolean) {
        if (busy || syncing || (!sync && code.isEmpty())) return
        busy = true
        keyboard?.hide()
        val submitted = code
        permission.start {
            scope.launch {
                request {
                    if (sync) {
                        remote.sync()
                    } else {
                        status = remote.pair(submitted)
                        code = ""
                    }
                }
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SyncNotificationHint(permission)
        progress?.let { SyncStatusRow(it) }
        status?.let { current ->
            RemoteGroup(Settings.server, first = true) {
                SystemRow(Settings.status, R.drawable.pr_ic_link, if (current.connected) Settings.connected else Settings.unpaired)
                if (current.connected && current.url.isNotEmpty()) {
                    val host = remember(current.url) { Uri.parse(current.url).authority?.substringAfterLast('@') ?: current.url }
                    SystemRow(Settings.server, R.drawable.pr_ic_server, host, divider = true)
                }
                if (current.connected && current.lastSyncMs > 0) {
                    val formatted by produceState("", current.lastSyncMs) {
                        value = withContext(Dispatchers.Default) {
                            DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA).withZone(ZoneId.systemDefault())
                                .format(Instant.ofEpochMilli(current.lastSyncMs))
                        }
                    }
                    SystemRow(Settings.lastSync, R.drawable.pr_ic_repeat, formatted, divider = true)
                }
            }
            if (current.connected && current.route.isNotEmpty()) {
                RemoteGroup(Settings.routes) {
                    listOf(Settings.routeLan to R.drawable.pr_ic_wifi, "Tailscale" to R.drawable.pr_ic_link,
                        "VPS" to R.drawable.pr_ic_globe).forEachIndexed { index, (name, icon) ->
                        val active = current.route.contains(name, ignoreCase = true)
                        val quality = qualityRevision.let { RemoteQuality.forRoute(context, name) }
                        val value = Settings.qualityValue(quality) + if (active) " · ${Settings.routeInUse}" else ""
                        SystemRow(name, icon, value, divider = index > 0, active = active, onClick = {
                            RemoteQuality.cycle(context, name)
                            qualityRevision++
                        })
                    }
                }
            }
            // Browser layout rounds the stacked section heights once, not each heading separately.
            val heading = PressTheme.typography.section.lineHeight
            val correction = with(LocalDensity.current) {
                val count = if (current.connected && current.route.isNotEmpty()) 3 else 2
                ((heading.toPx() * count).roundToInt() - heading.toPx().roundToInt() * count).coerceAtLeast(0).toDp()
            }
            RemoteGroup(Settings.pair, cardModifier = Modifier.padding(top = correction)) {
                Column(Modifier.padding(horizontal = 16.dp).padding(top = 26.dp - correction, bottom = 30.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PressText(Settings.pairCode, PressType.Meta)
                    val colors = PressTheme.colors
                    CompositionLocalProvider(LocalPressColors provides colors.copy(paper = colors.canvas)) {
                        BasicTextField(
                            value = code, onValueChange = { code = it.take(2048) },
                            enabled = !busy, singleLine = true,
                            modifier = Modifier.fillMaxWidth().height(46.dp).semantics { contentDescription = Settings.pairCode }
                                .pressSurface(PressSurface.Sunk).padding(horizontal = 18.dp),
                            textStyle = PressTheme.typography.body,
                            cursorBrush = SolidColor(PressTheme.colors.ink),
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { send(false) }),
                            decorationBox = { field -> Box(contentAlignment = Alignment.CenterStart) { field() } },
                        )
                    }
                }
            }
            Column(Modifier.padding(top = 32.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (current.connected) PressPill(Settings.syncNow, { send(true) }, Modifier.fillMaxWidth(), enabled = !busy && !syncing)
                PressPill(if (current.connected) Settings.repair else Settings.connectLibrary, { send(false) },
                    Modifier.fillMaxWidth(), ink = true, enabled = !busy && !syncing)
            }
        }
        error?.let { PressText(it, PressType.Meta) }
    }
}

@Composable
private fun RemoteGroup(
    title: String,
    first: Boolean = false,
    cardModifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.padding(top = if (first) 0.dp else 24.dp)) {
        PressText(title, PressType.Section, Modifier.padding(start = 4.dp, bottom = 12.dp), color = PressTheme.colors.sec)
        SystemCard(cardModifier, content)
    }
}
