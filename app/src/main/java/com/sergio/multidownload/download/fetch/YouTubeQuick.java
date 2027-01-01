package com.sergio.multidownload.download.fetch;

import com.sergio.multidownload.utils.PlainText;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.utils.UrlUtils;
import java.io.ByteArrayOutputStream;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.FutureTask;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Titulo, duracao e tamanhos de um video do YouTube num so pedido,
 *  sem arrancar o yt-dlp. Usa o mesmo cliente (visionos) e a mesma
 *  escolha de formatos, por isso os numeros sao os da extraccao, so
 *  que chegam segundos antes. Serve para mostrar e para tocar logo o
 *  video de uma musica: os links e os formatos a descarregar
 *  continuam a vir do yt-dlp. */
public final class YouTubeQuick {
    private static final String CLIENT_VERSION = "1.02";
    private static final String USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3)"
                    + " AppleWebKit/605.1.15 (KHTML, like Gecko)"
                    + " Version/26.0 Safari/605.1.15";
    private static final Pattern CODECS =
            Pattern.compile("codecs=\"([^\"]*)\"");
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAX_CACHE = 64;
    // Os enderecos dos streams acabam ao fim de umas 6 horas.
    private static final long STREAM_MAX_AGE_MS = 2 * 3600 * 1000L;
    private static final Map<String, YouTubeQuick> CACHE =
            Collections.synchronizedMap(
                    new LinkedHashMap<String, YouTubeQuick>(
                            16, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(
                                Map.Entry<String, YouTubeQuick> eldest) {
                            return size() > MAX_CACHE;
                        }
                    });
    // Um pedido por video: o dialogo e os Recentes partilham-no.
    private static final ConcurrentHashMap<String,
            FutureTask<YouTubeQuick>> IN_FLIGHT =
            new ConcurrentHashMap<>();

    public final String title;
    public final long duration;
    /** Volume que o YouTube mediu, em LUFS; NaN se nao o disser. */
    public final double loudness;
    final int[] qualities;
    /** Video e som ate 480p (PreviewPair); null se nao houver. */
    public final String stream;
    /** Manifesto HLS, a reserva do stream; null se nao houver. */
    public final String hls;
    private final long fetchedAt = System.currentTimeMillis();
    private final FormatLevels levels;
    // Capa embutida no audio; -1 enquanto nao se sabe.
    private volatile long coverBytes = -1;

    private YouTubeQuick(String title, long duration,
            double loudness, FormatLevels levels, String stream,
            String hls) {
        this.stream = stream;
        this.hls = hls;
        this.loudness = loudness;
        this.title = title;
        this.duration = duration;
        this.levels = levels;
        this.qualities = levels.allQualities;
    }

    public static YouTubeQuick cached(String url) {
        String id = videoId(url);
        return id == null ? null : CACHE.get(id);
    }

    /** Cabecalhos com que os streams tem de ser pedidos. */
    public static Map<String, String> streamHeaders() {
        return Collections.singletonMap("User-Agent", USER_AGENT);
    }

    private boolean streamsExpired() {
        return System.currentTimeMillis() - fetchedAt
                > STREAM_MAX_AGE_MS;
    }

    /** Id valido de um video do YouTube, ou null. */
    static String videoId(String url) {
        String id = UrlUtils.youtubeVideoId(url);
        return id != null && id.matches("[A-Za-z0-9_-]{5,20}")
                ? id : null;
    }

    /** Bloqueia ate haver resposta; null se nao for do YouTube, se
     *  o site a recusar ou se for um directo. */
    public static YouTubeQuick get(String url) {
        String id = videoId(url);
        if (id == null) return null;
        YouTubeQuick hit = CACHE.get(id);
        if (hit != null && !hit.streamsExpired()) return hit;
        FutureTask<YouTubeQuick> task =
                new FutureTask<>(() -> parse(request(id)));
        FutureTask<YouTubeQuick> running =
                IN_FLIGHT.putIfAbsent(id, task);
        if (running == null) {
            running = task;
            try {
                task.run();
                YouTubeQuick found = task.get();
                if (found != null) CACHE.put(id, found);
            } catch (Exception ignored) {
                Quiet.note(ignored);
            } finally {
                IN_FLIGHT.remove(id, task);
            }
        }
        try {
            return running.get();
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Completa o que falta com pedidos de 1 byte: a capa (vai
     *  dentro do audio) e os formatos sem tamanho na resposta. */
    public synchronized void complete(String url) {
        if (coverBytes >= 0) return;
        String covers = "https://i.ytimg.com/vi/" + videoId(url);
        long[] bytes = {0};
        Thread coverProbe = new Thread(() -> {
            long size = SizeProbe.probeUrlSize(
                    covers + "/maxresdefault.jpg");
            bytes[0] = size > 0 ? size : SizeProbe.probeUrlSize(
                    covers + "/hqdefault.jpg");
        });
        coverProbe.start();
        List<JSONObject> need = new ArrayList<>();
        List<Integer> needLevel = new ArrayList<>();
        for (int level : levels.qualityIdx) {
            if (levels.levelSize[level] == 0
                    && levels.levelFormat[level] != null) {
                need.add(levels.levelFormat[level]);
                needLevel.add(level);
            }
        }
        long[] sizes = SizeProbe.probeExactSizes(need);
        for (int i = 0; i < sizes.length; i++) {
            levels.levelSize[needLevel.get(i)] = sizes[i];
        }
        try {
            coverProbe.join(3500);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
        coverBytes = bytes[0];
    }

    /** Tamanhos alinhados com as qualidades; 0 = por saber. */
    long[] videoBytes() {
        long[] sizes = new long[qualities.length];
        for (int i = 0; i < sizes.length; i++) {
            int level = levels.qualityIdx.get(i);
            long video = levels.levelSize[level];
            if (levels.levelHasAudio[level]) {
                sizes[i] = video;
                continue;
            }
            long audio = levels.levelUseM4a[level]
                    && levels.bestM4aFormat != null
                    ? levels.bestM4a : levels.bestAudio;
            sizes[i] = video > 0 && audio > 0 ? video + audio : 0;
        }
        return sizes;
    }

    /** 0 ate se saber a capa. */
    long audioBytes() {
        long audio = levels.bestM4aFormat != null
                ? levels.bestM4a : levels.bestAudio;
        if (coverBytes < 0 || audio <= 0) return 0;
        return coverBytes > 0 ? audio + coverBytes + 1024L : audio;
    }

    /** 0 ate se saber a capa. */
    long mp3Bytes() {
        return coverBytes < 0 ? 0 : SizeProbe.mp3FinalSize(duration,
                "maxresdefault", coverBytes);
    }

    /** Tamanho do ficheiro para um pedido; 0 se por saber. */
    public long bytesFor(boolean audioOnly, boolean mp3,
            int maxHeight) {
        if (audioOnly) return mp3 ? mp3Bytes() : audioBytes();
        long[] sizes = videoBytes();
        long best = 0;
        int bestQuality = 0;
        for (int i = 0; i < sizes.length; i++) {
            if (qualities[i] <= maxHeight
                    && qualities[i] > bestQuality) {
                bestQuality = qualities[i];
                best = sizes[i];
            }
        }
        return best;
    }

    private static String request(String id) throws Exception {
        return post("player", body(id), USER_AGENT, "101",
                CLIENT_VERSION);
    }

    /** Pedido a API do YouTube; null se o site recusar. */
    static String post(String method, JSONObject body,
            String userAgent, String client, String version)
            throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(
                "https://www.youtube.com/youtubei/v1/" + method
                        + "?prettyPrint=false").openConnection();
        try {
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(5000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("User-Agent", userAgent);
            conn.setRequestProperty("X-YouTube-Client-Name", client);
            conn.setRequestProperty("X-YouTube-Client-Version",
                    version);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body.toString()
                        .getBytes(StandardCharsets.UTF_8));
            }
            if (conn.getResponseCode() != 200) return null;
            ByteArrayOutputStream text = new ByteArrayOutputStream();
            // O gzip pede-se e abre-se sozinho no HttpURLConnection.
            try (InputStream in = conn.getInputStream()) {
                byte[] buffer = new byte[16384];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    text.write(buffer, 0, read);
                    if (text.size() > MAX_BYTES) return null;
                }
            }
            return new String(text.toByteArray(),
                    StandardCharsets.UTF_8);
        } finally {
            conn.disconnect();
        }
    }

    static JSONObject body(String id) throws Exception {
        // hl=en como o yt-dlp: noutro idioma o titulo podia vir
        // traduzido.
        JSONObject client = new JSONObject()
                .put("clientName", "VISIONOS")
                .put("clientVersion", CLIENT_VERSION)
                .put("deviceMake", "Apple")
                .put("deviceModel", "RealityDevice17,1")
                .put("osName", "visionOS")
                .put("osVersion", "26.5.23O471")
                .put("userAgent", USER_AGENT)
                .put("hl", "en")
                .put("timeZone", "UTC")
                .put("utcOffsetMinutes", 0);
        return new JSONObject()
                .put("context", new JSONObject().put("client", client))
                .put("videoId", id)
                .put("racyCheckOk", true)
                .put("contentCheckOk", true);
    }

    /** null sem formatos que se possam mostrar. */
    static YouTubeQuick parse(String text) throws Exception {
        if (text == null) return null;
        JSONObject json = new JSONObject(text);
        JSONObject details = json.optJSONObject("videoDetails");
        JSONObject streaming = json.optJSONObject("streamingData");
        // Directo: o tamanho e a duracao ainda crescem.
        if (details == null || streaming == null
                || details.optBoolean("isLive")) return null;
        long duration = details.optLong("lengthSeconds", 0);
        if (duration <= 0) return null;
        JSONArray formats = new JSONArray();
        addFormats(formats, streaming.optJSONArray("formats"));
        addFormats(formats, streaming.optJSONArray("adaptiveFormats"));
        if (formats.length() == 0) return null;
        return new YouTubeQuick(
                PlainText.of(details.optString("title", "")),
                duration, loudness(json),
                new FormatLevels(new JSONObject(), formats),
                playable(streaming.optJSONArray("adaptiveFormats")),
                streaming.optString("hlsManifestUrl", null));
    }

    /** Par a tocar; so a faixa de som original, nao as dobradas. */
    private static String playable(JSONArray source) throws Exception {
        JSONArray original = new JSONArray();
        for (int i = 0; source != null && i < source.length(); i++) {
            JSONObject f = source.optJSONObject(i);
            if (f == null) continue;
            JSONObject track = f.optJSONObject("audioTrack");
            if (track == null || track.optBoolean("audioIsDefault")) {
                original.put(f);
            }
        }
        JSONArray formats = new JSONArray();
        addFormats(formats, original);
        return PreviewPair.choose(formats);
    }

    /** loudnessDb: quanto passa dos -14 LUFS a que o YouTube toca. */
    private static double loudness(JSONObject json) {
        JSONObject player = json.optJSONObject("playerConfig");
        JSONObject audio = player == null ? null
                : player.optJSONObject("audioConfig");
        return audio == null ? Double.NaN
                : audio.optDouble("loudnessDb", Double.NaN) - 14;
    }

    /** Os campos com os nomes e as contas do yt-dlp, para a escolha
     *  dos formatos ser a mesma. */
    private static void addFormats(JSONArray out, JSONArray source)
            throws Exception {
        if (source == null) return;
        for (int i = 0; i < source.length(); i++) {
            JSONObject f = source.optJSONObject(i);
            if (f == null || f.has("targetDurationSec")
                    || f.has("drmFamilies")
                    || "FORMAT_STREAM_TYPE_OTF".equals(
                            f.optString("type"))) continue;
            String mime = f.optString("mimeType", "");
            Matcher codecs = CODECS.matcher(mime);
            if (!codecs.find()) continue;
            boolean audioOnly = mime.startsWith("audio/");
            boolean both = codecs.group(1).contains(",");
            boolean mp4 = mime.startsWith("audio/mp4")
                    || mime.startsWith("video/mp4");
            double bitrate = f.optDouble("averageBitrate",
                    f.optDouble("bitrate", 0));
            JSONObject format = new JSONObject()
                    .put("format_id", f.optString("itag", ""))
                    .put("ext", !mp4 ? "webm"
                            : audioOnly ? "m4a" : "mp4")
                    .put("vcodec", audioOnly ? "none"
                            : codecs.group(1))
                    .put("acodec", audioOnly || both
                            ? "audio" : "none")
                    .put("height", f.optInt("height", 0))
                    .put("tbr", bitrate / 1000)
                    .put("filesize", f.optLong("contentLength", 0))
                    .put("url", f.optString("url", ""))
                    .put("protocol", "https");
            out.put(format);
        }
    }
}
