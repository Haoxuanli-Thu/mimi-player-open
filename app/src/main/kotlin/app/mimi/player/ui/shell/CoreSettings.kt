package app.mimi.player.ui.shell

import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import app.mimi.player.core.MimiCore
import app.mimi.player.ui.hidden.unlock.EnableFingerprintSheet
import app.mimi.player.ui.hidden.unlock.HiddenChangePinSheet
import app.mimi.player.ui.queue.PaperSheetState
import app.mimi.player.ui.records.showRecords
import app.mimi.player.ui.settings.OfflineManager
import app.mimi.player.ui.settings.MimiSettingsBody
import app.mimi.player.ui.settings.SettingsDestination
import app.mimi.player.ui.settings.SettingsRoom
import app.mimi.player.ui.settings.showRemoteSettings
import app.mimi.player.ui.settings.showLicenses
import app.mimi.player.ui.subtitles.SubtitleSheets
import kotlinx.coroutines.flow.collectLatest

internal fun coreSettings(core: MimiCore, paperSheet: PaperSheetState, onOpenHidden: () -> Unit): MimiSettings = MimiSettings {
    val density = LocalDensity.current
    val bottom = with(density) { screen.windowInsets.getBottom(this).toDp() }
    val scroll = rememberScrollState()
    LaunchedEffect(scroll, offscreen) {
        snapshotFlow { offscreen.value }.collectLatest { hidden ->
            if (hidden && scroll.value > 0) scroll.scrollTo(0)
        }
    }
    MimiSettingsBody(
        core = core,
        room = if (space == Space.Public) SettingsRoom.Public else SettingsRoom.Hidden,
        interactive = screen.interactive,
        bottomInset = bottom,
        groupModifier = { group(it) },
        onSheet = { requested ->
            when (requested) {
                SettingsDestination.SubtitleModels -> if (space == Space.Hidden) SubtitleSheets(core, paperSheet).settings()
                SettingsDestination.SubtitleJobs -> if (space == Space.Hidden) SubtitleSheets(core, paperSheet).list()
                SettingsDestination.Licenses -> paperSheet.showLicenses()
                SettingsDestination.DevicesAndRoutes -> if (space == Space.Public) paperSheet.showRemoteSettings(core.remote)
                SettingsDestination.OfflineContent -> paperSheet.show("离线内容") {
                    OfflineManager(core.remote, paperSheet::close)
                }
                SettingsDestination.OpenHidden -> if (space == Space.Public) onOpenHidden()
                SettingsDestination.ListeningStats -> if (space == Space.Hidden) paperSheet.showRecords(core)
                SettingsDestination.Fingerprint -> if (space == Space.Hidden) {
                    paperSheet.show("启用指纹快捷解锁") { EnableFingerprintSheet(core, paperSheet::close) }
                }
                SettingsDestination.ChangePin -> if (space == Space.Hidden) {
                    paperSheet.show("修改密码") { HiddenChangePinSheet(core, paperSheet::close) }
                }
            }
        },
        onScrolled = onScrolled,
        scroll = scroll,
    )
}
