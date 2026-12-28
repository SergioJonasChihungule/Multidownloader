package com.sergio.multidownload.ui.music;

import android.app.Activity;
import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.sergio.multidownload.R;

import java.util.function.IntConsumer;

/** Separadores do topo dos ecras Musica e Video. */
public final class MusicTabs {
    private final HorizontalScrollView scroll;
    private final LinearLayout row;

    /** scroll: tem dentro a fila onde os separadores entram. */
    public MusicTabs(Activity activity, HorizontalScrollView scroll,
                     int namesRes, IntConsumer onTab) {
        this.scroll = scroll;
        row = (LinearLayout) scroll.getChildAt(0);
        String[] names = activity.getResources().getStringArray(
                namesRes);
        for (int i = 0; i < names.length; i++) {
            final int tab = i;
            TextView chip = chip(activity, names[i]);
            chip.setOnClickListener(v -> onTab.accept(tab));
            row.addView(chip);
        }
    }

    public void select(int tab) {
        for (int i = 0; i < row.getChildCount(); i++) {
            select((TextView) row.getChildAt(i), i == tab);
        }
        row.post(() -> {
            android.view.View chip = row.getChildAt(tab);
            scroll.smoothScrollTo(chip.getLeft()
                    - (scroll.getWidth() - chip.getWidth()) / 2, 0);
        });
    }

    static TextView chip(Activity activity, String text) {
        float density = activity.getResources()
                .getDisplayMetrics().density;
        TextView chip = new TextView(activity);
        chip.setText(text);
        chip.setTextSize(15);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding((int) (16 * density), 0,
                (int) (16 * density), 0);
        chip.setBackgroundResource(R.drawable.music_tab);
        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        (int) (40 * density));
        params.setMarginEnd((int) (8 * density));
        chip.setLayoutParams(params);
        return chip;
    }

    static void select(TextView chip, boolean selected) {
        chip.setSelected(selected);
        chip.setTextColor(chip.getContext().getColor(selected
                ? R.color.on_primary : R.color.text_primary));
        chip.setTypeface(selected ? Typeface.DEFAULT_BOLD
                : Typeface.DEFAULT);
    }
}
