package com.sergio.multidownload.music;

import android.content.Context;
import android.net.Uri;

import com.sergio.multidownload.services.StreamExtractor;
import com.sergio.multidownload.services.YtDlpRuntime;
import com.sergio.multidownload.utils.Quiet;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Enderecos de stream das musicas online, obtidos com o yt-dlp
 *  so quando sao precisos e reutilizados enquanto nao caducam. */
public final class StreamCache {
    private static final long MAX_AGE_MS = 2 * 60 * 60 * 1000L;

    private static final class Entry {
        final String stream;
        final long at = System.currentTimeMillis();

        Entry(String stream) { this.stream = stream; }
    }

    private static final Map<String, Entry> CACHE =
            new ConcurrentHashMap<>();
    // Um cadeado por video: o prefetch e o leitor nao fazem a
    // mesma extraccao ao mesmo tempo.
    private static final Map<String, Object> LOCKS =
            new ConcurrentHashMap<>();

    private StreamCache() { }

    /** Bloqueia ate haver endereco: chamar fora da UI. */
    static Uri resolve(Context context, String videoId)
            throws IOException {
        return Uri.parse(stream(context, videoId, "vd-play-", true));
    }

    private static String stream(Context context, String videoId,
                                 String process, boolean fast)
            throws IOException {
        synchronized (LOCKS.computeIfAbsent(videoId,
                k -> new Object())) {
            Entry known = CACHE.get(videoId);
            if (known != null && System.currentTimeMillis()
                    - known.at < MAX_AGE_MS) return known.stream;
            String stream;
            try {
                stream = StreamExtractor.extractStream(context,
                        "https://www.youtube.com/watch?v=" + videoId,
                        process + videoId, fast);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException();
            } catch (Exception e) {
                throw new IOException("sem stream", e);
            }
            if (!stream.startsWith("http")) {
                throw new IOException("sem stream");
            }
            CACHE.put(videoId, new Entry(stream));
            return stream;
        }
    }

    /** Endereco recusado pelo servidor: extrair outra vez. */
    static void forget(Uri stream) {
        String url = stream.toString();
        CACHE.values().removeIf(entry -> entry.stream.equals(url));
    }

    /** Primeiros resultados prontos antes do toque. */
    public static void prefetch(Context context, List<String> ids) {
        // Dados moveis: extrai-se so a musica tocada.
        if (ids.isEmpty() || YtDlpRuntime.isMetered(context)) return;
        Context app = context.getApplicationContext();
        new Thread(() -> {
            for (String id : ids) {
                try {
                    stream(app, id, "vd-prefetch-", false);
                } catch (IOException ignored) {
                    Quiet.note(ignored);
                }
            }
        }, "music-prefetch").start();
    }
}
