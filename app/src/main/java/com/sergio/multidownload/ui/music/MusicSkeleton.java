package com.sergio.multidownload.ui.music;

import android.app.Activity;
import android.view.View;
import android.widget.LinearLayout;

import com.sergio.multidownload.R;

/** Placeholder animado da pesquisa de musica. Extraido de
 *  MusicController sem mudar comportamento. */
public final class MusicSkeleton {
    private final Activity activity;
    private LinearLayout results;
    // Animadores do placeholder: guardados para cancelar quando os
    // skeletons saem (um animator infinito sem cancelar segurava a
    // vista para sempre a cada pesquisa).
    private final java.util.List<android.animation.ObjectAnimator>
            animators = new java.util.ArrayList<>();

    public MusicSkeleton(Activity activity) {
        this.activity = activity;
    }

    public void bind(LinearLayout results) {
        this.results = results;
    }

    public void showSkeleton(int count, boolean replace) {
        if (replace) {
            clearSkeletons();
            results.removeAllViews();
        }
        for (int i = 0; i < count; i++) {
            View card = activity.getLayoutInflater()
                    .inflate(R.layout.item_skeleton, results, false);
            card.setTag("music-skeleton");
            android.animation.ObjectAnimator pulse =
                    android.animation.ObjectAnimator.ofFloat(
                            card, "alpha", 0.35f, 1f);
            pulse.setDuration(700);
            pulse.setRepeatMode(android.animation.ValueAnimator.REVERSE);
            pulse.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            pulse.setStartDelay(i * 90L);
            pulse.start();
            animators.add(pulse);
            results.addView(card);
        }
    }

    public void clearSkeletons() {
        for (android.animation.ObjectAnimator pulse : animators) {
            pulse.cancel();
        }
        animators.clear();
        if (results == null) return;
        for (int i = results.getChildCount() - 1; i >= 0; i--) {
            View child = results.getChildAt(i);
            if ("music-skeleton".equals(child.getTag())) {
                results.removeViewAt(i);
            }
        }
    }

    // Cada resultado que chega ocupa o lugar de um placeholder:
    // entra antes do primeiro skeleton e esse skeleton sai.
    public int skeletonInsertIndex() {
        for (int i = 0; i < results.getChildCount(); i++) {
            if ("music-skeleton".equals(
                    results.getChildAt(i).getTag())) {
                return i;
            }
        }
        return results.getChildCount();
    }
}
