package com.sergio.multidownload.music;

import android.app.PendingIntent;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.BitmapLoader;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.datasource.ResolvingDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.session.CacheBitmapLoader;
import androidx.media3.session.CommandButton;
import androidx.media3.session.DefaultMediaNotificationProvider;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionResult;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.MoreExecutors;
import com.sergio.multidownload.R;
import com.sergio.multidownload.ui.MainActivity;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;

/** Reprodutor de musica em servico proprio: continua com a app
 *  em segundo plano e o ecra desligado, com os controlos na
 *  notificacao, no ecra bloqueado e nos auriculares. O leitor
 *  de video (Recentes/Cofre) e outro e nao passa por aqui. */
@OptIn(markerClass = UnstableApi.class)
public final class MusicService extends MediaSessionService {
    public static final String EXTRA_OPEN = "open_music_player";
    private static final String TOGGLE_FAVOURITE =
            "com.sergio.multidownload.FAVOURITE";
    private static final SessionCommand FAVOURITE =
            new SessionCommand(TOGGLE_FAVOURITE, Bundle.EMPTY);
    private static final int NOTIFICATION_ID = 7300;
    private static final long TICK_MS = 250;
    private static final int MAX_ERRORS = 5;

    // UI e servico correm no mesmo processo e na mesma thread.
    private static MusicService instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable favouriteChanged = this::updateButtons;
    private final Runnable saveQueue = this::saveQueue;
    private MusicSettings settings;
    private MusicStore store;
    private ExoPlayer player;
    private MediaSession session;
    private AudioFx fx;
    private int errors;
    private long heardMs;
    private boolean counted;
    private int ticks;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            onTick();
            if (player.isPlaying()) handler.postDelayed(this, TICK_MS);
        }
    };

    /** Equalizador, transicao, silencios ou temporizador mudaram. */
    public static void refreshSettings() {
        if (instance != null) instance.applySettings();
    }

    public static boolean equalizerSupported() {
        return instance == null || instance.fx.supported();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        settings = new MusicSettings(this);
        store = MusicStore.get(this);
        player = buildPlayer();
        int audioSession = getSystemService(AudioManager.class)
                .generateAudioSessionId();
        player.setAudioSessionId(audioSession);
        fx = new AudioFx(audioSession);
        List<MediaItem> queue = QueueStore.load(this);
        if (!queue.isEmpty()) {
            int index = Math.min(settings.queueIndex(),
                    queue.size() - 1);
            player.setMediaItems(queue, Math.max(0, index),
                    settings.queuePosition());
        }
        player.setRepeatMode(settings.repeatMode());
        player.addListener(new Events());

        session = new MediaSession.Builder(this, player)
                .setId("music")
                .setCallback(new Callback())
                .setSessionActivity(openIntent())
                .setBitmapLoader(new CacheBitmapLoader(
                        new CoverLoader()))
                .build();
        DefaultMediaNotificationProvider notification =
                new DefaultMediaNotificationProvider.Builder(this)
                        .setChannelId("music")
                        .setChannelName(R.string.music_channel)
                        .setNotificationId(NOTIFICATION_ID)
                        .build();
        notification.setSmallIcon(R.drawable.ic_music_note);
        setMediaNotificationProvider(notification);
        store.addListener(favouriteChanged);
        instance = this;
        applySettings();
        updateButtons();
    }

    private ExoPlayer buildPlayer() {
        // Musicas online: o endereco so se pede ao tocar (ou ao
        // preparar a seguinte), nao ao construir a fila.
        ResolvingDataSource.Factory data = new ResolvingDataSource
                .Factory(new DefaultDataSource.Factory(this), spec ->
                Track.YT_SCHEME.equals(spec.uri.getScheme())
                        ? spec.withUri(StreamCache.resolve(this,
                                spec.uri.getLastPathSegment()))
                        : spec);
        DefaultMediaSourceFactory sources =
                new DefaultMediaSourceFactory(data,
                        new DefaultExtractorsFactory()
                                .setConstantBitrateSeekingEnabled(true))
                        .setLoadErrorHandlingPolicy(new RetryPolicy());
        return new ExoPlayer.Builder(this)
                .setMediaSourceFactory(sources)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(), true)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build();
    }

    /** Endereco caducado: esquece-o e a repeticao extrai outro. */
    private static final class RetryPolicy
            extends DefaultLoadErrorHandlingPolicy {
        @Override
        public long getRetryDelayMsFor(LoadErrorInfo info) {
            if (info.exception instanceof
                    HttpDataSource.InvalidResponseCodeException) {
                int code = ((HttpDataSource.InvalidResponseCodeException)
                        info.exception).responseCode;
                if (code == 403 || code == 410) {
                    StreamCache.forget(info.loadEventInfo.uri);
                    return info.errorCount > 2 ? C.TIME_UNSET : 0;
                }
            }
            return super.getRetryDelayMsFor(info);
        }
    }

    private PendingIntent openIntent() {
        Intent intent = new Intent(this, MainActivity.class)
                .putExtra(EXTRA_OPEN, true)
                .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(this, 43, intent,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    public MediaSession onGetSession(
            MediaSession.ControllerInfo controller) {
        return session;
    }

    @Override
    public void onDestroy() {
        instance = null;
        handler.removeCallbacksAndMessages(null);
        store.removeListener(favouriteChanged);
        saveQueue();
        session.release();
        player.release();
        fx.release();
        super.onDestroy();
    }

    // ------------------------------------------------ reproducao

    private void applySettings() {
        fx.apply(settings);
        player.setSkipSilenceEnabled(settings.skipSilence());
        player.setPauseAtEndOfMediaItems(SleepTimer.isEndOfTrack());
        updateVolume();
    }

    private void updateVolume() {
        float volume = Fade.volume(player.getCurrentPosition(),
                player.getDuration(), settings.fadeSeconds() * 1000L);
        long sleep = SleepTimer.remainingMs();
        if (sleep > 0) {
            volume *= Fade.clamp(sleep / (float) SleepTimer.FADE_MS);
        }
        if (Math.abs(player.getVolume() - volume) > 0.001f) {
            player.setVolume(volume);
        }
    }

    private void onTick() {
        if (SleepTimer.isDue()) {
            player.pause();
            SleepTimer.cancel();
            return;
        }
        updateVolume();
        heardMs += TICK_MS;
        MediaItem item = player.getCurrentMediaItem();
        // Conta como ouvida com 30 s, ou metade se for curta.
        long needed = player.getDuration() > 0 ? Math.min(30_000,
                player.getDuration() / 2) : 30_000;
        if (!counted && item != null && heardMs >= needed) {
            counted = true;
            store.played(Track.fromItem(item));
        }
        if (++ticks % 40 == 0) savePosition();
    }

    private void savePosition() {
        settings.setQueuePosition(player.getCurrentMediaItemIndex(),
                player.getCurrentPosition());
    }

    private void saveQueue() {
        handler.removeCallbacks(saveQueue);
        List<MediaItem> items = new ArrayList<>();
        for (int i = 0; i < player.getMediaItemCount(); i++) {
            items.add(player.getMediaItemAt(i));
        }
        QueueStore.save(this, items);
        savePosition();
    }

    private final class Events implements Player.Listener {
        @Override
        public void onIsPlayingChanged(boolean playing) {
            handler.removeCallbacks(tick);
            if (playing) {
                errors = 0;
                // Acabou com a musica em pausa: ja nao faz falta.
                if (SleepTimer.isDue()) SleepTimer.cancel();
                handler.post(tick);
            } else {
                savePosition();
            }
        }

        @Override
        public void onPlayWhenReadyChanged(boolean play, int reason) {
            if (reason == Player
                    .PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                SleepTimer.cancel();
            }
        }

        @Override
        public void onMediaItemTransition(MediaItem item,
                                          int reason) {
            heardMs = 0;
            counted = false;
            updateVolume();
            updateButtons();
            savePosition();
        }

        @Override
        public void onTimelineChanged(
                androidx.media3.common.Timeline timeline, int reason) {
            if (reason != Player
                    .TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return;
            // Arrastar na fila muda-a muitas vezes seguidas.
            handler.removeCallbacks(saveQueue);
            handler.postDelayed(saveQueue, 1000);
        }

        @Override
        public void onRepeatModeChanged(int mode) {
            settings.setRepeatMode(mode);
        }

        @Override
        public void onPlayerError(PlaybackException error) {
            // Ficheiro apagado ou estragado: passa a seguinte, mas
            // sem percorrer a fila inteira se nada tocar.
            if (++errors > MAX_ERRORS
                    || !player.hasNextMediaItem()) return;
            boolean play = player.getPlayWhenReady();
            player.seekToNextMediaItem();
            player.prepare();
            player.setPlayWhenReady(play);
        }
    }

    // ---------------------------------------------------- sessao

    private void updateButtons() {
        MediaItem item = player.getCurrentMediaItem();
        boolean favourite = item != null
                && store.isFavourite(item.mediaId);
        session.setMediaButtonPreferences(ImmutableList.of(
                new CommandButton.Builder(favourite
                        ? CommandButton.ICON_HEART_FILLED
                        : CommandButton.ICON_HEART_UNFILLED)
                        .setDisplayName(getString(favourite
                                ? R.string.music_unfavourite
                                : R.string.music_favourite))
                        .setSessionCommand(FAVOURITE)
                        .build()));
    }

    private final class Callback implements MediaSession.Callback {
        @Override
        public MediaSession.ConnectionResult onConnect(
                MediaSession session,
                MediaSession.ControllerInfo controller) {
            return new MediaSession.ConnectionResult
                    .AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(MediaSession
                            .ConnectionResult.DEFAULT_SESSION_COMMANDS
                            .buildUpon().add(FAVOURITE).build())
                    .build();
        }

        @Override
        public ListenableFuture<SessionResult> onCustomCommand(
                MediaSession session,
                MediaSession.ControllerInfo controller,
                SessionCommand command, Bundle args) {
            MediaItem item = player.getCurrentMediaItem();
            if (TOGGLE_FAVOURITE.equals(command.customAction)
                    && item != null) {
                store.toggleFavourite(Track.fromItem(item));
            }
            return Futures.immediateFuture(
                    new SessionResult(SessionResult.RESULT_SUCCESS));
        }

        @Override
        public ListenableFuture<List<MediaItem>> onAddMediaItems(
                MediaSession session,
                MediaSession.ControllerInfo controller,
                List<MediaItem> items) {
            // O endereco nao viaja com o item: refaz-se pelo id.
            List<MediaItem> playable = new ArrayList<>();
            for (MediaItem item : items) {
                if (Track.isValidId(item.mediaId)) {
                    playable.add(item.buildUpon()
                            .setUri(Track.uriOf(item.mediaId)).build());
                }
            }
            return Futures.immediateFuture(playable);
        }
    }

    /** Capas da notificacao e do ecra bloqueado. */
    private static final class CoverLoader implements BitmapLoader {
        private static final ListeningExecutorService POOL =
                MoreExecutors.listeningDecorator(
                        Executors.newSingleThreadExecutor());

        @Override
        public boolean supportsMimeType(String mimeType) {
            return mimeType.startsWith("image/");
        }

        @Override
        public ListenableFuture<Bitmap> decodeBitmap(byte[] data) {
            return POOL.submit(() -> required(BitmapFactory
                    .decodeByteArray(data, 0, data.length)));
        }

        @Override
        public ListenableFuture<Bitmap> loadBitmap(Uri uri) {
            return POOL.submit(() -> required(
                    Track.COVER_SCHEME.equals(uri.getScheme())
                            ? Covers.load(uri.getLastPathSegment(), 512)
                            : null));
        }

        private static Bitmap required(Bitmap bitmap)
                throws IOException {
            if (bitmap == null) throw new IOException("sem capa");
            return bitmap;
        }
    }
}
