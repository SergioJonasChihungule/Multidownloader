package com.sergio.multidownload.ui.video;

import android.app.Activity;
import android.media.AudioManager;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import com.sergio.multidownload.R;
import com.sergio.multidownload.ui.player.PlayerFeedback;
import com.sergio.multidownload.ui.player.PlayerLevels;

/** Gestos do leitor da aba Video: toque (controlos), toques
 *  seguidos nos lados (±10 s de cada vez), manter premido (2x),
 *  deslizar (brilho, volume ate 200%, posicao) e dois dedos
 *  (zoom). */
final class VideoTouch implements View.OnTouchListener {

    interface Host {
        boolean locked();
        void onTap();
        void onLockedTouch();
        void togglePlay();
        void skip(int deltaMs);
        long position();
        long duration();
        /** A arrastar: mostra o sitio, sem ir para la. */
        void onScrub(long positionMs);
        /** Largou; -1 se o gesto foi interrompido. */
        void onScrubEnd(long positionMs);
        void setHurry(boolean on);
        void zoomBy(float scale, float dx, float dy);
        float boost();
        void setBoost(float value);
    }

    private static final int NONE = 0;
    private static final int BRIGHTNESS = 1;
    private static final int VOLUME = 2;
    private static final int SEEK = 3;
    private static final int ZOOM = 4;
    private static final int IGNORED = 5;
    private static final int SKIP_MS = 10_000;
    private static final long SKIP_CHAIN_MS = 700;
    /** Largura inteira do ecra: ate 2 minutos. */
    private static final long SWIPE_MS = 120_000;

    private final Activity activity;
    private final View area;
    private final Host host;
    private final PlayerLevels levels;
    private final PlayerFeedback feedback;
    private final GestureDetector taps;
    private final ScaleGestureDetector pinch;
    private final float density;
    private int mode;
    private float downX;
    private float downY;
    private float startBrightness;
    private float startVolume;
    private long startPosition;
    private long target;
    private boolean hurrying;
    private long lastSkip;
    private int skipped;
    private float focusX;
    private float focusY;

    VideoTouch(Activity activity, View area, PlayerLevels levels,
               PlayerFeedback feedback, Host host) {
        this.activity = activity;
        this.area = area;
        this.levels = levels;
        this.feedback = feedback;
        this.host = host;
        density = activity.getResources().getDisplayMetrics().density;
        taps = new GestureDetector(activity,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onSingleTapUp(MotionEvent e) {
                        // Depois do duplo toque, cada toque conta.
                        if (chaining()) skipAt(e.getX());
                        return true;
                    }
                    @Override
                    public boolean onSingleTapConfirmed(MotionEvent e) {
                        if (!chaining()) host.onTap();
                        return true;
                    }
                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        if (host.locked()) {
                            host.onLockedTouch();
                        } else {
                            skipAt(e.getX());
                        }
                        return true;
                    }
                    @Override
                    public void onLongPress(MotionEvent e) {
                        if (host.locked() || mode != NONE) return;
                        hurrying = true;
                        host.setHurry(true);
                        feedback.show(R.drawable.ic_player_speed,
                                activity.getString(
                                        R.string.video_hurry));
                    }
                });
        pinch = new ScaleGestureDetector(activity,
                new ScaleGestureDetector
                        .SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScaleBegin(
                            ScaleGestureDetector detector) {
                        focusX = detector.getFocusX();
                        focusY = detector.getFocusY();
                        return mode == ZOOM;
                    }
                    @Override
                    public boolean onScale(
                            ScaleGestureDetector detector) {
                        host.zoomBy(detector.getScaleFactor(),
                                detector.getFocusX() - focusX,
                                detector.getFocusY() - focusY);
                        focusX = detector.getFocusX();
                        focusY = detector.getFocusY();
                        return true;
                    }
                });
        area.setOnTouchListener(this);
    }

    private boolean chaining() {
        return SystemClock.elapsedRealtime() - lastSkip < SKIP_CHAIN_MS;
    }

    private void skipAt(float x) {
        int side = x < area.getWidth() * 0.4f ? -1
                : x > area.getWidth() * 0.6f ? 1 : 0;
        if (side == 0) {
            host.togglePlay();
            return;
        }
        skipped = chaining() && Integer.signum(skipped) == side
                ? skipped + side * 10 : side * 10;
        lastSkip = SystemClock.elapsedRealtime();
        host.skip(side * SKIP_MS);
        feedback.show(side < 0 ? R.drawable.ic_player_rewind10
                        : R.drawable.ic_player_forward10,
                activity.getString(side < 0
                                ? R.string.video_skip_back
                                : R.string.video_skip_forward,
                        Math.abs(skipped)), true);
    }

    @Override
    public boolean onTouch(View view, MotionEvent event) {
        if (!host.locked()) pinch.onTouchEvent(event);
        taps.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                start(event);
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (!host.locked() && (mode == NONE || mode == IGNORED)) {
                    mode = ZOOM;
                }
                break;
            case MotionEvent.ACTION_MOVE:
                if (!host.locked() && !hurrying) move(event);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                finish(event.getActionMasked()
                        == MotionEvent.ACTION_UP);
                break;
            default:
                break;
        }
        return true;
    }

    private void start(MotionEvent event) {
        downX = event.getX();
        downY = event.getY();
        // As bordas de cima e de baixo sao dos gestos do Android.
        mode = downY < 24 * density
                || downY > area.getHeight() - 24 * density
                ? IGNORED : NONE;
        startBrightness = levels.currentBrightness();
        startVolume = (float) levels.currentVolume() / maxVolume()
                + host.boost();
        startPosition = host.position();
        target = startPosition;
    }

    private void move(MotionEvent event) {
        float dx = event.getX() - downX;
        float dy = event.getY() - downY;
        if (mode == NONE && Math.max(Math.abs(dx), Math.abs(dy))
                > 24 * density) {
            mode = Math.abs(dx) > Math.abs(dy) ? SEEK
                    : downX < area.getWidth() / 2f
                            ? BRIGHTNESS : VOLUME;
        }
        float rise = -dy / (area.getHeight() * 0.7f);
        if (mode == BRIGHTNESS) {
            float value = Math.max(0.01f,
                    Math.min(1f, startBrightness + rise));
            levels.rememberBrightness(value);
            feedback.show(R.drawable.ic_player_brightness,
                    activity.getString(R.string.vault_player_brightness,
                            Math.round(value * 100)), true);
        } else if (mode == VOLUME) {
            setVolume(Math.max(0f, Math.min(2f, startVolume + rise)));
        } else if (mode == SEEK && host.duration() > 0) {
            target = swipeTarget(startPosition, dx / area.getWidth(),
                    host.duration());
            host.onScrub(target);
        }
    }

    private void setVolume(float value) {
        int max = maxVolume();
        int level = Math.round(Math.min(1f, value) * max);
        levels.audioManager().setStreamVolume(
                AudioManager.STREAM_MUSIC, level, 0);
        levels.noteVolumeApplied(level);
        host.setBoost(Math.max(0f, value - 1f));
        feedback.show(R.drawable.ic_player_volume,
                activity.getString(R.string.vault_player_volume,
                        Math.round(value * 100)), true);
    }

    private int maxVolume() {
        return Math.max(1, levels.audioManager().getStreamMaxVolume(
                AudioManager.STREAM_MUSIC));
    }

    private void finish(boolean lifted) {
        if (mode == SEEK) host.onScrubEnd(lifted ? target : -1);
        if (hurrying) host.setHurry(false);
        hurrying = false;
        mode = NONE;
    }

    /** Num video curto, a largura do ecra e o video inteiro; num
     *  longo, 2 minutos, para se conseguir acertar. */
    static long swipeTarget(long from, float widths, long duration) {
        long moved = Math.round((double) widths
                * Math.min(duration, SWIPE_MS));
        return Math.max(0, Math.min(duration, from + moved));
    }
}
