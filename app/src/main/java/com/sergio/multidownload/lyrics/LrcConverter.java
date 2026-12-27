package com.sergio.multidownload.lyrics;

import java.io.File;

/** Conversao de legendas (vtt/srt) para .lrc sincronizado.
 *  Extraido de LyricsManager sem mudar comportamento. */
public final class LrcConverter {

    private LrcConverter() { }

    public static String toLrc(File subs) throws Exception {
        String content = new String(java.nio.file.Files
                .readAllBytes(subs.toPath()),
                java.nio.charset.StandardCharsets.UTF_8);
        if (subs.getName().toLowerCase(java.util.Locale.ROOT)
                .endsWith(".lrc")) return content;
        StringBuilder out = new StringBuilder();
        // HH:MM:SS.mmm (srt/YouTube) ou MM:SS.mmm (vtt curto).
        java.util.regex.Pattern time = java.util.regex.Pattern.compile(
                "(?:(\\d+):)?(\\d+):(\\d+)[.,](\\d+)\\s*-->");
        String[] lines = content.split("\\r?\\n");
        String stamp = null;
        java.util.List<String> cue = new java.util.ArrayList<>();
        java.util.List<String> previousCue = new java.util.ArrayList<>();
        for (String line : lines) {
            java.util.regex.Matcher m = time.matcher(line);
            if (m.find()) {
                previousCue = flushCue(out, stamp, cue, previousCue);
                int hours = m.group(1) == null
                        ? 0 : Integer.parseInt(m.group(1));
                int min = hours * 60 + Integer.parseInt(m.group(2));
                stamp = String.format(java.util.Locale.US,
                        "[%02d:%s.%s]", min, m.group(3),
                        // Fracao de 1 digito (.5 = 500ms) tem de
                        // virar centesimas .50, nao .5.
                        (m.group(4) + "00").substring(0, 2));
                cue = new java.util.ArrayList<>();
            } else if (stamp != null && !line.trim().isEmpty()
                    && !line.startsWith("WEBVTT")
                    && !line.matches("\\d+")) {
                String clean = line.replaceAll("<[^>]+>", "")
                        .replace("&amp;", "&").replace("&lt;", "<")
                        .replace("&gt;", ">").replace("&quot;", "\"")
                        .replace("&#39;", "'").trim();
                if (!clean.isEmpty() && !cue.contains(clean)) {
                    cue.add(clean);
                }
            }
        }
        flushCue(out, stamp, cue, previousCue);
        return out.toString();
    }

    // As legendas automáticas do YouTube rolam: cada bloco repete a
    // linha anterior e junta a nova. Só entram linhas que não estavam
    // no bloco anterior, senão a letra saía toda duplicada.
    public static java.util.List<String> flushCue(StringBuilder out, String stamp,
            java.util.List<String> cue,
            java.util.List<String> previousCue) {
        if (stamp != null) {
            for (String line : cue) {
                if (!previousCue.contains(line)) {
                    out.append(stamp).append(line).append("\n");
                }
            }
        }
        return cue;
    }
}
