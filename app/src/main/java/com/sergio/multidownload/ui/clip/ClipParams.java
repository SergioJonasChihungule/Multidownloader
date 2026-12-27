package com.sergio.multidownload.ui.clip;

/** Parametros de um trecho ja escolhido (ex.: Repetir nos
 *  Recentes): inicio/fim, qualidade e formato voltam
 *  pre-preenchidos ao abrir o dialogo, em vez do trecho
 *  inicial de 1:30 em video. */
public final class ClipParams {
    public final boolean audioMp3;
    public final int quality;
    public final long startMs;
    public final long endMs;

    public ClipParams(boolean audioMp3, int quality,
                      long startMs, long endMs) {
        this.audioMp3 = audioMp3;
        this.quality = quality > 0 ? quality : 1080;
        this.startMs = Math.max(0, startMs);
        this.endMs = Math.max(this.startMs, endMs);
    }

    /** Parametros guardados no registo dos Recentes, ou null
     *  se o download nao era um trecho. O audio de trecho e
     *  sempre MP3; a qualidade guardada e a altura pedida. */
    public static ClipParams fromRecord(
            org.json.JSONObject record) {
        if (record == null) return null;
        long startMs = record.optLong("clip_start", 0);
        long endMs = record.optLong("clip_end", 0);
        if (endMs <= startMs) return null;
        return new ClipParams(record.optBoolean("audio"),
                record.optInt("height", 1080), startMs, endMs);
    }

    /** Mesmos tempos, formato/qualidade novos (o utilizador
     *  mudou a escolha no dialogo de opcoes antes de abrir
     *  o recorte). */
    public ClipParams withFormat(boolean newAudioMp3,
                                 int newQuality) {
        return new ClipParams(newAudioMp3, newQuality,
                startMs, endMs);
    }
}
