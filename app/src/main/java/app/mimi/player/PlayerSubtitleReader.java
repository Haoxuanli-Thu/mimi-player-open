package app.mimi.player;

import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.function.BiConsumer;

/** Owned by the UI thread. Only the current player's subtitle request may publish its result. */
final class PlayerSubtitleReader<T> implements AutoCloseable {
    // One provider or network read may still be blocked after interruption.
    private final ThreadPoolExecutor readers = (ThreadPoolExecutor) Executors.newFixedThreadPool(2);
    private final Executor ui;
    private long generation;
    private Future<?> current;
    private Runnable rejectCurrent;
    private boolean closed;

    PlayerSubtitleReader(Executor ui) {
        this.ui = ui;
    }

    void read(Callable<T> source, BiConsumer<T, Exception> reply) {
        cancel();
        if (closed) {
            reply.accept(null, new CancellationException());
            return;
        }
        long request = generation;
        rejectCurrent = () -> reply.accept(null, new CancellationException());
        current = readers.submit(() -> {
            T content;
            try {
                content = source.call();
            } catch (Exception failure) {
                deliver(request, reply, null, failure);
                return;
            }
            deliver(request, reply, content, null);
        });
    }

    private void deliver(long request, BiConsumer<T, Exception> reply, T content, Exception failure) {
        ui.execute(() -> {
            if (request != generation) return;
            current = null;
            rejectCurrent = null;
            reply.accept(content, failure);
        });
    }

    void cancel() {
        generation++;
        if (current == null) return;
        current.cancel(true);
        readers.purge();
        current = null;
        Runnable reject = rejectCurrent;
        rejectCurrent = null;
        reject.run();
    }

    @Override public void close() {
        closed = true;
        cancel();
        readers.shutdownNow();
    }
}
