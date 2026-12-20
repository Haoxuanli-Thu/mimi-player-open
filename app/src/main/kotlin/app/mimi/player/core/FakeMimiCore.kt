package app.mimi.player.core

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** In-memory preview/test session. Provide a deterministic monotonic clock for frame tests. */
class FakeMimiCore(
    works: List<Work> = fixture(),
    private val nowNanos: () -> Long = System::nanoTime,
    private val artworkBytes: suspend (String) -> ByteArray? = { null },
) : MimiCore {
    private var publicWorks = IndexedRows.from(works.filter { it.kind != Kind.ASMR }, Work::id)
    private var hiddenWorks = IndexedRows.from(works.filter { it.kind == Kind.ASMR }, Work::id)

    private fun visibleWorks() = if (scope.value.space == Space.HIDDEN) hiddenWorks else publicWorks

    private fun moveIds(ids: Set<String>, toHidden: Boolean) {
        val from = if (toHidden) publicWorks else hiddenWorks
        val to = if (toHidden) hiddenWorks else publicWorks
        val moved = ids.mapNotNull(from::row)
        val remaining = IndexedRows.from(from.filterNot { it.id in ids }, Work::id)
        val combined = IndexedRows.from(to + moved, Work::id)
        if (toHidden) {
            publicWorks = remaining
            hiddenWorks = combined
        } else {
            hiddenWorks = remaining
            publicWorks = combined
        }
    }

    private val scope = MutableStateFlow(Privacy())
    private val snapshotFlow = MutableStateFlow(LibrarySnapshot())
    private val controlFlow = MutableStateFlow(Preferences())
    private val clock = MutableStateFlow(PlaybackState())
    private val messages = MutableSharedFlow<Notice>(extraBufferCapacity = 32)
    override val notices = messages.asSharedFlow()
    private val facets = MutableStateFlow(Classification())
    private val caption = MutableStateFlow<Captions?>(null)
    private val configFlow = MutableStateFlow(AiConfig())
    private val jobList = MutableStateFlow(emptyList<Job>())
    private val drafts = mutableMapOf<String, List<Cue>>()
    private val scan = MutableStateFlow(false)
    private val remoteEvents = MutableSharedFlow<SyncResult>(extraBufferCapacity = 4)
    private val downloaded = MutableSharedFlow<Download>(extraBufferCapacity = 4)
    private val downloadStatus = mutableMapOf<String, OfflineStatus>()
    private var pin: String? = null
    private var challenge: Set<String>? = null
    private var remoteStatus = RemoteStatus(false, "", 0, "")
    private val styles = mutableMapOf<Space, LibraryStyle>()

    init {
        publish()
    }

    private fun work(id: String) = visibleWorks().row(id) ?: error("Work unavailable")

    private fun track(id: String, tid: String) = work(id).track(tid) ?: error("Track unavailable")

    private fun publish() {
        val p = scope.value
        snapshotFlow.value =
            LibrarySnapshot(visibleWorks(), p.space, p.epoch, snapshotFlow.value.revision + 1, true)
    }

    private fun replace(id: String, change: (Work) -> Work) {
        val replacement = change(work(id))
        if (scope.value.space == Space.HIDDEN) hiddenWorks = hiddenWorks.replace(id, replacement)
        else publicWorks = publicWorks.replace(id, replacement)
        publish()
    }

    private fun requireHidden() = check(scope.value.space == Space.HIDDEN) { "Hidden space locked" }

    private fun changeScope(space: Space) {
        clock.value = PlaybackState()
        caption.value = null
        configFlow.value = AiConfig()
        jobList.value = emptyList()
        drafts.clear()
        facets.value = Classification()
        scan.value = false
        challenge = null
        controlFlow.update { it.copy(libraryStyle = styles[space] ?: LibraryStyle.FIELD) }
        scope.value =
            Privacy(space, scope.value.epoch + 1, if (space == Space.PUBLIC) "public" else "hidden")
        publish()
    }

    override val library =
        object : LibraryCore {
            override val state = snapshotFlow.asStateFlow()
            override val classification = facets.asStateFlow()

            override suspend fun snapshot() = state.value

            override suspend fun favorite(workId: String): Boolean {
                val next = !work(workId).favorite
                replace(workId) { it.copy(favorite = next) }
                return next
            }

            override suspend fun refresh(workId: String) {
                work(workId)
                messages.emit(Notice.Refreshed)
            }

            override suspend fun updateCatalog(workId: String, catalog: Catalog) =
                replace(workId) { it.copy(catalog = catalog) }

            override suspend fun editClassification(
                workId: String,
                changes: List<ClassificationEdit>,
            ) {
                work(workId)
                facets.update { old ->
                    val tags = old.byWork[workId].orEmpty().toMutableMap()
                    for (edit in changes) {
                        val values = tags[edit.facet].orEmpty().toMutableSet()
                        if (edit.selected) values.add(edit.value) else values.remove(edit.value)
                        tags[edit.facet] = values.toList()
                    }
                    old.copy(byWork = old.byWork + (workId to tags))
                }
            }

            override suspend fun renameTrack(workId: String, trackId: String, title: String) {
                track(workId, trackId)
                replace(workId) { w ->
                    w.copy(
                        tracks =
                            w.tracks.map {
                                if (it.id == trackId) it.copy(displayTitle = title) else it
                            }
                    )
                }
            }

            override suspend fun remove(workId: String) = removeBatch(setOf(workId))

            override suspend fun removeBatch(workIds: Set<String>) {
                workIds.forEach { work(it) }
                val remaining =
                    IndexedRows.from(visibleWorks().filterNot { it.id in workIds }, Work::id)
                if (scope.value.space == Space.HIDDEN) hiddenWorks = remaining
                else publicWorks = remaining
                if (clock.value.workId in workIds) clock.value = PlaybackState()
                publish()
            }

            override suspend fun artwork(workId: String): Artwork? {
                val w = work(workId)
                return w.cover
                    .takeIf { it.isNotEmpty() }
                    ?.let { Artwork(w.id, it, state.value.epoch, it.hashCode().toLong()) }
            }

            override suspend fun readArtwork(artwork: Artwork): ByteArray? {
                if (
                    artwork.epoch != scope.value.epoch ||
                        visibleWorks().row(artwork.workId)?.cover != artwork.reference
                )
                    return null
                val bytes = artworkBytes(artwork.reference)
                return bytes.takeIf { scope.value.epoch == artwork.epoch }
            }
        }
    override val playback =
        object : PlaybackCore {
            override val state = clock.asStateFlow()

            private fun anchor(fn: (PlaybackState) -> PlaybackState) {
                val time = nowNanos()
                clock.update {
                    fn(it.copy(sampledAtElapsedNanos = time))
                }
            }

            override suspend fun play(workId: String, trackId: String, positionMs: Long) {
                val t = track(workId, trackId)
                val start = if (positionMs >= 0) positionMs else
                    work(workId).resume?.takeIf { it.trackId == trackId }?.positionMs ?: 0L
                clock.value =
                    clock.value.copy(
                        workId = workId,
                        trackId = trackId,
                        positionMs =
                            start.coerceIn(
                                0,
                                t.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE,
                            ),
                        durationMs = t.durationMs,
                        sampledAtElapsedNanos = nowNanos(),
                        playing = true,
                        paused = false,
                    )
                replace(workId) {
                    it.copy(
                        resume = Resume(trackId, start),
                        lastPlayedMs = System.currentTimeMillis(),
                    )
                }
            }

            override suspend fun toggle() = anchor {
                it.copy(playing = !it.playRequested, paused = it.playRequested)
            }

            override suspend fun seekTo(positionMs: Long) = anchor {
                it.copy(
                    positionMs =
                        positionMs.coerceIn(
                            0,
                            it.durationMs.takeIf { d -> d > 0 } ?: Long.MAX_VALUE,
                        )
                )
            }

            private suspend fun step(offset: Int) {
                val s = clock.value
                val work = work(s.workId)
                val next = work.tracks.getOrNull(work.trackIndex(s.trackId) + offset) ?: return
                play(s.workId, next.id)
            }

            override suspend fun previous() = step(-1)

            override suspend fun next() = step(1)

            override suspend fun setSpeed(value: Float) {
                anchor { it.copy(speed = value.coerceIn(.5f, 2f)) }
                controlFlow.update { it.copy(speed = state.value.speed) }
            }

            override suspend fun setRepeat(value: RepeatMode) {
                anchor { it.copy(repeat = value) }
                controlFlow.update {
                    if (visibleWorks().row(state.value.workId)?.kind == Kind.AMBIENT)
                        it.copy(ambientRepeat = value)
                    else it.copy(repeat = value)
                }
            }

            override suspend fun setVolume(value: Float) {
                anchor { it.copy(volume = value.coerceIn(0f, 1f)) }
                controlFlow.update {
                    if (visibleWorks().row(state.value.workId)?.kind == Kind.AMBIENT)
                        it.copy(ambientVolume = state.value.volume)
                    else it.copy(volume = state.value.volume)
                }
            }

            override suspend fun setSleep(minutes: Int) = anchor {
                it.copy(
                    sleepMinutes = minutes,
                    sleepUntilMs =
                        if (minutes > 0) System.currentTimeMillis() + minutes * 60000L else 0,
                )
            }

            override suspend fun markAB() = anchor {
                when {
                    it.abA < 0 -> it.copy(abA = it.positionMs)
                    it.abB < 0 -> {
                        require(it.positionMs >= it.abA + 500)
                        it.copy(abB = it.positionMs)
                    }
                    else -> it.copy(abA = -1, abB = -1)
                }
            }

            override suspend fun prepare(workId: String, trackId: String) {
                track(workId, trackId)
            }

            override suspend fun clearPreparation() = Unit
        }
    override val settings =
        object : SettingsCore {
            override val preferences = controlFlow.asStateFlow()

            override suspend fun setTheme(value: Theme) =
                controlFlow.update { it.copy(theme = value) }

            override suspend fun setCaptionSize(value: Int) {
                require(value in listOf(20, 22, 24))
                controlFlow.update { it.copy(captionSize = value) }
            }

            override suspend fun setLibraryColumns(value: Int) {
                require(value in 2..4)
                controlFlow.update { it.copy(libraryColumns = value) }
            }

            override suspend fun setPublicTab(value: PublicTab) {
                check(scope.value.space == Space.PUBLIC)
                controlFlow.update { it.copy(publicTab = value) }
            }

            override suspend fun setClickSounds(value: Boolean) =
                controlFlow.update { it.copy(clickSounds = value) }

            override suspend fun setPublicFieldVisible(value: Boolean) {
                check(scope.value.space == Space.PUBLIC)
                controlFlow.update { it.copy(publicFieldVisible = value) }
            }

            override suspend fun setLibraryStyle(value: LibraryStyle) {
                styles[scope.value.space] = value
                controlFlow.update { it.copy(libraryStyle = value) }
            }

            override suspend fun useVinylStyle() = Unit

            override suspend fun feedback(kind: Feedback) = preferences.value.clickSounds
        }
    override val hidden =
        object : HiddenCore {
            override val privacy = scope.asStateFlow()

            override suspend fun prepare(workIdsToMove: Set<String>): PrivacyOptions {
                check(scope.value.space == Space.PUBLIC)
                workIdsToMove.forEach { work(it) }
                challenge = workIdsToMove.toSet()
                return options()
            }

            override suspend fun cancel() {
                challenge = null
            }

            override suspend fun options() =
                PrivacyOptions(
                    configured = pin != null,
                    purpose = challenge?.let { if (it.isEmpty()) "open" else "move" }.orEmpty(),
                    moveCount = challenge?.size ?: 0,
                )

            private fun enter() {
                val move = checkNotNull(challenge)
                if (move.isEmpty()) changeScope(Space.HIDDEN)
                else {
                    moveIds(move, true)
                    changeScope(Space.PUBLIC)
                }
            }

            override suspend fun setupPin(
                pin: String,
                confirmation: String,
                enableBiometric: Boolean,
            ) {
                check(challenge != null && this@FakeMimiCore.pin == null)
                require(pin.matches(Regex("[0-9]{6}")) && pin == confirmation)
                this@FakeMimiCore.pin = pin
                enter()
            }

            override suspend fun unlockPin(pin: String, enableBiometric: Boolean) {
                check(pin == this@FakeMimiCore.pin)
                enter()
            }

            override suspend fun changePin(previous: String, pin: String, confirmation: String) {
                requireHidden()
                require(
                    previous == this@FakeMimiCore.pin &&
                        pin.matches(Regex("[0-9]{6}")) &&
                        pin == confirmation
                )
                this@FakeMimiCore.pin = pin
            }

            override suspend fun unlockBiometric(): Unit =
                error("Biometric hardware unavailable in fixture")

            override suspend fun enableBiometric(pin: String): Unit =
                error("Biometric hardware unavailable in fixture")

            override suspend fun disableBiometric() {
                requireHidden()
            }

            override suspend fun restore(workId: String) {
                requireHidden()
                require(work(workId).kind != Kind.ASMR)
                moveIds(setOf(workId), false)
                publish()
            }

            override suspend fun lock() {
                changeScope(Space.PUBLIC)
            }
        }

    override val remote =
        object : RemoteCore {
            override val syncEvents = remoteEvents.asSharedFlow()
            override val downloads = downloaded.asSharedFlow()

            private fun publicScope() = check(scope.value.space == Space.PUBLIC)

            override suspend fun status(): RemoteStatus {
                publicScope()
                return remoteStatus
            }

            override suspend fun pair(code: String): RemoteStatus {
                publicScope()
                require(code.isNotBlank())
                remoteStatus = RemoteStatus(true, "fixture", 0, "local")
                return remoteStatus
            }

            override suspend fun sync() {
                publicScope()
                remoteStatus = remoteStatus.copy(lastSyncMs = System.currentTimeMillis())
                remoteEvents.emit(SyncResult(remoteStatus))
            }

            override suspend fun offlineUsage() =
                OfflineUsage(
                    0,
                    snapshotFlow.value.works.count {
                        downloadStatus[it.id]?.offlineTrackIds?.isNotEmpty() == true
                    },
                )

            override suspend fun clearOffline(): OfflineUsage {
                snapshotFlow.value.works.forEach { downloadStatus.remove(it.id) }
                return offlineUsage()
            }

            override suspend fun deleteOffline(workId: String): OfflineStatus {
                work(workId)
                downloadStatus.remove(workId)
                return workStatus(workId)
            }

            override suspend fun workStatus(workId: String): OfflineStatus {
                val w = work(workId)
                return downloadStatus[workId] ?: OfflineStatus(w.tracks.size, emptyList(), false)
            }

            override suspend fun toggleSeries(workId: String): OfflineStatus {
                val s = workStatus(workId)
                return s.copy(auto = !s.auto).also { downloadStatus[workId] = it }
            }

            override suspend fun download(workId: String) {
                val s = workStatus(workId).copy(offlineTrackIds = work(workId).tracks.map { it.id })
                downloadStatus[workId] = s
                downloaded.emit(Download(workId, s.offlineTrackIds, s))
            }
        }
    override val subtitles =
        object : SubtitlesCore {
            override val jobs = jobList.asStateFlow()
            override val config = configFlow.asStateFlow()
            override val captions = caption.asStateFlow()

            override suspend fun read(workId: String, trackId: String, selected: String): Captions {
                requireHidden()
                track(workId, trackId)
                return Captions(workId, trackId, selected, emptyList()).also { caption.value = it }
            }

            override suspend fun setPreference(
                workId: String,
                trackId: String,
                selected: String,
                delaySeconds: Double,
            ) {
                requireHidden()
                track(workId, trackId)
                replace(workId) { w ->
                    w.copy(
                        tracks =
                            w.tracks.map {
                                if (it.id == trackId)
                                    it.copy(
                                        selectedSubtitle = selected,
                                        subtitleDelaySeconds = delaySeconds,
                                    )
                                else it
                            }
                    )
                }
            }

            override suspend fun readConfig(): AiConfig {
                requireHidden()
                return config.value
            }

            override suspend fun saveConfig(settings: SettingsPatch): AiConfig {
                requireHidden()
                configFlow.update { old ->
                    with(settings) {
                        old.copy(
                            hasKey =
                                if (clearKey) false else (!apiKey.isNullOrEmpty() || old.hasKey),
                            sttModel = sttModel ?: old.sttModel,
                            translationModel = translationModel ?: old.translationModel,
                            fallbackModel = fallbackModel ?: old.fallbackModel,
                            language = language ?: old.language,
                            output = output ?: old.output,
                            bilingual = bilingual ?: old.bilingual,
                            maxCost = maxCost ?: old.maxCost,
                            glossary = glossary ?: old.glossary,
                        )
                    }
                }
                return config.value
            }

            override suspend fun checkKey(): KeyStatus {
                requireHidden()
                return KeyStatus(config.value.hasKey)
            }

            override suspend fun listJobs(): List<Job> {
                requireHidden()
                return jobs.value
            }

            override suspend fun start(
                workId: String,
                trackId: String,
                mode: String,
                wholeWork: Boolean,
            ) {
                requireHidden()
                val ts = if (wholeWork) work(workId).tracks else listOf(track(workId, trackId))
                jobList.update { old ->
                    old +
                        ts.mapIndexed { i, t ->
                            Job("qa-job-" + (old.size + i), workId, t.id, "queued", 0.0, t.title)
                        }
                }
            }

            override suspend fun control(jobId: String, command: JobCommand) {
                requireHidden()
                require(jobs.value.any { it.id == jobId })
                jobList.update { rows ->
                    if (command == JobCommand.DELETE) rows.filterNot { it.id == jobId }
                    else
                        rows.map {
                            if (it.id == jobId)
                                it.copy(
                                    status =
                                        when (command) {
                                            JobCommand.PAUSE -> "paused"
                                            JobCommand.CANCEL -> "cancelled"
                                            else -> "queued"
                                        }
                                )
                            else it
                        }
                }
            }

            override suspend fun controlAll(command: JobCommand) {
                requireHidden()
                jobs.value.toList().forEach { control(it.id, command) }
            }

            override suspend fun draft(jobId: String): List<Cue> {
                requireHidden()
                require(jobs.value.any { it.id == jobId })
                return drafts[jobId].orEmpty()
            }

            override suspend fun saveDraft(jobId: String, cues: List<Cue>) {
                draft(jobId)
                drafts[jobId] = cues.toList()
            }

            override suspend fun saveBeside(
                jobId: String,
                workId: String,
                trackId: String,
                format: SubtitleFormat,
            ) {
                draft(jobId)
                track(workId, trackId)
                messages.emit(Notice.Exported)
            }

            override suspend fun export(jobId: String, format: SubtitleFormat) {
                draft(jobId)
                messages.emit(Notice.Exported)
            }
        }
    override val transfers =
        object : TransferCore {
            override val scanning = scan.asStateFlow()
            override val progress = MutableSharedFlow<OperationProgress>().asSharedFlow()

            override suspend fun chooseFolder(mode: ImportMode) {
                requireHidden()
                scan.value = true
            }

            override suspend fun chooseFiles() {
                requireHidden()
                scan.value = true
            }

            override suspend fun submitPassword(password: String) {
                requireHidden()
                check(scan.value)
                require(password.isNotEmpty())
            }

            override suspend fun cancelImport() {
                requireHidden()
                scan.value = false
                messages.emit(Notice.ImportCancelled)
            }

            override suspend fun convertAudio(workId: String, trackId: String) {
                track(workId, trackId)
                messages.emit(Notice.Converted)
            }

            override suspend fun restoreAudio(workId: String, trackId: String) {
                track(workId, trackId)
                messages.emit(Notice.Refreshed)
            }
        }
    override val stats =
        object : StatsCore {
            override suspend fun listening(period: Period): Listening {
                requireHidden()
                return Listening(0, 0, emptyList())
            }
        }
    override val media =
        object : MediaCore {
            private val scans = MutableSharedFlow<MediaIndex>(extraBufferCapacity = 1)
            override val index = scans.asSharedFlow()
            override val spectrum = MutableSharedFlow<List<Int>>().asSharedFlow()
            override val spectrumPermission = MutableStateFlow(false).asStateFlow()

            override suspend fun cachedWorkFacts(workId: String): WorkMediaFacts? {
                val snapshot = snapshotFlow.value
                val work = snapshot.work(workId) ?: return null
                return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    WorkMediaFacts(
                        captionedTracks = work.tracks.count { it.subtitles.isNotEmpty() },
                        hasVideo = false,
                        hasUnknown = work.tracks.any { app.mimi.player.MediaFormats.container(it.format) },
                    ).takeIf { snapshotFlow.value.epoch == snapshot.epoch && snapshotFlow.value.work(workId)?.tracks === work.tracks }
                }
            }

            override suspend fun scan(token: Int) {
                scans.emit(MediaIndex(token, emptyMap(), true))
            }

            override suspend fun probeVideo(workId: String, trackId: String): Int {
                track(workId, trackId)
                return 0
            }

            override suspend fun fullscreen(workId: String, trackId: String, enabled: Boolean) {
                if (enabled) track(workId, trackId)
            }

            override suspend fun audioDetails(workId: String, trackId: String): AudioDetails {
                val t = track(workId, trackId)
                return AudioDetails(t.format, t.format, 0, 0, 0, t.durationMs)
            }

            override suspend fun setSpectrum(on: Boolean, ask: Boolean) =
                SpectrumStatus(false, false)
        }

    companion object {
        fun fixture(): List<Work> {
            val rain =
                Work(
                    "mimi-ambient/rain",
                    "雨声",
                    Kind.AMBIENT,
                    cover = "ambient/rain.png",
                    bundled = true,
                    tracks =
                        listOf(
                            Track("natural-rain", "自然雨声", 35500, format = "opus"),
                            Track("window-rain", "隔窗雨声", 35500, format = "opus"),
                        ),
                )
            val ambient =
                listOf(
                    rain,
                    Work(
                        "mimi-ambient/shore",
                        "海岸",
                        Kind.AMBIENT,
                        cover = "ambient/shore.png",
                        bundled = true,
                        tracks = listOf(Track("shore-waves", "石滩海浪", 54000, format = "opus")),
                    ),
                    Work(
                        "mimi-ambient/room",
                        "室内底噪",
                        Kind.AMBIENT,
                        cover = "ambient/room.png",
                        bundled = true,
                        tracks = listOf(Track("electric-fan", "电风扇", 42500, format = "flac")),
                    ),
                )
            return ambient +
                (0 until 48).map { i ->
                    Work(
                        "qa27-" + i,
                        "QA Album " + (i + 1),
                        if (i < 24) Kind.OST else Kind.ASMR,
                        game = "QA Game " + (i / 3),
                        cover = rain.cover,
                        favorite = i % 2 == 0,
                        tracks =
                            (0 until 26).map { j ->
                                rain.tracks[j % 2].copy(
                                    id = "qa27-t" + i + "-" + j,
                                    title = "QA Track " + (j + 1),
                                )
                            },
                    )
                }
        }
    }
}
