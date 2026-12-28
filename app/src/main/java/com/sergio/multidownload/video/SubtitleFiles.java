package com.sergio.multidownload.video;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import com.sergio.multidownload.utils.Quiet;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Ficheiros de legendas ao lado do video ou noutras pastas. */
public final class SubtitleFiles {
    private static final long MAX_BYTES = 8 * 1024 * 1024;

    private SubtitleFiles() { }

    /** Tipo para o ExoPlayer, ou null se nao for legenda. */
    public static String mimeOf(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".srt")) return "application/x-subrip";
        if (lower.endsWith(".vtt")) return "text/vtt";
        if (lower.endsWith(".ass") || lower.endsWith(".ssa")) {
            return "text/x-ssa";
        }
        return null;
    }

    /** Legenda com o nome do video («filme.srt», «filme.pt.srt»),
     *  que entra sozinha; null se nao houver. */
    public static File beside(String videoPath) {
        File video = new File(videoPath);
        File[] files = video.getParentFile() == null ? null
                : video.getParentFile().listFiles();
        File best = null;
        if (files == null) return null;
        for (File file : files) {
            if (belongs(video.getName(), file.getName())
                    && (best == null || file.getName().length()
                            < best.getName().length())) {
                best = file;
            }
        }
        return best;
    }

    static boolean belongs(String video, String subtitle) {
        if (mimeOf(subtitle) == null) return false;
        int dot = video.lastIndexOf('.');
        String base = (dot > 0 ? video.substring(0, dot) : video)
                .toLowerCase(Locale.ROOT);
        return subtitle.toLowerCase(Locale.ROOT).startsWith(base + ".");
    }

    /** Todas as do telemovel, as da pasta do video primeiro.
     *  Bloqueia: chamar fora da UI. */
    public static List<File> all(Context context, String videoPath) {
        Set<File> found = new LinkedHashSet<>();
        File[] near = new File(videoPath).getParentFile().listFiles();
        if (near != null) {
            for (File file : near) {
                if (mimeOf(file.getName()) != null) found.add(file);
            }
        }
        String name = MediaStore.Files.FileColumns.DATA;
        try (Cursor cursor = context.getContentResolver().query(
                MediaStore.Files.getContentUri("external"),
                new String[]{name}, name + " LIKE '%.srt' OR " + name
                        + " LIKE '%.vtt' OR " + name
                        + " LIKE '%.ass' OR " + name
                        + " LIKE '%.ssa'", null,
                MediaStore.Files.FileColumns.DATE_ADDED + " DESC")) {
            while (cursor != null && cursor.moveToNext()) {
                File file = new File(cursor.getString(0));
                if (file.isFile()) found.add(file);
            }
        } catch (Exception noAccess) {
            Quiet.note(noAccess);
        }
        return new ArrayList<>(found);
    }

    /** Copia em UTF-8 na cache: muitas legendas em portugues vem em
     *  Windows-1252 e apareciam com os acentos trocados. */
    public static Uri readable(Context context, File file)
            throws IOException {
        if (file.length() > MAX_BYTES) {
            throw new IOException("legenda demasiado grande");
        }
        String text = decode(Files.readAllBytes(file.toPath()));
        File copy = new File(context.getCacheDir(), "legenda");
        Files.write(copy.toPath(),
                text.getBytes(StandardCharsets.UTF_8));
        return Uri.fromFile(copy);
    }

    static String decode(byte[] data) {
        if (data.length > 1 && (data[0] == (byte) 0xFF
                && data[1] == (byte) 0xFE || data[0] == (byte) 0xFE
                && data[1] == (byte) 0xFF)) {
            return new String(data, StandardCharsets.UTF_16);
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .decode(ByteBuffer.wrap(data)).toString();
        } catch (CharacterCodingException older) {
            return new String(data, Charset.forName("windows-1252"));
        }
    }
}
