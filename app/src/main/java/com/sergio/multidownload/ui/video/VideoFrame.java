package com.sergio.multidownload.ui.video;

import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

/** Tamanho, ajuste e zoom da imagem no ecra. */
final class VideoFrame {
    static final int FIT = 0;
    static final int FILL = 1;
    static final int STRETCH = 2;
    private static final float MAX_ZOOM = 5f;

    private final View panel;
    private final View surface;
    private float aspect;
    private int mode = FIT;
    private float zoom = 1f;
    private float x;
    private float y;

    VideoFrame(View panel, View surface) {
        this.panel = panel;
        this.surface = surface;
    }

    /** Largura/altura do video; 0 = por saber. */
    float aspect() { return aspect; }

    void setAspect(float aspect) {
        this.aspect = aspect;
        layout();
    }

    int mode() { return mode; }

    void setMode(int mode) {
        this.mode = mode;
        resetZoom();
        layout();
    }

    float zoom() { return zoom; }

    void resetZoom() {
        zoom = 1f;
        x = 0;
        y = 0;
        place();
    }

    /** Dois dedos: aproximar e arrastar a imagem. */
    void zoomBy(float scale, float dx, float dy) {
        zoom = Math.max(1f, Math.min(MAX_ZOOM, zoom * scale));
        x += dx;
        y += dy;
        place();
    }

    void layout() {
        if (panel.getWidth() == 0 || panel.getHeight() == 0) return;
        int[] size = sizeFor(mode, aspect, panel.getWidth(),
                panel.getHeight());
        FrameLayout.LayoutParams params =
                (FrameLayout.LayoutParams) surface.getLayoutParams();
        if (params.width != size[0] || params.height != size[1]) {
            params.width = size[0];
            params.height = size[1];
            params.gravity = Gravity.CENTER;
            surface.setLayoutParams(params);
        }
        place();
    }

    private void place() {
        FrameLayout.LayoutParams params =
                (FrameLayout.LayoutParams) surface.getLayoutParams();
        // A imagem nunca se afasta da borda do ecra.
        float maxX = Math.max(0,
                (params.width * zoom - panel.getWidth()) / 2);
        float maxY = Math.max(0,
                (params.height * zoom - panel.getHeight()) / 2);
        x = Math.max(-maxX, Math.min(maxX, x));
        y = Math.max(-maxY, Math.min(maxY, y));
        surface.setScaleX(zoom);
        surface.setScaleY(zoom);
        surface.setTranslationX(x);
        surface.setTranslationY(y);
    }

    static int[] sizeFor(int mode, float aspect, int width,
                         int height) {
        if (aspect <= 0 || mode == STRETCH) {
            return new int[]{width, height};
        }
        boolean wider = aspect > (float) width / height;
        // Ajustar encosta ao lado que falta; preencher ao outro.
        if (wider == (mode == FIT)) {
            return new int[]{width, Math.round(width / aspect)};
        }
        return new int[]{Math.round(height * aspect), height};
    }
}
