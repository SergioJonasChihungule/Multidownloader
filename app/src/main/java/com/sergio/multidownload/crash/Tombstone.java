package com.sergio.multidownload.crash;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Le o registo de um erro nativo. O Android entrega-o em protobuf
 *  (system/core, debuggerd/proto/tombstone.proto); daqui saem so o
 *  sinal, o motivo e a pilha da thread que falhou. A memoria e o
 *  logcat que tambem traz ficam de fora: podem ter dados pessoais. */
final class Tombstone {
    private final byte[] data;
    private final int end;
    private int at;
    /** Campo actual: numero, valor (se numerico) ou [from, at). */
    private int field;
    private long number;
    private int from;

    private Tombstone(byte[] data, int from, int end) {
        this.data = data;
        this.at = from;
        this.end = end;
    }

    static String text(byte[] data) {
        StringBuilder out = new StringBuilder();
        StringBuilder threads = new StringBuilder();
        long crashed = -1;
        Tombstone all = new Tombstone(data, 0, data.length);
        while (all.next()) {
            if (all.field == 6) crashed = all.number;
        }
        all.at = 0;
        while (all.next()) {
            if (all.field == 10) {
                signal(out, all.inner());
            } else if (all.field == 14 && all.at > all.from) {
                out.append("abort: ").append(all.string()).append('\n');
            } else if (all.field == 15) {
                Tombstone cause = all.inner();
                while (cause.next()) {
                    if (cause.field == 1) out.append("cause: ")
                            .append(cause.string()).append('\n');
                }
            } else if (all.field == 16) {
                Tombstone entry = all.inner();
                long id = -1;
                while (entry.next()) {
                    if (entry.field == 1) id = entry.number;
                    if (entry.field == 2 && id == crashed) {
                        thread(threads, entry.inner());
                    }
                }
            }
        }
        return out.append(threads).toString();
    }

    private static void signal(StringBuilder out, Tombstone signal) {
        out.append("signal:");
        while (signal.next()) {
            if (signal.field == 2 || signal.field == 4) {
                out.append(' ').append(signal.string());
            } else if (signal.field == 9) {
                out.append(" 0x").append(Long.toHexString(signal.number));
            }
        }
        out.append('\n');
    }

    private static void thread(StringBuilder out, Tombstone thread) {
        int count = 0;
        while (thread.next()) {
            if (thread.field == 2) {
                out.append("thread: ").append(thread.string())
                        .append('\n');
            } else if (thread.field == 4) {
                frame(out, count++, thread.inner());
            }
        }
    }

    private static void frame(StringBuilder out, int index,
                              Tombstone frame) {
        long pc = 0;
        long offset = 0;
        String function = "";
        String file = "";
        String build = "";
        while (frame.next()) {
            switch (frame.field) {
                case 1: pc = frame.number; break;
                case 4: function = frame.string(); break;
                case 5: offset = frame.number; break;
                case 6: file = frame.string(); break;
                case 8: build = frame.string(); break;
                default: break;
            }
        }
        out.append(String.format(Locale.ROOT, "  #%02d pc %016x  %s",
                index, pc, file));
        if (!function.isEmpty()) {
            out.append(" (").append(function).append('+')
                    .append(offset).append(')');
        }
        if (!build.isEmpty()) {
            out.append(" (BuildId: ").append(build).append(')');
        }
        out.append('\n');
    }

    /** Avanca um campo; false no fim ou se os dados nao se lerem. */
    private boolean next() {
        if (at >= end) return false;
        long tag = varint();
        field = (int) (tag >>> 3);
        number = 0;
        from = at;
        switch ((int) (tag & 7)) {
            case 0: number = varint(); break;
            case 1: at += 8; break;
            case 2:
                long length = varint();
                if (length < 0 || length > end - at) return stop();
                from = at;
                at += (int) length;
                break;
            case 5: at += 4; break;
            default: return stop();
        }
        return at <= end || stop();
    }

    private boolean stop() {
        at = end;
        return false;
    }

    private long varint() {
        long value = 0;
        for (int shift = 0; shift < 64 && at < end; shift += 7) {
            byte b = data[at++];
            value |= (long) (b & 0x7f) << shift;
            if (b >= 0) break;
        }
        return value;
    }

    private Tombstone inner() { return new Tombstone(data, from, at); }

    private String string() {
        return new String(data, from, at - from, StandardCharsets.UTF_8);
    }
}
