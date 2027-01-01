package com.sergio.multidownload.video;

import com.sergio.multidownload.utils.PlainText;

import android.net.Uri;

import java.io.File;

/** Um video do telemovel. */
public final class Video {
    public final String path;
    public final String title;
    public final long durationMs;
    public final long size;
    /** Data de entrada no telemovel, em segundos. */
    public final long added;
    public final int width;
    public final int height;
    /** Id no indice do Android, ou -1 se ele ainda nao o viu. */
    public final long mediaId;

    public Video(String path, String title, long durationMs, long size,
                 long added, int width, int height, long mediaId) {
        this.path = path;
        this.title = PlainText.of(title);
        this.durationMs = Math.max(0, durationMs);
        this.size = size;
        this.added = added;
        this.width = width;
        this.height = height;
        this.mediaId = mediaId;
    }

    /** Mandado por outra app e so legivel atraves dela: path e um
     *  endereco content:, sem ficheiro nem pasta. */
    public boolean isOutside() { return path.startsWith("content:"); }

    public Uri uri() {
        return isOutside() ? Uri.parse(path)
                : Uri.fromFile(new File(path));
    }

    public boolean exists() {
        return isOutside() || new File(path).isFile();
    }

    public String folder() {
        int slash = path.lastIndexOf('/');
        return slash > 0 ? path.substring(0, slash) : "";
    }

    /** Resolucao pelo lado menor («1080p»), ou "". */
    public String quality() {
        int side = Math.min(width, height);
        return side > 0 ? side + "p" : "";
    }

    boolean sameAs(Video other) {
        return path.equals(other.path) && size == other.size
                && durationMs == other.durationMs
                && added == other.added
                && mediaId == other.mediaId;
    }
}
