package app.mimi.player.core

import java.io.DataOutputStream
import java.nio.ByteBuffer

/** Versioned, derived bytes for public UI rows. Canonical storage remains library.json. */
internal object PublicIndexCodec {
    fun write(out: DataOutputStream, snapshot: LibrarySnapshot, prefs: Preferences) {
        require(snapshot.space == Space.PUBLIC && snapshot.loaded)
        val dictionary = HashMap<String, Int>()
        fun string(value: String) {
            if (value.isEmpty()) {
                out.writeInt(0)
                return
            }
            val previous = dictionary[value]
            if (previous != null) {
                out.writeInt(previous)
                return
            }
            val bytes = value.toByteArray(Charsets.UTF_8)
            out.writeInt(-bytes.size)
            out.write(bytes)
            dictionary[value] = dictionary.size + 1
        }
        out.writeInt(prefs.theme.ordinal)
        out.writeBoolean(prefs.clickSounds)
        out.writeInt(prefs.captionSize)
        out.writeInt(prefs.libraryColumns)
        out.writeInt(prefs.publicTab.ordinal)
        out.writeInt(prefs.repeat.ordinal)
        out.writeInt(prefs.ambientRepeat.ordinal)
        out.writeFloat(prefs.speed)
        out.writeFloat(prefs.volume)
        out.writeFloat(prefs.ambientVolume)
        out.writeInt(prefs.libraryStyle.ordinal)
        out.writeBoolean(prefs.publicFieldVisible)
        out.writeInt(snapshot.works.size)
        for (work in snapshot.works) {
            require(work.kind != Kind.ASMR)
            string(work.id)
            string(work.title)
            out.writeInt(work.kind.ordinal)
            string(work.game)
            string(work.artist)
            string(work.cover)
            out.writeBoolean(work.favorite)
            out.writeInt(work.albumOrder)
            out.writeLong(work.lastPlayedMs)
            string(work.resume?.trackId.orEmpty())
            out.writeLong(work.resume?.positionMs ?: 0)
            out.writeBoolean(work.remote)
            out.writeBoolean(work.bundled)
            out.writeBoolean(work.artworkKnownMissing)
            out.writeInt(work.importIssueCount)
            out.writeBoolean(work.remoteSeries)
            out.writeBoolean(work.remoteOnly)
            val catalog = work.catalog
            string(catalog.shortTitle)
            string(catalog.titleZh)
            string(catalog.titleOriginal)
            string(catalog.number)
            out.writeInt(catalog.tags.size)
            catalog.tags.forEach(::string)
            out.writeInt(work.tracks.size)
            for (track in work.tracks) {
                string(track.id)
                string(track.title)
                out.writeLong(track.durationMs)
                string(track.folder)
                string(track.format)
                string(track.displayTitle)
                string(track.selectedSubtitle)
                out.writeDouble(track.subtitleDelaySeconds)
                out.writeInt(track.subtitles.size)
                for (sub in track.subtitles) {
                    string(sub.id)
                    string(sub.title)
                    string(sub.format)
                    string(sub.language)
                }
            }
        }
    }

    fun read(bytes: ByteBuffer): Pair<LibrarySnapshot, Preferences> {
        val strings = arrayListOf("")
        fun string(): String {
            val code = bytes.int
            if (code >= 0) return strings[code]
            val length = -code
            require(length in 1..bytes.remaining())
            val text =
                String(
                    bytes.array(),
                    bytes.arrayOffset() + bytes.position(),
                    length,
                    Charsets.UTF_8,
                )
            bytes.position(bytes.position() + length)
            strings.add(text)
            return text
        }
        fun flag() = bytes.get().toInt() != 0
        // Even a reference to an existing string consumes four bytes. Reject corrupt lengths before
        // allocating.
        fun count() = bytes.int.also { require(it in 0..bytes.remaining() / 4) }
        val preferences =
            Preferences(
                Theme.entries[bytes.int],
                flag(),
                bytes.int,
                bytes.int,
                PublicTab.entries[bytes.int],
                RepeatMode.entries[bytes.int],
                RepeatMode.entries[bytes.int],
                bytes.float,
                bytes.float,
                bytes.float,
                LibraryStyle.entries[bytes.int],
                flag(),
            )
        val works =
            List(count()) {
                val id = string()
                val title = string()
                val kind = Kind.entries[bytes.int]
                require(kind != Kind.ASMR)
                val game = string()
                val artist = string()
                val cover = string()
                val favorite = flag()
                val order = bytes.int
                val last = bytes.long
                val resumed = string()
                val position = bytes.long
                val remote = flag()
                val bundled = flag()
                val missing = flag()
                val importIssueCount = bytes.int.also { require(it >= 0) }
                val remoteSeries = flag()
                val remoteOnly = flag()
                val catalog =
                    Catalog(string(), string(), string(), string(), List(count()) { string() })
                val tracks =
                    List(count()) {
                        val tid = string()
                        val name = string()
                        val duration = bytes.long
                        val folder = string()
                        val format = string()
                        val display = string()
                        val selected = string()
                        val delay = bytes.double
                        val sources =
                            List(count()) { SubtitleSource(string(), string(), string(), string()) }
                        Track(
                            tid,
                            name,
                            duration,
                            folder,
                            format,
                            display,
                            sources,
                            selected,
                            delay,
                        )
                    }
                Work(
                    id,
                    title,
                    kind,
                    game,
                    artist,
                    cover,
                    BackendModels.indexTracks(tracks),
                    favorite,
                    order,
                    last,
                    resumed.takeIf(String::isNotEmpty)?.let { Resume(it, position) },
                    remote,
                    bundled,
                    catalog,
                    missing,
                    importIssueCount,
                    remoteSeries,
                    remoteOnly,
                )
            }
        require(!bytes.hasRemaining())
        return LibrarySnapshot(BackendModels.indexWorks(works), Space.PUBLIC, loaded = true) to
            preferences
    }
}
