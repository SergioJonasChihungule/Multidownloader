package com.sergio.multidownload.music;

import java.util.Locale;

/** Curva do equalizador: ganhos em frequencias fixas, passados
 *  as bandas que cada telemovel tiver (o numero varia). */
public final class EqCurve {
    public static final int[] POINTS_HZ =
            {60, 150, 400, 1000, 2400, 6000, 15000};
    public static final float MAX_DB = 12f;

    /** Pela ordem de R.array.music_eq_presets. */
    public static final float[][] PRESETS = {
            {0, 0, 0, 0, 0, 0, 0},          // Normal
            {-1, 1, 3, 4, 3, 0, -1},        // Pop
            {5, 3, -1, -2, 1, 4, 5},        // Rock
            {3, 2, 1, 2, -1, 2, 3},         // Jazz
            {4, 3, 0, 0, 0, 2, 4},          // Classica
            {6, 5, 1, 0, 2, 3, 2},          // Danca
            {8, 6, 2, 0, 0, 0, 0},          // Graves
            {0, 0, 0, 1, 3, 5, 7},          // Agudos
            {-4, -2, 1, 5, 4, 1, -2},       // Voz
    };

    private EqCurve() { }

    /** Interpola em escala logaritmica, como se ouve. */
    public static float gainAt(float[] gains, double hz) {
        if (hz <= POINTS_HZ[0]) return gains[0];
        for (int i = 1; i < POINTS_HZ.length; i++) {
            if (hz <= POINTS_HZ[i]) {
                double from = Math.log(POINTS_HZ[i - 1]);
                double to = Math.log(POINTS_HZ[i]);
                double part = (Math.log(hz) - from) / (to - from);
                return (float) (gains[i - 1]
                        + (gains[i] - gains[i - 1]) * part);
            }
        }
        return gains[gains.length - 1];
    }

    /** Predefinicao igual a esta curva, ou -1 (personalizada). */
    public static int presetOf(float[] gains) {
        for (int p = 0; p < PRESETS.length; p++) {
            boolean same = true;
            for (int i = 0; i < gains.length; i++) {
                if (Math.abs(PRESETS[p][i] - gains[i]) > 0.05f) {
                    same = false;
                    break;
                }
            }
            if (same) return p;
        }
        return -1;
    }

    static String format(float[] gains) {
        StringBuilder out = new StringBuilder();
        for (float gain : gains) {
            if (out.length() > 0) out.append(';');
            out.append(String.format(Locale.ROOT, "%.1f", gain));
        }
        return out.toString();
    }

    static float[] parse(String text) {
        float[] gains = new float[POINTS_HZ.length];
        String[] parts = text.split(";");
        if (parts.length != gains.length) return gains;
        try {
            for (int i = 0; i < gains.length; i++) {
                gains[i] = Math.max(-MAX_DB, Math.min(MAX_DB,
                        Float.parseFloat(parts[i])));
            }
        } catch (NumberFormatException damaged) {
            return new float[POINTS_HZ.length];
        }
        return gains;
    }
}
