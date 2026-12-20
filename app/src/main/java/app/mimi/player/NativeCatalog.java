package app.mimi.player;

import android.content.Context;
import android.net.Uri;

import app.mimi.player.core.Artwork;
import app.mimi.player.core.BackendModels;
import app.mimi.player.core.LibrarySnapshot;
import app.mimi.player.core.Space;
import app.mimi.player.core.Track;
import app.mimi.player.core.Work;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Worker-only projection for one privacy epoch. No catalog JSON text crosses into Compose. */
final class NativeCatalog {
    private LibrarySnapshot snapshot;
    private long sequence;

    synchronized void adoptStartup(LibrarySnapshot verified) {
        snapshot = verified;
        sequence = 0; // replay any mutations since the live LibraryStore opened
    }

    synchronized LibrarySnapshot read(
            LibraryStore store, HiddenAccess access, HiddenAccess.Ticket ticket) {
        android.os.Trace.beginSection("mimi:catalog:read");
        try {
            LibrarySnapshot result = project(store, access, ticket);
            if (result != null && !ticket.hidden) store.cachePublicProjection(result, sequence);
            return result;
        } finally {
            android.os.Trace.endSection();
        }
    }

    private LibrarySnapshot project(LibraryStore store, HiddenAccess access, HiddenAccess.Ticket ticket) {
        Space space = ticket.hidden ? Space.HIDDEN : Space.PUBLIC;
        while (access.valid(ticket)) {
            List<JSONObject> visible;
            long captured;
            synchronized (store) {
                List<LibraryStore.NativeChange> changes =
                        snapshot != null
                                        && snapshot.getEpoch() == ticket.epoch
                                        && snapshot.getSpace() == space
                                ? store.changesSince(sequence)
                                : null;
                if (changes != null) {
                    LibrarySnapshot next = snapshot;
                    for (LibraryStore.NativeChange change : changes) {
                        Work previous = next.work(change.work());
                        if (previous == null) continue;
                        JSONObject row = store.project(change.work());
                        Work updated;
                        if (change.track() == null)
                            updated = BackendModels.updateWorkState(previous, row);
                        else if (change.track().isEmpty())
                            updated = BackendModels.workWithTracks(row, previous.getTracks());
                        else
                            updated =
                                    BackendModels.updateTrack(
                                            previous, store.track(change.work(), change.track()));
                        if (updated != previous) next = next.withWork(updated);
                    }
                    long revision = store.contentRevision();
                    if (next.getRevision() != revision)
                        next = next.copy(next.getWorks(), space, ticket.epoch, revision, true);
                    snapshot = next;
                    sequence = store.nativeSequence();
                    return access.valid(ticket) ? next : null;
                }
                captured = store.nativeSequence();
                JSONArray projects = store.projects();
                visible = new ArrayList<>();
                for (int i = 0; i < projects.length(); i++) {
                    JSONObject row = projects.optJSONObject(i);
                    if (row != null && store.visibleToNative(row, ticket.hidden)) visible.add(row);
                }
            }
            List<Work> works = new ArrayList<>(visible.size());
            for (JSONObject row : visible) {
                if (!access.valid(ticket)) return null;
                JSONArray rows;
                int size;
                synchronized (store) {
                    rows = row.optJSONArray("tracks");
                    size = rows == null ? 0 : rows.length();
                }
                List<Track> tracks = new ArrayList<>(size);
                for (int first = 0; first < size; first += 32) {
                    synchronized (store) {
                        for (int i = first; i < Math.min(first + 32, size); i++) {
                            JSONObject t = rows.optJSONObject(i);
                            if (t != null) tracks.add(BackendModels.track(t));
                        }
                    }
                    if (!access.valid(ticket)) return null;
                }
                List<Track> indexed = BackendModels.indexTracks(tracks);
                synchronized (store) {
                    Work value = BackendModels.workWithTracks(row, indexed);
                    works.add(value);
                }
            }
            // Replay any edits committed while projection released the store between batches.
            snapshot =
                    new LibrarySnapshot(
                            BackendModels.indexWorks(works),
                            space,
                            ticket.epoch,
                            store.contentRevision(),
                            true);
            sequence = captured;
        }
        return null;
    }

    static byte[] readArtwork(Context context, HiddenAccess access, Artwork artwork) {
        HiddenAccess.Ticket ticket = access.ticket();
        if (ticket.epoch != artwork.getEpoch()) return null;
        return readArtwork(context, artwork, name -> access.artworkAllowed(ticket, artwork));
    }

    static byte[] readArtwork(Context context, Artwork artwork, java.util.function.Predicate<String> allowed) {
        Uri uri = Uri.parse(artwork.getReference());
        String name = uri.getLastPathSegment();
        if (!"https".equals(uri.getScheme())
                || !"appassets.androidplatform.net".equals(uri.getHost())
                || name == null
                || !name.matches("[a-f0-9]{24}\\.webp")
                || !("/covers/" + name).equals(uri.getPath())
                || !allowed.test(name))
            return null;
        File file = new File(new File(context.getFilesDir(), "covers"), name);
        if (file.length() > 20 * 1024 * 1024) return null;
        try (FileInputStream stream = new FileInputStream(file)) {
            byte[] bytes = LibraryStore.readBytes(stream, 20 * 1024 * 1024);
            return allowed.test(name) ? bytes : null;
        } catch (IOException missing) {
            return null;
        }
    }
}
