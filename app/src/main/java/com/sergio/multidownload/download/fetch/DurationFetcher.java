package com.sergio.multidownload.download.fetch;

import com.sergio.multidownload.utils.Quiet;

import com.sergio.multidownload.services.CookieHelper;
import com.sergio.multidownload.services.YtDlpRuntime;
import com.sergio.multidownload.utils.UrlUtils;
import com.sergio.multidownload.utils.Watchdog;
import android.content.Context;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/** Duracao rapida, antes dos tamanhos: o dialogo mostra logo
 *  a opcao de trecho (>4 min) sem esperar pela extraccao
 *  completa dos formatos nem pelas sondas de tamanho.
 *
 *  Corrida paralela, primeiro positivo ganha e cancela os
 *  restantes: no YouTube fontes leves sem cookies (InnerTube
 *  player ANDROID_VR + ANDROID e pagina mobile, leitura em
 *  fluxo com paragem mal a duracao aparece); o yt-dlp so entra
 *  nas outras plataformas, ou no YouTube como recurso se as
 *  fontes leves falharem/demorarem — nunca em serie a seguir
 *  a uma pagina pesada. Cache por link e dedupe de pedidos
 *  simultaneos para o mesmo link. Corre sempre em threads
 *  proprias: nao atrasa a obtencao dos tamanhos. */
public final class DurationFetcher {
    private DurationFetcher() {}

    public interface Callback {
        void onDuration(long seconds);
    }

    private static final Pattern LENGTH_SECONDS = Pattern.compile(
            "\"lengthSeconds\"\\s*:\\s*\"?(\\d+)");
    private static final Pattern APPROX_MS = Pattern.compile(
            "\"approxDurationMs\"\\s*:\\s*\"?(\\d+)");
    // Live a decorrer nas fontes leves: isLive + inicio
    // (liveBroadcastDetails.startTimestamp). lengthSeconds
    // vem "0" e approxDurationMs seria a janela, nao a
    // duracao: sem isto o Trecho nunca aparecia numa live.
    private static final Pattern IS_LIVE = Pattern.compile(
            "\"isLive\"\\s*:\\s*true");
    private static final Pattern START_TIMESTAMP = Pattern.compile(
            "\"startTimestamp\"\\s*:\\s*\"([^\"]+)\"");

    // Timeouts curtos: a duracao e so para mostrar o trecho;
    // se uma fonte nao responde depressa, outra ganha ou o
    // yt-dlp/tamanhos acabam por a trazer.
    private static final int CONNECT_MS = 2000;
    private static final int READ_MS = 2500;
    // Prazo para as fontes leves do YouTube antes de juntar o
    // yt-dlp a corrida (antes, se todas falharem).
    private static final long LIGHT_GRACE_MS = 2800;
    private static final long YTDLP_WATCHDOG_MS = 8000;

    // Cache de duracoes por chave canonica: reabrir o dialogo
    // do mesmo link (ou voltar a um link anterior, cuja
    // duracao ja nao e a do cache de entrada unica do
    // SizeFetcher) mostra o trecho sem nova rede.
    private static final int MAX_CACHE = 64;
    private static final Map<String, Long> CACHE =
            Collections.synchronizedMap(
                    new LinkedHashMap<String, Long>(16, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(
                                Map.Entry<String, Long> eldest) {
                            return size() > MAX_CACHE;
                        }
                    });

    // Uma corrida por link: pedidos simultaneos juntam-se a
    // mesma em vez de duplicar rede/processos.
    private static final ConcurrentHashMap<String, Race> IN_FLIGHT =
            new ConcurrentHashMap<>();

    public static long cached(String key) {
        if (key == null) return 0;
        Long value = CACHE.get(key);
        return value == null ? 0 : value;
    }

    public static void remember(String key, long seconds) {
        if (key != null && seconds > 0) CACHE.put(key, seconds);
    }

    /** @param ytDlp juntar o yt-dlp se as fontes leves falharem;
     *  falso quando a extraccao dos tamanhos ja corre para o mesmo
     *  link: ela traz a duracao, e um segundo processo igual so
     *  atrasava os dois. */
    public static void fetch(Context context, String url, String cookies,
                      boolean ytDlp, Callback callback) {
        String key = UrlUtils.canonicalSizesKey(url);
        if (key == null) key = url;
        // Live conhecida: decorrido fresco, nunca o valor
        // congelado de uma leitura anterior.
        long liveElapsed = com.sergio.multidownload.utils
                .LiveInfo.elapsedSecondsFor(url);
        if (liveElapsed > 0) {
            callback.onDuration(liveElapsed);
            return;
        }
        long hit = cached(key);
        if (hit > 0) {
            callback.onDuration(hit);
            return;
        }
        Race race = new Race(key);
        Race existing = IN_FLIGHT.putIfAbsent(key, race);
        if (existing != null) {
            existing.addCallback(callback);
            return;
        }
        race.addCallback(callback);
        race.start(context, url, cookies, ytDlp);
    }

    private static void spawn(String name, Runnable task) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        thread.start();
    }

    /** Uma corrida para um link: primeiro positivo entrega a
     *  todos os callbacks uma so vez e cancela o resto. */
    private static final class Race {
        private final String key;
        private final AtomicBoolean done = new AtomicBoolean();
        private final AtomicInteger active = new AtomicInteger();
        private final List<Callback> callbacks = new ArrayList<>();
        private final Set<HttpURLConnection> connections =
                ConcurrentHashMap.newKeySet();
        private final Object lock = new Object();
        private volatile String ytDlpPid;
        private int lightRemaining;

        Race(String key) {
            this.key = key;
        }

        void addCallback(Callback callback) {
            synchronized (callbacks) {
                if (!done.get()) {
                    callbacks.add(callback);
                    return;
                }
            }
            // Corrida acabou entre o dedupe e o registo:
            // entregar do cache, se houve vencedor.
            long hit = cached(key);
            if (hit > 0) callback.onDuration(hit);
        }

        void start(Context context, String url, String cookies,
                boolean ytDlp) {
            String id = UrlUtils.youtubeVideoId(url);
            // Id fora do alfabeto do YouTube nao vai para URLs
            // nem JSON construidos a mao; o yt-dlp trata do
            // link original.
            if (id != null && !id.matches("[A-Za-z0-9_-]{5,20}")) {
                id = null;
            }
            if (id == null) {
                // Outras plataformas: so yt-dlp.
                sourceStarted();
                if (!ytDlp) {
                    sourceFinished();
                    return;
                }
                spawn("vd-duration-ytdlp",
                        () -> ytDlpSource(context, url, cookies));
                return;
            }
            final String videoId = id;
            synchronized (lock) {
                lightRemaining = 3;
            }
            sourceStarted();
            spawn("vd-duration-innertube-vr",
                    () -> lightSource(() -> innerTubeDuration(
                            videoId, true)));
            sourceStarted();
            spawn("vd-duration-innertube-android",
                    () -> lightSource(() -> innerTubeDuration(
                            videoId, false)));
            sourceStarted();
            spawn("vd-duration-mobile-page",
                    () -> lightSource(() -> mobilePageDuration(
                            videoId)));
            // Coordenador: junta o yt-dlp se as fontes leves
            // falharem todas ou passarem o prazo curto. Conta
            // como fonte activa ate decidir, para a corrida
            // nao ser dada por perdida antes disso.
            sourceStarted();
            spawn("vd-duration-coordinator", () -> {
                try {
                    long deadline = System.currentTimeMillis()
                            + LIGHT_GRACE_MS;
                    synchronized (lock) {
                        while (!done.get() && lightRemaining > 0) {
                            long wait = deadline
                                    - System.currentTimeMillis();
                            if (wait <= 0) break;
                            try {
                                lock.wait(wait);
                            } catch (InterruptedException ignored) {
                                break;
                            }
                        }
                    }
                    if (ytDlp && !done.get()) {
                        sourceStarted();
                        spawn("vd-duration-ytdlp", () ->
                                ytDlpSource(context, url, cookies));
                    }
                } finally {
                    sourceFinished();
                }
            });
        }

        private interface LightCall {
            long run();
        }

        private void lightSource(LightCall call) {
            try {
                long seconds = call.run();
                if (seconds > 0) deliver(seconds);
            } catch (Exception ignored) {
                Quiet.note(ignored);
            } finally {
                synchronized (lock) {
                    lightRemaining--;
                    lock.notifyAll();
                }
                sourceFinished();
            }
        }

        private void ytDlpSource(Context context, String url,
                                 String cookies) {
            try {
                long seconds = ytDlpDuration(context, url, cookies);
                if (seconds > 0) deliver(seconds);
            } catch (Exception ignored) {
                Quiet.note(ignored);
            } finally {
                sourceFinished();
            }
        }

        private void sourceStarted() {
            active.incrementAndGet();
        }

        private void sourceFinished() {
            if (active.decrementAndGet() == 0 && !done.get()) {
                // Sem vencedor: libertar o dedupe para o
                // proximo pedido voltar a tentar (sem cache
                // negativo).
                IN_FLIGHT.remove(key, this);
            }
        }

        private void deliver(long seconds) {
            if (!done.compareAndSet(false, true)) return;
            // Live: nao congelar o decorrido no cache; ele
            // calcula-se do inicio a cada leitura (LiveInfo).
            if (!com.sergio.multidownload.utils.LiveInfo
                    .isLiveKey(key)) {
                remember(key, seconds);
            }
            IN_FLIGHT.remove(key, this);
            // Cancelar os perdedores ja: nao gastar rede/CPU
            // nem competir com a obtencao dos tamanhos.
            for (HttpURLConnection conn : connections) {
                try {
                    conn.disconnect();
                } catch (Exception ignored) {
                    Quiet.note(ignored);
                }
            }
            String pid = ytDlpPid;
            if (pid != null) {
                try {
                    YoutubeDL.getInstance().destroyProcessById(pid);
                } catch (Exception ignored) {
                    Quiet.note(ignored);
                }
            }
            synchronized (lock) {
                lock.notifyAll();
            }
            List<Callback> targets;
            synchronized (callbacks) {
                targets = new ArrayList<>(callbacks);
                callbacks.clear();
            }
            for (Callback target : targets) {
                try {
                    target.onDuration(seconds);
                } catch (Exception ignored) {
                    Quiet.note(ignored);
                }
            }
        }

        // InnerTube player sem cookies: videoDetails traz
        // lengthSeconds; a resposta le-se em fluxo e a
        // ligacao fecha mal a duracao aparece, sem descarregar
        // a lista de formatos toda.
        private long innerTubeDuration(String id, boolean vr) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(
                        "https://www.youtube.com/youtubei/v1/player"
                                + "?prettyPrint=false")
                        .openConnection();
                connections.add(conn);
                if (done.get()) return 0;
                conn.setConnectTimeout(CONNECT_MS);
                conn.setReadTimeout(READ_MS);
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type",
                        "application/json");
                conn.setRequestProperty("Accept-Encoding", "gzip");
                String body;
                if (vr) {
                    conn.setRequestProperty("User-Agent",
                            "com.google.android.apps.youtube.vr.oculus"
                                    + "/1.60.19 (Linux; U; Android 12L;"
                                    + " Quest 3 Build/SQ3A.220605.009.A1)"
                                    + " gzip");
                    conn.setRequestProperty("X-YouTube-Client-Name",
                            "28");
                    conn.setRequestProperty("X-YouTube-Client-Version",
                            "1.60.19");
                    body = "{\"context\":{\"client\":{"
                            + "\"clientName\":\"ANDROID_VR\","
                            + "\"clientVersion\":\"1.60.19\","
                            + "\"deviceMake\":\"Oculus\","
                            + "\"deviceModel\":\"Quest 3\","
                            + "\"androidSdkVersion\":32,"
                            + "\"osName\":\"Android\","
                            + "\"osVersion\":\"12L\","
                            + "\"hl\":\"pt\",\"gl\":\"PT\","
                            + "\"utcOffsetMinutes\":0}},"
                            + "\"videoId\":\"" + id + "\","
                            + "\"playbackContext\":{"
                            + "\"contentPlaybackContext\":{"
                            + "\"html5Preference\":"
                            + "\"HTML5_PREF_WANTS\"}},"
                            + "\"racyCheckOk\":true,"
                            + "\"contentCheckOk\":true}";
                } else {
                    conn.setRequestProperty("User-Agent",
                            "com.google.android.youtube/19.09.37"
                                    + " (Linux; U; Android 11) gzip");
                    conn.setRequestProperty("X-YouTube-Client-Name",
                            "3");
                    conn.setRequestProperty("X-YouTube-Client-Version",
                            "19.09.37");
                    body = "{\"context\":{\"client\":{"
                            + "\"clientName\":\"ANDROID\","
                            + "\"clientVersion\":\"19.09.37\","
                            + "\"androidSdkVersion\":30,"
                            + "\"osName\":\"Android\","
                            + "\"osVersion\":\"11\","
                            + "\"hl\":\"pt\",\"gl\":\"PT\","
                            + "\"utcOffsetMinutes\":0}},"
                            + "\"videoId\":\"" + id + "\","
                            + "\"racyCheckOk\":true,"
                            + "\"contentCheckOk\":true}";
                }
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
                if (conn.getResponseCode() != 200) return 0;
                return scan(conn, 512 * 1024);
            } catch (Exception ignored) {
                return 0;
            } finally {
                if (conn != null) {
                    connections.remove(conn);
                    conn.disconnect();
                }
            }
        }

        // Pagina mobile sem cookies: mais leve que a www e o
        // lengthSeconds vem no player response inicial.
        private long mobilePageDuration(String id) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(
                        "https://m.youtube.com/watch?v=" + id)
                        .openConnection();
                connections.add(conn);
                if (done.get()) return 0;
                conn.setConnectTimeout(CONNECT_MS);
                conn.setReadTimeout(READ_MS);
                conn.setRequestProperty("User-Agent",
                        "Mozilla/5.0 (Linux; Android 14)"
                                + " AppleWebKit/537.36 (KHTML, like Gecko)"
                                + " Chrome/124.0 Mobile Safari/537.36");
                conn.setRequestProperty("Accept-Language",
                        "pt-PT,pt;q=0.9");
                conn.setRequestProperty("Accept-Encoding", "gzip");
                if (conn.getResponseCode() != 200) return 0;
                return scan(conn, 384 * 1024);
            } catch (Exception ignored) {
                return 0;
            } finally {
                if (conn != null) {
                    connections.remove(conn);
                    conn.disconnect();
                }
            }
        }

        // Leitura em fluxo a procura da duracao: so a janela
        // nova (mais a cauda da anterior, para um padrao
        // partido entre blocos) e pesquisada, e a leitura
        // para no primeiro valor positivo ou no tecto.
        private long scan(HttpURLConnection conn, int maxBytes)
                throws Exception {
            InputStream raw = conn.getInputStream();
            String encoding = conn.getContentEncoding();
            if (encoding != null
                    && encoding.toLowerCase(java.util.Locale.ROOT).contains("gzip")) {
                raw = new GZIPInputStream(raw);
            }
            try (InputStream in = new BufferedInputStream(raw)) {
                byte[] buf = new byte[8192];
                String tail = "";
                int total = 0;
                int read;
                boolean liveSeen = false;
                while (!done.get() && total < maxBytes
                        && (read = in.read(buf)) > 0) {
                    total += read;
                    // Padroes ASCII: ISO-8859-1 evita custo e
                    // problemas de sequencias UTF-8 partidas.
                    String window = tail + new String(buf, 0, read,
                            StandardCharsets.ISO_8859_1);
                    if (IS_LIVE.matcher(window).find()) {
                        liveSeen = true;
                    }
                    if (liveSeen) {
                        Matcher start =
                                START_TIMESTAMP.matcher(window);
                        if (start.find()) {
                            long startEpoch = parseIsoEpoch(
                                    start.group(1));
                            if (startEpoch > 0) {
                                com.sergio.multidownload.utils
                                        .LiveInfo.rememberStart(
                                                key, startEpoch);
                                return Math.max(1,
                                        System.currentTimeMillis()
                                                / 1000 - startEpoch);
                            }
                        }
                        // Live sem inicio ainda na janela:
                        // continuar a ler, nao entregar
                        // lengthSeconds/approx como duracao.
                        tail = window.length() > 128
                                ? window.substring(
                                        window.length() - 128)
                                : window;
                        continue;
                    }
                    Matcher length = LENGTH_SECONDS.matcher(window);
                    if (length.find()) {
                        long seconds =
                                Long.parseLong(length.group(1));
                        if (seconds > 0) return seconds;
                    }
                    Matcher approx = APPROX_MS.matcher(window);
                    if (approx.find()) {
                        long seconds = Math.round(
                                Long.parseLong(approx.group(1))
                                        / 1000.0);
                        if (seconds > 0) return seconds;
                    }
                    tail = window.length() > 128
                            ? window.substring(window.length() - 128)
                            : window;
                }
            }
            return 0;
        }

        // Outras plataformas (e recurso no YouTube): so a
        // duracao, sem formatos (--flat-playlist + --print),
        // em paralelo com a extraccao dos tamanhos. YouTube
        // anonimo visionos, sem cookies, como nos tamanhos;
        // nas outras, cookies da sessao.
        private long ytDlpDuration(Context context, String url,
                                   String cookies) {
            File cookieFile = null;
            try {
                if (done.get()) return 0;
                YtDlpRuntime.ensureYtDlpInit(context);
                if (done.get()) return 0;
                YoutubeDLRequest request = new YoutubeDLRequest(url);
                request.addOption("--skip-download");
                request.addOption("--no-playlist");
                request.addOption("--flat-playlist");
                request.addOption("--no-warnings");
                request.addOption("--socket-timeout", "3");
                request.addOption("--retries", "0");
                request.addOption("--extractor-retries", "0");
                // Live: duration vem vazia/0; is_live +
                // release_timestamp dao o decorrido.
                request.addOption("--print",
                        "%(duration)s|%(is_live)s|%(live_status)s"
                                + "|%(release_timestamp)s"
                                + "|%(timestamp)s");
                if (UrlUtils.isYouTubeUrl(url)) {
                    request.addOption("--extractor-args",
                            "youtube:player_client=visionos");
                } else if (cookies != null && !cookies.isEmpty()) {
                    cookieFile = CookieHelper.writeCookiesFile(
                            context, url, cookies, "duration");
                    if (cookieFile != null) {
                        request.addOption("--cookies",
                                cookieFile.getAbsolutePath());
                    }
                }
                String pid = "vd-duration-" + System.nanoTime();
                ytDlpPid = pid;
                if (done.get()) return 0;
                Watchdog.watchdog(pid, YTDLP_WATCHDOG_MS);
                String out = YoutubeDL.getInstance()
                        .execute(request, pid, null).getOut().trim();
                for (String line : out.split("\\n")) {
                    String[] parts = line.trim().split("\\|", -1);
                    boolean live = parts.length > 2
                            && ("True".equals(parts[1].trim())
                            || "is_live".equals(parts[2].trim()));
                    if (live) {
                        long now = System.currentTimeMillis()
                                / 1000;
                        long start = parseLong(parts.length > 3
                                ? parts[3] : "");
                        if (start <= 0 || start > now) {
                            start = parseLong(parts.length > 4
                                    ? parts[4] : "");
                        }
                        double duration = parseDouble(parts[0]);
                        if ((start <= 0 || start > now)
                                && duration > 0) {
                            start = now - Math.round(duration);
                        }
                        if (start > 0 && start <= now) {
                            com.sergio.multidownload.utils
                                    .LiveInfo.rememberStart(
                                            key, start);
                            return Math.max(1, now - start);
                        }
                        continue;
                    }
                    double value = parseDouble(parts[0]);
                    if (value > 0) return Math.round(value);
                }
            } catch (Exception ignored) {
            } finally {
                if (cookieFile != null) cookieFile.delete();
            }
            return 0;
        }
    }

    private static long parseLong(String text) {
        try {
            return Math.round(Double.parseDouble(text.trim()));
        } catch (Exception ignored) {
            return 0;
        }
    }

    private static double parseDouble(String text) {
        try {
            return Double.parseDouble(text.trim());
        } catch (Exception ignored) {
            return 0;
        }
    }

    /** ISO 8601 do liveBroadcastDetails -> epoch s; 0 se nao. */
    private static long parseIsoEpoch(String text) {
        String normalized = text.trim().replace("Z", "+00:00");
        String[] patterns = {
                "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
                "yyyy-MM-dd'T'HH:mm:ssXXX"};
        for (String pattern : patterns) {
            try {
                java.text.SimpleDateFormat format =
                        new java.text.SimpleDateFormat(pattern,
                                java.util.Locale.US);
                java.util.Date date = format.parse(normalized);
                if (date != null) return date.getTime() / 1000;
            } catch (Exception ignored) {
            }
        }
        return 0;
    }
}
