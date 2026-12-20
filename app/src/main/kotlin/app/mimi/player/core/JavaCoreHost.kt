package app.mimi.player.core

import org.json.JSONObject

/** Thread boundary to the activity-owned Java store, player and Android UI facilities. */
interface JavaCoreHost {
    /** Enqueue a command. The host rechecks epoch when it acquires the Android UI thread. */
    fun submit(action: String, args: JSONObject, requestId: Int, epoch: Long)

    /** Called off-main. The store projects immutable scoped records under its own lock. */
    fun readLibrary(epoch: Long): LibrarySnapshot?

    fun readWorkMediaFacts(epoch: Long, work: Work): WorkMediaFacts?

    fun readArtwork(artwork: Artwork): ByteArray?

    fun readPreferences(epoch: Long): Preferences?

    fun attachVideo(
        view: org.videolan.libvlc.util.VLCVideoLayout,
        workId: String,
        trackId: String,
        captions: Boolean,
    )

    fun detachVideo(view: org.videolan.libvlc.util.VLCVideoLayout)
}
