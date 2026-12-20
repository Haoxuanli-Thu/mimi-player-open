package app.mimi.player;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.util.BitSet;

/** A temporary, sparse copy of the current audio backed by the app's cache volume. */
final class TemporaryPlaybackCache implements AutoCloseable {
    private static final long STORAGE_RESERVE = 256L * 1024 * 1024;
    private final FileChannel file;
    private final BitSet completeBlocks = new BitSet();

    static TemporaryPlaybackCache open(File directory, long size) throws IOException {
        long free = directory.getUsableSpace();
        if (free < STORAGE_RESERVE || size > free - STORAGE_RESERVE) return null;
        File entry = File.createTempFile("mimi-playback-", ".cache", directory);
        try {
            FileChannel file = new RandomAccessFile(entry, "rw").getChannel();
            try {
                // Android keeps the open inode available and reclaims it even on process death.
                Files.delete(entry.toPath());
                return new TemporaryPlaybackCache(file);
            } catch (IOException error) {
                file.close();
                throw error;
            }
        } finally {
            if (entry.exists()) entry.delete();
        }
    }

    private TemporaryPlaybackCache(FileChannel file) { this.file = file; }

    synchronized long firstMissing(long key) { return completeBlocks.nextClearBit((int) key); }

    byte[] read(long offset, int count) throws IOException {
        byte[] bytes = new byte[count];
        ByteBuffer target = ByteBuffer.wrap(bytes);
        while (target.hasRemaining()) {
            int read = file.read(target, offset + target.position());
            if (read <= 0) throw new IOException("Incomplete temporary media block");
        }
        return bytes;
    }

    void store(long key, long offset, byte[] data) throws IOException {
        ByteBuffer source = ByteBuffer.wrap(data);
        while (source.hasRemaining()) {
            if (file.write(source, offset + source.position()) <= 0) throw new IOException("Cannot write temporary media block");
        }
        synchronized (this) { completeBlocks.set((int) key); }
    }

    @Override public void close() throws IOException { file.close(); }
}
