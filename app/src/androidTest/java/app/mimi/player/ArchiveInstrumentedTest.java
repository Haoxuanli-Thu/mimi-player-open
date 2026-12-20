package app.mimi.player;

import android.content.Context;
import android.net.Uri;
import android.os.CancellationSignal;
import androidx.core.content.FileProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import me.zhanghai.android.libarchive.*;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ArchiveInstrumentedTest {
    Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
    private File target(String ext){File dir=new File(context.getCacheDir(),"exports/archive-tests");dir.mkdirs();return new File(dir,UUID.randomUUID()+ext);}
    private Uri uri(File file){return FileProvider.getUriForFile(context,context.getPackageName()+".files",file);}
    private LinkedHashMap<String,byte[]> content() throws Exception {
        LinkedHashMap<String,byte[]> files=new LinkedHashMap<>();files.put("日本語作品/音声.wav",Files.readAllBytes(new CodecInstrumentedTest().sample().toPath()));
        files.put("日本語作品/音声.cue",("TITLE \"作品\"\nFILE \"音声.wav\" WAVE\nTRACK 01 AUDIO\nTITLE \"はじめ\"\nINDEX 01 00:00:00\nTRACK 02 AUDIO\nTITLE \"つづき\"\nINDEX 01 00:01:00\n").getBytes(Charset.forName("windows-31j")));
        files.put("日本語作品/音声.lrc","[00:00.20]第一句\n[00:01.50]第二句".getBytes(StandardCharsets.UTF_8));return files;
    }
    @Test public void zipSevenZipAndRarImportCueAndSubtitles() throws Exception {
        JSONArray report=new JSONArray();LibraryStore store=LibraryStore.get(context);JSONArray prior=new JSONArray(store.snapshot().getJSONArray("projects").toString());
        try{for(String format:Arrays.asList("zip","7z","rar")){
            File file=target("."+format);Map<String,byte[]> content=content();
            if(format.equals("zip")){try(ZipOutputStream zip=new ZipOutputStream(new FileOutputStream(file))){for(Map.Entry<String,byte[]> e:content.entrySet()){zip.putNextEntry(new ZipEntry(e.getKey()));zip.write(e.getValue());zip.closeEntry();}}}
            else{try(InputStream in=InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("archive-work."+format);OutputStream out=new FileOutputStream(file)){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1)out.write(b,0,n);}}
            File extracted=ArchiveImporter.extract(context,uri(file),"",new CancellationSignal(),null);assertEquals(3,SubtitleJobs.readJson(new File(extracted,".mimi-import.json")).getInt("files"));assertEquals(1,store.importLocal(extracted,"作品包","project"));
            JSONObject project=store.projects().getJSONObject(store.projects().length()-1);JSONArray tracks=project.getJSONArray("tracks");assertEquals(2,tracks.length());assertEquals("はじめ",tracks.getJSONObject(0).getString("title"));assertEquals(1000,tracks.getJSONObject(0).getLong("duration"));assertEquals(2000,tracks.getJSONObject(1).getLong("duration"));
            JSONObject t=tracks.getJSONObject(1);String subtitle=store.readSubtitle(project.getString("id"),t.getString("id"),t.getJSONArray("subtitles").getJSONObject(0).getString("id"));List<SubtitleCodec.Cue> cues=SubtitleCodec.parse(subtitle,"vtt");assertTrue(cues.stream().anyMatch(c->c.text.contains("第二句")&&Math.abs(c.start-.5)<.01));
            store.favorite(project.getString("id"));store.remember(project.getString("id"),t.getString("id"),700);store.importTree(Uri.fromFile(extracted),"project");assertTrue(store.project(project.getString("id")).getBoolean("favorite"));assertEquals(700,store.project(project.getString("id")).getJSONObject("resume").getLong("position"));
            report.put(LibraryStore.obj("format",format,"files",3,"cueTracks",2,"cp932",true,"relativeCaptions",true,"refreshPreservesResume",true));
        }}finally{store.preference("projects",prior);}
        SubtitleJobs.writeJson(new File(context.getFilesDir(),"archive-report.json"),LibraryStore.obj("version",new String(Archive.versionString(),StandardCharsets.UTF_8),"formats",report));
    }
    @Test public void traversalAndEncryptedZipAreHandled() throws Exception {
        File unsafe=target(".zip");try(ZipOutputStream zip=new ZipOutputStream(new FileOutputStream(unsafe))){zip.putNextEntry(new ZipEntry("../../escape.wav"));zip.write(new byte[44]);zip.closeEntry();}
        try{ArchiveImporter.extract(context,uri(unsafe),"",new CancellationSignal(),null);fail("path traversal accepted");}catch(IOException expected){assertTrue(expected.getMessage().contains("越界"));}
        File source=new CodecInstrumentedTest().sample(),encrypted=target(".zip");net.lingala.zip4j.model.ZipParameters parameters=new net.lingala.zip4j.model.ZipParameters();parameters.setEncryptFiles(true);parameters.setEncryptionMethod(net.lingala.zip4j.model.enums.EncryptionMethod.AES);
        try(net.lingala.zip4j.ZipFile zip=new net.lingala.zip4j.ZipFile(encrypted,"sample-password".toCharArray())){zip.addFile(source,parameters);}
        try{ArchiveImporter.extract(context,uri(encrypted),"",new CancellationSignal(),null);fail("password must be requested");}catch(ArchiveImporter.PasswordRequired expected){}
        File result=ArchiveImporter.extract(context,uri(encrypted),"sample-password",new CancellationSignal(),null);assertTrue(new File(result,source.getName()).length()>44);
    }
    @Test public void ttmlParserRunsOnAndroidWithoutExternalEntities(){
        assertEquals(1,SubtitleCodec.parse("<tt xmlns='http://www.w3.org/ns/ttml'><body><p begin='1s' end='2s'>字幕</p></body></tt>","ttml").size());
        assertTrue(SubtitleCodec.parse("<!DOCTYPE tt [<!ENTITY x SYSTEM 'file:///private'>]><tt><p begin='0s' end='1s'>&x;</p></tt>","ttml").isEmpty());
    }
    @Test public void addingCuePreservesAbsoluteResumePosition() throws Exception {
        LibraryStore store=LibraryStore.get(context);JSONObject before=store.snapshot();File directory=new File(context.getFilesDir(),"imports/resume-"+UUID.randomUUID());directory.mkdirs();
        try{Map<String,byte[]> files=content();Files.write(new File(directory,"音声.wav").toPath(),files.get("日本語作品/音声.wav"));store.importLocal(directory,"Resume fixture","project");JSONObject project=store.projects().getJSONObject(store.projects().length()-1);String pid=project.getString("id"),tid=project.getJSONArray("tracks").getJSONObject(0).getString("id");store.remember(pid,tid,1500);
            Files.write(new File(directory,"音声.cue").toPath(),files.get("日本語作品/音声.cue"));store.importLocal(directory,"Resume fixture","project");JSONObject updated=store.project(pid);JSONArray tracks=updated.getJSONArray("tracks");assertEquals(2,tracks.length());assertEquals(tracks.getJSONObject(1).getString("id"),updated.getJSONObject("resume").getString("trackId"));assertEquals(500,updated.getJSONObject("resume").getLong("position"));
        }finally{store.preference("projects",before.getJSONArray("projects"));store.preference("last",before.opt("last"));}
    }
    @Test public void subtitlesDoNotLeakAcrossProjectsWithIdenticalTrackNames() throws Exception {
        LibraryStore store=LibraryStore.get(context);JSONObject before=store.snapshot();File root=new File(context.getFilesDir(),"imports/isolation-"+UUID.randomUUID());byte[] wav=Files.readAllBytes(new CodecInstrumentedTest().sample().toPath());
        try{for(String name:Arrays.asList("A","B")){File dir=new File(root,name);dir.mkdirs();Files.write(new File(dir,"01.wav").toPath(),wav);}Files.write(new File(root,"B/01.lrc").toPath(),"[00:00.20]B 专属字幕".getBytes(StandardCharsets.UTF_8));assertEquals(2,store.importLocal(root,"Collection","library"));
            JSONObject a=null,b=null;for(int i=0;i<store.projects().length();i++){JSONObject p=store.projects().getJSONObject(i);if(p.optString("root").equals(Uri.fromFile(root).toString())){if(p.optString("name").equals("A"))a=p;else if(p.optString("name").equals("B"))b=p;}}
            assertNotNull(a);assertNotNull(b);assertEquals(0,a.getJSONArray("tracks").getJSONObject(0).getJSONArray("subtitles").length());assertEquals(1,b.getJSONArray("tracks").getJSONObject(0).getJSONArray("subtitles").length());
        }finally{store.preference("projects",before.getJSONArray("projects"));store.preference("last",before.opt("last"));}
    }
    @Test public void cueSpecificExportsRemainRelativeAfterReimport() throws Exception {
        LibraryStore store=LibraryStore.get(context);JSONObject before=store.snapshot();File root=new File(context.getFilesDir(),"imports/cue-export-"+UUID.randomUUID());root.mkdirs();Map<String,byte[]> files=content();
        try{for(String name:Arrays.asList("音声.wav","音声.cue","音声.lrc"))Files.write(new File(root,name).toPath(),files.get("日本語作品/"+name));Files.write(new File(root,"音声.cue02.mimi.zh.vtt").toPath(),"WEBVTT\n\n00:00:00.200 --> 00:00:00.600\n第二轨译文\n".getBytes(StandardCharsets.UTF_8));store.importLocal(root,"Cue export","project");JSONObject project=store.projects().getJSONObject(store.projects().length()-1);JSONArray tracks=project.getJSONArray("tracks");assertEquals(1,tracks.getJSONObject(0).getJSONArray("subtitles").length());JSONObject second=tracks.getJSONObject(1);JSONArray subs=second.getJSONArray("subtitles");JSONObject translated=null;for(int i=0;i<subs.length();i++)if(subs.getJSONObject(i).optString("language").equals("zh"))translated=subs.getJSONObject(i);assertNotNull(translated);assertTrue(translated.getBoolean("relative"));List<SubtitleCodec.Cue> cues=SubtitleCodec.parse(store.readSubtitle(project.getString("id"),second.getString("id"),translated.getString("id")),"vtt");assertEquals(.2,cues.get(0).start,.001);assertEquals("第二轨译文",cues.get(0).text);
        }finally{store.preference("projects",before.getJSONArray("projects"));store.preference("last",before.opt("last"));}
    }
}
