package com.sergio.multidownload.services;

import com.sergio.multidownload.utils.Quiet;
import android.content.Context;
import com.yausername.youtubedl_android.YoutubeDL;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Troca o yt-dlp comprimido por uma pasta com o mesmo nome. O
 *  Python nao guarda o codigo ja compilado de um zip: recompilava o
 *  yt-dlp inteiro em cada pedido (mais de metade do arranque). Numa
 *  pasta compila uma vez e reutiliza. O executavel aceita os dois e
 *  a actualizacao da biblioteca apaga a pasta e volta ao zip. */
final class YtDlpUnpacker {
    private YtDlpUnpacker() {}

    private static final String MAIN = "__main__.py";

    /** So sem processos do yt-dlp a correr. Se algo falhar, fica o
     *  zip, que funciona na mesma. */
    static void unpack(Context context) {
        File dir = new File(new File(context.getNoBackupFilesDir(),
                YoutubeDL.baseName), YoutubeDL.ytdlpDirName);
        try {
            unpack(new File(dir, YoutubeDL.ytdlpBin));
        } catch (Exception failed) {
            Quiet.note(failed);
        }
    }

    static void unpack(File binary) throws IOException {
        File parent = binary.getParentFile();
        File fresh = new File(parent, binary.getName() + ".new");
        File zip = new File(parent, binary.getName() + ".zip");
        // App fechada a meio da troca: repor o zip.
        if (!binary.exists() && zip.isFile()) rename(zip, binary);
        if (!binary.isFile()) return;
        delete(fresh);
        try {
            extract(binary, fresh);
            if (!new File(fresh, MAIN).isFile()) {
                throw new IOException("yt-dlp sem " + MAIN);
            }
            rename(binary, zip);
            try {
                rename(fresh, binary);
            } catch (IOException failed) {
                rename(zip, binary);
                throw failed;
            }
            delete(zip);
        } finally {
            delete(fresh);
        }
    }

    private static void extract(File binary, File target)
            throws IOException {
        String root = target.getCanonicalPath() + File.separator;
        try (InputStream in = new BufferedInputStream(
                new FileInputStream(binary), 65536)) {
            skipShebang(in);
            // Nao ZipFile: o do Android recusa um zip com a linha
            // «#!» antes da primeira entrada.
            ZipInputStream entries = new ZipInputStream(in);
            ZipEntry entry;
            while ((entry = entries.getNextEntry()) != null) {
                File out = new File(target, entry.getName());
                if (!out.getCanonicalPath().startsWith(root)) {
                    throw new IOException("entrada fora da pasta");
                }
                if (entry.isDirectory()) {
                    out.mkdirs();
                    continue;
                }
                out.getParentFile().mkdirs();
                java.nio.file.Files.copy(entries, out.toPath());
            }
        }
    }

    private static void skipShebang(InputStream in) throws IOException {
        in.mark(4);
        if (in.read() != '#') {
            in.reset();
            return;
        }
        int read;
        do {
            read = in.read();
        } while (read != '\n' && read != -1);
    }

    private static void rename(File from, File to) throws IOException {
        if (!from.renameTo(to)) {
            throw new IOException("mudar o nome de " + from.getName());
        }
    }

    private static void delete(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) delete(child);
        }
        file.delete();
    }
}
