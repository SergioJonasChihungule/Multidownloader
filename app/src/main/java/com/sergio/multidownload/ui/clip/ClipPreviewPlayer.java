package com.sergio.multidownload.ui.clip;

import android.view.View;

/** Leitor de pre-visualizacao do trecho (pagina movel do
 *  YouTube, incorporado oficial ou, fora daqui, stream no
 *  MediaPlayer): mesma superficie para o ClipController
 *  poder trocar de reserva sem duplicar logica. */
interface ClipPreviewPlayer {

    interface Listener {
        void onReady(long durationMs);
        void onError();
        void onState(boolean playing);
    }

    View view();
    boolean isReady();
    boolean isPlaying();
    long positionMs();
    void play();
    void pause();
    /** Volume 0..1 (duck do audio focus). Guardado e
     *  aplicado mesmo antes de o leitor ficar pronto. */
    void setVolume(float volume);
    void seek(long ms);
    void close();
}
