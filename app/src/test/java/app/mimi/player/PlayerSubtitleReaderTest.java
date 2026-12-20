package app.mimi.player;

import org.junit.After;
import org.junit.Test;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import static org.junit.Assert.*;

public class PlayerSubtitleReaderTest {
    private final BlockingQueue<Runnable> ui = new LinkedBlockingQueue<>();
    private final PlayerSubtitleReader<String> reader = new PlayerSubtitleReader<>(ui::add);
    private final List<String> replies = new ArrayList<>();
    private final CountDownLatch release = new CountDownLatch(1);

    @After public void closeReader() {
        release.countDown();
        reader.close();
    }

    private BiConsumer<String, Exception> reply(String name) {
        return (text, error) -> {
            if (error != null) {
                assertTrue(error instanceof CancellationException);
                assertNull(text);
            }
            replies.add(name + "=" + (error == null ? text : "cancelled"));
        };
    }

    private void blockProvider(String name) throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        reader.read(() -> {
            started.countDown();
            for (;;) {
                try {
                    release.await();
                    return name;
                } catch (InterruptedException ignored) {
                    // A document provider may finish a blocking read even after cancellation.
                }
            }
        }, reply(name));
        assertTrue(started.await(5, TimeUnit.SECONDS));
    }

    private Runnable nextResult() throws Exception {
        Runnable ready = ui.poll(5, TimeUnit.SECONDS);
        assertNotNull("missing UI delivery", ready);
        return ready;
    }

    @Test public void latestReadFinishesWhileOldProviderIsBlocked() throws Exception {
        blockProvider("A");
        reader.read(() -> "B", reply("B"));
        Runnable lateB = nextResult();
        reader.read(() -> "C", reply("C"));
        nextResult().run();
        lateB.run();
        release.countDown();
        nextResult().run();
        assertEquals(Arrays.asList("A=cancelled", "B=cancelled", "C=C"), replies);
    }

    @Test public void skipsSupersededQueuedReadsAndSettlesEveryRequest() throws Exception {
        blockProvider("A");
        blockProvider("B");
        AtomicInteger staleReads = new AtomicInteger();
        reader.read(() -> { staleReads.incrementAndGet(); return "C"; }, reply("C"));
        reader.read(() -> "D", reply("D"));
        release.countDown();
        for (int i = 0; i < 3; i++) nextResult().run();
        assertEquals(0, staleReads.get());
        assertEquals(Arrays.asList("A=cancelled", "B=cancelled", "C=cancelled", "D=D"), replies);
    }

    @Test public void scopeChangeAndCloseDiscardContentAwaitingUiDelivery() throws Exception {
        reader.read(() -> "private subtitle", reply("private"));
        Runnable latePrivate = nextResult();
        reader.cancel();
        reader.read(() -> "public subtitle", reply("public"));
        Runnable latePublic = nextResult();
        reader.close();
        latePrivate.run();
        latePublic.run();
        reader.read(() -> "closed", reply("closed"));
        assertEquals(Arrays.asList("private=cancelled", "public=cancelled", "closed=cancelled"), replies);
    }

    @Test public void forwardsCurrentReadError() throws Exception {
        IOException unavailable = new IOException("offline");
        reader.read(() -> { throw unavailable; }, (value, error) -> {
            assertNull(value);
            assertSame(unavailable, error);
            replies.add("error");
        });
        nextResult().run();
        assertEquals(Arrays.asList("error"), replies);
    }
}
