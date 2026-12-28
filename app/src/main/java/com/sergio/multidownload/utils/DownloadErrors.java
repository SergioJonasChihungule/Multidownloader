package com.sergio.multidownload.utils;


/** Classificacao de erros do yt-dlp. Extraido de YtDlpService sem mudar comportamento. */
public final class DownloadErrors {
    private DownloadErrors() {}

    /** 403 do servidor de media: URL directo expirado/recusado
     *  (nativo: «HTTP 403»; yt-dlp: «HTTP Error 403: Forbidden»). */
    public static boolean isForbiddenError(Exception e) {
        // Causas incluidas: o 403 vinha por vezes embrulhado
        // noutra excepcao e a deteccao so olhava a de fora,
        // por isso nenhum retry de 403 arrancava.
        for (Throwable t = e; t != null; t = t.getCause()) {
            String message = t.getMessage();
            if (message == null) continue;
            String m = message.toLowerCase(java.util.Locale.ROOT);
            if (m.contains("http error 403")
                    || m.contains("http 403")
                    || m.contains("status code 403")
                    || m.contains("status 403")
                    || (m.contains("403") && m.contains("forbidden"))) {
                return true;
            }
        }
        return false;
    }

    private static final java.util.regex.Pattern SERVER_REPLY =
            java.util.regex.Pattern.compile(
                    "(?i)\\bhttp (?:error )?[45]\\d\\d\\b");

    /** O servidor respondeu com um erro: ha ligacao. */
    public static boolean isServerReply(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String message = t.getMessage();
            if (message != null
                    && SERVER_REPLY.matcher(message).find()) {
                return true;
            }
        }
        return false;
    }

    /** 416 do servidor: o Range pedido comeca no fim (ou
     *  alem) do ficheiro. Acontece ao retomar com --continue
     *  um .part ja completo ou maior que o formato actual
     *  (faixa nativa terminada e a outra/mux falhou, ou o
     *  retry generico escolheu um formato mais pequeno com
     *  o mesmo nome): o yt-dlp pede bytes=<tamanho do .part>-
     *  e o servidor recusa. Retomar outra vez na mesma pasta
     *  repete o 416; so apagar os .part e recomecar resolve. */
    public static boolean isRangeError(Exception e) {
        String message = e == null ? null : e.getMessage();
        if (message == null) return false;
        String m = message.toLowerCase(java.util.Locale.ROOT);
        return m.contains("http error 416")
                || m.contains("http 416")
                || m.contains("range not satisfiable");
    }

    /** Selector sem correspondencia na extraccao usada:
     *  ids exactos de outra extraccao (live do Facebook:
     *  os ids do dialogo podem nao existir na extraccao
     *  dos metadados/reserva, ou esta vir sem formatos) ou
     *  selector generico restrito demais para os formatos
     *  DASH da live. Repetir o mesmo selector nao resolve:
     *  e largar os ids e escolher por qualidade. */
    public static boolean isFormatUnavailableError(Exception e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String message = t.getMessage();
            if (message == null) continue;
            String m = message.toLowerCase(java.util.Locale.ROOT);
            if (m.contains("requested format is not available")
                    || m.contains("requested format not available")
                    || m.contains("no video formats found")) {
                return true;
            }
        }
        return false;
    }

    public static boolean isClosedFileError(Exception e) {
        String message = e == null ? null : e.getMessage();
        return message != null && message.toLowerCase(
                java.util.Locale.ROOT).contains(
                "i/o operation on closed file");
    }
}
