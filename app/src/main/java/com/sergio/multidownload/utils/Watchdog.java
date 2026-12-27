package com.sergio.multidownload.utils;

import com.yausername.youtubedl_android.YoutubeDL;

/** Watchdog de processos yt-dlp. Extraido de YtDlpService sem mudar comportamento. */
public final class Watchdog {
    private Watchdog() {}

    // Processo yt-dlp pendurado nao pode prender nada para
    // sempre: ao fim do prazo mata-se (o execute lanca e o
    // caminho de falha trata). Sem isto, uma extraccao presa
    // segurava o semaforo de metadados e o sizesInFlight.
    public static void watchdog(String processId, long millis) {
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(millis);
                YoutubeDL.getInstance().destroyProcessById(processId);
            } catch (Exception ignored) {
            }
        });
        t.setDaemon(true);
        t.start();
    }
}
