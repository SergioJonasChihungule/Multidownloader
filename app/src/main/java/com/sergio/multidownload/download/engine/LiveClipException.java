package com.sergio.multidownload.download.engine;

/** Trecho de live do Facebook sem segmentos utilizaveis: final,
 *  a reserva do yt-dlp nao sabe cortar uma live a decorrer. */
public final class LiveClipException extends Exception {
    public LiveClipException(Throwable cause) {
        super("O Facebook não entregou os segmentos deste trecho "
                + "do direto. Tenta outra vez com Repetir ou "
                + "escolhe um trecho mais recente.", cause);
    }
}
