package com.sergio.multidownload.download.clip;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Playlist HLS de uma live (master ou media): segmentos
 *  com duracao, para descarregar so os do intervalo do
 *  trecho. O ffmpeg faz seek mal em HLS de live do YouTube
 *  (bug conhecido: --download-sections devolve o ultimo
 *  minuto em vez do intervalo pedido), por isso os
 *  segmentos sao escolhidos aqui, pela linha do tempo da
 *  propria playlist. */
final class HlsPlaylist {
    static final class Segment {
        String url;
        double durationSec;
        // Instante absoluto do segmento (epoch ms) quando a
        // playlist traz EXT-X-PROGRAM-DATE-TIME; 0 se nao.
        long programDateMs;
    }

    static final class Variant {
        String url;
        int height;
        long bandwidth;
    }

    final List<Segment> segments = new ArrayList<>();
    final List<Variant> variants = new ArrayList<>();
    boolean endList;

    double totalDurationSec() {
        double total = 0;
        for (Segment s : segments) total += s.durationSec;
        return total;
    }

    /** Le e interpreta uma playlist; null se nao for HLS. */
    static HlsPlaylist fetch(String url,
                             Map<String, String> headers)
            throws Exception {
        HttpURLConnection conn = (HttpURLConnection)
                new URL(url).openConnection();
        try {
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(15000);
            if (headers != null) {
                for (Map.Entry<String, String> e
                        : headers.entrySet()) {
                    conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            if (conn.getResponseCode() != 200) return null;
            HlsPlaylist playlist = new HlsPlaylist();
            double pendingDuration = -1;
            long pendingDateMs = 0;
            // Relogio absoluto da playlist: um
            // PROGRAM-DATE-TIME explicito fixa-o e cada
            // segmento seguinte avanca-o pela sua duracao
            // (ideia do HlsPlaylist que o Sergio mandou).
            // Antes so o segmento com a etiqueta levava
            // data e os seguintes ficavam a 0, o que
            // impedia ancorar a seleccao em hora real.
            long clockMs = 0;
            Variant pendingVariant = null;
            try (InputStream in = conn.getInputStream();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(in,
                                 StandardCharsets.UTF_8))) {
                String line;
                boolean sawHeader = false;
                while ((line = reader.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty()) continue;
                    if (!sawHeader) {
                        if (!line.startsWith("#EXTM3U")) return null;
                        sawHeader = true;
                        continue;
                    }
                    if (line.startsWith("#EXT-X-STREAM-INF:")) {
                        pendingVariant = new Variant();
                        pendingVariant.height = intAttr(line,
                                "RESOLUTION=", 1);
                        pendingVariant.bandwidth = longAttr(line,
                                "BANDWIDTH=");
                    } else if (line.startsWith("#EXTINF:")) {
                        String value = line.substring(8);
                        int comma = value.indexOf(',');
                        if (comma >= 0) {
                            value = value.substring(0, comma);
                        }
                        try {
                            pendingDuration =
                                    Double.parseDouble(value.trim());
                        } catch (Exception ignored) {
                            pendingDuration = -1;
                        }
                    } else if (line.startsWith(
                            "#EXT-X-PROGRAM-DATE-TIME:")) {
                        pendingDateMs = parseDateMs(
                                line.substring(25).trim());
                    } else if (line.startsWith("#EXT-X-ENDLIST")) {
                        playlist.endList = true;
                    } else if (!line.startsWith("#")) {
                        String resolved = new URL(new URL(url), line)
                                .toString();
                        if (pendingVariant != null) {
                            pendingVariant.url = resolved;
                            playlist.variants.add(pendingVariant);
                            pendingVariant = null;
                        } else if (pendingDuration > 0) {
                            Segment segment = new Segment();
                            segment.url = resolved;
                            segment.durationSec = pendingDuration;
                            if (pendingDateMs > 0) {
                                clockMs = pendingDateMs;
                            }
                            segment.programDateMs = clockMs;
                            if (clockMs > 0) {
                                clockMs += Math.round(
                                        pendingDuration * 1000);
                            }
                            if (playlist.segments.size()
                                    >= 30000) {
                                break;
                            }
                            playlist.segments.add(segment);
                            pendingDuration = -1;
                            pendingDateMs = 0;
                        }
                    }
                }
            }
            return playlist;
        } finally {
            conn.disconnect();
        }
    }

    private static final java.util.regex.Pattern SEQUENCE =
            java.util.regex.Pattern.compile("/sq/(\\d+)/");

    /** Estende a janela para tras (ideia central do
     *  HlsPlaylist que o Sergio mandou): a media playlist
     *  de uma live so traz os ultimos segmentos, mas o
     *  URL de cada segmento leva o seu numero de
     *  sequencia em /sq/N/ -- os anteriores pedem-se
     *  decrementando esse numero, sem nova extraccao.
     *  Sem isto, um trecho com inicio anterior a janela
     *  da playlist era recusado («fora da janela DVR»)
     *  e caia para o --download-sections, que devolve
     *  o intervalo errado a velocidade de uma ligacao.
     *  Devolve os segundos acrescentados (0 se o URL nao
     *  tiver /sq/, ex.: outras plataformas). Os tempos
     *  sintetizados usam a duracao media dos segmentos
     *  da playlist, como no original dele; se um segmento
     *  sintetizado ja tiver saido do DVR do servidor, o
     *  download dele falha e a reserva seguinte trata,
     *  nunca se entrega outro intervalo em silencio. */
    double extendBack(double secondsBack) {
        if (segments.isEmpty() || secondsBack <= 0) return 0;
        Segment first = segments.get(0);
        java.util.regex.Matcher m =
                SEQUENCE.matcher(first.url);
        if (!m.find()) return 0;
        long sq;
        try {
            sq = Long.parseLong(m.group(1));
        } catch (Exception ignored) {
            return 0;
        }
        if (sq <= 0) return 0;
        double duration = totalDurationSec() / segments.size();
        if (duration <= 0) return 0;
        long count = (long) Math.ceil(secondsBack / duration);
        // Tecto de sanidade: trecho de horas sao milhares
        // de segmentos; alem disto e erro de tempos, nao
        // um trecho real, e sintetizar milhoes de URLs
        // so gastaria memoria/dados.
        count = Math.min(count, Math.min(sq,
                Math.max(0L, 30000L - segments.size())));
        if (count <= 0) return 0;
        List<Segment> earlier = new ArrayList<>();
        for (long k = count; k >= 1; k--) {
            Segment segment = new Segment();
            segment.url = first.url.substring(0, m.start(1))
                    + (sq - k)
                    + first.url.substring(m.end(1));
            segment.durationSec = duration;
            segment.programDateMs = first.programDateMs > 0
                    ? first.programDateMs
                            - Math.round(k * duration * 1000)
                    : 0;
            earlier.add(segment);
        }
        segments.addAll(0, earlier);
        return count * duration;
    }

    /** Playlist fixa para a pre-visualizacao (o toM3u8 do
     *  prototipo): ENDLIST e hora real em cada segmento,
     *  para o ExoPlayer fazer seek por todo o historico
     *  disponivel em vez de so pela janela recente. */
    void writeStaticM3u8(java.io.Writer out)
            throws java.io.IOException {
        // Streaming para o ficheiro, sem a playlist inteira
        // em String+bytes na heap.
        long longest = 0;
        for (Segment s : segments) {
            longest = Math.max(longest,
                    Math.round(s.durationSec * 1000));
        }
        out.write("#EXTM3U\n#EXT-X-VERSION:3\n"
                + "#EXT-X-TARGETDURATION:"
                + (longest + 999) / 1000
                + "\n#EXT-X-MEDIA-SEQUENCE:0\n"
                + "#EXT-X-PLAYLIST-TYPE:VOD\n");
        for (Segment s : segments) {
            if (s.programDateMs > 0) {
                out.write("#EXT-X-PROGRAM-DATE-TIME:"
                        + java.time.Instant
                                .ofEpochMilli(s.programDateMs)
                        + "\n");
            }
            out.write("#EXTINF:" + s.durationSec + ",\n"
                    + s.url + "\n");
        }
        out.write("#EXT-X-ENDLIST\n");
    }

    /** Variante ate maxHeight (a maior que caiba; sem
     *  alturas na playlist, a de maior bandwidth). */
    Variant bestVariant(int maxHeight) {
        Variant best = null;
        for (Variant v : variants) {
            if (v.height > 0 && v.height > maxHeight) continue;
            if (best == null
                    || v.height > best.height
                    || (v.height == best.height
                    && v.bandwidth > best.bandwidth)) {
                best = v;
            }
        }
        if (best == null && !variants.isEmpty()) {
            // Todas acima do pedido: a menor, em vez de nada.
            for (Variant v : variants) {
                if (best == null || v.height < best.height) {
                    best = v;
                }
            }
        }
        return best;
    }

    private static int intAttr(String line, String name, int part) {
        String value = attr(line, name);
        if (value == null) return 0;
        String[] parts = value.split("x");
        if (parts.length <= part) return 0;
        try {
            return Integer.parseInt(parts[part].trim());
        } catch (Exception ignored) {
            return 0;
        }
    }

    private static long longAttr(String line, String name) {
        String value = attr(line, name);
        if (value == null) return 0;
        try {
            return Long.parseLong(value.trim());
        } catch (Exception ignored) {
            return 0;
        }
    }

    private static String attr(String line, String name) {
        int at = line.indexOf(name);
        if (at < 0) return null;
        String rest = line.substring(at + name.length());
        int comma = rest.indexOf(',');
        return comma >= 0 ? rest.substring(0, comma) : rest;
    }

    private static long parseDateMs(String text) {
        // 2026-12-26T22:00:00.000+00:00 (ou Z)
        try {
            String normalized = text.replace("Z", "+00:00");
            java.text.SimpleDateFormat format =
                    new java.text.SimpleDateFormat(
                            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
                            java.util.Locale.US);
            java.util.Date date = format.parse(normalized);
            return date == null ? 0 : date.getTime();
        } catch (Exception ignored) {
            try {
                java.text.SimpleDateFormat format =
                        new java.text.SimpleDateFormat(
                                "yyyy-MM-dd'T'HH:mm:ssXXX",
                                java.util.Locale.US);
                java.util.Date date = format.parse(
                        text.replace("Z", "+00:00"));
                return date == null ? 0 : date.getTime();
            } catch (Exception ignored2) {
                return 0;
            }
        }
    }
}
