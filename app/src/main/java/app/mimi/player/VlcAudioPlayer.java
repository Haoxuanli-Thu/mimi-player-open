package app.mimi.player;

import android.content.*;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.net.Uri;
import android.os.*;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;
import androidx.media3.common.*;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.collect.ImmutableList;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.interfaces.IMedia;
import org.videolan.libvlc.util.VLCVideoLayout;
import java.io.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** One LibVLC player drives the Media3 session and the optional foreground video surface. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class VlcAudioPlayer extends SimpleBasePlayer {
    private final Context context;
    private final Handler main=new Handler(Looper.getMainLooper());
    private LibVLC lib;
    private boolean engineReady;
    private Throwable engineFailure;
    private MediaPlayer vlc;
    private VLCVideoLayout videoPane, attachedPane;
    private String videoMediaId = "";
    private boolean embedCaptions;
    private boolean container;
    private ParcelFileDescriptor descriptor;
    private RemotePlaybackBuffer remoteBuffer;
    private RemoteStream.Playback remotePlayback;
    private RemotePlaybackBuffer retryBuffer;
    private NextSource nextSource;
    private long nextAttemptAt;
    private int physicalNextIndex = -1;
    private MediaItem subtitleItem;
    private CancellationSignal subtitleRequest;
    private static final class NextSource {
        final MediaItem item;
        final CancellationSignal request = new CancellationSignal();
        volatile RemotePlaybackBuffer buffer;
        Source source;
        int claimedGeneration = -1;
        NextSource(MediaItem item) { this.item = item; }
    }
    private static final long REMOTE_STALL_MS = 12_000;
    private static final long[] RECONNECT_DELAYS_MS = {500, 1500, 3000};
    private Runnable reconnect;
    private int reconnectAttempts;
    private long remoteCheckpoint, remoteProgressAt, remoteAttemptStart, remoteSeekTarget = -1;
    private long lastRelayWait;
    private long remoteDuration;
    private final List<MediaItem> queue=new ArrayList<>();
    private State stateCache;
    private boolean playlistDirty=true;
    private boolean privateQueue;
    private MediaMetadata privateMetadata;
    private static final PlaybackException PRIVATE_ERROR = new PlaybackException(
            "音频无法播放", null, PlaybackException.ERROR_CODE_DECODING_FAILED);

    MediaItem internalItem() { return queue.isEmpty() ? null : queue.get(index); }

    void setVideoPane(VLCVideoLayout pane, String mediaId, boolean subtitles) {
        if (videoPane == pane && videoMediaId.equals(mediaId) && embedCaptions == subtitles) return;
        MediaItem current = internalItem();
        boolean switchingTracks = pane != null && pane == attachedPane && current != null
                && videoMediaId.equals(current.mediaId) && !mediaId.equals(current.mediaId);
        videoPane = pane;
        videoMediaId = mediaId;
        embedCaptions = subtitles;
        if (!switchingTracks) syncVideoPane();
    }

    private void syncVideoPane() {
        if (vlc == null || !container) return;
        MediaItem item = internalItem();
        VLCVideoLayout wantedPane = item != null && videoMediaId.equals(item.mediaId) ? videoPane : null;
        if (wantedPane != attachedPane) {
            detachVideoPane();
            if (wantedPane != null) {
                vlc.attachViews(wantedPane, null, false, true);
                attachedPane = wantedPane;
                vlc.setVideoTrackEnabled(true);
            }
        }
        syncEmbeddedCaptions();
    }

    private void detachVideoPane() {
        if (attachedPane == null) return;
        vlc.setSpuTrack(-1);
        vlc.setVideoTrackEnabled(false);
        vlc.detachViews();
        attachedPane = null;
    }

    private void syncEmbeddedCaptions() {
        if (attachedPane == null || !embedCaptions) {
            if (vlc.getSpuTrack() != -1) vlc.setSpuTrack(-1);
        } else if (vlc.getSpuTrack() == -1) {
            MediaPlayer.TrackDescription[] tracks = vlc.getSpuTracks();
            if (tracks == null) return;
            for (MediaPlayer.TrackDescription track : tracks) {
                if (track.id != -1 && vlc.setSpuTrack(track.id)) break;
            }
        }
    }

    void setPrivateQueue(boolean value) {
        if (privateQueue == value) return;
        privateQueue = value;
        playlistDirty = true;
        publish();
    }

    private MediaItem sessionItem(MediaItem item, int queueIndex) {
        if (!privateQueue) return item;
        if (privateMetadata == null) {
            android.graphics.Bitmap icon = android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.drawable.Drawable drawable = context.getDrawable(R.drawable.ic_launcher);
            drawable.setBounds(0, 0, icon.getWidth(), icon.getHeight());
            drawable.draw(new android.graphics.Canvas(icon));
            ByteArrayOutputStream artwork = new ByteArrayOutputStream();
            icon.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, artwork);
            icon.recycle();
            privateMetadata = new MediaMetadata.Builder().setTitle("MIMI")
                    .setArtworkData(artwork.toByteArray(), MediaMetadata.PICTURE_TYPE_FRONT_COVER).build();
        }
        return new MediaItem.Builder().setMediaId("mimi:" + queueIndex).setMediaMetadata(privateMetadata).build();
    }
    private static final AudioAttributes AUDIO_ATTRIBUTES=new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build();
    private final Map<String,Long> durations=new HashMap<>();
    private int index=0,status=Player.STATE_IDLE,repeat=Player.REPEAT_MODE_OFF;
    private volatile int generation;
    private boolean wanted=false,loaded=false,started=false,released=false,suppressed=false,focusOwned=false,focusRequested=false,ending=false;
    private long positionMs=0,clipStartMs=0,clipEndMs=C.TIME_END_OF_SOURCE,seekOnStartMs=-1;
    private long localSeekTarget = -1;
    private boolean nativePlaying;
    private boolean bufferingInput, selectingQueue;
    Runnable positionChanged;

    // While the service builds a new queue, session commands must affect that selection.
    // Retire the previous decoder without preparing an interim MediaItem.
    void beginQueueSelection(boolean play) {
        discardPrefetch();
        discardNative();
        selectingQueue = true;
        failure = null;
        status = queue.isEmpty() ? Player.STATE_IDLE : Player.STATE_BUFFERING;
        if (wanted != play) setPlayWhenReady(play);
        publish();
    }

    boolean selectingQueue() { return selectingQueue; }
    private long openedAt;
    private PlaybackParameters parameters=PlaybackParameters.DEFAULT;
    private PlaybackException failure;
    private float volume=1;
    private final AudioManager audio;
    private final AudioFocusRequest focus;
    private final PowerManager.WakeLock wakeLock;
    private long wakeRenewAt;
    private final boolean testMode;
    private final ExecutorService preparation = Executors.newSingleThreadExecutor();
    private final ExecutorService sourceReader = Executors.newFixedThreadPool(2);
    private final ExecutorService nativeRelease = Executors.newSingleThreadExecutor();
    private final ThreadPoolExecutor localOpener = new ThreadPoolExecutor(
            1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1));
    private LocalPreparation localPreparation;
    private final Runnable expireLocalInput = this::clearLocalInput;
    private boolean retiring;
    private CancellationSignal opening;
    private Source preparedSource;
    private boolean awaitingCushion;
    private CancellationSignal conversion;

    private static final class Source {
        final Uri uri;
        final ParcelFileDescriptor file;
        final boolean local, hardwareVideo;
        boolean primed;
        long audioStartMs;
        final RemotePlaybackBuffer remote;
        final RemoteStream.Playback playback;

        Source(Uri uri, ParcelFileDescriptor file, boolean hardwareVideo, RemotePlaybackBuffer remote) {
            this(uri, file, hardwareVideo, remote, null);
        }

        Source(Uri uri, ParcelFileDescriptor file, boolean hardwareVideo, RemotePlaybackBuffer remote,
               RemoteStream.Playback playback) {
            this.uri = uri;
            this.file = file;
            this.hardwareVideo = hardwareVideo;
            this.remote = remote;
            this.playback = playback;
            local = "file".equals(uri.getScheme()) || file != null && file.getStatSize() >= 0
                    && onDeviceProvider(uri);
        }
    }

    private static boolean onDeviceProvider(Uri uri) {
        String authority = uri.getAuthority();
        return "com.android.externalstorage.documents".equals(authority)
                || "com.android.providers.media.documents".equals(authority)
                || "media".equals(authority) || (BuildConfig.APPLICATION_ID + ".files").equals(authority);
    }

    private static final class LocalPreparation {
        final String mediaId;
        final Uri reference;
        final CancellationSignal request = new CancellationSignal();
        Runnable task;
        Source source;

        LocalPreparation(String mediaId, Uri reference) {
            this.mediaId = mediaId;
            this.reference = reference;
        }

        boolean matches(String id, Uri uri) {
            return mediaId.equals(id) && reference.equals(uri);
        }
    }

    private static Boolean hardwareVideo;

    private static synchronized boolean hasHardwareVideoDecoder() {
        if (hardwareVideo == null) {
            hardwareVideo = true;
            if (Build.VERSION.SDK_INT >= 29) {
                try {
                    hardwareVideo = Arrays.stream(new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos())
                            .filter(codec -> !codec.isEncoder() && codec.isHardwareAccelerated())
                            .map(MediaCodecInfo::getSupportedTypes)
                            .flatMap(Arrays::stream)
                            .anyMatch(type -> type.startsWith("video/"));
                } catch (RuntimeException ignored) {}
            }
        }
        return hardwareVideo;
    }
    private final BroadcastReceiver noisy=new BroadcastReceiver(){@Override public void onReceive(Context c,Intent i){if(AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction()))audioBecameNoisy();}};
    void audioBecameNoisy(){setPlayWhenReady(false);}
    boolean preparingAudio(){return conversion!=null;}
    private static final Player.Commands COMMANDS=new Player.Commands.Builder().addAll(
        Player.COMMAND_PLAY_PAUSE,Player.COMMAND_PREPARE,Player.COMMAND_STOP,Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,Player.COMMAND_SEEK_TO_PREVIOUS,
        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,Player.COMMAND_SEEK_TO_NEXT,Player.COMMAND_SEEK_TO_MEDIA_ITEM,
        Player.COMMAND_SEEK_BACK,Player.COMMAND_SEEK_FORWARD,Player.COMMAND_SET_SPEED_AND_PITCH,
        Player.COMMAND_SET_REPEAT_MODE,Player.COMMAND_GET_CURRENT_MEDIA_ITEM,Player.COMMAND_GET_TIMELINE,
        Player.COMMAND_GET_METADATA,Player.COMMAND_SET_MEDIA_ITEM,Player.COMMAND_CHANGE_MEDIA_ITEMS,
        Player.COMMAND_GET_AUDIO_ATTRIBUTES,Player.COMMAND_GET_VOLUME,Player.COMMAND_SET_VOLUME).build();

    private final int audioSessionId;
    int audioSessionId(){return audioSessionId;}

    public VlcAudioPlayer(Context context){this(context,false);}
    VlcAudioPlayer(Context context,boolean testMode){
        super(Looper.getMainLooper());this.context=context.getApplicationContext();this.testMode=testMode;
        ArrayList<String> options=new ArrayList<>(Arrays.asList("--no-sub-autodetect-file","--audio-time-stretch","--no-video-title-show"));
        // A fixed audio session lets the player-page spectrum (SpectrumTap) listen to MIMI's own output only.
        AudioManager sessions=(AudioManager)this.context.getSystemService(Context.AUDIO_SERVICE);
        audioSessionId=testMode||sessions==null?0:sessions.generateAudioSessionId();
        if(audioSessionId>0)options.add("--audiotrack-session-id="+audioSessionId);
        options.add("--audio-resampler=soxr");
        options.add("--soxr-resampler-quality=4");
        if(testMode)options.add("--aout=dummy");
        nativeRelease.execute(() -> {
            try {
                LibVLC initialized = new LibVLC(this.context, options);
                main.post(() -> {
                    lib = initialized; engineReady = true;
                    if (released) releaseLibrary();
                    else if (preparedSource != null && !retiring) { startPrepared(); publish(); }
                });
            } catch (RuntimeException | LinkageError failure) {
                main.post(() -> {
                    engineReady = true; engineFailure = failure;
                    if (released) releaseLibrary();
                    else if (preparedSource != null) fail("无法启动音频引擎",failure);
                });
            }
        });
        audio=(AudioManager)this.context.getSystemService(Context.AUDIO_SERVICE);
        focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setWillPauseWhenDucked(true).setAcceptsDelayedFocusGain(true).setOnAudioFocusChangeListener(this::onFocus,main).build();
        wakeLock=((PowerManager)this.context.getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"MIMI:audio");wakeLock.setReferenceCounted(false);
        IntentFilter filter=new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if(Build.VERSION.SDK_INT>=33)this.context.registerReceiver(noisy,filter,Context.RECEIVER_NOT_EXPORTED);else this.context.registerReceiver(noisy,filter);
        main.post(tick);
    }
    private final Runnable tick=new Runnable(){public void run(){
        if(released)return;
        if (loaded && started && vlc != null && nativePlaying && wanted && !suppressed && !bufferingInput) {
            noteTime(vlc.getTime());
            advanceClips();
        }
        if (remoteBuffer != null && started && wanted && !suppressed
                && remoteBuffer.waitingForRelay() && SystemClock.elapsedRealtime() - remoteProgressAt >= 1500) {
            // Reopening the input here would discard the partially received block.
            // The bounded network read owns recovery until it completes or fails.
            // Give VLC time to decode when data returns, without moving its media clock.
            lastRelayWait = SystemClock.elapsedRealtime();
            if (status != Player.STATE_BUFFERING) {
                status = Player.STATE_BUFFERING;
                publish();
            }
        } else if (remoteBuffer != null && started && wanted && !suppressed
                && SystemClock.elapsedRealtime() - Math.max(remoteProgressAt, lastRelayWait) >= REMOTE_STALL_MS) {
            recoverRemote(remoteBuffer.failure());
        } else if (nativePlaying && wanted && !suppressed && status == Player.STATE_READY) {
            preloadNext();
        }
        if (wakeRenewAt != 0 && SystemClock.elapsedRealtime() >= wakeRenewAt) updateWake();
        main.postDelayed(this,wanted&&!suppressed?80:1000);
    }};
    private void refreshPlaybackClock() {
        main.removeCallbacks(tick);
        main.post(tick);
    }
    @Override protected State getState(){
        State.Builder builder=stateCache==null?new State.Builder():stateCache.buildUpon();
        if(playlistDirty){
            ImmutableList.Builder<MediaItemData> items=ImmutableList.builder();
            int queueIndex = 0;
            for(MediaItem item:queue){
                long duration=duration(item);
                MediaItem visible = sessionItem(item, queueIndex++);
                items.add(new MediaItemData.Builder(visible.mediaId).setMediaItem(visible).setMediaMetadata(visible.mediaMetadata)
                    .setIsSeekable(true).setDurationUs(duration<0?C.TIME_UNSET:duration*1000).build());
            }
            // setPlaylist also rebuilds Media3's timeline indexes; retain them for progress-only updates.
            builder.setPlaylist(items.build());playlistDirty=false;
        }
        return stateCache=builder.setAvailableCommands(COMMANDS).setCurrentMediaItemIndex(queue.isEmpty()?C.INDEX_UNSET:index)
            .setPlayWhenReady(wanted,Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST).setPlaybackState(status)
            .setPlaybackSuppressionReason(suppressed?Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS:Player.PLAYBACK_SUPPRESSION_REASON_NONE)
            .setIsLoading(status==Player.STATE_BUFFERING).setPlayerError(privateQueue && failure != null ? PRIVATE_ERROR : failure).setRepeatMode(repeat).setPlaybackParameters(parameters)
            .setContentPositionMs(()->positionMs).setContentBufferedPositionMs(this::bufferedPosition)
            .setTotalBufferedDurationMs(()->Math.max(0,bufferedPosition()-positionMs))
            .setSeekBackIncrementMs(10000).setSeekForwardIncrementMs(10000).setVolume(volume)
            .setAudioAttributes(AUDIO_ATTRIBUTES).build();
    }
    private long duration(MediaItem item){
        Long known=durations.get(item.mediaId);if(known!=null)return known;
        Bundle extras=item.mediaMetadata.extras;return extras==null?-1:extras.getLong("durationMs",-1);
    }
    private long currentDuration(){return queue.isEmpty()?0:Math.max(0,duration(queue.get(index)));}

    private long bufferedPosition() {
        if (awaitingCushion && preparedSource != null && preparedSource.remote != null) {
            long ready = positionMs + preparedSource.remote.preparedAudioMs();
            return Math.max(positionMs, Math.min(currentDuration(), ready));
        }
        if (remoteBuffer == null) return reconnect != null ? positionMs : Math.max(positionMs, currentDuration());
        long duration = currentDuration();
        long estimate = Math.round(remoteBuffer.bufferedAheadBytes()
                * ((double) remoteDuration / remoteBuffer.size()));
        return Math.max(positionMs, Math.min(duration, positionMs + estimate));
    }
    private void publish(){if(!released){updateWake();invalidateState();}}
    private void updateWake() {
        boolean active = wanted && !suppressed && (status == Player.STATE_READY || status == Player.STATE_BUFFERING);
        long now = SystemClock.elapsedRealtime();
        if (active && (!wakeLock.isHeld() || now >= wakeRenewAt)) {
            wakeLock.acquire(10 * 60_000L);
            wakeRenewAt = now + 5 * 60_000L;
        } else if (!active) {
            if (wakeLock.isHeld()) wakeLock.release();
            wakeRenewAt = 0;
        }
    }
    private boolean requestFocus(){if(testMode)return true;if(focusOwned)return true;if(focusRequested)return false;int result=audio.requestAudioFocus(focus);focusOwned=result==AudioManager.AUDIOFOCUS_REQUEST_GRANTED;focusRequested=focusOwned||result==AudioManager.AUDIOFOCUS_REQUEST_DELAYED;return focusOwned;}
    private void abandonFocus(){if(focusOwned||focusRequested)audio.abandonAudioFocusRequest(focus);focusOwned=false;focusRequested=false;suppressed=false;}
    private void retryFocus(int attempt){
        if(released||!wanted||focusOwned||focusRequested)return;
        main.postDelayed(()->{if(released||!wanted||focusOwned||focusRequested)return;if(requestFocus()){suppressed=false;refreshPlaybackClock();if(vlc!=null)startNative();publish();}else if(!focusRequested&&attempt<2)retryFocus(attempt+1);else if(!focusRequested)fail("无法开始播放，请打开应用后重试",null);},250L*(attempt+1));
    }
    private void onFocus(int change){
        if(released)return;
        if(change==AudioManager.AUDIOFOCUS_GAIN){if(!wanted){abandonFocus();publish();return;}focusOwned=true;focusRequested=true;suppressed=false;refreshPlaybackClock();if(vlc!=null)startNative();}
        else if(change==AudioManager.AUDIOFOCUS_LOSS){wanted=false;abandonFocus();if(vlc!=null)vlc.pause();}
        else {
            suppressed = true;
            if (remoteBuffer != null) remoteBuffer.pauseAhead();
            discardPrefetch();
            if (vlc != null) vlc.pause();
        }
        publish();
    }
    private void discardNative(){
        generation++;loaded=false;started=false;
        nativePlaying = false;
        bufferingInput = false;
        if (reconnect != null) {
            main.removeCallbacks(reconnect);
            reconnect = null;
        }
        if (retryBuffer != null) {
            retryBuffer.close();
            retryBuffer = null;
        }
        if (opening != null) {
            CancellationSignal request = opening;
            opening = null;
            // Provider-side cancellation can call across processes.
            sourceReader.execute(request::cancel);
        }
        if (preparedSource != null) {
            awaitingCushion = false;
            closeSource(preparedSource);
            preparedSource = null;
        }
        if(conversion!=null){conversion.cancel();conversion=null;}
        MediaPlayer previous = vlc;
        ParcelFileDescriptor previousDescriptor = descriptor;
        boolean hadVideoPane = attachedPane != null;
        vlc = null;
        descriptor = null;
        if (remotePlayback != null) remotePlayback.close();
        remotePlayback = null;
        RemoteLibrary.retire(context, remoteBuffer);
        remoteBuffer = null;
        attachedPane = null;
        if (previous == null) {
            closeDescriptor(previousDescriptor);
            return;
        }
        previous.setEventListener(null);
        retiring = true;
        // Ending an input may wait for the decoder, audio output or file I/O.
        // Finish that work before binding the same video layout to another input.
        nativeRelease.execute(() -> {
            long startedStopping = SystemClock.elapsedRealtime();
            try {
                previous.stop();
            } catch (RuntimeException error) {
                Log.w("MIMI", "Unable to stop retired decoder", error);
            } finally {
                if (BuildConfig.DEBUG) Log.d("MimiPlayback", "stopMs=" + (SystemClock.elapsedRealtime() - startedStopping));
                main.post(() -> {
                    try {
                        if (hadVideoPane) previous.detachViews();
                    } catch (RuntimeException error) {
                        Log.w("MIMI", "Unable to detach retired video surface", error);
                    } finally {
                        nativeRelease.execute(() -> {
                            try {
                                previous.release();
                            } catch (RuntimeException error) {
                                Log.w("MIMI", "Unable to release retired decoder", error);
                            } finally {
                                closeDescriptor(previousDescriptor);
                            }
                        });
                        nativeRetired();
                    }
                });
            }
        });
    }

    private static void closeDescriptor(ParcelFileDescriptor file) {
        if (file != null) try { file.close(); } catch (IOException ignored) {}
    }

    private void closeSource(Source source) {
        if (source.playback != null) source.playback.close();
        RemoteLibrary.retire(context, source.remote);
        closeDescriptor(source.file);
    }

    void prepareLocalInput(String mediaId, Uri reference, String format) {
        if (released) return;
        MediaItem current = internalItem();
        if (current != null && mediaId.equals(current.mediaId) && (loaded || inputPending())
                || nextSource != null && mediaId.equals(nextSource.item.mediaId)
                && reference.equals(nextSource.item.localConfiguration.uri)) {
            clearLocalInput();
            return;
        }
        if (localPreparation != null && localPreparation.matches(mediaId, reference)) return;
        clearLocalInput();
        boolean storageDocument = "content".equals(reference.getScheme()) && onDeviceProvider(reference);
        boolean regularAudioFile = fastLocalFormat(format.toUpperCase(Locale.ROOT))
                && ("file".equals(reference.getScheme()) || RemoteLibrary.isRemote(reference));
        if (!storageDocument && !regularAudioFile) return;

        LocalPreparation pending = new LocalPreparation(mediaId, reference);
        pending.task = () -> {
            Source source;
            try {
                source = openLocalInput(pending);
            } catch (IOException | RuntimeException unavailable) {
                source = null;
            }
            Source ready = source;
            main.post(() -> finishLocalInput(pending, ready));
        };
        localPreparation = pending;
        localOpener.execute(pending.task);
        main.postDelayed(expireLocalInput, 15_000);
        if (BuildConfig.DEBUG) Log.d("MimiPlayback", "localPreparation=queued");
    }

    private Source openLocalInput(LocalPreparation pending) throws IOException {
        CancellationSignal request = pending.request;
        request.throwIfCanceled();
        Uri uri = pending.reference;
        if (RemoteLibrary.isRemote(uri)) {
            File cached = RemoteLibrary.cachedOnDevice(context, uri);
            if (cached == null) return null;
            uri = Uri.fromFile(cached);
        }
        ParcelFileDescriptor file = "content".equals(uri.getScheme())
                ? context.getContentResolver().openFileDescriptor(uri, "r", request)
                : ParcelFileDescriptor.open(new File(Objects.requireNonNull(uri.getPath())), ParcelFileDescriptor.MODE_READ_ONLY);
        if (file == null) return null;
        boolean handedOff = false;
        try {
            long size = file.getStatSize();
            if (size < 0 || request.isCanceled()) return null;
            if (size > 0 && "file".equals(pending.reference.getScheme())) {
                try {
                    FileDescriptor fd = file.getFileDescriptor();
                    if (OsConstants.S_ISREG(Os.fstat(fd).st_mode)) {
                        // Warm only the head of a local file while leaving LibVLC's offset untouched.
                        byte[] header = new byte[(int) Math.min(size, 64 * 1024)];
                        Os.pread(fd, header, 0, header.length, 0);
                    }
                } catch (ErrnoException | InterruptedIOException unavailable) {
                    // A speculative read can fail without invalidating the opened input.
                }
            }
            if (request.isCanceled()) return null;
            Source source = new Source(uri, file, false, null);
            handedOff = true;
            return source;
        } finally {
            if (!handedOff) closeDescriptor(file);
        }
    }

    private void finishLocalInput(LocalPreparation pending, Source source) {
        if (pending != localPreparation) {
            if (source != null) closeSource(source);
            return;
        }
        if (source == null) clearLocalInput();
        else {
            pending.source = source;
            if (BuildConfig.DEBUG) Log.d("MimiPlayback", "localPreparation=ready");
        }
    }

    void clearLocalInput() {
        LocalPreparation old = localPreparation;
        if (old == null) return;
        localPreparation = null;
        main.removeCallbacks(expireLocalInput);
        boolean removed = localOpener.remove(old.task);
        if (old.source != null) closeSource(old.source);
        else if (!removed) sourceReader.execute(old.request::cancel);
    }

    private boolean useLocalInput(MediaItem item) {
        LocalPreparation pending = localPreparation;
        if (pending == null || !pending.matches(item.mediaId, item.localConfiguration.uri)) return false;
        // An immediate tap should always start the normal open if speculative I/O is still pending.
        Source ready = pending.source;
        if (ready == null) {
            if (BuildConfig.DEBUG) Log.d("MimiPlayback", "localPreparation=pendingAtTap");
            return false;
        }
        localPreparation = null;
        main.removeCallbacks(expireLocalInput);
        if (BuildConfig.DEBUG) Log.d("MimiPlayback", "localPreparation=reused");
        preparedSource = ready;
        if (wanted) {
            startPrepared();
        } else {
            // Give an immediately following play request the input after it acquires audio focus.
            main.post(() -> {
                if (preparedSource != ready) return;
                startPrepared();
                publish();
            });
        }
        return true;
    }

    private void discardPrefetch() {
        if (subtitleRequest != null) subtitleRequest.cancel();
        subtitleRequest = null;
        subtitleItem = null;
        NextSource old = nextSource;
        nextSource = null;
        physicalNextIndex = -1;
        nextAttemptAt = 0;
        if (old == null) return;
        sourceReader.execute(old.request::cancel);
        if (old.source != null) closeSource(old.source);
    }

    private boolean continuous(int from) {
        if (from < 0 || from+1 >= queue.size()) return false;
        MediaItem left = queue.get(from), right = queue.get(from+1);
        return left.clippingConfiguration.endPositionMs != C.TIME_END_OF_SOURCE
                && left.clippingConfiguration.endPositionMs == right.clippingConfiguration.startPositionMs
                && left.localConfiguration.uri.equals(right.localConfiguration.uri);
    }

    private int continuousEnd() {
        int last = index;
        while (continuous(last)) last++;
        return last;
    }

    private void preloadNext() {
        if (repeat == Player.REPEAT_MODE_ONE || SystemClock.elapsedRealtime() < nextAttemptAt) return;
        if (remoteBuffer == null || remoteBuffer.canSpareBandwidth(remoteDuration)) {
            int nextChapter = index+1;
            if (nextChapter >= queue.size() && repeat == Player.REPEAT_MODE_ALL) nextChapter = 0;
            if (nextChapter < queue.size() && nextChapter != index) warmSubtitle(queue.get(nextChapter));
        }
        if (nextSource != null) {
            RemotePlaybackBuffer buffer = nextSource.buffer;
            if (buffer != null) buffer.resumePreload();
            return;
        }
        if (physicalNextIndex < 0) physicalNextIndex = continuousEnd()+1;
        int next = physicalNextIndex;
        if (next == queue.size() && repeat == Player.REPEAT_MODE_ALL && queue.size() > 1) next = 0;
        if (next >= queue.size() || next == index) return;
        MediaItem item = queue.get(next);
        Bundle extras = item.mediaMetadata.extras;
        if (extras != null && extras.getBoolean("convertBeforePlayback")) return;
        RemotePlaybackBuffer active = remoteBuffer;
        long duration = remoteDuration;
        if (active != null && (!active.canSpareBandwidth(duration) || active.failure()!=null)) return;
        NextSource pending = new NextSource(item);
        nextSource = pending;
        Uri ref = item.localConfiguration.uri;
        long rate = estimatedByteRate(item);
        sourceReader.execute(() -> {
            try {
                Source source = openSource(item, pending.request, null, false);
                if (source.remote != null) {
                    pending.buffer = source.remote;
                    source.remote.preload(rate,item.clippingConfiguration.startPositionMs,
                            () -> !pending.request.isCanceled() && (active == null || active.canSpareBandwidth(duration)));
                }
                main.post(() -> {
                    if (nextSource == pending) pending.source = source;
                    else if (pending.claimedGeneration == generation && !released) acceptSource(source);
                    else closeSource(source);
                });
            } catch (Exception error) {
                main.post(() -> {
                    if (nextSource == pending) {
                        nextSource = null;
                        nextAttemptAt = SystemClock.elapsedRealtime()+5000;
                    } else if (pending.claimedGeneration == generation && !released) loadCurrent();
                });
            }
        });
    }

    private void warmSubtitle(MediaItem item) {
        if (item == subtitleItem) return;
        if (subtitleRequest != null) subtitleRequest.cancel();
        subtitleItem = item;
        Bundle info = item.mediaMetadata.extras;
        String address = info == null ? "" : info.getString("subtitleUri","");
        if (address.isEmpty()) return;
        CancellationSignal request = new CancellationSignal();
        subtitleRequest = request;
        preparation.execute(() -> LibraryStore.get(context).warmSubtitle(Uri.parse(address),request));
    }

    private long estimatedByteRate(MediaItem item) {
        Bundle extras = item.mediaMetadata.extras;
        String format = extras == null ? "" : extras.getString("format","");
        long rate = extras == null ? 0 : extras.getLong("bytesPerSecond");
        if (rate > 0) return rate;
        Bundle current = queue.get(index).mediaMetadata.extras;
        if (remoteBuffer != null && remoteDuration > 0 && current != null && format.equals(current.getString("format",""))) {
            return Math.max(1,Math.round(remoteBuffer.size()*1000.0/remoteDuration));
        }
        switch (format) {
            case "WAV": case "WAVE": case "AIFF": case "DSF": case "DFF": return 384000;
            case "FLAC": case "ALAC": case "APE": case "WV": return 160000;
            default: return extras != null && extras.getBoolean("preferVideoDecoder") ? 768000 : 40000;
        }
    }

    private void nativeRetired() {
        retiring = false;
        if (released) {
            releaseLibrary();
        } else if (preparedSource != null) {
            startPrepared();
            publish();
        }
    }

    private void releaseLibrary() {
        if (!engineReady || nativeRelease.isShutdown()) return;
        if (lib != null) nativeRelease.execute(lib::release);
        nativeRelease.shutdown();
    }

    private void loadCurrent() { loadCurrent(null, false); }

    private void loadCurrent(RemotePlaybackBuffer resumed, boolean useAlternate){
        discardNative();failure=null;ending=false;
        if(queue.isEmpty()){if(resumed!=null)resumed.close();discardPrefetch();status=Player.STATE_IDLE;return;}
        MediaItem item = queue.get(index);
        Uri reference = Objects.requireNonNull(item.localConfiguration).uri;
        NextSource candidate = nextSource;
        boolean prepared = resumed == null && candidate != null && candidate.item == item;
        if (prepared) nextSource = null;
        discardPrefetch();
        Bundle extras = item.mediaMetadata.extras;
        if (extras != null && extras.getBoolean("convertBeforePlayback")) {
            clearLocalInput();
            if (resumed != null) resumed.close();
            if (!wanted) { status = Player.STATE_READY; return; }
            startConversion(item, extras);
            return;
        }
        status = Player.STATE_BUFFERING;
        final int token = generation;
        if (prepared) {
            clearLocalInput();
            candidate.claimedGeneration = token;
            opening = candidate.request;
            if (candidate.source != null) acceptSource(candidate.source);
            return;
        }
        if (resumed == null && !useAlternate && useLocalInput(item)) return;
        clearLocalInput();
        CancellationSignal request = new CancellationSignal();
        opening = request;
        sourceReader.execute(() -> {
            try {
                Source source = openSource(item, request, resumed, useAlternate);
                main.post(() -> {
                    if (token != generation || released) closeSource(source);
                    else acceptSource(source);
                });
            } catch (Exception error) {
                main.post(() -> {
                    if (token != generation || released) return;
                    opening = null;
                    if (RemoteLibrary.isRemote(reference) && wanted) {
                        remoteCheckpoint = positionMs;
                        recoverRemote(error instanceof IOException ? (IOException) error : new IOException(error));
                    } else failOpen(error);
                });
            }
        });
    }

    private void acceptSource(Source source) {
        opening = null;
        awaitingCushion = false;
        MediaItem item = queue.get(index);
        boolean fromStart = source.remote != null && startPositionForInput(item) == 0;
        boolean relayAudio = source.remote != null && source.remote.relayAudio();
        if (source.remote != null) {
            source.primed = source.remote.hasPreparedStart() && fromStart;
            source.remote.promote();
        }
        preparedSource = source;
        if (relayAudio && !wanted) {
            // A prepared but paused input must still go through the gate on its first play.
            status = Player.STATE_READY;
            publish();
            return;
        }
        if (relayAudio || (fromStart && !source.primed && reconnectAttempts == 0 && wanted && !suppressed)) {
            String format = item.localConfiguration.uri.getLastPathSegment();
            boolean audio = format == null || !MediaFormats.preferVideoDecoder(format);
            long rate = estimatedByteRate(item);
            long duration = audio ? sourceDuration(item) : Math.max(0, duration(item));
            if (audio) {
                source.audioStartMs = startPositionForInput(item);
                long end = repeat == Player.REPEAT_MODE_ONE ? item.clippingConfiguration.endPositionMs
                        : queue.get(continuousEnd()).clippingConfiguration.endPositionMs;
                source.remote.primeAudio(format, duration, source.audioStartMs, rate, parameters.speed, end);
                if (!source.remote.hasStartupCushion(rate, duration)) {
                    awaitingCushion = true;
                    long budget = relayAudio ? RemotePlaybackBuffer.RELAY_IDLE_MS + 6000 : 6000;
                    awaitAudioCushion(source, generation, rate, duration, SystemClock.elapsedRealtime() + budget);
                    publish();
                    return;
                }
            } else {
                source.remote.readAhead(duration);
                long target = Math.min(source.remote.size(), Math.max(384 * 1024, 3 * rate));
                if (source.remote.bufferedAheadBytes() < target) {
                    awaitingCushion = true;
                    awaitCushion(source, generation, target, SystemClock.elapsedRealtime() + 6000);
                    publish();
                    return;
                }
            }
        }
        startPrepared();
        publish();
    }

    private long sourceDuration(MediaItem item) {
        // CUE durations describe just one chapter, whereas HTTP ranges address the entire file.
        Bundle extras = item.mediaMetadata.extras;
        long full = extras == null ? 0 : extras.getLong("sourceDurationMs");
        if (full > 0) return full;
        if (item.clippingConfiguration.startPositionMs != 0
                || item.clippingConfiguration.endPositionMs != C.TIME_END_OF_SOURCE) return 0;
        return Math.max(0, duration(item));
    }

    private void awaitAudioCushion(Source source, int token, long fallbackRate, long durationMs, long deadline) {
        if (token != generation || released || preparedSource != source) return;
        boolean relay = source.remote.relayAudio();
        if (relay && (!wanted || source.audioStartMs != startPositionForInput(queue.get(index)))) {
            acceptSource(source);
            return;
        }
        boolean ready = source.remote.hasStartupCushion(fallbackRate, durationMs);
        IOException failure = relay ? source.remote.startupFailure() : source.remote.failure();
        // A slow file can need much longer than 36 s. Renew the deadline only
        // when the contiguous header or requested audio window actually grew.
        long expires = relay ? Math.max(deadline, source.remote.lastStartupAdvance()
                + RemotePlaybackBuffer.RELAY_IDLE_MS + 6000L) : deadline;
        boolean expired = SystemClock.elapsedRealtime() >= expires || failure != null;
        if (relay && !ready && expired) {
            remoteCheckpoint = positionMs;
            recoverRemote(failure != null ? failure : new java.net.SocketTimeoutException("Timed out buffering remote audio"));
            return;
        }
        if (ready || expired || !wanted || (!relay && suppressed)) {
            awaitingCushion = false;
            startPrepared();
            publish();
            return;
        }
        main.postDelayed(() -> awaitAudioCushion(source, token, fallbackRate, durationMs, deadline), 16);
    }

    private void awaitCushion(Source source, int token, long target, long deadline) {
        if (token != generation || released || preparedSource != source) return;
        if (source.remote.bufferedAheadBytes() >= target || source.remote.failure() != null
                || SystemClock.elapsedRealtime() >= deadline || !wanted || suppressed) {
            awaitingCushion = false;
            startPrepared();
            publish();
            return;
        }
        main.postDelayed(() -> awaitCushion(source, token, target, deadline), 16);
    }

    private Source openSource(MediaItem item, CancellationSignal request, RemotePlaybackBuffer resumed,
                              boolean useAlternate) throws IOException {
        Uri reference = item.localConfiguration.uri;
        Bundle extras = item.mediaMetadata.extras;
        ParcelFileDescriptor file = null;
        Uri uri = reference;
        RemotePlaybackBuffer buffer = resumed;
        RemoteStream.Playback playback = null;
        final long startedOpening = SystemClock.elapsedRealtime();
        try {
            request.throwIfCanceled();
            if (RemoteLibrary.isRemote(reference)) {
                RemoteLibrary library = RemoteLibrary.get(context);
                File cached = library.cached(reference);
                if (cached != null) {
                    if (buffer != null) buffer.close();
                    buffer = null;
                    uri = Uri.fromFile(cached);
                } else {
                    library.discoverLan();
                    boolean needsContainer = extras != null && extras.getBoolean("container");
                    if (buffer == null) buffer = library.playbackBuffer(reference, needsContainer);
                    String format = reference.getLastPathSegment();
                    if (!needsContainer || (format != null && !MediaFormats.preferVideoDecoder(format))) {
                        buffer.enableTemporaryCopy(context.getCacheDir());
                    }
                    if (!useAlternate) {
                        try { file = new RemoteMediaDescriptor(buffer).open(context); }
                        catch (IOException | RuntimeException unavailable) {
                            Log.w("MimiPlayback", "Remote descriptor unavailable (" + unavailable.getClass().getSimpleName() + ")");
                        }
                    }
                    if (file == null) {
                        playback = library.alternatePlayback(buffer);
                        uri = playback.uri;
                    }
                }
            } else if ("content".equals(uri.getScheme())) {
                file = context.getContentResolver().openFileDescriptor(uri, "r", request);
                if (file == null) throw new FileNotFoundException();
            }
            boolean useHardware = extras != null && extras.getBoolean("preferVideoDecoder") && hasHardwareVideoDecoder();
            Source source = new Source(uri, file, useHardware, buffer, playback);
            if (BuildConfig.DEBUG) Log.d("MimiPlayback", "sourceMs="
                    + (SystemClock.elapsedRealtime() - startedOpening) + " hardwareVideo=" + useHardware);
            request.throwIfCanceled();
            return source;
        } catch (IOException | RuntimeException error) {
            if (playback != null) playback.close();
            if (buffer != null) buffer.close();
            closeDescriptor(file);
            throw error;
        }
    }

    private long startPositionForInput(MediaItem item) {
        return item.clippingConfiguration.startPositionMs + positionMs;
    }

    private void startConversion(MediaItem item, Bundle extras) {
        status = Player.STATE_BUFFERING;
        final int token=generation;
        CancellationSignal signal = new CancellationSignal();
        conversion = signal;
        preparation.execute(() -> {
            try {
                File compatible = CompatibleAudio.prepare(context, Objects.requireNonNull(item.localConfiguration).uri,
                        extras.getString("audioIdentity", item.mediaId), signal, null);
                signal.throwIfCanceled();
                Bundle extra = new Bundle(extras);
                extra.putBoolean("convertBeforePlayback", false);
                MediaItem updated = item.buildUpon().setUri(Uri.fromFile(compatible))
                        .setMediaMetadata(item.mediaMetadata.buildUpon().setExtras(extra).build()).build();
                String[] ids = item.mediaId.split(":", 2);
                if (ids.length == 2) LibraryStore.get(context).useConverted(ids[0], ids[1], compatible,
                        MediaTools.probe(context, Uri.fromFile(compatible)));
                main.post(() -> {
                    if (token != generation || released) return;
                    conversion = null;
                    queue.set(index, updated);
                    playlistDirty = true;
                    loadCurrent();
                    publish();
                });
            } catch (OperationCanceledException ignored) {
            } catch (Exception error) {
                main.post(() -> {
                    if (token != generation || released) return;
                    conversion = null;
                    fail("兼容转换未完成：" + (error.getMessage() == null ? "请重试" : error.getMessage()), error);
                });
            }
        });
    }

    private boolean inputPending() {
        return opening != null || preparedSource != null || conversion != null || reconnect != null;
    }

    private void startPrepared() {
        if (retiring || preparedSource == null || !engineReady || awaitingCushion) return;
        if (!wanted && preparedSource.remote != null && preparedSource.remote.relayAudio()) return;
        if (engineFailure != null) {fail("无法启动音频引擎",engineFailure);return;}
        Source source = preparedSource;
        preparedSource = null;
        descriptor = source.file;
        MediaItem item = queue.get(index);
        clipStartMs = item.clippingConfiguration.startPositionMs;
        clipEndMs = item.clippingConfiguration.endPositionMs;
        remoteBuffer = source.remote;
        remotePlayback = source.playback;
        remoteCheckpoint = positionMs;
        remoteDuration = remoteBuffer != null && remoteBuffer.relayAudio() ? sourceDuration(item) : 0;
        remoteSeekTarget = -1;
        localSeekTarget = -1;
        final int token = generation;
        try {
            Media media = descriptor == null ? new Media(lib, source.uri) : new Media(lib, descriptor.getFileDescriptor());
            Bundle extras = item.mediaMetadata.extras;
            container = extras != null && extras.getBoolean("container");
            long start = startPositionForInput(item);
            try {
                if (source.remote != null) {
                    // Input caching complements the contiguous byte reserve maintained by the buffer.
                    boolean video = container && extras.getBoolean("preferVideoDecoder");
                    int cacheMs = video ? (source.primed ? 350 : 1000) : (source.primed ? 400 : 800);
                    media.addOption(":file-caching=" + cacheMs);
                    media.addOption(":network-caching=" + (video && !source.primed ? 900 : cacheMs));
                }
                if (!container) {
                    if (source.local) media.addOption(":file-caching=" + localAudioCacheMs(item));
                    media.addOption(":no-video");
                    media.addOption(":no-spu");
                } else if (extras.getBoolean("preferVideoDecoder")) {
                    if (source.remote == null) {
                        media.addOption(":file-caching=350");
                        media.addOption(":network-caching=1500");
                    }
                    media.setHWDecoderEnabled(source.hardwareVideo, source.hardwareVideo);
                }
                if (start > 0) media.addOption(":start-time=" + String.format(Locale.ROOT, "%.3f", start / 1000.0));
                long inputEnd = repeat == Player.REPEAT_MODE_ONE ? clipEndMs : queue.get(continuousEnd()).clippingConfiguration.endPositionMs;
                if (inputEnd != C.TIME_END_OF_SOURCE) {
                    media.addOption(":stop-time=" + String.format(Locale.ROOT, "%.3f", inputEnd / 1000.0));
                }
                vlc = new MediaPlayer(lib);
                vlc.setEventListener(event -> { if (token == generation && !released) nativeEvent(event); });
                vlc.setMedia(media);
            } finally {
                media.release();
            }
            vlc.setRate(parameters.speed);vlc.setVolume(Math.round(volume*100));
            syncVideoPane();
            seekOnStartMs = start > 0 ? start : -1;
            loaded = true;
            if (wanted && !suppressed) startNative(); else status = Player.STATE_READY;
        } catch (Exception error) {
            if (remoteBuffer != null && wanted) recoverRemote(remoteBuffer.failure());
            else failOpen(error);
        }
    }

    private static int localAudioCacheMs(MediaItem item) {
        if (item.clippingConfiguration.startPositionMs != 0
                || item.clippingConfiguration.endPositionMs != C.TIME_END_OF_SOURCE
                || item.mediaMetadata.extras == null) return 180;
        // Seekable local sources need a smaller input buffer for common audio codecs.
        return fastLocalFormat(item.mediaMetadata.extras.getString("format", "")) ? 100 : 180;
    }

    private static boolean fastLocalFormat(String format) {
        return "MP3".equals(format) || "FLAC".equals(format) || "WAV".equals(format) || "WAVE".equals(format);
    }

    private void failOpen(Exception error) {
        fail(error instanceof SecurityException ? "文件夹权限已失效，请重新授权" : "无法打开媒体文件，请刷新作品", error);
    }

    private void startNative() {
        if (remoteBuffer != null) {
            remoteProgressAt = SystemClock.elapsedRealtime();
            remoteCheckpoint = positionMs;
            if (nativePlaying || positionMs == 0 && clipStartMs == 0) remoteBuffer.readAhead(remoteDuration);
        }
        if (!started) openedAt = SystemClock.elapsedRealtime();
        started = true;
        status = Player.STATE_BUFFERING;
        vlc.play();
    }
    private void nativeEvent(MediaPlayer.Event event){
        switch(event.type){
            case MediaPlayer.Event.Opening:
                status = Player.STATE_BUFFERING;
                break;
            case MediaPlayer.Event.Buffering:
                bufferingInput = event.getBuffering() < 100;
                if (bufferingInput) status = Player.STATE_BUFFERING;
                // A full input cache is not proof that the audio clock is moving.
                break;
            case MediaPlayer.Event.Playing:
                if (!nativePlaying && BuildConfig.DEBUG) Log.d("MimiPlayback", "playingMs=" + (SystemClock.elapsedRealtime() - openedAt));
                refreshPlaybackClock();
                if (remoteBuffer != null && !nativePlaying) {
                    remoteAttemptStart = remoteCheckpoint;
                    if (wanted && !suppressed) remoteBuffer.playing(remoteDuration);
                }
                nativePlaying = true;
                if (container) {
                    if (attachedPane == null) vlc.setVideoTrackEnabled(false);
                    syncEmbeddedCaptions();
                }
                if (seekOnStartMs >= 0) {
                    positionMs = Math.max(0, seekOnStartMs - clipStartMs);
                    if (remoteBuffer != null) remoteSeekTarget = positionMs;
                    else localSeekTarget = seekOnStartMs;
                    if (Math.abs(vlc.getTime() - seekOnStartMs) > 100) {
                        vlc.setTime(seekOnStartMs, remoteBuffer == null);
                    }
                    seekOnStartMs = -1;
                }
                if(!wanted||suppressed){vlc.pause();vlc.setVolume(Math.round(volume*100));}else vlc.setVolume(Math.round(volume*100));
                break;
            case MediaPlayer.Event.Paused:
                if (!wanted || suppressed) status = Player.STATE_READY;
                break;
            case MediaPlayer.Event.ESAdded:
                if (!container) return;
                if (attachedPane != null && event.getEsChangedType() == IMedia.Track.Type.Video) {
                    vlc.setVideoTrackEnabled(true);
                }
                if (event.getEsChangedType() == IMedia.Track.Type.Text) syncEmbeddedCaptions();
                return;
            case MediaPlayer.Event.TimeChanged:
                noteTime(event.getTimeChanged());
                advanceClips();
                return;
            case MediaPlayer.Event.LengthChanged:
                noteDuration(event.getLengthChanged());
                break;
            case MediaPlayer.Event.EndReached:
                if (remoteBuffer != null && repeat != Player.REPEAT_MODE_ONE && continuous(index) && !reachedClipEnd()) {
                    recoverRemote(remoteBuffer.failure());
                } else finishCurrent();
                return;
            case MediaPlayer.Event.EncounteredError:
                IOException unavailable = remoteBuffer == null ? null : remoteBuffer.failure();
                if (remoteBuffer != null) {
                    if (wanted) recoverRemote(unavailable);
                    else fail(RemoteStream.INTERRUPTED, unavailable, PlaybackException.ERROR_CODE_IO_UNSPECIFIED);
                } else {
                    fail(container ? "无法解码这个文件，请查看曲目信息" : "无法解码这条音频，请查看曲目信息或尝试兼容转换", null);
                }
                return;
            default:return;
        }
        publish();
    }
    private void noteDuration(long raw) {
        if (queue.isEmpty() || raw <= 0) return;
        if (remoteBuffer != null) {
            remoteDuration = Math.max(remoteDuration, raw);
            if (nativePlaying && wanted && !suppressed) remoteBuffer.readAhead(remoteDuration);
        }
        long end = clipEndMs == C.TIME_END_OF_SOURCE ? raw : Math.min(clipEndMs, raw);
        if (end <= clipStartMs) return;
        String id = queue.get(index).mediaId;
        long length = end - clipStartMs;
        Long prior = durations.get(id);
        if (remoteBuffer != null && prior != null) length = Math.max(prior, length);
        if (!Objects.equals(prior, length)) {
            durations.put(id, length);
            playlistDirty = true;
        }
    }

    private void noteTime(long raw) {
        if (!nativePlaying || !wanted || suppressed || bufferingInput || raw < 0 || seekOnStartMs >= 0) return;
        long position = Math.max(0, raw - clipStartMs);
        if (remoteBuffer == null) {
            if (localSeekTarget >= 0) {
                if (Math.abs(raw-localSeekTarget) > 1500) return;
                localSeekTarget = -1;
            }
            advancePosition(position);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (remoteSeekTarget >= 0) {
            if (position < remoteSeekTarget - 300 || position > remoteSeekTarget + 1500) return;
            remoteCheckpoint = Math.max(position, remoteSeekTarget);
            remoteBuffer.resumeReached();
            remoteSeekTarget = -1;
            remoteAttemptStart = remoteCheckpoint;
            remoteProgressAt = now;
        }
        long advance = position - remoteCheckpoint;
        long elapsed = now - remoteProgressAt;
        // A transport error can move the native clock straight to the reported duration.
        if (advance > 0 && advance <= 1200 + elapsed * Math.max(1, parameters.speed)) {
            remoteCheckpoint = position;
            remoteProgressAt = now;
            if (remoteCheckpoint - remoteAttemptStart >= 3000) reconnectAttempts = 0;
        }
        advancePosition(remoteCheckpoint);
    }

    private void advancePosition(long position) {
        // Seeks and clip changes explicitly set their own anchor. Ignore late zero/old samples,
        // including those emitted between Playing and the first decoded sample of a resume.
        if (position <= positionMs) return;
        positionMs = position;
        if (status != Player.STATE_READY) {
            status = Player.STATE_READY;
            publish();
        } else if (positionChanged != null) {
            positionChanged.run();
        }
    }

    private void advanceClips() {
        if (!wanted || suppressed || !nativePlaying || !reachedClipEnd()) return;
        if (remoteBuffer != null && remoteBuffer.failure() != null) {
            recoverRemote(remoteBuffer.failure());
            return;
        }
        if (repeat == Player.REPEAT_MODE_ONE || !continuous(index)) { finishCurrent(); return; }
        long absolute = clipStartMs + positionMs;
        do {
            index++;
            MediaItem item = queue.get(index);
            clipStartMs = item.clippingConfiguration.startPositionMs;
            clipEndMs = item.clippingConfiguration.endPositionMs;
            positionMs = absolute - clipStartMs;
            remoteCheckpoint = positionMs;
            remoteAttemptStart = positionMs;
            if (clipEndMs == C.TIME_END_OF_SOURCE && vlc != null) noteDuration(vlc.getLength());
        } while (reachedClipEnd() && continuous(index));
        syncVideoPane();
        publish();
    }

    private boolean reachedClipEnd() {
        return clipEndMs != C.TIME_END_OF_SOURCE && seekOnStartMs < 0 && remoteSeekTarget < 0
                && positionMs >= clipEndMs - clipStartMs;
    }

    private void recoverRemote(IOException error) {
        boolean retryable = !(error instanceof RemoteLibrary.FileRequestException)
                || ((RemoteLibrary.FileRequestException) error).retryable;
        positionMs = remoteCheckpoint;
        Log.w("MimiPlayback", "Remote input interrupted at " + positionMs + " ms, attempt " + reconnectAttempts
                + ", input=" + (remotePlayback == null ? "descriptor" : "loopback")
                + ", cause=" + (error == null ? "native" : error.getClass().getSimpleName()));
        discardPrefetch();
        if (!retryable || reconnectAttempts >= RECONNECT_DELAYS_MS.length) {
            fail(error instanceof RemoteLibrary.FileRequestException ? error.getMessage() : RemoteStream.INTERRUPTED, error,
                    PlaybackException.ERROR_CODE_IO_UNSPECIFIED);
            return;
        }
        RemotePlaybackBuffer active = remoteBuffer != null ? remoteBuffer
                : preparedSource == null ? null : preparedSource.remote;
        RemotePlaybackBuffer saved = active == null ? null : active.forRetry();
        // Change the native input when no failed network range explains the decoder's stop.
        boolean alternate = remotePlayback != null;
        if (error == null) alternate = !alternate;
        boolean useAlternate = alternate;
        discardNative();
        retryBuffer = saved;
        status = Player.STATE_BUFFERING;
        reconnect = () -> {
            reconnect = null;
            RemotePlaybackBuffer buffer = retryBuffer;
            retryBuffer = null;
            if (wanted && !released) loadCurrent(buffer, useAlternate);
            else if (buffer != null) buffer.close();
        };
        main.postDelayed(reconnect, RECONNECT_DELAYS_MS[reconnectAttempts++]);
        publish();
    }

    private void fail(String message,Throwable cause){fail(message,cause,PlaybackException.ERROR_CODE_DECODING_FAILED);}
    private void fail(String message,Throwable cause,int code){
        wanted=false;
        discardPrefetch();
        discardNative();
        status=Player.STATE_IDLE;
        failure=new PlaybackException(message,cause,code);
        abandonFocus();
        publish();
    }
    private void finishCurrent(){
        if(ending||failure!=null||queue.isEmpty()||!wanted)return;
        if (remoteBuffer != null) {
            IOException unavailable = remoteBuffer.failure();
            long duration = clipEndMs == C.TIME_END_OF_SOURCE ? currentDuration() : clipEndMs - clipStartMs;
            Bundle info = queue.get(index).mediaMetadata.extras;
            if (clipEndMs == C.TIME_END_OF_SOURCE && info != null) duration = Math.max(duration, info.getLong("durationMs", 0));
            boolean naturalEnd = duration > 0 ? remoteCheckpoint >= duration - Math.min(900, duration / 5)
                    : remoteBuffer.reachedEnd();
            if (unavailable != null || !nativePlaying || remoteSeekTarget >= 0 || !naturalEnd) {
                recoverRemote(unavailable);
                return;
            }
        }
        ending=true;
        reconnectAttempts = 0;
        if(repeat==Player.REPEAT_MODE_ONE){positionMs=0;loadCurrent(remoteBuffer == null ? null : remoteBuffer.forRetry(), remotePlayback != null);}
        else if(index+1<queue.size()||repeat==Player.REPEAT_MODE_ALL){index=(index+1)%queue.size();positionMs=0;loadCurrent();}
        else {positionMs=currentDuration();status=Player.STATE_ENDED;wanted=false;discardNative();abandonFocus();}
        publish();
    }
    @Override protected ListenableFuture<?> handleSetMediaItems(List<MediaItem> items,int startIndex,long startPositionMs){
        selectingQueue = false;
        discardPrefetch();discardNative();reconnectAttempts=0;queue.clear();queue.addAll(items);durations.clear();playlistDirty=true;
        String[] ids = items.isEmpty() ? new String[0] : items.get(0).mediaId.split(":", 2);
        privateQueue = ids.length == 2 && LibraryStore.get(context).isHidden(ids[0]);index=items.isEmpty()?0:Math.max(0,Math.min(startIndex==C.INDEX_UNSET?0:startIndex,items.size()-1));
        positionMs=startPositionMs==C.TIME_UNSET?0:Math.max(0,startPositionMs);status=Player.STATE_IDLE;failure=null;return Futures.immediateVoidFuture();
    }
    @Override protected ListenableFuture<?> handlePrepare() {
        if (!selectingQueue && !queue.isEmpty() && !loaded && !inputPending()) loadCurrent();
        return Futures.immediateVoidFuture();
    }
    @Override protected ListenableFuture<?> handleSetPlayWhenReady(boolean ready){
        boolean changed = wanted != ready;
        wanted = ready;
        refreshPlaybackClock();
        if (ready) {
            if (failure != null) reconnectAttempts = 0;
            suppressed = !requestFocus();
            if (suppressed && !focusRequested) retryFocus(0);
            if (selectingQueue) {
                updateWake();
                return Futures.immediateVoidFuture();
            }
            if (status == Player.STATE_ENDED) {
                positionMs = 0;
                loadCurrent();
            } else if (preparedSource != null) {
                if (!awaitingCushion) acceptSource(preparedSource);
            }
            else if (!loaded && !queue.isEmpty() && !inputPending()) loadCurrent();
            else if (vlc != null && !suppressed && (changed || !started)) startNative();
        } else {
            discardPrefetch();
            if (remoteBuffer != null) remoteBuffer.pauseAhead();
            // Keep the in-flight open, conversion or retry. Completion observes the latest intent.
            if (vlc != null) vlc.pause();
            abandonFocus();
        }
        updateWake();
        return Futures.immediateVoidFuture();
    }
    @Override protected ListenableFuture<?> handleSeek(int mediaItemIndex,long position,int seekCommand){
        if (selectingQueue || queue.isEmpty()) return Futures.immediateVoidFuture();
        int next=Math.max(0,Math.min(mediaItemIndex,queue.size()-1));long target=position==C.TIME_UNSET?0:Math.max(0,position);boolean changed=next!=index;index=next;positionMs=target;failure=null;
        reconnectAttempts = 0;
        if(inputPending()&&!changed)return Futures.immediateVoidFuture();
        if(changed||!loaded||!started||status==Player.STATE_ENDED){if(status!=Player.STATE_IDLE||wanted)loadCurrent();}
        else if (!nativePlaying) seekOnStartMs=clipStartMs+target;
        else {
            if (remoteBuffer != null) {
                remoteBuffer.seek();
                remoteSeekTarget = remoteCheckpoint = remoteAttemptStart = target;
                remoteProgressAt = SystemClock.elapsedRealtime();
            }
            if (wanted) status = Player.STATE_BUFFERING;
            // A fast seek may start several seconds before a remote track's requested timestamp.
            boolean chapter = clipStartMs != 0 || clipEndMs != C.TIME_END_OF_SOURCE;
            if (remoteBuffer == null) localSeekTarget = clipStartMs+target;
            vlc.setTime(clipStartMs + target, remoteBuffer == null && !chapter);
        }
        return Futures.immediateVoidFuture();
    }
    @Override protected ListenableFuture<?> handleSetRepeatMode(int value) {
        if (repeat != value) {
            boolean clipLimitChanges = loaded && continuous(index)
                    && (repeat == Player.REPEAT_MODE_ONE || value == Player.REPEAT_MODE_ONE);
            discardPrefetch();
            repeat = value;
            if (clipLimitChanges) loadCurrent(remoteBuffer == null ? null : remoteBuffer.forRetry(), remotePlayback != null);
        }
        return Futures.immediateVoidFuture();
    }
    @Override protected ListenableFuture<?> handleSetPlaybackParameters(PlaybackParameters value) {
        parameters = value;
        if (vlc != null) vlc.setRate(value.speed);
        if (awaitingCushion && preparedSource != null && preparedSource.remote != null) {
            preparedSource.remote.setPlaybackSpeed(value.speed);
        }
        if (remoteBuffer != null) remoteBuffer.setPlaybackSpeed(value.speed);
        return Futures.immediateVoidFuture();
    }
    @Override protected ListenableFuture<?> handleSetVolume(float value){volume=Math.max(0,Math.min(1,value));if(vlc!=null)vlc.setVolume(Math.round(volume*100));return Futures.immediateVoidFuture();}
    @Override protected ListenableFuture<?> handleStop(){selectingQueue=false;wanted=false;clearLocalInput();discardPrefetch();discardNative();reconnectAttempts=0;status=Player.STATE_IDLE;abandonFocus();updateWake();return Futures.immediateVoidFuture();}
    @Override protected ListenableFuture<?> handleRemoveMediaItems(int from,int to){
        discardPrefetch();
        playlistDirty=true;
        if(from==0&&to==queue.size()){handleStop();queue.clear();index=0;positionMs=0;}else{MediaItem current=queue.isEmpty()?null:queue.get(index);queue.subList(from,to).clear();index=Math.max(0,queue.indexOf(current));if(current!=null&&!queue.contains(current)){positionMs=0;if(!queue.isEmpty())loadCurrent();}}
        return Futures.immediateVoidFuture();
    }
    @Override protected ListenableFuture<?> handleRelease(){
        released=true;main.removeCallbacks(tick);clearLocalInput();discardPrefetch();discardNative();localOpener.shutdown();preparation.shutdown();sourceReader.shutdown();abandonFocus();if(wakeLock.isHeld())wakeLock.release();try{context.unregisterReceiver(noisy);}catch(Exception ignored){}if(!retiring)releaseLibrary();return Futures.immediateVoidFuture();
    }
}
