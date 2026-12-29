package com.sergio.multidownload.ui.clip;

import android.view.View;

/** Leitor de pre-visualizacao do trecho (pagina movel do
 *  YouTube, incorporado oficial ou stream no ExoPlayer):
 *  mesma superficie para o ClipController
 *  poder trocar de reserva sem duplicar logica. */
interface ClipPreviewPlayer {

    interface Listener {
        void onReady(long durationMs);
        void onError();
        void onState(boolean playing);
        /** So os leitores que desenham na SurfaceView do dialogo. */
        default void onVideoSize(int width, int height) { }
    }

    View view();
    boolean isReady();
    boolean isPlaying();
    /** Chegou ao fim do ficheiro: so volta a tocar com seek. */
    default boolean hasEnded() { return false; }
    long positionMs();
    void play();
    void pause();
    /** Volume 0..1 (duck do audio focus). Guardado e
     *  aplicado mesmo antes de o leitor ficar pronto. */
    void setVolume(float volume);
    /** Guardada e aplicada mesmo antes de ficar pronto. */
    void setSpeed(float speed);
    /** Ao entrar uma chamada, o Android cala de vez as saidas de som
     *  abertas: abrir outra antes de tocar durante a chamada. */
    default void reopenAudio() { }
    /** O WebView pede ele proprio o foco do audio ao tocar, e com isso
     *  tira-o ao dialogo. */
    default boolean takesFocus() { return false; }
    void seek(long ms);
    void close();
}
