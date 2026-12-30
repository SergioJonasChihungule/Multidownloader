package com.sergio.multidownload.ui.music;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;

import com.sergio.multidownload.R;

import java.util.Objects;

/** Capa grande, inteira e de cantos redondos. Arrastar para os
 *  lados muda de musica, para baixo fecha e tocar mostra a letra. */
public final class CoverView extends View {
    public interface Listener {
        /** -1 anterior, 1 seguinte. */
        void onSwipe(int direction);
        void onPullDown();
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG
            | Paint.FILTER_BITMAP_FLAG);
    private final Paint empty = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix matrix = new Matrix();
    private final RectF box = new RectF();
    private final Drawable note;
    private final float density;
    private final int slop;
    private final Paint labelText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelBack = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Bitmap bitmap;
    private String label;
    private Listener listener;
    private VelocityTracker velocity;
    private float downX;
    private float downY;
    private float drag;
    /** 0 por decidir, 1 para os lados, 2 para baixo. */
    private int axis;

    public CoverView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        empty.setColor(context.getColor(R.color.surface_dark));
        note = context.getDrawable(R.drawable.music_note_hint)
                .mutate();
        labelText.setColor(Color.WHITE);
        labelText.setTypeface(Typeface.DEFAULT_BOLD);
        labelText.setTextSize(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, 12,
                getResources().getDisplayMetrics()));
        labelBack.setColor(0xCC000000); // como em bg_video_badge
        setClickable(true);
    }

    public void setListener(Listener listener) { this.listener = listener; }

    public void setBitmap(Bitmap bitmap) {
        this.bitmap = bitmap;
        paint.setShader(bitmap == null ? null : new BitmapShader(bitmap,
                Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        place();
        invalidate();
    }

    /** Etiqueta no canto inferior esquerdo; null para nenhuma. */
    public void setLabel(String label) {
        if (Objects.equals(this.label, label)) return;
        this.label = label;
        setStateDescription(label);
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        place();
    }

    private void place() {
        float margin = 24 * density;
        float width = getWidth() - margin * 2;
        float height = getHeight() - margin;
        if (width <= 0 || height <= 0) return;
        float imageWidth = bitmap == null ? 1 : bitmap.getWidth();
        float imageHeight = bitmap == null ? 1 : bitmap.getHeight();
        float scale = Math.min(width / imageWidth,
                height / imageHeight);
        float left = (getWidth() - imageWidth * scale) / 2;
        float top = (getHeight() - imageHeight * scale) / 2;
        box.set(left, top, left + imageWidth * scale,
                top + imageHeight * scale);
        if (bitmap != null) {
            matrix.setScale(scale, scale);
            matrix.postTranslate(left, top);
            paint.getShader().setLocalMatrix(matrix);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.translate(drag, 0);
        float radius = 18 * density;
        canvas.drawRoundRect(box, radius, radius,
                bitmap == null ? empty : paint);
        if (bitmap == null) {
            int half = (int) (box.width() / 5);
            int x = (int) box.centerX();
            int y = (int) box.centerY();
            note.setBounds(x - half, y - half, x + half, y + half);
            note.draw(canvas);
        }
        if (label != null) drawLabel(canvas);
    }

    private void drawLabel(Canvas canvas) {
        float gap = 12 * density;
        float padX = 8 * density;
        float padY = 4 * density;
        float corner = 6 * density;
        float left = box.left + gap;
        float bottom = box.bottom - gap;
        float baseline = bottom - padY - labelText.descent();
        canvas.drawRoundRect(left, baseline + labelText.ascent() - padY,
                left + labelText.measureText(label) + padX * 2, bottom,
                corner, corner, labelBack);
        canvas.drawText(label, left + padX, baseline, labelText);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                axis = 0;
                velocity = VelocityTracker.obtain();
                velocity.addMovement(event);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (velocity == null) return true;
                velocity.addMovement(event);
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                if (axis == 0 && Math.hypot(dx, dy) > slop) {
                    axis = Math.abs(dx) > Math.abs(dy) ? 1 : 2;
                }
                if (axis == 1) setDrag(dx);
                return true;
            case MotionEvent.ACTION_UP:
                if (velocity != null) release(event);
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (velocity != null) velocity.recycle();
                velocity = null;
                settle(drag);
                return true;
            default:
                return true;
        }
    }

    private void release(MotionEvent event) {
        velocity.computeCurrentVelocity(1000);
        float speedX = velocity.getXVelocity();
        float speedY = velocity.getYVelocity();
        velocity.recycle();
        velocity = null;
        float fling = 700 * density;
        if (axis == 0) {
            performClick();
        } else if (axis == 2) {
            if (listener != null && (speedY > fling
                    || event.getY() - downY > getHeight() / 3f)) {
                listener.onPullDown();
            }
        } else {
            boolean far = Math.abs(drag) > getWidth() / 3f;
            boolean fast = Math.abs(speedX) > fling
                    && speedX * drag > 0;
            if (listener != null && (far || fast)) {
                int direction = drag < 0 ? 1 : -1;
                listener.onSwipe(direction);
                // A capa seguinte entra pelo lado contrario.
                settle(direction * getWidth() / 2f);
            } else {
                settle(drag);
            }
        }
    }

    private void settle(float from) {
        android.animation.ValueAnimator back =
                android.animation.ValueAnimator.ofFloat(from, 0);
        back.setDuration(180);
        back.addUpdateListener(a ->
                setDrag((float) a.getAnimatedValue()));
        back.start();
    }

    private void setDrag(float value) {
        drag = value;
        invalidate();
    }

    @Override
    public boolean performClick() { return super.performClick(); }
}
