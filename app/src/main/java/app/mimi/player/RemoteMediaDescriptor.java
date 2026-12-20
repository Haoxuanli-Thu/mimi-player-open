package app.mimi.player;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.os.ProxyFileDescriptorCallback;
import android.os.storage.StorageManager;
import android.system.ErrnoException;
import android.system.OsConstants;

import java.io.IOException;

/** Gives LibVLC random-access reads from the bounded remote media buffer. */
final class RemoteMediaDescriptor extends ProxyFileDescriptorCallback {
    private final RemotePlaybackBuffer buffer;
    private final HandlerThread reader = new HandlerThread("mimi-remote-media");

    RemoteMediaDescriptor(RemotePlaybackBuffer buffer) { this.buffer = buffer; }

    ParcelFileDescriptor open(Context context) throws IOException {
        reader.start();
        try {
            return context.getSystemService(StorageManager.class).openProxyFileDescriptor(
                    ParcelFileDescriptor.MODE_READ_ONLY, this, new Handler(reader.getLooper()));
        } catch (IOException | RuntimeException error) {
            reader.quitSafely();
            throw error;
        }
    }

    @Override public long onGetSize() { return buffer.size(); }

    @Override public int onRead(long offset, int count, byte[] data) throws ErrnoException {
        try {
            int total = 0;
            while (total < count) {
                int read = buffer.read(offset + total, data, total, count - total);
                if (read == 0) break;
                total += read;
            }
            return total;
        } catch (IOException error) {
            throw new ErrnoException("read", OsConstants.EIO, error);
        }
    }

    @Override public void onRelease() {
        reader.quitSafely();
    }
}
