package com.sergio.multidownload.ui.clip;

/**
 * Tamanho esperado do trecho a partir dos tamanhos reais do
 * video inteiro descobertos pelo dialogo de opcoes.
 *
 * Video: proporcao trecho/inteiro do tamanho exacto da
 * qualidade que o download vai guardar (nunca o tamanho do
 * inteiro, nunca o de outra qualidade). E esperado («≈» no
 * dialogo): o bitrate varia ao longo do video, por isso o
 * ficheiro final pode diferir um pouco.
 *
 * MP3 192 kbps: duracao do trecho x 24 KB/s + capa/tag (a
 * parte fixa do tamanho MP3 do inteiro, que nao encolhe com
 * o trecho).
 *
 * Sem tamanho real da escolha, devolve 0: o dialogo mostra
 * «a obter tamanho...»/indisponivel, nunca um numero errado.
 */
final class ClipSizeCalculator {

    private ClipSizeCalculator() { }

    /**
     * Tamanho do inteiro na qualidade que um pedido de
     * {@code selectedQuality} guarda: a maior qualidade
     * conhecida que nao passa o pedido (pedir 1080p num video
     * de 720p guarda os 720p; pedir 720p com niveis 1080/480
     * guarda os 480p). Se nenhum nivel conhecido cabe no
     * pedido (ex.: 360p com niveis 1080/720/480), o formato
     * real nao foi sondado: 0, sem inventar a partir dos 480p.
     */
    static long fullVideoBytes(int selectedQuality,
                               int[] qualities, long[] bytes) {
        if (qualities == null || bytes == null) return 0;
        long best = 0;
        int bestQuality = 0;
        for (int i = 0; i < qualities.length; i++) {
            if (i < bytes.length && qualities[i] > 0
                    && qualities[i] <= selectedQuality
                    && qualities[i] > bestQuality) {
                bestQuality = qualities[i];
                best = bytes[i];
            }
        }
        return best;
    }

    /** Esperado do trecho em video: proporcao do inteiro. */
    static long clipVideoBytes(long fullBytes, long clipMs,
                               long fullMs) {
        if (fullBytes <= 0 || clipMs <= 0 || fullMs <= 0) return 0;
        long clip = Math.min(clipMs, fullMs);
        return Math.max(1, Math.round(
                fullBytes * (double) clip / fullMs));
    }

    /**
     * Esperado do trecho em MP3: audio pela duracao do trecho
     * mais capa/tag inteiras. A capa/tag saem do tamanho MP3
     * do inteiro (inteiro - duracao x 24 KB/s); sem esse
     * tamanho nao ha numero (a capa sozinha pode ser centenas
     * de KB e o numero sairia errado por baixo).
     */
    static long clipMp3Bytes(long fullMp3Bytes, long clipMs,
                             long fullMs) {
        if (fullMp3Bytes <= 0 || clipMs <= 0 || fullMs <= 0) {
            return 0;
        }
        long fullSeconds = Math.max(1, Math.round(fullMs / 1000.0));
        long clipSeconds = Math.max(1, Math.round(
                Math.min(clipMs, fullMs) / 1000.0));
        long coverAndTag = Math.max(4096L,
                fullMp3Bytes - fullSeconds * 24000L);
        return clipSeconds * 24000L + coverAndTag;
    }
}
