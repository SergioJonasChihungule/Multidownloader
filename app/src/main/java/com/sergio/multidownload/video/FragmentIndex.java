package com.sergio.multidownload.video;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Indice de um MP4 em fragmentos (moof) que nao o traz: onde comeca
 *  cada fragmento e a que tempo corresponde. So le os cabecalhos. */
final class FragmentIndex {
    private static final int MAX_HEADER = 32 * 1024 * 1024;
    private static final int NOT_SYNC = 0x10000;

    /** Posicao no ficheiro e tempo (us) dos fragmentos por onde se
     *  pode comecar. */
    final long[] offsets;
    final long[] timesUs;
    final long durationUs;

    private static final class Track {
        long timescale;
        long sampleDuration;
        int sampleFlags;
    }

    private static final class Scan {
        final Map<Integer, Track> tracks = new HashMap<>();
        /** Faixa que marca o tempo: a imagem, ou a primeira. */
        int main = -1;
        boolean hasVideo;
        final List<long[]> points = new ArrayList<>();
        /** Fim do ultimo fragmento, na escala da faixa. */
        long end;
        /** Sem tempo proprio nos fragmentos nao se pode saltar. */
        boolean timeless;
    }

    private FragmentIndex(long[] offsets, long[] timesUs,
                          long durationUs) {
        this.offsets = offsets;
        this.timesUs = timesUs;
        this.durationUs = durationUs;
    }

    /** null: nao e em fragmentos, ou nao da para saltar nele. */
    static FragmentIndex read(FileChannel file) throws IOException {
        Scan scan = new Scan();
        long size = file.size();
        long at = 0;
        while (at + 8 <= size) {
            ByteBuffer head = bytes(file, at,
                    (int) Math.min(16, size - at));
            long length = head.getInt() & 0xffffffffL;
            String type = type(head);
            int header = 8;
            if (length == 1 && head.remaining() >= 8) {
                length = head.getLong();
                header = 16;
            }
            // 0: ate ao fim. Um ficheiro cortado acaba aqui.
            if (length < header || length > size - at) break;
            boolean moof = type.equals("moof");
            if (moof || type.equals("moov")) {
                if (length > MAX_HEADER) return null;
                ByteBuffer box = bytes(file, at + header,
                        (int) length - header);
                try {
                    if (moof) {
                        readFragment(box, at, scan);
                    } else {
                        readTracks(box, scan);
                    }
                } catch (RuntimeException damaged) {
                    // Caixa mais curta do que diz ser.
                    return null;
                }
                if (scan.timeless) return null;
            }
            at += length;
        }
        return build(scan);
    }

    private static FragmentIndex build(Scan scan) {
        Track track = scan.tracks.get(scan.main);
        if (track == null || scan.points.isEmpty()) return null;
        int count = scan.points.size();
        long[] offsets = new long[count];
        long[] times = new long[count];
        for (int i = 0; i < count; i++) {
            offsets[i] = scan.points.get(i)[0];
            times[i] = toUs(scan.points.get(i)[1], track);
            if (i > 0 && times[i] <= times[i - 1]) return null;
        }
        long duration = toUs(scan.end, track);
        return duration <= times[count - 1] ? null
                : new FragmentIndex(offsets, times, duration);
    }

    private static long toUs(long time, Track track) {
        return Math.round(time * 1_000_000.0 / track.timescale);
    }

    // ------------------------------------------------------ caixas

    private interface Visitor {
        void box(String type, ByteBuffer content);
    }

    private static void each(ByteBuffer parent, Visitor visitor) {
        while (parent.remaining() >= 8) {
            int start = parent.position();
            int length = parent.getInt();
            String type = type(parent);
            if (length < 8 || length > parent.limit() - start) return;
            ByteBuffer content = parent.slice();
            content.limit(length - 8);
            visitor.box(type, content);
            parent.position(start + length);
        }
    }

    private static void readTracks(ByteBuffer moov, Scan scan) {
        each(moov, (type, box) -> {
            if (type.equals("trak")) {
                readTrack(box, scan);
            } else if (type.equals("mvex")) {
                each(box, (inner, trex) -> {
                    if (!inner.equals("trex")) return;
                    Track track = track(scan, trex.getInt(4));
                    track.sampleDuration = unsigned(trex.getInt(12));
                    track.sampleFlags = trex.getInt(20);
                });
            }
        });
    }

    private static void readTrack(ByteBuffer trak, Scan scan) {
        int[] id = {-1};
        long[] timescale = {0};
        boolean[] video = {false};
        each(trak, (type, box) -> {
            if (type.equals("tkhd")) {
                id[0] = box.getInt(box.get(0) == 1 ? 20 : 12);
            } else if (type.equals("mdia")) {
                each(box, (inner, leaf) -> {
                    if (inner.equals("mdhd")) {
                        timescale[0] = unsigned(leaf.getInt(
                                leaf.get(0) == 1 ? 20 : 12));
                    } else if (inner.equals("hdlr")) {
                        leaf.position(8);
                        video[0] = type(leaf).equals("vide");
                    }
                });
            }
        });
        if (id[0] < 0 || timescale[0] <= 0) return;
        track(scan, id[0]).timescale = timescale[0];
        if (scan.main < 0 || video[0] && !scan.hasVideo) {
            scan.main = id[0];
            scan.hasVideo = video[0];
        }
    }

    private static Track track(Scan scan, int id) {
        return scan.tracks.computeIfAbsent(id, key -> new Track());
    }

    private static void readFragment(ByteBuffer moof, long offset,
                                     Scan scan) {
        each(moof, (type, box) -> {
            if (type.equals("traf")) readRun(box, offset, scan);
        });
    }

    private static void readRun(ByteBuffer traf, long offset, Scan scan) {
        // Duracao e marcas por omissao deste fragmento.
        long[] duration = {0};
        int[] flags = {0};
        long[] time = {-1};
        long[] length = {0};
        // Tempo da primeira imagem completa: so dai se comeca a ver.
        long[] sync = {-1};
        boolean[] ours = {false};
        each(traf, (type, box) -> {
            if (type.equals("tfhd")) {
                int has = box.getInt();
                int id = box.getInt();
                ours[0] = id == scan.main;
                Track track = track(scan, id);
                if ((has & 0x1) != 0) box.getLong();
                if ((has & 0x2) != 0) box.getInt();
                duration[0] = (has & 0x8) != 0
                        ? unsigned(box.getInt()) : track.sampleDuration;
                if ((has & 0x10) != 0) box.getInt();
                flags[0] = (has & 0x20) != 0
                        ? box.getInt() : track.sampleFlags;
            } else if (type.equals("tfdt")) {
                time[0] = box.get(0) == 1 ? box.getLong(4)
                        : unsigned(box.getInt(4));
            } else if (type.equals("trun")) {
                int has = box.getInt();
                int count = box.getInt();
                if ((has & 0x1) != 0) box.getInt();
                int start = (has & 0x4) != 0 ? box.getInt() : flags[0];
                for (int i = 0; i < count; i++) {
                    long before = length[0];
                    length[0] += (has & 0x100) != 0
                            ? unsigned(box.getInt()) : duration[0];
                    if ((has & 0x200) != 0) box.getInt();
                    int own = (has & 0x400) != 0 ? box.getInt()
                            : i == 0 ? start : flags[0];
                    if (sync[0] < 0 && (own & NOT_SYNC) == 0) {
                        sync[0] = before;
                    }
                    if ((has & 0x800) != 0) box.getInt();
                }
            }
        });
        if (!ours[0] || length[0] == 0) return;
        if (time[0] < 0) {
            scan.timeless = true;
            return;
        }
        if (sync[0] >= 0) {
            scan.points.add(new long[]{offset, time[0] + sync[0]});
        }
        scan.end = Math.max(scan.end, time[0] + length[0]);
    }

    private static long unsigned(int value) {
        return value & 0xffffffffL;
    }

    private static String type(ByteBuffer from) {
        byte[] name = new byte[4];
        from.get(name);
        return new String(name, StandardCharsets.ISO_8859_1);
    }

    private static ByteBuffer bytes(FileChannel file, long at, int count)
            throws IOException {
        ByteBuffer read = ByteBuffer.allocate(count);
        while (read.hasRemaining()
                && file.read(read, at + read.position()) >= 0) { }
        read.flip();
        return read;
    }
}
