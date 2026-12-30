package com.sergio.multidownload.crash;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.ApplicationExitInfo;

import com.sergio.multidownload.utils.ReportText;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public class CrashTextTest {
    @Test public void nameCarriesTheTime() {
        String name = CrashText.fileName(1_798_590_268_000L);
        assertTrue(name, CrashText.isFileName(name));
        assertTrue(CrashText.isFileName(name.replace(".txt", " (1).txt")));
        assertFalse(CrashText.isFileName("notas.txt"));
        assertEquals("30/12/2026 02:24:28",
                CrashText.label("erro_2026-12-30_02-24-28.txt"));
    }

    @Test public void stackIsCompleteAndWithoutSession() {
        Throwable error = new IllegalStateException("fim",
                new RuntimeException("https://cdn.example/v?sig=segredo"));
        StackTraceElement[] deep = new StackTraceElement[200];
        Arrays.fill(deep, new StackTraceElement("a.B", "c", "B.java", 7));
        error.setStackTrace(deep);
        String text = ReportText.clean(CrashText.stack(error), null);
        assertTrue(text.startsWith("java.lang.IllegalStateException: fim"));
        assertEquals(200, text.split("a\\.B\\.c", -1).length - 1);
        assertTrue(text, text.contains("Caused by: "));
        assertFalse(text, text.contains("segredo"));
    }

    @Test public void backgroundCleanupIsNotAnError() {
        assertTrue(ExitReasons.isError(
                ApplicationExitInfo.REASON_ANR, 400));
        assertTrue(ExitReasons.isError(
                ApplicationExitInfo.REASON_LOW_MEMORY, 100));
        assertFalse(ExitReasons.isError(
                ApplicationExitInfo.REASON_LOW_MEMORY, 400));
        assertFalse(ExitReasons.isError(
                ApplicationExitInfo.REASON_USER_REQUESTED, 100));
    }

    @Test public void nativeCrashShowsOnlyTheFailedThread() {
        byte[] frame = join(number(1, 0x1234), text(4, "decode"),
                number(5, 16), text(6, "libx.so"), text(8, "abc"));
        byte[] failed = join(number(1, 300), text(2, "player"),
                bytes(4, frame));
        byte[] other = join(number(1, 5), text(2, "outra"));
        byte[] data = join(number(6, 300),
                bytes(10, join(number(1, 11), text(2, "SIGSEGV"),
                        text(4, "SEGV_MAPERR"), number(9, 0x10))),
                text(14, "falhou"),
                bytes(16, join(number(1, 5), bytes(2, other))),
                bytes(16, join(number(1, 300), bytes(2, failed))),
                text(18, "logcat"));
        assertEquals("signal: SIGSEGV SEGV_MAPERR 0x10\n"
                + "abort: falhou\nthread: player\n"
                + "  #00 pc 0000000000001234  libx.so (decode+16)"
                + " (BuildId: abc)\n", Tombstone.text(data));
        // Cortado em qualquer sitio, nunca falha.
        for (int i = 0; i < data.length; i++) {
            Tombstone.text(Arrays.copyOf(data, i));
        }
    }

    private static byte[] number(int field, long value) {
        return join(varint(field << 3), varint(value));
    }

    private static byte[] text(int field, String value) {
        return bytes(field, value.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] bytes(int field, byte[] value) {
        return join(varint(field << 3 | 2), varint(value.length), value);
    }

    private static byte[] varint(long value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (; value > 127; value >>>= 7) out.write((int) value | 128);
        out.write((int) value);
        return out.toByteArray();
    }

    private static byte[] join(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) out.write(part, 0, part.length);
        return out.toByteArray();
    }
}
