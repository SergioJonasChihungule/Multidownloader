package com.sergio.multidownload.recognize;

import android.content.Context;
import android.content.SharedPreferences;

import com.sergio.multidownload.utils.Quiet;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Musicas identificadas, da mais recente para a mais antiga. So na
 *  thread principal. */
public final class SongHistory {
    static final int MAX = 200;
    private static final String KEY = "songs";

    public static final class Entry {
        public final Song song;
        /** Quando foi identificada (a ultima vez), em ms. */
        public final long when;

        Entry(Song song, long when) {
            this.song = song;
            this.when = when;
        }

        boolean is(Song other) {
            return song.title.equalsIgnoreCase(other.title)
                    && song.artist.equalsIgnoreCase(other.artist);
        }
    }

    private SongHistory() { }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("identified",
                Context.MODE_PRIVATE);
    }

    public static List<Entry> all(Context context) {
        return read(prefs(context).getString(KEY, "[]"));
    }

    public static void add(Context context, Song song) {
        List<Entry> list = all(context);
        add(list, new Entry(song, System.currentTimeMillis()));
        save(context, list);
    }

    public static void remove(Context context, Song song) {
        List<Entry> list = all(context);
        list.removeIf(entry -> entry.is(song));
        save(context, list);
    }

    public static void clear(Context context) {
        prefs(context).edit().remove(KEY).apply();
    }

    private static void save(Context context, List<Entry> list) {
        prefs(context).edit().putString(KEY, write(list)).apply();
    }

    /** A mesma musica nao se repete: volta ao topo. */
    static void add(List<Entry> list, Entry entry) {
        list.removeIf(old -> old.is(entry.song));
        list.add(0, entry);
        while (list.size() > MAX) list.remove(list.size() - 1);
    }

    static String write(List<Entry> list) {
        JSONArray array = new JSONArray();
        try {
            for (Entry entry : list) {
                array.put(new JSONObject()
                        .put("title", entry.song.title)
                        .put("artist", entry.song.artist)
                        .put("album", entry.song.album)
                        .put("cover", entry.song.cover)
                        .put("when", entry.when));
            }
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
        return array.toString();
    }

    static List<Entry> read(String text) {
        List<Entry> list = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(text);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null || item.optString("title").isEmpty()) {
                    continue;
                }
                list.add(new Entry(new Song(item.optString("title"),
                        item.optString("artist"),
                        item.optString("album"),
                        item.optString("cover"), true),
                        item.optLong("when")));
            }
        } catch (JSONException damaged) {
            Quiet.note(damaged);
        }
        return list;
    }
}
