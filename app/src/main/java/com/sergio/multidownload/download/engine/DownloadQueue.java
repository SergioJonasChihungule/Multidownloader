package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.download.engine.YtDlpService;

import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.utils.ProgressUtils;
import com.sergio.multidownload.utils.Quiet;
import com.yausername.youtubedl_android.YoutubeDL;
import java.io.File;

/** Fila/pipeline, pausa/retoma e processos. Extraido de YtDlpService sem mudar comportamento. */
public final class DownloadQueue {
    private final YtDlpService s;

    public DownloadQueue(YtDlpService s) {
        this.s = s;
    }

    public void pumpQueue() {
        java.util.List<DownloadJob> toStart = new java.util.ArrayList<>();
        java.util.List<DownloadJob> toResume = new java.util.ArrayList<>();
        synchronized (s.pendingQueue) {
            while (s.preparingCount < 3 && !s.pendingQueue.isEmpty()) {
                DownloadJob job = s.pendingQueue.poll();
                if (YtDlpService.cancelledTokens.contains(job.token)) {
                    if (job.resumeWaiting && !job.dormantPaused) {
                        // Pausado cancelado a espera de lugar: a
                        // thread existe (parada); acorda-la para
                        // sair pelo DownloadCancelledException. Quem limpa
                        // e o finally dela, nao aqui (senao o
                        // s.activeJobs decrementava duas vezes).
                        job.resumeWaiting = false;
                        job.paused = false;
                        synchronized (job.pauseLock) {
                            job.pauseLock.notifyAll();
                        }
                        continue;
                    }
                    if (job.resumeWaiting && job.dormantPaused) {
                        // Restaurado cancelado na fila: sem thread,
                        // limpar pasta/parciais e registo ja aqui.
                        job.resumeWaiting = false;
                        s.jobPaths.deleteJobDir(job.dir);
                        if (YtDlpService.currentJobs.remove(job.downloadId,
                                job.token)) {
                            YtDlpService.cancelledIds.remove(job.downloadId);
                            YtDlpService.titles.remove(job.downloadId);
                            YtDlpService.currentSeq.remove(job.downloadId, job.seq);
                        }
                        YtDlpService.jobsById.remove(job.downloadId, job);
                        YtDlpService.cancelledTokens.remove(job.token);
                        if (s.activeJobs.decrementAndGet() <= 0) {
                            s.notifications.stopForegroundAndClearSummary();
                            s.stopSelf();
                        }
                        continue;
                    }
                    // Cancelado ainda pendente: nao arranca nem ocupa lugar.
                    if (YtDlpService.currentJobs.remove(job.downloadId, job.token)) {
                        YtDlpService.cancelledIds.remove(job.downloadId);
                        YtDlpService.titles.remove(job.downloadId);
                        YtDlpService.currentSeq.remove(job.downloadId, job.seq);
                    }
                    YtDlpService.jobsById.remove(job.downloadId, job);
                    YtDlpService.cancelledTokens.remove(job.token);
                    if (s.activeJobs.decrementAndGet() <= 0) {
                        s.notifications.stopForegroundAndClearSummary();
                        s.stopSelf();
                    }
                    continue;
                }
                s.preparingCount++;
                job.slotHeld = true;
                if (job.resumeWaiting && job.dormantPaused) {
                    // Pausado restaurado (sem thread): retomar
                    // arranca thread nova sobre os parciais.
                    job.resumeWaiting = false;
                    job.dormantPaused = false;
                    job.paused = false;
                    toStart.add(job);
                } else if (job.resumeWaiting) {
                    // Retomar com lugar livre: nao arranca thread
                    // nova, so acorda a que esta parada.
                    job.resumeWaiting = false;
                    toResume.add(job);
                } else {
                    toStart.add(job);
                    // Saiu de pendente agora: o estado muda ja, nao so
                    // quando a thread acabar de inicializar o yt-dlp.
                    // LiveClip do Facebook diz a fase logo aqui.
                    if (job.facebookLiveClip) {
                        s.notifications.notifyPreparingPhase(
                                job, "a arrancar");
                    } else {
                        DownloadStore.update(s, job.downloadId,
                                "A preparar", 0, null, null);
                    }
                }
            }
        }
        for (DownloadJob job : toResume) {
            doResume(job);
        }
        for (DownloadJob job : toStart) {
            s.executor.execute(() -> s.engine.download(job));
        }
        s.notifications.refreshSummaryNotification();
    }

    public void releasePreparing(DownloadJob job) {
        synchronized (s.pendingQueue) {
            if (!job.slotHeld) return;
            job.slotHeld = false;
            if (s.preparingCount > 0) s.preparingCount--;
        }
        pumpQueue();
    }

    /** Limite diario do servico (onTimeout): tudo o que esta a
     *  preparar/descarregar/pausado/pendente passa a Pausado
     *  persistido, como depois de um reinicio do telemovel, e
     *  as threads saem. O Retomar reconstroi o job dos
     *  parciais (PausedJobs.restorePausedJob). Quem ja esta a
     *  converter/guardar acaba sozinho: falta pouco e pausar
     *  aqui podia perder o ficheiro final. */
    public void suspendAllForTimeout() {
        java.util.List<DownloadJob> withThread =
                new java.util.ArrayList<>();
        java.util.List<DownloadJob> withoutThread =
                new java.util.ArrayList<>();
        synchronized (s.pendingQueue) {
            for (DownloadJob job : YtDlpService.jobsById.values()) {
                if (YtDlpService.cancelledTokens.contains(job.token)) {
                    continue;
                }
                boolean queued = s.pendingQueue.contains(job);
                boolean parked = job.resumeWaiting && !job.dormantPaused;
                if (job.dormantPaused || (queued && !parked)) {
                    withoutThread.add(job);
                } else if (job.slotHeld || job.paused || parked) {
                    withThread.add(job);
                } else {
                    continue;
                }
                job.suspended = true;
                // Antes de gravar o Pausado: nenhum progresso
                // tardio pode voltar a escrever por cima.
                YtDlpService.cancelledTokens.add(job.token);
            }
            // Vazia antes de as threads sairem: libertar o lugar
            // delas nao pode arrancar o pendente seguinte.
            s.pendingQueue.removeAll(withThread);
            s.pendingQueue.removeAll(withoutThread);
        }
        for (DownloadJob job : withThread) {
            s.pausedJobs.persistPaused(job);
            stopForSuspend(job);
        }
        for (DownloadJob job : withoutThread) {
            s.pausedJobs.persistPaused(job);
            s.notifications.cancelJobNotification(job, job.downloadId);
            if (job.cookieFile != null) job.cookieFile.delete();
            destroyProcess("vd-info-" + job.downloadId + "-" + job.seq);
            if (YtDlpService.currentJobs.remove(job.downloadId,
                    job.token)) {
                YtDlpService.titles.remove(job.downloadId);
                YtDlpService.currentSeq.remove(job.downloadId, job.seq);
            }
            YtDlpService.jobsById.remove(job.downloadId, job);
            s.activeJobs.decrementAndGet();
        }
        PausedJobs.postPausedNotifications(s, false);
    }

    /** Acorda a thread do job e mata os processos dele, para
     *  ela sair ja pelo caminho do cancelamento. */
    private void stopForSuspend(DownloadJob job) {
        java.util.List<Integer> stopped = job.stoppedPids;
        job.stoppedPids = null;
        if (stopped != null) {
            for (int pid : stopped) {
                android.os.Process.sendSignal(pid, 18); // SIGCONT
            }
        }
        job.resumeWaiting = false;
        job.paused = false;
        synchronized (job.pauseLock) {
            job.pauseLock.notifyAll();
        }
        String suffix = job.downloadId + "-" + job.seq;
        destroyProcess("vd-" + suffix);
        destroyProcess("vd-info-" + suffix);
        destroyProcess("vd-lrc-" + suffix);
    }

    private static void destroyProcess(String processId) {
        try {
            YoutubeDL.getInstance().destroyProcessById(processId);
        } catch (Exception e) {
            Quiet.note(e);
        }
    }

    /** Pausar: nativo para de ler e retoma com Range; yt-dlp
     *  fica suspenso (SIGSTOP na arvore) ou, sem PID acessivel,
     *  o processo e morto e o retomar usa --continue. Liberta
     *  o lugar da fila para o pendente avancar. */
    public void pauseJob(DownloadJob job) {
        if (job != null && s.network.claim(job)) {
            // Ja parado a espera da ligacao: passa a pausa
            // normal, que so o Retomar acaba.
            s.pausedJobs.persistPaused(job);
            String text = ProgressUtils.pausedText(job);
            DownloadStore.update(s, job.downloadId, text,
                    job.lastPercent, null, null);
            s.notifications.notifyPaused(job, text);
            releasePreparing(job);
            return;
        }
        if (job == null || job.paused || !job.downloading
                || YtDlpService.cancelledTokens.contains(job.token)) return;
        job.paused = true;
        ProgressUtils.resetSpeed(job);
        if (job.executePid != null) {
            java.util.List<Integer> pids = stopProcessTree(job.executePid);
            if (pids != null && !pids.isEmpty()) {
                job.stoppedPids = pids;
            } else {
                // Sem SIGSTOP possivel: matar mantendo os
                // parciais; o s.ytExecutor.execute() espera pelo retomar e
                // re-executa com --continue na mesma pasta.
                job.pauseKilled = true;
                try {
                    YoutubeDL.getInstance()
                            .destroyProcessById(job.executePid);
                } catch (Exception ignored) {
                    Quiet.note(ignored);
                }
            }
        }
        int pausedPct = ProgressUtils.percent(job);
        if (pausedPct >= 0 && job.downloadedBytes > 0) {
            job.lastPercent = pausedPct;
        }
        String pausedText = ProgressUtils.pausedText(job);
        // Snapshot sincrono ANTES de libertar o lugar: se o
        // telemovel reiniciar ja a seguir, o Pausado, a pasta
        // com parciais, o selector e os bytes estao gravados.
        s.pausedJobs.persistPaused(job);
        DownloadStore.update(s, job.downloadId, pausedText,
                job.lastPercent, null, null);
        s.notifications.notifyPaused(job, pausedText);
        // O pendente seguinte avanca ja; quem pausa nao bloqueia
        // ninguem (como quem guarda).
        releasePreparing(job);
        s.notifications.refreshSummaryNotification();
    }

    /** Retomar: com lugar livre acorda ja; cheio, volta a fila
     *  pela sequencia (estado continua «Pausado»). */
    public void resumeJob(DownloadJob job) {
        if (job == null || !job.paused
                || YtDlpService.cancelledTokens.contains(job.token)) return;
        if (job.waitingNetwork) {
            s.network.checkNow();
            return;
        }
        if (job.dormantPaused) {
            // Restaurado depois de reinicio: sem thread viva.
            // Com lugar livre arranca ja sobre os parciais;
            // cheio, entra na fila pela sequencia e o estado
            // continua «Pausado» com a percentagem intacta.
            boolean startNow = false;
            synchronized (s.pendingQueue) {
                if (s.preparingCount < 3 && s.pendingQueue.isEmpty()) {
                    s.preparingCount++;
                    job.slotHeld = true;
                    job.dormantPaused = false;
                    job.paused = false;
                    startNow = true;
                } else if (!job.resumeWaiting) {
                    job.resumeWaiting = true;
                    s.pendingQueue.add(job);
                }
            }
            if (startNow) {
                s.notifications.notifyProgress(job,
                        "A descarregar... " + job.lastPercent + "%"
                                + ProgressUtils.progressBytesText(job),
                        job.lastPercent, false);
                s.executor.execute(() -> s.engine.download(job));
                s.notifications.refreshSummaryNotification();
            } else {
                pumpQueue();
            }
            return;
        }
        synchronized (s.pendingQueue) {
            if (job.slotHeld) {
                // Nao devia acontecer (pausar liberta), mas retoma.
            } else if (s.preparingCount < 3 && s.pendingQueue.isEmpty()) {
                s.preparingCount++;
                job.slotHeld = true;
            } else {
                if (!job.resumeWaiting) {
                    job.resumeWaiting = true;
                    s.pendingQueue.add(job);
                }
                pumpQueue();
                return;
            }
        }
        doResume(job);
    }

    public void doResume(DownloadJob job) {
        job.paused = false;
        ProgressUtils.resetSpeed(job);
        java.util.List<Integer> pids = job.stoppedPids;
        job.stoppedPids = null;
        if (pids != null) {
            for (int pid : pids) {
                try {
                    android.os.Process.sendSignal(pid, 18); // SIGCONT
                } catch (Exception ignored) {
                    Quiet.note(ignored);
                }
            }
        }
        synchronized (job.pauseLock) {
            job.pauseLock.notifyAll();
        }
        if (job.downloading) {
            s.notifications.notifyProgress(job,
                    "A descarregar... " + job.lastPercent + "%"
                            + ProgressUtils.progressBytesText(job),
                    job.lastPercent, false);
        } else {
            // A ligacao caiu ainda a preparar.
            s.notifications.notifyProgress(job, "A preparar",
                    job.lastPercent, true);
        }
        s.notifications.refreshSummaryNotification();
    }

    /** SIGSTOP ao processo yt-dlp e descendentes (ffmpeg).
     *  O PID nao vem da API da biblioteca: le-se por reflexao o
     *  mapa privado idProcessMap. Null se nao der. */
    public java.util.List<Integer> stopProcessTree(String processId) {
        try {
            java.lang.reflect.Field field = YoutubeDL.class
                    .getDeclaredField("idProcessMap");
            field.setAccessible(true);
            java.util.Map<?, ?> map = (java.util.Map<?, ?>) field.get(null);
            Object proc = map == null ? null : map.get(processId);
            if (!(proc instanceof Process)) return null;
            // Process.pid() nao compila com --release 8: reflexao.
            int root;
            try {
                root = ((Number) Process.class.getMethod("pid")
                        .invoke(proc)).intValue();
            } catch (Exception noPidMethod) {
                java.lang.reflect.Field pidField =
                        proc.getClass().getDeclaredField("pid");
                pidField.setAccessible(true);
                root = pidField.getInt(proc);
            }
            if (root <= 0) return null;
            java.util.List<Integer> pids = new java.util.ArrayList<>();
            pids.add(root);
            // Descendentes via /proc/<pid>/stat (campo ppid).
            java.util.Map<Integer, Integer> parents =
                    new java.util.HashMap<>();
            File[] procDirs = new File("/proc").listFiles();
            if (procDirs != null) {
                for (File dir : procDirs) {
                    String name = dir.getName();
                    if (!name.matches("[0-9]+")) continue;
                    try {
                        String stat = new String(java.nio.file.Files
                                .readAllBytes(new File(dir, "stat")
                                        .toPath()),
                                java.nio.charset.StandardCharsets.UTF_8);
                        int close = stat.lastIndexOf(')');
                        String[] rest = stat.substring(close + 2)
                                .split(" ");
                        // rest[0]=state, rest[1]=ppid
                        parents.put(Integer.parseInt(name),
                                Integer.parseInt(rest[1]));
                    } catch (Exception ignored) {
                    }
                }
            }
            boolean grew = true;
            while (grew) {
                grew = false;
                for (java.util.Map.Entry<Integer, Integer> e
                        : parents.entrySet()) {
                    if (pids.contains(e.getValue())
                            && !pids.contains(e.getKey())) {
                        pids.add(e.getKey());
                        grew = true;
                    }
                }
            }
            // Filhos primeiro, pai por ultimo.
            for (int i = pids.size() - 1; i >= 0; i--) {
                android.os.Process.sendSignal(pids.get(i), 19);
            }
            return pids;
        } catch (Exception e) {
            return null;
        }
    }

    /** Espera enquanto pausado (nativo e fallback yt-dlp). */
    public void waitIfPaused(DownloadJob job) throws DownloadCancelledException {
        // Bytes escritos entre o toque em Pausar e a paragem
        // efectiva entram no snapshot (nativo fecha a ligacao
        // aqui; yt-dlp morto espera aqui pelo retomar).
        if (job.paused) s.pausedJobs.persistPaused(job);
        synchronized (job.pauseLock) {
            while (job.paused
                    && !YtDlpService.cancelledTokens.contains(job.token)) {
                try {
                    job.pauseLock.wait(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        if (YtDlpService.cancelledTokens.contains(job.token)) {
            throw new DownloadCancelledException();
        }
    }
}
