package app.mimi.player;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

import java.time.Duration;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {35})
public class RemotePlaybackHeaderTest {
    @Test public void derivesFlacAverageFromSampleCount() {
        byte[] bytes = new byte[42];
        ByteBuffer header = ByteBuffer.wrap(bytes);
        header.putInt(0, 0x664c6143);
        header.putLong(18, (96000L << 44) | (96000L * 60));
        assertEquals(250000, RemotePlaybackBuffer.headerByteRate(bytes, 15000000));
    }

    @Test public void findsWaveFormatAfterAncillaryChunk() {
        byte[] bytes = new byte[64];
        ByteBuffer header = ByteBuffer.wrap(bytes);
        header.putInt(0, 0x52494646).putInt(8, 0x57415645);
        header.putInt(12, 0x4a554e4b).putInt(28, 0x666d7420);
        header.order(ByteOrder.LITTLE_ENDIAN).putInt(16, 7).putInt(44, 384000);
        assertEquals(384000, RemotePlaybackBuffer.headerByteRate(bytes, 2304044));
    }

    @Test public void detectsId3v2AndFlacEmbeddedCoverOffsetsFromFirstBlock() {
        // 600 KiB ID3v2 tag (614,400 = (37 << 14) | (64 << 7) | 0 -> 37*16384 = 606208 + 64*128 = 614400)
        byte[] mp3 = new byte[4096];
        mp3[0] = 'I'; mp3[1] = 'D'; mp3[2] = '3'; mp3[3] = 3;
        int tagSize = 600 * 1024;
        mp3[6] = (byte) ((tagSize >>> 21) & 0x7f);
        mp3[7] = (byte) ((tagSize >>> 14) & 0x7f);
        mp3[8] = (byte) ((tagSize >>> 7) & 0x7f);
        mp3[9] = (byte) (tagSize & 0x7f);
        assertEquals(10L + tagSize, RemotePlaybackBuffer.headerAudioOffset(mp3, 10L * 1024 * 1024));

        // FLAC with STREAMINFO (34B) + PICTURE (850 KiB, last metadata block) declared inside block 0
        byte[] flac = new byte[4096];
        ByteBuffer fb = ByteBuffer.wrap(flac);
        fb.putInt(0, 0x664c6143);
        fb.putInt(4, 34); // type 0 (STREAMINFO), not last, length 34 -> ends at 42
        fb.putLong(18, (48000L << 44) | (48000L * 120));
        int picBytes = 850 * 1024;
        fb.putInt(42, 0x80000000 | (6 << 24) | picBytes); // last=1, type=6 (PICTURE)
        assertEquals(46L + picBytes, RemotePlaybackBuffer.headerAudioOffset(flac, 20L * 1024 * 1024));
    }

    @Test public void detectsFaststartMp4MoovBeforeMdat() {
        byte[] m4a = new byte[4096];
        ByteBuffer mb = ByteBuffer.wrap(m4a);
        mb.putInt(0, 24).putInt(4, 0x66747970); // ftyp (24B)
        int moovSize = 200 * 1024;
        mb.putInt(24, moovSize).putInt(28, 0x6d6f6f76); // moov (200 KiB)
        assertEquals(24L + moovSize, RemotePlaybackBuffer.headerAudioOffset(m4a, 12L * 1024 * 1024));
    }

    @Test public void m4aStreamsContinuousTwoMegabyteLeadWhileCompanionProbesTail() throws Exception {
        long size = 8L * 1024 * 1024;
        CountDownLatch prefix = new CountDownLatch(1);
        CountDownLatch audioReady = new CountDownLatch(1);
        CountDownLatch tail = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicLong leadLength = new AtomicLong();
        RemotePlaybackBuffer buffer = new RemotePlaybackBuffer(size, false, true,
                (offset, count, blockSize, cancelled, sink) -> {
                    if (offset == 0) {
                        leadLength.set(count);
                        byte[] b0 = new byte[blockSize];
                        // Non-faststart ftyp + mdat header
                        ByteBuffer.wrap(b0).putInt(0, 24).putInt(4, 0x66747970)
                                .putInt(24, (int) (size - 4096)).putInt(28, 0x6d646174);
                        sink.accept(0, b0);
                        ShadowSystemClock.advanceBy(Duration.ofMillis(30));
                        sink.accept(blockSize, new byte[blockSize]);
                        prefix.countDown();
                        for (int i = 2; i < 9; i++) {
                            ShadowSystemClock.advanceBy(Duration.ofMillis(30));
                            sink.accept((long) i * blockSize, new byte[blockSize]);
                        }
                        audioReady.countDown();
                        try { release.await(3, TimeUnit.SECONDS); }
                        catch (InterruptedException e) { throw new IOException(e); }
                    } else if (offset == size - 2L * blockSize && offset + count == size) {
                        sink.accept(offset, new byte[blockSize]);
                        sink.accept(offset + blockSize, new byte[blockSize]);
                        tail.countDown();
                    }
                });
        try {
            buffer.primeAudio("m4a", 240_000);
            assertTrue(prefix.await(2, TimeUnit.SECONDS));
            assertEquals("M4A lead stream must not truncate at 128 KiB",
                    RemotePlaybackBuffer.RUN_BYTES, leadLength.get());
            assertTrue("companion socket probes EOF tail in parallel", tail.await(2, TimeUnit.SECONDS));
            assertTrue(audioReady.await(2, TimeUnit.SECONDS));
            assertTrue("sufficient audio after the header and a cached tail unlock playback",
                    buffer.hasStartupCushion(40_000, 240_000));
        } finally {
            buffer.close();
            release.countDown();
        }
    }

    @Test public void transientDemuxerTailProbeDoesNotMoveCursorOrMarkReachedEnd() throws Exception {
        int blockSize = 64 * 1024;
        long size = 16L * 1024 * 1024;
        CountDownLatch hold = new CountDownLatch(1);
        RemotePlaybackBuffer buffer = new RemotePlaybackBuffer(size, false, true,
                (offset, count, bs, cancelled, sink) -> {
                    sink.accept(offset, new byte[bs]);
                    if (offset == 0 && count > bs) {
                        sink.accept(bs, new byte[bs]);
                        try { hold.await(2, TimeUnit.SECONDS); }
                        catch (InterruptedException e) { throw new IOException(e); }
                    }
                });
        try {
            byte[] scratch = new byte[blockSize];
            assertEquals(blockSize, buffer.read(0, scratch, 0, blockSize));
            // Simulate LibVLC seeking to the last 64 KiB for ID3v1/moov during open while only 128 KiB is buffered
            assertEquals(blockSize, buffer.read(size - blockSize, scratch, 0, blockSize));
            assertEquals("cursor stays at the audio head after EOF metadata probe",
                    blockSize, buffer.bufferedAheadBytes());
            assertFalse("EOF metadata probe must not mark track as ended", buffer.reachedEnd());
            assertFalse("EOF metadata probe must not falsely spare bandwidth for next track",
                    buffer.canSpareBandwidth(43_000));
        } finally {
            buffer.close();
            hold.countDown();
        }
    }

    @Test public void relayKeepsWaitingWhenFiveSecondsCannotCoverASustainedDeficit() throws Exception {
        long size = 10L * 1024 * 1024;
        // Simulate a 160 KB/s FLAC with a 320 KiB embedded cover on a slow 80 KB/s link:
        // At 156277 bytes/s 16 blocks including the cover fall short, 17 supply just over five seconds.
        CountDownLatch next = new CountDownLatch(1), complete = new CountDownLatch(1);
        CountDownLatch stage1 = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        CountDownLatch stage2 = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        RemotePlaybackBuffer buffer = new RemotePlaybackBuffer(size, false, true,
                (offset, count, bs, cancelled, sink) -> {
                    if (offset != 0) return;
                    byte[] b0 = new byte[bs];
                    ByteBuffer fb = ByteBuffer.wrap(b0);
                    fb.putInt(0, 0x664c6143).putInt(4, 34);
                    fb.putLong(18, (48000L << 44) | (48000L * 65)); // ~161 KB/s
                    fb.putInt(42, 0x80000000 | (6 << 24) | (320 * 1024)); // 320 KiB PICTURE
                    sink.accept(0, b0);
                    // Deliver 8 more blocks (total 9 * 64 KiB = 576 KiB -> only 256 KiB past cover) at 80 KB/s (800 ms/block)
                    for (int i = 1; i <= 8; i++) {
                        ShadowSystemClock.advanceBy(Duration.ofMillis(800));
                        sink.accept((long) i * bs, new byte[bs]);
                    }
                    stage1.countDown();
                    try { proceed.await(2, TimeUnit.SECONDS); }
                    catch (InterruptedException e) { throw new IOException(e); }
                    // Deliver 7 more blocks -> total 16 * 64 KiB = 1024 KiB (704 KiB past cover)
                    for (int i = 9; i <= 15; i++) {
                        ShadowSystemClock.advanceBy(Duration.ofMillis(800));
                        sink.accept((long) i * bs, new byte[bs]);
                    }
                    stage2.countDown();
                    try {
                        next.await(3, TimeUnit.SECONDS);
                        ShadowSystemClock.advanceBy(Duration.ofMillis(800));
                        sink.accept(16L * bs, new byte[bs]);
                        complete.countDown();
                        release.await(3, TimeUnit.SECONDS);
                    }
                    catch (InterruptedException e) { throw new IOException(e); }
                });
        try {
            buffer.primeAudio("flac", 65_000);
            assertTrue(stage1.await(2, TimeUnit.SECONDS));
            assertFalse("must not start when slow link would underrun before 5 seconds",
                    buffer.hasStartupCushion(160_000, 65_000));
            proceed.countDown();
            assertTrue(stage2.await(2, TimeUnit.SECONDS));
            assertFalse("do not count in-flight data even after a sustained stream",
                    buffer.hasStartupCushion(160_000, 65_000));
            next.countDown();
            assertTrue(complete.await(2, TimeUnit.SECONDS));
            assertFalse("the first five seconds cannot bridge a 65-second track at half rate",
                    buffer.hasStartupCushion(160_000, 65_000));
        } finally {
            buffer.close();
            proceed.countDown();
            next.countDown();
            release.countDown();
        }
    }

    @Test public void relayBurstDoesNotPredictSustainedThroughput() throws Exception {
        // A proxy flushes 512 KiB in 21 ms, then goes quiet. At 192 KB/s that's only 2.73 s of audio.
        CountDownLatch burst = new CountDownLatch(1), continueStream = new CountDownLatch(1);
        CountDownLatch sustained = new CountDownLatch(1), release = new CountDownLatch(1);
        RemotePlaybackBuffer buffer = new RemotePlaybackBuffer(192_000L * 60, false, true,
                (offset, count, bs, cancelled, sink) -> {
                    try {
                        if (offset == 0) {
                            for (int i = 0; i < 8; i++) {
                                ShadowSystemClock.advanceBy(Duration.ofMillis(3));
                                sink.accept((long) i * bs, new byte[bs]);
                            }
                            burst.countDown();
                            continueStream.await(3, TimeUnit.SECONDS);
                            for (int i = 8; i < 13; i++) {
                                ShadowSystemClock.advanceBy(Duration.ofMillis(70));
                                sink.accept((long) i * bs, new byte[bs]);
                            }
                            sustained.countDown();
                        }
                        release.await(3, TimeUnit.SECONDS);
                    } catch (InterruptedException e) { throw new IOException(e); }
                });
        try {
            buffer.primeAudio("wav", 60_000);
            assertTrue(burst.await(2, TimeUnit.SECONDS));
            assertFalse("a short burst cannot unlock early playback", buffer.hasStartupCushion(192_000, 60_000));
            continueStream.countDown();
            assertTrue(sustained.await(2, TimeUnit.SECONDS));
            assertFalse("a VPS transfer can stop after any burst; 13 blocks hold only 4.44 s", buffer.hasStartupCushion(192_000, 60_000));
            ShadowSystemClock.advanceBy(Duration.ofSeconds(2));
            assertFalse("remaining below the reserve stays blocked after a stall", buffer.hasStartupCushion(192_000, 60_000));
        } finally {
            buffer.close();
            continueStream.countDown();
            release.countDown();
        }
    }

    @Test public void distantResumeUsesAudioAfterFlacArtAndAcceptsShortRemainder() throws Exception {
        int header = 768 * 1024, rate = 128 * 1024;
        long size = header + 60L * rate;
        long expectedStart = header + 58L * rate; // 59 s plus one second of preroll
        CountDownLatch tail = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicLong actualStart = new AtomicLong(-1);
        RemotePlaybackBuffer buffer = new RemotePlaybackBuffer(size, false, true,
                (offset, count, bs, cancelled, sink) -> {
                    if (offset >= header) {
                        actualStart.compareAndSet(-1, offset);
                        if (offset != expectedStart) {
                            try { release.await(3, TimeUnit.SECONDS); }
                            catch (InterruptedException e) { throw new IOException(e); }
                            return;
                        }
                    }
                    for (long pos = offset; pos < offset + count; pos += bs) {
                        byte[] bytes = new byte[bs];
                        if (pos == 0) {
                            ByteBuffer.wrap(bytes).putInt(0, 0x664c6143).putInt(4, 34)
                                    .putLong(18, (48_000L << 44) | (48_000L * 60))
                                    .putInt(42, 0x86000000 | (header - 46));
                        }
                        if (!sink.accept(pos, bytes)) break;
                    }
                    if (offset >= header) tail.countDown();
                });
        try {
            buffer.primeAudio("flac", 0, 59_000, 160_000, 1f);
            assertTrue("must request the chapter instead of the intervening file", tail.await(2, TimeUnit.SECONDS));
            assertEquals(expectedStart, actualStart.get());
            assertEquals(header, buffer.bufferedFromZero());
            assertTrue("only one second remains", buffer.hasStartupCushion(160_000, 0));
        } finally {
            buffer.close();
            release.countDown();
        }
    }

    @Test public void pairedPhoneOnLanStillUsesDirectStartup() throws Exception {
        CountDownLatch ready = new CountDownLatch(1), release = new CountDownLatch(1);
        RemotePlaybackBuffer buffer = new RemotePlaybackBuffer(16_000_000, false, true, () -> false,
                (offset, count, bs, cancelled, sink) -> {
                    if (offset == 0) {
                        for (int i = 0; i < 4; i++) {
                            ShadowSystemClock.advanceBy(Duration.ofMillis(15));
                            sink.accept((long) i * bs, new byte[bs]);
                        }
                        ready.countDown();
                    }
                    try { release.await(3, TimeUnit.SECONDS); }
                    catch (InterruptedException e) { throw new IOException(e); }
                });
        try {
            buffer.primeAudio("wav", 100_000);
            assertTrue(ready.await(2, TimeUnit.SECONDS));
            assertTrue(buffer.hasStartupCushion(160_000, 100_000));
        } finally {
            buffer.close();
            release.countDown();
        }
    }

    @Test public void relayModeUsesFullTwoMegabyteChunksAndCapsConcurrency() throws Exception {
        long size = 16L * 1024 * 1024;
        List<Long> counts = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger concurrent = new AtomicInteger();
        AtomicInteger maxConcurrent = new AtomicInteger();
        CountDownLatch lead = new CountDownLatch(1), provideReserve = new CountDownLatch(1);
        CountDownLatch companion = new CountDownLatch(1), startedThree = new CountDownLatch(3);
        CountDownLatch release = new CountDownLatch(1);
        RemotePlaybackBuffer buffer = new RemotePlaybackBuffer(size, false, true,
                (offset, count, blockSize, cancelled, sink) -> {
                    counts.add(count);
                    int active = concurrent.incrementAndGet();
                    maxConcurrent.accumulateAndGet(active, Math::max);
                    startedThree.countDown();
                    try {
                        if (offset == 0) {
                            for (int i = 0; i < 10; i++) sink.accept((long) i * blockSize, new byte[blockSize]);
                            lead.countDown();
                            provideReserve.await(3, TimeUnit.SECONDS);
                            for (int i = 10; i < 19; i++) sink.accept((long) i * blockSize, new byte[blockSize]);
                        } else {
                            companion.countDown();
                        }
                        release.await(3, TimeUnit.SECONDS);
                    }
                    catch (InterruptedException e) { throw new IOException(e); }
                    finally { concurrent.decrementAndGet(); }
                });
        try {
            buffer.primeAudio("wav", 120_000);
            assertTrue(lead.await(2, TimeUnit.SECONDS));
            buffer.playing(120_000);
            assertFalse("Playing alone must not open distant ranges", companion.await(200, TimeUnit.MILLISECONDS));
            provideReserve.countDown();
            assertTrue(startedThree.await(2, TimeUnit.SECONDS));
            assertEquals("VPS relay caps parallel streams to 3", 3, maxConcurrent.get());
            for (long c : counts) {
                assertEquals("VPS relay uses 2 MiB runs instead of 256 KiB slices",
                        (long) RemotePlaybackBuffer.RUN_BYTES, c);
            }
        } finally {
            buffer.close();
            provideReserve.countDown();
            release.countDown();
        }
    }

    @Test public void relayFlacNeedsRealFramesAndAdjacentRunBeforeLeadFinishes() throws Exception {
        final int block = 65536;
        final int run = RemotePlaybackBuffer.RUN_BYTES;
        CountDownLatch prefix = new CountDownLatch(1), half = new CountDownLatch(1), allow = new CountDownLatch(1);
        CountDownLatch neighbor = new CountDownLatch(1), finish = new CountDownLatch(1), loaded = new CountDownLatch(1);
        RemotePlaybackBuffer buffer = new RemotePlaybackBuffer(7_458_314L, false, true,
                (offset, count, bs, cancelled, sink) -> {
                    try {
                        if (offset == 0) {
                            for (int i = 0; i < 32; i++) {
                                byte[] b = new byte[block];
                                if (i == 0) {
                                    ByteBuffer h = ByteBuffer.wrap(b);
                                    h.putInt(0,0x664c6143).putInt(4,0x80000022);
                                    h.putShort(8,(short)1024).putShort(10,(short)1024);
                                    h.putInt(15,4632 << 8);
                                    h.putLong(18,(96000L << 44) | (1L << 41) | (23L << 36) | (36L * 96000));
                                }
                                ShadowSystemClock.advanceBy(Duration.ofMillis(55));
                                sink.accept((long)i*block,b);
                                if (i == 8) { prefix.countDown(); allow.await(4,TimeUnit.SECONDS); }
                                if (i == 15) { half.countDown(); finish.await(4,TimeUnit.SECONDS); }
                            }
                            loaded.countDown();
                        } else if (offset == run) {
                            sink.accept(offset,new byte[block]);
                            sink.accept(offset+block,new byte[block]);
                            neighbor.countDown();
                        }
                        finish.await(4,TimeUnit.SECONDS);
                    } catch (InterruptedException ex) { throw new IOException(ex); }
                });
        try {
            buffer.primeAudio("flac",36_000,0,160_000,1f);
            assertTrue(prefix.await(2,TimeUnit.SECONDS));
            assertFalse("a 576 KiB burst is not five seconds of the dense opening",buffer.hasStartupCushion(160_000,36_000));
            allow.countDown();
            assertTrue(half.await(2,TimeUnit.SECONDS));
            assertTrue("the adjacent request must overlap the first range",neighbor.await(2,TimeUnit.SECONDS));
            assertFalse("do not count the cached islands past a hole",buffer.hasStartupCushion(160_000,36_000));
            finish.countDown();
            assertTrue(loaded.await(2,TimeUnit.SECONDS));
            assertTrue(buffer.hasStartupCushion(160_000,36_000));
        } finally {buffer.close();allow.countDown();finish.countDown();}
    }

    @Test public void relayHighRateOverlapsNextRangeWithoutSpendingItsBytes() throws Exception {
        int run = RemotePlaybackBuffer.RUN_BYTES;
        CountDownLatch quarter = new CountDownLatch(1), companion = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        RemotePlaybackBuffer buffer = new RemotePlaybackBuffer(1152000L * 80, false, true,
                (offset, count, bs, cancelled, sink) -> {
                    try {
                        if (offset == 0) {
                            for (int i = 0; i < run / bs / 4; i++) {
                                ShadowSystemClock.advanceBy(Duration.ofMillis(35));
                                sink.accept((long) i * bs, new byte[bs]);
                            }
                            quarter.countDown();
                        } else if (offset == run) {
                            sink.accept(offset, new byte[bs]);
                            companion.countDown();
                        }
                        finish.await(4, TimeUnit.SECONDS);
                    } catch (InterruptedException e) { throw new IOException(e); }
                });
        try {
            buffer.primeAudio("wav", 80_000, 0, 1152000, 1f);
            assertTrue(quarter.await(2, TimeUnit.SECONDS));
            assertTrue("high bitrate needs a longer overlap on a slow RTT", companion.await(2, TimeUnit.SECONDS));
            assertEquals(run / 4L, buffer.bufferedFromZero());
            assertFalse(buffer.hasStartupCushion(1152000, 80_000));
        } finally {
            buffer.close();
            finish.countDown();
        }
    }

    @Test public void reserveCoversTheDeficitOverTheRemainingTrack() {
        long track = 24L * 176400;
        long floor = 5L * 176400;
        long held = RemotePlaybackBuffer.reserveForSupply(track, floor, 176400, 100000);
        assertTrue(held >= track - 19L * 80000);
        assertTrue(held < track);
        assertEquals(floor, RemotePlaybackBuffer.reserveForSupply(track, floor, 176400, 3_650_000));
        assertEquals(98000, RemotePlaybackBuffer.reserveForSupply(98000, floor, 176400, 12500));
        assertTrue(held < RemotePlaybackBuffer.reserveForSupply(track, floor, 176400, 12500));
    }

    @Test public void sustainedLowRateDoesNotExpireOrLaunchDistantRunsBeforeStartup() throws Exception {
        int block = 65536;
        long bytes = 24L * 176400;
        CountDownLatch first = new CountDownLatch(1), step = new CountDownLatch(1);
        CountDownLatch second = new CountDownLatch(1), end = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger scopes = new java.util.concurrent.atomic.AtomicInteger();
        RemotePlaybackBuffer buffer = new RemotePlaybackBuffer(bytes, false, true,
                (offset,count,bs,cancel,sink) -> {
                    scopes.incrementAndGet();
                    try {
                        for (long i = offset; i < offset + count; i += bs) {
                            ShadowSystemClock.advanceBy(Duration.ofMillis(655));
                            sink.accept(i, new byte[(int) Math.min(bs,bytes-i)]);
                            if (i == 23L * block) {
                                first.countDown();
                                step.await(4,TimeUnit.SECONDS);
                            }
                            if (i == 45L * block) {
                                second.countDown();
                                end.await(4,TimeUnit.SECONDS);
                            }
                        }
                    } catch (InterruptedException e) { throw new IOException(e); }
                });
        try {
            buffer.primeAudio("wav",24000,0,176400,1f);
            assertTrue(first.await(2,TimeUnit.SECONDS));
            assertFalse(buffer.hasStartupCushion(176400,24000));
            long advanced = buffer.lastStartupAdvance();
            assertEquals(1,scopes.get());
            ShadowSystemClock.advanceBy(Duration.ofMillis(700));
            assertFalse(buffer.hasStartupCushion(176400,24000));
            assertEquals("polling alone cannot hide a stall",advanced,buffer.lastStartupAdvance());
            step.countDown();
            assertTrue(second.await(2,TimeUnit.SECONDS));
            assertTrue(buffer.hasStartupCushion(176400,24000));
            assertTrue(buffer.lastStartupAdvance() > advanced);
            buffer.setPlaybackSpeed(2);
            assertFalse(buffer.hasStartupCushion(176400,24000));
        } finally {
            buffer.close();
            step.countDown();
            end.countDown();
        }
    }

    @Test public void sustainableNarrowMp3MustAlsoCoverDescriptorReadAhead() throws Exception {
        CountDownLatch first = new CountDownLatch(1), next = new CountDownLatch(1);
        CountDownLatch second = new CountDownLatch(1), finish = new CountDownLatch(1);
        RemotePlaybackBuffer buffer = new RemotePlaybackBuffer(560780L, false, true,
                (offset,count,bs,cancel,sink) -> {
                    try {
                        if (offset != 0) return;
                        for(int i=0;i<6;i++) {
                            ShadowSystemClock.advanceBy(Duration.ofMillis(5250));
                            byte[] data = new byte[bs];
                            if (i == 0) ByteBuffer.wrap(data).putInt(0xfffb5000); // MPEG-1 layer III, 64 kbps
                            sink.accept((long)i*bs, data);
                            if(i==2) { first.countDown(); next.await(4,TimeUnit.SECONDS); }
                        }
                        second.countDown();
                        finish.await(4,TimeUnit.SECONDS);
                    } catch (InterruptedException e) { throw new IOException(e); }
                });
        try {
            buffer.primeAudio("mp3",70000,0,8000,1f);
            assertTrue(first.await(2,TimeUnit.SECONDS));
            assertFalse("196608 bytes ran out ahead of the audio clock", buffer.hasStartupCushion(8000,70000));
            next.countDown();
            assertTrue(second.await(2,TimeUnit.SECONDS));
            assertTrue(buffer.hasStartupCushion(8000,70000));
        } finally {
            buffer.close();
            next.countDown();
            finish.countDown();
        }
    }
}
