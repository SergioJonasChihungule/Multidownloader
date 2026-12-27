package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.models.DownloadJob;

/** Orcamento GLOBAL de ligacoes de download em simultaneo.
 *
 *  Cada caminho dimensionava as ligacoes como se estivesse
 *  sozinho: download normal ate 8 (6 video + 2 audio),
 *  trecho normal 8, trecho de live 24, yt-dlp 8 fragmentos.
 *  Com tres downloads em simultaneo eram ~40 ligacoes a
 *  competir pela mesma largura: cada uma caia para dezenas
 *  de KB/s, passava o limiar de «ligacao lenta» e era
 *  fechada/refeita de 5 em 5 s (handshake TLS novo, janela
 *  TCP a zero) -- churn que comia a largura que faltava
 *  (relato: 0,33 + 0,90 + 0,12 MB/s em simultaneo, contra
 *  6,57-23,76 MB/s de um download sozinho).
 *
 *  Primeira porta: 12 ligacoes abertas no total. Resolveu
 *  o normal (5,42 MB/s em simultaneo) mas famintou a
 *  live (0,20 MB/s no mesmo instante, relato seguinte):
 *  a live sozinha precisa das 12 licencas para a sua
 *  melhor velocidade medida (pico 1,88 / media 1,04 MB/s;
 *  cada ligacao HLS e ritmada a ~85 KB/s), e o normal
 *  usa 8 -- 12 licencas para os dois garantem que um
 *  deles fica sem as ligacoes da sua configuracao
 *  provada. Pior: a espera era tryAcquire(250 ms) em
 *  ciclo sobre um semaforo «justo», e cada timeout
 *  abandonava a posicao na fila e voltava para o fim,
 *  4 vezes por segundo -- a rotacao justa anunciada nao
 *  existia; quem cicla depressa (normal, bloco de 2 MB
 *  em ~3 s) passava a frente de quem espera com blocos
 *  ritmados de ~12 s (live), e a live ficava com 2-3
 *  ligacoes efectivas (0,20 MB/s / ~85 KB/s).
 *
 *  Porta actual: 20 licencas no total (8 do normal + 12
 *  da live, as duas configuracoes provadas sozinhas),
 *  no maximo 12 por download, fila FIFO com bilhete que
 *  NAO perde o lugar enquanto espera (pausa/cancelar
 *  retiram o bilhete; quem esta no tecto por download
 *  nao bloqueia quem vem atras). As ligacoes da live sao
 *  ritmadas pelo servidor e quase nao consomem largura
 *  (~85 KB/s cada), por isso 20 abertas nao recriam a
 *  contencao das ~40: o churn vinha da reconexao por
 *  lentidao e do disconnect por bloco, ambos ja tratados
 *  (reconexao so <32 KB/s com varios downloads, keep-
 *  alive em bloco lido ate ao fim). Tres downloads
 *  normais (24 trabalhadores) rodam pelas 20 licencas
 *  bloco a bloco; nenhum espera que outro acabe. Pausa
 *  nao segura licenca; cancelar acorda quem espera. */
public final class ConnectionGate {
    private final YtDlpService s;

    public ConnectionGate(YtDlpService s) {
        this.s = s;
    }

    public static final int MAX_CONNECTIONS = 20;
    /** Tecto por download: a melhor configuracao medida da
     *  live (12); o normal nunca passa de 8 trabalhadores. */
    public static final int MAX_PER_JOB = 12;

    private static final Object LOCK = new Object();
    private static final java.util.ArrayDeque<Ticket> QUEUE =
            new java.util.ArrayDeque<>();
    private static int active = 0;
    private static final java.util.IdentityHashMap<Object, Integer>
            ACTIVE_BY_JOB = new java.util.IdentityHashMap<>();

    private static final class Ticket {
        final DownloadJob job;

        Ticket(DownloadJob job) {
            this.job = job;
        }
    }

    private static int activeOf(DownloadJob job) {
        Integer n = ACTIVE_BY_JOB.get(job.token);
        return n == null ? 0 : n;
    }

    /** Espera uma licenca de ligacao mantendo o lugar na
     *  fila. Quem espera nao gasta rede; pausa retira o
     *  bilhete (nao bloqueia a fila parado) e cancelar
     *  idem. */
    public void acquire(DownloadJob job) throws Exception {
        while (true) {
            if (YtDlpService.cancelledTokens.contains(job.token)) {
                throw new DownloadCancelledException();
            }
            if (job.paused) {
                s.queue.waitIfPaused(job);
                continue;
            }
            Ticket ticket = new Ticket(job);
            long waitStart = System.currentTimeMillis();
            boolean waitPhaseShown = false;
            synchronized (LOCK) {
                QUEUE.addLast(ticket);
                try {
                    while (true) {
                        if (YtDlpService.cancelledTokens
                                .contains(job.token)) {
                            throw new DownloadCancelledException();
                        }
                        if (job.paused) break;
                        if (active < MAX_CONNECTIONS
                                && activeOf(job) < MAX_PER_JOB
                                && firstEligible() == ticket) {
                            QUEUE.remove(ticket);
                            active++;
                            ACTIVE_BY_JOB.put(job.token,
                                    activeOf(job) + 1);
                            return;
                        }
                        // LiveClip do Facebook: espera longa
                        // por licenca nao fica escondida no
                        // «A preparar» generico.
                        if (!waitPhaseShown
                                && System.currentTimeMillis()
                                        - waitStart > 1000) {
                            waitPhaseShown = true;
                            s.notifications
                                    .notifyPreparingPhase(job,
                                            "à espera de ligação");
                        }
                        // Acorda em release/remocao; o timeout
                        // so serve para reler pausa/cancelar,
                        // o bilhete fica na fila.
                        LOCK.wait(250);
                    }
                } finally {
                    if (QUEUE.remove(ticket)) {
                        LOCK.notifyAll();
                    }
                }
            }
            // Pausou enquanto esperava: esperar fora da fila
            // e voltar a entrar no fim ao retomar.
            s.queue.waitIfPaused(job);
        }
    }

    /** Primeiro bilhete cujo download ainda nao esta no
     *  tecto por download. Bilhetes bloqueados so pelo
     *  tecto nao prendem os de tras com licencas livres. */
    private static Ticket firstEligible() {
        for (Ticket t : QUEUE) {
            if (activeOf(t.job) < MAX_PER_JOB) return t;
        }
        return null;
    }

    public void release(DownloadJob job) {
        synchronized (LOCK) {
            if (active > 0) active--;
            int n = activeOf(job);
            if (n <= 1) {
                ACTIVE_BY_JOB.remove(job.token);
            } else {
                ACTIVE_BY_JOB.put(job.token, n - 1);
            }
            LOCK.notifyAll();
        }
    }

    /** Downloads a descarregar agora (sem pausados). Serve
     *  para a reconexao por lentidao nao disparar em todos
     *  quando a largura esta dividida (ver Segmented). */
    public static int downloadingJobs() {
        int count = 0;
        for (DownloadJob j : YtDlpService.jobsById.values()) {
            if (j.downloading && !j.paused
                    && !j.dormantPaused) {
                count++;
            }
        }
        return Math.max(1, count);
    }
}
