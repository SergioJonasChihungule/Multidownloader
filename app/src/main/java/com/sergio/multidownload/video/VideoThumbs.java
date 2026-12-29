package com.sergio.multidownload.video;

import android.content.ContentUris;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.ThumbnailUtils;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.Quiet;

import java.io.File;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Miniaturas dos videos do telemovel. As do indice do Android
 *  ficam guardadas por ele; aqui so ha a cache em memoria. */
public final class VideoThumbs {
    private static final Size SIZE = new Size(512, 384);
    /** Lado menor das reduzidas: na grelha de muitas colunas cabem
     *  no ecra mais videos do que imagens inteiras na memoria. */
    private static final int SMALL = 160;
    private static final LruCache<String, Bitmap> CACHE =
            new LruCache<String, Bitmap>(24 * 1024 * 1024) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return value.getByteCount();
                }
            };
    // Ficheiros sem imagem: nao os reabrir a cada passagem.
    private static final Set<String> NONE =
            Collections.synchronizedSet(new HashSet<>());
    private static final ExecutorService POOL =
            Executors.newFixedThreadPool(3);
    private static final Handler MAIN =
            new Handler(Looper.getMainLooper());

    private VideoThumbs() { }

    /** small: chega uma imagem reduzida. */
    public static void into(ImageView view, Video video,
                            boolean small) {
        String file = video.path + ":" + video.size;
        String key = small ? file + ":small" : file;
        // A mesma linha redesenhada nao pisca.
        if (key.equals(view.getTag()) && CACHE.get(key) != null) return;
        view.setTag(key);
        Bitmap known = CACHE.get(key);
        // A do outro tamanho serve: a grande para sempre, a reduzida
        // enquanto a grande nao chega.
        Bitmap other = known != null ? null
                : CACHE.get(small ? file : file + ":small");
        if (known != null || other != null) {
            view.setImageBitmap(known != null ? known : other);
            if (known != null || small) return;
        } else {
            view.setImageResource(R.drawable.video_thumb_empty);
        }
        if (NONE.contains(file)) return;
        Context app = view.getContext().getApplicationContext();
        POOL.execute(() -> {
            // A linha ja mostra outro video (lista a rolar).
            if (!key.equals(view.getTag())) return;
            Bitmap bitmap = load(app, video);
            if (bitmap == null) {
                NONE.add(file);
                return;
            }
            Bitmap ready = small ? reduce(bitmap) : bitmap;
            CACHE.put(key, ready);
            MAIN.post(() -> {
                if (key.equals(view.getTag())) {
                    view.setImageBitmap(ready);
                }
            });
        });
    }

    private static Bitmap reduce(Bitmap full) {
        float scale = (float) SMALL
                / Math.min(full.getWidth(), full.getHeight());
        return scale >= 1 ? full : Bitmap.createScaledBitmap(full,
                Math.round(full.getWidth() * scale),
                Math.round(full.getHeight() * scale), true);
    }

    private static Bitmap load(Context context, Video video) {
        try {
            if (video.mediaId >= 0) {
                return context.getContentResolver().loadThumbnail(
                        ContentUris.withAppendedId(MediaStore.Video.Media
                                .EXTERNAL_CONTENT_URI, video.mediaId),
                        SIZE, null);
            }
        } catch (Exception | OutOfMemoryError missing) {
            Quiet.note(missing);
        }
        try {
            return ThumbnailUtils.createVideoThumbnail(
                    new File(video.path), SIZE, null);
        } catch (Exception | OutOfMemoryError unreadable) {
            Quiet.note(unreadable);
            return null;
        }
    }
}
