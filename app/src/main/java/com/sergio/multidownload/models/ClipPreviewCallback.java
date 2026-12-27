package com.sergio.multidownload.models;

/** Pre-visualizacao do trecho: titulo, duracao, stream,
 *  stream de reserva, cabecalhos que o servidor exige
 *  (UA/Referer do formato) e desvio da origem do stream
 *  face ao relogio da linha do tempo. Stream null se a
 *  fonte so tiver formatos separados/HLS.
 *  previewOffsetMs: Long.MIN_VALUE = stream dinamico (o
 *  leitor mapeia a janela); outro valor = playlist/MPD
 *  fixo de live (LivePreviewSource), posicao no dialogo
 *  = previewOffsetMs + posicao no leitor. */
public interface ClipPreviewCallback {
    void onPreview(String title, long durationMs, String streamUrl,
                   String fallbackUrl,
                   java.util.Map<String, String> headers,
                   long previewOffsetMs);
}
