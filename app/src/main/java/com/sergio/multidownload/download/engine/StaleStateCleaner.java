package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.engine.DownloadNotifications;

import com.sergio.multidownload.download.engine.YtDlpService;

import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.models.DownloadJob;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;

/** Fantasmas e notificacoes presas ao abrir. Extraido de YtDlpService sem mudar comportamento. */
public final class StaleStateCleaner {
    private StaleStateCleaner() {}

    /** Registos nao terminados sem execucao viva = processo morto
     *  a meio (ex.: instalar a versao nova por cima com um download
     *  activo). Sem isto ficavam Pendente/A descarregar para
     *  sempre, sem Remover/Limpar os tirar. */
    public static void reconcileGhosts(Context context) {
        // Pausado nunca e fantasma: sobrevive ao reinicio e o
        // Retomar reconstroi o job dos parciais persistidos.
        DownloadStore.markInterrupted(context, YtDlpService.currentJobs.keySet());
        cleanupStaleNotifications(context);
        YtDlpService.cleanupOrphansAsync(context);
    }

    public static boolean hasRunningJobs() {
        for (DownloadJob job : YtDlpService.jobsById.values()) {
            if (!job.paused && !job.dormantPaused
                    && !job.notificationTerminal) {
                return true;
            }
        }
        return false;
    }

    /** Ao abrir: notificacoes de progresso orfas (download ja
     *  Guardado/Falhou/Cancelado, ou sem registo/job vivo) sao
     *  canceladas; o resumo indeterminado so fica se houver
     *  mesmo algo a correr. «Guardado» nao-ongoing e Pausado
     *  ficam intactos. */
    public static void cleanupStaleNotifications(Context context) {
        try {
            NotificationManager manager = (NotificationManager)
                    context.getSystemService(
                            Context.NOTIFICATION_SERVICE);
            if (manager == null) return;
            java.util.Set<Integer> keep =
                    new java.util.HashSet<>();
            for (DownloadJob job : YtDlpService.jobsById.values()) {
                if (!job.notificationTerminal) {
                    keep.add(DownloadNotifications.NOTIFICATION_ID + 1
                            + (int) (job.downloadId % 100000));
                }
            }
            org.json.JSONArray list = DownloadStore.read(context);
            for (int i = 0; i < list.length(); i++) {
                org.json.JSONObject record = list.optJSONObject(i);
                if (record != null && record.optString("status", "")
                        .startsWith("Pausado")) {
                    keep.add(DownloadNotifications.NOTIFICATION_ID + 1 + (int)
                            (record.optLong("id", -1) % 100000));
                }
            }
            for (android.service.notification.StatusBarNotification
                    sbn : manager.getActiveNotifications()) {
                int id = sbn.getId();
                if (id == DownloadNotifications.NOTIFICATION_ID) {
                    // Foreground = notificacao do download
                    // principal (a correr ou pausado), nao um
                    // resumo: so sai sem nenhum dos dois.
                    boolean anyJob = hasRunningJobs();
                    if (!anyJob) {
                        for (DownloadJob job
                                : YtDlpService.jobsById.values()) {
                            if (!job.notificationTerminal) {
                                anyJob = true;
                                break;
                            }
                        }
                    }
                    if (!anyJob) {
                        for (int i = 0; i < list.length(); i++) {
                            org.json.JSONObject record =
                                    list.optJSONObject(i);
                            if (record != null && record
                                    .optString("status", "")
                                    .startsWith("Pausado")) {
                                anyJob = true;
                                break;
                            }
                        }
                    }
                    if (!anyJob) manager.cancel(id);
                    continue;
                }
                if (id <= DownloadNotifications.NOTIFICATION_ID
                        || id > DownloadNotifications.NOTIFICATION_ID + 100000
                        || keep.contains(id)) {
                    continue;
                }
                Notification n = sbn.getNotification();
                boolean stuck = n != null
                        && ((n.flags
                                & Notification.FLAG_ONGOING_EVENT) != 0
                        || (n.extras != null && (n.extras.getBoolean(
                                Notification
                                        .EXTRA_PROGRESS_INDETERMINATE)
                                || n.extras.getInt(Notification
                                        .EXTRA_PROGRESS_MAX) > 0)));
                if (stuck) manager.cancel(id);
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }
}
