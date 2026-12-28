package com.sergio.multidownload.download.subtitle;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Le legendas .vtt/.srt e escreve .srt limpo: sem etiquetas, sem
 *  as linhas repetidas das automaticas do YouTube e sem duas falas
 *  ao mesmo tempo. */
final class SubtitleText {
    private static final Pattern TIMES = Pattern.compile(
            "(?:(\\d+):)?(\\d+):(\\d+)[.,](\\d+)\\s*-->\\s*"
                    + "(?:(\\d+):)?(\\d+):(\\d+)[.,](\\d+)");

    static final class Cue {
        final long start;
        long end;
        final List<String> lines = new ArrayList<>();

        Cue(long start, long end) {
            this.start = start;
            this.end = end;
        }
    }

    private SubtitleText() { }

    static List<Cue> parse(String content) {
        List<Cue> cues = new ArrayList<>();
        String[] lines = content.replace("\uFEFF", "")
                .split("\\r\\n|\\r|\\n", -1);
        Cue cue = null;
        for (int i = 0; i < lines.length; i++) {
            Matcher times = TIMES.matcher(lines[i]);
            if (times.find()) {
                cue = new Cue(millis(times, 1), millis(times, 5));
                cues.add(cue);
            } else if (cue != null) {
                if (lines[i].isEmpty()) {
                    // Linha vazia fecha a fala; o que vem a seguir
                    // e o numero da proxima ou uma nota. Antes do
                    // texto nao: o ffmpeg esvazia a primeira linha
                    // das automaticas do YouTube.
                    if (!cue.lines.isEmpty()) cue = null;
                    continue;
                }
                if (lines[i - 1].isEmpty() && i + 1 < lines.length
                        && TIMES.matcher(lines[i + 1]).find()) {
                    cue = null; // Fala sem texto: ja e o numero.
                    continue;
                }
                String text = clean(lines[i]);
                if (!text.isEmpty()) cue.lines.add(text);
            }
        }
        cues.sort(Comparator.comparingLong(c -> c.start));
        return tidy(isRolling(cues) ? unroll(cues) : cues);
    }

    private static long millis(Matcher m, int group) {
        long hours = m.group(group) == null ? 0
                : Long.parseLong(m.group(group));
        return ((hours * 60 + Long.parseLong(m.group(group + 1))) * 60
                + Long.parseLong(m.group(group + 2))) * 1000
                + Long.parseLong((m.group(group + 3) + "00")
                        .substring(0, 3));
    }

    private static String clean(String line) {
        return line.replaceAll("<[^>]*>", "")
                .replaceAll("\\{\\\\[^}]*\\}", "")
                .replace("&nbsp;", " ").replace("&lrm;", "")
                .replace("&rlm;", "").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&amp;", "&").trim();
    }

    /** Automaticas do YouTube: cada bloco repete a ultima linha do
     *  anterior e junta a nova. Uma repeticao isolada numa legenda
     *  normal («Nao!» «Nao!») nao conta. */
    private static boolean isRolling(List<Cue> cues) {
        int repeats = 0;
        for (int i = 1; i < cues.size(); i++) {
            if (repeatsLast(cues.get(i - 1), cues.get(i))) repeats++;
        }
        return cues.size() > 2 && repeats * 2 >= cues.size() - 1;
    }

    private static boolean repeatsLast(Cue before, Cue cue) {
        return !before.lines.isEmpty() && !cue.lines.isEmpty()
                && Math.abs(cue.start - before.end) <= 50
                && cue.lines.get(0).equals(
                        before.lines.get(before.lines.size() - 1));
    }

    private static List<Cue> unroll(List<Cue> cues) {
        List<Cue> result = new ArrayList<>();
        Cue before = null;
        for (Cue cue : cues) {
            Cue fresh = new Cue(cue.start, cue.end);
            boolean repeated = before != null
                    && repeatsLast(before, cue);
            fresh.lines.addAll(cue.lines.subList(repeated ? 1 : 0,
                    cue.lines.size()));
            if (!fresh.lines.isEmpty()) {
                result.add(fresh);
            } else if (repeated && !result.isEmpty()) {
                result.get(result.size() - 1).end = cue.end;
            }
            before = cue;
        }
        return result;
    }

    /** O MP4 so mostra uma fala de cada vez: as que comecam juntas
     *  ficam numa so e cada uma acaba quando a seguinte comeca. */
    private static List<Cue> tidy(List<Cue> cues) {
        List<Cue> result = new ArrayList<>();
        for (Cue cue : cues) {
            if (cue.lines.isEmpty() || cue.end <= cue.start) continue;
            Cue last = result.isEmpty() ? null
                    : result.get(result.size() - 1);
            if (last != null && last.start == cue.start) {
                last.lines.addAll(cue.lines);
                last.end = Math.max(last.end, cue.end);
                continue;
            }
            if (last != null && last.end > cue.start) {
                last.end = cue.start;
            }
            result.add(cue);
        }
        return result;
    }

    /** So as falas de um trecho, com os tempos a contar do inicio
     *  dele. */
    static List<Cue> cut(List<Cue> cues, long start, long end) {
        List<Cue> result = new ArrayList<>();
        for (Cue cue : cues) {
            if (cue.end <= start || cue.start >= end) continue;
            Cue part = new Cue(Math.max(cue.start, start) - start,
                    Math.min(cue.end, end) - start);
            part.lines.addAll(cue.lines);
            result.add(part);
        }
        return result;
    }

    static String toSrt(List<Cue> cues) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < cues.size(); i++) {
            Cue cue = cues.get(i);
            out.append(i + 1).append('\n').append(stamp(cue.start))
                    .append(" --> ").append(stamp(cue.end))
                    .append('\n')
                    .append(String.join("\n", cue.lines))
                    .append("\n\n");
        }
        return out.toString();
    }

    private static String stamp(long ms) {
        return String.format(Locale.US, "%02d:%02d:%02d,%03d",
                ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60,
                ms % 1000);
    }
}
