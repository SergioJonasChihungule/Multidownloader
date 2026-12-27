package com.sergio.multidownload.utils;


/** Formatacao de tamanhos, duracoes, tempos e metadados. Extraido de YtDlpService sem mudar comportamento. */
public final class FormatUtils {
    private FormatUtils() {}

    // Velocidade com duas casas decimais, base decimal como os
    // tamanhos: «3,21 MB/s».
    public static String formatSpeed(double bytesPerSecond) {
        java.util.Locale pt = java.util.Locale.forLanguageTag("pt-PT");
        if (bytesPerSecond >= 1000000000.0) {
            return String.format(pt, "%.2f GB/s",
                    bytesPerSecond / 1000000000.0);
        }
        return String.format(pt, "%.2f MB/s",
                bytesPerSecond / 1000000.0);
    }

    // Segundos com milissegundos para --download-sections
    // (ex.: 12.500). Locale ROOT: ponto decimal sempre.
    public static String clipSeconds(long ms) {
        return String.format(java.util.Locale.ROOT, "%.3f", ms / 1000.0);
    }

    // Tempo curto para nomes/detalhes do trecho (ex.: 1-05).
    public static String clipTimeLabel(long ms) {
        long total = Math.max(0, Math.round(ms / 1000.0));
        long h = total / 3600;
        long m = (total % 3600) / 60;
        long sec = total % 60;
        return h > 0
                ? String.format(java.util.Locale.ROOT,
                        "%d-%02d-%02d", h, m, sec)
                : String.format(java.util.Locale.ROOT,
                        "%d-%02d", m, sec);
    }

    // Base decimal 1000 em todo o lado (dialogo, Recentes,
    // pesquisa, notificacoes), como a galeria/gestor de
    // ficheiros do telemovel: com base 1024 os Recentes
    // mostravam «7,1 MB» num ficheiro que a galeria mostra
    // «7,45 MB». Duas casas decimais em KB, MB e GB (pedido
    // do Sergio, como a galeria): «766,00 KB», «7,45 MB»,
    // «96,76 MB» — nunca «0 MB» num ficheiro pequeno.
    public static String formatSize(long bytes) {
        java.util.Locale pt = java.util.Locale.forLanguageTag("pt-PT");
        double mb = bytes / 1000000.0;
        if (mb < 1) {
            return String.format(pt, "%.2f KB", bytes / 1000.0);
        }
        if (mb < 1000) {
            return String.format(pt, "%.2f MB", mb);
        }
        double gb = bytes / 1000000000.0;
        return String.format(pt, "%.2f GB", gb);
    }

    public static String formatDuration(long seconds) {
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        long s = seconds % 60;
        return h > 0
                ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", h, m, s)
                : String.format(java.util.Locale.ROOT, "%d:%02d", m, s);
    }

    public static double unitFactor(String unit) {
        return "GiB".equals(unit) ? 1073741824.0
                : "MiB".equals(unit) ? 1048576.0
                : "KiB".equals(unit) ? 1024.0 : 1.0;
    }

    /** Metadado limpo: «null»/«Unknown» contam como vazio. */
    public static String cleanMeta(String value) {
        if (value == null) return "";
        String v = value.trim();
        if (v.equalsIgnoreCase("null")
                || v.equalsIgnoreCase("unknown")
                || v.equalsIgnoreCase("desconhecido")
                || v.equalsIgnoreCase("<unknown>")) return "";
        return v;
    }

    /** Artista antes de « - » no titulo, ou "". */
    public static String artistFromTitle(String title) {
        if (title == null) return "";
        String t = title.trim();
        int dash = t.indexOf(" - ");
        if (dash <= 0 || dash > 60) return "";
        return cleanMeta(t.substring(0, dash));
    }

    /** Canal como artista: sem «VEVO» nem « - Topic». */
    public static String cleanUploader(String uploader) {
        String v = cleanMeta(uploader);
        if (v.endsWith(" - Topic")) {
            v = v.substring(0, v.length() - 8).trim();
        }
        if (v.length() > 4 && v.endsWith("VEVO")) {
            v = v.substring(0, v.length() - 4).trim();
        }
        return v;
    }
}
