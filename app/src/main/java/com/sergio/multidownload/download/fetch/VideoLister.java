package com.sergio.multidownload.download.fetch;

import com.sergio.multidownload.services.CookieHelper;
import com.sergio.multidownload.services.YtDlpRuntime;
import com.sergio.multidownload.utils.PlainText;
import com.sergio.multidownload.utils.Quiet;

import android.content.Context;
import android.os.Handler;

import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import org.json.JSONObject;

import java.io.File;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/** Lista videos do YouTube pelo yt-dlp, de uma pesquisa ou de uma
 *  playlist, com cada um entregue assim que chega. So a lista mais
 *  recente fala com o Listener, sempre na thread principal. */
public final class VideoLister {

    public interface Listener {
        void onVideo(JSONObject video);
        void onFinished(boolean failed);
    }

    /** Uma playlist maior e cortada aqui. */
    public static final int MAX_PLAYLIST = 200;
    private static final int MAX_RESULTS = 100;
    // Comum a todas: o nome do processo no yt-dlp nao se repete.
    private static final AtomicInteger RUNS = new AtomicInteger();

    private final Context context;
    private final Handler handler;
    private final Listener listener;
    private volatile int generation;

    public VideoLister(Context context, Handler handler,
                       Listener listener) {
        this.context = context;
        this.handler = handler;
        this.listener = listener;
    }

    public void search(String query) {
        start(gen -> {
            YoutubeDLRequest request = new YoutubeDLRequest(
                    "ytsearch" + MAX_RESULTS + ":" + query);
            // Sem isto a pesquisa nao traz a data («há 3 anos»).
            request.addOption("--extractor-args",
                    "youtubetab:approximate_date");
            return list(request, gen);
        });
    }

    /** url: a pagina da playlist (PlaylistLinks.playlistOf). */
    public void playlist(String url) {
        start(gen -> {
            boolean found = false;
            Exception failure = null;
            try {
                found = list(playlistRequest(url), gen);
            } catch (Exception e) {
                failure = e;
            }
            if (found || gen != generation) return found;
            // Privada (Ver mais tarde, Gostos...): so com a sessao
            // iniciada no navegador da app.
            File cookies = CookieHelper.writeCookiesFile(context, url,
                    CookieHelper.sessionCookies(url), "playlist-" + gen);
            if (cookies == null) {
                if (failure != null) throw failure;
                return false;
            }
            try {
                YoutubeDLRequest request = playlistRequest(url);
                request.addOption("--cookies",
                        cookies.getAbsolutePath());
                return list(request, gen);
            } finally {
                cookies.delete();
            }
        });
    }

    private static YoutubeDLRequest playlistRequest(String url) {
        YoutubeDLRequest request = new YoutubeDLRequest(url);
        request.addOption("--yes-playlist");
        request.addOption("--playlist-end",
                String.valueOf(MAX_PLAYLIST));
        return request;
    }

    /** Mata a lista em curso: nao gasta dados nem compete
     *  com a seguinte. */
    public void cancel() {
        int running = generation;
        generation = RUNS.incrementAndGet();
        if (running == 0) return;
        try {
            YoutubeDL.getInstance()
                    .destroyProcessById(processId(running));
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    private static String processId(int gen) {
        return "vd-video-list-" + gen;
    }

    private interface Source {
        /** true se veio algum video. */
        boolean run(int gen) throws Exception;
    }

    private void start(Source source) {
        cancel();
        final int gen = generation;
        new Thread(() -> {
            boolean failed = false;
            try {
                YtDlpRuntime.ensureYtDlpInit(context);
                if (gen == generation) source.run(gen);
            } catch (Exception e) {
                // Cancelada por outra: nao e uma falha.
                if (gen == generation) Quiet.note(e);
                failed = true;
            }
            final boolean result = failed;
            handler.post(() -> {
                if (gen == generation) listener.onFinished(result);
            });
        }, "video-list").start();
    }

    private boolean list(YoutubeDLRequest request, int gen)
            throws Exception {
        Set<String> seen =
                Collections.synchronizedSet(new HashSet<>());
        request.addOption("--flat-playlist");
        // Uma linha JSON por resultado, assim que chega.
        request.addOption("--lazy-playlist");
        request.addOption("--print", "%(.{id,title,channel,"
                + "uploader,duration,view_count,"
                + "concurrent_view_count,live_status,"
                + "timestamp,playlist_title})j");
        request.addOption("--no-warnings");
        String out = YoutubeDL.getInstance().execute(request,
                processId(gen), (progress, eta, line) -> {
                    deliver(line, seen, gen);
                    return kotlin.Unit.INSTANCE;
                }).getOut();
        // Linhas que nao tenham vindo pelo callback.
        for (String line : out.split("\n")) {
            deliver(line, seen, gen);
        }
        return !seen.isEmpty();
    }

    private void deliver(String line, Set<String> seen, int gen) {
        JSONObject video = parse(line);
        if (video == null || !seen.add(video.optString("id"))) return;
        handler.post(() -> {
            if (gen == generation) listener.onVideo(video);
        });
    }

    /** null se a linha nao for um video que se possa descarregar
     *  (avisos, progresso, estreias que ainda nao comecaram,
     *  videos de uma playlist entretanto apagados). */
    static JSONObject parse(String line) {
        if (line == null || !line.trim().startsWith("{")) return null;
        try {
            JSONObject video = new JSONObject(line.trim());
            String title = video.optString("title");
            if (video.optString("id").isEmpty()
                    || video.isNull("title") || title.isEmpty()
                    || title.equals("[Private video]")
                    || title.equals("[Deleted video]")
                    || "is_upcoming".equals(
                            video.optString("live_status"))) {
                return null;
            }
            PlainText.fix(video);
            return video;
        } catch (org.json.JSONException ignored) {
            return null;
        }
    }
}
