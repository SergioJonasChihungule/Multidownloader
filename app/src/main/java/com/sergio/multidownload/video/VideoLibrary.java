package com.sergio.multidownload.video;

import android.content.Context;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.MediaStore;

import com.sergio.multidownload.data.DeviceList;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.music.MusicLibrary;
import com.sergio.multidownload.utils.Quiet;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/** Videos do telemovel: os do indice do Android mais os da pasta
 *  da app que ele ainda nao tenha visto. O Cofre fica de fora. */
public final class VideoLibrary {
    public static final int SORT_ADDED = 0;
    public static final int SORT_TITLE = 1;
    public static final int SORT_DURATION = 2;
    public static final int SORT_SIZE = 3;

    private static final DeviceList<Video> LIST = new Videos();

    private static final String[] COLUMNS = {MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DATA,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT};

    private VideoLibrary() { }

    /** Outro objeto sempre que muda algum video. */
    public static List<Video> videos() { return LIST.items(); }

    public static boolean isLoaded() { return LIST.isLoaded(); }

    /** Dados atuais deste video, se estiver na biblioteca. */
    public static Video known(Video video) {
        Video current = LIST.find(video.path);
        return current == null ? video : current;
    }

    /** onUpdate na thread principal, uma ou mais vezes: comparar
     *  videos() com a lista que esta no ecra. */
    public static void refresh(Context context, Runnable onUpdate) {
        LIST.refresh(context, onUpdate);
    }

    private static final class Videos extends DeviceList<Video> {
        @Override protected String snapshotName() {
            return "library_video.bin";
        }

        @Override protected String pathOf(Video video) {
            return video.path;
        }

        @Override protected boolean same(Video a, Video b) {
            return a.sameAs(b);
        }

        @Override protected List<Video> indexed(Context context) {
            List<Video> found = new ArrayList<>();
            try (Cursor cursor = context.getContentResolver().query(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    COLUMNS, null, null, null)) {
                if (cursor == null) return null;
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) != null) {
                        found.add(row(cursor));
                    }
                }
            } catch (Exception noAccess) {
                Quiet.note(noAccess);
                return null;
            }
            return found;
        }

        @Override protected File ownFolder() {
            return StoragePaths.videoDir();
        }

        @Override protected boolean accepts(String name) {
            return isVideo(name);
        }

        @Override protected Video read(File file) {
            return VideoLibrary.read(file);
        }

        /** Com id, os dados eram do indice, que ja nao o tem. */
        @Override protected boolean isCurrent(Video video, File file) {
            return video.mediaId < 0 && video.durationMs > 0
                    && video.size == file.length()
                    && video.added == file.lastModified() / 1000;
        }

        @Override protected void write(Video video,
                DataOutputStream out) throws IOException {
            out.writeUTF(video.path);
            out.writeUTF(video.title);
            out.writeLong(video.durationMs);
            out.writeLong(video.size);
            out.writeLong(video.added);
            out.writeInt(video.width);
            out.writeInt(video.height);
            out.writeLong(video.mediaId);
        }

        @Override protected Video read(DataInputStream in)
                throws IOException {
            return new Video(in.readUTF(), in.readUTF(), in.readLong(),
                    in.readLong(), in.readLong(), in.readInt(),
                    in.readInt(), in.readLong());
        }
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
