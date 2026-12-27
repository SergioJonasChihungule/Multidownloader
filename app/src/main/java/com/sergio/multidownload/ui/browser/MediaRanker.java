package com.sergio.multidownload.ui.browser;

import android.app.Activity;

import com.sergio.multidownload.download.fetch.LinkResolver;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;

/** Ordena candidatos de media detetados no navegador, do
 *  mais promissor para o menos. Extraido de MainActivity
 *  sem mudar comportamento. */
public final class MediaRanker {

    public interface Host {
        void setStatus(String text);
        void onProgress(int percent);
    }

    private final Activity activity;
    private final Host host;

    public MediaRanker(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    /** Ordena os candidatos detetados, do mais promissor para o menos. */
    public List<String> rank(List<String> candidates, String pageUrl) {
        List<String> ranked = new ArrayList<>();
        List<Long> scores = new ArrayList<>();
        for (String candidate : candidates) {
            if (candidate.contains("mime=audio")) continue;
            long score = 0;
            try {
                HttpURLConnection connection = new LinkResolver(activity, new LinkResolver.StatusListener() {
                    @Override
                    public void onStatus(String text) {
                        activity.runOnUiThread(() -> host.setStatus(text));
                    }

                    @Override
                    public void onProgress(int percent) {
                        activity.runOnUiThread(
                            () -> host.onProgress(percent));
                    }
                }).open(candidate, pageUrl);
                connection.setRequestProperty("Range", "bytes=0-0");
                int code = connection.getResponseCode();
                String type = connection.getContentType();
                long size = connection.getContentLengthLong();
                String range = connection.getHeaderField("Content-Range");
                if (range != null && range.contains("/")) {
                    try {
                        size = Long.parseLong(
                                range.substring(range.lastIndexOf('/') + 1).trim());
                    } catch (NumberFormatException ignored) {
                        // mantém o tamanho anterior
                    }
                }
                connection.disconnect();
                if (code < 200 || code >= 400) continue;
                if (type != null && !type.startsWith("video/")
                        && !type.contains("octet-stream")) continue;
                // Segmentos/init minúsculos não são o vídeo completo.
                if (size > 0 && size < 200_000) continue;
                score = Math.max(size, 0);
                if (candidate.contains("itag=22")) score += 4_000_000_000L;
                else if (candidate.contains("itag=18")) score += 3_000_000_000L;
            } catch (IOException e) {
                score = 1;
            }
            int pos = 0;
            while (pos < scores.size() && scores.get(pos) > score) pos++;
            ranked.add(pos, candidate);
            scores.add(pos, score);
        }
        if (ranked.isEmpty()) ranked.addAll(candidates);
        return ranked;
    }
}
