package com.sergio.multidownload.ui.browser;

import android.os.Handler;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.ImageButton;

/** Pausa/retoma do site ao mudar de aba (poupar dados) e
 *  limpeza privada ao fechar. Extraido de BrowserController
 *  sem mudar comportamento. */
public final class BrowserMediaPause {

    public interface Host {
        WebView webView();
        ImageButton fab();
        Handler handler();
        boolean siteOpen();
        void setSiteOpen(boolean open);
        void setAtPlatforms(boolean atPlatforms);
        void setPageUrl(String url);
        EditText addressInput();
    }

    private final Host host;
    private boolean paused;
    private int pauseGeneration;

    public BrowserMediaPause(Host host) {
        this.host = host;
    }

    public boolean isPaused() { return paused; }

    /**
     * Para carregamento e reproducao do site sem o destruir:
     * stopLoading, pausa de todos os video/audio (incl. frames
     * da mesma origem) e WebView.onPause/pauseTimers. A sessao
     * e a pagina ficam guardadas; nao se recarrega ao voltar.
     * markResume=true lembra o que estava a tocar para retomar
     * ao voltar ao Mais; false (fechar o site) nao retoma.
     */
    public void pauseMedia(boolean markResume) {
        if (host.webView() == null) return;
        host.webView().stopLoading();
        if (host.fab() != null) host.fab().setVisibility(View.GONE);
        if (paused) return;
        paused = true;
        final int generation = ++pauseGeneration;
        String mark = markResume
                ? "if(!m.paused&&!m.ended)"
                        + "m.setAttribute('data-md-resume','1');"
                        + "else m.removeAttribute('data-md-resume');"
                : "m.removeAttribute('data-md-resume');";
        String js = "(function(){function scan(d){try{"
                + "d.querySelectorAll('video,audio')"
                + ".forEach(function(m){" + mark
                + "try{m.pause();}catch(e){}});}catch(e){}}"
                + "scan(document);"
                + "for(var i=0;i<window.frames.length;i++){"
                + "try{scan(window.frames[i].document);}"
                + "catch(e){}}return '1';})()";
        // onPause/pauseTimers so depois de o JS pausar a media
        // (senao o script podia nunca correr); com prazo de
        // recurso para nao ficar a tocar se o JS nao responder.
        host.webView().evaluateJavascript(js, value ->
                applyWebViewPause(generation));
        host.handler().postDelayed(() -> applyWebViewPause(generation),
                300);
        CookieManager.getInstance().flush();
    }

    private void applyWebViewPause(int generation) {
        if (!paused || generation != pauseGeneration
                || host.webView() == null) {
            return;
        }
        host.webView().onPause();
        host.webView().pauseTimers();
    }

    /**
     * Retoma a pagina guardada sem loadUrl/reload: timers e
     * WebView voltam e so a media que estava a tocar (marcada
     * na pausa) volta a tocar.
     */
    public void resumeMedia(boolean playMarked) {
        if (host.webView() == null) return;
        pauseGeneration++;
        paused = false;
        host.webView().resumeTimers();
        host.webView().onResume();
        if (playMarked && host.siteOpen()) {
            String js = "(function(){function scan(d){try{"
                    + "d.querySelectorAll('video,audio')"
                    + ".forEach(function(m){"
                    + "if(m.getAttribute('data-md-resume')){"
                    + "m.removeAttribute('data-md-resume');"
                    + "try{var p=m.play();"
                    + "if(p&&p.catch)p.catch(function(){});}"
                    + "catch(e){}}});}catch(e){}}"
                    + "scan(document);"
                    + "for(var i=0;i<window.frames.length;i++){"
                    + "try{scan(window.frames[i].document);}"
                    + "catch(e){}}return '1';})()";
            host.webView().evaluateJavascript(js, null);
        }
    }

    /** Prepara o WebView (possivelmente pausado) para navegar. */
    public void prepareNavigation(String target) {
        host.setSiteOpen(true);
        host.setAtPlatforms(false);
        host.setPageUrl(target);
        if (host.webView() == null) return;
        host.webView().stopLoading();
        // Sem retomar a media da pagina anterior.
        resumeMedia(false);
        host.webView().loadUrl(target);
    }

    /** Modo privado ao fechar o site: historico, formularios
     *  e cache fora; cookies/sessao ficam para os downloads
     *  nao pedirem login a cada uso. */
    public void clearPrivateData() {
        if (host.webView() == null) return;
        host.webView().stopLoading();
        host.webView().clearHistory();
        host.webView().clearFormData();
        host.webView().clearCache(true);
        host.webView().clearMatches();
        host.webView().clearSslPreferences();
        if (host.addressInput() != null) {
            host.addressInput().setText("");
            host.addressInput().clearComposingText();
        }
        CookieManager.getInstance().flush();
    }
}
