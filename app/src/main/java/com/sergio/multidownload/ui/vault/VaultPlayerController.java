package com.sergio.multidownload.ui.vault;

import com.sergio.multidownload.ui.ThumbLoader;

import com.sergio.multidownload.ui.MainActivity;

import android.content.pm.ActivityInfo;
import android.os.Handler;
import android.os.Looper;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.ui.player.FloatingPlayer;
import com.sergio.multidownload.ui.player.ImageViewer;
import com.sergio.multidownload.ui.player.PlayerControls;
import com.sergio.multidownload.ui.player.PlayerFeedback;
import com.sergio.multidownload.ui.player.PlayerLevels;
import com.sergio.multidownload.ui.player.VideoEngine;
import com.sergio.multidownload.ui.player.VideoGestures;

import java.io.File;

/**
 * Leitor interno avancado do Cofre, estilo Samsung: video com
 * MediaPlayer+SurfaceView (play/pause, seek com tempos,
 * velocidade 0,5-2x, ecra inteiro/rotacao, brilho/volume por
 * gestos, duplo toque +-10s (sem botoes), bloquear controlos,
 * titulo, auto-esconder, repetir, anterior/seguinte) e imagens
 * com zoom/pinch, deslizar entre imagens com crossfade suave
 * (sem partilha).
 *
 * Orquestra ui.player: VideoEngine (motor), ImageViewer
 * (imagens), PlayerControls (controlos/ecra inteiro),
 * VideoGestures (gestos), PlayerLevels (brilho/volume
 * lembrados entre videos/imagens sem sair do Cofre,
 * esquecidos em onVaultClosedOrLocked) e PlayerFeedback.
 *
 * Nao conhece PIN nem encriptacao: o VaultController
 * desencripta para a cache interna e entrega o ficheiro aqui;
 * ao fechar/navegar e ele que apaga o temporario. FLAG_SECURE
 * fica posto enquanto o Cofre esta aberto.
 *
 * O mesmo leitor serve os Recentes (showRecent): sem PIN,
 * sem FLAG_SECURE (captura permitida, como no resto da app
 * fora do Cofre) e sem desencriptar -- o ficheiro guardado
 * toca por URI; audio mostra a capa com os controlos de
 * video. Fechar/navegar nesse modo vai para os callbacks
 * dos Recentes (VaultController despacha pelo modo).
 */
public final class VaultPlayerController {

    interface Host {
        /** Voltar a lista do Cofre (sem trancar). */
        void onPlayerClose();

        /** Anterior (-1) / seguinte (+1) na lista do Cofre. */
        void onPlayerNavigate(int delta);

        /** Erro de reproducao nos Recentes: true se saltou
         *  para o seguinte tocavel. No Cofre nunca e
         *  chamado (recentMode falso no motor). */
        boolean onPlayerError();
    }

    private final MainActivity activity;
    private final Host host;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final PlayerLevels levels;
    private final PlayerFeedback feedback;
    private final PlayerControls controls;
    private final VideoEngine engine;
    private final ImageViewer viewer;
    private final VideoGestures gestures;
    private final FloatingPlayer floating;

    private View panel;
    private SurfaceView surface;
    private ImageView imageView;
    private View gesturesView;
    private View centerBar;
    private View seekRow;
    private View actionsRow;
    private View loadingView;
    private TextView loadingText;
    private TextView titleText;
    private TextView counterText;
    private TextView speedText;
    private ImageButton imagePrev;
    private ImageButton imageNext;
    private ImageButton prevButton;
    private ImageButton nextButton;
    private View floatingButton;

    private boolean imageMode;
    // Recentes: sem PIN/FLAG_SECURE; audio com capa.
    private boolean recentMode;
    private boolean audioMode;
    private boolean decryptLoading;
    private int index;
    private int count = 1;

    public VaultPlayerController(MainActivity activity, Host host) {
        this.activity = activity;
        this.host = host;
        levels = new PlayerLevels(activity);
        feedback = new PlayerFeedback(activity, handler);
        controls = new PlayerControls(activity, handler,
                new PlayerControls.Host() {
                    @Override public boolean decryptLoading() {
                        return decryptLoading;
                    }
                    @Override public boolean floating() {
                        return floating.isFloating();
                    }
                    @Override public boolean imageMode() {
                        return imageMode;
                    }
                    @Override public boolean isVisible() {
                        return VaultPlayerController.this.isVisible();
                    }
                    @Override public boolean seeking() {
                        return engine.isSeeking();
                    }
                    @Override public int index() { return index; }
                    @Override public int count() { return count; }
                    @Override public void showFeedback(
                            int iconRes, String text) {
                        feedback.show(iconRes, text);
                    }
                });
        engine = new VideoEngine(activity, handler,
                new VideoEngine.Host() {
                    @Override public void onNavigate(int delta) {
                        host.onPlayerNavigate(delta);
                    }
                    @Override public void setDecryptLoading(
                            boolean loading) {
                        decryptLoading = loading;
                    }
                    @Override public void setControlsVisible(
                            boolean visible) {
                        controls.setVisible(visible);
                    }
                    @Override public void scheduleHide() {
                        controls.scheduleHide();
                    }
                    @Override public void cancelHide() {
                        controls.cancelHide();
                    }
                    @Override public void hideControlsForProcessing() {
                        controls.hideForProcessing();
                    }
                    @Override public void showFeedback(
                            int iconRes, String text) {
                        feedback.show(iconRes, text);
                    }
                    @Override public void showFeedback(
                            int iconRes, String text, boolean small) {
                        feedback.show(iconRes, text, small);
                    }
                    @Override public void toastFailed() {
                        activity.toast(activity.getString(
                                recentMode
                                        ? R.string.recents_play_failed
                                        : R.string.vault_play_failed));
                    }
                    @Override public boolean onPlaybackError() {
                        // So Recentes salta de item; no Cofre
                        // o erro mostra-se como antes.
                        return recentMode && host.onPlayerError();
                    }
                    @Override public void onPlayStateChanged() {
                        floating.update();
                    }
                    @Override public boolean isVisible() {
                        return VaultPlayerController.this.isVisible();
                    }
                    @Override public boolean imageMode() {
                        return imageMode;
                    }
                    @Override public int index() { return index; }
                    @Override public int count() { return count; }
                });
        viewer = new ImageViewer(activity, handler,
                new ImageViewer.Host() {
                    @Override public void openPanel(String title,
                            int index, int count, boolean image) {
                        VaultPlayerController.this.openPanel(
                                title, index, count, image);
                    }
                    @Override public void setDecryptLoading(
                            boolean loading) {
                        decryptLoading = loading;
                    }
                    @Override public boolean decryptLoading() {
                        return decryptLoading;
                    }
                    @Override public void releasePlayer() {
                        engine.release();
                    }
                    @Override public void prepareImageSurface() {
                        surface.setVisibility(View.GONE);
                        gesturesView.setVisibility(View.GONE);
                    }
                    @Override public boolean isVisible() {
                        return VaultPlayerController.this.isVisible();
                    }
                    @Override public boolean imageMode() {
                        return imageMode;
                    }
                    @Override public boolean locked() {
                        return controls.isLocked();
                    }
                    @Override public boolean controlsVisible() {
                        return controls.isControlsVisible();
                    }
                    @Override public void setControlsVisible(
                            boolean visible) {
                        controls.setVisible(visible);
                    }
                    @Override public void toggleControls() {
                        controls.toggle();
                    }
                    @Override public void showUnlockButton() {
                        controls.showUnlockButton();
                    }
                    @Override public void scheduleHide() {
                        controls.scheduleHide();
                    }
                    @Override public void onNavigate(int delta) {
                        host.onPlayerNavigate(delta);
                    }
                    @Override public int index() { return index; }
                    @Override public int count() { return count; }
                    @Override public void toastFailed() {
                        activity.toast(activity.getString(
                                recentMode
                                        ? R.string.recents_play_failed
                                        : R.string.vault_play_failed));
                    }
                });
        gestures = new VideoGestures(activity,
                new VideoGestures.Host() {
                    @Override public boolean locked() {
                        return controls.isLocked();
                    }
                    @Override public boolean decryptLoading() {
                        return decryptLoading;
                    }
                    @Override public boolean imageMode() {
                        return imageMode;
                    }
                    @Override public void toggleControls() {
                        controls.toggle();
                    }
                    @Override public void showUnlockButton() {
                        controls.showUnlockButton();
                    }
                    @Override public void seekBy(int deltaMs) {
                        engine.seekBy(deltaMs);
                    }
                    @Override public void togglePlay() {
                        engine.togglePlay();
                    }
                    @Override public boolean hasPlayer() {
                        return engine.hasPlayer();
                    }
                    @Override public boolean isPrepared() {
                        return engine.isPrepared();
                    }
                    @Override public void applyLongPressSpeed() {
                        engine.applyLongPressSpeed();
                    }
                    @Override public void applySpeed() {
                        engine.applySpeed();
                    }
                    @Override public int safePosition() {
                        return engine.safePosition();
                    }
                    @Override public int safeDuration() {
                        return engine.safeDuration();
                    }
                    @Override public void seekTo(int target) {
                        engine.seekTo(target);
                    }
                    @Override public void updateTimes() {
                        engine.updateTimes();
                    }
                    @Override public void scheduleHide() {
                        controls.scheduleHide();
                    }
                }, levels, feedback);
        floating = new FloatingPlayer(activity,
                new FloatingPlayer.Host() {
                    @Override public boolean canFloat() {
                        return isRecentMode() && !audioMode;
                    }
                    @Override public boolean isPlaying() {
                        return engine.isPlayingNow();
                    }
                    @Override public void togglePlay() {
                        engine.togglePlay();
                    }
                    @Override public float aspect() {
                        return engine.aspect();
                    }
                    @Override public View surface() {
                        return surface;
                    }
                    @Override public void onFloatingChanged(
                            boolean now) {
                        if (!isRecentMode()) return;
                        if (now) feedback.hide();
                        controls.setVisible(!now);
                    }
                });
    }

    private void enterFloating() {
        // Escondidos ja: apareciam no video a encolher.
        controls.hideForProcessing();
        if (!floating.enter()) {
            controls.setVisible(true);
            activity.toast(activity.getString(
                    R.string.player_floating_failed));
        }
    }

    public void onFloatingModeChanged(boolean now) {
        floating.onModeChanged(now);
    }

    /** A sair da app com o video a passar para a janela
     *  flutuante: nao pausar. Se afinal nao abrir, o onStop da
     *  Activity pausa. */
    public boolean floatsOnLeave() { return floating.floatsOnLeave(); }

    public void releaseFloating() { floating.release(); }

    // ------------------------------------------------------------ bind

    public void bind() {
        panel = activity.findViewById(R.id.vault_player_panel);
        surface = activity.findViewById(R.id.vault_player_surface);
        imageView = activity.findViewById(R.id.vault_player_image);
        ImageView imageBehind = activity.findViewById(
                R.id.vault_player_image_behind);
        gesturesView = activity.findViewById(
                R.id.vault_player_gestures);
        View topBar = activity.findViewById(R.id.vault_player_top);
        centerBar = activity.findViewById(R.id.vault_player_center);
        View bottomBar = activity.findViewById(
                R.id.vault_player_bottom);
        seekRow = activity.findViewById(R.id.vault_player_seek_row);
        actionsRow = activity.findViewById(
                R.id.vault_player_actions);
        loadingView = activity.findViewById(
                R.id.vault_player_loading);
        loadingText = activity.findViewById(
                R.id.vault_player_loading_text);
        View feedbackView = activity.findViewById(
                R.id.vault_player_feedback);
        ImageView feedbackIcon = activity.findViewById(
                R.id.vault_player_feedback_icon);
        TextView feedbackText = activity.findViewById(
                R.id.vault_player_feedback_text);
        titleText = activity.findViewById(R.id.vault_player_title);
        counterText = activity.findViewById(
                R.id.vault_player_counter);
        speedText = activity.findViewById(R.id.vault_player_speed);
        TextView timeCurrent = activity.findViewById(
                R.id.vault_player_time_current);
        TextView timeTotal = activity.findViewById(
                R.id.vault_player_time_total);
        TextView repeatLabel = activity.findViewById(
                R.id.vault_player_repeat_label);
        SeekBar seekBar = activity.findViewById(
                R.id.vault_player_seek);
        ImageButton playPause = activity.findViewById(
                R.id.vault_player_play_pause);
        prevButton = activity.findViewById(R.id.vault_player_prev);
        nextButton = activity.findViewById(R.id.vault_player_next);
        imagePrev = activity.findViewById(
                R.id.vault_player_image_prev);
        imageNext = activity.findViewById(
                R.id.vault_player_image_next);
        ImageButton repeatButton = activity.findViewById(
                R.id.vault_player_repeat);
        ImageButton fullscreenButton = activity.findViewById(
                R.id.vault_player_fullscreen);
        ImageButton lockButton = activity.findViewById(
                R.id.vault_player_lock);
        ImageButton unlockButton = activity.findViewById(
                R.id.vault_player_unlock);

        feedback.bind(feedbackView, feedbackIcon, feedbackText);
        controls.bind(topBar, centerBar, bottomBar, feedbackView,
                loadingView, imagePrev, imageNext,
                fullscreenButton, unlockButton);
        engine.bind(panel, surface,
                activity.findViewById(R.id.vault_player_curtain),
                loadingView, speedText,
                timeCurrent, timeTotal, repeatLabel, seekBar,
                playPause, repeatButton, bottomBar,
                activity.findViewById(R.id.vault_player_subtitle),
                activity.findViewById(R.id.vault_player_subtitles));
        viewer.bind(panel, imageView, imageBehind, loadingView,
                imagePrev, imageNext);

        activity.findViewById(R.id.vault_player_back)
                .setOnClickListener(v -> host.onPlayerClose());
        playPause.setOnClickListener(v -> engine.togglePlay());
        prevButton.setOnClickListener(v -> engine.previous());
        nextButton.setOnClickListener(v -> engine.next());
        imagePrev.setOnClickListener(v -> host.onPlayerNavigate(-1));
        imageNext.setOnClickListener(v -> host.onPlayerNavigate(1));
        // Sem botoes -10s/+10s: so duplo toque (VideoGestures).
        playPause.setImageTintList(
                android.content.res.ColorStateList.valueOf(
                        0xFFFFFFFF));
        speedText.setOnClickListener(v -> engine.cycleSpeed());
        repeatButton.setOnClickListener(v -> engine.cycleRepeat());
        fullscreenButton.setOnClickListener(
                v -> controls.toggleFullscreen());
        lockButton.setOnClickListener(v -> controls.setLocked(true));
        unlockButton.setOnClickListener(
                v -> controls.setLocked(false));
        floatingButton = activity.findViewById(
                R.id.vault_player_floating);
        floatingButton.setOnClickListener(v -> enterFloating());

        panel.addOnLayoutChangeListener(
                (v, l, t, r, b, ol, ot, or, ob) -> {
                    if (r - l != or - ol || b - t != ob - ot) {
                        engine.resizeSurface();
                        if (imageMode) viewer.fitImage();
                        controls.updateFullscreenIcon();
                        // Ja com o video na posicao nova.
                        panel.post(floating::update);
                    }
                });

        gestures.bind(gesturesView, timeCurrent, seekBar);
        viewer.bindGestures();
        engine.updateSpeedLabel();
        engine.updateRepeatLabel();
    }

    public boolean isVisible() {
        return panel != null
                && panel.getVisibility() == View.VISIBLE;
    }

    /** Leitor aberto pelos Recentes (sem PIN/FLAG_SECURE):
     *  trancar/sair do Cofre nao o pode fechar nem esquecer
     *  os niveis a meio da reproducao. */
    public boolean isRecentMode() {
        return recentMode && isVisible();
    }

    // ------------------------------------------------------------ abrir

    /** Ecra de desencriptacao (spinner + titulo) por cima.
     *  Entre imagens nao ha spinner nem preto: a imagem atual
     *  fica visivel (com controlos como estavam) ate a seguinte
     *  estar desencriptada e descodificada, e depois entra em
     *  crossfade por cima dela (showImage/applyImage). */
    public void showLoading(String title, int index, int count,
                     boolean image) {
        if (recentMode) engine.resetSpeedRepeat();
        recentMode = false;
        audioMode = false;
        imageView.setScaleType(
                android.widget.ImageView.ScaleType.MATRIX);
        boolean keepImage = image && imageMode && isVisible()
                && viewer.hasImage();
        viewer.invalidateLoad(); // descodificacao pendente ja nao vale
        openPanel(title, index, count, image);
        if (keepImage) {
            decryptLoading = false;
            engine.release();
            surface.setVisibility(View.GONE);
            gesturesView.setVisibility(View.GONE);
            imageView.setVisibility(View.VISIBLE);
            loadingView.setVisibility(View.GONE);
            // openPanel pos as setas pelos limites; respeitar
            // controlos escondidos/bloqueados como estavam.
            boolean arrows = controls.isControlsVisible()
                    && !controls.isLocked();
            imagePrev.setVisibility(arrows && index > 0
                    ? View.VISIBLE : View.GONE);
            imageNext.setVisibility(arrows
                    && index < this.count - 1
                    ? View.VISIBLE : View.GONE);
            return;
        }
        decryptLoading = true;
        engine.release();
        viewer.clear();
        surface.setVisibility(image ? View.GONE : View.VISIBLE);
        gesturesView.setVisibility(image ? View.GONE : View.VISIBLE);
        imageView.setVisibility(image ? View.VISIBLE : View.GONE);
        loadingText.setText(R.string.vault_decrypting);
        loadingView.setVisibility(View.VISIBLE);
        controls.hideForProcessing();
    }

    public void showVideo(File file, String title, int index, int count) {
        if (recentMode) engine.resetSpeedRepeat();
        recentMode = false;
        audioMode = false;
        imageView.setScaleType(
                android.widget.ImageView.ScaleType.MATRIX);
        viewer.invalidateLoad();
        openPanel(title, index, count, false);
        decryptLoading = true;
        viewer.clear();
        imageView.setVisibility(View.GONE);
        surface.setVisibility(View.VISIBLE);
        gesturesView.setVisibility(View.VISIBLE);
        loadingText.setText(R.string.vault_decrypting);
        loadingView.setVisibility(View.VISIBLE);
        controls.hideForProcessing();
        engine.readMeta(file);
        engine.start(file);
    }

    public void showImage(File file, String title, int index, int count) {
        if (recentMode) engine.resetSpeedRepeat();
        recentMode = false;
        audioMode = false;
        imageView.setScaleType(
                android.widget.ImageView.ScaleType.MATRIX);
        viewer.show(file, title, index, count);
    }

    /**
     * Recentes: reproduz o ficheiro guardado no leitor
     * interno, sem PIN nem FLAG_SECURE. Video como no Cofre;
     * audio com a capa por baixo dos controlos (sem faixa de
     * video, a surface fica escondida). Voltar vai a lista
     * dos Recentes; anterior/seguinte navegam a playlist dos
     * concluidos (ui.recents.RecentsPlayer).
     */
    public void showRecent(android.net.Uri uri, String title,
                    int index, int count, boolean audio,
                    String coverPath) {
        if (!recentMode) engine.resetSpeedRepeat();
        recentMode = true;
        audioMode = audio;
        viewer.invalidateLoad();
        openPanel(title, index, count, false, false);
        decryptLoading = true;
        viewer.clear();
        // Capa assincrona do item anterior nao cai neste.
        imageView.setTag(null);
        if (audio) {
            surface.setVisibility(View.GONE);
            imageView.setScaleType(android.widget.ImageView
                    .ScaleType.FIT_CENTER);
            imageView.setImageBitmap(null);
            imageView.setVisibility(View.VISIBLE);
            if (coverPath != null && !coverPath.isEmpty()
                    && new File(coverPath).isFile()) {
                ThumbLoader.loadFileCover(imageView, coverPath);
            }
        } else {
            imageView.setScaleType(android.widget.ImageView
                    .ScaleType.MATRIX);
            imageView.setVisibility(View.GONE);
            surface.setVisibility(View.VISIBLE);
        }
        gesturesView.setVisibility(View.VISIBLE);
        loadingText.setText(R.string.recents_player_opening);
        loadingView.setVisibility(View.VISIBLE);
        controls.hideForProcessing();
        engine.readMeta(uri);
        engine.start(uri);
    }

    private void openPanel(String title, int index, int count,
                           boolean image) {
        openPanel(title, index, count, image, true);
    }

    private void openPanel(String title, int index, int count,
                           boolean image, boolean secure) {
        this.index = index;
        this.count = Math.max(1, count);
        if (secure) {
            activity.getWindow().addFlags(
                    WindowManager.LayoutParams.FLAG_SECURE);
        } else {
            // Recentes: captura permitida, como fora do Cofre.
            activity.applyScreenshotPolicy(false);
        }
        if (!isVisible()) {
            // Abertura do leitor: o normal e o que esta fora
            // dele agora; por cima reaplicam-se os valores
            // lembrados desta sessao do Cofre, se houver.
            // O brilho lembrado e so do video: nas imagens
            // fica o brilho normal.
            levels.captureNormal();
            this.imageMode = image;
            levels.applyRemembered(imageMode);
        } else {
            // Navegar entre videos/imagens: sincroniza com o
            // modo anterior ainda posto (nas imagens o brilho
            // esta no normal e nao pode apagar o lembrado do
            // video), depois aplica/repoe conforme o novo.
            levels.syncRemembered(imageMode);
            this.imageMode = image;
            levels.applyRemembered(imageMode);
        }
        panel.setVisibility(View.VISIBLE);
        panel.bringToFront();
        if (activity.bottomNav != null) {
            activity.bottomNav.setVisibility(View.GONE);
        }
        if (activity.fab != null) {
            activity.fab.setVisibility(View.GONE);
        }
        titleText.setText(title == null ? "" : title);
        titleText.setSelected(true);
        counterText.setText(activity.getString(
                R.string.vault_player_counter, index + 1, this.count));
        // Video: controlos completos. Imagem: so topo + setas.
        centerBar.setVisibility(image ? View.GONE : View.VISIBLE);
        seekRow.setVisibility(image ? View.GONE : View.VISIBLE);
        actionsRow.setVisibility(image ? View.GONE : View.VISIBLE);
        speedText.setVisibility(image ? View.GONE : View.VISIBLE);
        imagePrev.setVisibility(image && index > 0
                ? View.VISIBLE : View.GONE);
        imageNext.setVisibility(image && index < this.count - 1
                ? View.VISIBLE : View.GONE);
        prevButton.setAlpha(index > 0 ? 1f : 0.45f);
        nextButton.setAlpha(index < this.count - 1 ? 1f : 0.45f);
        controls.updateFullscreenIcon();
        floatingButton.setVisibility(recentMode && !audioMode
                && floating.isSupported() ? View.VISIBLE : View.GONE);
        floating.update();
    }

    /** Fecha o leitor (volta a lista, sem trancar) e repoe
     *  janela/orientacao e brilho/volume normais. No Cofre os
     *  valores escolhidos ficam lembrados para o proximo
     *  video/imagem sem sair dele; so se esquecem em
     *  {@link #onVaultClosedOrLocked()}. Nos Recentes
     *  esquecem-se ja ao fechar (nao vazam para o Cofre). */
    public void hide() {
        boolean wasRecent = recentMode;
        recentMode = false;
        audioMode = false;
        viewer.invalidateAll();
        handler.removeCallbacksAndMessages(null);
        engine.release();
        engine.resetSpeedRepeat();
        viewer.clear();
        imageView.setTag(null);
        controls.resetForHide();
        decryptLoading = false;
        feedback.hide();
        loadingView.setVisibility(View.GONE);
        panel.setVisibility(View.GONE);
        floating.update();
        activity.getWindow().clearFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (wasRecent) {
            // Sincroniza, repoe os normais e esquece os
            // lembrados desta reproducao dos Recentes.
            levels.onVaultClosedOrLocked(imageMode);
        } else {
            levels.syncRemembered(imageMode);
            levels.restoreNormal();
        }
        activity.setRequestedOrientation(
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        controls.showSystemBars();
        if (activity.bottomNav != null) {
            activity.bottomNav.setVisibility(View.VISIBLE);
            activity.bottomNav.bringToFront();
        }
        if (wasRecent) activity.applyScreenshotPolicy(false);
    }

    /**
     * Sair/trancar o Cofre: esquece o brilho/volume lembrados
     * (a proxima abertura comeca nos valores normais) e repoe
     * ja os normais se o leitor ainda estiver aberto. O
     * VaultController deve chamar isto no lock() -- que cobre
     * hidePanel() e onActivityPause() -- porque, com o leitor
     * fechado na lista, hide() nao e chamado e sem isto os
     * valores sobreviviam ao trancar. Idempotente.
     */
    public void onVaultClosedOrLocked() {
        // Leitor dos Recentes aberto: trancar o Cofre (ex.:
        // onPause) nao mexe nos niveis da reproducao.
        if (isRecentMode()) return;
        levels.onVaultClosedOrLocked(imageMode);
    }

    /** Recentes: navegacao/avanco sem item tocavel nessa
     *  direcao -- mostrar controlos e o icone do estado
     *  real (play se parou; cadeado se bloqueado), sem
     *  ficar preso com controlos escondidos. */
    public void showControlsAfterFailedNavigate() {
        decryptLoading = false;
        loadingView.setVisibility(View.GONE);
        engine.refreshAfterFailedNavigate();
        controls.setVisible(true);
    }

    public void onPause() {
        engine.onPause();
        controls.cancelHide();
    }
}
