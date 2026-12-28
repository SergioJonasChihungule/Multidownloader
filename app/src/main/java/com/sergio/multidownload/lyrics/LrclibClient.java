package com.sergio.multidownload.lyrics;

import com.sergio.multidownload.utils.Quiet;
import java.io.File;

/** Letra sincronizada do LRCLIB (segunda fonte). Extraido
 *  de LyricsManager sem mudar comportamento. */
public final class LrclibClient {

    private LrclibClient() { }

    // Letra sincronizada do LRCLIB (lrclib.net): segunda fonte quando
    // o YouTube recusa as legendas com 429 ou nao tem letra. Escreve
    // lyrics-lrclib.lrc na pasta temporaria; o saveLyrics trata do
    // resto. So aceita syncedLyrics e, havendo duracao conhecida, um
    // resultado com duracao proxima (senao era a letra de outra
    // versao/musica). Corre em paralelo, nunca bloqueia o download.
    public static void fetchLrclib(File dir, String title, String artist,
                             String track, long duration) {
        try {
            java.util.List<String> queries =
                    new java.util.ArrayList<>();
            if (track != null && !track.trim().isEmpty()) {
                queries.add(((artist == null ? "" : artist.trim())
                        + " " + track.trim()).trim());
            }
            String cleaned = cleanSongTitle(title);
            if (!cleaned.isEmpty() && !queries.contains(cleaned)) {
                queries.add(cleaned);
            }
            for (String query : queries) {
                String best = searchLrclib(query, duration);
                if (best != null && !best.trim().isEmpty()) {
                    File tmp = new File(dir, "lyrics-lrclib.tmp");
                    java.nio.file.Files.write(tmp.toPath(), best.getBytes(
                            java.nio.charset.StandardCharsets.UTF_8));
                    File dest = new File(dir, "lyrics-lrclib.lrc");
                    if (dest.exists()) dest.delete();
                    if (!tmp.renameTo(dest)) {
                        java.nio.file.Files.copy(tmp.toPath(),
                                dest.toPath());
                        tmp.delete();
                    }
                    return;
                }
            }
        } catch (Exception ignored) {
            // Sem letra do LRCLIB: o MP3 fica na mesma.
            Quiet.note(ignored);
        }
    }

    public static String searchLrclib(String query, long duration)
            throws Exception {
        String url = "https://lrclib.net/api/search?q="
                + java.net.URLEncoder.encode(query, "UTF-8");
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                new java.net.URL(url).openConnection();
        conn.setConnectTimeout(2500);
        conn.setReadTimeout(2500);
        conn.setRequestProperty("User-Agent",
                "MultiDownloader/2.93.12 (Android)");
        if (conn.getResponseCode() != 200) return null;
        StringBuilder body = new StringBuilder();
        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(conn.getInputStream(),
                        java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) body.append(line);
        }
        org.json.JSONArray results =
                new org.json.JSONArray(body.toString());
        String best = null;
        double bestDiff = Double.MAX_VALUE;
        for (int i = 0; i < results.length(); i++) {
            org.json.JSONObject item = results.optJSONObject(i);
            if (item == null) continue;
            String synced = item.optString("syncedLyrics", "");
            if (synced.trim().isEmpty()
                    || "null".equals(synced)) continue;
            // Duracao ausente no resultado nao e correspondencia:
            // optDouble(...,0) fazia diff=duration e podia ganhar.
            if (duration > 0 && !item.has("duration")) continue;
            double diff = duration > 0
                    ? Math.abs(item.optDouble("duration", 0) - duration)
                    : i; // sem duracao: vale a ordem da pesquisa
            if (diff < bestDiff) {
                bestDiff = diff;
                best = synced;
            }
        }
        // Duracao muito diferente = outra versao; nao guardar letra
        // errada a anunciar sucesso.
        if (duration > 0 && bestDiff > 20) return null;
        return best;
    }

    // "Artista - Musica (Official Video) [HD]" -> "Artista - Musica":
    // o ruido do titulo do YouTube estraga a pesquisa de letras.
    public static String cleanSongTitle(String title) {
        if (title == null) return "";
        String cleaned = title
                .replaceAll("\\([^)]*\\)", " ")
                .replaceAll("\\[[^]]*\\]", " ")
                .replaceAll("(?i)official\\s*(music\\s*)?"
                        + "(video|audio|lyric.*)?", " ")
                .replaceAll("(?i)\\b(hd|4k|lyrics?|audio|video|"
                        + "visualizer|remaster(ed)?)\\b", " ")
                .replaceAll("\\s+", " ").trim()
                .replaceAll("[\\s\\-|]+$", "").trim();
        return cleaned.isEmpty() ? title.trim() : cleaned;
    }
}
