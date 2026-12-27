package com.sergio.multidownload.download.fetch;


import com.sergio.multidownload.utils.FileUtils;

import com.sergio.multidownload.models.SizeCallback;
import com.sergio.multidownload.services.CookieHelper;
import com.sergio.multidownload.services.YtDlpRuntime;
import com.sergio.multidownload.utils.ThumbnailUtils;
import com.sergio.multidownload.utils.UrlUtils;
import com.sergio.multidownload.utils.Watchdog;
import android.content.Context;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import java.io.File;
import java.io.FileWriter;

/** Tamanhos exactos do dialogo de opcoes (cache + sondas). Extraido de YtDlpService sem mudar comportamento. */
public final class SizeFetcher {
    private SizeFetcher() {}

    public static volatile String cachedUrl;

    public static volatile String cachedTitle;

    public static volatile long cachedDuration;

    public static volatile String cachedDurationKey;

    /** Duracao conhecida deste link (s), 0 se desconhecida.
     *  Cache de entrada unica primeiro; se ja e de outro link,
     *  o cache por link do DurationFetcher ainda pode ter
     *  esta (voltar a um video anterior mostra logo o trecho). */
    public static long durationSecondsFor(String url) {
        // Live a decorrer: a «duracao» e o tempo decorrido
        // agora (cresce entre leituras); um valor congelado
        // no cache encolhia a linha do tempo do trecho.
        long liveElapsed =
                com.sergio.multidownload.utils.LiveInfo
                        .elapsedSecondsFor(url);
        if (liveElapsed > 0) return liveElapsed;
        String key = UrlUtils.canonicalSizesKey(url);
        if (key != null && key.equals(cachedDurationKey)
                && cachedDuration > 0) {
            return cachedDuration;
        }
        return DurationFetcher.cached(key);
    }

    // Duracao rapida em paralelo com os tamanhos: conhecida,
    // entrega ja (so duracao, sem tocar nos tamanhos); senao
    // arranca a corrida do DurationFetcher e entrega mal
    // chega, mesmo que os tamanhos ja tenham terminado —
    // antes, uma duracao tardia era descartada se a obtencao
    // de tamanhos ja nao estivesse em curso e o trecho nao
    // aparecia. So notifica os waiters se forem deste link;
    // com outra obtencao a correr, entrega so a este dialogo
    // e nao sobrescreve a duracao do link actual (fica no
    // cache por link).
    private static void fetchDurationFast(Context context, String url,
                                          String key, String cookies,
                                          SizeCallback callback) {
        if (durationSecondsFor(url) > 0) {
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .post(() -> callback.onSizes(new int[0], new long[0], 0, 0,
                            false));
            return;
        }
        DurationFetcher.fetch(context, url, cookies, seconds -> {
            DurationFetcher.remember(key, seconds);
            boolean current;
            synchronized (sizesWaiters) {
                current = key != null
                        && key.equals(sizesInFlightUrl);
            }
            if (current) {
                cachedDuration = seconds;
                cachedDurationKey = key;
                notifySizes(callback, new int[0], new long[0], 0, 0, false);
            } else {
                new android.os.Handler(
                        android.os.Looper.getMainLooper())
                        .post(() -> callback.onSizes(new int[0], new long[0], 0, 0,
                                false));
            }
        });
    }

    public static volatile String cachedThumb;

    public static volatile long cachedVideoBytes;



    public static volatile int cachedMaxQuality;



    // Todas as qualidades possiveis (ate 1080p) e tamanhos,
    // alinhados por indice.
    public static volatile int[] cachedQualities = new int[0];

    public static volatile long[] cachedQualityBytes = new long[0];

    /** Tamanho do inteiro para um pedido de qualidade: a
     *  maior qualidade conhecida que nao passa o pedido
     *  (pedido acima do maximo fica com o maximo); 0 se
     *  nenhuma cabe (formato nao sondado). */
    public static long cachedBytesFor(int maxHeight) {
        int[] qs = cachedQualities;
        long[] vs = cachedQualityBytes;
        long best = 0;
        int bestQ = 0;
        for (int i = 0; i < qs.length && i < vs.length; i++) {
            if (qs[i] > 0 && qs[i] <= maxHeight && qs[i] > bestQ) {
                bestQ = qs[i];
                best = vs[i];
            }
        }
        return best;
    }

    public static volatile long cachedAudioBytes;

    public static volatile long cachedMp3Bytes;

    public static volatile long cachedSizesAt;

    public static volatile long cachedInfoAt;

    // Idade maxima para reutilizar uma extraccao (info.json do
    // dialogo/metadados dos pendentes): os URLs directos sao
    // assinados e ligados ao IP/sessao; numa fila longa ou com
    // mudanca de rede passam a dar 403. Passado este tempo, o
    // download re-extrai fresco em vez de insistir em URLs mortos.
    public static final long INFO_MAX_AGE_MS = 15L * 60 * 1000;

    // Chave do info.json em cache, gravada mal a extraccao do
    // dialogo termina (antes das sondas): um clique durante
    // «a obter tamanho...» reutiliza-a em vez de extrair outra
    // vez a competir com o fetchSizes ainda a sondar.
    public static volatile String cachedInfoKey;

    // Selectores exactos da ultima obtencao de tamanhos do dialogo,
    // por chave canonica do link. Guardados logo na escolha dos
    // formatos (antes das sondas) para um clique ainda durante
    // «a obter tamanho...» ja descarregar os formatos certos.
    public static volatile String selectorKey;

    public static volatile String selectorVideo;



    public static volatile String selectorAudio;

    public static volatile int selectorMaxQuality;



    // Selectores exactos por qualidade (todas as possiveis).
    public static volatile java.util.Map<Integer, String>
            selectorByQuality = java.util.Collections.emptyMap();

    /** Selector exacto para um pedido: maior qualidade
     *  conhecida que nao passa o pedido; null se nenhuma. */
    public static String selectorFor(int maxHeight) {
        String best = null;
        int bestQ = 0;
        for (java.util.Map.Entry<Integer, String> e
                : selectorByQuality.entrySet()) {
            int q = e.getKey();
            if (q > 0 && q <= maxHeight && q > bestQ
                    && e.getValue() != null
                    && !e.getValue().isEmpty()) {
                bestQ = q;
                best = e.getValue();
            }
        }
        return best;
    }

    public static volatile long selectorAt;

    public static final Object INFO_CACHE_LOCK = new Object();

    // Metadados dos pendentes: no maximo 2 extraccoes ao mesmo
    // tempo. Sem limite, 5 pendentes lancavam 5 processos yt-dlp
    // a competir com os 2 downloads activos (CPU/rede/bot-check).
    public static final java.util.concurrent.Semaphore METADATA_SLOTS =
            new java.util.concurrent.Semaphore(2, true);

    public static volatile String sizesInFlightUrl;

    public static final java.util.List<SizeCallback> sizesWaiters =
            new java.util.ArrayList<>();

    // Entrega progressiva ao dialogo: duracao primeiro, depois
    // cada tamanho conforme e descoberto (sondas em paralelo).
    public static void notifySizes(SizeCallback callback, int[] qualities,
                            long[] videoBytes, long a, long mp3,
                            boolean complete) {
        java.util.List<SizeCallback> waiters;
        synchronized (sizesWaiters) {
            waiters = new java.util.ArrayList<>(sizesWaiters);
        }
        new android.os.Handler(android.os.Looper.getMainLooper())
                .post(() -> {
                    callback.onSizes(qualities, videoBytes, a, mp3, complete);
                    for (SizeCallback w : waiters) {
                        w.onSizes(qualities, videoBytes, a, mp3, complete);
                    }
                });
    }

    public static void writeInfoCache(Context context, String key,
                                       String out) {
        synchronized (INFO_CACHE_LOCK) {
            try {
                // Cache da extraccao (URLs assinados) dentro da
                // app, como a sessao: nunca na pasta partilhada.
                File tmp = new File(context.getCacheDir(),
                        "vd-info-cache.json.tmp");
                try (java.io.FileWriter w = new java.io.FileWriter(tmp)) {
                    w.write(out);
                }
                File dest = new File(context.getCacheDir(),
                        "vd-info-cache.json");
                FileUtils.renameOrCopy(tmp, dest);
                cachedInfoAt = System.currentTimeMillis();
                cachedInfoKey = key;
            } catch (Exception ignored) {
            }
        }
    }

    // Tamanho final de um nivel: video + faixa de audio que o
    // download vai juntar (0 se alguma parte ainda nao tem
    // filesize real/sondado).
    private static long levelTotal(int idx, long[] levelSize,
                                   boolean[] levelHasAudio,
                                   boolean[] levelUseM4a,
                                   long bestAudio, long bestM4a) {
        if (idx < 0 || levelSize[idx] <= 0) return 0;
        if (levelHasAudio[idx]) return levelSize[idx];
        long audioPart = levelUseM4a[idx] ? bestM4a : bestAudio;
        return audioPart > 0 ? levelSize[idx] + audioPart : 0;
    }

    public static void fetchSizes(Context context, String url,
                                  String cookies, SizeCallback callback) {
        if (cookies == null || cookies.trim().isEmpty()) {
            cookies = CookieHelper.sessionCookies(url);
        }
        final String sessionCookies = cookies;
        final String key = UrlUtils.canonicalSizesKey(url);
        // Ja obtido para este link (ex.: pre-carregado no navegador
        // quando o video foi detetado): o dialogo mostra logo. Mas
        // se algum tamanho ficou a 0 (sonda falhou), o cache so
        // serve durante 30 s: depois volta a obter, em vez de
        // esconder o tamanho para sempre neste link.
        boolean sizesIncomplete = cachedVideoBytes == 0
                || cachedAudioBytes == 0
                || cachedMp3Bytes == 0;
        for (long qb : cachedQualityBytes) {
            if (qb == 0) sizesIncomplete = true;
        }
        if (key != null && key.equals(cachedUrl)
                && (cachedMaxQuality > 0 || cachedVideoBytes > 0)
                && (!sizesIncomplete
                        || System.currentTimeMillis() - cachedSizesAt
                                <= 30000)) {
            int[] qs = cachedQualities;
            long[] vs = cachedQualityBytes;
            long a = cachedAudioBytes;
            long mp3 = cachedMp3Bytes;
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .post(() -> callback.onSizes(qs, vs, a, mp3, true));
            // Tamanhos em cache mas duracao ainda desconhecida:
            // busca-la em paralelo, sem atrasar a entrega acima,
            // para o trecho nao ficar escondido.
            if (durationSecondsFor(url) <= 0) {
                fetchDurationFast(context, url, key, sessionCookies,
                        callback);
            }
            return;
        }
        boolean joinedInFlight = false;
        synchronized (sizesWaiters) {
            if (key != null && key.equals(sizesInFlightUrl)) {
                // Ja ha uma obtencao a correr para este link: esperar
                // por ela em vez de arrancar um segundo yt-dlp.
                sizesWaiters.add(callback);
                joinedInFlight = true;
            } else {
                sizesInFlightUrl = key;
            }
        }
        if (joinedInFlight) {
            // Duracao ja conhecida: este dialogo mostra logo o
            // trecho, sem esperar pela proxima entrega de
            // tamanhos da obtencao em curso. Se ainda nao e
            // conhecida, a corrida ja a decorrer notifica os
            // waiters mal ela chega.
            if (durationSecondsFor(url) > 0) {
                new android.os.Handler(
                        android.os.Looper.getMainLooper())
                        .post(() -> callback.onSizes(new int[0], new long[0], 0, 0,
                                false));
            }
            return;
        }
        // 1) Duracao primeiro (rapida, em paralelo): o dialogo
        // mostra logo a opcao de trecho se passar de 4 min.
        // Arranca antes da thread dos tamanhos e nao a espera.
        fetchDurationFast(context, url, key, sessionCookies, callback);
        new Thread(() -> {
            java.io.File sizesCookieFile = null;
            long video = 0;
            long audio = 0;
            long mp3 = 0;
            int maxQuality = 0;
            int[] allQualities = new int[0];
            long[] allVideoBytes = new long[0];
            try {
                YtDlpRuntime.ensureYtDlpInit(context);
                final String resolvedUrl = url;
                com.yausername.youtubedl_android.YoutubeDLRequest request =
                        new com.yausername.youtubedl_android
                                .YoutubeDLRequest(resolvedUrl);
                request.addOption("--dump-single-json");
                request.addOption("--no-playlist");
                request.addOption("--no-warnings");
                request.addOption("--no-check-formats");
                // Facebook: a extraccao inclui buscar o
                // manifesto DASH (todas as qualidades); com
                // 3 s em rede lenta essa busca falhava sem
                // erro (fatal=False no extractor) e sobravam
                // so os progressivos hd/sd sem resolucao --
                // uma so opcao no spinner, muitas vezes mas
                // nao sempre. 8 s da tempo ao manifesto.
                String sizesHost = LinkResolver.hostOf(url);
                boolean facebookSizes =
                        LinkResolver.hostIs(sizesHost, "facebook.com")
                        || LinkResolver.hostIs(sizesHost, "fb.watch")
                        || LinkResolver.hostIs(sizesHost, "fb.com");
                request.addOption("--socket-timeout",
                        facebookSizes ? "8" : "3");
                request.addOption("--retries", "0");
                request.addOption("--extractor-retries", "0");
                if (UrlUtils.isYouTubeUrl(url)) {
                    request.addOption("--extractor-args",
                            "youtube:player_client=visionos");
                }
                // YouTube anonimo primeiro (visionos): cookies
                // mudam para clientes mais lentos e nao sao precisos
                // para video publico.
                // Ficheiro de cookies da sessao dentro da app
                // (cache privada, apagado no fim): texto simples
                // na pasta partilhada era a sessao ao alcance de
                // qualquer app com acesso ao armazenamento.
                if (sessionCookies != null
                        && !sessionCookies.isEmpty()
                        && !UrlUtils.isYouTubeUrl(url)) {
                    java.io.File cookieFile = new java.io.File(
                            context.getCacheDir(), "vd-cookies.txt");
                    sizesCookieFile = cookieFile;
                    try (java.io.FileWriter writer =
                                 new java.io.FileWriter(cookieFile)) {
                        writer.write("# Netscape HTTP Cookie File\n");
                        String host = UrlUtils.cookieDomain(resolvedUrl);
                        for (String pair
                                : sessionCookies.split(";")) {
                            String[] kv = pair.trim().split("=", 2);
                            if (kv.length == 2 && host != null) {
                                writer.write("." + host
                                        + "\tTRUE\t/\tTRUE\t4102444800\t"
                                        + kv[0].trim() + "\t"
                                        + kv[1].trim() + "\n");
                            }
                        }
                    }
                    request.addOption("--cookies",
                            cookieFile.getAbsolutePath());
                }
                String sizesPid = "vd-sizes-" + System.nanoTime();
                Watchdog.watchdog(sizesPid, 25000);
                String out;
                try {
                    out = com.yausername.youtubedl_android.YoutubeDL
                            .getInstance().execute(request, sizesPid,
                                    null).getOut();
                } catch (Exception anonFail) {
                    // Extraccao anonima recusada (403/bot check da
                    // app nova sem sessao): repetir cliente por
                    // omissao COM cookies, se houver sessao.
                    if (sessionCookies == null
                            || sessionCookies.isEmpty()) {
                        throw anonFail;
                    }
                    java.io.File cookieFile = new java.io.File(
                            context.getCacheDir(), "vd-cookies.txt");
                    sizesCookieFile = cookieFile;
                    String domain = UrlUtils.cookieDomain(resolvedUrl);
                    try (java.io.FileWriter writer =
                                 new java.io.FileWriter(cookieFile)) {
                        writer.write("# Netscape HTTP Cookie File\n");
                        for (String pair : (sessionCookies == null
                                ? "" : sessionCookies).split(";")) {
                            String[] kv = pair.trim().split("=", 2);
                            if (kv.length == 2 && domain != null) {
                                writer.write("." + domain
                                        + "\tTRUE\t/\tTRUE\t4102444800\t"
                                        + kv[0].trim() + "\t"
                                        + kv[1].trim() + "\n");
                            }
                        }
                    }
                    com.yausername.youtubedl_android.YoutubeDLRequest
                            retry = new com.yausername
                                    .youtubedl_android.YoutubeDLRequest(resolvedUrl);
                    retry.addOption("--dump-single-json");
                    retry.addOption("--no-playlist");
                    retry.addOption("--no-warnings");
                    retry.addOption("--no-check-formats");
                    retry.addOption("--socket-timeout",
                            facebookSizes ? "8" : "5");
                    retry.addOption("--retries", "0");
                    retry.addOption("--extractor-retries", "0");
                    retry.addOption("--cookies",
                            cookieFile.getAbsolutePath());
                    String retryPid = "vd-sizes-" + System.nanoTime();
                    Watchdog.watchdog(retryPid, 25000);
                    out = com.yausername.youtubedl_android.YoutubeDL
                            .getInstance().execute(retry, retryPid,
                                    null).getOut();
                }
                // Extraccao em cache JA: o clique no dialogo nao
                // espera pelas sondas para reutilizar isto.
                writeInfoCache(context, key, out);
                org.json.JSONObject info = new org.json.JSONObject(out);
                cachedTitle = info.optString("title", "");
                // Live a decorrer: registar inicio para o
                // decorrido (dialogo/trecho); terminada,
                // limpar para nao continuar «em direto».
                com.sergio.multidownload.utils.LiveInfo
                        .remember(key, info);
                com.sergio.multidownload.download.clip
                        .LiveStreamCache.remember(key, info);
                boolean liveNow =
                        com.sergio.multidownload.utils.LiveInfo
                                .isLive(info);
                // So sobrescrever com duracao real: um 0 da
                // extraccao apagava a duracao boa ja obtida pela
                // corrida rapida e o trecho desaparecia.
                long infoDuration = liveNow
                        ? com.sergio.multidownload.utils.LiveInfo
                                .elapsedSec(info)
                        : info.optLong("duration", 0);
                if (infoDuration > 0) {
                    cachedDuration = infoDuration;
                    cachedDurationKey = key;
                    DurationFetcher.remember(key, infoDuration);
                }
                cachedThumb = ThumbnailUtils.bestThumbnail(info);
                // Duracao ja: antes de escolher formatos/sondar.
                notifySizes(callback, new int[0], new long[0], 0, 0, false);
                // Sondar a capa ja, em paralelo: o tamanho final
                // do MP3 inclui a capa embutida (ver mp3FinalSize).
                final String thumbForSize = cachedThumb;
                final long[] thumbBytesBox = {0};
                final java.util.concurrent.atomic.AtomicBoolean
                        thumbDone =
                        new java.util.concurrent.atomic.AtomicBoolean();
                Thread thumbProbe = new Thread(() -> {
                    thumbBytesBox[0] =
                            SizeProbe.probeUrlSize(thumbForSize);
                    thumbDone.set(true);
                });
                thumbProbe.start();
                org.json.JSONArray formats = info.optJSONArray("formats");
                // Melhor formato por nivel (maior altura <= nivel,
                // depois maior tbr) e altura maxima real. Tamanho
                // so de filesize real: filesize_approx/tbr davam
                // numeros errados que corrigiam no fim.
                int levels = SizeProbe.QUALITY_LEVELS.length;
                long[] levelSize = new long[levels];
                int[] levelHeight = new int[levels];
                double[] levelTbr = new double[levels];
                boolean[] levelHasAudio = new boolean[levels];
                org.json.JSONObject[] levelFormat =
                        new org.json.JSONObject[levels];
                java.util.Arrays.fill(levelHeight, -1);
                java.util.Arrays.fill(levelTbr, -1);
                // Candidatos MP4 por nivel, com as mesmas condicoes
                // do download nativo (URL direto, sem HLS): o
                // tamanho do dialogo tem de ser o do ficheiro que
                // o download vai guardar, nao o de um VP9/AV1/WebM
                // que o nativo nunca escolheria.
                org.json.JSONObject[] progFormat =
                        new org.json.JSONObject[levels];
                int[] progHeight = new int[levels];
                double[] progTbr = new double[levels];
                org.json.JSONObject[] voFormat =
                        new org.json.JSONObject[levels];
                int[] voHeight = new int[levels];
                double[] voTbr = new double[levels];
                java.util.Arrays.fill(progHeight, -1);
                java.util.Arrays.fill(progTbr, -1);
                java.util.Arrays.fill(voHeight, -1);
                java.util.Arrays.fill(voTbr, -1);
                // A faixa de audio a somar por nivel: M4A quando o
                // escolhido e video-only MP4 (como o nativo), a
                // melhor faixa qualquer no fallback sem MP4.
                boolean[] levelUseM4a = new boolean[levels];
                int maxHeightReal = 0;
                long bestAudio = 0;
                double bestAudioTbr = -1;
                long bestM4a = 0;
                double bestM4aTbr = -1;
                org.json.JSONObject bestAudioFormat = null;
                org.json.JSONObject bestM4aFormat = null;
                // Progressivos hd/sd do Facebook: o extractor
                // entrega-os SEM resolucao nem codec («sd, hd
                // formats w/o resolution info»). A escolha por
                // niveis exige height>0, por isso ficavam de
                // fora: quando o manifesto DASH nao vem (busca
                // falhou/reel so com progressivos), o spinner
                // mostrava uma so opcao (1080p vindo do
                // info.height) sem formato para sondar --
                // «tamanho indisponivel». Guardados aqui para
                // entrarem como opcoes reais nesse caso.
                org.json.JSONObject hdFormat = null;
                org.json.JSONObject sdFormat = null;
                if (formats != null) {
                    for (int i = 0; i < formats.length(); i++) {
                        org.json.JSONObject f = formats.optJSONObject(i);
                        if (f == null) continue;
                        long size = f.optLong("filesize", 0);
                        String fid = SizeProbe.formatId(f)
                                .toLowerCase(java.util.Locale.ROOT);
                        if (("hd".equals(fid) || "sd".equals(fid))
                                && f.optInt("height", 0) <= 0
                                && f.optString("url", "")
                                        .startsWith("http")
                                && !f.optString("protocol", "")
                                        .contains("m3u8")) {
                            org.json.JSONObject kept =
                                    "hd".equals(fid)
                                            ? hdFormat : sdFormat;
                            if (kept == null
                                    || size > kept.optLong(
                                            "filesize", 0)) {
                                if ("hd".equals(fid)) {
                                    hdFormat = f;
                                } else {
                                    sdFormat = f;
                                }
                            }
                        }
                        String vcodec = f.optString("vcodec", "none");
                        String acodec = f.optString("acodec", "none");
                        int height = f.optInt("height", 0);
                        double tbr = f.optDouble("tbr", 0);
                        if (!"none".equals(vcodec) && height > 0) {
                            if (height > maxHeightReal) {
                                maxHeightReal = height;
                            }
                            for (int li = 0; li < levels; li++) {
                                if (height <= SizeProbe.QUALITY_LEVELS[li]
                                        && (height > levelHeight[li]
                                        || (height == levelHeight[li]
                                        && tbr > levelTbr[li]))) {
                                    levelHeight[li] = height;
                                    levelTbr[li] = tbr;
                                    levelSize[li] = size;
                                    levelFormat[li] = f;
                                    levelHasAudio[li] =
                                            !"none".equals(acodec);
                                }
                            }
                            if ("mp4".equals(f.optString("ext", ""))
                                    && f.optString("url", "")
                                            .startsWith("http")
                                    && !f.optString("protocol", "")
                                            .contains("m3u8")) {
                                for (int li = 0; li < levels; li++) {
                                    if (height > SizeProbe.QUALITY_LEVELS[li]) {
                                        continue;
                                    }
                                    if ("none".equals(acodec)) {
                                        if (height > voHeight[li]
                                                || (height == voHeight[li]
                                                && tbr > voTbr[li])) {
                                            voHeight[li] = height;
                                            voTbr[li] = tbr;
                                            voFormat[li] = f;
                                        }
                                    } else if (height > progHeight[li]
                                            || (height == progHeight[li]
                                            && tbr > progTbr[li])) {
                                        progHeight[li] = height;
                                        progTbr[li] = tbr;
                                        progFormat[li] = f;
                                    }
                                }
                            }
                        }
                        if ("none".equals(vcodec)
                                && !"none".equals(acodec)
                                && tbr > bestAudioTbr) {
                            bestAudioTbr = tbr;
                            bestAudio = size;
                            bestAudioFormat = f;
                        }
                        // M4A como o nativo a escolhe: URL direto,
                        // sem HLS (uma faixa HLS nao tem tamanho
                        // sondavel nem e a que o nativo guarda).
                        if ("none".equals(vcodec)
                                && !"none".equals(acodec)
                                && "m4a".equals(f.optString("ext", ""))
                                && f.optString("url", "")
                                        .startsWith("http")
                                && !f.optString("protocol", "")
                                        .contains("m3u8")
                                && tbr > bestM4aTbr) {
                            bestM4aTbr = tbr;
                            bestM4a = size;
                            bestM4aFormat = f;
                        }
                    }
                }
                if (maxHeightReal == 0) {
                    // Sem formato com altura (so hd/sd): a
                    // qualidade e o lado curto do video
                    // (1080x1920 = 1080p, 720x1280 = 720p);
                    // info.height sozinho rotulava um reel
                    // 720x1280 como 1080p.
                    int infoW = info.optInt("width", 0);
                    int infoH = info.optInt("height", 0);
                    maxHeightReal = infoW > 0 && infoH > 0
                            ? Math.min(infoW, infoH)
                            : Math.max(infoW, infoH);
                }
                int capped = Math.min(maxHeightReal, 1080);
                int maxIdx = -1;
                for (int li = 0; li < levels; li++) {
                    if (SizeProbe.QUALITY_LEVELS[li] <= capped) {
                        maxIdx = li;
                        break;
                    }
                }
                if (maxIdx >= 0) {
                    maxQuality = SizeProbe.QUALITY_LEVELS[maxIdx];
                } else if (capped > 0) {
                    // Abaixo de 144p: so uma opcao, na altura real.
                    maxQuality = capped;
                }
                // Escolha por nivel igual a do download nativo:
                // progressivo MP4 se nao perder altura face ao
                // video-only MP4; senao video-only MP4 + M4A; so
                // sem MP4 cai para o melhor formato qualquer (o
                // levelFormat de cima) + melhor audio.
                for (int li = 0; li < levels; li++) {
                    if (progFormat[li] != null
                            && (voFormat[li] == null
                            || progHeight[li] >= voHeight[li])) {
                        levelFormat[li] = progFormat[li];
                        levelHeight[li] = progHeight[li];
                        levelSize[li] = progFormat[li]
                                .optLong("filesize", 0);
                        levelHasAudio[li] = true;
                        levelUseM4a[li] = false;
                    } else if (voFormat[li] != null) {
                        levelFormat[li] = voFormat[li];
                        levelHeight[li] = voHeight[li];
                        levelSize[li] = voFormat[li]
                                .optLong("filesize", 0);
                        levelHasAudio[li] = false;
                        levelUseM4a[li] = true;
                    }
                }
                // Sem nenhum formato com altura mas com
                // progressivos hd/sd (Facebook sem manifesto):
                // hd entra no nivel maximo e sd como opcao
                // 360p (a resolucao nominal do sd do Facebook;
                // selector e tamanho sondado sao os do
                // ficheiro exacto que se descarrega). Com
                // DASH presente nada muda: as qualidades reais
                // mandam e hd/sd ficam de fora, como antes.
                boolean anyHeightFormat = false;
                for (int li = 0; li < levels; li++) {
                    if (levelFormat[li] != null) {
                        anyHeightFormat = true;
                    }
                }
                if (!anyHeightFormat
                        && (hdFormat != null || sdFormat != null)) {
                    if (maxQuality <= 0) {
                        // Sem dimensoes no info: rotulo nominal
                        // do progressivo, para haver opcao com
                        // tamanho sondado em vez de spinner
                        // provisorio sem numero.
                        maxQuality = hdFormat != null ? 1080 : 360;
                    }
                    int mainLevel = maxIdx >= 0
                            ? maxIdx : levels - 1;
                    org.json.JSONObject mainProg =
                            hdFormat != null ? hdFormat : sdFormat;
                    levelFormat[mainLevel] = mainProg;
                    levelHeight[mainLevel] = maxQuality;
                    levelSize[mainLevel] =
                            mainProg.optLong("filesize", 0);
                    levelHasAudio[mainLevel] = true;
                    levelUseM4a[mainLevel] = false;
                    if (hdFormat != null && sdFormat != null
                            && maxQuality > 360
                            && !sdFormat.optString("url", "").equals(
                                    hdFormat.optString("url", ""))) {
                        int sdLevel = -1;
                        for (int li = 0; li < levels; li++) {
                            if (SizeProbe.QUALITY_LEVELS[li] == 360) {
                                sdLevel = li;
                            }
                        }
                        if (sdLevel > mainLevel) {
                            levelFormat[sdLevel] = sdFormat;
                            levelHeight[sdLevel] = 360;
                            levelSize[sdLevel] = sdFormat
                                    .optLong("filesize", 0);
                            levelHasAudio[sdLevel] = true;
                            levelUseM4a[sdLevel] = false;
                        }
                    }
                }
                // Todas as qualidades possiveis para o video em
                // causa, ate Max 1080p: maxima e todos os niveis
                // seguintes com formato/altura realmente distintos
                // (sem formato <= nivel ou com a mesma altura da
                // anterior, esse nivel descarregaria a qualidade
                // de cima: salta-se).
                java.util.List<Integer> qualityIdx =
                        new java.util.ArrayList<>();
                if (maxIdx >= 0) {
                    qualityIdx.add(maxIdx);
                    int lastIdx = maxIdx;
                    for (int li = maxIdx + 1; li < levels; li++) {
                        if (levelFormat[li] == null
                                || levelHeight[li] <= 0
                                || levelHeight[li]
                                        == levelHeight[lastIdx]) {
                            continue;
                        }
                        qualityIdx.add(li);
                        lastIdx = li;
                    }
                } else if (maxQuality > 0) {
                    // Abaixo de 144p: so a altura real.
                    qualityIdx.add(levels - 1);
                }
                allQualities = new int[qualityIdx.size()];
                for (int i = 0; i < qualityIdx.size(); i++) {
                    allQualities[i] = i == 0 ? maxQuality
                            : SizeProbe.QUALITY_LEVELS[
                                    qualityIdx.get(i)];
                }
                // Fixar os format_ids desta escolha: o download
                // (nativo ou yt-dlp) vai usar exactamente os
                // formatos cujo tamanho o dialogo mostra, em vez
                // de o yt-dlp re-escolher por outro criterio e o
                // tamanho final nao bater com o do dialogo.
                {
                    String[] levelSelector = new String[levels];
                    for (int li = 0; li < levels; li++) {
                        org.json.JSONObject audioPart =
                                levelUseM4a[li] && bestM4aFormat != null
                                        ? bestM4aFormat : bestAudioFormat;
                        levelSelector[li] = SizeProbe.exactSelector(
                                levelFormat[li], levelHasAudio[li],
                                audioPart);
                    }
                    int mainIdx = maxIdx >= 0 ? maxIdx : levels - 1;
                    selectorVideo = maxQuality > 0
                            ? levelSelector[mainIdx] : "";
                    selectorAudio = SizeProbe.formatId(bestM4aFormat != null
                            ? bestM4aFormat : bestAudioFormat);
                    selectorMaxQuality = maxQuality;
                    java.util.Map<Integer, String> byQuality =
                            new java.util.HashMap<>();
                    for (int i = 0; i < qualityIdx.size(); i++) {
                        byQuality.put(allQualities[i],
                                levelSelector[qualityIdx.get(i)]);
                    }
                    selectorByQuality = byQuality;
                    selectorAt = System.currentTimeMillis();
                    // Por ultimo: quem le ve selectores deste link.
                    selectorKey = key;
                }
                // 2) Tamanhos em paralelo, um a um conforme sao
                // descobertos: conhecidos do JSON ja, cada sonda
                // Range entrega mal termina, MP3/audio com capa
                // mal a sonda da capa termina. Nada espera pelo
                // conjunto todo.
                final long[] bestAudioBox = {bestAudio};
                final long[] bestM4aBox = {bestM4a};
                final java.util.List<Integer> fQualityIdx =
                        qualityIdx;
                final int[] fQualities = allQualities;
                // Live: o MP3 completo nao tem tamanho final
                // (a live nao acabou); numero da duracao
                // decorrida corrigia a cada segundo.
                final long fDuration = liveNow ? 0
                        : info.optLong("duration", 0);
                final org.json.JSONObject fBestAudioFormat =
                        bestAudioFormat;
                final org.json.JSONObject fBestM4aFormat =
                        bestM4aFormat;
                final Runnable notifyProgressive = () -> {
                    long[] vs = new long[fQualityIdx.size()];
                    for (int i = 0; i < fQualityIdx.size(); i++) {
                        vs[i] = levelTotal(fQualityIdx.get(i),
                                levelSize, levelHasAudio,
                                levelUseM4a, bestAudioBox[0],
                                bestM4aBox[0]);
                    }
                    long aP = fBestM4aFormat != null
                            ? bestM4aBox[0] : bestAudioBox[0];
                    long mp3P = 0;
                    if (thumbDone.get()) {
                        mp3P = SizeProbe.mp3FinalSize(fDuration,
                                thumbForSize, thumbBytesBox[0]);
                        if (aP > 0 && thumbBytesBox[0] > 0) {
                            aP += thumbBytesBox[0] + 1024L;
                        }
                    }
                    notifySizes(callback, fQualities, vs, aP, mp3P,
                            false);
                };
                notifyProgressive.run();
                new Thread(() -> {
                    try { thumbProbe.join(2000); }
                    catch (Exception ignored) { }
                    if (thumbDone.get()) notifyProgressive.run();
                }).start();
                // Filesize em falta: sondar cada formato em
                // paralelo e entregar cada tamanho mal chega.
                {
                    java.util.List<org.json.JSONObject> need =
                            new java.util.ArrayList<>();
                    java.util.List<Integer> needLevel =
                            new java.util.ArrayList<>();
                    for (int li : qualityIdx) {
                        if (levelSize[li] == 0
                                && levelFormat[li] != null) {
                            need.add(levelFormat[li]);
                            needLevel.add(li);
                        }
                    }
                    if (bestAudio == 0 && fBestAudioFormat != null) {
                        need.add(fBestAudioFormat);
                        needLevel.add(-1);
                    }
                    if (bestM4a == 0 && fBestM4aFormat != null
                            && fBestM4aFormat != fBestAudioFormat) {
                        need.add(fBestM4aFormat);
                        needLevel.add(-2);
                    }
                    java.util.List<Thread> probes =
                            new java.util.ArrayList<>();
                    for (int i = 0; i < need.size(); i++) {
                        final org.json.JSONObject format = need.get(i);
                        final int li = needLevel.get(i);
                        Thread probe = new Thread(() -> {
                            long probed =
                                    SizeProbe.probeExactSize(format);
                            if (li >= 0) {
                                levelSize[li] = probed;
                            } else if (li == -1) {
                                bestAudioBox[0] = probed;
                                if (fBestM4aFormat != null
                                        && fBestM4aFormat
                                                == fBestAudioFormat) {
                                    bestM4aBox[0] = probed;
                                }
                            } else {
                                bestM4aBox[0] = probed;
                            }
                            notifyProgressive.run();
                        });
                        probes.add(probe);
                        probe.start();
                    }
                    // Espera pelo conjunto ate 6 s (sondas em
                    // paralelo, entrega progressiva ja feita):
                    // com 2 s por sonda em 4G lento o dialogo
                    // fechava em «tamanho indisponivel» com a
                    // resposta ainda a caminho, e e esse numero
                    // que decide face ao espaco livre.
                    long probeDeadline =
                            System.currentTimeMillis() + 6000;
                    for (Thread probe : probes) {
                        long wait = probeDeadline
                                - System.currentTimeMillis();
                        if (wait <= 0) break;
                        try { probe.join(wait); }
                        catch (Exception ignored) { }
                    }
                    bestAudio = bestAudioBox[0];
                    bestM4a = bestM4aBox[0];
                }
                // Progressivo ja traz audio: nao somar outra faixa.
                // Video-only MP4 soma a M4A (a do nativo); o
                // fallback sem MP4 soma a melhor faixa qualquer.
                // Sem filesize real de alguma parte, tamanho = 0
                // (o dialogo mostra so a qualidade, sem numero).
                long[] levelAudioPart = new long[levels];
                for (int li = 0; li < levels; li++) {
                    levelAudioPart[li] = levelHasAudio[li] ? 0
                            : (levelUseM4a[li] && fBestM4aFormat != null
                                    ? bestM4a : bestAudio);
                }
                allVideoBytes = new long[qualityIdx.size()];
                for (int i = 0; i < qualityIdx.size(); i++) {
                    int li = qualityIdx.get(i);
                    if (levelSize[li] > 0
                            && (levelHasAudio[li]
                            || levelAudioPart[li] > 0)) {
                        allVideoBytes[i] = levelSize[li]
                                + levelAudioPart[li];
                    }
                }
                video = allVideoBytes.length > 0
                        ? allVideoBytes[0] : 0;
                if (video == 0 && formats == null) {
                    video = SizeProbe.probeExactSize(info);
                }
                // Audio: faixa m4a exacta (ou melhor faixa) +
                // capa HQ embutida + tag: o ficheiro final leva
                // a capa dentro (AudioTagger), sem isto o
                // dialogo ficava abaixo do guardado.
                audio = fBestM4aFormat != null ? bestM4a : bestAudio;
                // MP3 192 kbps: duracao x 24 KB/s + capa
                // embutida sondada + tag (mp3FinalSize).
                long dur = liveNow ? 0
                        : info.optLong("duration", 0);
                try { thumbProbe.join(2000); }
                catch (Exception ignored) { }
                mp3 = SizeProbe.mp3FinalSize(dur, thumbForSize, thumbBytesBox[0]);
                if (audio > 0 && thumbBytesBox[0] > 0) {
                    audio += thumbBytesBox[0] + 1024L;
                }
                cachedVideoBytes = video;
                cachedQualities = allQualities;
                cachedQualityBytes = allVideoBytes;
                cachedMaxQuality = maxQuality;
                cachedAudioBytes = audio;
                cachedMp3Bytes = mp3;
                cachedSizesAt = System.currentTimeMillis();
                // Por ultimo: quem le do cache ve tamanhos deste link,
                // nunca os do video anterior.
                cachedUrl = key;
            } catch (Exception ignored) {
            } finally {
                // Cookies da sessao nao ficam no cache depois do uso.
                if (sizesCookieFile != null) sizesCookieFile.delete();
            }
            final int[] qs = allQualities;
            final long[] vs = allVideoBytes;
            final long a = audio;
            final long mp3Bytes = mp3;
            java.util.List<SizeCallback> waiters;
            synchronized (sizesWaiters) {
                waiters = new java.util.ArrayList<>(sizesWaiters);
                sizesWaiters.clear();
                sizesInFlightUrl = null;
            }
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .post(() -> {
                        callback.onSizes(qs, vs, a, mp3Bytes, true);
                        for (SizeCallback waiter : waiters) {
                            waiter.onSizes(qs, vs, a, mp3Bytes, true);
                        }
                    });
        }).start();
    }
}
