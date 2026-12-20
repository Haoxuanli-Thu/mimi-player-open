package app.mimi.player.ui.player

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mimi.player.ui.copy.Copy
import app.mimi.player.ui.press.PressSpring
import app.mimi.player.ui.press.PressTheme

internal interface TitleLayout {
    val id: String
    val name: String
    fun inscription(title: String): String? = null

    @Composable
    fun Print(model: PlayerModel, onAlbum: (() -> Unit)?, favorite: @Composable () -> Unit)
}

internal val titleLayouts: List<TitleLayout> = listOf(Magazine, RingTitle, Minimal)

@Composable
internal fun PlayerTitles(
    model: PlayerModel,
    onAlbum: (() -> Unit)? = null,
    favorite: @Composable () -> Unit,
) {
    val layout = PlayerStyles.current().layout
    Crossfade(layout, animationSpec = PressSpring.spec(), label = "Player title") {
        Box(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp).heightIn(min = 146.dp),
            contentAlignment = Alignment.CenterStart) {
            it.Print(model, onAlbum, favorite)
        }
    }
}

private val String.shortTitle: Boolean get() = length <= 9 && none { it == '\n' }

// A Japanese full-width space often separates a chapter heading from its subtitle.
internal fun displayTitle(title: String): String {
    val split = title.indexOf('\u3000')
    return if (split in 5..16 && title.length - split in 5..17 && '\n' !in title)
        title.replaceRange(split, split + 1, "\n") else title
}

private object Magazine : TitleLayout {
    override val id = "magazine"
    override val name = "杂志衬线"

    @Composable
    override fun Print(model: PlayerModel, onAlbum: (() -> Unit)?, favorite: @Composable () -> Unit) {
        val short = model.title.shortTitle
        val type = PressTheme.typography
        Column {
            WorkLine(model, onAlbum, favorite, rule = true)
            Box(Modifier.fillMaxWidth().padding(end = 12.dp), contentAlignment = Alignment.CenterStart) {
                BasicText((model.trackIndex + 1).toString().padStart(2, '0'),
                    Modifier.align(Alignment.CenterEnd).clearAndSetSemantics { },
                    style = type.display.copy(fontSize = 86.sp, lineHeight = 94.sp,
                        color = PressTheme.tint.tint.copy(alpha = if (short) .24f else .12f)), maxLines = 1)
                val title = buildAnnotatedString {
                    append(displayTitle(model.title))
                    val split = model.title.indexOfAny(charArrayOf('　', '\n'))
                    if (!short && split > 0) {
                        addStyle(SpanStyle(fontWeight = FontWeight.Bold), 0, split)
                        addStyle(SpanStyle(fontSize = 21.sp), split, length)
                    }
                }
                BasicText(title, style = if (short) type.display.copy(
                    fontSize = if (model.title.all { it.code < 128 }) 59.sp else 39.sp,
                    lineHeight = 78.sp, textGeometricTransform = TextGeometricTransform(skewX = -.19f),
                ) else type.title.copy(fontSize = 26.sp, lineHeight = 37.sp),
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private object RingTitle : TitleLayout {
    override val id = "ring"
    override val name = "环形曲名"
    override fun inscription(title: String) = title

    @Composable
    override fun Print(model: PlayerModel, onAlbum: (() -> Unit)?, favorite: @Composable () -> Unit) {
        val type = PressTheme.typography
        Column {
            BasicText(displayTitle(model.title), Modifier.fillMaxWidth().padding(end = 12.dp),
                style = (if (model.title.shortTitle) type.display.copy(fontSize = 45.sp, lineHeight = 61.sp)
                    else type.section.copy(fontSize = 21.sp, lineHeight = 30.sp)).copy(textAlign = TextAlign.Center),
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            WorkLine(model, onAlbum, favorite, centered = true)
        }
    }
}

private object Minimal : TitleLayout {
    override val id = "minimal"
    override val name = "极简双层"

    @Composable
    override fun Print(model: PlayerModel, onAlbum: (() -> Unit)?, favorite: @Composable () -> Unit) {
        val short = model.title.shortTitle
        Column {
            BasicText(displayTitle(model.title), Modifier.fillMaxWidth().padding(end = 12.dp),
                style = PressTheme.typography.body.copy(
                    fontWeight = FontWeight.Bold, fontSize = if (short) 43.sp else 23.sp,
                    lineHeight = if (short) 57.sp else 33.sp,
                ), maxLines = 2, overflow = TextOverflow.Ellipsis)
            WorkLine(model, onAlbum, favorite)
        }
    }
}

@Composable
private fun WorkLine(
    model: PlayerModel, onAlbum: (() -> Unit)?, favorite: @Composable () -> Unit,
    centered: Boolean = false, rule: Boolean = false,
) {
    val color = PressTheme.colors.sec
    val action = if (onAlbum == null) Modifier else Modifier
        .semantics {
            contentDescription = if (model.albumIsList) Copy.Player.viewList(model.albumTitle)
                else Copy.Player.viewAlbum(model.albumTitle)
        }.clickable(role = Role.Button, onClick = onAlbum)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val line = Modifier.height(1.dp).background(color.copy(alpha = .35f))
        if (centered) Spacer(Modifier.weight(1f).then(line))
        BasicText(model.album, Modifier.weight(if (centered) 3f else if (rule) 1.55f else 5f)
            .then(action).padding(vertical = 10.dp),
            style = PressTheme.typography.meta.copy(fontSize = 15.sp, textAlign = if (centered) TextAlign.Center else TextAlign.Start),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (rule || centered) Spacer(Modifier.weight(1f).then(line))
        favorite()
    }
}
