package app.mimi.player.core

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface MimiCoreOwner {
    val mimiCore: MimiCore
}

/** One authenticated window onto the existing on-device library and playback session. */
interface MimiCore {
    val library: LibraryCore
    val playback: PlaybackCore
    val settings: SettingsCore
    val hidden: HiddenCore
    val remote: RemoteCore
    val subtitles: SubtitlesCore
    val transfers: TransferCore
    val stats: StatsCore
    val media: MediaCore
    val notices: Flow<Notice>
}

interface LibraryCore {
    val state: StateFlow<LibrarySnapshot>
    val classification: StateFlow<Classification>

    suspend fun snapshot(): LibrarySnapshot

    suspend fun favorite(workId: String): Boolean

    suspend fun refresh(workId: String)

    suspend fun updateCatalog(workId: String, catalog: Catalog)

    suspend fun editClassification(workId: String, changes: List<ClassificationEdit>)

    suspend fun renameTrack(workId: String, trackId: String, title: String)

    suspend fun remove(workId: String)

    suspend fun removeBatch(workIds: Set<String>)

    suspend fun artwork(workId: String): Artwork?

    suspend fun readArtwork(artwork: Artwork): ByteArray?
}

interface PlaybackCore {
    val state: StateFlow<PlaybackState>

    /** Omit the offset to resume this track. An explicit zero means restart. */
    suspend fun play(workId: String, trackId: String, positionMs: Long = -1)

    suspend fun toggle()

    suspend fun seekTo(positionMs: Long)

    suspend fun previous()

    suspend fun next()

    suspend fun setSpeed(value: Float)

    suspend fun setRepeat(value: RepeatMode)

    suspend fun setVolume(value: Float)

    suspend fun setSleep(minutes: Int)

    suspend fun markAB()

    suspend fun prepare(workId: String, trackId: String)

    suspend fun clearPreparation()

    fun warmRoute() {}

    /** Start a speculative read. Invoke the returned callback only if the gesture aborts. */
    fun pressTrack(workId: String, trackId: String): () -> Unit = {}
}

interface SettingsCore {
    val preferences: StateFlow<Preferences>

    suspend fun setTheme(value: Theme)

    suspend fun setCaptionSize(value: Int)

    suspend fun setLibraryColumns(value: Int)

    suspend fun setPublicTab(value: PublicTab)

    suspend fun setClickSounds(value: Boolean)

    suspend fun setLibraryStyle(value: LibraryStyle)
    suspend fun setPublicFieldVisible(value: Boolean)

    suspend fun useVinylStyle()

    suspend fun feedback(kind: Feedback): Boolean
}

interface HiddenCore {
    val privacy: StateFlow<Privacy>

    suspend fun prepare(workIdsToMove: Set<String> = emptySet()): PrivacyOptions

    suspend fun cancel()

    suspend fun options(): PrivacyOptions

    suspend fun setupPin(pin: String, confirmation: String, enableBiometric: Boolean = false)

    suspend fun unlockPin(pin: String, enableBiometric: Boolean = false)

    suspend fun changePin(previous: String, pin: String, confirmation: String)

    suspend fun unlockBiometric()

    suspend fun enableBiometric(pin: String)

    suspend fun disableBiometric()

    suspend fun restore(workId: String)

    suspend fun lock()
}

interface RemoteCore {
    val syncEvents: Flow<SyncResult>
    val downloads: Flow<Download>

    suspend fun status(): RemoteStatus

    suspend fun pair(code: String): RemoteStatus

    suspend fun sync()

    suspend fun offlineUsage(): OfflineUsage

    suspend fun clearOffline(): OfflineUsage

    suspend fun deleteOffline(workId: String): OfflineStatus

    suspend fun workStatus(workId: String): OfflineStatus

    suspend fun toggleSeries(workId: String): OfflineStatus

    suspend fun download(workId: String)
}

interface SubtitlesCore {
    val jobs: StateFlow<List<Job>>
    val config: StateFlow<AiConfig>
    val captions: StateFlow<Captions?>

    suspend fun read(workId: String, trackId: String, selected: String): Captions

    suspend fun setPreference(
        workId: String,
        trackId: String,
        selected: String,
        delaySeconds: Double,
    )

    suspend fun readConfig(): AiConfig

    suspend fun saveConfig(settings: SettingsPatch): AiConfig

    suspend fun checkKey(): KeyStatus

    suspend fun listJobs(): List<Job>

    suspend fun start(workId: String, trackId: String, mode: String, wholeWork: Boolean = false)

    suspend fun control(jobId: String, command: JobCommand)

    suspend fun controlAll(command: JobCommand)

    suspend fun draft(jobId: String): List<Cue>

    suspend fun saveDraft(jobId: String, cues: List<Cue>)

    suspend fun saveBeside(jobId: String, workId: String, trackId: String, format: SubtitleFormat)

    suspend fun export(jobId: String, format: SubtitleFormat)
}

interface TransferCore {
    val scanning: StateFlow<Boolean>
    val progress: Flow<OperationProgress>

    suspend fun chooseFolder(mode: ImportMode)

    suspend fun chooseFiles()

    suspend fun submitPassword(password: String)

    suspend fun cancelImport()

    suspend fun convertAudio(workId: String, trackId: String)

    suspend fun restoreAudio(workId: String, trackId: String)
}

interface StatsCore {
    suspend fun listening(period: Period): Listening
}

interface MediaCore {
    val index: Flow<MediaIndex>
    val spectrum: Flow<List<Int>>
    val spectrumPermission: StateFlow<Boolean>

    /** Cached container metadata and sidecar captions for one visible work. Never starts a probe. */
    suspend fun cachedWorkFacts(workId: String): WorkMediaFacts?

    suspend fun scan(token: Int)

    suspend fun probeVideo(workId: String, trackId: String): Int


    suspend fun fullscreen(workId: String, trackId: String, enabled: Boolean)

    suspend fun audioDetails(workId: String, trackId: String): AudioDetails

    suspend fun setSpectrum(on: Boolean, ask: Boolean = false): SpectrumStatus
}
