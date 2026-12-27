package com.sergio.multidownload.utils;


/** Escolha e candidatos da capa. Extraido de YtDlpService sem mudar comportamento. */
public final class ThumbnailUtils {
    private ThumbnailUtils() {}

    // Capa de maior resolucao do JSON: info.thumbnail nem sempre e
    // a maior (YouTube/Facebook trazem varias em thumbnails[]).
    public static String bestThumbnail(org.json.JSONObject info) {
        String best = "";
        long bestArea = -1;
        double bestPreference = -1;
        org.json.JSONArray thumbs = info.optJSONArray("thumbnails");
        if (thumbs != null) {
            for (int i = 0; i < thumbs.length(); i++) {
                org.json.JSONObject thumb = thumbs.optJSONObject(i);
                if (thumb == null) continue;
                String url = thumb.optString("url", "");
                if (url.isEmpty()) continue;
                long area = (long) thumb.optInt("width", 0)
                        * thumb.optInt("height", 0);
                double preference = thumb.optDouble("preference", 0);
                if (area > bestArea
                        || (area == bestArea
                        && preference > bestPreference)) {
                    best = url;
                    bestArea = area;
                    bestPreference = preference;
                }
            }
        }
        if (best.isEmpty()) best = info.optString("thumbnail", "");
        return best;
    }

    // Candidatos da capa: maxres quando o URL ja e maxres,
    // com fallback hq/mq; outros URLs tal como vieram.
    public static java.util.List<String> thumbCandidates(String thumbUrl) {
        java.util.List<String> candidates =
                new java.util.ArrayList<>();
        if (thumbUrl != null && thumbUrl.contains("/maxresdefault.")) {
            for (String variant : new String[] {"maxresdefault",
                    "hqdefault", "mqdefault"}) {
                candidates.add(thumbUrl.replace(
                        "/maxresdefault.", "/" + variant + "."));
            }
        } else if (thumbUrl != null && !thumbUrl.isEmpty()) {
            candidates.add(thumbUrl);
        }
        return candidates;
    }
}
