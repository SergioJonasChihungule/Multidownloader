package com.sergio.multidownload.utils;

import com.sergio.multidownload.models.DownloadJob;

/** Log de tempos por fase do download. Extraido de YtDlpService sem mudar comportamento. */
public final class DownloadLog {
    private DownloadLog() {}

    // Tempos por fase no logcat (tag MultiDownloader): onde um
    // ficheiro pequeno perde minutos ve-se aqui, sem adivinhar.
    public static void phaseLog(DownloadJob job, String phase) {
        if (job.t0 > 0) {
            job.addPhase(phase, System.currentTimeMillis() - job.t0);
            android.util.Log.i("MultiDownloader", "dl=" + job.downloadId
                    + " " + phase + " t="
                    + (System.currentTimeMillis() - job.t0) + "ms");
        }
    }
}
