package com.sergio.multidownload.music;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.lyrics.LrclibClient;
import com.sergio.multidownload.lyrics.LyricsManager;
import com.sergio.multidownload.utils.Quiet;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** Letra: o .lrc ao lado do audio, a que ja foi encontrada
 *  antes e, por fim, o LRCLIB (o mesmo dos downloads). */
public final class LyricsLoader {
    private static final ExecutorService POOL =
            Executors.newSingleThreadExecutor();
    private static final Handler MAIN =
            new Handler(Looper.getMainLooper());

    /** A pasta "lyrics" de antes podia ter letras de outro artista. */
    private static final String OLD_DIR = "lyrics";
    private static final String DIR = "lyrics2";

    private static final AtomicInteger LATEST = new AtomicInteger();

    private LyricsLoader() { }

    /** done corre na thread principal, com null se nao houver. So
     *  conta o ultimo pedido: ao saltar musicas, os que ainda
     *  esperavam sao abandonados sem chamar done. */
    public static void load(Context context, Track track,
                            long durationMs, Consumer<Lyrics> done) {
        File dir = new File(context.getFilesDir(), DIR);
        int turn = LATEST.incrementAndGet();
        POOL.execute(() -> {
            if (turn != LATEST.get()) return;
            dropOld(new File(context.getFilesDir(), OLD_DIR));
            Lyrics lyrics = find(dir, track, durationMs);
            MAIN.post(() -> done.accept(lyrics));
        });
    }

    /** Com outro titulo ou artista, a letra pode ser outra. */
    public static void forget(Context context, String id) {
        File dir = new File(context.getFilesDir(), DIR);
        POOL.execute(() -> {
            cached(dir, id).delete();
            never(dir, id).delete();
        });
    }

    private static void dropOld(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) file.delete();
        dir.delete();
    }

    /** Audio de um video das redes sociais: nao se procura letra. */
    public static void never(Context context, String id) {
        if (id == null || id.isEmpty()) return;
        File dir = new File(context.getFilesDir(), DIR);
        POOL.execute(() -> {
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            cached(dir, id).delete();
            try {
                Files.write(never(dir, id).toPath(), new byte[0]);
            } catch (Exception full) {
                Quiet.note(full);
            }
        });
    }

    private static File never(File dir, String id) {
        return new File(dir, cached(dir, id).getName() + ".none");
    }

    private static File cached(File dir, String id) {
        return new File(dir, UUID.nameUUIDFromBytes(id.getBytes(
                StandardCharsets.UTF_8)) + ".lrc");
    }

    private static Lyrics find(File dir, Track track,
                               long durationMs) {
        if (never(dir, track.id).exists()) return null;
        if (!track.isOnline()) {
            int dot = track.id.lastIndexOf('.');
            String base = dot > track.id.lastIndexOf('/')
                    ? track.id.substring(0, dot) : track.id;
            File file = new File(base + ".lrc");
            Lyrics beside = read(file);
            if (beside != null && isTrusted(file)) {
                return beside;
            }
        }
        File cached = cached(dir, track.id);
        Lyrics known = read(cached);
        if (known != null) return known;
        if (!LrclibClient.canCheck(track.title, track.artist)) {
            return null;
        }
        long seconds = durationMs / 1000;
        for (String query : queries(track)) {
            try {
                String text = LrclibClient.pick(
                        LrclibClient.search(query),
                        track.title, track.artist, seconds);
                Lyrics lyrics = Lyrics.parse(text);
                if (lyrics == null || !lyrics.synced) continue;
                if (dir.isDirectory() || dir.mkdirs()) {
                    Files.write(cached.toPath(), text.getBytes(
                            StandardCharsets.UTF_8));
                }
                return lyrics;
            } catch (Exception offline) {
                Quiet.note(offline);
            }
        }
        return null;
    }

    /** Os .lrc que as versoes anteriores puseram na pasta da app
     *  podem ser de outra musica, automaticos ou traduzidos: nao se
     *  mostram (nem se apagam). Os de outras pastas sao do dono. */
    private static boolean isTrusted(File file) {
        if (!StoragePaths.audioDir().equals(file.getParentFile())) {
            return true;
        }
        try (java.io.BufferedReader reader =
                Files.newBufferedReader(file.toPath())) {
            return LyricsManager.MARK.equals(reader.readLine());
        } catch (Exception unreadable) {
            Quiet.note(unreadable);
            return false;
        }
    }

    static Set<String> queries(Track track) {
        String title = LrclibClient.cleanSongTitle(track.title);
        Set<String> queries = new LinkedHashSet<>();
        if (title.isEmpty()) return queries;
        // "Artista - Musica" no titulo ja traz o artista; o canal
        // de um video pode ser o de quem o publicou.
        if (!track.artist.isEmpty() && !title.contains(" - ")) {
            queries.add(track.artist + " " + title);
        }
        queries.add(title);
        return queries;
    }

    private static Lyrics read(File file) {
        // Um .lrc tem poucos KB; mais do que isto nao e letra.
        if (!file.isFile() || file.length() > 1_000_000) return null;
        try {
            return Lyrics.parse(new String(Files.readAllBytes(
                    file.toPath()), StandardCharsets.UTF_8));
        } catch (Exception unreadable) {
            Quiet.note(unreadable);
            return null;
        }
    }
}
