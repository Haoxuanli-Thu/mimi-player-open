package app.mimi.player.ui.catalog

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mimi.player.core.LibraryCore
import app.mimi.player.core.Track
import app.mimi.player.core.Work
import app.mimi.player.ui.press.*
import app.mimi.player.ui.public.hiddenCatalogNumber
import app.mimi.player.ui.queue.PaperSheetState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Page-scoped so a room change also discards pending feedback. */
@Composable
internal fun rememberSheetCommand(): (suspend () -> Unit) -> Unit {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    return { action ->
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ensureActive()
                Toast.makeText(context, failure.localizedMessage ?: "操作失败", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

internal fun PaperSheetState.editCatalog(library: LibraryCore, work: Work, track: Track? = null) {
    var saving by mutableStateOf(false)
    show(if (track == null) "名称与标签" else "曲目显示名", canDismiss = { !saving }) {
        val context = LocalContext.current
        val command = rememberSheetCommand()
        var catalog by remember { mutableStateOf(work.catalog) }
        var tags by remember { mutableStateOf(work.catalog.tags.joinToString("，")) }
        var title by remember { mutableStateOf(track?.displayTitle.orEmpty()) }
        fun save() {
            if (saving) return
            saving = true
            command {
                try {
                    if (track == null) library.updateCatalog(work.id, catalog.copy(tags = splitCatalogTags(tags)))
                    else library.renameTrack(work.id, track.id, title)
                    close()
                    Toast.makeText(context, "已保存", Toast.LENGTH_SHORT).show()
                } finally {
                    saving = false
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(4.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (track == null) {
                CatalogField("作品短名", catalog.shortTitle, 80, !saving) { catalog = catalog.copy(shortTitle = it) }
                CatalogField("完整中文名", catalog.titleZh, 280, !saving) { catalog = catalog.copy(titleZh = it) }
                CatalogField("原名", catalog.titleOriginal, 280, !saving, work.title) { catalog = catalog.copy(titleOriginal = it) }
                CatalogField("作品编号", catalog.number, 48, !saving, hiddenCatalogNumber(work)) { catalog = catalog.copy(number = it) }
                CatalogField("标签", tags, 820, !saving, "用逗号或换行分隔", lines = 3) { tags = it }
            } else {
                CatalogField("显示名", title, 180, !saving, track.title, submit = ::save) { title = it }
                PressStyledText("原名 · ${track.title.ifEmpty { track.name }}",
                    style = PressTheme.typography.meta.copy(fontSize = 14.sp, lineHeight = 21.sp))
            }
            PressCatalogButton("保存", ::save, Modifier.align(Alignment.End), CatalogControl.Save, enabled = !saving)
        }
    }
}

@Composable
internal fun CatalogField(
    label: String, text: String, limit: Int, enabled: Boolean,
    hint: String = "", lines: Int = 1, submit: (() -> Unit)? = null,
    search: Boolean = false, modifier: Modifier = Modifier,
    update: (String) -> Unit,
) {
    val colors = PressTheme.colors
    val shape = RoundedCornerShape(if (search) 16.dp else PressTheme.radii.small)
    val style = PressTheme.typography.body.copy(fontSize = 16.sp, lineHeight = if (search) 22.4.sp else 24.sp)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (!search) PressStyledText(label, style)
        BasicTextField(
            value = text,
            onValueChange = { value ->
                val input = if (lines == 1) value.replace("\n", "").replace("\r", "") else value
                update(limitedInput(text, input, limit))
            },
            modifier = Modifier.fillMaxWidth().height(if (lines == 1) 44.dp else 90.dp)
                .background(colors.paper, shape).border(1.dp, colors.hair, shape)
                .padding(horizontal = if (search) 10.dp else 13.dp)
                .padding(
                    top = if (search || lines > 1) 7.dp else (25f / 3f).dp,
                    bottom = if (search) 7.dp else if (lines > 1) 11.dp else (29f / 3f).dp,
                )
                .semantics { contentDescription = label },
            textStyle = style,
            cursorBrush = SolidColor(colors.ink),
            enabled = enabled,
            singleLine = lines == 1,
            minLines = lines,
            maxLines = lines,
            keyboardOptions = KeyboardOptions(imeAction = when {
                lines > 1 -> ImeAction.Default
                submit != null -> ImeAction.Done
                else -> ImeAction.Next
            }),
            keyboardActions = KeyboardActions(onDone = { submit?.invoke() }),
            decorationBox = { field ->
                Row(verticalAlignment = if (lines > 1) Alignment.Top else Alignment.CenterVertically) {
                    if (search) {
                        PressIcon(app.mimi.player.R.drawable.pr_ic_search, 17.dp, Modifier.offset(y = (-2f / 3f).dp), color = colors.sec)
                        Spacer(Modifier.width(8.dp))
                    }
                    Box(contentAlignment = if (lines > 1) Alignment.TopStart else Alignment.CenterStart) {
                        if (text.isEmpty() && hint.isNotEmpty()) {
                            PressStyledText(hint, style.copy(color = colors.ter),
                                Modifier.offset(y = if (search) (-1).dp else (2f / 3f).dp))
                        }
                        field()
                    }
                }
            },
        )
    }
}
