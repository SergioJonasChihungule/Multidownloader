package com.sergio.multidownload.ui.browser;

import android.net.Uri;
import android.webkit.WebView;

import com.sergio.multidownload.utils.MediaUrlUtils;
import com.sergio.multidownload.utils.UrlUtils;

/** URL do video a tocar na pagina do navegador interno.
 *
 *  O dialogo de download recebia o URL da pagina tal como
 *  estava na barra de endereco: no YouTube mobile a
 *  navegacao e SPA (sem onPageStarted) e no feed o video
 *  toca em pre-visualizacao com a pagina inicial aberta,
 *  por isso o dialogo consultava «https://m.youtube.com/»
 *  em vez do video — extraccao vazia, «Duracao
 *  desconhecida» e «tamanho indisponivel». Aqui resolve-se
 *  o video concreto: URL da pagina se ja for de um video,
 *  senao o link do item do elemento <video> a tocar/mais
 *  visivel (ancora que o envolve ou unico link de video do
 *  contentor do item). */
final class PlayingVideoResolver {

    interface Callback {
        void onResolved(String url);
    }

    private PlayingVideoResolver() { }

    // Primeiro positivo ganha: pagina de video, player
    // response, movie_player, item do <video> a tocar.
    private static final String JS =
            "(function(){"
            + "function abs(h){try{return new URL(h,location.href).href;}catch(e){return '';}}"
            + "function on(h,d){try{var n=new URL(h,location.href).hostname;"
            + "return n===d||n.endsWith('.'+d);}catch(e){return false;}}"
            + "function yt(h){return on(h,'youtube.com')||on(h,'youtu.be');}"
            + "function fb(h){return on(h,'facebook.com');}"
            + "function vid(h){var m;"
            + "if(yt(h)){m=/[?&]v=([A-Za-z0-9_-]{11})/.exec(h)"
            + "||/(?:youtu\\.be\\/|\\/shorts\\/|\\/live\\/)([A-Za-z0-9_-]{11})/.exec(h);}"
            + "else if(fb(h)){m=/\\/watch\\/?\\?(?:[^#]*&)?v=(\\d{5,25})/.exec(h)"
            + "||/\\/(?:reel|videos)\\/(?:[^\\/?#]+\\/)?(\\d{5,25})/.exec(h);}"
            + "return m?m[1]:'';}"
            // O id so vale na plataforma da pagina: um id do
            // Facebook posto num link do YouTube nao existe.
            + "function page(h,id){"
            + "if(yt(h)&&/^[A-Za-z0-9_-]{11}$/.test(id))return 'https://www.youtube.com/watch?v='+id;"
            + "if(fb(h)&&/^\\d{5,25}$/.test(id))return 'https://www.facebook.com/watch/?v='+id;"
            + "return '';}"
            + "function norm(h){return page(h,vid(h))||abs(h);}"
            + "function isVideo(h){h=h||'';"
            + "if(on(h,'fb.watch'))return true;"
            + "if(fb(h))return !!vid(h)||/\\/share\\/[vr]\\//.test(h);"
            + "return /(\\/watch\\?|youtu\\.be\\/|\\/shorts\\/|\\/live\\/|\\/reel|\\/videos\\/|\\/video\\/|\\/p\\/|\\/status\\/)/.test(h);}"
            + "if(isVideo(location.href))return norm(location.href);"
            + "try{var pr=window.ytInitialPlayerResponse;"
            + "var pid=pr&&pr.videoDetails&&pr.videoDetails.videoId;"
            + "if(pid)return 'https://www.youtube.com/watch?v='+pid;}catch(e){}"
            + "try{var mp=document.querySelector('#movie_player');"
            + "if(mp&&mp.getVideoData){var d=mp.getVideoData();"
            + "if(d&&d.video_id)return 'https://www.youtube.com/watch?v='+d.video_id;}}catch(e){}"
            + "var vs=[].slice.call(document.querySelectorAll('video'));"
            + "function score(v){var r=v.getBoundingClientRect();"
            + "var w=Math.max(0,Math.min(r.right,innerWidth)-Math.max(r.left,0));"
            + "var h=Math.max(0,Math.min(r.bottom,innerHeight)-Math.max(r.top,0));"
            + "var s=w*h;if(!v.paused)s+=1e12;if(v.currentTime>0)s+=1e9;"
            + "if(v.readyState>0)s+=1e6;return s;}"
            + "vs.sort(function(a,b){return score(b)-score(a);});"
            + "for(var i=0;i<Math.min(vs.length,3);i++){var v=vs[i];"
            + "var wrap=v.closest?v.closest('a[href]'):null;"
            + "if(wrap&&isVideo(wrap.href))return norm(wrap.href);"
            + "var el=v;"
            + "for(var depth=0;depth<10&&el;depth++){"
            + "var did=el.getAttribute&&(el.getAttribute('data-video-id')||el.getAttribute('video-id'));"
            + "var own=did?page(location.href,did):'';"
            + "if(own)return own;"
            + "var links=el.querySelectorAll?el.querySelectorAll('a[href]'):[];"
            + "var found={};var count=0;var only='';"
            + "for(var j=0;j<links.length;j++){var href=links[j].href;"
            + "if(!isVideo(href))continue;var n=norm(href);"
            + "if(!found[n]){found[n]=1;count++;only=n;}}"
            + "if(count===1)return only;"
            + "if(count>1)break;"
            + "el=el.parentElement;}}"
            + "var meta=document.querySelector('link[rel=\"canonical\"],meta[property=\"og:url\"]');"
            + "var mh=meta?(meta.href||meta.content||''):'';"
            + "if(isVideo(mh))return norm(mh);"
            + "return '';})()";

    static void resolve(WebView webView, Callback callback) {
        if (webView == null) {
            callback.onResolved(null);
            return;
        }
        try {
            webView.evaluateJavascript(JS, value -> {
                String url = unquote(value);
                callback.onResolved(url != null
                        && url.startsWith("http") ? url : null);
            });
        } catch (Exception ignored) {
            callback.onResolved(null);
        }
    }

    private static String unquote(String value) {
        if (value == null || "null".equals(value)) return null;
        try {
            Object parsed = new org.json.JSONTokener(value)
                    .nextValue();
            return parsed instanceof String
                    ? (String) parsed : null;
        } catch (Exception ignored) {
            return value.replace("\\/", "/")
                    .replaceAll("^\"|\"$", "");
        }
    }

    /** Pagina inicial/feed/pesquisa: nao e um video concreto,
     *  abrir o dialogo com este URL so da extraccao vazia.
     *  Paginas concretas de outras plataformas (ex.: Vimeo
     *  /123456) nao sao feed e continuam a valer. */
    static boolean isHomeOrFeed(String url) {
        if (url == null || url.isEmpty()) return true;
        if (MediaUrlUtils.isVideoPage(url)) return false;
        if (UrlUtils.isYouTubeUrl(url)
                && UrlUtils.youtubeVideoId(url) == null) {
            return true;
        }
        try {
            Uri uri = Uri.parse(url);
            String path = uri.getPath();
            if (path == null || path.isEmpty()
                    || "/".equals(path)) {
                return true;
            }
            String lower = path.toLowerCase(
                    java.util.Locale.ROOT);
            return lower.startsWith("/feed")
                    || lower.startsWith("/results")
                    || lower.startsWith("/explore")
                    || lower.startsWith("/home")
                    || lower.startsWith("/channel/")
                    || lower.startsWith("/@")
                    || lower.startsWith("/user/")
                    || lower.startsWith("/c/");
        } catch (Exception ignored) {
            return false;
        }
    }
}
