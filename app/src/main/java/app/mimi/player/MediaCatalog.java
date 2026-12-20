package app.mimi.player;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import com.arthenica.ffmpegkit.FFprobeKit;
import com.arthenica.ffmpegkit.FFprobeSession;
import com.arthenica.ffmpegkit.ReturnCode;
import org.json.JSONArray;
import org.json.JSONObject;

final class MediaCatalog {
    static final int UNKNOWN = -1;
    static final int UNAVAILABLE = -2;
    static final int VIDEO = 1;
    static final int SUBTITLES = 2;

    private final Context context;
    private final SharedPreferences cache;

    MediaCatalog(Context context) {
        this.context = context.getApplicationContext();
        cache = context.getSharedPreferences("container-streams-v1", Context.MODE_PRIVATE);
    }

    static final class Source {
        final String id;
        final Uri uri;
        private final String fingerprint;
        private String key;

        Source(String project, JSONObject track) {
            id = project + ":" + track.optString("id");
            uri = Uri.parse(track.optString("uri"));
            fingerprint = uri + "\n" + track.optLong("size") + "\n" + track.optLong("modified")
                    + "\n" + track.optString("sourceId");
        }

        String key() {
            if (key == null) key = LibraryStore.id(fingerprint);
            return key;
        }
    }

    int cached(Source source) { return cache.getInt(source.key(), UNKNOWN); }

    /** Worker-only lookup of cached streams. Fingerprints use the same source as the legacy index. */
    app.mimi.player.core.WorkMediaFacts cachedFacts(
            LibraryStore store, HiddenAccess access, HiddenAccess.Ticket ticket, app.mimi.player.core.Work work) {
        String id = work.getId();
        if (!access.allows(ticket, id)) return null;
        int captioned = 0;
        boolean video = false;
        boolean unknown = false;
        for (app.mimi.player.core.Track track : work.getTracks()) {
            if (!access.valid(ticket)) return null;
            int flags = 0;
            if (MediaFormats.container(track.getFormat())) {
                Source source;
                synchronized (store) {
                    JSONObject row = store.track(id, track.getId());
                    if (row == null) return null;
                    source = new Source(id, row);
                }
                flags = cached(source);
            }
            if (!track.getSubtitles().isEmpty() || (flags >= 0 && (flags & SUBTITLES) != 0)) captioned++;
            if (flags >= 0 && (flags & VIDEO) != 0) video = true;
            if (flags < 0) unknown = true;
        }
        return access.allows(ticket, id)
                ? new app.mimi.player.core.WorkMediaFacts(captioned, video, unknown) : null;
    }

    SharedPreferences.Editor edit() { return cache.edit(); }

    int probe(Source source, SharedPreferences.Editor changes) {
        try {
            FFprobeSession session = FFprobeKit.executeWithArguments(new String[]{
                    "-v", "error", "-probesize", "1048576", "-analyzeduration", "1000000",
                    "-show_entries", "stream=codec_type:stream_disposition=attached_pic",
                    "-of", "json", MediaTools.input(context, source.uri)
            });
            if (!ReturnCode.isSuccess(session.getReturnCode())) return UNAVAILABLE;
            JSONArray streams = new JSONObject(session.getOutput()).getJSONArray("streams");
            if (streams.length() == 0) return UNAVAILABLE;
            boolean picture = false, subtitles = false;
            for (int i = 0; i < streams.length(); i++) {
                JSONObject stream = streams.getJSONObject(i);
                String type = stream.optString("codec_type");
                JSONObject disposition = stream.optJSONObject("disposition");
                if ("video".equals(type) && (disposition == null || disposition.optInt("attached_pic") == 0)) picture = true;
                if ("subtitle".equals(type)) subtitles = true;
            }
            int value = (picture ? VIDEO : 0) | (picture && subtitles ? SUBTITLES : 0);
            changes.putInt(source.key(), value);
            return value;
        } catch (Exception unreadable) {
            return UNAVAILABLE;
        }
    }
}
