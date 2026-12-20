package app.mimi.player;

import android.content.Context;
import app.mimi.player.sync.SyncRun;
import android.os.CancellationSignal;
import android.os.Handler;

import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;

/**
 * Data and network commands for the native facade. None of the
 * operations in this class require an Activity or player looper.
 */
final class CoreDataCommands {
    interface Output {
        void complete(
                String action,
                HiddenAccess.Ticket ticket,
                int id,
                String workId,
                Object value,
                Exception error);
    }

    private final Context context;
    private final LibraryStore store;
    private final HiddenAccess access;
    private final RemoteLibrary remote;
    private final SubtitleJobs jobs;
    private final Executor io, artwork;
    private final Handler main;
    private final Output output;

    CoreDataCommands(
            Context context,
            LibraryStore store,
            HiddenAccess access,
            RemoteLibrary remote,
            SubtitleJobs jobs,
            Executor io,
            Executor artwork,
            Handler main,
            Output output) {
        this.context = context.getApplicationContext();
        this.store = store;
        this.access = access;
        this.remote = remote;
        this.jobs = jobs;
        this.io = io;
        this.artwork = artwork;
        this.main = main;
        this.output = output;
    }

    boolean dispatch(String action, JSONObject p, int id, HiddenAccess.Ticket ticket) {
        String workId = p.optString("projectId"), trackId = p.optString("trackId");
        SyncRun sync = "remote-pair".equals(action) ? SyncRun.start(context, p.optString("code")) : null;
        Callable<Object> operation;
        Executor executor = io;
        switch (action) {
            case "library-style":
                executor = ViewPreferenceIo.executor;
                operation = () -> {
                    if (p.has("hidden") && p.getBoolean("hidden") != ticket.hidden) throw new IOException(HiddenAccess.UNAVAILABLE);
                    String value = p.getString("value");
                    if (!"classic".equals(value) && !"field".equals(value)) throw new IOException("界面样式不可用");
                    store.libraryStyle(ticket.hidden, "classic".equals(value));
                    return store.nativePreferences(ticket.hidden);
                };
                break;
            case "public-field-visible":
                executor = ViewPreferenceIo.executor;
                operation = () -> {
                    requirePublic(ticket);
                    store.publicView(p.getBoolean("visible"), false);
                    return store.nativePreferences(false);
                };
                break;
            case "snapshot":
                operation = () -> store.snapshot(ticket.hidden);
                break;
            case "favorite":
                operation = () -> store.favorite(workId);
                break;
            case "work-catalog":
                operation =
                        () -> {
                            store.updateWorkCatalog(workId, p.getJSONObject("catalog"));
                            return true;
                        };
                break;
            case "track-title":
                operation =
                        () -> {
                            store.updateTrackTitle(workId, trackId, p.opt("title"));
                            return true;
                        };
                break;
            case "subtitle-pref":
                operation =
                        () -> {
                            store.subtitlePref(
                                    workId,
                                    trackId,
                                    p.optString("selected"),
                                    p.optDouble("delay", 0));
                            return true;
                        };
                break;
            case "project-artwork":
                executor = artwork;
                operation = () -> store.projectArtwork(workId);
                break;
            case "audio-details":
                operation = () -> store.audioDetails(workId, trackId);
                break;
            case "classification-edit":
                operation =
                        () -> {
                            remote.editClassification(
                                    store.project(workId), p.getJSONArray("changes"));
                            return LibraryStore.obj(
                                    "classification",
                                    store.visibleClassification(
                                            ticket.hidden, remote.classification()));
                        };
                break;
            case "remote-status":
                operation =
                        () -> {
                            requirePublic(ticket);
                            return remote.status();
                        };
                break;
            case "remote-pair":
                executor = remote.worker;
                operation =
                        () -> {
                            requirePublic(ticket);
                            if (sync == null) throw new IOException("资料库正在同步");
                            return remote.pair(p.optString("code"), sync);
                        };
                break;
            case "remote-offline-usage":
                executor = remote.worker;
                operation = () -> remote.offlineUsage(ticket.hidden);
                break;
            case "remote-offline-clear":
                executor = remote.worker;
                operation = () -> remote.clearOffline(ticket.hidden);
                break;
            case "remote-offline-delete":
            case "remote-work":
            case "remote-series":
                executor = remote.worker;
                operation =
                        () -> {
                            access.require(ticket, workId);
                            JSONObject work = store.project(workId);
                            if (work == null || work.optString("remoteOrigin").isEmpty())
                                throw new IOException("找不到远程作品");
                            return switch (action) {
                                case "remote-offline-delete" -> remote.deleteOffline(work);
                                case "remote-series" -> remote.toggleSeries(work);
                                default -> remote.workStatus(work);
                            };
                        };
                break;
            case "ai-config-get":
                operation = () -> new AiSettings(context).publicConfig();
                break;
            case "ai-config-save":
                operation =
                        () -> {
                            AiSettings settings = new AiSettings(context);
                            settings.update(p);
                            return settings.publicConfig();
                        };
                break;
            case "ai-check":
                operation =
                        () ->
                                new OpenRouterClient(
                                                new AiSettings(context).key(),
                                                new CancellationSignal(),
                                                null)
                                        .validateKey();
                break;
            case "ai-jobs":
                operation = () -> jobs.snapshot(ticket.hidden);
                break;
            case "ai-control":
                operation =
                        () -> {
                            String command = p.optString("command");
                            jobs.control(p.optString("jobId"), command);
                            if ("resume".equals(command) || "resegment".equals(command))
                                SubtitleJobService.start(context);
                            return jobs.snapshot(ticket.hidden);
                        };
                break;
            case "ai-control-all":
                operation =
                        () -> {
                            String command = p.optString("command");
                            if ("resume".equals(command)) {
                                if (jobs.resumeAll(ticket.hidden) > 0)
                                    SubtitleJobService.start(context);
                            } else if ("pause".equals(command)) jobs.pauseAll("", ticket.hidden);
                            else throw new IOException("操作无效");
                            return jobs.snapshot(ticket.hidden);
                        };
                break;
            case "ai-draft":
                operation = () -> jobs.draft(p.optString("jobId"));
                break;
            case "ai-save-draft":
                operation =
                        () -> {
                            jobs.saveDraft(p.optString("jobId"), p.getJSONArray("cues"));
                            return true;
                        };
                break;
            case "ai-save-beside":
                operation =
                        () ->
                                SidecarExporter.save(
                                        context,
                                        p.optString("jobId"),
                                        workId,
                                        trackId,
                                        p.optString("format", "vtt"));
                break;
            default:
                return false;
        }
        Runnable command =
                () -> {
                    String owner = workId;
                    try {
                        if (!access.valid(ticket)) throw new IOException(HiddenAccess.UNAVAILABLE);
                        access.requireCommand(context, ticket, action, p, "");
                        if (action.equals("ai-control")
                                || action.equals("ai-draft")
                                || action.equals("ai-save-draft")
                                || action.equals("ai-save-beside")) {
                            owner = jobs.jobProject(p.optString("jobId"));
                            access.require(ticket, owner);
                            if (action.equals("ai-save-beside") && !owner.equals(workId))
                                throw new IOException(HiddenAccess.UNAVAILABLE);
                        }
                        Object value = operation.call();
                        if (sync != null) sync.finish(null);
                        deliver(action, ticket, id, owner, value, null);
                    } catch (Exception failure) {
                        if (sync != null) sync.finish(failure);
                        deliver(action, ticket, id, owner, null, failure);
                    }
                };
        try {
            executor.execute(command);
        } catch (java.util.concurrent.RejectedExecutionException closed) {
            if (sync != null) sync.finish(closed);
            deliver(action, ticket, id, workId, null, closed);
        }
        return true;
    }

    private void deliver(
            String action,
            HiddenAccess.Ticket ticket,
            int id,
            String owner,
            Object value,
            Exception error) {
        main.post(() -> output.complete(action, ticket, id, owner, value, error));
    }

    private static void requirePublic(HiddenAccess.Ticket ticket) throws IOException {
        if (ticket.hidden) throw new IOException(HiddenAccess.UNAVAILABLE);
    }
}
