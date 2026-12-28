package com.sergio.multidownload.music;

import android.content.Context;

import androidx.media3.common.MediaItem;

import com.sergio.multidownload.utils.Quiet;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A ultima fila, para voltar ao mesmo sitio ao abrir a app. */
public final class QueueStore {
    private static final ExecutorService WRITER =
            Executors.newSingleThreadExecutor();

    private QueueStore() { }

    private static File file(Context context) {
        return new File(context.getFilesDir(), "music_queue.json");
    }

    public static boolean exists(Context context) {
        return file(context).isFile();
    }

    static void save(Context context, List<MediaItem> items) {
        File file = file(context);
        WRITER.execute(() -> {
            if (items.isEmpty()) {
                file.delete();
                return;
            }
            try {
                JSONArray array = new JSONArray();
                for (MediaItem item : items) {
                    array.put(Track.fromItem(item).toJson()
                            .put("ord", Track.ordOf(item)));
                }
                MusicStore.write(file, array.toString());
            } catch (Exception failed) {
                Quiet.note(failed);
            }
        });
    }

    static List<MediaItem> load(Context context) {
        List<MediaItem> items = new ArrayList<>();
        File file = file(context);
        if (!file.isFile()) return items;
        try {
            JSONArray array = new JSONArray(new String(
                    Files.readAllBytes(file.toPath()),
                    StandardCharsets.UTF_8));
            for (int i = 0; i < array.length(); i++) {
                JSONObject json = array.optJSONObject(i);
                Track track = Track.fromJson(json);
                if (track != null) {
                    items.add(track.toItem(json.optInt("ord")));
                }
            }
        } catch (Exception damaged) {
            Quiet.note(damaged);
            items.clear();
        }
        return items;
    }
}
