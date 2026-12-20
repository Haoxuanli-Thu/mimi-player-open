package app.mimi.player;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.ReturnCode;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Inet4Address;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;
import static app.mimi.player.LibraryStore.obj;

@RunWith(AndroidJUnit4.class)
public final class RemotePlaybackInstrumentedTest {
    private static final String FIRST = "222222222222222222222222";
    private static final String SECOND = "333333333333333333333333";
    private static final String VERSION = "444444444444444444444444";
    private static final int BLOCK = 128 * 1024;
    /** One streamed range covers this many bytes of audio (RemotePlaybackBuffer.RUN_BYTES). */
    private static final int RUN = 16 * BLOCK;
    private static final int FIRST_SECONDS = 12;
    private static final int SECOND_SECONDS = 6;
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final String origin = UUID.randomUUID().toString().replace("-", "").substring(0, 24);
    private VlcAudioPlayer player;
    private MediaServer server;
    private SSLSocketFactory originalTls;
    private SharedPreferences prefs;
    private String oldUrl, oldToken, oldOrigin, oldProxy, oldRelayUrl, oldRelayPin;

    @Before public void setup() throws Exception {
        oldProxy = System.getProperty("http.proxyHost");
        System.clearProperty("http.proxyHost");
        originalTls = HttpsURLConnection.getDefaultSSLSocketFactory();
        server = new MediaServer();
        HttpsURLConnection.setDefaultSSLSocketFactory(server.tls.getSocketFactory());
        prefs = context.getSharedPreferences("remote-library", Context.MODE_PRIVATE);
        oldUrl = prefs.getString("url", null);
        oldToken = prefs.getString("token", null);
        oldOrigin = prefs.getString("origin", null);
        oldRelayUrl = prefs.getString("relayUrl", null);
        oldRelayPin = prefs.getString("relayPin", null);
        assertTrue(prefs.edit().putString("url", "https://127.0.0.1:" + server.listener.getLocalPort())
                .putString("token", origin + origin + "1111111111111111").putString("origin", origin)
                .remove("relayUrl").remove("relayPin").commit());
        main(() -> player = new VlcAudioPlayer(context, true));
    }

    @After public void close() throws Exception {
        if (player != null) main(() -> player.release());
        if (server != null) server.close();
        if (originalTls != null) HttpsURLConnection.setDefaultSSLSocketFactory(originalTls);
        if (prefs != null) prefs.edit().putString("url", oldUrl).putString("token", oldToken)
                .putString("origin", oldOrigin).putString("relayUrl", oldRelayUrl).putString("relayPin", oldRelayPin).commit();
        if (oldProxy == null) System.clearProperty("http.proxyHost");
        else System.setProperty("http.proxyHost", oldProxy);
    }

    @Test public void classificationSyncKeepsScopedOfflineMetadataAndMakesNoMediaRequests() throws Exception {
        RemoteLibrary remote = RemoteLibrary.get(context);
        LibraryStore store = LibraryStore.get(context);
        JSONObject oldLibrary = store.snapshot();
        String oldEtag = prefs.getString("etag", null);
        int oldMerge = prefs.getInt("catalogMergeVersion", -1);
        long oldSync = prefs.getLong("lastSync", -1);
        File cached = new File(context.getFilesDir(), "remote-classification.json");
        byte[] oldCache = cached.isFile() ? Files.readAllBytes(cached.toPath()) : null;
        ClassificationFixture fixture = new ClassificationFixture(origin);
        server.classification = fixture;
        try {
            remote.sync();
            JSONObject hidden = store.remoteWorks(origin).stream()
                    .filter(work -> SECOND.equals(work.optString("remoteId"))).findFirst().orElseThrow();
            store.setHidden(hidden.getString("id"), true);
            long libraryRevision = store.contentRevision();

            fixture.published = true;
            remote.sync();
            RemoteClassification.Snapshot snapshot = remote.classification();
            JSONObject ordinary = new JSONObject(store.snapshotJson(false, snapshot)).getJSONObject("classification");
            JSONObject privateScope = store.visibleClassification(true, snapshot);
            assertEquals(0, ordinary.getJSONArray("facets").length());
            assertEquals(0, ordinary.getJSONObject("works").length());
            assertTrue(privateScope.getBoolean("mergedContentTags"));
            assertTrue(new JSONObject(store.snapshotJson(true, snapshot)).getJSONObject("classification").getBoolean("mergedContentTags"));
            assertEquals(3, privateScope.getJSONArray("facets").length());
            assertEquals(2, privateScope.getJSONObject("works").length());
            assertEquals("all", privateScope.getJSONArray("facets").getJSONObject(0).getString("match"));
            assertFalse(ordinary.toString().contains("伴眠"));
            assertFalse(ordinary.toString().contains("隐藏题材"));
            assertTrue(privateScope.toString().contains("隐藏题材"));
            assertTrue(privateScope.toString().contains("伴眠"));

            RemoteClassification restored = new RemoteClassification(context.getFilesDir());
            restored.restore();
            assertEquals(ordinary.toString(), store.visibleClassification(false, restored.forOrigin(origin)).toString());

            remote.sync();
            assertSame(snapshot, remote.classification());
            assertEquals(ClassificationFixture.CLASSIFICATION_ETAG, fixture.lastClassificationValidator);
            assertEquals(1, fixture.classificationNotModified);

            fixture.published = false;
            remote.sync();
            assertSame(snapshot, remote.classification());
            assertEquals(libraryRevision, store.contentRevision());
            assertEquals(3, fixture.catalogueNotModified);
            assertEquals(0, fixture.mediaRequests);
        } finally {
            SharedPreferences.Editor restore = prefs.edit().putString("etag", oldEtag);
            if (oldMerge == -1) restore.remove("catalogMergeVersion");
            else restore.putInt("catalogMergeVersion", oldMerge);
            if (oldSync == -1) restore.remove("lastSync");
            else restore.putLong("lastSync", oldSync);
            restore.commit();
            for (String key : Arrays.asList("projects", "last", "hiddenLast", "hiddenProjects")) {
                store.preference(key, oldLibrary.opt(key));
            }
            if (oldCache == null) Files.deleteIfExists(cached.toPath());
            else {
                Files.write(cached.toPath(), oldCache);
                java.lang.reflect.Field field = RemoteLibrary.class.getDeclaredField("classification");
                field.setAccessible(true);
                ((RemoteClassification) field.get(remote)).restore();
            }
        }
    }

    @Test public void normalEndReusesPreparedNextSource() throws Exception {
        start();
        until("next prefix is fetched while track one plays",
                () -> player.getCurrentMediaItemIndex() == 0 && player.getCurrentPosition()>0 && server.nextBytes.get() == server.second.length, 9000);
        assertTrue("current track must actually be playing", query(() -> player.getCurrentPosition() > 0));
        assertEquals("next track prefix is fetched only once", 1, server.nextOpens.get());
        until("natural track boundary changes index", () -> player.getCurrentMediaItemIndex() == 1,18_000);
        long transition = SystemClock.elapsedRealtime();
        until("natural track boundary advances and plays track two",
                () -> player.getCurrentMediaItemIndex() == 1 && player.isPlaying() && player.getCurrentPosition() > 0, 5000);
        android.util.Log.i("MimiTransitionTest","automaticIndexToProgressMs="+(SystemClock.elapsedRealtime()-transition));
        assertEquals("playback reuses the prefetched first block", 1, server.nextOpens.get());
        assertNull(RemoteLibrary.get(context).cached(item(SECOND, server.second.length, SECOND_SECONDS).localConfiguration.uri));
    }

    @Test public void manualNextReusesFifteenSecondsOfHighBitrateAudio() throws Exception {
        server.second = MediaServer.wave(28);
        start();
        until("15 seconds of the next WAV are ready",
                () -> player.getCurrentMediaItemIndex() == 0 && server.nextBytes.get() >= 15L * 384000, 11000);
        assertTrue("prepare only the initial window",server.nextBytes.get() < 16L*384000);
        long transition = SystemClock.elapsedRealtime();
        main(() -> player.seekToNextMediaItem());
        until("manual next plays from prepared bytes",() -> player.getCurrentMediaItemIndex() == 1
                && player.isPlaying() && player.getCurrentPosition() > 0,5000);
        android.util.Log.i("MimiTransitionTest","manualNextToProgressMs="+(SystemClock.elapsedRealtime()-transition));
        assertEquals(1,server.nextOpens.get());
    }

    @Test public void continuousRemoteCueKeepsDecoderAndBufferAcrossBoundary() throws Exception {
        MediaItem source = item(FIRST,server.first.length,0);
        MediaItem first = source.buildUpon().setClippingConfiguration(new MediaItem.ClippingConfiguration.Builder()
                .setEndPositionMs(3000).build()).build();
        MediaItem last = source.buildUpon().setMediaId("chapter-two").setClippingConfiguration(
                new MediaItem.ClippingConfiguration.Builder().setStartPositionMs(3000).build()).build();
        main(() -> {
            player.setMediaItems(Arrays.asList(first,last),0,0);
            player.prepare();
            player.play();
        });
        until("first chapter plays",() -> player.isPlaying() && player.getCurrentPosition() > 400,8000);
        Object[] continuing = new Object[2];
        main(() -> { continuing[0] = field("vlc"); continuing[1] = field("remoteBuffer"); });
        until("chapter changes on the same decoder",() -> player.getCurrentMediaItemIndex() == 1,6000);
        assertTrue(query(() -> player.isPlaying() && field("vlc")==continuing[0] && field("remoteBuffer")==continuing[1]
                && player.getCurrentPosition()<1200 && Math.abs(player.getDuration()-9000)<400));
        main(() -> player.seekTo(2500));
        until("seek is relative to the current chapter",() -> player.getCurrentPosition()>=2500 && player.getCurrentPosition()<4000,4000);
        main(() -> player.seekToPreviousMediaItem());
        until("previous returns to chapter one",() -> player.getCurrentMediaItemIndex()==0 && player.getCurrentPosition()>0,5000);
    }

    @Test public void interruptedStreamAutoReconnectsFromItsCheckpoint() throws Exception {
        verifyReconnect();
    }

    @Test public void bufferedAudioSurvivesTwentySecondsWithNoRemoteBytes() throws Exception {
        startLong();
        until("high-bitrate stereo WAV plays before the blackout",
                () -> player.isPlaying() && player.getCurrentPosition() >= 4000, 12_000);
        long start = SystemClock.elapsedRealtime();
        long[] initialPosition = new long[1];
        main(() -> initialPosition[0] = player.getCurrentPosition());
        server.mediaUnavailable = true;
        long bytesBefore = server.firstBytes.get();
        try {
            long lastPosition = initialPosition[0], lastAdvance = start, longestGap = 0;
            long[] position = new long[1];
            boolean continuouslyPlaying = true;
            while (SystemClock.elapsedRealtime() - start < 20_000) {
                Thread.sleep(125);
                continuouslyPlaying &= query(() -> {
                    position[0] = player.getCurrentPosition();
                    return player.getCurrentMediaItemIndex() == 0 && player.isPlaying() && player.getPlayerError() == null;
                });
                long now = SystemClock.elapsedRealtime();
                longestGap = Math.max(longestGap, now - lastAdvance);
                if (position[0] > lastPosition) {
                    lastPosition = position[0];
                    lastAdvance = now;
                }
            }
            long expected = SystemClock.elapsedRealtime() - start - 1400;
            assertTrue("high-bitrate audio must keep playing across the blackout, advancedMs="
                            + (lastPosition - initialPosition[0]) + " longestGapMs=" + longestGap,
                    continuouslyPlaying && longestGap < 1600 && lastPosition >= initialPosition[0] + expected);
            assertTrue("only already-in-flight runs can finish after the blackout starts",
                    server.firstBytes.get() - bytesBefore <= 6L * RUN);
        } finally {
            server.mediaUnavailable = false;
        }
        until("audio continues on the same track after the network returns",
                () -> player.isPlaying() && player.getCurrentMediaItemIndex() == 0 && player.getCurrentPosition() >= 25_000,
                6000);
    }

    /**
     * The VPS tunnel and relayed Tailscale paths answer each range after more than a second. With one request per
     * 128 KiB block a 384 KB/s WAV could never keep up; streamed runs must start it quickly and play it without gaps.
     */
    @Test public void highLatencyRouteStartsQuicklyAndPlaysWithoutGaps() throws Exception {
        server.firstByteDelayMs = 900;
        try {
            long requested = SystemClock.elapsedRealtime();
            startLong();
            until("high-bitrate WAV starts over a 900 ms route",
                    () -> player.isPlaying() && player.getCurrentPosition() > 0, 7000);
            android.util.Log.i("MimiLatencyTest", "startupMs=" + (SystemClock.elapsedRealtime() - requested));
            long start = SystemClock.elapsedRealtime(), lastAdvance = start, longestGap = 0, lastPosition = 0;
            long[] position = new long[1];
            while (SystemClock.elapsedRealtime() - start < 15_000) {
                Thread.sleep(125);
                assertTrue("playback stays on the first track without errors", query(() -> {
                    position[0] = player.getCurrentPosition();
                    return player.getCurrentMediaItemIndex() == 0 && player.getPlayerError() == null;
                }));
                long now = SystemClock.elapsedRealtime();
                longestGap = Math.max(longestGap, now - lastAdvance);
                if (position[0] > lastPosition) {
                    lastPosition = position[0];
                    lastAdvance = now;
                }
            }
            android.util.Log.i("MimiLatencyTest", "longestGapMs=" + longestGap + " positionMs=" + lastPosition);
            assertTrue("no stall over a high-latency route, longestGapMs=" + longestGap, longestGap < 1600);
            assertTrue("playback advanced in real time, positionMs=" + lastPosition, lastPosition >= 13_000);
        } finally {
            server.firstByteDelayMs = 0;
        }
    }

    @Test public void relayBurstThenSilenceAtStart() throws Exception {
        verifyRelayStartup(0, 0, true);
    }

    @Test public void relayBurstThenSilenceAtSavedCuePosition() throws Exception {
        verifyRelayStartup(15_000, 2_000, true);
    }

    @Test public void sustainedRelayStartsAndPlaysWithoutGaps() throws Exception {
        verifyRelayStartup(0, 0, false);
    }

    @Test public void missingRelayFileFailsWithoutOpeningTheDecoder() throws Exception {
        pairRelay(server);
        assertTrue(prefs.edit().remove("url").commit());
        MediaItem missing = item("555555555555555555555555", server.first.length, FIRST_SECONDS);
        main(() -> {
            player.setMediaItems(java.util.Collections.singletonList(missing), 0, 1_700);
            player.prepare();
            player.play();
        });
        until("HTTP 404 should not wait for the buffering deadline", () -> player.getPlayerError() != null, 5_000);
        assertTrue(query(() -> field("vlc") == null && player.getCurrentPosition() == 1_700));
    }

    private void verifyRelayStartup(int clipMs, int resumeMs, boolean interruptBurst) throws Exception {
        pairRelay(server);
        assertTrue(prefs.edit().remove("url").commit());
        server.first = MediaServer.wave(40);
        server.firstByteDelayMs = 450;
        server.holdAfter = interruptBurst ? 44 + (clipMs + resumeMs) * 384 + 512 * 1024 : 0;
        server.keepAlive = true;
        MediaItem track = item(FIRST, server.first.length, clipMs == 0 ? 40 : 14);
        track.mediaMetadata.extras.putLong("sourceDurationMs", 40_000);
        MediaItem input = clipMs == 0 ? track : track.buildUpon()
                .setClippingConfiguration(new MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clipMs).setEndPositionMs(clipMs + 14_000).build()).build();
        long tap = SystemClock.elapsedRealtime();
        main(() -> {
            player.setMediaItems(java.util.Collections.singletonList(input), 0, resumeMs);
            player.prepare();
            player.play();
        });
        if (interruptBurst) {
            try {
                assertTrue("request must cover the actual play position", server.burstSent.await(5, TimeUnit.SECONDS));
                Thread.sleep(900);
                assertTrue("decoder opened on only 1.37 s of WAV", query(() -> field("vlc") == null
                        && player.getCurrentPosition() == resumeMs && !player.isPlaying()));
            } finally {
                server.releaseBurst.countDown();
            }
        }
        until("clock advances from the selected timestamp", () -> player.isPlaying()
                && player.getCurrentPosition() > resumeMs, 6000);
        long start = SystemClock.elapsedRealtime(), lastAdvance = start, longestGap = 0, lastPosition = resumeMs;
        long[] position = new long[1];
        while (SystemClock.elapsedRealtime() - start < 5500) {
            Thread.sleep(100);
            assertTrue("playback interrupted", query(() -> {
                position[0] = player.getCurrentPosition();
                return player.isPlaying() && player.getPlayerError() == null;
            }));
            long now = SystemClock.elapsedRealtime();
            longestGap = Math.max(longestGap, now - lastAdvance);
            if (position[0] > lastPosition) {
                lastAdvance = now;
                lastPosition = position[0];
            }
        }
        android.util.Log.i("MimiLatencyTest", "burst=" + interruptBurst + " inputMs=" + (clipMs + resumeMs)
                + " startupMs=" + (start - tap)
                + " longestGapMs=" + longestGap + " advancedMs=" + (lastPosition - resumeMs));
        assertTrue("first five seconds must advance continuously", longestGap < 1000 && lastPosition >= resumeMs + 5000);
    }

    @Test public void delayedRemoteStartPreservesPositionAndUsesOneDecoderGeneration() throws Exception {
        server.firstByteDelayMs = 500;
        int[] generation = new int[1];
        main(() -> {
            player.setMediaItems(java.util.Collections.singletonList(item(FIRST, server.first.length, FIRST_SECONDS)), 0, 1700);
            player.prepare();
            player.play();
            generation[0] = (int) field("generation");
            player.pause();
            assertFalse(player.getPlayWhenReady());
            player.play();
            assertTrue(player.getPlayWhenReady());
            assertFalse(player.isPlaying());
            assertEquals(1700, player.getCurrentPosition());
        });
        until("remote clock advances from saved position", () -> {
            assertEquals("prepared twice", generation[0], field("generation"));
            assertTrue("decoder rewound to zero", player.getCurrentPosition() >= 1700);
            if (!player.isPlaying()) return false;
            assertTrue("ready before clock advanced", player.getCurrentPosition() > 1700);
            return true;
        }, 12000);
    }

    @Test public void entireTemporaryAudioFinishesAfterTheSourceDisconnects() throws Exception {
        startLong();
        until("the current 23 MB track completes its temporary buffer", () -> player.isPlaying()
                && server.firstBytes.get() >= server.first.length, 20_000);
        Uri source = item(FIRST, server.first.length, 60).localConfiguration.uri;
        assertNull("Temporary playback data must stay outside the offline library", RemoteLibrary.get(context).cached(source));
        server.mediaUnavailable = true;
        main(() -> player.seekTo(48_000));
        until("a late position starts from temporary data after disconnect", () -> player.isPlaying()
                && player.getCurrentMediaItemIndex() == 0 && player.getCurrentPosition() >= 48_700, 10_000);
        long[] furthest = new long[1];
        until("the next item waits for the actual end of the current audio", () -> {
            if (player.getCurrentMediaItemIndex() == 0) furthest[0] = Math.max(furthest[0], player.getCurrentPosition());
            return player.getCurrentMediaItemIndex() == 1 && player.isPlaying() && player.getCurrentPosition() > 300;
        }, 20_000);
        assertTrue("the current track must play through its last second", furthest[0] >= 59_000);
        assertEquals("the media source was not accessed after it disconnected", 0, server.unavailableMediaRequests.get());
    }

    /** Run each source in its own instrumentation invocation on the disposable QA emulator. */
    @Test public void capturePlaybackOrdering() throws Exception {
        String source = InstrumentationRegistry.getArguments().getString("mimiPlaybackCapture", "");
        org.junit.Assume.assumeTrue("local".equals(source) || "slow".equals(source));
        File local = File.createTempFile("playback-order-", ".wav", context.getCacheDir());
        try {
            Files.write(local.toPath(), server.first);
            server.firstByteDelayMs = 1200;
            String uri = "local".equals(source) ? Uri.fromFile(local).toString()
                    : "mimi-remote://" + origin + "/" + FIRST + "/" + VERSION + "/wav?size=" + server.first.length;
            PlaybackFrameCapture.run(context, source, uri, server.first.length);
        } finally {
            Files.deleteIfExists(local.toPath());
        }
    }

    @Test public void offlineCopyPlaysWithoutMediaRequests() throws Exception {
        File directory = new File(context.getFilesDir(), "remote-media");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        File offline = new File(directory, origin + "-" + FIRST + "-" + VERSION + ".wav");
        MediaItem source = item(FIRST, server.first.length, FIRST_SECONDS);
        try {
            Files.write(offline.toPath(), server.first);
            assertEquals(offline, RemoteLibrary.get(context).cached(source.localConfiguration.uri));
            main(() -> {
                player.setMediaItems(Arrays.asList(source), 0, 0);
                player.prepare();
                player.play();
            });
            until("cached remote track plays locally", () -> player.isPlaying() && player.getCurrentPosition() > 900, 9000);
            assertEquals(0, server.firstBytes.get());
            assertEquals(0, server.accepted.get());
        } finally {
            main(() -> player.stop());
            offline.delete();
        }
    }

    @Test public void longRemoteAudioBuffersAheadAndSeeks() throws Exception {
        final int seconds = 300;
        File file = File.createTempFile("mimi-on-demand-", ".m4a", context.getCacheDir());
        try {
            FFmpegSession encoded = FFmpegKit.executeWithArguments(new String[]{
                    "-v", "error", "-y", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=22050",
                    "-t", String.valueOf(seconds), "-c:a", "aac", "-b:a", "48k", "-movflags", "+faststart",
                    file.getAbsolutePath()});
            assertTrue(encoded.getOutput(), ReturnCode.isSuccess(encoded.getReturnCode()));
            server.first = Files.readAllBytes(file.toPath());
            MediaItem source = item(FIRST, server.first.length, seconds);
            Uri audio = Uri.parse(source.localConfiguration.uri.toString().replace("/wav?", "/m4a?"));
            Bundle extras = new Bundle(source.mediaMetadata.extras);
            extras.putBoolean("container", MediaFormats.container("m4a"));
            MediaMetadata metadata = source.mediaMetadata.buildUpon().setExtras(extras).build();
            main(() -> {
                player.setMediaItems(Arrays.asList(source.buildUpon().setUri(audio).setMediaMetadata(metadata).build()), 0, 0);
                player.prepare();
                player.play();
            });
            until("long remote audio advances from its start",
                    () -> player.isPlaying() && player.getCurrentPosition() >= 1800, 12_000);
            until("the player has enough nearby audio to tolerate a longer interruption",
                    () -> server.firstBytes.get() >= 4L * BLOCK, 8000);
            main(() -> player.seekTo(203_000));
            until("remote audio resumes near the requested position",
                    () -> player.isPlaying() && player.getCurrentPosition() >= 203_500
                            && player.getCurrentPosition() < 207_000, 12_000);
            assertNull(RemoteLibrary.get(context).cached(audio));
        } finally {
            file.delete();
        }
    }

    @Test public void pressReusesForegroundSocketAndHandsOffSingleStartupRange() throws Exception {
        RemoteLibrary library = RemoteLibrary.get(context);
        try (MediaServer relay = new MediaServer()) {
            relay.keepAlive = true;
            pairRelay(relay);
            assertTrue(prefs.edit().remove("url").commit());
            Uri ref = item(FIRST, relay.first.length, FIRST_SECONDS).localConfiguration.uri;
            ExecutorService reader = Executors.newSingleThreadExecutor();
            try {
                library.foreground(true);
                library.prewarm();
                until("foreground warms the pinned route", () -> relay.probes.get() == 1, 4_000);
                library.preparePrefix(101, ref, reader);
                until("press fetches the 2 MiB lead stream", () -> relay.firstBytes.get() == RUN, 4_000);
                RemotePlaybackBuffer handoff = library.playbackBuffer(ref, false);
                try {
                    library.cancelPrefix(101);
                    assertRange(handoff, 0);
                    assertEquals("one startup range only", (long) RUN, relay.firstBytes.get());
                    assertEquals("field entry coalesced with foreground", 1, relay.probes.get());
                    assertEquals("reuse pinned TLS", 1, relay.accepted.get());
                } finally {
                    handoff.close();
                }
            } finally {
                library.foreground(false);
                reader.shutdownNow();
            }
        }
    }

    @Test public void cancelledPressCannotLeakIntoANewPressOrAnotherVersion() throws Exception {
        RemotePrefix slot = new RemotePrefix();
        Uri ref = item(FIRST, server.first.length, FIRST_SECONDS).localConfiguration.uri;
        AtomicInteger reads = new AtomicInteger();
        RemotePrefix.Factory factory = () -> new RemotePlaybackBuffer(server.first.length, false,
                (offset, count, cancelled) -> {
                    reads.incrementAndGet();
                    return Arrays.copyOfRange(server.first, (int) offset, (int) offset + count);
                });
        Runnable[] held = new Runnable[1];
        slot.prepare(1, ref, task -> held[0] = task, factory);
        slot.cancel(1);
        held[0].run();
        assertNull(slot.take(ref));
        assertEquals(0, reads.get());
        slot.prepare(4, ref, task -> held[0] = task, factory);
        assertNull("playback arrived before offline lookup", slot.take(ref));
        held[0].run();
        assertNull(slot.take(ref));
        assertEquals(0, reads.get());
        slot.prepare(2, ref, Runnable::run, factory);
        slot.cancel(1);
        assertNull(slot.take(Uri.parse(ref.toString().replace(VERSION, FIRST))));
        RemotePlaybackBuffer claimed = slot.take(ref);
        assertNotNull(claimed);
        try {
            slot.cancel(2);
            assertNull(slot.take(ref));
            assertRange(claimed, 0);
            assertRange(claimed, 3 * BLOCK);
            // The whole-range fixture is called once per 64 KiB block. Wait for the
            // last block rather than racing an arbitrary point in the 2 MiB response.
            assertRange(claimed, RUN - BLOCK);
            assertEquals("one complete lead, no duplicate reads", RUN / (64 * 1024), reads.get());
        } finally {
            claimed.close();
        }
    }

    @Test public void abortingInFlightPrefixStopsWithoutRetry() throws Exception {
        RemotePrefix slot = new RemotePrefix();
        Uri ref = item(FIRST, server.first.length, FIRST_SECONDS).localConfiguration.uri;
        CountDownLatch entered = new CountDownLatch(1), stopped = new CountDownLatch(1);
        AtomicInteger requests = new AtomicInteger();
        slot.prepare(3, ref, Runnable::run, () -> new RemotePlaybackBuffer(server.first.length, false,
                (offset, count, blockSize, cancelled, sink) -> {
                    requests.incrementAndGet();
                    entered.countDown();
                    long deadline = SystemClock.elapsedRealtime() + 3_000;
                    while (!cancelled.getAsBoolean() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(5);
                    if (cancelled.getAsBoolean()) stopped.countDown();
                }));
        assertTrue(entered.await(2, TimeUnit.SECONDS));
        slot.cancel(3);
        assertTrue(stopped.await(2, TimeUnit.SECONDS));
        assertNull(slot.take(ref));
        assertEquals(1, requests.get());
    }

    @Test public void audioPrefixPrecedesTailAndParallelRunsWaitForPlaying() throws Exception {
        long size = 8L * 1024 * 1024;
        int block = 64 * 1024;
        CountDownLatch first = new CountDownLatch(1), second = new CountDownLatch(1);
        CountDownLatch tail = new CountDownLatch(1), parallel = new CountDownLatch(4);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger requests = new AtomicInteger();
        RemotePlaybackBuffer buffer = new RemotePlaybackBuffer(size, false,
                (offset, count, blockSize, cancelled, sink) -> {
                    requests.incrementAndGet();
                    parallel.countDown();
                    try {
                        if (offset == 0) {
                            sink.accept(0, new byte[blockSize]);
                            first.countDown();
                            second.await(5, TimeUnit.SECONDS);
                            sink.accept(blockSize, new byte[blockSize]);
                        } else if (offset == size - 2L * block && count == 2L * block) {
                            tail.countDown();
                        }
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IOException(e);
                    }
                });
        try {
            buffer.primeAudio("mp3");
            assertTrue(first.await(2, TimeUnit.SECONDS));
            assertEquals(2L * block, buffer.prefixBytes());
            buffer.readAhead(0);
            assertEquals(1, requests.get());
            second.countDown();
            assertTrue(tail.await(2, TimeUnit.SECONDS));
            assertEquals(buffer.prefixBytes(), buffer.bufferedAheadBytes());
            assertEquals(2, requests.get());
            buffer.playing(60_000);
            assertTrue(parallel.await(2, TimeUnit.SECONDS));
        } finally {
            buffer.close();
            second.countDown();
            release.countDown();
        }
    }

    @Test public void m4aStreamsFullLeadRangeWhileCompanionProbesTail() throws Exception {
        long size = 8L * 1024 * 1024;
        CountDownLatch prefix = new CountDownLatch(1), release = new CountDownLatch(1);
        CountDownLatch tail = new CountDownLatch(1);
        AtomicInteger requests = new AtomicInteger();
        AtomicLong leadSize = new AtomicLong();
        RemotePlaybackBuffer buffer = new RemotePlaybackBuffer(size, false,
                (offset, count, blockSize, cancelled, sink) -> {
                    int order = requests.incrementAndGet();
                    if (offset == 0) {
                        leadSize.set(count);
                        sink.accept(0, new byte[blockSize]);
                        sink.accept(blockSize, new byte[blockSize]);
                        prefix.countDown();
                        try {
                            release.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IOException(e);
                        }
                    } else {
                        if (order == 2 && offset == size - 2L * blockSize && offset + count == size) {
                            tail.countDown();
                        }
                        throw new IOException("End of fixture");
                    }
                });
        try {
            buffer.primeAudio("m4a");
            assertTrue(prefix.await(2, TimeUnit.SECONDS));
            assertEquals("M4A must stream a full 2 MiB lead range without stopping at 128 KiB",
                    RUN, leadSize.get());
            assertTrue("companion range probes the tail in parallel while lead stream stays open",
                    tail.await(2, TimeUnit.SECONDS));
        } finally {
            buffer.close();
            release.countDown();
        }
    }

    @Test public void relayOutageKeepsTheUnfinishedBlockAndResumesAtTheMissingByte() throws Exception {
        try (MediaServer relay = new MediaServer()) {
            pairRelay(relay);
            prefs.edit().remove("url").commit();
            relay.interrupt = true;
            Uri uri = item(FIRST, relay.first.length, FIRST_SECONDS).localConfiguration.uri;
            RemotePlaybackBuffer buffer = RemoteLibrary.get(context).playbackBuffer(uri, false);
            java.util.concurrent.FutureTask<Void> read = new java.util.concurrent.FutureTask<>(() -> {
                assertRange(buffer, 2 * BLOCK);
                return null;
            });
            new Thread(read, "relay-recovery-test").start();
            try {
                until("retry from the partial response", () -> relay.partialRetry.get() > 0, 5000);
                Thread.sleep(12_500); // Longer than both the old read and decoder deadlines.
                assertTrue(buffer.waitingForRelay());
                assertFalse(read.isDone());
                assertTrue("reconnect must back off", relay.failures.get() < 16);
                relay.interrupt = false;
                read.get(6, java.util.concurrent.TimeUnit.SECONDS);
                assertEquals(2L * BLOCK + 37_000, relay.lastStart.get());
                assertFalse(buffer.waitingForRelay());
            } finally {
                buffer.close();
            }
        }
    }

    @Test public void vpsReusesPinnedConnectionAcrossMediaRanges() throws Exception {
        try (MediaServer relay = new MediaServer()) {
            relay.keepAlive = true;
            pairRelay(relay);
            assertRangesAndConnectionCount(relay);
            assertEquals("VPS", RemoteLibrary.get(context).status().getString("route"));
        }
    }

    @Test public void truncatedPreferredDirectRangeResumesOnPairedRelay() throws Exception {
        RemoteLibrary library = RemoteLibrary.get(context);
        java.lang.reflect.Field preferred = RemoteLibrary.class.getDeclaredField("tailscaleFirst");
        java.lang.reflect.Field checked = RemoteLibrary.class.getDeclaredField("routeCheckedAt");
        preferred.setAccessible(true);
        checked.setAccessible(true);
        boolean previous = preferred.getBoolean(library);
        long lastCheck = checked.getLong(library);
        try (MediaServer relay = new MediaServer()) {
            pairRelay(relay);
            preferred.setBoolean(library, true);
            server.truncateNext = true;
            assertRange(library, 2 * BLOCK);
            assertEquals(2L * BLOCK, server.lastStart.get());
            assertEquals(2L * BLOCK + 37_000, relay.lastStart.get());
            assertEquals("VPS", library.status().getString("route"));
            assertFalse(preferred.getBoolean(library));
        } finally {
            preferred.setBoolean(library, previous);
            checked.setLong(library, lastCheck);
        }
    }

    @Test public void lanReusesPinnedConnectionAndResumesTruncatedRangeOverPairedRoute() throws Exception {
        RemoteLibrary library = RemoteLibrary.get(context);
        java.lang.reflect.Field lanField = RemoteLibrary.class.getDeclaredField("lan");
        lanField.setAccessible(true);
        LanDiscovery discovery = (LanDiscovery) lanField.get(library);
        java.lang.reflect.Field routeField = LanDiscovery.class.getDeclaredField("route");
        routeField.setAccessible(true);
        Object previous = routeField.get(discovery);
        try (MediaServer local = new MediaServer(48527); MediaServer relay = new MediaServer()) {
            local.keepAlive = true;
            Inet4Address address = (Inet4Address) InetAddress.getByName("127.0.0.1");
            routeField.set(discovery, new LanDiscovery.Route(context.getSystemService(ConnectivityManager.class)
                    .getActiveNetwork(), false, address, origin, prefs.getString("token", ""), local.fingerprint));
            pairRelay(relay);
            assertRangesAndConnectionCount(local);
            assertEquals("局域网", library.status().getString("route"));
            local.truncateNext = true;
            relay.truncateNext = true;
            assertRange(library, 2 * BLOCK);
            assertEquals(2L * BLOCK + 37_000, relay.lastStart.get());
            assertEquals(2L * BLOCK + 74_000, server.lastStart.get());
            assertEquals("Tailscale", library.status().getString("route"));
        } finally {
            routeField.set(discovery, previous);
        }
    }

    private void pairRelay(MediaServer relay) {
        StringBuilder hex = new StringBuilder();
        for (byte value : relay.fingerprint) hex.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        assertTrue(prefs.edit().putString("relayUrl", "https://127.0.0.1:" + relay.listener.getLocalPort())
                .putString("relayPin", hex.toString()).commit());
    }

    private void assertRangesAndConnectionCount(MediaServer route) throws Exception {
        RemoteLibrary library = RemoteLibrary.get(context);
        Uri uri = item(FIRST, server.first.length, FIRST_SECONDS).localConfiguration.uri;
        RemotePlaybackBuffer buffer = library.playbackBuffer(uri, false);
        try {
            for (int i = 0; i < 6; i++) assertRange(buffer, i * BLOCK);
        } finally {
            buffer.close();
        }
        assertEquals("six ranges should reuse one HTTPS socket", 1, route.accepted.get());
    }

    private void assertRange(RemoteLibrary library, int offset) throws Exception {
        Uri uri = item(FIRST, server.first.length, FIRST_SECONDS).localConfiguration.uri;
        RemotePlaybackBuffer buffer = library.playbackBuffer(uri, false);
        try {
            assertRange(buffer, offset);
        } finally {
            buffer.close();
        }
    }

    private void assertRange(RemotePlaybackBuffer buffer, int offset) throws Exception {
        byte[] block = new byte[BLOCK];
        int done = 0;
        while (done < BLOCK) {
            int n = buffer.read(offset + done, block, done, BLOCK - done);
            assertTrue("must advance across audio block boundaries", n > 0);
            done += n;
        }
        assertEquals(BLOCK, done);
        assertArrayEquals(Arrays.copyOfRange(server.first, offset, offset + BLOCK), block);
    }

    @Test public void persistentOutageKeepsThePositionAndWaitsForManualRetry() throws Exception {
        server.prefetchLimit = 12 * 1024 * 1024;
        startLong();
        until("first track started", () -> player.isPlaying() && player.getCurrentPosition() >= 1100, 9000);
        server.interrupt = true;
        main(() -> player.seekTo(45_000));
        until("bounded retries ended with a visible error", () -> player.getPlayerError() != null, 38_000);
        assertTrue(query(() -> player.getCurrentMediaItemIndex() == 0 && player.getCurrentPosition() >= 45_000));
        server.prefetchLimit = Integer.MAX_VALUE;
        server.interrupt = false;
        main(() -> player.play());
        until("manual retry can resume the same track", () -> player.getCurrentMediaItemIndex() == 0
                && player.isPlaying() && player.getPlayerError() == null && player.getCurrentPosition() >= 45_500, 12_000);
    }

    private void verifyReconnect() throws Exception {
        server.prefetchLimit = 12 * 1024 * 1024;
        AtomicInteger earlyTransitions = new AtomicInteger();
        main(() -> player.addListener(new Player.Listener() {
            @Override public void onMediaItemTransition(MediaItem item, int reason) {
                if (item != null && SECOND.equals(item.mediaId)) earlyTransitions.incrementAndGet();
            }
        }));
        startLong();
        until("first track started before injecting an outage",
                () -> player.getCurrentMediaItemIndex() == 0 && player.isPlaying() && player.getCurrentPosition() >= 1100, 9000);
        long[] checkpoint = new long[1];
        server.interrupt = true;
        main(() -> player.seekTo(45_000));
        until("range retries fail and recovery retains the first item",
                () -> {
                    if (player.getCurrentMediaItemIndex() != 0) return false;
                    checkpoint[0] = Math.max(checkpoint[0], player.getCurrentPosition());
                    return reconnectAttempts() > 0;
                }, 18_000);
        assertTrue("fixture verifies a repeated failed request for an interrupted range", server.failures.get() >= 2);
        assertTrue("fixture verifies the byte-range retry resumes after the partial body", server.partialRetry.get() > 0);
        server.prefetchLimit = Integer.MAX_VALUE;
        server.interrupt = false;
        until("first item resumed playback", () -> player.getCurrentMediaItemIndex() == 0
                && player.isPlaying() && player.getPlayerError() == null, 10_000);
        assertTrue("the resumed timeline did not rewind", query(() -> player.getCurrentPosition() >= checkpoint[0] - 300));
        until("the original track continues past the checkpoint",
                () -> player.getCurrentMediaItemIndex() == 0 && player.getCurrentPosition() > checkpoint[0] + 200, 8000);
        assertEquals("the next track only follows the valid end of the first", 0, earlyTransitions.get());
    }

    @Test public void nativeInputFailureRecoversThroughLoopbackWithoutChangingTracks() throws Exception {
        start();
        until("first track started on the descriptor", () -> player.isPlaying() && player.getCurrentPosition() > 1600, 9000);
        long[] checkpoint = new long[1];
        main(() -> {
            checkpoint[0] = player.getCurrentPosition();
            try {
                java.lang.reflect.Method recover = VlcAudioPlayer.class.getDeclaredMethod("recoverRemote", IOException.class);
                recover.setAccessible(true);
                recover.invoke(player, new Object[]{null});
            } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
        });
        until("alternate input plays from the original position", () -> player.getCurrentMediaItemIndex() == 0
                && player.isPlaying() && player.getCurrentPosition() > checkpoint[0] + 500, 12_000);
        assertTrue(query(() -> player.getPlayerError() == null && field("remotePlayback") != null));
    }

    private int reconnectAttempts() { return (Integer) field("reconnectAttempts"); }

    private Object field(String name) {
        try {
            java.lang.reflect.Field field = VlcAudioPlayer.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(player);
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }

    private void startLong() {
        server.first = MediaServer.wave(60);
        start(60);
    }

    private void start() {
        start(FIRST_SECONDS);
    }

    private void start(int seconds) {
        List<MediaItem> items = Arrays.asList(item(FIRST, server.first.length, seconds),
                item(SECOND, server.second.length, SECOND_SECONDS));
        main(() -> {
            player.setMediaItems(items, 0, 0);
            player.prepare();
            player.play();
        });
    }

    private MediaItem item(String id, int size, int seconds) {
        Uri uri = Uri.parse("mimi-remote://" + origin + "/" + id + "/" + VERSION + "/wav?size=" + size);
        Bundle extras = new Bundle();
        extras.putLong("durationMs", seconds * 1000L);
        return new MediaItem.Builder().setMediaId(id).setUri(uri)
                .setMediaMetadata(new MediaMetadata.Builder().setExtras(extras).build()).build();
    }

    private void until(String description, BooleanSupplier condition, long timeout) throws InterruptedException {
        long end = android.os.SystemClock.elapsedRealtime() + timeout;
        while (android.os.SystemClock.elapsedRealtime() < end) {
            if (query(condition)) return;
            Thread.sleep(50);
        }
        String[] result = new String[1];
        main(() -> result[0] = description + " index=" + player.getCurrentMediaItemIndex() + " ms=" + player.getCurrentPosition()
                + " state=" + player.getPlaybackState() + " error=" + player.getPlayerError()
                + " failedRanges=" + server.failures + " nextBytes=" + server.nextBytes);
        fail(result[0]);
    }

    private boolean query(BooleanSupplier condition) {
        boolean[] result = new boolean[1];
        main(() -> result[0] = condition.getAsBoolean());
        return result[0];
    }

    private void main(Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }

    static final class MediaServer implements AutoCloseable {
        private static final Pattern RANGE = Pattern.compile("(?i)range: bytes=(\\d+)-(\\d+)");
        final SSLContext tls;
        final byte[] fingerprint;
        final ServerSocket listener;
        volatile byte[] first = wave(FIRST_SECONDS);
        volatile byte[] second = wave(SECOND_SECONDS);
        final ExecutorService clients = Executors.newFixedThreadPool(16);
        final AtomicInteger nextOpens = new AtomicInteger();
        final AtomicInteger failures = new AtomicInteger();
        final AtomicInteger probes = new AtomicInteger();
        final AtomicInteger accepted = new AtomicInteger();
        final AtomicInteger unavailableMediaRequests = new AtomicInteger();
        final AtomicLong lastStart = new AtomicLong(-1);
        final AtomicLong partialRetry = new AtomicLong(), nextBytes = new AtomicLong(), firstBytes = new AtomicLong();
        volatile boolean interrupt;
        volatile int prefetchLimit = Integer.MAX_VALUE;
        /** Simulated route latency before every media response (VPS tunnel / relayed Tailscale). */
        volatile int firstByteDelayMs;
        volatile int holdAfter = -1;
        final CountDownLatch burstSent = new CountDownLatch(1), releaseBurst = new CountDownLatch(1);
        volatile boolean keepAlive, truncateNext, mediaUnavailable;
        volatile ClassificationFixture classification;
        private long expectedRetryOffset = -1;

        MediaServer() throws Exception {
            this(0);
        }

        MediaServer(int port) throws Exception {
            KeyStore keys = KeyStore.getInstance("PKCS12");
            char[] password = "fixture-only".toCharArray();
            try (java.io.InputStream asset = InstrumentationRegistry.getInstrumentation().getContext()
                    .getAssets().open("remote-playback-fixture.p12")) {
                keys.load(asset, password);
            }
            fingerprint = MessageDigest.getInstance("SHA-256")
                    .digest(keys.getCertificate(keys.aliases().nextElement()).getEncoded());
            KeyManagerFactory keyManager = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keyManager.init(keys, password);
            TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(keys);
            tls = SSLContext.getInstance("TLS");
            tls.init(keyManager.getKeyManagers(), trust.getTrustManagers(), null);
            listener = tls.getServerSocketFactory().createServerSocket(port, 16, InetAddress.getByName("127.0.0.1"));
            new Thread(() -> {
                while (!listener.isClosed()) {
                    try {
                        Socket client = listener.accept();
                        accepted.incrementAndGet();
                        clients.execute(() -> respond(client));
                    } catch (IOException stopped) { return; }
                }
            }, "mimi-test-server").start();
        }

        private void respond(Socket socket) {
            try (Socket client = socket; BufferedReader input = new BufferedReader(
                    new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII))) {
                client.setSoTimeout(6000);
                while (respond(input, client.getOutputStream())) {}
            } catch (IOException cancelled) {
                // The decoder can abandon a range after a seek or track change.
            }
        }

        private boolean respond(BufferedReader input, OutputStream output) throws IOException {
                String request = input.readLine();
                if (request == null) return false;
                int start = -1, end = -1;
            String validator = "";
                for (String line; (line = input.readLine()) != null && !line.isEmpty();) {
                if (line.regionMatches(true, 0, "If-None-Match:", 0, 14)) validator = line.substring(14).trim();
                    Matcher range = RANGE.matcher(line);
                    if (range.matches()) {
                        start = Integer.parseInt(range.group(1));
                        end = Integer.parseInt(range.group(2));
                    }
                }
            if (request.startsWith("GET /v1/lan ")) {
                headers(output, "204 No Content", "Content-Length: 0\r\n", keepAlive);
                output.flush();
                probes.incrementAndGet();
                return keepAlive;
            }
            ClassificationFixture fixture = classification;
            if (fixture != null && fixture.answer(request, validator, output)) return false;
                boolean next = request.contains("/" + SECOND + "?");
                boolean current = request.contains("/" + FIRST + "?");
                if (mediaUnavailable && current) {
                    unavailableMediaRequests.incrementAndGet();
                    headers(output, "503 Service Unavailable", "Content-Length: 0\r\n");
                    return false;
                }
                byte[] data = next ? second : first;
                if ((!next && !current) || start < 0 || end < start || end >= data.length) {
                    headers(output, "404 Not Found", "Content-Length: 0\r\n");
                    return false;
                }
                lastStart.set(start);
                if (firstByteDelayMs > 0) {
                    try { Thread.sleep(firstByteDelayMs); }
                    catch (InterruptedException stopped) { Thread.currentThread().interrupt(); return false; }
                }
                int count = end - start + 1;
                int sent = count;
                synchronized (this) {
                    if (start == 0 && next) nextOpens.incrementAndGet();
                    if (current && !interrupt && start >= prefetchLimit) {
                        headers(output, "503 Service Unavailable", "Content-Length: 0\r\n");
                        return false;
                    }
                    if (current && interrupt && start > 0) {
                        if (expectedRetryOffset < 0) {
                            sent = Math.min(37_000, count - 1);
                            expectedRetryOffset = start + sent;
                        } else {
                            if (start == expectedRetryOffset) partialRetry.incrementAndGet();
                            failures.incrementAndGet();
                            headers(output, "503 Service Unavailable", "Content-Length: 0\r\n");
                            return false;
                        }
                    }
                    if (truncateNext) {
                        truncateNext = false;
                        sent = Math.min(37_000, count - 1);
                    }
                }
                boolean reuse = keepAlive && sent == count;
                headers(output, "206 Partial Content", "Content-Length: " + count + "\r\nContent-Range: bytes "
                        + start + "-" + end + "/" + data.length + "\r\n", reuse);
                if (current && holdAfter >= 0) {
                    int pos = start;
                    try {
                        if (pos < holdAfter && pos + sent > holdAfter) {
                            output.write(data, pos, holdAfter - pos);
                            output.flush();
                            burstSent.countDown();
                            releaseBurst.await(6, TimeUnit.SECONDS);
                            pos = holdAfter;
                        }
                        while (pos < start + sent) {
                            int bytes = Math.min(64 * 1024, start + sent - pos);
                            Thread.sleep(32);
                            output.write(data, pos, bytes);
                            pos += bytes;
                        }
                    } catch (InterruptedException stopped) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                } else {
                    output.write(data, start, sent);
                }
                output.flush();
                if (next) nextBytes.addAndGet(sent);
                else firstBytes.addAndGet(sent);
                return reuse;
        }

        private static void headers(OutputStream output, String status, String headers) throws IOException {
            headers(output, status, headers, false);
        }

        private static void headers(OutputStream output, String status, String headers, boolean reuse) throws IOException {
            output.write(("HTTP/1.1 " + status + "\r\nConnection: " + (reuse ? "keep-alive" : "close") + "\r\n" + headers + "\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
        }

        @Override public void close() throws IOException {
            listener.close();
            clients.shutdownNow();
        }

        static byte[] wave(int seconds) {
            int samples = seconds * 96_000;
            int bytes = samples * 4;
            ByteBuffer wav = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN);
            wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(bytes + 36);
            wav.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1)
                    .putShort((short) 2).putInt(96_000).putInt(384_000).putShort((short) 4).putShort((short) 16);
            wav.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(bytes);
            for (int i = 0; i < samples; i++) {
                short tone = (short) (Math.sin(i * 2 * Math.PI * 440 / 96_000) * 1500);
                wav.putShort(tone).putShort(tone);
            }
            return wav.array();
        }
    }

    static final class ClassificationFixture {
        static final String CLASSIFICATION_ETAG = "\"class-1\"";
        static final String CATALOGUE_ETAG = "\"library-1\"";
        private final String catalogue;
        private final String payload;
        volatile boolean published;
        volatile int catalogueNotModified, classificationNotModified, mediaRequests;
        volatile String lastClassificationValidator;

        ClassificationFixture(String origin) {
            catalogue = obj("origin", origin, "projects", new JSONArray()
                    .put(project(FIRST, "可见作品")).put(project(SECOND, "隐藏作品"))).toString();
            payload = obj("schema", 1, "origin", origin, "mergedContentTags", true,
                    "facets", new JSONArray().put(obj("id", "topic", "label", "内容标签", "match", "all",
                            "values", obj("asleep", "伴眠", "private", "隐藏题材"))),
                    "works", obj(FIRST, obj("topic", new JSONArray().put("asleep")),
                            SECOND, obj("topic", new JSONArray().put("private")))).toString();
        }

        boolean answer(String request, String validator, OutputStream output) throws IOException {
            if (request.startsWith("GET /v1/catalog ")) {
                if (CATALOGUE_ETAG.equals(validator)) catalogueNotModified++;
                write(output, validator, CATALOGUE_ETAG, catalogue);
                return true;
            }
            if (request.startsWith("GET /v1/classification ")) {
                lastClassificationValidator = validator;
                if (!published) MediaServer.headers(output, "404 Not Found", "Content-Length: 0\r\n");
                else {
                    if (CLASSIFICATION_ETAG.equals(validator)) classificationNotModified++;
                    write(output, validator, CLASSIFICATION_ETAG, payload);
                }
                return true;
            }
            if (request.contains("/v1/files/")) mediaRequests++;
            return false;
        }

        private static JSONObject project(String id, String name) {
            return obj("id", id, "name", name, "tracks", new JSONArray().put(obj("id", id,
                    "sourceId", id, "version", VERSION, "name", "test.wav", "format", "wav", "size", 44,
                    "subtitles", new JSONArray())));
        }

        private static void write(OutputStream output, String validator, String etag, String payload) throws IOException {
            byte[] body = payload.getBytes(StandardCharsets.UTF_8);
            if (etag.equals(validator)) {
                MediaServer.headers(output, "304 Not Modified", "ETag: " + etag + "\r\nContent-Length: 0\r\n");
            } else {
                MediaServer.headers(output, "200 OK", "ETag: " + etag + "\r\nContent-Type: application/json\r\nContent-Length: "
                        + body.length + "\r\n");
                output.write(body);
            }
            output.flush();
        }
    }
}
