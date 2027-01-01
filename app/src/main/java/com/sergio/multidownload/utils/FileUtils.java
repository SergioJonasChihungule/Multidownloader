package com.sergio.multidownload.utils;

import java.io.File;

/** Utilitarios de ficheiros/pastas. Extraido de YtDlpService sem mudar comportamento. */
public final class FileUtils {
    private FileUtils() {}

    public static long dirSize(File f) {
        if (f == null) return 0;
        if (f.isFile()) return f.length();
        long sum = 0;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) sum += dirSize(k);
        return sum;
    }

    public static long deleteTree(File f) {
        if (f == null || !f.exists()) return 0;
        long size = dirSize(f);
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteTree(k);
        }
        return f.delete() ? size : 0;
    }

    /** Bytes ja em disco nos parciais da pasta (yt-dlp .part +
     *  faixa concluida, nativo .part/ficheiro parcial). Sem
     *  info.json/capa/letra: nao sao dados do download. */
    public static long partialBytes(File dir) {
        if (dir == null || !dir.isDirectory()) return 0;
        long sum = 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        for (File file : files) {
            if (!file.isFile()) continue;
            String name = file.getName()
                    .toLowerCase(java.util.Locale.ROOT);
            if (name.equals("info.json")
                    || name.endsWith(".ytdl")
                    || name.endsWith(".jpg") || name.endsWith(".jpeg")
                    || name.endsWith(".png") || name.endsWith(".webp")
                    || name.endsWith(".lrc") || name.endsWith(".srt")
                    || name.endsWith(".vtt") || name.endsWith(".txt")
                    || name.startsWith("lyrics-")) {
                continue;
            }
            if (name.endsWith(".part") || name.endsWith(".mp4")
                    || name.endsWith(".mp3") || name.endsWith(".webm")
                    || name.endsWith(".mov") || name.endsWith(".m4v")
                    || name.endsWith(".m4a") || name.endsWith(".3gp")
                    || name.endsWith(".mkv") || name.endsWith(".opus")) {
                sum += file.length();
            }
        }
        return sum;
    }

    /** Apaga os parciais .part (e o estado .ytdl) da pasta,
     *  recursivo. Usado apos um 416: o parcial esta completo
     *  ou maior que o formato, e qualquer retoma com
     *  --continue/Range repete o erro. */
    public static void deletePartials(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file.isDirectory()) {
                deletePartials(file);
            } else if (file.isFile()) {
                String name = file.getName()
                        .toLowerCase(java.util.Locale.ROOT);
                if (name.endsWith(".part")
                        || name.endsWith(".ytdl")) {
                    file.delete();
                }
            }
        }
    }

    public static void collectFiles(File dir,
                                     java.util.List<File> out) {
        File[] files = dir == null ? null : dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file.isDirectory()) collectFiles(file, out);
            else if (file.isFile()) out.add(file);
        }
    }

    // Area (largura x altura) de uma imagem em bytes/ficheiro,
    // so pelos bounds, sem descodificar a imagem inteira.
    public static long imageArea(byte[] data) {
        android.graphics.BitmapFactory.Options bounds =
                new android.graphics.BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeByteArray(
                data, 0, data.length, bounds);
        return bounds.outWidth > 0 && bounds.outHeight > 0
                ? (long) bounds.outWidth * bounds.outHeight : 0;
    }

    /** True se o ficheiro comeca pela assinatura JPEG. */
    public static boolean isJpegFile(File file) {
        try (java.io.InputStream in =
                     new java.io.FileInputStream(file)) {
            return in.read() == 0xFF && in.read() == 0xD8
                    && in.read() == 0xFF;
        } catch (Throwable th) {
            return false;
        }
    }

    /** Nome seguro para ficheiro de video (unico sitio; antes
     *  duplicado em LinkResolver/DownloadReceiver). maxLength
     *  <= 0 nao trunca. */
    public static String sanitizeVideoName(String name, int maxLength) {
        String cleaned = PlainText.of(name).replaceAll("[^A-Za-z0-9À-ÿ _-]", " ")
                .replaceAll("\\s+", "-").replaceAll("^-+|-+$", "");
        if (maxLength > 0 && cleaned.length() > maxLength) {
            cleaned = cleaned.substring(0, maxLength);
        }
        return cleaned.isEmpty() ? "video" : cleaned;
    }

    /** Extensao de video do URL (ou do Content-Type), "mp4"
     *  por omissao. Unico sitio; antes duplicado. */
    public static String videoExtension(String url,
                                        String contentType) {
        String path = url.split("[?#]")[0]
                .toLowerCase(java.util.Locale.ROOT);
        for (String ext : new String[]{"mp4", "webm", "mov", "m4v",
                "3gp"}) {
            if (path.endsWith("." + ext)) return ext;
        }
        if (contentType != null) {
            if (contentType.contains("webm")) return "webm";
            if (contentType.contains("quicktime")) return "mov";
            if (contentType.contains("3gpp")) return "3gp";
        }
        return "mp4";
    }

    /** Rename atomico com reserva de copia (unico sitio; antes
     *  duplicado nos caches de extraccao). */
    public static void renameOrCopy(File tmp, File dest)
            throws java.io.IOException {
        if (!tmp.renameTo(dest)) {
            java.nio.file.Files.copy(tmp.toPath(), dest.toPath(),
                    java.nio.file.StandardCopyOption
                            .REPLACE_EXISTING);
            tmp.delete();
        }
    }
}
