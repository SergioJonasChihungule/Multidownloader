package com.sergio.multidownload.ui.player;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.os.Handler;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.ImageButton;

import com.sergio.multidownload.R;

/** Controlos do leitor do Cofre: mostrar/esconder com fade,
 *  auto-esconder, bloquear e ecra inteiro. Extraido de
 *  VaultPlayerController sem mudar comportamento. */
public final class PlayerControls {

    public interface Host {
        boolean decryptLoading();
        /** Janela flutuante: pequena demais para controlos,
         *  o Android mostra os dele. */
        boolean floating();
        boolean imageMode();
        boolean isVisible();
        boolean seeking();
        int index();
        int count();
        void showFeedback(int iconRes, String text);
    }

    private final Activity activity;
    private final Handler handler;
    private final Host host;
    private View topBar;
    private View centerBar;
    private View bottomBar;
    private View feedback;
    private View loadingView;
    private ImageButton imagePrev;
    private ImageButton imageNext;
    private ImageButton fullscreenButton;
    private ImageButton unlockButton;
    private boolean controlsVisible = true;
    private boolean locked;

    public PlayerControls(Activity activity, Handler handler,
                          Host host) {
        this.activity = activity;
        this.handler = handler;
        this.host = host;
        this.hideRunnable = () -> {
            if (locked || host.seeking()
                    || host.decryptLoading()) return;
            setVisible(false);
        };
    }

    public void bind(View topBar, View centerBar, View bottomBar,
                     View feedback, View loadingView,
                     ImageButton imagePrev, ImageButton imageNext,
                     ImageButton fullscreenButton,
                     ImageButton unlockButton) {
        this.topBar = topBar;
        this.centerBar = centerBar;
        this.bottomBar = bottomBar;
        this.feedback = feedback;
        this.loadingView = loadingView;
        this.imagePrev = imagePrev;
        this.imageNext = imageNext;
        this.fullscreenButton = fullscreenButton;
        this.unlockButton = unlockButton;
    }

    public boolean isControlsVisible() { return controlsVisible; }

    public boolean isLocked() { return locked; }

    /** Fechar o leitor: desbloqueia e esconde o cadeado. */
    public void resetForHide() {
        locked = false;
        if (unlockButton != null) {
            unlockButton.setVisibility(View.GONE);
        }
    }

    public void cancelHide() {
        handler.removeCallbacks(hideRunnable);
    }

    private final Runnable hideRunnable;

    public void scheduleHide() {
        handler.removeCallbacks(hideRunnable);
        if (!locked && !host.decryptLoading() && host.isVisible()) {
            handler.postDelayed(hideRunnable, 3000);
        }
    }

    /** A processar/desencriptar: nenhum botao na tela, so o
     *  spinner. Corte imediato, sem fade. */
    public void hideForProcessing() {
        controlsVisible = false;
        handler.removeCallbacks(hideRunnable);
        handler.removeCallbacks(dimUnlockRunnable);
        for (View bar : new View[] {topBar, bottomBar, centerBar,
                feedback, unlockButton, imagePrev, imageNext}) {
            if (bar == null) continue;
            bar.animate().cancel();
            bar.setAlpha(0f);
            bar.setVisibility(View.GONE);
        }
        if (loadingView != null) loadingView.bringToFront();
    }

    public void setVisible(boolean visible) {
        if (host.decryptLoading() || host.floating()) {
            hideForProcessing();
            return;
        }
        controlsVisible = visible;
        View[] bars = {topBar, bottomBar};
        for (View bar : bars) {
            bar.animate().cancel();
            if (visible && !locked) {
                bar.setVisibility(View.VISIBLE);
                bar.animate().alpha(1f).setDuration(180).start();
            } else {
                bar.animate().alpha(0f).setDuration(220)
                        .withEndAction(() -> {
                            if (!controlsVisible || locked) {
                                bar.setVisibility(View.GONE);
                            }
                        }).start();
            }
        }
        if (!host.imageMode()) {
            centerBar.animate().cancel();
            if (visible && !locked) {
                centerBar.setVisibility(View.VISIBLE);
                centerBar.animate().alpha(1f)
                        .setDuration(180).start();
            } else {
                centerBar.animate().alpha(0f).setDuration(220)
                        .withEndAction(() -> {
                            if (!controlsVisible || locked) {
                                centerBar.setVisibility(View.GONE);
                            }
                        }).start();
            }
        }
        if (host.imageMode()) {
            int arrowVis = visible && !locked
                    ? View.VISIBLE : View.GONE;
            imagePrev.setAlpha(1f);
            imageNext.setAlpha(1f);
            imagePrev.setVisibility(arrowVis == View.VISIBLE
                    && host.index() > 0 ? View.VISIBLE : View.GONE);
            imageNext.setVisibility(arrowVis == View.VISIBLE
                    && host.index() < host.count() - 1 ? View.VISIBLE : View.GONE);
        }
        if (visible && locked) {
            // Avanco automatico/erro/fim com controlos
            // bloqueados: o cadeado tem de reaparecer (o
            // hideForProcessing escondeu-o).
            showUnlockButton();
        }
        if (visible && !locked) scheduleHide();
    }

    public void toggle() {
        if (host.decryptLoading()) return;
        if (locked) {
            showUnlockButton();
            return;
        }
        setVisible(!controlsVisible);
        if (controlsVisible) scheduleHide();
        else handler.removeCallbacks(hideRunnable);
    }

    public void setLocked(boolean lock) {
        locked = lock;
        handler.removeCallbacks(hideRunnable);
        if (lock) {
            setVisible(false);
            showUnlockButton();
            host.showFeedback(R.drawable.ic_player_lock,
                    activity.getString(
                            R.string.vault_player_controls_locked));
        } else {
            unlockButton.setVisibility(View.GONE);
            setVisible(true);
            scheduleHide();
            host.showFeedback(R.drawable.ic_player_unlock,
                    activity.getString(
                            R.string.vault_player_controls_unlocked));
        }
    }

    public void showUnlockButton() {
        if (host.floating()) return;
        unlockButton.setVisibility(View.VISIBLE);
        unlockButton.animate().cancel();
        unlockButton.setAlpha(1f);
        unlockButton.bringToFront();
        handler.removeCallbacks(dimUnlockRunnable);
        handler.postDelayed(dimUnlockRunnable, 2000);
    }

    public boolean isLandscape() {
        return activity.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
    }

    public void toggleFullscreen() {
        if (isLandscape()) {
            activity.setRequestedOrientation(
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
            showSystemBars();
        } else {
            activity.setRequestedOrientation(
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            hideSystemBars();
        }
        scheduleHide();
    }

    public void updateFullscreenIcon() {
        if (fullscreenButton == null) return;
        fullscreenButton.setImageResource(isLandscape()
                ? R.drawable.ic_player_fullscreen_exit
                : R.drawable.ic_player_fullscreen);
        if (host.isVisible() && !host.imageMode()) {
            if (isLandscape()) hideSystemBars();
            else showSystemBars();
        }
    }

    public void hideSystemBars() {
        WindowInsetsController controller =
                activity.getWindow().getInsetsController();
        if (controller != null) {
            controller.setSystemBarsBehavior(WindowInsetsController
                    .BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsets.Type.systemBars());
        }
    }

    public void showSystemBars() {
        WindowInsetsController controller =
                activity.getWindow().getInsetsController();
        if (controller != null) {
            controller.show(WindowInsets.Type.systemBars());
        }
    }

    private final Runnable dimUnlockRunnable = () -> {
        if (locked) {
            unlockButton.animate().alpha(0.35f)
                    .setDuration(300).start();
        }
    };
}
