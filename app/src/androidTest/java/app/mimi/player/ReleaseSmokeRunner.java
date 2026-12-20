package app.mimi.player;

import android.app.Instrumentation;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import com.arthenica.ffmpegkit.*;
import org.json.JSONObject;
import org.videolan.libvlc.*;
import org.videolan.libvlc.interfaces.IMedia;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Framework-only runner: no JUnit/Kotlin ABI sharing with the optimized target APK. */
public final class ReleaseSmokeRunner extends Instrumentation {
    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    @Override public void onStart(){
        Bundle result=new Bundle();LibVLC[] lib={null};MediaPlayer[] player={null};
        try{
            Context context=getTargetContext();File mp4=new File(context.getCacheDir(),"release-smoke.mp4"),wav=new File(context.getCacheDir(),"release-smoke.wav");
            FFmpegSession video=FFmpegKit.executeWithArguments(new String[]{"-v","error","-y","-f","lavfi","-i","testsrc2=size=128x96:rate=10","-f","lavfi","-i","sine=frequency=440:sample_rate=48000","-t","2","-c:v","mpeg4","-c:a","aac",mp4.getPath()});
            if(!ReturnCode.isSuccess(video.getReturnCode()))throw new IOException("Video encode failed");
            FFmpegSession pcm=FFmpegKit.executeWithArguments(new String[]{"-v","error","-y","-i",mp4.getPath(),"-vn","-ac","1","-ar","16000","-c:a","pcm_s16le",wav.getPath()});
            if(!ReturnCode.isSuccess(pcm.getReturnCode())||wav.length()<32000)throw new IOException("ASR preparation failed");
            FFprobeSession probe=FFprobeKit.executeWithArguments(new String[]{"-v","error","-show_streams","-of","json",mp4.getPath()});if(!ReturnCode.isSuccess(probe.getReturnCode())||new JSONObject(probe.getOutput()).getJSONArray("streams").length()!=2)throw new IOException("Stream probe failed");
            File frames=new File(context.getCacheDir(),"release-video.yuv");FFmpegSession videoDecode=FFmpegKit.executeWithArguments(new String[]{"-v","error","-y","-i",mp4.getPath(),"-map","0:v:0","-an","-pix_fmt","yuv420p","-f","rawvideo",frames.getPath()});if(!ReturnCode.isSuccess(videoDecode.getReturnCode())||frames.length()<128*96*3/2*10)throw new IOException("Video frame decode failed");
            long[] decoded={0,0};runOnMainSync(()->{lib[0]=new LibVLC(context,new ArrayList<>(Arrays.asList("--aout=dummy","--no-video")));player[0]=new MediaPlayer(lib[0]);Media media=new Media(lib[0],Uri.fromFile(mp4));player[0].setMedia(media);media.release();player[0].play();});
            long deadline=System.currentTimeMillis()+8000;while(System.currentTimeMillis()<deadline){Thread.sleep(40);runOnMainSync(()->{IMedia media=player[0].getMedia();if(media!=null){IMedia.Stats stats=media.getStats();if(stats!=null){decoded[0]=frames.length()/(128*96*3/2);decoded[1]=stats.decodedAudio;}media.release();}});if(decoded[0]>0&&decoded[1]>0)break;}
            if(decoded[0]==0||decoded[1]==0)throw new IOException("Audio/video decode failed");
            JSONObject proof=new JSONObject().put("passed",true).put("optimizedTarget",true).put("videoDecoder","FFmpeg raw frames").put("audioDecoder","LibVLC").put("decodedVideo",decoded[0]).put("decodedAudio",decoded[1]).put("pcmBytes",wav.length()).put("activityLaunched",false);
            try(FileOutputStream output=new FileOutputStream(new File(context.getFilesDir(),"release-smoke-report.json"))){output.write(proof.toString().getBytes(StandardCharsets.UTF_8));}
            result.putString("stream","RELEASE_SMOKE_OK\n");finish(-1,result);
        }catch(Throwable error){result.putString("stream",error.toString());finish(0,result);}
        finally{runOnMainSync(()->{if(player[0]!=null){player[0].stop();player[0].release();}if(lib[0]!=null)lib[0].release();});}
    }
}
