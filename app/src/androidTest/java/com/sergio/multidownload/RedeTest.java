package com.sergio.multidownload;

import static org.junit.Assert.*;

import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import androidx.test.platform.app.InstrumentationRegistry;
import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.download.engine.YtDlpService;
import com.sergio.multidownload.download.fetch.SizeFetcher;
import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.ui.MainActivity;
import java.io.*;
import org.json.*;
import org.junit.*;
import org.junit.runners.MethodSorters;

@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class RedeTest {
    static final String H = "http://10.0.2.2:8000/";
    Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
    UiAutomation ui = InstrumentationRegistry.getInstrumentation().getUiAutomation();

    String sh(String cmd) throws Exception {
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(cmd))) {
            return new String(in.readAllBytes());
        }
    }
    void net(boolean on) throws Exception {
        String v = on ? "enable" : "disable";
        sh("svc wifi " + v); sh("svc data " + v);
        Log.i("TesteRede", "REDE " + v);
    }
    @Before public void before() throws Exception {
        sh("appops set com.sergio.multidownload MANAGE_EXTERNAL_STORAGE allow");
        sh("pm grant com.sergio.multidownload android.permission.POST_NOTIFICATIONS");
        sh("mkdir -p /sdcard/Download/teste");
        net(true); Thread.sleep(8000);
        Intent i = new Intent(c, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        i.putExtra("open_recents", true);
        c.startActivity(i); Thread.sleep(4000);
    }
    @After public void after() throws Exception { net(true); }

    JSONObject format(String id, String file, String ext, boolean video, long size) throws Exception {
        return new JSONObject().put("format_id", id).put("url", H + file).put("ext", ext)
                .put("protocol", "http").put("vcodec", video ? "avc1.42" : "none")
                .put("acodec", video ? "none" : "mp4a.40.2").put("height", video ? 360 : 0)
                .put("tbr", video ? 3000 : 256).put("filesize", size);
    }
    long size(String file) throws Exception {
        java.net.HttpURLConnection h = (java.net.HttpURLConnection) new java.net.URL(H + file).openConnection();
        h.setRequestMethod("HEAD");
        return h.getContentLengthLong();
    }
    void info(String url, String v, String a) throws Exception {
        JSONObject info = new JSONObject().put("id", v).put("title", "Teste " + v).put("duration", 60)
                .put("webpage_url", url).put("extractor", "generic").put("extractor_key", "Generic")
                .put("formats", new JSONArray().put(format("a1", a, "m4a", false, size(a)))
                        .put(format("v1", v, "mp4", true, size(v))));
        try (FileWriter w = new FileWriter(new File(c.getCacheDir(), "vd-info-cache.json"))) { w.write(info.toString()); }
        SizeFetcher.cachedInfoAt = System.currentTimeMillis();
        SizeFetcher.cachedInfoKey = url;
    }
    void start(String url) {
        c.startForegroundService(new Intent(c, YtDlpService.class).putExtra("url", url).putExtra("height", 720)
                .putExtra("known_title", "Teste " + url.substring(H.length())));
    }
    JSONObject rec(String url) {
        JSONArray l = DownloadStore.read(c);
        for (int i = 0; i < l.length(); i++) if (url.equals(l.optJSONObject(i).optString("url"))) return l.optJSONObject(i);
        return new JSONObject();
    }
    String last = "";
    String status(String url) {
        String s = rec(url).optString("status");
        if (!s.equals(last)) Log.i("TesteRede", s + " | " + rec(url).optString("detail"));
        return last = s;
    }
    void await(String url, String prefix, int seconds) throws Exception {
        long end = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < end) {
            String s = status(url);
            if (s.startsWith(prefix)) return;
            if (s.startsWith("Falhou")) fail(s + rec(url));
            Thread.sleep(150);
        }
        fail("esperava " + prefix + ", esta " + rec(url));
    }
    long bytes(String url) {
        for (DownloadJob j : YtDlpService.jobsById.values()) if (url.equals(j.url)) return j.downloadedBytes;
        return -1;
    }
    void awaitBytes(String url, long n) throws Exception {
        long end = System.currentTimeMillis() + 120000;
        while (bytes(url) < n) {
            status(url);
            if (System.currentTimeMillis() > end) fail("so " + bytes(url) + " " + rec(url));
            Thread.sleep(100);
        }
    }
    void shot(String name) throws Exception {
        sh("screencap -p /sdcard/Download/teste/" + name + ".png");
    }
    static final String W = "Pausado · Aguardando pela ligação";

    void dropTwice(String url, String tag) throws Exception {
        start(url);
        awaitBytes(url, 5_000_000);
        for (int i = 0; i < 2; i++) {
            net(false);
            await(url, W, 25);
            Thread.sleep(3000);
            long before = bytes(url);
            if (i == 0) {
                shot(tag + "-recentes");
                sh("cmd statusbar expand-notifications"); Thread.sleep(2000);
                shot(tag + "-notificacao");
                sh("cmd statusbar collapse"); Thread.sleep(9000);
            }
            assertTrue(status(url), status(url).startsWith(W));
            assertEquals(before, bytes(url));
            net(true);
            await(url, "A descarregar", 60);
            shot(tag + "-retomado");
            assertTrue(bytes(url) >= before);
            if (i == 0) awaitBytes(url, before + 4_000_000);
        }
        await(url, "Guardado", 180);
        Log.i("TesteRede", "FIM " + rec(url));
    }

    @Test public void t1_nativo() throws Exception {
        String url = H + "pagina1"; info(url, "v.mp4", "a.m4a"); dropTwice(url, "nativo");
    }
    @Test public void t2_ytdlp() throws Exception { dropTwice(H + "directo.mp4", "ytdlp"); }

    @Test public void t3_comecaSemRedeEPausa() throws Exception {
        String url = H + "pagina2"; info(url, "v2.mp4", "a2.m4a");
        net(false); Thread.sleep(4000);
        start(url);
        await(url, W, 20);
        long id = rec(url).optLong("id");
        Intent p = new Intent(c, YtDlpService.class).setAction("pause").putExtra("pause_id", id);
        c.startForegroundService(p); Thread.sleep(2000);
        assertTrue(status(url), status(url).startsWith("Pausado") && !status(url).startsWith(W));
        net(true); Thread.sleep(15000);
        assertTrue(status(url), status(url).startsWith("Pausado") && !status(url).startsWith(W));
        c.startForegroundService(p.setAction("resume"));
        await(url, "Guardado", 120);
    }
}
