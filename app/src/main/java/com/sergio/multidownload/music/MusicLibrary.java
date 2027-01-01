package com.sergio.multidownload.music;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.MediaStore;

import com.sergio.multidownload.data.DeviceList;
import com.sergio.multidownload.download.engine.AudioTagger;
import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.utils.Quiet;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.text.Collator;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/** Musicas do telemovel: as do indice do Android mais as da
 *  pasta da app que ele ainda nao tenha visto. */
public final class MusicLibrary {
    public static final int SORT_ADDED = 0;
    public static final int SORT_TITLE = 1;
    public static final int SORT_ARTIST = 2;
    public static final int SORT_DURATION = 3;

    private static final DeviceList<Track> LIST = new Tracks();

    /** Titulo e artista ja lidos dos ficheiros, para nao os abrir
     *  outra vez sempre que a lista se atualiza. */
    private static final Map<String, String[]> REPAIRED =
            new ConcurrentHashMap<>();

    private MusicLibrary() { }

    /** Outro objeto sempre que muda alguma musica. */
    public static List<Track> tracks() { return LIST.items(); }

    public static boolean isLoaded() { return LIST.isLoaded(); }

    /** Dados atuais desta musica, se estiver na biblioteca. */
    public static Track known(Track track) {
        Track current = LIST.find(track.id);
        return current == null ? track : current;
    }

    /** Ainda no telemovel; as da biblioteca ja foram vistas la. */
    public static boolean isPresent(Track track) {
        return LIST.find(track.id) != null || track.exists();
    }

    /** onUpdate na thread principal, uma ou mais vezes: comparar
     *  tracks() com a lista que esta no ecra. */
    public static void refresh(Context context, Runnable onUpdate) {
        LIST.refresh(context, onUpdate);
    }

    private static final class Tracks extends DeviceList<Track> {
        @Override protected String snapshotName() {
            return "library_music.bin";
        }

        @Override protected String pathOf(Track track) {
            return track.id;
        }

        @Override protected boolean same(Track a, Track b) {
            return a.id.equals(b.id) && a.title.equals(b.title)
                    && a.artist.equals(b.artist)
                    && a.album.equals(b.album)
                    && a.durationMs == b.durationMs
                    && a.added == b.added;
        }

        @Override protected List<Track> indexed(Context context) {
            String[] columns = {MediaStore.Audio.Media.DATA,
                    MediaStore.Audio.Media.TITLE,
                    MediaStore.Audio.Media.ARTIST,
                    MediaStore.Audio.Media.ALBUM,
                    MediaStore.Audio.Media.DURATION,
                    MediaStore.Audio.Media.DATE_ADDED};
            List<Track> found = new ArrayList<>();
            SharedPreferences edited = AddedDates.load(context);
            try (Cursor cursor = context.getContentResolver().query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    columns, MediaStore.Audio.Media.IS_MUSIC + "!=0",
                    null, null)) {
                if (cursor == null) return null;
                while (cursor.moveToNext()) {
                    String path = cursor.getString(0);
                    if (path == null) continue;
                    found.add(repaired(new Track(path,
                            titleOf(cursor.getString(1), path),
                            FormatUtils.cleanMeta(cursor.getString(2)),
                            FormatUtils.cleanMeta(cursor.getString(3)),
                            cursor.getLong(4), AddedDates.of(edited,
                                    path, cursor.getLong(5)))));
                }
            } catch (Exception noAccess) {
                Quiet.note(noAccess);
                return null;
            }
            return found;
        }

        @Override protected File ownFolder() {
            return StoragePaths.audioDir();
        }

        @Override protected boolean accepts(String name) {
            return isAudio(name);
        }

        @Override protected Track read(File file) {
            return MusicLibrary.read(file);
        }

        @Override protected boolean isCurrent(Track track, File file) {
            return track.durationMs > 0
                    && track.added == file.lastModified() / 1000;
        }

        @Override protected void write(Track track,
                DataOutputStream out) throws IOException {
            out.writeUTF(track.id);
            out.writeUTF(track.title);
            out.writeUTF(track.artist);
            out.writeUTF(track.album);
            out.writeLong(track.durationMs);
            out.writeLong(track.added);
        }

        @Override protected Track read(DataInputStream in)
                throws IOException {
            return repaired(new Track(in.readUTF(), in.readUTF(),
                    in.readUTF(), in.readUTF(), in.readLong(),
                    in.readLong()));
        }
    }

    /** Musica de um ficheiro qualquer. Bloqueia: fora da UI. */
    public static Track of(File file) {
        Track known = LIST.find(file.getPath());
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
        return repaired(new Track(file.getPath(),
                titleOf(title, file.getPath()),
                FormatUtils.cleanMeta(artist),
                FormatUtils.cleanMeta(album), duration,
                file.lastModified() / 1000));
    }

    /** O leitor de tags do Android troca por «?» cada byte dos
     *  caracteres que nao conhece: uma letra com estilo ou um emoji
     *  dao «????». */
    static boolean isGarbled(String text) {
        return text.contains("????") || text.contains("\uFFFD");
    }

    public static boolean isGarbled(Track track) {
        return isGarbled(track.title) || isGarbled(track.artist);
    }

    /** Com o titulo e o artista lidos diretamente do ficheiro, se os
     *  do Android vierem estragados. Bloqueia: fora da UI. */
    public static Track repaired(Track track) {
        if (track.isOnline() || !isGarbled(track)) return track;
        File file = new File(track.id);
        String name = track.id.toLowerCase(Locale.ROOT);
        boolean mp3 = name.endsWith(".mp3");
        if (!mp3 && !name.endsWith(".m4a")) return track;
        String[] tags = REPAIRED.computeIfAbsent(
                track.id + "|" + file.lastModified(), key ->
                        new String[]{AudioTagger.existingText(file,
                                mp3, true), AudioTagger.existingText(
                                file, mp3, false)});
        return new Track(track.id,
                isGarbled(track.title) && !tags[0].isEmpty()
                        ? tags[0] : track.title,
                isGarbled(track.artist) && !tags[1].isEmpty()
                        ? tags[1] : track.artist,
                track.album, track.durationMs, track.added);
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
