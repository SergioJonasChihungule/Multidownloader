package com.sergio.multidownload.ui.music;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;

import com.sergio.multidownload.music.CoverColor;

/** Fundo do ecra «A tocar»: manchas suaves com as cores da capa,
 *  sempre a deslizar. So anda com o ecra a vista e para se o
 *  telemovel tiver as animacoes desligadas. */
final class FlowingBackground extends Drawable {
    private static final int FRAME_MS = 33;
    private static final float FADE_MS = 900;
    /** Por mancha: centro x e y, desvio x e y e raio (partes da
     *  largura, da altura e do lado maior) e segundos por volta. */
    private static final float[][] BLOBS = {
            {0.50f, 0.62f, 0.45f, 0.20f, 0.42f, 13},
            {0.12f, 0.92f, 0.35f, 0.18f, 0.46f, 11},
            {0.92f, 0.74f, 0.35f, 0.22f, 0.50f, 9},
    };
    private static final float[] STOPS = {0, 0.25f, 0.5f, 0.75f, 1};
    /** Descida em S: sem aro visivel na borda da mancha. */
    private static final int[] ALPHAS = {255, 215, 128, 40, 0};

    private final int base;
    private final Paint paint = new Paint(Paint.DITHER_FLAG);
    private final Matrix matrix = new Matrix();
    private final RadialGradient[] shaders =
            new RadialGradient[BLOBS.length];
    private final int[] shown = new int[BLOBS.length];
    private final int[] from = new int[BLOBS.length];
    private final int[] target = new int[BLOBS.length];
    private final Runnable tick = this::tick;
    private float seconds;
    private float fade = 1;
    private long last;
    private boolean running;

    FlowingBackground(int base) {
        this.base = base;
        // Um Drawable nasce visivel e a View so avisa quando muda:
        // sem isto, a animacao nunca arrancava.
        super.setVisible(false, false);
        java.util.Arrays.fill(shown, base);
        java.util.Arrays.fill(target, base);
    }

    /** Uma cor por mancha; passa das atuais para estas aos poucos. */
    void setColors(int[] colors) {
        for (int i = 0; i < BLOBS.length; i++) {
            from[i] = shown[i];
            target[i] = colors[i % colors.length];
        }
        fade = running ? 0 : 1;
        mix();
        invalidateSelf();
    }

    void advance(long ms) {
        seconds += ms / 1000f;
        if (fade < 1) {
            fade = Math.min(1, fade + ms / FADE_MS);
            mix();
        }
    }

    private void mix() {
        for (int i = 0; i < BLOBS.length; i++) {
            shown[i] = fade >= 1 ? target[i]
                    : CoverColor.blend(from[i], target[i], fade);
            shaders[i] = null;
        }
    }

    private void tick() {
        if (!running) return;
        long now = SystemClock.uptimeMillis();
        // Depois de uma paragem continua de onde estava, sem salto.
        advance(Math.min(100, now - last));
        last = now;
        invalidateSelf();
        scheduleSelf(tick, now + FRAME_MS);
    }

    @Override
    public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        boolean run = visible && ValueAnimator.areAnimatorsEnabled();
        if (run != running) {
            running = run;
            unscheduleSelf(tick);
            if (run) {
                last = SystemClock.uptimeMillis();
                scheduleSelf(tick, last + FRAME_MS);
            } else {
                fade = 1;
                mix();
            }
        }
        return changed;
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        java.util.Arrays.fill(shaders, null);
    }

    @Override
    public void draw(Canvas canvas) {
        Rect box = getBounds();
        canvas.drawColor(base);
        float side = Math.max(box.width(), box.height());
        if (side <= 0) return;
        for (int i = 0; i < BLOBS.length; i++) {
            float[] blob = BLOBS[i];
            if (shaders[i] == null) {
                shaders[i] = gradient(shown[i], blob[4] * side);
            }
            double turn = 2 * Math.PI * seconds / blob[5] + i * 2;
            float x = blob[0] + blob[2] * (float) Math.sin(turn);
            // Outro ritmo na vertical: o caminho nao se repete logo.
            float y = blob[1] + blob[3] * (float) Math.cos(turn * 0.7);
            matrix.setTranslate(box.left + x * box.width(),
                    box.top + y * box.height());
            shaders[i].setLocalMatrix(matrix);
            paint.setShader(shaders[i]);
            canvas.drawRect(box, paint);
        }
    }

    private static RadialGradient gradient(int color, float radius) {
        int[] colors = new int[ALPHAS.length];
        for (int i = 0; i < colors.length; i++) {
            colors[i] = ALPHAS[i] << 24 | color & 0xFFFFFF;
        }
        return new RadialGradient(0, 0, radius, colors, STOPS,
                Shader.TileMode.CLAMP);
    }

    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(ColorFilter filter) { }
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
