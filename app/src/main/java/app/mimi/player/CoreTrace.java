package app.mimi.player;

import android.os.Trace;
import java.util.function.Supplier;

/** Perfetto markers around actual backend work, shared with the native QA gate. */
public final class CoreTrace {
    private CoreTrace() {}
    public static <T> T json(Supplier<T> operation) { return measure("mimi:io:json", operation); }
    public static <T> T bitmap(Supplier<T> operation) { return measure("mimi:io:bitmap", operation); }
    private static <T> T measure(String label, Supplier<T> operation) {
        Trace.beginSection(label);
        try { return operation.get(); }
        finally { Trace.endSection(); }
    }
    public static void attest() {
        Trace.beginSection("mimi:audit:core-v1");
        Trace.endSection();
    }
}
