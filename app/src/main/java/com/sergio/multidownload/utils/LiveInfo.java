package com.sergio.multidownload.utils;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Live a decorrer: deteccao e tempo decorrido.
 *
 *  Numa live o yt-dlp nao entrega duracao final (YouTube:
 *  duration null/0, lengthSeconds "0"); sem isto o dialogo
 *  mostrava «Duracao desconhecida» e o Trecho nunca ficava
 *  disponivel. O que existe e o inicio (release_timestamp/
 *  timestamp, ou duration = decorrido em algumas
 *  plataformas): a «duracao» da live e o tempo decorrido
 *  ate agora, e cresce enquanto o dialogo esta aberto --
 *  por isso guarda-se o instante de inicio por link e o
 *  decorrido calcula-se a cada leitura, nunca se congela
 *  num cache de duracoes.
 *
 *  So is_live/live_status=is_live conta: was_live/post_live
 *  e uma gravacao normal (VOD) e is_upcoming ainda nao
 *  comecou, nao ha trecho para escolher. */
public final class LiveInfo {
    private LiveInfo() { }

    // chave canonica -> inicio da live (epoch s)
    private static final Map<String, Long> STARTS =
            new ConcurrentHashMap<>();
    // Chaves confirmadas em direto, mesmo sem inicio
    // conhecido: o Facebook entrega is_live sem
    // release_timestamp/timestamp e com duration vazia,
    // e antes remember() apagava a chave nesse caso --
    // isLive(url) dava false, a via directa do trecho
    // nem arrancava e o download caia na espera por
    // metadados/extraccao (preso em «A preparar»).
    private static final java.util.Set<String> LIVE_KEYS =
            ConcurrentHashMap.newKeySet();

    public static boolean isLive(org.json.JSONObject info) {
        if (info == null) return false;
        if (info.optBoolean("is_live", false)) return true;
        String status = info.optString("live_status", "");
        if ("is_live".equals(status)) return true;
        // Estado dito pelo extractor manda; so se adivinha
        // quando ele nao diz nada.
        if (!status.isEmpty() && !"null".equals(status)) {
            return false;
        }
        return isFacebookLive(info);
    }

    /** O extractor do Facebook do yt-dlp nunca preenche
     *  is_live/live_status: a live vinha como video normal,
     *  a via dos segmentos nem arrancava e o trecho ia para
     *  o --download-sections, que num manifesto de live
     *  nunca acaba (preso em «A preparar»). O sinal esta nos
     *  formatos: um video normal do Facebook e um ficheiro
     *  por faixa (SegmentBase, no maximo um fragment); so a
     *  live traz o manifesto partido em muitos segmentos. */
    private static boolean isFacebookLive(
            org.json.JSONObject info) {
        org.json.JSONArray formats =
                info.optJSONArray("formats");
        if (formats == null) return false;
        boolean facebook = info.optString("extractor_key", "")
                .startsWith("Facebook");
        for (int i = 0; i < formats.length(); i++) {
            org.json.JSONObject f = formats.optJSONObject(i);
            if (f == null || !f.optString("protocol", "")
                    .startsWith("http_dash_segments")) {
                continue;
            }
            org.json.JSONArray fragments =
                    f.optJSONArray("fragments");
            // Init + pelo menos dois segmentos.
            if (fragments == null || fragments.length() < 3) {
                continue;
            }
            if (facebook || f.optString("url", "")
                    .contains(".fbcdn.net/")) {
                return true;
            }
        }
        return false;
    }

    /** Inicio da live (epoch s), 0 se nao se souber. */
    public static long startEpochSec(org.json.JSONObject info) {
        if (info == null) return 0;
        long now = System.currentTimeMillis() / 1000;
        // Facebook: a duracao, quando vem, ja e o decorrido;
        // o timestamp e a publicacao, que numa repeticao em
        // segmentos pode ter dias.
        double known = info.optDouble("duration", 0);
        if (known > 0 && isFacebookLive(info)) {
            return now - Math.round(known);
        }
        long release = info.optLong("release_timestamp", 0);
        if (release > 0 && release <= now) return release;
        long stamp = info.optLong("timestamp", 0);
        if (stamp > 0 && stamp <= now) return stamp;
        // Algumas plataformas (ex.: Facebook) entregam a
        // duracao ja como tempo decorrido da live.
        double duration = info.optDouble("duration", 0);
        if (duration > 0) return now - Math.round(duration);
        return 0;
    }

    /** Tempo decorrido da live (s), 0 se nao for live ou o
     *  inicio for desconhecido. */
    public static long elapsedSec(org.json.JSONObject info) {
        if (!isLive(info)) return 0;
        long start = startEpochSec(info);
        if (start <= 0) return 0;
        return Math.max(0,
                System.currentTimeMillis() / 1000 - start);
    }

    /** Regista (ou limpa) o estado live deste link a partir
     *  de uma extraccao: live terminada entre aberturas do
     *  dialogo nao pode continuar a mostrar «em direto». */
    public static void remember(String key,
                                org.json.JSONObject info) {
        if (key == null || info == null) return;
        if (isLive(info)) {
            LIVE_KEYS.add(key);
            long start = startEpochSec(info);
            if (start > 0) STARTS.put(key, start);
            return;
        }
        LIVE_KEYS.remove(key);
        STARTS.remove(key);
    }

    public static void rememberStart(String key, long startEpochSec) {
        if (key != null && startEpochSec > 0) {
            LIVE_KEYS.add(key);
            STARTS.put(key, startEpochSec);
        }
    }

    public static void clear(String key) {
        if (key != null) {
            LIVE_KEYS.remove(key);
            STARTS.remove(key);
        }
    }

    public static boolean isLiveKey(String key) {
        return key != null && LIVE_KEYS.contains(key);
    }

    public static boolean isLive(String url) {
        String key = UrlUtils.canonicalSizesKey(url);
        return key != null && LIVE_KEYS.contains(key);
    }

    /** Decorrido agora (s) para este link; 0 se nao e live
     *  conhecida. Cresce entre leituras, como a live. */
    public static long elapsedSecondsFor(String url) {
        String key = UrlUtils.canonicalSizesKey(url);
        Long start = key == null ? null : STARTS.get(key);
        if (start == null) return 0;
        return Math.max(0,
                System.currentTimeMillis() / 1000 - start);
    }

    public static long startEpochFor(String url) {
        String key = UrlUtils.canonicalSizesKey(url);
        Long start = key == null ? null : STARTS.get(key);
        return start == null ? 0 : start;
    }
}
