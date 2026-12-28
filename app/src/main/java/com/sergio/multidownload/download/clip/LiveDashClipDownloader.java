package com.sergio.multidownload.download.clip;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.engine.DownloadCancelledException;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.download.engine.YtDlpService;
import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.utils.LiveInfo;
import com.sergio.multidownload.utils.ProgressUtils;
import com.sergio.multidownload.utils.UrlUtils;
import com.sergio.multidownload.utils.Watchdog;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Trecho de live YouTube pela via DASH adaptativa (sq=).
 *
 *  Pesquisa profunda (2026-12-27) da velocidade presa nos
 *  segmentos HLS (0,06-1,04 MB/s contra 6,57-23,76 do
 *  trecho normal na mesma rede):
 *  - Nao ha prova de HLS DVR intrinsecamente ritmado ao
 *    bitrate; ha contra-evidencia de trechos passados a
 *    20-30x tempo real. O que esta provado: limite por
 *    ligacao/pedido no googlevideo, cliente sequencial
 *    (ffmpeg/yt-dlp delega HLS live para ffmpeg) e
 *    throttle "soft" de ~50-70 KB/s quando o desafio n
 *    nao e resolvido -- assinatura exacta dos 0,06 MB/s.
 *  - PO token nao explica: HLS nao exige PO token para
 *    GVS; web_safari exige nos outros formatos. Cookies
 *    autenticados fazem desaparecer manifestos DASH/HLS
 *    (yt-dlp #15274, PR #16771) -- e a extraccao de
 *    reserva era web_safari COM cookies, a pior combinacao.
 *  - A via com mais prova de catch-up rapido e a que o
 *    yt-dlp --live-from-start e o ytarchive usam: formatos
 *    DASH adaptativos (video e audio separados, fMP4),
 *    fragmentos enderecados por sq=N a partir do URL base
 *    assinado, cabeca da live em X-Head-Seqnum /
 *    X-Head-Time-Millis, fragmentos auto-inicializaveis
 *    (ftyp/moov/moof/mdat) concatenados e remuxados sem
 *    recodificar.
 *  Aqui: escolhem-se as faixas adaptativas MP4 (avc1 ate
 *  maxHeight + mp4a) da info ja extraida (visionos
 *  anonimo) ou de extraccao fresca anonima, calcula-se o
 *  intervalo de sq do trecho, descarregam-se os fragmentos
 *  em paralelo (6 video + 2 audio, como o trecho normal)
 *  sem cookies da sessao, concatena-se e remuxa-se
 *  localmente. Qualquer falha devolve false/lanca e o
 *  LiveClipDownloader cai para o HLS intacto. */
final class LiveDashClipDownloader {
    private final YtDlpService s;

    LiveDashClipDownloader(YtDlpService s) {
        this.s = s;
    }

    /** Faixas adaptativas ja na info do dialogo: o sq=
     *  arranca sem extraccao nenhuma (so o HEAD). Sem
     *  elas, quem chama tenta primeiro manifesto/HLS da
     *  info em vez de extrair duas vezes a prender o
     *  «A preparar». */
    boolean hasAdaptiveInInfo(DownloadJob job,
                              org.json.JSONObject info) {
        return job.isClip() && LiveInfo.isLive(info)
                && UrlUtils.isYouTubeUrl(job.url)
                && chooseAdaptive(job, info) != null;
    }

    boolean tryDownload(DownloadJob job,
                        org.json.JSONObject info,
                        Runnable onFirstByte,
                        boolean allowFreshExtraction)
            throws Exception {
        if (!job.isClip() || !LiveInfo.isLive(info)
                || !UrlUtils.isYouTubeUrl(job.url)) {
            return false;
        }
        org.json.JSONObject[] pair = chooseAdaptive(job, info);
        org.json.JSONObject usedInfo = info;
        if (pair == null && allowFreshExtraction) {
            // Extraccao fresca ANONIMA: cookies autenticados
            // fazem desaparecer os manifestos/formatos live
            // (yt-dlp #15274); visionos nao precisa de PO
            // token nem resolve desafio n.
            org.json.JSONObject fresh =
                    extract(job, "visionos", false, false);
            if (fresh != null && LiveInfo.isLive(fresh)) {
                pair = chooseAdaptive(job, fresh);
                if (pair != null) usedInfo = fresh;
            }
        }
        if (pair == null && allowFreshExtraction) {
            // --live-from-start expoe os formatos DASH de
            // fragmentos (http_dash_segments_generator).
            org.json.JSONObject fresh =
                    extract(job, null, false, true);
            if (fresh != null && LiveInfo.isLive(fresh)) {
                pair = chooseAdaptive(job, fresh);
                if (pair != null) usedInfo = fresh;
            }
        }
        if (pair == null) {
            android.util.Log.i("MultiDownloader",
                    "trecho live DASH: sem faixas adaptativas");
            return false;
        }
        return download(job, usedInfo, pair, onFirstByte);
    }

    /** Video MP4 avc1 ate maxHeight + audio mp4a; audio so,
     *  so a faixa de audio. Null se faltar alguma. */
    private org.json.JSONObject[] chooseAdaptive(
            DownloadJob job, org.json.JSONObject info) {
        org.json.JSONArray formats = info.optJSONArray("formats");
        if (formats == null) return null;
        org.json.JSONObject bestVideo = null;
        org.json.JSONObject bestAudio = null;
        int bestHeight = -1;
        double bestVideoTbr = -1;
        double bestAudioAbr = -1;
        for (int i = 0; i < formats.length(); i++) {
            org.json.JSONObject f = formats.optJSONObject(i);
            if (f == null) continue;
            String url = f.optString("url", "");
            if (!url.startsWith("http")
                    || !url.contains("googlevideo")) {
                continue;
            }
            String protocol = f.optString("protocol", "")
                    .toLowerCase(java.util.Locale.ROOT);
            if (protocol.contains("m3u8")) continue;
            String vcodec = f.optString("vcodec", "none");
            String acodec = f.optString("acodec", "none");
            boolean hasVideo = !"none".equals(vcodec);
            boolean hasAudio = !"none".equals(acodec);
            if (hasVideo && !hasAudio && !job.audioOnly) {
                // So MP4/avc1: fragmentos fMP4 concatenaveis
                // e remux por copia; VP9/AV1 WebM ficam fora.
                if (!vcodec.startsWith("avc1")) continue;
                int height = f.optInt("height", 0);
                if (height <= 0 || height > job.maxHeight) {
                    continue;
                }
                double tbr = f.optDouble("tbr", 0);
                if (height > bestHeight
                        || (height == bestHeight
                        && tbr > bestVideoTbr)) {
                    bestVideo = f;
                    bestHeight = height;
                    bestVideoTbr = tbr;
                }
            } else if (hasAudio && !hasVideo) {
                if (!acodec.startsWith("mp4a")) continue;
                double abr = f.optDouble("abr",
                        f.optDouble("tbr", 0));
                if (abr > bestAudioAbr) {
                    bestAudio = f;
                    bestAudioAbr = abr;
                }
            }
        }
        if (bestAudio == null) return null;
        if (job.audioOnly) {
            return new org.json.JSONObject[]{null, bestAudio};
        }
        if (bestVideo == null) return null;
        return new org.json.JSONObject[]{bestVideo, bestAudio};
    }

    private org.json.JSONObject extract(DownloadJob job,
            String playerClient, boolean useCookies,
            boolean liveFromStart) {
        try {
            YoutubeDLRequest request =
                    new YoutubeDLRequest(job.url);
            request.addOption("--dump-single-json");
            request.addOption("--no-playlist");
            request.addOption("--no-warnings");
            request.addOption("--no-check-formats");
            request.addOption("--socket-timeout", "5");
            request.addOption("--retries", "0");
            request.addOption("--extractor-retries", "0");
            if (liveFromStart) {
                request.addOption("--live-from-start");
            }
            if (playerClient != null) {
                request.addOption("--extractor-args",
                        "youtube:player_client=" + playerClient);
            }
            if (useCookies && job.cookieFile != null
                    && job.cookieFile.isFile()) {
                request.addOption("--cookies",
                        job.cookieFile.getAbsolutePath());
            }
            String pid = "vd-live-dash-" + System.nanoTime();
            Watchdog.watchdog(pid, 30000);
            String out = YoutubeDL.getInstance()
                    .execute(request, pid, null).getOut();
            return new org.json.JSONObject(out);
        } catch (Exception ignored) {
            return null;
        }
    }

    private boolean download(DownloadJob job,
            org.json.JSONObject info,
            org.json.JSONObject[] pair,
            Runnable onFirstByte) throws Exception {
        org.json.JSONObject video = pair[0];
        org.json.JSONObject audio = pair[1];
        org.json.JSONObject probeFormat =
                video != null ? video : audio;
        Map<String, String> headers = headersOf(probeFormat);
        long[] head = probeHead(probeFormat, headers);
        if (head == null) {
            android.util.Log.i("MultiDownloader",
                    "trecho live DASH: sem X-Head-Seqnum");
            return false;
        }
        long headSeq = head[0];
        double headTimeSec = head[1] / 1000.0;
        double fragDur = fragmentDuration(probeFormat,
                headSeq, headTimeSec);
        if (fragDur <= 0 || headSeq <= 0) return false;
        double clipStartSec = job.clipStartMs / 1000.0;
        double clipEndSec = job.clipEndMs / 1000.0;
        long sqStart = (long) Math.floor(clipStartSec / fragDur);
        long sqEnd = (long) Math.ceil(clipEndSec / fragDur) - 1;
        if (sqStart < 0) sqStart = 0;
        // Margem antes da cabeca: o fragmento da cabeca pode
        // ainda estar a ser escrito.
        if (sqEnd > headSeq - 1) sqEnd = headSeq - 1;
        if (sqEnd < sqStart) return false;
        android.util.Log.i("MultiDownloader",
                "trecho live DASH sq: sq " + sqStart + "-"
                        + sqEnd + " de " + headSeq
                        + ", fragmento " + fragDur + "s");

        String title = info.optString("title", "");
        if (title.isEmpty()) {
            title = job.knownTitle == null ? "video"
                    : job.knownTitle;
        }
        String safe = StoragePaths.safeFileName(title);
        if (safe.length() > 80) {
            safe = StoragePaths.safeFileName(
                    safe.substring(0, 80));
        }
        if (safe.isEmpty()) safe = "video";
        job.nativeSafeTitle = safe;

        // Total esperado pelas taxas declaradas, refinado
        // pela media real dos fragmentos feitos
        // (LiveProgress): e a percentagem por fragmentos
        // do codigo dele, mostrada no nosso jeito --
        // «A descarregar... X%» + carregados/final +
        // velocidade/ETA pela formula central. Tambem
        // alimenta o detector de ritmo abaixo.
        double clipSec = (sqEnd - sqStart + 1) * fragDur;
        long videoSeed = video != null
                ? (long) (video.optDouble("tbr", 0)
                        * 1000.0 / 8.0 * clipSec)
                : 0;
        long audioSeed = audio != null
                ? (long) (audio.optDouble("abr",
                        audio.optDouble("tbr", 0))
                        * 1000.0 / 8.0 * clipSec)
                : 0;
        long estimated = videoSeed + audioSeed;
        LiveProgress progress = new LiveProgress();
        int fragCount = (int) (sqEnd - sqStart + 1);
        int videoTrack = video != null
                ? progress.addTrack(fragCount, videoSeed) : -1;
        int audioTrack = audio != null
                ? progress.addTrack(fragCount, audioSeed) : -1;
        progress.publish(job);
        Reporter reporter = new Reporter(job, onFirstByte,
                estimated);
        File videoFile = null;
        File audioFile = null;
        List<File> fragFiles =
                java.util.Collections.synchronizedList(
                        new ArrayList<>());
        try {
            // Video e audio AO MESMO TEMPO (6+2 ligacoes,
            // como anunciado): em sequencia, o audio so
            // comecava depois do video inteiro e, num trecho
            // junto ao limite da janela DVR, os fragmentos
            // de audio do inicio podiam ja ter expirado
            // quando chegava a vez deles -- DASH inteiro
            // perdido e HLS a re-descarregar tudo.
            final long fromSq = sqStart;
            final long toSq = sqEnd;
            final File[] joined = new File[2];
            final Exception[] trackFailure = {null};
            List<Thread> trackThreads = new ArrayList<>();
            if (video != null) {
                Thread th = new Thread(() -> {
                    try {
                        joined[0] = downloadTrack(job, video,
                                "v", fromSq, toSq, 6,
                                reporter, fragFiles,
                                progress, videoTrack);
                    } catch (Exception e) {
                        reporter.abort();
                        synchronized (trackFailure) {
                            if (trackFailure[0] == null) {
                                trackFailure[0] = e;
                            }
                        }
                    }
                });
                trackThreads.add(th);
                th.start();
            }
            if (audio != null) {
                Thread th = new Thread(() -> {
                    try {
                        joined[1] = downloadTrack(job, audio,
                                "a", fromSq, toSq,
                                video != null ? 2 : 4,
                                reporter, fragFiles,
                                progress, audioTrack);
                    } catch (Exception e) {
                        reporter.abort();
                        synchronized (trackFailure) {
                            if (trackFailure[0] == null) {
                                trackFailure[0] = e;
                            }
                        }
                    }
                });
                trackThreads.add(th);
                th.start();
            }
            for (Thread th : trackThreads) th.join();
            videoFile = joined[0];
            audioFile = joined[1];
            if (trackFailure[0] != null) {
                throw trackFailure[0];
            }
        } catch (Exception e) {
            for (File f : fragFiles) f.delete();
            if (videoFile != null) videoFile.delete();
            if (audioFile != null) audioFile.delete();
            throw e;
        }
        for (File f : fragFiles) f.delete();
        job.downloading = false;
        s.notifications.notifyProgress(job, "A converter... 0%",
                0, true);
        s.queue.releasePreparing(job);
        File out = new File(job.dir, safe
                + (job.audioOnly && job.mp3 ? ".mp3"
                : job.audioOnly ? ".m4a" : ".mp4"));
        try {
            remux(job, videoFile, audioFile, out);
        } catch (Exception e) {
            // Parcial do remux nao fica na pasta: a reserva
            // HLS escreve o mesmo nome e um parcial antigo
            // nao pode ser confundido com resultado.
            out.delete();
            throw e;
        } finally {
            if (videoFile != null) videoFile.delete();
            if (audioFile != null) audioFile.delete();
        }
        android.util.Log.i("MultiDownloader",
                "trecho live DASH sq: " + (sqEnd - sqStart + 1)
                        + " fragmentos, " + out.length()
                        + " bytes");
        return out.isFile() && out.length() > 10_000;
    }

    /** Duracao do fragmento: a do formato se vier, senao
     *  tempo da cabeca / seqnum, ajustada aos valores que
     *  o YouTube usa (1/2/5/10 s). */
    private double fragmentDuration(org.json.JSONObject format,
            long headSeq, double headTimeSec) {
        double declared = format.optDouble(
                "fragment_duration", 0);
        if (declared > 0) return declared;
        if (headSeq <= 0 || headTimeSec <= 0) return 0;
        double estimate = headTimeSec / headSeq;
        double[] known = {1, 2, 5, 10};
        for (double k : known) {
            double ratio = estimate / k;
            if (ratio >= 0.85 && ratio <= 1.18) return k;
        }
        return estimate;
    }

    /** HEAD ao URL base (sem sq): a cabeca da live vem em
     *  X-Head-Seqnum e X-Head-Time-Millis/Sec. */
    private long[] probeHead(org.json.JSONObject format,
            Map<String, String> headers) {
        String base = format.optString("url", "");
        // HEAD primeiro; se o googlevideo nao der os
        // X-Head-* num HEAD (ha relatos de HEAD recusado/
        // sem cabecalhos), GET de 1 byte por Range diz o
        // mesmo sem descarregar o fragmento.
        String[][] probes = {
                {"HEAD", base},
                {"HEAD", withSq(base, 0)},
                {"GET", withSq(base, 0)},
        };
        for (String[] probe : probes) {
            String url = probe[1];
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection)
                        new URL(url).openConnection();
                conn.setRequestMethod(probe[0]);
                if ("GET".equals(probe[0])) {
                    conn.setRequestProperty("Range",
                            "bytes=0-0");
                }
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                for (Map.Entry<String, String> e
                        : headers.entrySet()) {
                    conn.setRequestProperty(e.getKey(),
                            e.getValue());
                }
                conn.getResponseCode();
                String seq = conn.getHeaderField(
                        "X-Head-Seqnum");
                if (seq == null) continue;
                long headSeq = Long.parseLong(seq.trim());
                long headMs = -1;
                String millis = conn.getHeaderField(
                        "X-Head-Time-Millis");
                String secs = conn.getHeaderField(
                        "X-Head-Time-Sec");
                if (millis != null) {
                    headMs = Long.parseLong(millis.trim());
                } else if (secs != null) {
                    headMs = Math.round(
                            Double.parseDouble(secs.trim())
                                    * 1000.0);
                }
                if (headSeq > 0 && headMs > 0) {
                    return new long[]{headSeq, headMs};
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return null;
    }

    private static String withSq(String base, long sq) {
        // URL base ja com sq= (formato de fragmentos): dois
        // sq= no mesmo pedido e o servidor pode usar o
        // primeiro -- todos os fragmentos iguais. Tirar o
        // existente antes de por o nosso.
        String clean = base.replaceAll(
                "([?&])sq=[^&]*&?", "$1")
                .replaceAll("[?&]$", "");
        return clean + (clean.contains("?") ? "&" : "?")
                + "sq=" + sq;
    }

    private Map<String, String> headersOf(
            org.json.JSONObject format) {
        Map<String, String> headers = new HashMap<>();
        org.json.JSONObject raw =
                format.optJSONObject("http_headers");
        if (raw != null) {
            java.util.Iterator<String> keys = raw.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                // Sem cookies da sessao: a extraccao e
                // anonima e o URL ja vem assinado; cookies
                // autenticados sao o que faz desaparecer
                // formatos live e pode ritmar a sessao.
                if (key.equalsIgnoreCase("Cookie")) continue;
                String value = raw.optString(key, "");
                if (!value.isEmpty()) headers.put(key, value);
            }
        }
        if (!headers.containsKey("User-Agent")) {
            headers.put("User-Agent",
                    "Mozilla/5.0 (Linux; Android 14)"
                            + " AppleWebKit/537.36 (KHTML, like"
                            + " Gecko) Chrome/124.0 Mobile"
                            + " Safari/537.36");
        }
        return headers;
    }

    /** Fragmentos sqStart..sqEnd em paralelo, concatenados
     *  por ordem num so ficheiro (cada fragmento e
     *  auto-inicializavel: ftyp/moov/moof/mdat). */
    private File downloadTrack(DownloadJob job,
            org.json.JSONObject format, String tag,
            long sqStart, long sqEnd, int workers,
            Reporter reporter, List<File> fragFiles,
            LiveProgress progress, int progressTrack)
            throws Exception {
        int count = (int) (sqEnd - sqStart + 1);
        File[] frags = new File[count];
        for (int i = 0; i < count; i++) {
            frags[i] = new File(job.dir, "live-dash-" + tag
                    + "-" + (sqStart + i) + ".m4s");
            fragFiles.add(frags[i]);
            if (frags[i].exists()) frags[i].delete();
        }
        Map<String, String> headers = headersOf(format);
        String base = format.optString("url", "");
        AtomicInteger next = new AtomicInteger(0);
        Exception[] failure = {null};
        List<Thread> threads = new ArrayList<>();
        int pool = Math.min(workers, count);
        for (int w = 0; w < pool; w++) {
            Thread th = new Thread(() -> {
                while (true) {
                    synchronized (failure) {
                        if (failure[0] != null) return;
                    }
                    if (YtDlpService.cancelledTokens
                            .contains(job.token)) {
                        return;
                    }
                    int idx = next.getAndIncrement();
                    if (idx >= count) return;
                    try {
                        downloadFragment(job,
                                withSq(base, sqStart + idx),
                                frags[idx], headers, reporter);
                        progress.unitDone(progressTrack,
                                frags[idx].length());
                        progress.publish(job);
                    } catch (Exception e) {
                        synchronized (failure) {
                            if (failure[0] == null) {
                                failure[0] = e;
                            }
                        }
                        return;
                    }
                }
            });
            threads.add(th);
            th.start();
            try { Thread.sleep(15); }
            catch (Exception ignored) { }
        }
        for (Thread th : threads) th.join();
        if (YtDlpService.cancelledTokens.contains(job.token)) {
            throw new DownloadCancelledException();
        }
        if (failure[0] != null) throw failure[0];
        File joined = new File(job.dir,
                "live-dash-" + tag + ".mp4");
        try (OutputStream os = new FileOutputStream(joined)) {
            byte[] buf = new byte[256 * 1024];
            long prevSeq = -1;
            for (int i = 0; i < frags.length; i++) {
                File frag = frags[i];
                if (!frag.isFile() || frag.length() <= 0) {
                    throw new java.io.IOException(
                            "fragmento live DASH em falta");
                }
                // Fragmento sem moof (so init/erro) ou com
                // sequencia mfhd repetida/saltada nao se
                // concatena como se estivesse certo: era
                // entregar trecho errado/corrompido como
                // sucesso, sem cair para o HLS. Sequencia
                // ilegivel nao reprova (so a provada errada).
                long seq = fragmentSequence(frag);
                if (seq == -2) {
                    throw new java.io.IOException(
                            "fragmento live DASH sem moof");
                }
                if (seq >= 0 && prevSeq >= 0
                        && seq != prevSeq + 1) {
                    throw new java.io.IOException(
                            "fragmento live DASH fora de "
                                    + "sequencia " + prevSeq
                                    + "->" + seq);
                }
                if (seq >= 0) prevSeq = seq;
                // Cada fragmento repete ftyp/moov/emsg antes
                // do moof; concatenado verbatim o ffmpeg
                // rele um init a meio em cada fragmento
                // ("partial file"). Manter o primeiro
                // inteiro e, nos seguintes, saltar as caixas
                // ate ao moof (parse de tamanhos, nunca
                // procura de bytes no payload).
                long skip = i == 0 ? 0 : initBytes(frag);
                try (InputStream in =
                             new java.io.FileInputStream(frag)) {
                    long skipped = 0;
                    while (skipped < skip) {
                        long n = in.skip(skip - skipped);
                        if (n <= 0) break;
                        skipped += n;
                    }
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        os.write(buf, 0, n);
                    }
                }
            }
        }
        return joined;
    }

    /** Bytes de init (caixas antes do moof) de um fragmento
     *  fMP4; 0 se nao der para parsear (verbatim). */
    private static long initBytes(File frag) {
        try (java.io.RandomAccessFile raf =
                     new java.io.RandomAccessFile(frag, "r")) {
            long off = 0;
            long len = raf.length();
            byte[] header = new byte[16];
            while (off + 8 <= len) {
                raf.seek(off);
                raf.readFully(header, 0, 8);
                long size = ((long) (header[0] & 0xff) << 24)
                        | ((header[1] & 0xff) << 16)
                        | ((header[2] & 0xff) << 8)
                        | (header[3] & 0xffL);
                String type = new String(header, 4, 4,
                        java.nio.charset.StandardCharsets
                                .ISO_8859_1);
                if ("moof".equals(type)) return off;
                if (size == 1) {
                    if (off + 16 > len) return 0;
                    raf.readFully(header, 8, 8);
                    size = 0;
                    for (int i = 8; i < 16; i++) {
                        size = (size << 8)
                                | (header[i] & 0xffL);
                    }
                } else if (size == 0) {
                    return 0;
                }
                if (size < 8 || off + size > len) return 0;
                off += size;
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        return 0;
    }

    /** Sequencia mfhd do fragmento; -1 ilegivel, -2 sem
     *  moof (parse de caixas, como initBytes). */
    private static long fragmentSequence(File frag) {
        try (java.io.RandomAccessFile raf =
                     new java.io.RandomAccessFile(frag, "r")) {
            long len = raf.length();
            long off = 0;
            byte[] header = new byte[16];
            while (off + 8 <= len) {
                raf.seek(off);
                raf.readFully(header, 0, 8);
                long size = ((long) (header[0] & 0xff) << 24)
                        | ((header[1] & 0xff) << 16)
                        | ((header[2] & 0xff) << 8)
                        | (header[3] & 0xffL);
                String type = new String(header, 4, 4,
                        java.nio.charset.StandardCharsets
                                .ISO_8859_1);
                int headerSize = 8;
                if (size == 1) {
                    if (off + 16 > len) return -1;
                    raf.readFully(header, 8, 8);
                    size = 0;
                    for (int i = 8; i < 16; i++) {
                        size = (size << 8)
                                | (header[i] & 0xffL);
                    }
                    headerSize = 16;
                } else if (size == 0) {
                    return -1;
                }
                if (size < headerSize || off + size > len) {
                    return -1;
                }
                if ("moof".equals(type)) {
                    long inner = off + headerSize;
                    long end = off + size;
                    while (inner + 8 <= end) {
                        raf.seek(inner);
                        raf.readFully(header, 0, 8);
                        long innerSize =
                                ((long) (header[0] & 0xff) << 24)
                                | ((header[1] & 0xff) << 16)
                                | ((header[2] & 0xff) << 8)
                                | (header[3] & 0xffL);
                        String innerType = new String(header,
                                4, 4, java.nio.charset
                                        .StandardCharsets
                                        .ISO_8859_1);
                        if (innerSize < 8
                                || inner + innerSize > end) {
                            return -1;
                        }
                        if ("mfhd".equals(innerType)) {
                            if (innerSize < 16) return -1;
                            raf.seek(inner + 12);
                            return raf.readInt()
                                    & 0xffffffffL;
                        }
                        inner += innerSize;
                    }
                    return -1;
                }
                off += size;
            }
            return -2;
        } catch (Exception ignored) {
            return -1;
        }
    }

    private void downloadFragment(DownloadJob job, String url,
            File out, Map<String, String> headers,
            Reporter reporter) throws Exception {
        int failures = 0;
        while (true) {
            waitWhilePaused(job);
            HttpURLConnection conn = null;
            long written = 0;
            int network = s.network.changes();
            try {
                conn = (HttpURLConnection)
                        new URL(url).openConnection();
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(20000);
                conn.setRequestProperty("Accept-Encoding",
                        "identity");
                conn.setRequestProperty("Connection",
                        "keep-alive");
                for (Map.Entry<String, String> e
                        : headers.entrySet()) {
                    conn.setRequestProperty(e.getKey(),
                            e.getValue());
                }
                int code = conn.getResponseCode();
                if (code != 200) {
                    throw new java.io.IOException(
                            "HTTP " + code + " fragmento live");
                }
                long contentLength =
                        conn.getContentLengthLong();
                try (InputStream in = conn.getInputStream();
                     OutputStream os =
                             new FileOutputStream(out)) {
                    byte[] buf = new byte[128 * 1024];
                    int n;
                    boolean first = true;
                    while ((n = in.read(buf)) > 0) {
                        if (YtDlpService.cancelledTokens
                                .contains(job.token)) {
                            throw new DownloadCancelledException();
                        }
                        if (first) {
                            first = false;
                            // Fragmento fMP4 comeca por ftyp;
                            // outra coisa (erro HTML, etc.)
                            // nao se concatena.
                            if (n < 8 || buf[4] != 'f'
                                    || buf[5] != 't'
                                    || buf[6] != 'y'
                                    || buf[7] != 'p') {
                                throw new java.io.IOException(
                                        "fragmento live sem ftyp");
                            }
                        }
                        os.write(buf, 0, n);
                        written += n;
                        reporter.onBytes(n);
                        if (reporter.aborted()) {
                            throw new java.io.IOException(
                                    "fragmento live DASH "
                                            + "ritmado, HLS");
                        }
                    }
                }
                if (written <= 0) {
                    throw new java.io.IOException(
                            "fragmento live vazio");
                }
                // EOF limpo a meio do fragmento era aceite:
                // concatenava-se um fragmento truncado e o
                // remux podia entregar trecho corrompido
                // como sucesso. Com Content-Length, so o
                // tamanho exacto vale (retry re-descarrega
                // so este fragmento).
                if (contentLength > 0
                        && written != contentLength) {
                    throw new java.io.IOException(
                            "fragmento live truncado "
                                    + written + "/"
                                    + contentLength);
                }
                return;
            } catch (DownloadCancelledException ce) {
                throw ce;
            } catch (Exception e) {
                if (YtDlpService.cancelledTokens
                        .contains(job.token)) {
                    throw new DownloadCancelledException();
                }
                if (reporter.aborted()) throw e;
                // Bytes parciais de tentativa falhada nao
                // contam no progresso da retoma.
                if (written > 0) reporter.onBytes(-written);
                if (s.network.recover(job, e, network)) continue;
                if (++failures > 4) throw e;
                try {
                    Thread.sleep(300L * failures);
                } catch (Exception ignored) { }
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
    }

    private void waitWhilePaused(DownloadJob job)
            throws Exception {
        synchronized (job.pauseLock) {
            while (job.paused
                    && !YtDlpService.cancelledTokens
                            .contains(job.token)) {
                job.pauseLock.wait(500);
            }
        }
        if (YtDlpService.cancelledTokens.contains(job.token)) {
            throw new DownloadCancelledException();
        }
    }

    private final class Reporter {
        private final DownloadJob job;
        private final Runnable onFirstByte;
        private final long estimatedBytes;
        private final AtomicLong done = new AtomicLong(0);
        private final AtomicLong notifyAt = new AtomicLong(0);
        private boolean firstByte;
        // Janela deslizante (tempo, bytes) para o detector
        // de ritmo; amostras velhas saem, por isso uma
        // pausa nao conta como lentidao ao retomar.
        private final java.util.ArrayDeque<long[]> samples =
                new java.util.ArrayDeque<>();
        private volatile boolean throttled;
        private volatile boolean failed;

        Reporter(DownloadJob job, Runnable onFirstByte,
                long estimatedBytes) {
            this.job = job;
            this.onFirstByte = onFirstByte;
            this.estimatedBytes = estimatedBytes;
        }

        /** sq= ritmado a assinatura do throttle (~0,06
         *  MB/s no total, contra 0,56-1,04 medidos no HLS):
         *  sem saida, o trecho ficava preso nesta via ate
         *  ao fim, sem nunca cair para o HLS. So desiste
         *  cedo (janela de 12 s abaixo de 150 KB/s no
         *  total das 8 ligacoes e ainda nem metade do
         *  estimado): dados gastos ate aqui sao poucos e
         *  uma rede simplesmente lenta, onde o HLS nao
         *  seria melhor, nao e punida a meio. */
        boolean throttled() {
            return throttled;
        }

        /** Uma faixa falhou: a outra para ja, em vez de
         *  descarregar a faixa inteira para deitar fora
         *  (dados gastos a duplicar na reserva HLS). */
        void abort() {
            failed = true;
        }

        boolean aborted() {
            return throttled || failed;
        }

        private void sample(long d) {
            long now = System.currentTimeMillis();
            synchronized (samples) {
                long[] last = samples.peekLast();
                if (last != null && now - last[0] < 500) {
                    return;
                }
                samples.addLast(new long[]{now, d});
                while (!samples.isEmpty()
                        && now - samples.peekFirst()[0]
                                > 15000) {
                    samples.pollFirst();
                }
                long[] first = samples.peekFirst();
                if (first == null || throttled) return;
                long spanMs = now - first[0];
                if (spanMs < 12000) return;
                long rate = (d - first[1]) * 1000L / spanMs;
                boolean early = estimatedBytes <= 0
                        ? d < 8L * 1024 * 1024
                        : d * 2 < estimatedBytes;
                if (rate < 150L * 1024 && early
                        && !job.paused) {
                    throttled = true;
                    android.util.Log.i("MultiDownloader",
                            "trecho live DASH ritmado a "
                                    + rate + " B/s, cai "
                                    + "para HLS");
                }
            }
        }

        void onBytes(long delta) {
            long d = done.addAndGet(delta);
            synchronized (this) {
                if (!firstByte && d > 0) {
                    firstByte = true;
                    job.downloading = true;
                    if (onFirstByte != null) onFirstByte.run();
                }
            }
            // Parcial mostrado = bytes reais actuais
            // (retry de fragmento subtrai os parciais);
            // maximo monotonico mostrava percentagem que
            // nao batia com parcial/total.
            job.downloadedBytes = Math.max(0, d);
            if (delta > 0) sample(Math.max(0, d));
            long now = System.currentTimeMillis();
            long last = notifyAt.get();
            if (!job.paused && now - last >= 500
                    && notifyAt.compareAndSet(last, now)) {
                double speed = ProgressUtils.speedFromBytes(
                        job, Math.max(0, d));
                s.notifications.notifyProgress(job,
                        "A descarregar..."
                                + ProgressUtils
                                        .progressBytesText(job)
                                + ProgressUtils.speedEtaText(
                                        job, speed),
                        0, true);
            }
        }
    }

    /** Video+audio concatenados -> MP4 por copia (ou MP3/
     *  M4A do audio), ffmpeg embutido sobre ficheiros
     *  locais, como o remux HLS. */
    private void remux(DownloadJob job, File videoFile,
            File audioFile, File out) throws Exception {
        // Init em fundo desde o arranque directo:
        // aqui, com os segmentos ja ca, espera-se por
        // ele (pacotes extraidos) em vez de antes do
        // primeiro byte.
        com.sergio.multidownload.services.YtDlpRuntime
                .ensureInit(s);
        File ffmpeg = new File(s.getApplicationInfo()
                .nativeLibraryDir, "libffmpeg.so");
        if (!ffmpeg.isFile()) {
            throw new java.io.IOException(
                    "ffmpeg nao encontrado");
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
        List<String> cmd = new ArrayList<>();
        cmd.add(ffmpeg.getAbsolutePath());
        cmd.add("-y");
        cmd.add("-v");
        cmd.add("error");
        if (videoFile != null) {
            cmd.add("-i");
            cmd.add(videoFile.getAbsolutePath());
        }
        if (audioFile != null) {
            cmd.add("-i");
            cmd.add(audioFile.getAbsolutePath());
        }
        if (job.audioOnly && job.mp3) {
            cmd.add("-vn");
            cmd.add("-codec:a");
            cmd.add("libmp3lame");
            cmd.add("-b:a");
            cmd.add("192k");
            cmd.add("-compression_level");
            cmd.add("7");
        } else if (job.audioOnly) {
            cmd.add("-vn");
            cmd.add("-c:a");
            cmd.add("copy");
        } else {
            cmd.add("-map");
            cmd.add("0:v");
            cmd.add("-map");
            cmd.add("1:a");
            cmd.add("-c");
            cmd.add("copy");
        }
        cmd.add("-avoid_negative_ts");
        cmd.add("make_zero");
        if (!(job.audioOnly && job.mp3)) {
            cmd.add("-movflags");
            cmd.add("+faststart");
        }
        cmd.add(out.getAbsolutePath());
        ProcessBuilder pb = new ProcessBuilder(cmd);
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
        long deadline = System.currentTimeMillis() + 180_000;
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
                            "ffmpeg live DASH falhou (" + code
                                    + ") " + log.toString()
                                    .trim());
                }
                return;
            } catch (IllegalThreadStateException running) {
                if (System.currentTimeMillis() > deadline) {
                    proc.destroy();
                    throw new java.io.IOException(
                            "ffmpeg live DASH demorou demais");
                }
                Thread.sleep(100);
            }
        }
    }
}
