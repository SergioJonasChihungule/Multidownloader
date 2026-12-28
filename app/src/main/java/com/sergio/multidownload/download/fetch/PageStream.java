package com.sergio.multidownload.download.fetch;

import android.content.Context;

import com.sergio.multidownload.services.CookieHelper;
import com.sergio.multidownload.utils.UrlUtils;
import com.sergio.multidownload.utils.Watchdog;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Video que o navegador interno ja abriu numa pagina. Ha
 *  sites que recusam (403) a pagina ao yt-dlp mas a entregam
 *  ao navegador: nesses, a extraccao faz-se sobre o stream que
 *  a pagina estava a tocar. So entra depois de a extraccao
 *  normal falhar. */
public final class PageStream {
    private static final int MAX_PAGES = 8;

    private final String url;
    private final Map<String, String> headers;
    private final String title;
    private final String thumbnail;
    private final long durationSec;

    public PageStream(String url, Map<String, String> headers,
                      String title, String thumbnail,
                      long durationSec) {
        this.url = url;
        this.headers = headers;
        this.title = title;
        this.thumbnail = thumbnail;
        this.durationSec = durationSec;
    }

    // As ultimas paginas de onde se descarregou; os enderecos
    // expiram, por isso nao se guardam em disco.
    private static final Map<String, PageStream> PAGES =
            new LinkedHashMap<String, PageStream>() {
                @Override
                protected boolean removeEldestEntry(
                        Map.Entry<String, PageStream> eldest) {
                    return size() > MAX_PAGES;
                }
            };

    public static void remember(String pageUrl, PageStream stream) {
        String key = UrlUtils.canonicalSizesKey(pageUrl);
        if (key == null || stream.url == null) return;
        synchronized (PAGES) {
            PAGES.remove(key);
            PAGES.put(key, stream);
        }
    }

    static PageStream of(String pageUrl) {
        synchronized (PAGES) {
            return PAGES.get(UrlUtils.canonicalSizesKey(pageUrl));
        }
    }

    /** Manifesto HLS/DASH: o video inteiro, com as qualidades. */
    public static boolean isPlaylist(String url) {
        if (url == null || !url.startsWith("http")) return false;
        String path = url.split("[?#]", 2)[0]
                .toLowerCase(Locale.ROOT);
        return path.endsWith(".m3u8") || path.endsWith(".mpd");
    }

    /** JSON da extraccao sobre o stream da pagina, igual ao de
     *  uma extraccao normal; null se nao ha stream guardado. */
    static String extract(Context context, String pageUrl,
                          String processId) throws Exception {
        PageStream page = of(pageUrl);
        if (page == null) return null;
        YoutubeDLRequest request = new YoutubeDLRequest(page.url);
        request.addOption("--dump-single-json");
        request.addOption("--no-playlist");
        request.addOption("--no-warnings");
        request.addOption("--no-check-formats");
        request.addOption("--socket-timeout", "8");
        request.addOption("--retries", "1");
        // Os mesmos cabecalhos do navegador: ha servidores que
        // so entregam o video com o endereco da pagina.
        for (Map.Entry<String, String> h : page.headers.entrySet()) {
            request.addOption("--add-headers",
                    h.getKey() + ":" + h.getValue());
        }
        File cookies = CookieHelper.writeCookiesFile(context, page.url,
                CookieHelper.sessionCookies(page.url),
                "page-" + System.nanoTime());
        if (cookies != null) {
            request.addOption("--cookies", cookies.getAbsolutePath());
        }
        Watchdog.watchdog(processId, 25000);
        try {
            return page.describe(YoutubeDL.getInstance()
                    .execute(request, processId, null).getOut());
        } finally {
            if (cookies != null) cookies.delete();
        }
    }

    /** O ficheiro chama-se «master» ou parecido: titulo, capa e
     *  duracao sao os da pagina. */
    String describe(String json) throws JSONException {
        JSONObject info = new JSONObject(json);
        if (title != null && !title.trim().isEmpty()) {
            info.put("title", title.trim());
            info.put("fulltitle", title.trim());
        }
        if (thumbnail != null && thumbnail.startsWith("http")) {
            info.put("thumbnail", thumbnail);
        }
        if (durationSec > 0 && info.optDouble("duration", 0) <= 0
                && !info.optBoolean("is_live", false)) {
            info.put("duration", durationSec);
        }
        // Manifesto que nao diz os codecs: tem video e som. Sem
        // isto a app tomava-o por vazio e nao dava qualidades.
        JSONArray formats = info.optJSONArray("formats");
        for (int i = 0; formats != null && i < formats.length(); i++) {
            JSONObject f = formats.optJSONObject(i);
            if (f != null && f.isNull("vcodec") && f.isNull("acodec")) {
                f.put("vcodec", "unknown");
                f.put("acodec", "unknown");
            }
        }
        return info.toString();
    }
}
