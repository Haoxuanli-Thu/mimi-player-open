package app.mimi.player.gates;

import android.app.Activity;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.StrictMode;
import android.os.SystemClock;
import android.os.Trace;
import android.view.FrameMetrics;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import androidx.appcompat.view.WindowCallbackWrapper;
import androidx.metrics.performance.JankStats;
import app.mimi.player.CoreTrace;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Frame and main-thread telemetry for the synthetic-emulator QA profile. */
public final class QaGate extends ContentProvider implements Application.ActivityLifecycleCallbacks {
    private static WeakReference<Activity> foreground = new WeakReference<>(null);
    private static Recorder active;

    private static boolean syntheticEmulatorUser() {
        return (Build.HARDWARE.equals("ranchu") || Build.HARDWARE.equals("goldfish")) && Process.myUid() >= 100_000;
    }

    @Override public boolean onCreate() {
        if (syntheticEmulatorUser()) {
            Application app = (Application) getContext().getApplicationContext();
            app.registerActivityLifecycleCallbacks(this);
        }
        return true;
    }

    @Override public void onActivityResumed(Activity activity) { foreground = new WeakReference<>(activity); }
    @Override public void onActivityPaused(Activity activity) {
        if (foreground.get() == activity) foreground.clear();
    }
    @Override public void onActivityDestroyed(Activity activity) {
        if (active != null && active.activity == activity) {
            active.finish();
            active = null;
        }
    }
    @Override public void onActivityCreated(Activity activity, Bundle state) { }
    @Override public void onActivityStarted(Activity activity) { }
    @Override public void onActivityStopped(Activity activity) { }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) { throw unavailable(); }
    @Override public String getType(Uri uri) { throw unavailable(); }
    @Override public Uri insert(Uri uri, ContentValues values) { throw unavailable(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw unavailable(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw unavailable(); }
    private UnsupportedOperationException unavailable() { return new UnsupportedOperationException("QA initializer only"); }

    public static final class Command extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            if (!syntheticEmulatorUser()) return;
            String token = intent.getStringExtra("mimi_gate_token");
            if (token == null || !token.matches("[a-z0-9-]{1,70}")) return;
            String mode = intent.getStringExtra("mimi_gate_command");
            if ("start".equals(mode) && active == null && foreground.get() != null) {
                active = new Recorder(foreground.get(), token);
                setResultData("armed");
            } else if ("stop".equals(mode) && active != null && active.token.equals(token)) {
                active.finish();
                active = null;
                setResultData("stopping");
            }
        }
    }

    /** Bare HWUI reference. A translated view makes the control submit frames after a tap. */
    public static final class EmptyActivity extends Activity {
        @Override protected void onCreate(Bundle state) {
            super.onCreate(state);
            if (!syntheticEmulatorUser()) { finish(); return; }
            FrameLayout root = new FrameLayout(this);
            root.setBackgroundColor(0xfff1e8d8);
            root.setContentDescription("mimi.gate.empty");
            View marker = new View(this);
            marker.setBackgroundColor(0xff514367);
            int side = Math.round(80 * getResources().getDisplayMetrics().density);
            root.addView(marker, new FrameLayout.LayoutParams(side, side, android.view.Gravity.CENTER));
            root.setOnTouchListener((view, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    marker.setTranslationX(0);
                    boolean[] moved = { false };
                    marker.animate().translationX(side / 2f).setDuration(600).setInterpolator(new LinearInterpolator())
                            .setUpdateListener(animation -> {
                                if (!moved[0] && animation.getAnimatedFraction() > 0f) {
                                    moved[0] = true;
                                    trace("mimi:empty-native:motion");
                                }
                            })
                            .withEndAction(() -> trace("mimi:empty-native:end")).start();
                }
                return true;
            });
            setContentView(root);
        }
    }

    private static void trace(String name) {
        Trace.beginSection(name);
        Trace.endSection();
    }

    private record Frame(long vsyncNs, long durationNs, long deadlineNs, long timelineId, int dropped) { }
    private record Jank(long startNs, long uiDurationNs, boolean janky) { }
    private record MainTask(long startNs, long durationNs, String description) { }
    private record DiskViolation(long observedNs, String type) { }

    private static final class Recorder {
        final Activity activity;
        final String token;
        final Window window;
        final Window.Callback original;
        final HandlerThread writer = new HandlerThread("MimiGateRecorder");
        final Handler background;
        final StrictMode.ThreadPolicy oldPolicy;
        final JankStats jankStats;
        final List<Frame> frames = new ArrayList<>();
        final List<Jank> janks = new ArrayList<>();
        final List<MainTask> tasks = new ArrayList<>();
        final List<DiskViolation> violations = new ArrayList<>();
        final long bootOffsetNs = SystemClock.elapsedRealtimeNanos() - System.nanoTime();
        long tapNs;
        long mainStartNs;
        String mainDescription;
        final Window.OnFrameMetricsAvailableListener metrics;

        Recorder(Activity activity, String token) {
            this.activity = activity;
            this.token = token;
            window = activity.getWindow();
            original = window.getCallback();
            if (activity.getIntent().getStringExtra("mimi.qa.scenario") == null) CoreTrace.attest();
            writer.start();
            background = new Handler(writer.getLooper());
            metrics = (w, frame, dropped) -> {
                synchronized (frames) {
                    frames.add(new Frame(frame.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP),
                            frame.getMetric(FrameMetrics.TOTAL_DURATION), frame.getMetric(FrameMetrics.DEADLINE),
                            Build.VERSION.SDK_INT >= 36 ? frame.getMetric(FrameMetrics.FRAME_TIMELINE_VSYNC_ID) : -1, dropped));
                }
            };
            window.addOnFrameMetricsAvailableListener(metrics, background);
            jankStats = JankStats.Companion.createAndTrack(window, data -> {
                synchronized (janks) {
                    janks.add(new Jank(data.getFrameStartNanos(), data.getFrameDurationUiNanos(), data.isJank()));
                }
            });
            jankStats.setJankHeuristicMultiplier(1f);
            window.setCallback(new WindowCallbackWrapper(original) {
                @Override public boolean dispatchTouchEvent(MotionEvent event) {
                    if (tapNs == 0 && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        tapNs = event.getEventTimeNanos();
                        trace("mimi:gate:touch");
                    }
                    return super.dispatchTouchEvent(event);
                }

                @Override public boolean dispatchKeyEvent(KeyEvent event) {
                    if (tapNs == 0 && event.getAction() == KeyEvent.ACTION_DOWN) {
                        tapNs = event.getEventTime() * 1_000_000;
                        trace("mimi:gate:touch");
                    }
                    return super.dispatchKeyEvent(event);
                }
            });
            oldPolicy = StrictMode.getThreadPolicy();
            StrictMode.setThreadPolicy(new StrictMode.ThreadPolicy.Builder(oldPolicy).detectDiskReads().detectDiskWrites()
                    .penaltyListener(Runnable::run, violation -> violations.add(
                            new DiskViolation(System.nanoTime(), violation.getClass().getSimpleName()))).build());
            Looper.getMainLooper().setMessageLogging(line -> {
                if (line.startsWith(">>>>>")) {
                    mainStartNs = System.nanoTime();
                    mainDescription = line;
                } else if (mainStartNs != 0 && line.startsWith("<<<<<")) {
                    tasks.add(new MainTask(mainStartNs, System.nanoTime() - mainStartNs, mainDescription));
                    mainStartNs = 0;
                }
            });
        }

        void finish() {
            Looper.getMainLooper().setMessageLogging(null);
            StrictMode.setThreadPolicy(oldPolicy);
            window.setCallback(original);
            window.removeOnFrameMetricsAvailableListener(metrics);
            jankStats.setTrackingEnabled(false);
            background.post(() -> {
                try { write(); }
                catch (Exception error) { android.util.Log.e("MimiGate", "Could not save QA metrics", error); }
                finally { writer.quitSafely(); }
            });
        }

        private void write() throws Exception {
            JSONObject output = new JSONObject().put("clock", "monotonic-ns").put("bootOffsetNs", bootOffsetNs).put("tapNs", tapNs);
            JSONArray frameRows = new JSONArray(), jankRows = new JSONArray(), taskRows = new JSONArray(), diskRows = new JSONArray();
            synchronized (frames) {
                for (Frame row : frames) frameRows.put(new JSONObject().put("vsyncNs", row.vsyncNs).put("durationNs", row.durationNs)
                        .put("deadlineNs", row.deadlineNs).put("timelineId", row.timelineId).put("callbackDrops", row.dropped));
            }
            synchronized (janks) {
                for (Jank row : janks) jankRows.put(new JSONObject().put("startNs", row.startNs)
                        .put("uiDurationNs", row.uiDurationNs).put("jank", row.janky));
            }
            for (MainTask task : tasks) taskRows.put(new JSONObject().put("startNs", task.startNs)
                    .put("durationNs", task.durationNs).put("name", task.description));
            for (DiskViolation row : violations) diskRows.put(new JSONObject().put("observedNs", row.observedNs).put("name", row.type));
            output.put("frames", frameRows).put("jankStats", jankRows).put("mainTasks", taskRows).put("disk", diskRows);
            File destination = new File(activity.getCacheDir(), "gate-" + token + ".json");
            File temporary = new File(activity.getCacheDir(), "gate-" + token + ".tmp");
            try (FileOutputStream file = new FileOutputStream(temporary)) {
                file.write(output.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!temporary.renameTo(destination)) throw new IllegalStateException("Could not commit QA metrics");
        }
    }
}
