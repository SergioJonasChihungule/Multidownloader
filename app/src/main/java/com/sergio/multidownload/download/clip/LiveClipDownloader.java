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
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Trecho de uma live a decorrer.
 *
 *  O caminho normal nao serve: nao ha sidx/faixas inteiras
 *  (a live nao acaba) e o ffmpeg faz seek mal em HLS de
 *  live do YouTube (--download-sections devolve o ultimo
 *  minuto em vez do intervalo). Aqui le-se a playlist HLS
 *  (janela DVR), escolhem-se os segmentos que cobrem o
 *  intervalo escolhido na linha do tempo, descarregam-se
 *  em paralelo e remuxa-se localmente sem recodificar.
 *  Sem HLS, sem janela que cubra o inicio, ou com falha,
 *  devolve false/lanca e o motor cai para o
 *  --download-sections intacto.
 *
 *  Velocidade: os segmentos iam inteiros, um por ligacao
 *  (6), sem Range nem reconexao -- e o googlevideo
 *  estrangula ligacoes assim a 0,06-0,07 MB/s no total,
 *  sem melhorar (captura do Sergio: 13,63 MB a
 *  0,06 MB/s). E o mesmo estrangulamento que o
 *  SegmentedDownloader ja trata no inteiro/trecho normal
 *  com sub-blocos Range paralelos e reconexao de ligacao
 *  lenta com retoma; aqui faltava tudo isso, e ainda os
 *  cookies da sessao que o segmentado manda no YouTube.
 *  Pior: qualquer falha de playlist/segmento desistia em
 *  silencio para o ffmpeg numa so ligacao (a mesma
 *  velocidade presa). Depois: sub-blocos Range, cookies
 *  da sessao e segunda tentativa web_safari. A 1,04 MB/s
 *  com 24 ligacoes, o limiar de reconexao de 256 KB/s
 *  fazia churn em todas (~43 KB/s cada): paralelismo
 *  adaptativo 24->96 enquanto somar e reconexao so para
 *  ligacao parada. Mesmo assim 0,56 MB/s contra 6,57 do
 *  trecho normal em simultaneo: a causa era a remocao da
 *  sondagem HEAD nos trechos longos -- sem tamanho, cada
 *  segmento ia inteiro SEM Range, e pedido aberto ao
 *  googlevideo e ritmado a velocidade de reproducao
 *  (o trecho normal vai sempre em Range limitado, por
 *  isso nao e ritmado). Agora todo o pedido e Range
 *  limitado de 2 MB, com ou sem tamanho conhecido: o
 *  Content-Range da primeira resposta diz o tamanho do
 *  segmento, sem sondagem previa. Mesmo assim 0,65 MB/s:
 *  o tecto e agregado (6, 24 ou 96 ligacoes dao o mesmo
 *  ~0,6-1,0 MB/s), logo nao e falta de paralelismo nem
 *  de Range -- e o caminho do pedido. No googlevideo a
 *  via rapida conhecida e o parametro range= no URL; o
 *  header Range nos segmentos HLS de live e ritmado.
 *  Range= no URL piorou (0,19) e foi removido; reposta
 *  a melhor base (12 ligacoes, Range 1 MB no header,
 *  HEAD) com sub-blocos distribuidos e porta global de
 *  20 licencas, a live sozinha caiu para 0,07 MB/s.
 *  Lida a tabela inteira, a velocidade cai com o
 *  tamanho do pedido (1 MB: 1,88 pico; 2 MB: 0,65;
 *  inteiro: 0,56; 8 MB: 0,19): rajada inicial seguida
 *  de ritmo de reproducao no resto do pedido. Alavanca
 *  actual: blocos Range de 256 KB, 12 trabalhadores. */
final class LiveClipDownloader {
    private final YtDlpService s;

    LiveClipDownloader(YtDlpService s) {
        this.s = s;
    }

    /** Fase do «A preparar», so liveClip do Facebook. */
    private void phase(DownloadJob job, String phase) {
        if (UrlUtils.facebookVideoId(job.url) != null) {
            job.facebookLiveClip = true;
        }
        s.notifications.notifyPreparingPhase(job, phase);
    }

    /** Via directa pelo stream ja obtido no dialogo/pre-
     *  visualizacao (LiveStreamCache): e a passagem do
     *  prototipo dele -- ClipDialog passava URL+cabecalhos
     *  (ou o manifesto guardado) ao DownloadService e ele
     *  pedia segmentos logo. Aqui comeca-se pelo manifesto
     *  ou pela variante HLS da qualidade escolhida, sem
     *  espera por metadados nem extraccao yt-dlp nenhuma
     *  antes do primeiro byte. False/falha cai para o
     *  torneio normal intacto (tryDownload). */
    boolean tryDirectCached(DownloadJob job,
                            Runnable onFirstByte)
            throws Exception {
        if (!job.isClip()) return false;
        LiveStreamCache.Entry entry =
                LiveStreamCache.freshFor(job.url);
        if (entry == null) return false;
        long startEpoch = entry.startEpochSec > 0
                ? entry.startEpochSec
                : LiveInfo.startEpochFor(job.url);
        long elapsed = startEpoch > 0
                ? Math.max(0, System.currentTimeMillis() / 1000
                        - startEpoch)
                : LiveInfo.elapsedSecondsFor(job.url);
        String title = entry.title;
        // Fora do YouTube (Facebook): snapshot da info do
        // dialogo primeiro -- os fragments ja estao na mao,
        // zero rede antes dos segmentos, como o live.mpd
        // guardado que o DownloadService dele lia ja no
        // onStartCommand. Era isto que faltava: sem
        // manifest_url nem HLS, freshFor era null e o
        // Facebook nunca entrava na via directa.
        if (!UrlUtils.isYouTubeUrl(job.url)
                && entry.info != null
                && LiveStreamCache.isFresh(entry.infoAt)) {
            try {
                android.util.Log.i("MultiDownloader",
                        "trecho live directo: fragments do "
                                + "dialogo (snapshot), sem "
                                + "extraccao");
                // Ancora da janela: decorrido na captura;
                // sem ele (Facebook: duration vazia e sem
                // inicio), o decorrido do dialogo menos a
                // idade do snapshot. Sem ancora nenhuma a
                // janela ancorava no fim do trecho e o
                // inicio ficava fora dela: via recusada
                // antes do primeiro byte, «A preparar» na
                // reserva lenta.
                long elapsedCapture = entry.elapsedAtCaptureSec;
                if (elapsedCapture <= 0
                        && job.knownDuration > 0) {
                    long ageSec = Math.max(0,
                            (System.currentTimeMillis()
                                    - entry.infoAt) / 1000);
                    elapsedCapture = Math.max(
                            job.clipEndMs / 1000,
                            job.knownDuration - ageSec);
                }
                if (new DashManifestClipDownloader(s)
                        .tryDownload(job, entry.info,
                                startEpoch, elapsedCapture,
                                onFirstByte)) {
                    return true;
                }
                resetProgress(job);
            } catch (DownloadCancelledException ce) {
                throw ce;
            } catch (Exception e) {
                android.util.Log.i("MultiDownloader",
                        "trecho live directo fragments "
                                + "falhou, manifesto/HLS: " + e);
                resetProgress(job);
            }
        }
        // Manifesto primeiro (o dash do prototipo): traz
        // todas as qualidades e a faixa de audio pura, o
        // parse escolhe ate maxHeight -- sem risco de
        // entregar qualidade abaixo da escolhida.
        if (entry.manifestUrl != null
                && LiveStreamCache.isFresh(entry.manifestAt)) {
            try {
                android.util.Log.i("MultiDownloader",
                        "trecho live directo: manifesto do "
                                + "dialogo, sem extraccao");
                DashManifestClipDownloader manifest =
                        new DashManifestClipDownloader(s);
                boolean manifestDone = entry.manifestXml != null
                        && LiveStreamCache.isFresh(
                                entry.manifestXmlAt)
                        ? manifest.tryDownloadManifestXml(job,
                                entry.manifestUrl,
                                entry.manifestHeaders,
                                entry.manifestXml,
                                startEpoch, elapsed, title,
                                onFirstByte)
                        : manifest.tryDownloadManifest(job,
                                entry.manifestUrl,
                                entry.manifestHeaders,
                                startEpoch, elapsed, title,
                                onFirstByte);
                if (manifestDone) {
                    return true;
                }
                // False tambem limpa: progresso/bytes da via
                // do manifesto nao mandam na reserva HLS.
                resetProgress(job);
            } catch (DownloadCancelledException ce) {
                throw ce;
            } catch (Exception e) {
                android.util.Log.i("MultiDownloader",
                        "trecho live directo manifesto falhou,"
                                + " HLS do dialogo: " + e);
                resetProgress(job);
            }
        }
        LiveStreamCache.Variant variant =
                chooseCachedVariant(job, entry);
        if (variant == null) return false;
        android.util.Log.i("MultiDownloader",
                "trecho live directo: HLS do dialogo "
                        + variant.height + "p, sem extraccao");
        return attemptPlaylist(job, variant.url,
                variant.headers, startEpoch, elapsed, title,
                onFirstByte);
    }

    /** Variante HLS do cache para esta escolha, ou null
     *  se nao houver fresca ou se entregar abaixo da
     *  qualidade escolhida existindo maior na live (ai o
     *  torneio sq=/manifesto manda, nao se baixa qualidade
     *  em silencio para arrancar depressa). */
    private LiveStreamCache.Variant chooseCachedVariant(
            DownloadJob job, LiveStreamCache.Entry entry) {
        LiveStreamCache.Variant best = null;
        synchronized (entry) {
            for (LiveStreamCache.Variant v : entry.variants) {
                if (!LiveStreamCache.isFresh(v.at)
                        || !v.hasAudio) {
                    continue;
                }
                if (job.audioOnly) {
                    // Audio puro se existir, senao o muxado
                    // mais leve (nao gastar dados de video).
                    int score = v.hasVideo ? v.height : -1;
                    int bestScore = best == null ? Integer.MAX_VALUE
                            : best.hasVideo ? best.height : -1;
                    if (best == null || score < bestScore) {
                        best = v;
                    }
                } else if (v.hasVideo
                        && v.height <= job.maxHeight
                        && (best == null
                                || v.height > best.height)) {
                    best = v;
                }
            }
        }
        if (best == null) return null;
        if (!job.audioOnly) {
            int wanted = entry.maxVideoHeight > 0
                    ? Math.min(job.maxHeight,
                            entry.maxVideoHeight)
                    : job.maxHeight;
            if (best.height < wanted) return null;
        }
        // Copia: uma extraccao nova pode actualizar a
        // variante no cache a meio deste download e o par
        // URL/cabecalhos nao pode trocar debaixo dele.
        LiveStreamCache.Variant copy =
                new LiveStreamCache.Variant();
        synchronized (entry) {
            copy.height = best.height;
            copy.hasVideo = best.hasVideo;
            copy.hasAudio = best.hasAudio;
            copy.url = best.url;
            copy.headers = best.headers;
            copy.at = best.at;
        }
        return copy;
    }

    private void resetProgress(DownloadJob job) {
        LiveProgress.clear(job);
        job.downloadedBytes = 0;
        job.downloading = false;
        ProgressUtils.resetSpeed(job);
    }

    boolean tryDownload(DownloadJob job,
                        org.json.JSONObject info,
                        Runnable onFirstByte) throws Exception {
        if (!job.isClip() || !LiveInfo.isLive(info)) return false;
        // Ordem nova (o «A preparar» longo): NENHUMA
        // extraccao fresca antes das vias que ja estao na
        // mao. Antes o DASH sq= ia primeiro e, sem faixas
        // adaptativas na info do dialogo, extraia duas
        // vezes (visionos + --live-from-start) antes de
        // tentar manifesto/HLS dessa mesma info -- minutos
        // de «A preparar» com a velocidade ja boa. Agora:
        // sq= so primeiro se as faixas ja vierem na info
        // (zero extraccao, so o HEAD da cabeca); senao
        // manifesto e HLS da info ja; as extraccoes
        // frescas (sq= e clientes HLS) so como reserva,
        // quando nada do que esta na mao serviu.
        LiveDashClipDownloader dash =
                new LiveDashClipDownloader(s);
        boolean youtube = UrlUtils.isYouTubeUrl(job.url);
        if (youtube && dash.hasAdaptiveInInfo(job, info)) {
            try {
                if (dash.tryDownload(job, info, onFirstByte,
                        false)) {
                    return true;
                }
            } catch (DownloadCancelledException ce) {
                throw ce;
            } catch (Exception e) {
                android.util.Log.i("MultiDownloader",
                        "trecho live DASH sq falhou, HLS: " + e);
                resetProgress(job);
            }
        }
        // Manifesto DASH da info (DashManifest/
        // DownloadService do Sergio): sem manifesto nos
        // formatos devolve logo false e o HLS segue.
        try {
            if (new DashManifestClipDownloader(s)
                    .tryDownload(job, info, onFirstByte)) {
                return true;
            }
            resetProgress(job);
        } catch (DownloadCancelledException ce) {
            throw ce;
        } catch (Exception e) {
            android.util.Log.i("MultiDownloader",
                    "trecho live manifesto DASH falhou, HLS: "
                            + e);
            resetProgress(job);
        }
        Exception failure = null;
        try {
            if (attempt(job, info, onFirstByte, true)) {
                return true;
            }
        } catch (DownloadCancelledException ce) {
            throw ce;
        } catch (Exception e) {
            failure = e;
            android.util.Log.i("MultiDownloader",
                    "trecho live HLS falhou, extraccao fresca: "
                            + e);
        }
        if (!youtube
                || YtDlpService.cancelledTokens
                        .contains(job.token)) {
            if (failure != null) throw failure;
            return false;
        }
        // Reserva com extraccoes frescas: primeiro o sq=
        // (visionos anonimo, depois --live-from-start),
        // que antes prendia o arranque; so chega aqui se
        // manifesto/HLS da info nao serviram.
        try {
            resetProgress(job);
            if (dash.tryDownload(job, info, onFirstByte,
                    true)) {
                return true;
            }
        } catch (DownloadCancelledException ce) {
            throw ce;
        } catch (Exception e) {
            android.util.Log.i("MultiDownloader",
                    "trecho live DASH sq fresco falhou, HLS: "
                            + e);
            resetProgress(job);
        }
        // Extraccoes frescas HLS por ordem de prova:
        // visionos ANONIMO primeiro (sem n, sem PO token,
        // segmentos HLS sem /n/); web_safari anonimo a
        // seguir (HLS muxado, isento de PO token);
        // android_vr anonimo depois (muxado mas gated);
        // web_safari COM cookies so no fim (privado/
        // membros) -- cookies autenticados fazem
        // desaparecer manifestos live (yt-dlp #15274).
        String[][] attempts = {
                {"visionos", "anon"},
                {"web_safari", "anon"},
                {"android_vr", "anon"},
                {"web_safari", "cookies"},
        };
        for (String[] cfg : attempts) {
            if (YtDlpService.cancelledTokens
                    .contains(job.token)) {
                throw new DownloadCancelledException();
            }
            boolean useCookies = "cookies".equals(cfg[1]);
            org.json.JSONObject fresh =
                    extractClient(job, cfg[0], useCookies);
            if (fresh == null || !LiveInfo.isLive(fresh)) {
                continue;
            }
            resetProgress(job);
            try {
                if (attempt(job, fresh, onFirstByte,
                        useCookies)) {
                    return true;
                }
            } catch (DownloadCancelledException ce) {
                throw ce;
            } catch (Exception e) {
                failure = e;
                android.util.Log.i("MultiDownloader",
                        "trecho live HLS " + cfg[0] + "/"
                                + cfg[1] + " falhou: " + e);
            }
        }
        if (failure != null) throw failure;
        return false;
    }

    private boolean attempt(DownloadJob job,
                            org.json.JSONObject usedInfo,
                            Runnable onFirstByte,
                            boolean sendCookies)
            throws Exception {
        org.json.JSONObject format =
                chooseHlsFormat(job, usedInfo);
        if (format == null) {
            android.util.Log.i("MultiDownloader",
                    "trecho live sem formato HLS");
            return false;
        }
        return attemptPlaylist(job,
                format.optString("url", ""),
                headersOf(job, format, sendCookies),
                LiveInfo.startEpochSec(usedInfo),
                LiveInfo.elapsedSec(usedInfo),
                usedInfo.optString("title", ""), onFirstByte);
    }

    /** Playlist HLS ja conhecida: GET, segmentos do
     *  intervalo, download logo -- o download() do
     *  DownloadService dele, sem extraccao antes. */
    private boolean attemptPlaylist(DownloadJob job,
                            String playlistUrl,
                            Map<String, String> headers,
                            long startEpoch, long elapsedSec,
                            String infoTitle,
                            Runnable onFirstByte)
            throws Exception {
        phase(job, "a pedir playlist");
        HlsPlaylist playlist = HlsPlaylist.fetch(playlistUrl,
                headers);
        if (playlist == null) return false;
        if (playlist.segments.isEmpty()
                && !playlist.variants.isEmpty()) {
            HlsPlaylist.Variant variant =
                    playlist.bestVariant(job.maxHeight);
            if (variant == null) return false;
            playlist = HlsPlaylist.fetch(variant.url, headers);
            if (playlist == null) return false;
        }
        if (playlist.segments.isEmpty()) return false;

        // Linha do tempo da playlist: o ultimo segmento acaba
        // (quase) no instante da leitura; a janela comeca
        // totalDuration antes disso. Com PROGRAM-DATE-TIME e
        // inicio conhecido, o alinhamento e absoluto.
        double clipStartSec = job.clipStartMs / 1000.0;
        double clipEndSec = job.clipEndMs / 1000.0;
        double windowSec = playlist.totalDurationSec();
        double windowStartSec;
        long firstDateMs = playlist.segments.get(0).programDateMs;
        if (firstDateMs > 0 && startEpoch > 0) {
            windowStartSec = firstDateMs / 1000.0 - startEpoch;
        } else {
            double elapsed = elapsedSec;
            if (elapsed <= 0) elapsed = clipEndSec;
            windowStartSec = Math.max(0, elapsed - windowSec);
        }
        if (windowStartSec > clipStartSec) {
            // Ideia do HlsPlaylist do Sergio: a playlist so
            // traz os ultimos segmentos, mas os anteriores
            // pedem-se pelo numero /sq/ do URL. Estender
            // para tras ate ao inicio escolhido em vez de
            // recusar logo o trecho.
            double added = playlist.extendBack(
                    windowStartSec - clipStartSec);
            if (added > 0) {
                windowStartSec -= added;
                android.util.Log.i("MultiDownloader",
                        "trecho live: janela estendida "
                                + added + " s para tras via /sq/");
            }
        }
        if (windowStartSec > clipStartSec + 5) {
            // Mesmo estendida, o inicio escolhido ja saiu
            // da janela DVR: nao ha segmentos dele; nao
            // entregar outro intervalo como se fosse o
            // pedido.
            android.util.Log.i("MultiDownloader",
                    "trecho live fora da janela DVR: janela "
                            + windowStartSec + " inicio "
                            + clipStartSec);
            return false;
        }
        // O fim tambem tem de estar coberto: playlist
        // atrasada em relacao a borda entregava trecho
        // curto em silencio. O fim da janela nao muda com
        // o extendBack (so o inicio recua).
        double windowEndSec = windowStartSec + windowSec
                + Math.max(0, (playlist.totalDurationSec()
                        - windowSec));
        if (windowEndSec < clipEndSec - 15) {
            android.util.Log.i("MultiDownloader",
                    "trecho live HLS nao cobre o fim: janela "
                            + "ate " + windowEndSec + " fim "
                            + clipEndSec);
            return false;
        }
        // Seleccao ancorada em hora real quando ha
        // PROGRAM-DATE-TIME e inicio da live conhecidos
        // (a seleccao do prototipo dele e em epoch): o
        // offset da janela pode derivar se a duracao
        // media sintetizada nao for a cadencia real, a
        // hora absoluta de cada segmento nao deriva.
        List<HlsPlaylist.Segment> wanted = new ArrayList<>();
        if (firstDateMs > 0 && startEpoch > 0) {
            long fromMs = startEpoch * 1000 + job.clipStartMs;
            long toMs = startEpoch * 1000 + job.clipEndMs;
            for (HlsPlaylist.Segment segment
                    : playlist.segments) {
                if (segment.programDateMs <= 0) continue;
                long segEndMs = segment.programDateMs
                        + Math.round(segment.durationSec * 1000);
                if (segEndMs > fromMs
                        && segment.programDateMs < toMs) {
                    wanted.add(segment);
                }
            }
        }
        if (wanted.isEmpty()) {
            double offset = windowStartSec;
            for (HlsPlaylist.Segment segment
                    : playlist.segments) {
                double segEnd = offset + segment.durationSec;
                if (segEnd > clipStartSec
                        && offset < clipEndSec) {
                    wanted.add(segment);
                }
                offset = segEnd;
            }
        }
        if (wanted.isEmpty()) return false;
        // Segmentos compativeis com a duracao do trecho:
        // milhares a mais e ancora errada, nao um trecho
        // real (mesma guarda da via DASH do Facebook).
        if (wanted.size() > (job.clipEndMs
                - job.clipStartMs) / 250 + 2000) {
            android.util.Log.i("MultiDownloader",
                    "trecho live HLS segmentos demais: "
                            + wanted.size());
            return false;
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

        File[] segFiles;
        try {
            segFiles = downloadSegments(job, wanted, headers,
                    onFirstByte);
        } catch (Exception e) {
            // Segmentos parciais nao ficam na pasta a ocupar
            // espaco nem a confundir a reserva seguinte
            // (cada tentativa reescreve os seus do zero).
            for (int i = 0; i < wanted.size(); i++) {
                new File(job.dir, "live-seg-" + i + ".ts")
                        .delete();
            }
            throw e;
        }
        if (segFiles == null) return false;
        File ts = new File(job.dir, "live-clip.ts");
        try (OutputStream os = new FileOutputStream(ts)) {
            byte[] buf = new byte[256 * 1024];
            for (File seg : segFiles) {
                try (InputStream in =
                             new java.io.FileInputStream(seg)) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        os.write(buf, 0, n);
                    }
                }
                seg.delete();
            }
        }
        job.downloading = false;
        s.notifications.notifyProgress(job, "A converter... 0%",
                0, true);
        s.queue.releasePreparing(job);
        File out = new File(job.dir, safe
                + (job.audioOnly && job.mp3 ? ".mp3"
                : job.audioOnly ? ".m4a" : ".mp4"));
        try {
            remux(job, ts, out);
        } catch (Exception e) {
            out.delete();
            throw e;
        } finally {
            ts.delete();
        }
        android.util.Log.i("MultiDownloader",
                "trecho live HLS: " + wanted.size()
                        + " segmentos, " + out.length() + " bytes");
        return out.isFile() && out.length() > 10_000;
    }

    /** Formato HLS progressivo (video+som) ate maxHeight;
     *  audio so, o HLS de audio se existir. */
    private org.json.JSONObject chooseHlsFormat(
            DownloadJob job, org.json.JSONObject info) {
        org.json.JSONArray formats = info.optJSONArray("formats");
        if (formats == null) return null;
        org.json.JSONObject best = null;
        int bestHeight = -1;
        double bestTbr = -1;
        for (int i = 0; i < formats.length(); i++) {
            org.json.JSONObject f = formats.optJSONObject(i);
            if (f == null) continue;
            String protocol = f.optString("protocol", "")
                    .toLowerCase(java.util.Locale.ROOT);
            String url = f.optString("url", "");
            boolean hls = protocol.contains("m3u8")
                    || url.toLowerCase(java.util.Locale.ROOT)
                            .contains(".m3u8");
            if (!hls || !url.startsWith("http")) continue;
            boolean hasVideo = !"none".equals(
                    f.optString("vcodec", "none"));
            boolean hasAudio = !"none".equals(
                    f.optString("acodec", "none"));
            if (job.audioOnly ? !hasAudio
                    : !(hasVideo && hasAudio)) {
                continue;
            }
            int height = f.optInt("height", 0);
            if (!job.audioOnly && height > job.maxHeight) {
                continue;
            }
            double tbr = f.optDouble("tbr", 0);
            if (job.audioOnly) {
                // So audio: faixa de audio pura se existir,
                // senao o progressivo mais leve (nao gastar
                // dados de video para um MP3).
                int score = hasVideo ? height : -1;
                if (best == null || score < bestHeight
                        || (score == bestHeight
                        && tbr < bestTbr)) {
                    best = f;
                    bestHeight = score;
                    bestTbr = tbr;
                }
            } else if (height > bestHeight
                    || (height == bestHeight && tbr > bestTbr)) {
                best = f;
                bestHeight = height;
                bestTbr = tbr;
            }
        }
        return best;
    }

    private org.json.JSONObject extractClient(DownloadJob job,
            String playerClient, boolean useCookies) {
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
            request.addOption("--extractor-args",
                    "youtube:player_client=" + playerClient);
            if (useCookies && job.cookieFile != null
                    && job.cookieFile.isFile()) {
                request.addOption("--cookies",
                        job.cookieFile.getAbsolutePath());
            }
            String pid = "vd-live-clip-" + System.nanoTime();
            Watchdog.watchdog(pid, 20000);
            String out = YoutubeDL.getInstance()
                    .execute(request, pid, null).getOut();
            return new org.json.JSONObject(out);
        } catch (Exception ignored) {
            return null;
        }
    }

    private Map<String, String> headersOf(DownloadJob job,
            org.json.JSONObject format, boolean sendCookies) {
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent",
                "Mozilla/5.0 (Linux; Android 14)"
                        + " AppleWebKit/537.36 (KHTML, like Gecko)"
                        + " Chrome/124.0 Mobile Safari/537.36");
        org.json.JSONObject raw =
                format.optJSONObject("http_headers");
        if (raw != null) {
            java.util.Iterator<String> keys = raw.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                // Cookie vem da sessao abaixo, nao duplicar.
                if (key.equalsIgnoreCase("Cookie")) continue;
                String value = raw.optString(key, "");
                if (!value.isEmpty()) headers.put(key, value);
            }
        }
        // Cookies da sessao so quando a extraccao os usou
        // (info inicial ou web_safari com cookies): em
        // extraccao anonima o URL ja vem assinado e mandar
        // a sessao pode ritmar/recusar o pedido.
        if (sendCookies && job.cookies != null
                && !job.cookies.isEmpty()
                && UrlUtils.isYouTubeUrl(job.url)) {
            headers.put("Cookie", job.cookies);
        }
        return headers;
    }

    // Blocos Range CURTOS (256 KB). Tabela de evidencias
    // dos testes dele, mesma live/rede: pedido de 1 MB ->
    // pico 1,88/media 1,04 MB/s (melhor medido); 2 MB ->
    // 0,65; segmento inteiro sem Range -> 0,56; range= de
    // 8 MB no URL -> 0,19; e a configuracao de 1 MB com
    // sub-blocos distribuidos + porta de 20 licencas caiu
    // para 0,07 sozinha. A velocidade cai monotonicamente
    // com o tamanho do pedido: o servidor entrega uma
    // rajada inicial e depois ritma o resto do pedido a
    // velocidade de reproducao, por isso pedidos curtos
    // colhem rajadas e pedidos longos passam a maior
    // parte do tempo ritmados. 256 KB e a alavanca nova
    // sobre a melhor base medida (12 ligacoes, Range no
    // header, tamanhos sondados por HEAD, cookies da
    // sessao); mais ligacoes (24-96) ja provaram nao
    // somar e so acrescentaram contencao.
    private static final long CHUNK_BYTES = 256L * 1024;
    // 12 trabalhadores = melhor configuracao medida
    // (24-96 nao somaram, so contencao).
    private static final int WORKERS_START = 12;
    private static final int WORKERS_STEP = 12;
    private static final int WORKERS_MAX = 12;

    /** Um sub-bloco Range de um segmento (end -1: segmento
     *  inteiro de tamanho desconhecido). */
    private static final class Chunk {
        final int seg;
        final long start;
        final long end;

        Chunk(int seg, long start, long end) {
            this.seg = seg;
            this.start = start;
            this.end = end;
        }
    }

    /** Sinal interno: via inteira ritmada, cair para Range. */
    private static final class WholeThrottledException
            extends Exception { }

    /** Segmentos do trecho: primeiro o metodo do
     *  DownloadService que o Sergio mandou -- segmento
     *  inteiro, 6 em paralelo, sem Range, sem sondagem
     *  HEAD, primeiro byte imediato, 4 tentativas por
     *  segmento -- adaptado a fila dele (streaming para
     *  ficheiro em vez de byte[] em memoria, progresso
     *  pelos bytes reais, pausa/cancelar, uma so
     *  notificacao). Se vier ritmado a assinatura ja
     *  medida nesta app (segmento inteiro a 0,06 MB/s),
     *  o detector corta cedo e cai para a via Range de
     *  256 KB intacta, em vez de ficar preso ate ao fim
     *  nem deitar fora a melhor configuracao medida
     *  (pico 1,88/media 1,04) sem prova nova. */
    private File[] downloadSegments(DownloadJob job,
            List<HlsPlaylist.Segment> wanted,
            Map<String, String> headers,
            Runnable onFirstByte) throws Exception {
        phase(job, "a ligar aos segmentos");
        java.util.concurrent.atomic.AtomicBoolean once =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        Runnable firstByteOnce = () -> {
            if (once.compareAndSet(false, true)
                    && onFirstByte != null) {
                onFirstByte.run();
            }
        };
        try {
            return downloadSegmentsWhole(job, wanted, headers,
                    firstByteOnce);
        } catch (WholeThrottledException throttled) {
            android.util.Log.i("MultiDownloader",
                    "trecho live: segmento inteiro ritmado, "
                            + "cai para Range 256 KB");
            // Bytes da via ritmada nao contam no progresso
            // da reserva (segmentos reescritos do zero).
            LiveProgress.clear(job);
            job.downloadedBytes = 0;
            job.downloading = false;
            ProgressUtils.resetSpeed(job);
            return downloadSegmentsRange(job, wanted, headers,
                    firstByteOnce);
        }
    }

    /** Segmento inteiro, 6 trabalhadores (o metodo dele),
     *  com detector de ritmo: passados 10 s activos abaixo
     *  de 200 KB/s no total e ainda com segmentos por
     *  fazer, aborta para a via Range. Pausa nao conta
     *  para o detector nem segura ligacao. */
    private File[] downloadSegmentsWhole(DownloadJob job,
            List<HlsPlaylist.Segment> wanted,
            Map<String, String> headers,
            Runnable onFirstByte) throws Exception {
        File[] files = new File[wanted.size()];
        for (int i = 0; i < wanted.size(); i++) {
            files[i] = new File(job.dir,
                    "live-seg-" + i + ".ts");
            try (RandomAccessFile raf = new RandomAccessFile(
                    files[i], "rw")) {
                raf.setLength(0);
            }
        }
        android.util.Log.i("MultiDownloader",
                "trecho live: " + wanted.size()
                        + " segmentos inteiros, 6 trabalhadores, "
                        + "sem Range nem sondagem");
        AtomicLong doneBytes = new AtomicLong(0);
        // Percentagem por segmentos no nosso jeito
        // (LiveProgress): total esperado da media real dos
        // segmentos feitos/conhecidos.
        LiveProgress progress = new LiveProgress();
        int progressTrack = progress.addTrack(wanted.size(), 0);
        java.util.concurrent.atomic.AtomicBoolean firstByte =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicBoolean throttled =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.Set<HttpURLConnection> active =
                java.util.Collections.synchronizedSet(
                        new java.util.HashSet<>());
        Exception[] failure = {null};
        AtomicInteger next = new AtomicInteger(0);
        AtomicInteger finished = new AtomicInteger(0);
        List<Thread> threads = new ArrayList<>();
        int workers = Math.min(6, wanted.size());
        for (int w = 0; w < workers; w++) {
            Thread th = new Thread(() -> {
                while (true) {
                    synchronized (failure) {
                        if (failure[0] != null) return;
                    }
                    if (throttled.get()
                            || YtDlpService.cancelledTokens
                                    .contains(job.token)) {
                        return;
                    }
                    int idx = next.getAndIncrement();
                    if (idx >= wanted.size()) return;
                    try {
                        long segmentBytes =
                                downloadWholeSegment(job,
                                wanted.get(idx), files[idx],
                                headers, active, throttled,
                                progress, progressTrack,
                                delta -> {
                                    long d = doneBytes
                                            .addAndGet(delta);
                                    if (d > 0 && firstByte
                                            .compareAndSet(false,
                                                    true)) {
                                        job.downloading = true;
                                        onFirstByte.run();
                                    }
                                    if (d > job.downloadedBytes) {
                                        job.downloadedBytes = d;
                                    }
                                });
                        progress.unitDone(progressTrack,
                                segmentBytes);
                        progress.publish(job);
                        finished.incrementAndGet();
                    } catch (Exception e) {
                        if (throttled.get()) return;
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
        }
        // Detector + notificacao de progresso (500 ms).
        long activeMs = 0;
        long lastTick = System.currentTimeMillis();
        long lastNotify = 0;
        while (true) {
            boolean anyAlive = false;
            for (Thread th : threads) {
                if (th.isAlive()) { anyAlive = true; break; }
            }
            if (!anyAlive) break;
            Thread.sleep(250);
            long now = System.currentTimeMillis();
            if (!job.paused) activeMs += now - lastTick;
            lastTick = now;
            if (!job.paused && now - lastNotify >= 500) {
                lastNotify = now;
                double speed = ProgressUtils.speedFromBytes(
                        job, doneBytes.get());
                s.notifications.notifyProgress(job,
                        "A descarregar..."
                                + ProgressUtils
                                        .progressBytesText(job)
                                + ProgressUtils.speedEtaText(
                                        job, speed),
                        0, true);
            }
            if (!throttled.get() && !job.paused
                    && activeMs >= 10000
                    && finished.get() < wanted.size()
                    && doneBytes.get() * 1000L / activeMs
                            < 200L * 1024) {
                throttled.set(true);
                synchronized (active) {
                    for (HttpURLConnection conn : active) {
                        conn.disconnect();
                    }
                }
            }
        }
        for (Thread th : threads) th.join();
        if (YtDlpService.cancelledTokens.contains(job.token)) {
            throw new DownloadCancelledException();
        }
        if (throttled.get()) throw new WholeThrottledException();
        if (failure[0] != null) throw failure[0];
        for (int i = 0; i < files.length; i++) {
            if (!files[i].isFile() || files[i].length() <= 0) {
                throw new java.io.IOException(
                        "segmento live vazio " + i);
            }
        }
        return files;
    }

    /** Um segmento inteiro com 4 tentativas (o get() dele),
     *  em streaming para o ficheiro. Retry recomeca o
     *  segmento mas o progresso so conta bytes novos
     *  alem do maximo ja alcancado, nunca a dobrar. */
    private long downloadWholeSegment(DownloadJob job,
            HlsPlaylist.Segment segment, File out,
            Map<String, String> headers,
            java.util.Set<HttpURLConnection> active,
            java.util.concurrent.atomic.AtomicBoolean throttled,
            LiveProgress progress, int progressTrack,
            ByteSink sink) throws Exception {
        long maxWritten = 0;
        Exception last = null;
        for (int attempt = 1; attempt <= 4; attempt++) {
            waitWhilePaused(job);
            if (throttled.get()) {
                throw new WholeThrottledException();
            }
            HttpURLConnection conn = null;
            long written = 0;
            int network = s.network.changes();
            try {
                conn = (HttpURLConnection)
                        new URL(segment.url).openConnection();
                active.add(conn);
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(20000);
                conn.setRequestProperty("Accept-Encoding",
                        "identity");
                for (Map.Entry<String, String> e
                        : headers.entrySet()) {
                    conn.setRequestProperty(e.getKey(),
                            e.getValue());
                }
                int code = conn.getResponseCode();
                if (code != 200) {
                    throw new java.io.IOException(
                            "HTTP " + code + " segmento live");
                }
                long expected = conn.getContentLengthLong();
                if (expected > 0 && attempt == 1) {
                    progress.unitKnown(progressTrack, expected);
                    progress.publish(job);
                }
                try (InputStream in = conn.getInputStream();
                     OutputStream os =
                             new FileOutputStream(out)) {
                    byte[] buf = new byte[128 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (YtDlpService.cancelledTokens
                                .contains(job.token)) {
                            throw new DownloadCancelledException();
                        }
                        if (throttled.get()) {
                            throw new WholeThrottledException();
                        }
                        if (job.paused) {
                            // Pausa nao segura a ligacao:
                            // sai e retoma o segmento depois.
                            throw new java.io.IOException(
                                    "pausado");
                        }
                        os.write(buf, 0, n);
                        written += n;
                        if (written > maxWritten) {
                            sink.onBytes(written - maxWritten);
                            maxWritten = written;
                        }
                    }
                }
                if (written == 0 || (expected > 0
                        && written != expected)) {
                    throw new java.io.IOException(
                            "segmento live truncado");
                }
                return written;
            } catch (DownloadCancelledException
                    | WholeThrottledException e) {
                throw e;
            } catch (Exception e) {
                if (YtDlpService.cancelledTokens
                        .contains(job.token)) {
                    throw new DownloadCancelledException();
                }
                if (throttled.get()) {
                    throw new WholeThrottledException();
                }
                last = e;
                if (s.network.recover(job, e, network)) {
                    // Pausa/queda da rede nao gasta tentativa: o topo do
                    // ciclo espera e retoma o segmento.
                    attempt--;
                } else if (attempt < 4) {
                    Thread.sleep(500L * attempt);
                }
            } finally {
                if (conn != null) {
                    active.remove(conn);
                    // Como no original dele: disconnect no
                    // fim de cada segmento.
                    conn.disconnect();
                }
            }
        }
        throw last != null ? last
                : new java.io.IOException("segmento live falhou");
    }

    /** Segmentos em paralelo (12 ligacoes, blocos 256 KB),
     *  progresso pelos bytes reais; pausa espera
     *  entre blocos e durante a leitura, como o segmentado.
     *  Reserva da via inteira quando esta vem ritmada. */
    private File[] downloadSegmentsRange(DownloadJob job,
            List<HlsPlaylist.Segment> wanted,
            Map<String, String> headers,
            Runnable onFirstByte) throws Exception {
        File[] files = new File[wanted.size()];
        for (int i = 0; i < wanted.size(); i++) {
            files[i] = new File(job.dir,
                    "live-seg-" + i + ".ts");
            // Reescrito do zero (retoma de pausa/reinicio
            // nao reutiliza segmentos de live: a janela
            // DVR ja andou).
            try (RandomAccessFile raf = new RandomAccessFile(
                    files[i], "rw")) {
                raf.setLength(0);
            }
        }
        // Sem sondagem HEAD (centenas de pedidos antes do
        // primeiro byte arrastavam a media) e sem segmento
        // inteiro sem Range (pedido aberto e ritmado a
        // velocidade de reproducao -- foi o que prendeu o
        // trecho longo a 0,56 MB/s): cada segmento e um
        // bloco, mas downloadChunk pede-o em Range
        // limitado de 256 KB de cada vez, como o trecho
        // normal, e aprende o tamanho no Content-Range.
        long[] sizes = probeSizes(job, wanted, headers);
        // Percentagem no nosso jeito: com tamanhos sondados
        // o total e exacto (soma); os nao sondados entram
        // pela media dos sondados (LiveProgress).
        {
            LiveProgress progress = new LiveProgress();
            int progressTrack = progress.addTrack(
                    wanted.size(), 0);
            for (long size : sizes) {
                if (size > 0) {
                    progress.unitKnown(progressTrack, size);
                }
            }
            progress.publish(job);
        }
        try {
            // Pool keep-alive >= ligacoes abertas (20+):
            // com 12, ligacoes alem do pool fechavam no fim
            // de cada bloco e pagavam handshake TLS novo.
            System.setProperty("http.maxConnections", "24");
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        List<Chunk> chunks = new ArrayList<>();
        for (int i = 0; i < wanted.size(); i++) {
            if (sizes[i] > 0) {
                for (long at = 0; at < sizes[i];
                        at += CHUNK_BYTES) {
                    chunks.add(new Chunk(i, at,
                            Math.min(sizes[i],
                                    at + CHUNK_BYTES)));
                }
            } else {
                chunks.add(new Chunk(i, 0, -1));
            }
        }
        android.util.Log.i("MultiDownloader",
                "trecho live: " + wanted.size() + " segmentos, "
                        + chunks.size() + " blocos (Range "
                        + "limitado), "
                        + Math.min(WORKERS_START, chunks.size())
                        + " trabalhadores, sem porta");
        AtomicLong doneBytes = new AtomicLong(0);
        java.util.concurrent.atomic.AtomicBoolean firstByte =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicLong notifyAt =
                new java.util.concurrent.atomic.AtomicLong(0);
        Exception[] failure = {null};
        AtomicInteger next = new AtomicInteger(0);
        List<Thread> threads =
                java.util.Collections.synchronizedList(
                        new ArrayList<>());
        Runnable workerTask = () -> {
            while (true) {
                synchronized (failure) {
                    if (failure[0] != null) return;
                }
                if (YtDlpService.cancelledTokens
                        .contains(job.token)) {
                    return;
                }
                int idx = next.getAndIncrement();
                if (idx >= chunks.size()) return;
                Chunk chunk = chunks.get(idx);
                try {
                    downloadChunk(job,
                            wanted.get(chunk.seg),
                            files[chunk.seg], chunk,
                            headers, delta -> {
                                long d = doneBytes
                                        .addAndGet(delta);
                                if (d > 0 && firstByte
                                        .compareAndSet(false,
                                                true)) {
                                    job.downloading = true;
                                    if (onFirstByte != null) {
                                        onFirstByte.run();
                                    }
                                }
                                if (d > job.downloadedBytes) {
                                    job.downloadedBytes = d;
                                }
                                long now = System
                                        .currentTimeMillis();
                                long last = notifyAt.get();
                                if (!job.paused
                                        && now - last >= 500
                                        && notifyAt
                                                .compareAndSet(
                                                        last, now)) {
                                    double speed =
                                            ProgressUtils
                                                    .speedFromBytes(
                                                            job, d);
                                    s.notifications
                                            .notifyProgress(job,
                                                    "A descarregar..."
                                                            + ProgressUtils
                                                                    .progressBytesText(job)
                                                            + ProgressUtils
                                                                    .speedEtaText(job, speed),
                                                    0, true);
                                }
                            });
                } catch (Exception e) {
                    synchronized (failure) {
                        if (failure[0] == null) {
                            failure[0] = e;
                        }
                    }
                    return;
                }
            }
        };
        java.util.function.IntConsumer spawnWorkers = count -> {
            for (int w = 0; w < count; w++) {
                Thread th = new Thread(workerTask);
                threads.add(th);
                th.start();
                // Arranque escalonado curto: ligacoes todas
                // no mesmo instante competiam no handshake.
                try { Thread.sleep(15); }
                catch (Exception ignored) { }
            }
        };
        int workers = Math.min(WORKERS_START, chunks.size());
        spawnWorkers.accept(workers);
        // Vagas adaptativas: de 4 em 4 s, se ainda ha blocos
        // que cheguem e a velocidade total somou com a vaga
        // anterior (ou e a primeira vaga), sobe mais uma.
        // Sem ganho, parou no tecto real da ligacao.
        long waveStartMs = System.currentTimeMillis();
        long waveStartBytes = 0;
        double lastWaveSpeed = -1;
        boolean scaling = true;
        while (true) {
            boolean anyAlive = false;
            synchronized (threads) {
                for (Thread th : threads) {
                    if (th.isAlive()) { anyAlive = true; break; }
                }
            }
            if (!anyAlive) break;
            Thread.sleep(500);
            long now = System.currentTimeMillis();
            if (!scaling || job.paused
                    || now - waveStartMs < 4000) {
                if (job.paused) {
                    waveStartMs = now;
                    waveStartBytes = doneBytes.get();
                }
                continue;
            }
            double speed = (doneBytes.get() - waveStartBytes)
                    * 1000.0 / (now - waveStartMs);
            waveStartMs = now;
            waveStartBytes = doneBytes.get();
            int remaining = chunks.size() - next.get();
            boolean gained = lastWaveSpeed < 0
                    || speed > lastWaveSpeed * 1.10;
            lastWaveSpeed = speed;
            if (!gained || remaining <= workers * 2
                    || workers >= WORKERS_MAX) {
                scaling = false;
                android.util.Log.i("MultiDownloader",
                        "trecho live: paralelismo fica em "
                                + workers + " ligacoes a "
                                + speed + " B/s");
                continue;
            }
            int add = Math.min(WORKERS_STEP,
                    Math.min(WORKERS_MAX - workers,
                            remaining));
            workers += add;
            spawnWorkers.accept(add);
            android.util.Log.i("MultiDownloader",
                    "trecho live: sobe para " + workers
                            + " ligacoes (velocidade "
                            + speed + " B/s)");
            // A janela seguinte mede ja com a vaga nova;
            // recomecar a contagem depois do arranque.
            waveStartMs = System.currentTimeMillis();
            waveStartBytes = doneBytes.get();
        }
        for (Thread th : threads) th.join();
        if (YtDlpService.cancelledTokens.contains(job.token)) {
            throw new DownloadCancelledException();
        }
        if (failure[0] != null) throw failure[0];
        for (int i = 0; i < files.length; i++) {
            if (!files[i].isFile() || files[i].length() <= 0
                    || (sizes[i] > 0
                            && files[i].length() != sizes[i])) {
                // Buraco/truncado nao se remuxa como se
                // estivesse inteiro.
                throw new java.io.IOException(
                        "segmento live incompleto " + i);
            }
        }
        return files;
    }


    /** Tamanhos dos segmentos por HEAD em paralelo (16).
     *  Com tamanho, cada segmento parte-se em sub-blocos
     *  Range de 1 MB distribuidos pela fila -- como o
     *  trecho normal, onde muitos Range curtos somam
     *  velocidade. Sem tamanho (HEAD recusado), o segmento
     *  vai num bloco so, pedido em Range limitado na mesma.
     *  A sondagem foi removida uma vez por arrastar a media
     *  em trechos longos, mas era ela que permitia os
     *  sub-blocos da melhor configuracao medida (pico
     *  1,88 MB/s); em paralelo a 16, centenas de HEAD sao
     *  segundos, nao minutos. */
    private long[] probeSizes(DownloadJob job,
            List<HlsPlaylist.Segment> wanted,
            Map<String, String> headers) {
        long[] sizes = new long[wanted.size()];
        java.util.Arrays.fill(sizes, -1);
        AtomicInteger nextProbe = new AtomicInteger(0);
        List<Thread> probes = new ArrayList<>();
        int count = Math.min(12, wanted.size());
        for (int w = 0; w < count; w++) {
            Thread th = new Thread(() -> {
                while (true) {
                    int idx = nextProbe.getAndIncrement();
                    if (idx >= wanted.size()) return;
                    HttpURLConnection conn = null;
                    try {
                        conn = (HttpURLConnection) new URL(
                                wanted.get(idx).url)
                                .openConnection();
                        conn.setRequestMethod("HEAD");
                        conn.setConnectTimeout(5000);
                        conn.setReadTimeout(5000);
                        for (Map.Entry<String, String> e
                                : headers.entrySet()) {
                            conn.setRequestProperty(e.getKey(),
                                    e.getValue());
                        }
                        if (conn.getResponseCode() == 200) {
                            long len = conn
                                    .getContentLengthLong();
                            if (len > 0) sizes[idx] = len;
                        }
                    } catch (Exception ignored) {
                        Quiet.note(ignored);
                    } finally {
                        if (conn != null) conn.disconnect();
                    }
                }
            });
            probes.add(th);
            th.start();
        }
        for (Thread th : probes) {
            try { th.join(); } catch (Exception ignored) { }
        }
        int known = 0;
        for (long size : sizes) if (size > 0) known++;
        android.util.Log.i("MultiDownloader",
                "trecho live: tamanhos sondados " + known
                        + "/" + sizes.length);
        return sizes;
    }

    private interface ByteSink {
        void onBytes(long delta);
    }

    /** Um segmento em Range limitado de 256 KB de cada vez,
     *  com retoma e reconexao de ligacao parada (abaixo de
     *  32 KB/s passados 8 s, fecha e refaz -- outra ligacao
     *  pode vir rapida; retomar e por Range, nao se perde
     *  nem se reconta nenhum byte).
     *
     *  Todo o pedido leva Range limitado, mesmo sem
     *  tamanho conhecido: pedido aberto (segmento inteiro
     *  sem Range) e ritmado pelo googlevideo a velocidade
     *  de reproducao -- era a diferenca para o trecho
     *  normal (6,57 MB/s em Range limitado) e prendeu a
     *  live a 0,56 MB/s mesmo com 24-96 ligacoes. O
     *  Content-Range da primeira resposta diz o tamanho
     *  total do segmento, por isso nao e preciso sondar
     *  HEAD antes. Servidor que ignore Range (200) so e
     *  aceite no inicio do segmento, como antes (outras
     *  plataformas); a meio, 200 gravaria no offset errado. */
    private void downloadChunk(DownloadJob job,
            HlsPlaylist.Segment segment, File out,
            Chunk chunk, Map<String, String> headers,
            ByteSink sink) throws Exception {
        waitWhilePaused(job);
        long written = 0;
        // Fim conhecido do bloco/segmento; -1 ate o
        // Content-Range o dizer.
        long knownEnd = chunk.end;
        int failures = 0;
        int slowReconnects = 0;
        // Sem range= no URL: testado e piorou (0,19 MB/s
        // contra 0,65 so com header) -- nos segmentos HLS
        // assinados o parametro nao e a via rapida do DASH
        // VOD e pode invalidar/ritmar o pedido. So header.
        boolean useRangeParam = false;
        // Reconexao so para ligacao praticamente parada.
        // O limiar anterior (256 KB/s aos 4 s) era churn:
        // com 24 ligacoes a 1,04 MB/s no total, cada uma faz
        // ~43 KB/s, TODAS passavam o limiar e eram fechadas
        // e refeitas a cada 4 s -- handshake TLS e Range
        // novos, janela TCP a zero, trabalhadores parados a
        // reconectar em vez de descarregar. O ritmo por
        // ligacao do HLS de live nao se cura reconectando a
        // mesma ligacao; cura-se com Range limitado (acima)
        // e mais ligacoes em paralelo (vagas adaptativas).
        // Aqui so se refaz quem esta mesmo parado.
        final long slowAfterMs = 8000;
        final long slowBelowBps = 32L * 1024;
        try (RandomAccessFile raf =
                     new RandomAccessFile(out, "rw")) {
            while (knownEnd < 0
                    || chunk.start + written < knownEnd) {
                waitWhilePaused(job);
                long beforeAttempt = written;
                int network = s.network.changes();
                long attemptStartMs = System.currentTimeMillis();
                boolean slowBreak = false;
                boolean cleanEof = false;
                boolean wholeSegment = false;
                long requestEnd = chunk.start + written
                        + CHUNK_BYTES;
                if (knownEnd > 0) {
                    requestEnd = Math.min(knownEnd, requestEnd);
                }
                // SEM porta global na live. O colapso para
                // 0,06-0,07 MB/s comecou com a porta (antes:
                // 0,56-1,88; com porta de 12: 0,20 contra
                // 5,42 do normal; porta de 20: 0,07 sozinha
                // e 0,06 contra 7,73 do normal simultaneo,
                // que prova a rede boa). A auditoria de
                // acquire/release nao achou vazamento, mas a
                // correlacao e a assinatura de uma so
                // ligacao efectiva mandam voltar a base
                // provada sem porta: as 12 ligacoes da live
                // sao ritmadas pelo servidor e quase nao
                // consomem largura, nao precisam de licenca
                // partilhada com downloads normais (esses
                // continuam na porta entre si).
                HttpURLConnection conn = null;
                try {
                    String reqUrl = segment.url;
                    if (useRangeParam) {
                        reqUrl += (reqUrl.contains("?") ? "&" : "?")
                                + "range=" + (chunk.start + written)
                                + "-" + (requestEnd - 1);
                    }
                    conn = (HttpURLConnection)
                            new URL(reqUrl).openConnection();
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
                    conn.setRequestProperty("Range",
                            "bytes=" + (chunk.start + written)
                                    + "-" + (requestEnd - 1));
                    int code = conn.getResponseCode();
                    if (code == 416 && written > 0
                            && knownEnd < 0) {
                        // Range alem do fim: o segmento ja
                        // veio inteiro no pedido anterior
                        // (tamanho multiplo exacto do bloco).
                        return;
                    }
                    if (code == 200 && useRangeParam
                            && conn.getContentLengthLong() > 0
                            && conn.getContentLengthLong()
                                    <= requestEnd - chunk.start
                                            - written) {
                        // range= aceite: corpo e a fatia
                        // pedida; se veio mais curta que o
                        // pedido, e o fim do segmento.
                        long len = conn.getContentLengthLong();
                        if (len < requestEnd - chunk.start
                                - written) {
                            knownEnd = chunk.start + written
                                    + len;
                            requestEnd = knownEnd;
                        }
                    } else if (code == 200 && written > 0
                            && useRangeParam) {
                        // range= ignorado a meio: corpo seria
                        // o segmento inteiro no offset errado.
                        // Desliga o parametro e refaz so com
                        // header Range.
                        useRangeParam = false;
                        throw new java.io.IOException(
                                "range= ignorado");
                    } else if (code == 200 && written == 0
                            && chunk.start == 0) {
                        // Servidor ignora Range: segmento
                        // inteiro nesta resposta, como antes.
                        wholeSegment = true;
                        long len = conn.getContentLengthLong();
                        if (len > 0) knownEnd = len;
                        requestEnd = knownEnd > 0 ? knownEnd
                                : Long.MAX_VALUE;
                    } else if (code != 206) {
                        throw new java.io.IOException("HTTP "
                                + code + " segmento live");
                    } else {
                        long total = contentRangeTotal(conn);
                        if (total > 0 && knownEnd < 0) {
                            knownEnd = total;
                        }
                    }
                    try (InputStream in =
                                 conn.getInputStream()) {
                        raf.seek(chunk.start + written);
                        // 128 KB: com ate 96 ligacoes, buffers
                        // de 512 KB eram ~48 MB de heap e GC a
                        // travar os trabalhadores.
                        byte[] buf = new byte[128 * 1024];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            if (YtDlpService.cancelledTokens
                                    .contains(job.token)) {
                                throw new DownloadCancelledException();
                            }
                            long room = requestEnd
                                    - chunk.start - written;
                            if (room <= 0) break;
                            int take = (int) Math.min(n, room);
                            raf.write(buf, 0, take);
                            written += take;
                            sink.onBytes(take);
                            if (job.paused) {
                                // Sair da leitura ao pausar:
                                // esperar aqui segurava a
                                // a ligacao e famintava os
                                // outros downloads. O ciclo
                                // espera no topo e retoma por
                                // Range; slowBreak impede ler
                                // isto como fim do segmento.
                                slowBreak = true;
                                break;
                            }
                            if (slowReconnects < 6
                                    && chunk.start + written
                                            < requestEnd
                                    && isSlowLive(attemptStartMs,
                                            written - beforeAttempt,
                                            slowAfterMs,
                                            slowBelowBps)) {
                                slowReconnects++;
                                slowBreak = true;
                                break;
                            }
                        }
                        cleanEof = !slowBreak;
                    }
                } catch (DownloadCancelledException ce) {
                    throw ce;
                } catch (Exception e) {
                    if (YtDlpService.cancelledTokens
                            .contains(job.token)) {
                        throw new DownloadCancelledException();
                    }
                    if (s.network.recover(job, e, network)) {
                        continue;
                    }
                    // Falha sem progresso ja nao mata o trecho
                    // inteiro a primeira (com muitas ligacoes,
                    // um 403/reset transitorio desistia para o
                    // ffmpeg numa ligacao): retry com espera
                    // crescente, retoma por Range dos bytes ja
                    // escritos. So desiste apos 4 falhas
                    // seguidas sem progresso entre elas.
                    if (written > beforeAttempt) {
                        failures = 0;
                    }
                    if (++failures > 4) {
                        throw e;
                    }
                    try {
                        Thread.sleep(300L * failures);
                    } catch (Exception ignored) { }
                    continue;
                } finally {
                    // Keep-alive: resposta lida ate ao fim sem
                    // disconnect reutiliza a ligacao TLS no
                    // pedido seguinte; disconnect so em
                    // falha/reconexao.
                    if (conn != null && !cleanEof) {
                        conn.disconnect();
                    }
                }
                if (wholeSegment && !slowBreak) {
                    if (written == 0) {
                        throw new java.io.IOException(
                                "segmento live vazio");
                    }
                    if (knownEnd > 0 && written < knownEnd) {
                        throw new java.io.IOException(
                                "segmento live truncado");
                    }
                    return;
                }
                if (written == beforeAttempt) {
                    if (++failures > 4) {
                        throw new java.io.IOException(
                                "bloco live sem progresso");
                    }
                    continue;
                }
                failures = 0;
                long elapsed = System.currentTimeMillis()
                        - attemptStartMs;
                if (elapsed > 0 && (written - beforeAttempt)
                        * 1000L / elapsed >= 128L * 1024) {
                    slowReconnects = 0;
                }
                // Resposta curta sem tamanho conhecido e sem
                // reconexao: EOF antes do bloco cheio e o
                // fim do segmento.
                if (knownEnd < 0 && !slowBreak
                        && chunk.start + written < requestEnd) {
                    return;
                }
            }
        }
        if (written == 0) {
            throw new java.io.IOException("segmento live vazio");
        }
    }

    /** Total do Content-Range (bytes a-b/total); -1 se o
     *  servidor nao o disser. */
    private static long contentRangeTotal(
            HttpURLConnection conn) {
        String value = conn.getHeaderField("Content-Range");
        if (value == null) return -1;
        int slash = value.lastIndexOf('/');
        if (slash < 0) return -1;
        try {
            return Long.parseLong(
                    value.substring(slash + 1).trim());
        } catch (Exception ignored) {
            return -1;
        }
    }

    private static boolean isSlowLive(long attemptStartMs,
            long attemptBytes, long afterMs, long belowBps) {
        long elapsed = System.currentTimeMillis()
                - attemptStartMs;
        return elapsed >= afterMs
                && attemptBytes * 1000L / elapsed < belowBps;
    }

    private void waitWhilePaused(DownloadJob job) throws Exception {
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

    /** TS -> MP4/M4A por copia, ou MP3 192 kbps, com o
     *  ffmpeg embutido sobre o ficheiro local. */
    private void remux(DownloadJob job, File in, File out)
            throws Exception {
        // Init em fundo desde o arranque directo:
        // aqui, com os segmentos ja ca, espera-se por
        // ele (pacotes extraidos) em vez de antes do
        // primeiro byte.
        com.sergio.multidownload.services.YtDlpRuntime
                .ensureInit(s);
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
        List<String> cmd = new ArrayList<>();
        cmd.add(ffmpeg.getAbsolutePath());
        cmd.add("-y");
        cmd.add("-v");
        cmd.add("error");
        cmd.add("-i");
        cmd.add(in.getAbsolutePath());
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
            cmd.add("-c");
            cmd.add("copy");
            cmd.add("-bsf:a");
            cmd.add("aac_adtstoasc");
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
                            "ffmpeg live falhou (" + code + ") "
                                    + log.toString().trim());
                }
                return;
            } catch (IllegalThreadStateException running) {
                if (System.currentTimeMillis() > deadline) {
                    proc.destroy();
                    throw new java.io.IOException(
                            "ffmpeg live demorou demais");
                }
                Thread.sleep(100);
            }
        }
    }
}
