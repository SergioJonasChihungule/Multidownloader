package com.sergio.multidownload.utils;

import com.sergio.multidownload.models.DownloadJob;

/** Texto de progresso/ETA/pausa e velocidade real do job. Extraido de YtDlpService sem mudar comportamento. */
public final class ProgressUtils {
    private ProgressUtils() {}

    /** Final contra o qual o progresso se mostra
     *  (d_size/f_size e ETA). Inteiro: total exacto, senao
     *  tamanho conhecido dos formatos escolhidos. Trecho:
     *  o esperado do trecho (proporcao do inteiro; MP3 o
     *  seu tamanho pela duracao do trecho) — knownSize do
     *  trecho de video/audio e 0 de proposito (nunca o do
     *  inteiro), e era isso que deixava a linha so com
     *  «30,41 MB · 0,83 MB/s», sem /final nem ETA. */
    public static long expectedTotalBytes(DownloadJob job) {
        if (job.isClip()) {
            // Live: total esperado por segmentos (a fonte
            // da percentagem), mesmo em MP3 -- os bytes
            // carregados sao os da fonte, nao os do MP3
            // final, e contra o knownSize a percentagem
            // batia nos 100% a meio.
            if (job.liveExpectedEstimate
                    && job.clipExpectedBytes > 0) {
                return job.clipExpectedBytes;
            }
            if (job.mp3 && job.knownSize > 0) {
                return job.knownSize;
            }
            if (job.clipExpectedBytes > 0) {
                return job.clipExpectedBytes;
            }
            return job.mp3 ? job.knownSize : 0;
        }
        return job.totalBytes > 0
                ? job.totalBytes : job.knownSize;
    }

    /** Percentagem do Sergio, em todo o lado:
     *  perc = parcial / total x 100, com o parcial e o
     *  total MOSTRADOS (parcial limitado ao total, como
     *  em progressBytesText). -1 sem total conhecido:
     *  ai nao ha formula e quem chama usa a sua fonte.
     *  Era a percentagem vir de outra fonte (callback
     *  por faixa do yt-dlp, bytes locais do nativo,
     *  maximo monotonico antigo) que dava 431,40 /
     *  500,11 MB com «54%» em vez de 86%. */
    public static int percent(long downloaded, long total) {
        if (total <= 0 || downloaded < 0) return -1;
        return (int) (Math.min(downloaded, total) * 100 / total);
    }

    public static int percent(DownloadJob job) {
        // Trecho de live: percentagem das partes feitas
        // (segmentos/fragmentos), exacta -- contra o
        // total esperado em bytes ela andava com a media
        // dos segmentos e o «final» mostrado variava.
        if (job.livePercent >= 0) return job.livePercent;
        return percent(job.downloadedBytes,
                expectedTotalBytes(job));
    }

    /** « · 45,20 MB / 96,76 MB» (carregados/final), ou so
     *  « · 45,20 MB» se o final nao for conhecido.
     *  Vazio enquanto nada foi carregado. */
    public static String progressBytesText(DownloadJob job) {
        long downloaded = job.downloadedBytes;
        if (downloaded <= 0) return "";
        // Live: sem /final -- o total esperado refina com
        // a media dos segmentos e variava no ecra
        // (339,57 -> 338,68 MB); so o carregado real, a
        // percentagem vem das partes e o ETA do esperado
        // interno.
        if (job.livePercent >= 0) {
            return " \u00b7 "
                    + FormatUtils.formatSize(downloaded);
        }
        long total = expectedTotalBytes(job);
        if (total > 0) {
            // Nunca mostrar carregados acima do final (overhead
            // de merge/capa ou retry com outro formato).
            return " \u00b7 " + FormatUtils.formatSize(Math.min(downloaded, total))
                    + " / " + FormatUtils.formatSize(total);
        }
        return " \u00b7 " + FormatUtils.formatSize(downloaded);
    }

    /** Tempo restante pela velocidade suavizada e pelo tamanho
     *  que falta: « · faltam ~16s», « · faltam ~1min 20s».
     *  Sem velocidade ou sem final (exacto no inteiro,
     *  esperado no trecho) nao se mostra tempo inventado;
     *  pausado tambem nao (pausedText nao o usa). */
    public static String etaText(DownloadJob job, double speedBps) {
        if (job.paused || speedBps <= 0) return "";
        long total = expectedTotalBytes(job);
        long downloaded = job.downloadedBytes;
        if (total <= 0 || downloaded <= 0) return "";
        long remaining = total - Math.min(downloaded, total);
        if (remaining <= 0) return "";
        long seconds = (long) Math.ceil(remaining / speedBps);
        String when;
        if (seconds < 60) {
            when = seconds + "s";
        } else if (seconds < 3600) {
            long min = seconds / 60;
            long sec = seconds % 60;
            when = min + "min" + (sec > 0 ? " " + sec + "s" : "");
        } else {
            long hours = seconds / 3600;
            long min = (seconds % 3600) / 60;
            when = hours + "h"
                    + (min > 0 ? " " + min + "min" : "");
        }
        return " \u00b7 faltam ~" + when;
    }

    /** « · 0,83 MB/s · faltam ~12s»: velocidade e duracao
     *  restante, nesta ordem, a seguir a d_size/f_size de
     *  progressBytesText. Sem velocidade ainda (janela a
     *  encher) ou sem final conhecido, a parte que falta
     *  nao se inventa. */
    public static String speedEtaText(DownloadJob job,
            double speedBps) {
        if (speedBps <= 0) return "";
        return " \u00b7 " + FormatUtils.formatSpeed(speedBps)
                + etaText(job, speedBps);
    }

    /** Comeca por «Pausado»: sobrevive a um reinicio e retoma-se
     *  como os outros pausados. */
    private static final String WAITING_NETWORK =
            "Pausado \u00b7 Aguardando pela ligação";

    public static boolean isWaitingNetwork(String status) {
        return status != null && status.startsWith(WAITING_NETWORK);
    }

    /** Estado pausado com percentagem e bytes mantidos. */
    public static String pausedText(DownloadJob job) {
        int pct = percent(job);
        if (pct < 0) pct = job.lastPercent;
        return (job.waitingNetwork ? WAITING_NETWORK
                        + (job.waitingWifi ? " Wi-Fi" : "") : "Pausado")
                + (pct > 0 ? "... " + pct + "%"
                        : job.waitingNetwork ? "..." : "")
                + progressBytesText(job);
    }

    /** Limpa a janela de velocidade (pausa/retoma/arranque):
     *  o tempo parado nao entra na conta nem arrasta a media. */
    public static void resetSpeed(DownloadJob job) {
        synchronized (job.speedSamples) {
            job.speedSamples.clear();
        }
    }

    /** Velocidade real total: delta dos bytes carregados
     *  MOSTRADOS (todas as faixas somadas, monotonicos) numa
     *  janela movel de ~4s. Usado nos dois caminhos: nativo
     *  passa o total escrito pelas threads; yt-dlp passa
     *  job.downloadedBytes (faixas concluidas + faixa actual).
     *  Antes: nativo media amostras de 300ms sem sincronizar
     *  entre as duas threads (deltas trocados/negativos) com
     *  EMA de alfa fixo por amostra, e yt-dlp usava a
     *  velocidade da linha (por faixa, ja suavizada pelo
     *  yt-dlp) tambem com EMA por callback: numero atrasado
     *  em relacao aos bytes mostrados e ETA a condizer com o
     *  atraso (captura: 23,39/605,12 MB a 0,23 MB/s). Paragem
     *  faz a velocidade decair (amostras sem delta), arranque
     *  lento sai da janela ao fim de ~4s. 0 enquanto a janela
     *  nao tiver ~1s (nao se mostra numero inventado). */
    public static double speedFromBytes(DownloadJob job, long downloadedBytes) {
        long now = System.currentTimeMillis();
        synchronized (job.speedSamples) {
            java.util.ArrayDeque<long[]> samples = job.speedSamples;
            // Monotonico como os bytes mostrados: leituras fora
            // de ordem das threads nativas ou recomeco de faixa
            // (Range ignorado) nao fazem delta negativo.
            long bytes = downloadedBytes;
            if (!samples.isEmpty()) {
                bytes = Math.max(bytes, samples.peekLast()[1]);
            }
            // Amostrar no maximo a cada 100ms (nativo chama a
            // cada leitura de 256KB); a ultima amostra e sempre
            // actualizada para a janela fechar no instante actual.
            if (!samples.isEmpty()
                    && now - samples.peekLast()[0] < 100) {
                samples.peekLast()[0] = now;
                samples.peekLast()[1] = bytes;
            } else {
                samples.addLast(new long[]{now, bytes});
            }
            // Janela de ~4s: manter a amostra mais antiga ainda
            // dentro dela como ancora do delta.
            while (samples.size() > 2
                    && samples.peekFirst()[0] < now - 4000) {
                // So descartar se a seguinte tambem ja serve de
                // ancora dentro da janela.
                java.util.Iterator<long[]> it = samples.iterator();
                it.next();
                if (it.next()[0] < now - 4000) {
                    samples.pollFirst();
                } else {
                    break;
                }
            }
            long[] first = samples.peekFirst();
            long[] last = samples.peekLast();
            long span = last[0] - first[0];
            if (span < 1000) return 0;
            long delta = last[1] - first[1];
            if (delta <= 0) return 0;
            return delta * 1000.0 / span;
        }
    }
}
