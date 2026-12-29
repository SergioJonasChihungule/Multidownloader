package com.sergio.multidownload.ui.download;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Estado da escolha do dialogo compacto (completo): video
 *  com todas as qualidades possiveis ate 1080p (720p preferido) ou
 *  audio MP3/M4A. Tamanhos chegam progressivamente e nunca
 *  apagam um tamanho ja conhecido. */
final class DownloadChoice {
    boolean videoSelected = true;
    boolean audioMp3 = true;
    boolean sizesComplete;
    int maxQuality;
    int selectedQuality;
    long mp3Bytes;
    long m4aBytes;

    private boolean userPickedQuality;
    // Qualidade lembrada (Repetir): pode nao ser um dos
    // niveis do spinner (trecho a 360p com niveis
    // 1080/720/480); guarda-se o pedido e o spinner mostra
    // o nivel disponivel que o satisfaz.
    private int desiredQuality;
    private final List<Integer> qualities = new ArrayList<>();
    private final Map<Integer, Long> videoBytes = new HashMap<>();

    private final int preferred;

    /** preferred: qualidade das Definicoes (720p por omissao). */
    DownloadChoice(int preferred) {
        this.preferred = preferred;
        selectedQuality = preferred;
        // Provisorio ate os formatos chegarem: fica a
        // preferida; um original mais baixo descarrega na
        // altura real pelo maxHeight.
        qualities.add(preferred);
    }

    List<Integer> qualities() {
        return qualities;
    }

    void pickQuality(int quality) {
        if (qualities.contains(quality)) {
            selectedQuality = quality;
            desiredQuality = quality;
            userPickedQuality = true;
        }
    }

    /** Qualidade de um download anterior (Repetir): fica
     *  selecionada ja, antes de os formatos chegarem, e
     *  nao e substituida pela preferencia dos 720p. */
    void rememberQuality(int quality) {
        if (quality <= 0) return;
        desiredQuality = quality;
        selectedQuality = quality;
        userPickedQuality = true;
        qualities.clear();
        qualities.add(quality);
    }

    long selectedVideoBytes() {
        Long bytes = videoBytes.get(selectedQuality);
        return bytes != null ? bytes : 0;
    }

    long selectedAudioBytes() {
        return audioMp3 ? mp3Bytes : m4aBytes;
    }

    /** true se a lista de qualidades mudou (spinner novo). */
    boolean updateSizes(int[] qs, long[] vs, long audioBytes,
                        long mp3, boolean complete) {
        if (complete) sizesComplete = true;
        if (audioBytes > 0) m4aBytes = audioBytes;
        if (mp3 > 0) mp3Bytes = mp3;
        if (qs == null || qs.length == 0 || qs[0] <= 0) {
            return false;
        }
        maxQuality = qs[0];
        List<Integer> next = new ArrayList<>();
        for (int i = 0; i < qs.length; i++) {
            if (qs[i] > 0 && !next.contains(qs[i])) {
                next.add(qs[i]);
                if (vs != null && i < vs.length && vs[i] > 0) {
                    videoBytes.put(qs[i], vs[i]);
                }
            }
        }
        if (next.isEmpty()) return false;
        boolean changed = !next.equals(qualities);
        qualities.clear();
        qualities.addAll(next);
        if (desiredQuality > 0) {
            // Pedido lembrado/escolhido: maior nivel que nao
            // passa o pedido (1080p num original de 720p
            // descarrega 720p); sem nenhum abaixo, o menor.
            int best = qualities.get(qualities.size() - 1);
            for (int quality : qualities) {
                if (quality <= desiredQuality) {
                    best = quality;
                    break;
                }
            }
            if (best != selectedQuality) changed = true;
            selectedQuality = best;
        } else if (!userPickedQuality
                || !qualities.contains(selectedQuality)) {
            selectedQuality = preferredQuality();
            userPickedQuality = false;
        }
        return changed;
    }

    private int preferredQuality() {
        // Mais proxima da preferida, empate para a maior: com
        // opcoes [1080, 360] (hd/sd do Facebook sem DASH) a
        // regra antiga «maior <= 720» escolhia o sd 360p
        // por omissao em vez do hd.
        int best = qualities.get(0);
        for (int quality : qualities) {
            int diff = Math.abs(quality - preferred);
            int bestDiff = Math.abs(best - preferred);
            if (diff < bestDiff
                    || (diff == bestDiff && quality > best)) {
                best = quality;
            }
        }
        return best;
    }
}
