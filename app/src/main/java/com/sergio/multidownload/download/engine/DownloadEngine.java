package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.facebook.FacebookFallback;
import com.sergio.multidownload.download.subtitle.VideoSubtitles;

import com.sergio.multidownload.download.fetch.LinkResolver;

import com.sergio.multidownload.download.fetch.MetadataFetcher;

import com.sergio.multidownload.download.engine.YtDlpService;

import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.services.CookieHelper;
import com.sergio.multidownload.services.YtDlpRuntime;
import com.sergio.multidownload.utils.DownloadErrors;
import com.sergio.multidownload.utils.DownloadLog;
import com.sergio.multidownload.utils.FileUtils;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.utils.LiveInfo;
import com.sergio.multidownload.utils.ProgressUtils;
import com.sergio.multidownload.utils.UrlUtils;
import android.os.Environment;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import java.io.File;

/** O download em si (preparar, descarregar, guardar). Extraido de YtDlpService sem mudar comportamento. */
public final class DownloadEngine {
    private final YtDlpService s;

    public DownloadEngine(YtDlpService s) {
        this.s = s;
    }

    /** 416: o .part esta completo ou maior que o formato;
     *  qualquer retry na mesma pasta com --continue repete
     *  o erro (era o Falhou do cartao: todos os retries
     *  reutilizavam os mesmos parciais). Apagar os .part
     *  antes de repetir, para recomecar limpo. */
    private static void purgePartialsIfRange(File dir,
            Exception... errors) {
        for (Exception e : errors) {
            if (DownloadErrors.isRangeError(e)) {
                FileUtils.deletePartials(dir);
                return;
            }
        }
    }

    /** Facebook em rede onde a app oficial funciona mas a
     *  web nao chega (Errno 101 em www): rota alternativa
     *  automatica, so depois de a normal falhar por rede.
     *  --force-ipv4 no original e nos hosts oficiais m/web,
     *  depois o ficheiro directo fbcdn resolvido via
     *  graph/b-graph/plugins/paginas oficiais. True se
     *  descarregou; false cai para os retries normais. */
    private boolean tryFacebookFallback(DownloadJob job, File dir,
            File cookieFile, Runnable startLyrics) {
        s.notifications.notifyPreparingPhase(job,
                "a tentar outra rota");
        java.util.List<String> attempts = new java.util.ArrayList<>();
        attempts.add(job.url);
        for (String alt : FacebookFallback.alternateUrls(job.url)) {
            String host = LinkResolver.hostOf(alt);
            if (host.startsWith("m.") || host.startsWith("web.")) {
                attempts.add(alt);
            }
        }
        for (String attempt : attempts) {
            if (YtDlpService.cancelledTokens.contains(job.token)) {
                return false;
            }
            try {
                YoutubeDLRequest request = s.requestBuilder.applyClip(
                        s.requestBuilder.buildRequest(attempt, dir,
                                job.audioOnly, job.maxHeight, null,
                                false, job.mp3,
                                job.facebookLiveClip
                                        ? RequestBuilder
                                                .liveClipFallbackSelector(job)
                                        : null,
                                job.downloadId, true), job);
                request.addOption("--force-ipv4");
                if (cookieFile != null) {
                    request.addOption("--cookies",
                            cookieFile.getAbsolutePath());
                }
                s.ytExecutor.execute(request, job, startLyrics);
                return true;
            } catch (Exception ignored) {
                if (YtDlpService.cancelledTokens.contains(job.token)) {
                    return false;
                }
            }
        }
        if (YtDlpService.cancelledTokens.contains(job.token)) {
            return false;
        }
        String media = FacebookFallback.resolveFbcdnMedia(s, job.url);
        if (media == null) return false;
        try {
            YoutubeDLRequest request = s.requestBuilder.applyClip(
                    s.requestBuilder.buildRequest(media, dir,
                            job.audioOnly, job.maxHeight, null,
                            false, job.mp3,
                            job.facebookLiveClip
                                    ? RequestBuilder
                                            .liveClipFallbackSelector(job)
                                    : null,
                            job.downloadId, true), job);
            request.addOption("--force-ipv4");
            s.ytExecutor.execute(request, job, startLyrics);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    public void download(DownloadJob job) {
        final String url = job.url;
        long downloadId = job.downloadId;
        boolean audioOnly = job.audioOnly;
        int maxHeight = job.maxHeight;
        String knownTitle = job.knownTitle;
        long knownDuration = job.knownDuration;
        Object jobToken = job.token;
        File tempDir = job.dir;
        boolean keepPartials = false;
        try {
            if (YtDlpService.cancelledTokens.contains(jobToken)) {
                throw new DownloadCancelledException();
            }
            if (job.restored) {
                // Retomar arrancou: snapshot ja nao e preciso
                // (pausar outra vez grava um novo com os bytes
                // actuais). Percentagem/bytes ficam no job.
                DownloadStore.clearPausedSnapshot(s, downloadId);
            }
            // Downloads em paralelo: inicializar/atualizar o yt-dlp
            // uma so vez de cada vez, senao um atualiza enquanto outro
            // ja esta a executar.
            job.t0 = System.currentTimeMillis();
            DownloadLog.phaseLog(job, "inicio");
            // Sem actualizacao diaria aqui: prendia o download (e
            // todos atras do YtDlpRuntime.INIT_LOCK) minutos em rede fraca.
            // Corre em fundo no pre-aquecimento/fim de downloads.
            // Pasta final na raiz exige todo o armazenamento
            // (pacote novo comeca sem a permissao): falhar ja,
            // antes de gastar dados, nao no «A guardar» no fim.
            if (!StoragePaths.hasAccess()) {
                // Retomar sem autorizacao nao pode apagar os
                // parciais no finally: volta a Pausado intacto.
                keepPartials = job.restored
                        || FileUtils.partialBytes(job.dir) > 0;
                throw new Exception("Falta deixares-me aceder aos "
                        + "ficheiros do telemóvel. Abre a app, "
                        + "autoriza e toca em Repetir.");
            }
            s.network.waitForNetwork(job);
            // Trecho de live com stream do dialogo: o
            // primeiro byte nao espera por init do
            // yt-dlp/FFmpeg nem por reler a sessao -- no
            // prototipo dele o DownloadService pedia
            // segmentos logo no onStartCommand, com a
            // inicializacao ja feita no dialogo. Aqui o
            // init corre em fundo, em paralelo com os
            // segmentos (so e preciso no remux/reserva/
            // metadados, que esperam por ele no cadeado);
            // reler cookies fica para a reserva, que e
            // quem extrai (a via directa usa os do intent
            // e URLs assinados).
            boolean directLiveEligible = job.isClip()
                    && !job.restored
                    && (job.facebookLiveClip
                            || LiveInfo.isLive(url)
                            || com.sergio.multidownload
                                    .download.clip.LiveStreamCache
                                    .hasFresh(url));
            if (directLiveEligible) {
                Thread initThread = new Thread(() -> {
                    try {
                        YtDlpRuntime.ensureInit(s);
                    } catch (Exception ignored) {
                        Quiet.note(ignored);
                    }
                });
                initThread.setDaemon(true);
                initThread.start();
            } else {
                YtDlpRuntime.ensureInit(s);
                DownloadLog.phaseLog(job, "init");
                s.refreshJobCookies(job);
            }
            // Cancelado enquanto esperava pelo YtDlpRuntime.INIT_LOCK (outro
            // download ou a atualizacao diaria): sem re-verificar
            // aqui, descarregava o ficheiro inteiro na mesma e o
            // pendente atras nao avancava.
            if (YtDlpService.cancelledTokens.contains(jobToken)) {
                throw new DownloadCancelledException();
            }
            File dir = job.dir;
            if (!dir.exists()) dir.mkdirs();
            File cookieFile = job.cookieFile;
            // A letra so arranca ao primeiro byte: antes era uma
            // terceira extraccao a competir durante o «A preparar»,
            // e ela so e precisa no «A guardar». Com o JSON ja
            // extraido, nem sequer volta a extrair.
            final VideoSubtitles subtitles =
                    new VideoSubtitles(s, job);
            final Thread[] lyricsBox = new Thread[1];
            final boolean[] lyricsStarted = {false};
            Runnable startLyrics = () -> {
                if (!job.firstByteLogged) {
                    job.firstByteLogged = true;
                    DownloadLog.phaseLog(job, "primeiro-byte");
                    // Primeiro byte ja ca: so agora os
                    // metadados do trecho de live arrancam,
                    // em paralelo com o download.
                    job.startDeferredMetadata();
                }
                subtitles.start();
                synchronized (lyricsStarted) {
                    if (!audioOnly || job.isClip()
                            || !com.sergio.multidownload.lyrics
                                    .LyricsSource.mayHaveLyrics(url)
                            || lyricsStarted[0]) return;
                    lyricsStarted[0] = true;
                }
                Thread t = new Thread(() -> {
                    // Os metadados dizem se ha legendas originais;
                    // sem eles fica so o LRCLIB.
                    try {
                        job.metadataDone.await(8,
                                java.util.concurrent.TimeUnit.SECONDS);
                    } catch (InterruptedException stopped) {
                        return;
                    }
                    s.lyrics().fetchLyrics(url, dir, "lyrics-temp",
                            job.cookieFile,
                            downloadId + "-" + job.seq,
                            s.metadata.usableInfo(job));
                });
                lyricsBox[0] = t;
                t.start();
            };
            // Trecho de live pelo stream ja obtido no
            // dialogo (LiveStreamCache): primeiro byte logo,
            // sem espera por metadados nem extraccao -- o
            // arranque do DownloadService do Sergio, que
            // recebia URL+cabecalhos do ClipDialog e pedia
            // segmentos de imediato. Era a espera abaixo
            // (ate 8 s) + re-extraccao + torneio de vias com
            // extraccoes frescas que fazia o «A preparar»
            // longo. Falha aqui cai para o caminho normal
            // intacto logo abaixo.
            boolean directLiveDone = false;
            if (job.isClip() && !job.restored
                    && !LiveInfo.isLive(url)
                    && !com.sergio.multidownload
                            .download.clip.LiveStreamCache
                            .hasFresh(url)) {
                android.util.Log.i("MultiDownloader",
                        "trecho sem stream fresco do dialogo, "
                                + "caminho normal: " + url);
            }
            if (directLiveEligible) {
                DownloadLog.phaseLog(job, "directo-inicio");
                if (job.facebookLiveClip) {
                    s.notifications.notifyPreparingPhase(job,
                            "a abrir pelo diálogo");
                } else {
                    s.notifications.notifyProgress(job,
                            "A preparar", 0, true);
                }
                try {
                    directLiveDone = s.clipDownloader
                            .tryDirectLive(job, startLyrics);
                } catch (DownloadCancelledException ce) {
                    throw ce;
                } catch (Throwable directFail) {
                    if (YtDlpService.cancelledTokens
                            .contains(jobToken)) {
                        throw new DownloadCancelledException();
                    }
                    android.util.Log.i("MultiDownloader",
                            "trecho live directo falhou, "
                                    + "caminho normal: "
                                    + directFail);
                    job.downloadedBytes = 0;
                    job.downloading = false;
                    ProgressUtils.resetSpeed(job);
                }
            }
            if (!directLiveDone) {
            if (directLiveEligible) {
                // A reserva extrai: init (ja a correr em
                // fundo desde o arranque directo) e sessao
                // relida agora, antes dos metadados.
                s.notifications.notifyPreparingPhase(job,
                        "a obter dados da live");
                YtDlpRuntime.ensureInit(s);
                DownloadLog.phaseLog(job, "init");
                s.refreshJobCookies(job);
                if (YtDlpService.cancelledTokens
                        .contains(jobToken)) {
                    throw new DownloadCancelledException();
                }
            }
            // Via directa sem stream/falhou: a reserva
            // precisa da extraccao, arrancar ja os
            // metadados adiados (nao esperar pelo fim do
            // download para titulo/capa entrarem).
            job.startDeferredMetadata();
            waitForMetadata(job);
            DownloadLog.phaseLog(job, "metadados");
            Attempt attempt = new Attempt();
            attempt.infoFile = s.metadata.usableInfo(job);
            if (attempt.infoFile == null
                    && (job.restored || job.infoFile != null)) {
                // Info expirada (fila longa de pendentes, pausa ou
                // reinicio): re-extrair URLs novos antes de
                // arrancar, mantendo os parciais na mesma pasta
                // para Range/--continue. Reutilizar a antiga era
                // descarregar ate ao 403.
                s.notifications.notifyProgress(job, "A preparar",
                        job.restored ? job.lastPercent : 0, true);
                s.notifications.notifyPreparingPhase(job,
                        "a atualizar dados");
                attempt.refresh(s, job);
                if (YtDlpService.cancelledTokens.contains(jobToken)) {
                    throw new DownloadCancelledException();
                }
            }
            s.notifications.notifyProgress(job, "A preparar",
                    job.restored ? job.lastPercent : 0, true);
            try {
                firstAttempt(job, attempt, dir, cookieFile, startLyrics);
            } catch (LiveClipException live) {
                throw live;
            } catch (Exception first) {
                job.firstError = first;
                retryAfterFailure(job, first, attempt.infoFile, dir,
                        startLyrics);
            }
            } // fim caminho normal (saltado se directo deu)
            // Ficheiro tao pequeno que nenhum progresso >0 chegou:
            // a letra arranca na mesma antes do «A guardar».
            startLyrics.run();
            Thread lyricsThread = lyricsBox[0];
            File newest = newestMedia(dir);
            if (YtDlpService.cancelledTokens.contains(jobToken)) {
                throw new DownloadCancelledException();
            }
            if (newest == null) {
                throw new Exception("O descarregador terminou sem produzir "
                        + "ficheiro. Tenta outra vez.");
            }
            // Entrou em «A guardar» ja: liberta o lugar para o
            // pendente seguinte entrar em «A preparar». Antes a
            // espera pela letra (ate 15 s) vinha primeiro, com o
            // estado ainda em «A descarregar» 100% e o pendente
            // preso atras, contra a regra do Sergio.
            s.notifications.notifyProgress(job, "A guardar...", 100, true);
            s.queue.releasePreparing(job);
            // Orcamento total de espera pela letra: 15 s desde o fim
            // do download, nao 15+15+fallback a prender o lugar.
            DownloadLog.phaseLog(job, "download-fim");
            long lyricsDeadline = System.currentTimeMillis() + 15000;
            if (lyricsThread != null) {
                try {
                    lyricsThread.join(Math.max(1,
                            lyricsDeadline - System.currentTimeMillis()));
                } catch (Exception ignored) { }
                if (lyricsThread.isAlive()) {
                    // Prazo esgotado: matar o processo da letra
                    // para nao competir com o proximo download.
                    try {
                        YoutubeDL.getInstance().destroyProcessById(
                                "vd-lrc-" + downloadId + "-" + job.seq);
                    } catch (Exception ignored) {
                        Quiet.note(ignored);
                    }
                }
            }
            DownloadLog.phaseLog(job, "letra-espera");
            if (YtDlpService.cancelledTokens.contains(jobToken)) {
                throw new DownloadCancelledException();
            }
            s.coverHelper.saveThumbnail(dir, newest, downloadId);
            if (YtDlpService.cancelledTokens.contains(jobToken)) {
                throw new DownloadCancelledException();
            }
            if (audioOnly) {
                // Capa HQ + titulo/artista DENTRO do ficheiro
                // (M4A nativo vinha sem nada: so os Recentes
                // tinham capa, o gestor/Samsung nao). Antes da
                // copia, para o tamanho final ja a incluir.
                s.coverHelper.embedAudioCover(job, newest, knownTitle);
            }
            if (YtDlpService.cancelledTokens.contains(jobToken)) {
                throw new DownloadCancelledException();
            }
            // Depois da capa e antes do tamanho final, que ja as
            // inclui. So espera se o video tiver legendas.
            subtitles.addTo(newest,
                    System.currentTimeMillis() + 30000);
            DownloadLog.phaseLog(job, "legendas");
            if (YtDlpService.cancelledTokens.contains(jobToken)) {
                throw new DownloadCancelledException();
            }
            // Tamanho final antes de guardar: o guardar MOVE
            // o ficheiro, newest deixa de existir no sitio.
            long sizeBytes = newest.length();
            String savedName = s.gallerySaver.copyToGallery(newest, audioOnly, job, url);
            String lyricsFolder = null;
            if (audioOnly) {
                lyricsFolder = saveLyrics(job, dir, newest.getName(),
                        savedName, lyricsDeadline);
            }
            if (YtDlpService.cancelledTokens.contains(jobToken)) {
                // Cancelado ja no «A guardar» (copia/espera da letra):
                // apagar o que foi copiado em vez de passar a
                // «Guardado» por cima do «Cancelado».
                s.gallerySaver.deleteSavedFile(job);
                if (lyricsFolder != null) {
                    // .lrc acabado de guardar por esta execucao
                    // cancelada: nao deixar orfao ao lado de nada.
                    String lrcName = savedName.replaceAll(
                            "\\.[^.]+$", "") + ".lrc";
                    new File(new File(Environment
                            .getExternalStorageDirectory(),
                            lyricsFolder), lrcName).delete();
                }
                throw new DownloadCancelledException();
            }
            subtitles.saveBeside(job.savedPath);
            String size = FormatUtils.formatSize(sizeBytes);
            newest.delete();
            if (YtDlpService.currentJobs.get(downloadId) == jobToken) {
                // Bytes exatos antes do «Guardado»: os Recentes
                // formatam daqui (duas casas decimais), nao do
                // texto ja formatado guardado em «detail».
                DownloadStore.setSizeBytes(s, downloadId, sizeBytes);
                s.notifications.updateTerminalStore(downloadId, "Guardado", 100,
                        savedName, size + " · "
                                + (audioOnly ? StoragePaths.AUDIO_LABEL
                                        : StoragePaths.VIDEO_LABEL));
            }
            DownloadLog.phaseLog(job, "guardado");
            s.notifications.notifyDone(job, audioOnly ? "Áudio guardado" : "Vídeo guardado",
                    s.getString(R.string.notification_saved_in,
                            savedName, size,
                            audioOnly ? StoragePaths.AUDIO_LABEL
                                    : StoragePaths.VIDEO_LABEL)
                            + (lyricsFolder != null ? " "
                                    + s.getString(R.string
                                            .notification_lyrics_in,
                                            lyricsFolder)
                                    : "")
                            + subtitles.summary());
        } catch (DownloadCancelledException e) {
            if (job.suspended) {
                keepPartials = true;
                suspendJob(job);
            } else if (YtDlpService.currentJobs.get(downloadId)
                    == jobToken) {
                s.notifications.updateTerminalStore(downloadId, "Cancelado", 0,
                        null, null);
            }
            s.notifications.cancelJobNotification(job, downloadId);
        } catch (Exception e) {
            if (YtDlpService.cancelledTokens.contains(jobToken)) {
                if (job.suspended) {
                    keepPartials = true;
                    suspendJob(job);
                } else if (YtDlpService.currentJobs.get(downloadId)
                        == jobToken) {
                    s.notifications.updateTerminalStore(downloadId, "Cancelado", 0,
                            null, null);
                }
                s.notifications.cancelJobNotification(job, downloadId);
                return;
            }
            String message = userMessage(e, url);
            if (keepPartials) {
                job.paused = true;
                s.pausedJobs.persistPaused(job);
                s.notifications.notifyDone(job, "Pausado", message);
            } else {
                if (YtDlpService.currentJobs.get(downloadId) == jobToken) {
                    ErrorReport.save(s, job, e);
                    s.notifications.updateTerminalStore(downloadId, "Falhou",
                            -1, null, message);
                }
                s.notifications.notifyDone(job, "Não consegui guardar o vídeo",
                        message);
            }
        } finally {
            if (job.cookieFile != null) job.cookieFile.delete();
            // Fim do download (guardado/falhou/cancelado):
            // apagar a pasta de trabalho inteira, subpastas
            // incluidas. Pausado nao passa aqui (thread parada
            // ou dormente), por isso os parciais ficam. Excepcao:
            // retomar sem autorizacao mantem parciais+pasta.
            if (!keepPartials) s.jobPaths.deleteJobDir(tempDir);
            // So limpa se ainda for a execucao atual deste id: um
            // Repetir rapido ja registou a nova.
            job.downloading = false;
            if (YtDlpService.currentJobs.remove(downloadId, jobToken)) {
                YtDlpService.cancelledIds.remove(downloadId);
                YtDlpService.titles.remove(downloadId);
                YtDlpService.currentSeq.remove(downloadId, job.seq);
                YtDlpService.jobsById.remove(downloadId, job);
            }
            YtDlpService.cancelledTokens.remove(jobToken);
            if (job.suspended) {
                PausedJobs.postPausedNotifications(s, false);
            }
            // So depois da limpeza e que o proximo pendente sai para
            // «A preparar»: e o «quando um e guardado» do Sergio.
            // Rede de seguranca: registo terminal sem notificacao
            // terminal publicada (excepcao fora do catch) nao
            // deixa progresso animado preso.
            String finalStatus = DownloadStore.statusOf(
                    s, downloadId);
            if ((finalStatus.startsWith("Guardado")
                    || finalStatus.startsWith("Falhou")
                    || finalStatus.startsWith("Cancelado"))
                    && !job.notificationTerminal
                    && YtDlpService.currentJobs.get(downloadId) == null) {
                s.notifications.cancelJobNotification(job, downloadId);
            }
            try {
                s.queue.releasePreparing(job);
            } finally {
                if (s.activeJobs.decrementAndGet() <= 0) {
                    s.notifications.stopForegroundAndClearSummary();
                    s.stopSelf();
                } else {
                    // Restam pausados/pendentes: resumo sem
                    // animacao se nada esta mesmo a correr.
                    s.notifications.refreshSummaryNotification();
                }
            }
            YtDlpService.maybeUpdateInBackground(s);
        }
    }

    private static File newestMedia(File dir) {
        File newest = null;
        // Recursivo: titulos antigos com "/" podiam deixar o
        // resultado numa subpasta da pasta de trabalho; so
        // procurar no topo fazia-o invisivel para guardar.
        java.util.List<File> files = new java.util.ArrayList<>();
        FileUtils.collectFiles(dir, files);
        for (File file : files) {
            // Só ficheiros de média: a capa (.jpg) também fica
            // nesta pasta e podia ser a mais recente.
            String name = file.getName()
                    .toLowerCase(java.util.Locale.ROOT);
            boolean media = name.endsWith(".mp4")
                    || name.endsWith(".mp3") || name.endsWith(".webm")
                    || name.endsWith(".mov") || name.endsWith(".m4v")
                    || name.endsWith(".m4a") || name.endsWith(".3gp")
                    || name.endsWith(".mkv");
            if (media && file.isFile() && file.length() > 50_000
                    && (newest == null
                    || file.lastModified() > newest.lastModified())) {
                newest = file;
            }
        }
        return newest;
    }

    /** Erro tecnico traduzido para o que o utilizador pode fazer. */
    private static String userMessage(Exception e, String url) {
        String message = e.getMessage() == null ? e.toString() : e.getMessage();
        String clean = null;
        for (String line : message.split("\\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("ERROR:")) {
                clean = trimmed.substring(6).trim();
            }
        }
        if (clean == null || clean.isEmpty()) {
            String[] lines = message.split("\\n");
            for (int i = lines.length - 1; i >= 0; i--) {
                String trimmed = lines[i].trim();
                if (!trimmed.isEmpty() && !trimmed.startsWith("WARNING:")) {
                    clean = trimmed;
                    break;
                }
            }
        }
        if (clean == null || clean.isEmpty()) {
            clean = "Não foi possível obter este vídeo. "
                    + "Se for de uma rede social, abre no navegador da app, "
                    + "inicia sessão e tenta pelo botão amarelo.";
        }
        message = clean;
        if (DownloadErrors.isForbiddenError(e)
                || message.toLowerCase(java.util.Locale.ROOT)
                        .contains("403")) {
            message = UrlUtils.isYouTubeUrl(url)
                    && CookieHelper.sessionCookies(url) == null
                    ? "O YouTube recusou o download (403) e "
                            + "esta app ainda não tem sessão: "
                            + "abre o Mais, entra no YouTube e "
                            + "inicia sessão; depois usa Repetir."
                    : "O servidor recusou o download (403), "
                            + "mesmo depois de obter links novos. "
                            + "Tenta outra vez com Repetir; se "
                            + "continuar, abre o vídeo no "
                            + "navegador da app (Mais) e "
                            + "descarrega pelo botão amarelo.";
        }
        if (FacebookFallback.isFacebookUrl(url)
                && FacebookFallback.isNetworkError(e)) {
            message = "A rede nao chegou ao Facebook, nem "
                    + "pela rota normal nem pela alternativa "
                    + "(hosts oficiais/graph/fbcdn). Confirma "
                    + "os dados moveis/Wi-Fi e tenta outra vez "
                    + "com Repetir; se a app oficial abre, "
                    + "partilha o video para esta app outra vez.";
        }
        if (DownloadErrors.isRangeError(e)
                || message.contains("416")) {
            message = "O servidor recusou retomar o "
                    + "download (416). Os parciais foram "
                    + "limpos: tenta outra vez com Repetir.";
        }
        if (message.toLowerCase(java.util.Locale.ROOT)
                .contains("i/o operation on closed file")) {
            message = "O descarregador fechou o ficheiro a meio "
                    + "da gravação. Tenta outra vez com Repetir; "
                    + "se voltar a acontecer, confirma o espaço "
                    + "livre no telemóvel.";
        }
        if (message.length() > 300) message = message.substring(0, 300);
        return message;
    }

    private void waitForMetadata(DownloadJob job) throws Exception {
        // Se os metadados (pendente/dialogo) ainda estao a
        // extrair, esperar por eles e reutilizar essa
        // extraccao: uma so em vez de duas a competir. A
        // espera e limitada e os metadados falham depressa
        // (timeout curto, sem retries).
        if (job.metadataStarted && job.infoFile == null) {
            // Sair mal a extraccao esteja gravada: antes
            // esperava-se pelo fim de fetchMetadata inteiro
            // (sondas + capa maxres com timeouts de 5+5s x3),
            // ou seja o download esperava pela CAPA.
            // Trecho: esperar pela extraccao em curso
            // (watchdog de 25 s) em vez de desistir aos
            // 8 s e lancar refreshInfoFresh por cima --
            // duas extraccoes do Facebook a competir por
            // CPU/rede, x2 clips em simultaneo, era o
            // «A preparar» que nao saia do sitio.
            s.notifications.notifyPreparingPhase(job,
                    "à espera dos dados");
            long limit = job.isClip() ? 35000 : 20000;
            long deadline = System.currentTimeMillis() + limit;
            while (System.currentTimeMillis() < deadline) {
                if (YtDlpService.cancelledTokens.contains(job.token)) {
                    throw new DownloadCancelledException();
                }
                if (job.infoFile != null) break;
                if (job.paused) {
                    // Parado sem rede nao gasta o prazo.
                    s.queue.waitIfPaused(job);
                    deadline = System.currentTimeMillis() + limit;
                }
                if (job.metadataDone.await(200,
                        java.util.concurrent.TimeUnit.MILLISECONDS)) {
                    break;
                }
            }
            if (job.infoFile == null
                    && job.metadataDone.getCount() > 0) {
                // Metadados presos (extraccao pendurada): matar
                // o processo deles em vez de competir com a
                // extraccao do proprio download.
                try {
                    YoutubeDL.getInstance().destroyProcessById(
                            "vd-info-" + job.downloadId + "-" + job.seq);
                } catch (Exception ignored) {
                    Quiet.note(ignored);
                }
            }
        }
    }

    /** Cadeia de reservas depois de a primeira tentativa falhar:
     *  rota do Facebook, cliente por omissao com sessao, selector
     *  generico, yt-dlp actualizado e, por fim, anonimo. */
    private void retryAfterFailure(DownloadJob job, Exception first,
            File infoFile, File dir, Runnable startLyrics)
            throws Exception {
        final String url = job.url;
        final long downloadId = job.downloadId;
        final boolean audioOnly = job.audioOnly;
        final int maxHeight = job.maxHeight;
        final Object jobToken = job.token;
        // Cancelado nao se repete: era isto que fazia o
        // Cancelar reiniciar o download sem cookies.
        if (YtDlpService.cancelledTokens.contains(jobToken)) {
            throw new DownloadCancelledException();
        }
        // A primeira tentativa foi rapida (JSON reutilizado
        // ou cliente visionos no YouTube)? Entao a segunda
        // e o cliente por omissao, COM os cookies da sessao:
        // sem isto, um video que o visionos recusa (idade,
        // kids, live) falhava de vez quando nao havia
        // cookies, e perdia a sessao quando havia.
        // Fora do YouTube a primeira ja foi o cliente por
        // omissao: ai a segunda e so sem cookies.
        s.refreshJobCookies(job);
        File cookieFile = job.cookieFile;
        boolean needDefault = infoFile != null
                || UrlUtils.isYouTubeUrl(url);
        // 403 tambem entra sempre na cadeia, em modo
        // seguro (1 fragmento, sem blocos HTTP/Range,
        // que alguns CDN recusam com 403): antes, sem
        // sessao e fora do YouTube, o primeiro 403 era
        // logo final -- sem retry generico, sem
        // actualizar o yt-dlp, sem nada.
        boolean forbiddenFirst =
                DownloadErrors.isForbiddenError(first);
        // LiveClip do Facebook sem formato: ids
        // exactos mortos nao se repetem na cadeia;
        // o selector passa a ser por qualidade e o
        // retry entra sempre, com a sessao se houver.
        boolean formatUnavailableFirst = job.facebookLiveClip
                && DownloadErrors
                        .isFormatUnavailableError(first);
        String genericSelector = job.facebookLiveClip
                ? RequestBuilder.liveClipFallbackSelector(job)
                : null;
        if (formatUnavailableFirst) {
            job.formatSelector = genericSelector;
            needDefault = true;
        }
        boolean safeRetry = DownloadErrors.isClosedFileError(first)
                || DownloadErrors.isRangeError(first)
                || forbiddenFirst;
        purgePartialsIfRange(dir, first);
        // Facebook sem rota web nesta rede (Errno 101,
        // app oficial a funcionar): alternativa
        // automatica antes de desistir/repetir igual.
        // So apos erro de rede; onde a rota normal
        // funciona nunca entra. Se falhar, os retries
        // normais abaixo continuam intactos.
        boolean fbFallbackDone = false;
        if (FacebookFallback.isFacebookUrl(url)
                && (FacebookFallback.isNetworkError(first)
                || forbiddenFirst)) {
            s.notifications.notifyProgress(job,
                    "A tentar outra rota do Facebook...",
                    0, true);
            fbFallbackDone = tryFacebookFallback(job, dir,
                    cookieFile, startLyrics);
            if (YtDlpService.cancelledTokens
                    .contains(jobToken)) {
                throw new DownloadCancelledException();
            }
        }
        // Rota alternativa descarregou: salta os retries
        // e segue directo para o «A guardar» abaixo.
        if (!fbFallbackDone) {
        if (!needDefault && cookieFile == null
                && !safeRetry) throw first;
        s.notifications.notifyProgress(job, needDefault ? "A preparar"
                : "A tentar sem cookies...", 0, true);
        final boolean[] updatedDone = {false};
        boolean hasSelector = job.formatSelector != null
                && !job.formatSelector.isEmpty() && !job.mp3;
        try {
            // Retry com os MESMOS format_ids escolhidos:
            // generico aqui trocava de formatos e o
            // tamanho final nao batia com o mostrado.
            YoutubeDLRequest retry = s.requestBuilder.applyClip(s.requestBuilder.buildRequest(url, dir,
                    audioOnly, maxHeight, null, false,
                    job.mp3, job.formatSelector, downloadId,
                    safeRetry), job);
            if (needDefault && cookieFile != null) {
                retry.addOption("--cookies",
                        cookieFile.getAbsolutePath());
            }
            s.ytExecutor.execute(retry, job, startLyrics);
        } catch (Exception second) {
            if (YtDlpService.cancelledTokens.contains(jobToken)) {
                throw new DownloadCancelledException();
            }
            boolean forbiddenAny = forbiddenFirst
                    || DownloadErrors.isForbiddenError(second);
            if (!hasSelector && !forbiddenAny
                    && (!needDefault || cookieFile == null)) {
                throw second;
            }
                if (hasSelector) {
                // Selector recusado nesta extraccao (ids
                // de outro cliente): generico com os
                // mesmos cookies; so depois sem cookies.
                purgePartialsIfRange(dir, second);
                try {
                    YoutubeDLRequest generic = s.requestBuilder.applyClip(s.requestBuilder.buildRequest(
                            url, dir, audioOnly, maxHeight,
                            null, false, job.mp3, genericSelector,
                            downloadId,
                            safeRetry || DownloadErrors.isClosedFileError(second)
                                    || DownloadErrors.isRangeError(second)),
                            job);
                    if (needDefault && cookieFile != null) {
                        generic.addOption("--cookies",
                                cookieFile.getAbsolutePath());
                    }
                    s.ytExecutor.execute(generic, job, startLyrics);
                } catch (Exception third) {
                    if (YtDlpService.cancelledTokens.contains(jobToken)) {
                        throw new DownloadCancelledException();
                    }
                    if (!forbiddenAny
                            && !DownloadErrors
                                    .isForbiddenError(third)
                            && (!needDefault
                            || cookieFile == null)) {
                        throw third;
                    }
                    // Ultimo recurso antes do anonimo:
                    // yt-dlp velho da app nova + selector
                    // exacto morto. Actualizar, largar o
                    // selector e repetir generico COM
                    // cookies (cliente por omissao).
                    if (DownloadErrors.isForbiddenError(third)
                            || DownloadErrors.isForbiddenError(second)
                            || DownloadErrors.isForbiddenError(first)) {
                        YtDlpRuntime.forceUpdateOnce(s);
                        purgePartialsIfRange(dir, third);
                        job.formatSelector = null;
                        try {
                            YoutubeDLRequest updated =
                                    s.requestBuilder.applyClip(s.requestBuilder.buildRequest(url, dir,
                                            audioOnly,
                                            maxHeight, null,
                                            false, job.mp3,
                                            genericSelector,
                                            downloadId,
                                            true), job);
                            // Sem sessao tambem actualiza:
                            // 403 anonimo era onde o
                            // yt-dlp velho mais pesava e
                            // era exactamente ai que a
                            // actualizacao nunca chegava
                            // (exigia cookies).
                            if (cookieFile != null) {
                                updated.addOption("--cookies",
                                        cookieFile
                                                .getAbsolutePath());
                            }
                            s.ytExecutor.execute(updated, job,
                                    startLyrics);
                            updatedDone[0] = true;
                        } catch (Exception fourth) {
                            if (YtDlpService.cancelledTokens
                                    .contains(jobToken)) {
                                throw new DownloadCancelledException();
                            }
                            if (cookieFile == null) {
                                // Ja foi o retry generico
                                // pos-actualizacao, sem
                                // sessao: repetir anonimo
                                // igual so gastava dados.
                                throw fourth;
                            }
                        }
                    }
                    if (!updatedDone[0]) {
                                purgePartialsIfRange(dir, third);
                                s.notifications.notifyProgress(job,
                            "A tentar sem cookies...",
                            0, true);
                    s.ytExecutor.execute(s.requestBuilder.applyClip(s.requestBuilder.buildRequest(url, dir,
                            audioOnly, maxHeight, null,
                            false, job.mp3, genericSelector, downloadId,
                            true), job),
                            job, startLyrics);
                    }
                }
            } else {
                // Sem selector mas com sessao: o retry
                // anterior ja foi cliente por omissao com
                // cookies; antes do anonimo, actualizar o
                // yt-dlp (app nova) e repetir generico COM
                // cookies. Anonimo so mesmo no fim.
                boolean doneUpdated = false;
                if (forbiddenAny) {
                    YtDlpRuntime.forceUpdateOnce(s);
                    purgePartialsIfRange(dir, second, first);
                    try {
                        YoutubeDLRequest updated =
                                s.requestBuilder.applyClip(s.requestBuilder.buildRequest(url, dir,
                                        audioOnly, maxHeight,
                                        null, false, job.mp3,
                                        genericSelector,
                                        downloadId, true),
                                job);
                        if (cookieFile != null) {
                            updated.addOption("--cookies",
                                    cookieFile.getAbsolutePath());
                        }
                        s.ytExecutor.execute(updated, job, startLyrics);
                        doneUpdated = true;
                    } catch (Exception fourth) {
                        if (YtDlpService.cancelledTokens
                                .contains(jobToken)) {
                            throw new DownloadCancelledException();
                        }
                        if (cookieFile == null) {
                            throw fourth;
                        }
                    }
                }
                if (!doneUpdated) {
                    purgePartialsIfRange(dir, second, first);
                    s.notifications.notifyProgress(job,
                            "A tentar sem cookies...", 0, true);
                    s.ytExecutor.execute(s.requestBuilder.applyClip(s.requestBuilder.buildRequest(url, dir, audioOnly,
                            maxHeight, null, false, job.mp3,
                            genericSelector, downloadId,
                            safeRetry
                                    || DownloadErrors.isClosedFileError(second)
                                    || DownloadErrors.isRangeError(second)),
                            job),
                            job, startLyrics);
                }
            }
        }
        } // fim retries (saltados se a rota Facebook deu)
    }

    /** Extraccao em uso na primeira tentativa. */
    private static final class Attempt {
        File infoFile;
        boolean refreshed;
        int refreshedAt;

        /** Um pedido de enderecos novos por tentativa; mudar de
         *  rede invalida-os (sao assinados para o IP) e da direito
         *  a outro. */
        boolean canRefresh(NetworkWatcher network) {
            return !refreshed || network.changes() != refreshedAt;
        }

        File refresh(YtDlpService s, DownloadJob job) {
            refreshedAt = s.network.changes();
            refreshed = true;
            infoFile = s.metadata.refreshInfoFresh(job);
            return infoFile;
        }
    }

    /** Nativo (ou trecho rapido) sobre a extraccao ja feita; sem
     *  isso, yt-dlp. */
    private void firstAttempt(DownloadJob job, Attempt attempt,
            File dir, File cookieFile, Runnable startLyrics)
            throws Exception {
        final Object jobToken = job.token;
        // Salto grande: com a extraccao ja feita, descarregar
        // os URLs directos nativamente (sem processo Python).
        // Qualquer falha cai para o yt-dlp abaixo, intacto.
        boolean nativeDone = false;
        boolean nativeAttempted = false;
        if (job.isClip()) {
            // Trecho rapido: fatia DASH em segmentos
            // paralelos + corte local. Era o trecho que
            // ficava preso a velocidade baixa: saltava
            // o nativo e ia numa so ligacao do ffmpeg
            // (--download-sections). Sem sidx/formatos
            // nativos ou com falha, cai para esse
            // caminho intacto abaixo.
            if (attempt.infoFile == null) {
                s.notifications.notifyPreparingPhase(job,
                        "a atualizar dados");
                attempt.infoFile = s.metadata.refreshInfoFresh(job);
                if (YtDlpService.cancelledTokens
                        .contains(jobToken)) {
                    throw new DownloadCancelledException();
                }
            }
            Throwable clipError = null;
            if (attempt.infoFile != null) {
                s.notifications.notifyPreparingPhase(job,
                        "a tentar segmentos");
                try {
                    nativeDone = clipSegments(job, attempt,
                            startLyrics);
                } catch (DownloadCancelledException ce) {
                    throw ce;
                } catch (Throwable clipFail) {
                    if (YtDlpService.cancelledTokens
                            .contains(jobToken)) {
                        throw new DownloadCancelledException();
                    }
                    clipError = clipFail;
                    android.util.Log.i("MultiDownloader",
                            "trecho rapido falhou, yt-dlp: "
                                    + clipFail);
                    job.downloading = false;
                    s.notifications.notifyProgress(job,
                            "A preparar", 0, true);
                }
                if (!nativeDone) {
                    // Bytes da tentativa rapida nao
                    // contam no progresso da reserva.
                    job.downloadedBytes = 0;
                    ProgressUtils.resetSpeed(job);
                    s.notifications
                            .notifyPreparingPhase(job,
                                    "a iniciar reserva");
                }
            }
            if (!nativeDone && job.facebookLiveClip) {
                nativeDone = retryLiveClip(job, attempt,
                        clipError, startLyrics);
            }
        }
        if (!nativeDone && attempt.infoFile != null && !job.mp3
                && !job.isClip()) {
            nativeAttempted = true;
            try {
                nativeDone = s.nativeDownloader.nativeDownload(job, attempt.infoFile,
                        startLyrics);
            } catch (DownloadCancelledException ce) {
                throw ce;
            } catch (Exception nativeFail) {
                if (YtDlpService.cancelledTokens.contains(jobToken)) {
                    throw new DownloadCancelledException();
                }
                if (job.restored
                        || DownloadErrors.isForbiddenError(nativeFail)) {
                    // URLs expirados/recusados (403): nao
                    // cair para o yt-dlp com a mesma info
                    // morta. Parciais ficam, re-extrai
                    // fresco e tenta o nativo outra vez
                    // com Range sobre os mesmos ficheiros;
                    // sem info fresca, attempt.infoFile fica null e
                    // o yt-dlp extrai ele proprio.
                    boolean again = true;
                    while (again && !nativeDone
                            && attempt.canRefresh(s.network)) {
                        again = false;
                        s.notifications.notifyProgress(job, "A preparar",
                                job.lastPercent, true);
                        if (attempt.refresh(s, job) != null) {
                            try {
                                nativeDone = s.nativeDownloader.nativeDownload(
                                        job, attempt.infoFile,
                                        startLyrics);
                            } catch (DownloadCancelledException ce) {
                                throw ce;
                            } catch (Exception refused) {
                                if (YtDlpService.cancelledTokens
                                        .contains(jobToken)) {
                                    throw new DownloadCancelledException();
                                }
                                again = DownloadErrors
                                        .isForbiddenError(refused);
                            }
                        }
                    }
                    if (!nativeDone) {
                        s.notifications.notifyProgress(job, "A preparar",
                                job.lastPercent, true);
                    }
                } else {
                                s.notifications.notifyProgress(job, "A preparar", 0, true);
                }
            }
        }
        if (!nativeDone && job.restored && nativeAttempted
                && !attempt.refreshed && !job.mp3
                && !job.isClip()) {
            // Nativo recusou os formatos da info antiga
            // (ids/URLs expirados): re-extrair e tentar
            // outra vez sobre os mesmos parciais.
            s.notifications.notifyProgress(job, "A preparar",
                    job.lastPercent, true);
            File fresh = attempt.refresh(s, job);
            if (YtDlpService.cancelledTokens.contains(jobToken)) {
                throw new DownloadCancelledException();
            }
            if (fresh != null) {
                attempt.infoFile = fresh;
                try {
                    nativeDone = s.nativeDownloader.nativeDownload(job, attempt.infoFile,
                            startLyrics);
                } catch (DownloadCancelledException ce) {
                    throw ce;
                } catch (Exception ignored) {
                    if (YtDlpService.cancelledTokens.contains(jobToken)) {
                        throw new DownloadCancelledException();
                    }
                }
            }
        }
        // Restaurado sem info utilizavel e sem tentativa
        // nativa (ex.: MP3 ou formato nao nativo): a
        // extraccao fresca acima ja foi feita; o yt-dlp
        // abaixo usa --continue na mesma pasta.
        if (!nativeDone) {
            ytDlpAttempt(job, attempt, dir, cookieFile, startLyrics);
        }
    }

    /** Trecho por segmentos; mudar de rede a meio pede enderecos
     *  novos e continua dos segmentos que ja estao no disco. */
    private boolean clipSegments(DownloadJob job, Attempt attempt,
            Runnable startLyrics) throws Exception {
        while (true) {
            int network = s.network.changes();
            try {
                return s.clipDownloader.tryDownload(job,
                        attempt.infoFile, startLyrics);
            } catch (DownloadCancelledException ce) {
                throw ce;
            } catch (Exception e) {
                if (job.facebookLiveClip
                        || !DownloadErrors.isForbiddenError(e)
                        || s.network.changes() == network
                        || attempt.refresh(s, job) == null) {
                    throw e;
                }
            }
        }
    }

    /** Live do Facebook sem segmentos na primeira tentativa:
     *  repetir uma vez com URLs novos. Nunca passa a reserva
     *  --download-sections: num manifesto de live o ffmpeg
     *  ignora o inicio pedido (grava a borda do directo) ou
     *  fica a saltar segmentos sem acabar. False so se a live
     *  entretanto terminou e o video ja e normal. */
    private boolean retryLiveClip(DownloadJob job, Attempt attempt,
            Throwable error, Runnable startLyrics)
            throws Exception {
        if (attempt.infoFile != null && !attempt.refreshed) {
            s.notifications.notifyPreparingPhase(job,
                    "a atualizar dados");
            attempt.refresh(s, job);
            if (YtDlpService.cancelledTokens.contains(job.token)) {
                throw new DownloadCancelledException();
            }
            if (attempt.infoFile != null) {
                try {
                    if (s.clipDownloader.tryDownload(job,
                            attempt.infoFile, startLyrics)) {
                        return true;
                    }
                } catch (DownloadCancelledException ce) {
                    throw ce;
                } catch (Throwable again) {
                    if (YtDlpService.cancelledTokens
                            .contains(job.token)) {
                        throw new DownloadCancelledException();
                    }
                    error = again;
                    android.util.Log.i("MultiDownloader",
                            "trecho live com dados novos falhou: "
                                    + again);
                }
                job.downloading = false;
                job.downloadedBytes = 0;
                ProgressUtils.resetSpeed(job);
                if (!job.facebookLiveClip) return false;
            }
        }
        throw new LiveClipException(error);
    }

    private void ytDlpAttempt(DownloadJob job, Attempt attempt,
            File dir, File cookieFile, Runnable startLyrics)
            throws Exception {
        final String url = job.url;
        final long downloadId = job.downloadId;
        final boolean audioOnly = job.audioOnly;
        final int maxHeight = job.maxHeight;
        final Object jobToken = job.token;
        YoutubeDLRequest request = s.requestBuilder.applyClip(s.requestBuilder.buildRequest(url, dir,
                audioOnly, maxHeight, attempt.infoFile, true,
                job.mp3, job.formatSelector, downloadId),
                job);
        // YouTube: 1a tentativa anonima (visionos ou
        // load-info). Cookies aqui forcavam cliente
        // lento/desafio JS ou faziam o visionos
        // falhar e cair no retry com nova extraccao.
        // O retry abaixo ja leva a sessao.
        if (cookieFile != null && !UrlUtils.isYouTubeUrl(url)) {
            request.addOption("--cookies",
                    cookieFile.getAbsolutePath());
        }
        s.notifications.notifyPreparingPhase(job,
                "a iniciar reserva");
        try {
            s.ytExecutor.execute(request, job, startLyrics);
        } catch (Exception ytFail) {
            if (YtDlpService.cancelledTokens
                    .contains(jobToken)) {
                throw new DownloadCancelledException();
            }
            // LiveClip do Facebook com selector
            // morto («Requested format is not
            // available»): os ids exactos do
            // dialogo nao existem nesta extraccao.
            // Repetir os mesmos ids (era a cadeia
            // de retries) falhava igual ate ao
            // Falhou da captura. Largar os ids e
            // escolher por qualidade na mesma info;
            // se nem assim houver formatos, extrair
            // fresco com a sessao e o mesmo
            // selector de qualidade. O selector
            // fica no job: retries seguintes ja
            // nao voltam aos ids mortos.
            if (job.facebookLiveClip
                    && DownloadErrors
                            .isFormatUnavailableError(
                                    ytFail)) {
                retryByQuality(job, attempt, dir, cookieFile,
                        startLyrics);
            } else if (!DownloadErrors
                            .isForbiddenError(ytFail)
                    || attempt.infoFile == null
                    || !attempt.canRefresh(s.network)) {
                throw ytFail;
            } else {
            // 403 com info reutilizada: URLs mortos.
            // Re-extrair fresco e repetir UMA vez com
            // URLs novos (nativo se der, senao yt-dlp
            // com a info nova); os retries abaixo ja
            // extraem sempre de novo, nunca reusam esta.
            s.notifications.notifyProgress(job, "A preparar",
                    job.lastPercent, true);
            File fresh = attempt.refresh(s, job);
            boolean freshDone = false;
            if (fresh != null && !job.mp3 && !job.isClip()) {
                try {
                    freshDone = s.nativeDownloader.nativeDownload(job,
                            fresh, startLyrics);
                } catch (DownloadCancelledException ce) {
                    throw ce;
                } catch (Exception ignored) {
                    if (YtDlpService.cancelledTokens
                            .contains(jobToken)) {
                        throw new DownloadCancelledException();
                    }
                }
            }
            if (!freshDone) {
                YoutubeDLRequest freshRequest =
                        s.requestBuilder.applyClip(s.requestBuilder.buildRequest(url, dir, audioOnly,
                                maxHeight, fresh, true,
                                job.mp3,
                                job.formatSelector,
                                downloadId), job);
                if (cookieFile != null
                        && !UrlUtils.isYouTubeUrl(url)) {
                    freshRequest.addOption("--cookies",
                            cookieFile
                                    .getAbsolutePath());
                }
                s.ytExecutor.execute(freshRequest, job, startLyrics);
            }
            }
        }
    }

    /** LiveClip do Facebook com format_ids mortos: escolher por
     *  qualidade na mesma info e, sem formatos, em extraccao fresca. */
    private void retryByQuality(DownloadJob job, Attempt attempt,
            File dir, File cookieFile, Runnable startLyrics)
            throws Exception {
        final String url = job.url;
        final long downloadId = job.downloadId;
        final boolean audioOnly = job.audioOnly;
        final int maxHeight = job.maxHeight;
        final Object jobToken = job.token;
        String fallbackSelector = RequestBuilder
                .liveClipFallbackSelector(job);
        job.formatSelector = fallbackSelector;
        s.notifications.notifyPreparingPhase(
                job, "a tentar outra rota");
        try {
            YoutubeDLRequest byQuality =
                    s.requestBuilder.applyClip(
                            s.requestBuilder
                                    .buildRequest(url,
                                            dir,
                                            audioOnly,
                                            maxHeight,
                                            attempt.infoFile,
                                            true,
                                            job.mp3,
                                            fallbackSelector,
                                            downloadId),
                            job);
            if (cookieFile != null) {
                byQuality.addOption("--cookies",
                        cookieFile
                                .getAbsolutePath());
            }
            s.ytExecutor.execute(byQuality, job,
                    startLyrics);
        } catch (Exception byQualityFail) {
            if (YtDlpService.cancelledTokens
                    .contains(jobToken)) {
                throw new DownloadCancelledException();
            }
            if (!DownloadErrors
                    .isFormatUnavailableError(
                            byQualityFail)) {
                throw byQualityFail;
            }
            // Info sem formatos nenhuns:
            // extraccao fresca com sessao.
            s.notifications
                    .notifyPreparingPhase(job,
                            "a atualizar dados");
            YoutubeDLRequest freshByQuality =
                    s.requestBuilder.applyClip(
                            s.requestBuilder
                                    .buildRequest(url,
                                            dir,
                                            audioOnly,
                                            maxHeight,
                                            null,
                                            false,
                                            job.mp3,
                                            fallbackSelector,
                                            downloadId),
                            job);
            if (cookieFile != null) {
                freshByQuality.addOption(
                        "--cookies",
                        cookieFile
                                .getAbsolutePath());
            }
            s.ytExecutor.execute(
                    freshByQuality, job,
                    startLyrics);
        }
    }

    /** Devolve a pasta onde ficou o .lrc, ou null sem letra. */
    private String saveLyrics(DownloadJob job, File dir,
            String sourceName, String savedName, long lyricsDeadline)
            throws Exception {
        String lyricsFolder = null;
        if (!com.sergio.multidownload.lyrics.LyricsSource
                .mayHaveLyrics(job.url)) {
            // O reprodutor tambem nao a vai procurar.
            com.sergio.multidownload.music.LyricsLoader.never(s,
                    job.savedPath);
            return null;
        }
        // Um ficheiro novo com o nome de um antigo comeca do zero.
        if (job.savedPath != null) {
            com.sergio.multidownload.music.LyricsLoader.forget(s,
                    job.savedPath);
        }
        // 1) Letra original do YouTube (buscada em paralelo).
        // 2) Se o YouTube recusou (429) ou nao tem, a letra
        // sincronizada do LRCLIB, tambem buscada em paralelo
        // a partir dos metadados. Nao se repete o pedido ao
        // YouTube aqui: era outra espera longa no «A guardar»
        // para receber o mesmo 429.
        if (!job.isClip()
                && !s.lyrics().hasSubtitleFiles(dir, "lyrics-temp")) {
            Thread lrclib = job.lrclibThread;
            if (lrclib != null) {
                try {
                    lrclib.join(Math.max(1, lyricsDeadline
                            - System.currentTimeMillis()));
                } catch (Exception ignored) { }
            }
        }
        Thread lrclibThread = job.lrclibThread;
        if (!job.isClip()
                && !YtDlpService.cancelledTokens.contains(job.token)
                && !s.lyrics().hasSubtitleFiles(dir, "lyrics-temp")
                && !new File(dir, "lyrics-lrclib.lrc").exists()
                && (lrclibThread == null
                || !lrclibThread.isAlive())) {
            // Metadados falharam: ultima tentativa com o
            // titulo conhecido da pesquisa/nome guardado.
            String fallbackTitle = job.knownTitle != null
                    && !job.knownTitle.isEmpty() ? job.knownTitle
                    : savedName.replaceAll("\\.[^.]+$", "")
                            .replaceAll("-[A-Za-z0-9_-]{11}$", "");
            // Duracao real (pesquisa, metadados ou registo):
            // com 0 a guarda dos 20 s desligava e vinha a
            // letra de outra versao.
            long fallbackDuration = job.knownDuration > 0
                    ? job.knownDuration : job.metadataDuration;
            if (fallbackDuration <= 0) {
                fallbackDuration = DownloadStore.durationOf(
                        s, job.downloadId);
            }
            // So com tempo dentro do orcamento: antes
            // esta chamada sincrona (ate 2 consultas x
            // 4+4 s) corria DEPOIS do prazo de 15 s e
            // prendia o «A guardar» outros ~16 s.
            if (System.currentTimeMillis()
                    < lyricsDeadline - 2000) {
                s.lyrics().fetchLrclib(dir, fallbackTitle, "",
                        "", fallbackDuration);
            }
        }
        if (!job.isClip()
                && !YtDlpService.cancelledTokens.contains(job.token)
                && (s.lyrics().hasSubtitleFiles(dir, "lyrics-temp")
                || new File(dir, "lyrics-lrclib.lrc").exists())) {
            lyricsFolder = s.lyrics().saveLyrics(dir, sourceName,
                    savedName);
        }
        return lyricsFolder;
    }

    /** Limite diario do servico: bytes finais no snapshot, para
     *  o Retomar continuar dos parciais. */
    private void suspendJob(DownloadJob job) {
        if (YtDlpService.currentJobs.get(job.downloadId) == job.token) {
            s.pausedJobs.persistPaused(job);
        }
    }
}
