package app.mimi.player;

import app.mimi.player.sync.Phase;
import app.mimi.player.sync.SyncRun;

import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.util.*;

import static app.mimi.player.LibraryStore.*;

final class RemoteMerge {
    private RemoteMerge() {}
    private static final java.util.regex.Pattern EXTENSION = java.util.regex.Pattern.compile("\\.[^.]+$");

    static JSONArray combine(LibraryStore store, JSONObject next, JSONObject catalog, RemoteLibrary library, SyncRun run) throws Exception {
        String origin = catalog.getString("origin");
        if (!RemoteLibrary.id(origin)) throw new IOException("资料库标识无效");
        JSONArray incoming = catalog.getJSONArray("projects");
        Set<String> published = new HashSet<>();
        for (int i = 0; i < incoming.length(); i++) {
            String remoteId = incoming.getJSONObject(i).getString("id");
            if (!RemoteLibrary.id(remoteId)) throw new IOException("作品编号无效");
            if (!published.add(remoteId)) throw new IOException("作品编号重复");
        }
        Map<String,JSONObject> merged = new LinkedHashMap<>();
        Map<String,JSONObject> previous = new HashMap<>();
        Map<String,List<JSONObject>> byAudio = new HashMap<>();
        Map<Set<String>, List<JSONObject>> relocated = new HashMap<>();
        JSONArray existing = store.projects();
        for (int i=0;i<existing.length();i++) {
            JSONObject work=existing.getJSONObject(i);
            String remoteId = work.optString("remoteId");
            if (origin.equals(work.optString("remoteOrigin"))) {
                if (published.contains(remoteId)) {
                    previous.put(remoteId, work);
                } else {
                    JSONObject offline = offlineWork(work, library);
                    if (offline == null) {
                        Set<String> sources = relocationKey(work);
                        if (!sources.isEmpty()) relocated.computeIfAbsent(sources, ignored -> new ArrayList<>()).add(work);
                        continue;
                    }
                    work = offline;
                }
            }
            merged.put(work.getString("id"),work);
            if (!"remote".equals(work.optString("importMode"))) {
                for (String fingerprint : rawSources(work,true)) {
                    byAudio.computeIfAbsent(fingerprint, ignored -> new ArrayList<>()).add(work);
                }
            }
        }
        Map<Set<String>, Integer> destinations = new HashMap<>();
        if (!relocated.isEmpty()) {
            for (int i = 0; i < incoming.length(); i++) {
                Set<String> sources = relocationKey(incoming.getJSONObject(i));
                if (relocated.containsKey(sources)) destinations.merge(sources, 1, Integer::sum);
            }
        }
        JSONObject history = copyFields(next.optJSONObject("hiddenProjects"));
        put(next,"hiddenProjects",history);
        Set<String> claimed = new HashSet<>();
        for (int i=0;i<incoming.length();i++) {
            JSONObject remote=incoming.getJSONObject(i);
            String rid=remote.getString("id");
            JSONObject previousWork = previous.get(rid);
            JSONObject prior = previousWork != null && kind(remote).equals(kind(previousWork)) ? previousWork : null;
            if (previousWork != null && prior == null) merged.remove(previousWork.optString("id"));
            JSONObject moved = null;
            if (!destinations.isEmpty()) {
                Set<String> sources = relocationKey(remote);
                if (destinations.getOrDefault(sources, 0) == 1 && relocated.get(sources).size() == 1) {
                    moved = relocated.get(sources).get(0);
                }
            }
            JSONObject local=prior != null && !"remote".equals(prior.optString("importMode"))
                    ? prior : matchingLocal(remote,byAudio,claimed);
            JSONObject before = local != null ? local : prior != null ? prior : moved;
            JSONObject work=mergeWork(origin,remote,before);
            String pid=work.getString("id");
            if (prior != null && !prior.optString("id").equals(pid)) {
                carryEdits(prior, work);
                merged.remove(prior.optString("id"));
            }
            if (moved != null && before != moved) carryEdits(moved, work);
            if (store.hasHiddenHistory(pid) || prior != null && store.hasHiddenHistory(prior.optString("id"))
                    || moved != null && store.hasHiddenHistory(moved.optString("id"))
                    || "asmr".equals(kind(work)) && !store.privateImportMatch(work,false).isEmpty()) {
                store.recordVisibility(history,work,true);
            }
            claimed.add(pid);
            merged.put(pid,work);
            if (run != null) run.phase(Phase.MERGE, i + 1, incoming.length());
        }
        return new JSONArray(merged.values());
    }

    private static JSONObject offlineWork(JSONObject previous, RemoteLibrary library) throws Exception {
        JSONArray tracks = previous.getJSONArray("tracks"), retained = new JSONArray();
        for (int i = 0; i < tracks.length(); i++) {
            JSONObject track = copyFields(tracks.getJSONObject(i));
            if (!availableOffline(library, track.optString("uri"))) continue;
            JSONArray old = track.getJSONArray("subtitles"), subtitles = new JSONArray();
            for (int j = 0; j < old.length(); j++) {
                JSONObject sub = old.getJSONObject(j);
                if (availableOffline(library, sub.optString("uri"))) subtitles.put(sub);
            }
            put(track, "subtitles", subtitles);
            retained.put(track);
        }
        if (retained.length() == 0) return null;
        JSONObject work = copyFields(previous);
        if (!availableOffline(library, work.optString("remoteCover"))) work.remove("remoteCover");
        put(work, "tracks", retained);
        return work;
    }

    private static boolean availableOffline(RemoteLibrary library, String value) {
        Uri address = Uri.parse(value);
        if (!RemoteLibrary.isRemote(address)) return true;
        try { return library.cached(address) != null; }
        catch (IOException invalid) { return false; }
    }

    private static void carryEdits(JSONObject prior, JSONObject work) throws Exception {
        if (!work.has("catalog") && prior.has("catalog")) {
            put(work, "catalog", copyFields(prior.optJSONObject("catalog")));
        }
        if (prior.optBoolean("favorite")) put(work, "favorite", true);
        Map<String, JSONObject> byTrack = new HashMap<>();
        Map<String, JSONObject> byFile = new HashMap<>();
        JSONArray oldTracks = prior.getJSONArray("tracks");
        for (int i = 0; i < oldTracks.length(); i++) {
            JSONObject track = oldTracks.getJSONObject(i);
            byTrack.put(track.getString("id"), track);
            String file = track.optString("remoteFileId");
            if (!file.isEmpty()) byFile.put(chapterKey(track), track);
        }
        JSONObject previousResume = prior.optJSONObject("resume");
        JSONArray tracks = work.getJSONArray("tracks");
        for (int i = 0; i < tracks.length(); i++) {
            JSONObject track = tracks.getJSONObject(i);
            JSONObject old = byFile.getOrDefault(chapterKey(track), byTrack.get(track.getString("id")));
            if (old == null) continue;
            if (!track.has("displayTitle") && old.has("displayTitle")) put(track, "displayTitle", old.optString("displayTitle"));
            if (!work.has("resume") && previousResume != null && old.optString("id").equals(previousResume.optString("trackId"))) {
                JSONObject resume = copyFields(previousResume);
                put(resume, "projectId", work.optString("id"));
                put(resume, "trackId", track.getString("id"));
                put(work, "resume", resume);
                put(work, "lastPlayed", prior.optLong("lastPlayed"));
            }
        }
    }

    private static String chapterKey(JSONObject track) {
        return track.optString("remoteFileId") + "#" + track.optLong("clipStart", -1);
    }

    private static String kind(JSONObject work) {
        String kind = work.optString("kind");
        return "ost".equals(kind) || "ambient".equals(kind) ? kind : "asmr";
    }

    private static Set<String> relocationKey(JSONObject work) throws Exception {
        Set<String> sources = rawSources(work, false);
        if (!sources.isEmpty()) sources.add("kind:" + kind(work));
        return sources;
    }

    private static Set<String> rawSources(JSONObject work, boolean localOnly) throws Exception {
        Set<String> keys=new HashSet<>();
        JSONArray tracks=work.getJSONArray("tracks");
        for (int i=0;i<tracks.length();i++) {
            JSONObject track=tracks.getJSONObject(i);
            String fingerprint=sourceId(track);
            if (RemoteLibrary.id(fingerprint) &&
                    (!localOnly || !RemoteLibrary.isRemote(Uri.parse(track.optString("uri"))))) keys.add(fingerprint);
        }
        return keys;
    }

    private static String sourceId(JSONObject track) {
        if (track.has("sourceId")) return track.optString("sourceId");
        // Plain tracks imported by 1.4.0 used the source fingerprint as their track ID.
        return track.has("clipStart") ? "" : track.optString("id");
    }

    private static JSONObject matchingLocal(JSONObject remote, Map<String,List<JSONObject>> byAudio,Set<String> claimed)
            throws Exception {
        if (byAudio.isEmpty()) return null;
        Set<String> sources=rawSources(remote,false);
        Map<JSONObject,Integer> matches=new HashMap<>();
        for (String source : sources) {
            for (JSONObject work : byAudio.getOrDefault(source, Collections.emptyList())) {
                if (kind(remote).equals(kind(work)) && !claimed.contains(work.optString("id"))) {
                    matches.merge(work,1,Integer::sum);
                }
            }
        }
        JSONObject best=null;
        int max=0;
        for (Map.Entry<JSONObject,Integer> match : matches.entrySet()) {
            if (match.getValue() > max) { max=match.getValue(); best=match.getKey(); }
            else if (match.getValue() == max) best=null;
        }
        return best != null && (max == sources.size() || max == rawSources(best,true).size() || max >= 2) ? best : null;
    }

    static JSONObject mergeWork(String origin,JSONObject remote,JSONObject before) throws Exception {
        String rid=remote.getString("id");
        JSONObject work=copyFields(before);
        boolean moved = before != null && !rid.equals(before.optString("remoteId"));
        if (before == null) {
            put(work,"id",id("remote:" + origin + ":" + rid));
            put(work,"root","");
            put(work,"importMode","remote");
        }
        if ("remote".equals(work.optString("importMode"))) {
            put(work,"name",remote.getString("name"));
            put(work,"category",remote.optString("category"));
        }
        put(work,"kind",kind(remote));
        put(work,"game",remote.optString("game"));
        if (remote.has("albumOrder")) put(work,"albumOrder",remote.optInt("albumOrder"));
        put(work,"remoteOrigin",origin);
        put(work,"remoteId",rid);
        put(work,"remoteSeries",remote.optString("series"));
        JSONObject cover=remote.optJSONObject("cover");
        if (cover != null && cover.optLong("size") <= 15 * 1024 * 1024) {
            String address=RemoteLibrary.ref(origin,cover).toString();
            if (!address.equals(work.optString("remoteCover")) && work.optString("coverVersion").startsWith("remote:")) {
                put(work,"cover","");
            }
            put(work,"remoteCover",address);
        }

        JSONArray priorTracks=before == null ? null : before.optJSONArray("tracks");
        Map<String,List<JSONObject>> local=new HashMap<>();
        Map<String,JSONObject> remoteOld=new HashMap<>();
        Map<String,JSONObject> priorChapters=new HashMap<>();
        Map<String,JSONObject> chapterFiles=new HashMap<>();
        Map<String,JSONObject> remoteByTrack=new HashMap<>();
        JSONArray tracks=remote.getJSONArray("tracks");
        Set<String> incomingFiles = new HashSet<>();
        for (int i=0;i<tracks.length();i++) incomingFiles.add(tracks.getJSONObject(i).getString("id"));
        Set<String> restoredLocal = new HashSet<>();
        Set<String> ids=new HashSet<>();
        JSONArray result=new JSONArray();
        for (int i=0;priorTracks!=null && i<priorTracks.length();i++) {
            JSONObject track=copyFields(priorTracks.getJSONObject(i));
            String file=track.optString("remoteFileId");
            if (!file.isEmpty()) {
                remoteOld.putIfAbsent(file,track);
                if (track.has("clipStart")) priorChapters.put(chapterKey(track),track);
            }
            remoteByTrack.put(track.getString("id"), track);
            if (!RemoteLibrary.isRemote(Uri.parse(track.optString("uri")))) {
                if (track.optBoolean("remoteCue") && incomingFiles.contains(file)) {
                    String sourceKey = track.optString("uri");
                    if (!restoredLocal.add(sourceKey)) continue;
                    track = copyFields(track);
                    put(track,"name",track.optString("sourceName"));
                    put(track,"title",track.optString("sourceTitle",track.optString("sourceName")));
                    put(track,"duration",track.optLong("sourceDuration"));
                    for (String field : Arrays.asList("clipStart","clipEnd","cueNumber","cueSource","remoteCue")) track.remove(field);
                    // Each chapter retained its own generated/local captions; collect the source set again.
                    Map<String,JSONObject> subtitles = new LinkedHashMap<>();
                    for (int n=i;n<priorTracks.length();n++) {
                        JSONObject sibling=priorTracks.getJSONObject(n);
                        if (!sourceKey.equals(sibling.optString("uri"))) continue;
                        JSONArray oldSubs=sibling.getJSONArray("subtitles");
                        for(int k=0;k<oldSubs.length();k++) {
                            JSONObject sub=oldSubs.getJSONObject(k);
                            if (!RemoteLibrary.isRemote(Uri.parse(sub.optString("uri")))) subtitles.put(sub.getString("id"),sub);
                        }
                    }
                    put(track,"subtitles",new JSONArray(subtitles.values()));
                }
                ids.add(track.getString("id"));
                result.put(track);
                local.computeIfAbsent(sourceId(track),ignored -> new ArrayList<>()).add(track);
            }
        }
        for (int i=0;i<tracks.length();i++) {
            JSONObject file=tracks.getJSONObject(i);
            String fingerprint=file.getString("sourceId"), fileId=file.getString("id"), name=file.getString("name");
            Uri address=RemoteLibrary.ref(origin,file);
            if (file.optJSONArray("chapters") != null) chapterFiles.put(fileId,file);
            if (!RemoteLibrary.id(fingerprint) || !isAudio(name)) throw new IOException("音频记录无效");
            List<JSONObject> matching=local.getOrDefault(fingerprint,Collections.emptyList());
            for (JSONObject track : matching) {
                put(track,"remoteFileId",fileId);
                put(track,"remoteAudio",address.toString());
                if (track.optLong("duration") <= 0 && file.optLong("duration") > 0) {
                    put(track,"duration",file.optLong("duration"));
                }
                attachSubs(origin,track,file.getJSONArray("subtitles"));
            }
            if (!matching.isEmpty()) continue;

            JSONObject prior=remoteOld.get(fileId);
            if (prior == null && moved) prior = remoteByTrack.get(fingerprint);
            String trackId=prior == null ? fingerprint : prior.getString("id");
            if (!ids.add(trackId)) { trackId=id(trackId+"#"+fileId); ids.add(trackId); }
            long duration = file.optLong("duration");
            if (duration <= 0 && prior != null) duration = prior.optLong(prior.has("clipStart") ? "sourceDuration" : "duration");
            JSONObject track=obj("id",trackId,"sourceId",fingerprint,"remoteFileId",fileId,"uri",address.toString(),
                    "name",name,"title",file.optString("title",EXTENSION.matcher(name).replaceFirst("")),
                    "format",file.getString("format").toUpperCase(Locale.ROOT),
                    "size",file.getLong("size"),"modified",file.optLong("modified"),"folder",file.optString("folder"),
                    "duration",duration,"subtitles",prior == null ? new JSONArray() : prior.getJSONArray("subtitles"));
            if (prior != null) {
                put(track,"selectedSub",prior.optString("selectedSub"));
                put(track,"delay",prior.optDouble("delay",0));
                if (prior.has("displayTitle")) put(track, "displayTitle", prior.optString("displayTitle"));
            }
            attachSubs(origin,track,file.getJSONArray("subtitles"));
            result.put(track);
        }
        JSONArray expanded = new JSONArray();
        for (int i = 0; i < result.length(); i++) {
            JSONObject source = result.getJSONObject(i);
            JSONObject file = chapterFiles.get(source.optString("remoteFileId"));
            if (file == null || source.has("clipStart")) {
                expanded.put(source);
                continue;
            }
            expandChapters(expanded,source,file,priorChapters,work,before);
        }
        JSONObject resume = work.optJSONObject("resume");
        if (before != null && resume != null) {
            JSONObject oldResume = before.optJSONObject("resume");
            JSONObject oldTrack = oldResume == null ? null : remoteByTrack.get(oldResume.optString("trackId"));
            if (oldTrack != null && oldTrack.has("clipStart")) {
                for (int i=0;i<expanded.length();i++) {
                    JSONObject plain=expanded.getJSONObject(i);
                    if (!plain.has("clipStart") && !plain.optString("remoteFileId").isEmpty()
                            && plain.optString("remoteFileId").equals(oldTrack.optString("remoteFileId"))) {
                        JSONObject mapped=copyFields(oldResume);
                        put(mapped,"trackId",plain.getString("id"));
                        put(mapped,"position",oldTrack.optLong("clipStart")+oldResume.optLong("position"));
                        put(work,"resume",mapped);
                        break;
                    }
                }
            }
        }
        put(work,"tracks",mainTracksFirst(expanded));
        return work;
    }

    private static void expandChapters(JSONArray result, JSONObject source, JSONObject file,
                                       Map<String,JSONObject> priorChapters, JSONObject work, JSONObject before) throws Exception {
        JSONArray chapters = file.getJSONArray("chapters");
        if (chapters.length() == 0) { result.put(source); return; }
        String fileId = file.getString("id");
        JSONObject resume = before == null ? null : before.optJSONObject("resume");
        long absoluteResume = -1;
        if (resume != null) {
            JSONArray old = before.getJSONArray("tracks");
            for (int i = 0; i < old.length(); i++) {
                JSONObject previous = old.getJSONObject(i);
                if (previous.optString("id").equals(resume.optString("trackId"))
                        && (fileId.equals(previous.optString("remoteFileId"))
                        || source.getString("id").equals(previous.optString("id")))) {
                    absoluteResume = previous.optLong("clipStart") + resume.optLong("position");
                    break;
                }
            }
        }
        long sourceDuration = source.optLong("duration");
        JSONObject previousFirst = priorChapters.get(fileId+"#"+chapters.getJSONObject(0).getLong("clipStart"));
        
        for (int j = 0; j < chapters.length(); j++) {
            JSONObject chapter = chapters.getJSONObject(j);
            long start = chapter.getLong("clipStart"), end = chapter.optLong("clipEnd",sourceDuration);
            int number = chapter.getInt("number");
            if (start < 0 || (chapter.has("clipEnd") && end <= start) || !RemoteLibrary.id(chapter.getString("id"))) {
                throw new IOException("CUE 章节无效");
            }
            JSONObject old = priorChapters.get(fileId+"#"+start);
            JSONObject track = new JSONObject(source.toString());
            // Preserve the original entry point for existing shortcuts to the first chapter.
            put(track,"id",old != null ? old.getString("id") : j == 0 ? source.getString("id") : chapter.getString("id"));
            put(track,"sourceId",file.getString("sourceId"));
            put(track,"remoteCue",true);
            put(track,"sourceTitle",source.optString("title"));
            put(track,"cueNumber",number);
            put(track,"cueSource",chapter.optString("cueSource"));
            put(track,"sourceName",file.getString("name"));
            put(track,"title",chapter.getString("title"));
            put(track,"name",String.format(Locale.ROOT,"%02d · %s",number,chapter.getString("title")));
            put(track,"clipStart",start);
            if (end > start) put(track,"clipEnd",end);
            put(track,"sourceDuration",sourceDuration);
            put(track,"duration",end > start ? end-start : old == null ? 0 : old.optLong("duration"));
            if (j > 0 || previousFirst != null) {
                track.remove("displayTitle");
                track.remove("delay");
                track.remove("selectedSub");
            }
            if (old != null) {
                for (String key : Arrays.asList("displayTitle","delay","selectedSub"))
                    if (old.has(key)) put(track,key,old.get(key));
                put(track,"subtitles",new JSONArray(old.getJSONArray("subtitles").toString()));
            }
            attachSubs(work.getString("remoteOrigin"),track,file.getJSONArray("subtitles"));
            if (absoluteResume >= start && (end <= start || absoluteResume < end)) {
                JSONObject updated = copyFields(resume);
                put(updated,"trackId",track.getString("id"));
                put(updated,"position",absoluteResume-start);
                put(work,"resume",updated);
            }
            result.put(track);
        }
    }

    private static void attachSubs(String origin,JSONObject track,JSONArray incoming) throws Exception {
        JSONArray old=track.getJSONArray("subtitles"), subtitles=new JSONArray();
        Set<String> localNames=new HashSet<>();
        for (int i=0;i<old.length();i++) {
            JSONObject sub=old.getJSONObject(i);
            if (!RemoteLibrary.isRemote(Uri.parse(sub.optString("uri")))) {
                if (!chapterSubtitle(track, sub)) continue;
                subtitles.put(sub);
                localNames.add(sub.optString("name"));
            }
        }
        for (int i=0;i<incoming.length();i++) {
            JSONObject file=incoming.getJSONObject(i);
            String name=file.getString("name");
            if (!isSub(name) || file.optLong("size") > 15 * 1024 * 1024) continue;
            Uri uri=RemoteLibrary.ref(origin,file);
            String language=name.matches("(?i).*(?:\\.zh(?:[.-]|$)|中文|中字|简中|繁中).*") ? "zh" : "";
            JSONObject subtitle = obj("id",id("remote-sub:"+origin+":"+file.getString("id")),
                    "name",localNames.contains(name) ? name+" · 电脑" : name,"format",file.getString("format"),
                    "uri",uri.toString(),"language",language);
            if (chapterSubtitle(track, subtitle)) subtitles.put(subtitle);
        }
        put(track,"subtitles",subtitles);
    }
    private static boolean chapterSubtitle(JSONObject track, JSONObject sub) {
        if (!track.has("cueNumber")) return true;
        java.util.regex.Matcher match = java.util.regex.Pattern.compile("(?i)\\.cue(\\d+)\\.mimi\\.").matcher(sub.optString("name"));
        if (!match.find()) return true;
        try {
            if (Integer.parseInt(match.group(1)) != track.optInt("cueNumber")) return false;
        } catch (NumberFormatException invalid) { return false; }
        put(sub,"relative",true);
        return true;
    }
}
