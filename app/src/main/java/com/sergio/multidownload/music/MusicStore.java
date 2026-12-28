package com.sergio.multidownload.music;

import android.content.Context;

import com.sergio.multidownload.utils.Quiet;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Favoritas, listas e contagem de reproducoes, num ficheiro
 *  JSON da app. So na thread principal; a escrita vai a parte. */
public final class MusicStore {
    private static final int MAX_PLAYS = 500;

    public static final class Playlist {
        public final long id;
        public String name;
        public final List<Track> tracks = new ArrayList<>();

        Playlist(long id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    private static final class Plays {
        final Track track;
        int count;
        long last;

        Plays(Track track) { this.track = track; }
    }

    private static final ExecutorService WRITER =
            Executors.newSingleThreadExecutor();
    private static MusicStore instance;

    private final File file;
    private final List<Track> favourites = new ArrayList<>();
    private final List<Playlist> playlists = new ArrayList<>();
    private final Map<String, Plays> plays = new HashMap<>();
    private final List<Runnable> listeners =
            new CopyOnWriteArrayList<>();

    public static MusicStore get(Context context) {
        if (instance == null) {
            instance = new MusicStore(new File(
                    context.getFilesDir(), "music.json"));
        }
        return instance;
    }

    MusicStore(File file) {
        this.file = file;
        if (!file.isFile()) return;
        try {
            load(new JSONObject(new String(Files.readAllBytes(
                    file.toPath()), StandardCharsets.UTF_8)));
        } catch (Exception damaged) {
            Quiet.note(damaged);
            // Guardar por cima perdia as listas para sempre.
            file.renameTo(new File(file.getPath() + ".bad"));
        }
    }

    public void addListener(Runnable listener) { listeners.add(listener); }

    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    // ------------------------------------------------ favoritas

    public boolean isFavourite(String id) {
        for (Track track : favourites) {
            if (track.id.equals(id)) return true;
        }
        return false;
    }

    public boolean toggleFavourite(Track track) {
        boolean added = !favourites.remove(track);
        if (added) favourites.add(0, track);
        changed();
        return added;
    }

    public List<Track> favourites() { return new ArrayList<>(favourites); }

    // --------------------------------------------------- listas

    public List<Playlist> playlists() { return new ArrayList<>(playlists); }

    public Playlist playlist(long id) {
        for (Playlist list : playlists) {
            if (list.id == id) return list;
        }
        return null;
    }

    public Playlist create(String name) {
        long id = System.currentTimeMillis();
        while (playlist(id) != null) id++;
        Playlist list = new Playlist(id, name);
        playlists.add(list);
        changed();
        return list;
    }

    public void rename(long id, String name) {
        Playlist list = playlist(id);
        if (list == null) return;
        list.name = name;
        changed();
    }

    public void delete(long id) {
        playlists.removeIf(list -> list.id == id);
        changed();
    }

    /** Quantas entraram (as que ja la estavam nao repetem). */
    public int add(long id, Collection<Track> tracks) {
        Playlist list = playlist(id);
        if (list == null) return 0;
        int added = 0;
        for (Track track : tracks) {
            if (!list.tracks.contains(track)) {
                list.tracks.add(track);
                added++;
            }
        }
        if (added > 0) changed();
        return added;
    }

    public void remove(long id, Collection<Track> tracks) {
        Playlist list = playlist(id);
        if (list != null && list.tracks.removeAll(tracks)) changed();
    }

    /** Ficheiros eliminados: saem de todas as listas. */
    public void forget(Collection<Track> tracks) {
        favourites.removeAll(tracks);
        for (Playlist list : playlists) list.tracks.removeAll(tracks);
        for (Track track : tracks) plays.remove(track.id);
        changed();
    }

    // --------------------------------------------- reproducoes

    void played(Track track) {
        Plays entry = plays.computeIfAbsent(track.id,
                k -> new Plays(track));
        entry.count++;
        entry.last = System.currentTimeMillis();
        if (plays.size() > MAX_PLAYS) {
            String oldest = null;
            for (Map.Entry<String, Plays> e : plays.entrySet()) {
                if (oldest == null || e.getValue().last
                        < plays.get(oldest).last) oldest = e.getKey();
            }
            plays.remove(oldest);
        }
        changed();
    }

    public List<Track> mostPlayed(int limit) {
        return top(limit, (a, b) -> a.count != b.count
                ? Integer.compare(b.count, a.count)
                : Long.compare(b.last, a.last));
    }

    public List<Track> lastPlayed(int limit) {
        return top(limit, (a, b) -> Long.compare(b.last, a.last));
    }

    private List<Track> top(int limit,
                            java.util.Comparator<Plays> order) {
        List<Plays> all = new ArrayList<>(plays.values());
        all.sort(order);
        List<Track> result = new ArrayList<>();
        for (Plays entry : all) {
            if (result.size() == limit) break;
            result.add(entry.track);
        }
        return result;
    }

    // ------------------------------------------------- ficheiro

    private void changed() {
        String text = toJson().toString();
        WRITER.execute(() -> write(file, text));
        for (Runnable listener : listeners) listener.run();
    }

    /** Espera pelas escritas ja pedidas (so para os testes). */
    static void awaitWrites() throws Exception {
        WRITER.submit(() -> { }).get();
    }

    /** Escreve ao lado e troca: nunca fica meio ficheiro. */
    static void write(File file, String text) {
        File temp = new File(file.getPath() + ".tmp");
        try {
            Files.write(temp.toPath(),
                    text.getBytes(StandardCharsets.UTF_8));
            if (!temp.renameTo(file)) {
                throw new java.io.IOException("troca recusada");
            }
        } catch (Exception failed) {
            Quiet.note(failed);
        }
    }

    JSONObject toJson() {
        JSONObject json = new JSONObject();
        try {
            json.put("favourites", array(favourites));
            JSONArray lists = new JSONArray();
            for (Playlist list : playlists) {
                lists.put(new JSONObject().put("id", list.id)
                        .put("name", list.name)
                        .put("tracks", array(list.tracks)));
            }
            json.put("playlists", lists);
            JSONArray counts = new JSONArray();
            for (Plays entry : plays.values()) {
                counts.put(new JSONObject()
                        .put("track", entry.track.toJson())
                        .put("count", entry.count)
                        .put("last", entry.last));
            }
            json.put("plays", counts);
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
        return json;
    }

    private void load(JSONObject json) {
        favourites.addAll(tracks(json.optJSONArray("favourites")));
        JSONArray lists = json.optJSONArray("playlists");
        for (int i = 0; lists != null && i < lists.length(); i++) {
            JSONObject item = lists.optJSONObject(i);
            if (item == null) continue;
            Playlist list = new Playlist(item.optLong("id"),
                    item.optString("name"));
            list.tracks.addAll(tracks(item.optJSONArray("tracks")));
            playlists.add(list);
        }
        JSONArray counts = json.optJSONArray("plays");
        for (int i = 0; counts != null && i < counts.length(); i++) {
            JSONObject item = counts.optJSONObject(i);
            Track track = item == null ? null
                    : Track.fromJson(item.optJSONObject("track"));
            if (track == null) continue;
            Plays entry = new Plays(track);
            entry.count = item.optInt("count");
            entry.last = item.optLong("last");
            plays.put(track.id, entry);
        }
    }

    static JSONArray array(List<Track> tracks) {
        JSONArray array = new JSONArray();
        for (Track track : tracks) array.put(track.toJson());
        return array;
    }

    static List<Track> tracks(JSONArray array) {
        List<Track> tracks = new ArrayList<>();
        for (int i = 0; array != null && i < array.length(); i++) {
            Track track = Track.fromJson(array.optJSONObject(i));
            if (track != null) tracks.add(track);
        }
        return tracks;
    }
}
