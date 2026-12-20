package app.mimi.player;

import android.content.*;
import android.net.Uri;
import androidx.media3.common.*;
import androidx.media3.session.*;
import androidx.core.content.FileProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.common.util.concurrent.ListenableFuture;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class SessionInstrumentedTest {
    Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
    void main(Runnable r){InstrumentationRegistry.getInstrumentation().runOnMainSync(r);}
    void until(String message,BooleanSupplier condition) throws Exception {for(int i=0;i<160;i++){boolean[] okay={false};main(()->okay[0]=condition.getAsBoolean());if(okay[0])return;Thread.sleep(50);}main(()->assertTrue(message,condition.getAsBoolean()));}
    @Test public void mediaSessionControlsAndHeadphoneRemoval() throws Exception {
        LibraryStore store=LibraryStore.get(context);JSONObject prior=store.snapshot();File file=new CodecInstrumentedTest().sample();String uri=FileProvider.getUriForFile(context,context.getPackageName()+".files",file).toString();JSONArray tracks=new JSONArray();
        tracks.put(LibraryStore.obj("id","first","title","First","uri",uri,"duration",1100,"clipStart",0,"clipEnd",1100,"subtitles",new JSONArray()));
        tracks.put(LibraryStore.obj("id","second","title","Second","uri",uri,"duration",1800,"clipStart",1100,"clipEnd",2900,"subtitles",new JSONArray()));
        JSONArray projects=new JSONArray(prior.getJSONArray("projects").toString());projects.put(LibraryStore.obj("id","session-fixture","kind","ost","name","Session fixture","tracks",tracks));store.preference("projects",projects);
        MediaController[] controller={null};ListenableFuture<MediaController>[] future=new ListenableFuture[1];
        try{
            main(()->future[0]=new MediaController.Builder(context,new SessionToken(context,new ComponentName(context,PlaybackService.class))).buildAsync());controller[0]=future[0].get(15,TimeUnit.SECONDS);
            main(()->{try{PlaybackService.instance.load("session-fixture","first",200,false);}catch(Exception e){throw new RuntimeException(e);}});
            until("queue metadata reached controller",()->controller[0].getMediaItemCount()==2&&controller[0].getCurrentMediaItem()!=null&&controller[0].getCurrentMediaItem().mediaId.equals("session-fixture:first"));
            main(()->{assertFalse(controller[0].getPlayWhenReady());assertEquals(1100,controller[0].getDuration());controller[0].seekTo(600);});until("remote seek",()->Math.abs(controller[0].getCurrentPosition()-600)<150);
            main(()->controller[0].seekToNextMediaItem());until("remote next",()->controller[0].getCurrentMediaItemIndex()==1);main(()->{assertEquals("Second",controller[0].getMediaMetadata().title.toString());controller[0].play();});
            until("session starts playback",()->controller[0].isPlaying());main(()->((VlcAudioPlayer)PlaybackService.instance.player).audioBecameNoisy());until("unplug handler pauses",()->!controller[0].getPlayWhenReady());
            SubtitleJobs.writeJson(new File(context.getFilesDir(),"session-report.json"),LibraryStore.obj("mediaSession",true,"remoteSeek",true,"remoteNext",true,"metadata",true,"headphoneUnplugHandler",true,"physicalHeadsetTest",false));
        }finally{main(()->{if(controller[0]!=null){controller[0].pause();controller[0].release();}if(PlaybackService.instance!=null){PlaybackService.instance.player.stop();PlaybackService.instance.player.clearMediaItems();}});store.preference("projects",prior.getJSONArray("projects"));store.preference("last",prior.opt("last"));}
    }
}
