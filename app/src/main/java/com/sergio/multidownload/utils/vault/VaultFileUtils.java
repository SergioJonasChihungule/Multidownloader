package com.sergio.multidownload.utils.vault;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Ficheiros do Cofre: escrita atomica/sync e leitura total. */
public final class VaultFileUtils {

    private VaultFileUtils() { }

    public static void moveFileSync(File tmp, File dest)
            throws Exception {
        try {
            java.nio.file.Files.move(tmp.toPath(), dest.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption
                            .REPLACE_EXISTING);
            return;
        } catch (Exception atomicFailed) {
            try {
                java.nio.file.Files.move(tmp.toPath(),
                        dest.toPath(),
                        java.nio.file.StandardCopyOption
                                .REPLACE_EXISTING);
                return;
            } catch (Exception moveFailed) {
                copyFileSync(tmp, dest);
            }
        }
        if (!dest.isFile() || dest.length() != tmp.length()) {
            throw new IOException("vault.key");
        }
    }

    public static void copyFileSync(File from, File to)
            throws Exception {
        try (InputStream in = new FileInputStream(from);
             FileOutputStream fos = new FileOutputStream(to);
             BufferedOutputStream out =
                     new BufferedOutputStream(fos, 64 * 1024)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            out.flush();
            fos.getFD().sync();
        }
    }

    public static void deleteRecursively(File file) {
        if (file == null) return;
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) deleteRecursively(child);
        }
        file.delete();
    }

    public static void readFully(InputStream in, byte[] buffer)
            throws Exception {
        int offset = 0;
        int zeroReads = 0;
        while (offset < buffer.length) {
            int read = in.read(buffer, offset, buffer.length - offset);
            if (read == -1) throw new IllegalStateException("curto");
            if (read == 0 && ++zeroReads > 100) {
                throw new IllegalStateException("curto");
            }
            offset += read;
        }
    }

    /** Le ate encher o buffer; -1 so se EOF imediato. */
    public static int readUpTo(InputStream in, byte[] buffer)
            throws Exception {
        int offset = 0;
        int zeroReads = 0;
        while (offset < buffer.length) {
            int read = in.read(buffer, offset,
                    buffer.length - offset);
            if (read == -1) break;
            if (read == 0 && ++zeroReads > 100) {
                throw new IOException("leitura parada");
            }
            offset += read;
        }
        return offset == 0 ? -1 : offset;
    }
}
