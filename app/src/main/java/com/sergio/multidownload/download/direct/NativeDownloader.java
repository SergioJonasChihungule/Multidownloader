package com.sergio.multidownload.download.direct;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.fetch.SizeProbe;

import com.sergio.multidownload.download.engine.StoragePaths;

import com.sergio.multidownload.download.engine.DownloadCancelledException;

import com.sergio.multidownload.download.engine.YtDlpService;

import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.utils.ProgressUtils;
import java.io.File;

/** Download nativo paralelo e mux MP4. Extraido de YtDlpService sem mudar comportamento. */
public final class NativeDownloader {
    private final YtDlpService s;

    public NativeDownloader(YtDlpService s) {
        this.s = s;
    }

    // ---------- Download nativo (salto grande) ----------
    // Com a extraccao ja feita (info.json), descarrega os URLs
    // directos sem processo Python/yt-dlp. Conservador: so formatos
    // simples (audio m4a unico, video progressivo mp4, ou video
    // mp4/avc + audio m4a com merge MediaMuxer). Qualquer duvida
    // devolve false/lanca e o chamador usa o yt-dlp intacto.
    // Nativo falhou a meio: renomear os parciais para o nome
    // .part que o yt-dlp espera (<titulo>.f<id>.<ext>.part) para
    // o fallback retomar com --continue em vez de descarregar
    // tudo outra vez (download duplo). Se o nome nao bater com o
    // do yt-dlp, fica orfao inofensivo apagado no fim; o que nao
    // pode ficar e um .mp4 parcial com nome final, que o yt-dlp
    // tomava por completo e saltava o download.
    public void stashNativePartials(DownloadJob job, String safe,
            org.json.JSONObject[] fmts, File[] outs) {
        if (job.restored) return;
        for (int i = 0; i < outs.length; i++) {
            File out = outs[i];
            if (!out.isFile() || out.length() == 0) continue;
            String ext = fmts[i].optString("ext", "");
            long expected = fmts[i].optLong("filesize", 0);
            if (expected > 0 && out.length() > expected) {
                // Maior que o formato: retomar com --continue
                // pedia Range alem do fim (416) em todos os
                // retries. Nao e de confiar, apaga-se.
                out.delete();
                continue;
            }
            // Ja completa: nome final da faixa, sem .part.
            // Como .part, o yt-dlp retomava em
            // bytes=<tamanho>- (o fim exacto) e o servidor
            // respondia 416; com o nome final ele reconhece
            // a faixa como descarregada e so busca a outra.
            boolean complete = expected > 0
                    && out.length() == expected;
            String name = (outs.length == 1 && !job.audioOnly
                    ? safe + "." + ext : trackName(safe, fmts[i]))
                    + (complete ? "" : ".part");
            File dest = new File(job.dir, name);
            if (!dest.equals(out)) {
                if (dest.exists()) dest.delete();
                if (!out.renameTo(dest)) out.delete();
            }
        }
    }

    private static String trackName(String safe,
            org.json.JSONObject format) {
        return safe + ".f" + SizeProbe.formatId(format) + "."
                + format.optString("ext", "");
    }

    /** O contrario de stashNativePartials: o nativo volta a tentar
     *  com enderecos novos e aproveita as faixas ja descarregadas.
     *  So pelos nomes com o id do formato: os outros podem ser de
     *  outra qualidade. */
    private void unstashNativePartials(DownloadJob job,
            org.json.JSONObject[] fmts, File[] outs) {
        if (job.nativeSafeTitle == null
                || (outs.length == 1 && !job.audioOnly)) {
            return;
        }
        for (int i = 0; i < outs.length; i++) {
            if (outs[i].exists()) continue;
            String name = trackName(job.nativeSafeTitle, fmts[i]);
            File kept = new File(job.dir, name);
            if (!kept.isFile()) kept = new File(job.dir, name + ".part");
            long expected = fmts[i].optLong("filesize", 0);
            if (kept.isFile() && expected > 0
                    && kept.length() <= expected) {
                kept.renameTo(outs[i]);
            }
        }
    }

    /** Tamanho exacto das faixas que o JSON nao traz. Repete-se se
     *  a rede cair a meio: sem ele os segmentos ja descarregados
     *  nao se aproveitavam. */
    public void fillSizes(DownloadJob job, org.json.JSONObject[] fmts)
            throws DownloadCancelledException {
        while (true) {
            s.queue.waitIfPaused(job);
            int network = s.network.changes();
            java.util.List<org.json.JSONObject> need =
                    new java.util.ArrayList<>();
            for (org.json.JSONObject f : fmts) {
                if (f.optLong("filesize", 0) <= 0) need.add(f);
            }
            if (need.isEmpty()) return;
            long[] probed = SizeProbe.probeExactSizes(need);
            boolean missing = false;
            for (int i = 0; i < need.size(); i++) {
                if (probed[i] <= 0) {
                    missing = true;
                    continue;
                }
                try {
                    need.get(i).put("filesize", probed[i]);
                } catch (Exception ignored) {
                    Quiet.note(ignored);
                }
            }
            if (!missing || !s.network.recover(job, null, network)) {
                return;
            }
        }
    }

    public boolean nativeDownload(DownloadJob job, File infoFile,
            Runnable onFirstByte) throws Exception {
        try {
            return nativeDownloadInner(job, infoFile, onFirstByte);
        } catch (DownloadCancelledException ce) {
            throw ce;
        } catch (Exception e) {
            // Parciais renomeados dentro de downloadNative/mux;
            // aqui so se garante que nenhum ficheiro de media
            // parcial fica com nome final para o yt-dlp saltar.
            throw e;
        }
    }

    public boolean nativeDownloadInner(DownloadJob job, File infoFile,
            Runnable onFirstByte) throws Exception {
        String text = new String(java.nio.file.Files.readAllBytes(
                infoFile.toPath()), java.nio.charset.StandardCharsets.UTF_8);
        org.json.JSONObject info = new org.json.JSONObject(text);
        org.json.JSONArray formats = info.optJSONArray("formats");
        if (formats == null) return false;
        String title = info.optString("title", "");
        if (title.isEmpty()) title = job.knownTitle == null
                ? "video" : job.knownTitle;
        String safe = StoragePaths.safeFileName(title);
        if (safe.length() > 80) {
            safe = StoragePaths.safeFileName(
                    safe.substring(0, 80));
        }
        if (safe.isEmpty()) safe = "video";
        job.nativeSafeTitle = safe;
        org.json.JSONObject[] chosen = chooseFormats(job, formats);
        if (chosen == null) return false;
        if (chosen.length == 1) {
            File out = new File(job.dir,
                    safe + (job.audioOnly ? ".m4a" : ".mp4"));
            downloadNative(job, chosen, new File[]{out},
                    onFirstByte);
            return out.isFile() && out.length() > 50_000;
        }
        File vPart = new File(job.dir, "native-video.part");
        File aPart = new File(job.dir, "native-audio.part");
        downloadNative(job, chosen,
                new File[]{vPart, aPart}, onFirstByte);
        if (YtDlpService.cancelledTokens.contains(job.token)) {
            throw new DownloadCancelledException();
        }
        job.downloading = false;
        s.notifications.notifyProgress(job, "A converter... 0%", 0, true);
        s.queue.releasePreparing(job);
        File out = new File(job.dir, safe + ".mp4");
        try {
            muxMp4(job, vPart, aPart, out);
        } catch (DownloadCancelledException ce) {
            throw ce;
        } catch (Exception muxFail) {
            if (!job.restored && out.isFile()) out.delete();
            stashNativePartials(job, safe, chosen,
                    new File[]{vPart, aPart});
            throw muxFail;
        }
        vPart.delete(); aPart.delete();
        return out.isFile() && out.length() > 50_000;
    }

    /** Formatos nativos a descarregar: os exactos do dialogo
     *  (selector) ou a melhor combinacao MP4/M4A. Null se nao
     *  forem nativos (HLS, WebM/opus, sem URL directo): o
     *  chamador usa o yt-dlp intacto. Partilhado com o trecho
     *  rapido (ClipParallelDownloader), que descarrega so a
     *  fatia de bytes destes formatos. */
    public org.json.JSONObject[] chooseFormats(DownloadJob job,
            org.json.JSONArray formats) {
        if (job.formatSelector != null
                && !job.formatSelector.isEmpty()) {
            String[] ids = job.formatSelector.split("\\+");
            org.json.JSONObject[] chosen =
                    new org.json.JSONObject[ids.length];
            for (int i = 0; i < ids.length; i++) {
                for (int j = 0; j < formats.length(); j++) {
                    org.json.JSONObject f = formats.optJSONObject(j);
                    if (f != null && ids[i].equals(SizeProbe.formatId(f))) {
                        chosen[i] = f;
                        break;
                    }
                }
                if (chosen[i] == null
                        || !chosen[i].optString("url", "")
                                .startsWith("http")
                        || chosen[i].optString("protocol", "")
                                .contains("m3u8")) {
                    return null;
                }
            }
            if (job.audioOnly) {
                return chosen.length == 1 && "m4a".equals(
                        chosen[0].optString("ext", ""))
                        ? chosen : null;
            }
            if (chosen.length == 1) {
                return "mp4".equals(chosen[0].optString("ext", ""))
                        && !"none".equals(chosen[0].optString(
                                "acodec", "none")) ? chosen : null;
            }
            if (chosen.length == 2) {
                return "mp4".equals(chosen[0].optString("ext", ""))
                        && "m4a".equals(chosen[1].optString(
                                "ext", "")) ? chosen : null;
            }
            return null;
        }
        org.json.JSONObject bestAudioM4a = null;
        org.json.JSONObject bestVideoOnly = null;
        org.json.JSONObject bestProgressive = null;
        double aTbr = -1, vTbr = -1, pTbr = -1;
        int vH = -1, pH = -1;
        for (int i = 0; i < formats.length(); i++) {
            org.json.JSONObject f = formats.optJSONObject(i);
            if (f == null) continue;
            String url = f.optString("url", "");
            if (!url.startsWith("http")) continue;
            if (f.optString("protocol", "").contains("m3u8")) continue;
            String vc = f.optString("vcodec", "none");
            String ac = f.optString("acodec", "none");
            String ext = f.optString("ext", "");
            double tbr = f.optDouble("tbr", 0);
            int h = f.optInt("height", 0);
            if ("none".equals(vc) && !"none".equals(ac)
                    && "m4a".equals(ext) && tbr > aTbr) {
                aTbr = tbr; bestAudioM4a = f;
            }
            if (!"none".equals(vc) && h > 0 && h <= job.maxHeight
                    && "mp4".equals(ext)) {
                if ("none".equals(ac) && (h > vH
                        || (h == vH && tbr > vTbr))) {
                    vH = h; vTbr = tbr; bestVideoOnly = f;
                }
                if (!"none".equals(ac) && (h > pH
                        || (h == pH && tbr > pTbr))) {
                    pH = h; pTbr = tbr; bestProgressive = f;
                }
            }
        }
        if (job.audioOnly) {
            return bestAudioM4a == null ? null
                    : new org.json.JSONObject[]{bestAudioM4a};
        }
        // Video: progressivo se nao perder altura; senao
        // video+audio em paralelo com merge MediaMuxer.
        if (bestProgressive != null
                && (bestVideoOnly == null || pH >= vH)) {
            return new org.json.JSONObject[]{bestProgressive};
        }
        if (bestVideoOnly == null || bestAudioM4a == null) {
            return null;
        }
        return new org.json.JSONObject[]{bestVideoOnly,
                bestAudioM4a};
    }

    public void downloadNative(DownloadJob job, org.json.JSONObject[] fmts,
            File[] outs, Runnable onFirstByte) throws Exception {
        // Sem filesize no JSON (comum no visionos) os segmentos
        // paralelos nunca arrancavam e a faixa ia numa so
        // ligacao estrangulada a 0,06-0,13 MB/s. Sondar o
        // tamanho exacto de cada faixa em paralelo (Range
        // bytes=0-0) e injecta-lo: segmentos activos sempre
        // que o servidor responde ao Range.
        fillSizes(job, fmts);
        unstashNativePartials(job, fmts, outs);
        long total = 0;
        for (org.json.JSONObject f : fmts) {
            // So filesize real: filesize_approx fazia a
            // percentagem passar de 100/final diferente.
            long s = f.optLong("filesize", 0);
            if (s > 0) total += s;
            else total = -1;
        }
        if (total < 0) total = job.knownSize;
        else if (total > 0) {
            job.totalBytes = total;
            if (job.knownSize <= 0) {
                // Soma exacta das faixas nativas = tamanho final:
                // entra ja no detalhe (converter/guardar nao
                // ficam com «a obter tamanho...»).
                job.knownSize = total;
                if (job.audioOnly) {
                    // Final = faixa + capa embutida + tag.
                    File coverFile = new File(
                            StoragePaths.thumbsDir(),
                            job.downloadId + ".jpg");
                    if (coverFile.isFile()
                            && coverFile.length() > 0) {
                        job.knownSize = total
                                + coverFile.length() + 1024L;
                    }
                }
                long dur = job.knownDuration > 0
                        ? job.knownDuration : job.metadataDuration;
                if (dur <= 0) {
                    dur = DownloadStore.durationOf(s,
                            job.downloadId);
                }
                DownloadStore.setKnownMetadata(s, job.downloadId,
                        null, dur,
                        (job.audioOnly ? "Áudio" : "Vídeo") + " · "
                                + FormatUtils.formatSize(job.knownSize)
                                + (dur > 0 ? " · "
                                        + FormatUtils.formatDuration(dur) : ""));
            }
        }
        final long totalBytes = total;
        final java.util.concurrent.atomic.AtomicLong done =
                new java.util.concurrent.atomic.AtomicLong(0);
        final int[] lastPct = {-1};
        final boolean[] firstByte = {false};
        // Progresso partilhado sequencial/segmentos: bytes
        // reais de todas as faixas/ligacoes, primeiro byte e
        // notificacao com velocidade/ETA.
        SegmentedDownloader.Reporter reporter = delta -> {
            long d = done.addAndGet(delta);
            if (d > job.downloadedBytes) {
                job.downloadedBytes = d;
            }
            synchronized (firstByte) {
                if (!firstByte[0] && d > 0) {
                    firstByte[0] = true;
                    job.downloading = true;
                    if (onFirstByte != null) onFirstByte.run();
                }
            }
            double speed = ProgressUtils.speedFromBytes(job, d);
            long nowMs = System.currentTimeMillis();
            // perc = parcial/total x 100 dos bytes MOSTRADOS:
            // d e local a esta tentativa e divergia do
            // downloadedBytes monotonico (retry/retoma), e
            // totalBytes local divergia do total mostrado.
            int pct = ProgressUtils.percent(job);
            if (pct < 0) pct = job.lastPercent;
            if (job.restoredPercent > 0
                    && pct >= job.restoredPercent) {
                job.restoredPercent = 0;
            }
            synchronized (lastPct) {
                if (!job.paused && (pct != lastPct[0]
                        || nowMs - job.speedNotifyAt >= 500)) {
                    lastPct[0] = pct;
                    job.speedNotifyAt = nowMs;
                    s.notifications.notifyProgress(job,
                            (ProgressUtils.percent(job) >= 0
                                    ? "A descarregar... " + pct + "%"
                                    : "A descarregar...")
                                    + ProgressUtils.progressBytesText(job)
                                    + (speed > 0
                                            ? " \u00b7 " + FormatUtils
                                                    .formatSpeed(speed)
                                            : "")
                                    + ProgressUtils.etaText(job, speed),
                            pct, ProgressUtils.percent(job) < 0);
                }
            }
        };
        java.util.List<Thread> threads = new java.util.ArrayList<>();
        final Exception[] failure = {null};
        for (int i = 0; i < fmts.length; i++) {
            final org.json.JSONObject f = fmts[i];
            final File out = outs[i];
            Thread th = new Thread(() -> {
                // Pausa honesta: para de ler, fecha a ligacao e
                // retoma com Range a partir dos bytes ja no
                // ficheiro. Quedas a meio retomam da mesma forma
                // (limitado, para nao prender em URL expirado).
                long expected = f.optLong("filesize", 0);
                long written = out.isFile() ? out.length() : 0;
                int stalls = 0;
                int slowReconnects = 0;
                try {
                    // Faixa com tamanho exacto: segmentos Range
                    // em paralelo (uma so ligacao estrangulada
                    // prendia a velocidade baixa ate ao fim).
                    // Sem tamanho/parcial sequencial antigo,
                    // devolve false sem escrever nada.
                    int segCap = fmts.length > 1
                            ? (expected >= 8L * 1024 * 1024 ? 6 : 2)
                            : 8;
                    if (new SegmentedDownloader(s).download(
                            job, f, out, expected,
                            segCap, reporter)) {
                        return;
                    }
                    done.addAndGet(written);
                    while (true) {
                        s.queue.waitIfPaused(job);
                        if (expected > 0 && written >= expected) break;
                        long beforeAttempt = written;
                        int network = s.network.changes();
                        // Porta global de ligacoes, por bloco
                        // (ver ConnectionGate).
                        s.gate.acquire(job);
                        long attemptStartMs =
                                System.currentTimeMillis();
                        java.net.HttpURLConnection conn = null;
                        boolean cleanEof = false;
                        try {
                            // Blocos Range de 2 MB: uma ligacao
                            // unica longa e estrangulada pelo
                            // googlevideo e um bloco de 10 MB a
                            // 0,2 MB/s prendia a velocidade baixa
                            // durante ~50 s; blocos curtos e a
                            // reconexao por lentidao abaixo
                            // renovam a ligacao depressa.
                            long chunkEnd = written
                                    + 2L * 1024 * 1024 - 1;
                            if (expected > 0) {
                                chunkEnd = Math.min(expected - 1,
                                        chunkEnd);
                            }
                            conn = SegmentedDownloader.open(
                                    job, f, written, chunkEnd);
                            int code = conn.getResponseCode();
                            if (code == 416 && written > 0
                                    && expected <= 0) {
                                // Sem tamanho conhecido, Range
                                // alem do fim = ja esta tudo.
                                break;
                            }
                            if (code == 416) {
                                // Falta para o tamanho esperado
                                // e o servidor diz que o ficheiro
                                // acaba antes: parcial maior que
                                // o real. Aceitar guardava faixa
                                // truncada; falhar cai para o
                                // yt-dlp e o retry limpa o .part.
                                throw new java.io.IOException(
                                        "HTTP 416");
                            }
                            if (code < 200 || code >= 300) {
                                throw new java.io.IOException(
                                        "HTTP " + code);
                            }
                            if (code == 206 && expected <= 0) {
                                String range = conn.getHeaderField(
                                        "Content-Range");
                                if (range != null
                                        && range.contains("/")) {
                                    try {
                                        expected = Long.parseLong(range
                                                .substring(range
                                                        .lastIndexOf('/')
                                                        + 1).trim());
                                    } catch (Exception ignored) {
                                    }
                                }
                            }
                            boolean append = code == 206;
                            if (written > 0 && !append) {
                                // Servidor ignorou o Range: recomeca
                                // esta faixa do zero, sem duplicar.
                                done.addAndGet(-written);
                                written = 0;
                            }
                            try (java.io.InputStream in =
                                         conn.getInputStream();
                                 java.io.OutputStream os =
                                         new java.io.FileOutputStream(
                                                 out, append)) {
                                byte[] buf = new byte[256 * 1024];
                                int n;
                                cleanEof = true;
                                while ((n = in.read(buf)) > 0) {
                                    if (YtDlpService.cancelledTokens.contains(
                                            job.token)) {
                                        throw new DownloadCancelledException();
                                    }
                                    os.write(buf, 0, n);
                                    written += n;
                                    reporter.onBytes(n);
                                    if (job.paused) { cleanEof = false; break; }
                                    if (slowReconnects
                                            < SegmentedDownloader
                                                    .maxSlowReconnects()
                                            && (expected <= 0
                                                    || written < expected)
                                            && SegmentedDownloader.isSlow(
                                                    job, attemptStartMs,
                                                    written
                                                            - beforeAttempt)) {
                                        slowReconnects++;
                                        cleanEof = false;
                                        break;
                                    }
                                }
                            }
                        } catch (DownloadCancelledException ce) {
                            cleanEof = false;
                            throw ce;
                        } catch (Exception attemptFail) {
                            cleanEof = false;
                            if (YtDlpService.cancelledTokens.contains(job.token)) {
                                throw new DownloadCancelledException();
                            }
                            if (s.network.recover(job, attemptFail,
                                    network)) {
                                // Pausa ou queda da rede: o
                                // ciclo espera e retoma com Range.
                                continue;
                            }
                            if (written <= beforeAttempt
                                    || ++stalls > 2) {
                                throw attemptFail;
                            }
                            continue;
                        } finally {
                            // Keep-alive em bloco lido ate ao
                            // fim; disconnect so em falha/
                            // pausa/lenta (ver Segmented).
                            if (conn != null && !cleanEof) {
                                conn.disconnect();
                            }
                            s.gate.release(job);
                        }
                        if (job.paused) continue;
                        if (expected <= 0 || written >= expected) break;
                        // Fim de bloco Range com progresso: pedir
                        // o bloco seguinte ja, sem contar stall.
                        if (written > beforeAttempt) {
                            stalls = 0;
                            long elapsed = System.currentTimeMillis()
                                    - attemptStartMs;
                            if (elapsed > 0 && (written - beforeAttempt)
                                    * 1000L / elapsed
                                    >= 256L * 1024) {
                                slowReconnects = 0;
                            }
                            continue;
                        }
                        if (++stalls > 2) {
                            throw new java.io.IOException(
                                    "download nativo sem progresso");
                        }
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
        if (YtDlpService.cancelledTokens.contains(job.token)) {
            throw new DownloadCancelledException();
        }
        if (failure[0] != null) {
            stashNativePartials(job,
                    job.nativeSafeTitle == null ? "video"
                            : job.nativeSafeTitle, fmts, outs);
            throw failure[0];
        }
        for (File out : outs) {
            if (!out.isFile() || out.length() <= 50_000) {
                stashNativePartials(job,
                        job.nativeSafeTitle == null ? "video"
                                : job.nativeSafeTitle, fmts, outs);
                throw new java.io.IOException("ficheiro nativo pequeno");
            }
        }
    }

    // Merge video+audio sem recodificar (MediaMuxer). Se os codecs
    // nao forem compativeis com MP4, lanca e cai para o yt-dlp.
    public void muxMp4(DownloadJob job, File video, File audio, File out)
            throws Exception {
        android.media.MediaExtractor vEx =
                new android.media.MediaExtractor();
        android.media.MediaExtractor aEx =
                new android.media.MediaExtractor();
        android.media.MediaMuxer muxer = null;
        try {
            vEx.setDataSource(video.getAbsolutePath());
            aEx.setDataSource(audio.getAbsolutePath());
            int vTrack = -1, aTrack = -1;
            android.media.MediaFormat vFmt = null, aFmt = null;
            for (int i = 0; i < vEx.getTrackCount(); i++) {
                android.media.MediaFormat fmt = vEx.getTrackFormat(i);
                if (fmt.getString(android.media.MediaFormat.KEY_MIME)
                        .startsWith("video/")) {
                    vTrack = i; vFmt = fmt; break;
                }
            }
            for (int i = 0; i < aEx.getTrackCount(); i++) {
                android.media.MediaFormat fmt = aEx.getTrackFormat(i);
                if (fmt.getString(android.media.MediaFormat.KEY_MIME)
                        .startsWith("audio/")) {
                    aTrack = i; aFmt = fmt; break;
                }
            }
            if (vTrack < 0 || aTrack < 0) {
                throw new java.io.IOException("sem faixas para mux");
            }
            vEx.selectTrack(vTrack);
            aEx.selectTrack(aTrack);
            muxer = new android.media.MediaMuxer(out.getAbsolutePath(),
                    android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int vOut = muxer.addTrack(vFmt);
            int aOut = muxer.addTrack(aFmt);
            muxer.start();
            long durUs = Math.max(
                    vFmt.containsKey(android.media.MediaFormat.KEY_DURATION)
                            ? vFmt.getLong(android.media.MediaFormat
                                    .KEY_DURATION) : 0,
                    aFmt.containsKey(android.media.MediaFormat.KEY_DURATION)
                            ? aFmt.getLong(android.media.MediaFormat
                                    .KEY_DURATION) : 0);
            copyTrack(job, vEx, muxer, vOut, durUs);
            copyTrack(job, aEx, muxer, aOut, durUs);
            muxer.stop();
        } finally {
            if (muxer != null) {
                try { muxer.release(); } catch (Exception ignored) { }
            }
            vEx.release();
            aEx.release();
        }
    }

    public void copyTrack(DownloadJob job, android.media.MediaExtractor ex,
            android.media.MediaMuxer muxer, int outTrack, long durUs)
            throws Exception {
        java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate(1024 * 1024);
        android.media.MediaCodec.BufferInfo info =
                new android.media.MediaCodec.BufferInfo();
        int lastPct = -1;
        while (true) {
            if (YtDlpService.cancelledTokens.contains(job.token)) {
                throw new DownloadCancelledException();
            }
            int size = ex.readSampleData(buf, 0);
            if (size < 0) break;
            info.offset = 0;
            info.size = size;
            info.presentationTimeUs = ex.getSampleTime();
            info.flags = (ex.getSampleFlags()
                    & android.media.MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                    ? android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
            muxer.writeSampleData(outTrack, buf, info);
            if (durUs > 0) {
                int pct = ProgressUtils.percent(
                        info.presentationTimeUs, durUs);
                if (pct != lastPct) {
                    lastPct = pct;
                    s.notifications.notifyProgress(job, "A converter... " + pct + "%",
                            pct, false);
                }
            }
            ex.advance();
        }
    }
}
