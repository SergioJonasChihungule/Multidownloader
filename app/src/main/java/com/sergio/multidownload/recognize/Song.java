package com.sergio.multidownload.recognize;

import org.json.JSONArray;
import org.json.JSONObject;

/** Musica reconhecida. */
public final class Song {
    // Acima disto a resposta e muitas vezes outra musica (ou a mesma
    // tocada mais depressa): vale a pena ouvir mais um pouco.
    private static final double MAX_SKEW = 0.01;

    public final String title;
    public final String artist;
    /** Vazio quando o servico nao o indica. */
    public final String album;
    /** Endereco da capa; vazio quando nao ha. */
    public final String cover;
    /** A correspondencia bate certo no tempo e no tom. */
    final boolean sure;

    private Song(String title, String artist, String album, String cover,
                 boolean sure) {
        this.title = title;
        this.artist = artist;
        this.album = album;
        this.cover = cover;
        this.sure = sure;
    }

    /** null se a resposta nao traz nenhuma musica. */
    static Song from(JSONObject answer) {
        JSONArray matches = answer.optJSONArray("matches");
        JSONObject track = answer.optJSONObject("track");
        if (matches == null || matches.length() == 0 || track == null) {
            return null;
        }
        String title = track.optString("title").trim();
        if (title.isEmpty()) return null;
        JSONObject match = matches.optJSONObject(0);
        boolean sure = match == null
                || Math.abs(match.optDouble("timeskew", 0)) <= MAX_SKEW
                && Math.abs(match.optDouble("frequencyskew", 0))
                        <= MAX_SKEW;
        JSONObject images = track.optJSONObject("images");
        return new Song(title, track.optString("subtitle").trim(),
                album(track),
                images == null ? "" : images.optString("coverart"), sure);
    }

    private static String album(JSONObject track) {
        JSONArray sections = track.optJSONArray("sections");
        for (int i = 0; sections != null && i < sections.length(); i++) {
            JSONObject section = sections.optJSONObject(i);
            JSONArray details = section == null ? null
                    : section.optJSONArray("metadata");
            for (int j = 0; details != null && j < details.length(); j++) {
                JSONObject detail = details.optJSONObject(j);
                if (detail != null
                        && "Album".equals(detail.optString("title"))) {
                    return detail.optString("text").trim();
                }
            }
        }
        return "";
    }

    /** Para procurar a musica na app. */
    public String query() { return (artist + " " + title).trim(); }
}
