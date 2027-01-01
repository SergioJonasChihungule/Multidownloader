package com.sergio.multidownload.ui.recents;

import android.app.Activity;
import android.net.Uri;

import com.sergio.multidownload.R;
import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.music.MusicLibrary;
import com.sergio.multidownload.music.Track;
import com.sergio.multidownload.utils.PlainText;
import com.sergio.multidownload.video.Video;
import com.sergio.multidownload.video.VideoLibrary;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Reproducao dos Recentes no leitor interno (o mesmo do
 *  Cofre, sem PIN nem FLAG_SECURE): tocar num item concluido
 *  abre o leitor; anterior/seguinte e o fim da reproducao
 *  navegam pelos videos concluidos presentes, na ordem da
 *  lista. Os audios tocam no reprodutor de musica, com os
 *  outros audios concluidos na fila. */
public final class RecentsPlayer {

    public interface Host {
        Uri recentUri(org.json.JSONObject item);
        boolean isMissing(org.json.JSONObject item);
        void showPlayer(Uri uri, String title, int index,
                        int count, boolean audio,
                        String coverPath);
        void hidePlayer();
        void playMusic(List<Track> tracks, int index);
        void playVideos(List<Video> videos, int index);
        /** Navegacao sem item tocavel nessa direcao:
         *  mostrar controlos/icone do estado real. */
        void onNoPlayableItem();
        void toast(String text);
    }

    private static final ExecutorService WORKER =
            Executors.newSingleThreadExecutor();

    private final Activity activity;
    private final Host host;
    private List<org.json.JSONObject> items = new ArrayList<>();
    private int index = -1;
    private int openRequest;

    public RecentsPlayer(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    public void play(org.json.JSONObject item) {
        if (isAudio(item)) {
            playAudio(item);
            return;
        }
        openRequest++;
        items = playlist();
        index = -1;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).optLong("id")
                    == item.optLong("id")) {
                index = i;
                break;
            }
        }
        if (index < 0) {
            // Fora da playlist (eliminado entretanto ou sem
            // URI): nao abre leitor vazio.
            items = new ArrayList<>();
            host.toast(activity.getString(
                    R.string.recents_file_missing));
            return;
        }
        if (!open(index, 1)) {
            items = new ArrayList<>();
            index = -1;
            host.toast(activity.getString(
                    R.string.recents_file_missing));
        }
    }

    /** Da notificacao de concluido: audio no reprodutor de musica,
     *  video no leitor de video. */
    public void playCompleted(org.json.JSONObject item) {
        if (isAudio(item)) {
            playAudio(item);
            return;
        }
        resolve(item, false, (files, start) -> {
            List<Video> videos = new ArrayList<>();
            for (Found file : files) {
                videos.add(VideoLibrary.known(new Video(file.path,
                        titleOf(file.item),
                        file.item.optLong("duration") * 1000,
                        file.item.optLong("size_bytes"),
                        file.item.optLong("id") / 1000, 0, 0, -1)));
            }
            host.playVideos(videos, start);
        });
    }

    private void playAudio(org.json.JSONObject chosen) {
        resolve(chosen, true, (files, start) -> {
            List<Track> tracks = new ArrayList<>();
            for (Found file : files) {
                tracks.add(MusicLibrary.known(new Track(file.path,
                        titleOf(file.item), "", "",
                        file.item.optLong("duration") * 1000,
                        file.item.optLong("id") / 1000)));
            }
            host.playMusic(tracks, start);
        });
    }

    private static final class Found {
        final org.json.JSONObject item;
        final String path;

        Found(org.json.JSONObject item, String path) {
            this.item = item;
            this.path = path;
        }
    }

    private interface Resolved {
        void play(List<Found> files, int start);
    }

    /** Os ficheiros procuram-se fora da thread do ecra: com o
     *  indice do Android ocupado (logo a seguir a um download)
     *  cada resposta pode demorar e a app deixava de responder. */
    private void resolve(org.json.JSONObject chosen, boolean audio,
                         Resolved done) {
        int request = ++openRequest;
        WORKER.execute(() -> {
            List<Found> files = existing(audio);
            activity.runOnUiThread(() -> {
                // Entretanto tocou-se noutro ou a app fechou.
                if (request != openRequest
                        || activity.isDestroyed()) return;
                for (int i = 0; i < files.size(); i++) {
                    if (files.get(i).item.optLong("id")
                            == chosen.optLong("id")) {
                        done.play(files, i);
                        return;
                    }
                }
                host.toast(activity.getString(
                        R.string.recents_file_missing));
            });
        });
    }

    /** Os concluidos cujo ficheiro ainda existe. */
    private List<Found> existing(boolean audio) {
        List<org.json.JSONObject> items = finished(audio);
        List<Uri> uris = new ArrayList<>();
        for (org.json.JSONObject item : items) {
            uris.add(host.recentUri(item));
        }
        List<String> paths = MusicLibrary.pathsOf(activity, uris);
        List<Found> files = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            String path = paths.get(i);
            if (path != null && new File(path).isFile()) {
                files.add(new Found(items.get(i), path));
            }
        }
        return files;
    }

    public void navigate(int delta) {
        if (index < 0) return;
        // Repetir-tudo no fim: delta = -(count-1) volta ao
        // inicio; ai procurar para a frente a partir do
        // primeiro, nao para tras.
        int step = delta < 0 ? -1 : 1;
        int target = index + delta;
        if (delta < -1) {
            target = 0;
            step = 1;
        }
        if (!open(target, step)) {
            host.toast(activity.getString(
                    R.string.recents_file_missing));
            host.onNoPlayableItem();
        }
    }

    /** Erro do MediaPlayer: salta para o seguinte tocavel.
     *  false = nao ha seguinte (o motor mostra o erro).
     *  Cada salto avanca o indice: sem loop infinito. */
    public boolean skipAfterError() {
        if (index < 0) return false;
        return open(index + 1, 1);
    }

    public void close() {
        index = -1;
        items = new ArrayList<>();
        host.hidePlayer();
    }

    /** Abre o primeiro tocavel a partir de target na
     *  direcao step, saltando eliminados/sem URI (o
     *  ficheiro pode ter desaparecido a meio da playlist).
     *  false = nenhum tocavel nessa direcao. */
    private boolean open(int target, int step) {
        for (int i = target; i >= 0 && i < items.size();
                i += step) {
            org.json.JSONObject item = items.get(i);
            Uri uri = host.recentUri(item);
            if (uri == null || host.isMissing(item)) continue;
            index = i;
            host.showPlayer(uri, titleOf(item), index,
                    items.size(), isAudio(item),
                    item.optString("thumb", ""));
            return true;
        }
        return false;
    }

    /** Videos concluidos presentes. */
    private List<org.json.JSONObject> playlist() {
        List<org.json.JSONObject> playable = new ArrayList<>();
        for (org.json.JSONObject item : finished(false)) {
            if (host.isMissing(item)) continue;
            if (host.recentUri(item) == null) continue;
            playable.add(item);
        }
        return playable;
    }

    /** Concluidos na ordem mostrada nos Recentes (grupo de
     *  estado, mais recente primeiro): so os audios ou so os
     *  videos. */
    private List<org.json.JSONObject> finished(boolean audio) {
        org.json.JSONArray raw = DownloadStore.read(activity);
        List<org.json.JSONObject> sorted = new ArrayList<>();
        for (int i = 0; i < raw.length(); i++) {
            org.json.JSONObject item = raw.optJSONObject(i);
            if (item != null) sorted.add(item);
        }
        sorted.sort((a, b) -> {
            int ga = RecentsStatusText.statusGroup(
                    a.optString("status", ""));
            int gb = RecentsStatusText.statusGroup(
                    b.optString("status", ""));
            if (ga != gb) return Integer.compare(ga, gb);
            return Long.compare(
                    b.optLong("time", b.optLong("id")),
                    a.optLong("time", a.optLong("id")));
        });
        List<org.json.JSONObject> found = new ArrayList<>();
        for (org.json.JSONObject item : sorted) {
            if (!item.optString("status", "")
                    .startsWith("Guardado")) continue;
            if (isAudio(item) == audio) found.add(item);
        }
        return found;
    }

    private static boolean isAudio(org.json.JSONObject item) {
        if (item.optBoolean("audio")) return true;
        String name = item.optString("title", "")
                .toLowerCase(java.util.Locale.ROOT);
        return name.endsWith(".mp3") || name.endsWith(".m4a")
                || name.endsWith(".aac") || name.endsWith(".ogg")
                || name.endsWith(".opus") || name.endsWith(".wav")
                || name.endsWith(".flac");
    }

    /** Titulo como no cartao: sem extensao nem id do fim. */
    private static String titleOf(org.json.JSONObject item) {
        String title = item.optString("title", "");
        int dot = title.lastIndexOf('.');
        if (dot > 0) {
            String ext = title.substring(dot + 1)
                    .toLowerCase(java.util.Locale.ROOT);
            if (ext.equals("mp4") || ext.equals("mp3")
                    || ext.equals("webm") || ext.equals("mov")
                    || ext.equals("m4v") || ext.equals("m4a")
                    || ext.equals("mkv") || ext.equals("3gp")
                    || ext.equals("aac") || ext.equals("ogg")
                    || ext.equals("opus") || ext.equals("wav")
                    || ext.equals("flac")) {
                title = title.substring(0, dot);
            }
        }
        return PlainText.of(title)
                .replaceAll("-[A-Za-z0-9_-]{11}$", "")
                .replaceAll("^Facebook-[0-9]+$", "Facebook");
    }
}
