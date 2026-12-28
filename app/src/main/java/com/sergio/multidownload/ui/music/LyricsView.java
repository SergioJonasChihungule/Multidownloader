package com.sergio.multidownload.ui.music;

import android.content.Context;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.MotionEvent;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.music.Lyrics;

import java.util.function.LongConsumer;

/** Letra a rolar com a musica; tocar numa linha salta para la. */
public final class LyricsView extends ScrollView {
    private static final long HANDS_OFF_MS = 3000;

    private final LinearLayout column;
    private final int normal;
    private final int active;
    private Lyrics lyrics;
    private LongConsumer onSeek;
    private int current = -1;
    private long touchedAt = -HANDS_OFF_MS;

    public LyricsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        normal = context.getColor(R.color.text_secondary);
        active = context.getColor(R.color.text_primary);
        column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        addView(column, new LayoutParams(LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT));
        setFillViewport(true);
    }

    public void setOnSeek(LongConsumer onSeek) { this.onSeek = onSeek; }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        // Primeira e ultima linhas tambem chegam ao meio.
        int edge = lyrics != null && lyrics.synced ? h * 2 / 5 : dp(12);
        post(() -> column.setPadding(dp(24), edge, dp(24), edge));
    }

    public void showMessage(int text) {
        lyrics = null;
        current = -1;
        column.removeAllViews();
        column.setGravity(Gravity.CENTER);
        column.setPadding(dp(24), dp(12), dp(24), dp(12));
        column.addView(line(getContext().getString(text), 16));
        scrollTo(0, 0);
    }

    public void show(Lyrics lyrics) {
        this.lyrics = lyrics;
        current = -1;
        column.removeAllViews();
        column.setGravity(Gravity.NO_GRAVITY);
        int edge = lyrics.synced ? getHeight() * 2 / 5 : dp(12);
        column.setPadding(dp(24), edge, dp(24), edge);
        for (Lyrics.Line line : lyrics.lines) {
            TextView view = line(line.text.isEmpty() ? "♪" : line.text,
                    lyrics.synced ? 21 : 17);
            if (lyrics.synced) {
                view.setTypeface(Typeface.DEFAULT_BOLD);
                view.setAlpha(0.55f);
                view.setOnClickListener(v -> {
                    touchedAt = -HANDS_OFF_MS;
                    if (onSeek != null) onSeek.accept(line.atMs);
                });
            }
            column.addView(view);
        }
        scrollTo(0, 0);
    }

    private TextView line(String text, int sp) {
        TextView view = new TextView(getContext());
        view.setText(text);
        view.setTextSize(sp);
        view.setTextColor(normal);
        view.setGravity(Gravity.CENTER);
        view.setPadding(0, dp(7), 0, dp(7));
        return view;
    }

    public void setPosition(long positionMs) {
        if (lyrics == null || !lyrics.synced) return;
        int index = lyrics.indexAt(positionMs);
        if (index == current) return;
        paint(current, false);
        paint(index, true);
        current = index;
        // Quem esta a ler mais a frente nao e puxado de volta.
        if (SystemClock.uptimeMillis() - touchedAt < HANDS_OFF_MS) return;
        TextView view = index < 0 ? null
                : (TextView) column.getChildAt(index);
        smoothScrollTo(0, view == null ? 0
                : view.getTop() - (getHeight() - view.getHeight()) / 2);
    }

    private void paint(int index, boolean on) {
        TextView view = (TextView) column.getChildAt(index);
        if (view == null) return;
        view.setTextColor(on ? active : normal);
        view.setAlpha(on ? 1f : 0.55f);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        touchedAt = SystemClock.uptimeMillis();
        return super.dispatchTouchEvent(event);
    }

    private int dp(int value) {
        return Math.round(value * getResources()
                .getDisplayMetrics().density);
    }
}
