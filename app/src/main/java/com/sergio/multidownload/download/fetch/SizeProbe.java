package com.sergio.multidownload.download.fetch;


/** Sondas de tamanho exacto e selectores de formato. Extraido de YtDlpService sem mudar comportamento. */
public final class SizeProbe {
    private SizeProbe() {}

    public static String formatId(org.json.JSONObject f) {
        return f == null ? "" : f.optString("format_id", "").trim();
    }

    // Selector yt-dlp exacto: progressivo sozinho, video-only +
    // faixa de audio que o tamanho do dialogo somou. Sem
    // format_id nao ha selector (cai para o generico).
    public static String exactSelector(org.json.JSONObject video,
            boolean hasAudio, org.json.JSONObject audio) {
        String vid = formatId(video);
        if (vid.isEmpty()) return "";
        if (hasAudio) return vid;
        String aid = formatId(audio);
        return aid.isEmpty() ? "" : vid + "+" + aid;
    }

    // Tamanho final do MP3 192 kbps: audio (duracao x 24 KB/s)
    // + capa embutida + tag ID3/metadados. Sem a capa, o numero
    // do dialogo/Recentes ficava abaixo do ficheiro guardado e
    // corrigia no fim (capa HQ da v2.81: dezenas/centenas de KB).
    // thumbBytes = tamanho sondado da capa; 0 = sonda falhou e
    // usa-se uma margem tipica pela URL; sem capa, so a tag.
    public static long mp3FinalSize(long duration, String thumbUrl,
                             long thumbBytes) {
        if (duration <= 0) return 0;
        long cover = thumbBytes;
        if (cover <= 0 && thumbUrl != null && !thumbUrl.isEmpty()) {
            cover = thumbUrl.contains("maxresdefault") ? 120000L
                    : thumbUrl.contains("hqdefault") ? 30000L
                    : 60000L;
        }
        return duration * 24000L + cover + 4096L;
    }

    // Tamanho real de um URL (capa) por Range bytes=0-0; 0 se
    // nao der. A capa embutida vai inteira, nas dimensoes
    // originais e sem recorte (jpegCover), por isso o
    // tamanho sondado e o da capa que entra no ficheiro.
    public static long probeUrlSize(String url) {
        if (url == null || !url.startsWith("http")) return 0;
        java.net.HttpURLConnection conn = null;
        try {
            conn = (java.net.HttpURLConnection)
                    new java.net.URL(url).openConnection();
            conn.setConnectTimeout(1500);
            conn.setReadTimeout(1500);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Range", "bytes=0-0");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0");
            int code = conn.getResponseCode();
            if (code != 200 && code != 206) return 0;
            String range = conn.getHeaderField("Content-Range");
            if (range != null && range.contains("/")) {
                String total = range.substring(
                        range.lastIndexOf('/') + 1).trim();
                if (!"*".equals(total)) {
                    long parsed = Long.parseLong(total);
                    if (parsed > 0) return parsed;
                }
            }
            if (code == 200) {
                long len = conn.getContentLengthLong();
                if (len > 0) return len;
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return 0;
    }

    public static final int[] QUALITY_LEVELS =
            {1080, 720, 480, 360, 240, 144};

    // Playlist/manifesto HLS/DASH: o URL aponta para a
    // playlist/manifesto, nao para o ficheiro; o
    // Content-Length seria o da playlist (KB) e o dialogo
    // mostrava-o como tamanho exato do video.
    // http_dash_segments NAO e manifesto: e o caso frequente
    // do Facebook, em que o yt-dlp entrega as faixas do
    // manifesto DASH com URL direto fbcdn para o ficheiro
    // inteiro (SegmentBase). Recusar tudo o que dissesse
    // "dash" deixava esses formatos sem sonda e o dialogo
    // em «tamanho indisponivel», embora fossem exactamente
    // os formatos escolhidos para descarregar (a escolha
    // so exclui m3u8). O Range bytes=0-0 a esse URL devolve
    // o total exacto no Content-Range.
    public static boolean isPlaylistFormat(org.json.JSONObject f) {
        String protocol = f.optString("protocol", "")
                .toLowerCase(java.util.Locale.ROOT);
        if (protocol.contains("m3u8")
                || (protocol.contains("dash")
                && !protocol.contains("http_dash_segments"))) {
            return true;
        }
        String direct = f.optString("url", "")
                .toLowerCase(java.util.Locale.ROOT);
        int cut = direct.length();
        int q = direct.indexOf('?');
        if (q >= 0) cut = Math.min(cut, q);
        int hash = direct.indexOf('#');
        if (hash >= 0) cut = Math.min(cut, hash);
        String path = direct.substring(0, cut);
        return path.endsWith(".m3u8") || path.endsWith(".mpd");
    }

    // Tamanho exato de um formato: filesize do JSON ou, em falta,
    // Content-Range/Content-Length de um pedido Range bytes=0-0 ao
    // URL direto. Nunca estimativa: 0 = nao mostrar numero.
    // Manifesto HLS/DASH nunca se sonda (ver isPlaylistFormat);
    // tambem vale para a sonda ao info direto, que passa por aqui.
    // Fragmentos: um so (Facebook SegmentBase) sonda-se o
    // ficheiro inteiro; varios com filesize somam-se; varios
    // com URL proprio sondam-se em paralelo e somam-se (cap
    // de 32: acima disso nao vale gastar rede so para o
    // numero, fica 0).
    public static long probeExactSize(org.json.JSONObject f) {
        if (f == null || isPlaylistFormat(f)) return 0;
        long size = f.optLong("filesize", 0);
        if (size > 0) return size;
        org.json.JSONArray fragments = f.optJSONArray("fragments");
        if (fragments != null && fragments.length() > 1) {
            return probeFragmentsSize(f, fragments);
        }
        String direct = f.optString("url", "");
        if (!direct.startsWith("http") && fragments != null
                && fragments.length() == 1) {
            org.json.JSONObject only = fragments.optJSONObject(0);
            if (only != null) {
                long fragSize = only.optLong("filesize", 0);
                if (fragSize > 0) return fragSize;
                direct = only.optString("url", "");
            }
        }
        if (!direct.startsWith("http")) return 0;
        return probeDirectSize(direct, f.optJSONObject("http_headers"));
    }

    private static long probeFragmentsSize(org.json.JSONObject f,
            org.json.JSONArray fragments) {
        long sum = 0;
        boolean allKnown = true;
        java.util.List<String> urls = new java.util.ArrayList<>();
        String base = f.optString("url", "");
        boolean sameFile = base.startsWith("http");
        for (int i = 0; i < fragments.length(); i++) {
            org.json.JSONObject frag = fragments.optJSONObject(i);
            if (frag == null) return 0;
            long fragSize = frag.optLong("filesize", 0);
            if (fragSize > 0) {
                sum += fragSize;
            } else {
                allKnown = false;
            }
            String fragUrl = frag.optString("url", "");
            if (!fragUrl.equals(base)) sameFile = false;
            if (fragUrl.startsWith("http")
                    && !urls.contains(fragUrl)) {
                urls.add(fragUrl);
            }
        }
        if (allKnown && sum > 0) return sum;
        // Fragmentos sao intervalos do mesmo ficheiro
        // (SegmentBase com ranges): o total e o do ficheiro,
        // nao a soma de sondas ao mesmo URL.
        if (sameFile) {
            return probeDirectSize(base,
                    f.optJSONObject("http_headers"));
        }
        if (urls.size() != fragments.length()
                || urls.size() > 32) {
            return 0;
        }
        long[] parts = new long[urls.size()];
        java.util.List<Thread> threads = new java.util.ArrayList<>();
        org.json.JSONObject headers = f.optJSONObject("http_headers");
        for (int i = 0; i < urls.size(); i++) {
            final int idx = i;
            Thread th = new Thread(() -> parts[idx] =
                    probeDirectSize(urls.get(idx), headers));
            threads.add(th);
            th.start();
        }
        long deadline = System.currentTimeMillis() + 6000;
        for (Thread th : threads) {
            long wait = deadline - System.currentTimeMillis();
            if (wait <= 0) break;
            try { th.join(wait); } catch (Exception ignored) { }
        }
        sum = 0;
        for (long part : parts) {
            if (part <= 0) return 0;
            sum += part;
        }
        return sum;
    }

    // Sonda um URL direto: Range bytes=0-0 primeiro; se o
    // servidor responder mas recusar Range/sem total
    // (403/405/416 ou 200 chunked, visto em CDN), HEAD como
    // reserva. Timeout folgado para 4G lento: com 1,5 s a
    // sonda morria a meio e o tamanho ficava indisponivel
    // mesmo com o servidor a responder.
    private static long probeDirectSize(String direct,
            org.json.JSONObject headers) {
        long ranged = probeDirectOnce(direct, headers, true);
        if (ranged > 0) return ranged;
        if (ranged == -1) return 0;
        return Math.max(0, probeDirectOnce(direct, headers, false));
    }

    // >0 tamanho; 0 respondeu sem total/recusou (vale tentar
    // HEAD); -1 sem resposta (timeout/rede: HEAD tenderia a
    // gastar outro timeout igual).
    private static long probeDirectOnce(String direct,
            org.json.JSONObject headers, boolean range) {
        java.net.HttpURLConnection conn = null;
        try {
            conn = (java.net.HttpURLConnection)
                    new java.net.URL(direct).openConnection();
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(3500);
            conn.setRequestMethod(range ? "GET" : "HEAD");
            if (range) {
                conn.setRequestProperty("Range", "bytes=0-0");
            }
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36"
                    + " (KHTML, like Gecko) Chrome/124.0 Mobile"
                    + " Safari/537.36");
            if (headers != null) {
                java.util.Iterator<String> keys = headers.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    // Sem cookies: googlevideo/fbcdn assinados
                    // nao os precisam e nao devem ir para hosts
                    // de terceiros.
                    if (!"cookie".equalsIgnoreCase(k)) {
                        conn.setRequestProperty(k, headers.optString(k));
                    }
                }
            }
            int code = conn.getResponseCode();
            // So 200/206: um erro/redirect final nao tem o tamanho
            // do ficheiro, e uma playlist servida sem extensao no
            // URL reconhece-se pelo Content-Type.
            if (code != 200 && code != 206) return 0;
            String contentType = conn.getContentType();
            if (contentType != null) {
                String ct = contentType
                        .toLowerCase(java.util.Locale.ROOT);
                if (ct.contains("mpegurl") || ct.contains("dash+xml")) {
                    return 0;
                }
            }
            String contentRange = conn.getHeaderField("Content-Range");
            if (contentRange != null && contentRange.contains("/")) {
                String total = contentRange.substring(
                        contentRange.lastIndexOf('/') + 1).trim();
                if (!"*".equals(total)) {
                    long parsed = Long.parseLong(total);
                    if (parsed > 0) return parsed;
                }
            }
            if (code == 200) {
                long len = conn.getContentLengthLong();
                if (len > 0) return len;
            }
            return 0;
        } catch (Exception ignored) {
            return -1;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // Sonda varios formatos em paralelo (video+audio); devolve
    // tamanhos exatos (0 onde nao foi possivel). Espera pelo
    // conjunto ate 6 s: com 2 s, em rede lenta a sonda ainda
    // ia a caminho quando quem chamava desistia do numero.
    public static long[] probeExactSizes(
            java.util.List<org.json.JSONObject> formats) {
        long[] out = new long[formats.size()];
        java.util.List<Thread> threads = new java.util.ArrayList<>();
        for (int i = 0; i < formats.size(); i++) {
            final int idx = i;
            org.json.JSONObject f = formats.get(i);
            if (f == null || isPlaylistFormat(f)) continue;
            long known = f.optLong("filesize", 0);
            if (known > 0) { out[idx] = known; continue; }
            Thread th = new Thread(() -> out[idx] = probeExactSize(f));
            threads.add(th);
            th.start();
        }
        long deadline = System.currentTimeMillis() + 6000;
        for (Thread th : threads) {
            long wait = deadline - System.currentTimeMillis();
            if (wait <= 0) break;
            try { th.join(wait); } catch (Exception ignored) { }
        }
        return out;
    }
}
