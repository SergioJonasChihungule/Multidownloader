package com.sergio.multidownload.music;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Letra de uma musica, sincronizada (.lrc) ou so texto. */
public final class Lyrics {
    private static final Pattern STAMP = Pattern.compile(
            "\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
    private static final Pattern TAG = Pattern.compile(
            "^\\[([a-zA-Z#]+):(.*)\\]$");

    public static final class Line {
        /** -1 numa letra sem tempos. */
        public final long atMs;
        public final String text;

        Line(long atMs, String text) {
            this.atMs = atMs;
            this.text = text;
        }
    }

    public final List<Line> lines;
    public final boolean synced;

    private Lyrics(List<Line> lines, boolean synced) {
        this.lines = Collections.unmodifiableList(lines);
        this.synced = synced;
    }

    /** null se nao houver nenhuma linha de letra. */
    public static Lyrics parse(String content) {
        if (content == null) return null;
        List<Line> timed = new ArrayList<>();
        List<Line> plain = new ArrayList<>();
        long offset = 0;
        for (String raw : content.replace("\uFEFF", "")
                .split("\\r?\\n")) {
            String line = raw.trim();
            Matcher stamp = STAMP.matcher(line);
            List<Long> times = new ArrayList<>();
            int end = 0;
            while (stamp.find() && stamp.start() == end) {
                times.add(millis(stamp));
                end = stamp.end();
                // Espacos entre tempos repetidos: "[..] [..]".
                while (end < line.length()
                        && line.charAt(end) == ' ') end++;
                stamp.region(end, line.length());
            }
            if (!times.isEmpty()) {
                // Tempos por palavra (<00:12.34>) nao se mostram.
                String text = line.substring(end)
                        .replaceAll("<\\d+:\\d+[.:]?\\d*>", "").trim();
                for (long at : times) timed.add(new Line(at, text));
                continue;
            }
            Matcher tag = TAG.matcher(line);
            if (tag.matches()) {
                if (tag.group(1).equalsIgnoreCase("offset")) {
                    try {
                        offset = Long.parseLong(tag.group(2).trim()
                                .replace("+", ""));
                    } catch (NumberFormatException ignored) {
                        offset = 0;
                    }
                }
                continue;
            }
            plain.add(new Line(-1, line));
        }
        if (!timed.isEmpty()) {
            List<Line> shifted = new ArrayList<>();
            for (Line line : timed) {
                shifted.add(new Line(Math.max(0, line.atMs - offset),
                        line.text));
            }
            shifted.sort((a, b) -> Long.compare(a.atMs, b.atMs));
            return hasText(shifted) ? new Lyrics(shifted, true) : null;
        }
        return hasText(plain) ? new Lyrics(plain, false) : null;
    }

    /** Linha a cantar nesse instante; -1 antes da primeira. */
    public int indexAt(long positionMs) {
        if (!synced) return -1;
        int low = 0;
        int high = lines.size() - 1;
        int found = -1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (lines.get(mid).atMs <= positionMs) {
                found = mid;
                low = mid + 1;
            } else {
                high = mid - 1;
            }
        }
        return found;
    }

    private static long millis(Matcher stamp) {
        long ms = Long.parseLong(stamp.group(1)) * 60_000
                + Long.parseLong(stamp.group(2)) * 1000;
        String fraction = stamp.group(3);
        if (fraction != null) {
            ms += Long.parseLong((fraction + "00").substring(0, 3));
        }
        return ms;
    }

    private static boolean hasText(List<Line> lines) {
        for (Line line : lines) {
            if (!line.text.isEmpty()) return true;
        }
        return false;
    }
}
