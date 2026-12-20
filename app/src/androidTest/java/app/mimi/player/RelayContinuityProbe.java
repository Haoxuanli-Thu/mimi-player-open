package app.mimi.player;

import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.audiofx.Visualizer;
import android.net.Uri;
import android.os.*;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.videolan.libvlc.MediaPlayer;

/** Opt-in loopback integration probe. Only a throwaway secondary emulator user
 * with the lab's synthetic, versioned media and a pinned test origin can run it.
 * No microphone or system-mix capture: measure amplitude of our own session only. */
@RunWith(AndroidJUnit4.class)
public final class RelayContinuityProbe {
    private final Instrumentation runner=InstrumentationRegistry.getInstrumentation();
    private final Context ctx=runner.getTargetContext();
    private VlcAudioPlayer player;
    private static Object get(Object target,String name) {
        if(target==null)return null;
        try{ Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(target); }
        catch(Exception ex){return null;}
    }
    private static long num(Object target,String name) {
        Object v=get(target,name);return v instanceof Number ? ((Number)v).longValue() : -1;
    }
    private void main(Runnable f){runner.runOnMainSync(f);}
    @Test public void trace() throws Exception {
        File spec=new File(ctx.getFilesDir(),"loopback.json");
        Assume.assumeTrue(spec.exists() && (Build.HARDWARE.contains("ranchu")||Build.HARDWARE.contains("goldfish"))
                && android.os.Process.myUid()/100000==10);
        JSONObject cfg=new JSONObject(new String(Files.readAllBytes(spec.toPath()),"UTF-8"));
        String id=cfg.getString("id"), ext=cfg.getString("format");
        long length=cfg.getLong("size"),duration=cfg.getLong("duration"),resume=cfg.optLong("resume");
        String origin=cfg.getString("origin");
        String ref="mimi-remote://"+origin+"/"+id+"/"+cfg.getString("version")+"/"+ext+"?size="+length;
        Bundle extras=new Bundle();extras.putLong("durationMs",duration);extras.putLong("sourceDurationMs",duration);
        extras.putString("format",ext);
        MediaItem.Builder media=new MediaItem.Builder().setMediaId(id).setUri(Uri.parse(ref))
           .setMediaMetadata(new MediaMetadata.Builder().setExtras(extras).build());
        if(cfg.optLong("clip")>0)media.setClippingConfiguration(new MediaItem.ClippingConfiguration.Builder()
           .setStartPositionMs(cfg.getLong("clip")).setEndPositionMs(duration-200).build());
        MediaItem item=media.build();
        SharedPreferences prefs=ctx.getSharedPreferences("remote-library",Context.MODE_PRIVATE);
        String[] fields={"url","token","origin","relayUrl","relayPin"};
        Map<String,String> old=new HashMap<>();for(String k:fields)old.put(k,prefs.getString(k,null));
        Assert.assertTrue(prefs.edit().remove("url").putString("relayUrl",
                cfg.optBoolean("full") ? "https://10.0.2.2:18130" : "https://10.0.2.2:18129")
           .putString("relayPin",cfg.getString("pin")).putString("origin",origin)
           .putString("token",cfg.getString("token")).commit());
        Visualizer scope=null;
        try(PrintWriter out=new PrintWriter(new File(ctx.getFilesDir(),"relay-trace.csv"),"UTF-8")){
            out.println("wall,ms,clock,vlctime,state,play,media,buffering,gate,wait,head,cursor,ahead,energy,attempt,rate,muted,error");
            main(()->player=new VlcAudioPlayer(ctx,false));
            try{
                if(player.audioSessionId()>0){
                    scope=new Visualizer(player.audioSessionId());
                    scope.setCaptureSize(Visualizer.getCaptureSizeRange()[1]);
                    scope.setScalingMode(Visualizer.SCALING_MODE_NORMALIZED);
                    scope.setEnabled(true);
                }
            }catch(Exception ex){android.util.Log.w("ContinuityProbe","session tap "+ex.getClass().getSimpleName());}
            byte[] wave=new byte[scope==null?0:scope.getCaptureSize()];
            long tap=SystemClock.elapsedRealtime();
            long[] a=new long[16]; int paused=cfg.optInt("paused");
            main(()->{player.setMediaItems(Collections.singletonList(item),0,resume);player.prepare();
                      if(paused==0)player.play();});
            if(paused>0){Thread.sleep(paused);tap=SystemClock.elapsedRealtime();main(()->player.play());}
            long firstSound=-1, lastSound=-1, worstSilence=0, sampleGap=0, previousMs=-1;
            long until=tap+cfg.optLong("observe",14000);
            while(SystemClock.elapsedRealtime()<until){
                a[0]=System.currentTimeMillis();a[1]=SystemClock.elapsedRealtime()-tap;
                main(()->{
                    MediaPlayer m=(MediaPlayer)get(player,"vlc");
                    RemotePlaybackBuffer b=(RemotePlaybackBuffer)get(player,"remoteBuffer");
                    if(b==null){Object prepared=get(player,"preparedSource");b=(RemotePlaybackBuffer)get(prepared,"remote");}
                    a[2]=player.getCurrentPosition();a[3]=m==null?-1:m.getTime();
                    a[4]=player.getPlaybackState();a[5]=player.isPlaying()?1:0;
                    a[6]=m==null?0:1;a[7]=Boolean.TRUE.equals(get(player,"bufferingInput"))?1:0;
                    a[8]=Boolean.TRUE.equals(get(player,"awaitingCushion"))?1:0;
                    a[9]=b!=null&&b.waitingForRelay()?1:0;
                    a[10]=b==null?-1:b.bufferedFromZero();a[11]=num(b,"cursor");
                    a[12]=b==null?-1:b.bufferedAheadBytes();a[13]=num(player,"reconnectAttempts");
                    a[14]=num(b,"detectedByteRate");a[15]=player.getPlayerError()==null?0:1;
                });
                long amplitude=-1;
                if(scope!=null && wave.length>0 && scope.getWaveForm(wave)==Visualizer.SUCCESS){
                    long sum=0; for(byte b:wave)sum+=Math.abs((b&255)-128);amplitude=sum*100/wave.length;
                }
                // The lab only uses continuous, non-silent signals. The first audible frame
                // can precede both isPlaying() and the first positive playback clock.
                if (previousMs >= 0) sampleGap=Math.max(sampleGap,a[1]-previousMs);
                previousMs=a[1];
                if (lastSound >= 0) worstSilence=Math.max(worstSilence,a[1]-lastSound);
                if (amplitude>20) {
                    if (firstSound<0) firstSound=a[1];
                    lastSound=a[1];
                }
                for(int i=0;i<13;i++){out.print(a[i]);out.print(',');}
                out.println(amplitude+","+a[13]+","+a[14]+","+(Boolean.TRUE.equals(get(player,"suppressed"))?1:0)+","+a[15]);
                out.flush();
                if(a[15]>0)break;
                long observeSound = cfg.optLong("observeSound");
                if (observeSound > 0 && firstSound >= 0 && a[1]-firstSound >= observeSound) break;
                Thread.sleep(44);
            }
            Assert.assertEquals("player error",0,a[15]);
            Assert.assertTrue("no progress",a[2]>resume+1000);
            Assert.assertTrue("insufficient session evidence",firstSound>=0 && a[1]-firstSound>=5000);
            Assert.assertTrue("truncated playback observation", a[1]-firstSound >= cfg.optLong("observeSound"));
            Assert.assertTrue("undersampled session",sampleGap<=150);
            Assert.assertTrue("post-start output gap (ms) "+worstSilence,worstSilence<=230);
        }finally{
            if(scope!=null)scope.release();
            if(player!=null)main(()->player.release());
            SharedPreferences.Editor restore=prefs.edit(); for(String k:fields) restore.putString(k,old.get(k));restore.commit();
            Files.deleteIfExists(spec.toPath());
        }
    }
}
