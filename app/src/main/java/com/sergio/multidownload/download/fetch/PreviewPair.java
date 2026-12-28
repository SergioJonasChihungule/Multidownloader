package com.sergio.multidownload.download.fetch;

import org.json.JSONArray;
import org.json.JSONObject;

/** Video e som em ficheiros separados, para a pre-visualizacao
 *  os tocar juntos. Viajam numa so String (video, mudanca de
 *  linha, som), que nunca aparece num URL. */
public final class PreviewPair {
    private static final char SEPARATOR = '\n';
    // Chega para escolher o trecho e poupa dados.
    private static final int MAX_HEIGHT = 480;

    private PreviewPair() { }

    public static String video(String stream) {
        int at = stream.indexOf(SEPARATOR);
        return at < 0 ? stream : stream.substring(0, at);
    }

    /** URL do som, ou null se o stream ja o traz. */
    public static String audio(String stream) {
        int at = stream.indexOf(SEPARATOR);
        return at < 0 ? null : stream.substring(at + 1);
    }

    /** Melhor par dos formatos; null se nao houver video MP4 e
     *  som M4A em ficheiros inteiros. */
    static String choose(JSONArray formats) {
        if (formats == null) return null;
        JSONObject video = null;
        JSONObject audio = null;
        for (int i = 0; i < formats.length(); i++) {
            JSONObject f = formats.optJSONObject(i);
            if (f == null || !isWholeFile(f)) continue;
            boolean hasVideo = hasCodec(f, "vcodec");
            boolean hasAudio = hasCodec(f, "acodec");
            if (hasVideo && !hasAudio
                    && "mp4".equals(f.optString("ext"))
                    && (video == null || score(f) > score(video))) {
                video = f;
            } else if (hasAudio && !hasVideo
                    && "m4a".equals(f.optString("ext"))
                    && (audio == null || f.optDouble("tbr", 0)
                            > audio.optDouble("tbr", 0))) {
                audio = f;
            }
        }
        return video == null || audio == null ? null
                : video.optString("url") + SEPARATOR
                        + audio.optString("url");
    }

    /** Formato sem codecs indicados: o «sd»/«hd» do Facebook,
     *  um MP4 com video e som. Ausente nao e «none». */
    static boolean unknownCodecs(JSONObject f) {
        return f.isNull("vcodec") && f.isNull("acodec");
    }

    private static boolean hasCodec(JSONObject f, String key) {
        return !f.isNull(key) && !"none".equals(f.optString(key));
    }

    // Manifesto partido em segmentos (diretos): nao e um ficheiro.
    private static boolean isWholeFile(JSONObject f) {
        JSONArray fragments = f.optJSONArray("fragments");
        String protocol = f.optString("protocol");
        return f.optString("url").startsWith("http")
                && (protocol.equals("https") || protocol.equals("http"))
                && (fragments == null || fragments.length() <= 1)
                && !f.optBoolean("has_drm", false);
    }

    // A maior altura ate 480p, senao a mais pequena acima; H.264
    // primeiro, que todos os telemoveis descodificam.
    private static int score(JSONObject f) {
        int height = f.optInt("height", 0);
        int score = height <= MAX_HEIGHT
                ? 10_000 + height : 10_000 - height;
        return score + (f.optString("vcodec").startsWith("avc")
                ? 100_000 : 0);
    }
}
