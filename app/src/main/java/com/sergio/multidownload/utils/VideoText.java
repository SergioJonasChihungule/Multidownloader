package com.sergio.multidownload.utils;

import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.Locale;

/** Textos dos resultados da pesquisa de videos: visualizacoes,
 *  antiguidade e estado do botao Descarregar. */
public final class VideoText {
    private VideoText() { }

    /** «850 visualizações», «12 mil visualizações»,
     *  «1,2 M de visualizações»; negativo = desconhecido. */
    public static String views(long count) {
        if (count < 0) return "";
        if (Lang.isEnglish()) {
            return shortCount(count) + (count == 1 ? " view" : " views");
        }
        if (count == 1) return "1 visualização";
        return shortCount(count) + (count >= 1_000_000 ? " de" : "")
                + " visualizações";
    }

    public static String watching(long count) {
        return count < 0 ? "" : shortCount(count)
                + Lang.pick(" a ver", " watching");
    }

    static String shortCount(long count) {
        if (count < 1_000) return String.valueOf(count);
        if (count < 1_000_000) return scaled(count, 1_000)
                    + Lang.pick(" mil", "K");
        if (count < 1_000_000_000) {
            return scaled(count, 1_000_000)
                    + Lang.pick(" M", "M");
        }
        return scaled(count, 1_000_000_000)
                + Lang.pick(" mil M", "B");
    }

    // Uma casa decimal so abaixo de 10, sempre por defeito:
    // 999 999 e «999 mil», nunca «1000 mil».
    private static String scaled(long count, long unit) {
        long tenths = count / (unit / 10);
        if (tenths >= 100 || tenths % 10 == 0) {
            return String.valueOf(tenths / 10);
        }
        return Lang.decimal(String.format(Locale.ROOT, "%d.%d",
                tenths / 10, tenths % 10));
    }

    /** «há 3 anos». A data da pesquisa e aproximada («3 years
     *  ago» arredondado pelo yt-dlp a unidade ou ao dia): por
     *  isso arredonda-se e da-se um dia de folga nos meses. */
    public static String age(long timestamp, long now) {
        if (timestamp <= 0) return "";
        long seconds = Math.max(0, now - timestamp);
        long minutes = Math.round(seconds / 60.0);
        if (minutes < 1) return Lang.pick("agora mesmo", "just now");
        if (minutes < 60) return ago(minutes, "minuto", "minutos", "minute");
        long hours = Math.round(seconds / 3600.0);
        if (hours < 24) return ago(hours, "hora", "horas", "hour");
        long days = Math.round(seconds / 86400.0);
        if (days < 7) return ago(days, "dia", "dias", "day");
        Period period = Period.between(date(timestamp),
                date(now).plusDays(1));
        if (period.getYears() > 0) {
            return ago(period.getYears(), "ano", "anos", "year");
        }
        if (period.getMonths() > 0) {
            return ago(period.getMonths(), "mês", "meses", "month");
        }
        return ago(days / 7, "semana", "semanas", "week");
    }

    private static LocalDate date(long timestamp) {
        return Instant.ofEpochSecond(timestamp)
                .atZone(ZoneOffset.UTC).toLocalDate();
    }

    private static String ago(long count, String one, String many,
                              String english) {
        if (Lang.isEnglish()) {
            return count + " " + english + (count == 1 ? "" : "s")
                    + " ago";
        }
        return "há " + count + " " + (count == 1 ? one : many);
    }

    /** Junta com « · » so as partes que existem. */
    public static String join(String... parts) {
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (part == null || part.isEmpty()) continue;
            if (out.length() > 0) out.append(" · ");
            out.append(part);
        }
        return out.toString();
    }

    public static boolean isFinished(String status) {
        return status.startsWith("Guardado")
                || status.startsWith("Falhou")
                || status.startsWith("Cancelado");
    }

    /** Texto do botao para o estado registado do download, ou
     *  null quando deve voltar a dizer «Descarregar». */
    public static String buttonLabel(String status, int progress) {
        if (status == null || status.startsWith("Falhou")
                || status.startsWith("Cancelado")) return null;
        if (status.startsWith("Guardado")) return Lang.show("Guardado");
        String percent = progress > 0 ? " " + progress + "%" : "";
        if (ProgressUtils.isWaitingNetwork(status)) {
            return Lang.pick("Aguardando ligação",
                    "Waiting") + percent;
        }
        if (status.startsWith("Pausado")) {
            return Lang.show("Pausado") + percent;
        }
        if (status.startsWith("A descarregar")) {
            return Lang.show("A descarregar") + percent;
        }
        if (status.startsWith("A guardar")
                || status.startsWith("A converter")) {
            return Lang.show("A guardar");
        }
        return Lang.show("A preparar");
    }
}
