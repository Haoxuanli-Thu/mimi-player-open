package app.mimi.player.core

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONArray
import org.json.JSONObject

/** Native requests and JSON projections run on a dedicated worker. */
class NativeMimiCore(private val host: JavaCoreHost) : MimiCore, Closeable {
    private val worker = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val session = CoroutineScope(SupervisorJob() + worker)
    private val nextId = AtomicInteger(-1)
    private val monitor = Any()

    private class Request(val epoch: Long, val reply: CompletableDeferred<Any?>, val transport: Boolean)

    // Commands are issued on the UI thread, replies on the host thread and samples decoded on
    // the worker. A sample captured before a tap must never undo the newer intent.
    private var transportRevision = 0L
    private var pendingTransport = 0

    private val callers = mutableMapOf<Int, Request>()
    private val ready = CompletableDeferred<Unit>()
    private val backendDemand = CountDownLatch(1)
    private var closed = false
    private var confirmedViewVersion = 0L
    private val libraries = MutableStateFlow(LibrarySnapshot())
    private val playerState = MutableStateFlow(PlaybackState())
    private val prefs = MutableStateFlow(Preferences())
    private val scopeState = MutableStateFlow(Privacy())
    private val classes = MutableStateFlow(Classification())
    private val subtitleJobs = MutableStateFlow(emptyList<Job>())
    private val ai = MutableStateFlow(AiConfig())
    private val text = MutableStateFlow<Captions?>(null)
    private val scanningState = MutableStateFlow(false)
    private val permission = MutableStateFlow(false)
    private val alerts = ScopeEvents<Notice>(32)
    private val syncStatus = ScopeEvents<SyncResult>(4)
    private val downloadEvents = ScopeEvents<Download>(8)
    private val bands = ScopeEvents<List<Int>>(1)
    private val mediaIndex = ScopeEvents<MediaIndex>(16)
    private val operations = ScopeEvents<OperationProgress>(8)
    private val refreshes =
        kotlinx.coroutines.channels.Channel<Long>(kotlinx.coroutines.channels.Channel.CONFLATED)
    override val notices = alerts.events

    private fun valid(epoch: Long) = !closed && scopeState.value.epoch == epoch

    fun publishStartup(library: LibrarySnapshot, preferences: Preferences) {
        synchronized(monitor) {
            if (!valid(0) || ready.isCompleted || libraries.value.loaded || library.space != Space.PUBLIC) return
            android.os.Trace.beginSection("mimi:catalog:publish-public-index")
            try {
                prefs.value = preferences
                libraries.value = library
            } finally {
                android.os.Trace.endSection()
            }
        }
    }

    fun startupArtworkAllowed(artwork: Artwork): Boolean = synchronized(monitor) {
        !ready.isCompleted && valid(0) && artwork.epoch == 0L && scopeState.value.space == Space.PUBLIC &&
            libraries.value.work(artwork.workId)?.cover == artwork.reference
    }

    /**
     * Only the cold store worker calls this, after publishing a complete public snapshot.
     * Keep store initialization ahead of later IO commands even if the Activity never draws.
     */
    @androidx.annotation.WorkerThread
    fun awaitBackendDemand(): Boolean = try {
        backendDemand.await(500, TimeUnit.MILLISECONDS)
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }

    fun requireBackend() = backendDemand.countDown()

    private suspend fun awaitBackend() {
        if (!ready.isCompleted) requireBackend()
        ready.await()
    }

    fun backendReady() {
        synchronized(monitor) { if (!closed) ready.complete(Unit) }
    }

    fun confirmPreferences(epoch: Long, committed: Preferences) = publish(epoch) {
        confirmedViewVersion++
        prefs.value = prefs.value.copy(
            libraryStyle = committed.libraryStyle,
            publicFieldVisible = committed.publicFieldVisible,
        )
    }

    /** An earlier refresh may finish after the UI has acknowledged a durable room-view write. */
    private fun refreshPreferences(epoch: Long, library: LibrarySnapshot? = null) {
        val version = synchronized(monitor) { confirmedViewVersion }
        val read = host.readPreferences(epoch)
        publish(epoch) {
            if (read != null) {
                prefs.value = if (confirmedViewVersion == version) read else read.copy(
                    libraryStyle = prefs.value.libraryStyle,
                    publicFieldVisible = prefs.value.publicFieldVisible,
                )
            }
            if (library != null) libraries.value = library
        }
    }

    private inline fun publish(epoch: Long, assign: () -> Unit) =
        synchronized(monitor) { if (valid(epoch)) assign() }

    /**
     * Called synchronously at the existing HiddenAccess ticket change, before exposing the new
     * space.
     */
    fun changeScope(hidden: Boolean, epoch: Long, destination: String) {
        synchronized(monitor) {
            if (closed) return
            val space = if (hidden) Space.HIDDEN else Space.PUBLIC
            libraries.value = LibrarySnapshot(space = space, epoch = epoch)
            transportRevision++
            pendingTransport = 0
            playerState.value = PlaybackState()
            text.value = null
            subtitleJobs.value = emptyList()
            ai.value = AiConfig()
            classes.value = Classification()
            scanningState.value = false
            alerts.reset()
            syncStatus.reset()
            downloadEvents.reset()
            bands.reset()
            mediaIndex.reset()
            operations.reset()
            prefs.value = Preferences()
            scopeState.value = Privacy(space, epoch, destination)
            callers.values.forEach { it.reply.cancel(CancellationException("Space changed")) }
            callers.clear()
        }
    }

    override fun close() {
        synchronized(monitor) {
            if (closed) return
            changeScope(false, scopeState.value.epoch + 1, "public")
            closed = true
            ready.cancel()
        }
        requireBackend()
        session.cancel()
        worker.close()
    }

    init {
        session.launch {
            for (epoch in refreshes) {
                val snapshot = host.readLibrary(epoch) ?: continue
                refreshPreferences(epoch, snapshot)
            }
        }
    }

    fun refreshLibrary(epoch: Long) {
        synchronized(monitor) {
            if (valid(epoch)) refreshes.trySend(epoch)
        }
    }

    fun resolve(id: Int, value: Any?, error: String?) {
        synchronized(monitor) {
            val req = callers.remove(id) ?: return
            if (req.transport && valid(req.epoch)) pendingTransport--
            if (!valid(req.epoch)) req.reply.cancel()
            else if (!error.isNullOrEmpty()) req.reply.completeExceptionally(IOException(error))
            else req.reply.complete(value)
        }
    }

    private suspend fun <T> request(
        action: String,
        args: () -> JSONObject = { JSONObject() },
        requestedEpoch: Long = scopeState.value.epoch,
        transport: Boolean = false,
        decode: (Any?) -> T,
    ): T {
        return withContext(worker) {
            awaitBackend()
            val id = nextId.getAndDecrement()
            val req =
                synchronized(monitor) {
                    if (!valid(requestedEpoch)) throw CancellationException("Space changed")
                    Request(requestedEpoch, CompletableDeferred(), transport).also { callers[id] = it }
                }
            try {
                host.submit(action, args(), id, req.epoch)
                val value = req.reply.await()
                if (
                    !synchronized(monitor) { valid(req.epoch) } &&
                        !(value == true &&
                            action in
                                setOf(
                                    "hidden-lock",
                                    "hidden-pin-unlock",
                                    "hidden-pin-setup",
                                    "hidden-biometric-unlock",
                                ))
                )
                    throw CancellationException("Space changed")
                decode(value)
            } finally {
                synchronized(monitor) {
                    if (callers.remove(id)?.transport == true && valid(requestedEpoch)) pendingTransport--
                }
            }
        }
    }

    private suspend fun run(action: String, args: () -> JSONObject = { JSONObject() }) =
        request(action, args) { Unit }

    private suspend fun <T> objectResult(
        action: String,
        args: () -> JSONObject = { JSONObject() },
        decode: (JSONObject) -> T,
    ) =
        request(action, args) {
            decode(it as? JSONObject ?: throw IOException("Invalid backend reply for " + action))
        }

    private fun ids(workId: String, trackId: String) =
        obj("projectId" to workId, "trackId" to trackId)

    private fun transport(action: String, intent: PlaybackState, args: () -> JSONObject = { JSONObject() }) {
        val epoch: Long
        val revision: Long
        synchronized(monitor) {
            if (closed) return
            epoch = scopeState.value.epoch
            revision = ++transportRevision
            pendingTransport++
            playerState.value = intent
        }
        // The originating screen can disappear as soon as it opens the deck. The session owns
        // submission and acknowledgement, including a pause while the queue is still building.
        session.launch {
            try {
                request(action, args, epoch, transport = true) { Unit }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                publish(epoch) {
                    if (revision == transportRevision) {
                        val message = failure.message ?: "音频无法播放"
                        playerState.value = intent.copy(playing = false, paused = true, buffering = false, error = message)
                        alerts.tryEmit(Notice.Error(message))
                    }
                }
            }
        }
    }

    private fun acceptSample(epoch: Long, sample: () -> PlaybackState?) {
        val revision = synchronized(monitor) {
            if (!valid(epoch) || pendingTransport != 0) return
            transportRevision
        }
        session.launch {
            val next = sample() ?: return@launch
            publish(epoch) {
                if (revision != transportRevision) return@publish
                val previous = playerState.value
                playerState.value = next
                if (next.error.isNotEmpty() && next.error != previous.error) alerts.tryEmit(Notice.Error(next.error))
            }
        }
    }

    fun playbackSample(value: JSONObject, acquiredNanos: Long, epoch: Long) = acceptSample(epoch) {
        BackendModels.playback(value, acquiredNanos)
    }

    /** Delivered only for actual changes of the active player's position, in control-event order. */
    fun playbackPosition(mediaId: String, positionMs: Long, acquiredNanos: Long, epoch: Long) = acceptSample(epoch) {
        val current = playerState.value
        if (current.rendering && mediaId == "${current.workId}:${current.trackId}" &&
            acquiredNanos >= current.sampledAtElapsedNanos && positionMs > current.positionMs
        ) current.copy(positionMs = positionMs, sampledAtElapsedNanos = acquiredNanos) else null
    }

    /** SpectrumTap allocates and transfers ownership of each completed FFT frame. */
    fun spectrumFrame(levels: IntArray, epoch: Long) = publish(epoch) {
        if (playerState.value.rendering) bands.tryEmit(levels.asList())
    }

    fun event(type: String, value: Any?, epoch: Long) {
        session.launch {
            if (!synchronized(monitor) { valid(epoch) }) return@launch
            val p = value as? JSONObject ?: JSONObject()
            when (type) {
                "preferences" -> refreshPreferences(epoch)
                "favorite" -> refreshLibrary(epoch)
                "classification" -> {
                    val next = BackendModels.classification(p)
                    publish(epoch) { classes.value = next }
                }
                "ai-config" -> {
                    val next = BackendModels.config(p)
                    publish(epoch) { ai.value = next }
                }
                "jobs" -> {
                    val next = BackendModels.jobs(p)
                    publish(epoch) { subtitleJobs.value = next }
                }
                "spectrum" -> {
                    val a = value as? JSONArray ?: return@launch
                    val next = List(a.length()) { a.optInt(it) }
                    publish(epoch) { if (playerState.value.rendering) bands.tryEmit(next) }
                }
                "spectrum-permission" -> publish(epoch) { permission.value = value == true }
                "media-index" -> {
                    val flags = p.optJSONObject("flags")
                    val next =
                        MediaIndex(
                            p.optInt("token"),
                            flags.fields { flags!!.optInt(it) },
                            p.optBoolean("done"),
                        )
                    publish(epoch) { mediaIndex.tryEmit(next) }
                }
                "remote-sync" -> {
                    val e = p.optString("error")
                    val next = SyncResult(if (e.isEmpty()) BackendModels.remote(p) else null, e, p.optBoolean("pending"))
                    publish(epoch) { syncStatus.tryEmit(next) }
                }
                "remote-download",
                "remote-download-progress" -> {
                    val next =
                        Download(
                            p.optString("projectId"),
                            p.optJSONArray("trackIds").strings(),
                            p.optJSONObject("status")?.let(BackendModels::offline),
                            p.optString("error"),
                        )
                    publish(epoch) { downloadEvents.tryEmit(next) }
                }
                "scan" -> publish(epoch) { scanningState.value = value == true }
                "archive-progress",
                "convert-progress" -> {
                    val next =
                        OperationProgress(
                            p.optString("title", p.optString("name")),
                            p.optLong("position", p.optLong("bytes")),
                            p.optLong("duration", p.optLong("total")),
                            if (type == "archive-progress") p.optInt("files") else null,
                        )
                    publish(epoch) { operations.tryEmit(next) }
                }
                else -> {
                    val notice =
                        when (type) {
                            "error" -> Notice.Error(value?.toString().orEmpty())
                            "imported" -> Notice.Imported((value as? Number)?.toInt() ?: 0)
                            "refreshed" -> Notice.Refreshed
                            "converted" -> Notice.Converted
                            "exported" -> Notice.Exported
                            "import-cancelled" -> Notice.ImportCancelled
                            "archive-password" -> Notice.ArchivePassword(value?.toString().orEmpty())
                            "hidden-import-auth" -> Notice.ImportAuthentication(BackendModels.privacy(p))
                            "hidden-export-auth" -> Notice.ExportAuthentication(BackendModels.privacy(p))
                            else -> return@launch
                        }
                    publish(epoch) { alerts.tryEmit(notice) }
                }
            }
        }
    }

    override val library =
        object : LibraryCore {
            override val state = libraries.asStateFlow()
            override val classification = classes.asStateFlow()

            override suspend fun snapshot(): LibrarySnapshot =
                withContext(worker) {
                    if (!ready.isCompleted && libraries.value.loaded) return@withContext libraries.value
                    awaitBackend()
                    val epoch = scopeState.value.epoch
                    val next =
                        host.readLibrary(epoch) ?: throw CancellationException("Space changed")
                    publish(epoch) { libraries.value = next }
                    if (!synchronized(monitor) { valid(epoch) })
                        throw CancellationException("Space changed")
                    next
                }

            override suspend fun favorite(workId: String) =
                request("favorite", { obj("projectId" to workId) }) { it as Boolean }

            override suspend fun refresh(workId: String) =
                run("refresh") { obj("projectId" to workId) }

            override suspend fun updateCatalog(workId: String, catalog: Catalog) =
                run("work-catalog") {
                    with(catalog) {
                        obj(
                            "projectId" to workId,
                            "catalog" to
                                obj(
                                    "shortTitle" to shortTitle,
                                    "titleZh" to titleZh,
                                    "titleOriginal" to titleOriginal,
                                    "number" to number,
                                    "tags" to JSONArray(tags),
                                ),
                        )
                    }
                }

            override suspend fun editClassification(
                workId: String,
                changes: List<ClassificationEdit>,
            ) {
                objectResult(
                    "classification-edit",
                    {
                        obj(
                            "projectId" to workId,
                            "changes" to
                                JSONArray(
                                    changes.map {
                                        obj(
                                            "facet" to it.facet,
                                            "value" to it.value,
                                            "label" to it.label,
                                            "present" to it.selected,
                                        )
                                    }
                                ),
                        )
                    },
                ) { response ->
                    response.optJSONObject("classification")?.let {
                        classes.value = BackendModels.classification(it)
                    }
                }
            }

            override suspend fun renameTrack(workId: String, trackId: String, title: String) =
                run("track-title") { ids(workId, trackId).put("title", title) }

            override suspend fun remove(workId: String) =
                run("remove") { obj("projectId" to workId) }

            override suspend fun removeBatch(workIds: Set<String>) =
                run("remove-batch") { obj("projectIds" to JSONArray(workIds)) }

            override suspend fun artwork(workId: String): Artwork? {
                val current = libraries.value
                val work = current.work(workId) ?: return null
                if (work.cover.isNotBlank())
                    return Artwork(
                        work.id,
                        work.cover,
                        current.epoch,
                        work.cover.hashCode().toLong(),
                    )
                if (work.artworkKnownMissing) return null
                val epoch = scopeState.value.epoch
                return request("project-artwork", { obj("projectId" to workId) }) {
                    (it as? String)?.takeIf(String::isNotEmpty)?.let { ref ->
                        Artwork(workId, ref, epoch, ref.hashCode().toLong())
                    }
                }
            }

            override suspend fun readArtwork(artwork: Artwork): ByteArray? =
                withContext(Dispatchers.IO) {
                    if (scopeState.value.epoch != artwork.epoch) null
                    else {
                        val cached = host.readArtwork(artwork)
                        if (cached != null || scopeState.value.epoch != artwork.epoch)
                            return@withContext cached.takeIf {
                                scopeState.value.epoch == artwork.epoch
                            }
                        // A cache file may have been removed between catalog projection and decode.
                        if (libraries.value.work(artwork.workId)?.cover != artwork.reference)
                            return@withContext null
                        val repaired =
                            request("project-artwork", { obj("projectId" to artwork.workId) }) {
                                it as? String
                            }
                        if (repaired.isNullOrEmpty() || scopeState.value.epoch != artwork.epoch)
                            return@withContext null
                        host.readArtwork(artwork.copy(reference = repaired)).takeIf {
                            scopeState.value.epoch == artwork.epoch
                        }
                    }
                }
        }
    override val playback =
        object : PlaybackCore {
            override val state = playerState.asStateFlow()

            override suspend fun play(workId: String, trackId: String, positionMs: Long) {
                val current = state.value
                val same = current.workId == workId && current.trackId == trackId
                if (same && (positionMs < 0 || current.buffering && current.positionMs == positionMs)) {
                    if (!current.playRequested) toggle()
                    return
                }
                val work = libraries.value.work(workId)
                val start = if (positionMs >= 0) positionMs else
                    work?.resume?.takeIf { it.trackId == trackId }?.positionMs ?: 0L
                val intent = current.copy(
                    workId = workId, trackId = trackId, positionMs = start,
                    durationMs = work?.track(trackId)?.durationMs ?: 0L,
                    playing = false, paused = false, buffering = true, preparingAudio = false,
                    ended = false, error = "",
                )
                transport("play", intent) { ids(workId, trackId).put("position", start) }
            }

            override suspend fun toggle() {
                val current = state.value
                if (current.trackId.isEmpty()) return run("toggle")
                val play = !current.playRequested
                transport("toggle", current.copy(
                    playing = false, paused = !play, buffering = play, ended = false, error = "",
                )) { obj("playWhenReady" to play) }
            }

            override suspend fun seekTo(positionMs: Long) =
                run("seek") { obj("position" to positionMs) }

            private suspend fun step(direction: Int) {
                val current = state.value
                val work = libraries.value.work(current.workId)
                val index = work?.trackIndex(current.trackId) ?: -1
                if (work == null || index < 0) return run(if (direction > 0) "next" else "previous")
                val target = if (current.repeat == RepeatMode.ALL) (index + direction).mod(work.tracks.size)
                    else index + direction
                val track = work.tracks.getOrNull(target)
                if (track != null) play(work.id, track.id)
                else if (direction < 0) seekTo(0L)
            }

            override suspend fun previous() = step(-1)

            override suspend fun next() = step(1)

            override suspend fun setSpeed(value: Float) =
                run("speed") { obj("value" to value.toDouble()) }

            override suspend fun setRepeat(value: RepeatMode) =
                run("repeat") { obj("value" to value.ordinal) }

            override suspend fun setVolume(value: Float) =
                run("volume") { obj("value" to value.toDouble()) }

            override suspend fun setSleep(minutes: Int) = run("sleep") { obj("minutes" to minutes) }

            override suspend fun markAB() = run("ab")

            override suspend fun prepare(workId: String, trackId: String) =
                run("prepare-local-track") { ids(workId, trackId) }

            override suspend fun clearPreparation() = run("clear-local-track-preparation")

            private fun hint(action: String, epoch: Long, args: () -> JSONObject) {
                session.launch {
                    try {
                        request(action, args, epoch) { Unit }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Preparation is optional. Only an actual play command may report an error.
                    }
                }
            }

            override fun warmRoute() = hint("warm-playback-route", scopeState.value.epoch) { JSONObject() }

            override fun pressTrack(workId: String, trackId: String): () -> Unit {
                val epoch = scopeState.value.epoch
                val token = nextId.getAndDecrement()
                hint("press-track", epoch) { ids(workId, trackId).put("press", token) }
                return { hint("cancel-track-press", epoch) { obj("press" to token) } }
            }
        }
    override val settings =
        object : SettingsCore {
            override val preferences = prefs.asStateFlow()

            override suspend fun setTheme(value: Theme) =
                run("theme") { obj("value" to value.wire()) }

            override suspend fun setCaptionSize(value: Int) =
                run("caption-size") { obj("value" to value) }

            override suspend fun setLibraryColumns(value: Int) =
                run("library-columns") { obj("value" to value) }

            override suspend fun setPublicTab(value: PublicTab) =
                run("public-tab") { obj("value" to value.wire()) }

            override suspend fun setClickSounds(value: Boolean) =
                run("click-sounds") { obj("value" to value) }

            override suspend fun setPublicFieldVisible(value: Boolean) =
                run("public-field-visible") { obj("visible" to value) }

            override suspend fun setLibraryStyle(value: LibraryStyle) =
                run("library-style") { obj("value" to value.wire()) }

            override suspend fun useVinylStyle() = run("ui-style") { obj("value" to "vinyl") }

            override suspend fun feedback(kind: Feedback) =
                request("feedback", { obj("kind" to kind.wire()) }) { it == true }
        }
    override val hidden =
        object : HiddenCore {
            override val privacy = scopeState.asStateFlow()

            override suspend fun prepare(workIdsToMove: Set<String>) =
                objectResult(
                    "hidden-prepare",
                    {
                        if (workIdsToMove.isEmpty()) JSONObject()
                        else obj("projectIds" to JSONArray(workIdsToMove))
                    },
                    BackendModels::privacy,
                )

            override suspend fun cancel() = run("hidden-cancel")

            override suspend fun options() =
                objectResult("hidden-options", decode = BackendModels::privacy)

            override suspend fun setupPin(
                pin: String,
                confirmation: String,
                enableBiometric: Boolean,
            ) =
                run("hidden-pin-setup") {
                    obj(
                        "pin" to pin,
                        "confirmation" to confirmation,
                        "enableBiometric" to enableBiometric,
                    )
                }

            override suspend fun unlockPin(pin: String, enableBiometric: Boolean) =
                run("hidden-pin-unlock") { obj("pin" to pin, "enableBiometric" to enableBiometric) }

            override suspend fun changePin(previous: String, pin: String, confirmation: String) =
                run("hidden-pin-change") {
                    obj("previous" to previous, "pin" to pin, "confirmation" to confirmation)
                }

            override suspend fun unlockBiometric() = run("hidden-biometric-unlock")

            override suspend fun enableBiometric(pin: String) =
                run("hidden-biometric-enable") { obj("pin" to pin) }

            override suspend fun disableBiometric() = run("hidden-biometric-disable")

            override suspend fun restore(workId: String) =
                run("hidden-restore") { obj("projectId" to workId) }

            override suspend fun lock() = run("hidden-lock")
        }
    override val remote =
        object : RemoteCore {
            override val syncEvents = syncStatus.events
            override val downloads = downloadEvents.events

            override suspend fun status() =
                objectResult("remote-status", decode = BackendModels::remote)

            override suspend fun pair(code: String) =
                objectResult("remote-pair", { obj("code" to code) }, BackendModels::remote)

            override suspend fun sync() = run("remote-sync")

            override suspend fun offlineUsage() =
                objectResult("remote-offline-usage", decode = BackendModels::usage)

            override suspend fun clearOffline() =
                objectResult("remote-offline-clear", decode = BackendModels::usage)

            override suspend fun deleteOffline(workId: String) =
                objectResult(
                    "remote-offline-delete",
                    { obj("projectId" to workId) },
                    BackendModels::offline,
                )

            override suspend fun workStatus(workId: String) =
                objectResult("remote-work", { obj("projectId" to workId) }, BackendModels::offline)

            override suspend fun toggleSeries(workId: String) =
                objectResult(
                    "remote-series",
                    { obj("projectId" to workId) },
                    BackendModels::offline,
                )

            override suspend fun download(workId: String) =
                run("remote-download") { obj("projectId" to workId) }
        }
    override val subtitles =
        object : SubtitlesCore {
            override val jobs = subtitleJobs.asStateFlow()
            override val config = ai.asStateFlow()
            override val captions = text.asStateFlow()

            override suspend fun read(workId: String, trackId: String, selected: String): Captions {
                val epoch = scopeState.value.epoch
                val track = libraries.value.work(workId)?.track(trackId)
                val sourceId = track?.subtitleSelection(selected) ?: selected
                // Embedded tracks belong to video playback, never to LibraryStore.readSubtitle.
                if (sourceId == "embedded" || sourceId == "off" || sourceId.isBlank()) {
                    return Captions(workId, trackId, sourceId, emptyList()).also {
                        publish(epoch) { text.value = it }
                    }
                }
                return objectResult(
                    "subtitles",
                    { ids(workId, trackId).put("selected", sourceId) },
                ) { p ->
                    Captions(workId, trackId, sourceId, BackendModels.cues(p)).also {
                        publish(epoch) { text.value = it }
                    }
                }
            }

            override suspend fun setPreference(
                workId: String,
                trackId: String,
                selected: String,
                delaySeconds: Double,
            ) =
                run("subtitle-pref") {
                    ids(workId, trackId).put("selected", selected).put("delay", delaySeconds)
                }

            override suspend fun readConfig() =
                objectResult("ai-config-get", decode = BackendModels::config)

            override suspend fun saveConfig(settings: SettingsPatch) =
                objectResult(
                    "ai-config-save",
                    {
                        with(settings) {
                            obj(
                                "sttModel" to sttModel,
                                "translationModel" to translationModel,
                                "fallbackModel" to fallbackModel,
                                "language" to language,
                                "output" to output?.wire(),
                                "bilingual" to bilingual,
                                "maxCost" to maxCost,
                                "glossary" to glossary,
                                "apiKey" to apiKey,
                                "clearKey" to clearKey,
                            )
                        }
                    },
                    BackendModels::config,
                )

            override suspend fun checkKey() =
                objectResult("ai-check") { KeyStatus(it.optBoolean("connected")) }

            override suspend fun listJobs() = objectResult("ai-jobs", decode = BackendModels::jobs)

            override suspend fun start(
                workId: String,
                trackId: String,
                mode: String,
                wholeWork: Boolean,
            ) = run("ai-start") { ids(workId, trackId).put("mode", mode).put("project", wholeWork) }

            override suspend fun control(jobId: String, command: JobCommand) =
                run("ai-control") {
                    obj(
                        "jobId" to jobId,
                        "command" to
                            (if (command == JobCommand.DELETE) "remove" else command.wire()),
                    )
                }

            override suspend fun controlAll(command: JobCommand) =
                run("ai-control-all") {
                    obj(
                        "command" to
                            (if (command == JobCommand.DELETE) "remove" else command.wire())
                    )
                }

            override suspend fun draft(jobId: String) =
                request("ai-draft", { obj("jobId" to jobId) }) {
                    BackendModels.cues(it as JSONArray)
                }

            override suspend fun saveDraft(jobId: String, cues: List<Cue>) =
                run("ai-save-draft") {
                    obj(
                        "jobId" to jobId,
                        "cues" to
                            JSONArray(
                                cues.map {
                                    obj(
                                        "start" to it.startMs / 1000.0,
                                        "end" to it.endMs / 1000.0,
                                        "text" to it.text,
                                        "original" to it.original,
                                    )
                                }
                            ),
                    )
                }

            override suspend fun saveBeside(
                jobId: String,
                workId: String,
                trackId: String,
                format: SubtitleFormat,
            ) =
                run("ai-save-beside") {
                    ids(workId, trackId).put("jobId", jobId).put("format", format.wire())
                }

            override suspend fun export(jobId: String, format: SubtitleFormat) =
                run("ai-export") { obj("jobId" to jobId, "format" to format.wire()) }
        }
    override val transfers =
        object : TransferCore {
            override val scanning = scanningState.asStateFlow()
            override val progress = operations.events

            override suspend fun chooseFolder(mode: ImportMode) =
                run("import") {
                    obj("mode" to if (mode == ImportMode.FOLDER) "library" else "project")
                }

            override suspend fun chooseFiles() = run("import-files")

            override suspend fun submitPassword(password: String) =
                run("import-password") { obj("password" to password) }

            override suspend fun cancelImport() = run("import-cancel")

            override suspend fun convertAudio(workId: String, trackId: String) =
                run("convert-audio") { ids(workId, trackId) }

            override suspend fun restoreAudio(workId: String, trackId: String) =
                run("restore-audio") { ids(workId, trackId) }
        }
    override val stats =
        object : StatsCore {
            override suspend fun listening(period: Period) =
                objectResult("listening-stats", { obj("period" to period.wire()) }) { p ->
                    Listening(
                        p.optLong("milliseconds"),
                        p.optInt("tracks"),
                        p.optJSONArray("top").objects().map {
                            WorkListening(it.optString("id"), it.optInt("count"))
                        },
                    )
                }
        }
    override val media: MediaCore =
        object : MediaCore, NativeVideoOutput {
            override fun attach(
                view: org.videolan.libvlc.util.VLCVideoLayout,
                workId: String,
                trackId: String,
                captions: Boolean,
            ) = host.attachVideo(view, workId, trackId, captions)

            override fun detach(view: org.videolan.libvlc.util.VLCVideoLayout) =
                host.detachVideo(view)

            override val index = mediaIndex.events
            override val spectrum = bands.events
            override val spectrumPermission = permission.asStateFlow()

            override suspend fun cachedWorkFacts(workId: String): WorkMediaFacts? {
                val snapshot = libraries.value
                val work = snapshot.work(workId) ?: return null
                return withContext(Dispatchers.IO) {
                    awaitBackend()
                    if (scopeState.value.epoch != snapshot.epoch) return@withContext null
                    host.readWorkMediaFacts(snapshot.epoch, work).takeIf {
                        libraries.value.epoch == snapshot.epoch &&
                            libraries.value.work(workId)?.tracks === work.tracks
                    }
                }
            }

            override suspend fun scan(token: Int) = run("media-index") { obj("token" to token) }

            override suspend fun probeVideo(workId: String, trackId: String) =
                request("video-probe", { ids(workId, trackId) }) { (it as Number).toInt() }

            override suspend fun fullscreen(workId: String, trackId: String, enabled: Boolean) =
                run("video-fullscreen") { ids(workId, trackId).put("enabled", enabled) }

            override suspend fun audioDetails(workId: String, trackId: String) =
                objectResult("audio-details", { ids(workId, trackId) }, BackendModels::audioDetails)

            override suspend fun setSpectrum(on: Boolean, ask: Boolean) =
                objectResult("spectrum", { obj("on" to on, "ask" to ask) }) { p ->
                    SpectrumStatus(p.optBoolean("permission"), p.optBoolean("running")).also {
                        permission.value = it.permission
                    }
                }
        }
}
