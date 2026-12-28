package com.sergio.multidownload.ui.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import com.sergio.multidownload.R;
import com.sergio.multidownload.music.EqCurve;

import java.util.function.Consumer;

/** Curva do equalizador, com um ponto arrastavel por frequencia. */
public final class EqualizerView extends View {
    private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint curve = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float density;
    private float[] gains = new float[EqCurve.POINTS_HZ.length];
    private Consumer<float[]> onChange;
    private int dragged = -1;

    public EqualizerView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        grid.setColor(context.getColor(R.color.music_track));
        grid.setStrokeWidth(density);
        curve.setColor(context.getColor(R.color.nav_selected));
        curve.setStyle(Paint.Style.STROKE);
        curve.setStrokeWidth(3 * density);
        curve.setStrokeJoin(Paint.Join.ROUND);
        dot.setColor(context.getColor(R.color.nav_selected));
        label.setColor(context.getColor(R.color.text_secondary));
        label.setTextSize(11 * getResources().getDisplayMetrics()
                .density * getResources().getConfiguration().fontScale);
        label.setTextAlign(Paint.Align.CENTER);
    }

    public void setGains(float[] gains) {
        this.gains = gains.clone();
        invalidate();
    }

    public void setOnChange(Consumer<float[]> onChange) {
        this.onChange = onChange;
    }

    private float x(int point) {
        float column = getWidth() / (float) gains.length;
        return column * (point + 0.5f);
    }

    private float top() { return 24 * density; }

    private float bottom() { return getHeight() - 26 * density; }

    private float y(float gain) {
        float part = (EqCurve.MAX_DB - gain) / (2 * EqCurve.MAX_DB);
        return top() + (bottom() - top()) * part;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawLine(x(0), y(0), x(gains.length - 1), y(0), grid);
        path.rewind();
        for (int i = 0; i < gains.length; i++) {
            canvas.drawLine(x(i), top(), x(i), bottom(), grid);
            if (i == 0) {
                path.moveTo(x(0), y(gains[0]));
            } else {
                float middle = (x(i - 1) + x(i)) / 2;
                path.cubicTo(middle, y(gains[i - 1]), middle,
                        y(gains[i]), x(i), y(gains[i]));
            }
        }
        canvas.drawPath(path, curve);
        for (int i = 0; i < gains.length; i++) {
            canvas.drawCircle(x(i), y(gains[i]),
                    (i == dragged ? 11 : 8) * density, dot);
            int hz = EqCurve.POINTS_HZ[i];
            canvas.drawText(hz < 1000 ? String.valueOf(hz)
                            : (hz % 1000 == 0 ? hz / 1000 + "k"
                                    : hz / 1000 + "," + hz % 1000 / 100
                                            + "k"),
                    x(i), getHeight() - 6 * density, label);
            int db = Math.round(gains[i]);
            canvas.drawText(db > 0 ? "+" + db : String.valueOf(db),
                    x(i), 14 * density, label);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            dragged = Math.max(0, Math.min(gains.length - 1,
                    (int) (event.getX() * gains.length / getWidth())));
            // Dentro de um dialogo que rola.
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        if (dragged < 0) return true;
        if (action == MotionEvent.ACTION_DOWN
                || action == MotionEvent.ACTION_MOVE) {
            float part = (event.getY() - top()) / (bottom() - top());
            float gain = EqCurve.MAX_DB * (1 - 2 * part);
            gains[dragged] = Math.round(Math.max(-EqCurve.MAX_DB,
                    Math.min(EqCurve.MAX_DB, gain)));
        } else {
            dragged = -1;
            if (action == MotionEvent.ACTION_UP) performClick();
        }
        invalidate();
        if (onChange != null) onChange.accept(gains.clone());
        return true;
    }

    @Override
    public boolean performClick() { return super.performClick(); }
}
