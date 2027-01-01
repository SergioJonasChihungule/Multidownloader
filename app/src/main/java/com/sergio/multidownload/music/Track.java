package com.sergio.multidownload.music;

import com.sergio.multidownload.utils.PlainText;

import android.net.Uri;
import android.os.Bundle;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;

/** Uma musica: ficheiro do telemovel (id = caminho) ou
 *  resultado da pesquisa online (id = "yt:" + id do video). */
public final class Track {
    public static final String YT = "yt:";
    /** Esquema interno: o endereco real so se obtem ao tocar
     *  (ver {@link StreamCache}), porque caduca. */
    public static final String YT_SCHEME = "mdyt";
    public static final String COVER_SCHEME = "mdcover";
    private static final String ORD = "ord";

    public final String id;
    public final String title;
    public final String artist;
    public final String album;
    public final long durationMs;
    /** Data de entrada no telemovel, em segundos. */
    public final long added;

    public Track(String id, String title, String artist,
                 String album, long durationMs, long added) {
        this.id = id == null ? "" : id;
        this.title = title == null ? "" : PlainText.of(title);
        this.artist = artist == null ? "" : PlainText.of(artist);
        this.album = album == null ? "" : PlainText.of(album);
        this.durationMs = Math.max(0, durationMs);
        this.added = added;
    }

    public static Track online(String videoId, String title,
                               String channel, long seconds) {
        return new Track(YT + videoId, title, channel, "",
                seconds * 1000, 0);
    }

    public boolean isOnline() { return id.startsWith(YT); }

    /** So ids que a app sabe tocar: um comando de fora pela
     *  sessao de multimedia nao abre outros enderecos. */
    public static boolean isValidId(String id) {
        if (id == null) return false;
        return id.matches("yt:[A-Za-z0-9_-]{6,20}")
                || (id.startsWith("/storage/") && !id.contains("/../"));
    }

    public String videoId() {
        return isOnline() ? id.substring(YT.length()) : "";
    }

    public String pageUrl() {
        return "https://www.youtube.com/watch?v=" + videoId();
    }

    /** Pasta do ficheiro, ou "" se for online. */
    public String folder() {
        int slash = isOnline() ? -1 : id.lastIndexOf('/');
        return slash > 0 ? id.substring(0, slash) : "";
    }

    /** Ficheiro ainda no telemovel (online conta sempre). */
    public boolean exists() {
        return isOnline() || new File(id).isFile();
    }

    // ------------------------------------------------ JSON

    public JSONObject toJson() {
        JSONObject json = new JSONObject();
        try {
            json.put("id", id);
            json.put("title", title);
            json.put("artist", artist);
            json.put("album", album);
            json.put("duration", durationMs);
            json.put("added", added);
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
        return json;
    }

    public static Track fromJson(JSONObject json) {
        if (json == null || json.optString("id").isEmpty()) {
            return null;
        }
        return new Track(json.optString("id"),
                json.optString("title"), json.optString("artist"),
                json.optString("album"), json.optLong("duration"),
                json.optLong("added"));
    }

    // ------------------------------------------- MediaItem

    /** ord: lugar na ordem original, para desfazer o aleatorio. */
    public MediaItem toItem(int ord) {
        Bundle extras = new Bundle();
        extras.putInt(ORD, ord);
        extras.putLong("added", added);
        MediaMetadata.Builder meta = new MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist.isEmpty() ? null : artist)
                .setAlbumTitle(album.isEmpty() ? null : album)
                .setDurationMs(durationMs > 0 ? durationMs : null)
                .setArtworkUri(new Uri.Builder().scheme(COVER_SCHEME)
                        .authority("c").appendPath(id)
                        // Outro endereco quando a capa muda: quem a
                        // guardou volta a pedi-la.
                        .fragment(Covers.stamp(id)).build())
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .setExtras(extras);
        return new MediaItem.Builder()
                .setMediaId(id)
                .setUri(uriOf(id))
                .setMediaMetadata(meta.build())
                .build();
    }

    public static Uri uriOf(String id) {
        if (id.startsWith(YT)) {
            return new Uri.Builder().scheme(YT_SCHEME).authority("v")
                    .appendPath(id.substring(YT.length())).build();
        }
        return Uri.fromFile(new File(id));
    }

    public static Track fromItem(MediaItem item) {
        if (item == null) return null;
        MediaMetadata meta = item.mediaMetadata;
        return new Track(item.mediaId, text(meta.title),
                text(meta.artist), text(meta.albumTitle),
                meta.durationMs == null ? 0 : meta.durationMs,
                meta.extras == null ? 0 : meta.extras.getLong("added"));
    }

    public static int ordOf(MediaItem item) {
        Bundle extras = item.mediaMetadata.extras;
        return extras == null ? 0 : extras.getInt(ORD);
    }

    private static String text(CharSequence value) {
        return value == null ? "" : value.toString();
    }

    @Override public boolean equals(Object other) {
        return other instanceof Track && id.equals(((Track) other).id);
    }

    @Override public int hashCode() { return id.hashCode(); }
}
