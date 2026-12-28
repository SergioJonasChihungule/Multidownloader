package com.sergio.multidownload.download.direct;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.engine.DownloadCancelledException;

import com.sergio.multidownload.download.engine.YtDlpService;

import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.utils.UrlUtils;
import java.io.File;

/** Download nativo de uma faixa em segmentos Range paralelos.
 *
 *  O googlevideo (e CDNs parecidos) estrangula muitas vezes
 *  UMA ligacao longa: o download nasce a 0,1-0,4 MB/s e nunca
 *  melhora, mesmo com rede forte, porque fica preso a essa
 *  ligacao/bloco de 10 MB durante minutos. Varias ligacoes
 *  Range em paralelo sobre a mesma faixa somam velocidades
 *  (cada uma com o seu limite) e uma ligacao que nasce lenta
 *  e fechada e refeita (Range a partir dos bytes ja no
 *  segmento), em vez de arrastar o download inteiro.
 *
 *  Cada segmento vive no seu ficheiro .seg<tamanho>.<i>.part
 *  na pasta do job: pausa/reinicio retomam segmento a
 *  segmento com Range, e os bytes contam nos parciais.
 *  No fim os segmentos sao juntos no ficheiro da faixa; se
 *  falhar a meio, junta-se o prefixo contiguo em `out` para
 *  o fallback yt-dlp retomar com --continue sem perder o
 *  que ja veio. Sem tamanho exacto conhecido, ou com um
 *  parcial sequencial antigo sem segmentos, devolve false
 *  e o chamador usa o caminho sequencial intacto. */
public final class SegmentedDownloader {
    private final YtDlpService s;

    public SegmentedDownloader(YtDlpService s) {
        this.s = s;
    }

    /** Bytes novos escritos (existentes no arranque incluidos). */
    public interface Reporter {
        void onBytes(long delta);
    }

    private static final long MIN_SEGMENTED = 4L * 1024 * 1024;
    private static final long SUBCHUNK = 2L * 1024 * 1024;
    private static final int MAX_SEGMENTS = 8;
    // Ligacao lenta: passado este tempo abaixo desta media,
    // fecha e refaz o Range (outra ligacao pode vir rapida).
    // Limitado por segmento/faixa para nao andar a reconectar
    // quando a rede esta mesmo fraca ou ha muitos downloads
    // a dividir a largura de banda: retomar e por Range, nao
    // se perde nenhum byte ja descarregado.
    private static final long SLOW_AFTER_MS = 5000;
    private static final long SLOW_BELOW_BPS = 128L * 1024;
    private static final int MAX_SLOW_RECONNECTS = 12;

    public static boolean isSlow(long attemptStartMs, long attemptBytes) {
        long elapsed = System.currentTimeMillis() - attemptStartMs;
        return elapsed >= SLOW_AFTER_MS
                && attemptBytes * 1000L / elapsed < SLOW_BELOW_BPS;
    }

    /** Com varios downloads em simultaneo a largura divide-se
     *  e TODAS as ligacoes ficam abaixo dos 128 KB/s: fechar
     *  e refazer todas de 5 em 5 s era churn (TLS novo,
     *  janela TCP a zero) a comer a largura que faltava
     *  (0,33+0,90+0,12 MB/s em simultaneo). Dividido, so se
     *  refaz ligacao praticamente parada (<32 KB/s aos 8 s,
     *  como na live); sozinho mantem-se o limiar provado. */
    public static boolean isSlow(DownloadJob job,
            long attemptStartMs, long attemptBytes) {
        long elapsed = System.currentTimeMillis() - attemptStartMs;
        if (com.sergio.multidownload.download.engine
                .ConnectionGate.downloadingJobs() > 1) {
            return elapsed >= 8000
                    && attemptBytes * 1000L / elapsed
                            < 32L * 1024;
        }
        return isSlow(attemptStartMs, attemptBytes);
    }

    public static int maxSlowReconnects() {
        return MAX_SLOW_RECONNECTS;
    }

    /** Ligacao Range a um formato, com os cabecalhos dele e
     *  os cookies da sessao no YouTube (sem eles o
     *  googlevideo pode dar 403 mesmo com URLs novos). */
    public static java.net.HttpURLConnection open(DownloadJob job,
            org.json.JSONObject f, long start, long endInclusive)
            throws Exception {
        java.net.HttpURLConnection conn =
                (java.net.HttpURLConnection) new java.net.URL(
                        f.optString("url", "")).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(12000);
        conn.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Linux; Android 14; SM-A526B) "
                + "AppleWebKit/537.36 (KHTML, like Gecko) "
                + "Chrome/124.0.0.0 Mobile Safari/537.36");
        org.json.JSONObject headers = f.optJSONObject("http_headers");
        if (headers != null) {
            java.util.Iterator<String> keys = headers.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                if (!k.equalsIgnoreCase("Cookie")) {
                    conn.setRequestProperty(k,
                            headers.optString(k, ""));
                }
            }
        }
        if (job.cookies != null && !job.cookies.isEmpty()
                && UrlUtils.isYouTubeUrl(job.url)) {
            conn.setRequestProperty("Cookie", job.cookies);
        }
        conn.setRequestProperty("Range",
                "bytes=" + start + "-" + endInclusive);
        return conn;
    }

    /** true se descarregou a faixa inteira por segmentos;
     *  false se nao se aplica (nada foi escrito/reportado). */
    public boolean download(DownloadJob job, org.json.JSONObject f,
            File out, long expected, int maxSegments,
            Reporter reporter)
            throws Exception {
        if (expected < MIN_SEGMENTED) return false;
        return downloadRange(job, f, out, 0, expected,
                maxSegments, reporter);
    }

    /** Intervalo [rangeStart, rangeEnd) da faixa em segmentos
     *  Range paralelos, gravado em `out` so com os bytes do
     *  intervalo (trecho: cabeca sidx + fatia dos segmentos
     *  DASH do intervalo, em vez de uma so ligacao do ffmpeg
     *  estrangulada). Intervalo ja completo em `out` reutiliza
     *  sem rede (retoma). false se nao se aplica. */
    public boolean downloadRange(DownloadJob job, org.json.JSONObject f,
            File out, long rangeStart, long rangeEnd,
            int maxSegments, Reporter reporter)
            throws Exception {
        long expected = rangeEnd - rangeStart;
        if (expected <= 0 || rangeStart < 0) return false;
        if (out.isFile() && out.length() == expected) {
            reporter.onBytes(expected);
            return true;
        }
        // Video+audio: 3+3 ligacoes por job; faixa unica: 6.
        // Mais que isso, com varios downloads em paralelo,
        // so dividia a rede e aquecia o telemovel. A contagem
        // vai no nome dos segmentos: se mudar entre tentativas
        // as fronteiras mudam e os antigos nao se misturam.
        int cap = Math.max(1, Math.min(MAX_SEGMENTS, maxSegments));
        int segments = (int) Math.max(1, Math.min(cap,
                (expected + 256L * 1024 - 1) / (256L * 1024)));
        long segLen = (expected + segments - 1) / segments;
        segments = (int) ((expected + segLen - 1) / segLen);
        String prefix = rangeStart == 0
                ? out.getName() + ".seg" + expected
                        + "." + segments + "."
                : out.getName() + ".seg" + rangeStart + "-"
                        + expected + "." + segments + ".";
        File[] existing = job.dir.listFiles();
        boolean hasSegments = false;
        if (existing != null) {
            for (File file : existing) {
                if (file.getName().startsWith(prefix)) {
                    hasSegments = true;
                    break;
                }
            }
        }
        // Parcial sequencial antigo sem segmentos: distribuir
        // o prefixo ja descarregado pelos segmentos e seguir
        // em paralelo (antes devolvia false e a retoma ficava
        // presa numa so ligacao lenta ate ao fim).
        boolean migratePartial = !hasSegments && out.isFile()
                && out.length() > 0 && out.length() < expected;
        // Segmentos de outro tamanho (formato mudou numa
        // re-extraccao): fronteiras nao batem, apagar.
        if (existing != null) {
            String anyPrefix = out.getName() + ".seg";
            for (File file : existing) {
                if (file.getName().startsWith(anyPrefix)
                        && !file.getName().startsWith(prefix)) {
                    file.delete();
                }
            }
        }
        final File[] segFiles = new File[segments];
        final long[] segStarts = new long[segments];
        final long[] segEnds = new long[segments];
        long already = 0;
        for (int i = 0; i < segments; i++) {
            segStarts[i] = rangeStart + i * segLen;
            segEnds[i] = Math.min(rangeEnd,
                    segStarts[i] + segLen);
            segFiles[i] = new File(job.dir, prefix + i + ".part");
            long len = segFiles[i].isFile()
                    ? segFiles[i].length() : 0;
            if (len > segEnds[i] - segStarts[i]) {
                // Segmento maior que o seu intervalo: nao e
                // de confiar, recomeca este segmento.
                segFiles[i].delete();
                len = 0;
            }
            already += len;
        }
        if (migratePartial) {
            try (java.io.InputStream in =
                         new java.io.FileInputStream(out)) {
                byte[] buf = new byte[256 * 1024];
                for (int i = 0; i < segments; i++) {
                    long room = segEnds[i] - segStarts[i]
                            - (segFiles[i].isFile()
                                    ? segFiles[i].length() : 0);
                    if (room <= 0) continue;
                    try (java.io.OutputStream os =
                                 new java.io.FileOutputStream(
                                         segFiles[i], true)) {
                        while (room > 0) {
                            int n = in.read(buf, 0, (int) Math.min(
                                    buf.length, room));
                            if (n <= 0) break;
                            os.write(buf, 0, n);
                            room -= n;
                            already += n;
                        }
                    }
                }
            }
            out.delete();
        }
        android.util.Log.i("MultiDownloader",
                "segmentos activos: " + segments + " ligacoes, "
                + expected + " bytes desde " + rangeStart
                + ", ja " + already);
        if (already > 0) reporter.onBytes(already);

        final Exception[] failure = {null};
        java.util.List<Thread> threads = new java.util.ArrayList<>();
        for (int i = 0; i < segments; i++) {
            final int idx = i;
            Thread th = new Thread(() -> {
                try {
                    downloadSegment(job, f, segFiles[idx],
                            segStarts[idx], segEnds[idx], reporter);
                } catch (Exception e) {
                    synchronized (failure) {
                        if (failure[0] == null) failure[0] = e;
                    }
                }
            });
            threads.add(th);
            th.start();
            // Arranque escalonado: ligacoes todas no mesmo
            // instante competiam no handshake e reconectavam
            // todas juntas quando vinham lentas.
            try { Thread.sleep(120); } catch (Exception ignored) { }
        }
        for (Thread th : threads) th.join();
        if (YtDlpService.cancelledTokens.contains(job.token)) {
            throw new DownloadCancelledException();
        }
        if (failure[0] != null) {
            // Prefixo contiguo para o fallback retomar; os
            // segmentos fora do prefixo apagam-se com a pasta
            // no fim (o yt-dlp nao os sabe aproveitar).
            try {
                assemble(segFiles, segStarts, segEnds, out, true);
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
            throw failure[0];
        }
        assemble(segFiles, segStarts, segEnds, out, false);
        if (!out.isFile() || out.length() != expected) {
            // Nao deixar a faixa com buraco como parcial: o
            // fallback retomaria a partir de um offset com
            // bytes deslocados e guardava ficheiro corrupto.
            // Fica so o prefixo contiguo.
            try {
                assemble(segFiles, segStarts, segEnds, out, true);
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
            throw new java.io.IOException(
                    "segmentos nao fecharam o tamanho da faixa");
        }
        for (File seg : segFiles) seg.delete();
        return true;
    }

    private void downloadSegment(DownloadJob job,
            org.json.JSONObject f, File segFile,
            long segStart, long segEnd, Reporter reporter)
            throws Exception {
        long written = segFile.isFile() ? segFile.length() : 0;
        int stalls = 0;
        int slowReconnects = 0;
        while (segStart + written < segEnd) {
            s.queue.waitIfPaused(job);
            long beforeAttempt = written;
            int network = s.network.changes();
            // Licenca da porta global por bloco de 2 MB: com
            // varios downloads, as ligacoes abertas somam no
            // maximo 20 (12 por download) e rodam entre eles
            // bloco a bloco, fila FIFO sem perder o lugar.
            s.gate.acquire(job);
            long attemptStartMs = System.currentTimeMillis();
            java.net.HttpURLConnection conn = null;
            boolean cleanEof = false;
            try {
                long from = segStart + written;
                long to = Math.min(segEnd - 1, from + SUBCHUNK - 1);
                conn = open(job, f, from, to);
                int code = conn.getResponseCode();
                // 416 aqui e sempre segmento incompleto (o
                // ciclo so pede enquanto falta): o tamanho
                // esperado era maior que o ficheiro real.
                // Tratar como completo juntava uma faixa com
                // buraco; falhar junta so o prefixo contiguo
                // para o fallback retomar sem corrupcao.
                if (code == 416) {
                    throw new java.io.IOException(
                            "HTTP 416 sem Range");
                }
                if (code != 206) {
                    // Sem Range nao ha segmentos: falhar para
                    // o fallback em vez de gravar o ficheiro
                    // inteiro dentro de um segmento.
                    throw new java.io.IOException(
                            "HTTP " + code + " sem Range");
                }
                try (java.io.InputStream in = conn.getInputStream();
                     java.io.OutputStream os =
                             new java.io.FileOutputStream(
                                     segFile, true)) {
                    byte[] buf = new byte[256 * 1024];
                    int n;
                    cleanEof = true;
                    while ((n = in.read(buf)) > 0) {
                        if (YtDlpService.cancelledTokens.contains(
                                job.token)) {
                            throw new DownloadCancelledException();
                        }
                        // Nunca passar do fim do segmento,
                        // mesmo que o servidor mande mais.
                        long room = segEnd - segStart - written;
                        if (room <= 0) { cleanEof = false; break; }
                        int take = (int) Math.min(n, room);
                        os.write(buf, 0, take);
                        written += take;
                        reporter.onBytes(take);
                        if (job.paused) { cleanEof = false; break; }
                        if (slowReconnects < MAX_SLOW_RECONNECTS
                                && segStart + written < segEnd
                                && isSlow(job, attemptStartMs,
                                        written - beforeAttempt)) {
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
                if (YtDlpService.cancelledTokens.contains(
                        job.token)) {
                    throw new DownloadCancelledException();
                }
                if (s.network.recover(job, attemptFail, network)) {
                    continue;
                }
                if (written <= beforeAttempt || ++stalls > 2) {
                    throw attemptFail;
                }
                continue;
            } finally {
                // Keep-alive: bloco lido ate ao fim sem
                // disconnect reutiliza a ligacao TLS no bloco
                // seguinte (antes cada 2 MB pagava handshake
                // novo); disconnect so em falha/pausa/lenta.
                if (conn != null && !cleanEof) conn.disconnect();
                s.gate.release(job);
            }
            if (job.paused) continue;
            if (written > beforeAttempt) {
                stalls = 0;
                // Ligacao boa repõe o orcamento de reconexoes
                // lentas: o estrangulamento pode voltar mais
                // a frente num download longo.
                long elapsed = System.currentTimeMillis()
                        - attemptStartMs;
                if (elapsed > 0 && (written - beforeAttempt)
                        * 1000L / elapsed >= 256L * 1024) {
                    slowReconnects = 0;
                }
                continue;
            }
            if (++stalls > 2) {
                throw new java.io.IOException(
                        "segmento sem progresso");
            }
        }
    }

    /** Junta os segmentos em `out`. So prefixo: para no
     *  primeiro segmento incompleto (incluindo o parcial
     *  dele, que e contiguo). */
    private static void assemble(File[] segFiles, long[] starts,
            long[] ends, File out, boolean prefixOnly)
            throws Exception {
        try (java.io.OutputStream os =
                     new java.io.FileOutputStream(out, false)) {
            byte[] buf = new byte[256 * 1024];
            for (int i = 0; i < segFiles.length; i++) {
                long segSize = ends[i] - starts[i];
                long len = segFiles[i].isFile()
                        ? segFiles[i].length() : 0;
                if (len > 0) {
                    try (java.io.InputStream in =
                                 new java.io.FileInputStream(
                                         segFiles[i])) {
                        long left = Math.min(len, segSize);
                        while (left > 0) {
                            int n = in.read(buf, 0,
                                    (int) Math.min(buf.length, left));
                            if (n <= 0) break;
                            os.write(buf, 0, n);
                            left -= n;
                        }
                    }
                }
                if (prefixOnly && len < segSize) break;
            }
        }
    }
}
