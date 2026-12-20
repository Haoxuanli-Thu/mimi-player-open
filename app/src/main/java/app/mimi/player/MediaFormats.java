package app.mimi.player;

import java.util.*;

/** Import classification; actual codec support is established by probing/decoding, not this list. */
public final class MediaFormats {
    private static final Set<String> CONTAINERS = new LinkedHashSet<>(Arrays.asList(
        "mp4", "m4v", "mkv", "mka", "webm", "weba", "mov", "qt", "avi", "wmv", "asf", "wma",
        "3gp", "3g2", "ts", "mts", "m2ts", "mpeg", "mpg", "vob", "flv", "ogv", "ogg", "m4a", "m4b"));
    private static final Set<String> AUDIO=new HashSet<>(Arrays.asList(
        "mp3","mp2","flac","wav","wave","m4a","m4b","alac","aac","ogg","oga","opus","aif","aiff","aifc",
        "wma","asf","ape","wv","tta","tak","mka","mkv","mp4","webm","weba","caf","dsf","dff","dsd","ac3","eac3","dts","amr","3gp","mpc","spx","au","snd"));
    private static final Set<String> SUBTITLES=new HashSet<>(Arrays.asList("vtt","lrc","srt","ass","ssa","ttml","dfxp","sbv","smi","sami"));
    private static final Set<String> ARCHIVES=new HashSet<>(Arrays.asList("zip","7z","rar"));
    private static final Set<String> VIDEO_DECODER_FORMATS = new HashSet<>(Arrays.asList("mp4", "m4v", "mkv", "webm", "mov"));
    public static String extension(String name){int i=name.lastIndexOf('.');return i<0?"":name.substring(i+1).toLowerCase(Locale.ROOT);}
    public static boolean audio(String name){return AUDIO.contains(extension(name)) || CONTAINERS.contains(extension(name));}
    public static boolean container(String format){return CONTAINERS.contains(format.toLowerCase(Locale.ROOT));}
    static boolean preferVideoDecoder(String format){return VIDEO_DECODER_FORMATS.contains(format.toLowerCase(Locale.ROOT));}
    static org.json.JSONArray containers(){return new org.json.JSONArray(CONTAINERS);}
    public static boolean subtitle(String name){return SUBTITLES.contains(extension(name));}
    public static boolean archive(String name){return ARCHIVES.contains(extension(name));}
    public static boolean image(String name){return Arrays.asList("jpg","jpeg","png","webp","bmp").contains(extension(name));}
    public static boolean cue(String name){return extension(name).equals("cue");}
    public static boolean partial(String name){return Arrays.asList("part","crdownload","download","tmp").contains(extension(name));}
    public static boolean splitArchive(String name){return name.matches("(?i).*(?:\\.(?:7z|zip)\\.\\d{3}|\\.part\\d+\\.rar|\\.r\\d{2})$");}
    private MediaFormats(){}
}
