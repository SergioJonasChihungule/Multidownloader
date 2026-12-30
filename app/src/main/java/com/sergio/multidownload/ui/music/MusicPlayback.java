package com.sergio.multidownload.ui.music;

import android.content.ComponentName;
import android.content.Context;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;

import com.google.common.util.concurrent.ListenableFuture;
import com.sergio.multidownload.music.MusicService;
import com.sergio.multidownload.music.MusicSettings;
import com.sergio.multidownload.music.QueueOrder;
import com.sergio.multidownload.music.QueueStore;
import com.sergio.multidownload.music.Track;
import com.sergio.multidownload.utils.Quiet;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;

/** Comandos da UI para o {@link MusicService}. A ligacao e
 *  feita na primeira vez que faz falta; os pedidos esperam. */
public final class MusicPlayback {
    public interface Listener {
        void onPlaybackChanged();
        void onPlaybackFailed(Track track);
    }

    private final Context context;
    private final MusicSettings settings;
    private final Listener listener;
    private final List<Consumer<MediaController>> waiting =
            new ArrayList<>();
    private ListenableFuture<MediaController> connecting;
    private MediaController controller;

    private final Player.Listener events = new Player.Listener() {
        @Override
        public void onEvents(Player player, Player.Events what) {
            listener.onPlaybackChanged();
        }

        @Override
        public void onPlayerError(PlaybackException error) {
            listener.onPlaybackFailed(current());
        }
    };

    public MusicPlayback(Context context, MusicSettings settings,
                         Listener listener) {
        this.context = context;
        this.settings = settings;
        this.listener = listener;
    }

    /** Volta a fila guardada, sem comecar a tocar. */
    public void restore() {
        if (QueueStore.exists(context)) with(c -> { });
    }

    private void with(Consumer<MediaController> action) {
        if (controller != null && controller.isConnected()) {
            action.accept(controller);
            return;
        }
        waiting.add(action);
        if (connecting != null) return;
        controller = null;
        ListenableFuture<MediaController> future =
                new MediaController.Builder(context, new SessionToken(
                        context, new ComponentName(context,
                                MusicService.class))).buildAsync();
        connecting = future;
        future.addListener(() -> {
            // release() pode ter chegado antes da ligacao.
            if (connecting != future) return;
            connecting = null;
            List<Consumer<MediaController>> ready =
                    new ArrayList<>(waiting);
            waiting.clear();
            try {
                controller = future.get();
            } catch (Exception failed) {
                Quiet.note(failed);
                return;
            }
            controller.addListener(events);
            for (Consumer<MediaController> next : ready) {
                next.accept(controller);
            }
            listener.onPlaybackChanged();
        }, context.getMainExecutor());
    }

    /** A Activity acabou; a musica continua no servico. */
    public void release() {
        waiting.clear();
        if (connecting != null) MediaController.releaseFuture(connecting);
        connecting = null;
        if (controller != null) controller.release();
        controller = null;
    }

    // ---------------------------------------------------- estado

    public Track current() {
        return controller == null ? null
                : Track.fromItem(controller.getCurrentMediaItem());
    }

    public boolean isCurrent(Track track) {
        Track current = current();
        return current != null && current.equals(track);
    }

    /** A tocar, ou a preparar-se para tocar; nao quando uma
     *  chamada a interrompeu. */
    public boolean isPlaying() {
        return controller != null && controller.getPlayWhenReady()
                && controller.getPlaybackSuppressionReason()
                        == Player.PLAYBACK_SUPPRESSION_REASON_NONE
                && (controller.getPlaybackState() == Player.STATE_READY
                || controller.getPlaybackState()
                        == Player.STATE_BUFFERING);
    }

    public boolean isLoading() {
        return isPlaying() && controller.getPlaybackState()
                == Player.STATE_BUFFERING;
    }

    public long position() {
        return controller == null ? 0
                : Math.max(0, controller.getCurrentPosition());
    }

    public long duration() {
        if (controller == null) return 0;
        long duration = controller.getDuration();
        if (duration != C.TIME_UNSET) return Math.max(0, duration);
        Track current = current();
        return current == null ? 0 : current.durationMs;
    }

    public long buffered() {
        return controller == null ? 0 : controller.getBufferedPosition();
    }

    /** Artista das tags do ficheiro quando o item nao o traz. */
    public String artist() {
        if (controller == null) return "";
        CharSequence artist = controller.getMediaMetadata().artist;
        return artist == null ? "" : artist.toString();
    }

    public float speed() {
        return controller == null ? 1f
                : controller.getPlaybackParameters().speed;
    }

    public int repeatMode() {
        return controller == null ? Player.REPEAT_MODE_OFF
                : controller.getRepeatMode();
    }

    public boolean isShuffled() { return settings.shuffled(); }

    public int index() {
        return controller == null ? -1
                : controller.getCurrentMediaItemIndex();
    }

    public List<Track> queue() {
        List<Track> tracks = new ArrayList<>();
        for (MediaItem item : items()) tracks.add(Track.fromItem(item));
        return tracks;
    }

    private List<MediaItem> items() {
        List<MediaItem> items = new ArrayList<>();
        int count = controller == null ? 0
                : controller.getMediaItemCount();
        for (int i = 0; i < count; i++) {
            items.add(controller.getMediaItemAt(i));
        }
        return items;
    }

    // -------------------------------------------------- comandos

    public void play(List<Track> tracks, int index) {
        play(tracks, index, 0);
    }

    /** A posicao vai logo com a fila: um salto pedido antes de o
     *  ficheiro estar aberto podia perder-se. */
    void play(List<Track> tracks, int index, long positionMs) {
        if (tracks.isEmpty()) return;
        List<MediaItem> items = new ArrayList<>();
        for (int i = 0; i < tracks.size(); i++) {
            items.add(tracks.get(i).toItem(i));
        }
        boolean shuffled = settings.shuffled();
        List<MediaItem> order = shuffled
                ? QueueOrder.shuffle(items, index, new Random()) : items;
        with(c -> {
            c.setMediaItems(order, shuffled ? 0 : index,
                    positionMs);
            c.prepare();
            c.play();
        });
    }

    public void playShuffled(List<Track> tracks) {
        if (tracks.isEmpty()) return;
        settings.setShuffled(true);
        play(tracks, new Random().nextInt(tracks.size()));
    }

    public void toggle() {
        with(c -> {
            if (isPlaying()) {
                c.pause();
                return;
            }
            if (c.getPlaybackState() == Player.STATE_IDLE) c.prepare();
            if (c.getPlaybackState() == Player.STATE_ENDED) {
                c.seekToDefaultPosition();
            }
            c.play();
        });
    }

    /** Corre depois dos comandos ja pedidos. */
    public void whenReady(Runnable action) { with(c -> action.run()); }

    /** Outro leitor da app vai tocar. */
    public void pause() {
        if (controller != null) controller.pause();
    }

    public void next() {
        with(c -> {
            c.seekToNextMediaItem();
            if (c.getPlaybackState() == Player.STATE_IDLE) c.prepare();
        });
    }

    public void previous() {
        with(c -> {
            c.seekToPrevious();
            if (c.getPlaybackState() == Player.STATE_IDLE) c.prepare();
        });
    }

    public void skipTo(int index) {
        with(c -> {
            c.seekToDefaultPosition(index);
            c.prepare();
            c.play();
        });
    }

    public void seekTo(long positionMs) {
        with(c -> c.seekTo(positionMs));
    }

    public void setSpeed(float speed) {
        with(c -> c.setPlaybackSpeed(speed));
    }

    public void cycleRepeat() {
        with(c -> c.setRepeatMode(
                c.getRepeatMode() == Player.REPEAT_MODE_OFF
                        ? Player.REPEAT_MODE_ALL
                        : c.getRepeatMode() == Player.REPEAT_MODE_ALL
                                ? Player.REPEAT_MODE_ONE
                                : Player.REPEAT_MODE_OFF));
    }

    /** Baralha (ou repoe) a volta da musica atual, sem a parar. */
    public void toggleShuffle() {
        boolean on = !settings.shuffled();
        settings.setShuffled(on);
        with(c -> {
            List<MediaItem> items = items();
            int current = c.getCurrentMediaItemIndex();
            if (items.size() < 2) {
                listener.onPlaybackChanged();
                return;
            }
            MediaItem playing = items.get(current);
            List<MediaItem> order = on
                    ? QueueOrder.shuffle(items, current, new Random())
                    : QueueOrder.restore(items, Track::ordOf);
            int at = 0;
            while (order.get(at) != playing) at++;
            c.removeMediaItems(current + 1, items.size());
            c.removeMediaItems(0, current);
            c.addMediaItems(1, order.subList(at + 1, order.size()));
            c.addMediaItems(0, order.subList(0, at));
        });
    }

    public void playNext(Track track) { insert(track, true); }

    public void enqueue(Track track) { insert(track, false); }

    private void insert(Track track, boolean next) {
        with(c -> {
            int last = -1;
            for (MediaItem item : items()) {
                last = Math.max(last, Track.ordOf(item));
            }
            int count = c.getMediaItemCount();
            c.addMediaItem(next && count > 0
                            ? c.getCurrentMediaItemIndex() + 1 : count,
                    track.toItem(last + 1));
            if (count == 0) c.prepare();
        });
    }

    public void move(int from, int to) {
        if (from == to) return;
        with(c -> c.moveMediaItem(from, to));
    }

    public void remove(int index) {
        with(c -> c.removeMediaItem(index));
    }

    /** O ficheiro foi reescrito com outro titulo, artista ou capa. */
    public void replace(Track track) {
        if (controller == null) return;
        List<MediaItem> items = items();
        for (int i = 0; i < items.size(); i++) {
            if (!items.get(i).mediaId.equals(track.id)) continue;
            controller.replaceMediaItem(i,
                    track.toItem(Track.ordOf(items.get(i))));
        }
        // A que esta a tocar tem de abrir o ficheiro novo: o som
        // mudou de sitio e um salto cairia no lugar errado.
        if (isCurrent(track) && controller.getPlaybackState()
                != Player.STATE_IDLE) {
            long position = controller.getCurrentPosition();
            controller.stop();
            controller.seekTo(position);
            controller.prepare();
        }
    }

    /** Ficheiro eliminado: sai da fila onde estiver. */
    public void removeAll(Collection<Track> tracks) {
        if (controller == null) return;
        List<Track> queue = queue();
        for (int i = queue.size() - 1; i >= 0; i--) {
            if (tracks.contains(queue.get(i))) {
                controller.removeMediaItem(i);
            }
        }
    }

    public void stop() {
        with(c -> {
            c.stop();
            c.clearMediaItems();
        });
    }
}
