package com.sergio.multidownload.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

public class CircularProgressView extends View {
    private int percent = -1;
    private float spin = 0;
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);

    public CircularProgressView(Context context) {
        super(context);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(7f);
        ring.setStrokeCap(Paint.Cap.ROUND);
        text.setColor(Color.rgb(6, 182, 212));
        text.setTextAlign(Paint.Align.CENTER);
        text.setFakeBoldText(true);
    }

    public void setPercent(int percent) {
        this.percent = percent;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float size = Math.min(getWidth(), getHeight());
        float pad = 6f;
        RectF rect = new RectF(pad, pad, size - pad, size - pad);
        ring.setColor(Color.argb(50, 6, 182, 212));
        canvas.drawArc(rect, 0, 360, false, ring);
        ring.setColor(Color.rgb(6, 182, 212));
        if (percent < 0) {
            spin = (spin + 12) % 360;
            canvas.drawArc(rect, spin, 100, false, ring);
            postInvalidateDelayed(30);
        } else {
            canvas.drawArc(rect, -90, percent * 3.6f, false, ring);
            text.setTextSize(size * 0.30f);
            String label = percent + "%";
            canvas.drawText(label, size / 2f,
                    size / 2f - (text.descent() + text.ascent()) / 2f, text);
        }
    }
}
