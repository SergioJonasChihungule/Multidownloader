package com.sergio.multidownload.recognize;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Base64;
import java.util.zip.CRC32;

/** Impressao digital de um trecho de som, no formato do Shazam: os
 *  picos do espectro ao longo do tempo. O som em si nao da para
 *  reconstruir a partir dela.
 *  Adaptado do SongRec (GPL-3.0, Marin Moulinier) e do shazamio-core
 *  (MIT, dotX12). */
public final class Fingerprint {
    /** Amostras por segundo que o formato espera, mono 16 bits. */
    public static final int RATE = 16000;

    private static final int WINDOW = 2048;
    private static final int STEP = 128;
    private static final int BINS = WINDOW / 2 + 1;
    private static final int RING = 256;
    // Um pico so se decide com os espectros a volta ja calculados.
    private static final int DELAY = 46;
    private static final float FLOOR = 1f / 64f;
    private static final int[] NEAR_BINS = {-10, -7, -4, -3, 1, 2, 5, 8};
    private static final int[] NEAR_PASSES = {-53, -45, 165, 172, 179,
            186, 193, 200, 214, 221, 228, 235, 242, 249};
    private static final int BANDS = 4;

    private static final float[] HANN = new float[WINDOW];
    private static final float[] COS = new float[WINDOW / 2];
    private static final float[] SIN = new float[WINDOW / 2];

    static {
        for (int i = 0; i < WINDOW; i++) {
            double s = StrictMath.sin(Math.PI * (i + 1) / (WINDOW + 1));
            HANN[i] = (float) (s * s);
        }
        for (int i = 0; i < WINDOW / 2; i++) {
            COS[i] = (float) StrictMath.cos(2 * Math.PI * i / WINDOW);
            SIN[i] = (float) -StrictMath.sin(2 * Math.PI * i / WINDOW);
        }
    }

    private final float[][] spectra = new float[RING][BINS];
    private final float[][] spread = new float[RING][BINS];
    private final float[] re = new float[WINDOW];
    private final float[] im = new float[WINDOW];
    private final ByteArrayOutputStream[] peaks =
            new ByteArrayOutputStream[BANDS];
    private final int[] lastPass = new int[BANDS];

    private Fingerprint() {
        for (int i = 0; i < BANDS; i++) {
            peaks[i] = new ByteArrayOutputStream();
        }
    }

    /** samples: mono a RATE. Devolve o «data:» que o servico recebe. */
    public static String of(short[] samples) {
        Fingerprint print = new Fingerprint();
        int passes = samples.length / STEP;
        for (int pass = 0; pass < passes; pass++) {
            print.transform(samples, (pass + 1) * STEP, pass);
            print.spreadPeaks(pass);
            if (pass + 1 >= DELAY) print.findPeaks(pass + 1);
        }
        return "data:audio/vnd.shazam.sig;base64,"
                + Base64.getEncoder().encodeToString(
                        print.encode(samples.length));
    }

    /** Espectro das WINDOW amostras que acabam em end. */
    private void transform(short[] samples, int end, int pass) {
        for (int i = 0; i < WINDOW; i++) {
            int at = end - WINDOW + i;
            re[i] = at < 0 ? 0f : samples[at] * HANN[i];
            im[i] = 0f;
        }
        fft(re, im);
        float[] out = spectra[pass & (RING - 1)];
        for (int i = 0; i < BINS; i++) {
            out[i] = Math.max((re[i] * re[i] + im[i] * im[i])
                    / (1 << 17), 1e-10f);
        }
    }

    private static void fft(float[] re, float[] im) {
        for (int i = 1, j = 0; i < WINDOW; i++) {
            int bit = WINDOW >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                float t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        for (int size = 2; size <= WINDOW; size <<= 1) {
            int half = size >> 1;
            int stride = WINDOW / size;
            for (int start = 0; start < WINDOW; start += size) {
                for (int k = 0; k < half; k++) {
                    int a = start + k;
                    int b = a + half;
                    float c = COS[k * stride];
                    float s = SIN[k * stride];
                    float x = re[b] * c - im[b] * s;
                    float y = re[b] * s + im[b] * c;
                    re[b] = re[a] - x;
                    im[b] = im[a] - y;
                    re[a] += x;
                    im[a] += y;
                }
            }
        }
    }

    /** Alarga cada pico as frequencias e aos instantes vizinhos. */
    private void spreadPeaks(int pass) {
        float[] now = spread[pass & (RING - 1)];
        System.arraycopy(spectra[pass & (RING - 1)], 0, now, 0, BINS);
        for (int i = 0; i < BINS - 2; i++) {
            now[i] = Math.max(now[i], Math.max(now[i + 1], now[i + 2]));
        }
        for (int back : new int[]{1, 3, 6}) {
            float[] former = spread[(pass - back) & (RING - 1)];
            for (int i = 0; i < BINS; i++) {
                former[i] = Math.max(former[i], now[i]);
            }
        }
    }

    /** done: espectros ja calculados. */
    private void findPeaks(int done) {
        float[] now = spectra[(done - DELAY) & (RING - 1)];
        float[] around = spread[(done - 49) & (RING - 1)];
        for (int bin = 10; bin <= 1014; bin++) {
            float value = now[bin];
            if (value < FLOOR || value < around[bin - 1]) continue;
            float top = 0f;
            for (int offset : NEAR_BINS) {
                top = Math.max(top, around[bin + offset]);
            }
            if (value <= top) continue;
            for (int offset : NEAR_PASSES) {
                top = Math.max(top,
                        spread[(done + offset) & (RING - 1)][bin - 1]);
            }
            if (value > top) addPeak(done - DELAY, bin, now);
        }
    }

    private void addPeak(int pass, int bin, float[] spectrum) {
        float size = magnitude(spectrum[bin]);
        float before = magnitude(spectrum[bin - 1]);
        float after = magnitude(spectrum[bin + 1]);
        // Iguais (som muito baixo): 0/0 da NaN, que passa a 0.
        int shift = (int) ((after - before) * 32f
                / (size * 2f - before - after));
        int fineBin = (bin * 64 + shift) & 0xffff;
        int hz = (int) (fineBin * (RATE / 2f / 1024f / 64f));
        if (hz < 250 || hz > 5500) return;
        int band = hz < 520 ? 0 : hz < 1450 ? 1 : hz < 3500 ? 2 : 3;
        ByteArrayOutputStream out = peaks[band];
        if (pass - lastPass[band] >= 255) {
            out.write(0xff);
            writeShort(out, pass);
            writeShort(out, pass >> 16);
            lastPass[band] = pass;
        }
        out.write(pass - lastPass[band]);
        writeShort(out, (int) size);
        writeShort(out, fineBin);
        lastPass[band] = pass;
    }

    private static float magnitude(float power) {
        return Math.max((float) StrictMath.log(power), FLOOR)
                * 1477.3f + 6144f;
    }

    private static void writeShort(ByteArrayOutputStream out, int value) {
        out.write(value);
        out.write(value >> 8);
    }

    private byte[] encode(int samples) {
        int size = 48 + 8;
        for (ByteArrayOutputStream band : peaks) {
            if (band.size() > 0) size += 8 + padded(band.size());
        }
        ByteBuffer out = ByteBuffer.allocate(size)
                .order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(0xcafe2580);
        out.putInt(0); // CRC, no fim
        out.putInt(size - 48);
        out.putInt(0x94119c00);
        out.position(28);
        out.putInt(3 << 27); // 16 kHz
        out.position(40);
        out.putInt(samples + (int) (RATE * 0.24f));
        out.putInt((15 << 19) + 0x40000);
        out.putInt(0x40000000);
        out.putInt(size - 48);
        for (int band = 0; band < BANDS; band++) {
            byte[] data = peaks[band].toByteArray();
            if (data.length == 0) continue;
            out.putInt(0x60030040 + band);
            out.putInt(data.length);
            int start = out.position();
            out.put(data);
            out.position(start + padded(data.length));
        }
        CRC32 crc = new CRC32();
        crc.update(out.array(), 8, size - 8);
        out.putInt(4, (int) crc.getValue());
        return out.array();
    }

    private static int padded(int length) { return (length + 3) & ~3; }
}
