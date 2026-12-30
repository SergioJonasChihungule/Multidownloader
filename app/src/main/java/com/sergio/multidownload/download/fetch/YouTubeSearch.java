package com.sergio.multidownload.download.fetch;

import com.sergio.multidownload.utils.Quiet;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.FutureTask;

/** Primeiro video de uma pesquisa no YouTube, num so pedido e sem
 *  arrancar o yt-dlp, que num telemovel leva segundos. E a mesma
 *  pesquisa que o yt-dlp faz, por isso o resultado e o mesmo. */
public final class YouTubeSearch {
    private static final String CLIENT_VERSION = "2.20260101.00.00";
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64)"
                    + " AppleWebKit/537.36 (KHTML, like Gecko)"
                    + " Chrome/140.0.0.0 Safari/537.36";
    // So videos, como o ytsearch do yt-dlp.
    private static final String ONLY_VIDEOS = "EgIQAfABAQ==";

    // A ultima pesquisa: quem a pede de novo espera pela mesma.
    private static String lastQuery;
    private static FutureTask<String> last;

    private YouTubeSearch() { }

    /** Procura ja, e deixa o video pronto a abrir. */
    public static void prepare(String query) {
        new Thread(() -> {
            String id = first(query);
            if (id != null) YouTubeQuick.get(url(id));
        }, "song-video").start();
    }

    public static String url(String id) {
        return "https://www.youtube.com/watch?v=" + id;
    }

    /** Bloqueia ate haver resposta; null se nao houver nenhum ou se
     *  o site recusar. */
    public static String first(String query) {
        FutureTask<String> task;
        synchronized (YouTubeSearch.class) {
            if (!query.equals(lastQuery)) {
                lastQuery = query;
                last = new FutureTask<>(() -> parse(request(query)));
            }
            task = last;
        }
        task.run();
        String id = null;
        try {
            id = task.get();
        } catch (Exception e) {
            Quiet.note(e);
        }
        if (id == null) {
            // Uma falha nao fica guardada.
            synchronized (YouTubeSearch.class) {
                if (last == task) lastQuery = null;
            }
        }
        return id;
    }

    private static String request(String query) throws Exception {
        JSONObject client = new JSONObject()
                .put("clientName", "WEB")
                .put("clientVersion", CLIENT_VERSION)
                .put("hl", "en");
        return YouTubeQuick.post("search", new JSONObject()
                .put("context", new JSONObject().put("client", client))
                .put("query", query)
                .put("params", ONLY_VIDEOS), USER_AGENT, "1",
                CLIENT_VERSION);
    }

    static String parse(String text) throws Exception {
        return text == null ? null : firstVideo(new JSONObject(text));
    }

    /** O primeiro videoRenderer com duracao: os diretos e as
     *  estreias nao a tem. */
    private static String firstVideo(Object node) {
        if (node instanceof JSONArray) {
            JSONArray list = (JSONArray) node;
            for (int i = 0; i < list.length(); i++) {
                String id = firstVideo(list.opt(i));
                if (id != null) return id;
            }
        } else if (node instanceof JSONObject) {
            JSONObject json = (JSONObject) node;
            JSONObject video = json.optJSONObject("videoRenderer");
            if (video != null) {
                String id = video.optString("videoId");
                return video.has("lengthText") && !id.isEmpty()
                        ? id : null;
            }
            // Pela ordem do ecra: os videos vem todos numa lista.
            for (java.util.Iterator<String> keys = json.keys();
                    keys.hasNext();) {
                String id = firstVideo(json.opt(keys.next()));
                if (id != null) return id;
            }
        }
        return null;
    }
}
