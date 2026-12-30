package com.sergio.multidownload.music;

import java.util.ArrayList;
import java.util.List;

/** Volume com que o ouvido sente uma musica, em LUFS, pela norma
 *  ITU-R BS.1770 (a que o YouTube e o Spotify tambem usam): filtra
 *  o som como o ouvido e ignora os silencios. */
final class LoudnessMeter {
    private static final double OFFSET = -0.691;
    private static final double SILENCE = -70;

    private final int rate;
    private final int channels;
    /** Amostras em 100 ms; um bloco sao quatro partes destas. */
    private final int part;
    private final double[] shelf;
    private final double[] pass;
    /** Por canal: dois valores de cada um dos dois filtros. */
    private final double[] memory;
    private final double[] parts = new double[4];
    private final List<Double> blocks = new ArrayList<>();
    private double sum;
    private int frames;
    private int ready;

    LoudnessMeter(int rate, int channels) {
        this.rate = rate;
        this.channels = channels;
        part = Math.max(1, rate / 10);
        memory = new double[channels * 4];
        double k = Math.tan(Math.PI * 1681.974450955533 / rate);
        double q = 0.7071752369554196;
        double high = Math.pow(10, 3.999843853973347 / 20);
        double band = Math.pow(high, 0.4996667741545416);
        double a0 = 1 + k / q + k * k;
        shelf = new double[]{(high + band * k / q + k * k) / a0,
                2 * (k * k - high) / a0,
                (high - band * k / q + k * k) / a0,
                2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0};
        k = Math.tan(Math.PI * 38.13547087602444 / rate);
        q = 0.5003270373238773;
        a0 = 1 + k / q + k * k;
        pass = new double[]{1, -2, 1,
                2 * (k * k - 1) / a0, (1 - k / q + k * k) / a0};
    }

    boolean fits(int rate, int channels) {
        return this.rate == rate && this.channels == channels;
    }

    /** Um instante: uma amostra (-1..1) de cada canal. */
    void add(float[] frame) {
        for (int c = 0; c < channels; c++) {
            double value = filter(shelf, c * 4, frame[c]);
            value = filter(pass, c * 4 + 2, value);
            sum += value * value;
        }
        if (++frames < part) return;
        // Mono sai pelos dois lados: soa como dois canais iguais.
        parts[ready % 4] = sum / part * (channels == 1 ? 2 : 1);
        ready++;
        sum = 0;
        frames = 0;
        if (ready >= 4) {
            blocks.add((parts[0] + parts[1] + parts[2] + parts[3]) / 4);
        }
    }

    private double filter(double[] f, int at, double in) {
        double out = f[0] * in + memory[at];
        memory[at] = f[1] * in - f[3] * out + memory[at + 1];
        memory[at + 1] = f[2] * in - f[4] * out;
        return out;
    }

    /** O som que vem a seguir e de outro ponto da musica. */
    void jump() {
        java.util.Arrays.fill(memory, 0);
        sum = 0;
        frames = 0;
        ready = 0;
    }

    /** NaN se so houver silencio. */
    double result() {
        double open = mean(power(SILENCE));
        if (Double.isNaN(open)) return open;
        return loudness(mean(Math.max(power(SILENCE), open / 10)));
    }

    private double mean(double gate) {
        double total = 0;
        int count = 0;
        for (double block : blocks) {
            if (block <= gate) continue;
            total += block;
            count++;
        }
        return count == 0 ? Double.NaN : total / count;
    }

    private static double power(double lufs) {
        return Math.pow(10, (lufs - OFFSET) / 10);
    }

    private static double loudness(double power) {
        return OFFSET + 10 * Math.log10(power);
    }
}
