package app.mimi.player.core

import app.mimi.player.SubtitleCodec
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

internal fun obj(vararg entries: Pair<String, Any?>) =
    JSONObject().apply { entries.forEach { (key, value) -> if (value != null) put(key, value) } }

internal fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

internal fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).map { optString(it) }

internal fun <T> JSONObject?.fields(read: (String) -> T): Map<String, T> =
    this?.keys()?.asSequence()?.associateWith(read).orEmpty()

internal fun Enum<*>.wire() = name.lowercase(Locale.ROOT)

internal inline fun <reified E : Enum<E>> enumOr(value: String, fallback: E) =
    enumValues<E>().firstOrNull { it.name.equals(value, true) } ?: fallback

/** Scoped snapshot projection. LibraryStore calls work() under its existing store lock. */
object BackendModels {
    @JvmStatic fun indexWorks(works: List<Work>): List<Work> = IndexedRows.from(works, Work::id)

    @JvmStatic
    fun work(w: JSONObject): Work {
        val tracks = w.optJSONArray("tracks").objects().map(::track)
        return workWithTracks(w, indexTracks(tracks))
    }

    @JvmStatic
    fun indexTracks(tracks: List<Track>): List<Track> =
        if (tracks.size > 32) IndexedRows.from(tracks, Track::id) else tracks

    @JvmStatic
    fun track(t: JSONObject): Track =
        Track(
            t.optString("id"),
            t.optString("title"),
            t.optLong("duration"),
            t.optString("folder"),
            t.optString("format"),
            t.optString("displayTitle"),
            t.optJSONArray("subtitles").objects().map {
                SubtitleSource(
                    it.optString("id"),
                    it.optString("name", it.optString("title")),
                    it.optString("format"),
                    it.optString("language"),
                    it.optBoolean("generated"),
                    it.optString("jobId"),
                )
            },
            t.optString("selectedSub"),
            t.optDouble("delay", 0.0),
            name = t.optString("name"),
            sourceName = t.optString("sourceName"),
            audioInfo = t.optJSONObject("audioInfo")?.takeIf { it.length() > 0 }?.let(::audioDetails),
            mediaError = t.optString("mediaError"),
            converted = t.optBoolean("converted"),
            cueSource = t.optString("cueSource"),
            clipStartMs = t.optLong("clipStart"),
            clipEndMs = t.optLong("clipEnd"),
        )

    internal fun audioDetails(p: JSONObject) = AudioDetails(
        p.optString("container"), p.optString("codec"), p.optInt("sampleRate"),
        p.optInt("channels"), p.optLong("bitrate"), p.optLong("duration"),
        p.optString("title"), p.optInt("bits"),
    )

    @JvmStatic
    fun updateTrack(previous: Work, row: JSONObject): Work {
        val updated = track(row)
        val tracks = previous.tracks
        return previous.copy(
            tracks =
                if (tracks is IndexedRows<Track>) tracks.replace(updated.id, updated)
                else tracks.map { if (it.id == updated.id) updated else it }
        )
    }

    @JvmStatic
    fun workWithTracks(w: JSONObject, tracks: List<Track>): Work {
        val cat = w.optJSONObject("catalog") ?: JSONObject()
        return Work(
            w.optString("id"),
            w.optString("title").ifBlank { w.optString("name") },
            enumOr(w.optString("kind"), Kind.ASMR),
            w.optString("game"),
            w.optString("artist"),
            w.optString("cover"),
            tracks,
            w.optBoolean("favorite"),
            w.optInt("albumOrder"),
            w.optLong("lastPlayed"),
            w.optJSONObject("resume")?.let {
                Resume(it.optString("trackId"), it.optLong("position"))
            },
            w.optString("remoteOrigin").isNotEmpty(),
            w.optBoolean("bundled"),
            catalog(cat),
            artworkKnownMissing = w.optBoolean("artworkKnownMissing"),
            importIssueCount = w.optJSONArray("importIssues")?.length() ?: 0,
            importIssues = w.optJSONArray("importIssues").objects().map {
                ImportIssue(it.optString("name"), it.optString("reason"))
            },
            remoteSeries = (w.opt("remoteSeries") as? String)?.isNotEmpty() == true,
            remoteOnly = w.optString("importMode") == "remote",
        )
    }

    internal fun catalog(cat: JSONObject) = Catalog(cat.optString("shortTitle"), cat.optString("titleZh"),
        cat.optString("titleOriginal"), cat.optString("number"), cat.optJSONArray("tags").strings())

    @JvmStatic
    fun settingsSnapshot(p: JSONObject, publicTab: String, classic: Boolean, publicFieldVisible: Boolean) =
        preferences(p, Preferences())
            .copy(
                publicTab = enumOr(publicTab, PublicTab.OST),
                libraryStyle = if (classic) LibraryStyle.CLASSIC else LibraryStyle.FIELD,
                publicFieldVisible = publicFieldVisible,
            )

    @JvmStatic
    fun updateWorkState(previous: Work, w: JSONObject): Work {
        val r = w.optJSONObject("resume")
        val resume = r?.let { Resume(it.optString("trackId"), it.optLong("position")) }
        val last = w.optLong("lastPlayed")
        val favorite = w.optBoolean("favorite")
        return if (
            previous.resume == resume &&
                previous.lastPlayedMs == last &&
                previous.favorite == favorite
        )
            previous
        else previous.copy(resume = resume, lastPlayedMs = last, favorite = favorite)
    }

    internal fun preferences(p: JSONObject, old: Preferences) =
        Preferences(
            enumOr(p.optString("theme"), old.theme),
            p.optBoolean("clickSounds", old.clickSounds),
            p.optInt("captionSize", old.captionSize),
            p.optInt("libraryColumns", old.libraryColumns),
            enumOr(p.optString("publicTab"), old.publicTab),
            repeat(p.optInt("repeat", old.repeat.ordinal)),
            repeat(p.optInt("ambientRepeat", old.ambientRepeat.ordinal)),
            p.optDouble("speed", old.speed.toDouble()).toFloat(),
            p.optDouble("volume", old.volume.toDouble()).toFloat(),
            p.optDouble("ambientVolume", old.ambientVolume.toDouble()).toFloat(),
        )

    private fun repeat(index: Int) = RepeatMode.entries.getOrElse(index) { RepeatMode.OFF }

    internal fun playback(s: JSONObject, acquired: Long) =
        PlaybackState(
            s.optString("projectId"),
            s.optString("trackId"),
            s.optLong("position"),
            s.optLong("duration"),
            acquired,
            s.optBoolean("playing"),
            s.optBoolean("paused", true),
            s.optBoolean("buffering"),
            s.optBoolean("preparingAudio"),
            s.optBoolean("ended"),
            s.optDouble("speed", 1.0).toFloat(),
            repeat(s.optInt("repeat")),
            s.optDouble("volume", 1.0).toFloat(),
            s.optLong("sleepUntil"),
            s.optInt("sleepMinutes"),
            s.optLong("abA", -1),
            s.optLong("abB", -1),
            s.optString("error"),
        )

    internal fun privacy(p: JSONObject) =
        PrivacyOptions(
            p.optBoolean("configured"),
            p.optBoolean("biometricAvailable"),
            p.optBoolean("biometricEnabled"),
            p.optString("purpose"),
            p.optInt("moveCount"),
        )

    internal fun remote(p: JSONObject) =
        RemoteStatus(
            p.optBoolean("connected"),
            p.optString("url"),
            p.optLong("lastSync"),
            p.optString("route"),
        )

    internal fun offline(p: JSONObject) =
        OfflineStatus(
            p.optInt("total"),
            p.optJSONArray("offlineTrackIds").strings(),
            p.optBoolean("auto"),
            p.optString("directory"),
        )

    internal fun usage(p: JSONObject) = OfflineUsage(p.optLong("bytes"), p.optInt("works"))

    internal fun config(p: JSONObject) =
        AiConfig(
            p.optBoolean("hasKey"),
            p.optString("sttModel"),
            p.optString("translationModel"),
            p.optString("fallbackModel"),
            p.optString("language", "auto"),
            enumOr(p.optString("output"), SubtitleFormat.VTT),
            p.optBoolean("bilingual"),
            p.optDouble("maxCost", 0.0),
            p.optString("glossary"),
        )

    internal fun jobs(p: JSONObject) =
        p.optJSONArray("jobs").objects().map { j ->
            val total = j.optInt("total")
            Job(
                j.optString("id"),
                j.optString("projectId"),
                j.optString("trackId"),
                j.optString("status"),
                if (total > 0) (j.optDouble("completed", 0.0) / total).coerceIn(0.0, 1.0)
                else j.optDouble("progress", 0.0),
                j.optString("title"),
                j.optString("error"),
                j.optString("projectName"),
                j.optString("stage"),
                j.optString("message"),
                j.optDouble("cost", 0.0),
                j.optInt("cueCount"),
                (j.optJSONArray("sidecars")?.length() ?: 0) > 0,
                j.optBoolean("canResegment"),
                j.optJSONObject("config")?.let(::config),
            )
        }

    internal fun cues(arr: JSONArray) =
        arr.objects().mapIndexed { i, c ->
            Cue(
                c.optString("id", i.toString()),
                Math.round(c.optDouble("start", 0.0) * 1000),
                Math.round(c.optDouble("end", 0.0) * 1000),
                c.optString("text"),
                c.optString("original"),
            )
        }

    // LibraryStore.subtitlePayload returns normalized WebVTT for every input format.
    // Generated bilingual subtitles additionally carry the original text in structured cues.
    internal fun cues(p: JSONObject): List<Cue> =
        p.optJSONArray("cues")?.let(::cues)
            ?: SubtitleCodec.parse(p.optString("content"), "vtt").mapIndexed { i, c ->
                Cue(
                    i.toString(),
                    Math.round(c.start * 1000),
                    Math.round(c.end * 1000),
                    c.text,
                    c.original,
                )
            }

    internal fun classification(p: JSONObject): Classification {
        val f =
            p.optJSONArray("facets").objects().map { d ->
                val values = d.optJSONObject("values")
                ClassificationFacet(
                    d.optString("id"),
                    d.optString("label", d.optString("name")),
                    values.fields { values!!.optString(it) },
                    d.optString("match") == "all",
                )
            }
        val works = p.optJSONObject("works")
        val rejected = p.optJSONObject("rejected")
        val editable = p.optJSONObject("editable")
        val pending = p.optJSONObject("pending")
        return Classification(
            facets = f,
            byWork = works.fields { w ->
                val facets = works!!.optJSONObject(w)
                facets.fields { facet -> facets!!.optJSONArray(facet).strings() }
            },
            mergedContentTags = p.optBoolean("mergedContentTags"),
            editable = editable?.keys()?.asSequence()?.filter { editable.opt(it) == true }?.toSet().orEmpty(),
            pending = pending?.keys()?.asSequence()?.filter { pending.optInt(it) > 0 }?.toSet().orEmpty(),
            rejected = rejected.fields { rejected!!.optString(it) },
        )
    }
}
