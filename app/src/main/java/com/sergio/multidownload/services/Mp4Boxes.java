package com.sergio.multidownload.services;

import com.sergio.multidownload.data.models.Mp4Box;
import com.sergio.multidownload.data.models.Mp4TopBox;
import com.sergio.multidownload.utils.TagBytes;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;

/** Leitura/escrita de caixas (atoms) MP4/M4A. Extraido de
 *  AudioTagger sem mudar comportamento. */
public final class Mp4Boxes {

    private Mp4Boxes() { }

    public static List<Mp4Box> children(byte[] data, int from,
                                      int to) {
        List<Mp4Box> boxes = new ArrayList<>();
        int pos = from;
        while (pos + 8 <= to) {
            long size = TagBytes.u32(data, pos);
            String type = new String(data, pos + 4, 4, TagBytes.LATIN);
            int header = 8;
            if (size == 1) {
                if (pos + 16 > to) break;
                size = (TagBytes.u32(data, pos + 8) << 32)
                        | TagBytes.u32(data, pos + 12);
                header = 16;
            } else if (size == 0) {
                size = to - pos;
            }
            if (size < header || pos + size > to) break;
            boxes.add(new Mp4Box(pos, (int) size, header, type));
            pos += (int) size;
        }
        return boxes;
    }

    public static Mp4Box find(List<Mp4Box> boxes, String type) {
        for (Mp4Box box : boxes) {
            if (type.equals(box.type)) return box;
        }
        return null;
    }

    public static byte[] slice(byte[] data, Mp4Box box) {
        byte[] out = new byte[box.size];
        System.arraycopy(data, box.start, out, 0, box.size);
        return out;
    }

    public static byte[] box(String type, byte[] payload)
            throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(TagBytes.u32Bytes(8L + payload.length));
        out.write(type.getBytes(TagBytes.LATIN));
        out.write(payload);
        return out.toByteArray();
    }

    public static byte[] concat(byte[]... parts) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) out.write(part);
        return out.toByteArray();
    }

    public static byte[] sliceRange(byte[] data, int from, int to) {
        byte[] out = new byte[Math.max(0, to - from)];
        if (out.length > 0) {
            System.arraycopy(data, from, out, 0, out.length);
        }
        return out;
    }

    public static List<Mp4TopBox> topBoxes(File audio)
            throws Exception {
        List<Mp4TopBox> boxes = new ArrayList<>();
        try (RandomAccessFile raf =
                     new RandomAccessFile(audio, "r")) {
            long length = raf.length();
            long pos = 0;
            byte[] head = new byte[16];
            while (pos + 8 <= length) {
                raf.seek(pos);
                raf.readFully(head, 0, 8);
                long size = TagBytes.u32(head, 0);
                String type = new String(head, 4, 4, TagBytes.LATIN);
                if (size == 1) {
                    raf.readFully(head, 8, 8);
                    size = (TagBytes.u32(head, 8) << 32) | TagBytes.u32(head, 12);
                } else if (size == 0) {
                    size = length - pos;
                }
                if (size < 8 || pos + size > length) return null;
                Mp4TopBox box = new Mp4TopBox();
                box.offset = pos;
                box.size = size;
                box.type = type;
                boxes.add(box);
                pos += size;
            }
            return boxes;
        }
    }

    public static byte[] readMoov(File audio) throws Exception {
        List<Mp4TopBox> boxes = topBoxes(audio);
        if (boxes == null) return null;
        for (Mp4TopBox box : boxes) {
            if ("moov".equals(box.type)) {
                if (box.size > 128 * 1024 * 1024) return null;
                byte[] moov = new byte[(int) box.size];
                try (RandomAccessFile raf =
                             new RandomAccessFile(audio, "r")) {
                    raf.seek(box.offset);
                    raf.readFully(moov);
                }
                return moov;
            }
        }
        return null;
    }
}
