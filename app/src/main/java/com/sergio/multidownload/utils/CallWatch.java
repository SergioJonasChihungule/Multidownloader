package com.sergio.multidownload.utils;

import android.content.Context;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;

/** Chamadas em curso, do telefone ou de apps como o WhatsApp.
 *  Durante uma chamada o Android recusa o foco do audio: quem toca
 *  em play nessa altura toca sem ele e volta a pedi-lo no fim. */
public final class CallWatch {
    /** Quem estava na chamada ainda demora a largar o foco. */
    private static final long SETTLE_MS = 1000;

    private final AudioManager audio;
    private final Runnable onEnded;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable check = this::check;
    private final AudioManager.OnModeChangedListener modeChanged =
            mode -> {
                handler.removeCallbacks(check);
                handler.postDelayed(check, SETTLE_MS);
            };
    private boolean watching;

    /** onEnded corre na thread principal, uma vez por start(). */
    public CallWatch(Context context, Runnable onEnded) {
        audio = context.getSystemService(AudioManager.class);
        this.onEnded = onEnded;
    }

    /** Chamada ja atendida; a tocar ainda nao conta. */
    public boolean inCall() {
        int mode = audio.getMode();
        return mode == AudioManager.MODE_IN_CALL
                || mode == AudioManager.MODE_IN_COMMUNICATION;
    }

    public void start() {
        if (watching) return;
        watching = true;
        audio.addOnModeChangedListener(handler::post, modeChanged);
        // Pode ter acabado mesmo agora.
        handler.postDelayed(check, SETTLE_MS);
    }

    public void stop() {
        if (!watching) return;
        watching = false;
        audio.removeOnModeChangedListener(modeChanged);
        handler.removeCallbacks(check);
    }

    private void check() {
        if (!watching || inCall()) return;
        stop();
        onEnded.run();
    }
}
