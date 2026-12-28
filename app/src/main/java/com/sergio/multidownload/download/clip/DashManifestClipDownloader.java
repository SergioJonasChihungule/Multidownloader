package com.sergio.multidownload.download.clip;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.download.engine.DownloadCancelledException;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.download.engine.YtDlpService;
import com.sergio.multidownload.models.DownloadJob;
import com.sergio.multidownload.utils.LiveInfo;
import com.sergio.multidownload.utils.ProgressUtils;
import com.sergio.multidownload.utils.UrlUtils;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** Trecho de live pelo manifesto DASH (ideia do
 *  DownloadService/DashManifest que o Sergio mandou):
 *  MPD SegmentTemplate+SegmentTimeline, segmentos do
 *  intervalo em hora real, init+segmentos inteiros em
 *  paralelo (6, 4 tentativas), junta por faixa e remuxa
 *  por copia com -copyts (audio/video alinhados).
 *
 *  Adaptado a fila dele: streaming para ficheiro em vez
 *  de byte[] em memoria, progresso pelos bytes reais sem
 *  contar a dobrar no retry, pausa sem gastar tentativa,
 *  cancelar, uma so notificacao, destino MultiDownloader
 *  (nunca Filmes/TrechoLive). E reserva: qualquer falha
 *  devolve false/lanca e o LiveClipDownloader segue para
 *  o HLS intacto; nunca entrega outro intervalo. */
final class DashManifestClipDownloader {
    private final YtDlpService s;

    DashManifestClipDownloader(YtDlpService s) {
        this.s = s;
    }

    /** Fase visivel do «A preparar», so liveClip do
     *  Facebook (esta via so corre em live; o id confirma
     *  a plataforma mesmo quando a reserva foi quem
     *  descobriu que era live). */
    private void phase(DownloadJob job, String phase) {
        if (UrlUtils.facebookVideoId(job.url) != null) {
            job.facebookLiveClip = true;
        }
        s.notifications.notifyPreparingPhase(job, phase);
    }

    private static final class PausedException
            extends Exception { }

    private static final class FatalHttpException
            extends java.io.IOException {
        FatalHttpException(int code) {
            super("HTTP " + code + " segmento DASH");
        }
    }

    private static final class TrackPlan {
        String init;
        final List<String> segments = new ArrayList<>();
        long bandwidth;
        Map<String, String> headers;
    }

    boolean tryDownload(DownloadJob job,
                        org.json.JSONObject info,
                        Runnable onFirstByte) throws Exception {
        if (!job.isClip() || !LiveInfo.isLive(info)) {
            return false;
        }
        double duration = info == null ? 0
                : info.optDouble("duration", 0);
        long elapsed = duration > 0 ? Math.round(duration)
                : LiveInfo.elapsedSec(info);
        return tryCandidates(job, info,
                LiveInfo.startEpochSec(info), elapsed,
                onFirstByte);
    }

    /** Info ja obtida no dialogo, com o inicio e o
     *  decorrido calculados por quem chama. */
    boolean tryDownload(DownloadJob job,
                        org.json.JSONObject info,
                        long startEpoch, long elapsedSec,
                        Runnable onFirstByte) throws Exception {
        if (!job.isClip() || info == null
                || !LiveInfo.isLive(info)) {
            return false;
        }
        return tryCandidates(job, info, startEpoch, elapsedSec,
                onFirstByte);
    }

    /** Ordem por primeiro byte (a base do prototipo
     *  dele: manifesto guardado lido ja no arranque,
     *  segmentos logo, zero rede antes deles):
     *  1) XML do manifesto ja buscado para a
     *     pre-visualizacao (LiveStreamCache);
     *  2) fragments ja listados no JSON do dialogo
     *     (zero rede; janela/qualidade validadas no
     *     plano, sem cobertura devolve false);
     *  3) so entao GET fresco aos manifestos candidatos
     *     (o Facebook as vezes responde com uma pagina
     *     web num endereco: experimenta todos ate um
     *     dar mesmo o MPD).
     *  Antes era o 3) primeiro, sequencial, com os
     *  fragments na mao: cada candidato ate 8 s a
     *  ligar + 15 s a ler (e sessao+anonimo a dobrar)
     *  antes do primeiro segmento -- o «A preparar»
     *  demorado do cliplive do Facebook. Ja houve
     *  bytes numa via: nao recomecar noutra. */
    private boolean tryCandidates(DownloadJob job,
                        org.json.JSONObject info,
                        long startEpoch, long elapsedSec,
                        Runnable onFirstByte) throws Exception {
        String title = info.optString("title", "");
        LiveStreamCache.Entry entry =
                LiveStreamCache.freshFor(job.url);
        if (entry != null && entry.manifestXml != null
                && LiveStreamCache.isFresh(
                        entry.manifestXmlAt)) {
            try {
                phase(job, "manifesto guardado");
                android.util.Log.i("MultiDownloader",
                        "trecho live manifesto guardado "
                                + "(pre-visualizacao), sem GET");
                if (tryDownloadManifestXml(job,
                        entry.manifestUrl,
                        entry.manifestHeaders,
                        entry.manifestXml, startEpoch,
                        elapsedSec, title, onFirstByte)) {
                    return true;
                }
            } catch (DownloadCancelledException ce) {
                throw ce;
            } catch (Exception e) {
                android.util.Log.i("MultiDownloader",
                        "trecho live manifesto guardado "
                                + "falhou, fragments: " + e);
            }
            if (job.downloadedBytes > 0) return false;
        }
        try {
            phase(job, "segmentos do diálogo");
            if (tryDownloadFragments(job, info, startEpoch,
                    elapsedSec, title, onFirstByte)) {
                return true;
            }
        } catch (DownloadCancelledException ce) {
            throw ce;
        } catch (Exception e) {
            if (job.downloadedBytes > 0) throw e;
            android.util.Log.i("MultiDownloader",
                    "trecho live fragments falhou, "
                            + "manifesto fresco: " + e);
        }
        if (job.downloadedBytes > 0) return false;
        List<String> manifests = findManifests(info);
        for (int i = 0; i < manifests.size(); i++) {
            String url = manifests.get(i);
            phase(job, "a pedir manifesto "
                    + (i + 1) + "/" + manifests.size());
            if (tryDownloadManifest(job, url, headersOf(info, url),
                    startEpoch, elapsedSec,
                    title, onFirstByte)) {
                return true;
            }
            // Ja houve bytes: nao recomecar noutro endereco.
            if (job.downloadedBytes > 0) return false;
        }
        return false;
    }

    /** Manifesto ja conhecido (cache do dialogo/pre-
     *  visualizacao, como o live.mpd guardado do prototipo
     *  dele): GET ao manifesto e segmentos logo, sem
     *  extraccao yt-dlp nenhuma antes do primeiro byte. */
    boolean tryDownloadManifest(DownloadJob job,
                        String manifestUrl,
                        Map<String, String> headers,
                        long startEpoch, long elapsedSec,
                        String infoTitle,
                        Runnable onFirstByte) throws Exception {
        if (!job.isClip() || manifestUrl == null) return false;
        // Manifesto do Facebook vem da sessao do dialogo:
        // pedi-lo sem o cookie da sessao devolvia recusa/
        // pagina de login, o parse morria antes do
        // primeiro byte e o trecho ficava preso em
        // «a preparar» na reserva lenta (captura dele).
        // Cookie so para host facebook.com -- nunca para
        // fbcdn/outros (headersFor filtra por pedido) e
        // nunca no YouTube anonimo, que nao passa aqui
        // com sessao a mandar no ritmo.
        Map<String, String> requestHeaders =
                new HashMap<>(headers);
        if (job.cookies != null && !job.cookies.isEmpty()
                && isFacebookHost(manifestUrl)) {
            requestHeaders.put("Cookie", job.cookies);
        }
        headers = requestHeaders;
        if (job.preparingPhase == null
                || !job.preparingPhase.startsWith(
                        "a pedir manifesto")) {
            phase(job, "a pedir manifesto");
        }
        String xml = fetchText(manifestUrl, headers);
        if (xml == null && headers.containsKey("Cookie")) {
            // Com a sessao veio pagina/recusa: pedir anonimo.
            phase(job, "a repetir manifesto");
            headers.remove("Cookie");
            xml = fetchText(manifestUrl, headers);
        }
        if (xml == null) return false;
        // Guardar para o proximo trecho/Repetir desta
        // live comecar sem GET, como o live.mpd dele.
        // Sem o Cookie: a sessao nao fica na cache
        // estatica (o job seguinte traz a sua).
        Map<String, String> cacheHeaders =
                new HashMap<>(headers);
        cacheHeaders.keySet().removeIf(
                k -> k.equalsIgnoreCase("Cookie"));
        LiveStreamCache.rememberManifest(
                com.sergio.multidownload.utils.UrlUtils
                        .canonicalSizesKey(job.url),
                manifestUrl, cacheHeaders, xml);
        return tryDownloadManifestXml(job, manifestUrl,
                headers, xml, startEpoch, elapsedSec,
                infoTitle, onFirstByte);
    }

    /** Manifesto ja na mao (XML guardado da
     *  pre-visualizacao ou acabado de buscar): parse e
     *  segmentos logo, zero rede antes do primeiro
     *  byte -- o downloadDash(xml guardado) dele. */
    boolean tryDownloadManifestXml(DownloadJob job,
                        String manifestUrl,
                        Map<String, String> headers,
                        String xml,
                        long startEpoch, long elapsedSec,
                        String infoTitle,
                        Runnable onFirstByte) throws Exception {
        if (!job.isClip() || manifestUrl == null
                || xml == null) {
            return false;
        }
        if (headers == null) headers = new HashMap<>();
        phase(job, "a escolher segmentos");
        DashManifest dash = DashManifest.parse(
                manifestUrl, xml, job.maxHeight,
                startEpoch > 0 ? startEpoch * 1000 : 0);
        if (job.audioOnly && dash.audio == null) return false;
        if (!job.audioOnly && dash.video == null) return false;
        // Video sem faixa de audio (e sem audio muxado nos
        // codecs) entregava o trecho mudo em silencio, sem
        // cair para a reserva: recusar ja.
        if (!job.audioOnly && dash.audio == null
                && (dash.video.codecs == null
                        || !dash.video.codecs.contains("mp4a"))) {
            android.util.Log.i("MultiDownloader",
                    "trecho live manifesto sem faixa de audio");
            return false;
        }

        DashManifest.Track reference = dash.video != null
                ? dash.video : dash.audio;
        long fromMs;
        long toMs;
        if (reference.liveStartMs > 0) {
            // Facebook: o proprio manifesto diz onde a live
            // comecou; mais certo que a hora da extraccao.
            fromMs = reference.liveStartMs + job.clipStartMs;
            toMs = reference.liveStartMs + job.clipEndMs;
        } else if (startEpoch > 0) {
            fromMs = startEpoch * 1000 + job.clipStartMs;
            toMs = startEpoch * 1000 + job.clipEndMs;
        } else {
            // Sem inicio conhecido: ancorar no fim da
            // janela do manifesto menos o decorrido.
            long elapsed = elapsedSec;
            if (elapsed <= 0 || reference.segments.isEmpty()) {
                return false;
            }
            DashManifest.Segment last = reference.segments
                    .get(reference.segments.size() - 1);
            long liveStartMs = last.startMs + last.durationMs
                    - elapsed * 1000;
            fromMs = liveStartMs + job.clipStartMs;
            toMs = liveStartMs + job.clipEndMs;
        }

        List<DashManifest.Track> tracks = new ArrayList<>();
        if (!job.audioOnly && dash.video != null) {
            tracks.add(dash.video);
        }
        if (dash.audio != null) tracks.add(dash.audio);
        if (tracks.isEmpty()) return false;

        String title = infoTitle == null ? "" : infoTitle;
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

        // Janela do manifesto estendida para tras (ideia
        // do HlsPlaylist dele aplicada ao DASH): sem isto
        // o inicio anterior a SegmentTimeline recusava a
        // via e o trecho caia para o --download-sections
        // numa so ligacao a 0,13 MB/s.
        for (DashManifest.Track track : tracks) {
            int added = dash.extendBack(track, fromMs);
            if (added > 0) {
                android.util.Log.i("MultiDownloader",
                        "trecho live manifesto janela "
                                + "estendida +" + added
                                + " segmentos");
            }
        }
        // Facebook: o inicio indicado pela extraccao pode vir uns
        // segundos antes do primeiro segmento que existe; um trecho
        // desde o zero comeca no primeiro segmento.
        if (!reference.predictedTemplate.isEmpty()) {
            long firstMs = reference.segments.get(0).startMs;
            if (fromMs < firstMs && fromMs >= firstMs - 60000) {
                fromMs = firstMs;
            }
        }
        // Validar TODAS as faixas ANTES do primeiro byte:
        // a janela era verificada faixa a faixa ja a
        // descarregar (video inteiro gasto para a faixa de
        // audio recusar no fim, progresso/bytes sujos para
        // a reserva) e o FIM do intervalo nunca era
        // verificado -- manifesto atrasado em relacao a
        // borda, ou timeline com r=-1 (um so segmento
        // expandido), entregava trecho curto em silencio
        // como se fosse o pedido. Sem cobertura dos dois
        // lados (inicio 5 s; fim 15 s, o atraso normal do
        // manifesto em relacao a borda que o dialogo ja
        // desconta),
        // recusar ja e a reserva trata.
        List<List<DashManifest.Segment>> wantedTracks =
                new ArrayList<>();
        for (DashManifest.Track track : tracks) {
            List<DashManifest.Segment> wanted =
                    DashManifest.select(track.segments,
                            fromMs, toMs);
            if (wanted.isEmpty()
                    || wanted.get(0).startMs > fromMs + 5000) {
                android.util.Log.i("MultiDownloader",
                        "trecho live DASH manifesto fora "
                                + "da janela");
                return false;
            }
            // Segmentos pedidos compativeis com a duracao
            // do trecho: milhares a mais e ancora errada,
            // nao um trecho real -- recusar em vez de
            // submeter dezenas de milhares de tarefas/
            // ficheiros e fechar a app a processar.
            if (wanted.size() > (job.clipEndMs
                    - job.clipStartMs) / 250 + 2000) {
                android.util.Log.i("MultiDownloader",
                        "trecho live DASH segmentos demais: "
                                + wanted.size());
                return false;
            }
            DashManifest.Segment last =
                    wanted.get(wanted.size() - 1);
            if (last.startMs + last.durationMs < toMs - 15000) {
                android.util.Log.i("MultiDownloader",
                        "trecho live DASH manifesto nao cobre "
                                + "o fim do trecho");
                return false;
            }
            wantedTracks.add(wanted);
        }
        android.util.Log.i("MultiDownloader",
                "trecho live manifesto DASH: "
                        + tracks.size() + " faixa(s)");
        List<File> joined = new ArrayList<>();
        List<File> temps = new ArrayList<>();
        AtomicLong downloaded = new AtomicLong(0);
        // Percentagem por partes, no nosso jeito
        // (LiveProgress): partes feitas ponderadas por
        // faixa; o esperado em bytes fica interno (ETA),
        // nunca mostrado como final a variar.
        LiveProgress progress = new LiveProgress();
        int[] progressTrack = new int[tracks.size()];
        double clipSec = Math.max(1,
                (job.clipEndMs - job.clipStartMs) / 1000.0);
        for (int t = 0; t < tracks.size(); t++) {
            DashManifest.Track track = tracks.get(t);
            List<DashManifest.Segment> wanted =
                    wantedTracks.get(t);
            long seed = track.bandwidth > 0
                    ? (long) (track.bandwidth / 8.0 * clipSec)
                    : 0;
            progressTrack[t] = progress.addTrack(
                    wanted.size(), seed);
        }
        progress.publish(job);
        // Publicar progresso durante a descarga: esta via
        // (a do Facebook, sem HLS) nao publicava nada entre
        // o «A preparar» e o «A converter» -- os segmentos
        // descarregavam mas o estado ficava preso em
        // «a preparar» o trecho inteiro. Ticker de 500 ms
        // como nas vias HLS/DASH sq, so depois do primeiro
        // byte e nunca por cima do Pausado.
        java.util.concurrent.atomic.AtomicBoolean fetching =
                new java.util.concurrent.atomic.AtomicBoolean(
                        true);
        Thread ticker = new Thread(() -> {
            while (fetching.get()) {
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    return;
                }
                if (!fetching.get() || job.paused
                        || job.downloadedBytes <= 0) {
                    continue;
                }
                progress.publish(job);
                double speed = ProgressUtils.speedFromBytes(
                        job, job.downloadedBytes);
                s.notifications.notifyProgress(job,
                        "A descarregar..."
                                + ProgressUtils
                                        .progressBytesText(job)
                                + ProgressUtils.speedEtaText(
                                        job, speed),
                        0, true);
            }
        });
        ticker.setDaemon(true);
        ticker.start();
        try {
            for (int t = 0; t < tracks.size(); t++) {
                DashManifest.Track track = tracks.get(t);
                List<DashManifest.Segment> wanted =
                        wantedTracks.get(t);
                List<String> urls = new ArrayList<>();
                urls.add(track.init);
                for (DashManifest.Segment segment : wanted) {
                    urls.add(segment.url);
                }
                File trackFile = new File(job.dir,
                        "live-mpd-" + t + ".mp4");
                temps.add(trackFile);
                fetchTrack(job, urls, trackFile, headers,
                        downloaded, onFirstByte,
                        progress, progressTrack[t]);
                joined.add(trackFile);
            }
            job.downloading = false;
            s.notifications.notifyProgress(job,
                    "A converter... 0%", 0, true);
            s.queue.releasePreparing(job);
            File out = new File(job.dir, safe
                    + (job.audioOnly && job.mp3 ? ".mp3"
                            : job.audioOnly ? ".m4a" : ".mp4"));
            try {
                remux(job, joined, out);
                verifyDuration(job, out);
            } catch (Exception e) {
                out.delete();
                throw e;
            }
            android.util.Log.i("MultiDownloader",
                    "trecho live manifesto DASH: "
                            + out.length() + " bytes");
            return out.isFile() && out.length() > 10_000;
        } finally {
            fetching.set(false);
            ticker.interrupt();
            for (File temp : temps) temp.delete();
        }
    }

    private boolean tryDownloadFragments(DownloadJob job,
                        org.json.JSONObject info,
                        long startEpoch, long elapsedSec,
                        String infoTitle,
                        Runnable onFirstByte) throws Exception {
        org.json.JSONArray formats =
                info.optJSONArray("formats");
        if (formats == null) return false;
        org.json.JSONObject video = null;
        org.json.JSONObject audio = null;
        org.json.JSONObject muxed = null;
        for (int i = 0; i < formats.length(); i++) {
            org.json.JSONObject f = formats.optJSONObject(i);
            if (f == null) continue;
            org.json.JSONArray fragments =
                    f.optJSONArray("fragments");
            if (fragments == null || fragments.length() < 2) {
                continue;
            }
            boolean hasVideo = !"none".equals(
                    f.optString("vcodec", "none"));
            boolean hasAudio = !"none".equals(
                    f.optString("acodec", "none"));
            if (hasVideo && hasAudio) {
                if (betterVideo(f, muxed, job.maxHeight)) {
                    muxed = f;
                }
            } else if (hasVideo) {
                if (betterVideo(f, video, job.maxHeight)) {
                    video = f;
                }
            } else if (hasAudio) {
                if (audio == null || f.optDouble("tbr", 0)
                        > audio.optDouble("tbr", 0)) {
                    audio = f;
                }
            }
        }
        List<org.json.JSONObject> chosen = new ArrayList<>();
        if (job.audioOnly) {
            if (audio != null) chosen.add(audio);
            else if (muxed != null) chosen.add(muxed);
            else if (video != null) chosen.add(video);
        } else if (video != null && audio != null) {
            chosen.add(video);
            chosen.add(audio);
        } else if (muxed != null) {
            chosen.add(muxed);
        } else {
            return false;
        }
        // Sem decorrido da extraccao (Facebook), a ancora
        // e o decorrido do dialogo; ancorar no fim do
        // trecho deslocava a janela para tras e o inicio
        // ficava fora dela.
        double elapsed = elapsedSec > 0 ? elapsedSec
                : job.knownDuration > 0 ? job.knownDuration
                : job.clipEndMs / 1000.0;
        List<TrackPlan> plans = new ArrayList<>();
        for (org.json.JSONObject f : chosen) {
            TrackPlan plan = planFromFragments(job, f, elapsed);
            if (plan == null) return false;
            plans.add(plan);
        }
        String title = infoTitle == null ? "" : infoTitle;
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
        android.util.Log.i("MultiDownloader",
                "trecho live fragments DASH: "
                        + plans.size() + " faixa(s)");
        return downloadFragmentPlans(job, plans, safe,
                onFirstByte);
    }

    private static boolean betterVideo(
            org.json.JSONObject candidate,
            org.json.JSONObject current, int maxHeight) {
        int height = candidate.optInt("height", 0);
        if (current == null) {
            return height <= maxHeight || maxHeight <= 0;
        }
        int currentHeight = current.optInt("height", 0);
        if (height <= maxHeight && currentHeight > maxHeight) {
            return true;
        }
        if (height > maxHeight && currentHeight <= maxHeight) {
            return false;
        }
        if (height != currentHeight) {
            return currentHeight > maxHeight
                    ? height < currentHeight
                    : height > currentHeight;
        }
        return candidate.optDouble("tbr", 0)
                > current.optDouble("tbr", 0);
    }

    private TrackPlan planFromFragments(DownloadJob job,
                        org.json.JSONObject format,
                        double elapsedSec) {
        org.json.JSONArray fragments =
                format.optJSONArray("fragments");
        String base = format.optString(
                "fragment_base_url", "");
        if (base.isEmpty()) {
            // Facebook: MPD sem BaseURL, os caminhos sao
            // relativos ao proprio manifesto.
            base = format.optString("manifest_url", "");
            if (!base.startsWith("http")) {
                base = format.optString("url", "");
            }
        }
        List<String> urls = new ArrayList<>();
        List<Double> durations = new ArrayList<>();
        String init = null;
        for (int i = 0; i < fragments.length(); i++) {
            org.json.JSONObject frag =
                    fragments.optJSONObject(i);
            if (frag == null) continue;
            String url = frag.optString("url", "");
            if (!url.startsWith("http")) {
                String path = frag.optString("path", "");
                if (path.isEmpty() || base.isEmpty()) continue;
                try {
                    url = new java.net.URI(base)
                            .resolve(path).toString();
                } catch (Exception e) {
                    continue;
                }
            }
            double duration = frag.optDouble("duration", 0);
            boolean isInit = i == 0 && (duration <= 0
                    || url.toLowerCase(java.util.Locale.ROOT)
                            .contains("init"));
            if (isInit) {
                init = url;
                continue;
            }
            urls.add(url);
            durations.add(duration);
        }
        if (urls.isEmpty()) return null;
        double totalSec = 0;
        for (double d : durations) totalSec += d;
        if (totalSec <= 0) return null;
        double windowStartSec =
                Math.max(0, elapsedSec - totalSec);
        double clipStartSec = job.clipStartMs / 1000.0;
        double clipEndSec = job.clipEndMs / 1000.0;
        TrackPlan plan = new TrackPlan();
        plan.init = init;
        plan.bandwidth = (long) (format.optDouble("tbr", 0)
                * 1000);
        plan.headers = headersOfFormat(format);
        double segStart = windowStartSec;
        double firstStart = -1;
        double lastEnd = -1;
        for (int i = 0; i < urls.size(); i++) {
            double duration = durations.get(i);
            double segEnd = segStart + duration;
            if (segEnd > clipStartSec
                    && segStart < clipEndSec) {
                if (firstStart < 0) firstStart = segStart;
                lastEnd = segEnd;
                plan.segments.add(urls.get(i));
            }
            segStart = segEnd;
        }
        if (plan.segments.isEmpty()
                || firstStart > clipStartSec + 5
                || lastEnd < clipEndSec - 15) {
            android.util.Log.i("MultiDownloader",
                    "trecho live fragments fora da janela: "
                            + "janela " + windowStartSec + "-"
                            + (windowStartSec + totalSec)
                            + " trecho " + clipStartSec + "-"
                            + clipEndSec + " decorrido "
                            + elapsedSec);
            return null;
        }
        return plan;
    }

    private static Map<String, String> headersOfFormat(
            org.json.JSONObject format) {
        Map<String, String> headers = new HashMap<>();
        org.json.JSONObject raw =
                format.optJSONObject("http_headers");
        if (raw != null) {
            java.util.Iterator<String> keys = raw.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (key.equalsIgnoreCase("Cookie")) continue;
                String value = raw.optString(key, "");
                if (!value.isEmpty()) headers.put(key, value);
            }
        }
        return headers;
    }


    /** Faixas dos fragments: mesmo fetch/remux da via do
     *  manifesto, progresso por partes. */
    private boolean downloadFragmentPlans(DownloadJob job,
                        java.util.List<TrackPlan> plans,
                        String safe, Runnable onFirstByte)
            throws Exception {
        java.util.List<File> joined = new ArrayList<>();
        java.util.List<File> temps = new ArrayList<>();
        AtomicLong downloaded = new AtomicLong(0);
        LiveProgress progress = new LiveProgress();
        int[] progressTrack = new int[plans.size()];
        double clipSec = Math.max(1,
                (job.clipEndMs - job.clipStartMs) / 1000.0);
        for (int t = 0; t < plans.size(); t++) {
            TrackPlan plan = plans.get(t);
            long seed = plan.bandwidth > 0
                    ? (long) (plan.bandwidth / 8.0 * clipSec)
                    : 0;
            progressTrack[t] = progress.addTrack(
                    plan.segments.size(), seed);
        }
        progress.publish(job);
        java.util.concurrent.atomic.AtomicBoolean fetching =
                new java.util.concurrent.atomic.AtomicBoolean(true);
        Thread ticker = new Thread(() -> {
            while (fetching.get()) {
                try { Thread.sleep(500); }
                catch (InterruptedException e) { return; }
                if (!fetching.get() || job.paused
                        || job.downloadedBytes <= 0) continue;
                progress.publish(job);
                double speed = ProgressUtils.speedFromBytes(
                        job, job.downloadedBytes);
                s.notifications.notifyProgress(job,
                        "A descarregar..."
                                + ProgressUtils.progressBytesText(job)
                                + ProgressUtils.speedEtaText(job, speed),
                        0, true);
            }
        });
        ticker.setDaemon(true);
        ticker.start();
        try {
            for (int t = 0; t < plans.size(); t++) {
                TrackPlan plan = plans.get(t);
                java.util.List<String> urls = new ArrayList<>();
                if (plan.init != null) urls.add(plan.init);
                urls.addAll(plan.segments);
                File trackFile = new File(job.dir,
                        "live-frag-" + t + ".mp4");
                temps.add(trackFile);
                fetchTrack(job, urls, trackFile, plan.headers,
                        downloaded, onFirstByte, progress,
                        progressTrack[t]);
                joined.add(trackFile);
            }
            job.downloading = false;
            s.notifications.notifyProgress(job,
                    "A converter... 0%", 0, true);
            s.queue.releasePreparing(job);
            File out = new File(job.dir, safe
                    + (job.audioOnly && job.mp3 ? ".mp3"
                            : job.audioOnly ? ".m4a" : ".mp4"));
            try {
                remux(job, joined, out);
                verifyDuration(job, out);
            } catch (Exception e) {
                out.delete();
                throw e;
            }
            return out.isFile() && out.length() > 10_000;
        } finally {
            fetching.set(false);
            ticker.interrupt();
            for (File temp : temps) temp.delete();
        }
    }

    /** O ficheiro final tem de durar (quase) o trecho
     *  pedido: sem isto, janela errada/remux curto era
     *  entregue como sucesso. Tolerancia para os
     *  segmentos parciais das pontas. */
    private void verifyDuration(DownloadJob job, File out)
            throws Exception {
        long clipMs = job.clipEndMs - job.clipStartMs;
        if (clipMs <= 0) return;
        android.media.MediaMetadataRetriever retriever =
                new android.media.MediaMetadataRetriever();
        try {
            retriever.setDataSource(out.getAbsolutePath());
            String value = retriever.extractMetadata(
                    android.media.MediaMetadataRetriever
                            .METADATA_KEY_DURATION);
            long durationMs = value == null ? 0
                    : Long.parseLong(value);
            long tolerance = Math.max(20000, clipMs / 4);
            if (durationMs <= 0
                    || Math.abs(durationMs - clipMs)
                            > tolerance) {
                throw new java.io.IOException(
                        "trecho live DASH duracao errada: "
                                + durationMs + " ms para "
                                + clipMs + " ms pedidos");
            }
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
        }
    }

    /** Todos os URLs .mpd (manifest_url ou url), do ultimo
     *  formato para o primeiro, sem repetidos. */
    private static List<String> findManifests(
            org.json.JSONObject info) {
        List<String> out = new ArrayList<>();
        org.json.JSONArray formats = info.optJSONArray("formats");
        if (formats == null) return out;
        for (int i = formats.length() - 1; i >= 0; i--) {
            org.json.JSONObject f = formats.optJSONObject(i);
            if (f == null) continue;
            for (String u : new String[]{
                    f.optString("manifest_url", ""),
                    f.optString("url", "")}) {
                if (u.startsWith("http") && u.toLowerCase(
                        java.util.Locale.ROOT).contains(".mpd")
                        && !out.contains(u)) {
                    out.add(u);
                }
            }
        }
        return out;
    }

    private static Map<String, String> headersOf(
            org.json.JSONObject info, String manifestUrl) {
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent",
                "Mozilla/5.0 (Linux; Android 14)"
                        + " AppleWebKit/537.36 (KHTML, like Gecko)"
                        + " Chrome/124.0 Mobile Safari/537.36");
        org.json.JSONArray formats = info.optJSONArray("formats");
        if (formats != null) {
            for (int i = 0; i < formats.length(); i++) {
                org.json.JSONObject f = formats.optJSONObject(i);
                if (f == null) continue;
                if (!manifestUrl.equals(
                        f.optString("manifest_url", ""))
                        && !manifestUrl.equals(
                                f.optString("url", ""))) {
                    continue;
                }
                org.json.JSONObject raw =
                        f.optJSONObject("http_headers");
                if (raw != null) {
                    java.util.Iterator<String> keys = raw.keys();
                    while (keys.hasNext()) {
                        String key = keys.next();
                        if (key.equalsIgnoreCase("Cookie")) {
                            continue;
                        }
                        String value = raw.optString(key, "");
                        if (!value.isEmpty()) {
                            headers.put(key, value);
                        }
                    }
                }
                break;
            }
        }
        return headers;
    }

    private static boolean isFacebookHost(String url) {
        try {
            String host = new URL(url).getHost();
            return host != null && (host.equals("facebook.com")
                    || host.endsWith(".facebook.com"));
        } catch (Exception e) {
            return false;
        }
    }

    /** Cabecalhos para este pedido: o Cookie da sessao
     *  so vai para facebook.com, nunca para o CDN dos
     *  segmentos nem para outra plataforma. */
    private static void applyHeaders(HttpURLConnection conn,
                                     String url,
                                     Map<String, String> headers) {
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey().equalsIgnoreCase("Cookie")
                    && !isFacebookHost(url)) {
                continue;
            }
            conn.setRequestProperty(e.getKey(), e.getValue());
        }
        // Downloads do Facebook com UA de browser sao
        // rate-limited (o extractor do yt-dlp usa
        // facebookexternalhit/1.1): correccao provada.
        try {
            String host = new URL(url).getHost();
            if (host != null && (host.equals("facebook.com")
                    || host.endsWith(".facebook.com")
                    || host.endsWith(".fbcdn.net"))) {
                conn.setRequestProperty("User-Agent",
                        "facebookexternalhit/1.1");
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    private static String fetchText(String url,
                                    Map<String, String> headers)
            throws Exception {
        HttpURLConnection conn = (HttpURLConnection)
                new URL(url).openConnection();
        try {
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(15000);
            applyHeaders(conn, url, headers);
            int code = conn.getResponseCode();
            if (code != 200) {
                android.util.Log.i("MultiDownloader",
                        "trecho live manifesto HTTP " + code);
                return null;
            }
            ByteArrayOutputStream out =
                    new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    // MPD de live longa pode ser grande,
                    // mas nao infinito.
                    if (out.size() > 12 * 1024 * 1024) {
                        return null;
                    }
                }
            }
            String text = new String(out.toByteArray(),
                    StandardCharsets.UTF_8);
            // Redirect para login devolve HTML com 200:
            // nao e manifesto, falhar ja com log em vez de
            // morrer no parse sem rasto.
            if (!text.contains("<MPD")) {
                android.util.Log.i("MultiDownloader",
                        "trecho live manifesto nao e MPD ("
                                + text.length() + " chars)");
                return null;
            }
            return text;
        } finally {
            conn.disconnect();
        }
    }

    /** Init+segmentos inteiros, 6 em paralelo, 4
     *  tentativas, juntos pela ordem -- o fetch() do
     *  DownloadService dele: pool fixo de 6, todas as
     *  tarefas submetidas de uma vez, contador Atomico
     *  simples. Antes cada leitura somava o array de
     *  todas as partes (O(partes) por bloco lido, com
     *  milhares de segmentos) no caminho quente das 6
     *  ligacoes. */
    private void fetchTrack(DownloadJob job, List<String> urls,
                            File joined,
                            Map<String, String> headers,
                            AtomicLong downloaded,
                            Runnable onFirstByte,
                            LiveProgress progress,
                            int progressTrack)
            throws Exception {
        phase(job, "a ligar aos segmentos");
        File[] parts = new File[urls.size()];
        for (int i = 0; i < urls.size(); i++) {
            parts[i] = new File(joined.getPath() + "." + i);
        }
        java.util.concurrent.atomic.AtomicBoolean firstByte =
                new java.util.concurrent.atomic.AtomicBoolean(
                        job.downloadedBytes > 0);
        java.util.concurrent.ExecutorService pool =
                java.util.concurrent.Executors
                        .newFixedThreadPool(6);
        try {
            List<java.util.concurrent.Future<?>> futures =
                    new ArrayList<>();
            for (int i = 0; i < urls.size(); i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    downloadWhole(job, urls.get(idx),
                            parts[idx], headers,
                            written -> {
                                long total = downloaded
                                        .addAndGet(written);
                                if (total > 0 && firstByte
                                        .compareAndSet(false,
                                                true)) {
                                    job.downloading = true;
                                    if (onFirstByte != null) {
                                        onFirstByte.run();
                                    }
                                }
                                if (total
                                        > job.downloadedBytes) {
                                    job.downloadedBytes = total;
                                }
                            });
                    // Segmento feito (o init, idx 0, nao
                    // conta: e pequeno e estragava a
                    // media): a percentagem anda logo.
                    if (idx > 0) {
                        progress.unitDone(progressTrack,
                                parts[idx].length());
                        progress.publish(job);
                    }
                    return null;
                }));
            }
            for (java.util.concurrent.Future<?> future
                    : futures) {
                try {
                    future.get();
                } catch (java.util.concurrent
                        .ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof Exception) {
                        throw (Exception) cause;
                    }
                    throw e;
                }
            }
            if (YtDlpService.cancelledTokens.contains(job.token)) {
                throw new DownloadCancelledException();
            }
            try (OutputStream out =
                         new FileOutputStream(joined)) {
                byte[] buf = new byte[256 * 1024];
                for (File part : parts) {
                    if (!part.isFile() || part.length() == 0) {
                        throw new java.io.IOException(
                                "segmento DASH em falta");
                    }
                    try (InputStream in =
                                 new FileInputStream(part)) {
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            out.write(buf, 0, n);
                        }
                    }
                }
            }
        } finally {
            pool.shutdownNow();
            for (File part : parts) part.delete();
        }
    }

    private interface ByteSink {
        void onWritten(long written);
    }

    /** GET completo com 4 tentativas (pausa nao conta). */
    private void downloadWhole(DownloadJob job, String url,
                               File part,
                               Map<String, String> headers,
                               ByteSink sink) throws Exception {
        Exception last = null;
        long[] attemptBytes = {0};
        ByteSink counting = delta -> {
            attemptBytes[0] += delta;
            sink.onWritten(delta);
        };
        for (int attempt = 1; attempt <= 4; ) {
            if (attempt > 1) {
                phase(job, "a repetir ligação");
            }
            waitWhilePaused(job);
            HttpURLConnection conn = null;
            boolean gated = false;
            int network = s.network.changes();
            try {
                s.gate.acquire(job);
                gated = true;
                phase(job, "a ligar aos segmentos");
                conn = (HttpURLConnection)
                        new URL(url).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(20000);
                applyHeaders(conn, url, headers);
                int code = conn.getResponseCode();
                if (code != 200) {
                    // 4xx nao se cura a repetir: 4 tentativas
                    // x centenas de segmentos era «a preparar»
                    // sem primeiro byte durante minutos.
                    // Falhar ja e a reserva assume depressa.
                    if (code >= 400 && code < 500
                            && code != 408 && code != 429) {
                        throw new FatalHttpException(code);
                    }
                    throw new java.io.IOException(
                            "HTTP " + code + " segmento DASH");
                }
                long written = 0;
                try (InputStream in = conn.getInputStream();
                     OutputStream out =
                             new FileOutputStream(part)) {
                    // Buffer de 64 KB, como o get() dele.
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (YtDlpService.cancelledTokens
                                .contains(job.token)) {
                            throw new DownloadCancelledException();
                        }
                        if (job.paused) {
                            throw new PausedException();
                        }
                        out.write(buf, 0, n);
                        written += n;
                        counting.onWritten(n);
                    }
                }
                if (written == 0) {
                    throw new java.io.IOException(
                            "segmento DASH vazio");
                }
                return;
            } catch (DownloadCancelledException ce) {
                throw ce;
            } catch (FatalHttpException fatal) {
                throw fatal;
            } catch (PausedException paused) {
                // Retoma do segmento depois da pausa, sem
                // gastar tentativa nem segurar a ligacao;
                // os bytes desta tentativa saem da conta
                // para nao contar a dobrar na retoma.
                sink.onWritten(-attemptBytes[0]);
                attemptBytes[0] = 0;
                continue;
            } catch (Exception e) {
                last = e;
                sink.onWritten(-attemptBytes[0]);
                attemptBytes[0] = 0;
                if (s.network.recover(job, e, network)) continue;
                attempt++;
                if (attempt <= 4) {
                    Thread.sleep(500L * attempt);
                }
            } finally {
                if (conn != null) conn.disconnect();
                if (gated) s.gate.release(job);
            }
        }
        throw last == null
                ? new java.io.IOException("segmento DASH falhou")
                : last;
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

    /** Remux por copia com -copyts (alinhamento do
     *  prototipo); MP3 192 kbps no audio. */
    private void remux(DownloadJob job, List<File> inputs,
                       File out) throws Exception {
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
        if (inputs.size() == 2) cmd.add("-copyts");
        for (File in : inputs) {
            cmd.add("-i");
            cmd.add(in.getAbsolutePath());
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
        } else if (inputs.size() == 2) {
            cmd.add("-map");
            cmd.add("0:v:0");
            cmd.add("-map");
            cmd.add("1:a:0");
            cmd.add("-c");
            cmd.add("copy");
            cmd.add("-avoid_negative_ts");
            cmd.add("make_zero");
        } else {
            cmd.add("-c");
            cmd.add("copy");
        }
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
        long deadline = System.currentTimeMillis() + 900000;
        while (true) {
            if (YtDlpService.cancelledTokens.contains(job.token)) {
                proc.destroy();
                throw new DownloadCancelledException();
            }
            try {
                int code = proc.exitValue();
                reader.join(1000);
                if (code != 0 || !out.isFile()
                        || out.length() <= 10000) {
                    throw new java.io.IOException(
                            "ffmpeg DASH manifesto falhou ("
                                    + code + ") "
                                    + log.toString().trim());
                }
                return;
            } catch (IllegalThreadStateException running) {
                if (System.currentTimeMillis() > deadline) {
                    proc.destroy();
                    throw new java.io.IOException(
                            "ffmpeg DASH manifesto demorou demais");
                }
                Thread.sleep(100);
            }
        }
    }
}
