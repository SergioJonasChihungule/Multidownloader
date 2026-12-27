package com.sergio.multidownload.ui.player;

import java.util.Locale;

/** Formatacao de tempos e clamp do leitor do Cofre.
 *  Extraido de VaultPlayerController sem mudar
 *  comportamento. */
public final class PlayerFormat {

    private PlayerFormat() { }

    public static String formatTime(int ms) {
        int totalSec = Math.max(0, ms / 1000);
        int h = totalSec / 3600;
        int m = (totalSec % 3600) / 60;
        int s = totalSec % 60;
        return h > 0
                ? String.format(Locale.US, "%d:%02d:%02d", h, m, s)
                : String.format(Locale.US, "%d:%02d", m, s);
    }

    public static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
