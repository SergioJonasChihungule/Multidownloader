package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.data.AppSettings;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.utils.FileUtils;

import com.sergio.multidownload.utils.FormatUtils;

import com.sergio.multidownload.R;
import com.sergio.multidownload.ui.MainActivity;

import android.app.DownloadManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.webkit.CookieManager;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Fila de transferências do sistema: o download em si é feito pelo gestor
 * de transferências do Android (aparece na lista de Transferências, com
 * progresso, pausa e cancelar). Este recetor valida o resultado e, se a
 * versão vier corrompida, põe a seguinte na fila automaticamente.
 */
public class DownloadReceiver extends BroadcastReceiver {
    public static final String PREFS = "multidownload";
    private static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36";

    /** Põe a primeira versão na fila de transferências do sistema. */
    public static void enqueue(Context context, List<String> candidates,
                        String title, String pageUrl) {
        SharedPreferences prefs =
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit()
                .putString("queue_candidates", join(candidates))
                .putString("queue_title", title)
                .putString("queue_page", pageUrl)
                .putInt("queue_index", 0)
                .putBoolean("queue_public_tried", false)
                .apply();
        enqueueNext(context);
    }

    public static void enqueueNext(Context context) {
        SharedPreferences prefs =
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        List<String> candidates = split(prefs.getString("queue_candidates", ""));
        int index = prefs.getInt("queue_index", 0);
        String title = prefs.getString("queue_title", "video");
        String pageUrl = prefs.getString("queue_page", null);
        if (index >= candidates.size()) {
            String detail = prefs.getString("queue_last_error", "");
            notify(context, context.getString(
                    R.string.notification_not_saved),
                    context.getString(
                            R.string.notification_all_failed, detail));
            return;
        }
        String url = candidates.get(index);
        String extension = FileUtils.videoExtension(url, null);
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT)
                .format(new Date());
        String fileName = FileUtils.sanitizeVideoName(title, 70) + "-" + stamp + "." + extension;

        DownloadManager.Request request =
                new DownloadManager.Request(Uri.parse(url));
        request.setTitle(title);
        request.setDescription("MultiDownloader");
        request.setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        request.setAllowedOverMetered(true);
        if (new AppSettings(context).wifiOnly()) {
            request.setAllowedNetworkTypes(
                    DownloadManager.Request.NETWORK_WIFI);
        }
        request.setAllowedOverRoaming(true);
        // Temporario em MultiDownloader/.private/temp (fora dos
        // dados internos); o destino final continua
        // MultiDownloader/video. Se o gestor recusar o caminho,
        // cai para a pasta publica temporaria antiga.
        boolean privateDest = false;
        boolean forcePublic = prefs.getBoolean(
                "queue_public_tried", false);
        try {
            if (forcePublic) throw new Exception("publico");
            File tmpDir = StoragePaths.ensurePrivateSubdir(
                    StoragePaths.tempDir());
            request.setDestinationUri(Uri.fromFile(
                    new File(tmpDir, fileName)));
            privateDest = true;
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        if (!privateDest) {
            request.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_MOVIES,
                    ".multidownload-tmp/" + fileName);
        }
        request.addRequestHeader("User-Agent", USER_AGENT);
        if (pageUrl != null) request.addRequestHeader("Referer", pageUrl);
        try {
            String cookie = url.startsWith("https://")
                    ? CookieManager.getInstance().getCookie(url) : null;
            if (cookie != null && !cookie.isEmpty()) {
                request.addRequestHeader("Cookie", cookie);
            }
        } catch (Exception ignored) {
            // segue sem cookies
            Quiet.note(ignored);
        }
        DownloadManager manager = (DownloadManager)
                context.getSystemService(Context.DOWNLOAD_SERVICE);
        long id;
        try {
            id = manager.enqueue(request);
        } catch (Exception privateRefused) {
            if (!privateDest) throw privateRefused;
            // Gestor recusou .private/temp: destino publico
            // temporario antigo, funcionamento intacto.
            request.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_MOVIES,
                    ".multidownload-tmp/" + fileName);
            id = manager.enqueue(request);
        }
        prefs.edit()
                .putLong("queue_download_id", id)
                .putString("queue_file_name", fileName)
                .putBoolean("queue_private_dest", privateDest)
                .apply();
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(intent.getAction())) {
            return;
        }
        SharedPreferences prefs =
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        long expectedId = prefs.getLong("queue_download_id", -1);
        long finishedId = intent.getLongExtra(
                DownloadManager.EXTRA_DOWNLOAD_ID, -2);
        if (finishedId != expectedId) return;

        DownloadManager manager = (DownloadManager)
                context.getSystemService(Context.DOWNLOAD_SERVICE);
        boolean valid = false;
        String localUri = null;
        long totalBytes = -1;
        long downloadedBytes = -1;
        int status = -1;
        int reason = -1;
        try (Cursor cursor = manager.query(
                new DownloadManager.Query().setFilterById(finishedId))) {
            if (cursor != null && cursor.moveToFirst()) {
                status = cursor.getInt(cursor.getColumnIndexOrThrow(
                        DownloadManager.COLUMN_STATUS));
                reason = cursor.getInt(cursor.getColumnIndexOrThrow(
                        DownloadManager.COLUMN_REASON));
                totalBytes = cursor.getLong(cursor.getColumnIndexOrThrow(
                        DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
                downloadedBytes = cursor.getLong(
                        cursor.getColumnIndexOrThrow(
                        DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
                localUri = cursor.getString(cursor.getColumnIndexOrThrow(
                        DownloadManager.COLUMN_LOCAL_URI));
                // Tamanho real descarregado (o total pode vir -1 ou
                // mentir) e duracao reproduzivel: sem isto um ficheiro
                // corrompido era anunciado como guardado.
                long realBytes = downloadedBytes > 0
                        ? downloadedBytes : totalBytes;
                valid = status == DownloadManager.STATUS_SUCCESSFUL
                        && realBytes >= 50_000
                        && hasPlayableDuration(context, localUri);
            }
        } catch (Exception ignored) {
            valid = false;
        }

        String fileName = prefs.getString("queue_file_name", "video.mp4");
        if (valid) {
            // Destino final na raiz: MultiDownloader/vídeo. O gestor
            // de transferencias nao escreve la; move-se agora.
            String savedName = fileName;
            try {
                File tmp = new File(Uri.parse(localUri).getPath());
                File dest = StoragePaths.copyToRoot(context, tmp,
                        StoragePaths.videoDir(), fileName,
                        "video/mp4");
                savedName = dest.getName();
                tmp.delete();
                StoragePaths.scanAsync(context, tmp, null);
            } catch (Exception e) {
                // Temporario nao fica para tras em .private/temp.
                try {
                    if (localUri != null) {
                        new File(Uri.parse(localUri).getPath())
                                .delete();
                    }
                } catch (Exception ignored) {
                    Quiet.note(ignored);
                }
                manager.remove(finishedId);
                notify(context, context.getString(
                    R.string.notification_not_saved),
                        context.getString(
                                R.string.notification_needs_access));
                prefs.edit().remove("queue_candidates").apply();
                return;
            }
            // Entrada do gestor fora: a notificacao de
            // progresso/concluido do sistema nao fica presa.
            manager.remove(finishedId);
            addHistory(context, savedName + " ("
                    + FormatUtils.formatSize(downloadedBytes > 0
                            ? downloadedBytes : totalBytes) + ")");
            notify(context, context.getString(
                    R.string.notification_video_saved),
                    context.getString(R.string.notification_file_in,
                            savedName, StoragePaths.VIDEO_LABEL));
            prefs.edit().remove("queue_candidates").apply();
        } else {
            // O gestor pode aceitar o pedido e recusar depois o
            // destino .private/temp (falha assincrona, sem
            // excepcao no enqueue): repetir a MESMA versao uma
            // vez no destino publico antes de desistir dela.
            if (prefs.getBoolean("queue_private_dest", false)
                    && !prefs.getBoolean("queue_public_tried", false)) {
                manager.remove(finishedId);
                if (localUri != null) {
                    try {
                        new File(Uri.parse(localUri).getPath())
                                .delete();
                    } catch (Exception ignored) {
                        Quiet.note(ignored);
                    }
                }
                prefs.edit()
                        .putBoolean("queue_public_tried", true)
                        .apply();
                enqueueNext(context);
                return;
            }
            // Remove a transferência falhada/corrompida e tenta a próxima versão.
            manager.remove(finishedId);
            if (localUri != null) {
                try {
                    File file = new File(Uri.parse(localUri).getPath());
                    if (file.exists()) file.delete();
                } catch (Exception ignored) {
                    // o gestor já removeu
                    Quiet.note(ignored);
                }
            }
            int next = prefs.getInt("queue_index", 0) + 1;
            prefs.edit().putInt("queue_index", next)
                    .putBoolean("queue_public_tried", false)
                    .putString("queue_last_error",
                            "estado=" + status + " motivo=" + reason
                                    + " bytes=" + totalBytes
                                    + " uri=" + localUri)
                    .apply();
            enqueueNext(context);
        }
    }

    private boolean hasPlayableDuration(Context context, String localUri) {
        if (localUri == null) return false;
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, Uri.parse(localUri));
            String duration = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION);
            return duration != null && Long.parseLong(duration) > 0;
        } catch (Exception e) {
            return false;
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
                // nada a fazer
                Quiet.note(ignored);
            }
        }
    }

    private static void notify(Context context, String title, String text) {
        NotificationManager manager = (NotificationManager)
                context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(new NotificationChannel(
                    "downloads", context.getString(
                            R.string.notification_video_channel),
                    NotificationManager.IMPORTANCE_DEFAULT));
        }
        Intent openApp = new Intent(context, MainActivity.class);
        openApp.putExtra("open_recents", true);
        openApp.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pending = PendingIntent.getActivity(context, 3, openApp,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT
                >= Build.VERSION_CODES.O
                ? new Notification.Builder(context, "downloads")
                : new Notification.Builder(context);
        builder.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(pending)
                .setOngoing(false)
                .setProgress(0, 0, false)
                .setAutoCancel(true);
        manager.notify(43, builder.build());
    }

    private static void addHistory(Context context, String fileName) {
        SharedPreferences prefs =
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Set<String> history = new LinkedHashSet<>(
                prefs.getStringSet("history", new LinkedHashSet<>()));
        List<String> list = new ArrayList<>();
        list.add(fileName);
        for (String item : history) {
            if (!item.equals(fileName) && list.size() < 8) list.add(item);
        }
        prefs.edit().putStringSet("history",
                new LinkedHashSet<>(list)).apply();
    }

    private static String join(List<String> items) {
        StringBuilder builder = new StringBuilder();
        for (String item : items) {
            if (builder.length() > 0) builder.append('\n');
            builder.append(item);
        }
        return builder.toString();
    }

    private static List<String> split(String text) {
        List<String> items = new ArrayList<>();
        if (text == null || text.isEmpty()) return items;
        for (String line : text.split("\n")) {
            if (!line.trim().isEmpty()) items.add(line.trim());
        }
        return items;
    }


}
