package com.sergio.multidownload.ui.browser;

import android.app.Activity;
import android.os.Build;
import android.os.Handler;
import android.webkit.WebView;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.download.engine.DownloadReceiver;
import com.sergio.multidownload.download.facebook.FacebookFallback;
import com.sergio.multidownload.download.fetch.LinkResolver;
import com.sergio.multidownload.download.fetch.PageStream;
import com.sergio.multidownload.utils.MediaUrlUtils;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.utils.UrlUtils;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;

/** Media detetada no navegador interno (pedidos de rede +
 *  varredura da pagina) e download do detetado. Extraido de
 *  BrowserController/MainActivity sem mudar comportamento. */
public final class MediaCapture {

    public interface Host {
        WebView webView();
        boolean paused();
        boolean siteOpen();
        String pageUrl();
        boolean isBusy();
        void showDownloadOptions(String url, String cookies,
                                 Runnable afterStart);
        boolean ensureStorageAccess(Runnable proceed);
        void toast(String text);
        void setStatus(String text);
    }

    private final Activity activity;
    private final Handler handler;
    private final ExecutorService executor;
    private final Host host;
    private final MediaRanker ranker;
    private TextView statusText;
    private final List<String> capturedMedia =
            Collections.synchronizedList(new ArrayList<String>());

    public MediaCapture(Activity activity, Handler handler,
                        ExecutorService executor, Host host,
                        MediaRanker ranker) {
        this.activity = activity;
        this.handler = handler;
        this.executor = executor;
        this.host = host;
        this.ranker = ranker;
    }

    public void bind(TextView statusText) {
        this.statusText = statusText;
    }

    // Manifestos pedidos pela pagina e os cabecalhos com que o
    // navegador os pediu, por ordem (o primeiro e o principal).
    private final Map<String, Map<String, String>> playlists =
            Collections.synchronizedMap(new LinkedHashMap<>());

    public void clear() { capturedMedia.clear(); }

    /** So ao mudar de pagina: o leitor nao volta a pedir o
     *  manifesto quando o video sai e volta ao ecra. */
    public void clearPlaylists() { playlists.clear(); }

    public void capturePlaylist(String url,
                                Map<String, String> requestHeaders) {
        if (playlists.size() >= 16) return;
        playlists.putIfAbsent(url, requestHeaders == null
                ? Collections.emptyMap() : requestHeaders);
    }

    public void capture(String url) {
        String cleaned = url; // parâmetros intactos: a assinatura pode cobri-los
        String key = MediaUrlUtils.mediaKey(cleaned);
        synchronized (capturedMedia) {
            for (String existing : capturedMedia) {
                if (MediaUrlUtils.mediaKey(existing).equals(key)) return;
            }
            if (capturedMedia.size() >= 16) return;
            capturedMedia.add(cleaned);
            activity.runOnUiThread(this::updateLabel);
        }
    }

    public void updateLabel() {
        int count;
        synchronized (capturedMedia) { count = capturedMedia.size(); }
        if (statusText != null && count > 0) {
            statusText.setText("Vídeo detetado nesta página. "
                    + "Prime o botão amarelo para guardar no telemóvel.");
        }
    }

    public void scanPage() {
        if (host.webView() == null || host.paused() || !host.siteOpen()) {
            return;
        }
        String js = "(function(){var out=[];"
                + "document.querySelectorAll('video').forEach(function(v){"
                + "if(v.currentSrc)out.push(v.currentSrc);"
                + "if(v.src)out.push(v.src);});"
                + "document.querySelectorAll('video source').forEach(function(s){"
                + "if(s.src)out.push(s.src);});"
                + "var m=document.querySelector('meta[property=\"og:video\"],"
                + "meta[property=\"og:video:secure_url\"]');"
                + "if(m&&m.content)out.push(m.content);"
                + "try{performance.getEntriesByType('resource').forEach(function(r){"
                + "if(/\\.(mp4|webm|mov|m4v)/i.test(r.name))out.push(r.name);});}catch(e){}"
                + "try{var pr=window.ytInitialPlayerResponse;"
                + "var sd=pr&&pr.streamingData;"
                + "if(sd){(sd.formats||[]).concat(sd.adaptiveFormats||[])"
                + ".forEach(function(f){if(f.url)out.push(f.url);});}}catch(e){}"
                + "try{var html=document.documentElement.innerHTML;"
                + "var re=/(?:playable_url_quality_hd|browser_native_hd_url|playable_url|hd_src|sd_src)\\\\?\"\\s*:\\s*\\\\?\"([^\"\\\\]+)/g;"
                + "var m;while((m=re.exec(html))!==null){"
                + "out.push(m[1].replace(/\\\\\\//g,'/'));}}catch(e){}"
                + "return out.join('\\n');})()";
        host.webView().evaluateJavascript(js, value -> {
            if (value == null || "null".equals(value)) return;
            String text = value.replace("\\/", "/").replace("\\n", "\n")
                    .replaceAll("^\"|\"$", "");
            for (String line : text.split("\n")) {
                String candidate = line.trim()
                        .replace("\\u0026", "&");
                if (candidate.startsWith("http") && MediaUrlUtils.isCapturableMedia(candidate)) {
                    capture(candidate);
                }
            }
            updateLabel();
        });
    }

    public void downloadDetected() {
        if (host.isBusy()) return;
        scanPage();
        // Pequena espera para a varredura JS responder antes de escolher.
        handler.postDelayed(() -> {
            List<String> candidates;
            synchronized (capturedMedia) {
                candidates = new ArrayList<>(capturedMedia);
            }
            String currentUrl = host.webView() != null && host.webView().getUrl() != null
                    ? host.webView().getUrl() : host.pageUrl();
            // O URL da pagina pode ser a inicial/feed (video a
            // tocar em pre-visualizacao, ou navegacao SPA sem
            // onPageStarted): consultar esse URL dava dialogo
            // sem duracao nem tamanhos. Resolver primeiro o
            // video concreto a tocar na pagina.
            PlayingVideoResolver.resolve(host.webView(),
                    resolved -> rememberStream(resolved, currentUrl,
                            () -> openDetected(resolved, currentUrl,
                                    candidates)));
        }, 700);
    }

    // Titulo, capa e video em destaque da pagina. A duracao so
    // conta com o video em blob/manifesto: num ficheiro solto
    // pode ser a de um anuncio.
    private static final String PAGE_JS =
            "(function(){function meta(p){"
            + "var m=document.querySelector('meta[property=\"'+p+'\"]');"
            + "return m&&m.content||'';}"
            + "var best=null,area=0;"
            + "[].forEach.call(document.querySelectorAll('video'),function(v){"
            + "var r=v.getBoundingClientRect(),a=r.width*r.height;"
            + "if(a>area){area=a;best=v;}});"
            + "var src=best?(best.currentSrc||best.src||''):'';"
            + "var d=best&&isFinite(best.duration)?best.duration:0;"
            + "return {title:meta('og:title')||document.title,"
            + "image:meta('og:image'),src:src,"
            + "duration:/^blob:|\\.m3u8/.test(src)?Math.round(d):0};})()";

    /** Guarda o video que a pagina esta a tocar, para quando o
     *  site recusar a pagina ao yt-dlp. YouTube e Facebook tem
     *  as suas proprias reservas. */
    private void rememberStream(String resolved, String pageUrl,
                                Runnable next) {
        WebView web = host.webView();
        if (web == null || pageUrl == null
                || (resolved != null && !resolved.equals(pageUrl))
                || UrlUtils.isYouTubeUrl(pageUrl)
                || FacebookFallback.isFacebookUrl(pageUrl)) {
            next.run();
            return;
        }
        web.evaluateJavascript(PAGE_JS, value -> {
            try {
                JSONObject page = new JSONObject(value);
                String stream = page.optString("src");
                Map<String, String> sent = Collections.emptyMap();
                synchronized (playlists) {
                    if (!playlists.isEmpty()) {
                        Map.Entry<String, Map<String, String>> first =
                                playlists.entrySet().iterator().next();
                        stream = first.getKey();
                        sent = first.getValue();
                    }
                }
                if (stream.startsWith("http")) {
                    PageStream.remember(pageUrl, new PageStream(stream,
                            streamHeaders(sent, pageUrl,
                                    web.getSettings()
                                            .getUserAgentString()),
                            page.optString("title"),
                            page.optString("image"),
                            page.optLong("duration")));
                }
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
            next.run();
        });
    }

    static Map<String, String> streamHeaders(Map<String, String> sent,
            String pageUrl, String userAgent) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", userAgent);
        headers.put("Referer", pageUrl);
        for (Map.Entry<String, String> h : sent.entrySet()) {
            if ("Referer".equalsIgnoreCase(h.getKey())) {
                headers.put("Referer", h.getValue());
            } else if ("Origin".equalsIgnoreCase(h.getKey())) {
                headers.put("Origin", h.getValue());
            }
        }
        return headers;
    }

    private void openDetected(String resolved, String currentUrl,
                              List<String> candidates) {
            String target = resolved;
            if (target == null && currentUrl != null
                    && !LinkResolver.isDirectMedia(currentUrl)
                    && !PlayingVideoResolver
                            .isHomeOrFeed(currentUrl)) {
                target = currentUrl;
            }
            if (target != null
                    && !LinkResolver.isDirectMedia(target)) {
                final String videoUrl = target;
                if (Build.VERSION.SDK_INT >= 33) {
                    activity.requestPermissions(new String[]{
                            "android.permission.POST_NOTIFICATIONS"}, 7);
                }
                String cookies = android.webkit.CookieManager
                        .getInstance().getCookie(videoUrl);
                Runnable after = () -> statusText.setText(
                        "A descarregar em segundo plano "
                                + "Acompanha nas notificações e em Recentes.");
                host.showDownloadOptions(videoUrl, cookies, after);
                return;
            }
            if (!host.ensureStorageAccess(() -> { })) return;
            if (candidates.isEmpty()) {
                statusText.setText(PlayingVideoResolver
                        .isHomeOrFeed(currentUrl)
                        ? "Abre o vídeo que queres guardar e "
                                + "prime outra vez o botão amarelo."
                        : "Ainda não detetei nenhum vídeo. "
                                + "Põe o vídeo a tocar durante uns "
                                + "segundos e tenta outra vez.");
                return;
            }
            // A app só deteta; o processamento vai para segundo plano e
            // avisa por notificação, como o Sérgio sugeriu.
            statusText.setText("A enviar para a área de transferências...");
            String pageUrl = host.pageUrl();
            String title = host.webView() == null ? null : host.webView().getTitle();
            executor.execute(() -> {
                List<String> ranked = ranker.rank(candidates, pageUrl);
                String cleanTitle = LinkResolver.cleanTitle(LinkResolver.firstNonEmpty(title,
                        "video-" + LinkResolver.platformName(
                                pageUrl == null ? "" : pageUrl)
                                .toLowerCase(Locale.ROOT)));
                activity.runOnUiThread(() -> {
                    if (Build.VERSION.SDK_INT >= 33) {
                        activity.requestPermissions(new String[]{
                                "android.permission.POST_NOTIFICATIONS"}, 7);
                    }
                    // Gestor de transferências do Android: aparece na lista
                    // de Transferências, com progresso, pausa e cancelar.
                    DownloadReceiver.enqueue(activity, ranked, cleanTitle, pageUrl);
                    statusText.setText("Na área de transferências "
                            + "Podes fechar a app; acompanha o progresso nas "
                            + "notificações/Transferências.");
                    host.setStatus("Download na área de transferências do telemóvel.");
                    host.toast(activity.getString(R.string.download_starting));
                });
            });
    }
}
