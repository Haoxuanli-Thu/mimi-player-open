package app.mimi.player;

import android.content.Context;
import android.graphics.PixelFormat;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.arthenica.ffmpegkit.*;
import org.videolan.libvlc.*;
import org.videolan.libvlc.interfaces.IMedia;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class VideoPreservationInstrumentedTest {
    Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();

    @Test public void boundedRemoteInputDecodesVideoAndAudio() throws Exception {
        File file = File.createTempFile("mimi-remote-video-", ".mp4", context.getCacheDir());
        LibVLC[] lib = new LibVLC[1];
        MediaPlayer[] player = new MediaPlayer[1];
        try {
            FFmpegSession encoded = FFmpegKit.executeWithArguments(new String[]{
                    "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=size=160x120:rate=12",
                    "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000",
                    "-t", "4", "-c:v", "mpeg4", "-c:a", "aac", file.getAbsolutePath()});
            assertTrue(encoded.getOutput(), ReturnCode.isSuccess(encoded.getReturnCode()));
            byte[] bytes = Files.readAllBytes(file.toPath());
            RemotePlaybackBuffer buffer = new RemotePlaybackBuffer(bytes.length, true,
                    (offset, count, cancelled) -> Arrays.copyOfRange(bytes, (int) offset, (int) offset + count));
            AtomicInteger rendered = new AtomicInteger();
            try (ImageReader images = ImageReader.newInstance(160, 120, PixelFormat.RGBX_8888, 4);
                 ParcelFileDescriptor descriptor = new RemoteMediaDescriptor(buffer).open(context)) {
                try {
                    InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                        images.setOnImageAvailableListener(reader -> {
                            try (Image image = reader.acquireLatestImage()) {
                                if (image != null) rendered.incrementAndGet();
                            }
                        }, new Handler(Looper.getMainLooper()));
                        lib[0] = new LibVLC(context, new ArrayList<>(Arrays.asList("--aout=dummy", "--no-video-title-show")));
                        player[0] = new MediaPlayer(lib[0]);
                        player[0].getVLCVout().setVideoSurface(images.getSurface(), null);
                        player[0].getVLCVout().attachViews();
                        player[0].getVLCVout().setWindowSize(160, 120);
                        Media media = new Media(lib[0], descriptor.getFileDescriptor());
                        media.setHWDecoderEnabled(false, false);
                        player[0].setMedia(media);
                        media.release();
                        player[0].play();
                    });
                    android.os.SystemClock.sleep(400);
                    long limit = android.os.SystemClock.elapsedRealtime() + 10_000;
                    int[] frames = new int[2];
                    while (android.os.SystemClock.elapsedRealtime() < limit) {
                        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                            IMedia media = player[0].getMedia();
                            if (media == null) return;
                            IMedia.Stats stats = media.getStats();
                            if (stats != null) {
                                frames[0] = stats.decodedVideo;
                                frames[1] = stats.decodedAudio;
                            }
                            media.release();
                        });
                        if (frames[0] > 0 && frames[1] > 0 && rendered.get() > 0) return;
                        android.os.SystemClock.sleep(80);
                    }
                    assertTrue("Decoded video frames: " + frames[0], frames[0] > 0);
                    assertTrue("Decoded audio frames: " + frames[1], frames[1] > 0);
                    assertTrue("Frames delivered to the playback surface", rendered.get() > 0);
                } finally {
                    InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                        if (player[0] != null) {
                            player[0].stop();
                            player[0].getVLCVout().detachViews();
                            player[0].release();
                        }
                        if (lib[0] != null) lib[0].release();
                    });
                }
            } finally {
                buffer.close();
            }
        } finally {
            file.delete();
        }
    }

    @Test public void videoAndAudioStillDecodeWithoutAnyWindow() throws Exception {
        File file=new File(context.getCacheDir(),"video-compatibility.mp4");
        FFmpegSession encoded=FFmpegKit.executeWithArguments(new String[]{"-v","error","-y","-f","lavfi","-i","testsrc2=size=128x96:rate=10","-f","lavfi","-i","sine=frequency=440:sample_rate=48000","-t","2","-c:v","mpeg4","-c:a","aac",file.getPath()});
        assertTrue(encoded.getOutput(),ReturnCode.isSuccess(encoded.getReturnCode()));
        File frames=new File(context.getCacheDir(),"video-compatibility.yuv");FFmpegSession decodedVideo=FFmpegKit.executeWithArguments(new String[]{"-v","error","-y","-i",file.getPath(),"-map","0:v:0","-an","-pix_fmt","yuv420p","-f","rawvideo",frames.getPath()});assertTrue(ReturnCode.isSuccess(decodedVideo.getReturnCode()));assertTrue(frames.length()>=128*96*3/2*10);
        assertEquals("aac",MediaTools.probe(context,Uri.fromFile(file)).getString("codec"));
        LibVLC[] lib={null};MediaPlayer[] player={null};long[] decoded={0,0};
        try{
            InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{lib[0]=new LibVLC(context,new ArrayList<>(Arrays.asList("--aout=dummy","--no-video","--no-video-title-show")));player[0]=new MediaPlayer(lib[0]);Media media=new Media(lib[0],Uri.fromFile(file));player[0].setMedia(media);media.release();player[0].play();});
            long deadline=System.currentTimeMillis()+8000;while(System.currentTimeMillis()<deadline){Thread.sleep(40);InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{IMedia media=player[0].getMedia();if(media!=null){IMedia.Stats stats=media.getStats();if(stats!=null){decoded[0]=frames.length()/(128*96*3/2);decoded[1]=stats.decodedAudio;}media.release();}});if(decoded[0]>0&&decoded[1]>0)break;}
            assertTrue("Video frames were not decoded",decoded[0]>0);assertTrue("Audio frames were not decoded",decoded[1]>0);
            SubtitleJobs.writeJson(new File(context.getFilesDir(),"video-preservation-report.json"),LibraryStore.obj("videoDecoder","FFmpeg raw frames","audioDecoder","LibVLC","videoCodec","mpeg4","audioCodec","aac","decodedVideo",decoded[0],"decodedAudio",decoded[1],"activityLaunched",false));
        }finally{InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{if(player[0]!=null){player[0].stop();player[0].release();}if(lib[0]!=null)lib[0].release();});}
    }
}
