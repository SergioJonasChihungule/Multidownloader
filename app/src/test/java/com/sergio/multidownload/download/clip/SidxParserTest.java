package com.sergio.multidownload.download.clip;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class SidxParserTest {
    private static byte[] name(String type) {
        return type.getBytes(StandardCharsets.ISO_8859_1);
    }

    /** moov vazio + sidx v0 com 2 segmentos (1000 e 2000 bytes). */
    private static byte[] head(int secondRef) {
        int sidx = 8 + 4 + 8 + 8 + 4 + 2 * 12;
        ByteBuffer b = ByteBuffer.allocate(8 + sidx);
        b.putInt(8).put(name("moov"));
        b.putInt(sidx).put(name("sidx"));
        b.putInt(0).putInt(1).putInt(1000); // versao, id, timescale
        b.putInt(0).putInt(0); // inicio, offset
        b.putShort((short) 0).putShort((short) 2);
        b.putInt(1000).putInt(5000).putInt(0);
        b.putInt(secondRef).putInt(3000).putInt(0);
        return b.array();
    }

    @Test public void calculaBytesETemposDeCadaSegmento() {
        byte[] head = head(2000);
        int end = head.length;
        SidxParser.Sidx sidx = SidxParser.parse(head, end + 3000, 8);
        assertEquals(end, sidx.sidxEnd);
        assertArrayEquals(new long[] {end, end + 1000}, sidx.byteStarts);
        assertArrayEquals(new long[] {end + 1000, end + 3000},
                sidx.byteEnds);
        assertArrayEquals(new double[] {0, 5}, sidx.startSec, 1e-9);
        assertArrayEquals(new double[] {5, 8}, sidx.endSec, 1e-9);
    }

    @Test public void recusaIndiceQueNaoServeParaCortar() {
        byte[] head = head(2000);
        long size = head.length + 3000;
        assertNull(SidxParser.parse(null, size, 8));
        assertNull("passa do fim do ficheiro",
                SidxParser.parse(head, size - 1, 8));
        assertNull("duracao nao bate certo",
                SidxParser.parse(head, size, 600));
        assertNull("indice hierarquico",
                SidxParser.parse(head(0x80000000 | 2000), size, 8));
    }
}
