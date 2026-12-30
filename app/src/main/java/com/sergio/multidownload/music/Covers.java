package com.sergio.multidownload.music;

import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.media.ThumbnailUtils;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.utils.vault.VaultBitmaps;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Capas das musicas: a embutida no ficheiro ou a do video. */
public final class Covers {
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final LruCache<String, Bitmap> CACHE =
            new LruCache<String, Bitmap>(24 * 1024 * 1024) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return value.getByteCount();
                }
            };
    // Ficheiros sem capa: nao os reabrir a cada passagem na lista.
    private static final Set<String> NONE =
            Collections.synchronizedSet(new HashSet<>());
    private static final ExecutorService POOL =
            Executors.newFixedThreadPool(3);
    private static final Handler MAIN =
            new Handler(Looper.getMainLooper());

    /** Quantas vezes a capa de cada musica mudou nesta sessao. */
    private static final Map<String, Integer> CHANGES =
            new ConcurrentHashMap<>();

    private Covers() { }

    /** O ficheiro mudou: a capa volta a ler-se. */
    public static void forget(String id) {
        CHANGES.merge(id, 1, Integer::sum);
        NONE.remove(id);
        for (String key : CACHE.snapshot().keySet()) {
            if (key.endsWith(":" + id)) CACHE.remove(key);
        }
    }

    /** Muda quando os dados desta musica foram editados. */
    public static String stamp(String id) {
        Integer changes = CHANGES.get(id);
        return changes == null ? id : id + "#" + changes;
    }

    /** Capa pequena numa lista, com nota musical a espera. */
    public static void into(ImageView view, Track track, int px) {
        String key = track == null ? "" : key(track.id, px);
        view.setTag(key);
        Bitmap known = track == null ? null : CACHE.get(key);
        if (known != null) {
            view.setImageBitmap(known);
            return;
        }
        view.setImageResource(R.drawable.music_cover_empty);
        if (track == null || NONE.contains(track.id)) return;
        POOL.execute(() -> {
            // A linha ja mostra outra musica (lista a rolar).
            if (!key.equals(view.getTag())) return;
            Bitmap bitmap = load(track.id, px);
            if (bitmap == null) return;
            MAIN.post(() -> {
                if (key.equals(view.getTag())) {
                    view.setImageBitmap(bitmap);
                }
            });
        });
    }

    /** done na thread principal, com null se nao houver capa. */
    public static void get(Track track, int px,
                           Consumer<Bitmap> done) {
        POOL.execute(() -> {
            Bitmap bitmap = load(track.id, px);
            MAIN.post(() -> done.accept(bitmap));
        });
    }

    private static String key(String id, int px) { return px + ":" + id; }

    /** Bloqueia: chamar fora da UI. */
    static Bitmap load(String id, int px) {
        String key = key(id, px);
        Bitmap known = CACHE.get(key);
        if (known != null) return known;
        if (NONE.contains(id)) return null;
        Bitmap bitmap = id.startsWith(Track.YT)
                ? remote(id.substring(Track.YT.length()), px)
                : embedded(id, px);
        if (bitmap != null) {
            CACHE.put(key, bitmap);
        } else if (!id.startsWith(Track.YT)) {
            NONE.add(id);
        }
        return bitmap;
    }

    private static Bitmap embedded(String path, int px) {
        MediaMetadataRetriever tags = new MediaMetadataRetriever();
        try {
            tags.setDataSource(path);
            byte[] data = tags.getEmbeddedPicture();
            if (data != null) {
                Bitmap bitmap = VaultBitmaps.decodeSampled(data, px);
                if (bitmap != null) return bitmap;
            }
        } catch (Exception | OutOfMemoryError unreadable) {
            Quiet.note(unreadable);
        } finally {
            try {
                tags.release();
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
        }
        try {
            // Tambem encontra a imagem do album na mesma pasta.
            return ThumbnailUtils.createAudioThumbnail(
                    new File(path), new Size(px, px), null);
        } catch (IOException none) {
            return null;
        }
    }

    private static Bitmap remote(String videoId, int px) {
        String base = "https://i.ytimg.com/vi/" + videoId + "/";
        // maxresdefault nem sempre existe; hqdefault sim.
        Bitmap bitmap = px > 360
                ? fetch(base + "maxresdefault.jpg", px) : null;
        return bitmap != null ? bitmap
                : fetch(base + "hqdefault.jpg", px);
    }

    private static Bitmap fetch(String url, int px) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection)
                    new URL(url).openConnection();
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(8000);
            if (connection.getResponseCode() != 200) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = connection.getInputStream()) {
                byte[] buffer = new byte[16384];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    if (out.size() > MAX_BYTES) return null;
                }
            }
            return VaultBitmaps.decodeSampled(out.toByteArray(), px);
        } catch (Exception | OutOfMemoryError offline) {
            Quiet.note(offline);
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /** Cores mais marcantes da capa, para o fundo do ecra. */
    public static int[] palette(Bitmap bitmap, int count) {
        Bitmap small = Bitmap.createScaledBitmap(bitmap, 24, 24, true);
        int[] pixels = new int[24 * 24];
        small.getPixels(pixels, 0, 24, 0, 0, 24, 24);
        return CoverColor.palette(pixels, count);
    }

}
