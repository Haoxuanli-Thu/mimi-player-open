package app.mimi.player;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.media3.common.Player;
import androidx.test.platform.app.InstrumentationRegistry;
import app.mimi.player.core.PlaybackState;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;
import static app.mimi.player.LibraryStore.obj;
import static org.junit.Assert.*;

/** Optional QA capture. Keep original vsync timestamps, including dropped frames. */
final class PlaybackFrameCapture implements Choreographer.FrameCallback {
    private static final Instrumentation test = InstrumentationRegistry.getInstrumentation();
    private final MainActivity activity;
    private final CountDownLatch done = new CountDownLatch(1);
    private final List<String> rows = new ArrayList<>();
    private final List<Still> stills = new ArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private long tap, lastCopy, output;
    private boolean stopped;

    private PlaybackFrameCapture(MainActivity activity) {
        this.activity = activity;
    }

    static void run(Context context, String name, String uri, long bytes) throws Exception {
        LibraryStore store = LibraryStore.get(context);
        JSONObject prior = store.snapshot();
        String id = "qa-playback-" + name;
        JSONObject track = obj("id", "tone", "title", "440 Hz", "uri", uri, "duration", 12000,
                "format", "wav", "size", bytes, "subtitles", new JSONArray());
        JSONObject album = obj("id", id, "name", "MIMI " + name, "game", "Playback", "kind", "ost",
                "tracks", new JSONArray().put(track));
        MainActivity activity = null;
        try {
            store.preference("projects", new JSONArray(prior.getJSONArray("projects").toString()).put(album));
            store.preference("last", obj("projectId", id, "trackId", "tone", "position", 0));
            test.getUiAutomation();
            activity = (MainActivity) test.startActivitySync(new Intent(context, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            PlaybackFrameCapture capture = new PlaybackFrameCapture(activity);
            // The shell first draws a disabled tab before the service restores its queue.
            AccessibilityNodeInfo tab = capture.awaitControl("正在播放：MIMI " + name);
            if (!tab.performAction(AccessibilityNodeInfo.ACTION_CLICK)) capture.tap(tab, false);
            capture.awaitControl("播放");
            Thread.sleep(1200); // let the spring settle before measuring the play release
            capture.tap(capture.awaitControl("播放"), true);
            assertTrue("no output or capture timeout", capture.done.await(16, TimeUnit.SECONDS));
            File dir = new File(context.getExternalFilesDir(null), "playback-" + name);
            capture.save(dir);
            assertTrue("player clock never advanced", capture.output > 0);
        } finally {
            MainActivity opened = activity;
            test.runOnMainSync(() -> {
                if (PlaybackService.instance != null) {
                    PlaybackService.instance.player.stop();
                    PlaybackService.instance.player.clearMediaItems();
                }
                if (opened != null) opened.finish();
            });
            store.preference("projects", prior.getJSONArray("projects"));
            store.preference("last", prior.opt("last"));
        }
    }

    private static AccessibilityNodeInfo locate(AccessibilityNodeInfo node, String label, StringBuilder seen) {
        if (node == null) return null;
        CharSequence description = node.getContentDescription();
        if (description != null) {
            seen.append(description).append(' ');
            if (node.isEnabled() && description.toString().equals(label)) {
                Rect bounds = new Rect();
                node.getBoundsInScreen(bounds);
                if (!bounds.isEmpty()) return node;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo found = locate(node.getChild(i), label, seen);
            if (found != null) return found;
        }
        return null;
    }

    private AccessibilityNodeInfo awaitControl(String label) throws Exception {
        android.app.UiAutomation ui = test.getUiAutomation();
        AccessibilityNodeInfo[] found = new AccessibilityNodeInfo[1];
        StringBuilder seen = new StringBuilder();
        ui.clearCache();
        AccessibilityNodeInfo current = locate(ui.getRootInActiveWindow(), label, seen);
        if (current != null) return current;
        try {
            ui.executeAndWaitForEvent(
                    () -> activity.runOnUiThread(() -> activity.getWindow().getDecorView()
                            .sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)),
                    event -> {
                        // Compose replaces the shelf's virtual accessibility tree on navigation.
                        ui.clearCache();
                        seen.setLength(0);
                        found[0] = locate(ui.getRootInActiveWindow(), label, seen);
                        return found[0] != null;
                    }, 20000);
        } catch (java.util.concurrent.TimeoutException timeout) {
            throw new AssertionError("No enabled " + label + " in " + seen, timeout);
        }
        return found[0];
    }

    private void tap(AccessibilityNodeInfo node, boolean record) throws InterruptedException {
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        long down = SystemClock.uptimeMillis();
        dispatch(bounds, down, MotionEvent.ACTION_DOWN);
        Thread.sleep(60);
        if (record) test.runOnMainSync(() -> {
            copy(-1);
            tap = System.nanoTime();
            Choreographer.getInstance().postFrameCallback(this);
        });
        dispatch(bounds, down, MotionEvent.ACTION_UP);
    }

    private void dispatch(Rect bounds, long down, int action) {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                bounds.exactCenterX(), bounds.exactCenterY(), 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { test.sendPointerSync(event); } finally { event.recycle(); }
    }

    @Override public void doFrame(long vsync) {
        if (stopped) return;
        long elapsed = vsync - tap;
        Player player = PlaybackService.instance.player;
        PlaybackState state = activity.getMimiCore().getPlayback().getState().getValue();
        if (output == 0 && state.getPlaying() && state.getPositionMs() > 0) output = vsync;
        int index = rows.size();
        rows.add(index + "," + elapsed + "," + !state.getPaused() + "," + state.getPlaying()
                + "," + state.getPositionMs() + "," + player.getPlayWhenReady() + "," + player.isPlaying()
                + "," + player.getCurrentPosition());
        if (stills.size() < 48 && (index < 4 || vsync == output || vsync - lastCopy >= 100_000_000L)) {
            lastCopy = vsync;
            int frame = index;
            activity.getWindow().getDecorView().getViewTreeObserver().registerFrameCommitCallback(() -> copy(frame));
        }
        if (elapsed >= 12_000_000_000L || output > 0 && vsync - output > 1_200_000_000L) {
            stopped = true;
            main.postDelayed(done::countDown, 250);
        } else Choreographer.getInstance().postFrameCallback(this);
    }

    private static final class Still {
        final int frame;
        final Bitmap pixels;
        int status = -1;
        Still(int frame, Bitmap pixels) { this.frame = frame; this.pixels = pixels; }
    }

    private void copy(int index) {
        if (stopped) return;
        android.view.View decor = activity.getWindow().getDecorView();
        int width = 300;
        Bitmap pixels = Bitmap.createBitmap(width, width * decor.getHeight() / decor.getWidth(), Bitmap.Config.ARGB_8888);
        Still still = new Still(index, pixels);
        stills.add(still);
        PixelCopy.request(activity.getWindow(), pixels, result -> still.status = result, main);
    }

    private void save(File dir) throws Exception {
        assertTrue(dir.isDirectory() || dir.mkdirs());
        try (PrintWriter writer = new PrintWriter(new File(dir, "frames.csv"), "UTF-8")) {
            writer.println("frame,vsyncFromTapNs,requested,playing,positionMs,sessionRequested,sessionPlaying,sessionPositionMs");
            rows.forEach(writer::println);
        }
        int saved = 0;
        for (Still still : stills) {
            if (still.status != PixelCopy.SUCCESS) continue;
            try (FileOutputStream file = new FileOutputStream(new File(dir, "frame-" + still.frame + ".png"))) {
                still.pixels.compress(Bitmap.CompressFormat.PNG, 100, file);
            }
            still.pixels.recycle();
            saved++;
        }
        assertTrue("insufficient window copies: " + saved, saved >= 5);
    }
}
