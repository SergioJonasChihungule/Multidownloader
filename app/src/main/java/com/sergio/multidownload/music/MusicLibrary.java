package com.sergio.multidownload.music;

import android.content.Context;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;

import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.utils.Quiet;

import java.io.File;
import java.text.Collator;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;

/** Musicas do telemovel: as do indice do Android mais as da
 *  pasta da app que ele ainda nao tenha visto. */
public final class MusicLibrary {
    public static final int SORT_ADDED = 0;
    public static final int SORT_TITLE = 1;
    public static final int SORT_ARTIST = 2;
    public static final int SORT_DURATION = 3;

    private static final ExecutorService POOL =
            Executors.newSingleThreadExecutor();
    private static final Handler MAIN =
            new Handler(Looper.getMainLooper());
    private static volatile List<Track> tracks = new ArrayList<>();
    private static volatile Map<String, Track> byId = new HashMap<>();
    private static volatile boolean loaded;

    private MusicLibrary() { }

    public static List<Track> tracks() { return tracks; }

    public static boolean isLoaded() { return loaded; }

    /** Dados atuais desta musica, se estiver na biblioteca. */
    public static Track known(Track track) {
        Track current = byId.get(track.id);
        return current == null ? track : current;
    }

    /** done na thread principal: true se a lista mudou. */
    public static void refresh(Context context,
                               Consumer<Boolean> done) {
        Context app = context.getApplicationContext();
        POOL.execute(() -> {
            List<Track> found = scan(app);
            boolean changed = !loaded || !sameContent(found, tracks);
            if (changed) {
                Map<String, Track> index = new HashMap<>();
                for (Track track : found) index.put(track.id, track);
                byId = index;
                tracks = Collections.unmodifiableList(found);
                loaded = true;
            }
            MAIN.post(() -> done.accept(changed));
        });
    }

    private static boolean sameContent(List<Track> a, List<Track> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            Track x = a.get(i);
            Track y = b.get(i);
            if (!x.id.equals(y.id) || !x.title.equals(y.title)
                    || !x.artist.equals(y.artist)
                    || !x.album.equals(y.album)) return false;
        }
        return true;
    }

    private static List<Track> scan(Context context) {
        List<Track> found = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String[] columns = {MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATE_ADDED};
        try (Cursor cursor = context.getContentResolver().query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, columns,
                MediaStore.Audio.Media.IS_MUSIC + "!=0", null, null)) {
            while (cursor != null && cursor.moveToNext()) {
                String path = cursor.getString(0);
                if (path == null || !new File(path).isFile()
                        || !seen.add(path)) continue;
                found.add(new Track(path,
                        titleOf(cursor.getString(1), path),
                        FormatUtils.cleanMeta(cursor.getString(2)),
                        FormatUtils.cleanMeta(cursor.getString(3)),
                        cursor.getLong(4), cursor.getLong(5)));
            }
        } catch (Exception noAccess) {
            Quiet.note(noAccess);
        }
        File[] own = StoragePaths.audioDir().listFiles();
        if (own != null) {
            for (File file : own) {
                if (isAudio(file.getName()) && file.isFile()
                        && seen.add(file.getPath())) {
                    found.add(read(file));
                }
            }
        }
        return found;
    }

    /** Musica de um ficheiro qualquer. Bloqueia: fora da UI. */
    public static Track of(File file) {
        Track known = byId.get(file.getPath());
        return known != null ? known : read(file);
    }

    private static Track read(File file) {
        String title = "";
        String artist = "";
        String album = "";
        long duration = 0;
        MediaMetadataRetriever tags = new MediaMetadataRetriever();
        try {
            tags.setDataSource(file.getPath());
            title = tags.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_TITLE);
            artist = tags.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_ARTIST);
            album = tags.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_ALBUM);
            String ms = tags.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (ms != null) duration = Long.parseLong(ms);
        } catch (Exception unreadable) {
            Quiet.note(unreadable);
        } finally {
            try {
                tags.release();
            } catch (Exception ignored) {
                Quiet.note(ignored);
            }
        }
        return new Track(file.getPath(),
                titleOf(title, file.getPath()),
                FormatUtils.cleanMeta(artist),
                FormatUtils.cleanMeta(album), duration,
                file.lastModified() / 1000);
    }

    /** Caminho do ficheiro de um URI file:, da propria app ou do
     *  indice do Android; null se nao for ficheiro. */
    public static String pathOf(Context context, Uri uri) {
        if (uri == null) return null;
        if ("file".equals(uri.getScheme())) return uri.getPath();
        if (com.sergio.multidownload.ui.status.StatusFileProvider
                .AUTHORITY.equals(uri.getAuthority())) {
            return uri.getLastPathSegment();
        }
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{MediaStore.MediaColumns.DATA},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                return cursor.getString(0);
            }
        } catch (Exception gone) {
            Quiet.note(gone);
        }
        return null;
    }

    /** pathOf de varios: os do indice do Android numa so pergunta. */
    public static List<String> pathsOf(Context context,
                                       List<Uri> uris) {
        Map<String, String> indexed = new HashMap<>();
        StringBuilder ids = new StringBuilder();
        for (Uri uri : uris) {
            String id = indexId(uri);
            if (id == null) continue;
            if (ids.length() > 0) ids.append(',');
            ids.append(id);
        }
        try (Cursor cursor = ids.length() == 0 ? null
                : context.getContentResolver().query(
                        MediaStore.Files.getContentUri("external"),
                        new String[]{MediaStore.MediaColumns._ID,
                                MediaStore.MediaColumns.DATA},
                        MediaStore.MediaColumns._ID + " IN (" + ids
                                + ")", null, null)) {
            while (cursor != null && cursor.moveToNext()) {
                indexed.put(cursor.getString(0), cursor.getString(1));
            }
        } catch (Exception noAccess) {
            Quiet.note(noAccess);
        }
        List<String> paths = new ArrayList<>();
        for (Uri uri : uris) {
            String id = indexId(uri);
            paths.add(id == null ? pathOf(context, uri)
                    : indexed.get(id));
        }
        return paths;
    }

    /** Numero no indice do Android; null se nao for de la. */
    private static String indexId(Uri uri) {
        if (uri == null || !MediaStore.AUTHORITY.equals(
                uri.getAuthority())) return null;
        String id = uri.getLastPathSegment();
        return id != null && id.matches("\\d+") ? id : null;
    }

    public static boolean isAudio(String name) {
        return name.toLowerCase(Locale.ROOT).matches(
                "[^.].*\\.(mp3|m4a|aac|ogg|opus|wav|flac)");
    }

    /** Titulo das tags; sem elas, o nome sem extensao. */
    static String titleOf(String tag, String path) {
        String title = FormatUtils.cleanMeta(tag);
        if (!title.isEmpty()) return title;
        String name = path.substring(path.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    // ------------------------------------- ordenar/filtrar/agrupar

    public static List<Track> sorted(List<Track> list, int sort) {
        Collator text = collator();
        Comparator<Track> byTitle = (a, b) ->
                text.compare(a.title, b.title);
        Comparator<Track> order = byTitle;
        if (sort == SORT_ARTIST) {
            // Sem artista vai para o fim, nao para o topo.
            order = Comparator.<Track, Boolean>comparing(
                            t -> t.artist.isEmpty())
                    .thenComparing((a, b) ->
                            text.compare(a.artist, b.artist))
                    .thenComparing(byTitle);
        } else if (sort == SORT_ADDED) {
            order = Comparator.<Track>comparingLong(t -> -t.added)
                    .thenComparing(byTitle);
        } else if (sort == SORT_DURATION) {
            order = Comparator.<Track>comparingLong(
                    t -> -t.durationMs).thenComparing(byTitle);
        }
        List<Track> copy = new ArrayList<>(list);
        copy.sort(order);
        return copy;
    }

    /** Todas as palavras, em qualquer ordem e sem acentos. */
    public static List<Track> filter(List<Track> list, String query) {
        String[] words = plain(query).trim().split("\\s+");
        List<Track> found = new ArrayList<>();
        for (Track track : list) {
            String text = plain(track.title + " " + track.artist
                    + " " + track.album);
            boolean all = true;
            for (String word : words) {
                if (!text.contains(word)) {
                    all = false;
                    break;
                }
            }
            if (all) found.add(track);
        }
        return found;
    }

    /** Grupos por ordem alfabetica; a chave vazia fica no fim. */
    public static Map<String, List<Track>> group(List<Track> list,
            Function<Track, String> key) {
        Map<String, List<Track>> groups = new HashMap<>();
        for (Track track : list) {
            groups.computeIfAbsent(key.apply(track),
                    k -> new ArrayList<>()).add(track);
        }
        List<String> names = new ArrayList<>(groups.keySet());
        Collator text = collator();
        names.sort(Comparator.<String, Boolean>comparing(
                String::isEmpty).thenComparing(text::compare));
        Map<String, List<Track>> ordered = new LinkedHashMap<>();
        for (String name : names) ordered.put(name, groups.get(name));
        return ordered;
    }

    public static String plain(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
    }

    public static Collator collator() {
        Collator collator = Collator.getInstance(
                Locale.forLanguageTag("pt-PT"));
        collator.setStrength(Collator.PRIMARY);
        return collator;
    }
}
