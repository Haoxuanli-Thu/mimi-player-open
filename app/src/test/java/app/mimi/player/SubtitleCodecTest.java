package app.mimi.player;

import org.json.*;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class SubtitleCodecTest {
    @Test public void wordChunksUseAbsoluteOffsetsAndCoreOwnership() throws Exception {
        JSONArray words=new JSONArray().put(new JSONObject().put("word","前").put("start",0).put("end",.3))
            .put(new JSONObject().put("word","你好").put("start",1.1).put("end",1.7)).put(new JSONObject().put("word","世界。").put("start",1.7).put("end",2.4))
            .put(new JSONObject().put("word","后").put("start",3.5).put("end",4));
        AsrSubtitles assembler = new AsrSubtitles();
        assembler.addChunk(new JSONObject().put("words", words), 29, 33, 30, 32);
        List<SubtitleCodec.Cue> cues = assembler.finish();
        assertEquals(1,cues.size());assertEquals(30.1,cues.get(0).start,.001);assertEquals("你好世界。",cues.get(0).text);assertEquals(31.4,cues.get(0).end,.001);
    }
    @Test public void exportsRoundTripWithBilingualAndSpecialCharacters(){
        SubtitleCodec.Cue c=new SubtitleCodec.Cue(3661.123,3665.456,"你好 <朋友> & 再见");c.original="Hello!";
        List<SubtitleCodec.Cue> decoded=SubtitleCodec.parse(SubtitleCodec.vtt(Arrays.asList(c),true),"vtt");assertEquals(1,decoded.size());assertEquals(3661.123,decoded.get(0).start,.0001);assertEquals(c.text+"\nHello!",decoded.get(0).text);
        assertTrue(SubtitleCodec.lrc(Arrays.asList(c),false).contains("[61:01.12]"));
    }
    @Test public void lrcMultipleTimesOffsetAndBilingualLines(){
        List<SubtitleCodec.Cue> cues=SubtitleCodec.parse("[offset:500]\n[00:01.50][00:03.00]你好\n[00:01.50]Hello\n[00:05.00]", "lrc");
        assertEquals(2,cues.size());assertEquals(1,cues.get(0).start,.001);assertEquals("你好\nHello",cues.get(0).text);assertEquals(2.5,cues.get(0).end,.001);assertEquals(4.5,cues.get(1).end,.001);
    }
    @Test public void additionalFormatsAndHostileXml(){
        assertEquals("字幕",SubtitleCodec.parse("0:00:01.000,0:00:03.000\n字幕", "sbv").get(0).text);
        List<SubtitleCodec.Cue> sami=SubtitleCodec.parse("<SAMI><BODY><SYNC Start=1000><P>字幕<br>第二行<SYNC Start=3000><P>&nbsp;</BODY></SAMI>","smi");assertEquals(3,sami.get(0).end,.001);assertEquals("字幕\n第二行",sami.get(0).text);
        assertEquals(2.5,SubtitleCodec.parse("<tt xmlns='http://www.w3.org/ns/ttml'><body><div><p begin='1s' dur='1500ms'>字幕</p></div></body></tt>","ttml").get(0).end,.001);
        assertTrue(SubtitleCodec.parse("<!DOCTYPE tt [<!ENTITY x SYSTEM 'file:///private'>]><tt><p begin='0s' end='1s'>&x;</p></tt>","ttml").isEmpty());
        assertEquals("你好,世界",SubtitleCodec.parse("[Events]\nFormat: Start, End, Text\nDialogue: 0:00:01.00,0:00:03.00,你好,世界","ass").get(0).text);
    }
    @Test public void translationRequiresCompleteUniqueIds() throws Exception {
        List<SubtitleCodec.Cue> source=Arrays.asList(new SubtitleCodec.Cue(0,1,"hello"),new SubtitleCodec.Cue(2,3,"bye"));
        List<SubtitleCodec.Cue> valid=OpenRouterClient.parseTranslation(source,"{\"lines\":[{\"id\":2,\"text\":\"再见\"},{\"id\":1,\"text\":\"你好\"}]}");assertEquals("你好",valid.get(0).text);assertEquals("hello",valid.get(0).original);
        assertEquals(0, valid.get(0).start, 0);
        assertEquals(3, valid.get(1).end, 0);
        for(String invalid:Arrays.asList("I cannot help", "{\"lines\":[{\"id\":1,\"text\":\"你好\"}]}","{\"lines\":[{\"id\":1,\"text\":\"你好\"},{\"id\":1,\"text\":\"再见\"}]}")){
            try{OpenRouterClient.parseTranslation(source,invalid);fail("must reject incomplete translation");}catch(OpenRouterClient.ApiException expected){assertTrue(expected.review);}
        }
    }
    @Test public void zeroDurationAsrTokensRetainKanaAndPunctuation() throws Exception {
        JSONArray words=new JSONArray().put(new JSONObject().put("word","ヨ").put("start",0).put("end",.2)).put(new JSONObject().put("word","ー").put("start",.2).put("end",.2)).put(new JSONObject().put("word","スター").put("start",.2).put("end",.5));
        AsrSubtitles assembler = new AsrSubtitles();
        assembler.addChunk(new JSONObject().put("words", words), 0, 1, 0, 1);
        assertEquals("ヨースター", assembler.finish().get(0).text);
    }
    @Test public void cacheIdentitySeparatesSourcesAndSurvivesCompatibleCopies() throws Exception {
        JSONObject original=new JSONObject().put("uri","content://documents/audio-a").put("size",9000).put("modified",100);
        JSONObject other=new JSONObject(original.toString()).put("uri","content://documents/audio-b");assertNotEquals(LibraryStore.sourceFingerprint(original),LibraryStore.sourceFingerprint(other));
        JSONObject changed=new JSONObject(original.toString()).put("modified",101);assertNotEquals(LibraryStore.sourceFingerprint(original),LibraryStore.sourceFingerprint(changed));
        JSONObject converted=new JSONObject(original.toString()).put("originalUri",original.getString("uri")).put("uri","file:///app/converted.flac");assertEquals(LibraryStore.sourceFingerprint(original),LibraryStore.sourceFingerprint(converted));
    }
    @Test public void generatedLrcRetainsSilenceGaps(){
        List<SubtitleCodec.Cue> source=Arrays.asList(new SubtitleCodec.Cue(1,3,"第一句"),new SubtitleCodec.Cue(20,22,"第二句"));
        List<SubtitleCodec.Cue> result=SubtitleCodec.parse(SubtitleCodec.lrc(source,false),"lrc");assertEquals(2,result.size());assertEquals(3,result.get(0).end,.01);assertEquals(22,result.get(1).end,.01);
    }
    @Test public void exportedNamesPreserveCueAndBoundUnicodeLength(){
        String original="声".repeat(100)+"🌙.flac";String normal=SubtitleNames.stem(original,0),cue=SubtitleNames.stem(original,2);
        assertTrue(normal.getBytes(java.nio.charset.StandardCharsets.UTF_8).length<=180);assertTrue(cue.endsWith(".cue02"));assertEquals(normal+".cue02",cue);assertFalse(cue.contains("�"));assertNotEquals(normal,SubtitleNames.stem(original.replace("🌙","☀️"),0));
    }
    @Test public void englishSentencesAreNotSplitIntoOneWordFragments() throws Exception {
        String[] tokens="I will read the next chapter when you are ready.".split(" ");JSONArray words=new JSONArray();for(int i=0;i<tokens.length;i++)words.put(new JSONObject().put("word",tokens[i]).put("start",i*.3).put("end",(i+1)*.3));
        AsrSubtitles assembler = new AsrSubtitles();
        assembler.addChunk(new JSONObject().put("words", words), 0, 10, 0, 10);
        List<SubtitleCodec.Cue> cues = assembler.finish();
        assertEquals(1,cues.size());assertEquals("I will read the next chapter when you are ready.",cues.get(0).text);
    }
}
