package app.mimi.player;

import android.Manifest;
import app.mimi.player.sync.SyncRun;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.widget.Toast;
import androidx.activity.ComponentActivity;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.common.*;
import androidx.media3.session.*;
import com.google.common.util.concurrent.ListenableFuture;
import org.json.*;
import org.videolan.libvlc.util.VLCVideoLayout;
import java.io.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.*;

public final class MainActivity extends ComponentActivity implements app.mimi.player.core.JavaCoreHost, app.mimi.player.core.MimiCoreOwner {
    private final app.mimi.player.core.NativeMimiCore nativeCore = new app.mimi.player.core.NativeMimiCore(this);
    private volatile NativeCatalog nativeCatalog = new NativeCatalog();
    final CompletableFuture<Boolean> startupIndexHit = new CompletableFuture<>();
    public app.mimi.player.core.MimiCore getMimiCore() { return nativeCore; }

    @Override public void submit(String action, JSONObject payload, int id, long epoch) {
        CoreDataCommands backend = dataCommands;
        if (backend != null) {
            HiddenAccess.Ticket ticket = access.ticket();
            if (ticket.epoch == epoch && backend.dispatch(action, payload, id, ticket)) return;
        }
        main.post(() -> {
            if (isDestroyed() || access == null || access.ticket().epoch != epoch) {
                nativeCore.resolve(id, null, HiddenAccess.UNAVAILABLE);
                return;
            }
            // A request can arrive while the startup worker is still loading the backend.
            if (backend == null && dataCommands != null && dataCommands.dispatch(action, payload, id, access.ticket())) return;
            perform(action, payload, id);
        });
    }

    @Override public app.mimi.player.core.LibrarySnapshot readLibrary(long epoch) {
        if (access == null) return null;
        HiddenAccess.Ticket ticket = access.ticket();
        NativeCatalog projection = nativeCatalog;
        return ticket.epoch == epoch ? projection.read(store, access, ticket) : null;
    }

    @Override public app.mimi.player.core.Preferences readPreferences(long epoch) {
        if (access == null) return null;
        HiddenAccess.Ticket ticket = access.ticket();
        if (ticket.epoch != epoch) return null;
        app.mimi.player.core.Preferences result = store.nativePreferences(ticket.hidden);
        return access.valid(ticket) ? result : null;
    }

    @Override public app.mimi.player.core.WorkMediaFacts readWorkMediaFacts(long epoch, app.mimi.player.core.Work work) {
        if (access == null || catalog == null) return null;
        HiddenAccess.Ticket ticket = access.ticket();
        return ticket.epoch == epoch ? catalog.cachedFacts(store, access, ticket, work) : null;
    }

    @Override public byte[] readArtwork(app.mimi.player.core.Artwork artwork) {
        HiddenAccess authoritative = access;
        if (authoritative != null) return NativeCatalog.readArtwork(this, authoritative, artwork);
        return NativeCatalog.readArtwork(this, artwork, name -> nativeCore.startupArtworkAllowed(artwork));
    }
    private VLCVideoLayout nativeVideoView;
    private HiddenAccess.Ticket nativeVideoTicket;
    private String nativeVideoWork = "", nativeVideoTrack = "";
    private boolean nativeVideoCaptions;

    @Override public void attachVideo(VLCVideoLayout view, String workId, String trackId, boolean captions) {
        view.setVisibility(View.INVISIBLE);
        if (access == null) return;
        HiddenAccess.Ticket ticket=access.ticket();
        if (!access.allows(ticket,workId)) return;
        if (nativeVideoView != null && nativeVideoView != view) detachVideo(nativeVideoView);
        nativeVideoView=view;nativeVideoTicket=ticket;nativeVideoWork=workId;nativeVideoTrack=trackId;
        nativeVideoCaptions=captions;
        syncVideo();
    }

    @Override public void detachVideo(VLCVideoLayout view) {
        if (nativeVideoView != view || view == null) return;
        hideVideo();
        nativeVideoView=null;nativeVideoTicket=null;nativeVideoWork="";nativeVideoTrack="";
    }
    private PlaybackService videoService;
    private boolean videoFullscreen;
    private int inlineOrientation;
    private boolean resumed;
    private MediaCatalog catalog;
    private volatile int mediaScan;
    private final ExecutorService catalogReader = Executors.newSingleThreadExecutor();
    private final ExecutorService trackReader = Executors.newSingleThreadExecutor();
    private volatile LibraryStore store;
    private RemoteLibrary remote;
    private final Runnable thisHostRefresh = this::refreshLibrary;
    private long lastRemoteSyncAt;
    private final Runnable remotePoll = new Runnable() {
        @Override public void run() {
            if (!visible || remote == null) return;
            // Desktop LAN, NATs and VPS tunnels can drop idle HTTPS sockets within 30–60 s.
            remote.foreground(true);
            long now = SystemClock.elapsedRealtime();
            if (lastRemoteSyncAt == 0 || now - lastRemoteSyncAt >= 45000) {
                lastRemoteSyncAt = now;
                remote.syncInBackground(() -> main.post(thisHostRefresh));
            }
            main.postDelayed(this, 25000);
        }
    };
    private ListenableFuture<MediaController> connection;
    private MediaController controller;
    private android.media.SoundPool feedback;
    private int tapSound,openSound;
    private final java.util.Set<Integer> loadedSounds=new java.util.HashSet<>();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final PlayerSubtitleReader<JSONObject> playerSubtitles = new PlayerSubtitleReader<>(main::post);
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final ExecutorService artwork = Executors.newSingleThreadExecutor();
    private final ExecutorService authentication=Executors.newSingleThreadExecutor();
    private boolean visible=false,importing=false;
    private String importMode="project";
    private long libraryRevision=-1;
    private RemoteClassification.Snapshot shownClassification;
    private long classificationEpoch = -1;
    private HiddenCredentials credentials;
    private SubtitleJobs jobs;
    private volatile CoreDataCommands dataCommands;
    private volatile HiddenAccess access;
    private String challenge = "", moveProject = "";
    private Set<String> moveProjects = Collections.emptySet();
    private boolean pinBusy, obscured;
    private CancellationSignal biometric;
    private ExportRequest export;
    private Uri exportDestination;
    private Uri importDestination;
    private boolean importIsFolder;
    private HiddenAccess.Ticket archiveTicket;
    private HiddenAccess.Ticket importTaskTicket;
    private String archiveProject = "";
    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                export = null;
                exportDestination = null;
                importDestination = null;
                lockHidden(false);
            }
        }
    };
    private static final class ExportRequest {
        final File file;
        final String projectId;
        final boolean hidden;
        ExportRequest(File file, String projectId, boolean hidden) {
            this.file = file;
            this.projectId = projectId;
            this.hidden = hidden;
        }
    }
    private Uri pendingArchive;
    private CancellationSignal importCancellation;
    private PlaybackService observedPlayback;
    private final Runnable serviceReady = this::observePlayback;
    private void observePlayback() {
        PlaybackService active = PlaybackService.instance;
        if (observedPlayback != active) {
            if (observedPlayback != null && observedPlayback == PlaybackService.instance)
                observedPlayback.player.removeListener(playbackEvents);
            observedPlayback = active;
            if (active != null) {
                active.player.addListener(playbackEvents);
                ((VlcAudioPlayer) active.player).positionChanged = positionChanged;
            }
            if (spectrumWanted && resumed) updateSpectrum(null);
        }
        sendState();
    }
    private final Runnable libraryChanged = () -> main.post(this::refreshLibrary);
    private final Runnable scopedRowsChanged = () -> nativeCore.refreshLibrary(access.ticket().epoch);
    private final Runnable classificationChanged = () -> main.post(this::refreshLibrary);
    private final Runnable jobsChanged = () -> main.post(this::sendJobs);
    private final Runnable positionChanged = () -> {
        PlaybackService service = observedPlayback;
        if (service == null || service != PlaybackService.instance || !visible || access == null
                || !service.player.isPlaying()) return;
        // Core accepts only the exact media id in the current, already scoped playback state.
        nativeCore.playbackPosition(service.currentMediaId(), service.player.getCurrentPosition(),
                SystemClock.elapsedRealtimeNanos(), access.ticket().epoch);
    };
    private final Player.Listener playbackEvents = new Player.Listener() {
        @Override public void onEvents(Player player, Player.Events events) {
            if (isDestroyed() || !visible) return;
            sendState();
            syncVideo();
        }
    };
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        SyncRun.handleIntent(getIntent());
        setRecentsScreenshotEnabled(false);
        androidx.core.content.ContextCompat.registerReceiver(this, screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(getWindow(),false);
        if (Build.VERSION.SDK_INT >= 29) {
            getWindow().setStatusBarContrastEnforced(false);
            getWindow().setNavigationBarContrastEnforced(false);
        }
        themeBars("smart");
        NativeRootKt.installNativeRoot(this);
        io.execute(() -> {
            CoreTrace.attest();
            ListeningStats.get(this).migrateOnLaunch(this);
            PublicStartupIndex.Boot startup = null;
            if (!LibraryStore.initialized()) {
                startup = PublicStartupIndex.read(getApplicationContext());
                if (startup != null) nativeCore.publishStartup(startup.getLibrary(), startup.getPreferences());
            }
            startupIndexHit.complete(startup != null);
            if (startup != null && (startup.getPreferences().getLibraryStyle() == app.mimi.player.core.LibraryStyle.CLASSIC
                    || !startup.getPreferences().getPublicFieldVisible())) {
                // The index already supplies the shelf and its public artwork. Avoid competing
                // with first layout and HWUI for CPU and heap while parsing the canonical JSON.
                nativeCore.awaitBackendDemand();
                if (isDestroyed()) return;
            }
            LibraryStore library = LibraryStore.get(this);
            if (startup != null && library.acceptStartupProjection(startup)) nativeCatalog.adoptStartup(startup.getLibrary());
            if ("qa".equals(BuildConfig.BUILD_TYPE)
                    && ("xl".equals(getIntent().getStringExtra("mimi.qa.fixture"))
                    || "xl".equals(getIntent().getStringExtra("mimi.qa.library")))) {
                try {
                    Class.forName("app.mimi.player.QaLibraryFixture")
                            .getMethod("install", Context.class, LibraryStore.class).invoke(null, this, library);
                } catch (ReflectiveOperationException failure) {
                    Log.e("MimiXL", "XL library installation failed", failure);
                    main.post(() -> { Toast.makeText(this, "XL fixture unavailable", Toast.LENGTH_LONG).show(); finish(); });
                    return;
                }
            }
            HiddenCredentials pins = HiddenCredentials.get(this);
            RemoteLibrary server = RemoteLibrary.get(this);
            MediaCatalog media = new MediaCatalog(this);
            SubtitleJobs workQueue = SubtitleJobs.get(this);
            // Prime all preference files while on the worker.
            library.nativePreferences(false);
            library.nativePreferences(true);
            server.configured();
            main.post(() -> attachBackend(library, pins, server, media, workQueue));
        });
        // Load optional sounds after the startup index and store.
        io.execute(() -> {
            android.media.SoundPool sounds=new android.media.SoundPool.Builder().setMaxStreams(2)
                    .setAudioAttributes(new android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build();
            sounds.setOnLoadCompleteListener((pool,id,status)->{
                if(status==0) main.post(()->{if(!isDestroyed())loadedSounds.add(id);});
            });
            int tap=sounds.load(this,R.raw.sticker_tap,1), open=sounds.load(this,R.raw.sticker_open,1);
            main.post(()->{
                if(isDestroyed()){sounds.release();return;}
                feedback=sounds;tapSound=tap;openSound=open;
            });
        });
    }

    private void attachBackend(LibraryStore library, HiddenCredentials pins, RemoteLibrary server,
            MediaCatalog media, SubtitleJobs workQueue) {
        if (isDestroyed() || isFinishing()) return;
        store=library; credentials=pins; remote=server; catalog=media; jobs=workQueue;
        access=new HiddenAccess(library);
        dataCommands=new CoreDataCommands(this,library,access,server,workQueue,io,artwork,main,this::finishDataCommand);
        nativeCore.backendReady();
        nativeCore.event("spectrum-permission", spectrumAllowed(), access.ticket().epoch);
        PlaybackService.onReady(serviceReady);
        store.observeContent(libraryChanged);
        store.observeScopedRows(scopedRowsChanged);
        remote.observeClassification(classificationChanged);
        jobs.observeChanges(jobsChanged);
        io.execute(() -> {
            try {
                store.installBundledAmbient();
                if (remote.configured()) RemoteLibrary.schedule(this);
            } catch (Exception failure) {
                Log.e("MimiAmbient", "Unable to load bundled ambient sounds", failure);
            }
        });
        themeBars(store.theme());
        sendLibrary();
        if (visible) main.post(remotePoll);
        if (resumed) remote.discoverLan();
        connection=new MediaController.Builder(this,new SessionToken(this,new ComponentName(this,PlaybackService.class))).buildAsync();
        connection.addListener(()->{try{controller=connection.get();observePlayback();}catch(Exception e){send("error","播放服务连接失败");}},command->main.post(command));
    }

    private void refreshLibrary() {
        if (access == null || isFinishing() || isDestroyed()) return;
        if (libraryRevision != store.contentRevision()) {
            sendLibrary();
            return;
        }
        publishClassification(access.ticket(), remote.classification(), libraryRevision);
    }

    // A room change clears the native flow, even if neither the manifest nor the works changed.
    private void publishClassification(HiddenAccess.Ticket ticket, RemoteClassification.Snapshot snapshot,
            long revision) {
        if (!ticket.hidden || (ticket.epoch == classificationEpoch && revision == libraryRevision
                && shownClassification == snapshot)) return;
        shownClassification = snapshot;
        classificationEpoch = ticket.epoch;
        io.execute(() -> {
            if (!access.valid(ticket) || store.contentRevision() != revision) return;
            JSONObject values = store.visibleClassification(ticket.hidden, snapshot);
            main.post(() -> {
                if (isDestroyed() || !access.valid(ticket) || store.contentRevision() != revision
                        || shownClassification != snapshot) return;
                nativeCore.event("classification", values, ticket.epoch);
            });
        });
    }

    private void sendLibrary() {
        if (access == null || isFinishing() || isDestroyed()) return;
        HiddenAccess.Ticket ticket = access.ticket();
        nativeCore.refreshLibrary(ticket.epoch);
        long revision = store.contentRevision();
        if (libraryRevision != revision) {
            PlaybackService service = PlaybackService.instance;
            if (service != null) {
                JSONObject current = service.state();
                if (!current.optString("trackId").isEmpty()
                        && store.track(current.optString("projectId"), current.optString("trackId")) == null) {
                    service.player.stop();
                    service.player.clearMediaItems();
                } else service.syncPrivacy();
            }
        }
        RemoteClassification.Snapshot classification = remote.classification();
        publishClassification(ticket, classification, revision);
        libraryRevision = revision;
    }
    private void sendJobs() {
        if (jobs == null || access == null || isDestroyed()) return;
        HiddenAccess.Ticket ticket = access.ticket();
        if (!ticket.hidden) return;
        io.execute(() -> {
            if (!access.valid(ticket)) return;
            JSONObject snapshot = jobs.snapshot(true);
            main.post(() -> { if (access.valid(ticket) && visible && !isDestroyed()) send("jobs", snapshot); });
        });
    }
    private void sendState() {
        PlaybackService service = PlaybackService.instance;
        if (service != null && access != null) {
            HiddenAccess.Ticket ticket = access.ticket();
            JSONObject sample = service.state(ticket.hidden);
            nativeCore.playbackSample(sample, sample.optLong("sampledAtElapsedNanos",SystemClock.elapsedRealtimeNanos()), ticket.epoch);
        }
    }

    /* ---------- player-page spectrum ---------- */
    private final SpectrumWorker spectrum = new SpectrumWorker(new Handler(Looper.getMainLooper()), SpectrumTap::new);
    private boolean spectrumWanted, spectrumAsking;
    private static final int SPECTRUM_PERMISSION = 42;

    private boolean spectrumAllowed() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void updateSpectrum(java.util.function.Consumer<Boolean> settled) {
        HiddenAccess.Ticket ticket = access == null ? null : access.ticket();
        PlaybackService service = PlaybackService.instance;
        int session = spectrumWanted && resumed && ticket != null && service != null
                && service.player instanceof VlcAudioPlayer player && spectrumAllowed()
                ? player.audioSessionId() : 0;
        spectrum.select(session, bands -> {
            if (!spectrumWanted || !resumed || ticket == null || !access.valid(ticket)
                    || service == null || service != PlaybackService.instance || !service.player.isPlaying()) return;
            nativeCore.spectrumFrame(bands, ticket.epoch);
        }, settled);
    }

    private void stopSpectrum() {
        spectrum.select(0, null, null);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(requestCode, permissions, grants);
        if (requestCode != SPECTRUM_PERMISSION) return;
        spectrumAsking = false;
        boolean granted = grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED;
        if (granted && spectrumWanted) updateSpectrum(null);
        send("spectrum-permission", granted);
    }

    private void send(String type, Object payload) {
        if (isFinishing() || isDestroyed() || access == null) return;
        long epoch = access.ticket().epoch;
        nativeCore.event(type, payload, epoch);
    }

    private void result(int id, Object value, String error) {
        nativeCore.resolve(id, value, error);
    }

    private boolean result(int id, HiddenAccess.Ticket ticket, String projectId, Object value, Exception error) {
        if ((ticket.hidden && !visible) || !access.allows(ticket, projectId)) return false;
        result(id, value, error == null ? "" : ticket.hidden ? "操作失败，请重试" : error.getMessage());
        return true;
    }

    private boolean biometricAvailable() { return Build.VERSION.SDK_INT >= 30 && HiddenBiometrics.available(this); }

    private JSONObject privacyOptions() {
        boolean available = biometricAvailable();
        return LibraryStore.obj("configured", credentials.configured(), "biometricAvailable", available,
                "biometricEnabled", available && credentials.biometricEnabled(), "purpose", challenge,
                "moveCount", moveProjects.size());
    }

    private void prepareChallenge(String purpose, String projectId) {
        challenge = purpose;
        moveProject = projectId;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    private boolean canAuthenticate(HiddenAccess.Ticket ticket) {
        return visible && access.valid(ticket) && getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(android.app.KeyguardManager.class).isDeviceLocked();
    }

    private void finishChallenge() {
        challenge = "";
        moveProject = "";
        moveProjects = Collections.emptySet();
        if (!access.ticket().hidden && !obscured) {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }

    private View privacyShield;
    private long releasingEpoch = -1;

    void onNativeDrawn() { nativeCore.requireBackend(); }

    @Override public void onUserInteraction() {
        super.onUserInteraction();
        if (store == null) nativeCore.requireBackend();
    }

    /** Shell calls after composing the public route with all outgoing hidden content removed. */
    public void acknowledgePublicFrame(long epoch) {
        if (access == null || isDestroyed() || !obscured || releasingEpoch == epoch) return;
        HiddenAccess.Ticket ticket = access.ticket();
        if (ticket.hidden || ticket.epoch != epoch) return;
        releasingEpoch = epoch;
        ViewGroup decor = (ViewGroup) getWindow().getDecorView();
        if (privacyShield != null) {
            decor.removeView(privacyShield);
            privacyShield = null;
        }
        // Keep FLAG_SECURE until the public-only frame has actually been submitted.
        decor.getViewTreeObserver().registerFrameCommitCallback(() -> {
            if (!access.valid(ticket) || isDestroyed()) return;
            obscured = false;
            if (challenge.isEmpty()) finishChallenge();
        });
        decor.invalidate();
    }

    private void coverPrivateFrame() {
        obscured=true;
        if (privacyShield != null) return;
        ViewGroup decor=(ViewGroup)getWindow().getDecorView();
        privacyShield=new View(this);
        privacyShield.setBackgroundColor(getColor(R.color.mimi_day_paper));
        privacyShield.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        privacyShield.setClickable(true);
        decor.addView(privacyShield,new ViewGroup.LayoutParams(-1,-1));
    }

    private void changeScope(boolean hidden, String destination) {
        detachVideo(nativeVideoView);
        clearLocalTrackPreparation();
        mediaScan++;
        setVideoFullscreen(false);
        hideVideo();
        spectrumWanted = false;
        stopSpectrum();
        HiddenAccess.Ticket ticket = access.changeScope(hidden);
        nativeCatalog = new NativeCatalog();
        nativeCore.changeScope(hidden, ticket.epoch, destination);
        themeBars(store.theme());
        send("privacy", LibraryStore.obj("hidden", hidden, "destination", destination));
        playerSubtitles.cancel();
        sendLibrary();
        sendState();
        if (hidden) io.execute(() -> {
            JSONObject values = new AiSettings(this).publicConfig();
            main.post(() -> { if (access.valid(ticket) && visible) send("ai-config", values); });
        });
        sendJobs();
    }

    private void clearLocalTrackPreparation() {
        if (remote != null) remote.cancelPrefix(0);
        PlaybackService service = PlaybackService.instance;
        if (service != null) service.clearLocalTrackPreparation();
    }

    private void lockHidden(boolean pause) {
        if (access == null || (!access.ticket().hidden && challenge.isEmpty())) return;
        if (pause && access.ticket().hidden) {
            PlaybackService service = PlaybackService.instance;
            if (service != null) {
                try { service.exitPrivatePlayback(); }
                catch (RuntimeException failure) {
                    Log.e("MimiPrivacy", "Could not save private playback progress", failure);
                }
            }
            importDestination = null;
        }
        if (biometric != null) {
            CancellationSignal cancellation = biometric;
            biometric = null;
            cancellation.cancel();
        }
        if (archiveTicket != null && archiveTicket.hidden) {
            pendingArchive = null;
            archiveTicket = null;
            archiveProject = "";
        }
        coverPrivateFrame();
        finishChallenge();
        changeScope(false, "public");
    }

    private void changeVisibility(String projectId, boolean hidden) throws Exception {
        PlaybackService service = PlaybackService.instance;
        if (service != null && projectId.equals(service.currentProjectId())) service.remember();
        store.setHidden(projectId, hidden);
        visibilityChanged(hidden);
    }

    private void visibilityChanged(boolean hidden) {
        PlaybackService service = PlaybackService.instance;
        if (service != null) {
            service.syncPrivacy();
            if (hidden && store.isHidden(service.currentProjectId()) && !service.player.getPlayWhenReady()) {
                service.player.stop();
                service.player.clearMediaItems();
            }
        }
        SubtitleJobs.get(this).visibilityChanged();
    }

    private void authenticated(int requestId) {
        String purpose = challenge;
        if ("move".equals(purpose)) {
            moveAuthenticatedProjects(requestId);
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        challenge = "";
        moveProject = "";
        result(requestId, true, "");
        changeScope(true, "hidden");
        if ("export".equals(purpose) && export != null && exportDestination != null) {
            ExportRequest request = export;
            Uri destination = exportDestination;
            export = null;
            exportDestination = null;
            exportSubtitle(request, destination);
        }
        if ("import".equals(purpose) && importDestination != null) importSelectedDocument(access.ticket());
    }

    private Set<String> batchProjectIds(JSONObject payload) throws Exception {
        JSONArray requested = payload.getJSONArray("projectIds");
        if (requested.length() == 0 || requested.length() > 20_000) throw new IOException("选择的作品数量无效");
        Set<String> ids = new LinkedHashSet<>();
        for (int i = 0; i < requested.length(); i++) {
            Object value = requested.get(i);
            if (!(value instanceof String) || ((String) value).isEmpty() || ((String) value).length() > 128) {
                throw new IOException(HiddenAccess.UNAVAILABLE);
            }
            ids.add((String) value);
        }
        return Collections.unmodifiableSet(ids);
    }

    private void moveAuthenticatedProjects(int requestId) {
        HiddenAccess.Ticket ticket = access.ticket();
        Set<String> ids = moveProjects;
        PlaybackService service = PlaybackService.instance;
        if (service != null) service.remember();
        pinBusy = true;
        authentication.execute(() -> {
            boolean completed = false;
            try {
                if (access.valid(ticket)) {
                    store.setHidden(ids, true);
                    completed = true;
                }
            } catch (Exception ignored) {}
            boolean moved = completed;
            main.post(() -> {
                pinBusy = false;
                if (moved) visibilityChanged(true);
                if (!access.valid(ticket) || moveProjects != ids || isDestroyed()) {
                    if (moved) sendLibrary();
                    return;
                }
                if (!moved) {
                    result(requestId, null, "无法移入隐藏空间，请检查所选作品");
                    return;
                }
                coverPrivateFrame();
                finishChallenge();
                result(requestId, true, "");
                changeScope(false, "public");
            });
        });
    }

    private void removeBatch(JSONObject payload, HiddenAccess.Ticket ticket, int requestId) throws Exception {
        Set<String> ids = batchProjectIds(payload);
        io.execute(() -> {
            if (!access.valid(ticket)) return;
            try {
                store.removeProjects(ids, ticket.hidden);
            } catch (Exception error) {
                main.post(() -> {
                    if (access.valid(ticket)) result(requestId, null, "无法移除，请检查所选作品");
                });
                return;
            }
            boolean jobsSaved = true;
            try { SubtitleJobs.get(this).cancelProjects(ids); }
            catch (RuntimeException error) { jobsSaved = false; }
            boolean reportJobError = !jobsSaved;
            main.post(() -> {
                if (access.valid(ticket)) result(requestId, true, "");
                sendLibrary();
                sendState();
                sendJobs();
                if (reportJobError && access.valid(ticket)) send("error", "作品已移除，字幕任务状态未保存");
            });
        });
    }

    private void checkPin(String action, JSONObject payload, int requestId) throws IOException {
        HiddenAccess.Ticket ticket = access.ticket();
        boolean change = "hidden-pin-change".equals(action);
        boolean setup = "hidden-pin-setup".equals(action);
        if (!canAuthenticate(ticket) || (change ? !ticket.hidden : challenge.isEmpty() || ticket.hidden)) {
            throw new IOException(HiddenAccess.UNAVAILABLE);
        }
        if (pinBusy || biometric != null) throw new IOException("正在验证，请稍候");
        String purpose = challenge, projectId = moveProject;
        boolean enrollOnEntry = "open".equals(purpose) && !change && payload.optBoolean("enableBiometric");
        pinBusy = true;
        authentication.execute(() -> {
            Exception failure = null;
            try {
                if (setup || change) credentials.setPin(payload.optString("pin"), payload.optString("confirmation"),
                        change ? payload.optString("previous") : null);
                else credentials.verify(payload.optString("pin"));
            } catch (Exception error) { failure = error; }
            Exception outcome = failure;
            main.post(() -> {
                pinBusy = false;
                if (!canAuthenticate(ticket) || !challenge.equals(purpose) || !moveProject.equals(projectId)) return;
                if (outcome != null) {
                    result(requestId, null, outcome instanceof IOException ? outcome.getMessage() : "密码验证失败，请重试");
                } else if (change) {
                    result(requestId, privacyOptions(), "");
                } else if (enrollOnEntry && biometricAvailable() && !credentials.biometricEnabled()) {
                    biometricPrompt(ticket, true, requestId);
                } else authenticated(requestId);
            });
        });
    }

    private void showBiometric(boolean enable, JSONObject payload, int requestId) throws Exception {
        HiddenAccess.Ticket ticket = access.ticket();
        if (!canAuthenticate(ticket) || !biometricAvailable() || pinBusy || biometric != null
                || (enable ? !ticket.hidden : ticket.hidden || challenge.isEmpty() || !credentials.biometricEnabled())) {
            throw new IOException(HiddenAccess.UNAVAILABLE);
        }
        if (enable) {
            pinBusy = true;
            authentication.execute(() -> {
                Exception failure = null;
                try { credentials.verify(payload.optString("pin")); }
                catch (Exception error) { failure = error; }
                Exception outcome = failure;
                main.post(() -> {
                    pinBusy = false;
                    if (!canAuthenticate(ticket)) return;
                    if (outcome == null) biometricPrompt(ticket, true, requestId);
                    else result(requestId, null, outcome instanceof IOException ? outcome.getMessage() : "密码验证失败，请重试");
                });
            });
        } else biometricPrompt(ticket, false, requestId);
    }

    private void biometricPrompt(HiddenAccess.Ticket ticket, boolean enabling, int requestId) {
        if (Build.VERSION.SDK_INT < 30) return;
        String purpose = challenge, projectId = moveProject;
        CancellationSignal signal = new CancellationSignal();
        biometric = signal;
        try {
            HiddenBiometrics.prompt(this, enabling, signal, success -> {
                if (biometric != signal) return;
                biometric = null;
                if (!canAuthenticate(ticket) || !challenge.equals(purpose) || !moveProject.equals(projectId)) return;
                if (enabling) finishBiometricEnrollment(ticket, requestId, success);
                else if (success) authenticated(requestId);
                else result(requestId, null, "指纹验证未完成，请重试或使用密码");
            });
        } catch (Exception failure) {
            biometric = null;
            if (enabling) finishBiometricEnrollment(ticket, requestId, false);
            else {
                authentication.execute(() -> {
                    try { if(access.valid(ticket)) credentials.biometricEnabled(false); } catch (Exception ignored) {}
                });
                result(requestId, null, "指纹快捷解锁不可用，请使用密码");
            }
        }
    }

    private void finishBiometricEnrollment(HiddenAccess.Ticket ticket, int requestId, boolean success) {
        authentication.execute(() -> {
            if (!access.valid(ticket)) return;
            boolean enabled = false;
            if (success) {
                try { credentials.biometricEnabled(true); enabled = true; } catch (Exception ignored) {}
            }
            final boolean committed = enabled;
            main.post(() -> {
                if (!canAuthenticate(ticket) || isDestroyed()) return;
                String error=committed ? "" : "指纹未启用";
                if (ticket.hidden) result(requestId, committed ? privacyOptions() : null, error);
                else {
                    authenticated(requestId);
                    if (!committed) send("error", error);
                }
            });
        });
    }

    private boolean performPrivacy(String action, JSONObject payload, int id) throws Exception {
        HiddenAccess.Ticket ticket = access.ticket();
        switch (action) {
            case "hidden-prepare":
                if (ticket.hidden || !canAuthenticate(ticket) || !challenge.isEmpty()) throw new IOException(HiddenAccess.UNAVAILABLE);
                String projectId = payload.optString("projectId");
                Set<String> requested = payload.has("projectIds") ? batchProjectIds(payload)
                        : projectId.isEmpty() ? Collections.emptySet() : Collections.singleton(projectId);
                if (!requested.isEmpty()) store.requireProjects(requested, false);
                prepareChallenge(requested.isEmpty() ? "open" : "move", "");
                moveProjects = requested;
                result(id, privacyOptions(), "");
                return true;
            case "hidden-cancel":
                if (pinBusy || biometric != null || ticket.hidden) throw new IOException(HiddenAccess.UNAVAILABLE);
                if ("export".equals(challenge)) {
                    export = null;
                    exportDestination = null;
                }
                if ("import".equals(challenge)) importDestination = null;
                finishChallenge();
                result(id, true, "");
                return true;
            case "hidden-options":
                if (!ticket.hidden) throw new IOException(HiddenAccess.UNAVAILABLE);
                result(id, privacyOptions(), "");
                return true;
            case "hidden-pin-setup":
            case "hidden-pin-unlock":
            case "hidden-pin-change":
                checkPin(action, payload, id);
                return true;
            case "hidden-biometric-unlock":
            case "hidden-biometric-enable":
                showBiometric("hidden-biometric-enable".equals(action), payload, id);
                return true;
            case "hidden-biometric-disable":
                if (!ticket.hidden) throw new IOException(HiddenAccess.UNAVAILABLE);
                authentication.execute(() -> {
                    try {
                        if(!access.valid(ticket))return;
                        credentials.biometricEnabled(false);
                        main.post(()->{if(access.valid(ticket))result(id,privacyOptions(),"");});
                    } catch(Exception failure){main.post(()->{if(access.valid(ticket))result(id,null,"无法更新指纹设置");});}
                });
                return true;
            case "hidden-restore": {
                if (!ticket.hidden) throw new IOException(HiddenAccess.UNAVAILABLE);
                String pid=payload.optString("projectId");
                access.require(ticket,pid);
                PlaybackService player=PlaybackService.instance;
                if(player!=null && pid.equals(player.currentProjectId()))player.remember();
                storeRequest(ticket,id,pid,()->{store.setHidden(pid,false);return true;},
                        ok->{visibilityChanged(false);sendLibrary();sendState();sendJobs();});
                return true;
            }
            case "hidden-lock":
                result(id, true, "");
                if (ticket.hidden) lockHidden(true);
                return true;
            default:
                return false;
        }
    }

    private void scanMedia(HiddenAccess.Ticket ticket, int token) {
        int scan = ++mediaScan;
        catalogReader.execute(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            if (scan != mediaScan || !access.valid(ticket)) return;
            JSONObject found = new JSONObject();
            ArrayList<MediaCatalog.Source> missing = new ArrayList<>();
            for (MediaCatalog.Source source : store.mediaSources(ticket.hidden)) {
                int flags = catalog.cached(source);
                if (flags == MediaCatalog.UNKNOWN) missing.add(source);
                else LibraryStore.put(found, source.id, flags);
            }
            publishMedia(ticket, scan, token, found, missing.isEmpty());
            if (missing.isEmpty()) return;
            SharedPreferences.Editor changes = catalog.edit();
            JSONObject batch = new JSONObject();
            long published = SystemClock.elapsedRealtime();
            try {
                for (MediaCatalog.Source source : missing) {
                    if (scan != mediaScan || !access.valid(ticket) || Thread.currentThread().isInterrupted()) return;
                    int flags = catalog.cached(source);
                    if (flags == MediaCatalog.UNKNOWN) flags = catalog.probe(source, changes);
                    LibraryStore.put(batch, source.id, flags);
                    if (SystemClock.elapsedRealtime() - published >= 600) {
                        publishMedia(ticket, scan, token, batch, false);
                        batch = new JSONObject();
                        published = SystemClock.elapsedRealtime();
                    }
                }
                publishMedia(ticket, scan, token, batch, true);
            } finally {
                changes.apply();
            }
        });
    }

    private void publishMedia(HiddenAccess.Ticket ticket, int scan, int token, JSONObject flags, boolean done) {
        main.post(() -> {
            if (scan == mediaScan && access.valid(ticket) && (!ticket.hidden || visible)) {
                send("media-index", LibraryStore.obj("token", token, "flags", flags, "done", done));
            }
        });
    }

    private void hideVideo() {
        if (videoService != null && videoService == PlaybackService.instance) videoService.videoPane(null, "", false);
        videoService = null;
        if (nativeVideoView != null) {
            nativeVideoView.setVisibility(View.INVISIBLE);
            nativeVideoView.setKeepScreenOn(false);
        }
    }

    private void setVideoFullscreen(boolean fullscreen) {
        if (videoFullscreen == fullscreen) return;
        videoFullscreen = fullscreen;
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (fullscreen) {
            inlineOrientation = getRequestedOrientation();
            bars.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            bars.hide(WindowInsetsCompat.Type.systemBars());
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        } else {
            bars.show(WindowInsetsCompat.Type.systemBars());
            setRequestedOrientation(inlineOrientation);
        }
        themeBars(store.theme());
        ViewCompat.requestApplyInsets(getWindow().getDecorView());
    }

    private void syncVideo() {
        if (nativeVideoView != null) {
            PlaybackService active=PlaybackService.instance;
            String id=nativeVideoWork+":"+nativeVideoTrack;
            if (!resumed || obscured || active==null || !access.allows(nativeVideoTicket,nativeVideoWork)
                    || !id.equals(active.currentMediaId())) { hideVideo();return; }
            nativeVideoView.setVisibility(View.VISIBLE);
            nativeVideoView.setKeepScreenOn(active.player.isPlaying());
            active.videoPane(nativeVideoView,id,nativeVideoCaptions);
            videoService=active;
        }
    }

    /** Only the result and any window or Media3 operation run on the Activity looper. */
    private void storeRequest(HiddenAccess.Ticket ticket, int id, String projectId, Callable<Object> operation,
            java.util.function.Consumer<Object> after) {
        io.execute(() -> {
            if (!access.valid(ticket)) return;
            try {
                if (!projectId.isEmpty()) access.require(ticket, projectId);
                Object value = operation.call();
                main.post(() -> {
                    if (isDestroyed() || !access.valid(ticket) || (ticket.hidden && !visible)) return;
                    result(id, value, "");
                    if (after != null) after.accept(value);
                });
            } catch (Exception failure) {
                main.post(() -> {
                    if (access.valid(ticket) && !isDestroyed()) result(id, null, ticket.hidden
                            ? "操作失败，请重试" : failure.getMessage());
                });
            }
        });
    }

    private void finishDataCommand(String action,HiddenAccess.Ticket ticket,int id,String workId,Object value,Exception error) {
        if (isDestroyed() || !access.valid(ticket) || (ticket.hidden && !visible)
                || (!workId.isEmpty() && !access.allows(ticket,workId))) {
            nativeCore.resolve(id, null, HiddenAccess.UNAVAILABLE);
            return;
        }
        if(error!=null){
            String message;
            if(ticket.hidden) message="操作失败，请重试";
            else if(action.startsWith("remote-") || "classification-edit".equals(action))message=remoteError(error);
            else if("audio-details".equals(action))message="无法读取曲目信息";
            else message=error.getMessage();
            result(id,null,message==null||message.isEmpty()?"操作失败，请重试":message);
            return;
        }
        if (value instanceof app.mimi.player.core.Preferences committed) {
            nativeCore.confirmPreferences(ticket.epoch, committed);
            result(id, true, "");
            return;
        }
        result(id, value, "");
        switch(action) {
            case "favorite" -> send("favorite",LibraryStore.obj("projectId",workId,"favorite",value));
            case "subtitle-pref","remote-pair" -> sendLibrary();
            case "remote-offline-clear","remote-offline-delete" -> sendLibrary();
            case "ai-config-save" -> send("ai-config",value);
            case "ai-save-draft" -> { sendLibrary();sendJobs(); }
            case "classification-edit" -> {
                if(value instanceof JSONObject reply)nativeCore.event("classification",reply.optJSONObject("classification"),ticket.epoch);
            }
            default -> { }
        }
    }

    private void perform(String action,JSONObject p,int requestId){
        try{
            if (performPrivacy(action, p, requestId)) return;
            HiddenAccess.Ticket ticket = access.ticket();
            PlaybackService service=PlaybackService.instance;
            access.requireCommand(this, ticket, action, p, service == null ? "" : service.currentProjectId());
            switch(action){
                case "spectrum": {
                    spectrumWanted = p.optBoolean("on");
                    boolean allowed = spectrumAllowed();
                    if (spectrumWanted && !allowed && p.optBoolean("ask") && !spectrumAsking) {
                        spectrumAsking = true;
                        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, SPECTRUM_PERMISSION);
                    }
                    updateSpectrum(running -> {
                        if (access.valid(ticket)) result(requestId, LibraryStore.obj("permission", allowed, "running", running), "");
                        else result(requestId, null, HiddenAccess.UNAVAILABLE);
                    });
                    return;
                }
                case "warm-playback-route":
                    if (visible) remote.prewarm();
                    result(requestId, true, "");
                    return;
                case "press-track":
                    if (visible && resumed && !obscured) {
                        JSONObject project = store.project(p.optString("projectId"));
                        JSONObject track = project == null ? null : LibraryStore.findTrack(project, p.optString("trackId"));
                        if (track != null && track.optLong("clipStart") == 0) {
                            Uri ref = Uri.parse(track.optString("uri"));
                            String format = ref.getLastPathSegment();
                            if (RemoteLibrary.isRemote(ref) && format != null
                                    && !MediaFormats.preferVideoDecoder(format)) {
                                remote.preparePrefix(p.getInt("press"), ref, trackReader);
                            }
                        }
                    }
                    result(requestId, true, "");
                    return;
                case "cancel-track-press":
                    remote.cancelPrefix(p.getInt("press"));
                    result(requestId, true, "");
                    return;
                case "prepare-local-track":
                    if (service != null && visible && resumed && !obscured) {
                        service.prepareLocalTrack(p.optString("projectId"), p.optString("trackId"));
                    }
                    result(requestId, true, "");
                    return;
                case "clear-local-track-preparation":
                    clearLocalTrackPreparation();
                    result(requestId, true, "");
                    return;
                case "listening-stats": {
                    if (service != null) service.flushListening();
                    ListeningStats stats = ListeningStats.get(this);
                    String period = p.optString("period", "today");
                    stats.worker.execute(() -> {
                        if (!access.valid(ticket)) return;
                        try {
                            JSONObject values = stats.snapshot(store, ticket.hidden, period);
                            main.post(() -> {
                                if (access.valid(ticket) && (!ticket.hidden || visible)) result(requestId, values, "");
                            });
                        } catch (RuntimeException error) {
                            main.post(() -> {
                                if (access.valid(ticket) && (!ticket.hidden || visible)) result(requestId, null,
                                        "无法读取播放统计");
                            });
                        }
                    });
                    return;
                }
                case "remote-sync":
                    if (ticket.hidden) throw new IOException(HiddenAccess.UNAVAILABLE);
                    remoteSync(ticket);
                    result(requestId,true,"");
                    return;
                case "remote-download": {
                    String pid=p.optString("projectId");
                    access.require(ticket,pid);
                    JSONObject work=store.project(pid);
                    if(work==null||work.optString("remoteOrigin").isEmpty())throw new IOException("找不到远程作品");
                    remote.worker.execute(()->{
                        if(!access.allows(ticket,pid))return;
                        try{
                            remote.downloadWork(pid,ids->main.post(()->{
                                if(!isDestroyed()&&access.allows(ticket,pid))send("remote-download-progress",LibraryStore.obj("projectId",pid,"trackIds",ids));
                            }));
                            JSONObject status=remote.workStatus(work);
                            main.post(()->{if(!isDestroyed()&&access.allows(ticket,pid))send("remote-download",LibraryStore.obj("projectId",pid,"status",status));});
                        }catch(Exception failure){
                            main.post(()->{if(!isDestroyed()&&access.allows(ticket,pid))send("remote-download",LibraryStore.obj("projectId",pid,"error",remoteError(failure)));});
                        }
                    });
                    result(requestId,true,"");return;
                }
                case "video-fullscreen": {
                    boolean enabled = p.optBoolean("enabled");
                    if (enabled) {
                        String projectId = p.optString("projectId");
                        access.require(ticket, projectId);
                        JSONObject track = store.track(projectId, p.optString("trackId"));
                        if (!resumed || track == null || !MediaFormats.container(track.optString("format"))) {
                            throw new IOException("当前曲目无法全屏播放");
                        }
                    }
                    setVideoFullscreen(enabled);
                    result(requestId, true, "");
                    return;
                }
                case "media-index": scanMedia(ticket, p.optInt("token")); result(requestId,true,""); return;
                case "video-probe": {
                    String projectId = p.optString("projectId");
                    JSONObject track = store.track(projectId, p.optString("trackId"));
                    if (track == null || !MediaFormats.container(track.optString("format"))) {
                        result(requestId, 0, ""); return;
                    }
                    MediaCatalog.Source source = new MediaCatalog.Source(projectId, track);
                    trackReader.execute(() -> {
                        if (!access.allows(ticket, projectId)) return;
                        int value = catalog.cached(source);
                        if (value == MediaCatalog.UNKNOWN) {
                            SharedPreferences.Editor changes = catalog.edit();
                            value = catalog.probe(source, changes);
                            changes.apply();
                        }
                        int flags = value;
                        main.post(() -> result(requestId, ticket, projectId, flags, null));
                    });
                    return;
                }
                case "ai-start":
                    if(!ticket.hidden&&Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},41);
                    String startProject = p.optString("projectId");
                    io.execute(() -> {
                        try {
                            access.require(ticket, startProject);
                            SubtitleJobs jobs = SubtitleJobs.get(this);
                            Object value = p.optBoolean("project") ? LibraryStore.obj("count", jobs.enqueueProject(startProject))
                                    : jobs.enqueue(startProject, p.optString("trackId"), p.optString("mode", "auto"));
                            main.post(() -> {
                                try {
                                    SubtitleJobService.start(this);
                                    result(requestId, ticket, startProject, value, null);
                                    sendJobs();
                                } catch (Exception failure) {
                                    result(requestId, ticket, startProject, null, new IOException("无法启动后台任务，请重新打开应用后继续"));
                                }
                            });
                        } catch (Exception failure) { main.post(() -> result(requestId, ticket, startProject, null, failure)); }
                    });
                    return;
                case "ai-export":
                    chooseSubtitleDestination(p, ticket);
                    result(requestId, true, "");
                    return;
                case "import":
                    if(importing)throw new Exception("正在导入作品");importMode=p.optString("mode","project");
                    Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);startActivityForResult(intent,40);result(requestId,true,"");return;
                case "import-files":
                    if(importing)throw new Exception("正在导入作品");Intent choose=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);startActivityForResult(choose,43);result(requestId,true,"");return;
                case "import-password":
                    if (pendingArchive == null || archiveTicket != ticket) throw new IOException("请重新选择作品包");
                    if (!archiveProject.isEmpty()) access.require(ticket, archiveProject);
                    scanArchive(pendingArchive, p.optString("password"), ticket, archiveProject);
                    result(requestId, true, "");
                    return;
                case "import-cancel":
                    if (importCancellation != null && access.valid(importTaskTicket)) importCancellation.cancel();
                    result(requestId, true, "");
                    return;
                case "convert-audio":convertAudio(p.optString("projectId"),p.optString("trackId"),ticket);result(requestId,true,"");return;
                case "restore-audio": {
                    String pid = p.optString("projectId"), tid = p.optString("trackId");
                    storeRequest(ticket, requestId, pid, () -> { store.restoreOriginal(pid,tid); return true; },
                            ok -> {reloadCurrent(pid, tid); sendState();}); return;
                }
                case "refresh":
                    JSONObject existing=store.project(p.optString("projectId"));if(existing==null)throw new Exception("作品不存在");
                    if ("remote".equals(existing.optString("importMode"))) remoteSync(ticket);
                    else if(!existing.optString("archiveUri").isEmpty())scanArchive(Uri.parse(existing.optString("archiveUri")),"",ticket,p.optString("projectId"));
                    else if ("bundled-ambient".equals(existing.optString("importMode"))) throw new IOException("此环境音已内置");
                    else scan(Uri.parse(existing.optString("root")),existing.optString("importMode","project"),ticket,p.optString("projectId"));
                    result(requestId,true,"");return;
                case "remove-batch":
                    removeBatch(p, ticket, requestId);
                    return;
                case "remove": {
                    String pid = p.optString("projectId");
                    if (service != null && pid.equals(service.currentProjectId())) {
                        service.remember(); service.player.stop(); service.player.clearMediaItems();
                    }
                    storeRequest(ticket, requestId, pid, () -> {jobs.cancelProject(pid);store.remove(pid);return true;},
                            ok -> {sendState();sendJobs();});return;
                }
                case "feedback":
                    int effect="open".equals(p.optString("kind"))?openSound:tapSound;
                    boolean quiet=(controller!=null&&controller.getPlayWhenReady())||(PlaybackService.instance!=null&&PlaybackService.instance.player.getPlayWhenReady());
                    boolean played=!quiet&&feedback!=null&&store.clickSounds()&&loadedSounds.contains(effect)&&feedback.play(effect,.55f,.55f,1,0,1)>0;
                    result(requestId,played,"");return;
                case "click-sounds":store.preference("clickSounds",p.optBoolean("value",true));break;
                case "caption-size":int captionSize=p.optInt("value",20);if(captionSize!=20&&captionSize!=22&&captionSize!=24)throw new Exception("不支持的字幕大小");store.preference("captionSize",captionSize);break;
                case "library-columns": {
                    int columns = p.optInt("value");
                    if (columns < 2 || columns > 4) throw new IOException("请选择每行 2 至 4 部作品");
                    store.preference("libraryColumns", columns);
                    break;
                }
                case "theme": {
                    String theme = p.optString("value");
                    if (!"smart".equals(theme) && !"light".equals(theme) && !"dark".equals(theme)) {
                        throw new IOException("主题不可用");
                    }
                    store.preference("theme", theme);
                    themeBars(theme);
                    break;
                }
                case "ui-style": {
                    String style = p.optString("value");
                    if (!"vinyl".equals(style) && !"sticker".equals(style)) {
                        throw new IOException("界面风格不可用");
                    }
                    store.preference("uiStyle", style);
                    themeBars(store.theme());
                    break;
                }
                case "public-tab": {
                    if (ticket.hidden) throw new IOException(HiddenAccess.UNAVAILABLE);
                    String tab = p.optString("value");
                    if (!"ambient".equals(tab) && !"ost".equals(tab)) throw new IOException("栏目不可用");
                    store.rememberPublicTab(tab);
                    nativeCore.event("preferences", null, ticket.epoch);
                    result(requestId, true, "");
                    return;
                }
                case "subtitles":
                    String projectId = p.optString("projectId");
                    playerSubtitles.read(() -> {
                        access.require(ticket, projectId);
                        return store.subtitlePayload(projectId, p.optString("trackId"), p.optString("selected"));
                    }, (content, failure) -> {
                        Exception message = failure == null || failure instanceof RemoteLibrary.FileRequestException
                                ? failure : new IOException("无法读取字幕，请刷新或重新导入文件夹");
                        if (failure instanceof CancellationException || !result(requestId, ticket, projectId, content, message)) {
                            result(requestId, null, HiddenAccess.UNAVAILABLE);
                        }
                    });
                    return;
                default:
                    if(service==null||service.player==null)throw new Exception("播放服务正在连接，请稍后重试");
                    Player transport = service.player;
                    switch(action){
                        case "play": {
                            String playProject = p.optString("projectId");
                            String playTrack = p.optString("trackId");
                            service.loadAsync(playProject,playTrack,p.optLong("position"),true,true,
                                    () -> !isDestroyed() && access.allows(ticket,playProject), failure -> {
                                        if (!access.valid(ticket) || isDestroyed()) return;
                                        if (!result(requestId,ticket,playProject,true,failure)) {
                                            result(requestId,null,HiddenAccess.UNAVAILABLE);
                                        } else if (failure==null || failure instanceof CancellationException) sendState();
                                    });
                            return;
                        }
                        case "toggle":
                            boolean requested = p.optBoolean("playWhenReady", !transport.getPlayWhenReady());
                            if (!requested) { transport.pause(); service.remember(); }
                            else {
                                if (transport.getPlaybackState() == Player.STATE_IDLE) transport.prepare();
                                transport.play();
                            }
                            break;
                        case "seek":transport.seekTo(Math.max(0,p.optLong("position")));service.remember();break;
                        case "previous":if(transport.hasPreviousMediaItem())transport.seekToPreviousMediaItem();else transport.seekTo(0);service.remember();break;
                        case "next":if(transport.hasNextMediaItem())transport.seekToNextMediaItem();service.remember();break;
                        case "speed":float speed=(float)Math.max(0.5,Math.min(2,p.optDouble("value",1)));transport.setPlaybackSpeed(speed);store.preference("speed",speed);break;
                        case "repeat": {
                            String current = service.currentProjectId();
                            if (!current.isEmpty()) access.require(ticket, current);
                            int mode = Math.max(0, Math.min(2, p.optInt("value")));
                            transport.setRepeatMode(mode);
                            store.preference(store.isAmbient(current) ? "ambientRepeat" : "repeat", mode);
                            break;
                        }
                        case "volume": {
                            String current = service.currentProjectId();
                            if (!current.isEmpty()) access.require(ticket, current);
                            float volume = (float) Math.max(0, Math.min(1, p.optDouble("value", 1)));
                            transport.setVolume(volume);
                            store.preference(store.isAmbient(current) ? "ambientVolume" : "volume", volume);
                            break;
                        }
                        case "sleep":service.setSleepTimer(p.optInt("minutes"));break;
                        case "ab":if(service.abA<0)service.abA=transport.getCurrentPosition();else if(service.abB<0){if(transport.getCurrentPosition()<service.abA+500)throw new Exception("终点需晚于起点");service.abB=transport.getCurrentPosition();}else{service.abA=-1;service.abB=-1;}break;
                        default:throw new Exception("不支持的操作");
                    }
            }
            result(requestId,true,"");
            switch (action) {
                case "play": case "toggle": case "seek": case "previous": case "next": case "ab": case "sleep":
                    break;
                case "theme": case "ui-style": case "caption-size": case "library-columns":
                case "click-sounds": case "speed": case "repeat": case "volume":
                    send("preferences", store.controlPreferences());
                    break;
                default:
                    sendLibrary();
            }
            sendState();
        }catch(Exception e){result(requestId,null,e.getMessage()==null?"操作失败":e.getMessage());}
    }
    private void themeBars(String theme) {
        boolean asmr = access != null && access.ticket().hidden;
        boolean dark = videoFullscreen || "dark".equals(theme) || ("smart".equals(theme) && asmr);
        boolean sticker = store != null && "sticker".equals(store.uiStyle());
        int color = videoFullscreen ? Color.BLACK
                : sticker ? (dark ? 0xFF121016 : 0xFFEEEDF3)
                : getColor(dark ? R.color.mimi_night_paper : R.color.mimi_day_paper);
        getWindow().setStatusBarColor(color);
        getWindow().setNavigationBarColor(color);
        getWindow().getDecorView().setBackgroundColor(color);
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        bars.setAppearanceLightStatusBars(!dark);
        bars.setAppearanceLightNavigationBars(!dark);
    }

    private static String remoteError(Exception error) {
        if (error instanceof java.net.SocketException || error instanceof java.net.UnknownHostException
                || error instanceof javax.net.ssl.SSLException || error instanceof java.net.SocketTimeoutException) {
            return "连不上电脑，请检查网络和资料库服务";
        }
        return error instanceof IOException && error.getMessage() != null ? error.getMessage() : "同步失败，请重试";
    }

    private void remoteSync(HiddenAccess.Ticket ticket) {
        SyncRun run = SyncRun.start(this, null);
        if (run == null) return;
        remote.worker.execute(() -> {
            try {
                JSONObject updated = remote.sync(run);
                run.finish(null);
                main.post(() -> {
                    if (isDestroyed() || !access.valid(ticket)) return;
                    refreshLibrary();
                    JSONObject status = ticket.hidden ? updated : LibraryStore.obj(
                            "lastSync", updated.optLong("lastSync"), "route", updated.optString("route"),
                            "pending", updated.optBoolean("pending"));
                    send("remote-sync",status);
                });
            } catch (Exception error) {
                run.finish(error);
                main.post(() -> {
                    if (!isDestroyed() && access.valid(ticket)) send("remote-sync",LibraryStore.obj("error",remoteError(error)));
                });
            }
        });
    }
    private void publishImport() {
        PlaybackService service = PlaybackService.instance;
        if (service != null) service.syncPrivacy();
        SubtitleJobs.get(this).visibilityChanged();
        sendLibrary();
        sendJobs();
    }

    private boolean scanVisible(HiddenAccess.Ticket ticket, String projectId) {
        return access.valid(ticket) && (projectId.isEmpty() || access.allows(ticket, projectId));
    }

    private void scan(Uri uri, String mode, HiddenAccess.Ticket ticket, String projectId) {
        if (importing) { send("error", "正在导入作品"); return; }
        importing = true;
        send("scan", true);
        io.execute(() -> {
            try {
                if (!scanVisible(ticket, projectId)) return;
                int count = "single".equals(mode) ? store.importSingle(uri) : store.importTree(uri, mode);
                if (remote.configured()) {
                    remote.invalidateCatalogue();
                    remote.syncInBackground(null);
                }
                main.post(() -> {
                    publishImport();
                    if (scanVisible(ticket, projectId)) {
                        if (projectId.isEmpty()) send("imported", count);
                        else send("refreshed", true);
                    }
                });
            } catch (Exception failure) {
                main.post(() -> {
                    if (scanVisible(ticket, projectId)) send("error", failure instanceof SecurityException
                            ? "文件夹访问已失效，请重新导入" : "无法导入作品，请重试");
                });
            } finally { main.post(() -> { importing = false; send("scan", false); }); }
        });
    }

    private void scanArchive(Uri uri, String password, HiddenAccess.Ticket ticket, String projectId) {
        if (importing) { send("error", "正在导入作品"); return; }
        pendingArchive = uri;
        archiveTicket = ticket;
        archiveProject = projectId;
        importing = true;
        CancellationSignal signal = new CancellationSignal();
        importCancellation = signal;
        importTaskTicket = ticket;
        send("scan", true);
        io.execute(() -> {
            try {
                if (!scanVisible(ticket, projectId)) return;
                File directory = ArchiveImporter.extract(this, uri, password, signal,
                        status -> main.post(() -> { if (scanVisible(ticket, projectId)) send("archive-progress", status); }));
                signal.throwIfCanceled();
                int count = store.importLocal(directory, ArchiveImporter.displayName(this, uri).replaceFirst("\\.[^.]+$", ""), "project");
                main.post(() -> {
                    pendingArchive = null;
                    publishImport();
                    if (scanVisible(ticket, projectId)) {
                        if (projectId.isEmpty()) send("imported", count);
                        else send("refreshed", true);
                    }
                });
            } catch (ArchiveImporter.PasswordRequired failure) {
                main.post(() -> { if (scanVisible(ticket, projectId)) send("archive-password", ArchiveImporter.displayName(this, uri)); });
            } catch (OperationCanceledException failure) {
                main.post(() -> { if (scanVisible(ticket, projectId)) send("import-cancelled", true); });
            } catch (Exception failure) {
                main.post(() -> { if (scanVisible(ticket, projectId)) send("error", ticket.hidden || failure.getMessage() == null
                        ? "作品包导入失败" : failure.getMessage()); });
            } finally {
                main.post(() -> { importing = false; importCancellation = null; send("scan", false); });
            }
        });
    }

    private void convertAudio(String pid, String tid, HiddenAccess.Ticket ticket) throws Exception {
        if (importing) throw new IOException("正在处理文件，请稍后再试");
        JSONObject track = store.track(pid, tid);
        if (track == null) throw new IOException("曲目不存在");
        if (track.optBoolean("converted")) throw new IOException("当前已使用兼容副本");
        Uri input = Uri.parse(track.optString("uri"));
        importing = true;
        CancellationSignal signal = new CancellationSignal();
        importCancellation = signal;
        importTaskTicket = ticket;
        send("convert-progress", LibraryStore.obj("title", track.optString("title"), "position", 0, "duration", track.optLong("duration")));
        io.execute(() -> {
            try {
                long[] noticeAt = {0};
                File output = CompatibleAudio.prepare(this, input, LibraryStore.audioFingerprint(track), signal, time -> {
                    long now = System.currentTimeMillis();
                    if (now - noticeAt[0] > 300) {
                        noticeAt[0] = now;
                        main.post(() -> {
                            if (access.allows(ticket, pid)) send("convert-progress", LibraryStore.obj("title", track.optString("title"),
                                    "position", time, "duration", track.optLong("clipEnd", track.optLong("duration"))));
                        });
                    }
                });
                signal.throwIfCanceled();
                JSONObject info = MediaTools.probe(this, Uri.fromFile(output));
                store.useConverted(pid, tid, output, info);
                main.post(() -> {
                    if (access.allows(ticket, pid)) { reloadCurrent(pid, tid); send("converted", true); }
                    sendLibrary();
                });
            } catch (OperationCanceledException failure) {
                main.post(() -> { if (access.allows(ticket, pid)) send("import-cancelled", true); });
            } catch (Exception failure) {
                main.post(() -> { if (access.allows(ticket, pid)) send("error", ticket.hidden || failure.getMessage() == null
                        ? "音频转换失败" : failure.getMessage()); });
            } finally {
                main.post(() -> { importing = false; importCancellation = null; });
            }
        });
    }

    private void reloadCurrent(String pid,String tid) {
        PlaybackService service=PlaybackService.instance;
        if(service==null)return;
        JSONObject current=service.state();
        if(!pid.equals(current.optString("projectId")) || !tid.equals(current.optString("trackId")))return;
        HiddenAccess.Ticket ticket=access.ticket();
        service.loadAsync(pid,tid,current.optLong("position"),!current.optBoolean("paused"),true,
                () -> !isDestroyed() && access.allows(ticket,pid),
                failure -> {if(failure!=null && access.valid(ticket) && !isDestroyed())send("error",HiddenAccess.UNAVAILABLE);});
    }
    private void chooseSubtitleDestination(JSONObject payload, HiddenAccess.Ticket ticket) throws Exception {
        if (export != null) throw new IOException("正在导出字幕");
        SubtitleJobs jobs = SubtitleJobs.get(this);
        String id = payload.optString("jobId"), format = payload.optString("format", "vtt");
        export = new ExportRequest(jobs.output(id, format), jobs.jobProject(id), ticket.hidden);
        String filename = ticket.hidden ? "MIMI 字幕." + ("lrc".equals(format) ? "lrc" : "vtt") : jobs.outputName(id, format);
        Intent choose = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("lrc".equals(format) ? "application/octet-stream" : "text/vtt").putExtra(Intent.EXTRA_TITLE, filename);
        try { startActivityForResult(choose, 42); }
        catch (Exception failure) { export = null; throw failure; }
    }

    private void exportSubtitle(ExportRequest request, Uri destination) {
        HiddenAccess.Ticket ticket = access.ticket();
        io.execute(() -> {
            try {
                synchronized (store.projectChanges()) {
                    if (request.hidden ? !access.allows(ticket, request.projectId) : store.isHidden(request.projectId)) return;
                    try (InputStream source = new FileInputStream(request.file);
                         OutputStream output = getContentResolver().openOutputStream(destination, "wt")) {
                        if (output == null) throw new IOException();
                        byte[] buffer = new byte[8192];
                        int bytes;
                        while ((bytes = source.read(buffer)) != -1) output.write(buffer, 0, bytes);
                    }
                }
                main.post(() -> { if (access.allows(ticket, request.projectId)) send("exported", true); });
            } catch (Exception failure) {
                main.post(() -> { if (access.allows(ticket, request.projectId)) send("error", "导出失败，请重新选择保存位置"); });
            }
        });
    }

    private void importSelectedDocument(HiddenAccess.Ticket ticket) {
        Uri uri = importDestination;
        if (uri == null || !ticket.hidden || !access.valid(ticket)) return;
        importDestination = null;
        if (importIsFolder) scan(uri, importMode, ticket, "");
        else if (MediaFormats.archive(ArchiveImporter.displayName(this, uri))) scanArchive(uri, "", ticket, "");
        else scan(uri, "single", ticket, "");
    }

    @Override protected void onActivityResult(int request, int result, Intent intent) {
        super.onActivityResult(request, result, intent);
        if (request == 42) {
            if (export == null || result != RESULT_OK || intent == null || intent.getData() == null) {
                export = null;
                exportDestination = null;
                return;
            }
            if (export.hidden && !access.ticket().hidden) exportDestination = intent.getData();
            else {
                ExportRequest entry = export;
                export = null;
                exportSubtitle(entry, intent.getData());
            }
            return;
        }
        if (access == null || result != RESULT_OK || intent == null || intent.getData() == null) return;
        Uri uri = intent.getData();
        if (request == 40) {
            try {
                if ((intent.getFlags() & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0) {
                    getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                } else getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception failure) {
                send("error", "无法获得文件夹访问权限，请重新选择");
                return;
            }
        } else if (request == 43) {
            try { getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (Exception ignored) {}
        } else return;
        importDestination = uri;
        importIsFolder = request == 40;
        importSelectedDocument(access.ticket());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        SyncRun.handleIntent(intent);
        lockHidden(false);
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        main.removeCallbacks(remotePoll);
        main.post(remotePoll);
        if (access != null) sendState();
    }

    @Override protected void onResume() {
        super.onResume();
        if (remote != null) remote.discoverLan();
        resumed = true;
        syncVideo();
        if (spectrumWanted && !spectrumAsking) updateSpectrum(null);
        themeBars(store == null ? "smart" : store.theme());
        if (access == null) return;
        nativeCore.event("spectrum-permission", spectrumAllowed(), access.ticket().epoch);
        if (exportDestination != null && export != null && !access.ticket().hidden && canAuthenticate(access.ticket())) {
            prepareChallenge("export", export.projectId);
            send("hidden-export-auth", privacyOptions());
        } else if (importDestination != null && !access.ticket().hidden && canAuthenticate(access.ticket())) {
            prepareChallenge("import", "");
            send("hidden-import-auth", privacyOptions());
        }
    }

    @Override protected void onPause() {
        resumed = false;
        stopSpectrum();
        clearLocalTrackPreparation();
        hideVideo();
        // The system permission dialog for the spectrum pauses MIMI; that alone must not lock the hidden space.
        if (access != null && access.ticket().hidden && biometric == null && !spectrumAsking) lockHidden(false);
        super.onPause();
    }

    @androidx.annotation.RequiresApi(29)
    @Override public void onTopResumedActivityChanged(boolean isTopResumedActivity) {
        super.onTopResumedActivityChanged(isTopResumedActivity);
        if (!isTopResumedActivity && access != null && access.ticket().hidden && biometric == null && !spectrumAsking) lockHidden(false);
    }

    @Override protected void onStop() {
        visible = false;
        if (remote != null) remote.foreground(false);
        main.removeCallbacks(remotePoll);
        lockHidden(false);
        if (PlaybackService.instance != null) PlaybackService.instance.remember();
        super.onStop();
    }

    @Override protected void onDestroy() {
        dataCommands = null;
        spectrum.close();
        lockHidden(false);
        nativeCore.close();
        playerSubtitles.close();
        unregisterReceiver(screenOff);
        PlaybackService.removeReadyListener(serviceReady);
        if (observedPlayback!=null && observedPlayback==PlaybackService.instance) {
            observedPlayback.player.removeListener(playbackEvents);
            VlcAudioPlayer engine = (VlcAudioPlayer) observedPlayback.player;
            if (engine.positionChanged == positionChanged) engine.positionChanged = null;
        }
        observedPlayback=null;
        if (store != null) {
            store.removeContentObserver(libraryChanged);
            store.removeScopedRowObserver(scopedRowsChanged);
        }
        if (remote != null) remote.removeClassificationObserver(classificationChanged);
        if (jobs != null) jobs.removeChangesObserver(jobsChanged);
        main.removeCallbacksAndMessages(null);
        io.shutdown();
        authentication.shutdown();
        artwork.shutdownNow();
        mediaScan++;
        catalogReader.shutdownNow();
        trackReader.shutdownNow();
        if (connection != null) MediaController.releaseFuture(connection);
        if(feedback!=null) feedback.release();
        super.onDestroy();
    }
}
