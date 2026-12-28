package com.sergio.multidownload.ui.clip;

import com.sergio.multidownload.utils.CallWatch;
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

/** Pre-visualizacao YouTube pela pagina movel (m.youtube.com),
 *  a mesma que ja reproduz no navegador interno (Mais), com a
 *  sessao iniciada no app.
 *
 *  Porque nao so o incorporado oficial: na pratica ele chega
 *  a ficar "ready" (botao play visivel) e depois falha ao
 *  reproduzir (erro 153/configuracao, incorporacao
 *  desactivada pelo dono, bot-check), e o stream directo de
 *  reserva tambem da 403/SABR no MediaPlayer — resultado:
 *  rectangulo preto com «sem pre-visualizacao». A pagina
 *  movel nao tem nenhuma dessas barreiras: e o leitor normal
 *  do YouTube, com cookies da sessao.
 *
 *  O elemento <video> e posto a ocupar a vista toda e o
 *  resto da pagina escondido; play/pause/seek/posicao vao
 *  por JS sobre esse elemento. Sem autoplay: a pagina pode
 *  arrancar sozinha, o script pausa-a ate o utilizador
 *  pedir play (window.__clipAllow). */
final class ClipWatchPreview implements ClipPreviewPlayer {

    private static final long READY_TIMEOUT_MS = 15000;
    private static final long POLL_MS = 600;
    private static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) "
                    + "AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/124.0 Mobile Safari/537.36";

    // Script idempotente: encontra o <video>, poe-no a ocupar
    // a vista, liga os eventos e reporta posicao/duracao.
    // Corre em poll ate haver video com duracao (a pagina
    // movel monta o leitor de forma assincrona).
    private static final String INJECT =
            "(function(){"
            + "var v=document.querySelector('video');"
            + "if(!v)return 'none';"
            + "if(window.__clipVideo!==v){"
            + "window.__clipVideo=v;"
            + "v.setAttribute('playsinline','');"
            + "try{v.volume=window.__clipVolume==null?1"
            + ":window.__clipVolume;}catch(e){}"
            + "v.removeAttribute('controls');"
            + "var report=function(){try{AndroidClip.report("
            + "Math.round((v.currentTime||0)*1000),"
            + "Math.round((v.duration||0)*1000),"
            + "!v.paused&&!v.ended);}catch(e){}};"
            + "v.addEventListener('timeupdate',report);"
            + "v.addEventListener('play',function(){"
            + "if(!window.__clipAllow){v.pause();}report();});"
            + "v.addEventListener('pause',report);"
            + "v.addEventListener('loadedmetadata',report);"
            + "v.addEventListener('durationchange',report);"
            + "v.addEventListener('error',function(){"
            + "try{AndroidClip.error();}catch(e){}},true);"
            + "}"
            // Som por WebAudio: ver play().
            + "if(window.__clipCapture&&!v.__clipGain"
            + "&&v.captureStream&&v.readyState>0){try{"
            + "v.muted=true;"
            + "var c=window.__clipAudio||(window.__clipAudio="
            + "new AudioContext());"
            + "var g=v.__clipGain=c.createGain();"
            + "g.gain.value=window.__clipVolume==null?1"
            + ":window.__clipVolume;"
            + "g.connect(c.destination);"
            + "var s=v.captureStream();"
            + "var add=function(){s.getAudioTracks().forEach("
            + "function(t){if(t.__clip)return;t.__clip=1;"
            + "c.createMediaStreamSource(new MediaStream([t]))"
            + ".connect(g);});};"
            + "s.addEventListener('addtrack',add);add();"
            + "}catch(e){console.log('clip: '+e);}}"
            // A pagina repoe a velocidade ao trocar de video.
            + "if(window.__clipSpeed"
            + "&&v.playbackRate!==window.__clipSpeed)"
            + "v.playbackRate=window.__clipSpeed;"
            + "try{"
            + "var st=document.getElementById('clip-style');"
            + "if(!st){st=document.createElement('style');"
            + "st.id='clip-style';"
            + "st.textContent='html,body{margin:0!important;"
            + "padding:0!important;background:#000!important;"
            + "overflow:hidden!important;height:100%!important}'"
            + "+'video{position:fixed!important;top:0!important;"
            + "left:0!important;width:100%!important;"
            + "height:100%!important;max-width:none!important;"
            + "max-height:none!important;object-fit:contain"
            + "!important;background:#000!important;"
            + "z-index:2147483647!important}';"
            + "document.head.appendChild(st);}"
            + "window.scrollTo(0,0);"
            + "}catch(e){}"
            + "if(v.duration&&isFinite(v.duration)){"
            + "try{AndroidClip.ready("
            + "Math.round(v.duration*1000));}catch(e){}"
            + "return 'ready';}"
            + "return 'wait';"
            + "})()";

    private final WebView webView;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile boolean ready;
    private volatile boolean playing;
    private volatile long positionMs;
    private boolean closed;
    private boolean errorDelivered;
    private long pendingSeekMs = -1;
    private float volume = 1f;
    private float speed = 1f;
    private boolean pendingPlay;
    private final CallWatch call;
    private boolean captured;
    private long readyDurationMs;

    private final Runnable readyTimeout = () -> {
        if (!closed && !ready) deliverError();
    };

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (closed || errorDelivered) return;
            evaluate(INJECT);
            // Continuar mesmo depois de ready: a pagina pode
            // trocar o <video> (anuncio, mudanca de qualidade)
            // e o estilo/eventos tem de ser reaplicados.
            handler.postDelayed(this, ready ? 2000 : POLL_MS);
        }
    };

    @SuppressLint("SetJavaScriptEnabled")
    ClipWatchPreview(Activity activity, String videoId,
                     Listener listener) {
        this.listener = listener;
        call = new CallWatch(activity, () -> { });
        webView = new WebView(activity);
        webView.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        webView.setBackgroundColor(Color.BLACK);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setUserAgentString(USER_AGENT);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        // Mesma sessao do navegador interno: idade/login ja
        // resolvidos no Mais nao voltam a bloquear aqui.
        CookieHelper.acceptSessionCookies(webView);
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                if (!closed && !errorDelivered) evaluate(INJECT);
            }

            @Override
            public void onReceivedError(WebView view,
                    WebResourceRequest request,
                    WebResourceError error) {
                if (request != null && request.isForMainFrame()) {
                    deliverError();
                }
            }
        });
        webView.addJavascriptInterface(new Bridge(), "AndroidClip");
        String id = videoId == null ? "" : videoId.trim();
        if (!id.matches("[A-Za-z0-9_-]{6,20}")) {
            handler.post(this::deliverError);
            return;
        }
        webView.loadUrl("https://m.youtube.com/watch?v=" + id
                + "&playsinline=1");
        handler.postDelayed(readyTimeout, READY_TIMEOUT_MS);
        handler.postDelayed(poll, POLL_MS);
    }

    @Override
    public View view() {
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
        return positionMs;
    }

    @Override
    public void play() {
        if (closed || errorDelivered) return;
        pendingPlay = true;
        if (ready) {
            if (!captured && call.inCall()) {
                // O WebView so toca com foco, que o Android recusa
                // durante uma chamada. Um video mudo nao o pede: o
                // som sai a parte, por WebAudio.
                captured = true;
                evaluate("window.__clipCapture=true;");
                evaluate(INJECT);
            }
            evaluate("(function(){window.__clipAllow=true;"
                    + "var v=document.querySelector('video');"
                    + "if(v){var p=v.play();"
                    + "if(p&&p.catch)p.catch(function(){});}})()");
        }
    }

    @Override
    public void pause() {
        pendingPlay = false;
        if (!closed) {
            evaluate("(function(){window.__clipAllow=false;"
                    + "var v=document.querySelector('video');"
                    + "if(v)v.pause();})()");
        }
    }

    @Override
    public void setVolume(float volume) {
        this.volume = volume;
        if (!closed) {
            evaluate("(function(){window.__clipVolume="
                    + volume + ";"
                    + "var v=document.querySelector('video');"
                    + "if(v){try{v.volume=" + volume
                    + ";if(v.__clipGain)v.__clipGain.gain.value="
                    + volume + ";}catch(e){}}})()");
        }
    }

    @Override
    public void setSpeed(float speed) {
        this.speed = speed;
        if (!closed) {
            evaluate("(function(){window.__clipSpeed=" + speed + ";"
                    + "var v=document.querySelector('video');"
                    + "if(v)v.playbackRate=" + speed + ";})()");
        }
    }

    @Override
    public boolean takesFocus() {
        return !captured;
    }

    @Override
    public void seek(long ms) {
        positionMs = ms;
        pendingSeekMs = ms;
        if (ready && !closed) {
            evaluate("(function(){var v="
                    + "document.querySelector('video');"
                    + "if(v){try{v.currentTime=" + (ms / 1000.0)
                    + ";}catch(e){}}})()");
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

    private void deliverError() {
        if (closed || errorDelivered) return;
        errorDelivered = true;
        playing = false;
        handler.removeCallbacks(readyTimeout);
        handler.removeCallbacks(poll);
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
                    // O que se pediu antes de a pagina abrir perdeu-se.
                    setSpeed(speed);
                    if (pendingSeekMs >= 0) seek(pendingSeekMs);
                    if (pendingPlay) play();
                    listener.onReady(readyDurationMs);
                } else if (durationMs > 0) {
                    listener.onReady(durationMs);
                }
            });
        }

        @JavascriptInterface
        public void report(long posMs, long durationMs,
                           boolean isPlaying) {
            positionMs = posMs;
            boolean changed = playing != isPlaying;
            playing = isPlaying;
            if (changed) {
                handler.post(() -> {
                    if (!closed && !errorDelivered) {
                        listener.onState(isPlaying);
                    }
                });
            }
        }

        @JavascriptInterface
        public void error() {
            // Erro do <video> depois de ready pode ser troca
            // de fonte/anuncio: so desistir se nunca ficou
            // pronto; o poll reaplica no novo elemento.
            handler.post(() -> {
                if (!ready) deliverError();
            });
        }
    }
}
