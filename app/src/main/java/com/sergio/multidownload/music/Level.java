package com.sergio.multidownload.music;

/** Contas do volume igual entre musicas, em dB. */
public final class Level {
    /** Volume a que todas ficam: o do YouTube e do Spotify. */
    static final double TARGET = -14;
    /** Enquanto nao se mede: o habitual numa musica de hoje. */
    private static final double TYPICAL = -10;
    private static final float MAX_CUT = -20;
    /** Mais do que isto ja so subia o ruido de fundo. */
    private static final float MAX_BOOST = 9;
    /** Uma medida que chega com a musica a tocar nao da um salto. */
    private static final float DB_PER_SECOND = 6;

    private Level() { }

    /** lufs: null = ainda sem medida; NaN = silencio. */
    static float gain(Double lufs) {
        if (lufs == null) return (float) (TARGET - TYPICAL);
        if (lufs.isNaN()) return 0;
        return (float) Math.max(MAX_CUT,
                Math.min(MAX_BOOST, TARGET - lufs));
    }

    static float approach(float from, float to, long passedMs) {
        float step = DB_PER_SECOND * passedMs / 1000f;
        return Math.max(from - step, Math.min(from + step, to));
    }

    static float factor(float db) {
        return (float) Math.pow(10, db / 20);
    }
}
