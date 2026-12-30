package com.sergio.multidownload.music;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public class LoudnessTest {
    private static void tone(LoudnessMeter meter, int rate,
            int channels, double dbfs, int seconds) {
        float[] frame = new float[channels];
        double top = Math.pow(10, dbfs / 20);
        for (int i = 0; i < rate * seconds; i++) {
            java.util.Arrays.fill(frame, (float) (top
                    * Math.sin(2 * Math.PI * 1000 * i / rate)));
            meter.add(frame);
        }
    }

    /** EBU Tech 3341: 1 kHz estereo a -23 dBFS da -23 LUFS. */
    @Test
    public void medeComoANorma() {
        for (int rate : new int[]{44_100, 48_000}) {
            LoudnessMeter meter = new LoudnessMeter(rate, 2);
            tone(meter, rate, 2, -23, 20);
            assertEquals(-23, meter.result(), 0.1);
            LoudnessMeter mono = new LoudnessMeter(rate, 1);
            tone(mono, rate, 1, -23, 20);
            assertEquals(-23, mono.result(), 0.1);
        }
    }

    /** EBU Tech 3341, casos 3 e 4: partes baixas nao contam. */
    @Test
    public void ignoraAsPartesBaixas() {
        LoudnessMeter meter = new LoudnessMeter(48_000, 2);
        tone(meter, 48_000, 2, -72, 10);
        tone(meter, 48_000, 2, -36, 10);
        tone(meter, 48_000, 2, -23, 60);
        tone(meter, 48_000, 2, -36, 10);
        tone(meter, 48_000, 2, -72, 10);
        assertEquals(-23, meter.result(), 0.1);
    }

    @Test
    public void silencioNaoSeMexe() {
        LoudnessMeter meter = new LoudnessMeter(44_100, 2);
        assertTrue(Double.isNaN(meter.result()));
        tone(meter, 44_100, 2, -90, 5);
        assertTrue(Double.isNaN(meter.result()));
        assertEquals(0, Level.gain(meter.result()), 0);
    }

    @Test
    public void ganhoAteAoAlvo() {
        assertEquals(-6, Level.gain(-8.0), 0.001);
        assertEquals(4, Level.gain(-18.0), 0.001);
        assertEquals(9, Level.gain(-40.0), 0.001);
        assertEquals(-4, Level.gain(null), 0.001);
        assertEquals(-2.5, Level.approach(-4, 0, 250), 0.001);
        assertEquals(-4, Level.approach(-4, -4, 250), 0.001);
        assertEquals(0.5, Level.factor(-6.0206f), 0.001);
    }

    @Test
    public void medidaSoServeParaOMesmoFicheiro() {
        assertEquals(-9.5, Loudness.read("10:20 -9.5", "10:20"), 0);
        assertTrue(Loudness.read("10:20 NaN", "10:20").isNaN());
        assertNull(Loudness.read("10:20 -9.5", "10:21"));
        assertNull(Loudness.read("", "yt"));
        assertNull(Loudness.read("yt x", "yt"));
    }

    /** Maior amostra de um tom depois do reforco. */
    private static int peak(int top, float boost) throws Exception {
        Booster booster = new Booster();
        booster.set(boost);
        booster.configure(new AudioProcessor.AudioFormat(44_100, 2,
                C.ENCODING_PCM_16BIT));
        booster.flush();
        ByteBuffer input = ByteBuffer.allocateDirect(44_100 * 4)
                .order(ByteOrder.nativeOrder());
        for (int i = 0; i < 44_100; i++) {
            short sample = (short) Math.round(top
                    * Math.sin(2 * Math.PI * 440 * i / 44_100));
            input.putShort(sample).putShort(sample);
        }
        input.flip();
        booster.queueInput(input);
        ByteBuffer output = booster.getOutput();
        assertEquals(44_100 * 4, output.remaining());
        int peak = 0;
        while (output.hasRemaining()) {
            peak = Math.max(peak, Math.abs(output.getShort()));
        }
        return peak;
    }

    @Test
    public void reforcoSobeSemCortarPicos() throws Exception {
        assertEquals(32_000, peak(32_000, 1), 1);
        assertEquals(10_000, peak(5_000, 2), 5);
        assertEquals(0.97 * Short.MAX_VALUE, peak(30_000, 2), 5);
    }
}
