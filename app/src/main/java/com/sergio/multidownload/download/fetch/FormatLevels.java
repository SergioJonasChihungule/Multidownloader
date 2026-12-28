package com.sergio.multidownload.download.fetch;

/** Escolha dos formatos por qualidade a partir da extraccao: o
 *  melhor por nivel, a faixa de audio a juntar e as qualidades a
 *  mostrar. So calculo, sem rede nem estado partilhado (extraido
 *  de SizeFetcher.fetchSizes sem mudar comportamento). */
final class FormatLevels {
    final int levels;
    final long[] levelSize;
    final int[] levelHeight;
    final boolean[] levelHasAudio;
    final boolean[] levelUseM4a;
    final org.json.JSONObject[] levelFormat;
    /** Nivel da qualidade maxima; -1 abaixo de 144p. */
    final int maxIdx;
    final java.util.List<Integer> qualityIdx;
    int maxQuality;
    int[] allQualities;
    long bestAudio;
    long bestM4a;
    org.json.JSONObject bestAudioFormat;
    org.json.JSONObject bestM4aFormat;

    FormatLevels(org.json.JSONObject info, org.json.JSONArray formats) {
        // Melhor formato por nivel (maior altura <= nivel,
        // depois maior tbr) e altura maxima real. Tamanho
        // so de filesize real: filesize_approx/tbr davam
        // numeros errados que corrigiam no fim.
        levels = SizeProbe.QUALITY_LEVELS.length;
        levelSize = new long[levels];
        levelHeight = new int[levels];
        double[] levelTbr = new double[levels];
        levelHasAudio = new boolean[levels];
        levelFormat =
                new org.json.JSONObject[levels];
        java.util.Arrays.fill(levelHeight, -1);
        java.util.Arrays.fill(levelTbr, -1);
        // Candidatos MP4 por nivel, com as mesmas condicoes
        // do download nativo (URL direto, sem HLS): o
        // tamanho do dialogo tem de ser o do ficheiro que
        // o download vai guardar, nao o de um VP9/AV1/WebM
        // que o nativo nunca escolheria.
        org.json.JSONObject[] progFormat =
                new org.json.JSONObject[levels];
        int[] progHeight = new int[levels];
        double[] progTbr = new double[levels];
        org.json.JSONObject[] voFormat =
                new org.json.JSONObject[levels];
        int[] voHeight = new int[levels];
        double[] voTbr = new double[levels];
        java.util.Arrays.fill(progHeight, -1);
        java.util.Arrays.fill(progTbr, -1);
        java.util.Arrays.fill(voHeight, -1);
        java.util.Arrays.fill(voTbr, -1);
        // A faixa de audio a somar por nivel: M4A quando o
        // escolhido e video-only MP4 (como o nativo), a
        // melhor faixa qualquer no fallback sem MP4.
        levelUseM4a = new boolean[levels];
        int maxHeightReal = 0;
        double bestAudioTbr = -1;
        double bestM4aTbr = -1;
        // Progressivos hd/sd do Facebook: o extractor
        // entrega-os SEM resolucao nem codec («sd, hd
        // formats w/o resolution info»). A escolha por
        // niveis exige height>0, por isso ficavam de
        // fora: quando o manifesto DASH nao vem (busca
        // falhou/reel so com progressivos), o spinner
        // mostrava uma so opcao (1080p vindo do
        // info.height) sem formato para sondar --
        // «tamanho indisponivel». Guardados aqui para
        // entrarem como opcoes reais nesse caso.
        org.json.JSONObject hdFormat = null;
        org.json.JSONObject sdFormat = null;
        if (formats != null) {
            for (int i = 0; i < formats.length(); i++) {
                org.json.JSONObject f = formats.optJSONObject(i);
                if (f == null) continue;
                long size = f.optLong("filesize", 0);
                String fid = SizeProbe.formatId(f)
                        .toLowerCase(java.util.Locale.ROOT);
                if (("hd".equals(fid) || "sd".equals(fid))
                        && f.optInt("height", 0) <= 0
                        && f.optString("url", "")
                                .startsWith("http")
                        && !f.optString("protocol", "")
                                .contains("m3u8")) {
                    org.json.JSONObject kept =
                            "hd".equals(fid)
                                    ? hdFormat : sdFormat;
                    if (kept == null
                            || size > kept.optLong(
                                    "filesize", 0)) {
                        if ("hd".equals(fid)) {
                            hdFormat = f;
                        } else {
                            sdFormat = f;
                        }
                    }
                }
                String vcodec = f.optString("vcodec", "none");
                String acodec = f.optString("acodec", "none");
                int height = f.optInt("height", 0);
                double tbr = f.optDouble("tbr", 0);
                if (!"none".equals(vcodec) && height > 0) {
                    if (height > maxHeightReal) {
                        maxHeightReal = height;
                    }
                    for (int li = 0; li < levels; li++) {
                        if (height <= SizeProbe.QUALITY_LEVELS[li]
                                && (height > levelHeight[li]
                                || (height == levelHeight[li]
                                && tbr > levelTbr[li]))) {
                            levelHeight[li] = height;
                            levelTbr[li] = tbr;
                            levelSize[li] = size;
                            levelFormat[li] = f;
                            levelHasAudio[li] =
                                    !"none".equals(acodec);
                        }
                    }
                    if ("mp4".equals(f.optString("ext", ""))
                            && f.optString("url", "")
                                    .startsWith("http")
                            && !f.optString("protocol", "")
                                    .contains("m3u8")) {
                        for (int li = 0; li < levels; li++) {
                            if (height > SizeProbe.QUALITY_LEVELS[li]) {
                                continue;
                            }
                            if ("none".equals(acodec)) {
                                if (height > voHeight[li]
                                        || (height == voHeight[li]
                                        && tbr > voTbr[li])) {
                                    voHeight[li] = height;
                                    voTbr[li] = tbr;
                                    voFormat[li] = f;
                                }
                            } else if (height > progHeight[li]
                                    || (height == progHeight[li]
                                    && tbr > progTbr[li])) {
                                progHeight[li] = height;
                                progTbr[li] = tbr;
                                progFormat[li] = f;
                            }
                        }
                    }
                }
                if ("none".equals(vcodec)
                        && !"none".equals(acodec)
                        && tbr > bestAudioTbr) {
                    bestAudioTbr = tbr;
                    bestAudio = size;
                    bestAudioFormat = f;
                }
                // M4A como o nativo a escolhe: URL direto,
                // sem HLS (uma faixa HLS nao tem tamanho
                // sondavel nem e a que o nativo guarda).
                if ("none".equals(vcodec)
                        && !"none".equals(acodec)
                        && "m4a".equals(f.optString("ext", ""))
                        && f.optString("url", "")
                                .startsWith("http")
                        && !f.optString("protocol", "")
                                .contains("m3u8")
                        && tbr > bestM4aTbr) {
                    bestM4aTbr = tbr;
                    bestM4a = size;
                    bestM4aFormat = f;
                }
            }
        }
        if (maxHeightReal == 0) {
            // Sem formato com altura (so hd/sd): a
            // qualidade e o lado curto do video
            // (1080x1920 = 1080p, 720x1280 = 720p);
            // info.height sozinho rotulava um reel
            // 720x1280 como 1080p.
            int infoW = info.optInt("width", 0);
            int infoH = info.optInt("height", 0);
            maxHeightReal = infoW > 0 && infoH > 0
                    ? Math.min(infoW, infoH)
                    : Math.max(infoW, infoH);
        }
        int capped = Math.min(maxHeightReal, 1080);
        int maxLevel = -1;
        for (int li = 0; li < levels; li++) {
            if (SizeProbe.QUALITY_LEVELS[li] <= capped) {
                maxLevel = li;
                break;
            }
        }
        if (maxLevel >= 0) {
            maxQuality = SizeProbe.QUALITY_LEVELS[maxLevel];
        } else if (capped > 0) {
            // Abaixo de 144p: so uma opcao, na altura real.
            maxQuality = capped;
        }
        // Escolha por nivel igual a do download nativo:
        // progressivo MP4 se nao perder altura face ao
        // video-only MP4; senao video-only MP4 + M4A; so
        // sem MP4 cai para o melhor formato qualquer (o
        // levelFormat de cima) + melhor audio.
        for (int li = 0; li < levels; li++) {
            if (progFormat[li] != null
                    && (voFormat[li] == null
                    || progHeight[li] >= voHeight[li])) {
                levelFormat[li] = progFormat[li];
                levelHeight[li] = progHeight[li];
                levelSize[li] = progFormat[li]
                        .optLong("filesize", 0);
                levelHasAudio[li] = true;
                levelUseM4a[li] = false;
            } else if (voFormat[li] != null) {
                levelFormat[li] = voFormat[li];
                levelHeight[li] = voHeight[li];
                levelSize[li] = voFormat[li]
                        .optLong("filesize", 0);
                levelHasAudio[li] = false;
                levelUseM4a[li] = true;
            }
        }
        // Sem nenhum formato com altura mas com
        // progressivos hd/sd (Facebook sem manifesto):
        // hd entra no nivel maximo e sd como opcao
        // 360p (a resolucao nominal do sd do Facebook;
        // selector e tamanho sondado sao os do
        // ficheiro exacto que se descarrega). Com
        // DASH presente nada muda: as qualidades reais
        // mandam e hd/sd ficam de fora, como antes.
        boolean anyHeightFormat = false;
        for (int li = 0; li < levels; li++) {
            if (levelFormat[li] != null) {
                anyHeightFormat = true;
            }
        }
        if (!anyHeightFormat
                && (hdFormat != null || sdFormat != null)) {
            if (maxQuality <= 0) {
                // Sem dimensoes no info: rotulo nominal
                // do progressivo, para haver opcao com
                // tamanho sondado em vez de spinner
                // provisorio sem numero.
                maxQuality = hdFormat != null ? 1080 : 360;
            }
            int mainLevel = maxLevel >= 0
                    ? maxLevel : levels - 1;
            org.json.JSONObject mainProg =
                    hdFormat != null ? hdFormat : sdFormat;
            levelFormat[mainLevel] = mainProg;
            levelHeight[mainLevel] = maxQuality;
            levelSize[mainLevel] =
                    mainProg.optLong("filesize", 0);
            levelHasAudio[mainLevel] = true;
            levelUseM4a[mainLevel] = false;
            if (hdFormat != null && sdFormat != null
                    && maxQuality > 360
                    && !sdFormat.optString("url", "").equals(
                            hdFormat.optString("url", ""))) {
                int sdLevel = -1;
                for (int li = 0; li < levels; li++) {
                    if (SizeProbe.QUALITY_LEVELS[li] == 360) {
                        sdLevel = li;
                    }
                }
                if (sdLevel > mainLevel) {
                    levelFormat[sdLevel] = sdFormat;
                    levelHeight[sdLevel] = 360;
                    levelSize[sdLevel] = sdFormat
                            .optLong("filesize", 0);
                    levelHasAudio[sdLevel] = true;
                    levelUseM4a[sdLevel] = false;
                }
            }
        }
        // Todas as qualidades possiveis para o video em
        // causa, ate Max 1080p: maxima e todos os niveis
        // seguintes com formato/altura realmente distintos
        // (sem formato <= nivel ou com a mesma altura da
        // anterior, esse nivel descarregaria a qualidade
        // de cima: salta-se).
        qualityIdx =
                new java.util.ArrayList<>();
        if (maxLevel >= 0) {
            qualityIdx.add(maxLevel);
            int lastIdx = maxLevel;
            for (int li = maxLevel + 1; li < levels; li++) {
                if (levelFormat[li] == null
                        || levelHeight[li] <= 0
                        || levelHeight[li]
                                == levelHeight[lastIdx]) {
                    continue;
                }
                qualityIdx.add(li);
                lastIdx = li;
            }
        } else if (maxQuality > 0) {
            // Abaixo de 144p: so a altura real.
            qualityIdx.add(levels - 1);
        }
        allQualities = new int[qualityIdx.size()];
        for (int i = 0; i < qualityIdx.size(); i++) {
            allQualities[i] = i == 0 ? maxQuality
                    : SizeProbe.QUALITY_LEVELS[
                            qualityIdx.get(i)];
        }
        maxIdx = maxLevel;
    }
}
