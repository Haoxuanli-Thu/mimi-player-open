package app.mimi.player;

import android.content.Context;
import android.os.ParcelFileDescriptor;
import androidx.core.content.FileProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegKitConfig;
import com.arthenica.ffmpegkit.FFprobeKit;
import com.arthenica.ffmpegkit.ReturnCode;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import java.io.*;
import java.nio.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class CodecInstrumentedTest {
    private final Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
    File sample() throws Exception {
        File dir=new File(context.getCacheDir(),"exports/codec-tests");dir.mkdirs();
        File file=new File(dir,"stereo.wav");int rate=48000,frames=rate*3;
        ByteBuffer b=ByteBuffer.allocate(44+frames*4).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes("US-ASCII")).putInt(36+frames*4).put("WAVEfmt ".getBytes("US-ASCII"));
        b.putInt(16).putShort((short)1).putShort((short)2).putInt(rate).putInt(rate*4).putShort((short)4).putShort((short)16);
        b.put("data".getBytes("US-ASCII")).putInt(frames*4);
        for(int i=0;i<frames;i++){b.putShort((short)(Math.sin(i*2*Math.PI*440/rate)*6000));b.putShort((short)(Math.sin(i*2*Math.PI*660/rate)*6000));}
        Files.write(file.toPath(),b.array());return file;
    }
    @Test public void ffmpegDecodesStereoAndPreparesMonoChunks() throws Exception {
        File source=sample();
        JSONArray results=new JSONArray();
        String[][] variants={{"flac","flac"},{"wav","pcm_s24le"},{"wav","pcm_f32le"},{"aiff","pcm_s24be"},{"m4a","alac"},{"ogg","libvorbis"},{"opus","libopus"},{"tta","tta"},{"wv","wavpack"},{"wma","wmav2"},{"m4b","aac"},{"mka","flac"},{"mp3","libmp3lame"},{"aac","aac"},{"caf","pcm_s24le"},{"ac3","ac3"},{"eac3","eac3"},{"webm","libopus"},{"mp2","mp2"}};
        for(int i=0;i<variants.length;i++){
            String input=FFmpegKitConfig.getSafParameterForRead(context,FileProvider.getUriForFile(context,context.getPackageName()+".files",source));
            File encoded=new File(source.getParentFile(),"fixture-"+i+"."+variants[i][0]);
            var encode=FFmpegKit.executeWithArguments(new String[]{"-v","error","-nostdin","-y","-i",input,"-c:a",variants[i][1],encoded.getPath()});
            JSONObject item=new JSONObject().put("container",variants[i][0]).put("codec",variants[i][1]);
            if(!ReturnCode.isSuccess(encode.getReturnCode())){item.put("generated",false).put("error",encode.getOutput());results.put(item);continue;}
            File pcm=new File(source.getParentFile(),"decoded-"+i+".wav");
            var decode=FFmpegKit.executeWithArguments(new String[]{"-v","error","-nostdin","-y","-ss","0.5","-i",encoded.getPath(),"-t","1.5","-vn","-ac","1","-ar","16000","-c:a","pcm_s16le",pcm.getPath()});
            assertTrue(encoded.getName()+" decode: "+decode.getOutput(),ReturnCode.isSuccess(decode.getReturnCode()));
            assertTrue(pcm.length()>45000&&pcm.length()<51000);
            var probe=FFprobeKit.executeWithArguments(new String[]{"-v","error","-show_streams","-show_format","-of","json",encoded.getPath()});
            JSONObject data=new JSONObject(probe.getOutput());JSONObject audio=data.getJSONArray("streams").getJSONObject(0);
            assertEquals(2,audio.getInt("channels"));
            item.put("generated",true).put("decoded",true).put("channels",audio.getInt("channels")).put("sampleRate",audio.optString("sample_rate")).put("pcmBytes",pcm.length());results.put(item);
        }
        File report=new File(context.getFilesDir(),"codec-report.json");
        Files.write(report.toPath(),new JSONObject().put("ffmpegKit",FFmpegKitConfig.getVersion()).put("ffmpeg",FFmpegKitConfig.getFFmpegVersion()).put("formats",results).toString(2).getBytes("UTF-8"));
        assertEquals(variants.length,results.length());for(int i=0;i<results.length();i++)assertTrue(results.getJSONObject(i).toString(),results.getJSONObject(i).optBoolean("decoded"));
    }
    @Test public void vlcLoadsAndSeeksThroughContentDescriptor() throws Exception {
        File file=sample();ParcelFileDescriptor descriptor=context.getContentResolver().openFileDescriptor(FileProvider.getUriForFile(context,context.getPackageName()+".files",file),"r");
        CountDownLatch playing=new CountDownLatch(1),moved=new CountDownLatch(1);List<String> errors=Collections.synchronizedList(new ArrayList<>());LibVLC[] lib=new LibVLC[1];MediaPlayer[] player=new MediaPlayer[1];long[] actual={0};
        try{
            InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
                lib[0]=new LibVLC(context,new ArrayList<>(Arrays.asList("--no-video","--aout=dummy")));player[0]=new MediaPlayer(lib[0]);
                player[0].setEventListener(e->{if(e.type==MediaPlayer.Event.Playing)playing.countDown();if(e.type==MediaPlayer.Event.TimeChanged&&e.getTimeChanged()>=1600){actual[0]=e.getTimeChanged();moved.countDown();}if(e.type==MediaPlayer.Event.EncounteredError)errors.add("VLC error");});
                Media media=new Media(lib[0],descriptor.getFileDescriptor());media.addOption(":no-video");player[0].setMedia(media);media.release();player[0].play();
            });
            assertTrue("VLC did not start "+errors,playing.await(15,TimeUnit.SECONDS));
            InstrumentationRegistry.getInstrumentation().runOnMainSync(()->player[0].setTime(1800,true));
            assertTrue("VLC seek did not advance "+errors,moved.await(10,TimeUnit.SECONDS));assertTrue(errors.isEmpty());
            Files.write(new File(context.getFilesDir(),"vlc-probe.json").toPath(),new JSONObject().put("version",LibVLC.version()).put("contentUri",true).put("seekPosition",actual[0]).toString().getBytes("UTF-8"));
        }finally{
            InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{if(player[0]!=null){player[0].stop();player[0].release();}if(lib[0]!=null)lib[0].release();});descriptor.close();
        }
    }
    @Test public void chunkPreparationKeepsRequestedDuration() throws Exception {
        File source=sample(),output=new File(source.getParentFile(),"chunk.wav");
        MediaTools.audioChunk(context,android.net.Uri.fromFile(source),500,2000,output,new android.os.CancellationSignal(),null);
        JSONObject probe=MediaTools.probe(context,android.net.Uri.fromFile(output));assertEquals(2000,probe.getLong("duration"),20);assertEquals(1,probe.getInt("channels"));assertEquals(16000,probe.getInt("sampleRate"));
        File speech=new File(context.getFilesDir(),"qa-speech.wav");if(speech.exists()){
            File diagnostic=new File(context.getFilesDir(),"qa-speech-chunk.wav");MediaTools.audioChunk(context,android.net.Uri.fromFile(speech),0,20000,diagnostic,new android.os.CancellationSignal(),null);
            JSONObject result=LibraryStore.obj("input",MediaTools.probe(context,android.net.Uri.fromFile(speech)),"chunk",MediaTools.probe(context,android.net.Uri.fromFile(diagnostic)),"bytes",diagnostic.length());
            SubtitleJobs.writeJson(new File(context.getFilesDir(),"chunk-report.json"),result);assertEquals(20000,result.getJSONObject("chunk").getLong("duration"),30);
        }
    }
    @Test public void vlcActuallyDecodesEveryGeneratedCodec() throws Exception {
        ffmpegDecodesStereoAndPreparesMonoChunks();File dir=new File(context.getCacheDir(),"exports/codec-tests");File[] fixtures=dir.listFiles(f->f.getName().startsWith("fixture-"));assertNotNull(fixtures);JSONArray report=new JSONArray();
        LibVLC[] lib={null};MediaPlayer[] player={null};
        try{InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{lib[0]=new LibVLC(context,new ArrayList<>(Arrays.asList("--no-video","--aout=dummy")));player[0]=new MediaPlayer(lib[0]);});
            for(File fixture:fixtures){boolean[] error={false};long[] decoded={0};
                InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{player[0].stop();player[0].setEventListener(e->{if(e.type==MediaPlayer.Event.EncounteredError)error[0]=true;});Media media=new Media(lib[0],android.net.Uri.fromFile(fixture));media.addOption(":no-video");player[0].setMedia(media);media.release();player[0].play();});
                long deadline=System.currentTimeMillis()+5000;while(System.currentTimeMillis()<deadline&&!error[0]){Thread.sleep(50);InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{org.videolan.libvlc.interfaces.IMedia media=player[0].getMedia();if(media!=null){org.videolan.libvlc.interfaces.IMedia.Stats stats=media.getStats();if(stats!=null)decoded[0]=stats.decodedAudio;media.release();}});if(decoded[0]>0)break;}
                assertFalse(fixture.getName()+" VLC error",error[0]);assertTrue(fixture.getName()+" no decoded audio",decoded[0]>0);report.put(LibraryStore.obj("file",fixture.getName(),"decodedAudio",decoded[0]));
            }
        }finally{InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{if(player[0]!=null){player[0].stop();player[0].release();}if(lib[0]!=null)lib[0].release();});}
        SubtitleJobs.writeJson(new File(context.getFilesDir(),"vlc-formats-report.json"),LibraryStore.obj("formats",report));assertEquals(19,report.length());
    }
    @Test public void nativeBuildInformationIsRecorded() throws Exception {
        LibVLC[] lib={null};try{InstrumentationRegistry.getInstrumentation().runOnMainSync(()->lib[0]=new LibVLC(context,new ArrayList<>(Arrays.asList("--no-video","--aout=dummy"))));
            var configuration=FFmpegKit.executeWithArguments(new String[]{"-buildconf"});JSONObject report=LibraryStore.obj("androidApi",android.os.Build.VERSION.SDK_INT,"vlc",LibVLC.version(),"vlcChangeset",LibVLC.changeset(),"ffmpeg",FFmpegKitConfig.getFFmpegVersion(),"ffmpegKit",FFmpegKitConfig.getVersion(),"ffmpegPackage",com.arthenica.ffmpegkit.Packages.getPackageName(),"externalLibraries",new JSONArray(com.arthenica.ffmpegkit.Packages.getExternalLibraries()),"ffmpegBuildConfiguration",configuration.getOutput());SubtitleJobs.writeJson(new File(context.getFilesDir(),"native-build-info.json"),report);
        }finally{InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{if(lib[0]!=null)lib[0].release();});}
    }
}
