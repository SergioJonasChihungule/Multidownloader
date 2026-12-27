package com.sergio.multidownload.models;

/** Callback extraido de YtDlpService. */
// Todas as qualidades de video possiveis para o video em
// causa, ate Max 1080p (ex.: 1080/720/480/360/240/144),
// para os spinners do completo e do trecho. Tamanhos so de
// filesize real/sondado (0 = nao mostrar), alinhados por
// indice com qualities.
public interface SizeCallback {
    // complete=false: entrega progressiva (duracao primeiro,
    // depois cada tamanho conforme e descoberto); os tamanhos
    // a 0 ainda estao a ser obtidos («a obter tamanho...»).
    // complete=true: valores finais (0 = sem numero).
    void onSizes(int[] qualities, long[] videoBytes,
                 long audioBytes, long mp3Bytes, boolean complete);
}
