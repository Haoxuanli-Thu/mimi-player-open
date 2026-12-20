package app.mimi.player.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import app.mimi.player.core.Kind
import app.mimi.player.core.LibraryStyle
import app.mimi.player.core.MimiCore
import app.mimi.player.core.Privacy
import app.mimi.player.core.RepeatMode
import app.mimi.player.core.Space
import app.mimi.player.core.Theme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Native settings scoped to the authenticated room the shell is displaying. The shell supplies
 * page motion and sheet hosting, and observes the core's privacy change when locking.
 */
@Composable
fun MimiSettingsBody(
    core: MimiCore,
    room: SettingsRoom,
    interactive: Boolean,
    bottomInset: Dp,
    groupModifier: @Composable (Int) -> Modifier,
    onSheet: (SettingsDestination) -> Unit,
    onScrolled: (Boolean) -> Unit = {},
    onError: (String) -> Unit = {},
    scroll: ScrollState? = null,
) {
    val privacy by core.hidden.privacy.collectAsState()
    if (privacy.space != if (room == SettingsRoom.Public) Space.PUBLIC else Space.HIDDEN) return
    key(core, room, privacy.epoch) {
        val roomScroll = scroll ?: rememberScrollState()
        SettingsSession(core, room, privacy, interactive, bottomInset, groupModifier, onSheet, onScrolled, onError, roomScroll)
    }
}

private data class RoomDetails(
    val loaded: Boolean = false,
    val remoteConnected: Boolean = false,
    val offline: SettingsOfflineUsage? = null,
    val fingerprint: SettingsFingerprint = SettingsFingerprint.Loading,
)

@Composable
private fun SettingsSession(
    core: MimiCore,
    room: SettingsRoom,
    privacy: Privacy,
    interactive: Boolean,
    bottomInset: Dp,
    groupModifier: @Composable (Int) -> Modifier,
    onSheet: (SettingsDestination) -> Unit,
    onScrolled: (Boolean) -> Unit,
    onError: (String) -> Unit,
    scroll: ScrollState,
) {
    val hidden = room == SettingsRoom.Hidden
    val preferences by core.settings.preferences.collectAsState()
    val subtitleConfig = if (hidden) core.subtitles.config.collectAsState().value else null
    val scope = rememberCoroutineScope()
    val canInteract by rememberUpdatedState(interactive)
    val openSheet by rememberUpdatedState(onSheet)
    val reportError by rememberUpdatedState(onError)
    var details by remember { mutableStateOf(RoomDetails()) }
    val ambientRepeat = if (hidden) null else remember(core) {
        val playback = core.playback.state.map { it.workId to it.repeat }.distinctUntilChanged()
        combine(core.library.state, playback) { library, (workId, repeat) ->
            if (library.space == Space.PUBLIC && library.works.any { it.id == workId && it.kind == Kind.AMBIENT }) repeat
            else null
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }.collectAsState(initial = null).value

    fun isCurrent(): Boolean {
        val current = core.hidden.privacy.value
        return current.space == privacy.space && current.epoch == privacy.epoch
    }

    LaunchedEffect(interactive) {
        // Prepare values during the shell's precomposition and refresh after returning from a sheet.
        if (!interactive && details.loaded) return@LaunchedEffect
        val refreshed = withContext(Dispatchers.IO) {
            val connection = async { if (hidden) false else readSetting { core.remote.status().connected } ?: false }
            val offline = async { readSetting { core.remote.offlineUsage() } }
            val fingerprint = async {
                if (!hidden) SettingsFingerprint.Loading else {
                    val options = readSetting { core.hidden.options() }
                    when {
                        options?.biometricAvailable != true -> SettingsFingerprint.Unavailable
                        options.biometricEnabled -> SettingsFingerprint.On
                        else -> SettingsFingerprint.Off
                    }
                }
            }
            if (hidden) launch { readSetting { core.subtitles.readConfig() } }
            RoomDetails(
                loaded = true,
                remoteConnected = connection.await(),
                offline = offline.await()?.let { SettingsOfflineUsage(it.bytes, it.works) },
                fingerprint = fingerprint.await(),
            )
        }
        if (isCurrent()) details = refreshed
    }

    SettingsContent(
        values = SettingsValues(
            room = room,
            theme = when (preferences.theme) {
                Theme.SMART -> SettingsTheme.Smart
                Theme.LIGHT -> SettingsTheme.Light
                Theme.DARK -> SettingsTheme.Dark
            },
            libraryStyle = if (preferences.libraryStyle == LibraryStyle.FIELD) SettingsLibraryStyle.Field else SettingsLibraryStyle.Classic,
            clickSounds = preferences.clickSounds,
            speed = preferences.speed.toDouble(),
            repeat = when (ambientRepeat ?: preferences.repeat) {
                RepeatMode.OFF -> SettingsRepeat.Sequential
                RepeatMode.ALL -> SettingsRepeat.List
                RepeatMode.ONE -> SettingsRepeat.One
            },
            captionSize = preferences.captionSize,
            libraryColumns = preferences.libraryColumns.takeIf { it > 0 },
            remoteConnected = details.remoteConnected,
            offline = details.offline,
            offlineLoading = !details.loaded,
            transcriptionModel = subtitleModelName(subtitleConfig?.sttModel ?: ""),
            translationModel = subtitleModelName(subtitleConfig?.translationModel ?: ""),
            subtitleKeyConfigured = subtitleConfig?.hasKey == true,
            fingerprint = details.fingerprint,
        ),
        onAction = remember(core, room, privacy, scope) {
            { action: SettingsAction ->
                if (canInteract && isCurrent()) {
                    when {
                        action == SettingsAction.ChangeRoom && !hidden -> openSheet(SettingsDestination.OpenHidden)
                        action is SettingsAction.Open &&
                            !(action.destination == SettingsDestination.Fingerprint && details.fingerprint == SettingsFingerprint.On) ->
                            openSheet(action.destination)
                        else -> scope.launch {
                            if (!isCurrent()) return@launch
                            try {
                                when (action) {
                                    SettingsAction.ChangeRoom -> core.hidden.lock()
                                    is SettingsAction.Theme -> core.settings.setTheme(when (action.value) {
                                        SettingsTheme.Smart -> Theme.SMART
                                        SettingsTheme.Light -> Theme.LIGHT
                                        SettingsTheme.Dark -> Theme.DARK
                                    })
                                    is SettingsAction.LibraryStyle -> core.settings.setLibraryStyle(
                                        if (action.value == SettingsLibraryStyle.Field) LibraryStyle.FIELD else LibraryStyle.CLASSIC,
                                    )
                                    is SettingsAction.ClickSounds -> core.settings.setClickSounds(action.enabled)
                                    is SettingsAction.Speed -> core.playback.setSpeed(action.value.toFloat())
                                    is SettingsAction.Repeat -> core.playback.setRepeat(when (action.value) {
                                        SettingsRepeat.Sequential -> RepeatMode.OFF
                                        SettingsRepeat.List -> RepeatMode.ALL
                                        SettingsRepeat.One -> RepeatMode.ONE
                                    })
                                    is SettingsAction.CaptionSize -> core.settings.setCaptionSize(action.value)
                                    is SettingsAction.LibraryColumns -> core.settings.setLibraryColumns(action.value)
                                    is SettingsAction.Open -> {
                                        core.hidden.disableBiometric()
                                        if (isCurrent()) details = details.copy(fingerprint = SettingsFingerprint.Off)
                                    }
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                if (isCurrent()) reportError(failure.message ?: "设置无法更新")
                            }
                        }
                    }
                }
            }
        },
        bottomInset = bottomInset,
        groupModifier = groupModifier,
        onScrolled = onScrolled,
        scroll = scroll,
        sceneEnabled = interactive && isCurrent(),
    )
}

private suspend fun <T> readSetting(read: suspend () -> T): T? = try {
    read()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

private fun subtitleModelName(id: String): String = when (id) {
    "openai/whisper-large-v3" -> "Whisper large-v3"
    "openai/whisper-1" -> "Whisper 1"
    "tencent/hy-mt2-30b-a3b" -> "腾讯 Hy-MT2"
    "qwen/qwen3-235b-a22b-2507" -> "通义千问 235B"
    "" -> "关闭"
    else -> id
}
