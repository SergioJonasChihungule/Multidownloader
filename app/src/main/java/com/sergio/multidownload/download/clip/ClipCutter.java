package com.sergio.multidownload.download.clip;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.engine.DownloadCancelledException;

import com.sergio.multidownload.download.engine.YtDlpService;
import com.sergio.multidownload.utils.ProgressUtils;

import com.sergio.multidownload.models.DownloadJob;
import java.io.File;

/** Corte local do trecho ja descarregado (fatia DASH).
 *
 *  As fatias descarregadas em paralelo (cabeca ftyp/moov/
 *  sidx + segmentos do intervalo) sao MP4 fragmentado
 *  reproduzivel com os tempos absolutos do video inteiro.
 *  Aqui copiam-se so as amostras do trecho para o ficheiro
 *  final com MediaMuxer, sem recodificar: video comeca no
 *  segmento/keyframe anterior ao inicio escolhido (como o
 *  corte por copia do ffmpeg) e termina no fim escolhido;
 *  audio acompanha com o mesmo deslocamento para nao
 *  dessincronizar. MP3: corta-se o M4A e converte-se com o
 *  ffmpeg embutido sobre o ficheiro local (rapido; a rede
 *  ja nao entra). Qualquer falha lanca e o chamador cai
 *  para o yt-dlp --download-sections intacto. */
public final class ClipCutter {
    private final YtDlpService s;

    public ClipCutter(YtDlpService s) {
        this.s = s;
    }

    /** tracks: ficheiros reproduziveis (audio, video+audio,
     *  ou o mesmo progressivo duas vezes: video e audio);
     *  trackSegStartUs: inicio do segmento descarregado de
     *  cada faixa (deslocamento comum a partir do video). */
    public void cutMux(DownloadJob job, File[] tracks, File out,
            long[] trackSegStartUs) throws Exception {
        long clipStartUs = job.clipStartMs * 1000L;
        long clipEndUs = job.clipEndMs * 1000L;
        long shiftUs = job.audioOnly ? clipStartUs
                : Math.min(trackSegStartUs[0], clipStartUs);
        android.media.MediaExtractor[] extractors =
                new android.media.MediaExtractor[tracks.length];
        android.media.MediaMuxer muxer = null;
        try {
            int[] trackIdx = new int[tracks.length];
            int[] outIdx = new int[tracks.length];
            muxer = new android.media.MediaMuxer(
                    out.getAbsolutePath(),
                    android.media.MediaMuxer.OutputFormat
                            .MUXER_OUTPUT_MPEG_4);
            for (int i = 0; i < tracks.length; i++) {
                extractors[i] = new android.media.MediaExtractor();
                extractors[i].setDataSource(
                        tracks[i].getAbsolutePath());
                boolean wantVideo = tracks.length == 2 && i == 0;
                trackIdx[i] = -1;
                for (int t = 0; t < extractors[i].getTrackCount();
                        t++) {
                    android.media.MediaFormat fmt =
                            extractors[i].getTrackFormat(t);
                    String mime = fmt.getString(
                            android.media.MediaFormat.KEY_MIME);
                    if (mime == null) continue;
                    if (wantVideo ? mime.startsWith("video/")
                            : mime.startsWith("audio/")) {
                        // Progressivo (1 ficheiro): video e
                        // audio vem do mesmo extractor; este
                        // metodo so recebe 1 faixa nesse caso
                        // e o chamador passa video+audio do
                        // mesmo ficheiro duas vezes.
                        trackIdx[i] = t;
                        outIdx[i] = muxer.addTrack(fmt);
                        break;
                    }
                }
                if (trackIdx[i] < 0) {
                    throw new java.io.IOException(
                            "sem faixa para cortar o trecho");
                }
                extractors[i].selectTrack(trackIdx[i]);
            }
            muxer.start();
            long spanUs = Math.max(1, clipEndUs - shiftUs);
            for (int i = 0; i < tracks.length; i++) {
                copyRange(job, extractors[i], muxer, outIdx[i],
                        shiftUs, trackSegStartUs[i], spanUs);
            }
            muxer.stop();
        } finally {
            if (muxer != null) {
                try { muxer.release(); } catch (Exception ignored) { }
            }
            for (android.media.MediaExtractor ex : extractors) {
                if (ex != null) ex.release();
            }
        }
        if (!out.isFile() || out.length() <= 10_000) {
            throw new java.io.IOException(
                    "corte do trecho sem ficheiro");
        }
    }

    private void copyRange(DownloadJob job,
            android.media.MediaExtractor ex,
            android.media.MediaMuxer muxer, int outTrack,
            long shiftUs, long trackSegStartUs, long spanUs)
            throws Exception {
        java.nio.ByteBuffer buf =
                java.nio.ByteBuffer.allocate(4 * 1024 * 1024);
        android.media.MediaCodec.BufferInfo info =
                new android.media.MediaCodec.BufferInfo();
        long lastPts = -1;
        int lastPct = -1;
        // Tempos absolutos (tfdt do fragmento) ou relativos
        // ao segmento (edit list): detectar na primeira
        // amostra para o corte nao sair vazio/deslocado.
        long trackShiftUs = shiftUs;
        boolean shiftKnown = false;
        while (true) {
            if (YtDlpService.cancelledTokens.contains(job.token)) {
                throw new DownloadCancelledException();
            }
            long pts = ex.getSampleTime();
            if (pts < 0) break;
            if (!shiftKnown) {
                shiftKnown = true;
                if (pts < shiftUs - 2_000_000L) {
                    trackShiftUs = pts
                            - (trackSegStartUs - shiftUs);
                }
            }
            long outPts0 = pts - trackShiftUs;
            if (outPts0 >= spanUs) break;
            int size = ex.readSampleData(buf, 0);
            if (size < 0) break;
            if (outPts0 >= 0) {
                long outPts = outPts0;
                // Muxer exige tempos crescentes por faixa;
                // amostras B fora de ordem ja vinham assim
                // da fonte e o mux do nativo aceita-as, mas
                // nunca deixar recuar abaixo do anterior
                // por causa do corte.
                if (outPts <= lastPts && lastPts >= 0
                        && (ex.getSampleFlags()
                                & android.media.MediaExtractor
                                        .SAMPLE_FLAG_SYNC) == 0) {
                    // Manter a ordem de apresentacao original:
                    // so avancar o relogio se empatar/recuar
                    // alem de um frame.
                    if (lastPts - outPts > 100_000) {
                        outPts = lastPts + 1;
                    }
                }
                info.offset = 0;
                info.size = size;
                info.presentationTimeUs = Math.max(0, outPts);
                info.flags = (ex.getSampleFlags()
                        & android.media.MediaExtractor
                                .SAMPLE_FLAG_SYNC) != 0
                        ? android.media.MediaCodec
                                .BUFFER_FLAG_KEY_FRAME : 0;
                muxer.writeSampleData(outTrack, buf, info);
                lastPts = Math.max(lastPts, info.presentationTimeUs);
                int pct = ProgressUtils.percent(
                        info.presentationTimeUs, spanUs);
                if (pct != lastPct) {
                    lastPct = pct;
                    s.notifications.notifyProgress(job,
                            "A converter... " + pct + "%",
                            pct, false);
                }
            }
            ex.advance();
        }
    }

    /** M4A cortado -> MP3 192 kbps com o ffmpeg embutido
     *  (libffmpeg.so na pasta nativa + libs extraidas, o
     *  mesmo ambiente que a biblioteca yt-dlp monta). */
    public void convertToMp3(DownloadJob job, File in, File out)
            throws Exception {
        File ffmpeg = new File(s.getApplicationInfo()
                .nativeLibraryDir, "libffmpeg.so");
        if (!ffmpeg.isFile()) {
            throw new java.io.IOException("ffmpeg nao encontrado");
        }
        File packages = new File(new File(
                s.getNoBackupFilesDir(), "youtubedl-android"),
                "packages");
        String ld = new File(packages, "python/usr/lib")
                .getAbsolutePath() + ":"
                + new File(packages, "ffmpeg/usr/lib")
                        .getAbsolutePath() + ":"
                + new File(packages, "aria2c/usr/lib")
                        .getAbsolutePath();
        ProcessBuilder pb = new ProcessBuilder(
                ffmpeg.getAbsolutePath(), "-y", "-v", "error",
                "-i", in.getAbsolutePath(),
                "-vn", "-codec:a", "libmp3lame",
                "-b:a", "192k", "-compression_level", "7",
                out.getAbsolutePath());
        pb.environment().put("LD_LIBRARY_PATH", ld);
        pb.redirectErrorStream(true);
        Process proc = pb.start();
        StringBuilder log = new StringBuilder();
        Thread reader = new Thread(() -> {
            try (java.io.BufferedReader br =
                         new java.io.BufferedReader(
                                 new java.io.InputStreamReader(
                                         proc.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    synchronized (log) {
                        if (log.length() < 4000) {
                            log.append(line).append('\n');
                        }
                    }
                }
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
        });
        reader.setDaemon(true);
        reader.start();
        long deadline = System.currentTimeMillis() + 120_000;
        while (true) {
            if (YtDlpService.cancelledTokens.contains(job.token)) {
                proc.destroy();
                throw new DownloadCancelledException();
            }
            try {
                int code = proc.exitValue();
                reader.join(1000);
                if (code != 0 || !out.isFile()
                        || out.length() <= 10_000) {
                    throw new java.io.IOException(
                            "ffmpeg mp3 falhou (" + code + ") "
                                    + log.toString().trim());
                }
                return;
            } catch (IllegalThreadStateException running) {
                if (System.currentTimeMillis() > deadline) {
                    proc.destroy();
                    throw new java.io.IOException(
                            "ffmpeg mp3 demorou demais");
                }
                Thread.sleep(100);
            }
        }
    }
}
