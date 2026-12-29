package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.utils.Lang;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.engine.DownloadNotifications;

import com.sergio.multidownload.download.engine.YtDlpService;

import com.sergio.multidownload.R;
import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.services.CookieHelper;
import com.sergio.multidownload.ui.MainActivity;
import com.sergio.multidownload.utils.FileUtils;
import com.sergio.multidownload.utils.ProgressUtils;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import java.io.File;

/** Pausa persistente: snapshot, restauro e notificacoes. Extraido de YtDlpService sem mudar comportamento. */
public final class PausedJobs {
    private final YtDlpService s;

    public PausedJobs(YtDlpService s) {
        this.s = s;
    }

    /** Grava tudo o que o Retomar precisa depois de um
     *  reinicio: estado/percentagem/bytes, URL/tipo/qualidade/
     *  mp3, formatSelector, pasta persistente com parciais e
     *  info.json. Cookies NAO se persistem: no retomar leem-se
     *  outra vez do CookieManager da sessao. */
    public void persistPaused(DownloadJob job) {
        try {
            org.json.JSONObject record =
                    DownloadStore.item(s, job.downloadId);
            org.json.JSONObject fields = new org.json.JSONObject();
            int pct = ProgressUtils.percent(job);
            if (pct >= 0 && job.downloadedBytes > 0) {
                job.lastPercent = pct;
            }
            fields.put("paused_snapshot", true);
            fields.put("status", ProgressUtils.pausedText(job));
            fields.put("progress", job.lastPercent);
            fields.put("url", job.url == null ? "" : job.url);
            fields.put("audio", job.audioOnly);
            fields.put("mp3", job.mp3);
            fields.put("height", job.maxHeight);
            fields.put("clip_start", job.clipStartMs);
            fields.put("clip_end", job.clipEndMs);
            fields.put("paused_dir", job.dir == null ? ""
                    : job.dir.getAbsolutePath());
            File info = job.infoFile != null ? job.infoFile
                    : (job.dir == null ? null
                            : new File(job.dir, "info.json"));
            fields.put("paused_info", info == null ? ""
                    : info.getAbsolutePath());
            fields.put("paused_info_at", job.infoAt > 0
                    ? job.infoAt
                    : (info != null && info.isFile()
                            ? info.lastModified() : 0));
            fields.put("paused_selector",
                    job.formatSelector == null ? ""
                            : job.formatSelector);
            fields.put("paused_known_size", job.knownSize);
            fields.put("paused_total_bytes", job.totalBytes);
            fields.put("paused_downloaded_bytes",
                    job.downloadedBytes);
            fields.put("paused_percent", job.lastPercent);
            String title = YtDlpService.titles.get(job.downloadId);
            if (title == null || title.isEmpty()) {
                title = job.knownTitle;
            }
            if (title == null || title.isEmpty()) {
                title = record == null ? ""
                        : record.optString("title", "");
            }
            fields.put("paused_title", title == null ? "" : title);
            long duration = job.knownDuration > 0
                    ? job.knownDuration : job.metadataDuration;
            if (duration <= 0 && record != null) {
                duration = record.optLong("duration", 0);
            }
            fields.put("paused_duration", duration);
            fields.put("paused_detail", record == null ? ""
                    : record.optString("detail", ""));
            fields.put("paused_seq", job.seq);
            fields.put("paused_at", System.currentTimeMillis());
            fields.put("paused_track_base", job.trackBaseBytes);
            fields.put("paused_track_total", job.trackTotalBytes);
            fields.put("paused_track_name",
                    job.trackName == null ? "" : job.trackName);
            fields.put("paused_waiting_network", job.waitingNetwork);
            DownloadStore.savePausedSnapshot(s, job.downloadId,
                    fields);
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    /** Reconstroi o DownloadJob de um registo Pausado (boot, abertura
     *  da app ou Retomar sem servico vivo). Sem thread: fica
     *  dormantPaused ate ao Retomar. Null se o registo nao for
     *  um pausado retomavel. */
    public DownloadJob restorePausedJob(org.json.JSONObject record) {
        if (record == null) return null;
        long downloadId = record.optLong("id", -1);
        String url = record.optString("url", "");
        if (downloadId < 0 || url.isEmpty()
                || !record.optString("status", "")
                        .startsWith("Pausado")) {
            return null;
        }
        DownloadJob existing = YtDlpService.jobsById.get(downloadId);
        if (existing != null) return existing;
        DownloadJob job = new DownloadJob();
        job.url = url;
        job.downloadId = downloadId;
        job.audioOnly = record.has("audio")
                ? record.optBoolean("audio")
                : record.optString("detail", "")
                        .startsWith("\u00c1udio");
        job.mp3 = job.audioOnly && record.optBoolean("mp3");
        job.clipStartMs = record.optLong("clip_start", 0);
        job.clipEndMs = record.optLong("clip_end", 0);
        if (job.clipEndMs <= job.clipStartMs) {
            job.clipStartMs = 0;
            job.clipEndMs = 0;
        }
        job.maxHeight = record.optInt("height", 1080);
        job.token = new Object();
        job.seq = YtDlpService.SEQ.incrementAndGet();
        job.paused = true;
        job.dormantPaused = true;
        job.waitingNetwork =
                record.optBoolean("paused_waiting_network");
        job.restored = true;
        job.downloading = true;
        String title = record.optString("paused_title", "");
        if (title.isEmpty()) title = record.optString("title", "");
        job.knownTitle = title.isEmpty() || title.equals(url)
                ? null : title;
        if (job.knownTitle != null) {
            YtDlpService.titles.put(downloadId, job.knownTitle);
        }
        job.knownDuration = record.optLong("paused_duration", 0);
        if (job.knownDuration <= 0) {
            job.knownDuration = record.optLong("duration", 0);
        }
        job.metadataDuration = job.knownDuration;
        String selector = record.optString("paused_selector", "");
        job.formatSelector = selector.isEmpty() ? null : selector;
        job.knownSize = record.optLong("paused_known_size", 0);
        job.totalBytes = record.optLong("paused_total_bytes", 0);
        job.downloadedBytes =
                record.optLong("paused_downloaded_bytes", 0);
        job.lastPercent = record.optInt("paused_percent",
                record.optInt("progress", 0));
        job.trackBaseBytes = record.optLong("paused_track_base", 0);
        job.trackTotalBytes =
                record.optLong("paused_track_total", 0);
        String trackName = record.optString("paused_track_name", "");
        job.trackName = trackName.isEmpty() ? null : trackName;
        File dir = s.jobPaths.validatedJobDir(
                record.optString("paused_dir", ""));
        if (dir == null) dir = s.jobPaths.findLegacyJobDir(downloadId);
        if (dir == null) {
            dir = new File(s.jobPaths.downloadsRoot(),
                    "dl-" + downloadId + "-" + job.seq);
        }
        if (!dir.exists()) dir.mkdirs();
        job.dir = dir;
        File info = s.jobPaths.validatedJobDir(
                record.optString("paused_info", ""));
        if (info == null || !info.isFile()) {
            File inDir = new File(dir, "info.json");
            info = inDir.isFile() ? inDir : null;
        }
        job.infoFile = info;
        job.infoAt = record.optLong("paused_info_at", 0);
        if (job.infoAt <= 0 && info != null) {
            job.infoAt = info.lastModified();
        }
        // Bytes reais em disco mandam se forem mais do que o
        // snapshot (o processo pode ter escrito ate ao
        // SIGSTOP/reinicio depois da gravacao).
        long onDisk = FileUtils.partialBytes(dir);
        if (onDisk > job.downloadedBytes) {
            job.downloadedBytes = onDisk;
        }
        int pct = ProgressUtils.percent(job);
        if (pct >= 0 && job.downloadedBytes > 0) {
            job.lastPercent = pct;
        }
        job.restoredPercent = job.lastPercent;
        // Cookies frescos da sessao do navegador interno; os
        // antigos nunca foram persistidos.
        String cookies = null;
        try {
            cookies = CookieHelper.sessionCookies(url);
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        job.cookies = cookies;
        job.cookieFile = s.writeCookies(url, cookies,
                downloadId + "-" + job.seq);
        YtDlpService.currentJobs.put(downloadId, job.token);
        YtDlpService.currentSeq.put(downloadId, job.seq);
        YtDlpService.jobsById.put(downloadId, job);
        // Estado/percentagem/bytes normalizados no registo:
        // os Recentes mostram o mesmo depois do reinicio.
        persistPaused(job);
        return job;
    }

    /** Restaura todos os pausados como dormantPaused com
     *  notificacao Pausado + \u25b6 pronto. So retomam sozinhos os
     *  que aguardavam pela ligacao. Devolve quantos ficaram registados. */
    public int restoreDormantPausedJobs() {
        int restored = 0;
        org.json.JSONArray list = DownloadStore.read(s);
        for (int i = 0; i < list.length(); i++) {
            org.json.JSONObject record = list.optJSONObject(i);
            if (record == null || !record.optString("status", "")
                    .startsWith("Pausado")) {
                continue;
            }
            long id = record.optLong("id", -1);
            DownloadJob job = YtDlpService.jobsById.get(id);
            if (job == null) {
                job = restorePausedJob(record);
                if (job == null) continue;
                s.activeJobs.incrementAndGet();
            }
            restored++;
            if (job.dormantPaused) {
                s.notifications.notifyPaused(job,
                        ProgressUtils.pausedText(job));
            }
        }
        s.notifications.refreshSummaryNotification();
        s.network.checkNow();
        return restored;
    }

    /** Notificacao Pausado + \\u25b6 sem servico vivo: Android
     *  15+ recusa FGS dataSync a partir do BOOT_COMPLETED, mas
     *  o toque na notificacao ja pode arrancar o servico para
     *  retomar. Se o servico arrancar, a notificacao do job
     *  restaurado substitui esta (mesmo id). */
    public static void postPausedNotifications(Context context) {
        postPausedNotifications(context, true);
    }

    /** canStartService=false: limite diario do servico
     *  atingido. Os botoes arrancavam um servico que o sistema
     *  recusa; so abrir a app repoe o limite, por isso a
     *  notificacao fica sem botoes e o toque abre a app. */
    public static void postPausedNotifications(Context context,
            boolean canStartService) {
        try {
            NotificationManager manager = (NotificationManager)
                    context.getSystemService(
                            Context.NOTIFICATION_SERVICE);
            if (manager == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(
                        new NotificationChannel(DownloadNotifications.CHANNEL_ID,
                                context.getString(
                                        R.string.notification_channel),
                                NotificationManager.IMPORTANCE_LOW));
            }
            org.json.JSONArray list = DownloadStore.read(context);
            for (int i = 0; i < list.length(); i++) {
                org.json.JSONObject record = list.optJSONObject(i);
                if (record == null
                        || !record.optString("status", "")
                                .startsWith("Pausado")) {
                    continue;
                }
                long id = record.optLong("id", -1);
                if (id < 0 || YtDlpService.jobsById.containsKey(id)) continue;
                String title = record.optString("paused_title", "");
                if (title.isEmpty()) {
                    title = record.optString("title", "");
                }
                String text = Lang.show(
                        record.optString("status", "Pausado"))
                        + (canStartService ? "" : context.getString(
                                R.string.paused_open_app_suffix));
                Intent open = new Intent(context, MainActivity.class);
                open.putExtra("open_recents", true);
                open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                Notification.Builder builder =
                        Build.VERSION.SDK_INT
                                >= Build.VERSION_CODES.O
                                ? new Notification.Builder(context,
                                        DownloadNotifications.CHANNEL_ID)
                                : new Notification.Builder(context);
                builder.setSmallIcon(
                                android.R.drawable.stat_sys_download)
                        .setContentTitle(title.isEmpty()
                                ? "MultiDownloader" : title)
                        .setContentText(text)
                        .setStyle(new Notification.BigTextStyle()
                                .bigText(text))
                        .setOngoing(canStartService)
                        .setOnlyAlertOnce(true)
                        .setContentIntent(
                                android.app.PendingIntent.getActivity(
                                        context, 42, open,
                                        android.app.PendingIntent
                                                .FLAG_UPDATE_CURRENT
                                                | android.app.PendingIntent
                                                        .FLAG_IMMUTABLE))
                        .setProgress(100, Math.max(0, Math.min(100,
                                record.optInt("progress", 0))), false);
                if (canStartService) {
                    Intent resume = new Intent(context,
                            YtDlpService.class);
                    resume.setAction("resume");
                    resume.putExtra("pause_id", id);
                    builder.addAction(new Notification.Action.Builder(
                            android.R.drawable.ic_media_play,
                            context.getString(R.string.menu_resume),
                            android.app.PendingIntent.getForegroundService(
                                    context,
                                    300000 + (int) (id % 100000), resume,
                                    android.app.PendingIntent
                                            .FLAG_UPDATE_CURRENT
                                            | android.app.PendingIntent
                                                    .FLAG_IMMUTABLE))
                            .build());
                    Intent cancel = new Intent(context,
                            YtDlpService.class);
                    cancel.setAction("cancel");
                    cancel.putExtra("cancel_id", id);
                    builder.addAction(new Notification.Action.Builder(
                            android.R.drawable.ic_menu_close_clear_cancel,
                            context.getString(R.string.cancel),
                            android.app.PendingIntent.getForegroundService(
                                    context, (int) (id % 100000), cancel,
                                    android.app.PendingIntent
                                            .FLAG_UPDATE_CURRENT
                                            | android.app.PendingIntent
                                                    .FLAG_IMMUTABLE))
                            .build());
                }
                manager.notify(DownloadNotifications.NOTIFICATION_ID + 1
                        + (int) (id % 100000), builder.build());
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    /** Boot/abertura da app: se ha pausados sem job vivo,
     *  arranca o servico so para os restaurar (Pausado nos
     *  Recentes, \u25b6 pronto). Se o arranque em fundo for
     *  recusado, o registo Pausado fica na mesma e o \u25b6
     *  reconstroi ao toque. */
    public static void restorePausedOnBootOrOpen(Context context) {
        try {
            org.json.JSONArray list = DownloadStore.read(context);
            boolean needed = false;
            for (int i = 0; i < list.length(); i++) {
                org.json.JSONObject record = list.optJSONObject(i);
                if (record != null
                        && record.optString("status", "")
                                .startsWith("Pausado")
                        && !YtDlpService.jobsById.containsKey(
                                record.optLong("id", -1))) {
                    needed = true;
                    break;
                }
            }
            if (!needed) return;
            postPausedNotifications(context);
            Intent intent = new Intent(context, YtDlpService.class);
            intent.setAction("restore_paused");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Exception ignored) {
            // Ex.: foreground service recusado no boot. O
            // Pausado continua no registo (ghost cleanup ja
            // nao o transforma em Falhou).
            Quiet.note(ignored);
        }
    }
}
