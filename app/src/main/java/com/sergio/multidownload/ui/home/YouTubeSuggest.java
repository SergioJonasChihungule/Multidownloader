package com.sergio.multidownload.ui.home;

import android.os.Handler;
import android.os.Looper;

import com.sergio.multidownload.download.fetch.LinkResolver;
import com.sergio.multidownload.utils.Lang;
import com.sergio.multidownload.utils.Quiet;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** O que o YouTube sugere enquanto se escreve. So segue o texto do
 *  campo, sem sessao nem cookies. */
final class YouTubeSuggest {
    private static final String ADDRESS =
            "https://suggestqueries.google.com/complete/search"
                    + "?client=firefox&ds=yt&ie=utf-8&oe=utf-8";
    /** Espera por uma pausa: nao vale a pena pedir a cada letra. */
    private static final long PAUSE_MS = 250;
    private static final int TIMEOUT_MS = 4000;
    private static final int MAX_BYTES = 64 * 1024;
    private static final int MAX_LENGTH = 100;

    private final ExecutorService pool =
            Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable onNew;
    private String wanted = "";
    private volatile String answered = "";
    private volatile List<String> answer = Collections.emptyList();

    /** onNew na thread principal, quando ha sugestoes novas. */
    YouTubeSuggest(Runnable onNew) { this.onNew = onNew; }

    /** As deste texto, se ja chegaram. */
    List<String> of(String text) {
        List<String> found = answer;
        return text.equals(answered) ? found : Collections.emptyList();
    }

    /** Pede-as; o texto anterior deixa de interessar. */
    void ask(String text) {
        main.removeCallbacks(request);
        wanted = text;
        if (!text.equals(answered) && worthAsking(text)) {
            main.postDelayed(request, PAUSE_MS);
        }
    }

    void cancel() {
        main.removeCallbacks(request);
        wanted = "";
    }

    void close() {
        cancel();
        pool.shutdownNow();
    }

    private final Runnable request = new Runnable() {
        @Override public void run() {
            String text = wanted;
            pool.execute(() -> {
                List<String> found;
                try {
                    found = parse(fetch(text));
                } catch (Exception offline) {
                    Quiet.note(offline);
                    return;
                }
                main.post(() -> {
                    if (!text.equals(wanted)) return;
                    answer = found;
                    answered = text;
                    onNew.run();
                });
            });
        }
    };

    /** Um link, ou o comeco de um, nao e uma pesquisa. */
    static boolean worthAsking(String text) {
        return !text.isEmpty() && text.length() <= MAX_LENGTH
                && !text.regionMatches(true, 0, "http", 0, 4)
                && !text.regionMatches(true, 0, "www.", 0, 4)
                && LinkResolver.extractUrl(text) == null;
    }

    private static String fetch(String text) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(
                ADDRESS + "&hl=" + (Lang.isEnglish() ? "en" : "pt")
                        + "&q=" + URLEncoder.encode(text, "UTF-8"))
                .openConnection();
        try {
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            try (InputStream in = connection.getInputStream()) {
                return new String(in.readNBytes(MAX_BYTES),
                        StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }

    /** Resposta: ["texto", ["sugestao", ...], ...]. */
    static List<String> parse(String json) throws JSONException {
        List<String> found = new ArrayList<>();
        JSONArray items = new JSONArray(json).optJSONArray(1);
        for (int i = 0; items != null && i < items.length(); i++) {
            String text = items.optString(i).trim();
            if (!text.isEmpty()) found.add(text);
        }
        return found;
    }
}
