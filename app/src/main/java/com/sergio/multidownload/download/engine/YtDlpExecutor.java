package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.download.engine.YtDlpService;

import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.services.YtDlpRuntime;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.utils.ProgressUtils;
import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.facebook.FacebookFallback;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import java.io.File;

/** Execucao yt-dlp e progresso/conversao. Extraido de YtDlpService sem mudar comportamento. */
public final class YtDlpExecutor {
    private final YtDlpService s;

    public YtDlpExecutor(YtDlpService s) {
        this.s = s;
    }

    // Percentagem real de «A converter» pelo crescimento do ficheiro
    // de saida: as linhas time= do ffmpeg nao chegam ao callback do
    // yt-dlp, por isso ficava 0% ate ao «A guardar».
    public Thread startConversionPoller(DownloadJob job,
            java.util.concurrent.atomic.AtomicBoolean stop) {
        // Snapshot das entradas e tamanho final esperado.
        java.util.Map<String, Long> before = new java.util.HashMap<>();
        long inputBytes = 0;
        File[] files = job.dir == null ? null : job.dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (!f.isFile()) continue;
                before.put(f.getName(), f.length());
                String n = f.getName().toLowerCase(java.util.Locale.ROOT);
                if (n.endsWith(".mp4") || n.endsWith(".m4a")
                        || n.endsWith(".webm") || n.endsWith(".mkv")
                        || n.endsWith(".mp3") || n.endsWith(".opus")) {
                    inputBytes += f.length();
                }
            }
        }
        long dur = job.isClip()
                ? Math.max(1, Math.round(job.clipDurationMs() / 1000.0))
                : job.metadataDuration > 0
                        ? job.metadataDuration : job.knownDuration;
        // Capa ja descarregada na pasta: entra no ficheiro final
        // no embed, por isso entra tambem no esperado (sem ela
        // batia nos 99% e esperava pelo embed).
        long coverBytes = 0;
        if (files != null) {
            for (File f : files) {
                if (!f.isFile()) continue;
                String n = f.getName()
                        .toLowerCase(java.util.Locale.ROOT);
                if (n.endsWith(".jpg") || n.endsWith(".jpeg")
                        || n.endsWith(".png") || n.endsWith(".webp")) {
                    coverBytes = Math.max(coverBytes, f.length());
                }
            }
        }
        final long expected = job.mp3 && dur > 0
                ? dur * 24000L + coverBytes + 4096L
                : inputBytes;
        Thread poller = new Thread(() -> {
            int shown = -1;
            while (!stop.get()
                    && !YtDlpService.cancelledTokens.contains(job.token)) {
                long outBytes = 0;
                File[] now = job.dir == null ? null : job.dir.listFiles();
                if (now != null) {
                    for (File f : now) {
                        if (!f.isFile()) continue;
                        String n = f.getName()
                                .toLowerCase(java.util.Locale.ROOT);
                        boolean media = n.endsWith(".mp4")
                                || n.endsWith(".m4a") || n.endsWith(".mp3")
                                || n.endsWith(".mkv");
                        if (!media) continue;
                        Long was = before.get(f.getName());
                        // Saida: ficheiro novo ou a crescer (embed
                        // reescreve via temporario e renomeia).
                        if (was == null) {
                            outBytes = Math.max(outBytes, f.length());
                        }
                    }
                }
                if (expected > 0 && outBytes > 0) {
                    int pct = ProgressUtils.percent(
                            outBytes, expected);
                    if (pct != shown) {
                        shown = pct;
                        s.notifications.notifyProgress(job,
                                "A converter... " + pct + "%", pct, false);
                    }
                } else if (shown < 0) {
                    shown = 0;
                    // Sem estimativa: indeterminado, sem 0% falso.
                    s.notifications.notifyProgress(job, "A converter...", 0, true);
                }
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        poller.setDaemon(true);
        poller.start();
        return poller;
    }

    // Total da faixa na linha do yt-dlp: «45.2% of 92.17MiB at
    // ...». Com «~» e aproximado: nao serve de final exacto,
    // mas serve para os bytes carregados da faixa.
    public static final java.util.regex.Pattern TOTAL_PATTERN =
            java.util.regex.Pattern.compile(
                    "of\\s+~?\\s*([0-9]+(?:\\.[0-9]+)?)\\s*"
                            + "(KiB|MiB|GiB|B)\\b");

    public double parseTrackTotal(String line) {
        if (line == null) return 0;
        java.util.regex.Matcher m = TOTAL_PATTERN.matcher(line);
        if (!m.find()) return 0;
        try {
            return Double.parseDouble(m.group(1))
                    * FormatUtils.unitFactor(m.group(2));
        } catch (Exception e) {
            return 0;
        }
    }

    /** Actualiza os bytes carregados a partir do callback do
     *  yt-dlp. A percentagem e por faixa: com o total da linha
     *  somam-se as faixas ja concluidas (Destination novo);
     *  sem linha, percentagem x tamanho exacto conhecido.
     *  Monotonico: retry/resume nao faz o numero recuar. */
    public static final java.util.regex.Pattern PERCENT_PATTERN =
            java.util.regex.Pattern.compile(
                    "\\[download\\]\\s+([0-9]+(?:\\.[0-9]+)?)%");

    public void updateYtDownloaded(DownloadJob job, float progress,
                                    String line) {
        // Percentagem decimal da linha: o progress do callback
        // pode vir inteiro e os bytes saltavam de 1% em 1%
        // (~6MB num ficheiro de 605MB), estragando a janela
        // de velocidade.
        if (line != null) {
            java.util.regex.Matcher pm = PERCENT_PATTERN.matcher(line);
            if (pm.find()) {
                try {
                    progress = Float.parseFloat(pm.group(1));
                } catch (Exception ignored) {
                }
            }
        }
        if (line != null) {
            int dest = line.indexOf("[download] Destination:");
            if (dest >= 0) {
                String name = line.substring(
                        dest + "[download] Destination:".length())
                        .trim();
                if (job.trackName != null
                        && !name.equals(job.trackName)) {
                    // Faixa nova: a anterior ficou completa.
                    if (job.trackTotalBytes > 0) {
                        job.trackBaseBytes += job.trackTotalBytes;
                    }
                    job.trackTotalBytes = 0;
                }
                job.trackName = name;
            }
        }
        long downloaded = 0;
        double trackTotal = parseTrackTotal(line);
        if (job.mp3 && job.knownSize > 0) {
            // Final MP3 inclui capa/tag: percentagem do final.
            downloaded = (long) (job.knownSize * progress / 100.0);
        } else if (trackTotal > 0) {
            job.trackTotalBytes = (long) trackTotal;
            downloaded = job.trackBaseBytes
                    + (long) (trackTotal * progress / 100.0);
        } else if (job.knownSize > 0 && job.trackBaseBytes == 0) {
            downloaded = (long) (job.knownSize * progress / 100.0);
        }
        if (downloaded > job.downloadedBytes) {
            job.downloadedBytes = downloaded;
        }
    }

    // Percentagem da seccao pela linha do ffmpeg
    // (time=00:00:45.12) ou -1 se a linha nao for de progresso.
    private static final java.util.regex.Pattern TIME_PATTERN =
            java.util.regex.Pattern.compile(
                    "time=(\\d+):(\\d+):([0-9]+(?:\\.[0-9]+)?)");

    private int clipLinePercent(DownloadJob job, String line) {
        java.util.regex.Matcher m = TIME_PATTERN.matcher(line);
        if (m.find()) {
            try {
                double sec = Integer.parseInt(m.group(1)) * 3600
                        + Integer.parseInt(m.group(2)) * 60
                        + Double.parseDouble(m.group(3));
                double total = Math.max(1,
                        job.clipDurationMs() / 1000.0);
                return ProgressUtils.percent(
                        Math.round(sec * 1000),
                        Math.round(total * 1000));
            } catch (Exception ignored) {
                return -1;
            }
        }
        if (line.contains("[download] Destination:")
                || line.contains("Downloading section")
                || line.contains("frame=")) {
            return 0;
        }
        return -1;
    }

    // Trecho: as linhas time= do ffmpeg nem sempre chegam ao
    // callback (ficava «A descarregar... 0%» minutos). O
    // crescimento real dos ficheiros na pasta da a percentagem
    // (esperado = proporcao do inteiro) e os bytes/speed.
    // Texto sempre completo — d_size/f_size esperado ·
    // velocidade · faltam ~ETA — e republicado periodicamente
    // (700ms, como o caminho normal), nao so quando a
    // percentagem muda: velocidade/ETA nao ficam parados
    // entre dois pontos percentuais nem numa paragem.
    /** Sem um byte novo durante este tempo, a reserva do
     *  trecho do Facebook esta presa: o ffmpeg num manifesto
     *  de live salta segmentos que nao existem para sempre,
     *  sem erro e sem acabar. */
    private static final long CLIP_STALL_MS = 90000;

    private static Exception stalledError() {
        return new Exception("O Facebook deixou de enviar dados "
                + "deste trecho. Tenta outra vez com Repetir.");
    }

    /** Mata o yt-dlp e o ffmpeg filho: so o pai deixava o
     *  ffmpeg vivo a pedir segmentos. */
    private void killStalledClip(DownloadJob job) {
        String pid = job.executePid;
        if (pid == null) return;
        android.util.Log.w("MultiDownloader",
                "trecho sem bytes novos ha "
                        + CLIP_STALL_MS / 1000 + " s, a parar");
        job.clipStalled = true;
        java.util.List<Integer> pids = s.queue.stopProcessTree(pid);
        try {
            YoutubeDL.getInstance().destroyProcessById(pid);
        } catch (Exception e) {
            Quiet.note(e);
        }
        if (pids != null) {
            for (int p : pids) {
                android.os.Process.sendSignal(p, 9); // SIGKILL
            }
        }
    }

    private Thread startClipPoller(DownloadJob job,
            java.util.concurrent.atomic.AtomicBoolean stop,
            boolean[] started, int[] lastPercent,
            Runnable onFirstByte) {
        final boolean guard = FacebookFallback.isFacebookUrl(job.url);
        Thread poller = new Thread(() -> {
            long lastBytes = -1;
            long lastGrowthAt = System.currentTimeMillis();
            while (!stop.get()
                    && !YtDlpService.cancelledTokens.contains(job.token)) {
                long bytes = 0;
                File[] files = job.dir == null ? null
                        : job.dir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        if (!f.isFile()) continue;
                        String n = f.getName()
                                .toLowerCase(java.util.Locale.ROOT);
                        if (n.endsWith(".mp4") || n.endsWith(".m4a")
                                || n.endsWith(".mp3")
                                || n.endsWith(".webm")
                                || n.endsWith(".mkv")
                                || n.endsWith(".part")) {
                            bytes += f.length();
                        }
                    }
                }
                if (bytes != lastBytes || job.paused) {
                    lastBytes = bytes;
                    lastGrowthAt = System.currentTimeMillis();
                } else if (guard && !stop.get()
                        && System.currentTimeMillis()
                                - lastGrowthAt > CLIP_STALL_MS) {
                    if (s.network.recover(job, null,
                            s.network.changes())) {
                        continue;
                    }
                    killStalledClip(job);
                    return;
                }
                if (bytes > 0 && !job.paused) {
                    if (!started[0]) {
                        started[0] = true;
                        job.downloading = true;
                        if (onFirstByte != null) onFirstByte.run();
                    }
                    if (bytes > job.downloadedBytes) {
                        job.downloadedBytes = bytes;
                    }
                    long expected =
                            ProgressUtils.expectedTotalBytes(job);
                    double speed = ProgressUtils.speedFromBytes(job,
                            job.downloadedBytes);
                    long nowMs = System.currentTimeMillis();
                    boolean periodic = nowMs - job.speedNotifyAt
                            >= 700;
                    if (expected > 0) {
                        // perc = parcial/total x 100, sem
                        // maximo monotonico: se o esperado
                        // muda, a percentagem segue a formula
                        // dos bytes mostrados.
                        int shown = ProgressUtils.percent(job);
                        if (shown != lastPercent[0] || periodic) {
                            lastPercent[0] = shown;
                            job.speedNotifyAt = nowMs;
                            s.notifications.notifyProgress(job,
                                    "A descarregar... " + shown + "%"
                                            + ProgressUtils
                                                    .progressBytesText(job)
                                            + ProgressUtils
                                                    .speedEtaText(job,
                                                            speed),
                                    shown, false);
                        }
                    } else if (periodic) {
                        // Esperado ainda a caminho (metadados):
                        // bytes reais + velocidade no mesmo
                        // formato, barra indeterminada se ainda
                        // nao ha percentagem do time=, nunca
                        // 0% preso nem percentagem do callback
                        // apagada. Quando o esperado chegar, a
                        // linha ganha /f_size e ETA.
                        job.speedNotifyAt = nowMs;
                        int shown = Math.max(0, lastPercent[0]);
                        s.notifications.notifyProgress(job,
                                (shown > 0
                                        ? "A descarregar... "
                                                + shown + "%"
                                        : "A descarregar...")
                                        + ProgressUtils
                                                .progressBytesText(job)
                                        + ProgressUtils
                                                .speedEtaText(job,
                                                        speed),
                                shown, shown <= 0);
                    }
                }
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        poller.setDaemon(true);
        poller.start();
        return poller;
    }

    public void execute(YoutubeDLRequest request, DownloadJob job,
                         Runnable onFirstByte) throws Exception {
        // Ja ficou preso uma vez: os retries repetiam a mesma
        // espera um a um.
        if (job.clipStalled) throw stalledError();
        long downloadId = job.downloadId;
        // «A preparar» enquanto o yt-dlp obtém metadados/extracção;
        // só «A descarregar» depois do primeiro byte (progresso > 0,
        // mesmo abaixo de 1%). Uma vez a descarregar, não volta a
        // «A preparar» quando a segunda faixa (áudio) recomeça nos 0%.
        YtDlpRuntime.EXECUTING.incrementAndGet();
        final java.util.concurrent.atomic.AtomicBoolean convStop =
                new java.util.concurrent.atomic.AtomicBoolean(true);
        job.executePid = "vd-" + downloadId + "-" + job.seq;
        final java.util.concurrent.atomic.AtomicBoolean clipStop =
                new java.util.concurrent.atomic.AtomicBoolean(true);
        try {
        final boolean[] started = {false};
        final int[] lastPercent = {-2};
        if (job.isClip()) {
            clipStop.set(false);
            startClipPoller(job, clipStop, started, lastPercent,
                    onFirstByte);
        }
        while (true) {
            s.queue.waitIfPaused(job);
            final int network = s.network.changes();
            try {
                YoutubeDL.getInstance().execute(request,
                        job.executePid,
                        (progress, eta, line) -> {
                            // Sem rede, o yt-dlp salta os
                            // fragmentos que nao consegue e
                            // acaba com buracos: parar logo.
                            if (line != null && (line.contains(
                                            "Retrying")
                                    || line.contains(
                                            "Skipping fragment"))) {
                                s.network.recover(job,
                                        new java.io.IOException(line),
                                        s.network.changes());
                            }
                            // Trecho: quem descarrega e o ffmpeg
                            // e o progress do callback fica a 0;
                            // sem isto ficava «A preparar» ate ao
                            // fim. time= da linha da a percentagem
                            // real da seccao.
                            if (job.isClip() && line != null) {
                                int clipPct = clipLinePercent(job, line);
                                if (clipPct > 0) {
                                    if (!started[0]) {
                                        started[0] = true;
                                        job.downloading = true;
                                        if (onFirstByte != null) {
                                            onFirstByte.run();
                                        }
                                    }
                                    int byBytes = ProgressUtils
                                            .percent(job);
                                    int shown = byBytes >= 0
                                            && job.downloadedBytes > 0
                                            ? byBytes : clipPct;
                                    long nowMs =
                                            System.currentTimeMillis();
                                    // Mesmo texto completo do
                                    // poller (d_size/f_size ·
                                    // velocidade · faltam ~ETA),
                                    // nunca so a percentagem por
                                    // cima da linha completa; e
                                    // periodico, nao so na mudanca
                                    // de percentagem.
                                    if (!job.paused
                                            && (shown != lastPercent[0]
                                                    || nowMs
                                                            - job.speedNotifyAt
                                                            >= 700)) {
                                        lastPercent[0] = shown;
                                        job.speedNotifyAt = nowMs;
                                        double speed = ProgressUtils
                                                .speedFromBytes(job,
                                                        job.downloadedBytes);
                                        s.notifications.notifyProgress(
                                                job,
                                                "A descarregar... "
                                                        + shown + "%"
                                                        + ProgressUtils
                                                                .progressBytesText(job)
                                                        + ProgressUtils
                                                                .speedEtaText(job,
                                                                        speed),
                                                shown, false);
                                    }
                                    return kotlin.Unit.INSTANCE;
                                }
                                if (clipPct == 0 && started[0]) {
                                    // Destination/frame= a meio do
                                    // trecho: o progress do
                                    // callback e 0 e o caminho
                                    // normal poria «0%» por cima;
                                    // o poller mantem a linha.
                                    return kotlin.Unit.INSTANCE;
                                }
                            }
                            if (progress > 0 && !started[0]) {
                                started[0] = true;
                                job.downloading = true;
                                if (onFirstByte != null) onFirstByte.run();
                            }
                            int percent = Math.max(0, Math.min(100, progress.intValue()));
                            if (!started[0]) {
                                if (lastPercent[0] != -1) {
                                    lastPercent[0] = -1;
                                    s.notifications.notifyProgress(job, "A preparar", 0, true);
                                }
                            } else if (line != null && (line.contains("[Merger]")
                                    || line.contains("[ExtractAudio]")
                                    || line.contains("[EmbedThumbnail]")
                                    || line.contains("[Metadata]")
                                    || lastPercent[0] >= 101)) {
                                if (lastPercent[0] < 101) {
                                    lastPercent[0] = 101;
                                    job.downloading = false;
                                    // Comecou a converter: um pendente comeca
                                    // ja o processo de download.
                                    s.queue.releasePreparing(job);
                                    clipStop.set(true);
                                    convStop.set(false);
                                    startConversionPoller(job, convStop);
                                }
                            } else if (lastPercent[0] < 101 && !job.paused) {
                                updateYtDownloaded(job, progress, line);
                                // perc = parcial/total x 100 dos
                                // bytes mostrados. O percent do
                                // callback e POR FAIXA (e de outra
                                // seleccao em fallback): era ele
                                // que dava 431,40/500,11 MB = 86%
                                // mostrado como «54%». Sem total
                                // conhecido fica o do callback.
                                int byBytes = ProgressUtils
                                        .percent(job);
                                if (byBytes >= 0
                                        && job.downloadedBytes > 0) {
                                    percent = byBytes;
                                }
                                if (job.restoredPercent > 0
                                        && percent
                                                >= job.restoredPercent) {
                                    job.restoredPercent = 0;
                                }
                                // Velocidade real total pela
                                // janela de bytes mostrados (a da
                                // linha do yt-dlp e por faixa e ja
                                // vem suavizada/atrasada). Nunca em
                                // preparar/converter.
                                double speed = ProgressUtils.speedFromBytes(job,
                                        job.downloadedBytes);
                                long nowMs = System.currentTimeMillis();
                                if (percent != lastPercent[0]
                                        || nowMs - job.speedNotifyAt
                                                >= 700) {
                                    lastPercent[0] = percent;
                                    job.speedNotifyAt = nowMs;
                                    s.notifications.notifyProgress(job,
                                            "A descarregar... " + percent + "%"
                                                    + ProgressUtils.progressBytesText(job)
                                                    + ProgressUtils.speedEtaText(job, speed),
                                            percent, false);
                                }
                            }
                            return kotlin.Unit.INSTANCE;
                        });
                break;
            } catch (Exception e) {
                if (job.clipStalled && !YtDlpService.cancelledTokens
                        .contains(job.token)) {
                    throw stalledError();
                }
                // Pausa sem SIGSTOP: o processo foi morto de
                // proposito mantendo os .part. Esperar pelo
                // retomar e re-executar com --continue na mesma
                // pasta/info, sem perder o progresso nem cair
                // nos retries (que apagavam parciais).
                // Sem olhar para job.paused: a ligacao pode ter
                // voltado antes de se chegar aqui.
                if (job.pauseKilled
                        && !YtDlpService.cancelledTokens.contains(job.token)) {
                    s.queue.waitIfPaused(job);
                    job.pauseKilled = false;
                    convStop.set(true);
                    continue;
                }
                // Falhou por falta de rede, antes de ser parado.
                if (s.network.recover(job, e, network)) {
                    convStop.set(true);
                    continue;
                }
                throw e;
            }
        }
        } finally {
            job.executePid = null;
            clipStop.set(true);
            convStop.set(true);
            YtDlpRuntime.EXECUTING.decrementAndGet();
        }
    }
}
