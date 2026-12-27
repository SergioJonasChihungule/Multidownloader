package com.sergio.multidownload.ui.clip;

import java.util.Locale;

/** Tempo do trecho (m:ss / h:mm:ss). Extraido de
 *  ClipController sem mudar comportamento. */
public final class ClipTimeFormat {

    private ClipTimeFormat() { }

    public static String formatTime(long ms) {
        long totalSeconds = Math.max(0, Math.round(ms / 1000.0));
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        if (hours > 0) {
            return String.format(Locale.ROOT, "%d:%02d:%02d",
                    hours, minutes, seconds);
        }
        return String.format(Locale.ROOT, "%d:%02d", minutes, seconds);
    }
}
