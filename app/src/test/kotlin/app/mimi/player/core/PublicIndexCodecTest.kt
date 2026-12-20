package app.mimi.player.core

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class PublicIndexCodecTest {
    private fun encode(snapshot: LibrarySnapshot, preferences: Preferences): ByteArray =
        ByteArrayOutputStream()
            .also { bytes ->
                DataOutputStream(bytes).use { PublicIndexCodec.write(it, snapshot, preferences) }
            }
            .toByteArray()

    @Test
    fun publicRowsAndTrackIndexSurviveRoundTrip() {
        val tracks =
            List(1000) { i ->
                Track(
                    "t$i",
                    "同じ曲",
                    35000L + i,
                    "本編",
                    "OPUS",
                    "曲目 $i",
                    listOf(SubtitleSource("cue", "字幕", "vtt", "ja")),
                    "cue",
                    0.5,
                )
            }
        val work =
            Work(
                "album",
                "原声",
                Kind.OST,
                "游戏",
                "作曲",
                "cover",
                tracks,
                true,
                3,
                1234567890123,
                Resume("t999", 18000),
                true,
                false,
                Catalog("短名", "中文", "日本語", "ABC-001", listOf("原声", "録音")),
                importIssueCount = 3,
                remoteSeries = true,
                remoteOnly = true,
            )
        val snapshot = LibrarySnapshot(listOf(work), loaded = true)
        val prefs = Preferences(theme = Theme.DARK, publicFieldVisible = false)
        val encoded = encode(snapshot, prefs)
        val (restored, settings) = PublicIndexCodec.read(ByteBuffer.wrap(encoded))
        assertEquals(prefs, settings)
        assertEquals(work, restored.work("album"))
        assertEquals(999, restored.work("album")!!.trackIndex("t999"))
        assertThrows(RuntimeException::class.java) {
            PublicIndexCodec.read(ByteBuffer.wrap(encoded.copyOf(encoded.size - 1)))
        }
    }

    @Test
    fun privateScopesAndPrivateKindsCannotBeWritten() {
        val hidden =
            LibrarySnapshot(
                listOf(Work("h", "hidden", Kind.ASMR)),
                space = Space.HIDDEN,
                loaded = true,
            )
        assertThrows(IllegalArgumentException::class.java) { encode(hidden, Preferences()) }
        assertThrows(IllegalArgumentException::class.java) {
            encode(hidden.copy(space = Space.PUBLIC), Preferences())
        }
    }
}
