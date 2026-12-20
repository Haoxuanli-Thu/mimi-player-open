package app.mimi.player;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.assertTrue;

/** The player-page spectrum must hear LibVLC's own output through the fixed audio session. */
@RunWith(AndroidJUnit4.class)
public class SpectrumInstrumentedTest {
    @Test public void spectrumFollowsOwnPlayback() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        InstrumentationRegistry.getInstrumentation().getUiAutomation()
                .grantRuntimePermission(context.getPackageName(), android.Manifest.permission.RECORD_AUDIO);
        File wav = File.createTempFile("mimi-spectrum-", ".wav", context.getCacheDir());
        Files.write(wav.toPath(), tone(8));
        VlcAudioPlayer[] player = new VlcAudioPlayer[1];
        SpectrumTap[] tap = new SpectrumTap[1];
        AtomicInteger loudest = new AtomicInteger();
        AtomicInteger frames = new AtomicInteger();
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                player[0] = new VlcAudioPlayer(context);
                Bundle extras = new Bundle();
                extras.putString("format", "WAV");
                extras.putLong("durationMs", 8000);
                player[0].setMediaItems(Arrays.asList(new MediaItem.Builder().setMediaId("spectrum").setUri(Uri.fromFile(wav))
                        .setMediaMetadata(new MediaMetadata.Builder().setExtras(extras).build()).build()), 0, 0);
                player[0].prepare();
                player[0].play();
                tap[0] = new SpectrumTap(player[0].audioSessionId());
                assertTrue("visualizer attaches to the player session", tap[0].start(bands -> {
                    frames.incrementAndGet();
                    for (int band : bands) loudest.accumulateAndGet(band, Math::max);
                }));
            });
            long end = SystemClock.elapsedRealtime() + 7000;
            long started = SystemClock.elapsedRealtime();
            while (SystemClock.elapsedRealtime() < end && (loudest.get() < 30 || frames.get() < 30)) Thread.sleep(100);
            android.util.Log.i("MimiSpectrumTest", "fps=" + frames.get() * 1000L / Math.max(1, SystemClock.elapsedRealtime() - started));
            android.util.Log.i("MimiSpectrumTest", "frames=" + frames.get() + " loudest=" + loudest.get());
            assertTrue("spectrum frames keep arriving, frames=" + frames.get(), frames.get() >= 30);
            assertTrue("spectrum reflects the playing tone, loudest=" + loudest.get(), loudest.get() >= 30);
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                if (tap[0] != null) tap[0].stop();
                if (player[0] != null) player[0].release();
            });
            wav.delete();
        }
    }

    private static byte[] tone(int seconds) {
        int rate = 44_100, samples = seconds * rate, bytes = samples * 4;
        ByteBuffer wav = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(bytes + 36);
        wav.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1)
                .putShort((short) 2).putInt(rate).putInt(rate * 4).putShort((short) 4).putShort((short) 16);
        wav.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(bytes);
        for (int i = 0; i < samples; i++) {
            double t = i / (double) rate;
            short value = (short) ((Math.sin(2 * Math.PI * 220 * t) * .5 + Math.sin(2 * Math.PI * 2400 * t) * .3) * 12000);
            wav.putShort(value).putShort(value);
        }
        return wav.array();
    }
}
