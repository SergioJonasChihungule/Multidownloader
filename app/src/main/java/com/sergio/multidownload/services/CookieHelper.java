package com.sergio.multidownload.services;

import com.sergio.multidownload.utils.UrlUtils;
import android.content.Context;
import java.io.File;
import java.io.FileWriter;

/** Cookies da sessao do navegador interno. Extraido de YtDlpService sem mudar comportamento. */
public final class CookieHelper {

    /** Aceita a sessao do navegador interno neste WebView
     *  (unico sitio; previews do trecho). */
    public static void acceptSessionCookies(
            android.webkit.WebView webView) {
        android.webkit.CookieManager cookies =
                android.webkit.CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(webView, true);
    }
    private CookieHelper() {}

    /** Cookies da sessao do navegador interno para este link,
     *  juntando os dominios irmaos (o login do YouTube vive em
     *  .youtube.com; getCookie so do URL exacto podia vir vazio
     *  ou sem os cookies de sessao). Pacote novo = sessao nova:
     *  sem login no Mais isto devolve null e os retries ficam
     *  anonimos, dai a mensagem a pedir login no fim. */
    public static String sessionCookies(String url) {
        try {
            android.webkit.CookieManager cm =
                    android.webkit.CookieManager.getInstance();
            java.util.LinkedHashMap<String, String> pairs =
                    new java.util.LinkedHashMap<>();
            java.util.List<String> urls = new java.util.ArrayList<>();
            if (url != null) urls.add(url);
            if (UrlUtils.isYouTubeUrl(url)) {
                urls.add("https://www.youtube.com/");
                urls.add("https://youtube.com/");
                urls.add("https://m.youtube.com/");
                urls.add("https://music.youtube.com/");
            }
            for (String u : urls) {
                String raw = cm.getCookie(u);
                if (raw == null) continue;
                for (String pair : raw.split(";")) {
                    String[] kv = pair.trim().split("=", 2);
                    if (kv.length == 2 && !kv[0].trim().isEmpty()
                            && !kv[1].trim().isEmpty()) {
                        pairs.put(kv[0].trim(), kv[1].trim());
                    }
                }
            }
            if (pairs.isEmpty()) return null;
            StringBuilder out = new StringBuilder();
            for (java.util.Map.Entry<String, String> e
                    : pairs.entrySet()) {
                if (out.length() > 0) out.append("; ");
                out.append(e.getKey()).append('=')
                        .append(e.getValue());
            }
            return out.toString();
        } catch (Exception ignored) {
            return null;
        }
    }

    public static File writeCookiesFile(Context context, String url,
                                         String cookies, String suffix) {
        if (cookies == null || cookies.trim().isEmpty()) return null;
        try {
            String domain = UrlUtils.cookieDomain(url);
            if (domain == null) return null;
            StringBuilder builder = new StringBuilder("# Netscape HTTP Cookie File\n");
            for (String pair : cookies.split(";")) {
                String[] parts = pair.trim().split("=", 2);
                if (parts.length != 2 || parts[0].isEmpty()) continue;
                builder.append('.').append(domain).append("\tTRUE\t/\tTRUE\t")
                        .append(4102444800L).append('\t')
                        .append(parts[0].trim()).append('\t')
                        .append(parts[1].trim()).append('\n');
            }
            // Sessao dentro da app (cache privada): nunca
            // cookies em texto simples na pasta partilhada.
            File file = new File(context.getCacheDir(),
                    "cookies-" + suffix + ".txt");
            try (FileWriter writer = new FileWriter(file)) {
                writer.write(builder.toString());
            }
            return file;
        } catch (Exception e) {
            return null;
        }
    }
}
