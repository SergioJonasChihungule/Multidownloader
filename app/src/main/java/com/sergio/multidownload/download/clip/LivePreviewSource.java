package com.sergio.multidownload.download.clip;

import android.content.Context;

import com.sergio.multidownload.utils.LiveInfo;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pre-visualizacao fixa de uma live, seguindo a ideia dos
 * ficheiros que o Sergio mandou (MainActivity/ClipDialog/
 * HlsPlaylist/DashManifest do prototipo TrechoLive):
 *
 *  - YouTube/outras lives HLS: formato muxado ate 720p,
 *    playlist estendida para tras por /sq/N/ ate ao inicio
 *    da live e escrita como playlist fixa (ENDLIST) em
 *    cache, com a seleccao ancorada em hora real
 *    (PROGRAM-DATE-TIME).
 *  - Facebook: todos os manifestos candidatos sao
 *    experimentados ate um devolver mesmo um MPD (as vezes
 *    vem uma pagina web), o manifesto e estendido para
 *    tras (FBPredictedMedia/template) e escrito como MPD
 *    estatico SegmentList para o ExoPlayer.
 *  - Nos dois casos procura-se, por pesquisa binaria, o
 *    segmento mais antigo que o servidor ainda entrega e
 *    a linha do tempo comeca ai (trim), em vez de o leitor
 *    falhar ao fazer seek para tras da janela DVR.
 *
 * Antes disto a pre-visualizacao era o stream dinamico:
 * so a janela recente da live existia no leitor, por isso
 * ver o inicio de um trecho antigo (Ver inicio, arrastar
 * o marcador para tras, loop da seleccao) caia fora da
 * janela e nao mostrava o fotograma pedido, embora o
 * download ja soubesse ir buscar esses segmentos.
 *
 * Adaptacoes a app (tema/fila/uma pasta intactos): nao ha
 * PlayerView/RangeSlider novos nem servico standalone; o
 * ficheiro fixo entra no ClipExoPreview que ja existe, o
 * stream dinamico fica como reserva, o cookie da sessao
 * so vai para o manifesto em host facebook.com (nunca
 * para segmentos/fbcdn nem para o YouTube anonimo) e
 * qualquer falha devolve null para o comportamento
 * anterior assumir sem regressao.
 */
public final class LivePreviewSource {
    private LivePreviewSource() { }

    /** Stream fixo pronto para o ExoPlayer. offsetMs e o
     *  desvio entre a origem do ficheiro fixo e o relogio
     *  da linha do tempo do dialogo (0 = inicio da live):
     *  posicao no dialogo = offsetMs + posicao no leitor. */
    public static final class Result {
        public String stream;
        public Map<String, String> headers;
        public long offsetMs;
    }

    private static final int MAX_HEIGHT = 720;
    private static final int MAX_TEXT_BYTES = 8 * 1024 * 1024;
    // Historico maximo da fonte fixa por faixa (~6 h a
    // 2 s): live mais longa comeca mais tarde («disponivel
    // desde»), em vez de um MPD/playlist de dezenas de MB
    // que o ExoPlayer e a heap nao aguentam -- era a app
    // a fechar a processar o trecho do Facebook.
    private static final int MAX_PREVIEW_SEGMENTS = 12000;

    /** Constroi a fonte fixa a partir da info ja extraida
     *  pelo dialogo; null se nao der (reserva dinamica). */
    public static Result prepare(Context context, String pageUrl,
                                 String cookies,
                                 org.json.JSONObject info,
                                 long durationMs) {
        if (context == null || info == null
                || !LiveInfo.isLive(info)) {
            return null;
        }
        try {
            if (isFacebookPage(pageUrl)) {
                Result dash = prepareDash(context, pageUrl,
                        cookies, info, durationMs);
                if (dash != null) return dash;
            }
            Result hls = prepareHls(context, pageUrl, info,
                    durationMs);
            if (hls != null) return hls;
            // Fora do Facebook, manifesto DASH tambem serve
            // de fonte fixa quando nao ha HLS muxado.
            return isFacebookPage(pageUrl) ? null
                    : prepareDash(context, pageUrl, cookies,
                            info, durationMs);
        } catch (Throwable e) {
            // OutOfMemoryError incluido: fonte fixa e opcional,
            // nunca pode fechar a app; a reserva dinamica assume.
            android.util.Log.i("MultiDownloader",
                    "pre-visualizacao live fixa falhou: " + e);
            return null;
        }
    }

    // ---------- HLS (YouTube e outras lives) ----------

    private static Result prepareHls(Context context,
                                     String pageUrl,
                                     org.json.JSONObject info,
                                     long durationMs)
            throws Exception {
        org.json.JSONObject format = chooseHlsFormat(info);
        if (format == null) return null;
        String url = format.optString("url", "");
        Map<String, String> headers = headersOf(format, url,
                isFacebookPage(pageUrl));
        HlsPlaylist playlist = HlsPlaylist.fetch(url, headers);
        if (playlist == null) return null;
        if (!playlist.variants.isEmpty()
                && playlist.segments.isEmpty()) {
            HlsPlaylist.Variant variant =
                    playlist.bestVariant(MAX_HEIGHT);
            if (variant == null || variant.url == null) {
                return null;
            }
            url = variant.url;
            playlist = HlsPlaylist.fetch(url, headers);
            if (playlist == null) return null;
        }
        if (playlist.segments.isEmpty()) return null;

        long captureEndMs = System.currentTimeMillis();
        anchorHls(playlist, captureEndMs);
        HlsPlaylist.Segment first = playlist.segments.get(0);
        HlsPlaylist.Segment last = playlist.segments
                .get(playlist.segments.size() - 1);
        long lastEndMs = last.programDateMs
                + Math.round(last.durationSec * 1000);
        long targetStartMs = targetStartMs(info, durationMs,
                lastEndMs);
        if (targetStartMs <= 0) return null;
        if (first.programDateMs > targetStartMs) {
            playlist.extendBack(
                    (first.programDateMs - targetStartMs)
                            / 1000.0);
        }
        if (playlist.segments.size()
                > MAX_PREVIEW_SEGMENTS) {
            playlist.segments.subList(0,
                    playlist.segments.size()
                            - MAX_PREVIEW_SEGMENTS).clear();
        }
        final HlsPlaylist mediaPlaylist = playlist;
        int available = firstAvailableIndex(
                mediaPlaylist.segments.size(),
                i -> mediaPlaylist.segments.get(i).url, headers,
                isFacebookPage(pageUrl));
        if (available < 0) return null;
        if (available > 0) {
            playlist.segments.subList(0, available).clear();
        }
        if (playlist.segments.isEmpty()) return null;
        long originMs = playlist.segments.get(0).programDateMs;
        File file = writeCache(context, "m3u8",
                writer -> mediaPlaylist.writeStaticM3u8(writer));
        if (file == null) return null;
        Result result = new Result();
        result.stream = file.toURI().toString();
        result.headers = headers;
        result.offsetMs = originMs - targetStartMs;
        android.util.Log.i("MultiDownloader",
                "pre-visualizacao live fixa HLS: "
                        + playlist.segments.size()
                        + " segmentos, origem +" 
                        + result.offsetMs + " ms");
        return result;
    }

    /** HLS com video e som, o melhor ate 720p (como o
     *  chooseFormat do prototipo); sem nenhum ate 720p,
     *  nao se troca a pre-visualizacao leve por um stream
     *  pesado so para a fixar. */
    private static org.json.JSONObject chooseHlsFormat(
            org.json.JSONObject info) {
        org.json.JSONArray formats =
                info.optJSONArray("formats");
        if (formats == null) return null;
        org.json.JSONObject best = null;
        for (int i = 0; i < formats.length(); i++) {
            org.json.JSONObject f = formats.optJSONObject(i);
            if (f == null) continue;
            String protocol = f.optString("protocol", "")
                    .toLowerCase(Locale.ROOT);
            String url = f.optString("url", "");
            boolean hls = protocol.contains("m3u8")
                    || url.toLowerCase(Locale.ROOT)
                            .contains(".m3u8");
            int height = f.optInt("height", 0);
            if (!hls || !url.startsWith("http")
                    || "none".equals(f.optString("vcodec", "none"))
                    || "none".equals(f.optString("acodec", "none"))
                    || height <= 0 || height > MAX_HEIGHT
                    || f.optBoolean("is_drm", false)
                    || f.optBoolean("has_drm", false)) {
                continue;
            }
            if (best == null
                    || height > best.optInt("height", 0)) {
                best = f;
            }
        }
        return best;
    }

    /** Sem PROGRAM-DATE-TIME, ancora o fim da janela no
     *  instante da captura e conta para tras; com data,
     *  o relogio da playlist ja vem propagado. */
    private static void anchorHls(HlsPlaylist playlist,
                                  long captureEndMs) {
        HlsPlaylist.Segment last = playlist.segments
                .get(playlist.segments.size() - 1);
        if (last.programDateMs > 0) return;
        long clock = captureEndMs
                - Math.round(playlist.totalDurationSec() * 1000);
        for (HlsPlaylist.Segment segment : playlist.segments) {
            segment.programDateMs = clock;
            clock += Math.round(segment.durationSec * 1000);
        }
    }

    // ---------- DASH (Facebook e outras lives) ----------

    private static Result prepareDash(Context context,
                                      String pageUrl,
                                      String cookies,
                                      org.json.JSONObject info,
                                      long durationMs)
            throws Exception {
        org.json.JSONArray formats =
                info.optJSONArray("formats");
        if (formats == null) return null;
        boolean facebook = isFacebookPage(pageUrl);
        Set<String> tried = new HashSet<>();
        // Como no prototipo: experimenta todos os enderecos
        // (do ultimo para o primeiro) ate um dar mesmo o MPD.
        for (int i = formats.length() - 1; i >= 0; i--) {
            org.json.JSONObject f = formats.optJSONObject(i);
            if (f == null) continue;
            for (String candidate : new String[]{
                    f.optString("manifest_url", ""),
                    f.optString("url", "")}) {
                if (!candidate.startsWith("http")
                        || !candidate.toLowerCase(Locale.ROOT)
                                .contains(".mpd")
                        || !tried.add(candidate)) {
                    continue;
                }
                Map<String, String> headers =
                        headersOf(f, candidate, facebook);
                String xml = fetchManifest(candidate, headers,
                        cookies, facebook);
                if (xml == null) continue;
                // O live.mpd guardado do prototipo: este
                // XML ja buscado serve o download sem GET
                // nenhum antes dos segmentos (era pedir o
                // manifesto outra vez no «A preparar»).
                LiveStreamCache.rememberManifest(
                        com.sergio.multidownload.utils.UrlUtils
                                .canonicalSizesKey(pageUrl),
                        candidate, headers, xml);
                Result result = buildStaticDash(context, info,
                        durationMs, candidate, xml, headers,
                        facebook);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static Result buildStaticDash(Context context,
                                          org.json.JSONObject info,
                                          long durationMs,
                                          String manifestUrl,
                                          String xml,
                                          Map<String, String> headers,
                                          boolean facebook)
            throws Exception {
        long liveStartSec = LiveInfo.startEpochSec(info);
        DashManifest dash = DashManifest.parse(manifestUrl,
                xml, MAX_HEIGHT,
                liveStartSec > 0 ? liveStartSec * 1000 : 0);
        if (dash.video == null || dash.audio == null
                || dash.video.segments.isEmpty()
                || dash.audio.segments.isEmpty()) {
            return null;
        }
        DashManifest.Segment lastVideo = dash.video.segments
                .get(dash.video.segments.size() - 1);
        long lastEndMs = lastVideo.startMs
                + lastVideo.durationMs;
        long targetStartMs = dash.video.liveStartMs > 0
                ? dash.video.liveStartMs
                : targetStartMs(info, durationMs, lastEndMs);
        if (targetStartMs <= 0
                || dash.video.zeroMs <= 0) {
            return null;
        }
        dash.extendBack(dash.video, targetStartMs);
        dash.extendBack(dash.audio, targetStartMs);
        long floorMs = 0;
        for (DashManifest.Track track
                : new DashManifest.Track[]{
                        dash.video, dash.audio}) {
            if (track.segments.size()
                    > MAX_PREVIEW_SEGMENTS) {
                floorMs = Math.max(floorMs, track.segments
                        .get(track.segments.size()
                                - MAX_PREVIEW_SEGMENTS).startMs);
            }
        }
        if (floorMs > 0) dash.trim(floorMs);

        // Segmento mais antigo que o servidor ainda entrega,
        // por faixa; a origem e a mais tardia das duas, para
        // o leitor nao comecar num buraco de audio/video.
        int videoAt = firstAvailableIndex(
                dash.video.segments.size(),
                i -> dash.video.segments.get(i).url, headers,
                facebook);
        int audioAt = firstAvailableIndex(
                dash.audio.segments.size(),
                i -> dash.audio.segments.get(i).url, headers,
                facebook);
        if (videoAt < 0 || audioAt < 0) return null;
        long originMs = Math.max(
                dash.video.segments.get(videoAt).startMs,
                dash.audio.segments.get(audioAt).startMs);
        dash.trim(originMs);
        if (dash.video.segments.isEmpty()
                || dash.audio.segments.isEmpty()) {
            return null;
        }
        final long fixedOriginMs = originMs;
        File file = writeCache(context, "mpd",
                writer -> dash.writeStaticMpd(writer,
                        fixedOriginMs));
        if (file == null) return null;
        Result result = new Result();
        result.stream = file.toURI().toString();
        result.headers = headers;
        result.offsetMs = originMs - targetStartMs;
        android.util.Log.i("MultiDownloader",
                "pre-visualizacao live fixa DASH: "
                        + dash.video.segments.size()
                        + " segmentos video, origem +"
                        + result.offsetMs + " ms");
        return result;
    }

    /** Manifesto com cookie da sessao so em host
     *  facebook.com; pagina/recusa com sessao tenta
     *  anonimo, como no download. */
    private static String fetchManifest(String url,
                                        Map<String, String> headers,
                                        String cookies,
                                        boolean facebook) {
        Map<String, String> request = new HashMap<>(headers);
        boolean withCookie = facebook && cookies != null
                && !cookies.isEmpty() && isFacebookHost(url);
        if (withCookie) request.put("Cookie", cookies);
        String xml = fetchText(url, request);
        if (xml == null && withCookie) {
            request.remove("Cookie");
            xml = fetchText(url, request);
        }
        return xml != null && xml.contains("<MPD")
                ? xml : null;
    }

    // ---------- comum ----------

    private interface SegmentUrl {
        String at(int index);
    }

    /** Pesquisa binaria pelo primeiro segmento disponivel
     *  (ideia do history()/openDash() do prototipo). So
     *  404/410 contam como apagado: 403/rate-limit nao
     *  pode cortar a linha do tempo as cegas. -1 se nem o
     *  ultimo segmento estiver disponivel. */
    private static int firstAvailableIndex(int size,
                                           SegmentUrl urls,
                                           Map<String, String> headers,
                                           boolean facebook) {
        if (size <= 0) return -1;
        if (available(urls.at(0), headers, facebook)) return 0;
        if (!available(urls.at(size - 1), headers, facebook)) {
            return -1;
        }
        int gone = 0;
        int there = size - 1;
        while (there - gone > 1) {
            int middle = (gone + there) / 2;
            if (available(urls.at(middle), headers, facebook)) {
                there = middle;
            } else {
                gone = middle;
            }
        }
        return there;
    }

    private static boolean available(String url,
                                     Map<String, String> headers,
                                     boolean facebook) {
        for (int attempt = 0; attempt < 2; attempt++) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection)
                        new URL(url).openConnection();
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                applyHeaders(conn, headers, facebook, url);
                conn.setRequestProperty("Range", "bytes=0-0");
                int code = conn.getResponseCode();
                if (code == 200 || code == 206) return true;
                if (code == 404 || code == 410) return false;
                // Recusa que nao prova apagamento: nao cortar.
                return true;
            } catch (Exception ignored) {
                // Falha de rede: tenta mais uma vez; depois
                // nao cortar a linha do tempo por isso.
                if (attempt == 1) return true;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return true;
    }

    private static long targetStartMs(org.json.JSONObject info,
                                      long durationMs,
                                      long lastEndMs) {
        long startSec = LiveInfo.startEpochSec(info);
        if (startSec > 0) return startSec * 1000;
        if (durationMs > 0 && lastEndMs > durationMs) {
            return lastEndMs - durationMs;
        }
        long elapsed = LiveInfo.elapsedSec(info);
        if (elapsed > 0 && lastEndMs > elapsed * 1000) {
            return lastEndMs - elapsed * 1000;
        }
        return 0;
    }

    private static String fetchText(String url,
                                    Map<String, String> headers) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection)
                    new URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(15000);
            applyHeaders(conn, headers, false, url);
            if (conn.getResponseCode() != 200) return null;
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out =
                        new ByteArrayOutputStream();
                byte[] buffer = new byte[64 * 1024];
                int n;
                while ((n = in.read(buffer)) > 0) {
                    out.write(buffer, 0, n);
                    if (out.size() > MAX_TEXT_BYTES) {
                        return null;
                    }
                }
                return new String(out.toByteArray(),
                        StandardCharsets.UTF_8);
            }
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private interface CacheWriter {
        void write(java.io.Writer writer) throws Exception;
    }

    private static File writeCache(Context context,
                                   String extension,
                                   CacheWriter writer) {
        try {
            File dir = context.getCacheDir();
            // Limpeza dos fixos antigos: so servem ao dialogo
            // que os criou e os URLs assinados expiram.
            File[] old = dir.listFiles((d, name) ->
                    name.startsWith("live-preview-"));
            long cutoff = System.currentTimeMillis()
                    - 15L * 60 * 1000;
            if (old != null) {
                for (File file : old) {
                    if (file.lastModified() < cutoff) {
                        file.delete();
                    }
                }
            }
            File file = new File(dir, "live-preview-"
                    + System.nanoTime() + "." + extension);
            try (java.io.Writer out =
                         new java.io.BufferedWriter(
                                 new java.io.OutputStreamWriter(
                                         new java.io
                                                 .FileOutputStream(
                                                         file),
                                         StandardCharsets.UTF_8))) {
                writer.write(out);
            }
            return file;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Map<String, String> headersOf(
            org.json.JSONObject format, String streamUrl,
            boolean facebook) {
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent", facebook
                ? "facebookexternalhit/1.1"
                : "Mozilla/5.0 (Linux; Android 14)"
                        + " AppleWebKit/537.36 (KHTML, like Gecko)"
                        + " Chrome/124.0 Mobile Safari/537.36");
        org.json.JSONObject raw =
                format.optJSONObject("http_headers");
        if (raw != null) {
            java.util.Iterator<String> keys = raw.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if ("Cookie".equalsIgnoreCase(key)) continue;
                String value = raw.optString(key, "");
                if (!value.isEmpty()) headers.put(key, value);
            }
        }
        if (facebook) {
            // UA de browser e rate-limited nos segmentos do
            // Facebook, como no download.
            headers.put("User-Agent",
                    "facebookexternalhit/1.1");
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

    private static void applyHeaders(HttpURLConnection conn,
                                     Map<String, String> headers,
                                     boolean facebook,
                                     String url) {
        if (headers != null) {
            for (Map.Entry<String, String> e
                    : headers.entrySet()) {
                if (e.getKey() == null || e.getValue() == null) {
                    continue;
                }
                // Cookie so para facebook.com, nunca para
                // fbcdn/segmentos nem outros hosts.
                if ("Cookie".equalsIgnoreCase(e.getKey())
                        && !isFacebookHost(url)) {
                    continue;
                }
                conn.setRequestProperty(e.getKey(),
                        e.getValue());
            }
        }
        if (facebook && (isFacebookHost(url)
                || hostEndsWith(url, "fbcdn.net"))) {
            conn.setRequestProperty("User-Agent",
                    "facebookexternalhit/1.1");
        }
    }

    private static boolean isFacebookPage(String url) {
        return isFacebookHost(url)
                || hostEndsWith(url, "fb.watch")
                || hostEndsWith(url, "fb.com");
    }

    private static boolean isFacebookHost(String url) {
        return hostEndsWith(url, "facebook.com");
    }

    private static boolean hostEndsWith(String url,
                                        String domain) {
        try {
            String host = new URI(url).getHost();
            return host != null
                    && (host.equals(domain)
                            || host.endsWith("." + domain));
        } catch (Exception ignored) {
            return false;
        }
    }
}
