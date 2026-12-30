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

    /** As count cores mais presentes, da mais forte para a mais
     *  fraca e de tons diferentes. Faltando tons na capa,
     *  completa com versoes claras e escuras da primeira. */
    public static int[] palette(int[] pixels, int count) {
        int slots = 12;
        double[][] sums = new double[slots][4];
        for (int pixel : pixels) {
            int r = (pixel >> 16) & 255;
            int g = (pixel >> 8) & 255;
            int b = pixel & 255;
            int spread = Math.max(r, Math.max(g, b))
                    - Math.min(r, Math.min(g, b));
            if (spread < 24) continue; // cinzento: sem tom
            double weight = spread * spread;
            double[] sum = sums[(int) (hue(r, g, b) * slots) % slots];
            sum[0] += r * weight;
            sum[1] += g * weight;
            sum[2] += b * weight;
            sum[3] += weight;
        }
        int[] out = new int[count];
        int found = 0;
        double strongest = 0;
        while (found < count) {
            double[] best = sums[0];
            for (double[] sum : sums) if (sum[3] > best[3]) best = sum;
            // Um pormenor minusculo nao pinta o ecra inteiro.
            if (best[3] <= strongest * 0.08) break;
            strongest = Math.max(strongest, best[3]);
            out[found++] = vivid(best[0] / best[3],
                    best[1] / best[3], best[2] / best[3]);
            best[3] = 0;
        }
        if (found == 0) out[found++] = accent(pixels);
        for (int i = found; i < count; i++) {
            out[i] = (i - found) % 2 == 0
                    ? blend(out[0], 0xFFFFFFFF, 0.35f)
                    : blend(out[0], 0xFF000000, 0.3f);
        }
        return out;
    }

    /** O mesmo tom com luz e cor cheias: um castanho pinta o
     *  fundo de laranja em vez de o sujar. */
    private static int vivid(double r, double g, double b) {
        double max = Math.max(r, Math.max(g, b));
        double min = Math.min(r, Math.min(g, b));
        double purity = Math.max((max - min) / max, 0.75);
        int out = 0xFF;
        for (double channel : new double[]{r, g, b}) {
            double place = (channel - min) / (max - min);
            out = out << 8 | (int) Math.round(
                    255 * (1 - purity * (1 - place)));
        }
        return out;
    }

    /** 0 a 1; so para cores com tom. */
    private static double hue(int r, int g, int b) {
        int max = Math.max(r, Math.max(g, b));
        double spread = max - Math.min(r, Math.min(g, b));
        double sixth = max == r ? (g - b) / spread
                : max == g ? 2 + (b - r) / spread
                : 4 + (r - g) / spread;
        return ((sixth + 6) % 6) / 6;
    }

    /** O mais de over que o fundo aguenta com o texto legivel.
     *  Num tema escuro escurece a cor em vez de a misturar com o
     *  fundo, para nao perder o tom. */
    public static int readable(int base, int over, int text,
                               double contrast) {
        int start = luminance(text) > luminance(base)
                ? 0xFF000000 : base;
        for (int part = 90; part > 0; part -= 2) {
            int color = blend(start, over, part / 100f);
            if (contrast(color, text) >= contrast) return color;
        }
        return base;
    }

    /** Contraste WCAG, de 1 a 21. */
    static double contrast(int one, int two) {
        double a = luminance(one);
        double b = luminance(two);
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    }

    private static double luminance(int color) {
        return 0.2126 * linear((color >> 16) & 255)
                + 0.7152 * linear((color >> 8) & 255)
                + 0.0722 * linear(color & 255);
    }

    private static double linear(int channel) {
        double value = channel / 255.0;
        return value <= 0.04045 ? value / 12.92
                : Math.pow((value + 0.055) / 1.055, 2.4);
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
