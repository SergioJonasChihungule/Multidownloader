package com.sergio.multidownload.ui.home;

import android.content.Context;
import android.content.SharedPreferences;

import com.sergio.multidownload.utils.Quiet;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

/** Pesquisas feitas no Inicio, da mais recente para a mais antiga. */
public final class SearchHistory {
    static final int MAX = 30;
    private static final String KEY = "recent";

    private SearchHistory() { }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("searches",
                Context.MODE_PRIVATE);
    }

    public static List<String> all(Context context) {
        return read(prefs(context).getString(KEY, "[]"));
    }

    static void add(Context context, String query) {
        List<String> list = all(context);
        add(list, query);
        save(context, list);
    }

    static void remove(Context context, String query) {
        List<String> list = all(context);
        list.remove(query);
        save(context, list);
    }

    public static void clear(Context context) {
        prefs(context).edit().remove(KEY).apply();
    }

    private static void save(Context context, List<String> list) {
        prefs(context).edit().putString(KEY,
                new JSONArray(list).toString()).apply();
    }

    static void add(List<String> list, String query) {
        list.removeIf(query::equalsIgnoreCase);
        list.add(0, query);
        while (list.size() > MAX) list.remove(list.size() - 1);
    }

    static List<String> read(String text) {
        List<String> list = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(text);
            for (int i = 0; i < array.length(); i++) {
                String query = array.optString(i);
                if (!query.isEmpty()) list.add(query);
            }
        } catch (JSONException damaged) {
            Quiet.note(damaged);
        }
        return list;
    }
}
