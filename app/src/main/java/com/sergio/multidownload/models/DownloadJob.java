package com.sergio.multidownload.models;

import java.io.File;

/** Estado de um download (antes Job dentro de YtDlpService). */
// Pipeline do Sergio: 2 a preparar enquanto um descarrega e
// quem termina de preparar vai directo a descarregar, sem
// esperar por ninguem. No maximo 3 em preparar/descarregar;
// quando um entra em «A guardar», o pendente seguinte entra
// em «A preparar» pela sequencia.

public final class DownloadJob {
    public String url; public String cookies;
    public long downloadId; public boolean audioOnly;
    public boolean mp3;
    // Trecho escolhido na linha do tempo (ms); 0/0 = video
    // inteiro. O corte e feito pelo yt-dlp/ffmpeg
    // (--download-sections + --force-keyframes-at-cuts).
    public long clipStartMs;
    public long clipEndMs;
    // Tamanho esperado do trecho (proporcao do inteiro), so
    // para a percentagem pelo crescimento do ficheiro.
    public volatile long clipExpectedBytes;
    // clipExpectedBytes e a estimativa por segmentos da
    // live (LiveProgress), nao a proporcao do dialogo:
    // manda no progresso mesmo em MP3, onde o knownSize e
    // o tamanho final do MP3 e os bytes carregados sao os
    // da fonte (muxada, muito maiores).
    public volatile boolean liveExpectedEstimate;
    // Percentagem do trecho de live por partes feitas
    // (segmentos/fragmentos, a formula do codigo do
    // Sergio), -1 = nao e live/sem partes. E esta a
    // percentagem mostrada: o total esperado em bytes
    // refina com a media dos segmentos e o «final»
    // mostrado variava (339,57 -> 338,68 MB na captura
    // dele) -- numero que se corrige nao se mostra. O
    // esperado fica so interno, para o ETA.
    public volatile int livePercent = -1;
    public boolean isClip() {
        return clipEndMs > clipStartMs && clipEndMs > 0;
    }
    public long clipDurationMs() {
        return isClip() ? clipEndMs - clipStartMs : 0;
    }
    public int maxHeight; public String knownTitle;
    public long knownDuration;
    public Object token; public File dir; public File cookieFile;
    // Lugar no pipeline (max 3 preparar/descarregar). Pausar
    // liberta o lugar para o pendente avancar; retomar volta
    // a fila se estiver cheio (resumeWaiting na pendingQueue,
    // sem arrancar thread nova: a thread do job esta parada).
    public boolean slotHeld;
    public volatile boolean paused;
    public volatile boolean resumeWaiting;
    // Pausado pela app por falta de Internet: retoma sozinho
    // quando ela volta (NetworkWatcher).
    public volatile boolean waitingNetwork;
    // Ha dados moveis, mas so se descarrega por Wi-Fi.
    public volatile boolean waitingWifi;
    // Pausado restaurado depois de reinicio/morte do
    // processo: registo + parciais existem, mas nao ha
    // thread viva. Retomar arranca uma thread nova sobre a
    // mesma pasta; cancelar limpa a pasta directamente.
    public volatile boolean dormantPaused;
    // Android 15+: limite diario do servico dataSync atingido.
    // A thread sai como num cancelamento, mas os parciais e o
    // registo Pausado ficam para o Retomar.
    public volatile boolean suspended;
    public volatile boolean restored;
    public volatile int restoredPercent;
    // So se pode pausar a descarregar (primeiro byte ate a
    // conversao/guardar); em preparar/converter nao ha botao.
    public volatile boolean downloading;
    // Notificacao terminal (Guardado/Falhou/Cancelado) ja
    // publicada: callbacks tardios de metadados/conversao
    // nao podem voltar a por progresso animado por cima.
    public volatile boolean notificationTerminal;
    public volatile int lastPercent;
    public final Object pauseLock = new Object();
    // PIDs parados com SIGSTOP (yt-dlp + filhos) para o
    // SIGCONT do retomar; pauseKilled = fallback sem SIGSTOP
    // (processo morto, retoma com --continue nos parciais).
    public volatile java.util.List<Integer> stoppedPids;
    public volatile boolean pauseKilled;
    public volatile String executePid;
    // Trecho do Facebook pela reserva yt-dlp sem bytes novos
    // durante demasiado tempo: processo morto, nao repetir.
    public volatile boolean clipStalled;
    // Amostras (instante, bytes carregados mostrados) para a
    // velocidade real total numa janela movel de ~4s: delta
    // de bytes de TODAS as faixas / tempo da janela. Sem
    // EMA por amostra (arrastava o arranque e nao decaia
    // numa paragem) e sem a velocidade da linha do yt-dlp
    // (e por faixa e ja vem suavizada por ele).
    public final java.util.ArrayDeque<long[]> speedSamples =
            new java.util.ArrayDeque<>();
    public volatile long speedNotifyAt;
    // Numero unico desta execucao: Repetir reutiliza o id, e sem
    // isto a execucao nova partilhava pasta/processos/cookies com
    // a antiga ainda a fechar (que lhe apagava os ficheiros).
    public long seq;
    public volatile Thread lrclibThread;
    // Duracao vinda dos metadados (o fallback LRCLIB precisa dela
    // para nao aceitar a letra de outra versao) e URI do ficheiro
    // que ESTA execucao copiou (Cancelar+Repetir reutiliza o id:
    // apagar pelo URI do registo apagava o ficheiro novo).
    public volatile long metadataDuration;
    public volatile long t0;
    public volatile String nativeSafeTitle;
    public volatile boolean firstByteLogged;
    // So liveClip do Facebook: o «A preparar» generico
    // escondia onde o arranque estava preso (manifesto
    // guardado, fragments, GET a candidatos, ligacao aos
    // segmentos, extraccao da reserva). A fase actual e
    // o seu inicio vao para o estado/notificacao; os
    // outros downloads mantem o texto de sempre.
    public volatile boolean facebookLiveClip;
    public volatile String preparingPhase;
    public volatile long preparingPhaseAt;
    public volatile boolean preparingPhaseTickerRunning;
    public volatile String savedUri;
    public String savedPath;
    // JSON de extraccao ja obtido (dialogo de opcoes ou
    // metadados do pendente): o download reutiliza-o com
    // --load-info-json em vez de extrair outra vez. Era essa
    // segunda extraccao (mais a da letra) que prendia o
    // download em «A preparar».
    public volatile File infoFile;
    public volatile long infoAt;
    public volatile boolean metadataStarted;
    // Trecho de live: prioridade e iniciar o download;
    // metadados (titulo/capa/tamanho) so arrancam em
    // paralelo DEPOIS do primeiro byte. Antes a thread
    // de metadados nascia ao enfileirar e extraia/
    // sondava a competir com o arranque dos segmentos.
    public volatile Runnable metadataStarter;
    // Para o relatorio de erro (ErrorReport): a primeira
    // falha explica mais do que a da ultima tentativa.
    public volatile Exception firstError;
    private final StringBuilder phases = new StringBuilder();
    public void addPhase(String phase, long ms) {
        synchronized (phases) {
            if (phases.length() > 600) return;
            if (phases.length() > 0) phases.append(", ");
            phases.append(phase).append(' ')
                    .append(ms / 1000).append(" s");
        }
    }
    public String phases() {
        synchronized (phases) {
            return phases.toString();
        }
    }
    private volatile boolean metadataStarterRan;
    public void startDeferredMetadata() {
        Runnable starter;
        synchronized (this) {
            if (metadataStarterRan) return;
            metadataStarterRan = true;
            starter = metadataStarter;
            metadataStarter = null;
        }
        if (starter != null) starter.run();
    }
    public volatile boolean thumbStarted;
    // Thread/URL da capa HQ: no «A guardar» espera-se por
    // ela (pouco) para embutir a capa no audio final.
    public volatile Thread thumbThread;
    public volatile String thumbUrl;
    // Format_ids exactos escolhidos no dialogo (ex.: "137+140"
    // ou "22"): o download usa ESTES formatos, os mesmos cujo
    // tamanho o dialogo mostrou. Sem isto o yt-dlp escolhia
    // por outro criterio (bv*+ba) e o final vinha diferente
    // do dialogo (ex.: 80 MB -> 54 MB).
    public volatile String formatSelector;
    // Tamanho exacto dos formatos escolhidos (dialogo ou
    // seleccao dos metadados): o detalhe nos Recentes mostra
    // ESTE numero durante o download; metadados tardios nao
    // o podem sobrescrever com outra seleccao. 0 = incerto,
    // nao se mostra tamanho ate ao final.
    public volatile long knownSize;
    // Dados ja carregados / tamanho final mostrados junto a
    // percentagem: «45,20 MB / 96,76 MB». downloadedBytes e
    // real (nativo: bytes escritos; yt-dlp: percentagem da
    // faixa x total da linha, somando as faixas concluidas).
    // totalBytes so quando exacto (soma dos filesize nativos);
    // senao manda knownSize. Sem final exacto mostra-se so o
    // carregado. Pausado mantem estes valores.
    public volatile long downloadedBytes;
    public volatile long totalBytes;
    public volatile long trackBaseBytes;
    public volatile long trackTotalBytes;
    public volatile String trackName;
    public final java.util.concurrent.CountDownLatch metadataDone =
            new java.util.concurrent.CountDownLatch(1);
}
