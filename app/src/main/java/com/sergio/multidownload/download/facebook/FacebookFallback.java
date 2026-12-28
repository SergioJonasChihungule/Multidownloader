package com.sergio.multidownload.download.facebook;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.fetch.LinkResolver;

import android.content.Context;
import android.net.Uri;
import android.webkit.CookieManager;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Rota alternativa do Facebook para redes onde a app oficial
 *  funciona mas os enderecos web nao chegam (Mocambique:
 *  yt-dlp generico «Unable to download webpage: [Errno 101]
 *  Network is unreachable» em www.facebook.com, com a app
 *  oficial a funcionar normalmente). So entra DEPOIS de a
 *  rota normal falhar com erro de rede: em redes onde ela
 *  funciona (Portugal, 4 telemoveis testados) nada muda.
 *  Alternativas, por ordem no DownloadEngine: --force-ipv4
 *  (Errno 101 e tipico de rota IPv6 morta que o Python nao
 *  contorna), hosts oficiais m/web, e resolucao do ficheiro
 *  directo fbcdn via graph/b-graph, plugins/video e paginas
 *  m/mbasic/touch/web com a sessao do navegador interno.
 *  Nao contorna login/privacidade: usa so a sessao do
 *  utilizador e paginas que ela ja pode ver. */
public final class FacebookFallback {
    private FacebookFallback() {}

    private static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36";
    // Hosts oficiais que a app/versoes leves usam; www e o que
    // falha na rede em causa, por isso vai no fim da lista.
    private static final String[] HOSTS = {
            "m.facebook.com", "mbasic.facebook.com",
            "touch.facebook.com", "web.facebook.com",
            "www.facebook.com"
    };

    public static boolean isFacebookUrl(String url) {
        String host = LinkResolver.hostOf(url);
        return LinkResolver.hostIs(host, "facebook.com")
                || LinkResolver.hostIs(host, "fb.watch")
                || LinkResolver.hostIs(host, "fb.com");
    }

    /** Erro de rede (nao 403/privado/formato): so nestes a
     *  rota alternativa faz sentido. */
    public static boolean isNetworkError(Exception e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String m = t.getMessage();
            if (m == null) continue;
            String lower = m.toLowerCase(Locale.ROOT);
            if (lower.contains("errno 101")
                    || lower.contains("network is unreachable")
                    || lower.contains("temporary failure in name resolution")
                    || lower.contains("name or service not known")
                    || lower.contains("failed to resolve")
                    || lower.contains("nodename nor servname")
                    || lower.contains("connection refused")
                    || lower.contains("connection reset")
                    || lower.contains("failed to establish a new connection")
                    || lower.contains("max retries exceeded")
                    || (lower.contains("unable to download webpage")
                            && (lower.contains("timed out")
                                    || lower.contains("timeout")
                                    || lower.contains("connection")))) {
                return true;
            }
        }
        return false;
    }

    /** Mesmo caminho/query noutros hosts oficiais. fb.watch/
     *  fb.com nao tem caminho equivalente noutro host: fica
     *  so o original (o --force-ipv4 trata desse). */
    public static List<String> alternateUrls(String url) {
        List<String> out = new ArrayList<>();
        try {
            Uri u = Uri.parse(url);
            String host = u.getHost() == null ? ""
                    : u.getHost().toLowerCase(Locale.ROOT);
            if (!LinkResolver.hostIs(host, "facebook.com")) return out;
            String path = u.getEncodedPath() == null ? "/"
                    : u.getEncodedPath();
            String query = u.getEncodedQuery();
            for (String alt : HOSTS) {
                if (alt.equals(host)) continue;
                out.add("https://" + alt + path
                        + (query != null ? "?" + query : ""));
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        return out;
    }

    /** Proximo host oficial ainda nao tentado, para o
     *  navegador interno rodar quando a pagina principal
     *  falha por rede. Null quando esgotados. */
    public static String nextBrowserUrl(String url,
            java.util.Set<String> triedHosts) {
        for (String candidate : alternateUrls(url)) {
            String host = LinkResolver.hostOf(candidate);
            if (!triedHosts.contains(host)) return candidate;
        }
        return null;
    }

    public static String videoId(String url) {
        if (url == null) return null;
        try {
            Uri u = Uri.parse(url);
            String v = u.getQueryParameter("v");
            if (v != null && v.matches("\\d+")) return v;
            String path = u.getPath() == null ? "" : u.getPath();
            Matcher m = Pattern.compile(
                    "/(?:videos|reel|reels|watch)/(\\d+)").matcher(path);
            if (m.find()) return m.group(1);
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        return null;
    }

    /** Resolve o URL directo fbcdn do video, ou null. Tenta
     *  graph/b-graph (enderecos da app oficial) quando ha id,
     *  depois plugins/video e as paginas dos hosts oficiais
     *  com a sessao. So aceita media em fbcdn.net. */
    public static String resolveFbcdnMedia(Context context, String url) {
        List<String> pages = new ArrayList<>();
        String id = videoId(url);
        if (id != null) {
            pages.add("https://graph.facebook.com/" + id
                    + "?fields=source,format");
            pages.add("https://b-graph.facebook.com/" + id
                    + "?fields=source,format");
        }
        pages.add("https://m.facebook.com/plugins/video.php?href="
                + Uri.encode(url) + "&show_text=false");
        pages.add("https://web.facebook.com/plugins/video.php?href="
                + Uri.encode(url) + "&show_text=false");
        pages.addAll(alternateUrls(url));

        LinkResolver resolver = new LinkResolver(context,
                new LinkResolver.StatusListener() {
                    @Override public void onStatus(String text) {}
                    @Override public void onProgress(int percent) {}
                });
        for (String page : new LinkedHashSet<>(pages)) {
            try {
                String html = fetch(page);
                if (html == null) continue;
                String media = resolver.findMediaUrl(html, page);
                if (media == null) {
                    // Graph: {"source":"https://video-...fbcdn..."}
                    Matcher m = Pattern.compile(
                            "\"source\"\\s*:\\s*\"([^\"]+)\"").matcher(html);
                    if (m.find()) {
                        media = LinkResolver.unescape(m.group(1));
                    }
                }
                if (media != null && isFbcdnMedia(media)) {
                    return media;
                }
            } catch (Exception ignored) {
                // Host seguinte.
                Quiet.note(ignored);
            }
        }
        return null;
    }

    public static boolean isFbcdnMedia(String url) {
        String host = LinkResolver.hostOf(url);
        return LinkResolver.hostIs(host, "fbcdn.net");
    }

    private static String fetch(String url) throws Exception {
        HttpURLConnection connection =
                (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(8_000);
        connection.setReadTimeout(8_000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", USER_AGENT);
        connection.setRequestProperty("Accept-Language",
                "pt-PT,pt;q=0.9,en;q=0.7");
        try {
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null && !cookie.isEmpty()) {
                connection.setRequestProperty("Cookie", cookie);
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        try {
            int code = connection.getResponseCode();
            if (code < 200 || code >= 400) return null;
            StringBuilder html = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(),
                            StandardCharsets.UTF_8))) {
                char[] buffer = new char[8192];
                int read;
                while ((read = reader.read(buffer)) != -1
                        && html.length() < 2_500_000) {
                    html.append(buffer, 0, read);
                }
            }
            return html.toString();
        } finally {
            connection.disconnect();
        }
    }
}
