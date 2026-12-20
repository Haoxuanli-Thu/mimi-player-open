package app.mimi.player;

import android.content.Context;
import android.net.Uri;
import android.os.*;
import androidx.media3.common.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.*;
import java.util.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class PerformanceInstrumentedTest {
    Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
    void main(Runnable task){InstrumentationRegistry.getInstrumentation().runOnMainSync(task);}
    @Test public void engineAndLargeQueueLatency() throws Exception {
        File wav=new File(context.getCacheDir(),"perf-stereo.wav");
        try(DataOutputStream out=new DataOutputStream(new FileOutputStream(wav))){int count=48000*3;out.writeBytes("RIFF");out.writeInt(Integer.reverseBytes(36+count*4));out.writeBytes("WAVEfmt ");out.writeInt(Integer.reverseBytes(16));out.writeShort(Short.reverseBytes((short)1));out.writeShort(Short.reverseBytes((short)2));out.writeInt(Integer.reverseBytes(48000));out.writeInt(Integer.reverseBytes(192000));out.writeShort(Short.reverseBytes((short)4));out.writeShort(Short.reverseBytes((short)16));out.writeBytes("data");out.writeInt(Integer.reverseBytes(count*4));for(int i=0;i<count;i++){short sample=(short)(Math.sin(i*2*Math.PI*440/48000)*8000);out.writeShort(Short.reverseBytes(sample));out.writeShort(Short.reverseBytes(sample));}}
        VlcAudioPlayer[] player={null};long[] init={0};JSONObject report=new JSONObject();
        try{
            main(()->{long start=System.nanoTime();player[0]=new VlcAudioPlayer(context,true);init[0]=System.nanoTime()-start;});report.put("engineInitMs",init[0]/1e6);
            Bundle extras=new Bundle();extras.putLong("durationMs",3000);List<MediaItem> queue=new ArrayList<>();for(int i=0;i<5000;i++)queue.add(new MediaItem.Builder().setMediaId("perf-"+i).setUri(Uri.fromFile(wav)).setMediaMetadata(new MediaMetadata.Builder().setTitle("曲目 "+i).setExtras(extras).build()).build());
            JSONArray rounds=new JSONArray(),cpuRounds=new JSONArray();main(()->player[0].setMediaItems(queue));
            for(int round=0;round<7;round++){long[] elapsed={0,0};main(()->{long start=System.nanoTime(),cpu=Debug.threadCpuTimeNanos();for(int i=0;i<40;i++)assertNotNull(player[0].getState());elapsed[0]=System.nanoTime()-start;elapsed[1]=Debug.threadCpuTimeNanos()-cpu;});rounds.put(elapsed[0]/1e6/40);cpuRounds.put(elapsed[1]/1e6/40);}
            report.put("queueSize",5000).put("stateUpdateMsPerCall",rounds).put("stateUpdateCpuMsPerCall",cpuRounds);main(()->assertEquals(5000,player[0].getMediaItemCount()));
            long start=System.nanoTime();main(()->{player[0].prepare();player[0].play();});boolean[] playing={false};long deadline=SystemClock.elapsedRealtime()+8000;while(SystemClock.elapsedRealtime()<deadline){main(()->playing[0]=player[0].isPlaying());if(playing[0])break;Thread.sleep(10);}assertTrue("Playback did not start",playing[0]);report.put("playReadyMs",(System.nanoTime()-start)/1e6);
            main(()->{player[0].pause();player[0].seekTo(600);assertEquals(600,player[0].getCurrentPosition());player[0].clearMediaItems();assertEquals(0,player[0].getMediaItemCount());});
            long probeStart=System.nanoTime();assertEquals(2,MediaTools.probe(context,Uri.fromFile(wav)).getInt("channels"));report.put("firstProbeMs",(System.nanoTime()-probeStart)/1e6).put("androidApi",Build.VERSION.SDK_INT).put("activityLaunched",false);
            SubtitleJobs.writeJson(new File(context.getFilesDir(),"performance-report.json"),report);
        }finally{if(player[0]!=null)main(()->player[0].release());}
    }
}
