package com.sergio.multidownload.download.fetch;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Diz, so pelo endereco e sem usar a rede, se um link e de um
 *  video (ou musica) que se possa descarregar. */
public final class VideoLinks {

    public enum Kind {
        VIDEO,
        PLAYLIST,
        /** Perfil, pagina inicial, foto, documento... */
        NOT_VIDEO,
        /** So abrindo se sabe: publicacoes, sites sem regra. */
        UNKNOWN
    }

    private static final Pattern OTHER_FILE = Pattern.compile(
            ".*\\.(?:jpe?g|png|gif|webp|svg|heic|pdf|docx?|xlsx?|pptx?"
                    + "|txt|csv|zip|rar|7z|apk|exe)$");

    private VideoLinks() { }

    public static Kind check(String url) {
        if (url == null) return Kind.NOT_VIDEO;
        if (LinkResolver.isDirectMedia(url)) return Kind.VIDEO;
        String host = LinkResolver.hostOf(url);
        String path;
        String query;
        try {
            URI uri = new URI(url);
            path = uri.getPath() == null ? "" : uri.getPath();
            query = uri.getRawQuery() == null ? "" : uri.getRawQuery();
        } catch (Exception e) {
            return Kind.UNKNOWN;
        }
        if (host.isEmpty()) return Kind.UNKNOWN;
        List<String> parts = new ArrayList<>();
        for (String part : path.split("/")) {
            if (!part.isEmpty()) parts.add(part);
        }
        String[] p = parts.toArray(new String[0]);
        if (is(host, "youtu.be")) return video(p.length > 0);
        if (is(host, "youtube.com")) {
            Kind kind = youtube(p, query);
            return kind == Kind.NOT_VIDEO
                    && PlaylistLinks.playlistOf(url) != null
                    ? Kind.PLAYLIST : kind;
        }
        if (is(host, "fb.watch")) return video(p.length > 0);
        if (is(host, "facebook.com") || is(host, "fb.com")) {
            return facebook(host, p, query);
        }
        if (is(host, "instagram.com")) return instagram(p);
        if (is(host, "tiktok.com")) return tiktok(host, p);
        if (is(host, "x.com") || is(host, "twitter.com")) return x(p);
        if (is(host, "vimeo.com")) return vimeo(p);
        if (is(host, "dailymotion.com")) {
            return p.length > 1 && at(p, "video") >= 0 ? Kind.VIDEO
                    : other(p, query);
        }
        if (is(host, "dai.ly")) return video(p.length > 0);
        if (is(host, "twitch.tv")) return twitch(host, p);
        if (is(host, "soundcloud.com")) return soundcloud(host, p);
        String file = path.toLowerCase(Locale.ROOT);
        if (file.endsWith(".m3u8") || file.endsWith(".mpd")) {
            return Kind.VIDEO;
        }
        if (OTHER_FILE.matcher(file).matches()) return Kind.NOT_VIDEO;
        return other(p, query);
    }

    private static Kind youtube(String[] p, String query) {
        if (p.length == 0) return Kind.NOT_VIDEO;
        switch (p[0]) {
            case "watch":
                return video(has(query, "v"));
            case "shorts":
            case "live":
            case "embed":
            case "v":
            case "clip":
                return video(p.length > 1);
            default:
                // youtube.com/@canal/live
                return video(p.length > 1
                        && p[p.length - 1].equals("live"));
        }
    }

    private static Kind facebook(String host, String[] p,
                                 String query) {
        // Redirecionador: o destino pode ser qualquer coisa.
        if (host.startsWith("l.") || host.startsWith("lm.")) {
            return Kind.UNKNOWN;
        }
        if (p.length == 0) return Kind.NOT_VIDEO;
        if (p[0].equals("watch")) {
            return p.length > 1 && p[1].equals("live")
                    || has(query, "v") ? Kind.VIDEO : Kind.NOT_VIDEO;
        }
        if (p[0].equals("video.php")) return video(has(query, "v"));
        if (p[0].equals("reel")) return video(p.length > 1);
        if (p[0].equals("share")) {
            if (p.length > 2 && (p[1].equals("v") || p[1].equals("r"))) {
                return Kind.VIDEO;
            }
            return p.length > 1 ? Kind.UNKNOWN : Kind.NOT_VIDEO;
        }
        int videos = at(p, "videos");
        if (videos >= 0) return video(videos < p.length - 1);
        if (p[0].equals("photo") || p[0].equals("photo.php")
                || at(p, "photos") >= 0 || p[0].equals("events")
                || p[0].equals("marketplace")
                || p[0].equals("login")) return Kind.NOT_VIDEO;
        if (p[0].equals("story.php") || p[0].equals("permalink.php")) {
            return Kind.UNKNOWN;
        }
        // Um so segmento e um perfil ou pagina.
        return p.length == 1 ? Kind.NOT_VIDEO : Kind.UNKNOWN;
    }

    private static Kind instagram(String[] p) {
        if (at(p, "audio") == 1) return Kind.NOT_VIDEO;
        for (String name : new String[]{"reel", "reels", "tv"}) {
            int index = at(p, name);
            // /reel/ID ou /utilizador/reel/ID.
            if (index == 0 || index == 1) {
                return video(index < p.length - 1);
            }
        }
        boolean post = p.length > 1 && (at(p, "p") >= 0
                || p[0].equals("stories") || p[0].equals("share"));
        return post ? Kind.UNKNOWN : Kind.NOT_VIDEO;
    }

    private static Kind tiktok(String host, String[] p) {
        if (host.startsWith("vm.") || host.startsWith("vt.")) {
            return video(p.length > 0);
        }
        if (p.length > 1 && (p[0].equals("t") || p[0].equals("v"))) {
            return Kind.VIDEO;
        }
        int index = at(p, "video");
        if (index >= 0) return video(index < p.length - 1);
        return p.length > 1 && p[p.length - 1].equals("live")
                ? Kind.UNKNOWN : Kind.NOT_VIDEO;
    }

    private static Kind x(String[] p) {
        if (p.length > 2 && p[0].equals("i")
                && p[1].equals("broadcasts")) return Kind.VIDEO;
        int status = at(p, "status");
        if (status >= 0 && status < p.length - 1) {
            if (at(p, "video") > status) return Kind.VIDEO;
            // Uma publicacao pode ser so texto ou foto.
            return at(p, "photo") > status
                    ? Kind.NOT_VIDEO : Kind.UNKNOWN;
        }
        return p.length > 2 && p[1].equals("spaces")
                ? Kind.UNKNOWN : Kind.NOT_VIDEO;
    }

    private static Kind vimeo(String[] p) {
        for (String part : p) {
            if (part.matches("[0-9]{5,}")) return Kind.VIDEO;
        }
        return p.length == 0 ? Kind.NOT_VIDEO : Kind.UNKNOWN;
    }

    private static Kind twitch(String host, String[] p) {
        if (p.length == 0) return Kind.NOT_VIDEO;
        if (host.startsWith("clips.")) return Kind.VIDEO;
        int index = Math.max(at(p, "videos"), at(p, "clip"));
        if (index >= 0) return video(index < p.length - 1);
        // Um canal so tem video enquanto estiver em direto.
        return p.length == 1 ? Kind.UNKNOWN : Kind.NOT_VIDEO;
    }

    private static Kind soundcloud(String host, String[] p) {
        if (host.startsWith("on.")) return video(p.length > 0);
        if (p.length < 2) return Kind.NOT_VIDEO;
        if (p[0].equals("discover") || p[0].equals("search")
                || p[0].equals("you")) return Kind.NOT_VIDEO;
        return p.length == 2 && !p[1].matches(
                "sets|tracks|albums|likes|reposts|popular-tracks"
                        + "|followers|following|comments")
                || p.length == 3 && p[2].startsWith("s-")
                ? Kind.VIDEO : Kind.UNKNOWN;
    }

    /** Site sem regra propria: so a pagina inicial e certa. */
    private static Kind other(String[] p, String query) {
        return p.length == 0 && query.isEmpty()
                ? Kind.NOT_VIDEO : Kind.UNKNOWN;
    }

    private static boolean is(String host, String domain) {
        return LinkResolver.hostIs(host, domain);
    }

    private static Kind video(boolean yes) {
        return yes ? Kind.VIDEO : Kind.NOT_VIDEO;
    }

    private static int at(String[] parts, String name) {
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].equals(name)) return i;
        }
        return -1;
    }

    private static boolean has(String query, String name) {
        for (String pair : query.split("&")) {
            if (pair.startsWith(name + "=")
                    && pair.length() > name.length() + 1) return true;
        }
        return false;
    }

    /** O erro do yt-dlp quer dizer que a pagina abriu e nao tem
     *  video? Falhas de rede, sessao ou privacidade nao contam. */
    public static boolean saysNoVideo(String error) {
        if (error == null) return false;
        String text = error.toLowerCase(Locale.ROOT);
        int unsupported = text.indexOf("unsupported url");
        if (unsupported >= 0) {
            // Sem sessao, o site manda para a pagina de entrada:
            // o link original pode bem ser de um video.
            return !text.substring(unsupported)
                    .matches("(?s).*(login|signin|checkpoint|consent).*");
        }
        return text.contains("no video could be found in this tweet")
                || text.contains("there is no video in this post");
    }
}
