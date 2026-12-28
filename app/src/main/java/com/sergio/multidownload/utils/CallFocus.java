package com.sergio.multidownload.utils;

import android.content.Context;

import androidx.annotation.OptIn;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;

import java.util.function.Supplier;

/** Foco do audio de um ExoPlayer: cede-o a uma chamada, como
 *  sempre, mas um play durante a chamada toca na mesma. */
@OptIn(markerClass = UnstableApi.class)
public final class CallFocus {
    private final Supplier<ExoPlayer> player;
    private final CallWatch call;
    private boolean ignored;

    public CallFocus(Context context, Supplier<ExoPlayer> player) {
        this.player = player;
        call = new CallWatch(context, () -> handle(true));
    }

    /** false enquanto toca durante uma chamada. */
    public boolean isHandled() { return !ignored; }

    /** Chamar antes de cada play() pedido pelo utilizador. */
    public void beforePlay() {
        if (ignored || !call.inCall()) return;
        handle(false);
        call.start();
        // Ao entrar a chamada, o Android cala as saidas de som que
        // ja existiam: preparar de novo abre outra.
        ExoPlayer current = player.get();
        int state = current.getPlaybackState();
        if (state == Player.STATE_READY
                || state == Player.STATE_BUFFERING) {
            current.stop();
            current.prepare();
        }
    }

    private void handle(boolean on) {
        ignored = !on;
        ExoPlayer current = player.get();
        if (current != null) {
            current.setAudioAttributes(
                    current.getAudioAttributes(), on);
        }
    }

    public void release() {
        call.stop();
        ignored = false;
    }
}
