package com.sergio.multidownload.music;

/** Contas de cor da capa, sem Android (testaveis). */
public final class CoverColor {
    private CoverColor() { }

    /** Media dos pixeis a pesar mais os coloridos: uma capa
     *  escura com um pormenor vermelho da vermelho, nao cinza. */
    public static int accent(int[] pixels) {
        double red = 0;
        double green = 0;
        double blue = 0;
        double total = 0;
        for (int pixel : pixels) {
            int r = (pixel >> 16) & 255;
            int g = (pixel >> 8) & 255;
            int b = pixel & 255;
            int max = Math.max(r, Math.max(g, b));
            int min = Math.min(r, Math.min(g, b));
            double weight = 1 + (max - min) * (max - min) / 64.0;
            red += r * weight;
            green += g * weight;
            blue += b * weight;
            total += weight;
        }
        if (total == 0) return 0xFF000000;
        return 0xFF000000 | (int) Math.round(red / total) << 16
                | (int) Math.round(green / total) << 8
                | (int) Math.round(blue / total);
    }

    /** part 0 = base, 1 = over. */
    public static int blend(int base, int over, float part) {
        int out = 0xFF;
        for (int shift = 16; shift >= 0; shift -= 8) {
            int from = (base >> shift) & 255;
            int to = (over >> shift) & 255;
            out = out << 8 | Math.round(from + (to - from) * part);
        }
        return out;
    }
}
