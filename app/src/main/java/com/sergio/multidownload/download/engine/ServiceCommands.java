package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.fetch.SizeProbe;

import com.sergio.multidownload.download.fetch.SizeFetcher;
import com.sergio.multidownload.download.fetch.YouTubeQuick;

import com.sergio.multidownload.download.engine.YtDlpService;

import android.app.Service;

import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.services.CookieHelper;
import com.sergio.multidownload.services.YtDlpRuntime;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.utils.LiveInfo;
import com.sergio.multidownload.utils.PlainText;
import com.sergio.multidownload.utils.UrlUtils;
import android.app.Notification;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import com.yausername.youtubedl_android.YoutubeDL;
import java.io.File;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** Comandos recebidos pelo servico (onStartCommand). Extraido de YtDlpService sem mudar comportamento. */
public final class ServiceCommands {
    private final YtDlpService s;
    private final Handler main = new Handler(Looper.getMainLooper());
    // Uma so thread: Pausar e Retomar seguidos ficam por ordem. As
    // playlists, demoradas, nao fazem esperar os botoes.
    private final Executor buttons =
            Executors.newSingleThreadExecutor();
    private final Executor batches = Executors.newCachedThreadPool();

    public ServiceCommands(YtDlpService s) {
        this.s = s;
    }

    public int handle(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if ("restore_paused".equals(action)) {
            return inBackground(buttons,
                    s.pausedJobs::restoreDormantPausedJobs);
        }
        if ("pause".equals(action) || "resume".equals(action)) {
            return inBackground(buttons, () -> pauseOrResume(intent));
        }
        if ("prioritize".equals(action)) {
            return inBackground(buttons, () -> prioritize(intent));
        }
        if ("cancel".equals(action)) {
            return inBackground(buttons, () -> cancel(intent));
        }
        if ("cancel_pending".equals(action)) {
            return inBackground(batches, this::cancelPending);
        }
        if ("playlist".equals(action)) {
            return inBackground(batches, () -> startPlaylist(intent));
        }
        return startDownload(intent);
    }

    /** Obrigatorio em cada startForegroundService: sem
     *  startForeground o Android fecha a app. */
    private void enterForeground() {
        Notification summary = s.notifications.quickForeground();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            s.startForeground(DownloadNotifications.NOTIFICATION_ID, summary,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            s.startForeground(DownloadNotifications.NOTIFICATION_ID, summary);
        }
    }

    private void stopIfIdle() {
        if (s.activeJobs.get() <= 0) {
            s.notifications.stopForegroundAndClearSummary();
            s.stopSelf();
        }
    }

    /** Fora da thread do ecra: parar processos, apagar parciais e
     *  gravar o registo, com um download a correr, deixavam a app
     *  «nao esta a responder». O servico conta com mais um trabalho
     *  ate acabar, para nao parar a meio. */
    private int inBackground(Executor thread, Runnable work) {
        enterForeground();
        s.activeJobs.incrementAndGet();
        thread.execute(() -> {
            try {
                work.run();
                s.notifications.refreshSummaryNotification();
            } catch (RuntimeException failed) {
                Quiet.note(failed);
            } finally {
                s.activeJobs.decrementAndGet();
                // Na thread dos comandos do servico: um download
                // acabado de pedir ja foi contado.
                main.post(this::stopIfIdle);
            }
        });
        return Service.START_NOT_STICKY;
    }

    private void startPlaylist(Intent playlist) {
        org.json.JSONArray items;
        try {
            items = new org.json.JSONArray(
                    playlist.getStringExtra("items"));
        } catch (Exception e) {
            Quiet.note(e);
            return;
        }
        for (int i = 0; i < items.length(); i++) {
            org.json.JSONArray item = items.optJSONArray(i);
            if (item == null) continue;
            Intent one = new Intent(playlist);
            one.removeExtra("items");
            one.putExtra("url", "https://www.youtube.com/watch?v="
                    + item.optString(0));
            one.putExtra("known_title", item.optString(1));
            one.putExtra("known_duration", item.optLong(2));
            startDownload(one);
        }
    }

    /** Do ultimo da fila para o primeiro: nenhum chega a comecar
     *  por se ter cancelado o que estava a frente. */
    private void cancelPending() {
        org.json.JSONArray list = DownloadStore.read(s);
        for (int i = 0; i < list.length(); i++) {
            org.json.JSONObject item = list.optJSONObject(i);
            if (item == null) continue;
            long id = item.optLong("id");
            if (!DownloadStore.statusOf(s, id)
                    .startsWith("Pendente")) continue;
            Intent one = new Intent();
            one.putExtra("cancel_id", id);
            cancel(one);
        }
    }

    private void pauseOrResume(Intent intent) {
        long pauseId = intent.getLongExtra("pause_id", -1);
        DownloadJob job = YtDlpService.jobsById.get(pauseId);
        if (job == null) {
            // Servico/processo novo depois do reinicio:
            // reconstruir dos parciais persistidos, sem
            // duplicar o registo.
            job = s.pausedJobs.restorePausedJob(
                    DownloadStore.item(s, pauseId));
            if (job != null) s.activeJobs.incrementAndGet();
        }
        if ("pause".equals(intent.getAction())) {
            s.queue.pauseJob(job);
        } else {
            s.queue.resumeJob(job);
        }
    }

    private void prioritize(Intent intent) {
        long prioritizeId = intent.getLongExtra("prioritize_id", -1);
        synchronized (s.pendingQueue) {
            DownloadJob found = null;
            for (DownloadJob job : s.pendingQueue) {
                if (job.downloadId == prioritizeId) { found = job; break; }
            }
            if (found != null) {
                // Salta para a frente dos pendentes: e o proximo a
                // preparar, sem duplicar o download nem perder
                // audio/altura/cookies originais.
                s.pendingQueue.remove(found);
                s.pendingQueue.addFirst(found);
            }
        }
        s.queue.pumpQueue();
    }

    private void cancel(Intent intent) {
        long cancelId = intent.getLongExtra("cancel_id", -1);
        String cancelStatus = DownloadStore.statusOf(s, cancelId);
        if (cancelStatus.startsWith("Guardado")
                || cancelStatus.startsWith("Falhou")) {
            // Cancelar tardio (notificacao/menu ja desatualizado):
            // nao transformar um Guardado em Cancelado com o
            // ficheiro na galeria.
            return;
        }
        org.json.JSONObject cancelRecord =
                DownloadStore.item(s, cancelId);
        YtDlpService.cancelledIds.add(cancelId);
        Object token = YtDlpService.currentJobs.get(cancelId);
        if (token != null) YtDlpService.cancelledTokens.add(token);
        // Pausado pode cancelar: acordar a thread parada
        // (nativo a espera, yt-dlp suspenso ou morto a espera
        // do retomar) para ela sair pelo cancelamento.
        DownloadJob cancelJob = YtDlpService.jobsById.get(cancelId);
        if (cancelJob != null && cancelJob.token == token) {
            cancelJob.paused = false;
            java.util.List<Integer> stopped = cancelJob.stoppedPids;
            cancelJob.stoppedPids = null;
            if (stopped != null) {
                for (int pid : stopped) {
                    try {
                        android.os.Process.sendSignal(pid, 18);
                    } catch (Exception ignored) {
                        Quiet.note(ignored);
                    }
                }
            }
            synchronized (cancelJob.pauseLock) {
                cancelJob.pauseLock.notifyAll();
            }
        }
        // Matar tambem metadados e letra deste download; se ainda
        // estiver em fila, o s.engine.download() ve o cancelamento e nao
        // arranca.
        Long seq = YtDlpService.currentSeq.get(cancelId);
        String suffix = seq == null ? "" : "-" + seq;
        for (String pid : new String[] {"vd-" + cancelId + suffix,
                "vd-info-" + cancelId + suffix,
                "vd-lrc-" + cancelId + suffix}) {
            try {
                YoutubeDL.getInstance().destroyProcessById(pid);
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
        }
        s.notifications.updateTerminalStore(cancelId, "Cancelado", 0, null, null);
        s.notifications.cancelJobNotification(cancelJob, cancelId);
        // Cancelado ainda pendente: sai ja da fila (antes ficava
        // la ate um lugar libertar, e um Repetir imediato punha
        // duas execucoes do mesmo id na fila).
        synchronized (s.pendingQueue) {
            java.util.Iterator<DownloadJob> it = s.pendingQueue.iterator();
            while (it.hasNext()) {
                DownloadJob queued = it.next();
                if (queued.downloadId == cancelId
                        && queued.token == token) {
                    it.remove();
                    if (queued.resumeWaiting) {
                        // Thread parada a espera de lugar: ja
                        // foi acordada acima e limpa no finally
                        // dela; decrementar aqui era a dobrar.
                        queued.resumeWaiting = false;
                        break;
                    }
                    if (YtDlpService.currentJobs.remove(cancelId, token)) {
                        YtDlpService.cancelledIds.remove(cancelId);
                        YtDlpService.titles.remove(cancelId);
                        YtDlpService.jobsById.remove(cancelId);
                        if (seq != null) {
                            YtDlpService.currentSeq.remove(cancelId, seq);
                        }
                    }
                    YtDlpService.cancelledTokens.remove(token);
                    // Sem thread que o limpe no fim.
                    if (queued.cookieFile != null) {
                        queued.cookieFile.delete();
                    }
                    s.jobPaths.deleteJobDir(queued.dir);
                    s.activeJobs.decrementAndGet();
                    break;
                }
            }
        }
        // Pausado restaurado cancelado: nao ha thread para
        // limpar no finally, por isso apaga-se ja a pasta
        // com os parciais e desregista-se o job. Sem job
        // vivo (so registo, ex.: boot sem servico), limpa-se
        // a pasta do snapshot/legada na mesma.
        if (cancelJob != null && cancelJob.dormantPaused) {
            synchronized (s.pendingQueue) {
                s.pendingQueue.remove(cancelJob);
            }
            if (cancelJob.cookieFile != null) {
                cancelJob.cookieFile.delete();
            }
            s.jobPaths.deleteJobDir(cancelJob.dir);
            if (YtDlpService.currentJobs.remove(cancelId, cancelJob.token)) {
                YtDlpService.cancelledIds.remove(cancelId);
                YtDlpService.titles.remove(cancelId);
                YtDlpService.currentSeq.remove(cancelId, cancelJob.seq);
            }
            YtDlpService.jobsById.remove(cancelId, cancelJob);
            YtDlpService.cancelledTokens.remove(cancelJob.token);
            s.activeJobs.decrementAndGet();
        } else if (cancelJob == null
                && cancelStatus.startsWith("Pausado")
                && cancelRecord != null) {
            File dir = s.jobPaths.validatedJobDir(cancelRecord
                    .optString("paused_dir", ""));
            if (dir == null) dir = s.jobPaths.findLegacyJobDir(cancelId);
            s.jobPaths.deleteJobDir(dir);
        }
        s.queue.pumpQueue();
    }

    private boolean resumeSamePaused(org.json.JSONArray existingRecords,
            String url, boolean audioOnly, boolean mp3, int maxHeight,
            long clipStartMs, long clipEndMs) {
        // Mesmo download pausado (ex.: depois do reinicio):
        // retomar esse registo/parciais em vez de duplicar.
        for (int i = 0; i < existingRecords.length(); i++) {
            org.json.JSONObject record =
                    existingRecords.optJSONObject(i);
            if (record == null
                    || !record.optString("status", "")
                            .startsWith("Pausado")
                    || !url.equals(record.optString("url", ""))
                    || record.optBoolean("audio") != audioOnly
                    || (audioOnly
                            && record.optBoolean("mp3") != mp3)
                    || (!audioOnly && record.optInt("height", 1080)
                            != maxHeight)
                    || record.optLong("clip_start", 0) != clipStartMs
                    || record.optLong("clip_end", 0) != clipEndMs) {
                continue;
            }
            long pausedId = record.optLong("id", -1);
            DownloadJob pausedJob = YtDlpService.jobsById.get(pausedId);
            if (pausedJob == null) {
                pausedJob = s.pausedJobs.restorePausedJob(record);
                if (pausedJob != null) s.activeJobs.incrementAndGet();
            }
            if (pausedJob != null) {
                s.queue.resumeJob(pausedJob);
                stopIfIdle();
                return true;
            }
            break;
        }
        return false;
    }

    private boolean isAlreadyActive(org.json.JSONArray existingRecords,
            String url, boolean audioOnly, boolean mp3, int maxHeight,
            long clipStartMs, long clipEndMs) {
        // Mesmo download ja activo (mesmo link canonico, tipo e
        // qualidade): nao duplicar registo nem job. Toque duplo
        // no «Baixar» da musica criava dois registos iguais, um
        // deles a falhar com os URLs do outro.
        String newKey = UrlUtils.canonicalSizesKey(url);
        for (int i = 0; i < existingRecords.length(); i++) {
            org.json.JSONObject record =
                    existingRecords.optJSONObject(i);
            if (record == null) continue;
            String status = record.optString("status", "");
            if (status.startsWith("Guardado")
                    || status.startsWith("Falhou")
                    || status.startsWith("Cancelado")
                    || status.startsWith("Pausado")) {
                continue;
            }
            boolean sameAudio = record.has("audio")
                    ? record.optBoolean("audio") == audioOnly
                    : record.optString("detail", "")
                            .startsWith("\u00c1udio") == audioOnly;
            if (!sameAudio
                    || (audioOnly
                            && record.optBoolean("mp3") != mp3)
                    || (!audioOnly
                            && record.optInt("height", 1080)
                                    != maxHeight)
                    || record.optLong("clip_start", 0) != clipStartMs
                    || record.optLong("clip_end", 0) != clipEndMs) {
                continue;
            }
            String oldUrl = record.optString("url", "");
            if (!url.equals(oldUrl)
                    && (newKey == null
                            || !newKey.equals(
                                    UrlUtils.canonicalSizesKey(oldUrl)))) {
                continue;
            }
            if (YtDlpService.jobsById.containsKey(record.optLong("id", -1))) {
                stopIfIdle();
                return true;
            }
        }
        return false;
    }

    private void reuseDialogExtraction(DownloadJob job, String url) {
        // Extraccao do dialogo ainda fresca para este link: o
        // download arranca directo dela, sem «A preparar» longo.
        if (UrlUtils.canonicalSizesKey(url).equals(SizeFetcher.cachedInfoKey)
                && System.currentTimeMillis() - SizeFetcher.cachedInfoAt
                        < SizeFetcher.INFO_MAX_AGE_MS) {
            synchronized (SizeFetcher.INFO_CACHE_LOCK) {
                try {
                    File src = new File(s.getCacheDir(),
                            "vd-info-cache.json");
                    if (src.isFile() && src.length() > 0) {
                        File dest = new File(job.dir, "info.json");
                        java.nio.file.Files.copy(src.toPath(),
                                dest.toPath(),
                                java.nio.file.StandardCopyOption
                                        .REPLACE_EXISTING);
                        job.infoFile = dest;
                        job.infoAt = SizeFetcher.cachedInfoAt;
                    }
                } catch (Exception ignored) {
                    Quiet.note(ignored);
                }
            }
        }
    }

    private static String dialogSelector(String url, boolean audioOnly,
            boolean mp3, int maxHeightArg) {
        // Formatos exactos do dialogo para este link (frescos):
        // segunda/terceira qualidade se foi essa a
        // escolhida, senao a principal; audio M4A o seu. MP3 nao precisa (tamanho
        // vem da duracao, nao da faixa). Calculado ja aqui: o
        // tamanho mostrado nos Recentes so pode vir do cache do
        // dialogo se estes forem mesmo os formatos a descarregar.
        String chosenSelector = null;
        if (UrlUtils.canonicalSizesKey(url).equals(SizeFetcher.selectorKey)
                && System.currentTimeMillis() - SizeFetcher.selectorAt
                        < 15L * 60 * 1000) {
            if (audioOnly && !mp3) {
                chosenSelector = SizeFetcher.selectorAudio;
            } else if (!audioOnly) {
                // Selector do dialogo so serve se for mesmo a
                // qualidade pedida: o maximo (pedido acima do
                // maximo fica satisfeito por ele) ou a segunda.
                // Trecho a 360p com maximo 1080/segunda 720
                // apanhava o selector de 1080: os format_ids
                // sobrepoem-se ao maxHeight no pedido e o
                // spinner nao mandava nada. Sem selector, a
                // escolha generica (metadados/yt-dlp) respeita
                // maxHeight.
                chosenSelector = SizeFetcher.selectorFor(maxHeightArg);
            }
        }
        return chosenSelector;
    }

    /** Tamanho exacto da escolha, quando as sondas do dialogo
     *  ainda estavam a correr no clique. */
    private void fetchChosenSize(DownloadJob jobRef) {
        final String url = jobRef.url;
        final String cookies = jobRef.cookies;
        final long downloadId = jobRef.downloadId;
        final boolean audioOnly = jobRef.audioOnly;
        final boolean mp3 = jobRef.mp3;
        final boolean isClip = jobRef.isClip();
        final int maxHeightArg = jobRef.maxHeight;
        final String keyRef = UrlUtils.canonicalSizesKey(url);
        SizeFetcher.fetchSizes(s, url, cookies,
                (qualities, videoBytes, a, mp3Bytes, complete) -> {
                    if (!complete) return;
                    if (YtDlpService.currentJobs.get(downloadId) != jobRef.token
                            || (!isClip && jobRef.knownSize > 0)
                            || (isClip
                                    && jobRef.clipExpectedBytes > 0)) {
                        return;
                    }
                    // Os selectores actuais tem de ser os desta
                    // escolha; senao o tamanho e de outros
                    // formatos e nao se mostra.
                    if (!mp3) {
                        String nowSelector = audioOnly
                                ? SizeFetcher.selectorAudio
                                : SizeFetcher.selectorFor(
                                        maxHeightArg);
                        if (!keyRef.equals(SizeFetcher.selectorKey)
                                || nowSelector == null
                                || !nowSelector.equals(
                                        jobRef.formatSelector)) {
                            return;
                        }
                    }
                    long chosenBytes = audioOnly
                            ? (mp3 ? mp3Bytes : a)
                            : SizeFetcher.cachedBytesFor(
                                    maxHeightArg);
                    if (chosenBytes <= 0) return;
                    if (isClip) {
                        // So o esperado do trecho
                        // (proporcao do inteiro desta
                        // escolha); duracao do inteiro do
                        // intent/cache, nunca a do trecho
                        // que os metadados gravam no registo.
                        long fullDuration =
                                jobRef.knownDuration > 0
                                        ? jobRef.knownDuration
                                        : SizeFetcher
                                                .durationSecondsFor(
                                                        jobRef.url);
                        if (fullDuration > 0) {
                            jobRef.clipExpectedBytes =
                                    Math.max(1, chosenBytes
                                            * Math.max(1, Math.round(
                                                    jobRef.clipDurationMs()
                                                            / 1000.0))
                                            / fullDuration);
                        }
                        return;
                    }
                    jobRef.knownSize = chosenBytes;
                    long dur = jobRef.knownDuration > 0
                            ? jobRef.knownDuration
                            : DownloadStore.durationOf(s,
                                    downloadId);
                    String detail = (audioOnly ? "Áudio" : "Vídeo")
                            + " · " + FormatUtils.formatSize(chosenBytes)
                            + (dur > 0 ? " · "
                                    + FormatUtils.formatDuration(dur) : "");
                    DownloadStore.setKnownMetadata(s,
                            downloadId, null, dur, detail);
                });
    }

    // Uma playlist pode por dezenas de uma vez.
    private static final java.util.concurrent.ExecutorService QUICK =
            java.util.concurrent.Executors.newFixedThreadPool(3);

    /** YouTube: titulo, duracao e tamanho no cartao dos Recentes sem
     *  esperar pelo yt-dlp. So mostra; job.knownSize continua a vir
     *  dos formatos que o download usa mesmo. */
    private void showQuickSize(DownloadJob job) {
        if (job.isClip() || job.knownSize > 0
                || !UrlUtils.isYouTubeUrl(job.url)) return;
        QUICK.execute(() -> {
            if (!quickStillNeeded(job)) return;
            YouTubeQuick quick = YouTubeQuick.get(job.url);
            if (quick == null) return;
            showQuickSize(job, quick);
            // So o audio leva a capa dentro; o video ja esta certo.
            if (quick.bytesFor(job.audioOnly, job.mp3,
                    job.maxHeight) > 0) return;
            quick.complete(job.url);
            showQuickSize(job, quick);
        });
    }

    private static boolean quickStillNeeded(DownloadJob job) {
        return job.knownSize <= 0 && !job.notificationTerminal
                && YtDlpService.currentJobs.get(job.downloadId)
                        == job.token
                && !YtDlpService.cancelledTokens.contains(job.token);
    }

    private void showQuickSize(DownloadJob job, YouTubeQuick quick) {
        if (!quickStillNeeded(job)) return;
        long size = quick.bytesFor(job.audioOnly, job.mp3,
                job.maxHeight);
        String detail = (job.audioOnly ? "Áudio" : "Vídeo") + " · "
                + (size > 0 ? FormatUtils.formatSize(size)
                        : "a obter tamanho...")
                + " · " + FormatUtils.formatDuration(quick.duration);
        boolean titled = job.knownTitle != null
                && !job.knownTitle.isEmpty();
        if (!titled && !quick.title.isEmpty()) {
            YtDlpService.titles.putIfAbsent(job.downloadId, quick.title);
        }
        DownloadStore.setKnownMetadata(s, job.downloadId,
                titled ? null : quick.title, quick.duration, detail);
    }

    private void startMetadata(DownloadJob job) {
        final String url = job.url;
        final boolean audioOnly = job.audioOnly;
        job.metadataStarted = true;
        new Thread(() -> {
            try {
                try {
                    YtDlpRuntime.ensureInit(s);
                } catch (Exception ignored) {
                    Quiet.note(ignored);
                }
                // Dialogo ainda a extrair este link: esperar
                // por essa extraccao (fetchMetadata le-a do
                // cache) em vez de lancar outra a competir
                // por CPU/rede com ela e com o download.
                String key = UrlUtils.canonicalSizesKey(url);
                long waitUntil = System.currentTimeMillis() + 15000;
                while (key != null && SizeFetcher.isInFlight(key)
                        && !key.equals(SizeFetcher.cachedInfoKey)
                        && System.currentTimeMillis() < waitUntil
                        && !YtDlpService.cancelledTokens.contains(job.token)) {
                    try { Thread.sleep(200); }
                    catch (InterruptedException e) { break; }
                }
                s.metadata.fetchMetadata(job);
            } finally {
                // Metadados falharam/sem titulo na extraccao:
                // LRCLIB pelo titulo conhecido na mesma.
                if (audioOnly && !job.isClip()
                        && com.sergio.multidownload.lyrics.LyricsSource
                                .mayHaveLyrics(job.url)
                        && job.lrclibThread == null
                        && job.knownTitle != null
                        && !job.knownTitle.isEmpty()
                        && !YtDlpService.cancelledTokens.contains(job.token)) {
                    Thread lrclib = new Thread(() ->
                            s.lyrics().fetchLrclib(job.dir,
                                    job.knownTitle, "", "",
                                    job.knownDuration));
                    job.lrclibThread = lrclib;
                    lrclib.start();
                }
                job.metadataDone.countDown();
            }
        }).start();
    }

    private int startDownload(Intent intent) {
        String url = intent == null ? null : intent.getStringExtra("url");
        String cookies = intent == null ? null : intent.getStringExtra("cookies");
        if ((cookies == null || cookies.trim().isEmpty())
                && url != null) {
            cookies = CookieHelper.sessionCookies(url);
        }
        boolean audioOnly = intent != null && intent.getBooleanExtra("audio", false);
        boolean mp3 = audioOnly && intent != null
                && intent.getBooleanExtra("mp3", false);
        long clipStartMs = intent == null ? 0
                : Math.max(0, intent.getLongExtra("clip_start", 0));
        long clipEndMs = intent == null ? 0
                : Math.max(0, intent.getLongExtra("clip_end", 0));
        if (clipEndMs <= clipStartMs) {
            clipStartMs = 0;
            clipEndMs = 0;
        }
        enterForeground();
        if (url == null) {
            stopIfIdle();
            return Service.START_NOT_STICKY;
        }
        int maxHeightArg = intent.getIntExtra("height", 1080);
        org.json.JSONArray existingRecords = DownloadStore.read(s);
        if (resumeSamePaused(existingRecords, url, audioOnly, mp3,
                        maxHeightArg, clipStartMs, clipEndMs)
                || isAlreadyActive(existingRecords, url, audioOnly, mp3,
                        maxHeightArg, clipStartMs, clipEndMs)) {
            return Service.START_NOT_STICKY;
        }
        long downloadId = DownloadStore.add(s, url, audioOnly,
                maxHeightArg, mp3, clipStartMs, clipEndMs);
        YtDlpService.cancelledIds.remove(downloadId);
        String knownTitle = intent.getStringExtra("known_title");
        long knownDuration = intent.getLongExtra("known_duration", 0);
        // Metadados ja obtidos para o dialogo de opcoes: reutilizar
        // em vez de consultar o yt-dlp outra vez.
        if ((knownTitle == null || knownTitle.isEmpty())
                && (UrlUtils.canonicalSizesKey(url).equals(SizeFetcher.cachedUrl)
                        || UrlUtils.canonicalSizesKey(url).equals(SizeFetcher.cachedInfoKey))
                && SizeFetcher.cachedTitle != null
                && !SizeFetcher.cachedTitle.isEmpty()) {
            knownTitle = SizeFetcher.cachedTitle;
            if (SizeFetcher.cachedDuration > 0) {
                knownDuration = SizeFetcher.cachedDuration;
            }
        }
        knownTitle = PlainText.of(knownTitle);
        if (knownDuration <= 0 && clipEndMs > clipStartMs) {
            // Trecho sem duracao no intent (Repetir antigo):
            // o decorrido conhecido do dialogo ancora a
            // janela de fragments da live.
            knownDuration = SizeFetcher.durationSecondsFor(url);
        }
        String chosenSelector = dialogSelector(url, audioOnly, mp3,
                maxHeightArg);
        long knownSize = 0;
        boolean isClip = clipEndMs > clipStartMs && clipEndMs > 0;
        {
            if (knownTitle != null && !knownTitle.isEmpty()) {
                YtDlpService.titles.put(downloadId, knownTitle);
            }
            // Tamanho desde o inicio tambem no video: os tamanhos do
            // dialogo estao em cache para este link. Sem isto o
            // detalhe do video nunca tinha tamanho (os metadados sao
            // saltados quando o titulo ja e conhecido). So com os
            // format_ids escolhidos fixos (chosenSelector) ou MP3:
            // sem isso o download generico podia escolher outros
            // formatos e o numero corrigia no fim (92,1 -> 76,4 MB).
            // Sem estimativas (M4A duracao x 20 KB/s saiu): tamanho
            // incerto nao se mostra ate ser exacto ou final.
            boolean cacheThis = UrlUtils.canonicalSizesKey(url).equals(SizeFetcher.cachedUrl);
            long clipSeconds = isClip
                    ? Math.max(1, Math.round(
                            (clipEndMs - clipStartMs) / 1000.0)) : 0;
            // Trecho: o tamanho do dialogo e do video inteiro,
            // nunca se mostra para o trecho (numero errado). So
            // o MP3 tem tamanho pela duracao do trecho + capa,
            // como nos outros MP3.
            knownSize = isClip
                    ? (mp3 ? SizeProbe.mp3FinalSize(clipSeconds,
                                    intent.getStringExtra(
                                            "known_thumb"), 0)
                            : 0)
                    : audioOnly
                    ? (mp3 ? (cacheThis && SizeFetcher.cachedMp3Bytes > 0
                                    ? SizeFetcher.cachedMp3Bytes
                                    // Musica: duracao/capa ja conhecidas
                                    // dao o tamanho MP3 desde o inicio,
                                    // sem fetchSizes extra a competir.
                                    : SizeProbe.mp3FinalSize(knownDuration,
                                            intent.getStringExtra(
                                                    "known_thumb"), 0))
                            : (cacheThis && chosenSelector != null
                                    && !chosenSelector.isEmpty()
                                    ? SizeFetcher.cachedAudioBytes : 0))
                    : (cacheThis && chosenSelector != null
                            && !chosenSelector.isEmpty()
                            ? SizeFetcher.cachedBytesFor(maxHeightArg)
                            : 0);
            // Tamanho e essencial nos Recentes desde Pendente/
            // A preparar: exacto se ja conhecido, senao
            // «a obter tamanho...» (nunca omitido, como no
            // «Audio \u00b7 6:21» da musica). Os metadados em
            // paralelo substituem pelo numero exacto.
            String detail = (audioOnly ? "Áudio" : "Vídeo")
                    + (isClip ? " · trecho "
                                    + FormatUtils.clipTimeLabel(clipStartMs)
                                    + "–" + FormatUtils.clipTimeLabel(clipEndMs)
                            : "")
                    + (knownSize > 0 ? " · " + FormatUtils.formatSize(knownSize)
                            : " · a obter tamanho...")
                    + (isClip ? " · " + FormatUtils.formatDuration(clipSeconds)
                            : knownDuration > 0
                                    ? " · " + FormatUtils.formatDuration(knownDuration)
                                    : "");
            DownloadStore.setKnownMetadata(s, downloadId, knownTitle,
                    knownDuration, detail);
        }
        String knownThumb = intent.getStringExtra("known_thumb");
        Thread knownThumbThread = null;
        if ((knownThumb == null || knownThumb.isEmpty())
                && UrlUtils.canonicalSizesKey(url).equals(SizeFetcher.cachedUrl)) {
            knownThumb = SizeFetcher.cachedThumb;
        }
        if (knownThumb != null && !knownThumb.isEmpty()) {
            // Capa já conhecida da pesquisa: descarrega-a já, em
            // paralelo, sem esperar pelos metadados do yt-dlp.
            // thumbStarted evita os metadados a descarregarem
            // outra vez (dados moveis a toa).
            final String thumbUrl = knownThumb;
            knownThumbThread = new Thread(
                    () -> s.metadata.downloadThumb(thumbUrl, downloadId));
            knownThumbThread.start();
        }
        s.activeJobs.incrementAndGet();
        final Object jobToken = new Object();
        YtDlpService.currentJobs.put(downloadId, jobToken);
        DownloadJob job = new DownloadJob();
        job.url = url;
        job.cookies = cookies;
        job.downloadId = downloadId;
        job.audioOnly = audioOnly;
        job.mp3 = mp3;
        job.clipStartMs = clipStartMs;
        job.clipEndMs = clipEndMs;
        job.maxHeight = maxHeightArg;
        job.formatSelector = chosenSelector;
        job.knownSize = knownSize;
        // So este caso mostra a fase do «A preparar»:
        // trecho de live do Facebook ja confirmada no
        // dialogo/cache. Se so a extraccao da reserva a
        // confirmar, DashManifestClipDownloader marca-o.
        job.facebookLiveClip = isClip
                && com.sergio.multidownload.download.facebook
                        .FacebookFallback.isFacebookUrl(url)
                && (intent.getBooleanExtra("live_clip", false)
                        || LiveInfo.isLive(url)
                        || com.sergio.multidownload
                                .download.clip.LiveStreamCache
                                .hasFresh(url));
        if (isClip) {
            // Final esperado do trecho desde o arranque, para
            // d_size/f_size · velocidade · faltam ~ETA: o
            // inteiro em cache DESTA escolha (audio o seu,
            // segunda qualidade a sua — antes ia sempre o
            // video principal) x trecho/duracao. Duracao
            // tambem do cache do dialogo se o intent nao a
            // trouxe. Sem cache, os metadados/sondas abaixo
            // preenchem; knownSize continua sem o inteiro.
            boolean cacheThis = UrlUtils.canonicalSizesKey(url)
                    .equals(SizeFetcher.cachedUrl);
            long fullDuration = knownDuration > 0
                    ? knownDuration
                    : SizeFetcher.durationSecondsFor(url);
            // So o inteiro da qualidade pedida (maximo se o
            // pedido o alcanca, segunda se e essa); trecho a
            // 360p nao herda o esperado de 1080 — sem inteiro
            // desta qualidade, os metadados preenchem o
            // esperado a partir dos formatos escolhidos.
            long fullBytes = mp3 ? knownSize
                    : !cacheThis ? 0
                    : audioOnly ? SizeFetcher.cachedAudioBytes
                    : SizeFetcher.cachedBytesFor(maxHeightArg);
            if (mp3 && knownSize > 0) {
                job.clipExpectedBytes = knownSize;
            } else if (fullBytes > 0 && fullDuration > 0) {
                job.clipExpectedBytes = Math.max(1,
                        fullBytes * Math.max(1, Math.round(
                                        (clipEndMs - clipStartMs)
                                                / 1000.0))
                                / fullDuration);
            }
        }
        job.thumbStarted = knownThumb != null && !knownThumb.isEmpty();
        job.thumbThread = knownThumbThread;
        job.thumbUrl = knownThumb;
        job.knownTitle = knownTitle;
        job.knownDuration = knownDuration;
        job.token = jobToken;
        // Clicou ainda com «a obter tamanho...» (format_ids ja
        // fixos, sondas a correr): quando os tamanhos exactos
        // chegarem, o detalhe passa a mostrar o desta escolha.
        // Sem selector fixo nao se mostra tamanho do dialogo: o
        // download generico pode escolher outros formatos.
        // Trecho sem esperado tambem entra (so para o
        // clipExpectedBytes do progresso; o detalhe do trecho
        // continua sem o tamanho do inteiro).
        // Trecho de live nao: isto lancava fetchSizes
        // (extraccao+sondas) a competir com o arranque
        // dos segmentos so para o esperado do progresso,
        // que na live vem das partes/bandwidth
        // (LiveProgress) -- prioridade e o primeiro byte,
        // como no prototipo dele, onde nada mais corria.
        boolean liveClipSizes = isClip
                && (LiveInfo.isLive(url)
                        || com.sergio.multidownload
                                .download.clip.LiveStreamCache
                                .hasFresh(url));
        if (!liveClipSizes
                && (knownSize <= 0 && !isClip
                        || isClip && !mp3
                                && job.clipExpectedBytes <= 0)
                && (mp3 || (chosenSelector != null
                        && !chosenSelector.isEmpty()))) {
            fetchChosenSize(job);
        }
        job.knownTitle = knownTitle;
        job.knownDuration = knownDuration;
        job.token = jobToken;
        job.seq = YtDlpService.SEQ.incrementAndGet();
        YtDlpService.currentSeq.put(downloadId, job.seq);
        YtDlpService.jobsById.put(downloadId, job);
        if (StoragePaths.hasAccess()) showQuickSize(job);
        // MultiDownloader/.private/downloads: os parciais de um
        // pausado sobrevivem ao reinicio, fora dos dados internos.
        job.dir = new File(s.jobPaths.downloadsRoot(),
                "dl-" + downloadId + "-" + job.seq);
        if (!job.dir.exists()) job.dir.mkdirs();
        if (audioOnly) s.lyrics().cleanStaleLyrics(job.dir);
        job.cookieFile = s.writeCookies(url, cookies,
                downloadId + "-" + job.seq);
        reuseDialogExtraction(job, url);
        // Pendentes buscam os metadados enquanto esperam, com os
        // cookies da sessao e na pasta propria do s.engine.download (a letra
        // LRCLIB fica la pronta); uma so busca, nao se repete quando
        // o download arranca. SEMPRE, mesmo com titulo conhecido
        // (musica/dialogo): era saltar isto que deixava os
        // Recentes sem tamanho («Audio \u00b7 6:21») ate ao fim.
        // A extraccao e reutilizada pelo s.engine.download (info.json +
        // formatSelector exacto), nao e trabalho duplicado.
        if (!StoragePaths.hasAccess()) {
            // Sem autorizacao o download falha ja no inicio:
            // nao gastar dados em metadados/extraccao antes.
            job.metadataDone.countDown();
        } else {
            // Trecho de live: prioridade e iniciar o
            // download. Metadados nao nascem aqui a
            // competir (extraccao/sondas/capa) com o
            // arranque dos segmentos: ficam adiados e o
            // motor arranca-os em paralelo depois do
            // primeiro byte (ou se a via directa falhar e
            // a reserva precisar da extraccao).
            boolean liveClip = job.isClip()
                    && (intent.getBooleanExtra("live_clip", false)
                            || LiveInfo.isLive(url)
                            || com.sergio.multidownload
                                    .download.clip.LiveStreamCache
                                    .hasFresh(url));
            Runnable metadataStarter = () -> startMetadata(job);
            if ("playlist".equals(intent.getAction())) {
                // Dezenas de extraccoes ao mesmo tempo paravam o
                // telemovel: cada um busca as suas quando chegar a
                // sua vez.
                job.metadataStarter = metadataStarter;
            } else if (liveClip) {
                job.metadataStarter = metadataStarter;
                android.util.Log.i("MultiDownloader",
                        "trecho live: metadados adiados "
                                + "para depois do primeiro byte");
            } else {
                metadataStarter.run();
            }
        }
        synchronized (s.pendingQueue) {
            s.pendingQueue.add(job);
        }
        s.queue.pumpQueue();
        s.notifications.refreshSummaryNotification();
        return Service.START_NOT_STICKY;
    }
}
