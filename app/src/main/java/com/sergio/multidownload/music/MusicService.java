package com.sergio.multidownload.music;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.ForwardingPlayer;
import androidx.media3.common.Player;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.util.BitmapLoader;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.datasource.ResolvingDataSource;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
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
import com.sergio.multidownload.utils.CallFocus;
import com.sergio.multidownload.video.IndexedExtractors;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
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
    // Durante a transicao o volume tem de mudar sem degraus.
    private static final long FADE_TICK_MS = 30;
    // Mais do que o som que o Android guarda ja pronto a sair.
    private static final long SOUND_AHEAD_MS = 1000;
    private static final long SAVE_MS = 10_000;
    private static final AudioAttributes MUSIC =
            new AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build();
    private static final int MAX_ERRORS = 5;

    // UI e servico correm no mesmo processo e na mesma thread.
    private static MusicService instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable favouriteChanged = this::updateButtons;
    private final Runnable saveQueue = this::saveQueue;
    private final Events events = new Events();
    private MusicSettings settings;
    private MusicStore store;
    private ExoPlayer player;
    private MediaSession session;
    private AudioFx fx;
    private CallFocus focus;
    private Crossfader crossfader;
    private final Map<ExoPlayer, BassCut> bassCuts =
            new IdentityHashMap<>();
    private final Map<ExoPlayer, Booster> boosters =
            new IdentityHashMap<>();
    private Loudness loudness;
    private int audioSession;
    private int errors;
    private long heardMs;
    private boolean counted;
    private long lastTick;
    private long lastSave;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            onTick();
            // A troca de leitor pode ja ter pedido outro.
            handler.removeCallbacks(this);
            if (player.isPlaying()) {
                handler.postDelayed(this, crossfader.isRunning()
                        ? FADE_TICK_MS : TICK_MS);
            }
        }
    };

    /** Equalizador, transicao ou temporizador mudaram. */
    public static void refreshSettings() {
        if (instance != null) instance.applySettings();
    }

    public static boolean equalizerSupported() {
        return AudioFx.supported();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        settings = new MusicSettings(this);
        store = MusicStore.get(this);
        loudness = new Loudness(this);
        audioSession = getSystemService(AudioManager.class)
                .generateAudioSessionId();
        player = buildPlayer();
        player.setAudioAttributes(MUSIC, true);
        focus = new CallFocus(this, () -> player);
        crossfader = new Crossfader(this::buildPlayer,
                bassCuts::get, this::level, this::swap);
        fx = new AudioFx(audioSession);
        List<MediaItem> queue = QueueStore.load(this);
        if (!queue.isEmpty()) {
            int index = Math.min(settings.queueIndex(),
                    queue.size() - 1);
            player.setMediaItems(queue, Math.max(0, index),
                    settings.queuePosition());
            repairQueue(queue);
        }
        player.setRepeatMode(settings.repeatMode());
        player.addListener(events);

        session = new MediaSession.Builder(this, controls(player))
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

    /** A fila guardada pode trazer nomes «????» de uma versao
     *  anterior. Os ficheiros leem-se fora da thread principal. */
    private void repairQueue(List<MediaItem> queue) {
        List<Track> garbled = new ArrayList<>();
        for (MediaItem item : queue) {
            Track track = Track.fromItem(item);
            if (MusicLibrary.isGarbled(track)) garbled.add(track);
        }
        if (garbled.isEmpty()) return;
        new Thread(() -> {
            Map<String, Track> fixed = new HashMap<>();
            for (Track track : garbled) {
                fixed.put(track.id, MusicLibrary.repaired(track));
            }
            handler.post(() -> {
                if (instance != this) return;
                for (int i = 0; i < player.getMediaItemCount(); i++) {
                    MediaItem item = player.getMediaItemAt(i);
                    Track track = fixed.get(item.mediaId);
                    if (track != null) {
                        player.replaceMediaItem(i, track.toItem(
                                Track.ordOf(item)));
                    }
                }
            });
        }).start();
    }

    /** Sem pedir o foco do audio: so o pede quem estiver a ser
     *  o leitor principal, senao um calava o outro. */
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
                        new IndexedExtractors(this,
                                new DefaultExtractorsFactory()
                                        .setConstantBitrateSeekingEnabled(
                                                true)))
                        .setLoadErrorHandlingPolicy(new RetryPolicy());
        BassCut bass = new BassCut();
        Booster booster = new Booster();
        ExoPlayer built = new ExoPlayer.Builder(this,
                new DefaultRenderersFactory(this) {
                    @Override
                    protected AudioSink buildAudioSink(Context context,
                            boolean floatOutput, boolean trackSpeed) {
                        return new DefaultAudioSink.Builder(context)
                                .setAudioProcessors(
                                        new AudioProcessor[]{bass,
                                                booster})
                                .build();
                    }
                })
                .setMediaSourceFactory(sources)
                .setAudioAttributes(MUSIC, false)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build();
        // A mesma sessao nos dois: o equalizador apanha ambos.
        built.setAudioSessionId(audioSession);
        bassCuts.put(built, bass);
        boosters.put(built, booster);
        return built;
    }

    /** O que a app, a notificacao e os auriculares comandam. */
    private Player controls(ExoPlayer target) {
        return new ForwardingPlayer(target) {
            @Override public void play() {
                focus.beforePlay();
                super.play();
            }
            @Override public void setPlayWhenReady(boolean play) {
                if (play) focus.beforePlay();
                super.setPlayWhenReady(play);
            }
        };
    }

    /** A musica seguinte ja esta pronta no outro leitor: passa a
     *  ser ele o principal, com a fila a volta dela. */
    private void swap(ExoPlayer incoming, int index) {
        ExoPlayer old = player;
        List<MediaItem> queue = items();
        old.removeListener(events);
        // Primeiro larga o foco: perde-lo para o outro pausava-o.
        old.setAudioAttributes(MUSIC, false);
        incoming.setAudioAttributes(MUSIC, focus.isHandled());
        incoming.setPlaybackParameters(old.getPlaybackParameters());
        incoming.setRepeatMode(old.getRepeatMode());
        incoming.addMediaItems(1, queue.subList(index + 1,
                queue.size()));
        incoming.addMediaItems(0, queue.subList(0, index));
        player = incoming;
        applySettings();
        incoming.addListener(events);
        incoming.play();
        session.setPlayer(controls(incoming));
        // O que sai acaba a sua musica e mais nenhuma.
        old.setRepeatMode(Player.REPEAT_MODE_OFF);
        int current = old.getCurrentMediaItemIndex();
        old.removeMediaItems(current + 1, old.getMediaItemCount());
        old.removeMediaItems(0, current);
        onNewTrack();
    }

    private void onNewTrack() {
        heardMs = 0;
        counted = false;
        updateVolume();
        updateButtons();
        savePosition();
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
        focus.release();
        player.release();
        crossfader.release();
        loudness.close();
        fx.release();
        super.onDestroy();
    }

    // ------------------------------------------------ reproducao

    private void applySettings() {
        fx.apply(settings);
        player.setPauseAtEndOfMediaItems(SleepTimer.isEndOfTrack());
        updateVolume();
    }

    private void updateVolume() {
        float volume = crossfader.volume() * sleepVolume()
                * level(player);
        if (Math.abs(player.getVolume() - volume) > 0.001f) {
            player.setVolume(volume);
        }
    }

    /** Volume que iguala a musica deste leitor as outras. As que
     *  precisam de subir passam pelo Booster, porque o volume do
     *  leitor so desce. */
    private float level(ExoPlayer target) {
        Booster booster = boosters.get(target);
        MediaItem item = target.getCurrentMediaItem();
        if (item == null || !settings.sameVolume()) {
            booster.id = null;
            booster.set(1);
            return 1;
        }
        long now = SystemClock.elapsedRealtime();
        float wanted = Level.gain(loudness.of(item.mediaId));
        // Musica nova: logo no sitio. A mesma: aos poucos.
        booster.db = item.mediaId.equals(booster.id)
                ? Level.approach(booster.db, wanted, now - booster.at)
                : wanted;
        booster.id = item.mediaId;
        booster.at = now;
        float boost = Math.max(0, booster.db);
        int next = target.getNextMediaItemIndex();
        if (next != C.INDEX_UNSET) {
            // Mede-se ja, para estar pronta quando chegar a vez.
            float after = Level.gain(loudness.of(
                    target.getMediaItemAt(next).mediaId));
            // O fim desta e o inicio da outra passam juntos pelo
            // Booster: uma alta nao pode apanhar o reforco desta.
            long left = target.getDuration() == C.TIME_UNSET
                    ? Long.MAX_VALUE : target.getDuration()
                            - target.getCurrentPosition();
            if (left < SOUND_AHEAD_MS
                    * target.getPlaybackParameters().speed) {
                boost = Math.min(boost, Math.max(0, after));
            }
        }
        booster.set(Level.factor(boost));
        return Level.factor(Math.min(0, booster.db));
    }

    private static float sleepVolume() {
        long left = SleepTimer.remainingMs();
        return left <= 0 ? 1f
                : Fade.clamp(left / (float) SleepTimer.FADE_MS);
    }

    private void onTick() {
        long now = SystemClock.elapsedRealtime();
        long passed = now - lastTick;
        lastTick = now;
        if (SleepTimer.isDue()) {
            player.pause();
            SleepTimer.cancel();
            return;
        }
        heardMs += passed;
        crossfader.tick(player, SleepTimer.isEndOfTrack() ? 0
                : settings.fadeSeconds() * 1000L, sleepVolume());
        updateVolume();
        MediaItem item = player.getCurrentMediaItem();
        // Conta como ouvida com 30 s, ou metade se for curta.
        long needed = player.getDuration() > 0 ? Math.min(30_000,
                player.getDuration() / 2) : 30_000;
        if (!counted && item != null && heardMs >= needed) {
            counted = true;
            store.played(Track.fromItem(item));
        }
        if (now - lastSave >= SAVE_MS) savePosition();
    }

    private void savePosition() {
        lastSave = SystemClock.elapsedRealtime();
        settings.setQueuePosition(player.getCurrentMediaItemIndex(),
                player.getCurrentPosition());
    }

    private void saveQueue() {
        handler.removeCallbacks(saveQueue);
        QueueStore.save(this, items());
        savePosition();
    }

    private List<MediaItem> items() {
        List<MediaItem> items = new ArrayList<>();
        for (int i = 0; i < player.getMediaItemCount(); i++) {
            items.add(player.getMediaItemAt(i));
        }
        return items;
    }

    private final class Events implements Player.Listener {
        @Override
        public void onIsPlayingChanged(boolean playing) {
            handler.removeCallbacks(tick);
            if (playing) {
                errors = 0;
                // Acabou com a musica em pausa: ja nao faz falta.
                if (SleepTimer.isDue()) SleepTimer.cancel();
                lastTick = SystemClock.elapsedRealtime();
                handler.post(tick);
            } else {
                crossfader.finish();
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
            crossfader.finish();
            onNewTrack();
        }

        @Override
        public void onPositionDiscontinuity(
                Player.PositionInfo from, Player.PositionInfo to,
                int reason) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                crossfader.finish();
                updateVolume();
            }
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
