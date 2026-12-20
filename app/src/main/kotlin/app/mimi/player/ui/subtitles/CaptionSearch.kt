package app.mimi.player.ui.subtitles

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mimi.player.core.Cue
import app.mimi.player.core.PlaybackCore
import app.mimi.player.core.Track
import app.mimi.player.ui.copy.Copy
import app.mimi.player.ui.press.PressText
import app.mimi.player.ui.press.PressTheme
import app.mimi.player.ui.press.PressType
import app.mimi.player.ui.queue.QueueText
import app.mimi.player.ui.queue.queueClock
import app.mimi.player.ui.queue.queueRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToLong

internal suspend fun PlaybackCore.seekCaption(workId: String, track: Track, cue: Cue) {
    val position = (cue.startMs + (track.subtitleDelaySeconds * 1000).roundToLong()).coerceAtLeast(0)
    val now = state.value
    if (now.workId == workId && now.trackId == track.id) seekTo(position)
    else play(workId, track.id, position)
}

@Composable
internal fun CaptionSearch(cues: List<Cue>, onSeek: (Cue) -> Unit) {
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val matches by key(query) {
        produceState<List<Cue>?>(null, cues) {
            value = withContext(Dispatchers.Default) { searchCues(cues, query) }
        }
    }
    LaunchedEffect(focus) { focus.requestFocus() }
    SubtitleInput(
        query, { query = it }, Copy.Sheets.searchSubtitles, "输入字幕内容",
        Modifier.padding(vertical = 14.dp).focusRequester(focus),
        search = true,
    )
    if (query.isNotBlank() && matches?.isEmpty() == true) PressText("没有匹配的字幕", PressType.Meta)
    LazyColumn(Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * .55f).dp)) {
        items(matches.orEmpty()) { cue ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 54.dp).queueRule()
                    .clickable { onSeek(cue) }.padding(horizontal = 6.dp, vertical = 15.dp),
                horizontalArrangement = Arrangement.spacedBy(PressTheme.spacing.s3),
                verticalAlignment = Alignment.Top,
            ) {
                QueueText(queueClock(cue.startMs), Modifier.width(52.dp),
                    style = PressTheme.typography.meta.copy(fontSize = 14.sp, lineHeight = 23.8.sp))
                QueueText(cue.text, Modifier.weight(1f),
                    style = PressTheme.typography.body.copy(fontSize = 17.sp, lineHeight = 27.2.sp))
            }
        }
    }
}
