package app.mimi.player;

import android.content.Context;
import android.net.Uri;
import android.os.CancellationSignal;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.videolan.libvlc.*;
import org.videolan.libvlc.interfaces.IMedia;
import java.io.*;
import java.util.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class RareCodecInstrumentedTest {
    Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
    @Test public void apeAndDsfDecodeAndSeek() throws Exception {
        File directory=new File(context.getFilesDir(),"qa-unusual");Assume.assumeTrue(new File(directory,"sample.ape").isFile()&&new File(directory,"sample.dsf").isFile());JSONArray report=new JSONArray();
        LibVLC[] lib={null};MediaPlayer[] player={null};
        try{InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{lib[0]=new LibVLC(context,new ArrayList<>(Arrays.asList("--no-video","--aout=dummy")));player[0]=new MediaPlayer(lib[0]);});
            for(String name:Arrays.asList("sample.ape","sample.dsf","sample.tak")){File input=new File(directory,name);if(!input.exists())continue;JSONObject info=MediaTools.probe(context,Uri.fromFile(input));File pcm=new File(context.getCacheDir(),"rare-chunk.wav");MediaTools.audioChunk(context,Uri.fromFile(input),300,900,pcm,new CancellationSignal(),null);assertTrue(MediaTools.pcmRms(pcm)>.00001);
                boolean compatible=CompatibleAudio.required(info.optString("codec"));File playable=compatible?CompatibleAudio.prepare(context,Uri.fromFile(input),input.getPath()+"#"+input.length(),new CancellationSignal(),null):input;
                boolean[] error={false};long[] decoded={0},position={0};
                InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{player[0].stop();player[0].setEventListener(e->{if(e.type==MediaPlayer.Event.EncounteredError)error[0]=true;});Media media=new Media(lib[0],Uri.fromFile(playable));media.addOption(":no-video");player[0].setMedia(media);media.release();player[0].play();});
                long deadline=System.currentTimeMillis()+6000;while(System.currentTimeMillis()<deadline&&!error[0]){Thread.sleep(50);InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{IMedia media=player[0].getMedia();if(media!=null){IMedia.Stats stats=media.getStats();if(stats!=null)decoded[0]=stats.decodedAudio;media.release();}});if(decoded[0]>0)break;}
                assertFalse(name+" VLC error",error[0]);assertTrue(name+" no decoded audio",decoded[0]>0);
                InstrumentationRegistry.getInstrumentation().runOnMainSync(()->player[0].setTime(1000,true));Thread.sleep(250);InstrumentationRegistry.getInstrumentation().runOnMainSync(()->position[0]=player[0].getTime());assertTrue(name+" seek",position[0]>=900);
                report.put(LibraryStore.obj("name",name,"info",info,"pcm",true,"compatibilityCopy",compatible,"vlcDecodedAudio",decoded[0],"seekMs",position[0]));
            }
        }finally{InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{if(player[0]!=null){player[0].stop();player[0].release();}if(lib[0]!=null)lib[0].release();});}
        SubtitleJobs.writeJson(new File(context.getFilesDir(),"rare-codecs-report.json"),LibraryStore.obj("formats",report));
    }
}
