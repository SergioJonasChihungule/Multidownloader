package com.sergio.multidownload.ui.player;

import android.app.Activity;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.os.Handler;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.SeekBar;
import android.widget.TextView;

import com.sergio.multidownload.utils.Lang;
import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.CallWatch;

import java.io.File;
import java.util.Locale;

/** Motor de video do leitor do Cofre (MediaPlayer +
 *  SurfaceView): play/pause, seek/tempos, velocidade,
 *  repetir, anterior/seguinte e rácio da surface. Extraido
 *  de VaultPlayerController sem mudar comportamento. */
public final class VideoEngine {

    public interface Host {
        void onNavigate(int delta);
        void setDecryptLoading(boolean loading);
        void setControlsVisible(boolean visible);
        void scheduleHide();
        void cancelHide();
        void hideControlsForProcessing();
        void showFeedback(int iconRes, String text);
        void showFeedback(int iconRes, String text, boolean small);
        void toastFailed();
        /** Erro de reproducao: true se o host saltou para
         *  outro item (Recentes); false = mostrar o erro
         *  (Cofre, ou nao ha seguinte tocavel). */
        boolean onPlaybackError();
        /** Comecou, parou ou mudou de video. */
        void onPlayStateChanged();
        boolean isVisible();
        boolean imageMode();
        int index();
        int count();
    }

    private static final float[] SPEEDS =
            {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};
    private static final int REPEAT_OFF = 0;
    private static final int REPEAT_ALL = 1;
    private static final int REPEAT_ONE = 2;

    private final Activity activity;
    private final Handler handler;
    private final Host host;
    private View panel;
    private SurfaceView surface;
    private View curtain;
    private View loadingView;
    private TextView speedText;
    private TextView timeCurrent;
    private TextView timeTotal;
    private TextView repeatLabel;
    private SeekBar seekBar;
    private ImageButton playPause;
    private ImageButton repeatButton;
    private MediaPlayer player;
    private TimedSubtitles subtitles;
    private boolean surfaceReady;
    private boolean prepared;
    private boolean seeking;
    private int speedIndex = 2; // 1x
    private int repeatMode = REPEAT_OFF;
    private AudioFocusRequest focusRequest;
    private final CallWatch call;
    /** Este leitor ja nasceu durante a chamada em curso. */
    private boolean audibleInCall;
    private DataSource source;
    private boolean resumeOnFocusGain;
    private boolean ducked;
    private final VideoSurface videoSurface = new VideoSurface();

    public VideoEngine(Activity activity, Handler handler,
                       Host host) {
        this.activity = activity;
        this.handler = handler;
        this.host = host;
        call = new CallWatch(activity, () -> {
            audibleInCall = false;
            if (isPlayingNow()) requestAudioFocus();
        });
        this.tickRunnable = new Runnable() {
            @Override
            public void run() {
                if (!host.isVisible() || host.imageMode()) return;
                // Reserva da cortina: se algum aparelho nao
                // enviar MEDIA_INFO_VIDEO_RENDERING_START, a
                // posicao a avancar prova que ja ha frames;
                // sem isto o video tocava preto atras dela.
                if (curtain != null
                        && curtain.getVisibility() == View.VISIBLE
                        && prepared && safePosition() > 300) {
                    hideCurtain();
                }
                updateTimes();
                subtitles.place();
                handler.postDelayed(this, 250);
            }
        };
    }

    public void bind(View panel, SurfaceView surface,
                     View curtain, View loadingView,
                     TextView speedText,
                     TextView timeCurrent, TextView timeTotal,
                     TextView repeatLabel, SeekBar seekBar,
                     ImageButton playPause,
                     ImageButton repeatButton, View bottomBar,
                     TextView subtitleText,
                     ImageButton subtitleButton) {
        subtitles = new TimedSubtitles(panel, surface, bottomBar,
                subtitleText, subtitleButton);
        this.panel = panel;
        this.surface = surface;
        this.curtain = curtain;
        this.loadingView = loadingView;
        this.speedText = speedText;
        this.timeCurrent = timeCurrent;
        this.timeTotal = timeTotal;
        this.repeatLabel = repeatLabel;
        this.seekBar = seekBar;
        this.playPause = playPause;
        this.repeatButton = repeatButton;
        videoSurface.bind(panel, surface);
        seekBar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar bar,
                            int progress, boolean fromUser) {
                        if (fromUser && prepared && player != null) {
                            int duration = safeDuration();
                            timeCurrent.setText(
                                    PlayerFormat.formatTime(
                                            (int) (duration * progress
                                                    / 1000L)));
                        }
                        if (fromUser) host.scheduleHide();
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar bar) {
                        seeking = true;
                        host.cancelHide();
                    }

                    @Override
                    public void onStopTrackingTouch(SeekBar bar) {
                        seeking = false;
                        if (prepared && player != null) {
                            int duration = safeDuration();
                            player.seekTo((int) (duration
                                    * bar.getProgress() / 1000L));
                        }
                        updateTimes();
                        host.scheduleHide();
                    }
                });
        surface.getHolder().addCallback(
                new SurfaceHolder.Callback() {
                    @Override
                    public void surfaceCreated(SurfaceHolder holder) {
                        surfaceReady = true;
                        // Ligar ja, mesmo antes de prepared: a
                        // surface pode nascer entre start() e
                        // onPrepared (primeiro video, audio ->
                        // video) e sem isto o video tocava
                        // preto so com som.
                        if (player != null) {
                            try {
                                player.setSurface(
                                        holder.getSurface());
                            } catch (Exception ignored) {
                            }
                        }
                    }

                    @Override
                    public void surfaceChanged(SurfaceHolder holder,
                            int format, int width, int height) {
                    }

                    @Override
                    public void surfaceDestroyed(
                            SurfaceHolder holder) {
                        surfaceReady = false;
                        if (player != null) {
                            try {
                                player.setSurface(null);
                            } catch (Exception ignored) {
                            }
                        }
                    }
                });
    }

    public boolean isSeeking() { return seeking; }

    public void readMeta(File file) {
        videoSurface.readMeta(file);
    }

    public void readMeta(android.net.Uri uri) {
        videoSurface.readMeta(activity, uri);
    }

    public void resizeSurface() {
        videoSurface.resizeSurface();
    }

    public float aspect() { return videoSurface.aspect(); }

    public boolean isPrepared() { return prepared; }

    public boolean hasPlayer() { return player != null; }

    public void seekTo(int target) {
        if (player != null) player.seekTo(target);
    }

    /** Manter premido: 2x enquanto durar. */
    public void applyLongPressSpeed() {
        if (player == null) return;
        try {
            player.setPlaybackParams(
                    new PlaybackParams().setSpeed(2f));
        } catch (Exception ignored) {
        }
    }

    private final Runnable tickRunnable;

    public void onPause() {
        if (player != null && prepared) {
            try {
                if (player.isPlaying()) player.pause();
            } catch (Exception ignored) {
            }
            updatePlayIcon();
        }
        stopTick();
        setKeepScreenOn(false);
        // Sair da app: nao retomar sozinho ao voltar nem
        // segurar o foco em segundo plano; o play manual
        // volta a pedir (togglePlay).
        abandonAudioFocus();
    }

    private void startTick() {
        handler.removeCallbacks(tickRunnable);
        handler.post(tickRunnable);
    }

    private void stopTick() {
        handler.removeCallbacks(tickRunnable);
    }

    /** Ecra ligado so enquanto toca: pausa/fim/erro/fechar
     *  limpam a flag; retomar volta a por. Sem reproducao
     *  em fundo: onPause continua a pausar. */
    private void setKeepScreenOn(boolean on) {
        if (on) {
            activity.getWindow().addFlags(WindowManager
                    .LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            activity.getWindow().clearFlags(WindowManager
                    .LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    /** Navegacao sem item tocavel (Recentes): se ja nao
     *  toca, limpa tick/ecra ligado e repoe o icone play;
     *  se o item atual continua a tocar (seguinte manual
     *  sem destino), nao mexe na reproducao. */
    public void refreshAfterFailedNavigate() {
        boolean playing = false;
        try {
            playing = player != null && prepared
                    && player.isPlaying();
        } catch (Exception ignored) {
        }
        if (!playing) {
            stopTick();
            setKeepScreenOn(false);
        }
        updatePlayIcon();
        updateTimes();
    }

    /** Velocidade/repetir nao vazam entre Recentes e
     *  Cofre: repor 1x/sem repetir ao fechar/trocar de
     *  modo, com os rotulos certos. */
    public void resetSpeedRepeat() {
        speedIndex = 2; // 1x
        repeatMode = REPEAT_OFF;
        if (player != null) {
            try {
                player.setLooping(false);
            } catch (Exception ignored) {
            }
        }
        updateSpeedLabel();
        updateRepeatLabel();
    }


    // ------------------------------------------------ audio focus

    /** Sem pedir audio focus, uma chamada ou outra app a
     *  tocar nao pausava o leitor (Recentes e Cofre): o
     *  som continuava por cima. Perda transitoria (chamada)
     *  pausa e retoma ao recuperar; perda definitiva pausa
     *  sem retomar; duck baixa o volume sem parar. */
    private final AudioManager.OnAudioFocusChangeListener
            focusListener = this::onFocusChange;

    private void onFocusChange(int change) {
        if (change == AudioManager.AUDIOFOCUS_LOSS) {
            resumeOnFocusGain = false;
            pauseForFocusLoss();
        } else if (change
                == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            resumeOnFocusGain = isPlayingNow();
            pauseForFocusLoss();
        } else if (change == AudioManager
                .AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            if (player != null) {
                try {
                    player.setVolume(0.2f, 0.2f);
                    ducked = true;
                } catch (Exception ignored) {
                }
            }
        } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
            if (ducked && player != null) {
                try {
                    player.setVolume(1f, 1f);
                } catch (Exception ignored) {
                }
            }
            ducked = false;
            if (resumeOnFocusGain && host.isVisible()
                    && prepared && player != null) {
                try {
                    player.start();
                    setKeepScreenOn(true);
                    startTick();
                } catch (Exception ignored) {
                }
                updatePlayIcon();
                updateTimes();
            }
            resumeOnFocusGain = false;
        }
    }

    public boolean isPlayingNow() {
        try {
            return player != null && prepared
                    && player.isPlaying();
        } catch (Exception e) {
            return false;
        }
    }

    private void pauseForFocusLoss() {
        if (!isPlayingNow()) return;
        try {
            player.pause();
        } catch (Exception ignored) {
        }
        stopTick();
        setKeepScreenOn(false);
        updatePlayIcon();
        host.setControlsVisible(true);
    }

    /** false = foco recusado: nao arrancar por cima; fica em
     *  pausa pronto a tocar. Numa chamada toca sem foco, que o
     *  Android so volta a dar quando ela acabar. */
    private boolean requestAudioFocus() {
        if (call.inCall()) {
            call.start();
            resumeOnFocusGain = false;
            audibleInCall = true;
            return true;
        }
        try {
            AudioManager audio = (AudioManager) activity
                    .getSystemService(Context.AUDIO_SERVICE);
            if (audio == null) return true;
            if (focusRequest == null) {
                focusRequest = new AudioFocusRequest.Builder(
                        AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes
                                .Builder()
                                .setUsage(AudioAttributes
                                        .USAGE_MEDIA)
                                .setContentType(AudioAttributes
                                        .CONTENT_TYPE_MOVIE)
                                .build())
                        .setOnAudioFocusChangeListener(
                                focusListener, handler)
                        .build();
            }
            return audio.requestAudioFocus(focusRequest)
                    == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } catch (Exception e) {
            return true;
        }
    }

    private void abandonAudioFocus() {
        call.stop();
        audibleInCall = false;
        resumeOnFocusGain = false;
        ducked = false;
        if (focusRequest == null) return;
        try {
            AudioManager audio = (AudioManager) activity
                    .getSystemService(Context.AUDIO_SERVICE);
            if (audio != null) {
                audio.abandonAudioFocusRequest(focusRequest);
            }
        } catch (Exception ignored) {
        }
    }

    public void start(File file) {
        startInternal(mp -> mp.setDataSource(
                file.getAbsolutePath()), 0);
    }

    /** Recentes: ficheiro guardado por URI (content/file),
     *  sem desencriptar nem copiar. Audio nao tem faixa de
     *  video: a surface fica preta e a capa mostra por cima
     *  (VaultPlayerController.showRecent). */
    public void start(android.net.Uri uri) {
        startInternal(mp -> mp.setDataSource(activity, uri), 0);
    }

    private interface DataSource {
        void set(MediaPlayer player) throws Exception;
    }

    /** Cortina preta sobre a surface reutilizada: o buffer
     *  guarda o ultimo frame do video anterior e o
     *  compositor mostrava-o por milissegundos ao abrir
     *  outro video (relato dele), durante o prepare e ate
     *  ao primeiro frame novo. Por ao libertar/abrir (antes
     *  de qualquer desenho, tudo na thread da UI) e tirar
     *  so em MEDIA_INFO_VIDEO_RENDERING_START -- onPrepared
     *  e cedo demais, preparado nao e frame no ecra. */
    private void showCurtain() {
        if (curtain != null) curtain.setVisibility(View.VISIBLE);
    }

    private void hideCurtain() {
        if (curtain != null) curtain.setVisibility(View.GONE);
    }

    private void startInternal(DataSource source, int position) {
        showCurtain();
        release();
        this.source = source;
        prepared = false;
        seekBar.setProgress(0);
        seekBar.setSecondaryProgress(0);
        timeCurrent.setText(PlayerFormat.formatTime(0));
        timeTotal.setText(PlayerFormat.formatTime(0));
        player = new MediaPlayer();
        try {
            player.setAudioAttributes(new AudioAttributes
                    .Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(
                            AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build());
            if (surfaceReady) {
                player.setSurface(surface.getHolder().getSurface());
            }
            source.set(player);
            player.setLooping(repeatMode == REPEAT_ONE);
            player.setOnPreparedListener(mp -> {
                if (mp != player) return; // player substituido
                prepared = true;
                // A surface pode ter nascido durante o
                // prepare sem ligar (ou ter sido recriada):
                // ligar aqui tambem, antes de start, para
                // nao tocar preto so com som.
                if (surfaceReady) {
                    try {
                        mp.setSurface(surface.getHolder()
                                .getSurface());
                    } catch (Exception ignored) {
                    }
                }
                if (mp.getVideoWidth() <= 0
                        || mp.getVideoHeight() <= 0) {
                    // Audio (sem faixa de video): nao ha
                    // primeiro frame nem rendering start; a
                    // capa mostra por cima da cortina, e sem
                    // capa fica o preto do painel.
                    hideCurtain();
                }
                if (videoSurface.width() <= 0) {
                    videoSurface.setSize(mp.getVideoWidth(),
                            mp.getVideoHeight());
                }
                videoSurface.resizeSurface();
                applySpeed();
                if (position > 0) {
                    mp.seekTo(position, MediaPlayer.SEEK_CLOSEST);
                }
                subtitles.attach(mp);
                host.setDecryptLoading(false);
                loadingView.setVisibility(View.GONE);
                host.setControlsVisible(true);
                if (requestAudioFocus()) {
                    mp.start();
                    setKeepScreenOn(true);
                    startTick();
                }
                // Sem foco: fica preparado em
                // pausa, icone play, sem ecra ligado.
                updatePlayIcon();
                updateTimes();
            });
            player.setOnVideoSizeChangedListener((mp, w, h) -> {
                if (w > 0 && h > 0) {
                    videoSurface.setSize(w, h);
                    videoSurface.resizeSurface();
                    host.onPlayStateChanged();
                }
            });
            player.setOnBufferingUpdateListener((mp, percent) ->
                    seekBar.setSecondaryProgress(percent * 10));
            player.setOnInfoListener((mp, what, extra) -> {
                if (mp != player) return true; // substituido
                if (what == MediaPlayer
                        .MEDIA_INFO_VIDEO_RENDERING_START) {
                    // Primeiro frame do video novo ja no ecra:
                    // so agora a cortina sai, sem mostrar a
                    // sobra do anterior nem preto a mais.
                    hideCurtain();
                } else if (what == MediaPlayer
                        .MEDIA_INFO_BUFFERING_START) {
                    host.setDecryptLoading(true);
                    loadingView.setVisibility(View.VISIBLE);
                    host.hideControlsForProcessing();
                } else if (what == MediaPlayer
                        .MEDIA_INFO_BUFFERING_END) {
                    host.setDecryptLoading(false);
                    loadingView.setVisibility(View.GONE);
                    host.setControlsVisible(true);
                }
                return true;
            });
            player.setOnCompletionListener(mp -> {
                if (mp == player) onCompletion();
            });
            player.setOnErrorListener((mp, what, extra) -> {
                if (mp != player) return true; // substituido
                stopTick();
                setKeepScreenOn(false);
                // Recentes: item corrompido salta para o
                // seguinte tocavel em vez de parar a
                // playlist; no Cofre (ou sem seguinte)
                // mostra o erro como antes.
                if (host.onPlaybackError()) return true;
                abandonAudioFocus();
                host.setDecryptLoading(false);
                loadingView.setVisibility(View.GONE);
                host.toastFailed();
                updatePlayIcon();
                host.setControlsVisible(true);
                return true;
            });
            player.prepareAsync();
        } catch (Exception e) {
            stopTick();
            setKeepScreenOn(false);
            if (host.onPlaybackError()) return;
            abandonAudioFocus();
            host.setDecryptLoading(false);
            loadingView.setVisibility(View.GONE);
            host.setControlsVisible(true);
            host.toastFailed();
        }
        updatePlayIcon();
    }

    public void release() {
        // Cobrir ja: fechar o leitor, desencriptar o
        // seguinte (Cofre) ou navegar nao pode deixar o
        // ultimo frame deste video visivel por baixo do
        // spinner nem na proxima abertura.
        showCurtain();
        stopTick();
        abandonAudioFocus();
        prepared = false;
        if (subtitles != null) subtitles.release();
        if (player != null) {
            try {
                player.stop();
            } catch (Exception ignored) {
            }
            player.release();
            player = null;
        }
        setKeepScreenOn(false);
    }

    private void onCompletion() {
        if (repeatMode == REPEAT_ALL) {
            if (host.index() < host.count() - 1) {
                host.onNavigate(1);
            } else if (host.count() > 1) {
                host.onNavigate(-(host.count() - 1));
            } else if (player != null) {
                player.seekTo(0);
                player.start();
                setKeepScreenOn(true);
                startTick();
            }
            return;
        }
        if (host.index() < host.count() - 1) {
            host.onNavigate(1);
            return;
        }
        stopTick();
        setKeepScreenOn(false);
        abandonAudioFocus();
        updatePlayIcon();
        updateTimes();
        host.setControlsVisible(true);
    }

    public void togglePlay() {
        if (player == null || !prepared) return;
        try {
            if (player.isPlaying()) {
                resumeOnFocusGain = false;
                player.pause();
                stopTick();
                setKeepScreenOn(false);
                host.setControlsVisible(true);
            } else if (call.inCall() && !audibleInCall) {
                // Ao entrar a chamada, o Android calou este leitor
                // de vez: so um novo se ouve.
                int position = safePosition();
                startInternal(source,
                        position >= safeDuration() - 300 ? 0 : position);
                return;
            } else if (!requestAudioFocus()) {
                host.setControlsVisible(true);
            } else {
                if (safeDuration() > 0 && player.getCurrentPosition()
                        >= safeDuration() - 300) {
                    player.seekTo(0);
                }
                player.start();
                setKeepScreenOn(true);
                // Retomar (ex.: depois de sair/voltar a app,
                // onde onPause removeu o tick): sem repor,
                // tempo/seekbar ficavam congelados.
                startTick();
                host.scheduleHide();
            }
        } catch (Exception ignored) {
        }
        updatePlayIcon();
        updateTimes();
    }

    public void updatePlayIcon() {
        boolean playing = false;
        try {
            playing = player != null && prepared
                    && player.isPlaying();
        } catch (Exception ignored) {
        }
        playPause.setImageResource(playing
                ? R.drawable.ic_pause : R.drawable.ic_play);
        playPause.setImageTintList(
                android.content.res.ColorStateList.valueOf(
                        0xFFFFFFFF));
        playPause.setContentDescription(activity.getString(playing
                ? R.string.menu_pause : R.string.menu_play));
        host.onPlayStateChanged();
    }

    public int safeDuration() {
        try {
            return player == null ? 0
                    : Math.max(0, player.getDuration());
        } catch (Exception e) {
            return 0;
        }
    }

    public int safePosition() {
        try {
            return player == null ? 0
                    : Math.max(0, player.getCurrentPosition());
        } catch (Exception e) {
            return 0;
        }
    }

    public void seekBy(int deltaMs) {
        if (player == null || !prepared) return;
        int duration = safeDuration();
        int target = Math.max(0, Math.min(duration,
                safePosition() + deltaMs));
        player.seekTo(target);
        host.showFeedback(deltaMs < 0
                ? R.drawable.ic_player_rewind10
                : R.drawable.ic_player_forward10,
                activity.getString(deltaMs < 0
                        ? R.string.vault_player_seek_back
                        : R.string.vault_player_seek_forward),
                true);
        updateTimes();
        host.scheduleHide();
    }

    public void previous() {
        if (!host.imageMode() && safePosition() > 3000) {
            if (player != null && prepared) player.seekTo(0);
            updateTimes();
            host.scheduleHide();
            return;
        }
        if (host.index() > 0) host.onNavigate(-1);
    }

    public void next() {
        if (host.index() < host.count() - 1) host.onNavigate(1);
    }

    public void cycleSpeed() {
        speedIndex = (speedIndex + 1) % SPEEDS.length;
        applySpeed();
        updateSpeedLabel();
        host.showFeedback(R.drawable.ic_player_speed,
                speedLabel());
        host.scheduleHide();
    }

    private String speedLabel() {
        String value = String.format(Locale.US, "%.2f",
                SPEEDS[speedIndex]);
        value = value.replaceAll("0+$", "").replaceAll("\\.$", "");
        return activity.getString(R.string.vault_player_speed_value,
                Lang.decimal(value));
    }

    public void updateSpeedLabel() {
        speedText.setText(speedLabel());
    }

    public void applySpeed() {
        if (player == null || !prepared) return;
        try {
            player.setPlaybackParams(new PlaybackParams()
                    .setSpeed(SPEEDS[speedIndex]));
        } catch (Exception ignored) {
        }
    }

    public void cycleRepeat() {
        repeatMode = (repeatMode + 1) % 3;
        if (player != null) {
            try {
                player.setLooping(repeatMode == REPEAT_ONE);
            } catch (Exception ignored) {
            }
        }
        updateRepeatLabel();
        host.showFeedback(R.drawable.ic_player_repeat,
                repeatLabel.getText().toString());
        host.scheduleHide();
    }

    public void updateRepeatLabel() {
        int text = repeatMode == REPEAT_ALL
                ? R.string.vault_player_repeat_all
                : repeatMode == REPEAT_ONE
                        ? R.string.vault_player_repeat_one
                        : R.string.vault_player_repeat_off;
        repeatLabel.setText(text);
        repeatButton.setImageTintList(
                android.content.res.ColorStateList.valueOf(
                        repeatMode == REPEAT_OFF
                                ? 0x99FFFFFF
                                : activity.getColor(R.color.primary)));
    }

    public void updateTimes() {
        int duration = safeDuration();
        int position = safePosition();
        if (!seeking) {
            timeCurrent.setText(PlayerFormat.formatTime(position));
            if (duration > 0) {
                seekBar.setProgress(
                        (int) (position * 1000L / duration));
            }
        }
        timeTotal.setText(PlayerFormat.formatTime(duration));
    }

}