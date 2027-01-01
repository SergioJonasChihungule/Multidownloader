package com.sergio.multidownload.download.fetch;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.fetch.SizeProbe;

import com.sergio.multidownload.download.fetch.SizeFetcher;


import com.sergio.multidownload.download.engine.StoragePaths;

import com.sergio.multidownload.download.engine.YtDlpService;

import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.services.CookieHelper;
import com.sergio.multidownload.utils.FileUtils;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.utils.PlainText;
import com.sergio.multidownload.utils.ThumbnailUtils;
import com.sergio.multidownload.utils.UrlUtils;
import com.sergio.multidownload.utils.Watchdog;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import java.io.File;
import java.io.FileWriter;

/** Metadados e capas em paralelo com o download. Extraido de YtDlpService sem mudar comportamento. */
public final class MetadataFetcher {
    private final YtDlpService s;

    public MetadataFetcher(YtDlpService s) {
        this.s = s;
    }

    public static boolean infoHasSubtitles(File infoFile) {
        try {
            String text = new String(java.nio.file.Files
                    .readAllBytes(infoFile.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            org.json.JSONObject info = new org.json.JSONObject(text);
            org.json.JSONObject subs = info.optJSONObject("subtitles");
            org.json.JSONObject auto =
                    info.optJSONObject("automatic_captions");
            return (subs != null && subs.length() > 0)
                    || (auto != null && auto.length() > 0);
        } catch (Exception e) {
            return true;
        }
    }

    public File usableInfo(DownloadJob job) {
        File f = job.infoFile;
        if (f != null && f.isFile() && f.length() > 0
                && System.currentTimeMillis() - job.infoAt
                        < SizeFetcher.INFO_MAX_AGE_MS) {
            return f;
        }
        return null;
    }

    /** Info morta (403/expirada) nao se reutiliza: nem neste job
     *  nem no cache do dialogo para o proximo download do link. */
    public void invalidateInfo(DownloadJob job) {
        job.infoFile = null;
        job.infoAt = 0;
        String key = UrlUtils.canonicalSizesKey(job.url);
        if (key != null && key.equals(SizeFetcher.cachedInfoKey)) {
            synchronized (SizeFetcher.INFO_CACHE_LOCK) {
                if (key.equals(SizeFetcher.cachedInfoKey)) {
                    SizeFetcher.cachedInfoKey = null;
                    SizeFetcher.cachedInfoAt = 0;
                    new File(s.getCacheDir(),
                            "vd-info-cache.json").delete();
                }
            }
        }
    }

    /** Re-extraccao fresca: invalida a info antiga primeiro (se a
     *  nova extraccao falhar, nao se volta aos URLs mortos) e
     *  escreve info.json novo na mesma pasta, parciais intactos. */
    public File refreshInfoFresh(DownloadJob job) {
        invalidateInfo(job);
        // Selector exacto de outra extraccao/cliente nao prende
        // a re-extraccao: se os ids nao existirem nos formatos
        // novos, fetchMetadata larga-o e fixa um novo.
        try {
            fetchMetadata(job, true,
                    CookieHelper.sessionCookies(job.url) != null);
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        return usableInfo(job);
    }

    // Título/capa/duração/tamanho nos Recentes desde o início, em
    // paralelo: bloquear o download à espera disto era o atraso nos
    // 0% de que o Sérgio se queixou.
    private static boolean hasFormats(
            org.json.JSONObject info) {
        org.json.JSONArray formats = info == null ? null
                : info.optJSONArray("formats");
        return formats != null && formats.length() > 0;
    }

    private static boolean selectorPresent(
            org.json.JSONObject info, String selector) {
        if (selector == null || selector.isEmpty()) return true;
        org.json.JSONArray formats = info == null ? null
                : info.optJSONArray("formats");
        if (formats == null) return false;
        for (String id : selector.split("\\+")) {
            boolean found = false;
            for (int i = 0; i < formats.length(); i++) {
                org.json.JSONObject f = formats.optJSONObject(i);
                if (f != null && id.equals(
                        SizeProbe.formatId(f))) {
                    found = true;
                    break;
                }
            }
            if (!found) return false;
        }
        return true;
    }

    public void fetchMetadata(DownloadJob job) {
        fetchMetadata(job, false);
    }

    public void fetchMetadata(DownloadJob job, boolean forceExtract) {
        fetchMetadata(job, forceExtract, false);
    }

    public void fetchMetadata(DownloadJob job, boolean forceExtract,
                               boolean preferCookies) {
        String url = job.url;
        File cookieFile = job.cookieFile;
        long downloadId = job.downloadId;
        boolean audioOnly = job.audioOnly;
        int maxHeight = job.maxHeight;
        File dir = job.dir;
        if (YtDlpService.cancelledTokens.contains(job.token)) return;
        try {
            String out = null;
            long infoSourceAt = 0;
            // Extraccao do dialogo ainda fresca para este link:
            // ler dela em vez de extrair outra vez. (No retomar
            // apos reinicio forceExtract=true: URLs novos.)
            if (!forceExtract
                    && UrlUtils.canonicalSizesKey(url).equals(SizeFetcher.cachedInfoKey)
                    && System.currentTimeMillis() - SizeFetcher.cachedInfoAt
                            < SizeFetcher.INFO_MAX_AGE_MS) {
                synchronized (SizeFetcher.INFO_CACHE_LOCK) {
                    File src = new File(s.getCacheDir(),
                            "vd-info-cache.json");
                    if (src.isFile() && src.length() > 0) {
                        out = new String(java.nio.file.Files
                                .readAllBytes(src.toPath()),
                                java.nio.charset.StandardCharsets.UTF_8);
                        infoSourceAt = SizeFetcher.cachedInfoAt;
                    }
                }
            }
            if (out == null) {
                // YouTube anonimo primeiro (visionos): cookies
                // forcavam cliente lento/desafio JS tambem nos
                // metadados. So se falhar e que se repete com a
                // sessao (video privado/idade).
                boolean yt = UrlUtils.isYouTubeUrl(url);
                // Depois de um 403, extrair outra vez anonimo
                // (visionos) devolve URLs igualmente recusados:
                // preferCookies vai directo ao cliente por
                // omissao COM a sessao.
                if (preferCookies) s.refreshJobCookies(job);
                cookieFile = job.cookieFile;
                for (int attempt = 0; attempt < 2 && out == null;
                        attempt++) {
                    boolean withCookies = cookieFile != null
                            && (!yt || attempt == 1 || preferCookies);
                    if (attempt == 1 && !withCookies) break;
                    if (attempt == 1 && preferCookies
                            && cookieFile != null) break;
                    YoutubeDLRequest info = new YoutubeDLRequest(url);
                    info.addOption("--no-playlist");
                    info.addOption("--dump-single-json");
                    info.addOption("--no-warnings");
                    info.addOption("--no-check-formats");
                    if (yt && attempt == 0 && !preferCookies) {
                        info.addOption("--extractor-args",
                                "youtube:player_client=visionos");
                    }
                    info.addOption("--socket-timeout", "5");
                    info.addOption("--retries", "0");
                    info.addOption("--extractor-retries", "0");
                    if (withCookies) {
                        info.addOption("--cookies",
                                cookieFile.getAbsolutePath());
                    }
                    boolean slot = false;
                    boolean lost = false;
                    int network = s.network.changes();
                    try {
                        long slotWait = System.currentTimeMillis();
                        while (!slot) {
                            if (YtDlpService.cancelledTokens.contains(job.token)) {
                                return;
                            }
                            slot = SizeFetcher.METADATA_SLOTS.tryAcquire(200,
                                    java.util.concurrent.TimeUnit
                                            .MILLISECONDS);
                            // DownloadJob ja activo nao fica atras das
                            // extraccoes dos pendentes: passado 1 s
                            // sem lugar, extrai na mesma (o
                            // download esta a espera disto).
                            if (!slot && job.slotHeld
                                    && System.currentTimeMillis()
                                            - slotWait > 1000) {
                                break;
                            }
                        }
                        Watchdog.watchdog("vd-info-" + downloadId + "-"
                                + job.seq, 25000);
                        out = YoutubeDL.getInstance()
                                .execute(info,
                                        "vd-info-" + downloadId + "-"
                                                + job.seq,
                                        null).getOut();
                    } catch (Exception extractFail) {
                        if (YtDlpService.cancelledTokens.contains(job.token)) {
                            return;
                        }
                        out = null;
                        lost = s.network.metadataLost(job,
                                extractFail, network);
                    } finally {
                        if (slot) SizeFetcher.METADATA_SLOTS.release();
                    }
                    if (lost) {
                        // Sem rede: a mesma tentativa outra vez
                        // quando ela voltar.
                        s.network.waitForMetadata(job);
                        attempt--;
                    }
                }
                if (out == null) {
                    out = PageStream.extract(s, url, "vd-info-"
                            + downloadId + "-" + job.seq);
                }
                if (out == null) return;
            }
            // LiveClip do Facebook: os metadados adiados
            // extraem em paralelo com a reserva e escreviam
            // por cima da extraccao do dialogo mesmo quando
            // a nova vinha sem formatos ou sem os ids
            // exactos escolhidos -- a reserva carregava essa
            // info com o selector do dialogo e o yt-dlp
            // respondia «Requested format is not available»
            // em todos os retries (o generico tambem, sem
            // formatos nenhuns). Extraccao nova pior que a
            // do dialogo nao a substitui; so a forcada
            // (403/URLs mortos) manda sempre.
            if (!forceExtract && job.isClip()
                    && UrlUtils.facebookVideoId(url) != null
                    && job.infoFile != null
                    && job.infoFile.isFile()) {
                try {
                    org.json.JSONObject fresh =
                            new org.json.JSONObject(out);
                    String existingText = new String(
                            java.nio.file.Files.readAllBytes(
                                    job.infoFile.toPath()),
                            java.nio.charset.StandardCharsets.UTF_8);
                    org.json.JSONObject existing =
                            new org.json.JSONObject(existingText);
                    if (hasFormats(existing)
                            && (!hasFormats(fresh)
                                    || (selectorPresent(existing,
                                                    job.formatSelector)
                                            && !selectorPresent(fresh,
                                                    job.formatSelector)))) {
                        android.util.Log.i("MultiDownloader",
                                "metadados sem formatos/ids da "
                                        + "live, mantida extraccao "
                                        + "do dialogo");
                        out = existingText;
                        infoSourceAt = job.infoAt;
                    }
                } catch (Exception ignored) {
                    Quiet.note(ignored);
                }
            }
            org.json.JSONObject json = new org.json.JSONObject(out);
            // O nome do ficheiro e o artista saem daqui.
            if (PlainText.fix(json)) out = json.toString();
            // Guardar a extraccao para o download a reutilizar.
            try {
                File tmp = new File(dir, "info.json.tmp");
                try (java.io.FileWriter w = new java.io.FileWriter(tmp)) {
                    w.write(out);
                }
                File dest = new File(dir, "info.json");
                FileUtils.renameOrCopy(tmp, dest);
                job.infoFile = dest;
                job.infoAt = infoSourceAt > 0 ? infoSourceAt
                        : System.currentTimeMillis();
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
            com.sergio.multidownload.download.clip
                    .LiveStreamCache.remember(
                            UrlUtils.canonicalSizesKey(url), json);
            String title = json.optString("title", "");
            // Execucao antiga/cancelada (Repetir reutiliza o id) nao
            // escreve titulo/detalhe nem arranca letra por cima da
            // nova; duracao/capa do mesmo link podem na mesma entrar.
            boolean current = YtDlpService.currentJobs.get(downloadId) == job.token
                    && !YtDlpService.cancelledTokens.contains(job.token);
            if (current && !title.isEmpty()) {
                YtDlpService.titles.put(downloadId, title);
                DownloadStore.updateMetadataTitle(s, downloadId,
                        title, null);
            }
            long duration = json.optLong("duration", 0);
            if (duration > 0) job.metadataDuration = duration;
            if (duration > 0) {
                DownloadStore.setDuration(s, downloadId,
                        job.isClip()
                                ? Math.max(1, Math.round(
                                        job.clipDurationMs() / 1000.0))
                                : duration);
            }
            if (current && audioOnly && !job.isClip() && !title.isEmpty()
                    && job.lrclibThread == null) {
                // Letra sincronizada do LRCLIB em paralelo com o
                // download: se o YouTube recusar as legendas (429),
                // esta ja esta pronta no «A guardar».
                String artist = json.optString("artist", "");
                if (artist.isEmpty()) {
                    artist = json.optString("creator", "");
                }
                if (artist.isEmpty()) {
                    artist = json.optString("uploader", "")
                            .replaceAll("(?i)\\s*-\\s*Topic$", "");
                }
                String track = json.optString("track", "");
                final long dur = duration;
                final String artistFinal = artist;
                final String trackFinal = track;
                Thread lrclib = new Thread(() -> s.lyrics().fetchLrclib(dir, title,
                        artistFinal, trackFinal, dur));
                job.lrclibThread = lrclib;
                lrclib.start();
            }
            long size = 0;
            org.json.JSONArray formats = json.optJSONArray("formats");
            // Mesma escolha do dialogo/download: progressivo MP4
            // se nao perder altura, senao video-only MP4 + M4A;
            // so sem MP4 o melhor generico + melhor audio. E so
            // filesize real: filesize_approx inflacionava o
            // tamanho nos Recentes e corrigia no fim.
            org.json.JSONObject prog = null, vo = null, generic = null;
            org.json.JSONObject m4a = null, bestAudioF = null;
            int progH = -1, voH = -1, genericH = -1;
            double progTbr = -1, voTbr = -1, genericTbr = -1;
            double m4aTbr = -1, bestAudioTbr = -1;
            if (formats != null) {
                for (int i = 0; i < formats.length(); i++) {
                    org.json.JSONObject f = formats.optJSONObject(i);
                    if (f == null) continue;
                    String vc = f.optString("vcodec", "none");
                    String ac = f.optString("acodec", "none");
                    String ext = f.optString("ext", "");
                    int h = f.optInt("height", 0);
                    double tbr = f.optDouble("tbr", 0);
                    boolean direct = f.optString("url", "")
                            .startsWith("http")
                            && !f.optString("protocol", "")
                                    .contains("m3u8");
                    if (!"none".equals(vc) && h > 0 && h <= maxHeight) {
                        if (h > genericH || (h == genericH
                                && tbr > genericTbr)) {
                            genericH = h; genericTbr = tbr; generic = f;
                        }
                        if ("mp4".equals(ext) && direct) {
                            if ("none".equals(ac)) {
                                if (h > voH || (h == voH
                                        && tbr > voTbr)) {
                                    voH = h; voTbr = tbr; vo = f;
                                }
                            } else if (h > progH || (h == progH
                                    && tbr > progTbr)) {
                                progH = h; progTbr = tbr; prog = f;
                            }
                        }
                    }
                    if ("none".equals(vc) && !"none".equals(ac)) {
                        if (tbr > bestAudioTbr) {
                            bestAudioTbr = tbr; bestAudioF = f;
                        }
                        if ("m4a".equals(ext) && direct
                                && tbr > m4aTbr) {
                            m4aTbr = tbr; m4a = f;
                        }
                    }
                }
            }
            // Formatos cujo tamanho se mostra = formatos que o
            // download vai usar. Com escolha do dialogo
            // (formatSelector), sao esses format_ids nesta
            // extraccao; sem escolha, a seleccao generica daqui
            // (progressivo MP4 se nao perder altura, senao
            // video-only MP4 + M4A, como o nativo) fica FIXA em
            // job.formatSelector para o download nao re-escolher
            // por outro criterio (o yt-dlp generico prefere
            // video-only+audio e dava 76,4 MB onde os metadados
            // mostravam o progressivo de 92,1 MB).
            java.util.List<org.json.JSONObject> chosen =
                    new java.util.ArrayList<>();
            boolean selectorChanged = false;
            if (job.formatSelector != null
                    && !job.formatSelector.isEmpty()
                    && formats != null) {
                // Re-extraccao depois do reinicio: se os
                // format_ids guardados ja nao existem nesta
                // extraccao, largar o selector e deixar a
                // seleccao generica abaixo fixar um novo, em
                // vez de insistir em ids mortos.
                for (String id : job.formatSelector.split("\\+")) {
                    boolean found = false;
                    for (int i = 0; i < formats.length(); i++) {
                        org.json.JSONObject f =
                                formats.optJSONObject(i);
                        if (f != null && id.equals(SizeProbe.formatId(f))) {
                            found = true;
                            break;
                        }
                    }
                    if (!found) {
                        job.formatSelector = null;
                        selectorChanged = true;
                        break;
                    }
                }
            }
            if (job.formatSelector != null
                    && !job.formatSelector.isEmpty()) {
                for (String id : job.formatSelector.split("\\+")) {
                    org.json.JSONObject found = null;
                    if (formats != null) {
                        for (int i = 0; i < formats.length(); i++) {
                            org.json.JSONObject f =
                                    formats.optJSONObject(i);
                            if (f != null
                                    && id.equals(SizeProbe.formatId(f))) {
                                found = f;
                                break;
                            }
                        }
                    }
                    if (found == null) {
                        chosen.clear();
                        break;
                    }
                    chosen.add(found);
                }
            } else if (audioOnly && !job.mp3) {
                org.json.JSONObject audioF = m4a != null
                        ? m4a : bestAudioF;
                if (audioF != null) {
                    chosen.add(audioF);
                    job.formatSelector = SizeProbe.formatId(audioF);
                }
            } else if (!audioOnly) {
                if (prog != null && (vo == null || progH >= voH)) {
                    chosen.add(prog);
                    job.formatSelector = SizeProbe.exactSelector(prog, true,
                            null);
                } else if (vo != null
                        && (m4a != null || bestAudioF != null)) {
                    org.json.JSONObject audioF = m4a != null
                            ? m4a : bestAudioF;
                    chosen.add(vo);
                    chosen.add(audioF);
                    job.formatSelector = SizeProbe.exactSelector(vo, false,
                            audioF);
                } else if (generic != null) {
                    boolean hasAudio = !"none".equals(
                            generic.optString("acodec", "none"));
                    chosen.add(generic);
                    if (!hasAudio && bestAudioF != null) {
                        chosen.add(bestAudioF);
                    }
                    job.formatSelector = SizeProbe.exactSelector(generic,
                            hasAudio, bestAudioF);
                }
            }
            if (job.isClip() && !job.mp3 && duration > 0
                    && !job.liveExpectedEstimate
                    && !chosen.isEmpty()) {
                // Final esperado do trecho, para a linha
                // d_size/f_size · velocidade · faltam ~ETA:
                // proporcao do inteiro exacto; sem exacto de
                // todas as partes, proporcao do
                // filesize_approx, e sem esse, tbr x duracao
                // do trecho. So alimenta clipExpectedBytes
                // (esperado), nunca knownSize/detalhe: sem
                // isto o trecho ficava sem /final nem ETA
                // sempre que a sonda exacta falhava.
                long clipSeconds = Math.max(1, Math.round(
                        job.clipDurationMs() / 1000.0));
                long[] parts = SizeProbe.probeExactSizes(chosen);
                long sum = 0;
                boolean exact = true;
                for (long part : parts) {
                    if (part <= 0) exact = false;
                    sum += part;
                }
                if (exact && sum > 0) {
                    job.clipExpectedBytes = Math.max(1,
                            sum * clipSeconds / duration);
                } else {
                    long approx = 0;
                    boolean approxAll = true;
                    double tbrKbps = 0;
                    for (org.json.JSONObject f : chosen) {
                        long a = f.optLong("filesize_approx", 0);
                        if (a <= 0) approxAll = false;
                        approx += a;
                        double tbr = f.optDouble("tbr", 0);
                        if (tbr <= 0) {
                            tbr = f.optDouble("vbr", 0)
                                    + f.optDouble("abr", 0);
                        }
                        if (tbr > 0) tbrKbps += tbr;
                    }
                    if (approxAll && approx > 0) {
                        job.clipExpectedBytes = Math.max(1,
                                approx * clipSeconds / duration);
                    } else if (tbrKbps > 0) {
                        job.clipExpectedBytes = Math.max(1,
                                Math.round(tbrKbps * 1000.0 / 8.0
                                        * clipSeconds));
                    }
                }
            }
            if (job.isClip()) {
                // Trecho: so o MP3 tem tamanho no detalhe
                // (duracao do trecho + capa/tag); video/audio
                // ficam sem numero no detalhe ate ao ficheiro
                // final, nunca o do inteiro — o esperado do
                // progresso vai em clipExpectedBytes, acima.
                if (job.mp3) {
                    String thumbForSize = ThumbnailUtils.bestThumbnail(json);
                    size = SizeProbe.mp3FinalSize(
                            Math.max(1, Math.round(
                                    job.clipDurationMs() / 1000.0)),
                            thumbForSize,
                            SizeProbe.probeUrlSize(thumbForSize));
                    if (size > 0 && !job.liveExpectedEstimate) {
                        job.clipExpectedBytes = size;
                    }
                }
            } else if (audioOnly && job.mp3) {
                // MP3 192 kbps + capa embutida sondada + tag,
                // igual ao dialogo (mp3FinalSize).
                String thumbForSize = ThumbnailUtils.bestThumbnail(json);
                size = SizeProbe.mp3FinalSize(duration, thumbForSize,
                        SizeProbe.probeUrlSize(thumbForSize));
            } else if (!chosen.isEmpty()) {
                // So filesize real ou sonda Range exacta de cada
                // parte; nunca filesize_approx nem estimativa por
                // duracao. Parte incerta = sem tamanho mostrado.
                long[] parts = SizeProbe.probeExactSizes(chosen);
                long sum = 0;
                boolean exact = true;
                for (long part : parts) {
                    if (part <= 0) exact = false;
                    sum += part;
                }
                size = exact ? sum : 0;
                if (audioOnly && size > 0) {
                    // + capa HQ embutida e tag (AudioTagger):
                    // o final guardado inclui-as.
                    long cover = SizeProbe.probeUrlSize(ThumbnailUtils.bestThumbnail(json));
                    if (cover > 0) size += cover + 1024L;
                }
            }
            // Tamanho ja conhecido da escolha do dialogo manda:
            // metadados tardios nao o sobrescrevem (nem o apagam
            // ao escrever so a duracao).
            // Selector mudou na re-extraccao: o tamanho antigo
            // era de outros formatos, manda o novo exacto (ou
            // nenhum, se incerto).
            if (selectorChanged) job.knownSize = size;
            long sizeToShow = job.knownSize > 0
                    ? job.knownSize : size;
            if (sizeToShow > 0) job.knownSize = sizeToShow;
            // Metadados do trecho de live chegam depois do
            // primeiro byte e podem acabar depois de
            // guardado: nunca reescrever o detalhe final
            // com «a obter tamanho...».
            if (current && !job.notificationTerminal) {
                long effDuration = job.isClip()
                        ? Math.max(1, Math.round(
                                job.clipDurationMs() / 1000.0))
                        : duration > 0 ? duration
                                : job.knownDuration;
                // Sem tamanho exacto ainda: «a obter tamanho...»
                // em vez de omitir («Audio \u00b7 6:21»). Com
                // tamanho, «Audio \u00b7 7,45 MB \u00b7 6:21».
                String detail = (audioOnly ? "Áudio" : "Vídeo")
                        + (job.isClip() ? " · trecho "
                                        + FormatUtils.clipTimeLabel(job.clipStartMs)
                                        + "–"
                                        + FormatUtils.clipTimeLabel(job.clipEndMs)
                                : "")
                        + (sizeToShow > 0
                                ? " · " + FormatUtils.formatSize(sizeToShow)
                                : " · a obter tamanho...")
                        + (effDuration > 0
                                ? " · " + FormatUtils.formatDuration(effDuration)
                                : "");
                // Sem tocar em estado/progresso: já pode ir a meio.
                if (selectorChanged && sizeToShow <= 0) {
                    // Selector novo sem tamanho exacto: o numero
                    // antigo era de outros formatos, nao pode
                    // ficar (a guarda do setKnownMetadata
                    // mantinha-o contra o placeholder).
                    DownloadStore.update(s, downloadId, null, -1,
                            null, detail);
                } else {
                    DownloadStore.setKnownMetadata(s, downloadId,
                            null, effDuration, detail);
                }
            }
            String thumbUrl = ThumbnailUtils.bestThumbnail(json);
            if (!thumbUrl.isEmpty()) job.thumbUrl = thumbUrl;
            if (!thumbUrl.isEmpty() && !job.thumbStarted) {
                job.thumbStarted = true;
                // Capa fora do caminho: maxres lenta (timeouts
                // 5+5 s por candidato) nao segura metadados nem
                // o download que espera por eles.
                job.thumbThread = new Thread(
                        () -> downloadThumb(thumbUrl, downloadId));
                job.thumbThread.start();
            }
        } catch (Exception ignored) {
            // Sem metadados: o download continua na mesma.
            Quiet.note(ignored);
        }
    }

    public void downloadThumb(String thumbUrl, long downloadId) {
        if (!StoragePaths.hasAccess()) return;
        java.util.List<String> candidates = ThumbnailUtils.thumbCandidates(thumbUrl);
        for (int i = 0; i < candidates.size(); i++) {
            java.net.HttpURLConnection conn = null;
            try {
                conn = (java.net.HttpURLConnection)
                        new java.net.URL(candidates.get(i)).openConnection();
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                if (conn.getResponseCode()
                        != java.net.HttpURLConnection.HTTP_OK) continue;
                byte[] data;
                try (java.io.InputStream in = conn.getInputStream();
                     java.io.ByteArrayOutputStream out =
                             new java.io.ByteArrayOutputStream()) {
                    byte[] buffer = new byte[65536]; int read;
                    while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
                    data = out.toByteArray();
                }
                if (data.length == 0) continue;
                long area = FileUtils.imageArea(data);
                if (area <= 0) continue;
                if (i < candidates.size() - 1 && area <= 120L * 90L) continue;
                File thumbs = StoragePaths.ensurePrivateSubdir(StoragePaths.thumbsDir());
                File dest = new File(thumbs, downloadId + ".jpg");
                java.nio.file.Files.write(dest.toPath(), data);
                if (dest.length() > 0) {
                    DownloadStore.setThumb(s, downloadId, dest.getAbsolutePath());
                    return;
                }
            } catch (Exception ignored) {
                Quiet.note(ignored);
            } finally { if (conn != null) conn.disconnect(); }
        }
    }

    /** Capa com timeouts curtos (3 s/candidato). */
    public void downloadThumbFast(String thumbUrl, long downloadId) {
        if (!StoragePaths.hasAccess()) return;
        java.util.List<String> candidates = ThumbnailUtils.thumbCandidates(thumbUrl);
        for (int i = 0; i < candidates.size(); i++) {
            java.net.HttpURLConnection conn = null;
            try {
                conn = (java.net.HttpURLConnection)
                        new java.net.URL(candidates.get(i)).openConnection();
                conn.setConnectTimeout(3000);
                conn.setReadTimeout(3000);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                if (conn.getResponseCode()
                        != java.net.HttpURLConnection.HTTP_OK) continue;
                byte[] data;
                try (java.io.InputStream in = conn.getInputStream();
                     java.io.ByteArrayOutputStream out =
                             new java.io.ByteArrayOutputStream()) {
                    byte[] buffer = new byte[65536]; int read;
                    while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
                    data = out.toByteArray();
                }
                if (data.length == 0) continue;
                long area = FileUtils.imageArea(data);
                if (area <= 0) continue;
                if (i < candidates.size() - 1 && area <= 120L * 90L) continue;
                File thumbs = StoragePaths.ensurePrivateSubdir(StoragePaths.thumbsDir());
                File dest = new File(thumbs, downloadId + ".jpg");
                java.nio.file.Files.write(dest.toPath(), data);
                if (dest.length() > 0) {
                    DownloadStore.setThumb(s, downloadId, dest.getAbsolutePath());
                    return;
                }
            } catch (Exception ignored) {
                Quiet.note(ignored);
            } finally { if (conn != null) conn.disconnect(); }
        }
    }
}
