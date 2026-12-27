package com.sergio.multidownload.data;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Historico de downloads diretos guardados (texto ordenado
 *  nas preferencias). Extraido de MainActivity sem mudar
 *  comportamento. */
public final class DownloadHistory {
    private SharedPreferences preferences;

    public void bind(SharedPreferences preferences) {
        this.preferences = preferences;
    }

    public List<String> list() {
        // Guardado como texto ordenado: um StringSet não preserva a ordem.
        List<String> list = new ArrayList<>();
        String stored = preferences.getString("history_list", null);
        if (stored != null && !stored.isEmpty()) {
            for (String item : stored.split("\n")) {
                if (!item.trim().isEmpty()) list.add(item.trim());
            }
            return list;
        }
        Set<String> legacy = preferences.getStringSet("history", null);
        if (legacy != null) list.addAll(legacy);
        return list;
    }

    public void add(String fileName) {
        List<String> list = new ArrayList<>();
        list.add(fileName);
        for (String item : list()) {
            if (!item.equals(fileName) && list.size() < 8) list.add(item);
        }
        StringBuilder stored = new StringBuilder();
        for (String item : list) {
            if (stored.length() > 0) stored.append('\n');
            stored.append(item);
        }
        preferences.edit().putString("history_list", stored.toString()).apply();
    }
}
