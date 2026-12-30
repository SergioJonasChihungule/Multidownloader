package com.sergio.multidownload.music;

import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.audio.BaseAudioProcessor;
import androidx.media3.common.util.UnstableApi;

import java.nio.ByteBuffer;

/** Sobe o volume das musicas gravadas baixas, o que o volume do
 *  leitor nao sabe fazer (so desce). Os picos que passariam do
 *  maximo baixam-se por instantes, em vez de ficarem cortados. */
@OptIn(markerClass = UnstableApi.class)
final class Booster extends BaseAudioProcessor {
    private static final float CEILING = 0.97f * Short.MAX_VALUE;
    private static final double GLIDE_SECONDS = 0.05;
    private static final double RELEASE_SECONDS = 0.15;

    private volatile float target = 1;
    private float amount = 1;
    private float limit = 1;
    private float glide;
    private float release;
    private short[] frame = new short[0];

    // -- So na thread principal: a quem se aplicou o ultimo ganho.
    String id;
    float db;
    long at;

    /** 1 = sem mexer no som. */
    void set(float factor) { target = Math.max(1, factor); }

    @Override
    protected AudioFormat onConfigure(AudioFormat input) {
        if (input.encoding != C.ENCODING_PCM_16BIT) {
            return AudioFormat.NOT_SET;
        }
        glide = pole(GLIDE_SECONDS, input.sampleRate);
        release = pole(RELEASE_SECONDS, input.sampleRate);
        return input;
    }

    private static float pole(double seconds, int rate) {
        return (float) (1 - Math.exp(-1 / (seconds * rate)));
    }

    @Override
    protected void onFlush() {
        frame = new short[Math.max(0, inputAudioFormat.channelCount)];
        amount = target;
        limit = 1;
    }

    @Override
    public void queueInput(ByteBuffer input) {
        // O Media3 tambem chama sem som, com o mesmo buffer vazio que
        // aqui serviria de saida: copia-lo para si proprio e um erro
        // que para a musica.
        if (!input.hasRemaining()) return;
        ByteBuffer output = replaceOutputBuffer(input.remaining());
        float wanted = target;
        if (wanted == 1 && amount == 1 && limit > 0.999f) {
            output.put(input);
            output.flip();
            return;
        }
        while (input.hasRemaining()) {
            amount += (wanted - amount) * glide;
            if (Math.abs(wanted - amount) < 0.0005f) amount = wanted;
            int peak = 0;
            for (int c = 0; c < frame.length; c++) {
                frame[c] = input.getShort();
                peak = Math.max(peak, Math.abs(frame[c]));
            }
            // Todos os canais por igual, para o som nao fugir para
            // um dos lados.
            limit += (1 - limit) * release;
            float loudest = peak * amount;
            if (amount > 1 && loudest * limit > CEILING) {
                limit = CEILING / loudest;
            }
            float factor = amount * limit;
            for (short sample : frame) {
                output.putShort((short) Math.max(Short.MIN_VALUE,
                        Math.min(Short.MAX_VALUE,
                                Math.round(sample * factor))));
            }
        }
        output.flip();
    }
}
