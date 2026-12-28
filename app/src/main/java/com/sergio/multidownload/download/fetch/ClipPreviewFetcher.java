package com.sergio.multidownload.download.fetch;

import com.sergio.multidownload.download.fetch.SizeFetcher;

import com.sergio.multidownload.models.ClipPreviewCallback;
import com.sergio.multidownload.services.CookieHelper;
import com.sergio.multidownload.services.YtDlpRuntime;
import com.sergio.multidownload.utils.ThumbnailUtils;
import com.sergio.multidownload.utils.UrlUtils;
import com.sergio.multidownload.utils.Watchdog;
import android.content.Context;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import java.io.File;

/** Pre-visualizacao do trecho (titulo/duracao/stream). Extraido de YtDlpService sem mudar comportamento. */
public final class ClipPreviewFetcher {
    private ClipPreviewFetcher() {}

    // Pre-visualizacao ja resolvida (pre-carregada pelo dialogo
    // de opcoes quando a duracao passa de 4 min): abrir o
    // trecho nao espera por extraccao nenhuma.
    private static volatile String previewKey;
    private static volatile String previewTitle;
    private static volatile long previewDurationMs;
    private static volatile String previewStream;
    private static volatile String previewFallback;
    private static volatile java.util.Map<String, String> previewHeaders;
    private static volatile long previewOffsetMs =
            Long.MIN_VALUE;
    private static volatile long previewAt;
    // Extraccao em curso por link: pre-carregamento do dialogo
    // + abertura do trecho + retry lancavam 2-3 extraccoes a
    // competir (CPU/rede) e a pre-visualizacao falhava/demorava.
    private static final java.util.Map<String,
            java.util.List<ClipPreviewCallback>> IN_FLIGHT =
            new java.util.HashMap<>();

    public static void fetchClipPreview(Context context, String url,
                                        String cookies,
                                        ClipPreviewCallback callback) {
        fetchClipPreview(context, url, cookies, callback, false);
    }

    public static void fetchClipPreview(Context context, String url,
                                        String cookies,
                                        ClipPreviewCallback callback,
                                        boolean forceFresh) {
        if (cookies == null || cookies.trim().isEmpty()) {
            cookies = CookieHelper.sessionCookies(url);
        }
        final String sessionCookies = cookies;
        final String key = UrlUtils.canonicalSizesKey(url);
        if (!forceFresh && key != null && key.equals(previewKey)
                && System.currentTimeMillis() - previewAt
                        < SizeFetcher.INFO_MAX_AGE_MS) {
            String title = previewTitle;
            long duration = previewDurationMs;
            String stream = previewStream;
            String fallback = previewFallback;
            java.util.Map<String, String> headers = previewHeaders;
            long offset = previewOffsetMs;
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .post(() -> callback.onPreview(title, duration,
                            stream, fallback, headers, offset));
            return;
        }
        // forceFresh (stream anterior falhou/403) nao pode
        // juntar-se a extraccao antiga em curso: receberia o
        // mesmo stream mau e ja nao haveria nova tentativa.
        final String flightKey = key == null ? null
                : forceFresh ? key + "|fresh" : key;
        synchronized (IN_FLIGHT) {
            java.util.List<ClipPreviewCallback> waiting =
                    flightKey == null ? null : IN_FLIGHT.get(flightKey);
            if (waiting != null) {
                waiting.add(callback);
                return;
            }
            if (flightKey != null) {
                java.util.List<ClipPreviewCallback> list =
                        new java.util.ArrayList<>();
                list.add(callback);
                IN_FLIGHT.put(flightKey, list);
            }
        }
        new Thread(() -> {
            String title = "";
            long durationMs = 0;
            String stream = null;
            String fallback = null;
            java.util.Map<String, String> headers = null;
            long offsetMs = Long.MIN_VALUE;
            try {
                String out = null;
                if (!forceFresh && hasFreshInfo(key)) {
                    out = readInfoCache(context);
                }
                if (!forceFresh && out == null && key != null
                        && key.equals(SizeFetcher.sizesInFlightUrl)) {
                    // Dialogo de opcoes ainda a extrair este link:
                    // esperar por essa extraccao em vez de lancar
                    // outra a competir; depois ler do cache.
                    long waitUntil = System.currentTimeMillis() + 5000;
                    while (key.equals(SizeFetcher.sizesInFlightUrl)
                            && !key.equals(SizeFetcher.cachedInfoKey)
                            && System.currentTimeMillis() < waitUntil) {
                        try { Thread.sleep(200); }
                        catch (InterruptedException e) { break; }
                    }
                    if (key.equals(SizeFetcher.cachedInfoKey)) {
                        out = readInfoCache(context);
                    }
                }
                // Clientes por ordem de utilidade para o
                // LEITOR de reserva, nao para download:
                // web_safari da HLS reproduzivel no MediaPlayer;
                // o cliente por omissao com cookies cobre
                // idade/login; android_vr so no fim, porque os
                // URLs directos dele davam 403/SABR no leitor
                // (era a 1a tentativa e envenenava a reserva).
                // Prazo total: as tentativas sequenciais sem
                // limite somavam mais de um minuto de spinner.
                PreviewData data = new PreviewData();
                long deadline = System.currentTimeMillis() + 20000;
                boolean yt = UrlUtils.isYouTubeUrl(url);
                boolean hasCookies = sessionCookies != null
                        && !sessionCookies.isEmpty();
                if (out != null) {
                    data.merge(new org.json.JSONObject(out), key);
                }
                // Stream em cache directo googlevideo nao chega:
                // uma tentativa web_safari para o trocar por HLS.
                boolean upgradeOnly = data.hasStream();
                if (yt && !data.hasReliableStream()) {
                    String[][] attempts = {
                            {"web_safari", null},
                            {null, hasCookies ? sessionCookies : null},
                            {"android_vr", null},
                    };
                    for (int i = 0; i < attempts.length
                            && !data.hasReliableStream(); i++) {
                        if (upgradeOnly && i > 0) break;
                        if (i > 0 && System.currentTimeMillis()
                                > deadline && data.durationMs > 0) {
                            break;
                        }
                        YtDlpRuntime.ensureYtDlpInit(context);
                        String attemptOut = extractJsonClient(
                                context, url, attempts[i][1],
                                attempts[i][0]);
                        if (attemptOut != null) {
                            if (attempts[i][0] == null) {
                                SizeFetcher.writeInfoCache(
                                        context, key, attemptOut);
                            }
                            data.merge(new org.json.JSONObject(
                                    attemptOut), key);
                        }
                    }
                } else if (!yt && out == null) {
                    YtDlpRuntime.ensureYtDlpInit(context);
                    String attemptOut = extractJson(context, url,
                            sessionCookies, false, hasCookies);
                    if (attemptOut == null && hasCookies
                            && System.currentTimeMillis() <= deadline) {
                        // Cookies de sessao expirados partem a
                        // extraccao em alguns sites: sem eles.
                        attemptOut = extractJson(context, url,
                                null, false, false);
                    }
                    if (attemptOut != null) {
                        SizeFetcher.writeInfoCache(
                                context, key, attemptOut);
                        data.merge(new org.json.JSONObject(
                                attemptOut), key);
                    } else if (hasFreshInfo(key)) {
                        // Extraccao nova falhou (rede fraca, site a
                        // limitar pedidos): a do dialogo de opcoes
                        // ainda serve. Antes ia fora e ficava preto.
                        String saved = readInfoCache(context);
                        if (saved != null) {
                            data.merge(new org.json.JSONObject(
                                    saved), key);
                        }
                    }
                }
                title = data.title;
                durationMs = data.durationMs;
                stream = data.stream;
                fallback = data.fallback;
                headers = data.headers;
                // Extraccao falhou: duracao/titulo ja conhecidos
                // do dialogo de opcoes servem a timeline na mesma
                // (nunca tempos 0:00 com duracao conhecida).
                if (durationMs <= 0) {
                    long known = SizeFetcher.durationSecondsFor(url);
                    if (known > 0) durationMs = known * 1000;
                }
                if (title.isEmpty()
                        && SizeFetcher.cachedTitle != null
                        && key != null
                        && key.equals(SizeFetcher.cachedDurationKey)) {
                    title = SizeFetcher.cachedTitle;
                }
                // Live: fonte fixa com todo o historico
                // disponivel (ideia do prototipo), em vez do
                // stream dinamico so com a janela recente.
                // O dinamico fica como reserva se a fixa
                // falhar no leitor; falha a construir nao
                // muda nada do comportamento anterior.
                if (data.liveInfo != null) {
                    com.sergio.multidownload.download.clip
                            .LivePreviewSource.Result fixed =
                            com.sergio.multidownload.download
                                    .clip.LivePreviewSource
                                    .prepare(context, url,
                                            sessionCookies,
                                            data.liveInfo,
                                            durationMs);
                    if (fixed != null) {
                        if (fallback == null
                                || fallback.isEmpty()) {
                            fallback = stream;
                        }
                        stream = fixed.stream;
                        headers = fixed.headers;
                        offsetMs = fixed.offsetMs;
                    }
                }
            } catch (Throwable ignored) {
                // Nem OutOfMemoryError da fonte fixa pode
                // fechar a app: entrega o que ja havia.
                android.util.Log.i("MultiDownloader",
                        "pre-visualizacao falhou: " + ignored);
            }
            final String fTitle = title;
            final long fDuration = durationMs;
            final String fStream = stream;
            final String fFallback = fallback;
            final java.util.Map<String, String> fHeaders = headers;
            final long fOffset = offsetMs;
            if (key != null && fDuration > 0
                    && fStream != null && !fStream.isEmpty()) {
                previewTitle = fTitle;
                previewDurationMs = fDuration;
                previewStream = fStream;
                previewFallback = fFallback;
                previewHeaders = fHeaders;
                previewOffsetMs = fOffset;
                previewAt = System.currentTimeMillis();
                previewKey = key;
            }
            java.util.List<ClipPreviewCallback> waiting;
            synchronized (IN_FLIGHT) {
                waiting = flightKey == null ? null
                        : IN_FLIGHT.remove(flightKey);
            }
            if (waiting == null) {
                waiting = java.util.Collections
                        .singletonList(callback);
            }
            final java.util.List<ClipPreviewCallback> targets =
                    waiting;
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .post(() -> {
                        for (ClipPreviewCallback cb : targets) {
                            cb.onPreview(fTitle, fDuration,
                                    fStream, fFallback, fHeaders,
                                    fOffset);
                        }
                    });
        }).start();
    }

    private static boolean hasFreshInfo(String key) {
        return key != null && key.equals(SizeFetcher.cachedInfoKey)
                && System.currentTimeMillis() - SizeFetcher.cachedInfoAt
                        < SizeFetcher.INFO_MAX_AGE_MS;
    }

    /** Ultima extraccao guardada, ou null. */
    private static String readInfoCache(Context context)
            throws java.io.IOException {
        synchronized (SizeFetcher.INFO_CACHE_LOCK) {
            File file = new File(context.getCacheDir(),
                    "vd-info-cache.json");
            if (!file.isFile() || file.length() == 0) return null;
            return new String(java.nio.file.Files
                    .readAllBytes(file.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    /** Resultado parcial fundido de varias extraccoes: o
     *  titulo/duracao da 1a servem mesmo se o stream
     *  reproduzivel so vier de um cliente seguinte. */
    private static final class PreviewData {
        String title = "";
        long durationMs;
        String stream;
        String fallback;
        java.util.Map<String, String> headers;
        // Info da live (a mais recente fundida), para a
        // fonte fixa de pre-visualizacao.
        org.json.JSONObject liveInfo;

        boolean hasStream() {
            return stream != null && !stream.isEmpty();
        }

        /** Directo googlevideo nao e fiavel no MediaPlayer
         *  (403/SABR); HLS ou outro anfitriao, sim. */
        boolean hasReliableStream() {
            // HLS e manifesto DASH (.mpd, DashMediaSource no
            // ExoPlayer) sao fiaveis; directo googlevideo
            // nao (403/SABR).
            return hasStream()
                    && !(stream.contains("googlevideo.com")
                            && !stream.contains(".m3u8")
                            && !stream.contains(".mpd"));
        }

        void merge(org.json.JSONObject raw, String key) {
            org.json.JSONObject info = playableInfo(raw);
            com.sergio.multidownload.utils.LiveInfo
                    .remember(key, info);
            if (com.sergio.multidownload.utils.LiveInfo
                    .isLive(info)) {
                liveInfo = info;
            }
            // Stream da live para o download comecar directo
            // nele, sem voltar a extrair (ver LiveStreamCache).
            com.sergio.multidownload.download.clip
                    .LiveStreamCache.remember(key, info);
            if (title.isEmpty()) {
                title = info.optString("title", "");
            }
            if (durationMs <= 0) {
                durationMs = durationMsOf(info);
            }
            if (!title.isEmpty()) SizeFetcher.cachedTitle = title;
            if (durationMs > 0 && key != null) {
                SizeFetcher.cachedDuration = durationMs / 1000;
                SizeFetcher.cachedDurationKey = key;
            }
            String thumb = ThumbnailUtils.bestThumbnail(info);
            if (!thumb.isEmpty()) SizeFetcher.cachedThumb = thumb;
            String[] streams = previewStreamUrls(info);
            boolean upgrade = hasStream() && !hasReliableStream()
                    && streams[0] != null
                    && (streams[0].contains(".m3u8")
                            || streams[0].contains(".mpd"));
            if ((!hasStream() || upgrade)
                    && streams[0] != null
                    && !streams[0].isEmpty()) {
                if (upgrade && (streams[1] == null
                        || streams[1].isEmpty())) {
                    streams[1] = stream;
                }
                stream = streams[0];
                fallback = streams[1];
                headers = previewHeaders(info, stream);
            }
        }
    }

    // Formatos progressivos (video+som) directos para o
    // leitor: leve primeiro (<=480p, arranca depressa e
    // poupa dados) e um de reserva de outra natureza; 720p
    // so se nao houver mais nada. DASH (.mpd) nao serve.
    public static String[] previewStreamUrls(org.json.JSONObject info) {
        java.util.List<org.json.JSONObject> candidates =
                new java.util.ArrayList<>();
        org.json.JSONArray formats = info.optJSONArray("formats");
        if (formats != null) {
            for (int i = 0; i < formats.length(); i++) {
                org.json.JSONObject f = formats.optJSONObject(i);
                if (f == null) continue;
                // HLS serve ao MediaPlayer (seek incluido);
                // DASH (.mpd) nao.
                String protocol = f.optString("protocol", "")
                        .toLowerCase(java.util.Locale.ROOT);
                if (protocol.contains("dash")
                        || f.optString("url", "")
                                .toLowerCase(java.util.Locale.ROOT)
                                .contains(".mpd")) {
                    continue;
                }
                boolean unknown = PreviewPair.unknownCodecs(f);
                if ((!unknown
                        && ("none".equals(f.optString("vcodec", "none"))
                        || "none".equals(f.optString("acodec", "none"))))
                        || !f.optString("url", "").startsWith("http")
                        || f.optBoolean("is_drm", false)
                        || f.optBoolean("has_drm", false)
                        || "mhtml".equals(f.optString("ext", ""))) {
                    continue;
                }
                candidates.add(f);
            }
        }
        candidates.sort((a, b) -> {
            int ha = previewHeight(a);
            int hb = previewHeight(b);
            int sa = previewScore(ha, "mp4".equals(a.optString("ext", "")),
                    isHls(a), isGoogleVideo(a));
            int sb = previewScore(hb, "mp4".equals(b.optString("ext", "")),
                    isHls(b), isGoogleVideo(b));
            return Integer.compare(sb, sa);
        });
        String best = candidates.isEmpty() ? null
                : candidates.get(0).optString("url", "");
        // Reserva de outra natureza (HLS<->directo): se o
        // melhor falhar por protocolo/403, o seguinte da
        // mesma lista tende a falhar da mesma maneira.
        String fallback = null;
        boolean bestHls = !candidates.isEmpty()
                && isHls(candidates.get(0));
        for (int i = 1; i < candidates.size(); i++) {
            String u = candidates.get(i).optString("url", "");
            if (!u.isEmpty() && !u.equals(best)
                    && isHls(candidates.get(i)) != bestHls) {
                fallback = u;
                break;
            }
        }
        if (fallback == null) {
            for (int i = 1; i < candidates.size(); i++) {
                String u = candidates.get(i).optString("url", "");
                if (!u.isEmpty() && !u.equals(best)) {
                    fallback = u;
                    break;
                }
            }
        }
        // Video e som separados (Facebook e outros): tocados
        // juntos. Sem isto, um video so com estes formatos
        // ficava sem pre-visualizacao nenhuma.
        // Num direto o ficheiro ainda cresce: fica o manifesto.
        String pair = isYouTubeInfo(formats)
                || com.sergio.multidownload.utils.LiveInfo.isLive(info)
                ? null : PreviewPair.choose(formats);
        if (pair != null) {
            if (best == null || best.isEmpty()) best = pair;
            else if (fallback == null) fallback = pair;
        }
        // Manifesto DASH (manifest_url dos formatos, ou URL
        // .mpd): pre-visualizacao no ExoPlayer via
        // DashMediaSource, como no prototipo. So entra se
        // nao houver HLS/progressivo fiavel -- HLS provado
        // nao se troca por manifesto as cegas.
        String manifest = null;
        if (formats != null) {
            for (int i = 0; i < formats.length(); i++) {
                org.json.JSONObject f = formats.optJSONObject(i);
                if (f == null) continue;
                String m = f.optString("manifest_url", "");
                if (m.startsWith("http")) { manifest = m; break; }
                String u = f.optString("url", "");
                if (u.startsWith("http") && u.toLowerCase(
                        java.util.Locale.ROOT).contains(".mpd")) {
                    manifest = u;
                    break;
                }
            }
        }
        boolean bestReliable = best != null && !best.isEmpty()
                && !(best.contains("googlevideo.com")
                        && !best.contains(".m3u8"));
        if (manifest != null && !bestReliable) {
            if (best != null && !best.isEmpty()
                    && (fallback == null || fallback.isEmpty())) {
                fallback = best;
            }
            best = manifest;
        }
        if (best == null || best.isEmpty()) {
            String direct = info.optString("url", "");
            if (direct.startsWith("http")
                    && !direct.toLowerCase(java.util.Locale.ROOT)
                            .contains(".mpd")) {
                best = direct;
            } else {
                best = null;
            }
        }
        return new String[] {best, fallback};
    }

    // Os separados do YouTube dao 403 fora do cliente deles; la
    // servem o HLS e a pagina.
    private static boolean isYouTubeInfo(org.json.JSONArray formats) {
        if (formats == null) return false;
        for (int i = 0; i < formats.length(); i++) {
            org.json.JSONObject f = formats.optJSONObject(i);
            if (f != null && isGoogleVideo(f)) return true;
        }
        return false;
    }

    /** Altura; a nominal nos «sd»/«hd», que nao a trazem. */
    private static int previewHeight(org.json.JSONObject f) {
        int height = f.optInt("height", 0);
        if (height > 0) return height;
        String id = f.optString("format_id", "");
        return "sd".equals(id) ? 360 : "hd".equals(id) ? 720 : 0;
    }

    private static boolean isHls(org.json.JSONObject f) {
        return f.optString("protocol", "")
                .toLowerCase(java.util.Locale.ROOT).contains("m3u8")
                || f.optString("url", "")
                        .toLowerCase(java.util.Locale.ROOT)
                        .contains(".m3u8");
    }

    private static boolean isGoogleVideo(org.json.JSONObject f) {
        return f.optString("url", "")
                .contains("googlevideo.com");
    }

    private static int previewScore(int height, boolean mp4,
                                    boolean hls,
                                    boolean googleVideo) {
        int score;
        if (height <= 0) score = 10;
        else if (height <= 480) score = 1000 + height;
        else score = 1000 - (height - 480);
        if (googleVideo) {
            // Directo googlevideo: 403/SABR frequentes no
            // MediaPlayer. HLS do mesmo video reproduz e
            // faz seek: preferir, mesmo acima de 480p.
            score += hls ? 200 : -250;
        } else {
            // Fora do YouTube o progressivo directo arranca
            // mais depressa que HLS (ex.: Facebook).
            score -= hls ? 100 : 0;
        }
        return score + (mp4 ? 50 : 0);
    }

    /** Info reproduzivel: em paginas de lista, a 1a entrada. */
    private static org.json.JSONObject playableInfo(
            org.json.JSONObject info) {
        org.json.JSONArray entries = info.optJSONArray("entries");
        if (entries != null) {
            for (int i = 0; i < entries.length(); i++) {
                org.json.JSONObject e = entries.optJSONObject(i);
                if (e != null && (durationMsOf(e) > 0
                        || e.optJSONArray("formats") != null)) {
                    return e;
                }
            }
        }
        return info;
    }

    private static long durationMsOf(org.json.JSONObject info) {
        // Live a decorrer: decorrido ate agora, nao duration
        // (vem 0/null no YouTube).
        long liveElapsed = com.sergio.multidownload.utils
                .LiveInfo.elapsedSec(info);
        if (liveElapsed > 0) return liveElapsed * 1000;
        double duration = info.optDouble("duration", 0);
        if (duration > 0) return Math.round(duration * 1000);
        String text = info.optString("duration_string", "").trim();
        if (!text.isEmpty()) {
            long total = 0;
            for (String part : text.split(":")) {
                try {
                    total = total * 60
                            + Math.round(Double.parseDouble(part));
                } catch (Exception ignored) {
                    return 0;
                }
            }
            return total * 1000;
        }
        return 0;
    }

    /** Uma extraccao dump-single-json; null se falhar. */
    private static String extractJson(Context context, String url,
                                      String cookies,
                                      boolean visionos,
                                      boolean withCookies) {
        return extractJsonClient(context, url,
                withCookies ? cookies : null,
                visionos ? "visionos" : null);
    }

    private static String extractJsonClient(Context context,
                                      String url, String cookies,
                                      String playerClient) {
        boolean visionos = "visionos".equals(playerClient);
        boolean withCookies = cookies != null
                && !cookies.isEmpty();
        java.io.File cookieFile = null;
        try {
            YoutubeDLRequest request = new YoutubeDLRequest(url);
            request.addOption("--dump-single-json");
            request.addOption("--no-playlist");
            request.addOption("--no-warnings");
            request.addOption("--no-check-formats");
            // Facebook: a pagina e o manifesto demoram mais; com
            // 5 s em rede fraca a extraccao falhava (ver
            // SizeFetcher.extractInfo).
            boolean facebook = com.sergio.multidownload.download
                    .facebook.FacebookFallback.isFacebookUrl(url);
            request.addOption("--socket-timeout",
                    facebook ? "8" : "5");
            request.addOption("--retries", "0");
            request.addOption("--extractor-retries", "0");
            if (playerClient != null) {
                request.addOption("--extractor-args",
                        "youtube:player_client=" + playerClient);
            }
            if (withCookies && cookies != null
                    && !cookies.isEmpty()) {
                cookieFile = CookieHelper.writeCookiesFile(context,
                        url, cookies, "clip");
                if (cookieFile != null) {
                    request.addOption("--cookies",
                            cookieFile.getAbsolutePath());
                }
            }
            String pid = "vd-clip-" + System.nanoTime();
            // Cliente por omissao pode levar o desafio JS.
            Watchdog.watchdog(pid,
                    playerClient != null ? 12000
                            : facebook ? 25000 : 18000);
            return YoutubeDL.getInstance()
                    .execute(request, pid, null).getOut();
        } catch (Exception fail) {
            return null;
        } finally {
            if (cookieFile != null) cookieFile.delete();
        }
    }

    // Cabecalhos do formato escolhido (UA/Referer): sem eles
    // o googlevideo responde 403 ao MediaPlayer.
    public static java.util.Map<String, String> previewHeaders(
            org.json.JSONObject info, String stream) {
        java.util.Map<String, String> headers =
                new java.util.HashMap<>();
        if (stream != null) stream = PreviewPair.video(stream);
        headers.put("User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 "
                        + "(KHTML, like Gecko) Chrome/124.0 Mobile "
                        + "Safari/537.36");
        org.json.JSONArray formats = info.optJSONArray("formats");
        if (formats != null && stream != null) {
            for (int i = 0; i < formats.length(); i++) {
                org.json.JSONObject f = formats.optJSONObject(i);
                if (f == null || !(stream.equals(f.optString("url", ""))
                        || stream.equals(
                                f.optString("manifest_url", "")))) {
                    continue;
                }
                org.json.JSONObject h = f.optJSONObject("http_headers");
                if (h != null) {
                    java.util.Iterator<String> keys = h.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        String v = h.optString(k, "");
                        if (!v.isEmpty()
                                && !"Cookie".equalsIgnoreCase(k)) {
                            headers.put(k, v);
                        }
                    }
                }
                break;
            }
        }
        if (stream != null && stream.contains("googlevideo.com")) {
            // Sem Referer/Origin o googlevideo responde 403
            // a parte dos URLs assinados.
            if (!headers.containsKey("Referer")) {
                headers.put("Referer", "https://www.youtube.com/");
            }
            if (!headers.containsKey("Origin")) {
                headers.put("Origin", "https://www.youtube.com");
            }
        }
        return headers;
    }
}
