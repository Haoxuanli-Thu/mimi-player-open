package app.mimi.player;

import java.io.IOException;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public class AsrSubtitlesTest {
    @Test public void slowPhraseCrossesChunkSeamWithoutDuplicateWord() throws Exception {
        AsrSubtitles assembler = new AsrSubtitles();
        assembler.addChunk(words(
                word("ゆっくり", 27.8, 28.5), word("息を", 29.4, 30.25)), 0, 31, 0, 30);
        assembler.addChunk(words(
                word("息を", .91, 1.4), word("吐いて", 1.4, 1.82), word("。", 1.82, 1.82),
                word("次です。", 3.4, 3.8)), 29, 36, 30, 36);

        List<SubtitleCodec.Cue> cues = assembler.finish();
        assertEquals(2, cues.size());
        assertEquals("ゆっくり息を吐いて。", cues.get(0).text);
        assertEquals(27.8, cues.get(0).start, .001);
        assertEquals(30.83, cues.get(0).end, .001);
        assertEquals("次です。", cues.get(1).text);
        assertEquals(32.4, cues.get(1).start, .001);
    }

    @Test public void timeDriftOnBothSidesDoesNotLoseBoundaryWord() throws Exception {
        AsrSubtitles assembler = new AsrSubtitles();
        assembler.addChunk(words(word("今日は", 29.1, 29.6),
                word("そっと", 29.87, 30.43)), 0, 31, 0, 30);
        assembler.addChunk(words(word("そっと", .70, 1.28),
                word("話すね。", 1.45, 1.80)), 29, 36, 30, 36);
        List<SubtitleCodec.Cue> cues = assembler.finish();
        assertEquals(1, cues.size());
        assertEquals("今日はそっと話すね。", cues.get(0).text);
    }

    @Test public void segmentFallbackDoesNotRepeatTheSameSentenceAtBoundary() throws Exception {
        AsrSubtitles assembler = new AsrSubtitles();
        JSONObject badWord = new JSONObject().put("word", "壊れた時間").put("end", 30);
        assembler.addChunk(new JSONObject()
                .put("words", new JSONArray().put(badWord))
                .put("segments", new JSONArray().put(segment("先に読んだ一文。", 29.51, 30.24))),
                0, 31, 0, 30);
        assembler.addChunk(new JSONObject().put("segments", new JSONArray()
                .put(segment("先に読んだ一文", .67, 1.44))
                .put(segment("こちらは次の一文。", 3.0, 4.2))), 29, 36, 30, 36);
        List<SubtitleCodec.Cue> cues = assembler.finish();
        assertEquals(2, cues.size());
        assertEquals("先に読んだ一文。", cues.get(0).text);
        assertEquals(30.24, cues.get(0).end, .001);
        assertEquals("こちらは次の一文。", cues.get(1).text);
        assertEquals(32.0, cues.get(1).start, .001);
    }

    @Test public void closeSegmentsKeepTheirOwnTimesWithAndWithoutWordTimestamps() throws Exception {
        JSONArray segments = new JSONArray().put(segment("この毛布", 1.86, 2.96))
                .put(segment("そんなに大きくありませんから", 3.88, 6.30));
        for (boolean withWords : new boolean[]{false, true}) {
            JSONObject response = new JSONObject().put("segments", segments);
            if (withWords) response.put("words", new JSONArray()
                    .put(word("この", 1.86, 2.1)).put(word("毛布", 2.1, 2.96))
                    .put(word("そんなに", 3.88, 4.30)).put(word("大きくありませんから", 4.30, 6.30)));
            AsrSubtitles assembler = new AsrSubtitles();
            assembler.addChunk(response, 0, 12, 0, 12);
            List<SubtitleCodec.Cue> cues = assembler.finish();
            assertEquals(2, cues.size());
            assertEquals("この毛布", cues.get(0).text);
            assertEquals(2.96, cues.get(0).end, .001);
            assertEquals("そんなに大きくありませんから", cues.get(1).text);
            assertEquals(3.88, cues.get(1).start, .001);
        }
    }

    @Test public void truncatedSegmentsCanJoinAtTheSeamWithoutRepeatingSharedText() throws Exception {
        for (double rightStart : new double[]{0.90, 1.04}) {
            AsrSubtitles assembler = new AsrSubtitles();
            double leftEnd = rightStart < 1 ? 30.21 : 29.96;
            String right = rightStart < 1 ? "息を吐いて。" : "吐いて。";
            assembler.addChunk(new JSONObject().put("segments", new JSONArray()
                    .put(segment("ゆっくり息を", 28.0, leftEnd))), 0, 31, 0, 30);
            assembler.addChunk(new JSONObject().put("segments", new JSONArray()
                    .put(segment(right, rightStart, 2.5))), 29, 36, 30, 36);
            List<SubtitleCodec.Cue> cues = assembler.finish();
            assertEquals(1, cues.size());
            assertEquals("ゆっくり息を吐いて。", cues.get(0).text);
            assertEquals(28.0, cues.get(0).start, .001);
            assertEquals(31.5, cues.get(0).end, .001);
        }
    }

    @Test public void separateSegmentsInBothOverlapWindowsRemainSeparate() throws Exception {
        AsrSubtitles assembler = new AsrSubtitles();
        assembler.addChunk(new JSONObject().put("segments", new JSONArray()
                .put(segment("お耳掃除", 29.16, 29.96)).put(segment("私に任せてね", 30.04, 30.96))),
                0, 31, 0, 30);
        assembler.addChunk(new JSONObject().put("segments", new JSONArray()
                .put(segment("お耳掃除", .16, .96)).put(segment("私に任せてね", 1.04, 1.96))),
                29, 36, 30, 36);
        List<SubtitleCodec.Cue> cues = assembler.finish();
        assertEquals(2, cues.size());
        assertEquals("お耳掃除", cues.get(0).text);
        assertEquals("私に任せてね", cues.get(1).text);
        assertEquals(30.04, cues.get(1).start, .001);
    }

    @Test public void borrowingOnlyPaddingIsValidButMissingTimestampsIsAnError() throws Exception {
        AsrSubtitles assembler = new AsrSubtitles();
        assembler.addChunk(words(word("前の台詞", .1, .5)).put("text", "前の台詞"), 29, 34, 30, 34);
        assertTrue(assembler.finish().isEmpty());
        assertThrows(IOException.class, () -> new AsrSubtitles().addChunk(
                new JSONObject().put("text", "此句没有时间戳"), 29, 34, 30, 34));
    }

    @Test public void shortSentenceAndClosingPunctuationStayTogether() throws Exception {
        AsrSubtitles assembler = new AsrSubtitles();
        assembler.addChunk(words(
                word("「はい", 0, .25), word("。", .25, .25), word("」", .25, .25),
                word("聞こえますか", .8, 1.2), word("？", 1.2, 1.2)), 0, 4, 0, 4);
        List<SubtitleCodec.Cue> cues = assembler.finish();
        assertEquals(2, cues.size());
        assertEquals("「はい。」", cues.get(0).text);
        assertEquals("聞こえますか？", cues.get(1).text);
    }

    private static JSONObject words(JSONObject... values) throws Exception {
        JSONArray array = new JSONArray();
        for (JSONObject value : values) array.put(value);
        return new JSONObject().put("words", array);
    }

    private static JSONObject word(String text, double start, double end) throws Exception {
        return new JSONObject().put("word", text).put("start", start).put("end", end);
    }

    private static JSONObject segment(String text, double start, double end) throws Exception {
        return new JSONObject().put("text", text).put("start", start).put("end", end);
    }
}
