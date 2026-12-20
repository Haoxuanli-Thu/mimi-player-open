package app.mimi.player.ui.public

import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import app.mimi.player.core.MimiCore
import app.mimi.player.core.Notice
import app.mimi.player.ui.copy.Copy
import app.mimi.player.ui.queue.PaperSheetState

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mimi.player.R
import app.mimi.player.core.ImportIssue
import app.mimi.player.core.ImportMode
import app.mimi.player.core.OperationProgress
import app.mimi.player.core.TransferCore
import app.mimi.player.ui.press.*
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ImportEvents(core: MimiCore, sheet: PaperSheetState) {
    val context = LocalContext.current
    LaunchedEffect(core, sheet) {
        val epoch = core.hidden.privacy.value.epoch
        fun current() = core.hidden.privacy.value.let {
            it.epoch == epoch && it.space == app.mimi.player.core.Space.HIDDEN
        }
        fun importing() = sheet.page?.title in listOf("导入作品", "正在解压", "作品包密码")
        fun notice(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        var archive: MutableState<OperationProgress>? = null
        launch {
            core.transfers.scanning.collect { if (it) archive = null }
        }
        launch {
            core.transfers.progress.collect { next ->
                if (!current() || next.archiveFiles == null) return@collect
                val progress = archive
                if (progress == null) {
                    val live = mutableStateOf(next)
                    archive = live
                    sheet.show("正在解压") { ArchiveProgressSheet(live.value, core.transfers) }
                } else progress.value = next
            }
        }
        core.notices.collect { event ->
            if (!current()) return@collect
            when (event) {
                is Notice.ArchivePassword -> {
                    archive = null
                    sheet.show("作品包密码") { ArchivePasswordSheet(event.name, core.transfers) }
                }
                is Notice.Imported, Notice.ImportCancelled, Notice.Refreshed -> {
                    if (event == Notice.Refreshed && archive == null && !importing()) return@collect
                    archive = null
                    if (importing()) sheet.close()
                    notice(when (event) {
                        is Notice.Imported -> Copy.Shell.importedWorks(event.count.toString())
                        Notice.Refreshed -> Copy.Shell.noticeRefreshed
                        else -> "已取消导入"
                    })
                }
                is Notice.Error -> if (importing()) notice(event.message.ifBlank { Copy.Shell.noticeFailed })
                else -> Unit
            }
        }
    }
}

internal enum class ImportAction(val label: String, val icon: Int) {
    Project("添加一部作品", R.drawable.pr_ic_folder),
    Library("扫描整个资料库", R.drawable.pr_ic_library),
    Files("音频 / ZIP / 7z / RAR", R.drawable.pr_ic_plus);

    suspend fun choose(transfers: TransferCore) = when (this) {
        Project -> transfers.chooseFolder(ImportMode.PROJECT)
        Library -> transfers.chooseFolder(ImportMode.FOLDER)
        Files -> transfers.chooseFiles()
    }
}

@Composable
internal fun ImportSheet(transfers: TransferCore) {
    val scanning by transfers.scanning.collectAsState()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    val colors = PressTheme.colors
    // Vinyl keeps the outlined action rows for this legacy picker (mobile.css .sheet-actions).
    val outline = if (colors.dark) Color(0xff584e43) else Color(0xffcbc3b8)
    Column(Modifier.fillMaxWidth().padding(top = PressTheme.spacing.s6).padding(horizontal = 4.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (action in ImportAction.entries) {
            val primary = action == ImportAction.Project
            val color = if (primary) Color.White else colors.ink
            val click = if (scanning) Modifier.alpha(.4f) else Modifier.publicPress(onClick = {
                scope.launch { importCommand({ error = it }) { action.choose(transfers) } }
            })
            Row(Modifier.fillMaxWidth().height(54.dp).then(click)
                .background(if (primary) Color(0xff5c36bf) else colors.paper, CircleShape)
                .border(1.dp, outline, CircleShape).padding(horizontal = 19.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PressIcon(action.icon, 20.dp, color = color)
                PressStyledText(action.label, PressTheme.typography.body.copy(color = color,
                    fontSize = 18.sp, lineHeight = 22.5.sp, fontWeight = FontWeight.SemiBold))
            }
        }
        if (scanning) PressText(Copy.Shell.noticeImporting, PressType.Meta)
        error?.let { PressText(it, PressType.Body) }
    }
}

private suspend fun importCommand(onError: (String) -> Unit, action: suspend () -> Unit) {
    try {
        action()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onError(e.message ?: "操作失败")
    }
}

@Composable
internal fun ImportIssuesSheet(issues: List<ImportIssue>) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        for (issue in issues) {
            Column(Modifier.fillMaxWidth().padding(18.dp)) {
                PressText(issue.name, PressType.Row)
                PressText(issue.reason, PressType.Meta, color = PressTheme.colors.sec)
            }
        }
    }
}

@Composable
internal fun ArchivePasswordSheet(name: String, transfers: TransferCore) {
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PressText(name, PressType.Row)
        PressText("密码", PressType.Meta)
        BasicTextField(password, { password = it },
            Modifier.fillMaxWidth().background(PressTheme.colors.paper, RoundedCornerShape(16.dp))
                .padding(14.dp).semantics { contentDescription = "密码" },
            singleLine = true, enabled = !busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            visualTransformation = PasswordVisualTransformation(),
            textStyle = PressTheme.typography.body.copy(color = PressTheme.colors.ink))
        error?.let { PressText(it, PressType.Body) }
        PressPill("继续导入", {
            focus.clearFocus()
            busy = true
            scope.launch {
                importCommand({ error = it; busy = false }) {
                    transfers.submitPassword(password)
                    password = ""
                }
            }
        }, Modifier.fillMaxWidth(), ink = true, enabled = !busy)
    }
}

@Composable
internal fun ArchiveProgressSheet(progress: OperationProgress, transfers: TransferCore) {
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PressText(progress.label, PressType.Row)
        PressText(String.format(Locale.ROOT, "已解压 %d 个文件 · %.1f MB", progress.archiveFiles,
            progress.completed / 1048576.0), PressType.Meta, color = PressTheme.colors.sec)
        error?.let { PressText(it, PressType.Body) }
        PressPill("取消导入", {
            scope.launch { importCommand({ error = it }) { transfers.cancelImport() } }
        }, Modifier.fillMaxWidth())
    }
}
