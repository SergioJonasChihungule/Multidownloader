package com.sergio.multidownload.ui.recents;

import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.utils.ProgressUtils;


/** Texto/ordem dos estados nos Recentes (grupo de ordenacao,
 *  linhas estado/detalhe com x/y e velocidade, tamanho
 *  essencial). Extraido de RecentsController sem mudar
 *  comportamento. */
public final class RecentsStatusText {

    private RecentsStatusText() { }

    public static boolean isFinishedStatus(String status) {
        return status.startsWith("Guardado")
                || status.startsWith("Falhou")
                || status.startsWith("Cancelado");
    }

    public static boolean isVideoRecent(org.json.JSONObject item) {
        if (item.has("audio") && item.optBoolean("audio")) {
            return false;
        }
        String name = item.optString("title", "")
                .toLowerCase(java.util.Locale.ROOT);
        return name.endsWith(".mp4") || name.endsWith(".webm")
                || name.endsWith(".mov") || name.endsWith(".m4v")
                || name.endsWith(".mkv") || name.endsWith(".3gp");
    }

    public static int statusGroup(String status) {
        if (status.startsWith("A descarregar")
                || status.startsWith("Pausado")
                || status.startsWith("A guardar")
                || status.startsWith("A converter")
                || status.startsWith("A tentar")) return 1;
        if (status.startsWith("A preparar")) return 2;
        if (status.startsWith("Pendente")) return 3;
        if (status.startsWith("Falhou")
                || status.startsWith("Cancelado")) return 4;
        return 5; // Guardado / concluido
    }

    // Organizacao do cartao a descarregar: a linha de estado
    // fica «A descarregar... 83%» e a linha de detalhe, onde
    // estava «Video · 124,87 MB · 3:59», fica no formato
    // d_size/f_size · velocidade · duracao restante:
    // «104,09 MB / 124,87 MB · 0,91 MB/s · faltam ~23s»
    // (trecho idem, com o final esperado do trecho; era
    // «30,41 MB · 0,83 MB/s», sem /final nem restante).
    // O registo e a notificacao mantem o texto completo;
    // a troca e so na apresentacao dos Recentes.
    // Sem bytes/velocidade (inicio do download), o detalhe
    // mantem «Video · tamanho · duracao». Pausado igual, sem
    // velocidade/tempo (nao os tem). Concluido nao passa aqui.
    // Tamanho essencial desde Pendente/A preparar: registo sem
    // tamanho (antigo, ou metadados ainda a caminho) mostra
    // «a obter tamanho...» em vez de so «Audio \u00b7 6:21».
    public static String withSizePlaceholder(String status,
            String detail, boolean audio, long duration) {
        if (status.startsWith("Guardado")
                || status.startsWith("Falhou")
                || status.startsWith("Cancelado")) {
            return detail;
        }
        if (detail.contains(" KB") || detail.contains(" MB")
                || detail.contains(" GB")
                || detail.contains("a obter tamanho")) {
            return detail;
        }
        String type = detail.startsWith("\u00c1udio") ? "\u00c1udio"
                : detail.startsWith("V\u00eddeo") ? "V\u00eddeo"
                : audio ? "\u00c1udio" : "V\u00eddeo";
        String rest = detail;
        if (rest.startsWith(type)) {
            rest = rest.substring(type.length()).trim();
            if (rest.startsWith("\u00b7")) {
                rest = rest.substring(1).trim();
            }
        }
        if (rest.isEmpty() && duration > 0) {
            rest = String.format(java.util.Locale.ROOT, "%d:%02d",
                    duration / 60, duration % 60);
            if (duration >= 3600) {
                rest = String.format(java.util.Locale.ROOT,
                        "%d:%02d:%02d", duration / 3600,
                        (duration % 3600) / 60, duration % 60);
            }
        }
        return type + " \u00b7 a obter tamanho..."
                + (rest.isEmpty() ? "" : " \u00b7 " + rest);
    }

    public static final java.util.regex.Pattern SIZE_PART =
            java.util.regex.Pattern.compile(
                    "([0-9]+(?:[.,][0-9]+)?)"
                            + "(?: ?(KB|MB|GB|B))?"
                            + "(?: ?/ ?([0-9]+(?:[.,][0-9]+)?)"
                            + " ?(KB|MB|GB|B))?");
    public static final java.util.regex.Pattern SPEED_PART =
            java.util.regex.Pattern.compile(
                    "[0-9]+(?:[.,][0-9]+)? ?(KB|MB|GB)/s");
    public static final java.util.regex.Pattern PERCENT_PART =
            java.util.regex.Pattern.compile(
                    "([0-9]+(?:[.,][0-9]+)?)%");

    public static String[] splitDownloadLines(String status,
                                               String detail) {
        if (!status.startsWith("A descarregar")
                && !status.startsWith("Pausado")) {
            return new String[]{status, detail};
        }
        StringBuilder state = new StringBuilder();
        String bytes = null;
        boolean bytesComplete = false;
        String speed = null;
        String eta = null;
        boolean waiting = ProgressUtils.isWaitingNetwork(status);
        for (String part : status.split(" · ")) {
            // No cartao, estreito, so o motivo da pausa.
            if (waiting && part.equals("Pausado")) continue;
            java.util.regex.Matcher size =
                    SIZE_PART.matcher(part);
            if (size.matches()
                    && (size.group(2) != null
                            || size.group(3) != null)) {
                String unit = size.group(2) != null
                        ? size.group(2) : size.group(4);
                bytes = size.group(1) + " " + unit;
                if (size.group(3) != null) {
                    bytes += " / " + size.group(3) + " "
                            + size.group(4);
                    bytesComplete = true;
                }
            } else if (SPEED_PART.matcher(part).matches()) {
                speed = part;
            } else if (part.startsWith("faltam ")) {
                eta = part;
            } else {
                if (state.length() > 0) state.append(" · ");
                state.append(part);
            }
        }
        String finalSize = finalSizeText(detail);
        if (bytes != null && !bytesComplete
                && finalSize != null) {
            // Estado so com carregados: o final vem do
            // detalhe do registo, nao se inventa.
            bytes = bytes + " / " + finalSize;
            bytesComplete = true;
        }
        if (bytes == null && finalSize != null) {
            // Estado sem carregados: percentagem x final.
            double percent = percentIn(status);
            long finalBytes = sizeTextBytes(finalSize);
            if (percent > 0 && finalBytes > 0) {
                long downloaded = Math.min(finalBytes,
                        Math.round(finalBytes * percent / 100.0));
                bytes = FormatUtils.formatSize(downloaded)
                        + " / " + finalSize;
            }
        }
        if (bytes == null && speed == null) {
            // Sem bytes nem velocidade e sem como calcular:
            // detalhe do registo como estava (tamanho final
            // ou «a obter tamanho...», nunca omitido); o
            // restante, se vier sozinho, junta-se a esse
            // detalhe em vez de o substituir.
            return new String[]{state.toString(),
                    eta == null ? detail
                            : detail + " · " + eta};
        }
        if (bytesComplete && bytes != null) {
            // perc = parcial/total x 100 dos valores
            // MOSTRADOS, mesmo em registo antigo gravado
            // com percentagem de outra fonte (431,40 /
            // 500,11 MB com «54%» passa a 86%).
            String[] xy = bytes.split(" / ");
            long partial = sizeTextBytes(xy[0]);
            long total = sizeTextBytes(xy[1]);
            if (total > 0 && partial >= 0) {
                int pct = (int) (Math.min(partial, total)
                        * 100 / total);
                String stateText = state.toString();
                if (PERCENT_PART.matcher(stateText).find()) {
                    stateText = PERCENT_PART.matcher(stateText)
                            .replaceFirst(pct + "%");
                } else {
                    stateText = stateText + "... " + pct + "%";
                }
                state.setLength(0);
                state.append(stateText);
            }
        }
        // d_size/f_size · velocidade · duracao restante.
        StringBuilder detailLine = new StringBuilder();
        if (bytes != null) detailLine.append(bytes);
        if (speed != null) {
            if (detailLine.length() > 0) {
                detailLine.append(" · ");
            }
            detailLine.append(speed);
        }
        if (eta != null) {
            if (detailLine.length() > 0) {
                detailLine.append(" · ");
            }
            detailLine.append(eta);
        }
        return new String[]{state.toString(),
                detailLine.toString()};
    }

    /** Tamanho final ja mostrado no detalhe do registo
     *  («Video · 124,87 MB · 3:59» -> «124,87 MB»); null se
     *  ainda e «a obter tamanho...» ou nao ha tamanho. */
    private static String finalSizeText(String detail) {
        if (detail == null) return null;
        for (String part : detail.split(" · ")) {
            java.util.regex.Matcher size =
                    SIZE_PART.matcher(part.trim());
            if (size.matches() && size.group(2) != null
                    && size.group(3) == null) {
                return size.group(1) + " " + size.group(2);
            }
        }
        return null;
    }

    /** Bytes de um tamanho formatado, base decimal como
     *  FormatUtils.formatSize (KB=1000, MB=1000^2...). */
    private static long sizeTextBytes(String sizeText) {
        java.util.regex.Matcher size =
                SIZE_PART.matcher(sizeText);
        if (!size.matches() || size.group(2) == null) return 0;
        try {
            double value = Double.parseDouble(
                    size.group(1).replace(',', '.'));
            String unit = size.group(2);
            double factor = "GB".equals(unit) ? 1_000_000_000.0
                    : "MB".equals(unit) ? 1_000_000.0
                    : "KB".equals(unit) ? 1_000.0 : 1.0;
            return Math.round(value * factor);
        } catch (Exception e) {
            return 0;
        }
    }

    private static double percentIn(String status) {
        java.util.regex.Matcher percent =
                PERCENT_PART.matcher(status);
        if (!percent.find()) return 0;
        try {
            return Double.parseDouble(
                    percent.group(1).replace(',', '.'));
        } catch (Exception e) {
            return 0;
        }
    }
}
