package app.mimi.player;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Joins Whisper's overlapping requests before deciding where subtitle lines end. */
final class AsrSubtitles {
    private static final double PAUSE_SECONDS = 1.25;
    private static final double MAX_CUE_SECONDS = 12;
    private static final double SEAM_SECONDS = 1;
    private static final double SEAM_EDGE_SECONDS = 0.25;
    private static final double MIN_UNIT_SECONDS = 0.01;
    private static final Pattern PUNCTUATION = Pattern.compile("[\\p{P}\\s]+");
    private static final Pattern ABBREVIATION = Pattern.compile("(?i)\\b(?:mr|mrs|ms|dr|prof|jr|sr|[a-z])\\.$");
    private static final String CLOSING = "」』】）》〉”’\"')]}";

    private static final class TimedText {
        final double start, end;
        final String text;
        final boolean word;
        boolean segmentBreak;

        TimedText(double start, double end, String text, boolean word) {
            this.start = start;
            this.end = end;
            this.text = text;
            this.word = word;
        }

        double center() { return (start + end) / 2; }
    }

    private final List<SubtitleCodec.Cue> cues = new ArrayList<>();
    private final List<TimedText> seam = new ArrayList<>();
    private final List<TimedText> trailingContext = new ArrayList<>();
    private final StringBuilder line = new StringBuilder();
    private double lineStart, lineEnd;
    private double previousCoreEnd = Double.NaN;
    private boolean compactLine;
    private TimedText lastPart;

    void addChunk(JSONObject response, double uploadStart, double uploadEnd, double coreStart, double coreEnd)
            throws IOException {
        List<TimedText> timed = readTimeline(response, uploadStart, uploadEnd);
        if (timed.isEmpty() && !response.optString("text").trim().isEmpty()) {
            throw new IOException("识别服务未返回有效时间戳，请重试或更换识别模型");
        }
        List<TimedText> owned = new ArrayList<>();
        List<TimedText> leading = new ArrayList<>();
        List<TimedText> trailing = new ArrayList<>();
        for (TimedText part : timed) {
            if (part.center() < coreStart) leading.add(part);
            else if (part.center() >= coreEnd) trailing.add(part);
            else owned.add(part);
        }
        // Matching words can land on opposite sides of the seam in the two responses.
        int skip = sharedPrefix(owned, coreStart);
        List<TimedText> stitched = new ArrayList<>(owned.subList(skip, owned.size()));
        for (TimedText part : trailingContext) {
            // If both requests placed the word in borrowed audio, keep one copy.
            if (matchesAny(part, leading) && !matchesAny(part, seam) && !matchesAny(part, stitched)) {
                stitched.add(part);
            }
        }
        stitched.sort(Comparator.comparingDouble(part -> part.start));
        // Complete provider segments keep their own time. Only fragments right at
        // adjoining upload boundaries are eligible for stitching without words.
        String continuation = coreStart == previousCoreEnd && !stitched.isEmpty()
                ? segmentContinuation(stitched.get(0), coreStart, timed) : null;
        seam.clear();
        trailingContext.clear();
        trailingContext.addAll(trailing);
        for (int i = 0; i < stitched.size(); i++) {
            TimedText part = stitched.get(i);
            append(part, i == 0 ? continuation : null);
            if (part.end >= coreEnd - SEAM_SECONDS) seam.add(part);
        }
        previousCoreEnd = coreEnd;
    }

    List<SubtitleCodec.Cue> finish() {
        emit();
        return cues;
    }

    private static List<TimedText> readTimeline(JSONObject response, double uploadStart, double uploadEnd) {
        List<TimedText> segments = new ArrayList<>();
        readParts(response.optJSONArray("segments"), false, uploadStart, uploadEnd, segments);
        segments.sort(Comparator.comparingDouble(part -> part.start));
        List<TimedText> words = new ArrayList<>();
        readParts(response.optJSONArray("words"), true, uploadStart, uploadEnd, words);
        if (words.isEmpty()) return segments;
        words.sort(Comparator.comparingDouble(part -> part.start));
        int index = 0;
        for (int i = 1; i < segments.size(); i++) {
            double boundary = segments.get(i).start;
            while (index < words.size() && words.get(index).center() < boundary) index++;
            if (index < words.size()) words.get(index).segmentBreak = true;
        }
        return words;
    }

    private static void readParts(JSONArray entries, boolean words, double offset, double uploadEnd,
                                  List<TimedText> result) {
        for (int i = 0; entries != null && i < entries.length(); i++) {
            JSONObject row = entries.optJSONObject(i);
            if (row == null) continue;
            double start = row.optDouble("start", Double.NaN);
            double end = row.optDouble("end", Double.NaN);
            if (!Double.isFinite(start) || !Double.isFinite(end) || start < 0 || end < start) continue;
            String text = (words ? row.optString("word", row.optString("text")) : row.optString("text")).trim();
            if (text.isEmpty()) continue;
            if (!words && end == start) continue;
            double from = offset + start;
            double to = Math.min(uploadEnd, offset + Math.max(end, start + MIN_UNIT_SECONDS));
            if (from < to) result.add(new TimedText(from, to, text, words));
        }
    }

    private int sharedPrefix(List<TimedText> owned, double coreStart) {
        for (int count = Math.min(seam.size(), owned.size()); count > 0; count--) {
            if (owned.get(count - 1).start > coreStart + SEAM_SECONDS) continue;
            boolean matches = true;
            for (int i = 0; i < count; i++) {
                if (!sameSpeech(seam.get(seam.size() - count + i), owned.get(i))) {
                    matches = false;
                    break;
                }
            }
            if (matches) return count;
        }
        return 0;
    }

    private static boolean sameSpeech(TimedText earlier, TimedText later) {
        double intersection = Math.min(earlier.end, later.end) - Math.max(earlier.start, later.start);
        double shorter = Math.min(earlier.end - earlier.start, later.end - later.start);
        if (intersection < shorter * 0.35 || Math.abs(earlier.center() - later.center()) > 0.75) return false;
        if (earlier.text.equals(later.text)) return true;
        String a = PUNCTUATION.matcher(earlier.text).replaceAll("").toLowerCase(Locale.ROOT);
        String b = PUNCTUATION.matcher(later.text).replaceAll("").toLowerCase(Locale.ROOT);
        return !a.isEmpty() && a.equals(b);
    }

    private static boolean matchesAny(TimedText part, List<TimedText> candidates) {
        for (TimedText candidate : candidates) {
            if (sameSpeech(part, candidate)) return true;
        }
        return false;
    }

    private String segmentContinuation(TimedText part, double boundary, List<TimedText> current) {
        if (line.length() == 0 || lastPart == null || (lastPart.word && part.word) || part.segmentBreak
                || lastPart.start >= boundary || part.end <= boundary
                || lastPart.end < boundary - SEAM_SECONDS || part.start > boundary + SEAM_SECONDS) return null;
        double gap = part.start - lastPart.end;
        if (sentenceEnd(part.text, gap)) return null;
        // A complete copy in an overlapping response already retains its segment timing.
        if (matchesAny(lastPart, current) || matchesAny(part, trailingContext)) return null;
        if (gap < -0.075) {
            int shared = repeatedTextPrefix(line.toString(), part.text);
            return shared == 0 ? null : part.text.substring(shared).trim();
        }
        if (Math.abs(lastPart.end - boundary) <= SEAM_EDGE_SECONDS
                && Math.abs(part.start - boundary) <= SEAM_EDGE_SECONDS) return part.text;
        return null;
    }

    private static int repeatedTextPrefix(String left, String right) {
        boolean compact = compactScript(right.codePointAt(0));
        for (int length = Math.min(left.length(), right.length()); length >= (compact ? 2 : 3); length--) {
            int start = left.length() - length;
            if (!left.regionMatches(true, start, right, 0, length)) continue;
            if (compact || ((start == 0 || !Character.isLetterOrDigit(left.codePointBefore(start)))
                    && (length == right.length() || !Character.isLetterOrDigit(right.codePointAt(length))))) return length;
        }
        return 0;
    }

    private void append(TimedText part, String continuation) {
        boolean segmentBoundary = part.segmentBreak || !part.word || (lastPart != null && !lastPart.word);
        if (line.length() > 0 && continuation == null && shouldBreak(part, segmentBoundary)) emit();
        if (line.length() == 0) lineStart = lineEnd = part.start;
        String text = continuation == null ? part.text : continuation;
        if (line.length() > 0 && !text.isEmpty() && needsSpace(line.codePointBefore(line.length()), text.codePointAt(0))) {
            line.append(' ');
        }
        line.append(text);
        lineEnd = Math.max(lineEnd, part.end);
        if (!compactLine) compactLine = text.codePoints().anyMatch(AsrSubtitles::compactScript);
        lastPart = part;
    }

    private boolean shouldBreak(TimedText part, boolean segmentBoundary) {
        if (part.start <= lineStart) return false;
        double gap = part.start - lineEnd;
        if (gap <= 0.5 && PUNCTUATION.matcher(part.text).matches()) {
            int first = part.text.codePointAt(0);
            if (Character.getType(first) != Character.START_PUNCTUATION && "「『“‘".indexOf(first) < 0) return false;
        }
        return segmentBoundary || gap > PAUSE_SECONDS || sentenceEnd(part.text, gap)
                || part.end - lineStart > MAX_CUE_SECONDS
                || line.length() + part.text.length() > (compactLine ? 42 : 110);
    }

    private boolean sentenceEnd(String next, double gap) {
        int end = line.length();
        while (end > 0 && CLOSING.indexOf(line.charAt(end - 1)) >= 0) end--;
        if (end == 0) return false;
        char last = line.charAt(end - 1);
        if ("。！？!?．".indexOf(last) >= 0) return true;
        if (last != '.') return false;
        if (gap <= 0.35 && end >= 2 && Character.isDigit(line.charAt(end - 2))
                && Character.isDigit(next.codePointAt(0))) return false;
        return !ABBREVIATION.matcher(line.subSequence(0, end)).find();
    }

    private void emit() {
        if (line.length() == 0) return;
        cues.add(new SubtitleCodec.Cue(lineStart, lineEnd, line.toString()));
        line.setLength(0);
        compactLine = false;
    }

    private static boolean needsSpace(int left, int right) {
        if (!Character.isLetterOrDigit(right) || noWordSpace(right)) return false;
        if (Character.isLetterOrDigit(left)) return !noWordSpace(left);
        return ",;:!?.".indexOf(left) >= 0;
    }

    private static boolean compactScript(int value) {
        Character.UnicodeScript script = Character.UnicodeScript.of(value);
        return script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA || script == Character.UnicodeScript.HANGUL;
    }

    private static boolean noWordSpace(int value) {
        Character.UnicodeScript script = Character.UnicodeScript.of(value);
        return script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA || script == Character.UnicodeScript.THAI
                || script == Character.UnicodeScript.LAO || script == Character.UnicodeScript.MYANMAR;
    }
}
