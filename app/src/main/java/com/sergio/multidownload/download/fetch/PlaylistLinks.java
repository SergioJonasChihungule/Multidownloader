package com.sergio.multidownload.download.fetch;

import java.net.URI;

/** Playlists do YouTube e do YouTube Music, so pelo endereco. */
public final class PlaylistLinks {
    private PlaylistLinks() { }

    /** Pagina da playlist de que o link faz parte, ou null. */
    public static String playlistOf(String url) {
        if (url == null) return null;
        String host = LinkResolver.hostOf(url);
        if (!LinkResolver.hostIs(host, "youtube.com")
                && !LinkResolver.hostIs(host, "youtu.be")) return null;
        try {
            String query = new URI(url).getRawQuery();
            if (query == null) return null;
            for (String pair : query.split("&")) {
                if (!pair.startsWith("list=")) continue;
                String id = pair.substring(5);
                return isPlaylist(id)
                        ? "https://www.youtube.com/playlist?list=" + id
                        : null;
            }
        } catch (Exception ignored) {
            // Endereco invalido: nao e playlist.
        }
        return null;
    }

    private static boolean isPlaylist(String id) {
        if (!id.matches("[A-Za-z0-9_-]{2,}")) return false;
        // RD... sao as misturas que o YouTube inventa a partir de um
        // video, sem fim. As RDCLAK sao playlists do YouTube Music.
        return !id.startsWith("RD") || id.startsWith("RDCLAK");
    }
}
