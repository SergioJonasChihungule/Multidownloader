package com.sergio.multidownload.utils;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Deteccao/identidade de URLs de media no navegador
 *  interno. Extraido de MainActivity sem mudar
 *  comportamento. */
public final class MediaUrlUtils {

    private MediaUrlUtils() { }

    // Paginas de um video concreto (nao feeds/paginas iniciais,
    // onde pre-carregar seria trabalho inutil).
    public static boolean isVideoPage(String url) {
        String u = url.toLowerCase(java.util.Locale.ROOT);
        return u.contains("watch") || u.contains("/reel")
                || u.contains("/videos/") || u.contains("/shorts/")
                || u.contains("youtu.be/") || u.contains("/video/")
                || u.contains("/p/") || u.contains("/status/");
    }

    public static boolean isCapturableMedia(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.contains("static.xx.fbcdn.net")) return false;
        if (lower.contains(".mp4") || lower.contains(".webm")
                || lower.contains(".mov") || lower.contains(".m4v")) return true;
        return lower.contains("videoplayback")
                || (lower.contains("fbcdn.net") && lower.contains("/v/"))
                || (lower.contains("tiktokcdn") && lower.contains("video"))
                || (lower.contains("cdninstagram") && lower.contains(".mp4"));
    }

    /**
     * Identidade de um ficheiro de vídeo, ignorando os parâmetros que mudam
     * a cada segmento/pedido. Sem isto, o contador de deteções sobe sem parar
     * enquanto o vídeo toca (cada segmento e qualidade conta como novo).
     */
    public static String mediaKey(String url) {
        try {
            URI uri = new URI(url);
            String host = uri.getHost() == null ? "" : uri.getHost();
            String path = uri.getPath() == null ? "" : uri.getPath();
            String query = uri.getRawQuery() == null ? "" : uri.getRawQuery();
            // YouTube/Google: o mesmo vídeo chega em vários itag (qualidades
            // e faixas separadas de áudio/vídeo); cada itag conta uma vez.
            Matcher itag = Pattern.compile("(?:^|&)itag=(\\d+)").matcher(query);
            if (host.contains("googlevideo") && itag.find()) {
                return host + path + "|itag=" + itag.group(1);
            }
            // CDN sociais: o caminho identifica o ficheiro; a query são
            // tokens/segmentos que mudam a cada pedido.
            return host + path;
        } catch (Exception e) {
            return url;
        }
    }

}
