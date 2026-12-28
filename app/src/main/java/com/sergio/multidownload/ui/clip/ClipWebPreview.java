package com.sergio.multidownload.ui.clip;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.services.CookieHelper;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** Pre-visualizacao YouTube pelo leitor incorporado oficial:
 *  os URLs directos do yt-dlp (android_vr/web_safari) davam
 *  403/SABR no MediaPlayer e a pre-visualizacao falhava.
 *  O incorporado reproduz, faz seek e reporta a posicao.
 *
 *  Fiabilidade (a versao anterior ficava preta/sem ready):
 *  - base/origin com barra final e playerVars enablejsapi+origin
 *    coerentes: sem isso o YouTube devolve erro 153 (configuracao
 *    do leitor) ou nunca completa o handshake da JS API;
 *  - UA de Chrome movel igual ao navegador interno (o UA por
 *    omissao traz "; wv" e o YouTube trata-o como bot/nao
 *    suportado) e cookies aceites, incluindo de terceiros, para
 *    a sessao ja iniciada no app chegar ao incorporado;
 *  - onYouTubeIframeAPIReady definido ANTES de carregar a
 *    iframe_api (sem corrida) e onerror do script tratado;
 *  - erros do leitor depois do ready ja nao sao ignorados:
 *    153/5/2 repetem uma vez no host youtube-nocookie, os
 *    restantes (100/101/150: privado/incorporacao desactivada)
 *    caem logo para o stream de reserva do chamador;
 *  - play/seek pedidos antes do ready ficam em fila e o play
 *    tem watchdog com uma repeticao: se nao entrar em
 *    reproducao, onError em vez de ficar preto para sempre. */
final class ClipWebPreview implements ClipPreviewPlayer {

    // Sem ready neste prazo: o chamador cai para o stream.
    // (Eram 10 s de spinner; a repeticao nocookie so acontece
    // em erro explicito, nao consome este prazo.)
    private static final long READY_TIMEOUT_MS = 7000;
    private static final long PLAY_TIMEOUT_MS = 2500;
    private static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) "
                    + "AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/124.0 Mobile Safari/537.36";

    private final WebView webView;
    private final Listener listener;
    private final String videoId;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile boolean ready;
    private volatile boolean playing;
    private volatile long positionMs;
    private boolean closed;
    private boolean errorDelivered;
    private boolean retriedNoCookie;
    private long readyDurationMs;
    private long pendingSeekMs = -1;
    private boolean pendingPlay;
    private int playRetries;
    private float volume = 1f;
    private float speed = 1f;

    private final Runnable readyTimeout = () -> {
        if (!closed && !ready) deliverError();
    };

    private final Runnable playWatchdog = this::checkPlayWatchdog;

    private void checkPlayWatchdog() {
        if (closed || errorDelivered || playing) return;
        if (playRetries < 1) {
            playRetries++;
            evaluate("clipPlay()");
            handler.postDelayed(playWatchdog, PLAY_TIMEOUT_MS);
        } else {
            // Ready mas nunca reproduz (autoplay bloqueado,
            // bot-check, rede): stream de reserva e melhor
            // que um rectangulo preto com spinner infinito.
            deliverError();
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    ClipWebPreview(Activity activity, String videoId,
                   Listener listener) {
        this.listener = listener;
        this.videoId = videoId == null ? "" : videoId.trim();
        webView = new WebView(activity);
        webView.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        webView.setBackgroundColor(Color.BLACK);
        // Video do incorporado precisa de aceleracao por
        // hardware; em dialogo nem sempre vem activa.
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setUserAgentString(USER_AGENT);
        settings.setMixedContentMode(
                WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        // Sessao do navegador interno (mesmo CookieManager):
        // sem terceiros, o iframe nao recebe os cookies e
        // videos com idade/login/bot-check falham ca dentro
        // mesmo com sessao iniciada no app.
        CookieHelper.acceptSessionCookies(webView);
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedError(WebView view,
                    WebResourceRequest request,
                    WebResourceError error) {
                // So o documento/iframe_api/embed interessam;
                // miniaturas e beacons falham sem consequencia.
                if (request == null || request.getUrl() == null) {
                    return;
                }
                String url = request.getUrl().toString();
                if (request.isForMainFrame()
                        || url.contains("/iframe_api")
                        || url.contains("/embed/")) {
                    onPlayerError(5);
                }
            }
        });
        webView.addJavascriptInterface(new Bridge(), "AndroidClip");
        if (!this.videoId.matches("[A-Za-z0-9_-]{6,20}")) {
            // Assincrono: o chamador ainda esta a atribuir
            // esta instancia quando o construtor corre.
            handler.post(this::deliverError);
            return;
        }
        loadPlayer(false);
        handler.postDelayed(readyTimeout, READY_TIMEOUT_MS);
    }

    /** (Re)carrega a pagina do incorporado. Base e origin tem
     *  de coincidir e acabar em "/": e dessa origem que o
     *  YouTube le o Referer/origin do pedido do iframe. */
    private void loadPlayer(boolean noCookie) {
        String origin = noCookie
                ? "https://www.youtube-nocookie.com"
                : "https://www.youtube.com";
        String html = "<!doctype html><html><head><meta name=\"viewport\""
                + " content=\"width=device-width,initial-scale=1\">"
                + "<style>html,body{margin:0;padding:0;background:#000;"
                + "height:100%;overflow:hidden}#p{width:100%;height:100%}"
                + "iframe{border:0}</style></head><body>"
                + "<div id=\"p\"></div><script>"
                + "var player=null;"
                + "function clipState(s){try{AndroidClip.state(s);}"
                + "catch(e){}}"
                + "function onYouTubeIframeAPIReady(){"
                + "try{player=new YT.Player('p',{"
                + "host:'" + origin + "',videoId:'" + videoId + "',"
                + "playerVars:{playsinline:1,rel:0,controls:0,"
                + "modestbranding:1,fs:0,iv_load_policy:3,"
                + "enablejsapi:1,origin:'" + origin + "',"
                + "widget_referrer:'" + origin + "/'},"
                + "events:{"
                + "onReady:function(e){"
                + "var d=0;try{d=player.getDuration()||0;}catch(x){}"
                + "try{AndroidClip.ready(Math.round(d*1000));}"
                + "catch(x){}"
                + "if(window.__clipVolume!=null)"
                + "clipVolume(window.__clipVolume);"
                // Duracao muitas vezes e 0 no ready e so chega
                // com os metadados: reportar quando aparecer.
                + "if(!d){var n=0;var t=setInterval(function(){"
                + "var dd=0;try{dd=player.getDuration()||0;}"
                + "catch(x){}"
                + "if(dd>0||++n>25){clearInterval(t);"
                + "if(dd>0){try{AndroidClip.ready("
                + "Math.round(dd*1000));}catch(x){}}}}"
                + ",200);}},"
                // 1=reproduzir, 3=a carregar (conta como a
                // reproduzir para o icone/watchdog nao piscar).
                + "onStateChange:function(e){"
                + "clipState(e.data==1||e.data==3);},"
                + "onError:function(e){"
                + "try{AndroidClip.error(e.data||0);}catch(x){}}"
                + "}});}catch(e){"
                + "try{AndroidClip.error(5);}catch(x){}}}"
                + "function clipPlay(){if(player&&player.playVideo)"
                + "try{player.playVideo();}catch(e){}}"
                + "function clipPause(){if(player&&player.pauseVideo)"
                + "try{player.pauseVideo();}catch(e){}}"
                + "function clipVolume(v){window.__clipVolume=v;"
                + "if(player&&player.setVolume)"
                + "try{player.setVolume(Math.round(v*100));}"
                + "catch(e){}}"
                + "function clipSpeed(v){if(player"
                + "&&player.setPlaybackRate)"
                + "try{player.setPlaybackRate(v);}catch(e){}}"
                + "function clipSeek(s){if(player&&player.seekTo)"
                + "try{player.seekTo(s,true);}catch(e){}}"
                + "function clipPos(){try{return player"
                + "&&player.getCurrentTime"
                + "?player.getCurrentTime():0;}catch(e){return 0;}}"
                // Script so depois do callback definido; sem
                // isto, uma iframe_api em cache podia chamar
                // onYouTubeIframeAPIReady antes de existir.
                + "var s=document.createElement('script');"
                + "s.src='https://www.youtube.com/iframe_api';"
                + "s.onerror=function(){"
                + "try{AndroidClip.error(5);}catch(e){}};"
                + "document.head.appendChild(s);"
                + "</script></body></html>";
        webView.loadDataWithBaseURL(origin + "/", html,
                "text/html", "UTF-8", null);
    }

    @Override
    public android.view.View view() {
        return webView;
    }

    @Override
    public boolean isReady() {
        return ready;
    }

    @Override
    public boolean isPlaying() {
        return playing;
    }

    @Override
    public long positionMs() {
        if (ready && !closed) {
            webView.evaluateJavascript("clipPos()", value -> {
                try {
                    positionMs = Math.round(
                            Double.parseDouble(value) * 1000);
                } catch (Exception ignored) {
                    // "null" antes dos metadados: manter a
                    // ultima posicao conhecida/pendente.
                }
            });
        }
        return positionMs;
    }

    @Override
    public void play() {
        if (closed || errorDelivered) return;
        pendingPlay = true;
        playRetries = 0;
        if (ready) {
            evaluate("clipPlay()");
            armPlayWatchdog();
        }
        // Antes do ready fica pendente e arranca no onReady
        // (antes era descartado em silencio).
    }

    @Override
    public void pause() {
        pendingPlay = false;
        handler.removeCallbacks(playWatchdog);
        if (ready && !closed) evaluate("clipPause()");
    }

    @Override
    public void setVolume(float volume) {
        this.volume = volume;
        if (!closed) evaluate("clipVolume(" + volume + ")");
    }

    @Override
    public void setSpeed(float speed) {
        this.speed = speed;
        if (ready && !closed) evaluate("clipSpeed(" + speed + ")");
    }

    @Override
    public boolean takesFocus() {
        return true;
    }

    @Override
    public void seek(long ms) {
        positionMs = ms;
        pendingSeekMs = ms;
        if (ready && !closed) {
            evaluate("clipSeek(" + (ms / 1000.0) + ")");
        }
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        handler.removeCallbacksAndMessages(null);
        try {
            webView.stopLoading();
            webView.loadUrl("about:blank");
            webView.removeJavascriptInterface("AndroidClip");
            webView.destroy();
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    private void evaluate(String script) {
        try {
            webView.evaluateJavascript(script, null);
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    private void armPlayWatchdog() {
        handler.removeCallbacks(playWatchdog);
        if (!playing) {
            handler.postDelayed(playWatchdog, PLAY_TIMEOUT_MS);
        }
    }

    /** Erro do leitor/script/rede, na thread principal. */
    private void onPlayerError(int code) {
        if (closed || errorDelivered) return;
        // 153=configuracao/origin, 5=HTML5, 2=parametro: o
        // host nocookie resolve parte destes; uma repeticao.
        // 100/101/150 (privado, incorporacao desactivada)
        // nao melhoram a repetir: reserva ja.
        if (!retriedNoCookie && !playing
                && (code == 153 || code == 5 || code == 2)) {
            retriedNoCookie = true;
            ready = false;
            readyDurationMs = 0;
            // Novo prazo curto para a segunda tentativa, sem
            // voltar aos 10 s de spinner da versao anterior.
            handler.removeCallbacks(readyTimeout);
            handler.postDelayed(readyTimeout, READY_TIMEOUT_MS);
            loadPlayer(true);
            return;
        }
        deliverError();
    }

    private void deliverError() {
        if (closed || errorDelivered) return;
        errorDelivered = true;
        playing = false;
        handler.removeCallbacks(readyTimeout);
        handler.removeCallbacks(playWatchdog);
        listener.onError();
    }

    private final class Bridge {
        @JavascriptInterface
        public void ready(long durationMs) {
            handler.post(() -> {
                if (closed || errorDelivered) return;
                boolean first = !ready;
                ready = true;
                handler.removeCallbacks(readyTimeout);
                if (durationMs > 0) readyDurationMs = durationMs;
                if (first) {
                    evaluate("clipVolume(" + volume + ")");
                    evaluate("clipSpeed(" + speed + ")");
                    if (pendingSeekMs >= 0) {
                        evaluate("clipSeek("
                                + (pendingSeekMs / 1000.0) + ")");
                    }
                    if (pendingPlay) {
                        evaluate("clipPlay()");
                        armPlayWatchdog();
                    }
                    listener.onReady(readyDurationMs);
                } else if (durationMs > 0) {
                    // So a duracao que faltava no primeiro ready.
                    listener.onReady(durationMs);
                }
            });
        }

        @JavascriptInterface
        public void state(boolean isPlaying) {
            playing = isPlaying;
            handler.post(() -> {
                if (closed || errorDelivered) return;
                if (isPlaying) {
                    handler.removeCallbacks(playWatchdog);
                }
                listener.onState(isPlaying);
            });
        }

        @JavascriptInterface
        public void error(int code) {
            handler.post(() -> onPlayerError(code));
        }
    }
}
