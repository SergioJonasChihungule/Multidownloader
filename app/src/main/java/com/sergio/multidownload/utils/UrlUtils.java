package com.sergio.multidownload.utils;

import com.sergio.multidownload.download.fetch.LinkResolver;
import android.net.Uri;

/** URL: chave canonica, dominio de cookies, YouTube. Extraido de YtDlpService sem mudar comportamento. */
public final class UrlUtils {
    private UrlUtils() {}

    // Chave canonica: mesmo video com parametros diferentes
    // (t=, feature=, m./www.) reutiliza preload/cache.
    public static String canonicalSizesKey(String url) {
        if (url == null) return null;
        try {
            android.net.Uri u = android.net.Uri.parse(url);
            String host = u.getHost() == null ? "" : u.getHost();
            String id = youtubeVideoId(url);
            if (id != null && !id.isEmpty()) {
                return "yt:" + id;
            }
            String fb = facebookVideoId(url);
            if (fb != null && !fb.isEmpty()) {
                return "fb:" + fb;
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        return url;
    }

    public static String youtubeVideoId(String url) {
        if (url == null) return null;
        try {
            android.net.Uri u = android.net.Uri.parse(url);
            String host = u.getHost() == null ? "" : u.getHost();
            String id = null;
            if (host.contains("youtu.be")) {
                id = u.getLastPathSegment();
            } else if (host.contains("youtube")) {
                id = u.getQueryParameter("v");
                if (id == null && u.getPath() != null) {
                    String[] parts = u.getPath().split("/");
                    for (int i = 0; i + 1 < parts.length; i++) {
                        if (parts[i].equals("shorts")
                                || parts[i].equals("live")
                                || parts[i].equals("embed")) {
                            id = parts[i + 1];
                        }
                    }
                }
            }
            return id == null || id.isEmpty() ? null : id;
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Id do video do Facebook, ou null. O mesmo video
     *  chega com URLs diferentes (m./www./web./mbasic da
     *  rotacao de hosts, watch/?v=, /videos/, /reel/,
     *  parametros de partilha): com a chave = URL cru, o
     *  snapshot do dialogo (LiveStreamCache/info) ficava
     *  guardado numa chave e o download procurava noutra
     *  -- via directa nem arrancava e o cliplive ficava
     *  em «A preparar» na re-extraccao. */
    public static String facebookVideoId(String url) {
        if (url == null) return null;
        try {
            android.net.Uri u = android.net.Uri.parse(url);
            String host = u.getHost() == null ? "" : u.getHost();
            if (LinkResolver.hostIs(host, "fb.watch")) {
                String code = u.getLastPathSegment();
                return code == null || code.isEmpty()
                        ? null : "watch-" + code;
            }
            if (!LinkResolver.hostIs(host, "facebook.com")
                    && !LinkResolver.hostIs(host, "fb.com")) {
                return null;
            }
            for (String param : new String[]{"v", "video_id",
                    "story_fbid", "fbid"}) {
                String value = u.getQueryParameter(param);
                if (value != null && value.matches("[0-9]{5,}")) {
                    return value;
                }
            }
            String path = u.getPath() == null ? "" : u.getPath();
            String[] parts = path.split("/");
            for (int i = 0; i + 1 < parts.length; i++) {
                if ((parts[i].equals("videos")
                        || parts[i].equals("watch")
                        || parts[i].equals("reel")
                        || parts[i].equals("reels"))
                        && parts[i + 1].matches("[0-9]{5,}")) {
                    return parts[i + 1];
                }
            }
            return null;
        } catch (Exception ignored) {
            return null;
        }
    }

    public static String cookieDomain(String url) {
        String host = LinkResolver.hostOf(url);
        if (host == null) return null;
        if (LinkResolver.hostIs(host, "youtube.com")) {
            return "youtube.com";
        }
        return host.startsWith("www.") ? host.substring(4) : host;
    }

    public static boolean isYouTubeUrl(String url) {
        if (url == null) return false;
        String host = LinkResolver.hostOf(url);
        return LinkResolver.hostIs(host, "youtube.com")
                || LinkResolver.hostIs(host, "youtu.be")
                || LinkResolver.hostIs(host, "youtube-nocookie.com");
    }
}
