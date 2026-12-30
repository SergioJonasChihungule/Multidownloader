package com.sergio.multidownload.download.fetch;

import com.sergio.multidownload.utils.Quiet;

import com.sergio.multidownload.utils.DownloadErrors;
import com.sergio.multidownload.utils.FileUtils;

import com.sergio.multidownload.models.SizeCallback;
import com.sergio.multidownload.services.CookieHelper;
import com.sergio.multidownload.services.YtDlpRuntime;
import com.sergio.multidownload.services.YtDlpWarm;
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

    // Ultimo link cuja pagina abriu e nao tinha video.
    private static volatile String noVideoKey;

    public static boolean hasNoVideo(String url) {
        String key = UrlUtils.canonicalSizesKey(url);
        return key != null && key.equals(noVideoKey);
    }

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
                                          boolean ytDlp,
                                          SizeCallback callback) {
        if (durationSecondsFor(url) > 0) {
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .post(() -> callback.onSizes(new int[0], new long[0], 0, 0,
                            false));
            return;
        }
        DurationFetcher.fetch(context, url, cookies, ytDlp, seconds -> {
            DurationFetcher.remember(key, seconds);
            if (key != null && isInFlight(key)) {
                if (isLatest(key)) {
                    cachedDuration = seconds;
                    cachedDurationKey = key;
                }
                notifySizes(key, callback, new int[0], new long[0], 0, 0, false);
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

    // Obtencoes a correr, por link, com quem mais espera por cada
    // uma. Podem ser varias: a adiantada de um link copiado e a do
    // link aberto no dialogo nao se misturam.
    private static final java.util.Map<String,
            java.util.List<SizeCallback>> IN_FLIGHT =
            new java.util.HashMap<>();

    // Ultimo link pedido: so ele escreve no cache de entrada unica
    // que o download le.
    private static volatile String latestKey;

    public static boolean isInFlight(String key) {
        synchronized (IN_FLIGHT) {
            return IN_FLIGHT.containsKey(key);
        }
    }

    private static boolean isLatest(String key) {
        return java.util.Objects.equals(key, latestKey);
    }

    private static java.util.List<SizeCallback> waiters(String key) {
        java.util.List<SizeCallback> waiters = IN_FLIGHT.get(key);
        return waiters == null ? new java.util.ArrayList<>()
                : new java.util.ArrayList<>(waiters);
    }

    // Entrega progressiva ao dialogo: duracao primeiro, depois
    // cada tamanho conforme e descoberto (sondas em paralelo).
    private static void notifySizes(String key,
                            SizeCallback callback, int[] qualities,
                            long[] videoBytes, long a, long mp3,
                            boolean complete) {
        java.util.List<SizeCallback> waiters;
        synchronized (IN_FLIGHT) {
            waiters = waiters(key);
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
                Quiet.note(ignored);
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

    private static boolean hasCookies(String cookies) {
        return cookies != null && !cookies.isEmpty();
    }

    /** Formato Netscape, na cache privada; quem chama apaga. */
    private static void writeSessionCookies(java.io.File file, String url,
            String cookies) throws java.io.IOException {
        try (java.io.FileWriter writer = new java.io.FileWriter(file)) {
            writer.write("# Netscape HTTP Cookie File\n");
            String domain = UrlUtils.cookieDomain(url);
            for (String pair : cookies.split(";")) {
                String[] kv = pair.trim().split("=", 2);
                if (kv.length == 2 && domain != null) {
                    writer.write("." + domain
                            + "\tTRUE\t/\tTRUE\t4102444800\t"
                            + kv[0].trim() + "\t"
                            + kv[1].trim() + "\n");
                }
            }
        }
    }

    /** JSON da extraccao; se o site a recusar, a do video que o
     *  navegador interno ja tinha aberto nessa pagina. */
    private static String extractInfo(Context context, String url,
            String sessionCookies, java.io.File cookieFile)
            throws Exception {
        try {
            return extractPage(context, url, sessionCookies,
                    cookieFile);
        } catch (Exception refused) {
            String out = null;
            try {
                out = PageStream.extract(context, url,
                        "vd-sizes-" + System.nanoTime());
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
            if (out == null) throw refused;
            return out;
        }
    }

    /** JSON da extraccao: anonima no YouTube e, se for recusada,
     *  outra vez com a sessao. */
    private static String extractPage(Context context, String url,
            String sessionCookies, java.io.File cookieFile)
            throws Exception {
        com.yausername.youtubedl_android.YoutubeDLRequest request =
                new com.yausername.youtubedl_android
                        .YoutubeDLRequest(url);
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
        if (hasCookies(sessionCookies)
                && !UrlUtils.isYouTubeUrl(url)) {
            writeSessionCookies(cookieFile, url, sessionCookies);
            request.addOption("--cookies",
                    cookieFile.getAbsolutePath());
        }
        try {
            return execute(context, request);
        } catch (Exception anonFail) {
            // Extraccao anonima recusada (403/bot check da
            // app nova sem sessao): repetir cliente por
            // omissao COM cookies, se houver sessao.
            // Pagina recusada com o video ja aberto no navegador:
            // repetir igual so atrasava o dialogo.
            if (!hasCookies(sessionCookies)
                    || (PageStream.of(url) != null
                    && DownloadErrors.isForbiddenError(anonFail))) {
                throw anonFail;
            }
            writeSessionCookies(cookieFile, url, sessionCookies);
            com.yausername.youtubedl_android.YoutubeDLRequest
                    retry = new com.yausername
                            .youtubedl_android.YoutubeDLRequest(url);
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
            return execute(context, retry);
        }
    }

    /** No yt-dlp ja arrancado, se houver; senao num novo. */
    private static String execute(Context context,
            YoutubeDLRequest request) throws Exception {
        String out = YtDlpWarm.run(context, request, 25000);
        if (out != null) return out;
        String pid = "vd-sizes-" + System.nanoTime();
        Watchdog.watchdog(pid, 25000);
        return YoutubeDL.getInstance().execute(request, pid, null)
                .getOut();
    }

    // Sem resposta ate aqui, tentam-se as outras fontes da duracao.
    // Todas de uma vez disputavam a rede com o pedido que costuma
    // responder primeiro.
    private static final long QUICK_GRACE_MS = 1500;

    // Ultimos numeros mostrados de cada link: voltar a um link
    // mostra-os logo, enquanto a extraccao nova os confirma.
    private static final int MAX_SHOWN = 64;
    private static final java.util.Map<String, Shown> SHOWN =
            java.util.Collections.synchronizedMap(
                    new java.util.LinkedHashMap<String, Shown>(
                            16, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(
                                java.util.Map.Entry<String, Shown> old) {
                            return size() > MAX_SHOWN;
                        }
                    });

    private static final class Shown {
        final int[] qualities;
        final long[] videoBytes;
        final long audio;
        final long mp3;

        Shown(int[] qualities, long[] videoBytes, long audio,
                long mp3) {
            this.qualities = qualities;
            this.videoBytes = videoBytes;
            this.audio = audio;
            this.mp3 = mp3;
        }
    }

    /** YouTube: numeros ja no ecra enquanto o yt-dlp trabalha. A
     *  extraccao confirma-os e fixa os formatos a descarregar. */
    private static void fetchQuick(String url, String key,
                                   SizeCallback callback,
                                   Runnable duration) {
        java.util.concurrent.atomic.AtomicBoolean asked =
                new java.util.concurrent.atomic.AtomicBoolean();
        Runnable askDuration = () -> {
            if (asked.compareAndSet(false, true)) duration.run();
        };
        android.os.Handler main = new android.os.Handler(
                android.os.Looper.getMainLooper());
        main.postDelayed(askDuration, QUICK_GRACE_MS);
        new Thread(() -> {
            YouTubeQuick quick = YouTubeQuick.get(url);
            main.removeCallbacks(askDuration);
            if (quick == null) {
                askDuration.run();
                return;
            }
            DurationFetcher.remember(key, quick.duration);
            notifyQuick(quick, key, callback);
            quick.complete(url);
            notifyQuick(quick, key, callback);
        }, "vd-sizes-quick").start();
    }

    private static void notifyQuick(YouTubeQuick quick, String key,
                                    SizeCallback callback) {
        // Extraccao ja terminada: os numeros dela mandam.
        if (!isInFlight(key)) return;
        notifySizes(key, callback, quick.qualities, quick.videoBytes(),
                quick.audioBytes(), quick.mp3Bytes(), false);
    }

    public static void fetchSizes(Context context, String url,
                                  String cookies, SizeCallback callback) {
        if (cookies == null || cookies.trim().isEmpty()) {
            cookies = CookieHelper.sessionCookies(url);
        }
        final String sessionCookies = cookies;
        final String key = UrlUtils.canonicalSizesKey(url);
        latestKey = key;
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
                        true, callback);
            }
            return;
        }
        boolean joinedInFlight = false;
        synchronized (IN_FLIGHT) {
            java.util.List<SizeCallback> waiting = IN_FLIGHT.get(key);
            if (waiting != null) {
                // Ja ha uma obtencao a correr para este link: esperar
                // por ela em vez de arrancar um segundo yt-dlp.
                waiting.add(callback);
                joinedInFlight = true;
            } else {
                IN_FLIGHT.put(key, new java.util.ArrayList<>());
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
            YouTubeQuick quick = YouTubeQuick.cached(url);
            if (quick != null) {
                new android.os.Handler(
                        android.os.Looper.getMainLooper())
                        .post(() -> callback.onSizes(quick.qualities,
                                quick.videoBytes(), quick.audioBytes(),
                                quick.mp3Bytes(), false));
            }
            return;
        }
        if (key != null && key.equals(noVideoKey)) noVideoKey = null;
        // 1) Duracao primeiro (rapida, em paralelo): o dialogo
        // mostra logo a opcao de trecho se passar de 4 min.
        // Arranca antes da thread dos tamanhos e nao a espera.
        // Sem yt-dlp proprio: o dos tamanhos ja traz a duracao.
        Runnable duration = () -> fetchDurationFast(context, url, key,
                sessionCookies, false, callback);
        if (YouTubeQuick.videoId(url) != null
                && durationSecondsFor(url) <= 0) {
            fetchQuick(url, key, callback, duration);
        } else {
            duration.run();
            if (YouTubeQuick.videoId(url) != null) {
                fetchQuick(url, key, callback, () -> { });
            }
        }
        Shown shown = key == null ? null : SHOWN.get(key);
        if (shown != null) {
            notifySizes(key, callback, shown.qualities, shown.videoBytes,
                    shown.audio, shown.mp3, false);
        }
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
                if (hasCookies(sessionCookies)) {
                    sizesCookieFile = new java.io.File(
                            context.getCacheDir(), "vd-cookies-"
                                    + System.nanoTime() + ".txt");
                }
                String out = extractInfo(context, url, sessionCookies,
                        sizesCookieFile);
                // Extraccao em cache JA: o clique no dialogo nao
                // espera pelas sondas para reutilizar isto.
                if (isLatest(key)) writeInfoCache(context, key, out);
                org.json.JSONObject info = new org.json.JSONObject(out);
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
                    DurationFetcher.remember(key, infoDuration);
                }
                final String thumbForSize =
                        ThumbnailUtils.bestThumbnail(info);
                final Runnable publishDetails = () -> {
                    cachedTitle = info.optString("title", "");
                    if (infoDuration > 0) {
                        cachedDuration = infoDuration;
                        cachedDurationKey = key;
                    }
                    cachedThumb = thumbForSize;
                };
                if (isLatest(key)) publishDetails.run();
                // Duracao ja: antes de escolher formatos/sondar.
                notifySizes(key, callback, new int[0], new long[0],
                        0, 0, false);
                // Sondar a capa ja, em paralelo: o tamanho final
                // do MP3 inclui a capa embutida (ver mp3FinalSize).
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
                final FormatLevels chosen = new FormatLevels(info, formats);
                maxQuality = chosen.maxQuality;
                allQualities = chosen.allQualities;
                final int levels = chosen.levels;
                final int maxIdx = chosen.maxIdx;
                final java.util.List<Integer> qualityIdx =
                        chosen.qualityIdx;
                final long[] levelSize = chosen.levelSize;
                final boolean[] levelHasAudio = chosen.levelHasAudio;
                final boolean[] levelUseM4a = chosen.levelUseM4a;
                final org.json.JSONObject[] levelFormat =
                        chosen.levelFormat;
                final org.json.JSONObject bestAudioFormat =
                        chosen.bestAudioFormat;
                final org.json.JSONObject bestM4aFormat =
                        chosen.bestM4aFormat;
                long bestAudio = chosen.bestAudio;
                long bestM4a = chosen.bestM4a;
                final Runnable publishSelectors;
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
                    final int topQuality = maxQuality;
                    java.util.Map<Integer, String> byQuality =
                            new java.util.HashMap<>();
                    for (int i = 0; i < qualityIdx.size(); i++) {
                        byQuality.put(allQualities[i],
                                levelSelector[qualityIdx.get(i)]);
                    }
                    final long chosenAt = System.currentTimeMillis();
                    publishSelectors = () -> {
                        selectorVideo = topQuality > 0
                                ? levelSelector[mainIdx] : "";
                        selectorAudio = SizeProbe.formatId(
                                bestM4aFormat != null
                                        ? bestM4aFormat
                                        : bestAudioFormat);
                        selectorMaxQuality = topQuality;
                        selectorByQuality = byQuality;
                        selectorAt = chosenAt;
                        // Por ultimo: quem le ve selectores deste
                        // link.
                        selectorKey = key;
                    };
                    if (isLatest(key)) publishSelectors.run();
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
                    notifySizes(key, callback, fQualities, vs, aP, mp3P,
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
                if (isLatest(key)) {
                    // O dialogo pode ter pegado nesta obtencao ja a
                    // meio: publicar tambem o que ficou para tras.
                    if (key != null && !key.equals(cachedInfoKey)) {
                        writeInfoCache(context, key, out);
                    }
                    publishDetails.run();
                    publishSelectors.run();
                    cachedVideoBytes = video;
                    cachedQualities = allQualities;
                    cachedQualityBytes = allVideoBytes;
                    cachedMaxQuality = maxQuality;
                    cachedAudioBytes = audio;
                    cachedMp3Bytes = mp3;
                    cachedSizesAt = System.currentTimeMillis();
                    // Por ultimo: quem le do cache ve tamanhos deste
                    // link, nunca os do video anterior.
                    cachedUrl = key;
                }
                if (key != null && !liveNow && maxQuality > 0) {
                    SHOWN.put(key, new Shown(allQualities,
                            allVideoBytes, audio, mp3));
                }
            } catch (Exception ignored) {
                if (VideoLinks.saysNoVideo(ignored.getMessage())) {
                    noVideoKey = key;
                }
                Quiet.note(ignored);
            } finally {
                // Cookies da sessao nao ficam no cache depois do uso.
                if (sizesCookieFile != null) sizesCookieFile.delete();
                // Outro pronto para o proximo link.
                YtDlpWarm.prepare(context);
            }
            final int[] qs = allQualities;
            final long[] vs = allVideoBytes;
            final long a = audio;
            final long mp3Bytes = mp3;
            java.util.List<SizeCallback> waiters;
            synchronized (IN_FLIGHT) {
                waiters = waiters(key);
                IN_FLIGHT.remove(key);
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
