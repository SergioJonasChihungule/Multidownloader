package com.sergio.multidownload.music;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;

/** Datas de entrada das musicas editadas. Ao trocar o ficheiro, o
 *  Android conta-o como novo e a musica saltava para o topo das mais
 *  recentes. So valem para o ficheiro editado: se for baixado outra
 *  vez, a data volta a ser a do Android. */
public final class AddedDates {
    private AddedDates() { }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("music_added",
                Context.MODE_PRIVATE);
    }

    /** Chamar logo depois de editar o ficheiro. */
    public static void keep(Context context, Track before) {
        prefs(context).edit().putString(before.id, encode(before.added,
                new File(before.id).lastModified())).apply();
    }

    static long of(SharedPreferences prefs, String path, long indexed) {
        String kept = prefs.getString(path, null);
        return kept == null ? indexed : decode(kept,
                new File(path).lastModified(), indexed);
    }

    static SharedPreferences load(Context context) {
        return prefs(context);
    }

    static String encode(long added, long modified) {
        return added + ":" + modified;
    }

    static long decode(String kept, long modified, long indexed) {
        int split = kept.indexOf(':');
        try {
            if (Long.parseLong(kept.substring(split + 1)) == modified) {
                return Long.parseLong(kept.substring(0, split));
            }
        } catch (RuntimeException damaged) {
            return indexed;
        }
        return indexed;
    }
}
