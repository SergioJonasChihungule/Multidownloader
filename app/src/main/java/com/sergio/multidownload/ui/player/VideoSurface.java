package com.sergio.multidownload.ui.player;

import android.media.MediaMetadataRetriever;
import android.view.SurfaceView;
import android.view.View;

import java.io.File;

/** Metadados e rácio/rotacao da surface de video do leitor
 *  do Cofre. Extraido de VideoEngine sem mudar
 *  comportamento. */
public final class VideoSurface {
    private View panel;
    private SurfaceView surface;
    private int videoWidth;
    private int videoHeight;
    private int videoRotation;

    public void bind(View panel, SurfaceView surface) {
        this.panel = panel;
        this.surface = surface;
    }

    public int width() { return videoWidth; }

    /** Largura/altura como se ve, ja com a rotacao; 0 = por
     *  saber. */
    public float aspect() {
        if (videoWidth <= 0 || videoHeight <= 0) return 0;
        return videoRotation == 90 || videoRotation == 270
                ? (float) videoHeight / videoWidth
                : (float) videoWidth / videoHeight;
    }

    public void setSize(int width, int height) {
        videoWidth = width;
        videoHeight = height;
    }

    public void readMeta(File file) {
        readMeta(retriever -> retriever.setDataSource(
                file.getAbsolutePath()));
    }

    /** Recentes: ficheiro guardado por URI (content/file). */
    public void readMeta(android.content.Context context,
                         android.net.Uri uri) {
        readMeta(retriever -> retriever.setDataSource(
                context, uri));
    }

    private interface DataSource {
        void set(MediaMetadataRetriever retriever)
                throws Exception;
    }

    private void readMeta(DataSource source) {
        videoWidth = 0;
        videoHeight = 0;
        videoRotation = 0;
        MediaMetadataRetriever retriever =
                new MediaMetadataRetriever();
        try {
            source.set(retriever);
            String w = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            String h = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            String r = retriever.extractMetadata(
                    MediaMetadataRetriever
                            .METADATA_KEY_VIDEO_ROTATION);
            if (w != null) videoWidth = Integer.parseInt(w);
            if (h != null) videoHeight = Integer.parseInt(h);
            if (r != null) videoRotation = Integer.parseInt(r);
        } catch (Exception ignored) {
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
    }

    /** Surface no rácio certo, centrada, com rotacao do ficheiro. */
    public void resizeSurface() {
        if (panel == null || surface == null) return;
        int pw = panel.getWidth();
        int ph = panel.getHeight();
        if (pw <= 0 || ph <= 0 || videoWidth <= 0
                || videoHeight <= 0) {
            return;
        }
        boolean rotated = videoRotation == 90
                || videoRotation == 270;
        float aspect = aspect();
        int boxW = pw;
        int boxH = Math.round(pw / aspect);
        if (boxH > ph) {
            boxH = ph;
            boxW = Math.round(ph * aspect);
        }
        android.widget.FrameLayout.LayoutParams lp =
                (android.widget.FrameLayout.LayoutParams)
                        surface.getLayoutParams();
        lp.width = rotated ? boxH : boxW;
        lp.height = rotated ? boxW : boxH;
        lp.gravity = android.view.Gravity.CENTER;
        surface.setLayoutParams(lp);
        surface.setRotation(videoRotation);
    }
}
