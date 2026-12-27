package com.sergio.multidownload.ui.recents;

import com.sergio.multidownload.utils.Quiet;
import android.app.Activity;
import android.provider.MediaStore;

import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.ui.status.StatusFileProvider;

/** Sondas de itens antigos (duracao/tamanho reais, URI e
 *  MIME). Extraido de RecentsController sem mudar
 *  comportamento. */
public final class RecentsProbe {
    private final Activity activity;
    private final java.util.Set<Long> probedDurationIds =
            new java.util.HashSet<>();
    private final java.util.Set<Long> probedSizeIds =
            new java.util.HashSet<>();

    public RecentsProbe(Activity activity) {
        this.activity = activity;
    }

    /** true na primeira vez (sondar uma vez por sessao). */
    public boolean markDurationProbed(long id) {
        return probedDurationIds.add(id);
    }

    public boolean markSizeProbed(long id) {
        return probedSizeIds.add(id);
    }

    public long duration(org.json.JSONObject item) {
        android.net.Uri uri = uri(item);
        if (uri == null) return 0;
        android.media.MediaMetadataRetriever retriever =
                new android.media.MediaMetadataRetriever();
        try {
            retriever.setDataSource(activity, uri);
            String ms = retriever.extractMetadata(
                    android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
            long seconds = ms == null ? 0 : Long.parseLong(ms) / 1000;
            if (seconds > 0) {
                DownloadStore.setDuration(activity, item.optLong("id"), seconds);
            }
            return seconds;
        } catch (Exception e) {
            return 0;
        } finally {
            try { retriever.release(); } catch (Exception ignored) { }
        }
    }

    /** Tamanho real do ficheiro guardado (itens antigos sem
     *  size_bytes). Persiste o resultado; 0 se nao encontrado. */
    public long size(org.json.JSONObject item) {
        android.net.Uri uri = uri(item);
        if (uri == null) return 0;
        long bytes = 0;
        try (android.database.Cursor cursor = activity.getContentResolver()
                .query(uri, new String[]{
                        android.provider.OpenableColumns.SIZE},
                        null, null, null)) {
            if (cursor != null && cursor.moveToFirst()
                    && !cursor.isNull(0)) {
                bytes = cursor.getLong(0);
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        if (bytes <= 0) {
            try (android.content.res.AssetFileDescriptor descriptor =
                    activity.getContentResolver()
                            .openAssetFileDescriptor(uri, "r")) {
                if (descriptor != null) bytes = descriptor.getLength();
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
        }
        if (bytes > 0) {
            DownloadStore.setSizeBytes(activity,
                    item.optLong("id"), bytes);
            return bytes;
        }
        return 0;
    }

    public android.net.Uri uri(org.json.JSONObject item) {
        String uri = item.optString("uri", "");
        if (!uri.isEmpty()) {
            android.net.Uri parsed = android.net.Uri.parse(uri);
            // Ficheiro na raiz MultiDownloader: servir pelo provider
            // (file:// cru e recusado por outras apps).
            if ("file".equals(parsed.getScheme())
                    && parsed.getPath() != null) {
                return StatusFileProvider.uriFor(
                        new java.io.File(parsed.getPath()));
            }
            return parsed;
        }
        // Registos antigos sem URI: procurar pelo nome do ficheiro.
        String name = item.optString("title", "");
        String ln = name.toLowerCase(java.util.Locale.ROOT);
        boolean audio = ln.endsWith(".mp3") || ln.endsWith(".m4a");
        android.net.Uri collection = audio
                ? MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        try (android.database.Cursor cursor = activity.getContentResolver().query(
                collection, new String[]{MediaStore.MediaColumns._ID},
                MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                new String[]{name}, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                return android.content.ContentUris.withAppendedId(
                        collection, cursor.getLong(0));
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        return null;
    }

    public String mime(org.json.JSONObject item) {
        String name = item.optString("title", "")
                .toLowerCase(java.util.Locale.ROOT);
        return name.endsWith(".m4a") ? "audio/mp4"
                : name.endsWith(".mp3") ? "audio/mpeg" : "video/mp4";
    }
}
