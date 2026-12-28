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
    private static final long SAVE_EVERY_MS = 1000;

    private final Activity activity;
    private final java.util.Set<String> requested =
            new java.util.HashSet<>();
    private final java.util.concurrent.ThreadPoolExecutor worker =
            new java.util.concurrent.ThreadPoolExecutor(1, 1, 5,
                    java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.LinkedBlockingQueue<>());
    // So a thread do worker mexe nestes.
    private final java.util.Map<Long, long[]> found =
            new java.util.HashMap<>();
    private long savedAt;

    public RecentsProbe(Activity activity) {
        this.activity = activity;
        worker.allowCoreThreadTimeOut(true);
    }

    /** Le do ficheiro o tamanho e a duracao que faltam no registo,
     *  uma vez por sessao e fora da thread do ecra: abrir dezenas
     *  de ficheiros ao mostrar os Recentes bloqueava a app. O
     *  cartao atualiza-se quando o resultado entra no registo. */
    public void request(org.json.JSONObject item) {
        long id = item.optLong("id");
        if (!requested.add(id + item.optString("uri", ""))) return;
        boolean needsSize = item.optLong("size_bytes", 0) <= 0;
        boolean needsDuration = item.optLong("duration", 0) <= 0;
        worker.execute(() -> {
            android.net.Uri uri = uri(item);
            if (uri != null) {
                found.put(id, new long[]{
                        needsSize ? size(uri) : 0,
                        needsDuration ? duration(uri) : 0});
            }
            // Aos poucos, e nao uma escrita do registo por item.
            long now = android.os.SystemClock.elapsedRealtime();
            if (!worker.getQueue().isEmpty()
                    && now - savedAt < SAVE_EVERY_MS) return;
            savedAt = now;
            DownloadStore.setFileInfo(activity, found);
            found.clear();
        });
    }

    private long duration(android.net.Uri uri) {
        android.media.MediaMetadataRetriever retriever =
                new android.media.MediaMetadataRetriever();
        try {
            retriever.setDataSource(activity, uri);
            String ms = retriever.extractMetadata(
                    android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
            return ms == null ? 0 : Long.parseLong(ms) / 1000;
        } catch (Exception e) {
            return 0;
        } finally {
            try { retriever.release(); } catch (Exception ignored) { }
        }
    }

    /** 0 se nao encontrado. */
    private long size(android.net.Uri uri) {
        try (android.database.Cursor cursor = activity.getContentResolver()
                .query(uri, new String[]{
                        android.provider.OpenableColumns.SIZE},
                        null, null, null)) {
            if (cursor != null && cursor.moveToFirst()
                    && cursor.getLong(0) > 0) {
                return cursor.getLong(0);
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        try (android.content.res.AssetFileDescriptor descriptor =
                activity.getContentResolver()
                        .openAssetFileDescriptor(uri, "r")) {
            if (descriptor != null) {
                return Math.max(0, descriptor.getLength());
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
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
