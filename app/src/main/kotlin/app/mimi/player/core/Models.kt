package app.mimi.player.core

enum class Space {
    PUBLIC,
    HIDDEN,
}

enum class Kind {
    OST,
    AMBIENT,
    ASMR,
}

enum class LibraryStyle {
    FIELD,
    CLASSIC,
}

enum class Theme {
    SMART,
    LIGHT,
    DARK,
}

enum class PublicTab {
    OST,
    AMBIENT,
}

enum class RepeatMode {
    OFF,
    ONE,
    ALL,
}

enum class Period {
    TODAY,
    WEEK,
    MONTH,
    ALL,
}

enum class Feedback {
    TAP,
    OPEN,
}

enum class SubtitleFormat {
    VTT,
    LRC,
    BILINGUAL,
    ORIGINAL,
}

enum class ImportMode {
    PROJECT,
    FOLDER,
}

enum class JobCommand {
    PAUSE,
    RESUME,
    RESEGMENT,
    CANCEL,
    DELETE,
}

data class Resume(val trackId: String, val positionMs: Long)

data class SubtitleSource(
    val id: String,
    val title: String,
    val format: String,
    val language: String,
    val generated: Boolean = false,
    val jobId: String = "",
)

data class Track(
    val id: String,
    val title: String,
    val durationMs: Long = 0,
    val folder: String = "",
    val format: String = "",
    val displayTitle: String = "",
    val subtitles: List<SubtitleSource> = emptyList(),
    val selectedSubtitle: String = "",
    val subtitleDelaySeconds: Double = 0.0,
    val name: String = "",
    val sourceName: String = "",
    val audioInfo: AudioDetails? = null,
    val mediaError: String = "",
    val converted: Boolean = false,
    val cueSource: String = "",
    val clipStartMs: Long = 0L,
    val clipEndMs: Long = 0L,
)

/** Mirror the reader's default after import or when a previous subtitle was removed. */
internal fun Track.subtitleSelection(preferred: String = selectedSubtitle): String =
    when {
        preferred == "off" || preferred == "embedded" -> preferred
        preferred.isNotBlank() && subtitles.any { it.id == preferred } -> preferred
        else -> subtitles.firstOrNull()?.id.orEmpty()
    }

data class Catalog(
    val shortTitle: String = "",
    val titleZh: String = "",
    val titleOriginal: String = "",
    val number: String = "",
    val tags: List<String> = emptyList(),
)

data class ImportIssue(val name: String, val reason: String)

data class Work(
    val id: String,
    val title: String,
    val kind: Kind,
    val game: String = "",
    val artist: String = "",
    val cover: String = "",
    val tracks: List<Track> = emptyList(),
    val favorite: Boolean = false,
    val albumOrder: Int = 0,
    val lastPlayedMs: Long = 0,
    val resume: Resume? = null,
    val remote: Boolean = false,
    val bundled: Boolean = false,
    val catalog: Catalog = Catalog(),
    val artworkKnownMissing: Boolean = false,
    val importIssueCount: Int = 0,
    val remoteSeries: Boolean = false,
    val remoteOnly: Boolean = false,
    val importIssues: List<ImportIssue> = emptyList(),
) {
    fun track(trackId: String): Track? =
        if (tracks is IndexedRows<Track>) tracks.row(trackId)
        else tracks.firstOrNull { it.id == trackId }

    fun trackIndex(trackId: String): Int =
        if (tracks is IndexedRows<Track>) tracks.position(trackId)
        else tracks.indexOfFirst { it.id == trackId }
}

data class LibrarySnapshot(
    val works: List<Work> = emptyList(),
    val space: Space = Space.PUBLIC,
    val epoch: Long = 0,
    val revision: Long = 0,
    val loaded: Boolean = false,
) {
    fun work(workId: String): Work? =
        if (works is IndexedRows<Work>) works.row(workId) else works.firstOrNull { it.id == workId }

    /**
     * Returns only changed rows. A null result asks the caller to rebuild after a structural or
     * scope change.
     */
    fun changedWorksSince(previous: LibrarySnapshot): List<Work>? {
        if (epoch != previous.epoch || space != previous.space) return null
        if (works === previous.works) return emptyList()
        if (works !is IndexedRows<Work> || previous.works !is IndexedRows<Work>) return null
        return works.changesFrom(previous.works)
    }

    fun withWork(work: Work): LibrarySnapshot {
        val indexed = IndexedRows.from(works, Work::id)
        return if (indexed.row(work.id) == null) this
        else copy(works = indexed.replace(work.id, work))
    }

    // Revisions describe catalog structure. Work lists also receive immutable per-row deltas.
    // A StateFlow comparison must never descend into every album and track.
    override fun equals(other: Any?): Boolean =
        this === other ||
            other is LibrarySnapshot &&
                works === other.works &&
                space == other.space &&
                epoch == other.epoch &&
                revision == other.revision &&
                loaded == other.loaded

    override fun hashCode(): Int = 31 * System.identityHashCode(works) + revision.hashCode()
}

data class Artwork(val workId: String, val reference: String, val epoch: Long, val revision: Long)

data class PlaybackState(
    val workId: String = "",
    val trackId: String = "",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val sampledAtElapsedNanos: Long = 0,
    val playing: Boolean = false,
    val paused: Boolean = !playing,
    val buffering: Boolean = false,
    val preparingAudio: Boolean = false,
    val ended: Boolean = false,
    val speed: Float = 1f,
    val repeat: RepeatMode = RepeatMode.OFF,
    val volume: Float = 1f,
    val sleepUntilMs: Long = 0,
    val sleepMinutes: Int = 0,
    val abA: Long = -1,
    val abB: Long = -1,
    val error: String = "",
) {
    /** Controls and disc motion follow playWhenReady, including during preparation. */
    val playRequested: Boolean get() = !paused && !ended && error.isEmpty()

    /** Only the decoder can report output. Position is the last player sample, never extrapolated. */
    val rendering: Boolean get() = playRequested && playing && !buffering
}

data class Preferences(
    val theme: Theme = Theme.SMART,
    val clickSounds: Boolean = true,
    val captionSize: Int = 20,
    val libraryColumns: Int = 2,
    val publicTab: PublicTab = PublicTab.OST,
    val repeat: RepeatMode = RepeatMode.OFF,
    val ambientRepeat: RepeatMode = RepeatMode.ONE,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val ambientVolume: Float = 1f,
    val libraryStyle: LibraryStyle = LibraryStyle.FIELD,
    val publicFieldVisible: Boolean = true,
)

data class Privacy(
    val space: Space = Space.PUBLIC,
    val epoch: Long = 0,
    val destination: String = "public",
)

data class PrivacyOptions(
    val configured: Boolean = false,
    val biometricAvailable: Boolean = false,
    val biometricEnabled: Boolean = false,
    val purpose: String = "",
    val moveCount: Int = 0,
)

data class RemoteStatus(
    val connected: Boolean,
    val url: String,
    val lastSyncMs: Long,
    val route: String,
)

data class OfflineStatus(
    val total: Int,
    val offlineTrackIds: List<String>,
    val auto: Boolean,
    val directory: String = "",
)

data class OfflineUsage(val bytes: Long, val works: Int)

data class SettingsPatch(
    val sttModel: String? = null,
    val translationModel: String? = null,
    val fallbackModel: String? = null,
    val language: String? = null,
    val output: SubtitleFormat? = null,
    val bilingual: Boolean? = null,
    val maxCost: Double? = null,
    val glossary: String? = null,
    val apiKey: String? = null,
    val clearKey: Boolean = false,
) {
    override fun toString(): String = "SettingsPatch"
}

data class AiConfig(
    val hasKey: Boolean = false,
    val sttModel: String = "",
    val translationModel: String = "",
    val fallbackModel: String = "",
    val language: String = "auto",
    val output: SubtitleFormat = SubtitleFormat.VTT,
    val bilingual: Boolean = false,
    val maxCost: Double = 0.0,
    val glossary: String = "",
)

data class Cue(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val original: String = "",
)

data class Captions(
    val workId: String,
    val trackId: String,
    val sourceId: String,
    val cues: List<Cue>,
)

data class Job(
    val id: String,
    val workId: String,
    val trackId: String,
    val status: String,
    val progress: Double,
    val title: String = "",
    val error: String = "",
    val projectName: String = "",
    val stage: String = "",
    val message: String = "",
    val cost: Double = 0.0,
    val cueCount: Int = 0,
    val hasSidecars: Boolean = false,
    val canResegment: Boolean = false,
    val config: AiConfig? = null,
)

data class ClassificationEdit(
    val facet: String,
    val value: String,
    val label: String,
    val selected: Boolean,
)

data class WorkListening(val workId: String, val count: Int)

data class Listening(val milliseconds: Long, val tracks: Int, val top: List<WorkListening>)

data class AudioDetails(
    val format: String,
    val codec: String,
    val sampleRate: Int,
    val channels: Int,
    val bitrate: Long,
    val durationMs: Long,
    val title: String = "",
    val bits: Int = 0,
)

data class SpectrumStatus(val permission: Boolean, val running: Boolean)

data class WorkMediaFacts(val captionedTracks: Int, val hasVideo: Boolean, val hasUnknown: Boolean)

data class MediaIndex(val token: Int, val flags: Map<String, Int>, val done: Boolean)

sealed interface Notice {
    data class Error(val message: String) : Notice

    data class Imported(val count: Int) : Notice

    data object Refreshed : Notice

    data object Converted : Notice

    data object ImportCancelled : Notice

    data object Exported : Notice

    data class ImportAuthentication(val options: PrivacyOptions) : Notice

    data class ExportAuthentication(val options: PrivacyOptions) : Notice

    data class ArchivePassword(val name: String) : Notice
}

data class OperationProgress(
    val label: String,
    val completed: Long,
    val total: Long,
    val archiveFiles: Int? = null,
)

data class Download(
    val workId: String,
    val trackIds: List<String> = emptyList(),
    val status: OfflineStatus? = null,
    val error: String = "",
)

data class ClassificationFacet(
    val id: String,
    val label: String,
    val values: Map<String, String>,
    val matchAll: Boolean = false,
)

data class Classification(
    val facets: List<ClassificationFacet> = emptyList(),
    val byWork: Map<String, Map<String, List<String>>> = emptyMap(),
    val mergedContentTags: Boolean = false,
    val editable: Set<String> = emptySet(),
    val pending: Set<String> = emptySet(),
    val rejected: Map<String, String> = emptyMap(),
)

data class KeyStatus(val connected: Boolean)

data class SyncResult(val status: RemoteStatus?, val error: String = "", val pending: Boolean = false)
