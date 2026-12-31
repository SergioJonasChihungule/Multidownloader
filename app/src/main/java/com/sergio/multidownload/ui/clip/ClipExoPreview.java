package com.sergio.multidownload.ui.clip;

import com.sergio.multidownload.download.fetch.PreviewPair;
import com.sergio.multidownload.utils.Quiet;
import android.app.Activity;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.SurfaceView;
import android.view.View;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Timeline;
import androidx.media3.common.VideoSize;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.dash.DashMediaSource;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Pre-visualizacao do trecho com ExoPlayer/Media3, como no
 * prototipo TrechoLive do Sergio (ClipDialog): HLS com os
 * cabecalhos do formato e seleccao ancorada em hora real.
 *
 * Sem PlayerView nem Material/RangeSlider: desenha na
 * SurfaceView que ja existe no dialogo e a linha do tempo/
 * marcadores/qualidades continuam os da app -- o tema e o
 * aspecto nao mudam, so o motor de reproducao.
 *
 * Live: a posicao do ExoPlayer e relativa a janela HLS
 * (ultimos segmentos DVR), mas a linha do tempo do dialogo
 * conta desde o inicio da live. O desvio entre os dois
 * relogios sai da hora real do inicio da janela
 * (Timeline.Window.windowStartTimeMs, do PROGRAM-DATE-TIME)
 * menos o inicio da live; sem essa data, estima-se pelo
 * decorrido menos a duracao da janela. Sem este mapeamento
 * o seek para «ultimos 1:30» caia fora da janela e a
 * posicao mostrada nao era a do trecho.
 */
final class ClipExoPreview implements ClipPreviewPlayer {

    private static final long READY_TIMEOUT_MS = 15000;

    private final SurfaceView surfaceView;
    private final Listener listener;
    private final long liveStartEpochSec;
    // Desvio fixo da fonte estatica de live (playlist/MPD
    // com todo o historico disponivel); Long.MIN_VALUE =
    // stream dinamico, mapear a janela como antes.
    private final long fixedOffsetMs;
    private final Handler handler =
            new Handler(Looper.getMainLooper());
    private ExoPlayer player;
    private boolean ready;
    // Ultimo recurso para um manifesto HLS com endereco que
    // nao acaba em .m3u8; null quando ja nao se aplica.
    private MediaSource asHls;
    private boolean failed;
    private boolean closed;

    private final Runnable readyTimeout = new Runnable() {
        @Override
        public void run() {
            if (!closed && !ready) fail();
        }
    };

    ClipExoPreview(Activity activity, SurfaceView surfaceView,
                   String streamUrl,
                   Map<String, String> headers,
                   long liveStartEpochSec, long fixedOffsetMs,
                   Listener listener) {
        this.surfaceView = surfaceView;
        this.listener = listener;
        this.liveStartEpochSec = liveStartEpochSec;
        this.fixedOffsetMs = fixedOffsetMs;

        Map<String, String> props = new HashMap<>();
        String userAgent = null;
        if (headers != null) {
            for (Map.Entry<String, String> e
                    : headers.entrySet()) {
                if (e.getKey() == null || e.getValue() == null) {
                    continue;
                }
                if ("User-Agent".equalsIgnoreCase(e.getKey())) {
                    // UA proprio da fonte, nao cabecalho
                    // duplicado por cima do do ExoPlayer.
                    userAgent = e.getValue();
                } else if (!"Cookie".equalsIgnoreCase(
                        e.getKey())) {
                    props.put(e.getKey(), e.getValue());
                }
            }
        }
        DefaultHttpDataSource.Factory http =
                new DefaultHttpDataSource.Factory()
                        .setDefaultRequestProperties(props)
                        .setAllowCrossProtocolRedirects(true);
        if (userAgent != null && !userAgent.isEmpty()) {
            http.setUserAgent(userAgent);
        }
        DataSource.Factory dataSource =
                ChunkedDataSource.factory(
                        new DefaultDataSource.Factory(activity, http));
        String videoUrl = PreviewPair.video(streamUrl);
        String audioUrl = PreviewPair.audio(streamUrl);
        MediaItem item = MediaItem.fromUri(Uri.parse(videoUrl));
        String lower = videoUrl.toLowerCase(Locale.ROOT);
        // DASH por manifesto (.mpd) como no ClipDialog do
        // prototipo (DashMediaSource); HLS e progressivo
        // como antes. A fonte fixa de live e um ficheiro
        // .m3u8/.mpd em cache com segmentos remotos.
        MediaSource source = audioUrl != null
                ? new MergingMediaSource(
                        progressive(dataSource, videoUrl),
                        progressive(dataSource, audioUrl))
                : lower.contains(".mpd")
                ? new DashMediaSource.Factory(dataSource)
                        .createMediaSource(item)
                : lower.contains(".m3u8")
                ? new HlsMediaSource.Factory(dataSource)
                        .createMediaSource(item)
                : progressive(dataSource, videoUrl);

        if (source instanceof ProgressiveMediaSource) {
            asHls = new HlsMediaSource.Factory(dataSource)
                    .createMediaSource(item);
        }

        player = new ExoPlayer.Builder(activity).build();
        player.setVideoSurfaceView(surfaceView);
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (closed) return;
                if (state == Player.STATE_READY && !ready) {
                    ready = true;
                    handler.removeCallbacks(readyTimeout);
                    // Live: a duracao da janela nao e a
                    // duracao da linha do tempo (decorrido);
                    // devolver 0 para nao a encolher.
                    long duration = liveStartEpochSec > 0
                            || fixedOffsetMs != Long.MIN_VALUE
                            ? 0 : player.getDuration();
                    listener.onReady(duration == C.TIME_UNSET
                            ? 0 : duration);
                } else if (state == Player.STATE_ENDED) {
                    listener.onState(false);
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                if (!closed) listener.onState(isPlaying);
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                if (closed) return;
                if (asHls != null && !ready && error.errorCode
                        == PlaybackException
                        .ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED) {
                    player.setMediaSource(asHls);
                    asHls = null;
                    player.prepare();
                    return;
                }
                fail();
            }

            @Override
            public void onVideoSizeChanged(VideoSize size) {
                // Proporcao real sem esticar nem
                // redimensionar a View (destruia a surface).
                if (size.width > 0 && size.height > 0) {
                    try {
                        surfaceView.getHolder().setFixedSize(
                                size.width, size.height);
                    } catch (Exception ignored) {
                        Quiet.note(ignored);
                    }
                    if (!closed) {
                        listener.onVideoSize(size.width, size.height);
                    }
                }
            }
        });
        player.setMediaSource(source);
        player.prepare();
        handler.postDelayed(readyTimeout, READY_TIMEOUT_MS);
    }

    private static MediaSource progressive(
            DataSource.Factory dataSource, String url) {
        return new ProgressiveMediaSource.Factory(dataSource)
                .setLoadErrorHandlingPolicy(new RefusedPolicy())
                .createMediaSource(MediaItem.fromUri(Uri.parse(url)));
    }

    /** Endereco recusado: insistir nele so atrasava a reserva. */
    private static final class RefusedPolicy
            extends DefaultLoadErrorHandlingPolicy {
        @Override
        public long getRetryDelayMsFor(LoadErrorInfo info) {
            return info.exception instanceof
                    HttpDataSource.InvalidResponseCodeException
                    && ((HttpDataSource.InvalidResponseCodeException)
                            info.exception).responseCode == 403
                    ? C.TIME_UNSET : super.getRetryDelayMsFor(info);
        }
    }

    private void fail() {
        if (failed || closed) return;
        failed = true;
        handler.removeCallbacks(readyTimeout);
        listener.onError();
    }

    /** Desvio janela HLS -> relogio da linha do tempo. */
    private long offsetMs() {
        if (fixedOffsetMs != Long.MIN_VALUE) {
            return fixedOffsetMs;
        }
        if (liveStartEpochSec <= 0 || player == null) return 0;
        try {
            Timeline timeline = player.getCurrentTimeline();
            if (timeline.isEmpty()) return 0;
            Timeline.Window window = timeline.getWindow(
                    player.getCurrentMediaItemIndex(),
                    new Timeline.Window());
            if (window.windowStartTimeMs != C.TIME_UNSET) {
                return Math.max(0, window.windowStartTimeMs
                        - liveStartEpochSec * 1000);
            }
            long duration = window.getDurationMs();
            if (duration != C.TIME_UNSET && duration > 0) {
                long elapsed = System.currentTimeMillis()
                        - liveStartEpochSec * 1000;
                return Math.max(0, elapsed - duration);
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        return 0;
    }

    @Override
    public View view() {
        return surfaceView;
    }

    @Override
    public boolean isReady() {
        return ready && !closed;
    }

    @Override
    public boolean isPlaying() {
        return player != null && player.isPlaying();
    }

    @Override
    public boolean hasEnded() {
        return player != null && player.getPlaybackState()
                == Player.STATE_ENDED;
    }

    @Override
    public long positionMs() {
        if (player == null) return 0;
        return offsetMs()
                + Math.max(0, player.getCurrentPosition());
    }

    @Override
    public void play() {
        if (player != null) player.play();
    }

    @Override
    public void pause() {
        if (player != null) player.pause();
    }

    @Override
    public void setVolume(float volume) {
        if (player != null) player.setVolume(volume);
    }

    @Override
    public void setSpeed(float speed) {
        if (player != null) player.setPlaybackSpeed(speed);
    }

    @Override
    public void reopenAudio() {
        if (player == null) return;
        int state = player.getPlaybackState();
        if (state == Player.STATE_READY
                || state == Player.STATE_BUFFERING) {
            player.stop();
            player.prepare();
        }
    }

    @Override
    public void seek(long ms) {
        if (player == null) return;
        long target = Math.max(0, ms - offsetMs());
        long duration = player.getDuration();
        if (duration != C.TIME_UNSET && duration > 0) {
            target = Math.min(target, duration);
        }
        player.seekTo(target);
    }

    @Override
    public void close() {
        closed = true;
        handler.removeCallbacks(readyTimeout);
        if (player != null) {
            try {
                player.clearVideoSurfaceView(surfaceView);
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
            player.release();
            player = null;
        }
    }
}
