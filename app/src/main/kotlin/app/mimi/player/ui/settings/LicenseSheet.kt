package app.mimi.player.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.mimi.player.R
import app.mimi.player.ui.press.*
import app.mimi.player.ui.queue.PaperSheetState
import app.mimi.player.ui.queue.PaperSheetStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

internal data class NoticeEntry(val name: String, val license: String, val text: String) {
    // Keep hard line breaks and indentation. A single notice can exceed 600 lines before wrapping.
    val blocks = text.lines().chunked(5) { it.joinToString("\n") }
}

internal fun readNotices(json: String): List<NoticeEntry> {
    val entries = JSONArray(json)
    return List(entries.length()) { index ->
        val item = entries.getJSONObject(index)
        NoticeEntry(item.getString("name"), item.getString("license"), item.getString("text"))
    }
}

internal fun PaperSheetState.showLicenses() {
    // The parent page survives push/dismiss even though its composition is disposed.
    var entries by mutableStateOf<List<NoticeEntry>?>(null)
    show("开源组件", PaperSheetStyle.SettingsPage) {
        val resources = LocalContext.current.resources
        LaunchedEffect(resources) {
            if (entries != null) return@LaunchedEffect
            entries = try {
                withContext(Dispatchers.IO) {
                    resources.openRawResource(R.raw.third_party).bufferedReader().use { readNotices(it.readText()) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
        }
        entries?.let { items ->
            if (items.isEmpty()) PressText("无法读取开源组件说明", PressType.Body)
            else LicenseList(items) { entry ->
                push("许可证", "返回开源组件") { LicenseDetail(entry) }
            }
        }
    }
}

@Composable
internal fun LicenseList(items: List<NoticeEntry>, onOpen: (NoticeEntry) -> Unit) {
    val typography = PressTheme.typography
    SystemCard(Modifier.padding(horizontal = 20.dp).padding(top = 4.dp, bottom = 8.dp)) {
        items.forEachIndexed { index, entry ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp)
                    .systemDivider(index > 0, 16.dp)
                    .clickable(role = Role.Button) { onOpen(entry) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PressStyledText(entry.name, style = typography.body.copy(lineHeight = typography.body.fontSize * 1.3f))
                    PressStyledText(entry.license, style = typography.meta.copy(lineHeight = typography.meta.fontSize * 1.3f))
                }
                PressIcon(R.drawable.pr_ic_forward, 16.dp, color = PressTheme.colors.ter)
            }
        }
    }
}

@Composable
internal fun LicenseDetail(entry: NoticeEntry) {
    val meta = PressTheme.typography.meta
    val body = meta.copy(lineHeight = meta.fontSize * 1.6f)
    val viewport = (LocalConfiguration.current.screenHeightDp.dp - 64.dp).coerceAtLeast(1.dp)
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = viewport), contentPadding = PaddingValues(horizontal = 24.dp)) {
        item {
            Column(Modifier.padding(top = 4.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PressText(entry.name, PressType.Section)
                PressText(entry.license, PressType.Meta)
            }
        }
        items(entry.blocks) { block -> PressStyledText(block, body) }
    }
}
