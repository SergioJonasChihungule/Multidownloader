package com.sergio.multidownload.music;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public class BassCutTest {
    private static final int RATE = 44_100;

    /** Altura (RMS) de um tom depois de passar pelo filtro. */
    private static double level(double hz, float cut) throws Exception {
        BassCut filter = new BassCut();
        filter.set(cut);
        filter.configure(new AudioProcessor.AudioFormat(RATE, 1,
                C.ENCODING_PCM_16BIT));
        filter.flush();
        ByteBuffer input = ByteBuffer.allocateDirect(RATE * 2)
                .order(ByteOrder.nativeOrder());
        for (int i = 0; i < RATE; i++) {
            input.putShort((short) Math.round(10_000
                    * Math.sin(2 * Math.PI * hz * i / RATE)));
        }
        input.flip();
        filter.queueInput(input);
        ByteBuffer output = filter.getOutput();
        assertEquals(RATE * 2, output.remaining());
        double sum = 0;
        int count = 0;
        for (int i = 0; output.hasRemaining(); i++) {
            short sample = output.getShort();
            if (i < RATE / 4) continue;
            sum += (double) sample * sample;
            count++;
        }
        return Math.sqrt(sum / count) / (10_000 / Math.sqrt(2));
    }

    @Test
    public void soTiraOsGraves() throws Exception {
        assertEquals(1, level(50, 0), 0.01);
        assertEquals(1, level(2000, 0), 0.01);
        assertTrue(level(50, 1) < 0.5);
        assertEquals(1, level(2000, 1), 0.1);
    }
}
