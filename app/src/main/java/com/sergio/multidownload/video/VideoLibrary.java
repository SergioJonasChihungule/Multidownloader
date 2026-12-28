package com.sergio.multidownload.video;

import android.content.Context;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;

import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.music.MusicLibrary;
import com.sergio.multidownload.utils.Quiet;

import java.io.File;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Videos do telemovel: os do indice do Android mais os da pasta
 *  da app que ele ainda nao tenha visto. O Cofre fica de fora. */
public final class VideoLibrary {
    public static final int SORT_ADDED = 0;
    public static final int SORT_TITLE = 1;
    public static final int SORT_DURATION = 2;
    public static final int SORT_SIZE = 3;

    private static final ExecutorService POOL =
            Executors.newSingleThreadExecutor();
    private static final Handler MAIN =
            new Handler(Looper.getMainLooper());
    private static volatile List<Video> videos = new ArrayList<>();
    private static volatile boolean loaded;

    private static final String[] COLUMNS = {MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DATA,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT};

    private VideoLibrary() { }

    public static List<Video> videos() { return videos; }

    public static boolean isLoaded() { return loaded; }

    /** Dados atuais deste video, se estiver na biblioteca. */
    public static Video known(Video video) {
        for (Video one : videos) {
            if (one.path.equals(video.path)) return one;
        }
        return video;
    }

    /** done na thread principal: true se a lista mudou. */
    public static void refresh(Context context,
                               Consumer<Boolean> done) {
        Context app = context.getApplicationContext();
        POOL.execute(() -> {
            List<Video> found = scan(app);
            boolean changed = !loaded || !sameContent(found, videos);
            videos = Collections.unmodifiableList(found);
            loaded = true;
            MAIN.post(() -> done.accept(changed));
        });
    }

    private static boolean sameContent(List<Video> a, List<Video> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (!a.get(i).sameAs(b.get(i))) return false;
        }
        return true;
    }

    private static List<Video> scan(Context context) {
        List<Video> found = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        try (Cursor cursor = context.getContentResolver().query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, COLUMNS,
                null, null, null)) {
            while (cursor != null && cursor.moveToNext()) {
                String path = cursor.getString(1);
                if (path == null || !new File(path).isFile()
                        || !seen.add(path)) continue;
                found.add(row(cursor));
            }
        } catch (Exception noAccess) {
            Quiet.note(noAccess);
        }
        File[] own = StoragePaths.videoDir().listFiles();
        if (own != null) {
            for (File file : own) {
                if (isVideo(file.getName()) && file.isFile()
                        && seen.add(file.getPath())) {
                    found.add(read(file));
                }
            }
        }
        return found;
    }

    private static Video row(Cursor cursor) {
        String path = cursor.getString(1);
        return new Video(path, titleOf(path), cursor.getLong(2),
                cursor.getLong(3), cursor.getLong(4),
                cursor.getInt(5), cursor.getInt(6),
                cursor.getLong(0));
    }

    /** Video de um ficheiro qualquer. Bloqueia: fora da UI. */
    public static Video of(Context context, File file) {
        try (Cursor cursor = context.getContentResolver().query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, COLUMNS,
                MediaStore.Video.Media.DATA + "=?",
                new String[]{file.getPath()}, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                return row(cursor);
            }
        } catch (Exception noAccess) {
            Quiet.note(noAccess);
        }
        return read(file);
    }

    /** Video a que so se chega pela app que o mandou abrir.
     *  Bloqueia: fora da UI. */
    public static Video outside(Context context, Uri uri, String name,
                                long size) {
        return read(uri.toString(), titleOf(name), size, 0,
                tags -> tags.setDataSource(context, uri));
    }

    private static Video read(File file) {
        return read(file.getPath(), titleOf(file.getPath()),
                file.length(), file.lastModified() / 1000,
                tags -> tags.setDataSource(file.getPath()));
    }

    private static Video read(String path, String title, long size,
            long added, Consumer<MediaMetadataRetriever> source) {
        long duration = 0;
        int width = 0;
        int height = 0;
        MediaMetadataRetriever tags = new MediaMetadataRetriever();
        try {
            source.accept(tags);
            duration = number(tags,
                    MediaMetadataRetriever.METADATA_KEY_DURATION);
            width = (int) number(tags,
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            height = (int) number(tags,
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
        } catch (Exception unreadable) {
            Quiet.note(unreadable);
        } finally {
            try {
                tags.release();
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
        }
        return new Video(path, title, duration, size, added, width,
                height, -1);
    }

    private static long number(MediaMetadataRetriever tags, int key) {
        String value = tags.extractMetadata(key);
        return value == null ? 0 : Long.parseLong(value);
    }

    static boolean isVideo(String name) {
        return name.toLowerCase(Locale.ROOT).matches(
                "[^.].*\\.(mp4|m4v|webm|mkv|mov|3gp|avi|ts|flv)");
    }

    /** Nome sem extensao; nos descarregados pela app, tambem sem o
     *  id do video no fim. */
    static String titleOf(String path) {
        String name = path.substring(path.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        if (path.contains("/MultiDownloader/")) {
            String clean = name.replaceAll("-[A-Za-z0-9_-]{11}$", "");
            if (!clean.isEmpty()) name = clean;
        }
        return name;
    }

    // ------------------------------------- ordenar/filtrar/agrupar

    public static List<Video> sorted(List<Video> list, int sort) {
        Collator text = MusicLibrary.collator();
        Comparator<Video> byTitle = (a, b) ->
                text.compare(a.title, b.title);
        Comparator<Video> order = byTitle;
        if (sort == SORT_ADDED) {
            order = Comparator.<Video>comparingLong(v -> -v.added)
                    .thenComparing(byTitle);
        } else if (sort == SORT_DURATION) {
            order = Comparator.<Video>comparingLong(v -> -v.durationMs)
                    .thenComparing(byTitle);
        } else if (sort == SORT_SIZE) {
            order = Comparator.<Video>comparingLong(v -> -v.size)
                    .thenComparing(byTitle);
        }
        List<Video> copy = new ArrayList<>(list);
        copy.sort(order);
        return copy;
    }

    /** Todas as palavras, em qualquer ordem e sem acentos. */
    public static List<Video> filter(List<Video> list, String query) {
        String[] words = MusicLibrary.plain(query).trim().split("\\s+");
        List<Video> found = new ArrayList<>();
        for (Video video : list) {
            String text = MusicLibrary.plain(video.title);
            boolean all = true;
            for (String word : words) {
                if (!text.contains(word)) {
                    all = false;
                    break;
                }
            }
            if (all) found.add(video);
        }
        return found;
    }

    /** Pastas por ordem alfabetica do nome (a chave e o caminho). */
    public static Map<String, List<Video>> folders(List<Video> list) {
        Collator text = MusicLibrary.collator();
        Map<String, List<Video>> folders = new TreeMap<>(
                Comparator.comparing(VideoLibrary::nameOf,
                                (a, b) -> text.compare(a, b))
                        .thenComparing(Comparator.naturalOrder()));
        for (Video video : list) {
            folders.computeIfAbsent(video.folder(),
                    k -> new ArrayList<>()).add(video);
        }
        return folders;
    }

    public static String nameOf(String folder) {
        return folder.substring(folder.lastIndexOf('/') + 1);
    }
}
