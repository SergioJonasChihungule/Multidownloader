package com.sergio.multidownload.ui.browser;

import com.sergio.multidownload.download.fetch.SizeFetcher;

import com.sergio.multidownload.services.YtDlpRuntime;

import android.app.Activity;
import android.os.Handler;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.sergio.multidownload.download.facebook.FacebookFallback;
import com.sergio.multidownload.download.fetch.LinkResolver;
import com.sergio.multidownload.download.fetch.PageStream;
import com.sergio.multidownload.utils.MediaUrlUtils;

import java.util.concurrent.ExecutorService;
import java.util.regex.Pattern;

/** Navegador interno do ecra Mais: WebView em modo privado
 *  (sem aprender/teclado sem sugestoes, fechar limpa
 *  historico/formularios/cache mas mantem cookies/sessao),
 *  pausa ao mudar de aba, deteccao de video (FAB 16x/s) e
 *  download do detetado. Extraido de MainActivity sem mudar
 *  comportamento. */
public final class BrowserController {

    public interface Host {
        void selectNav(int index);
        void showDownloadOptions(String url, String cookies,
                                 Runnable afterStart);
        boolean ensureStorageAccess(Runnable proceed);
        boolean isBusy();
        void setStatus(String text);
        void toast(String text);
        String linkInputText();
        void allowScreenshots();
    }

    private static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36";
    private static final Pattern MEDIA_URL_PATTERN = Pattern.compile(
            "https?://[^\\s<>\"'\\\\]+\\.(?:mp4|webm|mov|m4v|3gp)(?:\\?[^\\s<>\"'\\\\]*)?",
            Pattern.CASE_INSENSITIVE);

    private final Activity activity;
    private final Handler handler;
    private final ExecutorService executor;
    private final Host host;
    private final MediaCapture capture;
    private final BrowserMediaPause mediaPause;
    private final BrowserAddressBar addressBar;
    private LinearLayout panel;
    private WebView webView;
    private EditText addressInput;
    private Button addressGoButton;
    private View shortcutsPanel;
    private ImageButton fab;
    private LinearLayout bottomNav;
    // Site aberto no Mais (nao a lista de plataformas). Ao mudar
    // de aba a pagina fica guardada mas pausada, sem gastar
    // dados; ao voltar retoma sem recarregar.
    private boolean siteOpen;
    private boolean atPlatforms;
    private TextView status;
    private volatile String pageUrl;
    private String prefetchedUrl;
    // Hosts Facebook ja tentados nesta abertura (rota
    // alternativa automatica quando a pagina principal
    // falha por rede: www -> m -> mbasic -> touch -> web).
    private final java.util.Set<String> fbTriedHosts =
            new java.util.HashSet<>();
    private boolean fabVideoVisible;

    public BrowserController(Activity activity, Handler handler,
                             ExecutorService executor, Host host,
                             MediaRanker ranker) {
        this.activity = activity;
        this.handler = handler;
        this.executor = executor;
        this.host = host;
        this.mediaPause = new BrowserMediaPause(
                new BrowserMediaPause.Host() {
                    @Override public WebView webView() {
                        return webView;
                    }
                    @Override public ImageButton fab() {
                        return fab;
                    }
                    @Override public Handler handler() {
                        return handler;
                    }
                    @Override public boolean siteOpen() {
                        return siteOpen;
                    }
                    @Override public void setSiteOpen(boolean open) {
                        siteOpen = open;
                    }
                    @Override public void setAtPlatforms(
                            boolean value) {
                        atPlatforms = value;
                    }
                    @Override public void setPageUrl(String url) {
                        pageUrl = url;
                    }
                    @Override public EditText addressInput() {
                        return addressBar.input();
                    }
                });
        this.addressBar = new BrowserAddressBar(activity,
                new BrowserAddressBar.Host() {
                    @Override public boolean siteOpen() {
                        return siteOpen;
                    }
                    @Override public String pageUrl() {
                        return pageUrl;
                    }
                    @Override public WebView webView() {
                        return webView;
                    }
                    @Override public void showHome() {
                        BrowserController.this.showHome();
                    }
                    @Override public void navigate(String target) {
                        fbTriedHosts.clear();
                        shortcutsPanel.setVisibility(View.GONE);
                        webView.setVisibility(View.VISIBLE);
                        if (fab != null) {
                            fab.setVisibility(View.GONE);
                        }
                        if (bottomNav != null) {
                            bottomNav.bringToFront();
                        }
                        if (fab != null) fab.bringToFront();
                        addressBar.setText(target);
                        addressBar.hideKeyboard();
                        mediaPause.prepareNavigation(target);
                        addressBar.updateButton();
                        restartWatcher();
                    }
                });
        this.capture = new MediaCapture(activity, handler,
                executor, new MediaCapture.Host() {
                    @Override public WebView webView() {
                        return webView;
                    }
                    @Override public boolean paused() {
                        return mediaPause.isPaused();
                    }
                    @Override public boolean siteOpen() {
                        return siteOpen;
                    }
                    @Override public String pageUrl() {
                        return pageUrl;
                    }
                    @Override public boolean isBusy() {
                        return host.isBusy();
                    }
                    @Override public void showDownloadOptions(
                            String url, String cookies,
                            Runnable afterStart) {
                        host.showDownloadOptions(url, cookies,
                                afterStart);
                    }
                    @Override public boolean ensureStorageAccess(
                            Runnable proceed) {
                        return host.ensureStorageAccess(proceed);
                    }
                    @Override public void toast(String text) {
                        host.toast(text);
                    }
                    @Override public void setStatus(String text) {
                        host.setStatus(text);
                    }
                }, ranker);
    }

    public void bind(LinearLayout panel, TextView status,
                     View shortcutsPanel, WebView webView,
                     EditText addressInput, Button addressGoButton,
                     ImageButton fab, LinearLayout bottomNav) {
        this.panel = panel;
        this.status = status;
        this.shortcutsPanel = shortcutsPanel;
        this.webView = webView;
        this.addressInput = addressInput;
        this.addressGoButton = addressGoButton;
        this.fab = fab;
        this.bottomNav = bottomNav;
        capture.bind(status);
        addressBar.bind(addressInput, addressGoButton);
    }


    public boolean isSiteOpen() { return siteOpen; }

    public void bindAddress() { addressBar.bindAddress(); }

    public void pauseMedia(boolean markResume) {
        mediaPause.pauseMedia(markResume);
    }

    public void resumeMedia(boolean playMarked) {
        mediaPause.resumeMedia(playMarked);
    }

    public boolean isPanelVisible() {
        return panel != null
                && panel.getVisibility() == View.VISIBLE;
    }

    public boolean isShortcutsVisible() {
        return shortcutsPanel != null
                && shortcutsPanel.getVisibility() == View.VISIBLE;
    }

    public void downloadDetected() {
        capture.downloadDetected();
    }

    public void stopWatcher() {
        handler.removeCallbacks(videoWatcher);
    }

    /** Separador Mais tocado. */
    public void onNavMore() {
        if (panel.getVisibility() == View.VISIBLE) {
            // Ja no navegador: volta as plataformas
            // (fecha o site, se estiver aberto).
            showHome();
        } else if (siteOpen) {
            // Volta ao site guardado: retoma a
            // reproducao/carregamento pausados sem
            // recarregar a pagina do zero.
            panel.setVisibility(View.VISIBLE);
            shortcutsPanel.setVisibility(View.GONE);
            if (webView != null) {
                webView.setVisibility(View.VISIBLE);
            }
            host.selectNav(1);
            mediaPause.resumeMedia(true);
            addressBar.updateButton();
            restartWatcher();
        } else if (atPlatforms) {
            showHome();
        } else {
            String url = LinkResolver.extractUrl(
                    host.linkInputText());
            if (url == null) {
                showHome();
            } else {
                open(url);
            }
        }
    }

    /** Voltar dentro do navegador; true se tratado. */
    public boolean onBack() {
        if (panel == null
                || panel.getVisibility() != View.VISIBLE) {
            return false;
        }
        if (shortcutsPanel.getVisibility() == View.VISIBLE) {
            close();
        } else if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            showHome();
        }
        return true;
    }

    /** Destruir o WebView ao sair da app (dados privados
     *  limpos, sessao guardada nos cookies). */
    public void destroy() {
        if (webView != null) {
            mediaPause.clearPrivateData();
            if (webView.getParent()
                    instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) webView.getParent())
                        .removeView(webView);
            }
            webView.destroy();
            webView = null;
        }
    }

    private final Runnable videoWatcher = new Runnable() {
        @Override
        public void run() {
            if (panel != null
                    && panel.getVisibility() == View.VISIBLE) {
                if (webView != null
                        && webView.getVisibility() == View.VISIBLE) {
                    checkVideoPresence();
                }
                // Nunca parar enquanto o navegador estiver aberto:
                // nas plataformas o WebView está escondido e, se o
                // ciclo morresse aqui, o FAB nunca mais aparecia
                // ao pesquisar pela barra de endereço.
                handler.postDelayed(this, 62); // 16x por segundo
            }
        }
    };

    public void setupWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        // Modo privado: sem guardar formularios/senhas nem
        // historico; cache limpa ao fechar o site (ver
        // clearPrivateBrowserData). Cookies/sessao ficam,
        // sao precisos para os downloads com login.
        settings.setSaveFormData(false);
        settings.setSavePassword(false);
        settings.setDatabaseEnabled(false);
        settings.setGeolocationEnabled(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        webView.setImportantForAutofill(
                View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setUserAgentString(USER_AGENT);
        mediaPause.clearPrivateData();
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(webView, true);
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(
                    WebView view, WebResourceRequest request) {
                String url = request.getUrl() == null ? null : request.getUrl().toString();
                if (url != null && MediaUrlUtils.isCapturableMedia(url)) {
                    capture.capture(url);
                }
                if (PageStream.isPlaylist(url)) {
                    capture.capturePlaylist(url,
                            request.getRequestHeaders());
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public void onPageStarted(WebView view, String url,
                                      android.graphics.Bitmap favicon) {
                capture.clear();
                capture.clearPlaylists();
                if (fab != null) fab.setVisibility(View.GONE);
                if (url != null && !"about:blank".equals(url)) {
                    pageUrl = url;
                    if (addressBar.input() != null
                            && !addressBar.input().hasFocus()) {
                        addressBar.setText(url);
                    }
                    addressBar.updateButton();
                }
                capture.updateLabel();
            }

            // Navegacao SPA (YouTube mobile abre o video sem
            // recarregar a pagina): sem isto o URL guardado e
            // a barra de endereco ficavam na pagina inicial e
            // o dialogo consultava esse URL, sem duracao nem
            // tamanhos do video aberto.
            @Override
            public void doUpdateVisitedHistory(WebView view,
                    String url, boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                if (url == null || "about:blank".equals(url)
                        || url.equals(pageUrl)) return;
                pageUrl = url;
                prefetchedUrl = null;
                capture.clear();
                capture.clearPlaylists();
                fabVideoVisible = false;
                if (addressBar.input() != null
                        && !addressBar.input().hasFocus()) {
                    addressBar.setText(url);
                }
                addressBar.updateButton();
                if (siteOpen && !mediaPause.isPaused()) {
                    capture.scanPage();
                }
            }

            // Rede onde a app oficial do Facebook funciona
            // mas www nao chega (Mocambique): rodar pelos
            // hosts oficiais m/mbasic/touch/web em vez de
            // deixar a pagina de erro. So pagina principal,
            // so Facebook, so erro de rede, cada host uma vez.
            @Override
            public void onReceivedError(WebView view,
                    WebResourceRequest request,
                    WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (request == null || !request.isForMainFrame()
                        || request.getUrl() == null) return;
                String failed = request.getUrl().toString();
                if (!FacebookFallback.isFacebookUrl(failed)) return;
                int code = error == null ? 0 : error.getErrorCode();
                if (code != WebViewClient.ERROR_HOST_LOOKUP
                        && code != WebViewClient.ERROR_CONNECT
                        && code != WebViewClient.ERROR_TIMEOUT
                        && code != WebViewClient.ERROR_IO) return;
                fbTriedHosts.add(LinkResolver.hostOf(failed));
                String next = FacebookFallback.nextBrowserUrl(
                        failed, fbTriedHosts);
                if (next != null) {
                    status.setText("A tentar outra rota do "
                            + "Facebook...");
                    view.loadUrl(next);
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (url == null || "about:blank".equals(url)) return;
                if (addressBar.input() != null && !addressBar.input().hasFocus()) {
                    addressBar.setText(url);
                }
                pageUrl = url;
                addressBar.updateButton();
                CookieManager.getInstance().flush();
                // Se entretanto mudou de aba, nao varrer nem
                // gastar dados com a pagina escondida.
                if (siteOpen && !mediaPause.isPaused()) {
                    capture.scanPage();
                }
                capture.updateLabel();
            }
        });
    }

    public void restartWatcher() {
        handler.removeCallbacks(videoWatcher);
        handler.postDelayed(videoWatcher, 62);
    }










    public void showHome() {
        // Primeira tela do Mais: captura sempre permitida.
        host.allowScreenshots();
        // Fechar o site: para video/carregamento de vez e
        // volta a lista de plataformas, campo limpo e «Ir».
        // A sessao (cookies) fica guardada.
        if (siteOpen) {
            mediaPause.pauseMedia(false);
            mediaPause.clearPrivateData();
        }
        siteOpen = false;
        atPlatforms = true;
        pageUrl = null;
        prefetchedUrl = null;
        panel.setVisibility(View.VISIBLE);
        shortcutsPanel.setVisibility(View.VISIBLE);
        if (webView != null) webView.setVisibility(View.GONE);
        if (addressBar.input() != null) addressBar.setText("");
        addressBar.hideKeyboard();
        addressBar.updateButton();
        restartWatcher();
        capture.clear();
        status.setText("Escolhe uma plataforma.");
        if (fab != null) fab.setVisibility(View.GONE);
        if (bottomNav != null) bottomNav.bringToFront();
        host.selectNav(1);
    }

    private void checkVideoPresence() {
        if (webView == null || fab == null || mediaPause.isPaused()
                || !siteOpen) return;
        String js = "(function(){var vs=document.querySelectorAll('video');"
                + "for(var i=0;i<vs.length;i++){var v=vs[i];"
                + "if((v.currentSrc||v.src)&&(v.readyState>0||v.videoWidth>0||!v.paused))return '1';}"
                + "return '0';})()";
        webView.evaluateJavascript(js, value -> {
            boolean hasVideo = value != null && value.contains("1");
            if (panel.getVisibility() == View.VISIBLE
                    && webView.getVisibility() == View.VISIBLE) {
                fab.setVisibility(hasVideo ? View.VISIBLE : View.GONE);
                if (hasVideo) {
                    // Sempre à frente: o painel do navegador pode
                    // cobri-lo quando a página muda.
                    fab.bringToFront();
                }
                if (hasVideo) {
                    // Pre-carregar metadados/tamanhos mal o video e
                    // detetado: ao tocar no FAB o dialogo ja os tem,
                    // em vez de esperar >10 s pela consulta.
                    String pageUrl = webView.getUrl();
                    if (!MediaUrlUtils.isVideoPage(
                                    pageUrl == null ? "" : pageUrl)
                            && this.pageUrl != null
                            && MediaUrlUtils.isVideoPage(
                                    this.pageUrl)) {
                        pageUrl = this.pageUrl;
                    }
                    // Dados moveis: sem preload ao detetar; a
                    // consulta so acontece se ele abrir o dialogo.
                    if (pageUrl != null && !pageUrl.equals(prefetchedUrl)
                            && !YtDlpRuntime.isMetered(activity)
                            && MediaUrlUtils.isVideoPage(pageUrl)
                            && !LinkResolver.isDirectMedia(pageUrl)) {
                        prefetchedUrl = pageUrl;
                        SizeFetcher.fetchSizes(activity, pageUrl,
                                android.webkit.CookieManager.getInstance()
                                        .getCookie(pageUrl),
                                (qualities, videoBytes, a, mp3, complete) -> { });
                    }
                }
                if (hasVideo && !fabVideoVisible) {
                    capture.scanPage();
                    capture.updateLabel();
                } else if (!hasVideo && fabVideoVisible) {
                    capture.clear();
                    capture.updateLabel();
                }
                fabVideoVisible = hasVideo;
            }
        });
    }


    public void open(String url) {
        fbTriedHosts.clear();
        capture.clear();
        if (shortcutsPanel != null) shortcutsPanel.setVisibility(View.GONE);
        if (webView != null) webView.setVisibility(View.VISIBLE);
        if (fab != null) fab.setVisibility(View.GONE);
        handler.removeCallbacks(videoWatcher);
        handler.postDelayed(videoWatcher, 62);
        panel.setVisibility(View.VISIBLE);
        if (bottomNav != null) bottomNav.bringToFront();
        if (fab != null) fab.bringToFront();
        host.selectNav(1);
        status.setText("A abrir " + LinkResolver.platformName(url)
                + "... Se for pedido, inicia sessão, põe o vídeo a tocar "
                + "e depois prime «Descarregar vídeo detetado».");
        if (addressBar.input() != null) addressBar.setText(url);
        mediaPause.prepareNavigation(url);
        addressBar.updateButton();
        capture.updateLabel();
    }

    public void close() {
        // Mudar de aba: o site fica guardado mas a reproducao
        // e o carregamento param ja (dados moveis). Ao voltar
        // ao Mais retoma sem recarregar.
        if (siteOpen) mediaPause.pauseMedia(true);
        panel.setVisibility(View.GONE);
        handler.removeCallbacks(videoWatcher);
        CookieManager.getInstance().flush();
        if (fab != null) fab.setVisibility(View.GONE);
        host.selectNav(0);
    }




}