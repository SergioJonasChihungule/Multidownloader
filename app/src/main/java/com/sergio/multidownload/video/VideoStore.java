package com.sergio.multidownload.video;

import android.content.Context;
import android.content.SharedPreferences;

import com.sergio.multidownload.utils.Quiet;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Preferencias da aba Video e o sitio onde cada video ficou. */
public final class VideoStore {
    private static final int MAX_POSITIONS = 200;
    private static final long MIN_MS = 5_000;

    private final SharedPreferences prefs;
    /** Do visto ha mais tempo para o mais recente. */
    private final List<Seen> seen = new ArrayList<>();

    private static final class Seen {
        final String path;
        final long positionMs;
        final long durationMs;

        Seen(String path, long positionMs, long durationMs) {
            this.path = path;
            this.positionMs = positionMs;
            this.durationMs = durationMs;
        }
    }

    public VideoStore(Context context) {
        prefs = context.getSharedPreferences("video",
                Context.MODE_PRIVATE);
        try {
            JSONArray saved = new JSONArray(
                    prefs.getString("positions", "[]"));
            for (int i = 0; i < saved.length(); i++) {
                JSONObject one = saved.getJSONObject(i);
                seen.add(new Seen(one.getString("path"),
                        one.getLong("at"), one.getLong("of")));
            }
        } catch (JSONException damaged) {
            Quiet.note(damaged);
        }
    }

    public int tab() { return prefs.getInt("tab", 0); }
    public void setTab(int tab) { put("tab", tab); }

    /** Do mais recente ao mais antigo enquanto nao se escolhe outra. */
    public int sort() { return prefs.getInt("order", VideoLibrary.SORT_ADDED); }
    public void setSort(int sort) { put("order", sort); }

    public boolean grid() { return prefs.getBoolean("grid", true); }
    public void setGrid(boolean grid) {
        prefs.edit().putBoolean("grid", grid).apply();
    }

    /** Colunas escolhidas na grelha; 0 = ainda nenhumas. Deitado
     *  cabem mais, por isso tem a sua escolha. */
    public int columns(boolean landscape) {
        return prefs.getInt(columnsKey(landscape), 0);
    }
    public void setColumns(boolean landscape, int columns) {
        put(columnsKey(landscape), columns);
    }
    private static String columnsKey(boolean landscape) {
        return landscape ? "columns_wide" : "columns";
    }

    /** Caminho do ultimo video aberto no leitor, ou null. */
    public String last() { return prefs.getString("last", null); }
    public void setLast(String path) {
        prefs.edit().putString("last", path).apply();
    }

    /** Tamanho das legendas em sp. */
    public int subtitleSize() { return prefs.getInt("subtitle", 20); }
    public void setSubtitleSize(int sp) { put("subtitle", sp); }

    private void put(String key, int value) {
        prefs.edit().putInt(key, value).apply();
    }

    // -------------------------------------------------- posicoes

    /** Onde retomar; 0 = do inicio. */
    public long position(String path) {
        for (Seen one : seen) {
            if (one.path.equals(path)) return one.positionMs;
        }
        return 0;
    }

    /** 0..1 do video ja visto. */
    public float progress(String path) {
        for (Seen one : seen) {
            if (one.path.equals(path) && one.durationMs > 0) {
                return Math.min(1f,
                        (float) one.positionMs / one.durationMs);
            }
        }
        return 0;
    }

    public void save(String path, long positionMs, long durationMs) {
        seen.removeIf(one -> one.path.equals(path));
        if (worthResuming(positionMs, durationMs)) {
            seen.add(new Seen(path, positionMs, durationMs));
        }
        while (seen.size() > MAX_POSITIONS) seen.remove(0);
        write();
    }

    public void forget(String path) {
        if (seen.removeIf(one -> one.path.equals(path))) write();
    }

    /** Videos a meio, o visto por ultimo primeiro. */
    public List<Video> unfinished(List<Video> all) {
        List<Video> found = new ArrayList<>();
        for (int i = seen.size() - 1; i >= 0; i--) {
            for (Video video : all) {
                if (video.path.equals(seen.get(i).path)) {
                    found.add(video);
                    break;
                }
            }
        }
        return found;
    }

    /** Nem mal comecado nem ja nos creditos. */
    static boolean worthResuming(long positionMs, long durationMs) {
        return positionMs >= MIN_MS && durationMs > 0
                && positionMs < durationMs - Math.max(MIN_MS,
                        durationMs / 20);
    }

    private void write() {
        JSONArray saved = new JSONArray();
        try {
            for (Seen one : seen) {
                saved.put(new JSONObject().put("path", one.path)
                        .put("at", one.positionMs)
                        .put("of", one.durationMs));
            }
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
        prefs.edit().putString("positions", saved.toString()).apply();
    }
}
