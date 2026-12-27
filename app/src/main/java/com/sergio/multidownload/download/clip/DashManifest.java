package com.sergio.multidownload.download.clip;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** MPD com SegmentTemplate + SegmentTimeline (o formato
 *  das lives em DASH), do DashManifest que o Sergio
 *  mandou: faixas video/audio com segmentos ancorados em
 *  hora real (availabilityStartTime - presentationTime
 *  Offset), seleccao por epoch como no prototipo.
 *  Adaptacoes: pacote/arquivo separados da app, Segment
 *  proprio, parser endurecido contra XXE (o MPD vem da
 *  rede; DOCTYPE/entidades externas recusados), e
 *  SegmentTemplate@duration SEM SegmentTimeline (o
 *  outro modo live do DASH, segmentos de duracao fixa
 *  por $Number$/$Time$ contados do startNumber ate a
 *  borda da live): sem ele, manifesto assim dava «sem
 *  SegmentTimeline», a via morria antes do primeiro
 *  byte e o trecho ficava preso em «a preparar» na
 *  reserva lenta. Template tambem pode vir no Period
 *  (heranca DASH) e o tipo no contentType do set. */
final class DashManifest {
    static final class Segment {
        final String url;
        final long startMs; // hora real (epoch)
        final long durationMs;

        Segment(String url, long startMs, long durationMs) {
            this.url = url;
            this.startMs = startMs;
            this.durationMs = durationMs;
        }
    }

    static final class Track {
        String mime;
        String codecs;
        String init;
        long bandwidth;
        long height;
        long timescale;
        long zeroMs; // hora real correspondente a t=0
        final List<Segment> segments = new ArrayList<>();
        // Template do primeiro segmento listado, para
        // estender a janela para tras (extendBack).
        URI baseUri;
        String mediaTemplate;
        String representationId;
        long firstIndex;
        long firstTime;
        long firstDurationUnits;
        // Facebook: numero mais antigo pedivel (-1: nao diz)
        // e duracao media para estimar os anteriores.
        long oldestNumber = -1;
        long averageUnits;
        // Facebook: modelo por numero para os segmentos antigos.
        String predictedTemplate = "";
        // Hora real do inicio da live (FBStartPts); 0 se nao vier.
        long liveStartMs;
    }

    Track video;
    Track audio;

    // Tecto de segmentos por faixa: live de horas sao
    // milhares; 200 mil URLs longas por faixa (o tecto
    // antigo do r=-1/duration) sao dezenas de MB de heap
    // x2 faixas e fechavam a app com OutOfMemoryError a
    // processar o trecho. 30 mil a 2 s sao ~16 h.
    static final int MAX_SEGMENTS = 30000;

    private static final Pattern VARIABLE =
            Pattern.compile(
                    "\\$(RepresentationID|Bandwidth|Number|Time)"
                            + "(%0(\\d+)d)?\\$");

    static DashManifest parse(String url, String xml,
                              int maxHeight) throws Exception {
        return parse(url, xml, maxHeight, 0);
    }

    /** liveStartEpochMs: ancora quando o MPD nao traz
     *  availabilityStartTime (o do Facebook pode vir so
     *  com publishTime): sem ela zeroMs ficava ~0, os
     *  segmentos nasciam em 1970 e a seleccao por epoch
     *  nao encontrava nada. Correccao provada mantida
     *  sobre a base nova do Sergio. */
    static DashManifest parse(String url, String xml,
                              int maxHeight,
                              long liveStartEpochMs)
            throws Exception {
        DocumentBuilderFactory factory =
                DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(false);
        factory.setExpandEntityReferences(false);
        try {
            factory.setFeature(
                    "http://apache.org/xml/features/"
                            + "disallow-doctype-decl", true);
        } catch (Exception ignored) {
        }
        try {
            factory.setFeature(
                    "http://xml.org/sax/features/"
                            + "external-general-entities", false);
            factory.setFeature(
                    "http://xml.org/sax/features/"
                            + "external-parameter-entities",
                    false);
        } catch (Exception ignored) {
        }
        Element mpd = factory.newDocumentBuilder()
                .parse(new ByteArrayInputStream(
                        // O Facebook chega a mandar "&" soltos, que o XML nao aceita.
                        xml.replaceAll("&(?!(amp|lt|gt|quot|apos|#[0-9]+|#x[0-9a-fA-F]+);)", "&amp;")
                        .getBytes(StandardCharsets.UTF_8)))
                .getDocumentElement();
        String start = mpd.getAttribute("availabilityStartTime");
        long availability = parseEpochMs(start);
        if (availability <= 0) {
            availability = liveStartEpochMs;
        }
        List<Element> periods = children(mpd, "Period");
        if (periods.isEmpty()) {
            throw new IllegalStateException("MPD sem periodos.");
        }
        Element period = periods.get(periods.size() - 1);
        long periodStartMs = parseDurationMs(
                period.getAttribute("start"));
        if (availability > 0 && periodStartMs > 0) {
            availability += periodStartMs;
        }
        URI base = resolve(resolve(URI.create(url), mpd), period);
        // Fim conhecido da apresentacao (estatico): sem
        // timeline, e ele que diz quantos segmentos ha.
        long presentationMs = 0;
        String mpdDuration =
                mpd.getAttribute("mediaPresentationDuration");
        if (!mpdDuration.isEmpty()) {
            try {
                presentationMs = java.time.Duration
                        .parse(mpdDuration).toMillis();
            } catch (Exception ignored) {
            }
        }

        // Facebook: hora real exata da imagem (availabilityStartTime
        // vem ~20 s ao lado).
        long server = number(mpd.getAttribute("currentServerTimeMs"), 0);
        long lastFrame = number(mpd.getAttribute("lastVideoFrameTs"), 0);
        if (server > 0 && lastFrame > 0) availability = server - lastFrame;

        DashManifest out = new DashManifest();
        // Escolher as representacoes ANTES de construir
        // segmentos: antes cada representacao "melhor"
        // construia a lista inteira de segmentos e deitava
        // a anterior fora -- num MPD do Facebook com muitas
        // qualidades isso multiplicava a memoria do parse
        // e fechava a app a processar o trecho.
        List<Object[]> videoCands = new ArrayList<>();
        List<Object[]> audioCands = new ArrayList<>();
        for (Element set : children(period, "AdaptationSet")) {
            URI setBase = resolve(base, set);
            for (Element rep : children(set, "Representation")) {
                String mime = first(rep, set, "mimeType");
                if (mime.isEmpty()) {
                    String contentType =
                            set.getAttribute("contentType");
                    if ("video".equals(contentType)
                            || "audio".equals(contentType)) {
                        mime = contentType + "/mp4";
                    }
                }
                boolean isVideo = mime.startsWith("video");
                if (!isVideo && !mime.startsWith("audio")) {
                    continue;
                }
                Object[] cand = {set, rep, resolve(setBase, rep),
                        mime, first(rep, set, "codecs"),
                        repHeight(rep, set),
                        number(rep.getAttribute("bandwidth"), 0)};
                (isVideo ? videoCands : audioCands).add(cand);
            }
        }
        // Video: maior altura ate maxHeight (todas acima:
        // a menor); audio: maior bitrate.
        videoCands.sort((a, b) -> {
            long ha = (Long) a[5], hb = (Long) b[5];
            boolean fa = ha <= maxHeight, fb = hb <= maxHeight;
            if (fa != fb) return fa ? -1 : 1;
            if (ha != hb) return Long.compare(
                    fa ? hb : ha, fa ? ha : hb);
            return Long.compare((Long) b[6], (Long) a[6]);
        });
        audioCands.sort((a, b) ->
                Long.compare((Long) b[6], (Long) a[6]));
        out.video = buildFirst(videoCands, period,
                availability, presentationMs);
        out.audio = buildFirst(audioCands, period,
                availability, presentationMs);
        if (out.video == null && out.audio == null) {
            throw new IllegalStateException(
                    "Formato de MPD nao suportado "
                            + "(sem SegmentTimeline/duration).");
        }
        return out;
    }

    private static Track buildFirst(List<Object[]> cands,
                                    Element period,
                                    long availability,
                                    long presentationMs) {
        for (Object[] cand : cands) {
            Track track = track((Element) cand[1],
                    (Element) cand[0], period, (URI) cand[2],
                    availability, presentationMs);
            if (track == null) continue;
            track.mime = (String) cand[3];
            track.codecs = (String) cand[4];
            track.height = (Long) cand[5];
            track.bandwidth = (Long) cand[6];
            return track;
        }
        return null;
    }

    private static Track track(Element rep, Element set,
                               Element period, URI base,
                               long availability,
                               long presentationMs) {
        // Heranca DASH: Period -> AdaptationSet ->
        // Representation, o de baixo sobrepoe-se.
        List<Element> templates = new ArrayList<>(
                children(period, "SegmentTemplate"));
        templates.addAll(children(set, "SegmentTemplate"));
        templates.addAll(children(rep, "SegmentTemplate"));
        String media = "";
        String init = "";
        String scale = "";
        String offset = "";
        String startNumber = "";
        String duration = "";
        Element timeline = null;
        for (Element t : templates) {
            if (t.hasAttribute("media")) {
                media = t.getAttribute("media");
            }
            if (t.hasAttribute("initialization")) {
                init = t.getAttribute("initialization");
            }
            if (t.hasAttribute("timescale")) {
                scale = t.getAttribute("timescale");
            }
            if (t.hasAttribute("presentationTimeOffset")) {
                offset = t.getAttribute(
                        "presentationTimeOffset");
            }
            if (t.hasAttribute("startNumber")) {
                startNumber = t.getAttribute("startNumber");
            }
            if (t.hasAttribute("duration")) {
                duration = t.getAttribute("duration");
            }
            if (!children(t, "SegmentTimeline").isEmpty()) {
                timeline = children(t, "SegmentTimeline").get(0);
            }
        }
        long segmentDuration = number(duration, 0);
        if ((timeline == null && segmentDuration <= 0)
                || media.isEmpty() || init.isEmpty()) {
            return null;
        }
        Track track = new Track();
        track.timescale = Math.max(1, number(scale, 1));
        long offsetUnits = number(offset, 0);
        track.zeroMs = availability
                - offsetUnits * 1000 / track.timescale;
        String id = rep.getAttribute("id");
        long bandwidth = number(rep.getAttribute("bandwidth"), 0);
        track.init = base.resolve(
                fill(init, id, bandwidth, 0, 0)).toString();
        track.baseUri = base;
        track.mediaTemplate = media;
        track.representationId = id;
        long index = number(startNumber, 1);
        track.firstIndex = index;
        if (timeline == null) {
            // Duration fixa sem timeline: segmentos do
            // startNumber ate a borda (live: agora; com
            // duracao da apresentacao: o fim dela). O
            // $Time$ comeca no presentationTimeOffset.
            long durationMs = Math.max(1,
                    segmentDuration * 1000 / track.timescale);
            long endMs = presentationMs > 0
                    ? track.zeroMs + offsetUnits * 1000
                            / track.timescale + presentationMs
                    : System.currentTimeMillis();
            long time = offsetUnits;
            track.firstTime = time;
            track.firstDurationUnits = segmentDuration;
            long startMs = track.zeroMs
                    + time * 1000 / track.timescale;
            while (startMs < endMs
                    && track.segments.size() < MAX_SEGMENTS) {
                String segment = base.resolve(fill(media, id,
                        bandwidth, index++, time)).toString();
                track.segments.add(new Segment(segment,
                        startMs, durationMs));
                time += segmentDuration;
                startMs += durationMs;
            }
            return track.segments.isEmpty() ? null : track;
        }
        // Facebook numera a partir do FIM da timeline: a
        // ultima entrada e FBPredictedMediaEndNumber.
        String endNumber = timeline.getAttribute(
                "FBPredictedMediaEndNumber");
        if (number(endNumber, -1) >= 0) {
            long entries = 0;
            long units = 0;
            for (Element s : children(timeline, "S")) {
                long n = 1 + Math.max(0,
                        number(s.getAttribute("r"), 0));
                entries += n;
                units += n * number(s.getAttribute("d"), 0);
            }
            index = number(endNumber, -1) - entries + 1;
            track.predictedTemplate =
                    timeline.getAttribute("FBPredictedMedia");
            long startPts = number(
                    timeline.getAttribute("FBStartPts"), -1);
            if (startPts >= 0) {
                track.liveStartMs = track.zeroMs
                        + startPts * 1000 / track.timescale;
            }
            track.oldestNumber = number(timeline.getAttribute(
                    "FBPredictedMediaStartNumber"), -1);
            // A unidade de FBAverageDuration nao esta
            // confirmada: so se usa se bater com a timeline.
            long mean = entries > 0 ? units / entries : 0;
            long average = number(timeline.getAttribute(
                    "FBAverageDuration"), 0);
            track.averageUnits = average > mean / 2
                    && average < mean * 2 ? average : mean;
        }
        long time = 0;
        java.util.List<Element> runs = children(timeline, "S");
        for (int run = 0; run < runs.size(); run++) {
            Element s = runs.get(run);
            time = number(s.getAttribute("t"), time);
            long d = number(s.getAttribute("d"), 0);
            if (d <= 0) continue;
            long repeats = number(s.getAttribute("r"), 0);
            if (repeats < 0) {
                // r=-1: repete ate ao proximo S, ao fim da
                // apresentacao ou a borda da live (correccao
                // provada: como um so segmento, a validacao
                // do fim falhava sempre nestes manifestos).
                long endTime;
                if (run + 1 < runs.size()
                        && runs.get(run + 1).hasAttribute("t")) {
                    endTime = number(runs.get(run + 1)
                            .getAttribute("t"), time + d);
                } else if (presentationMs > 0) {
                    endTime = offsetUnits + presentationMs
                            * track.timescale / 1000;
                } else if (availability > 0) {
                    endTime = offsetUnits
                            + (System.currentTimeMillis()
                                    - availability)
                                    * track.timescale / 1000;
                } else {
                    endTime = time + d;
                }
                repeats = Math.min(
                        (long) MAX_SEGMENTS
                                - track.segments.size(),
                        Math.max(0,
                        (endTime - time + d - 1) / d - 1));
            }
            for (long i = 0; i <= repeats; i++) {
                if (track.segments.isEmpty()) {
                    track.firstIndex = index;
                    track.firstTime = time;
                    track.firstDurationUnits = d;
                }
                String segment = base.resolve(fill(media, id,
                        bandwidth, index++, time)).toString();
                track.segments.add(new Segment(segment,
                        track.zeroMs
                                + time * 1000 / track.timescale,
                        Math.max(1,
                                d * 1000 / track.timescale)));
                time += d;
                if (track.segments.size() >= MAX_SEGMENTS) {
                    return track;
                }
            }
        }
        return track.segments.isEmpty() ? null : track;
    }

    /** Estende a janela do manifesto para tras, a ideia
     *  central do HlsPlaylist do Sergio aplicada ao DASH:
     *  a SegmentTimeline de uma live so lista os ultimos
     *  segmentos, mas o template $Number$/$Time$ gera os
     *  anteriores decrementando numero/tempo -- sem isto,
     *  trecho com inicio anterior a janela era recusado
     *  («fora da janela») e caia para o
     *  --download-sections do ffmpeg numa so ligacao, a
     *  velocidade de reproducao (captura dele: Facebook
     *  Live a 0,13 MB/s com /final no detalhe, assinatura
     *  da reserva, nao desta via). Devolve quantos
     *  segmentos sintetizou; se ja tiverem saido do DVR
     *  do servidor, o GET falha e a reserva trata, nunca
     *  se entrega outro intervalo em silencio. */
    int extendBack(Track track, long fromMs) {
        if (track == null || track.segments.isEmpty()
                || track.mediaTemplate == null
                || track.baseUri == null) {
            return 0;
        }
        Segment first = track.segments.get(0);
        if (first.startMs <= fromMs) return 0;
        long stepUnits = track.averageUnits > 0
                ? track.averageUnits : track.firstDurationUnits;
        long durationMs = stepUnits * 1000 / track.timescale;
        if (durationMs <= 0) {
            return 0;
        }
        long count = (first.startMs - fromMs
                + durationMs - 1) / durationMs;
        // Tectos de sanidade: numero/tempo sintetizados
        // nao descem abaixo de zero e trecho de horas sao
        // milhares de segmentos, nao milhoes.
        count = Math.min(count, Math.max(0L,
                (long) MAX_SEGMENTS - track.segments.size()));
        boolean predicted = !track.predictedTemplate.isEmpty();
        String template = predicted
                ? track.predictedTemplate : track.mediaTemplate;
        if (template.contains("$Number")) {
            long oldest = track.oldestNumber >= 0
                    ? track.oldestNumber : 1;
            count = Math.min(count,
                    Math.max(0, track.firstIndex - oldest));
        }
        if (template.contains("$Time")) {
            count = Math.min(count, track.firstTime
                    / stepUnits);
        }
        if (count <= 0) return 0;
        List<Segment> earlier = new ArrayList<>();
        for (long k = count; k >= 1; k--) {
            String url = track.baseUri.resolve(fill(
                    template,
                    track.representationId, track.bandwidth,
                    track.firstIndex - k,
                    track.firstTime
                            - k * stepUnits))
                    .toString();
            if (predicted) {
                // Como o leitor do Facebook pede os antigos.
                url += (url.contains("?") ? "&" : "?") + "_nc_sc=1";
            }
            earlier.add(new Segment(url,
                    first.startMs - k * durationMs,
                    durationMs));
        }
        track.segments.addAll(0, earlier);
        return (int) count;
    }

    /** Tira os segmentos anteriores a fromMs (ja apagados
     *  no servidor), como o trim do prototipo. */
    void trim(long fromMs) {
        for (Track t : new Track[]{video, audio}) {
            if (t == null) continue;
            // Indice de corte + subList: remove(0) em ciclo
            // era O(n^2) -- com dezenas de milhares de
            // segmentos prendia a thread minutos a copiar
            // o array e a app parecia morta/fechava.
            int cut = 0;
            while (cut < t.segments.size() - 1
                    && t.segments.get(cut).startMs < fromMs) {
                cut++;
            }
            if (cut > 0) {
                t.segments.subList(0, cut).clear();
            }
        }
    }

    /** MPD fixo para a pre-visualizacao (o toStaticMpd do
     *  prototipo): SegmentList com todos os segmentos
     *  disponiveis e o zero em originMs, para o ExoPlayer
     *  fazer seek por todo o historico em vez de so pelos
     *  ultimos segundos da timeline dinamica. As unidades
     *  t/d reconstroem-se da hora real de cada segmento. */
    void writeStaticMpd(java.io.Writer out, long originMs)
            throws java.io.IOException {
        // Escrito em streaming para o ficheiro: como String
        // era dezenas de MB x3 copias (StringBuilder +
        // toString + getBytes) e rebentava a heap.
        long end = originMs;
        if (video != null) {
            for (Segment s : video.segments) {
                end = Math.max(end, s.startMs + s.durationMs);
            }
        }
        out.write("<?xml version=\"1.0\"?>\n"
                + "<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\""
                + " type=\"static\""
                + " profiles=\"urn:mpeg:dash:profile:isoff-main:2011\""
                + " minBufferTime=\"PT2S\""
                + " mediaPresentationDuration=\"PT"
                + (end - originMs) / 1000.0
                + "S\"><Period>");
        for (Track t : new Track[]{video, audio}) {
            if (t == null || t.segments.isEmpty()) continue;
            long pto = (originMs - t.zeroMs)
                    * t.timescale / 1000;
            out.write("<AdaptationSet mimeType=\""
                    + escape(t.mime)
                    + "\"><Representation id=\""
                    + (t.mime == null || t.mime.isEmpty()
                            ? "x" : t.mime.substring(0, 1))
                    + "\" codecs=\""
                    + escape(t.codecs == null ? "" : t.codecs)
                    + "\" bandwidth=\""
                    + Math.max(1, t.bandwidth)
                    + "\"><SegmentList timescale=\""
                    + t.timescale
                    + "\" presentationTimeOffset=\""
                    + pto
                    + "\"><Initialization sourceURL=\""
                    + escape(t.init)
                    + "\"/><SegmentTimeline>");
            for (Segment s : t.segments) {
                long time = Math.round(
                        (s.startMs - t.zeroMs)
                                * (double) t.timescale / 1000);
                long duration = Math.max(1, Math.round(
                        s.durationMs
                                * (double) t.timescale / 1000));
                out.write("<S t=\"" + time
                        + "\" d=\"" + duration + "\"/>");
            }
            out.write("</SegmentTimeline>");
            for (Segment s : t.segments) {
                out.write("<SegmentURL media=\""
                        + escape(s.url) + "\"/>");
            }
            out.write("</SegmentList></Representation>"
                    + "</AdaptationSet>");
        }
        out.write("</Period></MPD>");
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace("\"", "&quot;");
    }

    /** Segmentos que tocam o intervalo [fromMs, toMs). */
    static List<Segment> select(List<Segment> all,
                                long fromMs, long toMs) {
        List<Segment> out = new ArrayList<>();
        for (Segment s : all) {
            if (s.startMs + s.durationMs > fromMs
                    && s.startMs < toMs) {
                out.add(s);
            }
        }
        return out;
    }

    private static String fill(String template, String id,
                               long bandwidth, long number,
                               long time) {
        Matcher m = VARIABLE.matcher(template);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String name = m.group(1);
            String value = name.equals("RepresentationID")
                    ? id
                    : String.valueOf(name.equals("Number")
                            ? number
                            : name.equals("Time")
                                    ? time : bandwidth);
            if (m.group(3) != null) {
                value = String.format(Locale.US,
                        "%0" + m.group(3) + "d",
                        Long.parseLong(value));
            }
            m.appendReplacement(out,
                    Matcher.quoteReplacement(value));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static List<Element> children(Element parent,
                                          String name) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null;
             n = n.getNextSibling()) {
            if (n instanceof Element
                    && n.getNodeName().equals(name)) {
                out.add((Element) n);
            }
        }
        return out;
    }

    private static URI resolve(URI base, Element element) {
        List<Element> urls = children(element, "BaseURL");
        return urls.isEmpty() ? base
                : base.resolve(
                        urls.get(0).getTextContent().trim());
    }

    private static String first(Element a, Element b,
                                String name) {
        return a.hasAttribute(name)
                ? a.getAttribute(name) : b.getAttribute(name);
    }

    private static long number(String value, long fallback) {
        if (value == null || value.isEmpty()) return fallback;
        try {
            return Long.parseLong(value.trim());
        } catch (Exception ignored) {
            return fallback;
        }
    }

    /** Altura da representacao: height, maxHeight do set,
     *  id tipo "720p" ou largura 16:9. Sem isto, manifesto
     *  sem height em todas as reps escolhia o maior
     *  bitrate ignorando a qualidade pedida -- trecho
     *  muito maior/lento que o escolhido no dialogo. */
    private static long repHeight(Element rep, Element set) {
        long height = number(rep.getAttribute("height"), 0);
        if (height > 0) return height;
        height = number(set.getAttribute("maxHeight"), 0);
        if (height > 0) return height;
        String id = rep.getAttribute("id");
        java.util.regex.Matcher m = Pattern.compile(
                "(\\d{3,4})p").matcher(id == null ? "" : id);
        if (m.find()) return Long.parseLong(m.group(1));
        long width = number(rep.getAttribute("width"), 0);
        if (width <= 0) {
            width = number(set.getAttribute("maxWidth"), 0);
        }
        return width > 0 ? width * 9 / 16 : 0;
    }

    /** Epoch ms de um dateTime do MPD, com ou sem fuso;
     *  0 se nao der. OffsetDateTime.parse sozinho rebentava
     *  com "2026-12-27T14:00:00" sem offset e a via morria
     *  no parse antes do primeiro byte. */
    private static long parseEpochMs(String value) {
        if (value == null || value.isEmpty()) return 0;
        String v = value.trim();
        try {
            return OffsetDateTime.parse(v).toInstant()
                    .toEpochMilli();
        } catch (Exception ignored) {
        }
        try {
            return java.time.Instant.parse(v).toEpochMilli();
        } catch (Exception ignored) {
        }
        try {
            return java.time.LocalDateTime.parse(v)
                    .toInstant(java.time.ZoneOffset.UTC)
                    .toEpochMilli();
        } catch (Exception ignored) {
            return 0;
        }
    }

    private static long parseDurationMs(String value) {
        if (value == null || value.isEmpty()) return 0;
        try {
            return java.time.Duration.parse(value.trim())
                    .toMillis();
        } catch (Exception ignored) {
            return 0;
        }
    }

}
