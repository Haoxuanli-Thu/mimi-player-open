package app.mimi.player;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.util.concurrent.Executor;

/** One uncommitted gesture. Ownership transfers exactly once, by versioned media URI. */
final class RemotePrefix {
    interface Factory { RemotePlaybackBuffer open() throws IOException; }

    private final Handler main = new Handler(Looper.getMainLooper());
    private int owner;
    private Uri reference;
    private RemotePlaybackBuffer pending;
    private final Runnable expiry = () -> cancel(0);

    synchronized void prepare(int token, Uri ref, Executor reader, Factory factory) {
        cancel(0);
        owner = token;
        reference = ref;
        main.postDelayed(expiry, 5_000);
        reader.execute(() -> {
            RemotePlaybackBuffer buffer;
            try {
                buffer = factory.open();
            } catch (IOException | RuntimeException unavailable) {
                return;
            }
            if (buffer == null) return;
            synchronized (this) {
                if (owner != token) {
                    buffer.close();
                    return;
                }
                buffer.key = ref.toString();
                pending = buffer;
                buffer.fetchPrefix(ref.getLastPathSegment());
            }
        });
    }

    synchronized RemotePlaybackBuffer take(Uri ref) {
        if (!ref.equals(reference)) return null;
        // Winning the race with a slow offline lookup must also disarm that
        // lookup, or it would issue a duplicate request after playback starts.
        RemotePlaybackBuffer result = pending;
        pending = null;
        cancel(0);
        return result;
    }

    synchronized void cancel(int token) {
        if (token != 0 && owner != token) return;
        main.removeCallbacks(expiry);
        owner = 0;
        reference = null;
        if (pending != null) pending.close();
        pending = null;
    }
}
