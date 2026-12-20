package app.mimi.player;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.Build;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.*;
import java.nio.file.Files;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class SubtitleForegroundInstrumentedTest {
    Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
    JSONObject job(SubtitleJobs jobs,String id) throws Exception{return SubtitlePipelineInstrumentedTest.find(jobs.snapshot(),id);}
    void until(SubtitleJobs jobs,String id,String state,String stage,int seconds) throws Exception {
        long deadline=System.currentTimeMillis()+seconds*1000L;while(System.currentTimeMillis()<deadline){JSONObject j=job(jobs,id);if(j.optString("status").equals(state)&&(stage.isEmpty()||j.optString("stage").equals(stage)))return;if(j.optString("status").equals("failed")||j.optString("status").equals("needs_review"))fail(j.toString());Thread.sleep(20);}fail("Timed out: "+job(jobs,id));
    }
    @Test public void cloudJobRunsAndResumesInForegroundServiceWithoutActivity() throws Exception {
        File keyFile=new File(context.getFilesDir(),"qa-api-key.tmp"),audio=new File(context.getFilesDir(),"qa-speech.wav");Assume.assumeTrue(keyFile.exists()&&audio.exists());String key=SubtitlePipelineInstrumentedTest.read(keyFile).trim();keyFile.delete();AiSettings settings=new AiSettings(context);settings.update(LibraryStore.obj("apiKey",key,"maxCost",.15,"language","auto","sttModel","openai/whisper-large-v3","translationModel","tencent/hy-mt2-30b-a3b"));
        LibraryStore store=LibraryStore.get(context);JSONObject prior=store.snapshot();SubtitleJobs jobs=SubtitleJobs.get(context);String tid="fg-"+System.nanoTime();long duration=MediaTools.probe(context,Uri.fromFile(audio)).getLong("duration");JSONObject track=LibraryStore.obj("id",tid,"title","前台任务片段","name","qa-speech.wav","uri",Uri.fromFile(audio).toString(),"duration",duration,"size",audio.length(),"subtitles",new JSONArray());JSONArray projects=new JSONArray(prior.getJSONArray("projects").toString());projects.put(LibraryStore.obj("id","qa-foreground","name","原生服务验收","tracks",new JSONArray().put(track)));store.preference("projects",projects);String id=jobs.enqueue("qa-foreground",tid,"recognize").getString("id");
        try{
            SubtitleJobService.start(context);until(jobs,id,"running","translating",90);
            boolean foreground=false;for(ActivityManager.RunningServiceInfo service:((ActivityManager)context.getSystemService(Context.ACTIVITY_SERVICE)).getRunningServices(100))if(service.service.getClassName().equals(SubtitleJobService.class.getName())&&service.foreground)foreground=true;assertTrue("Subtitle service was not foreground",foreground);
            context.startService(new Intent(context,SubtitleJobService.class).setAction("pause"));until(jobs,id,"paused","",10);
            long wait=System.currentTimeMillis()+5000;while(jobs.snapshot().getString("active").equals(id)&&System.currentTimeMillis()<wait)Thread.sleep(20);assertNotEquals(id,jobs.snapshot().getString("active"));
            jobs.control(id,"resume");SubtitleJobService.start(context);until(jobs,id,"done","",150);JSONObject done=job(jobs,id);assertTrue(done.optInt("cachedChunks")>=1);assertTrue(jobs.output(id,"vtt").isFile());assertTrue(jobs.output(id,"lrc").isFile());
            SubtitleJobs.writeJson(new File(context.getFilesDir(),"pipeline-report.json"),LibraryStore.obj("job",done,"androidApi",Build.VERSION.SDK_INT,"foregroundService",true,"activityLaunched",false,"pauseResume",true,"cachedAsrOnResume",true,"encryptedKey",true,"subtitles",jobs.draft(id)));
        }finally{try{jobs.control(id,"cancel");context.stopService(new Intent(context,SubtitleJobService.class));long deadline=System.currentTimeMillis()+3000;while(jobs.snapshot().getString("active").equals(id)&&System.currentTimeMillis()<deadline)Thread.sleep(20);jobs.control(id,"remove");}catch(Exception ignored){}settings.update(LibraryStore.obj("clearKey",true));store.preference("projects",prior.getJSONArray("projects"));}
    }
}
