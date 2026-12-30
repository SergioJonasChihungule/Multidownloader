package com.sergio.multidownload.music;

import android.os.SystemClock;

import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;

import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;

/** Transicao suave: um segundo leitor prepara a musica seguinte
 *  e comeca-a enquanto a atual ainda toca. Nessa altura os dois
 *  trocam de papel e o que sai so acaba a sua musica, a baixar
 *  de volume a medida que a outra sobe. */
@OptIn(markerClass = UnstableApi.class)
final class Crossfader {
    interface Host {
        /** incoming ja tem a musica pronta: passa a ser o leitor. */
        void swap(ExoPlayer incoming, int index);
    }

    // Online, o endereco da seguinte pode demorar a obter.
    private static final long PREPARE_MS = 20_000;
    private static final long TOO_LATE_MS = 300;

    private final Supplier<ExoPlayer> factory;
    private final Function<ExoPlayer, BassCut> bass;
    /** Volume que iguala a musica deste leitor as outras. */
    private final ToDoubleFunction<ExoPlayer> level;
    private final Host host;
    private ExoPlayer spare;
    private String preparedId;
    private ExoPlayer outgoing;
    private ExoPlayer entering;
    private long startedAt;
    private long lengthMs;

    Crossfader(Supplier<ExoPlayer> factory,
               Function<ExoPlayer, BassCut> bass,
               ToDoubleFunction<ExoPlayer> level, Host host) {
        this.factory = factory;
        this.bass = bass;
        this.level = level;
        this.host = host;
    }

    boolean isRunning() { return outgoing != null; }

    /** Volume da musica atual (a que entra, durante a troca). */
    float volume() {
        return isRunning() ? Fade.in(progress()) : 1f;
    }

    private float progress() {
        return (SystemClock.elapsedRealtime() - startedAt)
                / (float) lengthMs;
    }

    /** Chamado varias vezes por segundo enquanto toca. */
    void tick(ExoPlayer active, long chosenMs, float masterVolume) {
        if (isRunning()) {
            if (progress() >= 1f) {
                finish();
            } else {
                outgoing.setVolume(Fade.out(progress()) * masterVolume
                        * (float) level.applyAsDouble(outgoing));
                float moved = Fade.bass(progress());
                bass.apply(outgoing).set(moved);
                bass.apply(entering).set(1 - moved);
            }
            return;
        }
        int next = active.getNextMediaItemIndex();
        long duration = active.getDuration();
        if (chosenMs <= 0 || duration == C.TIME_UNSET
                || next == C.INDEX_UNSET
                || next == active.getCurrentMediaItemIndex()
                || active.getRepeatMode() == Player.REPEAT_MODE_ONE) {
            forget();
            return;
        }
        long left = (long) ((duration - active.getCurrentPosition())
                / active.getPlaybackParameters().speed);
        if (left > chosenMs + PREPARE_MS) {
            forget();
            return;
        }
        MediaItem item = active.getMediaItemAt(next);
        if (!item.mediaId.equals(preparedId)) prepare(item);
        // Antes da troca: o inicio ja sai com o volume certo.
        level.applyAsDouble(spare);
        if (spare.getPlaybackState() != Player.STATE_READY) return;
        long overlap = Fade.overlapMs(chosenMs, duration,
                spare.getDuration());
        if (left > overlap || left < TOO_LATE_MS) return;
        outgoing = active;
        startedAt = SystemClock.elapsedRealtime();
        lengthMs = left;
        ExoPlayer incoming = spare;
        entering = incoming;
        spare = null;
        preparedId = null;
        host.swap(incoming, next);
    }

    private void prepare(MediaItem item) {
        if (spare == null) spare = factory.get();
        preparedId = item.mediaId;
        spare.setPlayWhenReady(false);
        // Antes de preparar: o inicio ja sai sem graves.
        bass.apply(spare).set(1);
        spare.setMediaItem(item);
        level.applyAsDouble(spare);
        spare.prepare();
    }

    /** A seguinte mudou ou a transicao foi desligada. */
    private void forget() {
        if (preparedId == null) return;
        preparedId = null;
        empty(spare);
    }

    /** Pausa, salto ou fim da transicao: a que sai cala-se. */
    void finish() {
        if (outgoing == null) return;
        bass.apply(entering).set(0);
        entering = null;
        spare = outgoing;
        outgoing = null;
        empty(spare);
    }

    private static void empty(ExoPlayer player) {
        player.stop();
        player.clearMediaItems();
    }

    void release() {
        if (spare != null) spare.release();
        if (outgoing != null) outgoing.release();
        spare = null;
        outgoing = null;
        entering = null;
    }
}
