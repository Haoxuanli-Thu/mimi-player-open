package app.mimi.player;

import app.mimi.player.sync.Phase;
import app.mimi.player.sync.SyncRun;

import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.AtomicFile;
import android.util.LruCache;
import org.json.*;
import java.io.*;
import java.nio.charset.*;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.regex.Pattern;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.function.IntUnaryOperator;

public final class LibraryStore {
    private static final int EAGER_IMPORT_LIMIT = 64;
    private static final long EAGER_IMPORT_BYTES = 256L * 1024 * 1024;
    private static final int FINGERPRINT_BYTES = 64 * 1024;
    private static final int MIN_PARALLEL_FILES = 16;
    private static final int LARGE_PARALLEL_BATCH = 128;
    private static final java.util.regex.Pattern NATURAL_PART = java.util.regex.Pattern.compile("\\d+|\\D+");
    private static final Pattern WORK_NUMBER = Pattern.compile("(?i).*(RJ|BJ|VJ)\\d{5,}.*");
    private static final Pattern SECTION_PREFIX = Pattern.compile("^\\d+[\\s._:;、·・)‐‑–—-]+");
    private static final Pattern MEDIA_SECTION = Pattern.compile(
            "(?:mp3|flac|wav|m4a|aac|ogg|opus|ape|alac|wma|aiff|dsf|dff|音声|音频|voice|audio|"
            + "本編|本编|本篇|特典|おまけ|余谈|bonus|extras?|字幕|subtitles?|"
            + "(?:(?:付字幕的?|带字幕的?|中文字幕|字幕付[き]?)?(?:音声|音频)?(?:視頻|视频|動画|video|mp4|mkv))|"
            + "(?:(?:disc|disk|cd|vol)[\\s._-]*\\d+))");
    private static final String COVER_URL = "https://appassets.androidplatform.net/covers/";
    private static final int MAX_COVER_BYTES = 20 * 1024 * 1024;
    private static volatile LibraryStore instance;
    private final Context context;
    private final AtomicFile file;
    private final LibraryEdits edits;
    private final PublicStartupIndex startupIndex;
    private boolean loadedForStartupIndex;
    private final SharedPreferences resumeChanges;
    private final SharedPreferences navigation;
    private final Object viewPreferences = new Object();
    private volatile Boolean publicClassic, hiddenClassic, publicField;
    private final SharedPreferences controls;
    private static final List<String> CONTROL_KEYS = Arrays.asList("theme", "uiStyle", "repeat", "ambientRepeat",
            "speed", "volume", "ambientVolume", "captionSize", "clickSounds", "libraryColumns");
    private final IntUnaryOperator importReaderLimit;
    private JSONObject data;
    private volatile long contentRevision=0;
    // PlaybackService holds one installed queue. Switching projects starts a new watch.
    private String playbackProject = "";
    private long playbackRevision;
    private long resumeTimestamp;
    private boolean pendingResumes;
    private final Object projectChanges = new Object();
    private final LruCache<String, JSONObject> audioDetails = new LruCache<>(64);
    private final LruCache<String, Boolean> missingArtwork = new LruCache<>(512);
    Object projectChanges() { return projectChanges; }
    private final java.util.concurrent.CopyOnWriteArraySet<Runnable> contentObservers = new java.util.concurrent.CopyOnWriteArraySet<>();
    void observeContent(Runnable observer) { contentObservers.add(observer); }
    void removeContentObserver(Runnable observer) { contentObservers.remove(observer); }
    private final java.util.concurrent.CopyOnWriteArraySet<Runnable> scopedRowObservers = new java.util.concurrent.CopyOnWriteArraySet<>();
    void observeScopedRows(Runnable observer) { scopedRowObservers.add(observer); }
    void removeScopedRowObserver(Runnable observer) { scopedRowObservers.remove(observer); }
    record NativeChange(long sequence, String work, String track) {}
    private final ArrayDeque<NativeChange> recentChanges = new ArrayDeque<>();
    private long nativeSequence;
    long nativeSequence() { return nativeSequence; } // caller holds the store lock
    private void recordNativeChange(String work, String track) {
        ++nativeSequence;
        if (work == null) { recentChanges.clear(); return; }
        if (recentChanges.size() == 128) recentChanges.removeFirst();
        recentChanges.addLast(new NativeChange(nativeSequence, work, track));
        for (Runnable observer : scopedRowObservers) observer.run();
    }
    List<NativeChange> changesSince(long sequence) {
        if (sequence == nativeSequence) return Collections.emptyList();
        if (recentChanges.isEmpty() || sequence < recentChanges.getFirst().sequence() - 1) return null;
        ArrayList<NativeChange> changes = new ArrayList<>();
        Iterator<NativeChange> reverse = recentChanges.descendingIterator();
        while (reverse.hasNext()) {
            NativeChange change = reverse.next();
            if (change.sequence() <= sequence) break;
            changes.add(change);
        }
        Collections.reverse(changes);
        return changes;
    }
    private void notifyContentChanged(String id, String track) {
        ++contentRevision;
        recordNativeChange(id, track);
        for (Runnable observer : contentObservers) observer.run();
    }

    public long contentRevision(){return contentRevision;}
    synchronized long watchPlaybackQueue(String projectId) {
        if (!projectId.equals(playbackProject)) {
            playbackProject = projectId;
            playbackRevision++;
        }
        return playbackRevision;
    }

    private void invalidatePlaybackQueue(String projectId) {
        if (projectId.equals(playbackProject)) playbackRevision++;
    }
    public static synchronized LibraryStore get(Context context) {
        if (instance == null) instance = new LibraryStore(context.getApplicationContext());
        return instance;
    }
    static boolean initialized() { return instance != null; }
    private LibraryStore(Context context) {
        this(context, files -> files >= LARGE_PARALLEL_BATCH ? 4 : 2);
    }
    LibraryStore(Context context, IntUnaryOperator importReaderLimit) {
        this.context = context;
        startupIndex = new PublicStartupIndex(context);
        this.importReaderLimit = importReaderLimit;
        file = new AtomicFile(new File(context.getFilesDir(), "library.json"));
        navigation = context.getSharedPreferences("navigation", Context.MODE_PRIVATE);
        Map<String, ?> savedViews = navigation.getAll();
        publicClassic = (Boolean) savedViews.get("classicPublic");
        hiddenClassic = (Boolean) savedViews.get("classicHidden");
        publicField = (Boolean) savedViews.get("publicFieldVisible");
        controls = context.getSharedPreferences("player-controls", Context.MODE_PRIVATE);
        resumeChanges = context.getSharedPreferences("playback-progress", Context.MODE_PRIVATE);
        try (InputStream input=file.openRead()) { data=LibraryJson.read(input); }
        catch (FileNotFoundException missing) { data=new JSONObject();put(data,"projects",new JSONArray());put(data,"repeat",0); }
        catch (Exception unreadable) { throw new IllegalStateException("无法读取资料库，原文件已保留",unreadable); }
        JSONArray works = projects();
        for (int i = 0; works != null && i < works.length(); i++) {
            JSONObject work = works.optJSONObject(i);
            JSONArray tracks = work == null ? null : work.optJSONArray("tracks");
            if (tracks != null) {
                JSONArray ordered = mainTracksFirst(tracks);
                if (ordered != tracks) put(work, "tracks", ordered);
            }
        }
        indexProjects();
        edits=new LibraryEdits(context,data.optLong("editCheckpoint"));
        edits.restore((workId,trackId,slot,fields)->{
            JSONObject target=workId.isEmpty()?data:trackId.isEmpty()?project(workId):track(workId,trackId);
            if(target==null)return;
            switch(slot) {
                case "favorite","catalog","displayTitle" -> put(target,slot,fields.opt(slot));
                case "subtitles" -> { put(target,"selectedSub",fields.optString("selectedSub"));put(target,"delay",fields.optDouble("delay",0)); }
                case "sleep" -> { put(target,"sleepUntil",fields.optLong("sleepUntil"));put(target,"sleepMinutes",fields.optInt("sleepMinutes")); }
                default -> { }
            }
        });
        restoreProgress();
        updateLastPlayed();
        boolean upgradeTheme = data.optInt("themeVersion", 0) < 19;
        if (upgradeTheme) {
            if (!"dark".equals(data.optString("theme"))) put(data, "theme", "smart");
            put(data, "themeVersion", 19);
        }
        if(data.optInt("captionScaleVersion",0)<2){
            int previous=data.optInt("captionSize",24);
            put(data,"captionSize",previous>=32?24:previous>=28?22:20);
            put(data,"captionScaleVersion",2);
            save();
        } else if (upgradeTheme) {
            writeLibrary();
        }
        for (Map.Entry<String, ?> entry : controls.getAll().entrySet()) {
            if (CONTROL_KEYS.contains(entry.getKey())) put(data, entry.getKey(), entry.getValue());
        }
        loadedForStartupIndex = true;
    }
    static JSONObject obj(Object... values) {
        JSONObject result=new JSONObject(); for(int i=0;i<values.length;i+=2)put(result,values[i].toString(),values[i+1]);return result;
    }
    static void put(JSONObject object,String key,Object value) { try { object.put(key,value); } catch(JSONException e) { throw new IllegalArgumentException(e); } }
    static String id(String text) {
        return idBytes(text.getBytes(StandardCharsets.UTF_8));
    }
    static String idBytes(byte[] value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value);
            String digits = "0123456789abcdef";
            char[] id = new char[24];
            for (int i = 0; i < id.length / 2; i++) {
                int octet = digest[i] & 0xff;
                id[2 * i] = digits.charAt(octet >>> 4);
                id[2 * i + 1] = digits.charAt(octet & 0xf);
            }
            return new String(id);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
    public synchronized JSONObject snapshot() { try{return new JSONObject(data.toString());}catch(Exception e){throw new IllegalStateException(e);} }
    public JSONObject snapshot(boolean hidden) {
        try { return new JSONObject(snapshotJson(hidden)); }
        catch (JSONException e) { throw new IllegalStateException(e); }
    }

    synchronized String snapshotJson(boolean hidden) {
        return snapshotJson(hidden, RemoteClassification.EMPTY);
    }

    synchronized String snapshotJson(boolean hidden, RemoteClassification.Snapshot classification) {
        JSONArray visible = visibleProjects(hidden);
        JSONObject scoped = obj("projects", visible, "version", BuildConfig.VERSION_NAME, "containers", MediaFormats.containers(),
                "classification", (hidden ? classification : RemoteClassification.EMPTY).forVisibleWorks(visible));
        for (String key : new String[]{"theme", "uiStyle", "repeat", "ambientRepeat", "speed", "volume", "ambientVolume",
                "sleepUntil", "captionSize", "clickSounds", "libraryColumns"}) {
            if (data.has(key)) put(scoped, key, data.opt(key));
        }
        if (!hidden) put(scoped, "publicTab", navigation.getString("publicTab", data.optString("publicTab", "ost")));
        JSONObject recent = hidden ? data.optJSONObject("hiddenLast") : last();
        if (recent != null && isHidden(recent.optString("projectId")) == hidden) put(scoped, "last", recent);
        return scoped.toString();
    }

    synchronized JSONObject visibleClassification(boolean hidden, RemoteClassification.Snapshot classification) {
        return (hidden ? classification : RemoteClassification.EMPTY).forVisibleWorks(visibleProjects(hidden));
    }

    void installBundledAmbient() throws Exception {
        String manifest = BundledAmbient.manifest(context);
        String revision = id(BuildConfig.VERSION_CODE + ":" + manifest);
        synchronized (this) {
            if (revision.equals(data.optString("ambientCatalogRevision"))) return;
        }
        JSONArray albums = BundledAmbient.albums(context, manifest, revision, bytes -> cover(bytes, ""));
        synchronized (projectChanges) {
            synchronized (this) {
                if (revision.equals(data.optString("ambientCatalogRevision"))) return;
                JSONArray nextProjects = new JSONArray();
                JSONArray current = projects();
                boolean preliminaryArtwork = id("46:" + manifest).equals(data.optString("ambientCatalogRevision"));
                for (int i = 0; i < current.length(); i++) {
                    JSONObject work = current.getJSONObject(i);
                    if ("bundled-ambient".equals(work.optString("importMode"))) continue;
                    if (preliminaryArtwork && "ost".equals(work.optString("kind"))) {
                        work = copyFields(work);
                        work.remove("cover");
                        work.remove("coverVersion");
                    }
                    nextProjects.put(work);
                }
                for (int i = 0; i < albums.length(); i++) {
                    JSONObject album = albums.getJSONObject(i);
                    JSONObject previous = project(album.optString("id"));
                    if (previous != null && "bundled-ambient".equals(previous.optString("importMode"))) {
                        mergeExisting(album, previous);
                        put(album, "favorite", previous.optBoolean("favorite"));
                    }
                    nextProjects.put(album);
                }
                JSONObject next = copyFields(data);
                put(next, "projects", nextProjects);
                put(next, "ambientCatalogRevision", revision);
                saveProjectChange(next);
            }
        }
    }

    private JSONArray visibleProjects(boolean hidden) {
        JSONArray visible = new JSONArray();
        for (int i = 0; i < projects().length(); i++) {
            JSONObject project = projects().optJSONObject(i);
            if (isPrivateProject(project) == hidden) visible.put(project);
        }
        return visible;
    }

    synchronized List<MediaCatalog.Source> mediaSources(boolean hidden) {
        List<MediaCatalog.Source> sources = new ArrayList<>();
        for (int i = 0; i < projects().length(); i++) {
            JSONObject work = projects().optJSONObject(i);
            String projectId = work.optString("id");
            if (isPrivateProject(work) != hidden) continue;
            JSONArray tracks = work.optJSONArray("tracks");
            for (int j = 0; tracks != null && j < tracks.length(); j++) {
                JSONObject track = tracks.optJSONObject(j);
                if (MediaFormats.container(track.optString("format"))) sources.add(new MediaCatalog.Source(projectId, track));
            }
        }
        return sources;
    }

    public synchronized boolean isHidden(String projectId) {
        return !projectId.isEmpty() && isPrivateProject(project(projectId));
    }

    synchronized boolean matchesScope(String id, boolean hidden) {
        JSONObject work = project(id);
        return work != null && isPrivateProject(work) == hidden;
    }

    synchronized boolean hasHiddenHistory(String projectId) {
        JSONObject history = data.optJSONObject("hiddenProjects");
        return history != null && history.has(projectId);
    }

    static boolean isPublicKind(JSONObject work) {
        String kind = work == null ? "" : work.optString("kind");
        return "ost".equals(kind) || "ambient".equals(kind);
    }

    private boolean isPrivateProject(JSONObject work) {
        return !isPublicKind(work) || hasHiddenHistory(work.optString("id"));
    }

    synchronized boolean visibleToNative(JSONObject work, boolean hidden) {
        return isPrivateProject(work) == hidden;
    }

    synchronized app.mimi.player.core.Preferences nativePreferences(boolean hidden) {
        return app.mimi.player.core.BackendModels.settingsSnapshot(controlPreferences(),
                navigation.getString("publicTab", data.optString("publicTab", "ost")), classicLibrary(hidden), !Boolean.FALSE.equals(publicField));
    }

    boolean classicLibrary(boolean hidden) {
        return Boolean.TRUE.equals(hidden ? hiddenClassic : publicClassic);
    }
    String storedLibraryStyle(boolean hidden) {
        if ((hidden ? hiddenClassic : publicClassic) == null) return "";
        return classicLibrary(hidden) ? "classic" : "field";
    }

    void libraryStyle(boolean hidden, boolean classic) throws IOException {
        synchronized (viewPreferences) {
            persistView(hidden ? "classicHidden" : "classicPublic", hidden ? hiddenClassic : publicClassic, classic);
            if (hidden) hiddenClassic = classic; else publicClassic = classic;
        }
    }

    String storedPublicView() { return publicField == null ? "" : publicField ? "field" : "list"; }

    void publicView(boolean showField, boolean migrate) throws IOException {
        synchronized (viewPreferences) {
            if (migrate && publicField != null) return;
            persistView("publicFieldVisible", publicField, showField);
            publicField = showField;
        }
    }

    private void persistView(String key, Boolean previous, boolean value) throws IOException {
        if (Boolean.valueOf(value).equals(previous)) return;
        if (navigation.edit().putBoolean(key, value).commit()) return;
        SharedPreferences.Editor rollback = navigation.edit();
        if (previous == null) rollback.remove(key); else rollback.putBoolean(key, previous);
        rollback.commit();
        throw new IOException("无法保存曲库视图");
    }

    synchronized boolean ownsCover(String projectId, String name) {
        JSONObject work = project(projectId);
        return work != null && work.optString("cover").equals(COVER_URL + name);
    }

    void setHidden(String projectId, boolean hidden) throws Exception {
        synchronized (projectChanges) {
            synchronized (this) {
                if (project(projectId) == null) throw new IOException(HiddenAccess.UNAVAILABLE);
                if (isHidden(projectId) != hidden) setHidden(Collections.singleton(projectId), hidden);
            }
        }
    }

    synchronized List<JSONObject> requireProjects(Set<String> ids, boolean hidden) throws IOException {
        List<JSONObject> selected = new ArrayList<>(ids.size());
        for (int i = 0; i < projects().length(); i++) {
            JSONObject work = projects().optJSONObject(i);
            String id = work.optString("id");
            if (!ids.contains(id)) continue;
            if (isPrivateProject(work) != hidden) throw new IOException(HiddenAccess.UNAVAILABLE);
            selected.add(work);
        }
        if (selected.isEmpty() || selected.size() != ids.size()) throw new IOException(HiddenAccess.UNAVAILABLE);
        return selected;
    }

    void setHidden(Set<String> ids, boolean hidden) throws Exception {
        synchronized (projectChanges) {
            synchronized (this) {
                List<JSONObject> selected = requireProjects(ids, !hidden);
                Set<Set<String>> trackMatches = new HashSet<>(), sourceMatches = new HashSet<>();
                for (JSONObject work : selected) {
                    if (!isPublicKind(work)) throw new IOException("音声保存在隐藏空间");
                    Set<String> tracks = trackIds(work), sources = sourceKeys(work);
                    if (!tracks.isEmpty()) trackMatches.add(tracks);
                    if (!sources.isEmpty()) sourceMatches.add(sources);
                }
                JSONObject next = copyFields(data);
                JSONObject history = copyFields(data.optJSONObject("hiddenProjects"));
                put(next, "hiddenProjects", history);
                for (int i = 0; i < projects().length(); i++) {
                    JSONObject candidate = projects().getJSONObject(i);
                    String id = candidate.optString("id");
                    if (!isPublicKind(candidate) || isPrivateProject(candidate) == hidden) continue;
                    if (ids.contains(id) || trackMatches.contains(trackIds(candidate))
                            || sourceMatches.contains(sourceKeys(candidate))) {
                        recordVisibility(history, candidate, hidden);
                    }
                }
                saveProjectChange(next);
            }
        }
    }

    static JSONObject copyFields(JSONObject original) {
        JSONObject copy = new JSONObject();
        if (original != null) original.keys().forEachRemaining(key -> put(copy, key, original.opt(key)));
        return copy;
    }

    private void saveProjectChange(JSONObject next) {
        JSONObject previous = data;
        data = next;
        updateLastPlayed();
        try { save(); }
        catch (RuntimeException failure) { data = previous; throw failure; }
    }

    /** Append a set of imports in a single structural checkpoint, preserving all library metadata. */
    synchronized void appendProjects(JSONArray additions) {
        appendProjects(additions, copyFields(data));
    }

    synchronized void commitPage(JSONArray additions, String digest) {
        JSONObject next = copyFields(data);
        if (digest == null) next.remove(FirstCatalog.CHECKPOINT);
        else put(next, FirstCatalog.CHECKPOINT, digest);
        appendProjects(additions, next);
    }

    private void appendProjects(JSONArray additions, JSONObject next) {
        JSONArray combined = new JSONArray();
        JSONArray existing = projects();
        for (int i = 0; i < existing.length(); i++) combined.put(existing.opt(i));
        for (int i = 0; i < additions.length(); i++) combined.put(additions.opt(i));
        put(next, "projects", combined);
        saveProjectChange(next);
    }

    private void recordVisibility(JSONObject work, boolean hidden) {
        JSONObject history = data.optJSONObject("hiddenProjects");
        if (history == null) {
            history = new JSONObject();
            put(data, "hiddenProjects", history);
        }
        recordVisibility(history, work, hidden);
    }

    void recordVisibility(JSONObject history, JSONObject work, boolean hidden) {
        String projectId = work.optString("id");
        if (!hidden) {
            history.remove(projectId);
            List<String> aliases = new ArrayList<>();
            history.keys().forEachRemaining(id -> {
                JSONObject entry = history.optJSONObject(id);
                if (entry != null && projectId.equals(entry.optString("mergedInto"))) aliases.add(id);
            });
            for (String alias : aliases) history.remove(alias);
            return;
        }
        JSONObject prior = history.optJSONObject(projectId);
        put(history, projectId, obj("tracks", recordKeys(trackIds(work), prior, "tracks"),
                "sources", recordKeys(sourceKeys(work), prior, "sources")));
    }

    private static JSONArray recordKeys(Set<String> current, JSONObject prior, String field) {
        JSONArray previous = prior == null ? null : prior.optJSONArray(field);
        for (int i = 0; previous != null && i < previous.length(); i++) current.add(previous.optString(i));
        JSONArray keys = new JSONArray();
        for (String key : current) keys.put(key);
        return keys;
    }

    private static Set<String> trackIds(JSONObject work) {
        Set<String> ids = new TreeSet<>();
        JSONArray tracks = work.optJSONArray("tracks");
        for (int i = 0; tracks != null && i < tracks.length(); i++) ids.add(tracks.optJSONObject(i).optString("id"));
        return ids;
    }

    private static Set<String> sourceKeys(JSONObject work) {
        Set<String> sources = new HashSet<>();
        JSONArray tracks = work.optJSONArray("tracks");
        for (int i = 0; tracks != null && i < tracks.length(); i++) {
            JSONObject track = tracks.optJSONObject(i);
            sources.add(sourceKey(Uri.parse(track.optString("originalUri", track.optString("uri")))));
        }
        sources.remove("");
        return sources;
    }

    static String sourceKey(Uri uri) {
        try {
            if ("file".equals(uri.getScheme())) return "file:" + new File(uri.getPath()).getCanonicalPath();
            if ("content".equals(uri.getScheme())) return "document:" + uri.getAuthority() + ":" + DocumentsContract.getDocumentId(uri);
        } catch (IllegalArgumentException | IOException ignored) {
            // Other content providers may have no SAF document ID.
        }
        return uri.toString();
    }

    String privateImportMatch(JSONObject incoming, boolean exact) {
        JSONObject history = data.optJSONObject("hiddenProjects");
        if (history == null || history.length() == 0) return "";
        Set<String> tracks = trackIds(incoming), sources = sourceKeys(incoming);
        Iterator<String> keys = history.keys();
        while (keys.hasNext()) {
            String candidate = keys.next();
            JSONObject recorded = history.optJSONObject(candidate);
            if (recorded != null && (matchesKeys(tracks, recorded.optJSONArray("tracks"), exact)
                    || matchesKeys(sources, recorded.optJSONArray("sources"), exact))) {
                return recorded.optString("mergedInto", candidate);
            }
        }
        return "";
    }

    private static boolean matchesKeys(Set<String> keys, JSONArray recorded, boolean exact) {
        if (recorded == null || (exact && recorded.length() != keys.size())) return false;
        int matches = 0;
        for (int i = 0; i < recorded.length(); i++) if (keys.contains(recorded.optString(i))) matches++;
        return matches > 0 && (!exact || matches == keys.size());
    }

    private void updateLastPlayed() {
        String[] keys = {"last", "hiddenLast"};
        long[] times = {-1, -1};
        for (String key : keys) data.remove(key);
        for (int i = 0; i < projects().length(); i++) {
            JSONObject work = projects().optJSONObject(i), resume = work.optJSONObject("resume");
            int scope = isPrivateProject(work) ? 1 : 0;
            long time = work.optLong("lastPlayed");
            resumeTimestamp = Math.max(resumeTimestamp, time);
            if (resume != null && time > times[scope]) {
                put(data, keys[scope], resume);
                times[scope] = time;
            }
        }
    }

    private void restoreProgress() {
        // A successful library save supersedes all earlier journal entries, including removed works.
        long checkpoint = data.optLong("resumeCheckpoint");
        resumeTimestamp = checkpoint;
        Map<String, ?> records = resumeChanges.getAll();
        pendingResumes = !records.isEmpty();
        for (Map.Entry<String, ?> entry : records.entrySet()) {
            if (!(entry.getValue() instanceof String)) continue;
            try {
                JSONObject record = new JSONObject((String) entry.getValue());
                long time = record.optLong("savedAt");
                resumeTimestamp = Math.max(resumeTimestamp, time);
                if (time <= checkpoint) continue;
                String pid = entry.getKey(), tid = record.optString("trackId");
                JSONObject work = project(pid);
                if (work == null || time <= work.optLong("lastPlayed") || track(pid, tid) == null) continue;
                put(work, "resume", obj("projectId", pid, "trackId", tid, "position", Math.max(0, record.optLong("position"))));
                put(work, "lastPlayed", time);
            } catch (JSONException ignored) {
                // Other works' progress stays available if one record is malformed.
            }
        }
        updateLastPlayed();
    }

    synchronized List<JSONObject> remoteWorks(String origin) {
        List<JSONObject> found = new ArrayList<>();
        JSONArray list = projects();
        for (int i=0;i<list.length();i++) {
            JSONObject work=list.optJSONObject(i);
            if (origin.equals(work.optString("remoteOrigin"))) found.add(work);
        }
        return found;
    }

    synchronized int remoteTrackCount(String origin) {
        int count = 0;
        for (JSONObject work : remoteWorks(origin)) count += work.optJSONArray("tracks").length();
        return count;
    }

    void applyRemote(JSONObject catalog) throws Exception {
        applyRemote(catalog, null, null);
    }

    void applyRemote(JSONObject catalog, SyncRun run, FirstCatalog.Published onFirstPage) throws Exception {
        String origin = catalog.getString("origin");
        JSONArray incoming = catalog.getJSONArray("projects");
        String digest = catalog.optString("syncDigest");
        if (run != null) run.phase(Phase.MERGE, 0, incoming.length());
        synchronized (projectChanges) {
            int prefix;
            synchronized (this) {
                prefix = onFirstPage == null ? -1 : FirstCatalog.resume(data, incoming, origin, digest);
                if (prefix < 0) {
                    JSONObject next = copyFields(data);
                    next.remove(FirstCatalog.CHECKPOINT);
                    put(next,"projects",RemoteMerge.combine(this,next,catalog,RemoteLibrary.get(context),run));
                    if (run != null) run.begin(Phase.SAVE);
                    saveProjectChange(next);
                }
            }
            if (prefix >= 0) FirstCatalog.importWorks(this, incoming, origin, digest, prefix, run, onFirstPage);
        }
    }

    public synchronized JSONArray projects(){return data.optJSONArray("projects");}
    private JSONArray indexedProjects;
    private int indexedSize=-1;
    private final Map<String,JSONObject> projectIndex=new HashMap<>();
    private final Map<String,TrackIndex> trackIndexes=new HashMap<>();

    private static final class TrackIndex {
        final JSONArray rows;
        final int size;
        final Map<String,JSONObject> byId=new HashMap<>();
        TrackIndex(JSONArray rows) {
            this.rows=rows;size=rows.length();
            for(int i=0;i<size;i++) {
                JSONObject row=rows.optJSONObject(i);
                if(row!=null)byId.putIfAbsent(row.optString("id"),row);
            }
        }
    }

    private void indexProjects() {
        JSONArray current=projects();
        if(current==indexedProjects && current.length()==indexedSize)return;
        projectIndex.clear();trackIndexes.clear();
        for(int i=0;i<current.length();i++){
            JSONObject row=current.optJSONObject(i);
            if(row==null)continue;
            String id=row.optString("id");
            projectIndex.putIfAbsent(id,row);
            JSONArray tracks=row.optJSONArray("tracks");
            if(tracks!=null && tracks.length()>32)trackIndexes.put(id,new TrackIndex(tracks));
        }
        indexedProjects=current;indexedSize=current.length();
    }
    public synchronized JSONObject project(String id) { indexProjects();return projectIndex.get(id); }
    public synchronized JSONObject track(String pid,String tid) {
        JSONObject p=project(pid);if(p==null)return null;
        JSONArray tracks=p.optJSONArray("tracks");
        if(tracks==null || tracks.length()<=32)return findTrack(p,tid);
        TrackIndex index=trackIndexes.get(pid);
        if(index==null || index.rows!=tracks || index.size!=tracks.length()) {
            index=new TrackIndex(tracks);trackIndexes.put(pid,index);
        }
        return index.byId.get(tid);
    }
    public synchronized void save() {
        indexedSize=-1;
        indexProjects();
        playbackRevision++;
        writeLibrary();
        notifyContentChanged(null, null);
    }

    private void writeLibrary() {
        FileOutputStream out=null;
        put(data, "resumeCheckpoint", resumeTimestamp);
        long previous=data.optLong("editCheckpoint");
        put(data,"editCheckpoint",edits.sequence());
        try {startupIndex.invalidate();out=file.startWrite();LibraryJson.write(data,out);file.finishWrite(out);}
        catch(Exception e){if(out!=null)file.failWrite(out);put(data,"editCheckpoint",previous);throw new IllegalStateException("无法保存资料库",e);}
        edits.checkpoint(previous);
        if (loadedForStartupIndex) startupIndex.afterCheckpoint(this);
        if (pendingResumes) {
            resumeChanges.edit().clear().apply();
            pendingResumes = false;
        }
    }

    synchronized void cachePublicProjection(app.mimi.player.core.LibrarySnapshot snapshot, long projectionSequence) {
        if (projectionSequence == nativeSequence && snapshot.getRevision() == contentRevision
                && snapshot.getSpace() == app.mimi.player.core.Space.PUBLIC) {
            startupIndex.offer(snapshot, () -> nativePreferences(false), data.optLong("editCheckpoint"), edits.sequence());
        }
    }

    synchronized boolean acceptStartupProjection(PublicStartupIndex.Boot boot) {
        return startupIndex.accept(boot, edits.sequence());
    }
    void rememberPublicTab(String tab) {
        navigation.edit().putString("publicTab", tab).apply();
    }

    synchronized JSONObject controlPreferences() {
        JSONObject values = new JSONObject();
        for (String key : CONTROL_KEYS) if (data.has(key)) put(values, key, data.opt(key));
        return values;
    }

    public synchronized void preference(String key,Object value) {
        if ("publicTab".equals(key)) {
            rememberPublicTab((String) value);
            return;
        }
        put(data,key,value);
        if (!CONTROL_KEYS.contains(key)) { save(); return; }
        SharedPreferences.Editor editor = controls.edit();
        if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
        else if (value instanceof Integer) editor.putInt(key, (Integer) value);
        else if (value instanceof Number) editor.putFloat(key, ((Number) value).floatValue());
        else editor.putString(key, (String) value);
        editor.apply();
    }
    public synchronized int repeat(){return data.optInt("repeat",0);}
    synchronized int repeat(boolean ambient) { return ambient ? data.optInt("ambientRepeat", 1) : repeat(); }
    synchronized float volume(boolean ambient) {
        return (float) Math.max(0, Math.min(1, data.optDouble(ambient ? "ambientVolume" : "volume", 1)));
    }
    synchronized boolean isAmbient(String projectId) {
        JSONObject work = project(projectId);
        return work != null && "ambient".equals(work.optString("kind"));
    }
    void flushPlaybackProgress() {
        // Called on the ordered persistence worker after remember(). A synchronous commit
        // waits for its outstanding apply without holding the catalog lock or rewriting albums.
        if (!resumeChanges.edit().commit()) android.util.Log.w("MimiLibrary", "Resume flush failed");
    }
    public synchronized JSONObject last(){
        JSONObject last = data.optJSONObject("last");
        return last != null && !isHidden(last.optString("projectId")) ? last : null;
    }
    synchronized boolean clickSounds() { return data.optBoolean("clickSounds", true); }
    synchronized String theme() { return data.optString("theme", "smart"); }
    synchronized String uiStyle() { return "sticker".equals(data.optString("uiStyle")) ? "sticker" : "vinyl"; }
    synchronized double speed() { return data.optDouble("speed", 1); }
    synchronized long sleepUntil() { return data.optLong("sleepUntil"); }
    synchronized int sleepMinutes() { return data.optInt("sleepMinutes"); }

    synchronized void saveSleepTimer(long until, int minutes) {
        edits.save("","","sleep",obj("sleepUntil",until,"sleepMinutes",minutes));
        put(data, "sleepUntil", until);
        put(data, "sleepMinutes", minutes);
    }

    public void remember(String pid, String tid, long position) {
        remember(pid, tid, position, -1);
    }

    synchronized void remember(String pid, String tid, long position, int queueIndex) {
        JSONObject p = project(pid);
        if (p == null) return;
        JSONArray tracks = p.optJSONArray("tracks");
        JSONObject atIndex = tracks == null ? null : tracks.optJSONObject(queueIndex);
        // Imports can reorder or remove tracks while the old queue is still playing.
        if ((atIndex == null || !atIndex.optString("id").equals(tid)) && track(pid, tid) == null) return;
        long clampedPosition = Math.max(0, position);
        String recentKey = isHidden(pid) ? "hiddenLast" : "last";
        JSONObject recent = data.optJSONObject(recentKey);
        if (recent != null && recent.optString("projectId").equals(pid) && recent.optString("trackId").equals(tid)
                && recent.optLong("position") == clampedPosition) return;
        resumeTimestamp = Math.max(System.currentTimeMillis(), resumeTimestamp + 1);
        JSONObject resume = obj("projectId", pid, "trackId", tid, "position", clampedPosition);
        put(p, "resume", resume);
        put(p, "lastPlayed", resumeTimestamp);
        recordNativeChange(pid, null);
        put(data, recentKey, resume);
        JSONObject change = obj("trackId", tid, "position", clampedPosition, "savedAt", resumeTimestamp);
        resumeChanges.edit().putString(pid, change.toString()).apply();
        pendingResumes = true;
    }
    public synchronized boolean favorite(String pid) {
        JSONObject work = project(pid);
        if (work == null) throw new IllegalArgumentException("作品已移除");
        boolean selected = !work.optBoolean("favorite");
        edits.save(pid,"","favorite",obj("favorite",selected));
        put(work, "favorite", selected);
        recordNativeChange(pid, null);
        return selected;
    }
    public synchronized void updateWorkCatalog(String pid, JSONObject fields) throws IOException {
        JSONObject work = project(pid);
        if (work == null) throw new IOException("作品不存在");
        JSONArray input = fields.optJSONArray("tags");
        if (input == null || input.length() > 24) throw new IOException("每部作品最多添加 24 个标签");
        Map<String, String> tags = new LinkedHashMap<>();
        for (int i = 0; i < input.length(); i++) {
            String tag = catalogText(input.opt(i), 32, "标签");
            if (!tag.isEmpty()) tags.putIfAbsent(tag.toLowerCase(Locale.ROOT), tag);
        }
        String number = catalogText(fields.opt("number"), 48, "作品编号");
        if (number.matches("(?i)(RJ|BJ|VJ)[ -]*[0-9]+")) {
            number = number.replaceAll("[ -]+", "").toUpperCase(Locale.ROOT);
        }
        saveCatalogField(pid, work, "catalog", obj(
                "shortTitle", catalogText(fields.opt("shortTitle"), 80, "作品短名"),
                "titleZh", catalogText(fields.opt("titleZh"), 280, "完整中文名"),
                "titleOriginal", catalogText(fields.opt("titleOriginal"), 280, "原名"),
                "number", number, "tags", new JSONArray(tags.values())));
    }

    public synchronized void updateTrackTitle(String pid, String tid, Object value) throws IOException {
        JSONObject item = track(pid, tid);
        if (item == null) throw new IOException("曲目不存在");
        saveCatalogField(pid, item, "displayTitle", catalogText(value, 180, "曲目显示名"));
    }

    private static String catalogText(Object value, int limit, String label) throws IOException {
        if (!(value instanceof String)) throw new IOException(label + "格式无效");
        String text = ((String) value).trim();
        if ("标签".equals(label)) text = Normalizer.normalize(text, Normalizer.Form.NFKC).trim();
        if (text.length() > limit) throw new IOException(label + "最多 " + limit + " 个字符");
        if (text.codePoints().anyMatch(Character::isISOControl)) throw new IOException(label + "含有无效字符");
        return text;
    }

    private void saveCatalogField(String pid, JSONObject target, String key, Object value) {
        String trackId="displayTitle".equals(key)?target.optString("id"):"";
        edits.save(pid,trackId,key,obj(key,value));
        put(target, key, value);
        invalidatePlaybackQueue(pid);
        notifyContentChanged(pid, trackId);
    }
    public synchronized void remove(String pid) {
        removeProjects(Collections.singleton(pid));
    }

    void removeProjects(Set<String> ids, boolean hidden) throws IOException {
        synchronized (projectChanges) {
            synchronized (this) {
                requireProjects(ids, hidden);
                removeProjects(ids);
            }
        }
    }

    private void removeProjects(Set<String> ids) {
        JSONObject next = copyFields(data);
        put(next, "projects", excluding(projects(), "id", ids));
        JSONArray marks = data.optJSONArray("bookmarks");
        if (marks != null) put(next, "bookmarks", excluding(marks, "projectId", ids));
        saveProjectChange(next);
    }

    private static JSONArray excluding(JSONArray rows, String key, Set<String> ids) {
        JSONArray result = new JSONArray();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row != null && !ids.contains(row.optString(key))) result.put(row);
        }
        return result;
    }
    public synchronized void subtitlePref(String pid,String tid,String selected,double delay) {
        JSONObject t=track(pid,tid);if(t==null)return;
        edits.save(pid,tid,"subtitles",obj("selectedSub",selected,"delay",delay));
        if (!t.optString("selectedSub").equals(selected)) invalidatePlaybackQueue(pid);
        put(t,"selectedSub",selected);put(t,"delay",delay);
        recordNativeChange(pid, tid);
    }
    private static class Entry {
        String name,relative,mime;
        Uri uri,parent;
        long size,modified;
        int order;
        String sourceId;
        Entry(String n,String r,String m,Uri u,Uri p,long s){name=n;relative=r;mime=m;uri=u;parent=p;size=s;}
    }
    private void walk(Uri tree,String document,String prefix,List<Entry> out,int depth) throws Exception {
        if(depth>40||out.size()>20000)throw new IOException("文件夹层级或文件数量过多");
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,document);
        Uri parent=DocumentsContract.buildDocumentUriUsingTree(tree,document);
        try(Cursor c=context.getContentResolver().query(children,new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_MIME_TYPE,DocumentsContract.Document.COLUMN_SIZE,DocumentsContract.Document.COLUMN_LAST_MODIFIED},null,null,null)){
            if(c==null)throw new IOException("无法读取文件夹，请重新导入");
            while(c.moveToNext()){
                String key=c.getString(0),name=c.getString(1),mime=c.getString(2);if(name.startsWith("."))continue;
                String rel=prefix+name;Uri uri=DocumentsContract.buildDocumentUriUsingTree(tree,key);
                if(DocumentsContract.Document.MIME_TYPE_DIR.equals(mime))walk(tree,key,rel+"/",out,depth+1);
                else {Entry entry=new Entry(name,rel,mime,uri,parent,c.getLong(3));entry.modified=c.isNull(4)?0:c.getLong(4);out.add(entry);}
            }
        }
    }
    static boolean isAudio(String name){return MediaFormats.audio(name);}
    static boolean isSub(String name){return MediaFormats.subtitle(name);}
    static String stem(String name){int n=name.lastIndexOf('.');return (n>=0?name.substring(0,n):name).toLowerCase(Locale.ROOT);}
    static byte[] readBytes(InputStream input,int limit) throws IOException {ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buffer=new byte[8192];int n;while((n=input.read(buffer,0,Math.min(buffer.length,limit-out.size())))>0)out.write(buffer,0,n);return out.toByteArray();}
    static int natural(String a,String b) {
        java.util.regex.Matcher ma=NATURAL_PART.matcher(a.toLowerCase(Locale.ROOT)),mb=NATURAL_PART.matcher(b.toLowerCase(Locale.ROOT));
        while(ma.find()&&mb.find()){String x=ma.group(),y=mb.group();int c;if(Character.isDigit(x.charAt(0))&&Character.isDigit(y.charAt(0)))c=new java.math.BigInteger(x).compareTo(new java.math.BigInteger(y));else c=x.compareTo(y);if(c!=0)return c;}return a.length()-b.length();
    }
    private String fileIdentity(Entry e, MessageDigest digest, byte[] scratch) throws IOException {
        digest.reset();
        digest.update(Long.toString(e.size).getBytes(StandardCharsets.UTF_8));
        try (InputStream in = context.getContentResolver().openInputStream(e.uri)) {
            if (in == null) throw new IOException("无法读取音频文件");
            int total = 0;
            int count;
            while (total < scratch.length && (count = in.read(scratch, total, scratch.length - total)) > 0) {
                total += count;
            }
            digest.update(scratch, 0, total);
        }
        byte[] bytes=digest.digest();
        char[] hex="0123456789abcdef".toCharArray(), result=new char[24];
        for(int i=0;i<12;i++) {
            result[2*i]=hex[(bytes[i] & 255) >>> 4];
            result[2*i+1]=hex[bytes[i] & 15];
        }
        return new String(result);
    }

    private void fingerprintBatch(List<Entry> missing, int start, int stride) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] scratch = new byte[FINGERPRINT_BYTES];
        for (int index = start; index < missing.size(); index += stride) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            Entry entry = missing.get(index);
            entry.sourceId = fileIdentity(entry, digest, scratch);
        }
    }

    private void prepareSourceIds(Uri root, Collection<List<Entry>> groups) throws Exception {
        Map<String, String> known = cachedSourceIds(root);
        List<Entry> missing = new ArrayList<>();
        for (List<Entry> group : groups) {
            for (Entry entry : group) {
                entry.sourceId = known.get(importIdentity(entry.uri.toString(), entry.size, entry.modified));
                if (entry.sourceId == null) missing.add(entry);
            }
        }
        if (missing.isEmpty()) return;
        int readers = 1;
        if ("content".equals(root.getScheme()) && missing.size() >= MIN_PARALLEL_FILES) {
            readers = Math.max(1, Math.min(importReaderLimit.applyAsInt(missing.size()),
                    Runtime.getRuntime().availableProcessors()));
        }
        if (readers == 1) {
            fingerprintBatch(missing, 0, 1);
            return;
        }
        ExecutorService pool = Executors.newFixedThreadPool(readers, work -> new Thread(work, "mimi-index-reader"));
        ExecutorCompletionService<Void> completed = new ExecutorCompletionService<>(pool);
        final int stride = readers;
        try {
            for (int reader = 0; reader < readers; reader++) {
                final int start = reader;
                completed.submit((Callable<Void>) () -> {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                    fingerprintBatch(missing, start, stride);
                    return null;
                });
            }
            for (int reader = 0; reader < readers; reader++) completed.take().get();
        } catch (ExecutionException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw new IOException("无法读取音频文件", cause);
        } finally {
            pool.shutdownNow();
        }
    }

    private static String importIdentity(String uri, long size, long modified) {
        return uri + "\n" + size + "\n" + modified;
    }

    private synchronized Map<String, String> cachedSourceIds(Uri root) {
        Map<String, String> identities = new HashMap<>();
        for (int i = 0; i < projects().length(); i++) {
            JSONObject work = projects().optJSONObject(i);
            if (!root.toString().equals(work.optString("root"))) continue;
            JSONArray tracks = work.optJSONArray("tracks");
            for (int j = 0; tracks != null && j < tracks.length(); j++) {
                JSONObject track = tracks.optJSONObject(j);
                String sourceId = track.optString("sourceId");
                long modified = track.optLong("modified");
                long size = track.optLong("size");
                if (sourceId.isEmpty() || modified <= 0 || size <= 0) continue;
                String uri = track.optString("originalUri", track.optString("uri"));
                identities.put(importIdentity(uri, size, modified), sourceId);
            }
        }
        return identities;
    }

    private static void addPrefixMatches(NavigableMap<String, List<Entry>> index, String prefix, Set<Entry> matches) {
        for (Map.Entry<String, List<Entry>> candidate : index.tailMap(prefix, true).entrySet()) {
            if (!candidate.getKey().startsWith(prefix)) break;
            matches.addAll(candidate.getValue());
        }
    }

    private static List<Entry> matchingSubtitles(NavigableMap<String, List<Entry>> index, Entry audio,
                                                  String projectPrefix, boolean library) {
        String key = stem(audio.name);
        String exportKey = SubtitleNames.stem(audio.name, 0).toLowerCase(Locale.ROOT);
        Set<Entry> matches = new LinkedHashSet<>(index.getOrDefault(key, Collections.emptyList()));
        addPrefixMatches(index, key + ".", matches);
        addPrefixMatches(index, key + "[", matches);
        addPrefixMatches(index, exportKey + ".mimi.", matches);
        addPrefixMatches(index, exportKey + ".cue", matches);
        List<Entry> selected = new ArrayList<>();
        for (Entry sub : matches) {
            if (sub.relative.startsWith(projectPrefix) && (!library || !projectPrefix.isEmpty()
                    || workDirectory(parentDirectory(sub.relative)).isEmpty()
                    || sub.relative.matches("(?i)subs?/.*"))) {
                selected.add(sub);
            }
        }
        String parent = audio.relative.substring(0, audio.relative.lastIndexOf('/') + 1);
        selected.sort(Comparator.<Entry>comparingInt(sub -> (sub.relative.startsWith(parent) ? 0 : 10)
                + (sub.name.contains(".mimi.zh") ? 0 : MediaFormats.extension(sub.name).equals("vtt") ? 1 : 2))
                .thenComparingInt(sub -> sub.order));
        return selected;
    }

    private String cover(byte[] bytes, String key) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_COVER_BYTES) return "";
        if (key.isEmpty()) key = idBytes(bytes);
        String url = COVER_URL + key + ".webp";
        if (cachedCoverExists(url)) return url;
        File temp = null;
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            CoreTrace.bitmap(() -> BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options));
            if (options.outWidth <= 0 || options.outHeight <= 0) return "";
            options.inSampleSize = 1;
            while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 768) {
                options.inSampleSize *= 2;
            }
            options.inJustDecodeBounds = false;
            Bitmap bitmap = CoreTrace.bitmap(() -> BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options));
            if (bitmap == null) return "";
            File dir = new File(context.getFilesDir(), "covers");
            try {
                dir.mkdirs();
                temp = File.createTempFile("artwork-", ".tmp", dir);
                try (FileOutputStream out = new FileOutputStream(temp)) {
                    if (!bitmap.compress(Bitmap.CompressFormat.WEBP, 85, out)) return "";
                }
            } finally {
                bitmap.recycle();
            }
            if (temp.renameTo(new File(dir, key + ".webp"))) {
                // Multiple works can name this file, including a queue built while it was missing.
                synchronized (this) { playbackRevision++; }
                return url;
            }
            return cachedCoverExists(url) ? url : "";
        } catch (IOException | RuntimeException unavailable) {
            return "";
        } finally {
            if (temp != null) temp.delete();
        }
    }

    private boolean cachedCoverExists(String url) {
        if (!url.startsWith(COVER_URL)) return false;
        String filename = url.substring(COVER_URL.length());
        if (!filename.matches("[a-f0-9]{24}\\.webp")) return false;
        return new File(context.getFilesDir(), "covers/" + filename).length() > 0;
    }

    String projectArtwork(String projectId) {
        JSONObject work;
        List<String> fingerprints = new ArrayList<>();
        Set<Uri> candidates = new LinkedHashSet<>();
        synchronized (this) {
            work = project(projectId);
            if (work == null) return "";
            String existing = work.optString("cover");
            if (cachedCoverExists(existing)) return existing;
            JSONArray tracks = work.optJSONArray("tracks");
            if (tracks == null) return "";
            // Prefer the main audio over introductions in a separate bonus folder.
            for (boolean bonus : new boolean[]{false, true}) {
                for (int i = 0; i < tracks.length() && candidates.size() < 3; i++) {
                    JSONObject track = tracks.optJSONObject(i);
                    if (bonus != isBonusFolder(track.optString("folder"))) continue;
                    Uri uri = Uri.parse(track.optString("originalUri", track.optString("uri")));
                    if (!Uri.EMPTY.equals(uri) && candidates.add(uri)) {
                        fingerprints.add(audioFingerprint(track) + ":" + track.optString("sourceId"));
                    }
                }
            }
        }
        String remoteCover = work.optString("remoteCover");
        if (!remoteCover.isEmpty()) {
            try (InputStream stream = RemoteLibrary.get(context).open(Uri.parse(remoteCover))) {
                String downloaded = cover(readBytes(stream,15*1024*1024+1),id(remoteCover));
                if (!downloaded.isEmpty()) {
                    synchronized (this) {
                        if (project(projectId) != work) return "";
                        put(work,"cover",downloaded);
                        put(work,"coverVersion","remote:" + remoteCover);
                        recordNativeChange(projectId, "");
                        invalidatePlaybackQueue(projectId);
                    }
                    return downloaded;
                }
            } catch (Exception ignored) {}
        }
        if (candidates.isEmpty()) return "";
        String key = id("embedded-artwork-v1:" + String.join("/", fingerprints));
        String artwork = COVER_URL + key + ".webp";
        if (!cachedCoverExists(artwork)) {
            if (missingArtwork.get(key) != null) return "";
            artwork = "";
            boolean opened = false;
            for (Uri uri : candidates) {
                MediaMetadataRetriever metadata = new MediaMetadataRetriever();
                try {
                    if (RemoteLibrary.isRemote(uri)) {
                        File local = RemoteLibrary.get(context).cached(uri);
                        if (local == null) continue;
                        metadata.setDataSource(context,Uri.fromFile(local));
                    } else metadata.setDataSource(context, uri);
                    artwork = cover(metadata.getEmbeddedPicture(), key);
                    opened = true;
                } catch (Exception unavailable) {
                    // The other tracks may still be readable.
                } finally {
                    try { metadata.release(); } catch (Exception ignored) {}
                }
                if (!artwork.isEmpty()) break;
            }
            if (artwork.isEmpty()) {
                if (opened) missingArtwork.put(key, true);
                return "";
            }
        }
        synchronized (this) {
            if (project(projectId) != work) return "";
            put(work, "cover", artwork);
            put(work, "coverVersion", "embedded:" + key);
            recordNativeChange(projectId, "");
            invalidatePlaybackQueue(projectId);
        }
        return artwork;
    }

    private static String sectionName(String folder) {
        String normalized = Normalizer.normalize(folder, Normalizer.Form.NFKC).trim().toLowerCase(Locale.ROOT);
        return SECTION_PREFIX.matcher(normalized).replaceFirst("");
    }

    private static String workDirectory(String path) {
        String[] parts = path.split("/");
        int length = parts.length;
        for (int i = 0; i < length; i++) {
            if (WORK_NUMBER.matcher(parts[i]).matches()) return String.join("/", Arrays.copyOf(parts, i + 1));
        }
        while (length > 0 && MEDIA_SECTION.matcher(sectionName(parts[length - 1])).matches()) length--;
        return length == parts.length ? path : String.join("/", Arrays.copyOf(parts, length));
    }

    private static boolean isBonusFolder(String path) {
        if (path.isEmpty()) return false;
        for (String part : path.split("/")) {
            String role = sectionName(part);
            if (role.equals("特典") || role.equals("特典音声") || role.equals("特典音频") || role.equals("特典ボイス")
                    || role.equals("おまけ") || role.equals("bonus")
                    || role.equals("extra") || role.equals("extras") || role.equals("余谈")) return true;
        }
        return false;
    }

    static JSONArray mainTracksFirst(JSONArray tracks) {
        int firstBonus = -1;
        JSONArray main = null, bonus = null;
        for (int i = 0; i < tracks.length(); i++) {
            JSONObject track = tracks.optJSONObject(i);
            boolean isBonus = track != null && isBonusFolder(track.optString("folder"));
            if (isBonus && firstBonus < 0) firstBonus = i;
            if (main == null && !isBonus && firstBonus >= 0) {
                main = new JSONArray();
                bonus = new JSONArray();
                for (int n = 0; n < firstBonus; n++) main.put(tracks.opt(n));
                for (int n = firstBonus; n < i; n++) bonus.put(tracks.opt(n));
            }
            if (main != null) (isBonus ? bonus : main).put(track);
        }
        if (main == null) return tracks;
        for (int i = 0; i < bonus.length(); i++) main.put(bonus.opt(i));
        return main;
    }

    private static String parentDirectory(String relative) {
        return relative.substring(0, Math.max(0, relative.lastIndexOf('/')));
    }

    private static int coverPriority(Entry image) {
        String stem = image.name.substring(0, image.name.lastIndexOf('.'));
        String name = Normalizer.normalize(stem, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return name.matches("(?:cover|folder|front|jacket|封面|表紙|ジャケット)(?:[ _.-].*)?") ? 0 : 1;
    }

    public int importTree(Uri tree,String mode) throws Exception {
        if("file".equals(tree.getScheme())){
            File root=new File(tree.getPath());if(!root.getCanonicalPath().startsWith(new File(context.getFilesDir(),"imports").getCanonicalPath()+File.separator))throw new IOException("作品目录无效");JSONObject manifest=SubtitleJobs.readJson(new File(root,".mimi-import.json"));return importLocal(root,manifest==null?root.getName():manifest.optString("name",root.getName()).replaceFirst("\\.[^.]+$",""),mode);
        }
        List<Entry> files=new ArrayList<>();String rootId=DocumentsContract.getTreeDocumentId(tree);
        String rootName="作品";
        try(Cursor c=context.getContentResolver().query(DocumentsContract.buildDocumentUriUsingTree(tree,rootId),new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},null,null,null)){if(c!=null&&c.moveToFirst())rootName=c.getString(0);}
        if ("com.android.externalstorage.documents".equals(tree.getAuthority())
                && MEDIA_SECTION.matcher(sectionName(rootName)).matches()) {
            String path = rootId.substring(rootId.indexOf(':') + 1);
            String parent = workDirectory(parentDirectory(path));
            if (!parent.isEmpty()) rootName = parent.substring(parent.lastIndexOf('/') + 1);
        }
        walk(tree,rootId,"",files,0);files.sort((a,b)->natural(a.relative,b.relative));
        return importEntries(tree,rootName,mode,files);
    }
    public int importLocal(File root,String name,String mode) throws Exception {List<Entry> files=new ArrayList<>();walkLocal(root,root,files,0);files.sort((a,b)->natural(a.relative,b.relative));return importEntries(Uri.fromFile(root),name,mode,files);}
    private void walkLocal(File root,File folder,List<Entry> out,int depth) throws Exception {
        if(depth>40||out.size()>20000)throw new IOException("作品文件数量或层级过多");File[] files=folder.listFiles();if(files==null)throw new IOException("无法读取作品目录");for(File f:files){if(f.getName().startsWith(".")||java.nio.file.Files.isSymbolicLink(f.toPath()))continue;if(f.isDirectory())walkLocal(root,f,out,depth+1);else {Entry entry=new Entry(f.getName(),root.toPath().relativize(f.toPath()).toString().replace('\\','/'),"",Uri.fromFile(f),Uri.fromFile(folder),f.length());entry.modified=f.lastModified();out.add(entry);}}
    }
    public int importSingle(Uri uri) throws Exception {
        String name = ArchiveImporter.displayName(context, uri);
        if (MediaFormats.cue(name)) throw new IOException("请选择同时包含 CUE 和音频的文件夹或作品包");
        if(MediaFormats.splitArchive(name))throw new IOException("这是分卷作品包，请先在文件管理器中合并解压，再导入文件夹");if(MediaFormats.partial(name))throw new IOException("文件尚未下载完成，请完成下载后再导入");if(!isAudio(name))throw new IOException("请选择音频、作品文件夹或 ZIP / 7z / RAR 作品包");long size=0;try(Cursor c=context.getContentResolver().query(uri,new String[]{android.provider.OpenableColumns.SIZE},null,null,null)){if(c!=null&&c.moveToFirst())size=c.getLong(0);}return importEntries(uri,name.replaceFirst("\\.[^.]+$",""),"single",Arrays.asList(new Entry(name,name,"",uri,Uri.EMPTY,size)));
    }
    private int importEntries(Uri tree,String rootName,String mode,List<Entry> files) throws Exception {
        String archiveSource="";if("file".equals(tree.getScheme())){JSONObject manifest=SubtitleJobs.readJson(new File(tree.getPath(),".mimi-import.json"));if(manifest!=null)archiveSource=manifest.optString("source");}String identity=archiveSource.isEmpty()?tree.toString():"archive:"+archiveSource;
        Map<String,List<Entry>> groups=new LinkedHashMap<>();
        for(Entry e:files)if(isAudio(e.name)||e.mime.startsWith("audio/")){
            String group="";
            if("library".equals(mode)){
                group = workDirectory(parentDirectory(e.relative));
            }
            groups.computeIfAbsent(group,k->new ArrayList<>()).add(e);
        }
        JSONArray issues=new JSONArray();for(Entry e:files){if(MediaFormats.partial(e.name))issues.put(obj("name",e.relative,"reason","下载未完成"));else if(MediaFormats.splitArchive(e.name))issues.put(obj("name",e.relative,"reason","分卷作品包，请先合并解压"));else if(MediaFormats.archive(e.name))issues.put(obj("name",e.relative,"reason","请使用作品包导入"));}
        if (groups.isEmpty()) {
            String missing = missingCueAudio(files);
            if (!missing.isEmpty()) throw new IOException("CUE 缺少音频文件：" + missing + "。补齐后重新导入。");
            throw new IOException(issues.length() > 0
                    ? "没有可播放的音频；此目录包含未完成文件或作品包，请完成下载或使用作品包导入"
                    : "此文件夹没有可播放的音频");
        }
        long audioBytes = 0;
        int audioFiles = 0;
        for (List<Entry> group : groups.values()) {
            audioFiles += group.size();
            for (Entry entry : group) audioBytes += Math.max(0, entry.size);
        }
        boolean eager = !mode.equals("library") && audioFiles <= EAGER_IMPORT_LIMIT && audioBytes <= EAGER_IMPORT_BYTES;
        NavigableMap<String, List<Entry>> subtitleIndex = new TreeMap<>();
        List<Entry> images = new ArrayList<>(), cues = new ArrayList<>();
        for (int i = 0; i < files.size(); i++) {
            Entry entry = files.get(i);
            entry.order = i;
            if (isSub(entry.name)) subtitleIndex.computeIfAbsent(stem(entry.name), key -> new ArrayList<>()).add(entry);
            else if (MediaFormats.image(entry.name)) images.add(entry);
            else if (MediaFormats.cue(entry.name)) cues.add(entry);
        }
        Map<String, List<Entry>> imagesByWork = new HashMap<>();
        for (Entry image : images) {
            String parent = parentDirectory(image.relative);
            String owner = mode.equals("library") ? workDirectory(parent) : "";
            String group = owner;
            while (!group.isEmpty() && !groups.containsKey(group)) group = parentDirectory(group);
            if (group.isEmpty() && !owner.isEmpty()) continue;
            if (groups.containsKey(group) && (group.equals(parent) || coverPriority(image) == 0)) {
                imagesByWork.computeIfAbsent(group, key -> new ArrayList<>()).add(image);
            }
        }
        for (List<Entry> candidates : imagesByWork.values()) {
            candidates.sort(Comparator.comparingInt(LibraryStore::coverPriority)
                    .thenComparingInt(image -> image.relative.split("/").length));
        }
        prepareSourceIds(tree, groups.values());
        CueIndex cueIndex = cues.isEmpty() ? null : new CueIndex(cues, files, groups);
        List<JSONObject> imported=new ArrayList<>();
        for(Map.Entry<String,List<Entry>> group:groups.entrySet()){
            String name=group.getKey().isEmpty()?rootName:group.getKey().substring(group.getKey().lastIndexOf('/')+1);
            JSONArray tracks=new JSONArray();String artwork="",album="",artist="";
            Set<String> trackIds = new HashSet<>();
            String projectPrefix=group.getKey().isEmpty()?"":group.getKey()+"/";
            for(Entry e:group.getValue()){
                String source = e.sourceId;
                String title=e.name.replaceFirst("\\.[^.]+$","");
                long duration=0;
                JSONObject audioInfo=new JSONObject();String mediaError="";
                if (eager) {
                    String filenameTitle = title;
                    MediaMetadataRetriever meta=new MediaMetadataRetriever();
                    try {
                        meta.setDataSource(context,e.uri);
                        String read=meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);if(read!=null&&!read.trim().isEmpty())title=read;
                        read=meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);if(read!=null)duration=Long.parseLong(read);
                        if(album.isEmpty()){read=meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);if(read!=null)album=read;}
                        if(artist.isEmpty()){read=meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);if(read!=null)artist=read;}
                    }catch(Exception ignored){}finally{try{meta.release();}catch(Exception ignored){}}
                    try{audioInfo=MediaTools.probe(context,e.uri);if(duration<=0)duration=audioInfo.optLong("duration");if(title.equals(filenameTitle)&&!audioInfo.optString("title").isEmpty())title=audioInfo.optString("title");if(album.isEmpty())album=audioInfo.optString("album");if(artist.isEmpty())artist=audioInfo.optString("artist");}catch(Exception ex){if(duration<=0)mediaError=ex.getMessage();}
                }
                JSONArray subs=new JSONArray();
                List<Entry> matching=matchingSubtitles(subtitleIndex,e,projectPrefix,mode.equals("library"));
                for(Entry s:matching)subs.put(obj("id",id(s.uri.toString()),"name",s.name,"uri",s.uri.toString(),"format",s.name.substring(s.name.lastIndexOf('.')+1),"language",s.name.matches("(?i).*(?:\\.zh(?:[.-]|$)|中文|中字|简中|繁中|\\.chs\\.).*")?"zh":s.name.contains(".mimi.bilingual")?"bilingual":s.name.contains(".mimi.original")?"original":""));
                String folder=e.relative.substring(0,e.relative.lastIndexOf('/')+1);if(!group.getKey().isEmpty()&&folder.startsWith(group.getKey()+"/"))folder=folder.substring(group.getKey().length()+1);
                String tid = trackIds.add(source) ? source : id(source+"#"+e.relative);
                tracks.put(obj("id",tid,"sourceId",source,"name",e.name,"title",title,"uri",e.uri.toString(),"parentUri",e.parent.toString(),"relative",e.relative,"size",e.size,"modified",e.modified,"folder",folder,"duration",duration,"subtitles",subs,"audioInfo",audioInfo,"mediaError",mediaError,"format",MediaFormats.extension(e.name).toUpperCase(Locale.ROOT)));
            }
            if (cueIndex != null) {
                List<CueReference> references = cueIndex.take(group.getKey());
                if (!references.isEmpty()) tracks = expandCueTracks(tracks, references, issues);
            }
            tracks = mainTracksFirst(tracks);
            for(int n=0;n<tracks.length();n++){JSONObject item=tracks.optJSONObject(n);if(!item.optString("mediaError").isEmpty())addIssue(issues,item.optString("relative"),item.optString("mediaError"));}
            if (!album.trim().isEmpty() && (mode.equals("single") || !archiveSource.isEmpty()
                    || MEDIA_SECTION.matcher(sectionName(name)).matches())
                    && !MEDIA_SECTION.matcher(sectionName(album)).matches()) name = album.trim();
            String pid=id(identity+"#"+group.getKey());
            JSONObject existing = project(pid);
            String coverVersion = "";
            if (artwork.isEmpty()) {
                for (Entry image : imagesByWork.getOrDefault(group.getKey(), Collections.emptyList())) {
                    if (image.size >= 15 * 1024 * 1024) continue;
                    String version = image.modified > 0 && image.size > 0
                            ? id(importIdentity(image.uri.toString(), image.size, image.modified)) : "";
                    if (!version.isEmpty() && existing != null && version.equals(existing.optString("coverVersion"))
                            && cachedCoverExists(existing.optString("cover"))) {
                        artwork = existing.optString("cover");
                    } else {
                        try (InputStream in = context.getContentResolver().openInputStream(image.uri)) {
                            if (in != null) artwork = cover(readBytes(in, 15 * 1024 * 1024 + 1), "");
                        } catch (IOException | SecurityException unavailable) {
                            // Audio and subtitles are still usable when an individual cover is unavailable.
                        }
                    }
                    if (!artwork.isEmpty()) {
                        coverVersion = version;
                        break;
                    }
                }
            }
            if (!eager && existing != null) artist = existing.optString("artist");
            String category=(name+artist+rootName+group.getKey()).matches(".*(碧蓝航线|アズールレーン).*")?"碧蓝航线":"";
            if((name+artist+group.getKey()).contains("碧蓝航线"))category="碧蓝航线";
            if((tree+group.getKey()+name).matches(".*(東方|东方|こいし).*"))category="东方 Project";
            JSONArray groupIssues=new JSONArray();for(int n=0;n<issues.length();n++){JSONObject issue=issues.optJSONObject(n);if(group.getKey().isEmpty()||issue.optString("name").startsWith(group.getKey()+"/"))groupIssues.put(issue);}
            imported.add(obj("id",pid,"kind","asmr","name",name,"root",tree.toString(),"archiveUri",archiveSource,"group",group.getKey(),"importMode",mode,"cover",artwork,"coverVersion",coverVersion,"artist",artist,"category",category,"tracks",tracks,"importIssues",groupIssues));
        }
        synchronized (projectChanges) {
            synchronized (this) {
                String root = tree.toString();
                Map<String, List<JSONObject>> oldGroups = new HashMap<>();
                Map<String, JSONObject> oldById = new HashMap<>();
                Map<Set<String>, String> privateTrackSets = new HashMap<>(), privateSourceSets = new HashMap<>();
                for (int i = 0; i < projects().length(); i++) {
                    JSONObject previous = projects().optJSONObject(i);
                    String previousId = previous.optString("id");
                    oldById.put(previousId, previous);
                    if (isPrivateProject(previous) && previous.optString("remoteOrigin").isEmpty()) {
                        Set<String> oldTracks = trackIds(previous), oldSources = sourceKeys(previous);
                        if (!oldTracks.isEmpty()) privateTrackSets.putIfAbsent(oldTracks, previousId);
                        if (!oldSources.isEmpty()) privateSourceSets.putIfAbsent(oldSources, previousId);
                    }
                    if (mode.equals("library") && root.equals(previous.optString("root"))
                            && mode.equals(previous.optString("importMode"))) {
                        String normalized = workDirectory(previous.optString("group"));
                        oldGroups.computeIfAbsent(normalized, key -> new ArrayList<>()).add(previous);
                    }
                }
                JSONObject next = copyFields(data);
                JSONObject history = copyFields(data.optJSONObject("hiddenProjects"));
                put(next, "hiddenProjects", history);
                Set<String> replaced = new HashSet<>();
                List<JSONObject> updated = new ArrayList<>();
                for (JSONObject work : imported) {
                    String incoming = work.optString("id");
                    JSONObject prior = oldById.get(incoming);
                    List<JSONObject> matches = new ArrayList<>();
                    List<JSONObject> previousGroup = oldGroups.get(work.optString("group"));
                    if (previousGroup != null) {
                        Set<String> currentTracks = trackIds(work);
                        for (JSONObject previous : previousGroup) {
                            if (!Collections.disjoint(currentTracks, trackIds(previous))) matches.add(previous);
                        }
                    }
                    matches.sort(Comparator.comparingLong((JSONObject previous) -> previous.optLong("lastPlayed"))
                            .thenComparingInt(previous -> previous.optJSONArray("tracks").length()));
                    if (prior == null && !matches.isEmpty()) prior = matches.get(matches.size() - 1);
                    if (prior != null) put(work, "id", prior.optString("id"));
                    String projectId = work.optString("id");
                    boolean hidden = hasHiddenHistory(projectId);
                    if (!hidden) {
                        String exact = privateImportMatch(work, true);
                        if (exact.isEmpty() && prior == null) {
                            exact = privateSourceSets.getOrDefault(sourceKeys(work),
                                    privateTrackSets.getOrDefault(trackIds(work), ""));
                        }
                        if (!exact.isEmpty()) {
                            hidden = true;
                            if (prior == null) {
                                // An exact alias already has a retained source in the hidden library.
                                if (oldById.containsKey(exact)) continue;
                                put(work, "id", exact);
                                projectId = exact;
                            }
                        } else {
                            hidden = !privateImportMatch(work, false).isEmpty();
                        }
                    }
                    if (prior != null && !matches.contains(prior)) matches.add(0, prior);
                    boolean favorite = false;
                    for (JSONObject previous : matches) {
                        String oldId = previous.optString("id");
                        mergeExisting(work, previous);
                        favorite |= previous.optBoolean("favorite");
                        replaced.add(oldId);
                        if (hidden && !oldId.equals(projectId)) {
                            recordVisibility(history, previous, true);
                            put(history.optJSONObject(oldId), "mergedInto", projectId);
                        }
                    }
                    if (favorite) put(work, "favorite", true);
                    if (hidden) recordVisibility(history, work, true);
                    replaced.add(projectId);
                    updated.add(work);
                }
                JSONArray nextProjects = new JSONArray();
                for (int i = 0; i < projects().length(); i++) {
                    JSONObject existing = projects().optJSONObject(i);
                    String id = existing.optString("id");
                    boolean sameImport = root.equals(existing.optString("root")) && mode.equals(existing.optString("importMode"));
                    if (!replaced.contains(id) && (!sameImport || hasHiddenHistory(id))) nextProjects.put(existing);
                }
                for (JSONObject work : updated) nextProjects.put(work);
                put(next, "projects", nextProjects);
                saveProjectChange(next);
                return updated.size();
            }
        }
    }
    private Uri warmedSubtitleUri;
    private byte[] warmedSubtitle;
    void warmSubtitle(Uri uri, android.os.CancellationSignal request) {
        synchronized (this) { if (uri.equals(warmedSubtitleUri)) return; }
        try {
            byte[] bytes;
            if (RemoteLibrary.isRemote(uri)) {
                bytes = RemoteLibrary.get(context).subtitlePrefix(uri,request::isCanceled);
            } else {
                try (InputStream stream = context.getContentResolver().openInputStream(uri)) {
                    bytes = stream == null ? null : readBytes(stream,256*1024+1);
                }
            }
            synchronized (this) {
                if (!request.isCanceled() && bytes != null && bytes.length <= 256*1024) {
                    warmedSubtitleUri = uri;
                    warmedSubtitle = bytes;
                }
            }
        } catch (Exception ignored) { /* Read normally if a speculative read was interrupted. */ }
    }
    private synchronized byte[] takeSubtitle(Uri uri) {
        if (!uri.equals(warmedSubtitleUri)) return null;
        byte[] bytes = warmedSubtitle;
        warmedSubtitleUri = null;
        warmedSubtitle = null;
        return bytes;
    }

    public String readSubtitle(String pid,String tid,String subId) throws Exception {
        JSONObject t=track(pid,tid);if(t==null)throw new IOException("曲目不存在");JSONArray subs=t.optJSONArray("subtitles");JSONObject selected=null;
        for(int i=0;i<subs.length();i++)if(subs.optJSONObject(i).optString("id").equals(subId))selected=subs.optJSONObject(i);
        if(selected==null)throw new IOException("字幕不存在");
        Uri uri = Uri.parse(selected.optString("uri"));
        byte[] bytes = takeSubtitle(uri);
        if (bytes == null) try(InputStream in=RemoteLibrary.get(context).open(uri)){if(in==null)throw new IOException("无法读取字幕");bytes=readBytes(in,15*1024*1024+1);}
        if(bytes.length>15*1024*1024)throw new IOException("字幕文件超过 15 MB");
        String content=TextCodec.decode(bytes),format=selected.optString("format","vtt");
        boolean clip=t.has("clipStart")&&!selected.optBoolean("relative",false);
        List<SubtitleCodec.Cue> cues=SubtitleCodec.parse(content,format);
        if(clip){double start=t.optLong("clipStart")/1000.0,end=t.has("clipEnd")?t.optLong("clipEnd")/1000.0:Double.POSITIVE_INFINITY;List<SubtitleCodec.Cue> sliced=new ArrayList<>();for(SubtitleCodec.Cue c:cues)if(c.end>start&&c.start<end)sliced.add(new SubtitleCodec.Cue(Math.max(0,c.start-start),Math.min(end,c.end)-start,c.text));cues=sliced;}
        return SubtitleCodec.vtt(cues,false);
    }
    public JSONObject subtitlePayload(String pid,String tid,String subId) throws Exception {
        String content=readSubtitle(pid,tid,subId);JSONObject result=obj("content",content);JSONObject track=track(pid,tid);JSONArray subs=track.optJSONArray("subtitles");
        for(int i=0;subs!=null&&i<subs.length();i++){JSONObject sub=subs.getJSONObject(i);String job=sub.optString("jobId");if(sub.optString("id").equals(subId)&&sub.optString("language").equals("bilingual")&&sub.optBoolean("generated")&&job.matches("[a-f0-9]{24}")){JSONObject saved=SubtitleJobs.readJson(new File(context.getFilesDir(),"subtitle-jobs/"+job+"/result.json"));if(saved!=null)put(result,"cues",saved.optJSONArray("cues"));}}
        return result;
    }

    private static void addIssue(JSONArray issues,String name,String reason){for(int i=0;i<issues.length();i++)if(issues.optJSONObject(i).optString("name").equals(name)&&issues.optJSONObject(i).optString("reason").equals(reason))return;issues.put(obj("name",name,"reason",reason));}
    private CueSheet readCue(Entry entry) {
        try (InputStream in = context.getContentResolver().openInputStream(entry.uri)) {
            return in == null ? null : CueSheet.parse(TextCodec.decode(readBytes(in, 2 * 1024 * 1024)));
        } catch (Exception ignored) {
            return null;
        }
    }

    private String missingCueAudio(List<Entry> files) {
        Set<String> available = new HashSet<>();
        for (Entry entry : files) available.add(entry.relative.toLowerCase(Locale.ROOT));
        for (Entry entry : files) {
            if (!MediaFormats.cue(entry.name)) continue;
            CueSheet sheet = readCue(entry);
            if (sheet == null) continue;
            for (CueSheet.Track track : sheet.tracks) {
                if (track.file.length() > 512 || !isAudio(track.file)) continue;
                String source = CueSheet.resolve(entry.relative, track.file);
                if (source != null && !available.contains(source.toLowerCase(Locale.ROOT))) return track.file;
            }
        }
        return "";
    }

    private static final Pattern CUE_SUBTITLE_NUMBER = Pattern.compile("(?i)\\.cue(\\d+)\\.mimi\\.");

    private static final class CueReference {
        final Entry sheet;
        final String relative, file, title;
        final int number;
        final long startMs, endMs;

        CueReference(Entry sheet, String relative, CueSheet.Track track) {
            this.sheet = sheet;
            this.relative = relative;
            file = track.file;
            title = track.title;
            number = track.number;
            startMs = track.startMs;
            endMs = track.endMs;
        }
    }

    private final class CueIndex {
        private final Map<String, Set<String>> owners = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        private final Map<String, List<CueReference>> remaining = new HashMap<>();
        private List<Entry> unread;
        private boolean firstWork = true;
        private boolean recovered;

        CueIndex(List<Entry> cues, List<Entry> files, Map<String, List<Entry>> groups) {
            unread = cues;
            for (Map.Entry<String, List<Entry>> group : groups.entrySet()) {
                remaining.put(group.getKey(), new ArrayList<>());
                for (Entry file : group.getValue()) {
                    owners.computeIfAbsent(file.relative, path -> new LinkedHashSet<>()).add(group.getKey());
                }
            }
            // A reference to an existing non-audio file is ignored, while a missing file is reported.
            for (Entry file : files) owners.putIfAbsent(file.relative, Collections.emptySet());
        }

        List<CueReference> take(String group) {
            // A provider may temporarily refuse an open. Retry those sheets when processing the next work.
            List<Entry> failed = null;
            for (Entry entry : unread) {
                CueSheet sheet = readCue(entry);
                if (sheet == null) {
                    if (failed == null) failed = new ArrayList<>();
                    failed.add(entry);
                } else {
                    index(entry, sheet, remaining.get(group));
                    if (!firstWork) recovered = true;
                }
            }
            if (!unread.isEmpty() && failed == null) owners.clear();
            unread = failed == null ? Collections.emptyList() : failed;
            firstWork = false;
            List<CueReference> result = remaining.remove(group);
            if (recovered) result.sort(Comparator.comparingInt(ref -> ref.sheet.order));
            return result;
        }

        private void index(Entry entry, CueSheet sheet, List<CueReference> current) {
            Set<String> reported = new HashSet<>();
            String lastFile = null, relative = null;
            Set<String> matching = null;
            for (CueSheet.Track track : sheet.tracks) {
                if (!track.file.equals(lastFile)) {
                    lastFile = track.file;
                    relative = CueSheet.resolve(entry.relative, track.file);
                    matching = relative == null ? null : owners.get(relative);
                }
                if (matching == null) {
                    // All escaped paths share one diagnostic. Missing files are identified by the written FILE name.
                    if (reported.add(relative == null ? null : track.file)) current.add(new CueReference(entry, relative, track));
                    continue;
                }
                for (String group : matching) {
                    List<CueReference> target = remaining.get(group);
                    if (target != null) target.add(new CueReference(entry, relative, track));
                }
            }
        }
    }

    private JSONArray expandCueTracks(JSONArray originals, List<CueReference> references, JSONArray issues) throws Exception {
        Map<String,List<JSONObject>> replacements=new HashMap<>();
        Set<String> durationAttempts = new HashSet<>();
        Map<String, JSONObject> sources = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 0; i < originals.length(); i++) {
            JSONObject source = originals.getJSONObject(i);
            sources.putIfAbsent(source.getString("relative"), source);
        }
        for (CueReference cue : references) {
            JSONObject source = cue.relative == null ? null : sources.get(cue.relative);
            if (source == null) {
                addIssue(issues, cue.sheet.relative, cue.relative == null
                        ? "CUE 引用了作品目录之外的文件" : "CUE 找不到音频：" + cue.file);
                continue;
            }
            String key = source.optString("id");
            List<JSONObject> chapters = replacements.computeIfAbsent(key, k -> new ArrayList<>());
            // Alternate cue sheets must not duplicate the same album in the queue.
            if (!chapters.isEmpty() && !chapters.get(0).optString("cueSource").equals(cue.sheet.relative)) continue;
            if (cue.endMs < 0 && source.optLong("duration") <= 0 && durationAttempts.add(key)) {
                try {
                    JSONObject info = MediaTools.probe(context, Uri.parse(source.getString("uri")));
                    put(source, "duration", info.optLong("duration"));
                    put(source, "audioInfo", info);
                } catch (IOException failure) {
                    addIssue(issues, cue.sheet.relative, failure.getMessage());
                }
            }
            long end = cue.endMs >= 0 ? cue.endMs : source.optLong("duration");
            if (end <= cue.startMs) continue;
            JSONObject track = new JSONObject(source.toString());
            put(track, "id", id(key + "#" + cue.sheet.relative + "#" + cue.startMs));
            put(track, "title", cue.title);
            put(track, "name", String.format(Locale.ROOT, "%02d · %s", cue.number, cue.title));
            put(track, "clipStart", cue.startMs);
            put(track, "clipEnd", end);
            put(track, "duration", end - cue.startMs);
            put(track, "cueSource", cue.sheet.relative);
            put(track, "cueNumber", cue.number);
            put(track, "sourceName", source.optString("name"));
            JSONArray selectedSubs = new JSONArray();
            JSONArray sourceSubs = source.getJSONArray("subtitles");
            for (int n = 0; n < sourceSubs.length(); n++) {
                JSONObject sub = new JSONObject(sourceSubs.getJSONObject(n).toString());
                java.util.regex.Matcher number = CUE_SUBTITLE_NUMBER.matcher(sub.optString("name"));
                if (number.find()) {
                    if (Integer.parseInt(number.group(1)) != cue.number) continue;
                    put(sub, "relative", true);
                }
                selectedSubs.put(sub);
            }
            put(track, "subtitles", selectedSubs);
            chapters.add(track);
        }
        JSONArray result = new JSONArray();
        for (int i = 0; i < originals.length(); i++) {
            JSONObject source = originals.getJSONObject(i);
            List<JSONObject> chapters = replacements.get(source.optString("id"));
            if (chapters == null) result.put(source);
            else for (JSONObject chapter : chapters) result.put(chapter);
        }
        return result;
    }

    public synchronized void attachGenerated(String pid,String tid,JSONObject subtitle) throws Exception {
        attachGeneratedBatch(pid,tid,new JSONArray().put(subtitle),subtitle.optString("id"));
    }
    public synchronized void attachGeneratedBatch(String pid,String tid,JSONArray generated,String selected) throws Exception {
        JSONObject track=track(pid,tid);if(track==null)throw new IOException("曲目已从资料库移除");
        invalidatePlaybackQueue(pid);
        JSONArray subs=track.optJSONArray("subtitles");if(subs==null){subs=new JSONArray();put(track,"subtitles",subs);}
        for(int j=0;j<generated.length();j++){JSONObject subtitle=generated.getJSONObject(j);boolean exists=false;for(int i=0;i<subs.length();i++)if(subs.getJSONObject(i).optString("id").equals(subtitle.optString("id"))){subs.put(i,subtitle);exists=true;break;}if(!exists)subs.put(subtitle);}
        put(track,"selectedSub",selected);writeLibrary();notifyContentChanged(pid,tid);
    }
    public synchronized void useConverted(String pid,String tid,File file,JSONObject info) throws Exception {
        JSONObject track=track(pid,tid);if(track==null)throw new IOException("曲目已移除");
        invalidatePlaybackQueue(pid);
        if(!track.has("originalUri")){put(track,"originalUri",track.optString("uri"));put(track,"originalAudioInfo",track.optJSONObject("audioInfo"));put(track,"sourceFormat",track.optString("format"));}
        put(track,"uri",Uri.fromFile(file).toString());put(track,"audioInfo",info);put(track,"format","FLAC");put(track,"mediaError","");put(track,"converted",true);writeLibrary();notifyContentChanged(pid,tid);
    }
    static String audioFingerprint(JSONObject track){return id(track.optString("originalUri",track.optString("uri"))+"#"+track.optLong("size")+"#"+track.optLong("modified"));}
    JSONObject audioDetails(String projectId, String trackId) throws Exception {
        JSONObject current = track(projectId, trackId);
        if (current == null) throw new IOException("曲目不存在");
        JSONObject stored = current.optJSONObject("audioInfo");
        if (stored != null && !stored.optString("codec").isEmpty()) return stored;
        String uri = current.getString("uri");
        String key = uri + "\n" + audioFingerprint(current) + "\n" + current.optString("sourceId");
        JSONObject cached = audioDetails.get(key);
        if (cached != null) return cached;
        JSONObject info = MediaTools.probe(context, Uri.parse(uri));
        audioDetails.put(key, info);
        return info;
    }
    static String sourceFingerprint(JSONObject track){return id(audioFingerprint(track)+"#"+track.optLong("clipStart")+"#"+track.optLong("clipEnd"));}
    private static boolean unchangedSource(JSONObject prior,JSONObject current){if(!prior.has("size")||!prior.has("modified"))return prior.optString("id").equals(current.optString("id"))&&prior.optString("originalUri",prior.optString("uri")).equals(current.optString("originalUri",current.optString("uri")));return sourceFingerprint(prior).equals(sourceFingerprint(current));}
    static JSONObject findTrack(JSONObject project,String id){JSONArray tracks=project.optJSONArray("tracks");for(int i=0;tracks!=null&&i<tracks.length();i++)if(tracks.optJSONObject(i).optString("id").equals(id))return tracks.optJSONObject(i);return null;}
    private void mergeExisting(JSONObject incoming,JSONObject old) throws Exception {
        boolean sameProject = old.optString("id").equals(incoming.optString("id"));
        if (old.has("catalog") && (sameProject || !incoming.has("catalog"))) {
            put(incoming, "catalog", copyFields(old.optJSONObject("catalog")));
        }
        boolean useResume = old.has("resume") && old.optLong("lastPlayed") >= incoming.optLong("lastPlayed");
        if (useResume) {
            JSONObject resume = copyFields(old.optJSONObject("resume"));
            put(resume, "projectId", incoming.optString("id"));
            put(incoming, "resume", resume);
            put(incoming, "lastPlayed", old.optLong("lastPlayed"));
        }
        JSONArray tracks=incoming.getJSONArray("tracks");
        Map<String, JSONObject> oldTracks = new HashMap<>();
        JSONArray previousTracks = old.optJSONArray("tracks");
        for (int i = 0; previousTracks != null && i < previousTracks.length(); i++) {
            JSONObject previousTrack = previousTracks.getJSONObject(i);
            oldTracks.put(previousTrack.optString("id"), previousTrack);
        }
        for(int i=0;i<tracks.length();i++){
            JSONObject current=tracks.getJSONObject(i),prior=oldTracks.get(current.optString("id"));if(prior==null)continue;
            if (prior.has("displayTitle") && (sameProject || !current.has("displayTitle"))) {
                put(current, "displayTitle", prior.optString("displayTitle"));
            }
            put(current,"delay",prior.optDouble("delay",0));put(current,"selectedSub",prior.optString("selectedSub",""));
            boolean unchanged = unchangedSource(prior, current);
            if (unchanged && current.optLong("duration") <= 0 && prior.optLong("duration") > 0) {
                for (String field : new String[]{"title","duration","mediaError"}) put(current,field,prior.opt(field));
                JSONObject original = prior.optJSONObject(prior.optBoolean("converted") ? "originalAudioInfo" : "audioInfo");
                if (original != null) put(current,"audioInfo",original);
            }
            if(prior.optBoolean("converted")&&unchanged&&new File(Uri.parse(prior.optString("uri")).getPath()).isFile())for(String field:new String[]{"uri","audioInfo","format","originalUri","originalAudioInfo","sourceFormat","converted"})put(current,field,prior.opt(field));
            JSONArray subs=current.getJSONArray("subtitles"),previous=prior.optJSONArray("subtitles");
            if(unchanged)for(int j=0;previous!=null&&j<previous.length();j++){JSONObject sub=previous.getJSONObject(j);if(!sub.optBoolean("generated"))continue;boolean exists=false;for(int k=0;k<subs.length();k++)if(subs.getJSONObject(k).optString("id").equals(sub.optString("id")))exists=true;if(!exists)subs.put(sub);}
            String selected=current.optString("selectedSub");boolean valid=selected.isEmpty()||selected.equals("off")||(selected.equals("embedded")&&MediaFormats.container(current.optString("format")));for(int j=0;j<subs.length();j++)if(subs.getJSONObject(j).optString("id").equals(selected))valid=true;if(!valid)put(current,"selectedSub","");
        }
        JSONObject resume=incoming.optJSONObject("resume");if(useResume&&resume!=null&&findTrack(incoming,resume.optString("trackId"))==null){
            JSONObject previous=findTrack(old,resume.optString("trackId")),replacement=null;long position=0;
            if(previous!=null){String source=previous.optString("originalUri",previous.optString("uri"));long absolute=previous.optLong("clipStart")+resume.optLong("position");for(int i=0;i<tracks.length();i++){JSONObject candidate=tracks.getJSONObject(i);long start=candidate.optLong("clipStart"),end=candidate.optLong("clipEnd",candidate.optLong("duration"));if(candidate.optString("originalUri",candidate.optString("uri")).equals(source)&&absolute>=start&&absolute<end){replacement=candidate;position=absolute-start;break;}}}
            if(replacement==null&&tracks.length()>0)replacement=tracks.getJSONObject(0);
            if(replacement!=null){JSONObject mapped=obj("projectId",incoming.optString("id"),"trackId",replacement.optString("id"),"position",position);put(incoming,"resume",mapped);}else incoming.remove("resume");
        }
    }
    public synchronized void restoreOriginal(String pid,String tid) throws Exception {
        JSONObject track=track(pid,tid);if(track==null||!track.has("originalUri"))throw new IOException("当前使用的是原始音频");
        invalidatePlaybackQueue(pid);
        put(track,"uri",track.optString("originalUri"));put(track,"format",track.optString("sourceFormat"));put(track,"audioInfo",track.optJSONObject("originalAudioInfo"));put(track,"converted",false);writeLibrary();notifyContentChanged(pid,tid);
    }
}
