package com.sergio.multidownload.download.clip;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.direct.SegmentedDownloader;

import com.sergio.multidownload.download.fetch.SizeProbe;

import com.sergio.multidownload.download.engine.StoragePaths;

import com.sergio.multidownload.download.engine.DownloadCancelledException;

import com.sergio.multidownload.download.engine.YtDlpService;

import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.utils.ProgressUtils;
import com.sergio.multidownload.utils.UrlUtils;
import java.io.File;

/** Trecho rapido em paralelo (sem uma so ligacao presa).
 *
 *  O trecho ia sempre pelo yt-dlp --download-sections: quem
 *  descarrega e o ffmpeg numa so ligacao, que o googlevideo
 *  estrangula a 0,06-0,19 MB/s e nunca melhora (o problema
 *  era pior nos trechos porque o nativo segmentado era
 *  saltado). Aqui, com a extraccao ja feita, le-se o sidx
 *  das faixas DASH MP4/M4A, descarrega-se so a fatia de
 *  bytes dos segmentos do intervalo em segmentos Range
 *  paralelos (SegmentedDownloader, como o inteiro) e corta-
 *  se localmente sem recodificar (ClipCutter). Sem sidx/
 *  formatos nativos, ou qualquer falha, devolve false/lanca
 *  e o DownloadEngine usa o --download-sections intacto. */
public final class ClipParallelDownloader {
    private final YtDlpService s;
    private final ClipCutter cutter;

    public ClipParallelDownloader(YtDlpService s) {
        this.s = s;
        this.cutter = new ClipCutter(s);
    }

    private static final long HEAD_BYTES = 256L * 1024;

    /** Trecho de live pelo stream ja obtido no dialogo
     *  (LiveStreamCache), sem espera por metadados nem
     *  extraccao: o arranque do DownloadService dele.
     *  False se nao houver stream fresco/qualidade certa;
     *  o motor segue para o caminho normal intacto. */
    public boolean tryDirectLive(DownloadJob job,
            Runnable onFirstByte) throws Exception {
        if (!job.isClip()) return false;
        return new LiveClipDownloader(s)
                .tryDirectCached(job, onFirstByte);
    }

    /** true se o trecho ficou descarregado e cortado. */
    public boolean tryDownload(DownloadJob job, File infoFile,
            Runnable onFirstByte) throws Exception {
        if (!job.isClip() || infoFile == null) return false;
        String text = new String(java.nio.file.Files.readAllBytes(
                infoFile.toPath()),
                java.nio.charset.StandardCharsets.UTF_8);
        org.json.JSONObject info = new org.json.JSONObject(text);
        boolean live = com.sergio.multidownload.utils.LiveInfo
                .isLive(info);
        if (com.sergio.multidownload.download.facebook
                .FacebookFallback.isFacebookUrl(job.url)) {
            // Tambem a false: live que entretanto acabou ja e
            // um video normal e segue o caminho normal.
            job.facebookLiveClip = live;
        }
        if (live) {
            // Live a decorrer: sem sidx nem faixas inteiras
            // (nunca acabam); segmentos HLS do intervalo.
            // Falhar aqui cai para o --download-sections.
            return new LiveClipDownloader(s)
                    .tryDownload(job, info, onFirstByte);
        }
        org.json.JSONArray formats = info.optJSONArray("formats");
        if (formats == null) return false;
        org.json.JSONObject[] chosen =
                s.nativeDownloader.chooseFormats(job, formats);
        if (chosen == null) return false;
        double durationSec = info.optDouble("duration", 0);
        if (durationSec <= 0) {
            durationSec = job.knownDuration > 0
                    ? job.knownDuration : job.metadataDuration;
        }
        if (durationSec <= 0) return false;
        String title = info.optString("title", "");
        if (title.isEmpty()) {
            title = job.knownTitle == null ? "video"
                    : job.knownTitle;
        }
        String safe = StoragePaths.safeFileName(title);
        if (safe.length() > 80) {
            safe = StoragePaths.safeFileName(safe.substring(0, 80));
        }
        if (safe.isEmpty()) safe = "video";
        job.nativeSafeTitle = safe;

        // Tamanho exacto de cada faixa (sonda paralela se o
        // JSON nao trouxer filesize, como no nativo).
        {
            java.util.List<org.json.JSONObject> need =
                    new java.util.ArrayList<>();
            for (org.json.JSONObject f : chosen) {
                if (f.optLong("filesize", 0) <= 0) need.add(f);
            }
            if (!need.isEmpty()) {
                long[] probed = SizeProbe.probeExactSizes(need);
                for (int i = 0; i < need.size(); i++) {
                    if (probed[i] > 0) {
                        try {
                            need.get(i).put("filesize", probed[i]);
                        } catch (Exception ignored) {
                            Quiet.note(ignored);
                        }
                    }
                }
            }
        }
        for (org.json.JSONObject f : chosen) {
            if (f.optLong("filesize", 0) <= 0) return false;
        }

        final double duration = durationSec;
        Reporter reporter = new Reporter(job, onFirstByte);
        final File[] slicePlayable = new File[chosen.length];
        File[] playable = slicePlayable;
        long[] segStartUs = new long[chosen.length];
        final Exception[] failure = {null};
        java.util.List<Thread> threads = new java.util.ArrayList<>();
        for (int i = 0; i < chosen.length; i++) {
            final int idx = i;
            Thread th = new Thread(() -> {
                try {
                    slicePlayable[idx] = fetchTrackSlice(job,
                            chosen[idx], idx, chosen.length,
                            duration, reporter, segStartUs);
                } catch (Exception e) {
                    synchronized (failure) {
                        if (failure[0] == null) failure[0] = e;
                    }
                }
            });
            threads.add(th);
            th.start();
        }
        for (Thread th : threads) th.join();
        if (YtDlpService.cancelledTokens.contains(job.token)) {
            throw new DownloadCancelledException();
        }
        if (failure[0] != null) {
            if (failure[0] instanceof
                    DownloadCancelledException) {
                throw failure[0];
            }
            android.util.Log.i("MultiDownloader",
                    "fatia do trecho falhou, reserva rapida: "
                            + failure[0]);
            playable = fetchFullTracks(job, chosen, reporter);
            if (playable == null) {
                cleanupIntermediates(job, chosen.length,
                        false);
                throw failure[0];
            }
            java.util.Arrays.fill(segStartUs, 0);
        }
        for (File f : playable) {
            if (f == null) {
                playable = fetchFullTracks(job, chosen,
                        reporter);
                if (playable == null) {
                    cleanupIntermediates(job, chosen.length,
                            false);
                    return false;
                }
                java.util.Arrays.fill(segStartUs, 0);
                break;
            }
        }

        // Descarregado: cortar localmente (converter liberta
        // o lugar da fila, como o mux do nativo).
        job.downloading = false;
        s.notifications.notifyProgress(job, "A converter... 0%",
                0, true);
        s.queue.releasePreparing(job);
        try {
            File out;
            if (job.audioOnly && job.mp3) {
                File cut = new File(job.dir, "clip-cut.m4a");
                cutter.cutMux(job, playable, cut, segStartUs);
                out = new File(job.dir, safe + ".mp3");
                cutter.convertToMp3(job, cut, out);
                cut.delete();
            } else if (job.audioOnly) {
                out = new File(job.dir, safe + ".m4a");
                cutter.cutMux(job, playable, out, segStartUs);
            } else if (playable.length == 1) {
                // Progressivo: video+audio do mesmo ficheiro.
                out = new File(job.dir, safe + ".mp4");
                cutter.cutMux(job,
                        new File[]{playable[0], playable[0]}, out,
                        new long[]{segStartUs[0], segStartUs[0]});
            } else {
                out = new File(job.dir, safe + ".mp4");
                cutter.cutMux(job, playable, out, segStartUs);
            }
            cleanupIntermediates(job, chosen.length, true);
            android.util.Log.i("MultiDownloader",
                    "trecho rapido paralelo: " + out.length()
                            + " bytes");
            return out.isFile() && out.length() > 10_000;
        } catch (DownloadCancelledException ce) {
            throw ce;
        } catch (Exception cutFail) {
            // Corte da fatia falhou: nao cair ja para o
            // ffmpeg lento. Faixas inteiras em paralelo e
            // cortar outra vez; so depois desistir.
            android.util.Log.i("MultiDownloader",
                    "corte da fatia falhou, reserva rapida: "
                            + cutFail);
            File[] full = fetchFullTracks(job, chosen,
                    reporter);
            if (full == null) {
                cleanupIntermediates(job, chosen.length,
                        false);
                throw cutFail;
            }
            java.util.Arrays.fill(segStartUs, 0);
            File out;
            if (job.audioOnly && job.mp3) {
                File cut = new File(job.dir, "clip-cut.m4a");
                cutter.cutMux(job, full, cut, segStartUs);
                out = new File(job.dir, safe + ".mp3");
                cutter.convertToMp3(job, cut, out);
                cut.delete();
            } else if (job.audioOnly) {
                out = new File(job.dir, safe + ".m4a");
                cutter.cutMux(job, full, out, segStartUs);
            } else if (full.length == 1) {
                out = new File(job.dir, safe + ".mp4");
                cutter.cutMux(job,
                        new File[]{full[0], full[0]}, out,
                        new long[]{0, 0});
            } else {
                out = new File(job.dir, safe + ".mp4");
                cutter.cutMux(job, full, out, segStartUs);
            }
            cleanupIntermediates(job, chosen.length, true);
            return out.isFile() && out.length() > 10_000;
        }
    }

    /** Cabeca (sidx) + fatia dos segmentos do trecho, juntas
     *  num ficheiro reproduzivel; null se nao houver sidx. */
    private File fetchTrackSlice(DownloadJob job,
            org.json.JSONObject fmt, int idx, int trackCount,
            double durationSec, Reporter reporter,
            long[] segStartUs) throws Exception {
        long fileSize = fmt.optLong("filesize", 0);
        int cap = trackCount > 1
                ? (idx == 0 ? 6 : 2) : 8;
        SegmentedDownloader segmented = new SegmentedDownloader(s);
        File headFile = new File(job.dir,
                "clip-head-" + idx + ".bin");
        long headLen = Math.min(HEAD_BYTES, fileSize);
        byte[] head = null;
        SidxParser.Sidx sidx = null;
        // Videos longos: moov+sidx pode passar dos 256 KB e
        // o parse falhava com a cabeca truncada, caindo para
        // o ffmpeg lento. Crescer a cabeca (paralelo, rapido)
        // enquanto uma caixa comecada nela nao couber.
        while (true) {
            if (!segmented.downloadRange(job, fmt, headFile, 0,
                    headLen, 4, reporter)) {
                return null;
            }
            head = java.nio.file.Files.readAllBytes(
                    headFile.toPath());
            sidx = SidxParser.parse(head, fileSize,
                    durationSec);
            if (sidx != null) break;
            if (!headTruncated(head, fileSize)
                    || headLen >= Math.min(fileSize,
                            8L * 1024 * 1024)) {
                android.util.Log.i("MultiDownloader",
                        "trecho sem sidx faixa " + idx
                                + " cabeca " + headLen);
                return null;
            }
            headLen = Math.min(fileSize, headLen * 4);
        }
        double clipStartSec = job.clipStartMs / 1000.0;
        double clipEndSec = job.clipEndMs / 1000.0;
        int first = -1;
        int last = -1;
        for (int i = 0; i < sidx.startSec.length; i++) {
            if (sidx.startSec[i] <= clipStartSec) first = i;
            if (last < 0 && sidx.endSec[i] >= clipEndSec) {
                last = i;
            }
        }
        if (first < 0) first = 0;
        if (last < 0) last = sidx.startSec.length - 1;
        if (last < first) last = first;
        segStartUs[idx] = Math.round(sidx.startSec[first]
                * 1_000_000.0);
        long sliceStart = first == 0
                ? sidx.sidxEnd : sidx.byteStarts[first];
        long sliceEnd = sidx.byteEnds[last];
        File sliceFile = new File(job.dir,
                "clip-track-" + idx + ".slice");
        if (sliceEnd <= headLen) {
            // Trecho no inicio: a fatia ja veio na cabeca.
            try (java.io.OutputStream os =
                         new java.io.FileOutputStream(sliceFile)) {
                os.write(head, (int) sliceStart,
                        (int) (sliceEnd - sliceStart));
            }
        } else if (!segmented.downloadRange(job, fmt, sliceFile,
                sliceStart, sliceEnd, cap, reporter)) {
            return null;
        }
        File playable = new File(job.dir,
                "clip-play-" + idx + ".mp4");
        try (java.io.OutputStream os =
                     new java.io.FileOutputStream(playable)) {
            os.write(head, 0, (int) sidx.sidxEnd);
            try (java.io.InputStream in =
                         new java.io.FileInputStream(sliceFile)) {
                byte[] buf = new byte[256 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                }
            }
        }
        return playable;
    }

    /** Uma caixa comecada na cabeca continua para la dela:
     *  vale a pena buscar cabeca maior antes de desistir. */
    private static boolean headTruncated(byte[] head,
            long fileSize) {
        long off = 0;
        while (off + 8 <= head.length) {
            long size = ((long) (head[(int) off] & 0xff) << 24)
                    | ((head[(int) off + 1] & 0xff) << 16)
                    | ((head[(int) off + 2] & 0xff) << 8)
                    | (head[(int) off + 3] & 0xffL);
            String type = new String(head, (int) off + 4, 4,
                    java.nio.charset.StandardCharsets
                            .ISO_8859_1);
            if ("moof".equals(type) || "mdat".equals(type)) {
                return false;
            }
            if (size == 1) {
                if (off + 16 > head.length) return true;
                size = 0;
                for (int i = 0; i < 8; i++) {
                    size = (size << 8)
                            | (head[(int) off + 8 + i] & 0xffL);
                }
            } else if (size == 0) {
                return false;
            }
            if (size < 8 || off + size > fileSize) return false;
            if (off + size > head.length) return true;
            off += size;
        }
        return off < fileSize;
    }

    /** Reserva RAPIDA quando a fatia sidx nao da (sem sidx,
     *  corte falhou): faixas inteiras em segmentos paralelos
     *  - o mesmo caminho do download inteiro, que vai a
     *  15 MB/s - e corte local. Gasta os dados do inteiro,
     *  mas nunca cai para o ffmpeg numa so ligacao a
     *  0,19 MB/s. So se isto tambem falhar e que o motor
     *  usa o --download-sections. */
    private File[] fetchFullTracks(DownloadJob job,
            org.json.JSONObject[] chosen, Reporter reporter)
            throws Exception {
        android.util.Log.i("MultiDownloader",
                "trecho reserva rapida: faixas inteiras"
                        + " em segmentos");
        reporter.reset();
        job.downloadedBytes = 0;
        com.sergio.multidownload.utils.ProgressUtils
                .resetSpeed(job);
        File[] full = new File[chosen.length];
        final Exception[] failure = {null};
        java.util.List<Thread> threads =
                new java.util.ArrayList<>();
        for (int i = 0; i < chosen.length; i++) {
            final int idx = i;
            Thread th = new Thread(() -> {
                try {
                    long size = chosen[idx]
                            .optLong("filesize", 0);
                    int cap = chosen.length > 1
                            ? (idx == 0 ? 6 : 2) : 8;
                    File out = new File(job.dir,
                            "clip-full-" + idx + ".mp4");
                    if (new SegmentedDownloader(s)
                            .downloadRange(job, chosen[idx],
                                    out, 0, size, cap,
                                    reporter)) {
                        full[idx] = out;
                    }
                } catch (Exception e) {
                    synchronized (failure) {
                        if (failure[0] == null) failure[0] = e;
                    }
                }
            });
            threads.add(th);
            th.start();
        }
        for (Thread th : threads) th.join();
        if (failure[0] != null) throw failure[0];
        for (File f : full) if (f == null) return null;
        return full;
    }

    /** Apaga intermedios; cabeca/fatia completas ficam para
     *  retoma quando success=false por falha de rede/corte
     *  (o fallback yt-dlp nao as conta: extensoes .bin/
     *  .slice; segmentos .part apagam-se para nao inflar o
     *  progresso do fallback). */
    private void cleanupIntermediates(DownloadJob job,
            int trackCount, boolean success) {
        for (int i = 0; i < trackCount; i++) {
            new File(job.dir, "clip-play-" + i + ".mp4").delete();
            if (success) {
                new File(job.dir, "clip-full-" + i + ".mp4")
                        .delete();
            }
            if (success) {
                new File(job.dir, "clip-head-" + i + ".bin")
                        .delete();
                new File(job.dir, "clip-track-" + i + ".slice")
                        .delete();
            }
        }
        new File(job.dir, "clip-cut.m4a").delete();
        File[] files = job.dir.listFiles();
        if (files != null) {
            for (File f : files) {
                String n = f.getName();
                if (n.startsWith("clip-head-")
                        || n.startsWith("clip-track-")) {
                    if (n.contains(".seg")) f.delete();
                }
            }
        }
    }

    /** Progresso do trecho rapido: bytes reais das ligacoes
     *  paralelas contra o esperado do trecho, velocidade/
     *  ETA no formato d_size/f_size · velocidade · faltam. */
    private final class Reporter
            implements SegmentedDownloader.Reporter {
        private final DownloadJob job;
        private final Runnable onFirstByte;
        private final java.util.concurrent.atomic.AtomicLong done =
                new java.util.concurrent.atomic.AtomicLong(0);
        private boolean firstByte;
        private int lastPct = -1;

        Reporter(DownloadJob job, Runnable onFirstByte) {
            this.job = job;
            this.onFirstByte = onFirstByte;
        }

        void reset() {
            done.set(0);
            synchronized (this) { lastPct = -1; }
        }

        @Override
        public void onBytes(long delta) {
            long d = done.addAndGet(delta);
            synchronized (this) {
                if (!firstByte && d > 0) {
                    firstByte = true;
                    job.downloading = true;
                    if (onFirstByte != null) onFirstByte.run();
                }
            }
            if (d > job.downloadedBytes) {
                job.downloadedBytes = d;
            }
            long expected = ProgressUtils.expectedTotalBytes(job);
            double speed = ProgressUtils.speedFromBytes(job,
                    job.downloadedBytes);
            long nowMs = System.currentTimeMillis();
            int pct = Math.max(0, ProgressUtils.percent(job));
            synchronized (this) {
                if (!job.paused && (pct != lastPct
                        || nowMs - job.speedNotifyAt >= 500)) {
                    lastPct = pct;
                    job.speedNotifyAt = nowMs;
                    s.notifications.notifyProgress(job,
                            (expected > 0
                                    ? "A descarregar... " + pct + "%"
                                    : "A descarregar...")
                                    + ProgressUtils
                                            .progressBytesText(job)
                                    + ProgressUtils
                                            .speedEtaText(job, speed),
                            pct, expected <= 0);
                }
            }
        }
    }
}
