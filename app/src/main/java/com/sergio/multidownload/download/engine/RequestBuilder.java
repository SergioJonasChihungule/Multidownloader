package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.download.engine.YtDlpService;

import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.utils.UrlUtils;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import java.io.File;

/** Construcao dos pedidos yt-dlp (formatos/trecho). Extraido de YtDlpService sem mudar comportamento. */
public final class RequestBuilder {
    private final YtDlpService s;

    public RequestBuilder(YtDlpService s) {
        this.s = s;
    }

    public YoutubeDLRequest buildRequest(String url, File dir,
                                          boolean audioOnly, int maxHeight,
                                          File infoFile) {
        return buildRequest(url, dir, audioOnly, maxHeight, infoFile,
                true, false);
    }

    public YoutubeDLRequest buildRequest(String url, File dir,
                                          boolean audioOnly, int maxHeight,
                                          File infoFile, boolean fast) {
        return buildRequest(url, dir, audioOnly, maxHeight, infoFile,
                fast, false);
    }

    public YoutubeDLRequest buildRequest(String url, File dir,
                                          boolean audioOnly, int maxHeight,
                                          File infoFile, boolean fast,
                                          boolean mp3) {
        return buildRequest(url, dir, audioOnly, maxHeight, infoFile,
                fast, mp3, null);
    }

    public YoutubeDLRequest buildRequest(String url, File dir,
                                          boolean audioOnly, int maxHeight,
                                          File infoFile, boolean fast,
                                          boolean mp3,
                                          String formatSelector) {
        return buildRequest(url, dir, audioOnly, maxHeight, infoFile,
                fast, mp3, formatSelector, -1);
    }

    public YoutubeDLRequest buildRequest(String url, File dir,
                                          boolean audioOnly, int maxHeight,
                                          File infoFile, boolean fast,
                                          boolean mp3,
                                          String formatSelector,
                                          long downloadId) {
        return buildRequest(url, dir, audioOnly, maxHeight,
                infoFile, fast, mp3, formatSelector, downloadId,
                false);
    }

    public YoutubeDLRequest buildRequest(String url, File dir,
                                          boolean audioOnly, int maxHeight,
                                          File infoFile, boolean fast,
                                          boolean mp3,
                                          String formatSelector,
                                          long downloadId,
                                          boolean safeMode) {
        // Com JSON ja extraido nao vai URL: o yt-dlp descarrega
        // directamente dos formatos guardados, sem nova extraccao.
        YoutubeDLRequest request = infoFile != null
                ? new YoutubeDLRequest(
                        java.util.Collections.<String>emptyList())
                : new YoutubeDLRequest(url);
        if (infoFile != null) {
            request.addOption("--load-info-json",
                    infoFile.getAbsolutePath());
        }
        request.addOption("--no-playlist");
        request.addOption("--no-check-formats");
        // Continuar parciais .part: retomar depois de pausa sem
        // SIGSTOP (processo morto) nao recomeca do zero.
        request.addOption("--continue");
        if (fast && infoFile == null && UrlUtils.isYouTubeUrl(url)) {
            // Cliente visionos: sem desafio JS (EJS/QuickJS) do
            // cliente por omissao, que custa 10-16 s por extraccao.
            // Se falhar, o retry usa o cliente por omissao.
            request.addOption("--extractor-args",
                    "youtube:player_client=visionos");
        }
        // Titulos com / \ : * ? etc. nunca podem virar caminho/
        // subpastas no output template.
        request.addOption("--windows-filenames");
        if (safeMode) {
            // Retry depois de «I/O operation on closed file»:
            // um fragmento de cada vez e sem blocos HTTP, para
            // nao repetir a corrida que fechou o ficheiro.
            request.addOption("--concurrent-fragments", "1");
        } else {
            // Fragmentos a dividir pelos downloads activos:
            // o processo yt-dlp nao passa na porta global de
            // ligacoes, por isso 8 fragmentos x varios
            // downloads era a mesma contencao (ver
            // ConnectionGate). Sozinho continua 8. O divisor
            // fica 12 e nao MAX_CONNECTIONS (20): as 8
            // licencas extra da porta sao para ligacoes
            // ritmadas da live, nao para fragmentos normais.
            int active = 0;
            for (com.sergio.multidownload.models.DownloadJob j
                    : YtDlpService.jobsById.values()) {
                if (!j.paused && !j.dormantPaused) active++;
            }
            int fragments = Math.max(2, Math.min(8,
                    12 / Math.max(1, active)));
            request.addOption("--concurrent-fragments",
                    String.valueOf(fragments));
            // Blocos HTTP de 1 MB (eram 10M): uma ligacao
            // estrangulada a 0,2 MB/s ficava presa ao mesmo
            // bloco ~50 s sem melhorar; blocos curtos renovam
            // a ligacao depressa. Abaixo de 50 KB/s o yt-dlp
            // assume estrangulamento e re-extrai URLs novos
            // (--throttled-rate), em vez de arrastar ate ao fim.
            request.addOption("--http-chunk-size", "256K");
            request.addOption("--throttled-rate", "100K");
        }
        request.addOption("--socket-timeout", "10");
        request.addOption("--retries", "3");
        request.addOption("--fragment-retries", "3");
        if (audioOnly && mp3) {
            // MP3 192K com conversao rapida (nivel 7; 0 era o
            // mais lento), capa e metadados embutidos.
            request.addOption("-f", "ba/b");
            request.addOption("-x");
            request.addOption("--audio-format", "mp3");
            request.addOption("--audio-quality", "192K");
            request.addOption("--postprocessor-args",
                    "ExtractAudio:-compression_level 7 -threads 0");
            request.addOption("--embed-thumbnail");
            request.addOption("--add-metadata");
        } else if (audioOnly) {
            // M4A sem conversao: prefere a faixa m4a/aac original
            // (copia directa, sem recodificar); so converte se a
            // fonte nao tiver m4a. Com selector do dialogo, e
            // exactamente a faixa cujo tamanho foi mostrado.
            request.addOption("-f", formatSelector != null
                    && !formatSelector.isEmpty()
                    ? formatSelector : "ba[ext=m4a]/ba/b");
            request.addOption("-x");
            request.addOption("--audio-format", "m4a");
            request.addOption("--embed-thumbnail");
            request.addOption("--add-metadata");
        } else {
            // Com selector do dialogo: exactamente os formatos
            // cujo tamanho foi mostrado (progressivo sozinho ou
            // video-only+audio somados). Sem selector, MP4+M4A
            // primeiro como o nativo/dialogo; bv (video-only) e
            // nao bv* (que podia apanhar um progressivo e somar
            // outra faixa de audio por cima).
            if (formatSelector != null && !formatSelector.isEmpty()) {
                request.addOption("-f", formatSelector);
            } else {
                request.addOption("-f", "bv[ext=mp4][height<=" + maxHeight
                        + "]+ba[ext=m4a]/b[ext=mp4][height<=" + maxHeight
                        + "]/bv[height<=" + maxHeight
                        + "]+ba/b[height<=" + maxHeight + "]/b");
            }
            request.addOption("--merge-output-format", "mp4");
        }
        // Video com capa ja nos Recentes: nao descarregar nem
        // converter outra vez (audio precisa dela para embutir).
        boolean haveThumb = new File(StoragePaths.thumbsDir(),
                downloadId + ".jpg").isFile();
        if (audioOnly || !haveThumb) {
            request.addOption("--write-thumbnail");
            request.addOption("--convert-thumbnails", "jpg");
        }
        // Conversao da capa para JPG em alta qualidade
        // (q:v 2); ao embutir, jpegCover mantem a capa
        // inteira nas dimensoes originais, sem recorte.
        request.addOption("--postprocessor-args",
                "ThumbnailsConvertor:-q:v 2");
        request.addOption("-o", new File(dir,
                "%(title).80s.%(ext)s").getAbsolutePath());
        return request;
    }

    /** Selector de reserva do liveClip do Facebook, quando
     *  os format_ids exactos do dialogo ja nao existem na
     *  extraccao da reserva («Requested format is not
     *  available»): escolhe por qualidade, sem exigir
     *  ext/codec (os formatos DASH da live nem sempre sao
     *  mp4/m4a) e sem passar da altura escolhida. hd/sd
     *  progressivos sem resolucao so entram dentro do
     *  nominal deles (sd=360p, hd so a 1080p). */
    public static String liveClipFallbackSelector(
            DownloadJob job) {
        if (job.audioOnly) return "ba[ext=m4a]/ba/b";
        int h = Math.max(144, job.maxHeight);
        String selector = "bv[height<=" + h + "]+ba"
                + "/b[height<=" + h + "]"
                + "/bv*[height<=" + h + "]+ba";
        if (h >= 1080) selector += "/hd/sd";
        else if (h >= 360) selector += "/sd";
        return selector;
    }

    // Trecho: reserva yt-dlp/ffmpeg quando o trecho rapido
    // paralelo (ClipParallelDownloader) nao se aplica. Em video SEM --force-keyframes-at-cuts:
    // recodificar 90 s a 1080p no telemovel levava minutos sem
    // progresso («so a preparar»); sem ele o ffmpeg copia a
    // seccao (corte ao keyframe) e termina depressa. Em audio
    // a recodificacao e leve e mantem o corte exacto.
    public YoutubeDLRequest applyClip(YoutubeDLRequest request,
                                       DownloadJob job) {
        if (job != null && job.isClip()) {
            request.addOption("--download-sections",
                    "*" + FormatUtils.clipSeconds(job.clipStartMs)
                            + "-" + FormatUtils.clipSeconds(job.clipEndMs));
            if (job.audioOnly) {
                request.addOption("--force-keyframes-at-cuts");
            }
            // Seccao vai pelo ffmpeg (external downloader):
            // fragmentos/chunk HTTP nao se aplicam e so
            // confundiam o progresso.
            request.addOption("--concurrent-fragments", "1");
            request.addOption("--progress");
            request.addOption("--newline");
        }
        return request;
    }
}
