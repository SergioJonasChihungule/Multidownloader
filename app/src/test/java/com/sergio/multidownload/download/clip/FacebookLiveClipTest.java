package com.sergio.multidownload.download.clip;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.sergio.multidownload.download.engine.YtDlpService;
import com.sergio.multidownload.models.DownloadJob;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** Arranque do trecho de uma live do Facebook com a extraccao
 *  tal como o yt-dlp a entrega (sem is_live), contra um servidor
 *  local. A juncao final precisa do ffmpeg do telemovel: aqui
 *  verifica-se que os segmentos certos sao mesmo pedidos. */
public class FacebookLiveClipTest {
    private static final int ELAPSED = 600;
    private static final int WINDOW_START = 560;

    private final Set<String> asked = ConcurrentHashMap.newKeySet();
    private final AtomicInteger firstBytes = new AtomicInteger();
    private ServerSocket server;
    private long startMs;

    @Before public void start() throws Exception {
        startMs = System.currentTimeMillis() - ELAPSED * 1000L;
        server = new ServerSocket(0, 50,
                InetAddress.getByName("127.0.0.1"));
        Thread loop = new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    Socket socket = server.accept();
                    new Thread(() -> answer(socket)).start();
                } catch (Exception closed) {
                    return;
                }
            }
        });
        loop.setDaemon(true);
        loop.start();
    }

    @After public void stop() throws Exception {
        server.close();
    }

    private void answer(Socket socket) {
        try (Socket s = socket) {
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(s.getInputStream()));
            String path = in.readLine().split(" ")[1];
            String line;
            while ((line = in.readLine()) != null
                    && !line.isEmpty()) { }
            asked.add(path);
            byte[] body = path.contains(".mpd")
                    ? manifest().getBytes(StandardCharsets.UTF_8)
                    : new byte[2048];
            OutputStream out = s.getOutputStream();
            out.write(("HTTP/1.1 200 OK\r\nContent-Length: "
                    + body.length + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            out.write(body);
            out.flush();
        } catch (Exception ignored) {
        }
    }

    private String root() {
        return "http://127.0.0.1:" + server.getLocalPort() + "/";
    }

    private String set(String id, String mime, String codecs) {
        return "<AdaptationSet><SegmentTemplate timescale='1000' "
                + "initialization='" + id + "/init.mp4' "
                + "media='" + id + "/t$Time$.m4s'>"
                + "<SegmentTimeline FBPredictedMedia='" + id
                + "/n$Number$.m4s' FBPredictedMediaStartNumber='0' "
                + "FBPredictedMediaEndNumber='299' FBStartPts='0'>"
                + "<S t='" + WINDOW_START * 1000 + "' d='2000' "
                + "r='19'/></SegmentTimeline></SegmentTemplate>"
                + "<Representation id='" + id + "' mimeType='" + mime
                + "' codecs='" + codecs + "' height='720' "
                + "bandwidth='800000'/></AdaptationSet>";
    }

    private String manifest() {
        return "<MPD type='dynamic' availabilityStartTime='"
                + java.time.Instant.ofEpochMilli(startMs)
                + "'><Period start='PT0S'>"
                + set("v", "video/mp4", "avc1.4d401f")
                + set("a", "audio/mp4", "mp4a.40.2")
                + "</Period></MPD>";
    }

    private JSONObject format(String id, String vcodec,
                              String acodec) throws Exception {
        JSONArray fragments = new JSONArray()
                .put(new JSONObject().put("path", id + "/init.mp4"));
        for (int t = WINDOW_START; t < ELAPSED; t += 2) {
            fragments.put(new JSONObject()
                    .put("path", id + "/t" + t * 1000 + ".m4s")
                    .put("duration", 2.0));
        }
        return new JSONObject().put("format_id", id)
                .put("protocol", "http_dash_segments")
                .put("url", root() + "live.mpd")
                .put("manifest_url", root() + "live.mpd")
                .put("fragment_base_url", "")
                .put("vcodec", vcodec).put("acodec", acodec)
                .put("height", "none".equals(vcodec) ? 0 : 720)
                .put("fragments", fragments);
    }

    private Set<String> run(String id, long fromSec, long toSec)
            throws Exception {
        String url = "https://www.facebook.com/watch/live/?v=" + id;
        LiveStreamCache.remember(url, new JSONObject()
                .put("extractor_key", "Facebook")
                .put("title", "live")
                .put("is_live", JSONObject.NULL)
                .put("live_status", JSONObject.NULL)
                .put("timestamp", startMs / 1000)
                .put("formats", new JSONArray()
                        .put(format("a", "none", "mp4a.40.2"))
                        .put(format("v", "avc1.4d401f", "none"))));
        DownloadJob job = new DownloadJob();
        job.url = url;
        job.token = new Object();
        job.maxHeight = 1080;
        job.clipStartMs = fromSec * 1000;
        job.clipEndMs = toSec * 1000;
        job.dir = java.nio.file.Files
                .createTempDirectory("clip").toFile();
        try {
            new YtDlpService().clipDownloader.tryDirectLive(job,
                    firstBytes::incrementAndGet);
        } catch (Throwable semFfmpeg) {
            // Fora do telemovel nao ha ffmpeg para juntar.
        } finally {
            File[] left = job.dir.listFiles();
            if (left != null) for (File f : left) f.delete();
            job.dir.delete();
        }
        return new TreeSet<>(asked);
    }

    @Test(timeout = 30000)
    public void trechoRecenteArrancaPelosSegmentosDoDialogo()
            throws Exception {
        Set<String> got = run("11111", 570, 580);
        assertTrue("sem primeiro byte: " + got,
                firstBytes.get() > 0);
        assertTrue(got.toString(), got.contains("/v/init.mp4"));
        assertTrue(got.toString(), got.contains("/v/t572000.m4s"));
        assertTrue(got.toString(), got.contains("/a/t572000.m4s"));
    }

    @Test(timeout = 30000)
    public void trechoAntigoVaiBuscarSegmentosForaDaJanela()
            throws Exception {
        Set<String> got = run("22222", 100, 110);
        assertTrue("sem primeiro byte: " + got,
                firstBytes.get() > 0);
        // 100-110 s em segmentos de 2 s: numeros 50 a 54.
        long wanted = got.stream().filter(p ->
                p.matches("/v/n5[0-4]\\.m4s\\?_nc_sc=1")).count();
        assertEquals(got.toString(), 5, wanted);
        assertTrue(got.toString(), got.stream()
                .noneMatch(p -> p.startsWith("/v/t")));
    }
}
