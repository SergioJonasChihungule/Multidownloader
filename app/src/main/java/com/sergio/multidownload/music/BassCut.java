package com.sergio.multidownload.music;

import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.BaseAudioProcessor;
import androidx.media3.common.util.UnstableApi;

import java.nio.ByteBuffer;

/** Tira os graves de uma musica durante a transicao. Dois baixos
 *  e duas batidas ao mesmo tempo e o que soa a conflito: assim so
 *  uma das duas os tem de cada vez. Nao mexe no andamento. */
@OptIn(markerClass = UnstableApi.class)
final class BassCut extends BaseAudioProcessor {
    private static final double CUTOFF_HZ = 220;
    private static final double GLIDE_SECONDS = 0.05;

    private volatile float target;
    private float amount;
    private float glide;
    private float pole;
    /** Dois passa-baixo seguidos por canal. */
    private float[] low = new float[0];

    /** 0 = som completo, 1 = sem graves. */
    void set(float value) { target = Fade.clamp(value); }

    @Override
    protected AudioFormat onConfigure(AudioFormat input) {
        if (input.encoding != C.ENCODING_PCM_16BIT) {
            return AudioFormat.NOT_SET;
        }
        pole = (float) (1 - Math.exp(
                -2 * Math.PI * CUTOFF_HZ / input.sampleRate));
        glide = (float) (1 - Math.exp(
                -1 / (GLIDE_SECONDS * input.sampleRate)));
        return input;
    }

    @Override
    protected void onFlush() {
        low = new float[Math.max(0, inputAudioFormat.channelCount) * 2];
        amount = target;
    }

    @Override
    public void queueInput(ByteBuffer input) {
        ByteBuffer output = replaceOutputBuffer(input.remaining());
        float wanted = target;
        int channels = low.length / 2;
        while (input.hasRemaining()) {
            amount += (wanted - amount) * glide;
            if (Math.abs(wanted - amount) < 0.0005f) amount = wanted;
            for (int c = 0; c < channels; c++) {
                short sample = input.getShort();
                int at = c * 2;
                low[at] += (sample - low[at]) * pole;
                low[at + 1] += (low[at] - low[at + 1]) * pole;
                float value = sample - low[at + 1] * amount;
                output.putShort((short) Math.max(Short.MIN_VALUE,
                        Math.min(Short.MAX_VALUE, Math.round(value))));
            }
        }
        output.flip();
    }
}
