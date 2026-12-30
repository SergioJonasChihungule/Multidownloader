package com.sergio.multidownload.utils;

import java.net.URI;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Limpa os textos do relatorio de erro: o relatorio e para enviar
 *  a outra pessoa, por isso nao pode levar a sessao iniciada nem
 *  links assinados que dao acesso a conta ou ao ficheiro. */
public final class ReportText {
    static final String REMOVED = "[removido]";
    private static final int MAX_ERROR = 2500;

    private static final Pattern LINK =
            Pattern.compile("https?://[^\\s'\"<>\\\\]+");
    // Cabecalhos e campos com a sessao: apaga ate ao fim da linha.
    private static final Pattern SECRET = Pattern.compile(
            "(?i)\\b((?:set-)?cookies?|(?:proxy-)?authorization"
                    + "|x-csrf\\w*|x-goog\\w*|(?:access_|id_|refresh_)?"
                    + "token|password|passwd|sessionid)"
                    + "(['\"]?\\s*[:=]\\s*)[^\\n]+");
    // Parametros que so dizem qual e o video.
    private static final Pattern VIDEO_PARAM = Pattern.compile(
            "v|list|id|fbid|story_fbid|viewkey|video_id|p");

    private ReportText() { }

    /** Link da pagina do video, so com o que o identifica. */
    public static String link(String url) {
        try {
            URI uri = new URI(url);
            if (uri.getHost() == null) return REMOVED;
            StringBuilder out = new StringBuilder(uri.getScheme())
                    .append("://").append(uri.getHost());
            if (uri.getRawPath() != null) out.append(uri.getRawPath());
            String query = uri.getRawQuery();
            if (query == null) return out.toString();
            char separator = '?';
            boolean cut = false;
            for (String pair : query.split("&")) {
                String name = pair.split("=", 2)[0];
                if (VIDEO_PARAM.matcher(name).matches()) {
                    out.append(separator).append(pair);
                    separator = '&';
                } else {
                    cut = true;
                }
            }
            if (cut) out.append(separator).append('…');
            return out.toString();
        } catch (Exception e) {
            return REMOVED;
        }
    }

    /** Mensagem tecnica sem sessao: do site do video fica o link
     *  limpo; dos outros enderecos (ficheiros assinados) so o
     *  servidor. */
    public static String error(String text, String pageUrl) {
        String clean = clean(text, pageUrl);
        // O erro do yt-dlp esta no fim; antes sao avisos.
        return clean.length() <= MAX_ERROR ? clean
                : "…" + clean.substring(clean.length() - MAX_ERROR);
    }

    /** O mesmo, com o texto todo. */
    public static String clean(String text, String pageUrl) {
        if (text == null) return "";
        String pageHost = host(pageUrl);
        Matcher matcher = LINK.matcher(text);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            String url = matcher.group();
            String host = host(url);
            matcher.appendReplacement(out, Matcher.quoteReplacement(
                    host == null ? REMOVED
                            : host.equals(pageHost) ? link(url)
                            : "https://" + host + "/…"));
        }
        matcher.appendTail(out);
        return SECRET.matcher(out)
                .replaceAll("$1$2" + REMOVED).trim();
    }

    private static String host(String url) {
        try {
            return new URI(url).getHost();
        } catch (Exception e) {
            // Links assinados podem ter caracteres que o URI
            // recusa: o servidor le-se na mesma.
            Matcher matcher = Pattern.compile("^https?://([\\w.-]+)")
                    .matcher(url == null ? "" : url);
            return matcher.find() ? matcher.group(1) : null;
        }
    }
}
