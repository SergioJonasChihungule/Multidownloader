package com.sergio.multidownload.ui.clip;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import com.sergio.multidownload.R;

/**
 * Linha do tempo do trecho: faixa com a duração total, região
 * selecionada destacada, dois marcadores arrastáveis (início e
 * fim) e a posição atual do leitor. Arrastar dentro da região
 * move o trecho inteiro; tocar fora salta o marcador mais perto.
 */
public class ClipTimelineView extends View {

    public interface Listener {
        /** Marcador a arrastar (ou fim do arrasto): tempos novos. */
        void onClipChanged(long startMs, long endMs, boolean dragging);
    }

    private static final long MIN_CLIP_MS = 1000;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint selectedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handleGripPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint positionPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private long durationMs;
    private long startMs;
    private long endMs;
    private long positionMs = -1;
    private Listener listener;

    // 0 = nenhum, 1 = início, 2 = fim, 3 = mover trecho inteiro.
    private int dragging;
    private float dragOffsetMs;

    public ClipTimelineView(Context context) {
        super(context);
        init();
    }

    public ClipTimelineView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        trackPaint.setColor(getContext().getColor(R.color.surface_dark));
        selectedPaint.setColor(getContext().getColor(R.color.primary));
        handlePaint.setColor(getContext().getColor(R.color.primary));
        handleGripPaint.setColor(getContext().getColor(R.color.on_primary));
        positionPaint.setColor(getContext().getColor(R.color.text_primary));
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setDuration(long durationMs) {
        this.durationMs = Math.max(0, durationMs);
        if (endMs <= 0 || endMs > this.durationMs) {
            endMs = this.durationMs;
        }
        if (startMs < 0) startMs = 0;
        if (endMs - startMs < MIN_CLIP_MS && this.durationMs > 0) {
            startMs = Math.max(0, endMs - MIN_CLIP_MS);
        }
        invalidate();
    }

    public void setClip(long startMs, long endMs) {
        this.startMs = startMs;
        this.endMs = endMs;
        invalidate();
    }

    public long getStartMs() {
        return startMs;
    }

    public long getEndMs() {
        return endMs;
    }

    public long getDurationMs() {
        return durationMs;
    }

    public void setPosition(long positionMs) {
        if (this.positionMs == positionMs) return;
        this.positionMs = positionMs;
        invalidate();
    }

    private float handleWidth() {
        return dp(14);
    }

    private float trackLeft() {
        return handleWidth() / 2f;
    }

    private float trackRight() {
        return getWidth() - handleWidth() / 2f;
    }

    private float xFor(long ms) {
        if (durationMs <= 0) return trackLeft();
        float frac = Math.max(0f, Math.min(1f,
                (float) ms / (float) durationMs));
        return trackLeft() + frac * (trackRight() - trackLeft());
    }

    private long msFor(float x) {
        if (durationMs <= 0) return 0;
        float frac = (x - trackLeft())
                / Math.max(1f, trackRight() - trackLeft());
        frac = Math.max(0f, Math.min(1f, frac));
        return Math.round(frac * durationMs);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int height = (int) dp(56);
        setMeasuredDimension(width, resolveSize(height, heightSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float centerY = getHeight() / 2f;
        float trackH = dp(8);
        // Faixa total.
        rect.set(trackLeft(), centerY - trackH / 2f,
                trackRight(), centerY + trackH / 2f);
        canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, trackPaint);
        if (durationMs <= 0) return;
        // Região selecionada.
        float sx = xFor(startMs);
        float ex = xFor(endMs);
        rect.set(sx, centerY - trackH / 2f, ex, centerY + trackH / 2f);
        canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f,
                selectedPaint);
        // Posição atual do leitor.
        if (positionMs >= 0) {
            float px = xFor(positionMs);
            canvas.drawCircle(px, centerY, dp(4), positionPaint);
        }
        drawHandle(canvas, sx, centerY);
        drawHandle(canvas, ex, centerY);
    }

    private void drawHandle(Canvas canvas, float x, float centerY) {
        float w = handleWidth();
        float h = dp(40);
        rect.set(x - w / 2f, centerY - h / 2f, x + w / 2f,
                centerY + h / 2f);
        canvas.drawRoundRect(rect, dp(6), dp(6), handlePaint);
        // Pega: duas linhas verticais no centro do marcador.
        handleGripPaint.setStrokeWidth(dp(1.6f));
        handleGripPaint.setStrokeCap(Paint.Cap.ROUND);
        float gripH = dp(12);
        canvas.drawLine(x - dp(2.2f), centerY - gripH / 2f,
                x - dp(2.2f), centerY + gripH / 2f, handleGripPaint);
        canvas.drawLine(x + dp(2.2f), centerY - gripH / 2f,
                x + dp(2.2f), centerY + gripH / 2f, handleGripPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (durationMs <= 0) return false;
        float x = event.getX();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float sx = xFor(startMs);
                float ex = xFor(endMs);
                float touch = dp(28);
                if (Math.abs(x - sx) <= touch
                        && Math.abs(x - sx) <= Math.abs(x - ex)) {
                    dragging = 1;
                } else if (Math.abs(x - ex) <= touch) {
                    dragging = 2;
                } else if (x > sx && x < ex) {
                    dragging = 3;
                    dragOffsetMs = msFor(x) - startMs;
                } else {
                    // Tocar fora: o marcador mais perto salta para cá
                    // e continua a arrastar a partir daí.
                    dragging = Math.abs(x - sx) <= Math.abs(x - ex)
                            ? 1 : 2;
                    applyDrag(x);
                }
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (dragging != 0) applyDrag(x);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragging != 0) {
                    dragging = 0;
                    notifyChanged(false);
                }
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    private void applyDrag(float x) {
        long ms = msFor(x);
        if (dragging == 1) {
            startMs = Math.max(0,
                    Math.min(ms, endMs - MIN_CLIP_MS));
        } else if (dragging == 2) {
            endMs = Math.min(durationMs,
                    Math.max(ms, startMs + MIN_CLIP_MS));
        } else if (dragging == 3) {
            long length = endMs - startMs;
            long newStart = Math.round(ms - dragOffsetMs);
            newStart = Math.max(0,
                    Math.min(newStart, durationMs - length));
            startMs = newStart;
            endMs = newStart + length;
        }
        invalidate();
        notifyChanged(true);
    }

    private void notifyChanged(boolean draggingNow) {
        if (listener != null) {
            listener.onClipChanged(startMs, endMs, draggingNow);
        }
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
