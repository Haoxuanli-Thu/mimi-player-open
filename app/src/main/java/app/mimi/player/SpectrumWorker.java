package app.mimi.player;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import java.util.function.Consumer;

/** The main looper owns desired state. One audio looper owns the Visualizer and its FFT callbacks. */
final class SpectrumWorker {
    interface Capture {
        boolean start(SpectrumTap.Listener listener);
        void stop();
    }

    interface Factory {
        Capture create(int session);
    }

    private final Handler main;
    private final Factory factory;
    private HandlerThread thread;
    private Handler audio;
    private final java.util.ArrayDeque<Runnable> pending = new java.util.ArrayDeque<>();
    private volatile long generation;
    private boolean closed;

    // Accessed exclusively on the audio looper.
    private Capture active;
    private int activeSession;
    private SpectrumTap.Listener receiver;
    private long receiverGeneration;

    SpectrumWorker(Handler main, Factory factory) {
        this.main = main;
        this.factory = factory;
    }

    void select(int session, SpectrumTap.Listener frame, Consumer<Boolean> settled) {
        long request = ++generation;
        if (closed || (thread == null && session <= 0)) {
            if (settled != null) settled.accept(false);
            return;
        }
        enqueue(() -> {
            if (request == generation) {
                if (session != activeSession) release();
                receiver = frame;
                receiverGeneration = request;
                if (session > 0 && active == null) {
                    Capture capture = factory.create(session);
                    android.os.Trace.beginSection("mimi:audio:spectrum-start");
                    try {
                        if (capture.start(bands -> {
                            if (active == capture) frame(bands);
                        })) {
                            active = capture;
                            activeSession = session;
                        } else {
                            capture.stop();
                        }
                    } finally {
                        android.os.Trace.endSection();
                    }
                }
            }
            boolean running = request == generation && active != null;
            if (settled != null) main.post(() -> settled.accept(running && request == generation));
        });
    }

    // HandlerThread.getLooper() waits for initialization. Let the audio thread drain
    // commands after preparing its own looper so the first player frame never waits.
    private synchronized void enqueue(Runnable job) {
        if (audio != null) {
            audio.post(job);
            return;
        }
        pending.add(job);
        if (thread != null) return;
        thread = new HandlerThread("MimiSpectrum", Process.THREAD_PRIORITY_DEFAULT) {
            @Override protected void onLooperPrepared() {
                synchronized (SpectrumWorker.this) {
                    audio = new Handler(getLooper());
                    while (!pending.isEmpty()) audio.post(pending.remove());
                }
            }
        };
        thread.start();
    }

    private void frame(int[] bands) {
        long expected = receiverGeneration;
        SpectrumTap.Listener sink = receiver;
        if (sink != null && generation == expected)
            main.post(() -> {
                if (generation == expected) sink.frame(bands);
            });
    }

    private void release() {
        receiver = null;
        if (active != null) active.stop();
        active = null;
        activeSession = 0;
    }

    void close() {
        if (closed) return;
        closed = true;
        generation++;
        if (thread != null) enqueue(() -> {
            release();
            thread.quitSafely();
        });
    }
}
