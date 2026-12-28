package com.sergio.multidownload.music;

/** Volume da transicao suave e do fim do temporizador. */
public final class Fade {
    private Fade() { }

    /** 0..1: sobe no inicio da musica e desce no fim. */
    public static float volume(long positionMs, long durationMs,
                               long fadeMs) {
        // Musicas curtas (ou de duracao desconhecida): sem fade,
        // senao passavam a maior parte do tempo baixas.
        if (fadeMs <= 0 || durationMs < fadeMs * 4) return 1f;
        float in = positionMs / (float) fadeMs;
        float out = (durationMs - positionMs) / (float) fadeMs;
        return clamp(Math.min(in, out));
    }

    public static float clamp(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}
