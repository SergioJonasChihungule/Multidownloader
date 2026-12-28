package com.sergio.multidownload.ui.video;

import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import com.sergio.multidownload.ui.player.PlayerFormat;
import com.sergio.multidownload.utils.Quiet;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Imagem do sitio para onde se esta a arrastar a barra. So le o
 *  ultimo sitio pedido: os do meio ja nao interessam. */
final class SeekPreview {
    private static final int SIDE = 480;

    private final View box;
    private final ImageView image;
    private final TextView time;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService pool =
            Executors.newSingleThreadExecutor();
    // So na thread de pool.
    private MediaMetadataRetriever reader;
    private String readerPath;
    // So na thread principal.
    private String path;
    private long wanted = -1;
    private boolean reading;

    SeekPreview(View box, ImageView image, TextView time) {
        this.box = box;
        this.image = image;
        this.time = time;
    }

    void setVideo(String path) {
        this.path = path;
        hide();
        pool.execute(this::closeReader);
    }

    void show(long positionMs) {
        time.setText(PlayerFormat.formatTime((int) positionMs));
        box.setVisibility(View.VISIBLE);
        wanted = positionMs;
        if (!reading) readNext();
    }

    void hide() {
        wanted = -1;
        box.setVisibility(View.GONE);
        image.setImageDrawable(null);
        image.setVisibility(View.GONE);
    }

    void release() {
        path = null;
        wanted = -1;
        pool.execute(this::closeReader);
        pool.shutdown();
    }

    private void readNext() {
        long position = wanted;
        String from = path;
        if (position < 0 || from == null) return;
        reading = true;
        pool.execute(() -> {
            Bitmap frame = read(from, position);
            main.post(() -> {
                reading = false;
                if (wanted < 0 || !from.equals(path)) return;
                if (frame != null) {
                    image.setImageBitmap(frame);
                    image.setVisibility(View.VISIBLE);
                }
                if (wanted != position) readNext();
            });
        });
    }

    private Bitmap read(String from, long positionMs) {
        try {
            if (!from.equals(readerPath)) {
                closeReader();
                reader = new MediaMetadataRetriever();
                readerPath = from;
                if (from.startsWith("content:")) {
                    reader.setDataSource(box.getContext(),
                            Uri.parse(from));
                } else {
                    reader.setDataSource(from);
                }
            }
            return reader.getScaledFrameAtTime(positionMs * 1000,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    SIDE, SIDE);
        } catch (Exception | OutOfMemoryError unreadable) {
            Quiet.note(unreadable);
            return null;
        }
    }

    private void closeReader() {
        if (reader == null) return;
        try {
            reader.release();
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        reader = null;
        readerPath = null;
    }
}
