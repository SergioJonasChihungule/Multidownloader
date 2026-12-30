package com.sergio.multidownload.music;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public class BoosterTest {
    private static Booster booster(float factor) throws Exception {
        Booster booster = new Booster();
        booster.set(factor);
        booster.configure(new AudioProcessor.AudioFormat(44_100, 1,
                C.ENCODING_PCM_16BIT));
        booster.flush();
        return booster;
    }

    private static ByteBuffer sound(int... samples) {
        ByteBuffer buffer = ByteBuffer.allocateDirect(samples.length * 2)
                .order(ByteOrder.nativeOrder());
        for (int sample : samples) buffer.putShort((short) sample);
        buffer.flip();
        return buffer;
    }

    /** O Media3 chama sem som antes do primeiro bocado da musica. */
    @Test
    public void aceitaOBufferVazioDoMedia3() throws Exception {
        for (float factor : new float[]{1, 2}) {
            Booster booster = booster(factor);
            booster.queueInput(AudioProcessor.EMPTY_BUFFER);
            assertFalse(booster.getOutput().hasRemaining());
            booster.queueInput(sound(100, -100));
            ByteBuffer output = booster.getOutput();
            assertEquals(Math.round(100 * factor), output.getShort());
            assertEquals(Math.round(-100 * factor), output.getShort());
            assertFalse(output.hasRemaining());
        }
    }
}
