package com.sergio.multidownload.ui.cleanup;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.ThumbnailUtils;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.cleanup.CleanFile;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.utils.vault.VaultNames;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Miniaturas das imagens e videos da limpeza; nos outros
 *  ficheiros, um icone. */
final class FileThumbs {
    private final ExecutorService pool = Executors.newFixedThreadPool(2);
    private final LruCache<String, Bitmap> cache = new LruCache<>(80);
    private final int iconPadding;
    private final Size size;

    FileThumbs(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        iconPadding = Math.round(14 * density);
        int side = Math.round(52 * density);
        size = new Size(side, side);
    }

    void into(ImageView view, CleanFile one) {
        String key = one.path();
        // Marcar outra linha nao faz esta piscar.
        if (key.equals(view.getTag())) return;
        view.setTag(key);
        Bitmap known = cache.get(key);
        if (known != null) {
            showPicture(view, known);
            return;
        }
        boolean image = VaultNames.isImageName(one.name());
        boolean video = VaultNames.isVideoName(one.name());
        view.setPadding(iconPadding, iconPadding, iconPadding,
                iconPadding);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setImageResource(image ? R.drawable.ic_image
                : video ? R.drawable.ic_video : R.drawable.ic_file);
        view.setColorFilter(view.getContext()
                .getColor(R.color.text_hint));
        if (!image && !video || pool.isShutdown()) return;
        pool.execute(() -> {
            // A linha ja mostra outro ficheiro (lista a rolar).
            if (!key.equals(view.getTag())) return;
            try {
                Bitmap made = image
                        ? ThumbnailUtils.createImageThumbnail(
                                one.file, size, null)
                        : ThumbnailUtils.createVideoThumbnail(
                                one.file, size, null);
                cache.put(key, made);
                view.post(() -> {
                    if (key.equals(view.getTag())) {
                        showPicture(view, made);
                    }
                });
            } catch (IOException | RuntimeException unreadable) {
                Quiet.note(unreadable);
            }
        });
    }

    private void showPicture(ImageView view, Bitmap picture) {
        view.setPadding(0, 0, 0, 0);
        view.clearColorFilter();
        view.setScaleType(ImageView.ScaleType.CENTER_CROP);
        view.setImageBitmap(picture);
    }

    void close() { pool.shutdownNow(); }
}
