package com.sergio.multidownload.ui.video;

import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.Insets;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.music.Track;
import com.sergio.multidownload.ui.MainActivity;
import com.sergio.multidownload.ui.player.FloatingPlayer;
import com.sergio.multidownload.ui.player.PlayerControls;
import com.sergio.multidownload.ui.player.PlayerFeedback;
import com.sergio.multidownload.ui.player.PlayerFormat;
import com.sergio.multidownload.ui.player.PlayerLevels;
import com.sergio.multidownload.ui.player.SubtitlePlace;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.video.SubtitleFiles;
import com.sergio.multidownload.video.Video;
import com.sergio.multidownload.video.VideoStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Leitor da aba Video. Liga o motor (VideoPlayback) a imagem
 *  (VideoFrame), gestos (VideoTouch), menus (PlayerOptions) e
 *  imagem da barra (SeekPreview); mostrar/esconder/bloquear os
 *  controlos e a janela flutuante sao os do leitor dos Recentes. */
final class VideoPlayerController {
    private static final long TICK_MS = 250;
    private static final long SAVE_MS = 5_000;
    private static final int REPEAT_OFF = 0;
    private static final int REPEAT_ALL = 1;
    private static final int REPEAT_ONE = 2;

    private final MainActivity activity;
    private final VideoStore store;
    private final VideoActions actions;
    private final Runnable onClosed;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final PlayerLevels levels;
    private final PlayerFeedback feedback;
    private final PlayerControls controls;
    private final FloatingPlayer floating;

    private VideoPlayback playback;
    private VideoFrame frame;
    private SeekPreview preview;
    private PlayerSheet sheet;
    private PlayerOptions options;
    private View panel;
    private SurfaceView surface;
    private View curtain;
    private View bottomBar;
    private View loading;
    private TextView subtitle;
    private TextView title;
    private TextView counter;
    private TextView timeCurrent;
    private TextView timeTotal;
    private TextView speedChip;
    private TextView loopChip;
    private SeekBar seekBar;
    private ImageButton playPause;
    private ImageButton repeat;
    private View previous;
    private View next;
    private View stepBack;
    private View stepForward;

    private List<Video> videos = new ArrayList<>();
    private int index = -1;
    private int repeatMode = REPEAT_OFF;
    private boolean dragging;
    private boolean fromOutside;
    private int normalBars;
    private boolean barsDark;
    private long lastSave;
    private long timerEnd;
    private boolean timerAtEnd;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            updateTimes();
            placeSubtitle();
            if (SystemClock.elapsedRealtime() - lastSave > SAVE_MS) {
                savePosition();
            }
            handler.postDelayed(this, TICK_MS);
        }
    };
    private final Runnable timerDue = this::onTimerDue;

    VideoPlayerController(MainActivity activity, VideoStore store,
                          VideoActions actions, Runnable onClosed) {
        this.activity = activity;
        this.store = store;
        this.actions = actions;
        this.onClosed = onClosed;
        levels = new PlayerLevels(activity);
        feedback = new PlayerFeedback(activity, handler);
        controls = new PlayerControls(activity, handler,
                new PlayerControls.Host() {
                    @Override public boolean decryptLoading() {
                        return false;
                    }
                    @Override public boolean floating() {
                        return floating.isFloating();
                    }
                    @Override public boolean imageMode() {
                        return false;
                    }
                    @Override public boolean isVisible() {
                        return VideoPlayerController.this.isVisible();
                    }
                    @Override public boolean seeking() {
                        return dragging;
                    }
                    @Override public int index() { return index; }
                    @Override public int count() {
                        return videos.size();
                    }
                    @Override public void showFeedback(int icon,
                            String text) {
                        feedback.show(icon, text);
                    }
                });
        floating = new FloatingPlayer(activity,
                new FloatingPlayer.Host() {
                    @Override public boolean canFloat() {
                        return isVisible() && frame.aspect() > 0;
                    }
                    @Override public boolean isPlaying() {
                        return playback.isPlaying();
                    }
                    @Override public boolean wantsToPlay() {
                        return playback.wantsToPlay();
                    }
                    @Override public void togglePlay() {
                        VideoPlayerController.this.togglePlay();
                    }
                    @Override public float aspect() {
                        return frame.aspect();
                    }
                    @Override public View surface() { return surface; }
                    @Override public void onFloatingChanged(
                            boolean now) {
                        if (!isVisible()) return;
                        if (now) {
                            frame.resetZoom();
                            sheet.close();
                            feedback.hide();
                        }
                        controls.setVisible(!now);
                        applySubtitleSize();
                    }
                });
    }

    void bind() {
        panel = activity.findViewById(R.id.video_player_panel);
        surface = activity.findViewById(R.id.video_player_surface);
        bottomBar = activity.findViewById(R.id.video_player_bottom);
        curtain = activity.findViewById(R.id.video_player_curtain);
        loading = activity.findViewById(R.id.video_player_loading);
        subtitle = activity.findViewById(R.id.video_player_subtitle);
        title = activity.findViewById(R.id.video_player_title);
        counter = activity.findViewById(R.id.video_player_counter);
        timeCurrent = activity.findViewById(R.id.video_player_time);
        timeTotal = activity.findViewById(R.id.video_player_total);
        speedChip = activity.findViewById(R.id.video_player_speed);
        loopChip = activity.findViewById(R.id.video_player_loop);
        seekBar = activity.findViewById(R.id.video_player_seek);
        playPause = activity.findViewById(R.id.video_player_play);
        repeat = activity.findViewById(R.id.video_player_repeat);
        previous = activity.findViewById(R.id.video_player_prev);
        next = activity.findViewById(R.id.video_player_next);
        stepBack = activity.findViewById(R.id.video_player_step_back);
        stepForward = activity.findViewById(
                R.id.video_player_step_forward);
        View feedbackView = activity.findViewById(
                R.id.video_player_feedback);
        feedback.bind(feedbackView,
                activity.findViewById(R.id.video_player_feedback_icon),
                activity.findViewById(R.id.video_player_feedback_text));
        ImageButton unlock = activity.findViewById(
                R.id.video_player_unlock);
        controls.bind(activity.findViewById(R.id.video_player_top),
                activity.findViewById(R.id.video_player_center),
                bottomBar, feedbackView, null, null, null,
                activity.findViewById(R.id.video_player_fullscreen),
                unlock);
        frame = new VideoFrame(panel, surface);
        preview = new SeekPreview(
                activity.findViewById(R.id.video_player_preview),
                activity.findViewById(R.id.video_player_preview_image),
                activity.findViewById(R.id.video_player_preview_time));
        sheet = new PlayerSheet(activity);
        playback = new VideoPlayback(activity, surface, playbackHost());
        options = new PlayerOptions(activity, sheet, playback,
                optionsHost());
        new VideoTouch(activity,
                activity.findViewById(R.id.video_player_gestures),
                levels, feedback, touchHost());
        bindButtons(unlock);
        bindSeekBar();
        panel.setOnApplyWindowInsetsListener((v, insets) -> {
            applyInsets(insets);
            return insets;
        });
        panel.addOnLayoutChangeListener(
                (v, l, t, r, b, ol, ot, or, ob) -> {
                    if (r - l == or - ol && b - t == ob - ot) return;
                    // Mudar tamanhos a meio do layout nao pega.
                    panel.post(() -> {
                        frame.layout();
                        sheet.place();
                        controls.updateFullscreenIcon();
                        floating.update();
                    });
                });
        updateSpeed();
        updateRepeat();
    }

    private void bindButtons(View unlock) {
        activity.findViewById(R.id.video_player_back)
                .setOnClickListener(v -> leave());
        activity.findViewById(R.id.video_player_subtitles)
                .setOnClickListener(v -> openMenu(
                        () -> options.showSubtitles(null)));
        activity.findViewById(R.id.video_player_options)
                .setOnClickListener(v -> openMenu(options::showMain));
        activity.findViewById(R.id.video_player_lock)
                .setOnClickListener(v -> controls.setLocked(true));
        unlock.setOnClickListener(v -> controls.setLocked(false));
        speedChip.setOnClickListener(v -> openMenu(
                () -> options.showSpeed(null)));
        loopChip.setOnClickListener(v -> onLoopChip());
        playPause.setOnClickListener(v -> togglePlay());
        previous.setOnClickListener(v -> {
            if (playback.position() > 3000 || index == 0) {
                playback.seekTo(0);
                controls.scheduleHide();
            } else {
                show(index - 1);
            }
        });
        next.setOnClickListener(v -> {
            if (index < videos.size() - 1) show(index + 1);
        });
        stepBack.setOnClickListener(v -> step(-1));
        stepForward.setOnClickListener(v -> step(1));
        repeat.setOnClickListener(v -> {
            repeatMode = (repeatMode + 1) % 3;
            updateRepeat();
            feedback.show(R.drawable.ic_player_repeat,
                    repeat.getContentDescription().toString());
            controls.scheduleHide();
        });
        activity.findViewById(R.id.video_player_fullscreen)
                .setOnClickListener(v -> controls.toggleFullscreen());
        View floatButton = activity.findViewById(R.id.video_player_floating);
        floatButton.setVisibility(floating.isSupported()
                ? View.VISIBLE : View.GONE);
        floatButton.setOnClickListener(v -> {
            // Escondidos ja: apareciam no video a encolher.
            controls.hideForProcessing();
            if (floating.enter()) return;
            controls.setVisible(true);
            activity.toast(activity.getString(
                    R.string.player_floating_failed));
        });
    }

    private void bindSeekBar() {
        seekBar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(SeekBar bar,
                            int progress, boolean user) {
                        if (user) scrub(positionOf(progress));
                    }
                    @Override public void onStartTrackingTouch(
                            SeekBar bar) {
                        dragging = true;
                        controls.cancelHide();
                    }
                    @Override public void onStopTrackingTouch(
                            SeekBar bar) {
                        endScrub(positionOf(bar.getProgress()));
                    }
                });
    }

    private long positionOf(int progress) {
        return playback.duration() * progress / seekBar.getMax();
    }

    private void applyInsets(WindowInsets insets) {
        Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                | WindowInsets.Type.displayCutout());
        activity.findViewById(R.id.video_player_top).setPadding(
                bars.left + activity.dp(4), bars.top + activity.dp(6),
                bars.right + activity.dp(4), activity.dp(24));
        bottomBar.setPadding(
                bars.left + activity.dp(16), activity.dp(24),
                bars.right + activity.dp(16),
                bars.bottom + activity.dp(8));
        sheet.setInsets(bars.left, bars.top, bars.right, bars.bottom);
    }

    // ------------------------------------------------ abrir/fechar

    boolean isVisible() {
        return panel != null && panel.getVisibility() == View.VISIBLE;
    }

    void open(List<Video> list, int start) {
        // Uma so coisa a tocar: a musica fica em pausa.
        activity.music.pause();
        activity.music.closePlayer();
        fromOutside = false;
        videos = new ArrayList<>(list);
        if (!isVisible()) {
            levels.captureNormal();
            levels.applyRemembered(false);
        }
        darkBars(true);
        panel.setVisibility(View.VISIBLE);
        surface.setVisibility(View.VISIBLE);
        panel.bringToFront();
        show(start);
    }

    private void show(int target) {
        savePosition();
        sheet.close();
        index = target;
        Video video = videos.get(index);
        title.setText(video.title);
        title.setSelected(true);
        counter.setText(activity.getString(
                R.string.vault_player_counter, index + 1,
                videos.size()));
        next.setAlpha(index < videos.size() - 1 ? 1f : 0.45f);
        subtitle.setText("");
        curtain.setVisibility(View.VISIBLE);
        frame.resetZoom();
        preview.setVideo(video.path);
        // Um temporizador de fim de video ja nao vale neste.
        if (timerAtEnd) clearTimer();
        if (!video.exists()) {
            playback.stop();
            activity.toast(activity.getString(
                    R.string.recents_file_missing));
            controls.setVisible(true);
            return;
        }
        store.setLast(video.path);
        long resume = store.position(video.path);
        playback.open(video, resume,
                SubtitleFiles.beside(video.path));
        lastSave = SystemClock.elapsedRealtime();
        if (resume > 0) {
            feedback.show(R.drawable.ic_restore, activity.getString(
                    R.string.video_resumed,
                    PlayerFormat.formatTime((int) resume)), true);
        }
        updateLoop();
        applySubtitleSize();
        controls.setVisible(true);
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    private Video current() {
        return index < 0 || index >= videos.size() ? null
                : videos.get(index);
    }

    void close() {
        if (!isVisible()) return;
        savePosition();
        fromOutside = false;
        index = -1;
        videos = new ArrayList<>();
        clearTimer();
        playback.release();
        handler.removeCallbacksAndMessages(null);
        preview.setVideo(null);
        frame.resetZoom();
        frame.setAspect(0);
        sheet.close();
        feedback.hide();
        controls.resetForHide();
        dragging = false;
        panel.setKeepScreenOn(false);
        surface.setVisibility(View.GONE);
        panel.setVisibility(View.GONE);
        floating.release();
        floating.update();
        levels.syncRemembered(false);
        levels.restoreNormal();
        darkBars(false);
        activity.setRequestedOrientation(
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        controls.showSystemBars();
        onClosed.run();
    }

    /** Saiu da lista de videos: o proximo comeca sem os ajustes
     *  destes. Ate la, passam de um video para o outro. */
    void forgetSettings() {
        levels.onVaultClosedOrLocked(false);
        playback.setSpeed(1f);
        playback.setBoost(0);
        updateSpeed();
        frame.setMode(VideoFrame.FIT);
        repeatMode = REPEAT_OFF;
        updateRepeat();
    }

    void onBack() {
        if (sheet.goBack()) return;
        if (controls.isLocked()) {
            controls.showUnlockButton();
            return;
        }
        leave();
    }

    /** Aberto a partir de outra app: voltar regressa a ela. */
    void openFromOutside(Video video) {
        open(Collections.singletonList(video), 0);
        fromOutside = true;
    }

    private void leave() {
        boolean goBack = fromOutside;
        close();
        if (goBack) activity.moveTaskToBack(true);
    }

    private void savePosition() {
        lastSave = SystemClock.elapsedRealtime();
        Video video = current();
        if (video == null || playback.duration() <= 0
                || !playback.canSeek()) return;
        store.save(video.path, playback.position(),
                playback.duration());
    }

    // -------------------------------------------------- Activity

    /** A passar para a janela flutuante continua a tocar; se afinal
     *  nao abrir, o onStop pausa. */
    void onPause() {
        if (!isVisible()) return;
        savePosition();
        if (!floating.floatsOnLeave()) playback.pause();
    }

    void onStop() {
        if (!isVisible()) return;
        playback.pause();
        savePosition();
    }

    void onFloatingModeChanged(boolean now) {
        floating.onModeChanged(now);
    }

    void release() {
        close();
        preview.release();
    }

    // -------------------------------------------------- comandos

    private void togglePlay() {
        if (playback.isPlaying()) {
            playback.pause();
            controls.setVisible(true);
        } else {
            playback.play();
            controls.scheduleHide();
        }
    }

    private void step(int direction) {
        playback.step(direction);
        updateTimes();
        controls.scheduleHide();
    }

    private void openMenu(Runnable menu) {
        controls.setVisible(false);
        menu.run();
    }

    private void scrub(long position) {
        dragging = true;
        timeCurrent.setText(PlayerFormat.formatTime((int) position));
        preview.show(position);
    }

    /** -1: interrompido, fica onde estava. */
    private void endScrub(long position) {
        dragging = false;
        preview.hide();
        if (position >= 0) playback.seekTo(position);
        updateTimes();
        controls.scheduleHide();
    }

    private void onEnded() {
        Video video = current();
        if (video == null) return;
        store.forget(video.path);
        if (timerAtEnd) {
            onTimerDue();
        } else if (repeatMode == REPEAT_ONE) {
            playback.play();
        } else if (index < videos.size() - 1) {
            show(index + 1);
        } else if (repeatMode == REPEAT_ALL) {
            show(0);
        } else {
            controls.setVisible(true);
        }
    }

    /** 1.o toque marca o fim do trecho; depois, desliga-o. */
    private void onLoopChip() {
        if (playback.loopEnd() > 0) {
            playback.clearLoop();
        } else if (!playback.markLoopEnd()) {
            activity.toast(activity.getString(
                    R.string.video_loop_short));
        }
        updateLoop();
        controls.scheduleHide();
    }

    // -------------------------------------------------- temporizador

    private void onTimerDue() {
        clearTimer();
        playback.pause();
        controls.setVisible(true);
    }

    private void clearTimer() {
        timerEnd = 0;
        timerAtEnd = false;
        handler.removeCallbacks(timerDue);
    }

    private void setTimer(int minutes) {
        clearTimer();
        if (minutes < 0) {
            timerAtEnd = true;
        } else if (minutes > 0) {
            timerEnd = SystemClock.elapsedRealtime()
                    + minutes * 60_000L;
            handler.postDelayed(timerDue, minutes * 60_000L);
        }
    }

    private int timerMinutes() {
        if (timerAtEnd) return -1;
        if (timerEnd == 0) return 0;
        return (int) Math.max(1, Math.ceil((timerEnd
                - SystemClock.elapsedRealtime()) / 60_000.0));
    }

    // -------------------------------------------- imagem e so som

    private void capture() {
        int[] size = playback.size();
        Video video = current();
        if (size == null || video == null) return;
        long at = playback.position();
        Bitmap bitmap = Bitmap.createBitmap(size[0], size[1],
                Bitmap.Config.ARGB_8888);
        try {
            PixelCopy.request(surface, bitmap, result -> {
                if (result != PixelCopy.SUCCESS) {
                    onCaptured(null);
                    return;
                }
                new Thread(() -> {
                    File saved = saveImage(bitmap, video.title + " "
                            + PlayerFormat.formatTime((int) at)
                                    .replace(':', '.') + ".jpg");
                    activity.uiHandler.post(() -> onCaptured(saved));
                }).start();
            }, handler);
        } catch (IllegalArgumentException noSurface) {
            Quiet.note(noSurface);
            onCaptured(null);
        }
    }

    private File saveImage(Bitmap bitmap, String name) {
        try {
            File file = StoragePaths.uniqueFile(StoragePaths.ensure(
                    StoragePaths.capturesDir()), name);
            try (FileOutputStream out = new FileOutputStream(file)) {
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out);
            }
            StoragePaths.scanAsync(activity, file, "image/jpeg");
            return file;
        } catch (IOException full) {
            Quiet.note(full);
            return null;
        }
    }

    private void onCaptured(File file) {
        activity.toast(file == null
                ? activity.getString(R.string.video_capture_failed)
                : activity.getString(R.string.video_captured,
                        StoragePaths.CAPTURES_LABEL));
    }

    /** O reprodutor de musica fica com o som, a partir daqui: esse
     *  continua com o ecra desligado. */
    private void listenOnly() {
        List<Track> tracks = new ArrayList<>();
        for (Video video : videos) {
            tracks.add(new Track(video.path, video.title, "", "",
                    video.durationMs, video.added));
        }
        int at = index;
        long position = playback.position();
        // Fechar repoe o volume, mas o som continua: fica o escolhido.
        int volume = levels.currentVolume();
        close();
        levels.audioManager().setStreamVolume(
                AudioManager.STREAM_MUSIC, volume, 0);
        activity.music.playFrom(tracks, at, position);
    }

    // ------------------------------------------------------ ecra

    private void updateTimes() {
        if (dragging) return;
        long duration = playback.duration();
        long position = playback.position();
        timeCurrent.setText(PlayerFormat.formatTime((int) position));
        timeTotal.setText(PlayerFormat.formatTime((int) duration));
        seekBar.setEnabled(playback.canSeek());
        seekBar.setProgress(duration <= 0 ? 0
                : (int) (position * seekBar.getMax() / duration));
    }

    private void updateState() {
        boolean playing = playback.isPlaying();
        playPause.setImageResource(playing
                ? R.drawable.ic_pause : R.drawable.ic_play);
        playPause.setContentDescription(activity.getString(playing
                ? R.string.menu_pause : R.string.menu_play));
        // Imagem a imagem so faz sentido com o video parado.
        int steps = playing ? View.GONE : View.VISIBLE;
        stepBack.setVisibility(steps);
        stepForward.setVisibility(steps);
        loading.setVisibility(playback.isBuffering()
                ? View.VISIBLE : View.GONE);
        panel.setKeepScreenOn(playing);
        floating.update();
    }

    private void updateRepeat() {
        repeat.setImageResource(repeatMode == REPEAT_ONE
                ? R.drawable.ic_repeat_one
                : R.drawable.ic_player_repeat);
        repeat.setImageTintList(android.content.res.ColorStateList
                .valueOf(repeatMode == REPEAT_OFF ? 0xFFFFFFFF
                        : activity.getColor(R.color.primary)));
        repeat.setContentDescription(activity.getString(
                repeatMode == REPEAT_ALL
                        ? R.string.vault_player_repeat_all
                        : repeatMode == REPEAT_ONE
                                ? R.string.vault_player_repeat_one
                                : R.string.vault_player_repeat_off));
    }

    private void updateSpeed() {
        speedChip.setText(options.speedLabel(playback.speed()));
    }

    private void updateLoop() {
        long start = playback.loopStart();
        long end = playback.loopEnd();
        loopChip.setVisibility(start < 0 ? View.GONE : View.VISIBLE);
        if (start < 0) return;
        String from = PlayerFormat.formatTime((int) start);
        loopChip.setText(end < 0
                ? activity.getString(R.string.video_loop_mark_end, from)
                : from + " – " + PlayerFormat.formatTime((int) end)
                        + "  ✕");
        loopChip.setContentDescription(activity.getString(end < 0
                ? R.string.video_loop_mark_end_desc
                : R.string.video_loop_off));
    }

    private void applySubtitleSize() {
        // Na janela flutuante o tamanho normal nao cabia.
        subtitle.setTextSize(floating.isFloating() ? 9
                : store.subtitleSize());
    }

    /** Ao fundo da imagem, e por cima dos controlos quando eles
     *  estao no ecra. */
    private void placeSubtitle() {
        boolean covered = controls.isControlsVisible()
                && !controls.isLocked() && !floating.isFloating();
        // So a folga das barras do sistema, sem a do proprio XML.
        int base = bottomBar.getPaddingBottom() - activity.dp(8);
        subtitle.setTranslationY(SubtitlePlace.offset(panel, surface,
                covered ? activity.dp(20) - bottomBar.getHeight()
                        : -base));
    }

    /** Desde o Android 15 as barras do sistema sao transparentes:
     *  no tema claro, os icones pretos nao se viam sobre o video. */
    private void darkBars(boolean on) {
        WindowInsetsController bars =
                activity.getWindow().getInsetsController();
        if (Build.VERSION.SDK_INT < 35 || bars == null) return;
        int light = WindowInsetsController
                .APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController
                .APPEARANCE_LIGHT_NAVIGATION_BARS;
        if (on && !barsDark) normalBars = bars.getSystemBarsAppearance();
        barsDark = on;
        bars.setSystemBarsAppearance(on ? 0 : normalBars, light);
    }

    // ----------------------------------------------- ligacoes

    private VideoPlayback.Host playbackHost() {
        return new VideoPlayback.Host() {
            @Override public void onStateChanged() { updateState(); }
            @Override public void onAspect(float aspect) {
                frame.setAspect(aspect);
                floating.update();
            }
            @Override public void onFirstFrame() {
                curtain.setVisibility(View.GONE);
            }
            @Override public void onCues(CharSequence text) {
                subtitle.setText(text);
                subtitle.setVisibility(text.length() == 0
                        ? View.GONE : View.VISIBLE);
            }
            @Override public void onUnsupported(boolean sound) {
                activity.toast(activity.getString(sound
                        ? R.string.video_no_sound
                        : R.string.video_no_picture));
            }
            @Override public void onEnded() {
                VideoPlayerController.this.onEnded();
            }
            @Override public void onFailed() {
                activity.toast(activity.getString(
                        R.string.recents_play_failed));
                controls.setVisible(true);
            }
        };
    }

    private VideoTouch.Host touchHost() {
        return new VideoTouch.Host() {
            @Override public boolean locked() {
                return controls.isLocked();
            }
            @Override public void onTap() { controls.toggle(); }
            @Override public void onLockedTouch() {
                controls.showUnlockButton();
            }
            @Override public void togglePlay() {
                VideoPlayerController.this.togglePlay();
            }
            @Override public void skip(int deltaMs) {
                playback.seekTo(playback.position() + deltaMs);
                updateTimes();
            }
            @Override public long position() {
                return playback.position();
            }
            @Override public long duration() {
                return playback.canSeek() ? playback.duration() : 0;
            }
            @Override public void onScrub(long position) {
                controls.setVisible(true);
                controls.cancelHide();
                scrub(position);
                seekBar.setProgress((int) (position * seekBar.getMax()
                        / playback.duration()));
            }
            @Override public void onScrubEnd(long position) {
                endScrub(position);
            }
            @Override public void setHurry(boolean on) {
                playback.setHurry(on);
            }
            @Override public void zoomBy(float scale, float dx,
                                         float dy) {
                frame.zoomBy(scale, dx, dy);
                feedback.show(R.drawable.ic_player_aspect,
                        Math.round(frame.zoom() * 100) + "%", true);
            }
            @Override public float boost() { return playback.boost(); }
            @Override public void setBoost(float value) {
                playback.setBoost(value);
            }
        };
    }

    private PlayerOptions.Host optionsHost() {
        return new PlayerOptions.Host() {
            @Override public String path() {
                Video video = current();
                return video == null ? null : video.path;
            }
            @Override public int timerMinutes() {
                return VideoPlayerController.this.timerMinutes();
            }
            @Override public void setTimer(int minutes) {
                VideoPlayerController.this.setTimer(minutes);
            }
            @Override public int aspectMode() { return frame.mode(); }
            @Override public void setAspectMode(int mode) {
                frame.setMode(mode);
            }
            @Override public int subtitleSize() {
                return store.subtitleSize();
            }
            @Override public void setSubtitleSize(int sp) {
                store.setSubtitleSize(sp);
                applySubtitleSize();
            }
            @Override public void onSpeedChanged() { updateSpeed(); }
            @Override public void onLoopChanged() {
                updateLoop();
                controls.setVisible(true);
            }
            @Override public void capture() {
                VideoPlayerController.this.capture();
            }
            @Override public boolean canListen() {
                Video video = current();
                return video != null && !video.isOutside();
            }
            @Override public void listenOnly() {
                VideoPlayerController.this.listenOnly();
            }
            @Override public void showDetails() {
                actions.showDetails(current());
            }
            @Override public void share() {
                actions.share(Collections.singletonList(current()));
            }
        };
    }
}
