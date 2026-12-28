package com.sergio.multidownload.music;

/** Contas da transicao suave entre duas musicas. */
public final class Fade {
    private static final float START_VOLUME = 0.5f;

    private Fade() { }

    /** Tempo em que as duas tocam juntas: o escolhido, ou menos
     *  se uma delas for curta. */
    public static long overlapMs(long chosenMs, long currentMs,
                                 long nextMs) {
        long shortest = nextMs > 0 ? Math.min(currentMs, nextMs)
                : currentMs;
        return Math.max(0, Math.min(chosenMs, shortest / 3));
    }

    /** Volume da que entra: comeca logo a ouvir-se, a metade, e
     *  sobe aos poucos ate ao normal. */
    public static float in(float progress) {
        return START_VOLUME + (1f - START_VOLUME) * curve(progress);
    }

    /** Volume da que sai: desce aos poucos ate ao silencio. */
    public static float out(float progress) {
        return 1f - curve(progress);
    }

    /** De 0 a 1 sem arranque nem chegada bruscos. */
    private static float curve(float progress) {
        double sine = Math.sin(clamp(progress) * Math.PI / 2);
        return (float) (sine * sine);
    }

    /** Quanto dos graves ja passou da que sai para a que entra:
     *  troca-se a meio, quando estao as duas a mesma altura. */
    public static float bass(float progress) {
        return curve((progress - 0.35f) / 0.3f);
    }

    public static float clamp(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}
