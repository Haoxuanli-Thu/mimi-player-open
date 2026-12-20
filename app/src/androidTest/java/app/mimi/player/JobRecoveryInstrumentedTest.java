package app.mimi.player;

import android.content.Context;
import android.util.AtomicFile;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class JobRecoveryInstrumentedTest {
    @Test public void interruptedAndQueuedJobsRecoverPausedWithoutNetwork() throws Exception {
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();File file=new File(context.getFilesDir(),"subtitle-jobs.json");byte[] previous=file.isFile()?Files.readAllBytes(file.toPath()):null;
        try{
            JSONArray fixtures=new JSONArray().put(new JSONObject().put("id","interrupted").put("status","running").put("stage","translating").put("completed",2).put("total",5).put("cost",.002))
                .put(new JSONObject().put("id","waiting").put("status","queued")).put(new JSONObject().put("id","finished").put("status","done"));
            SubtitleJobs.writeText(file,fixtures.toString());java.lang.reflect.Constructor<SubtitleJobs> constructor=SubtitleJobs.class.getDeclaredConstructor(Context.class);constructor.setAccessible(true);SubtitleJobs recovered=constructor.newInstance(context);
            JSONArray jobs=recovered.snapshot().getJSONArray("jobs");assertEquals("paused",jobs.getJSONObject(0).getString("status"));assertEquals("paused",jobs.getJSONObject(1).getString("status"));assertEquals("done",jobs.getJSONObject(2).getString("status"));assertEquals(2,jobs.getJSONObject(0).getInt("completed"));assertEquals(.002,jobs.getJSONObject(0).getDouble("cost"),0);assertEquals("",recovered.snapshot().getString("active"));
            recovered.runQueue();assertEquals("paused",recovered.snapshot().getJSONArray("jobs").getJSONObject(0).getString("status"));
            SubtitleJobs.writeJson(new File(context.getFilesDir(),"job-recovery-report.json"),LibraryStore.obj("processRestartPaused",true,"completedCheckpointRetained",true,"costRetained",true,"noAutomaticApiCall",true));
        }finally{if(previous==null)new AtomicFile(file).delete();else SubtitleJobs.writeText(file,new String(previous,StandardCharsets.UTF_8));}
    }
}
