package com.sergio.multidownload.ui.player;

import android.app.Activity;
import android.os.Handler;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

/** Chip de feedback do leitor (velocidade, +-10s, brilho,
 *  volume, bloquear). Extraido de VaultPlayerController sem
 *  mudar comportamento. */
public final class PlayerFeedback {
    private final Activity activity;
    private final Handler handler;
    private View feedback;
    private ImageView feedbackIcon;
    private TextView feedbackText;

    public PlayerFeedback(Activity activity, Handler handler) {
        this.activity = activity;
        this.handler = handler;
    }

    public void bind(View feedback, ImageView feedbackIcon,
                     TextView feedbackText) {
        this.feedback = feedback;
        this.feedbackIcon = feedbackIcon;
        this.feedbackText = feedbackText;
    }

    public void hide() {
        if (feedback != null) feedback.setVisibility(View.GONE);
    }

    public void show(int iconRes, String text) {
        show(iconRes, text, false);
    }

    /** small: chip menor (-10s/+10s, volume e brilho). */
    public void show(int iconRes, String text,
                              boolean small) {
        float density = activity.getResources()
                .getDisplayMetrics().density;
        int iconSize = Math.round((small ? 18 : 28) * density);
        android.view.ViewGroup.LayoutParams iconParams =
                feedbackIcon.getLayoutParams();
        iconParams.width = iconSize;
        iconParams.height = iconSize;
        feedbackIcon.setLayoutParams(iconParams);
        feedbackText.setTextSize(small ? 13 : 18);
        android.widget.LinearLayout.LayoutParams textParams =
                (android.widget.LinearLayout.LayoutParams)
                        feedbackText.getLayoutParams();
        textParams.setMarginStart(
                Math.round((small ? 5 : 8) * density));
        feedbackText.setLayoutParams(textParams);
        int padH = Math.round((small ? 12 : 18) * density);
        int padV = Math.round((small ? 7 : 12) * density);
        feedback.setPadding(padH, padV, padH, padV);
        feedbackIcon.setImageResource(iconRes);
        feedbackText.setText(text);
        feedback.setVisibility(View.VISIBLE);
        feedback.bringToFront();
        feedback.animate().cancel();
        feedback.setAlpha(1f);
        handler.removeCallbacks(feedbackRunnable);
        handler.postDelayed(feedbackRunnable, small ? 700 : 900);
    }

    private final Runnable feedbackRunnable = () ->
            feedback.animate().alpha(0f).setDuration(250)
                    .withEndAction(() ->
                            feedback.setVisibility(View.GONE))
                    .start();

}
