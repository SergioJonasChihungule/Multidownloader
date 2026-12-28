package com.sergio.multidownload.ui.home;

import com.sergio.multidownload.services.YtDlpRuntime;
import com.sergio.multidownload.utils.Quiet;

import android.content.Context;
import android.os.Handler;

import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import org.json.JSONObject;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Pesquisa de videos no YouTube pelo yt-dlp, com cada resultado
 *  entregue assim que chega. So a pesquisa mais recente fala com
 *  o Listener, sempre na thread principal. */
final class VideoSearch {

    interface Listener {
        void onVideo(JSONObject video);
        void onFinished(boolean failed);
    }

    private static final int MAX_RESULTS = 100;

    private final Context context;
    private final Handler handler;
    private final Listener listener;
    private volatile int generation;

    VideoSearch(Context context, Handler handler, Listener listener) {
        this.context = context;
        this.handler = handler;
        this.listener = listener;
    }

    void start(String query) {
        cancel();
        final int gen = generation;
        new Thread(() -> run(query, gen), "video-search").start();
    }

    /** Mata a pesquisa em curso: nao gasta dados nem compete
     *  com a seguinte. */
    void cancel() {
        String running = processId(generation);
        generation++;
        try {
            YoutubeDL.getInstance().destroyProcessById(running);
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    private static String processId(int gen) {
        return "vd-video-search-" + gen;
    }

    private void run(String query, int gen) {
        Set<String> seen =
                Collections.synchronizedSet(new HashSet<>());
        boolean failed = false;
        try {
            YtDlpRuntime.ensureYtDlpInit(context);
            if (gen != generation) return;
            YoutubeDLRequest request = new YoutubeDLRequest(
                    "ytsearch" + MAX_RESULTS + ":" + query);
            request.addOption("--flat-playlist");
            // Uma linha JSON por resultado, assim que chega.
            request.addOption("--lazy-playlist");
            // Sem isto a pesquisa nao traz a data («há 3 anos»).
            request.addOption("--extractor-args",
                    "youtubetab:approximate_date");
            request.addOption("--print", "%(.{id,title,channel,"
                    + "uploader,duration,view_count,"
                    + "concurrent_view_count,live_status,"
                    + "timestamp})j");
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
        } catch (Exception e) {
            // Cancelada por outra pesquisa: nao e uma falha.
            if (gen == generation) Quiet.note(e);
            failed = true;
        }
        final boolean result = failed;
        handler.post(() -> {
            if (gen == generation) listener.onFinished(result);
        });
    }

    private void deliver(String line, Set<String> seen, int gen) {
        JSONObject video = parse(line);
        if (video == null || !seen.add(video.optString("id"))) return;
        handler.post(() -> {
            if (gen == generation) listener.onVideo(video);
        });
    }

    /** null se a linha nao for um video que se possa descarregar
     *  (avisos, progresso, estreias que ainda nao comecaram). */
    static JSONObject parse(String line) {
        if (line == null || !line.trim().startsWith("{")) return null;
        try {
            JSONObject video = new JSONObject(line.trim());
            if (video.optString("id").isEmpty()
                    || video.isNull("title")
                    || video.optString("title").isEmpty()
                    || "is_upcoming".equals(
                            video.optString("live_status"))) {
                return null;
            }
            return video;
        } catch (org.json.JSONException ignored) {
            return null;
        }
    }
}
