package app.mimi.player;

import android.os.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class NetworkFailureInstrumentedTest {
    static class Connection extends HttpURLConnection {
        final int code;final String payload;boolean timeout,blocking;volatile boolean disconnected;final CountDownLatch entered=new CountDownLatch(1);
        Connection(int code,String payload) throws Exception {super(new URL("https://openrouter.ai/api/v1/test"));this.code=code;this.payload=payload;}
        public void connect(){}public boolean usingProxy(){return false;}public void disconnect(){disconnected=true;}
        public OutputStream getOutputStream(){return new ByteArrayOutputStream();}
        public int getResponseCode() throws IOException {entered.countDown();if(timeout)throw new SocketTimeoutException();while(blocking&&!disconnected)try{Thread.sleep(10);}catch(InterruptedException e){throw new IOException(e);}if(disconnected)throw new IOException("Disconnected");return code;}
        public InputStream getInputStream(){return new ByteArrayInputStream(payload.getBytes(StandardCharsets.UTF_8));}public InputStream getErrorStream(){return getInputStream();}
    }
    static String success() throws Exception {return new JSONObject().put("choices",new JSONArray().put(new JSONObject().put("finish_reason","stop").put("message",new JSONObject().put("content","{\"lines\":[{\"id\":1,\"text\":\"晚上好\"}]}")))).put("usage",new JSONObject().put("cost",.0001)).toString();}
    static List<SubtitleCodec.Cue> input(){return Arrays.asList(new SubtitleCodec.Cue(0,1,"Good evening"));}
    @Test public void rateLimitRetriesAreBoundedAndChargeOnlyReportedUsage() throws Exception {
        AtomicInteger calls=new AtomicInteger();double[] fee={0};String okay=success();OpenRouterClient client=new OpenRouterClient("test-key",new CancellationSignal(),n->fee[0]+=n,endpoint->{try{return new Connection(calls.incrementAndGet()<3?429:200,calls.get()<3?"{\"error\":{\"message\":\"rate limit\"}}":okay);}catch(Exception e){throw new IOException(e);}});
        assertEquals("晚上好",client.translate(input(),"test/model","","").get(0).text);assertEquals(3,calls.get());assertEquals(.0001,fee[0],0);
    }
    @Test public void invalidKeyDoesNotRetry() throws Exception {
        AtomicInteger calls=new AtomicInteger();OpenRouterClient client=new OpenRouterClient("test-key",new CancellationSignal(),null,endpoint->{calls.incrementAndGet();try{return new Connection(401,"{\"error\":{}}");}catch(Exception e){throw new IOException(e);}});
        try{client.translate(input(),"test/model","","");fail("must fail");}catch(OpenRouterClient.ApiException e){assertFalse(e.retryable);assertTrue(e.getMessage().contains("API Key"));}assertEquals(1,calls.get());
    }
    @Test public void timeoutStopsAfterThreeAttempts() throws Exception {
        AtomicInteger calls=new AtomicInteger();OpenRouterClient client=new OpenRouterClient("test-key",new CancellationSignal(),null,endpoint->{calls.incrementAndGet();try{Connection c=new Connection(200,"");c.timeout=true;return c;}catch(Exception e){throw new IOException(e);}});
        try{client.translate(input(),"test/model","","");fail("must fail");}catch(OpenRouterClient.ApiException e){assertTrue(e.retryable);assertTrue(e.getMessage().contains("超时"));}assertEquals(3,calls.get());
    }
    @Test public void cancellationDisconnectsPendingRequest() throws Exception {
        CancellationSignal cancel=new CancellationSignal();Connection connection=new Connection(200,success());connection.blocking=true;AtomicReference<Throwable> failure=new AtomicReference<>();OpenRouterClient client=new OpenRouterClient("test-key",cancel,null,endpoint->connection);
        Thread worker=new Thread(()->{try{client.translate(input(),"test/model","","");}catch(Throwable e){failure.set(e);}});worker.start();assertTrue(connection.entered.await(2,TimeUnit.SECONDS));cancel.cancel();worker.join(1500);assertFalse(worker.isAlive());assertTrue(failure.get() instanceof OperationCanceledException);assertTrue(connection.disconnected);
    }
    @Test public void explicitRefusalNeverBecomesSubtitleText() throws Exception {
        String response=new JSONObject().put("choices",new JSONArray().put(new JSONObject().put("finish_reason","content_filter").put("message",new JSONObject().put("refusal","not processed")))).toString();OpenRouterClient client=new OpenRouterClient("test-key",new CancellationSignal(),null,endpoint->{try{return new Connection(200,response);}catch(Exception e){throw new IOException(e);}});
        try{client.translate(input(),"test/model","","");fail("must fail");}catch(OpenRouterClient.ApiException e){assertTrue(e.review);assertTrue(e.refusal);}
    }
}
