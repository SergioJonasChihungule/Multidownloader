package com.sergio.multidownload.recognize;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Base64;
import java.util.zip.CRC32;

public class FingerprintTest {
    private static final String PREFIX = "data:audio/vnd.shazam.sig;base64,";

    private static ByteBuffer decode(String uri) {
        assertTrue(uri.startsWith(PREFIX));
        return ByteBuffer.wrap(Base64.getDecoder().decode(
                uri.substring(PREFIX.length())))
                .order(ByteOrder.LITTLE_ENDIAN);
    }

    /** Toques curtos de uma nota, um por segundo. */
    private static short[] notes(double hz, int seconds) {
        short[] out = new short[seconds * Fingerprint.RATE];
        for (int i = 0; i < out.length; i++) {
            double t = (i % Fingerprint.RATE) / (double) Fingerprint.RATE;
            out[i] = (short) (12000 * Math.exp(-6 * t)
                    * Math.sin(2 * Math.PI * hz * i / Fingerprint.RATE));
        }
        return out;
    }

    @Test
    public void headerDescribesTheSound() {
        short[] sound = notes(1000, 4);
        ByteBuffer data = decode(Fingerprint.of(sound));
        int size = data.capacity();
        assertEquals(0xcafe2580, data.getInt(0));
        CRC32 crc = new CRC32();
        crc.update(data.array(), 8, size - 8);
        assertEquals((int) crc.getValue(), data.getInt(4));
        assertEquals(size - 48, data.getInt(8));
        assertEquals(3 << 27, data.getInt(28));
        assertEquals(sound.length + 3840, data.getInt(40));
        assertEquals(size - 48, data.getInt(52));
    }

    @Test
    public void findsTheNoteThatIsPlaying() {
        ByteBuffer data = decode(Fingerprint.of(notes(1000, 4)));
        // 1000 Hz fica na segunda banda (520 a 1450 Hz).
        boolean found = false;
        int at = 56;
        while (at < data.capacity()) {
            int band = data.getInt(at) - 0x60030040;
            int length = data.getInt(at + 4);
            assertTrue(band >= 0 && band < 4);
            assertEquals("um pico ocupa 5 bytes", 0, length % 5);
            for (int peak = at + 8; peak < at + 8 + length; peak += 5) {
                double hz = (data.getShort(peak + 3) & 0xffff)
                        * 8000.0 / 1024 / 64;
                if (band == 1 && Math.abs(hz - 1000) < 4) found = true;
            }
            at += 8 + (length + 3) / 4 * 4;
        }
        assertEquals(data.capacity(), at);
        assertTrue(found);
    }

    @Test
    public void silenceHasNoPeaks() {
        assertEquals(56, decode(Fingerprint.of(
                new short[3 * Fingerprint.RATE])).capacity());
    }
}
