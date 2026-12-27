package com.sergio.multidownload.download.clip;

/** Indice de segmentos (sidx) de um MP4 fragmentado DASH.
 *
 *  As faixas MP4/M4A do YouTube (googlevideo) sao MP4
 *  fragmentado com sidx logo apos o moov: cada referencia
 *  diz o tamanho em bytes e a duracao de um segmento DASH.
 *  Com isso sabe-se exactamente que intervalo de bytes
 *  contem um trecho [inicio, fim] sem descarregar o ficheiro
 *  inteiro nem depender de uma so ligacao do ffmpeg (que o
 *  googlevideo estrangula a 0,06-0,19 MB/s nos trechos).
 *  Sem sidx valido devolve null e o chamador usa o caminho
 *  yt-dlp --download-sections intacto. */
public final class SidxParser {
    private SidxParser() {}

    static final class Sidx {
        /** Fim da caixa sidx: cabeca = [0, sidxEnd). */
        long sidxEnd;
        long[] byteStarts;
        long[] byteEnds;
        double[] startSec;
        double[] endSec;
    }

    /** head: primeiros bytes do ficheiro; fileSize: tamanho
     *  exacto total; durationSec: duracao conhecida (0 se
     *  nao houver, so para validar o indice). */
    public static Sidx parse(byte[] head, long fileSize,
            double durationSec) {
        if (head == null || head.length < 16 || fileSize <= 0) {
            return null;
        }
        long off = 0;
        boolean sawMoov = false;
        while (off + 8 <= head.length) {
            long size = u32(head, (int) off);
            String type = type(head, (int) off + 4);
            long header = 8;
            if (size == 1) {
                if (off + 16 > head.length) return null;
                size = u64(head, (int) off + 8);
                header = 16;
            } else if (size == 0) {
                // Caixa ate ao fim do ficheiro: sem sidx antes
                // dela nao ha indice utilizavel.
                return null;
            }
            if (size < header || off + size > fileSize) {
                return null;
            }
            if ("moov".equals(type)) sawMoov = true;
            if ("sidx".equals(type)) {
                if (!sawMoov || off + size > head.length) {
                    return null;
                }
                return parseSidx(head, (int) off, (int) size,
                        fileSize, durationSec);
            }
            if ("moof".equals(type) || "mdat".equals(type)) {
                // Media antes do sidx: nao e o layout DASH
                // indexado (progressivo ou fragmentado sem
                // indice).
                return null;
            }
            off += size;
        }
        return null;
    }

    private static Sidx parseSidx(byte[] head, int off, int size,
            long fileSize, double durationSec) {
        int p = off + 8;
        int end = off + size;
        if (p + 4 > end) return null;
        int version = head[p] & 0xff;
        p += 4; // version/flags
        if (p + 8 > end) return null;
        p += 4; // reference_ID
        long timescale = u32(head, p);
        p += 4;
        if (timescale <= 0) return null;
        long earliest;
        long firstOffset;
        if (version == 0) {
            if (p + 8 > end) return null;
            earliest = u32(head, p);
            firstOffset = u32(head, p + 4);
            p += 8;
        } else if (version == 1) {
            if (p + 16 > end) return null;
            earliest = u64(head, p);
            firstOffset = u64(head, p + 8);
            p += 16;
        } else {
            return null;
        }
        if (earliest < 0 || firstOffset < 0
                || firstOffset > fileSize) {
            return null;
        }
        if (p + 4 > end) return null;
        p += 2; // reserved
        int count = u16(head, p);
        p += 2;
        if (count <= 0 || p + count * 12 > end) return null;
        Sidx sidx = new Sidx();
        sidx.sidxEnd = end;
        sidx.byteStarts = new long[count];
        sidx.byteEnds = new long[count];
        sidx.startSec = new double[count];
        sidx.endSec = new double[count];
        long bytePos = end + firstOffset;
        double timePos = earliest / (double) timescale;
        for (int i = 0; i < count; i++) {
            long refSize = u32(head, p);
            long segDur = u32(head, p + 4);
            p += 12;
            // Bit alto: referencia a outro sidx (hierarquico),
            // nao a media. Nao tratar.
            if ((refSize & 0x80000000L) != 0) return null;
            refSize &= 0x7fffffffL;
            if (refSize <= 0 || segDur <= 0) return null;
            sidx.byteStarts[i] = bytePos;
            bytePos += refSize;
            if (bytePos > fileSize) return null;
            sidx.byteEnds[i] = bytePos;
            sidx.startSec[i] = timePos;
            timePos += segDur / (double) timescale;
            sidx.endSec[i] = timePos;
        }
        // Indice tem de cobrir (quase) o ficheiro e a duracao:
        // senao os tempos/bytes nao sao de confiar para cortar.
        if (bytePos < fileSize - 1024 * 1024
                && bytePos < fileSize * 0.98) {
            return null;
        }
        if (durationSec > 0) {
            double diff = Math.abs(timePos - durationSec);
            if (diff > Math.max(30, durationSec * 0.1)) {
                return null;
            }
        }
        return sidx;
    }

    private static String type(byte[] b, int off) {
        return new String(b, off, 4,
                java.nio.charset.StandardCharsets.ISO_8859_1);
    }

    private static int u16(byte[] b, int off) {
        return ((b[off] & 0xff) << 8) | (b[off + 1] & 0xff);
    }

    private static long u32(byte[] b, int off) {
        return ((long) (b[off] & 0xff) << 24)
                | ((long) (b[off + 1] & 0xff) << 16)
                | ((long) (b[off + 2] & 0xff) << 8)
                | (b[off + 3] & 0xffL);
    }

    private static long u64(byte[] b, int off) {
        return (u32(b, off) << 32) | u32(b, off + 4);
    }
}
