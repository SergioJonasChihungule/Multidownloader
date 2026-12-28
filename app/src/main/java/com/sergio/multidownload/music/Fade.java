package com.sergio.multidownload.music;

/** Contas da transicao suave entre duas musicas. */
public final class Fade {
    private Fade() { }

    /** Tempo em que as duas tocam juntas: o escolhido, ou menos
     *  se uma delas for curta. */
    public static long overlapMs(long chosenMs, long currentMs,
                                 long nextMs) {
        long shortest = nextMs > 0 ? Math.min(currentMs, nextMs)
                : currentMs;
        return Math.max(0, Math.min(chosenMs, shortest / 3));
    }

    /** Volume da que entra. Com o seno e o cosseno, a soma ouve-se
     *  sempre a mesma altura (a meio, linear parecia baixar). */
    public static float in(float progress) {
        return (float) Math.sin(clamp(progress) * Math.PI / 2);
    }

    /** Volume da que sai. */
    public static float out(float progress) {
        return (float) Math.cos(clamp(progress) * Math.PI / 2);
    }

    public static float clamp(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}
