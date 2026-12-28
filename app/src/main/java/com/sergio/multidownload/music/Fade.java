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

    /** Volume da que entra. Os dois somam sempre 1: uma so sobe
     *  o que a outra desce, sem tocarem ambas alto. */
    public static float in(float progress) {
        double sine = Math.sin(clamp(progress) * Math.PI / 2);
        return (float) (sine * sine);
    }

    /** Volume da que sai. */
    public static float out(float progress) {
        return 1f - in(progress);
    }

    /** Quanto dos graves ja passou da que sai para a que entra:
     *  troca-se a meio, quando estao as duas a mesma altura. */
    public static float bass(float progress) {
        return in((progress - 0.35f) / 0.3f);
    }

    public static float clamp(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}
