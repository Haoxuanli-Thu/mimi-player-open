package app.mimi.player;

import android.app.PendingIntent;
import android.content.Intent;
import android.net.Uri;
import android.os.*;
import androidx.core.content.FileProvider;
import androidx.media3.common.*;
import androidx.media3.session.*;
import org.json.*;
import java.time.LocalDate;
import java.util.*;

public final class PlaybackService extends MediaSessionService {
    private static final long MIN_PLAY_MS = 1000;
    static volatile PlaybackService instance;
    private boolean destroyed;
    private static final java.util.concurrent.CopyOnWriteArraySet<Runnable> readyListeners=new java.util.concurrent.CopyOnWriteArraySet<>();
    static void onReady(Runnable listener) {readyListeners.add(listener);}
    static void removeReadyListener(Runnable listener) {readyListeners.remove(listener);}
    private final java.util.concurrent.ExecutorService persistence=java.util.concurrent.Executors.newSingleThreadExecutor();

    private MediaSession session;
    Player player;
    private LibraryStore store;
    private ListeningStats stats;
    private String listeningTrack = "";
    private long sampleAt, samplePosition, pendingListening, listeningDay;
    private boolean listeningHidden;
    private String listeningWork = "";
    private long workListening;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private long savedAt=0;
    private long sleepDeadline;
    private int sleepMinutes;
    long abA=-1,abB=-1;
    String error="";
    private String previousMediaId = "";
    private String queueProject = "";
    private long queueRevision = -1;
    private Map<String, Integer> queuePositions = Collections.emptyMap();
    private boolean ambientQueue;
    private final Runnable tick=new Runnable(){public void run(){
        if(player!=null){
            if (player.isPlaying()) sampleListening();
            if (sleepDeadline > 0 && SystemClock.elapsedRealtime() >= sleepDeadline) {
                sleepDeadline = 0;
                player.pause();
                remember();
                sleepMinutes = 0;
                persistence.execute(() -> store.saveSleepTimer(0,0));
            }
            if(abA>=0&&abB>abA&&player.isPlaying()&&player.getCurrentPosition()>=abB)player.seekTo(abA);
            if(player.isPlaying()&&System.currentTimeMillis()-savedAt>4000)remember();
        }
        handler.postDelayed(this,200);
    }};
    @Override public void onCreate(){
        super.onCreate();
        player=new VlcAudioPlayer(this);
        PendingIntent activity=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        session=new MediaSession.Builder(this,player).setSessionActivity(activity).setCallback(new MediaSession.Callback() {
            @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
            @Override public MediaSession.ConnectionResult onConnect(MediaSession session, MediaSession.ControllerInfo controller) {
                Player.Commands commands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                        .remove(Player.COMMAND_SET_MEDIA_ITEM).remove(Player.COMMAND_CHANGE_MEDIA_ITEMS).build();
                return new MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailablePlayerCommands(commands).build();
            }
        }).build();
        player.addListener(new Player.Listener(){
            @Override public void onIsPlayingChanged(boolean playing) {
                if (playing || !listeningTrack.isEmpty()) sampleListening();
                if (!playing) resetListeningSample();
                remember();
            }
            @Override public void onMediaItemTransition(MediaItem item, int reason) {
                resetListeningSample();
                MediaItem current = internalItem();
                String mediaId = current == null ? "" : current.mediaId;
                if (!previousMediaId.equals(mediaId)) { abA = -1; abB = -1; error = ""; }
                previousMediaId = mediaId;
                remember();
            }
            @Override public void onPositionDiscontinuity(Player.PositionInfo before, Player.PositionInfo after, int reason) {
                resetListeningSample();
            }
            @Override public void onPlaybackParametersChanged(PlaybackParameters parameters) { resetListeningSample(); }
            @Override public void onPlayerError(PlaybackException e){error=e.getMessage()==null?"音频无法播放":e.getMessage();remember();}
            @Override public void onPlayerErrorChanged(PlaybackException current) {
                if (current == null) error = "";
            }
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_ENDED) {
                    resetWorkListening();
                    remember();
                }
            }
        });
        queueBuilder.execute(() -> {
            LibraryStore library=LibraryStore.get(this);
            ListeningStats listening=ListeningStats.get(this);
            JSONObject last=library.last();
            long remaining=library.sleepUntil()-System.currentTimeMillis();
            float speed=(float)Math.max(0.5,Math.min(2,library.speed()));
            int repeat=library.repeat();
            float volume=library.volume(false);
            handler.post(() -> {
                if(destroyed)return;
                store=library;stats=listening;
                if(remaining>0)sleepDeadline=SystemClock.elapsedRealtime()+Math.max(0,library.sleepUntil()-System.currentTimeMillis());
                player.setRepeatMode(repeat);player.setPlaybackSpeed(speed);player.setVolume(volume);
                sleepMinutes=library.sleepMinutes();
                instance=this;
                if(last!=null) {
                    boolean requestedPlay=player.getPlayWhenReady();
                    loadAsync(last.optString("projectId"),last.optString("trackId"),last.optLong("position"),
                            requestedPlay,requestedPlay,() -> instance==this,failure -> {});
                }
                for(Runnable listener:readyListeners)listener.run();
                handler.post(tick);
            });
        });
    }

    private void resetListeningSample() {
        flushListening();
        listeningTrack = "";
    }

    private void resetWorkListening() {
        resetListeningSample();
        listeningWork = "";
        workListening = 0;
    }

    void flushListening() {
        flushListening(false);
    }

    private void flushListening(boolean newWorkPlay) {
        if (pendingListening == 0 || stats == null) return;
        stats.record(listeningHidden, listeningDay, listeningTrack, pendingListening, newWorkPlay);
        pendingListening = 0;
    }

    private void sampleListening() {
        if (store == null) return;
        String track = currentMediaId();
        int separator = track.indexOf(':');
        if (separator < 1) return;
        long now = SystemClock.elapsedRealtime();
        long position = player.getCurrentPosition();
        if (position < 0) return;
        long elapsed = now - sampleAt;
        long advance = position - samplePosition;
        if (track.equals(listeningTrack) && elapsed <= 1500) {
            if (advance == 0) return;
            float speed = player.getPlaybackParameters().speed;
            if (advance > 0 && advance <= (elapsed + 250) * speed) {
                long day = LocalDate.now().toEpochDay();
                String work = track.substring(0, separator);
                boolean hidden = store.isHidden(work);
                if (day != listeningDay || hidden != listeningHidden) flushListening();
                listeningDay = day;
                listeningHidden = hidden;
                long heard = Math.min(elapsed, Math.round(advance / (double) speed) + 150);
                pendingListening += heard;
                if (!work.equals(listeningWork)) {
                    listeningWork = work;
                    workListening = 0;
                }
                boolean alreadyCounted = workListening >= MIN_PLAY_MS;
                workListening += heard;
                boolean newWorkPlay = !alreadyCounted && workListening >= MIN_PLAY_MS;
                if (newWorkPlay || pendingListening >= 5000) flushListening(newWorkPlay);
            }
        } else flushListening();
        listeningTrack = track;
        sampleAt = now;
        samplePosition = position;
    }
    void load(String pid,String tid,long position,boolean play) throws Exception {
        load(pid,tid,position,play,true);
    }

    void prepareLocalTrack(String projectId, String trackId) {
        JSONObject project = store.project(projectId);
        JSONObject track = project == null ? null : LibraryStore.findTrack(project, trackId);
        if (track == null) {
            clearLocalTrackPreparation();
            return;
        }
        Uri reference = Uri.parse(track.optString("uri"));
        // Opening a remote album or work: set up the tunnel and TLS now instead of when play is pressed.
        if (RemoteLibrary.isRemote(reference)) RemoteLibrary.get(this).prewarm();
        String format = track.optString("format");
        JSONObject info = track.optJSONObject("audioInfo");
        String codec = info == null ? "" : info.optString("codec");
        if (MediaFormats.container(format) || !track.optBoolean("converted") && CompatibleAudio.required(codec, format)) {
            clearLocalTrackPreparation();
            return;
        }
        ((VlcAudioPlayer) player).prepareLocalInput(projectId + ":" + trackId, Uri.parse(track.optString("uri")), format);
    }

    void clearLocalTrackPreparation() {
        if (player instanceof VlcAudioPlayer) ((VlcAudioPlayer) player).clearLocalInput();
    }

    private final java.util.concurrent.ExecutorService queueBuilder = java.util.concurrent.Executors.newSingleThreadExecutor();
    private int loadGeneration;

    private static final class QueuePlan {
        final List<MediaItem> items;
        final Map<String,Integer> positions;
        final boolean ambient;
        final long revision;
        QueuePlan(List<MediaItem> items, Map<String,Integer> positions, boolean ambient, long revision) {
            this.items=items; this.positions=positions; this.ambient=ambient; this.revision=revision;
        }
    }

    /** Controller and renderer mutations stay on the player looper. Files and metadata are read on queueBuilder. */
    private String selectingProject = "";

    void loadAsync(String pid, String tid, long position, boolean play, boolean prepare,
            java.util.function.BooleanSupplier allowed, java.util.function.Consumer<Exception> finished) {
        final int token=++loadGeneration;
        if (!allowed.getAsBoolean()) { finished.accept(new java.io.IOException(HiddenAccess.UNAVAILABLE)); return; }
        long revision = store.watchPlaybackQueue(pid);
        if (reuseQueue(pid,tid,position,play,prepare,revision)) { finished.accept(null); return; }
        VlcAudioPlayer engine = (VlcAudioPlayer) player;
        if (!engine.selectingQueue()) remember();
        selectingProject = pid;
        engine.beginQueueSelection(play);
        queueBuilder.execute(() -> {
            try {
                QueuePlan plan;
                synchronized(store) {
                    plan = buildQueue(pid,revision);
                }
                handler.post(() -> {
                    if (instance!=this || token!=loadGeneration || !engine.selectingQueue() || !allowed.getAsBoolean()) {
                        if (instance==this && token==loadGeneration && engine.selectingQueue()) player.stop();
                        finished.accept(new java.util.concurrent.CancellationException()); return;
                    }
                    boolean requested = player.getPlayWhenReady();
                    if(store.watchPlaybackQueue(pid)!=plan.revision) {
                        loadAsync(pid,tid,position,requested,prepare,allowed,finished);return;
                    }
                    try {installQueue(plan,pid,tid,position,requested,prepare || requested);finished.accept(null);}
                    catch(Exception failure){player.stop();finished.accept(failure);}
                });
            } catch(Exception failure){handler.post(() -> {
                if (instance==this && token==loadGeneration) player.stop();
                finished.accept(failure);
            });}
        });
    }

    // Synchronous package entry retained for the existing playback/codec instrumentation fixtures.
    private void load(String pid, String tid, long position, boolean play, boolean prepare) throws Exception {
        ++loadGeneration;
        long revision = store.watchPlaybackQueue(pid);
        if(!reuseQueue(pid,tid,position,play,prepare,revision)) {
            QueuePlan plan;
            synchronized(store){plan=buildQueue(pid,revision);}
            installQueue(plan,pid,tid,position,play,prepare);
        }
    }
    private boolean reuseQueue(String pid,String tid,long position,boolean play,boolean prepare,long revision) {
        Integer existingIndex = queuePositions.get(tid);
        if (!((VlcAudioPlayer) player).selectingQueue() && queueProject.equals(pid) && revision == queueRevision && existingIndex != null
                && player.getMediaItemCount() == queuePositions.size()) {
            if (play && position == 0 && existingIndex == 0) resetWorkListening();
            remember();
            error = ""; abA = -1; abB = -1;
            if (!play) player.pause();
            player.seekTo(existingIndex, Math.max(0, position));
            if (prepare && player.getPlaybackState() == Player.STATE_IDLE) player.prepare();
            player.setPlayWhenReady(play);
            remember();
            return true;
        }

        return false;
    }
    private QueuePlan buildQueue(String pid,long revision) throws Exception {
        JSONObject p=store.project(pid);
        if(p==null)throw new Exception("作品不存在");
        JSONArray tracks=p.optJSONArray("tracks");
        List<MediaItem> queue=new ArrayList<>(tracks.length());
        Map<String, Integer> positions = new HashMap<>();
        JSONObject catalog = p.optJSONObject("catalog");
        String title = catalog == null ? "" : catalog.optString("shortTitle");
        if (title.isEmpty() && catalog != null) title = catalog.optString("titleZh");
        MediaMetadata.Builder metadata = new MediaMetadata.Builder()
                .setAlbumTitle(title.isEmpty() ? p.optString("name") : title)
                .setArtist(p.optString("artist",p.optString("name")));
        String cover = p.optString("cover");
        if (!cover.isEmpty() && !store.isHidden(pid)) {
            String name = cover.substring(cover.lastIndexOf('/') + 1);
            java.io.File file = new java.io.File(getFilesDir(), "covers/" + name);
            if (file.isFile()) {
                try {
                    // The media session loads its bitmap independently of opening the audio.
                    metadata.setArtworkUri(FileProvider.getUriForFile(this, BuildConfig.APPLICATION_ID + ".files", file));
                } catch (IllegalArgumentException ignored) {}
            }
        }
        MediaItem.Builder item = new MediaItem.Builder();
        MediaItem.ClippingConfiguration.Builder clip = new MediaItem.ClippingConfiguration.Builder();
        for(int i=0;i<tracks.length();i++){
            JSONObject t=tracks.optJSONObject(i);
            String trackId = t.optString("id");
            positions.put(trackId, i);
            String trackTitle = t.optString("displayTitle");
            Bundle extra = new Bundle(8);
            long duration = t.optLong("duration");
            extra.putLong("durationMs", duration > 0 ? duration : C.TIME_UNSET);
            JSONObject info=t.optJSONObject("audioInfo");
            String codec = info == null ? "" : info.optString("codec");
            String format = t.optString("format");
            boolean convert = !t.optBoolean("converted") && CompatibleAudio.required(codec, format);
            JSONArray subtitles = t.optJSONArray("subtitles");
            String selected = t.optString("selectedSub");
            for (int subIndex=0; subtitles!=null && subIndex<subtitles.length(); subIndex++) {
                JSONObject sub = subtitles.getJSONObject(subIndex);
                if (selected.isEmpty() || selected.equals(sub.optString("id"))) {
                    extra.putString("subtitleUri",sub.optString("uri"));
                    break;
                }
            }
            extra.putString("format",format.toUpperCase(java.util.Locale.ROOT));
            long sourceDuration = t.optLong("sourceDuration",t.has("clipStart") ? 0 : duration);
            extra.putLong("sourceDurationMs", sourceDuration);
            long bitrate = info == null ? 0 : info.optLong("bitrate");
            extra.putLong("bytesPerSecond",sourceDuration > 0 ? Math.round(t.optLong("size")*1000.0/sourceDuration) : bitrate/8);
            extra.putBoolean("container", MediaFormats.container(format));
            extra.putBoolean("preferVideoDecoder", MediaFormats.preferVideoDecoder(format));
            extra.putBoolean("convertBeforePlayback", convert);
            if (convert) extra.putString("audioIdentity", LibraryStore.audioFingerprint(t));
            metadata.setTitle(trackTitle.isEmpty() ? t.optString("title") : trackTitle).setExtras(extra);
            MediaItem.ClippingConfiguration range = t.has("clipStart")
                    ? clip.setStartPositionMs(t.optLong("clipStart")).setEndPositionMs(t.optLong("clipEnd", C.TIME_END_OF_SOURCE)).build()
                    : MediaItem.ClippingConfiguration.UNSET;
            queue.add(item.setMediaId(pid + ":" + trackId).setUri(Uri.parse(t.optString("uri")))
                    .setMediaMetadata(metadata.build()).setClippingConfiguration(range).build());
        }
        return new QueuePlan(queue,positions,"ambient".equals(p.optString("kind")),revision);
    }
    private void installQueue(QueuePlan prepared,String pid,String tid,long position,boolean play,boolean prepare) throws Exception {
        Map<String,Integer> positions=prepared.positions;
        Integer index = positions.get(tid);
        if(index==null)throw new Exception("曲目不存在");
        if (!queueProject.equals(pid) || (play && position == 0 && index == 0)) resetWorkListening();
        remember();error="";abA=-1;abB=-1;
        if (!play) player.setPlayWhenReady(false);
        boolean ambient = prepared.ambient;
        if (ambient != ambientQueue) {
            player.setRepeatMode(store.repeat(ambient));
            player.setVolume(store.volume(ambient));
            ambientQueue = ambient;
        }
        player.setMediaItems(prepared.items,index,Math.max(0,position));
        queueProject = pid;
        queueRevision = prepared.revision;
        queuePositions = positions;
        if (prepare) player.prepare();
        player.setPlayWhenReady(play);
        remember();
    }
    void videoPane(org.videolan.libvlc.util.VLCVideoLayout layout, String mediaId, boolean subtitles) {
        ((VlcAudioPlayer) player).setVideoPane(layout, mediaId, subtitles);
    }

    String currentMediaId() {
        MediaItem item = internalItem();
        return item == null ? "" : item.mediaId;
    }

    private MediaItem internalItem() {
        return player instanceof VlcAudioPlayer ? ((VlcAudioPlayer) player).internalItem() : null;
    }

    String currentProjectId() {
        if (player instanceof VlcAudioPlayer && ((VlcAudioPlayer) player).selectingQueue()) return selectingProject;
        MediaItem item = internalItem();
        return item == null ? "" : item.mediaId.split(":", 2)[0];
    }

    void exitPrivatePlayback() {
        clearLocalTrackPreparation();
        if (!store.isHidden(currentProjectId())) return;
        remember();
        player.stop();
        player.clearMediaItems();
        persistence.execute(store::flushPlaybackProgress);
        resetWorkListening();
    }

    void syncPrivacy() {
        if (player instanceof VlcAudioPlayer) ((VlcAudioPlayer) player).setPrivateQueue(store.isHidden(currentProjectId()));
    }

    void remember(){
        MediaItem item = internalItem();
        if (item == null || store == null || persistence.isShutdown()) return;
        String[] ids = item.mediaId.split(":", 2);
        if (ids.length == 2) {
            long position=player.getCurrentPosition();
            int index=player.getCurrentMediaItemIndex();
            persistence.execute(() -> store.remember(ids[0],ids[1],position,index));
            savedAt = System.currentTimeMillis();
        }
    }
    void setSleepTimer(int minutes) {
        int selectedMinutes = Math.max(0, Math.min(180, minutes));
        long duration = selectedMinutes * 60_000L;
        sleepDeadline = duration == 0 ? 0 : SystemClock.elapsedRealtime() + duration;
        sleepMinutes = selectedMinutes;
        long until = sleepUntil();
        persistence.execute(() -> store.saveSleepTimer(until,selectedMinutes));
    }

    private long sleepUntil() {
        if (sleepDeadline == 0) return 0;
        return System.currentTimeMillis() + Math.max(0, sleepDeadline - SystemClock.elapsedRealtime());
    }

    JSONObject state() {
        String pid = "", tid = "";
        MediaItem item = internalItem();
        if (item != null) {
            String[] ids = item.mediaId.split(":", 2);
            if (ids.length == 2) {
                pid = ids[0];
                tid = ids[1];
            }
        }
        long until = sleepUntil();
        long position = player.getCurrentPosition();
        long acquiredNanos = SystemClock.elapsedRealtimeNanos();
        long sampledAt = System.currentTimeMillis();
        return LibraryStore.obj("projectId", pid, "trackId", tid, "position", position, "sampledAtMs", sampledAt, "sampledAtElapsedNanos", acquiredNanos,
                "duration", Math.max(0, player.getDuration()), "playing", player.isPlaying(),
                "paused", !player.getPlayWhenReady(), "buffering", player.getPlaybackState() == Player.STATE_BUFFERING,
                "preparingAudio", player instanceof VlcAudioPlayer && ((VlcAudioPlayer) player).preparingAudio(),
                "ended", player.getPlaybackState() == Player.STATE_ENDED, "speed", player.getPlaybackParameters().speed,
                "volume", player.getVolume(), "repeat", player.getRepeatMode(), "sleepUntil", until,
                "sleepMinutes", until > 0 ? sleepMinutes : 0, "abA", abA, "abB", abB, "error", error);
    }
    JSONObject state(boolean hidden) {
        JSONObject state = state();
        if (!state.optString("projectId").isEmpty() && store.isHidden(state.optString("projectId")) != hidden) {
            return LibraryStore.obj("projectId", "", "trackId", "", "paused", true, "speed", store.speed(),
                    "volume", store.volume(false), "repeat", store.repeat(), "sleepUntil", 0, "sleepMinutes", 0, "abA", -1, "abB", -1);
        }
        return state;
    }
    @Override public MediaSession onGetSession(MediaSession.ControllerInfo controller){return session;}
    @Override public void onDestroy(){destroyed=true;++loadGeneration;queueBuilder.shutdownNow();flushListening();remember();persistence.shutdown();handler.removeCallbacksAndMessages(null);if(session!=null)session.release();if(player!=null)player.release();instance=null;super.onDestroy();}
}
