package com.sergio.multidownload.ui.player;

import android.app.Activity;
import android.media.AudioManager;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.widget.SeekBar;
import android.widget.TextView;

import com.sergio.multidownload.R;

/** Gestos do video no leitor do Cofre: toque (controlos),
 *  duplo toque (+-10s/play), manter premido (2x), deslizar
 *  (brilho/volume/seek). Extraido de VaultPlayerController
 *  sem mudar comportamento. */
public final class VideoGestures {

    public interface Host {
        boolean locked();
        boolean decryptLoading();
        boolean imageMode();
        void toggleControls();
        void showUnlockButton();
        void seekBy(int deltaMs);
        void togglePlay();
        boolean hasPlayer();
        boolean isPrepared();
        void applyLongPressSpeed();
        void applySpeed();
        int safePosition();
        int safeDuration();
        void seekTo(int target);
        void updateTimes();
        void scheduleHide();
    }

    private final Activity activity;
    private final Host host;
    private final PlayerLevels levels;
    private final PlayerFeedback feedback;
    private View gestures;
    private TextView timeCurrent;
    private SeekBar seekBar;
    private boolean longPressSpeed;

    public VideoGestures(Activity activity, Host host,
                         PlayerLevels levels,
                         PlayerFeedback feedback) {
        this.activity = activity;
        this.host = host;
        this.levels = levels;
        this.feedback = feedback;
    }

    public void bind(View gestures, TextView timeCurrent,
                     SeekBar seekBar) {
        this.gestures = gestures;
        this.timeCurrent = timeCurrent;
        this.seekBar = seekBar;
        bindGestures();
    }

    private void bindGestures() {
        GestureDetector detector = new GestureDetector(activity,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onSingleTapConfirmed(
                            MotionEvent e) {
                        host.toggleControls();
                        return true;
                    }

                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        if (host.locked()) {
                            host.showUnlockButton();
                            return true;
                        }
                        float x = e.getX();
                        float w = gestures.getWidth();
                        if (x < w * 0.4f) host.seekBy(-10_000);
                        else if (x > w * 0.6f) host.seekBy(10_000);
                        else host.togglePlay();
                        return true;
                    }

                    @Override
                    public void onLongPress(MotionEvent e) {
                        // Manter premido: 2x enquanto durar.
                        if (host.locked() || !host.hasPlayer()
                                || !host.isPrepared()) return;
                        longPressSpeed = true;
                        host.applyLongPressSpeed();
                        feedback.show(R.drawable.ic_player_speed,
                                activity.getString(R.string
                                        .vault_player_speed_value,
                                        "2"));
                    }
                });
        gestures.setOnTouchListener(new View.OnTouchListener() {
            private float downX;
            private float downY;
            private int mode; // 0 nenhum 1 brilho 2 volume 3 seek
            private float startBrightness;
            private int startVolume;
            private int startPosition;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (host.decryptLoading()) return true;
                detector.onTouchEvent(e);
                float density = activity.getResources()
                        .getDisplayMetrics().density;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getX();
                        downY = e.getY();
                        mode = 0;
                        startBrightness = levels.currentBrightness();
                        startVolume = levels.currentVolume();
                        startPosition = host.safePosition();
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        if (host.locked() || host.imageMode()) return true;
                        float dx = e.getX() - downX;
                        float dy = e.getY() - downY;
                        if (mode == 0
                                && Math.max(Math.abs(dx),
                                        Math.abs(dy)) > 24 * density) {
                            if (Math.abs(dy) > Math.abs(dx)) {
                                mode = downX < v.getWidth() / 2f
                                        ? 1 : 2;
                            } else {
                                mode = 3;
                            }
                        }
                        if (mode == 1) {
                            float value = PlayerFormat.clamp(startBrightness
                                    - dy / (v.getHeight() * 0.7f),
                                    0.01f, 1f);
                            levels.rememberBrightness(value);
                            feedback.show(
                                    R.drawable.ic_player_brightness,
                                    activity.getString(R.string
                                            .vault_player_brightness,
                                            Math.round(value * 100)),
                                    true);
                        } else if (mode == 2) {
                            AudioManager audio = levels.audioManager();
                            int max = audio.getStreamMaxVolume(
                                    AudioManager.STREAM_MUSIC);
                            int value = Math.max(0, Math.min(max,
                                    startVolume - Math.round(
                                            dy / (v.getHeight()
                                                    * 0.7f) * max)));
                            audio.setStreamVolume(
                                    AudioManager.STREAM_MUSIC,
                                    value, 0);
                            levels.noteVolumeApplied(value);
                            feedback.show(
                                    R.drawable.ic_player_volume,
                                    activity.getString(R.string
                                            .vault_player_volume,
                                            max > 0 ? value * 100
                                                    / max : 0),
                                    true);
                        } else if (mode == 3 && host.isPrepared()) {
                            int duration = host.safeDuration();
                            int target = Math.max(0, Math.min(
                                    duration, startPosition
                                            + Math.round(dx
                                                    / v.getWidth()
                                                    * duration)));
                            timeCurrent.setText(
                                    PlayerFormat.formatTime(target));
                            if (duration > 0) {
                                seekBar.setProgress((int)
                                        (target * 1000L
                                                / duration));
                            }
                            feedback.show(dx < 0
                                            ? R.drawable
                                                    .ic_player_rewind10
                                            : R.drawable
                                                    .ic_player_forward10,
                                    PlayerFormat.formatTime(target) + " / "
                                            + PlayerFormat.formatTime(duration));
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (mode == 3 && host.isPrepared()
                                && host.hasPlayer()) {
                            int duration = host.safeDuration();
                            float dx = e.getX() - downX;
                            int target = Math.max(0, Math.min(
                                    duration, startPosition
                                            + Math.round(dx
                                                    / v.getWidth()
                                                    * duration)));
                            host.seekTo(target);
                            host.updateTimes();
                        }
                        mode = 0;
                        if (longPressSpeed) {
                            longPressSpeed = false;
                            host.applySpeed();
                        }
                        host.scheduleHide();
                        return true;
                    default:
                        return true;
                }
            }
        });
    }
}
