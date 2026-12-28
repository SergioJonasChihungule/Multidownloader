package com.sergio.multidownload.ui.recents;

import android.app.Activity;
import android.net.Uri;
import android.os.Handler;

import java.io.File;

/** Ficheiro guardado ja eliminado do armazenamento: file://
 *  imediato; content:// sonda em fundo (max. 1x/10s por item)
 *  e refresca quando muda. Extraido de RecentsController sem
 *  mudar comportamento. */
public final class RecentsMissingTracker {

    public interface Host {
        Handler uiHandler();
        void invalidateAndRefresh();
    }

    private final Activity activity;
    private final Host host;
    private final java.util.Set<Long> missingIds =
            java.util.Collections.synchronizedSet(
                    new java.util.HashSet<>());
    private final java.util.Map<Long, Long> missingCheckedAt =
            new java.util.HashMap<>();

    private final java.util.concurrent.ThreadPoolExecutor worker =
            new java.util.concurrent.ThreadPoolExecutor(1, 1, 5,
                    java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.LinkedBlockingQueue<>());
    private final Runnable refresh;

    public RecentsMissingTracker(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
        refresh = host::invalidateAndRefresh;
        worker.allowCoreThreadTimeOut(true);
    }

    public void forget(long id) { missingIds.remove(id); }

    public String signature() { return missingIds.toString(); }

    /**
     * Ficheiro guardado ja nao existe no armazenamento? So para
     * Guardado. file:// e imediato; content:// sonda em fundo
     * (max. 1x/10s por item) e refresca quando muda.
     */
    public boolean isMissing(org.json.JSONObject item) {
        if (!item.optString("status", "").startsWith("Guardado")) {
            return false;
        }
        long id = item.optLong("id");
        String rawUri = item.optString("uri", "");
        if (rawUri.startsWith("file:")) {
            String path = Uri.parse(rawUri).getPath();
            boolean missing = path == null
                    || !new File(path).isFile();
            if (missing) missingIds.add(id);
            else missingIds.remove(id);
            return missing;
        }
        if (rawUri.isEmpty()) return missingIds.contains(id);
        long now = System.currentTimeMillis();
        Long checked = missingCheckedAt.get(id);
        if (checked == null || now - checked > 10_000) {
            missingCheckedAt.put(id, now);
            Uri uri = Uri.parse(rawUri);
            worker.execute(() -> {
                boolean exists = contentExists(uri);
                boolean changed = exists
                        ? missingIds.remove(id)
                        : missingIds.add(id);
                if (changed) {
                    // Varios eliminados de uma vez: um so refresh.
                    host.uiHandler().removeCallbacks(refresh);
                    host.uiHandler().post(refresh);
                }
            });
        }
        return missingIds.contains(id);
    }

    public boolean contentExists(Uri uri) {
        try (android.database.Cursor cursor = activity
                .getContentResolver().query(uri,
                        new String[]{android.provider
                                .OpenableColumns.SIZE},
                        null, null, null)) {
            return cursor != null && cursor.moveToFirst();
        } catch (Exception e) {
            return false;
        }
    }
}
