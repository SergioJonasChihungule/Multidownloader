package com.sergio.multidownload.download.clip;

import com.sergio.multidownload.models.DownloadJob;
import java.util.ArrayList;
import java.util.List;

/** Percentagem do trecho de live, no nosso jeito.
 *
 *  No codigo do Sergio (DownloadService) o progresso e so
 *  a percentagem de partes feitas: (i+1)*100/parts.size().
 *  Aqui a percentagem mostra-se como em todo o resto da
 *  app -- «A descarregar... X%» em cima, «carregados/final
 *  · velocidade · faltam ~ETA» em baixo, com
 *  perc = parcial/total x 100 dos bytes MOSTRADOS
 *  (ProgressUtils/DownloadNotifications garantem a
 *  formula). Para isso e preciso um total: numa live nao
 *  ha tamanho final exacto antes de descarregar, mas ha
 *  o numero de segmentos/fragmentos do intervalo, que e
 *  a fonte da percentagem dele.
 *
 *  A percentagem mostrada e a das partes feitas
 *  (ponderada pelo peso de cada faixa, para video+audio
 *  nao contarem igual), exacta e monotonica. O total
 *  esperado em bytes -- semeado pela taxa declarada x
 *  duracao e refinado pela media real -- fica so
 *  interno para o ETA: mostra-lo como «final» fazia o
 *  tamanho do trecho variar a cada segmento (captura
 *  dele: 339,57 -> 338,68 MB), e numero que se corrige
 *  nao se mostra. No detalhe vai carregados sem /final,
 *  velocidade e faltam ~ETA, no nosso jeito. */
final class LiveProgress {
    private static final class Track {
        final int totalUnits;
        final long seedBytes;
        int doneUnits;
        long doneBytes;
        int knownUnits;
        long knownBytes;

        Track(int totalUnits, long seedBytes) {
            this.totalUnits = Math.max(0, totalUnits);
            this.seedBytes = Math.max(0, seedBytes);
        }

        long estimate() {
            if (totalUnits <= 0) return seedBytes;
            if (doneUnits >= totalUnits) return doneBytes;
            // Media real manda assim que ha base: a taxa
            // declarada e nominal e pode desviar-se.
            if (doneUnits >= 2 && doneBytes > 0) {
                return doneBytes * totalUnits / doneUnits;
            }
            if (seedBytes > 0) return seedBytes;
            if (knownUnits > 0 && knownBytes > 0) {
                return knownBytes * totalUnits / knownUnits;
            }
            if (doneUnits == 1 && doneBytes > 0) {
                return doneBytes * totalUnits;
            }
            return 0;
        }
    }

    private final List<Track> tracks = new ArrayList<>();

    /** Regista uma faixa; devolve o indice para os
     *  unitKnown/unitDone seguintes. */
    synchronized int addTrack(int totalUnits, long seedBytes) {
        tracks.add(new Track(totalUnits, seedBytes));
        return tracks.size() - 1;
    }

    /** Tamanho de um segmento conhecido antes de o fazer
     *  (Content-Length/HEAD): base da media inicial. */
    synchronized void unitKnown(int track, long bytes) {
        if (track < 0 || track >= tracks.size()
                || bytes <= 0) {
            return;
        }
        Track t = tracks.get(track);
        t.knownUnits++;
        t.knownBytes += bytes;
    }

    synchronized void unitDone(int track, long bytes) {
        if (track < 0 || track >= tracks.size()
                || bytes <= 0) {
            return;
        }
        Track t = tracks.get(track);
        t.doneUnits++;
        t.doneBytes += bytes;
    }

    /** Publica percentagem por partes + total esperado
     *  interno (ETA). A percentagem nao espera por base
     *  em bytes: partes feitas/total de partes existe
     *  desde o registo das faixas. */
    synchronized void publish(DownloadJob job) {
        double doneWeight = 0;
        double totalWeight = 0;
        long total = 0;
        boolean estimateOk = !tracks.isEmpty();
        for (Track t : tracks) {
            if (t.totalUnits <= 0) continue;
            // Peso por parte: taxa declarada se houver,
            // senao media real/conhecida, senao 1 (faixa
            // unica: peso nao interessa, e partes/total).
            double unitWeight = t.seedBytes > 0
                    ? (double) t.seedBytes / t.totalUnits
                    : t.doneUnits > 0 && t.doneBytes > 0
                            ? (double) t.doneBytes / t.doneUnits
                            : t.knownUnits > 0
                                    && t.knownBytes > 0
                                    ? (double) t.knownBytes
                                            / t.knownUnits
                                    : 1;
            totalWeight += unitWeight * t.totalUnits;
            doneWeight += unitWeight
                    * Math.min(t.doneUnits, t.totalUnits);
            long estimate = t.estimate();
            if (estimate <= 0) estimateOk = false;
            else total += estimate;
        }
        if (totalWeight > 0) {
            int pct = (int) Math.min(100,
                    doneWeight * 100 / totalWeight);
            // Monotonica dentro da via: peso que muda com
            // a media nao faz a percentagem recuar.
            if (pct > job.livePercent) job.livePercent = pct;
            job.liveExpectedEstimate = true;
        }
        if (estimateOk && total > 0) {
            job.clipExpectedBytes = Math.max(total,
                    job.downloadedBytes);
        }
    }

    /** Via falhou e outra assume do zero: o esperado
     *  desta via nao fica a mandar na percentagem da
     *  reserva. So limpa se foi esta estimativa a por. */
    static void clear(DownloadJob job) {
        if (job.liveExpectedEstimate) {
            job.liveExpectedEstimate = false;
            job.clipExpectedBytes = 0;
            job.livePercent = -1;
        }
    }
}
