package app.mimi.player.ui.settings

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.mimi.player.R
import app.mimi.player.core.OfflineUsage
import app.mimi.player.core.RemoteCore
import app.mimi.player.ui.copy.Copy.Settings
import app.mimi.player.ui.copy.Copy.Sheets
import app.mimi.player.ui.press.*
import app.mimi.player.ui.queue.paperSheetItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun ConfirmOfflineDelete(all: Boolean, enabled: Boolean, onDelete: () -> Unit) {
    var armed by remember { mutableStateOf(false) }
    if (armed && !all) LaunchedEffect(Unit) {
        delay(3000)
        armed = false
    }
    val colors = PressTheme.colors
    val button = if (armed) colors.copy(ink = PressTint.Persimmon.colors(colors.dark).deep) else colors
    CompositionLocalProvider(LocalPressColors provides button) {
        PressPill(
            if (armed) Settings.confirmDelete else if (all) Settings.deleteAll else Sheets.deleteOffline,
            {
                if (!armed) armed = true else {
                    armed = false
                    onDelete()
                }
            },
            Modifier.fillMaxWidth(), ink = all || armed, enabled = enabled,
            icon = { color, size ->
                val position = if (all || armed) Modifier else Modifier.offset(x = (1f / 3f).dp)
                PressIcon(R.drawable.pr_ic_trash, size, position, color)
            },
        )
    }
}

@Composable
internal fun OfflineManager(remote: RemoteCore, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var usage by remember { mutableStateOf<OfflineUsage?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(remote) {
        try {
            usage = remote.offlineUsage()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "无法读取离线内容"
        }
    }
    Column(Modifier.paperSheetItem(0).padding(top = 8.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        usage?.let { data ->
            SystemCard {
                SystemRow(Settings.downloaded, R.drawable.pr_ic_down, SettingsOfflineUsage(data.bytes, data.works).sizeLabel())
                SystemRow(Settings.works, R.drawable.pr_ic_library, "${data.works} 部", divider = true)
            }
            if (data.bytes > 0) ConfirmOfflineDelete(all = true, enabled = !busy) {
                if (!busy) {
                    busy = true
                    scope.launch {
                        try {
                            remote.clearOffline()
                            close()
                            Toast.makeText(context, Settings.deletedAll, Toast.LENGTH_SHORT).show()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            error = failure.message ?: "无法删除离线内容"
                            busy = false
                        }
                    }
                }
            }
        }
        error?.let { PressText(it, PressType.Meta) }
    }
}
