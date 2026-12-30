package com.sergio.multidownload.services;

import com.sergio.multidownload.utils.TagBytes;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Tag ID3v2.3 do MP3 (APIC/TIT2/TPE1), preservando as
 *  outras frames. Extraido de AudioTagger sem mudar
 *  comportamento. */
public final class Id3Tags {

    private Id3Tags() { }

    public static String decodeId3Text(byte[] frame) {
        try {
            int enc = frame[4] & 0xFF;
            Charset cs = enc == 1 || enc == 2 ? TagBytes.UTF16
                    : enc == 3 ? TagBytes.UTF8 : TagBytes.LATIN;
            return new String(frame, 5, frame.length - 5, cs)
                    .replace("\0", "").trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** Frames ID3v2 como [id(4)+payload], ou null sem tag. */
    public static byte[][] readId3Frames(File audio)
            throws Exception {
        try (RandomAccessFile raf =
                     new RandomAccessFile(audio, "r")) {
            if (raf.length() < 10) return null;
            byte[] head = new byte[10];
            raf.readFully(head);
            if (head[0] != 'I' || head[1] != 'D' || head[2] != '3') {
                return null;
            }
            int major = head[3] & 0xFF;
            int tagSize = TagBytes.synchsafe(head, 6);
            if (tagSize <= 0 || tagSize > 16 * 1024 * 1024) {
                return null;
            }
            byte[] tag = new byte[tagSize];
            raf.readFully(tag);
            List<byte[]> frames = new ArrayList<>();
            int pos = 0;
            while (pos + 10 <= tag.length) {
                String id = new String(tag, pos, 4, TagBytes.LATIN);
                if (!id.matches("[A-Z0-9]{4}")) break;
                int size = major >= 4
                        ? TagBytes.synchsafe(tag, pos + 4)
                        : (int) TagBytes.u32(tag, pos + 4);
                if (size < 0 || pos + 10 + size > tag.length) break;
                byte[] frame = new byte[4 + size];
                System.arraycopy(tag, pos, frame, 0, 4);
                System.arraycopy(tag, pos + 10, frame, 4, size);
                frames.add(frame);
                pos += 10 + size;
            }
            return frames.toArray(new byte[0][]);
        }
    }

    public static int id3AudioOffset(File audio) throws Exception {
        try (RandomAccessFile raf =
                     new RandomAccessFile(audio, "r")) {
            if (raf.length() < 10) return 0;
            byte[] head = new byte[10];
            raf.readFully(head);
            if (head[0] != 'I' || head[1] != 'D' || head[2] != '3') {
                return 0;
            }
            int footer = (head[5] & 0x10) != 0 ? 10 : 0;
            return 10 + TagBytes.synchsafe(head, 6) + footer;
        }
    }

    public static int apicImageType(byte[] frame) {
        // frame = id(4) + encoding(1) + mime\0 + tipo(1)
        //         + descricao\0 + imagem
        int pos = 5;
        while (pos < frame.length && frame[pos] != 0) pos++;
        pos += 2; // mime\0 + picture type
        while (pos < frame.length && frame[pos] != 0) pos++;
        pos++;
        if (pos >= frame.length) return 0;
        byte[] image = new byte[frame.length - pos];
        System.arraycopy(frame, pos, image, 0, image.length);
        return TagBytes.imageType(image);
    }

    public static boolean writeMp3(File audio, File tmp,
                                    byte[] image, String title,
                                    String artist) throws Exception {
        ByteArrayOutputStream frames = new ByteArrayOutputStream();
        byte[][] old = readId3Frames(audio);
        if (old != null) {
            for (byte[] frame : old) {
                String id = new String(frame, 0, 4, TagBytes.LATIN);
                if ("APIC".equals(id) || "TIT2".equals(id)
                        || "TPE1".equals(id) || "TPE2".equals(id)) {
                    continue;
                }
                writeFrame(frames, id, frame, 4,
                        frame.length - 4);
            }
        }
        if (!title.isEmpty()) {
            writeTextFrame(frames, "TIT2", title);
        }
        if (!artist.isEmpty()) {
            writeTextFrame(frames, "TPE1", artist);
        }
        byte[] apicBytes = coverPayload(image);
        writeFrame(frames, "APIC", apicBytes, 0, apicBytes.length);

        writeFile(audio, tmp, 3, frames.toByteArray(),
                id3AudioOffset(audio));
        return true;
    }

    private static byte[] coverPayload(byte[] image)
            throws Exception {
        ByteArrayOutputStream apic = new ByteArrayOutputStream();
        apic.write(0);
        apic.write((TagBytes.imageType(image) == 14
                ? "image/png" : "image/jpeg").getBytes(TagBytes.LATIN));
        apic.write(0);
        apic.write(3); // capa frontal
        apic.write(0);
        apic.write(image);
        return apic.toByteArray();
    }

    /** Tag nova seguida do som, que comecava em skip. */
    private static void writeFile(File audio, File tmp, int major,
                                  byte[] tagBody, long skip)
            throws Exception {
        try (InputStream in = new FileInputStream(audio);
             OutputStream out = new FileOutputStream(tmp)) {
            out.write(new byte[]{'I', 'D', '3', (byte) major,
                    0, 0});
            out.write(TagBytes.synchsafeBytes(tagBody.length));
            out.write(tagBody);
            long skipped = 0;
            while (skipped < skip) {
                long n = in.skip(skip - skipped);
                if (n <= 0) {
                    if (in.read() < 0) break;
                    n = 1;
                }
                skipped += n;
            }
            TagBytes.copyStream(in, out, audio.length() - skip);
        }
    }

    // --------------------------------------------------- editar

    /** Muda so o titulo, o artista e, se image nao for null, a capa.
     *  As outras frames seguem byte a byte, na mesma versao da tag.
     *  false, sem escrever, se houver alguma coisa na tag que nao se
     *  saiba manter. */
    static boolean edit(File audio, File tmp, byte[] image,
                        String title, String artist) throws Exception {
        byte[] head = new byte[10];
        byte[] tag = new byte[0];
        int major = 3;
        try (RandomAccessFile raf = new RandomAccessFile(audio, "r")) {
            if (raf.length() < 10) return false;
            raf.readFully(head);
            if (head[0] == 'I' && head[1] == 'D' && head[2] == '3') {
                major = head[3];
                int size = TagBytes.synchsafe(head, 6);
                if (major != 3 && major != 4
                        || size > 32 * 1024 * 1024) return false;
                tag = new byte[size];
                raf.readFully(tag);
                int flags = head[5] & 0xFF;
                if (major == 3 && flags == 0x80) {
                    tag = withoutUnsync(tag);
                } else if (flags != 0) {
                    return false;
                }
            } else {
                head = null;
            }
        }
        String oldArtist = "";
        List<byte[]> kept = new ArrayList<>();
        int albumArtist = -1;
        int pos = 0;
        while (pos + 10 <= tag.length && tag[pos] != 0) {
            String id = new String(tag, pos, 4, TagBytes.LATIN);
            long size = major == 4 ? TagBytes.synchsafe(tag, pos + 4)
                    : TagBytes.u32(tag, pos + 4);
            if (!id.matches("[A-Z0-9]{4}")
                    || pos + 10 + size > tag.length) return false;
            byte[] frame = Arrays.copyOfRange(tag, pos,
                    (int) (pos + 10 + size));
            pos += frame.length;
            if ("TPE1".equals(id)) oldArtist = text(frame);
            if ("TIT2".equals(id) || "TPE1".equals(id)
                    || "APIC".equals(id) && image != null) continue;
            if ("TPE2".equals(id)) albumArtist = kept.size();
            kept.add(frame);
        }
        // O que sobra so pode ser enchimento.
        for (int i = pos; i < tag.length; i++) {
            if (tag[i] != 0) return false;
        }
        // O artista do album so muda se era o mesmo.
        boolean sameArtist = albumArtist >= 0
                && text(kept.get(albumArtist)).equals(oldArtist);
        if (sameArtist) kept.remove(albumArtist);

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(frame("TIT2", textPayload(title), major));
        if (!artist.isEmpty()) {
            body.write(frame("TPE1", textPayload(artist), major));
            if (sameArtist) {
                body.write(frame("TPE2", textPayload(artist), major));
            }
        }
        for (byte[] frame : kept) body.write(frame);
        if (image != null) {
            body.write(frame("APIC", coverPayload(image), major));
        }
        writeFile(audio, tmp, major, body.toByteArray(),
                head == null ? 0 : 10L + TagBytes.synchsafe(head, 6));
        return true;
    }

    /** FF 00 passa a FF: a tag guardava-se assim para nenhum leitor a
     *  confundir com som. */
    private static byte[] withoutUnsync(byte[] tag) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(
                tag.length);
        for (int i = 0; i < tag.length; i++) {
            out.write(tag[i]);
            if (tag[i] == (byte) 0xFF && i + 1 < tag.length
                    && tag[i + 1] == 0) i++;
        }
        return out.toByteArray();
    }

    /** Texto de uma frame inteira (com os 10 bytes de cabecalho). */
    private static String text(byte[] frame) {
        if (frame.length <= 11) return "";
        byte[] plain = new byte[frame.length - 6];
        System.arraycopy(frame, 10, plain, 4, frame.length - 10);
        return decodeId3Text(plain);
    }

    private static byte[] frame(String id, byte[] payload, int major)
            throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(id.getBytes(TagBytes.LATIN));
        out.write(major == 4 ? TagBytes.synchsafeBytes(payload.length)
                : TagBytes.u32Bytes(payload.length));
        out.write(0);
        out.write(0);
        out.write(payload);
        return out.toByteArray();
    }

    private static void writeFrame(ByteArrayOutputStream out,
                                   String id, byte[] payload,
                                   int off, int len)
            throws Exception {
        out.write(id.getBytes(TagBytes.LATIN));
        out.write(TagBytes.u32Bytes(len));
        out.write(0);
        out.write(0);
        out.write(payload, off, len);
    }

    private static void writeTextFrame(ByteArrayOutputStream out,
                                       String id, String text)
            throws Exception {
        byte[] bytes = textPayload(text);
        writeFrame(out, id, bytes, 0, bytes.length);
    }

    private static byte[] textPayload(String text) throws Exception {
        // Encoding 1 (UTF-16 com BOM): o seguro em ID3v2.3.
        byte[] body = text.getBytes(TagBytes.UTF16);
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        payload.write(1);
        payload.write(body);
        return payload.toByteArray();
    }
}
