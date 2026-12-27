package com.sergio.multidownload.download.clip;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.utils.LiveInfo;
import com.sergio.multidownload.utils.UrlUtils;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Stream da live ja obtido ANTES do clique em baixar.
 *
 *  E a passagem que o prototipo do Sergio faz e que aqui
 *  faltava: o ClipDialog dele ja tinha o URL da playlist
 *  HLS (ou o manifesto DASH guardado) e os cabecalhos, e
 *  passava-os ao DownloadService, que comecava logo a
 *  pedir segmentos -- primeiro byte imediato, sem yt-dlp.
 *  Aqui o dialogo/pre-visualizacao ja extraiu o mesmo
 *  (SizeFetcher + ClipPreviewFetcher), mas o download
 *  deitava isso fora e voltava a extrair: espera pelos
 *  metadados (ate 8 s no trecho), re-extraccao fresca, e
 *  no torneio de vias ate duas extraccoes frescas do
 *  DASH sq= (visionos + --live-from-start, watchdog de
 *  30 s) antes de tentar o HLS que ja estava na mao.
 *  Era esse o «A preparar» longo com a velocidade ja boa.
 *
 *  Este cache guarda, por link canonico, o manifesto e
 *  as variantes HLS (altura/URL/cabecalhos) de cada
 *  extraccao de live que passa pelo dialogo, para o
 *  download comecar directo neles. URLs assinados
 *  expiram: cada variante/manifesto tem o seu instante
 *  e so serve fresco (15 min, como a info do dialogo);
 *  fora disso o torneio normal intacto assume. */
public final class LiveStreamCache {
    private LiveStreamCache() { }

    static final long MAX_AGE_MS = 15L * 60 * 1000;

    public static final class Variant {
        public int height;
        public boolean hasVideo;
        public boolean hasAudio;
        public String url;
        public Map<String, String> headers;
        public long at;
    }

    public static final class Entry {
        public volatile String title = "";
        public volatile long startEpochSec;
        public volatile String manifestUrl;
        public volatile Map<String, String> manifestHeaders;
        public volatile long manifestAt;
        // XML do manifesto ja buscado (pre-visualizacao
        // fixa): o live.mpd guardado do prototipo dele,
        // que o DownloadService lia ja no arranque sem
        // rede nenhuma antes dos segmentos. Aqui o
        // download voltava a pedir o manifesto (GET
        // sequencial, 8 s ligar + 15 s ler, as vezes
        // duas vezes: sessao e anonimo) com o XML ja
        // buscado minutos antes para a pre-visualizacao
        // -- era «A preparar» sem primeiro byte.
        public volatile String manifestXml;
        public volatile long manifestXmlAt;
        public final List<Variant> variants =
                new ArrayList<>();
        // Maior altura de video vista em qualquer formato
        // da extraccao: e o tecto real da live, para nao
        // entregar HLS 720 a quem escolheu 1080 existindo
        // 1080 noutra via.
        public volatile int maxVideoHeight;
        // Snapshot da extraccao do dialogo (o live.mpd
        // guardado do prototipo dele, aqui a info inteira):
        // o Facebook nao entrega manifest_url nem HLS --
        // entrega formatos DASH ja com fragments no JSON.
        // Sem guardar isto, a entrada nascia sem manifesto
        // nem variantes, freshFor devolvia null e a via
        // directa nem arrancava para o Facebook: caia na
        // espera por metadados/re-extraccao, preso em
        // «A preparar» (captura dele, com um download do
        // YouTube a correr ao lado a 80%).
        public volatile org.json.JSONObject info;
        public volatile long infoAt;
        // Decorrido da live NO INSTANTE da captura: a
        // janela de fragments ancora ai (o ultimo fragmento
        // acaba na captura), nao no instante do download.
        public volatile long elapsedAtCaptureSec;
    }

    private static final Map<String, Entry> ENTRIES =
            new ConcurrentHashMap<>();

    /** Regista o que uma extraccao de live trouxe. Info
     *  que ja nao e live limpa a entrada: stream de uma
     *  live terminada nao serve para o trecho seguinte. */
    public static void remember(String key,
                                org.json.JSONObject info) {
        if (key == null || info == null) return;
        if (!LiveInfo.isLive(info)) {
            ENTRIES.remove(key);
            return;
        }
        long now = System.currentTimeMillis();
        Entry entry = ENTRIES.get(key);
        if (entry == null) {
            entry = new Entry();
            ENTRIES.put(key, entry);
        }
        synchronized (entry) {
            try {
                entry.info = new org.json.JSONObject(
                        info.toString());
                entry.infoAt = now;
                double duration = info.optDouble("duration", 0);
                long start0 = LiveInfo.startEpochSec(info);
                entry.elapsedAtCaptureSec = duration > 0
                        ? Math.round(duration)
                        : start0 > 0
                                ? Math.max(0, now / 1000 - start0)
                                : 0;
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
            String title = info.optString("title", "");
            if (!title.isEmpty()) entry.title = title;
            long start = LiveInfo.startEpochSec(info);
            if (start > 0) entry.startEpochSec = start;
            org.json.JSONArray formats =
                    info.optJSONArray("formats");
            if (formats == null) return;
            for (int i = 0; i < formats.length(); i++) {
                org.json.JSONObject f =
                        formats.optJSONObject(i);
                if (f == null) continue;
                boolean hasVideo = !"none".equals(
                        f.optString("vcodec", "none"));
                boolean hasAudio = !"none".equals(
                        f.optString("acodec", "none"));
                int height = f.optInt("height", 0);
                if (hasVideo && height > entry.maxVideoHeight) {
                    entry.maxVideoHeight = height;
                }
                String manifest =
                        f.optString("manifest_url", "");
                String url = f.optString("url", "");
                if (!manifest.startsWith("http")
                        && url.startsWith("http")
                        && url.toLowerCase(java.util.Locale.ROOT)
                                .contains(".mpd")) {
                    manifest = url;
                }
                if (manifest.startsWith("http")
                        && entry.manifestAt <= now) {
                    entry.manifestUrl = manifest;
                    entry.manifestHeaders =
                            headersOf(f, manifest);
                    entry.manifestAt = now;
                }
                String protocol = f.optString("protocol", "")
                        .toLowerCase(java.util.Locale.ROOT);
                boolean hls = protocol.contains("m3u8")
                        || url.toLowerCase(java.util.Locale.ROOT)
                                .contains(".m3u8");
                if (!hls || !url.startsWith("http")
                        || !hasAudio
                        || f.optBoolean("is_drm", false)
                        || f.optBoolean("has_drm", false)) {
                    continue;
                }
                Variant variant = null;
                for (Variant v : entry.variants) {
                    if (v.height == height
                            && v.hasVideo == hasVideo) {
                        variant = v;
                        break;
                    }
                }
                if (variant == null) {
                    variant = new Variant();
                    variant.height = height;
                    variant.hasVideo = hasVideo;
                    entry.variants.add(variant);
                }
                variant.hasAudio = hasAudio;
                variant.url = url;
                variant.headers = headersOf(f, url);
                variant.at = now;
            }
        }
    }

    /** Guarda o XML do manifesto ja buscado para a
     *  pre-visualizacao (o live.mpd do prototipo): o
     *  download parseia-o sem GET nenhum antes dos
     *  segmentos. Tecto de tamanho: manifesto gigante
     *  nao fica a ocupar heap 15 min; sem ele, a via
     *  dos fragments/manifesto fresco assume. */
    public static void rememberManifest(String key,
                                        String manifestUrl,
                                        Map<String, String> headers,
                                        String xml) {
        if (key == null || manifestUrl == null
                || xml == null || xml.length() > 4_000_000
                || !xml.contains("<MPD")) {
            return;
        }
        Entry entry = ENTRIES.get(key);
        if (entry == null) {
            entry = new Entry();
            ENTRIES.put(key, entry);
        }
        long now = System.currentTimeMillis();
        synchronized (entry) {
            entry.manifestUrl = manifestUrl;
            entry.manifestHeaders = headers;
            entry.manifestAt = now;
            entry.manifestXml = xml;
            entry.manifestXmlAt = now;
        }
    }

    /** Entrada fresca para este link, ou null. */
    public static Entry freshFor(String url) {
        String key = UrlUtils.canonicalSizesKey(url);
        if (key == null) return null;
        Entry entry = ENTRIES.get(key);
        if (entry == null) return null;
        long now = System.currentTimeMillis();
        synchronized (entry) {
            boolean manifestFresh = entry.manifestUrl != null
                    && (now - entry.manifestAt < MAX_AGE_MS
                            || entry.manifestXml != null
                                    && now - entry.manifestXmlAt
                                            < MAX_AGE_MS);
            boolean variantFresh = false;
            for (Variant v : entry.variants) {
                if (now - v.at < MAX_AGE_MS) {
                    variantFresh = true;
                    break;
                }
            }
            boolean infoFresh = entry.info != null
                    && now - entry.infoAt < MAX_AGE_MS;
            return manifestFresh || variantFresh || infoFresh
                    ? entry : null;
        }
    }

    public static boolean hasFresh(String url) {
        return freshFor(url) != null;
    }

    static boolean isFresh(long at) {
        return System.currentTimeMillis() - at < MAX_AGE_MS;
    }

    private static Map<String, String> headersOf(
            org.json.JSONObject format, String streamUrl) {
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent",
                "Mozilla/5.0 (Linux; Android 14)"
                        + " AppleWebKit/537.36 (KHTML, like Gecko)"
                        + " Chrome/124.0 Mobile Safari/537.36");
        org.json.JSONObject raw =
                format.optJSONObject("http_headers");
        if (raw != null) {
            java.util.Iterator<String> keys = raw.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                // Cookie nunca: URL assinado de extraccao
                // anonima nao leva a sessao (pode ritmar/
                // recusar, como nas outras vias anonimas).
                if (key.equalsIgnoreCase("Cookie")) continue;
                String value = raw.optString(key, "");
                if (!value.isEmpty()) headers.put(key, value);
            }
        }
        if (streamUrl != null
                && streamUrl.contains("googlevideo.com")) {
            if (!headers.containsKey("Referer")) {
                headers.put("Referer",
                        "https://www.youtube.com/");
            }
            if (!headers.containsKey("Origin")) {
                headers.put("Origin",
                        "https://www.youtube.com");
            }
        }
        return headers;
    }
}
