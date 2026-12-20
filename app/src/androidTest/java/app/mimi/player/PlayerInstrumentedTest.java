package app.mimi.player;

import android.content.Context;
import android.os.Bundle;
import androidx.core.content.FileProvider;
import androidx.media3.common.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.File;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class PlayerInstrumentedTest {
    Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
    VlcAudioPlayer player; File source;
    void main(Runnable action){InstrumentationRegistry.getInstrumentation().runOnMainSync(action);}
    void until(String message,BooleanSupplier condition,long timeout) throws Exception {
        long deadline=System.currentTimeMillis()+timeout;
        while(System.currentTimeMillis()<deadline){boolean[] ok={false};main(()->ok[0]=condition.getAsBoolean());if(ok[0])return;Thread.sleep(50);}
        main(()->assertTrue(message+" state="+player.getPlaybackState()+" position="+player.getCurrentPosition()+" error="+player.getPlayerError(),condition.getAsBoolean()));
    }
    MediaItem item(String id,long start,long end){
        Bundle extra=new Bundle();extra.putLong("durationMs",end-start);
        return new MediaItem.Builder().setMediaId(id).setUri(FileProvider.getUriForFile(context,context.getPackageName()+".files",source))
            .setMediaMetadata(new MediaMetadata.Builder().setTitle(id).setExtras(extra).build())
            .setClippingConfiguration(new MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start).setEndPositionMs(end).build()).build();
    }
    @Before public void setup() throws Exception {source=new CodecInstrumentedTest().sample();main(()->player=new VlcAudioPlayer(context,true));}
    @After public void close(){if(player!=null)main(()->player.release());}
    @Test public void pausedPreparationAndSeekingNeverStartsPlayback() throws Exception {
        main(()->{player.setMediaItem(item("paused",0,3000));player.prepare();player.seekTo(1300);});
        Thread.sleep(400);
        main(()->{assertFalse(player.isPlaying());assertFalse(player.getPlayWhenReady());assertEquals(1300,player.getCurrentPosition());assertEquals(3000,player.getDuration());player.play();});
        until("resume from paused seek",()->player.isPlaying()&&player.getCurrentPosition()>=1400,6000);
        main(()->{player.pause();player.seekTo(500);});Thread.sleep(300);
        main(()->{assertFalse(player.isPlaying());assertTrue(Math.abs(player.getCurrentPosition()-500)<150);player.setPlaybackSpeed(1.5f);assertEquals(1.5f,player.getPlaybackParameters().speed,.01f);});
    }
    @Test public void cueRangesAdvanceAndRepeatWithRelativePosition() throws Exception {
        main(()->{player.setMediaItems(Arrays.asList(item("a",0,850),item("b",1000,2300)),0,0);player.prepare();player.play();});
        until("automatic next clip",()->player.getCurrentMediaItemIndex()==1&&player.getCurrentPosition()>100,8000);
        main(()->{assertEquals("b",player.getCurrentMediaItem().mediaId);assertEquals(1300,player.getDuration());player.setRepeatMode(Player.REPEAT_MODE_ONE);player.seekTo(1100);});
        until("repeat same clip",()->player.getCurrentMediaItemIndex()==1&&player.getCurrentPosition()<600,6000);
        main(()->{player.setRepeatMode(Player.REPEAT_MODE_OFF);player.seekTo(1150);});
        until("queue ends",()->player.getPlaybackState()==Player.STATE_ENDED&&!player.getPlayWhenReady(),6000);
        main(()->{player.seekTo(0,300);player.play();});
        until("seek back after end",()->player.getCurrentMediaItemIndex()==0&&player.isPlaying(),5000);
    }
    @Test public void dsdPreparationIsLazyAndAutomaticallyUsesCompatibleAudio() throws Exception {
        File dsd=new File(context.getFilesDir(),"qa-unusual/sample.dsf");org.junit.Assume.assumeTrue(dsd.exists());Bundle extra=new Bundle();extra.putLong("durationMs",2000);extra.putBoolean("convertBeforePlayback",true);extra.putString("audioIdentity","lazy-dsd-"+UUID.randomUUID());
        MediaItem media=new MediaItem.Builder().setMediaId("dsd-fixture").setUri(android.net.Uri.fromFile(dsd)).setMediaMetadata(new MediaMetadata.Builder().setExtras(extra).build()).build();
        main(()->{player.setMediaItem(media);player.prepare();assertFalse(player.preparingAudio());assertFalse(player.isPlaying());player.play();player.seekTo(500);});
        until("DSD compatibility preparation finishes and seeks",()->player.isPlaying()&&!player.preparingAudio()&&player.getCurrentPosition()>=500,10000);
        main(()->assertEquals("flac",MediaFormats.extension(player.getCurrentMediaItem().localConfiguration.uri.getPath())));
    }
}
