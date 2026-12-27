package com.sergio.multidownload.utils;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;

/** Bytes partilhados das tags de audio (ID3/MP4): charsets,
 *  inteiros big-endian/synchsafe, tipo de imagem e copias de
 *  streams. Extraido de AudioTagger sem mudar comportamento. */
public final class TagBytes {

    private TagBytes() { }

    public static final Charset UTF8 = Charset.forName("UTF-8");
    public static final Charset UTF16 = Charset.forName("UTF-16");
    public static final Charset LATIN = Charset.forName("ISO-8859-1");
    // (c) em Latin-1: os tipos de atom iTunes sao bytes, nao
    // texto UTF-8. Construir por bytes evita surpresas de
    // codificacao do fonte.
    public static final String NAM = "\u00a9nam";
    public static final String ART = "\u00a9ART";

    /** 13 = JPEG, 14 = PNG (tipos do atom data), 0 = outra. */
    public static int imageType(byte[] data) {
        if (data.length > 3
                && (data[0] & 0xFF) == 0xFF
                && (data[1] & 0xFF) == 0xD8
                && (data[2] & 0xFF) == 0xFF) return 13;
        if (data.length > 8
                && (data[0] & 0xFF) == 0x89
                && data[1] == 'P' && data[2] == 'N'
                && data[3] == 'G') return 14;
        return 0;
    }

    public static byte[] readAll(File file, int cap)
            throws Exception {
        if (file.length() > cap) return null;
        try (InputStream in = new FileInputStream(file);
             ByteArrayOutputStream out =
                     new ByteArrayOutputStream()) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                if (out.size() > cap) return null;
            }
            return out.toByteArray();
        }
    }

    public static void copyStream(InputStream in, OutputStream out,
                                   long count) throws Exception {
        byte[] buffer = new byte[65536];
        long left = count;
        while (left > 0) {
            int read = in.read(buffer, 0,
                    (int) Math.min(buffer.length, left));
            if (read < 0) throw new Exception("EOF inesperado");
            out.write(buffer, 0, read);
            left -= read;
        }
    }

    public static int synchsafe(byte[] data, int off) {
        return ((data[off] & 0x7F) << 21)
                | ((data[off + 1] & 0x7F) << 14)
                | ((data[off + 2] & 0x7F) << 7)
                | (data[off + 3] & 0x7F);
    }

    public static byte[] synchsafeBytes(int value) {
        return new byte[]{
                (byte) ((value >> 21) & 0x7F),
                (byte) ((value >> 14) & 0x7F),
                (byte) ((value >> 7) & 0x7F),
                (byte) (value & 0x7F)};
    }

    public static long u32(byte[] data, int off) {
        return ((long) (data[off] & 0xFF) << 24)
                | ((data[off + 1] & 0xFF) << 16)
                | ((data[off + 2] & 0xFF) << 8)
                | (data[off + 3] & 0xFF);
    }

    public static byte[] u32Bytes(long value) {
        return new byte[]{
                (byte) (value >> 24), (byte) (value >> 16),
                (byte) (value >> 8), (byte) value};
    }

    public static void skipFully(InputStream in, long count)
            throws Exception {
        long left = count;
        byte[] buffer = new byte[65536];
        while (left > 0) {
            long skipped = in.skip(left);
            if (skipped <= 0) {
                int read = in.read(buffer, 0,
                        (int) Math.min(buffer.length, left));
                if (read < 0) throw new Exception("EOF inesperado");
                skipped = read;
            }
            left -= skipped;
        }
    }
}
