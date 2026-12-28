package com.sergio.multidownload.utils;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.system.Os;

import com.sergio.multidownload.download.engine.StoragePaths;
import com.sergio.multidownload.music.MusicLibrary;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.UUID;

/** Audio ou video que outra app mandou abrir. Bloqueia: usar fora
 *  da UI. */
public final class OpenedFile {
    private static final String COPIES = "abertos";

    public final Uri uri;
    public final String name;
    public final long size;
    public final boolean audio;
    /** O ficheiro no telemovel; null se so a outra app lhe chega. */
    public final File file;

    public OpenedFile(Context context, Uri uri, String type) {
        this.uri = uri;
        String title = "";
        long bytes = 0;
        if ("content".equals(uri.getScheme())) {
            try (Cursor cursor = context.getContentResolver().query(
                    uri, new String[]{OpenableColumns.DISPLAY_NAME,
                            OpenableColumns.SIZE}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    title = cursor.getString(0);
                    bytes = cursor.getLong(1);
                }
            } catch (Exception noDetails) {
                Quiet.note(noDetails);
            }
            if (type == null) type = typeOf(context, uri);
        }
        file = find(context, uri);
        if (file != null) {
            title = file.getName();
            bytes = file.length();
        } else if (title == null || title.isEmpty()) {
            String last = uri.getLastPathSegment();
            title = last == null ? "" : last.substring(
                    last.lastIndexOf('/') + 1);
        }
        name = title;
        size = bytes;
        audio = isAudio(type, title);
    }

    private static String typeOf(Context context, Uri uri) {
        try {
            return context.getContentResolver().getType(uri);
        } catch (RuntimeException noAccess) {
            Quiet.note(noAccess);
            return null;
        }
    }

    static boolean isAudio(String type, String name) {
        String kind = type == null ? ""
                : type.toLowerCase(Locale.ROOT);
        if (kind.startsWith("audio/")) return true;
        if (kind.startsWith("video/")) return MusicLibrary.isAudio(name);
        return kind.endsWith("ogg") || MusicLibrary.isAudio(name);
    }

    // -------------------------------------------------- ficheiro

    private static File find(Context context, Uri uri) {
        File known = readable(MusicLibrary.pathOf(context, uri));
        if (known != null || !"content".equals(uri.getScheme())) {
            return known;
        }
        // Muitas apps escondem o caminho, mas o ficheiro aberto
        // sabe onde esta.
        try (ParcelFileDescriptor open = context.getContentResolver()
                .openFileDescriptor(uri, "r")) {
            if (open == null) return null;
            File found = readable(Os.readlink(
                    "/proc/self/fd/" + open.getFd()));
            return found != null && found.length()
                    == open.getStatSize() ? found : null;
        } catch (Exception streamOnly) {
            Quiet.note(streamOnly);
            return null;
        }
    }

    private static File readable(String path) {
        if (path == null || !path.startsWith("/")) return null;
        try {
            File file = new File(publicPath(
                    new File(path).getCanonicalPath()));
            return file.isFile() && file.canRead() ? file : null;
        } catch (IOException broken) {
            Quiet.note(broken);
            return null;
        }
    }

    /** O mesmo ficheiro tem varios caminhos; a biblioteca, as
     *  posicoes e os favoritos usam sempre /storage/. */
    static String publicPath(String path) {
        return path
                .replaceFirst("^/mnt/(user|pass_through)/\\d+/",
                        "/storage/")
                .replaceFirst("^/data/media/(\\d+)/",
                        "/storage/emulated/$1/")
                .replaceFirst("^/(sdcard|storage/self/primary)/",
                        "/storage/emulated/0/");
    }

    /** Copia so para tocar: a musica continua depois de a outra app
     *  retirar a licenca. Fica apenas a ultima. */
    public File copy(Context context) throws IOException {
        File all = new File(context.getExternalCacheDir(), COPIES);
        File folder = new File(all, UUID.randomUUID().toString());
        File copy = new File(folder, StoragePaths.safeFileName(name));
        if (!folder.mkdirs()) throw new IOException("sem pasta");
        try (InputStream in = context.getContentResolver()
                .openInputStream(uri);
             OutputStream out = new FileOutputStream(copy)) {
            if (in == null) throw new IOException("sem ficheiro");
            StoragePaths.copyStream(in, out);
        } catch (IOException | RuntimeException failed) {
            delete(folder);
            throw failed;
        }
        File[] older = all.listFiles();
        if (older != null) {
            for (File one : older) {
                if (!one.equals(folder)) delete(one);
            }
        }
        return copy;
    }

    private static void delete(File folder) {
        File[] files = folder.listFiles();
        if (files != null) {
            for (File file : files) file.delete();
        }
        folder.delete();
    }
}
