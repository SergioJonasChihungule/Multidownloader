package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.utils.Lang;
import com.sergio.multidownload.download.engine.YtDlpService;

import com.sergio.multidownload.R;
import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.ui.MainActivity;
import com.sergio.multidownload.utils.ProgressUtils;
import android.app.Notification;
import android.content.Intent;
import android.os.Build;

/** Notificacoes de progresso/terminal. A notificacao do
 *  servico foreground E a de um dos downloads (o principal):
 *  antes havia essa mais um resumo «Downloads em curso» ao
 *  lado, duas notificacoes para um so download. Downloads
 *  paralelos alem do principal mantem a sua. */
public final class DownloadNotifications {
    private final YtDlpService s;

    public DownloadNotifications(YtDlpService s) {
        this.s = s;
    }

    public static final String CHANNEL_ID = "multidownload-downloads";

    public static final int NOTIFICATION_ID = 4202;

    // Terminados: etiqueta so deles. Com a mesma identidade do
    // progresso, o Android deitava fora o «guardado» se viesse logo
    // a seguir a muitas atualizacoes, e limpar o progresso podia
    // leva-lo atras.
    private static final String DONE_TAG = "terminado";
    private static final String DONE_CHANNEL_ID =
            "multidownload-terminados";

    // Serializa progresso vs terminal: sem isto um callback
    // tardio publicava «A guardar...» indeterminado DEPOIS do
    // «Guardado» e a notificacao ficava bugada a animar.
    public static final Object NOTIFICATION_LOCK = new Object();

    // Ultima notificacao de progresso/pausado de cada job e
    // qual deles ocupa a notificacao foreground (NOTIFICATION_ID).
    private final java.util.Map<Long, Notification> jobNotifications =
            new java.util.LinkedHashMap<>();
    private long foregroundJobId = -1;
    // A que esta na notificacao foreground, para a voltar a dar ao
    // sistema sem esperar pelo cadeado (ver quickForeground).
    private volatile Notification shownForeground;

    private static int jobNotificationId(long downloadId) {
        return NOTIFICATION_ID + 1 + (int) (downloadId % 100000);
    }

    /** Principal: um a correr de preferencia; pausado so se
     *  nao houver nenhum a correr. Entradas de jobs ja
     *  removidos/terminais saem daqui. Pressupoe o cadeado. */
    private Long chooseForegroundLocked() {
        Long paused = null;
        java.util.Iterator<java.util.Map.Entry<Long, Notification>> it =
                jobNotifications.entrySet().iterator();
        while (it.hasNext()) {
            java.util.Map.Entry<Long, Notification> entry = it.next();
            DownloadJob job = YtDlpService.jobsById.get(entry.getKey());
            if (job == null || job.notificationTerminal) {
                it.remove();
                continue;
            }
            if (!job.paused && !job.dormantPaused) return entry.getKey();
            if (paused == null) paused = entry.getKey();
        }
        return paused;
    }

    /** Principal mesmo sem progresso publicado ainda (pendente
     *  a espera de lugar, pausado restaurado so com a
     *  notificacao estatica do boot): sintetiza a dele em vez
     *  de um placeholder generico ao lado da sua. Pressupoe
     *  o cadeado. */
    private Long ensureForegroundLocked() {
        Long chosen = chooseForegroundLocked();
        if (chosen != null) return chosen;
        DownloadJob candidate = null;
        for (DownloadJob job : YtDlpService.jobsById.values()) {
            if (job.notificationTerminal
                    || YtDlpService.cancelledTokens.contains(job.token)) {
                continue;
            }
            if (candidate == null
                    || (candidate.paused || candidate.dormantPaused)
                            && !job.paused && !job.dormantPaused
                    || (candidate.paused || candidate.dormantPaused)
                            == (job.paused || job.dormantPaused)
                            && job.seq < candidate.seq) {
                candidate = job;
            }
        }
        if (candidate == null) return null;
        Notification notification;
        if (candidate.paused || candidate.dormantPaused) {
            notification = buildNotification(
                    ProgressUtils.pausedText(candidate),
                    candidate.lastPercent, false, candidate.downloadId);
        } else {
            String status = DownloadStore.statusOf(s, candidate.downloadId);
            if (status == null || status.isEmpty()
                    || status.startsWith("Guardado")
                    || status.startsWith("Falhou")
                    || status.startsWith("Cancelado")) {
                status = "A preparar";
            }
            notification = buildNotification(status,
                    candidate.lastPercent, !candidate.downloading,
                    candidate.downloadId);
        }
        remember(candidate.downloadId, notification);
        return candidate.downloadId;
    }

    /** Poe este job na notificacao foreground; o principal
     *  anterior, se ainda existir, passa para a sua propria.
     *  Pressupoe o cadeado. */
    private void setForegroundLocked(long downloadId, Notification notification) {
        if (foregroundJobId != downloadId && foregroundJobId >= 0) {
            Notification previous = jobNotifications.get(foregroundJobId);
            DownloadJob previousJob =
                    YtDlpService.jobsById.get(foregroundJobId);
            if (previous != null && previousJob != null
                    && !previousJob.notificationTerminal
                    && s.notificationManager != null) {
                s.notificationManager.notify(
                        jobNotificationId(foregroundJobId), previous);
            }
        }
        foregroundJobId = downloadId;
        shownForeground = notification;
        if (s.notificationManager != null) {
            s.notificationManager.notify(NOTIFICATION_ID, notification);
            s.notificationManager.cancel(jobNotificationId(downloadId));
        }
    }

    /** Publica progresso/pausado: principal vai na
     *  notificacao foreground, os outros na sua. Pressupoe
     *  o cadeado. */
    private void postJobNotificationLocked(DownloadJob job,
                                           Notification notification) {
        remember(job.downloadId, notification);
        Long chosen = chooseForegroundLocked();
        if (chosen != null && chosen == job.downloadId) {
            setForegroundLocked(job.downloadId, notification);
        } else if (s.notificationManager != null) {
            s.notificationManager.notify(
                    jobNotificationId(job.downloadId), notification);
            // O principal pode ter mudado (ex.: este retomou e
            // o anterior estava pausado): garantir o foreground.
            if (chosen != null && chosen != foregroundJobId) {
                setForegroundLocked(chosen, jobNotifications.get(chosen));
            }
        }
    }

    /** Pausado com Retomar/Cancelar, sem duplicar resumo. */
    public void notifyPaused(DownloadJob job, String text) {
        synchronized (NOTIFICATION_LOCK) {
            postJobNotificationLocked(job, buildNotification(
                    text, job.lastPercent, false, job.downloadId));
        }
    }

    /** Fase do «A preparar», so no liveClip do Facebook.
     *  O estado generico nao dizia se a espera era o
     *  manifesto guardado, os fragments do dialogo, um
     *  GET a candidatos, a ligacao aos segmentos ou a
     *  extraccao da reserva -- e sem isso nao se sabe do
     *  que esta a preparar. A fase vai curta no estado
     *  (linha de uma so linha nos Recentes), com os
     *  segundos nela a partir dos 3 s, e a transicao fica
     *  no log com o tempo desde o arranque. Depois do
     *  primeiro byte nao volta a preparar por cima do
     *  progresso. */
    public void notifyPreparingPhase(DownloadJob job,
                                     String phase) {
        if (job == null || !job.facebookLiveClip
                || phase == null || phase.isEmpty()
                || job.paused || job.downloading
                || job.downloadedBytes > 0
                || job.notificationTerminal
                || YtDlpService.cancelledTokens
                        .contains(job.token)) {
            return;
        }
        boolean changed;
        synchronized (job) {
            changed = !phase.equals(job.preparingPhase)
                    || !job.preparingPhaseTickerRunning;
            if (changed) {
                job.preparingPhase = phase;
                job.preparingPhaseAt =
                        System.currentTimeMillis();
            }
        }
        if (!changed) return;
        com.sergio.multidownload.utils.DownloadLog
                .phaseLog(job, "preparar:" + phase);
        publishPreparingPhase(job);
        startPreparingPhaseTicker(job);
    }

    private String preparingPhaseText(DownloadJob job) {
        String phase = job.preparingPhase;
        if (phase == null || phase.isEmpty()) {
            return "A preparar";
        }
        long elapsedSec = job.preparingPhaseAt > 0
                ? (System.currentTimeMillis()
                        - job.preparingPhaseAt) / 1000
                : 0;
        return "A preparar: " + phase
                + (elapsedSec >= 3
                        ? " · " + elapsedSec + "s" : "");
    }

    private void publishPreparingPhase(DownloadJob job) {
        if (!job.facebookLiveClip || job.paused
                || job.downloading
                || job.downloadedBytes > 0
                || job.notificationTerminal) {
            return;
        }
        notifyProgress(job, preparingPhaseText(job), 0, true);
    }

    private void startPreparingPhaseTicker(DownloadJob job) {
        synchronized (job) {
            if (job.preparingPhaseTickerRunning) return;
            job.preparingPhaseTickerRunning = true;
        }
        Thread ticker = new Thread(() -> {
            try {
                while (true) {
                    Thread.sleep(1000);
                    if (!job.facebookLiveClip
                            || job.preparingPhase == null
                            || job.paused || job.downloading
                            || job.downloadedBytes > 0
                            || job.notificationTerminal
                            || YtDlpService.cancelledTokens
                                    .contains(job.token)
                            || YtDlpService.currentJobs
                                    .get(job.downloadId)
                                    != job.token) {
                        return;
                    }
                    publishPreparingPhase(job);
                }
            } catch (InterruptedException ignored) {
            } finally {
                synchronized (job) {
                    job.preparingPhaseTickerRunning = false;
                }
            }
        });
        ticker.setDaemon(true);
        ticker.start();
    }

    public android.app.PendingIntent recentsIntent() {
        Intent intent = new Intent(s, MainActivity.class);
        intent.putExtra("open_recents", true);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return android.app.PendingIntent.getActivity(s, 42, intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT
                        | android.app.PendingIntent.FLAG_IMMUTABLE);
    }

    /** Conclusao: clicar abre ESTE ficheiro no leitor
     *  interno (Recentes), nao so a lista. PendingIntent
     *  unico por download (requestCode + data): os extras
     *  nao contam para a igualdade de Intent, e com o
     *  pedido generico dos Recentes todos os concluidos
     *  abriam o mesmo sitio. */
    public android.app.PendingIntent completedIntent(long downloadId) {
        Intent intent = new Intent(s, MainActivity.class);
        intent.setData(android.net.Uri.parse(
                "multidownload://download/" + downloadId));
        intent.putExtra("open_recents", true);
        intent.putExtra("open_download_id", downloadId);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return android.app.PendingIntent.getActivity(s,
                400000 + (int) (downloadId % 100000), intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT
                        | android.app.PendingIntent.FLAG_IMMUTABLE);
    }

    public Notification buildNotification(String text, int progress, boolean indeterminate) {
        return buildNotification(text, progress, indeterminate, -1);
    }

    public Notification buildNotification(String text, int progress,
                                           boolean indeterminate, long downloadId) {
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(s, CHANNEL_ID)
                : new Notification.Builder(s);
        String title = downloadId >= 0 ? YtDlpService.titles.get(downloadId) : null;
        String shown = Lang.show(text);
        builder.setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title != null && !title.isEmpty()
                        ? title : "MultiDownloader")
                .setContentText(shown)
                .setStyle(new Notification.BigTextStyle()
                        .bigText(shown))
                .setOngoing(true)
                .setContentIntent(recentsIntent())
                .setOnlyAlertOnce(true);
        if (downloadId >= 0) {
            // Pausar so a descarregar; Retomar quando pausado.
            // A velocidade vai no texto (contentText).
            // A aguardar pela ligacao retoma sozinho: o botao
            // que falta e o Pausar.
            boolean pausable = text.startsWith("A descarregar")
                    || ProgressUtils.isWaitingNetwork(text);
            boolean resumable = !pausable
                    && text.startsWith("Pausado");
            if (pausable || resumable) {
                Intent pause = new Intent(s, YtDlpService.class);
                pause.setAction(pausable ? "pause" : "resume");
                pause.putExtra("pause_id", downloadId);
                android.app.PendingIntent pauseIntent =
                        android.app.PendingIntent.getForegroundService(s,
                                (pausable ? 200000 : 300000)
                                        + (int) (downloadId % 100000),
                                pause,
                                android.app.PendingIntent.FLAG_UPDATE_CURRENT
                                        | android.app.PendingIntent.FLAG_IMMUTABLE);
                builder.addAction(new Notification.Action.Builder(
                        pausable
                                ? android.R.drawable.ic_media_pause
                                : android.R.drawable.ic_media_play,
                        s.getString(pausable ? R.string.menu_pause
                                : R.string.menu_resume),
                        pauseIntent).build());
            }
            Intent cancel = new Intent(s, YtDlpService.class);
            cancel.setAction("cancel");
            cancel.putExtra("cancel_id", downloadId);
            android.app.PendingIntent cancelIntent =
                    android.app.PendingIntent.getForegroundService(s,
                            (int) (downloadId % 100000), cancel,
                            android.app.PendingIntent.FLAG_UPDATE_CURRENT
                                    | android.app.PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(new Notification.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    s.getString(R.string.cancel), cancelIntent).build());
        }
        if (indeterminate) {
            builder.setProgress(0, 0, true);
        } else {
            builder.setProgress(100, progress, false);
        }
        return builder.build();
    }

    /** Escrita terminal do registo sob o mesmo cadeado do
     *  progresso: ou o progresso acaba antes e o terminal
     *  sobrescreve, ou o terminal entra primeiro e o
     *  progresso tardio e recusado pelo estado. */
    public void updateTerminalStore(long downloadId, String status,
                                     int progress, String title,
                                     String detail) {
        synchronized (NOTIFICATION_LOCK) {
            DownloadStore.update(s, downloadId, status,
                    progress, title, detail);
        }
    }

    public void notifyProgress(DownloadJob job, String text, int progress,
                                boolean indeterminate) {
        long downloadId = job.downloadId;
        synchronized (NOTIFICATION_LOCK) {
            // Execucao antiga (cancelada e repetida entretanto) nao
            // pode pisar o estado da nova, que reutiliza o id.
            if (YtDlpService.currentJobs.get(downloadId) != job.token) return;
            if (YtDlpService.cancelledTokens.contains(job.token)) return;
            // Terminal ja publicado: callback tardio (metadados,
            // conversao, letra) nunca volta a por progresso
            // animado por cima do Guardado/Falhou/Cancelado.
            if (job.notificationTerminal) return;
            String status = DownloadStore.statusOf(s, downloadId);
            if (status.startsWith("Guardado")
                    || status.startsWith("Falhou")
                    || status.startsWith("Cancelado")) {
                job.notificationTerminal = true;
                return;
            }
            // Acabou de descarregar no instante em que a rede caiu:
            // converter e guardar nao precisam dela.
            if ((text.startsWith("A converter")
                    || text.startsWith("A guardar"))
                    && s.network.claim(job)) {
                job.paused = false;
            }
            // Callback tardio nao pode pisar o «Pausado».
            if (job.paused && !text.startsWith("Pausado")) return;
            // LiveClip do Facebook: um «A preparar» generico
            // de uma reserva/callback nao apaga a fase que
            // ja se sabe; sair de preparar limpa-a.
            if (job.facebookLiveClip) {
                if ("A preparar".equals(text)
                        && job.preparingPhase != null
                        && job.downloadedBytes <= 0) {
                    text = preparingPhaseText(job);
                } else if (text.startsWith("A descarregar")
                        || text.startsWith("A converter")
                        || text.startsWith("A guardar")
                        || text.startsWith("Pausado")) {
                    job.preparingPhase = null;
                    job.preparingPhaseAt = 0;
                }
            }
            // Formula em todo o lado, garantida aqui (Recentes
            // + notificacao + registo): com total conhecido,
            // a percentagem e parcial/total x 100 dos bytes
            // mostrados, venha o chamador de onde vier
            // (callback por faixa, bytes locais, maximo
            // antigo). Sem total nao se inventa.
            if (text.startsWith("A descarregar")
                    || text.startsWith("Pausado")) {
                int pct = ProgressUtils.percent(job);
                if (pct >= 0 && job.downloadedBytes > 0) {
                    progress = pct;
                    indeterminate = false;
                    if (text.matches("(?s).*\\d+%.*")) {
                        text = text.replaceFirst("\\d+%",
                                pct + "%");
                    } else if (text.startsWith(
                            "A descarregar...")) {
                        text = text.replaceFirst(
                                "A descarregar\\.\\.\\.",
                                "A descarregar... " + pct + "%");
                    } else if (text.startsWith("Pausado")) {
                        text = text.replaceFirst("Pausado",
                                "Pausado... " + pct + "%");
                    }
                }
            }
            if (text.startsWith("A descarregar")) {
                job.lastPercent = progress;
            } else if (text.startsWith("A preparar")
                    || text.startsWith("A converter")
                    || text.startsWith("A guardar")) {
                job.downloading = false;
                ProgressUtils.resetSpeed(job);
            }
            postJobNotificationLocked(job, buildNotification(
                    text, progress, indeterminate, downloadId));
            // Gravar o progresso mesmo em estados indeterminados:
            // com -1 o registo ficava com os 100% do download por
            // cima do «A converter... 0%» (barra/circulo a 100%).
            DownloadStore.update(s, downloadId, text,
                    progress, null, null);
        }
    }

    public void notifyDone(DownloadJob job, String title, String text) {
        long downloadId = job.downloadId;
        synchronized (NOTIFICATION_LOCK) {
            if (YtDlpService.currentJobs.get(downloadId) != job.token) return;
            boolean paused = title.startsWith("Pausado");
            if (paused) {
                // Pausado nao e terminal: fica a notificacao
                // dele (principal ou propria) com Retomar, sem
                // uma segunda «Pausado» ao lado.
                postJobNotificationLocked(job, buildNotification(
                        ProgressUtils.pausedText(job) + " · " + text,
                        job.lastPercent, false, downloadId));
                return;
            }
            if (!paused) {
                if (job.notificationTerminal) return;
                // Marcar ANTES de publicar: nenhum progresso
                // tardio passa a partir daqui.
                job.notificationTerminal = true;
                job.preparingPhase = null;
                job.preparingPhaseAt = 0;
            }
            Notification.Builder builder =
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                            ? new Notification.Builder(s, doneChannel())
                            : new Notification.Builder(s);
            // O de um guardado ja vem no idioma da app e tem o nome
            // do ficheiro, que nao se traduz.
            String shown = title.endsWith(" guardado")
                    ? text : Lang.show(text);
            builder.setSmallIcon(
                            android.R.drawable.stat_sys_download_done)
                    .setContentTitle(Lang.show(title))
                    .setContentText(shown)
                    .setStyle(new Notification.BigTextStyle()
                            .bigText(shown))
                    // Guardado abre o ficheiro no leitor
                    // interno; Falhou fica nos Recentes
                    // (Repetir no menu do cartao).
                    .setContentIntent(title.endsWith(" guardado")
                            ? completedIntent(downloadId)
                            : recentsIntent())
                    // Explicito: sem ongoing nem progresso, para
                    // nao herdar a animacao da notificacao anterior
                    // com o mesmo id.
                    .setOngoing(false)
                    .setProgress(0, 0, false)
                    .setOnlyAlertOnce(false)
                    // Cada uma no seu grupo: juntas num so, tocar
                    // nelas nao abria nenhum dos ficheiros.
                    .setGroup(DONE_TAG + downloadId)
                    .setAutoCancel(true);
            jobNotifications.remove(downloadId);
            if (foregroundJobId == downloadId) {
                foregroundJobId = -1;
                Long chosen = chooseForegroundLocked();
                if (chosen != null) {
                    setForegroundLocked(chosen,
                            jobNotifications.get(chosen));
                }
                // Sem sucessor: o foreground antigo sai no
                // finally (stopForegroundAndClearSummary) e
                // fica so esta terminal.
            }
            if (s.notificationManager != null) {
                s.notificationManager.cancel(
                        jobNotificationId(downloadId));
                s.notificationManager.notify(DONE_TAG,
                        jobNotificationId(downloadId), builder.build());
            }
            refreshSummaryNotificationLocked();
        }
    }

    /** Sem som, mas a vista: no canal do progresso, que e
     *  silencioso, ficavam escondidas no fundo da barra e sem icone. */
    private String doneChannel() {
        android.app.NotificationChannel channel =
                new android.app.NotificationChannel(DONE_CHANNEL_ID,
                        s.getString(R.string.notification_done_channel),
                        android.app.NotificationManager
                                .IMPORTANCE_DEFAULT);
        channel.setSound(null, null);
        if (s.notificationManager != null) {
            s.notificationManager.createNotificationChannel(channel);
        }
        return DONE_CHANNEL_ID;
    }

    private void remember(long downloadId, Notification notification) {
        if (jobNotifications.put(downloadId, notification) == null
                && s.notificationManager != null) {
            // Repetido: ja nao esta terminado.
            s.notificationManager.cancel(DONE_TAG,
                    jobNotificationId(downloadId));
        }
    }

    /** Cancelar a notificacao de progresso de um job e fechar
     *  a porta a callbacks tardios dele. */
    public void cancelJobNotification(DownloadJob job, long downloadId) {
        synchronized (NOTIFICATION_LOCK) {
            if (job != null) {
                job.notificationTerminal = true;
                job.preparingPhase = null;
                job.preparingPhaseAt = 0;
            }
            jobNotifications.remove(downloadId);
            if (s.notificationManager != null) {
                s.notificationManager.cancel(jobNotificationId(downloadId));
            }
            if (foregroundJobId == downloadId) {
                foregroundJobId = -1;
                Long chosen = chooseForegroundLocked();
                if (chosen != null) {
                    setForegroundLocked(chosen,
                            jobNotifications.get(chosen));
                } else if (s.notificationManager != null) {
                    // Servico ainda foreground ate ao stop do
                    // chamador: placeholder em vez do progresso
                    // do cancelado a animar.
                    s.notificationManager.notify(NOTIFICATION_ID,
                            buildSummaryNotification());
                }
            }
        }
    }

    /** Notificacao foreground: a do download principal se ja
     *  houver uma; placeholder estatico so antes do primeiro
     *  progresso (ou so com pendentes/pausados sem
     *  notificacao). Nunca um resumo ao lado da do download. */
    public Notification buildSummaryNotification() {
        synchronized (NOTIFICATION_LOCK) {
            Long chosen = ensureForegroundLocked();
            if (chosen != null) {
                foregroundJobId = chosen;
                if (s.notificationManager != null) {
                    s.notificationManager.cancel(
                            jobNotificationId(chosen));
                }
                return jobNotifications.get(chosen);
            }
            foregroundJobId = -1;
        }
        return placeholder();
    }

    /** Para o startForeground imediato: nunca espera pelas threads
     *  de progresso. refreshSummaryNotification() poe a certa. */
    public Notification quickForeground() {
        Notification shown = shownForeground;
        return shown != null ? shown : placeholder();
    }

    private Notification placeholder() {
        boolean anyPaused = false;
        for (DownloadJob job : YtDlpService.jobsById.values()) {
            if (job.paused || job.dormantPaused) {
                anyPaused = true;
                break;
            }
        }
        Notification.Builder builder =
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? new Notification.Builder(s, CHANNEL_ID)
                        : new Notification.Builder(s);
        builder.setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("MultiDownloader")
                .setContentText(s.getString(anyPaused
                        ? R.string.notification_downloads_paused
                        : R.string.notification_downloads_preparing))
                .setOngoing(true)
                .setProgress(0, 0, false)
                .setOnlyAlertOnce(true)
                .setContentIntent(recentsIntent());
        return builder.build();
    }

    public void refreshSummaryNotification() {
        synchronized (NOTIFICATION_LOCK) {
            refreshSummaryNotificationLocked();
        }
    }

    public void refreshSummaryNotificationLocked() {
        if (s.notificationManager == null) return;
        Long chosen = ensureForegroundLocked();
        if (chosen != null) {
            // Um pausado principal nao esconde um a correr que
            // ja tenha notificacao, e vice-versa.
            setForegroundLocked(chosen, jobNotifications.get(chosen));
        } else if (!StaleStateCleaner.hasRunningJobs()) {
            // So terminal/pausado sem job: nada a animar no
            // foreground (o finally/handler fecha o servico).
            foregroundJobId = -1;
            s.notificationManager.cancel(NOTIFICATION_ID);
        } else {
            foregroundJobId = -1;
            s.notificationManager.notify(NOTIFICATION_ID,
                    buildSummaryNotification());
        }
    }

    public void stopForegroundAndClearSummary() {
        synchronized (NOTIFICATION_LOCK) {
            // Pausado principal nao desaparece com o servico:
            // passa para a notificacao propria (Retomar fica).
            if (foregroundJobId >= 0
                    && s.notificationManager != null) {
                DownloadJob job =
                        YtDlpService.jobsById.get(foregroundJobId);
                Notification notification =
                        jobNotifications.get(foregroundJobId);
                if (job != null && notification != null
                        && (job.paused || job.dormantPaused)
                        && !job.notificationTerminal) {
                    s.notificationManager.notify(
                            jobNotificationId(foregroundJobId),
                            notification);
                }
            }
            foregroundJobId = -1;
            shownForeground = null;
            s.stopForeground(true);
            if (s.notificationManager != null) {
                s.notificationManager.cancel(NOTIFICATION_ID);
            }
        }
    }
}
