package com.sergio.multidownload.services;

import com.sergio.multidownload.data.models.Mp4Box;
import com.sergio.multidownload.data.models.Mp4TopBox;
import com.sergio.multidownload.utils.TagBytes;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

/** Metadados iTunes do M4A/MP4: udta/meta/ilst com covr,
 *  (c)nam e (c)ART, ajustando stco/co64 se o moov crescer
 *  antes do mdat. Extraido de AudioTagger sem mudar
 *  comportamento. */
public final class Mp4Tags {

    private Mp4Tags() { }

    /** Atom iTunes: item > data(tipo, locale, payload). */
    private static byte[] ilstItem(String type, int dataType,
                                   byte[] payload) throws Exception {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.write(TagBytes.u32Bytes(dataType));
        data.write(TagBytes.u32Bytes(0));
        data.write(payload);
        return Mp4Boxes.box(type, Mp4Boxes.box("data", data.toByteArray()));
    }

    /** Payload do atom data dentro de um item ilst. */
    public static byte[] dataPayload(byte[] ilst, Mp4Box item) {
        int from = item.start + item.header;
        int to = item.start + item.size;
        Mp4Box data = Mp4Boxes.find(Mp4Boxes.children(ilst, from, to), "data");
        if (data == null) return null;
        int start = data.start + data.header + 8;
        int end = data.start + data.size;
        if (start >= end) return null;
        byte[] out = new byte[end - start];
        System.arraycopy(ilst, start, out, 0, out.length);
        return out;
    }

    /** ilst existente: moov/udta/meta/ilst ou moov/meta/ilst. */
    public static byte[] findIlst(byte[] moov) {
        List<Mp4Box> top = Mp4Boxes.children(moov, 8, moov.length);
        Mp4Box udta = Mp4Boxes.find(top, "udta");
        if (udta != null) {
            Mp4Box meta = Mp4Boxes.find(Mp4Boxes.children(moov,
                    udta.start + udta.header,
                    udta.start + udta.size), "meta");
            if (meta != null) {
                Mp4Box ilst = Mp4Boxes.find(Mp4Boxes.children(moov,
                        meta.start + meta.header + 4,
                        meta.start + meta.size), "ilst");
                if (ilst != null) return Mp4Boxes.slice(moov, ilst);
            }
        }
        Mp4Box meta = Mp4Boxes.find(top, "meta");
        if (meta != null) {
            Mp4Box ilst = Mp4Boxes.find(Mp4Boxes.children(moov,
                    meta.start + meta.header + 4,
                    meta.start + meta.size), "ilst");
            if (ilst != null) return Mp4Boxes.slice(moov, ilst);
        }
        return null;
    }

    private static byte[] buildIlst(byte[] oldIlst, byte[] image,
                                    String title, String artist)
            throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        if (oldIlst != null) {
            for (Mp4Box child : Mp4Boxes.children(oldIlst, 8, oldIlst.length)) {
                if (TagBytes.NAM.equals(child.type) || TagBytes.ART.equals(child.type)
                        || "aART".equals(child.type)
                        || "covr".equals(child.type)) {
                    continue;
                }
                body.write(Mp4Boxes.slice(oldIlst, child));
            }
        }
        if (!title.isEmpty()) {
            body.write(ilstItem(TagBytes.NAM, 1, title.getBytes(TagBytes.UTF8)));
        }
        if (!artist.isEmpty()) {
            body.write(ilstItem(TagBytes.ART, 1, artist.getBytes(TagBytes.UTF8)));
            body.write(ilstItem("aART", 1, artist.getBytes(TagBytes.UTF8)));
        }
        body.write(ilstItem("covr", TagBytes.imageType(image), image));
        return Mp4Boxes.box("ilst", body.toByteArray());
    }

    /**
     * Novo moov com o ilst substituido/criado, preservando
     * todos os outros atoms byte a byte.
     */
    private static byte[] rebuildMoov(byte[] moov, byte[] newIlst)
            throws Exception {
        List<Mp4Box> top = Mp4Boxes.children(moov, 8, moov.length);
        Mp4Box udta = Mp4Boxes.find(top, "udta");
        Mp4Box meta = null;
        Mp4Box ilst = null;
        boolean metaInUdta = false;
        if (udta != null) {
            meta = Mp4Boxes.find(Mp4Boxes.children(moov, udta.start + udta.header,
                    udta.start + udta.size), "meta");
            metaInUdta = meta != null;
        }
        if (meta == null) meta = Mp4Boxes.find(top, "meta");
        if (meta != null) {
            ilst = Mp4Boxes.find(Mp4Boxes.children(moov,
                    meta.start + meta.header + 4,
                    meta.start + meta.size), "ilst");
        }

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        boolean placed = false;
        for (Mp4Box child : top) {
            if (meta != null && !metaInUdta && child == meta) {
                body.write(rebuildMeta(moov, meta, ilst, newIlst));
                placed = true;
            } else if (udta != null && child == udta) {
                if (metaInUdta) {
                    body.write(rebuildUdta(moov, udta, meta, ilst,
                            newIlst));
                } else if (meta == null) {
                    // udta existe sem meta: meta nova la dentro.
                    body.write(Mp4Boxes.box("udta", Mp4Boxes.concat(
                            Mp4Boxes.sliceRange(moov, udta.start + udta.header,
                                    udta.start + udta.size),
                            newMeta(newIlst))));
                } else {
                    body.write(Mp4Boxes.slice(moov, child));
                }
                placed = placed || metaInUdta || meta == null;
            } else {
                body.write(Mp4Boxes.slice(moov, child));
            }
        }
        if (!placed) {
            body.write(Mp4Boxes.box("udta", newMeta(newIlst)));
        }
        return Mp4Boxes.box("moov", body.toByteArray());
    }

    private static byte[] newMeta(byte[] ilst) throws Exception {
        // meta = version/flags + hdlr(mdir) + ilst
        ByteArrayOutputStream hdlr = new ByteArrayOutputStream();
        hdlr.write(TagBytes.u32Bytes(0)); // version/flags
        hdlr.write(TagBytes.u32Bytes(0)); // pre_defined
        hdlr.write("mdir".getBytes(TagBytes.LATIN));
        hdlr.write(TagBytes.u32Bytes(0));
        hdlr.write(TagBytes.u32Bytes(0));
        hdlr.write(TagBytes.u32Bytes(0));
        hdlr.write("MultiDownloader\0".getBytes(TagBytes.LATIN));
        return Mp4Boxes.box("meta", Mp4Boxes.concat(TagBytes.u32Bytes(0),
                Mp4Boxes.box("hdlr", hdlr.toByteArray()), ilst));
    }

    private static byte[] rebuildMeta(byte[] moov, Mp4Box meta,
                                      Mp4Box ilst, byte[] newIlst)
            throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        // version/flags do meta
        body.write(Mp4Boxes.sliceRange(moov, meta.start + meta.header,
                meta.start + meta.header + 4));
        boolean placed = false;
        for (Mp4Box child : Mp4Boxes.children(moov,
                meta.start + meta.header + 4,
                meta.start + meta.size)) {
            if (ilst != null && child.start == ilst.start) {
                body.write(newIlst);
                placed = true;
            } else {
                body.write(Mp4Boxes.slice(moov, child));
            }
        }
        if (!placed) body.write(newIlst);
        return Mp4Boxes.box("meta", body.toByteArray());
    }

    private static byte[] rebuildUdta(byte[] moov, Mp4Box udta,
                                      Mp4Box meta, Mp4Box ilst,
                                      byte[] newIlst)
            throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (Mp4Box child : Mp4Boxes.children(moov, udta.start + udta.header,
                udta.start + udta.size)) {
            if (child.start == meta.start) {
                body.write(rebuildMeta(moov, meta, ilst, newIlst));
            } else {
                body.write(Mp4Boxes.slice(moov, child));
            }
        }
        return Mp4Boxes.box("udta", body.toByteArray());
    }

    /** Ajusta stco/co64 de delta (moov cresceu antes do mdat). */
    private static void patchChunkOffsets(byte[] moov, long delta) {
        patchOffsets(moov, 8, moov.length, delta);
    }

    private static void patchOffsets(byte[] data, int from, int to,
                                     long delta) {
        for (Mp4Box box : Mp4Boxes.children(data, from, to)) {
            int bodyFrom = box.start + box.header;
            int bodyTo = box.start + box.size;
            if ("stco".equals(box.type) || "co64".equals(box.type)) {
                boolean wide = "co64".equals(box.type);
                if (bodyFrom + 8 > bodyTo) continue;
                long count = TagBytes.u32(data, bodyFrom + 4);
                int pos = bodyFrom + 8;
                for (long i = 0; i < count; i++) {
                    if (wide) {
                        if (pos + 8 > bodyTo) break;
                        long value = (TagBytes.u32(data, pos) << 32)
                                | TagBytes.u32(data, pos + 4);
                        value += delta;
                        System.arraycopy(TagBytes.u32Bytes(value >> 32), 0,
                                data, pos, 4);
                        System.arraycopy(TagBytes.u32Bytes(value), 0,
                                data, pos + 4, 4);
                        pos += 8;
                    } else {
                        if (pos + 4 > bodyTo) break;
                        long value = TagBytes.u32(data, pos) + delta;
                        System.arraycopy(TagBytes.u32Bytes(value), 0,
                                data, pos, 4);
                        pos += 4;
                    }
                }
            } else if ("moov".equals(box.type)
                    || "trak".equals(box.type)
                    || "mdia".equals(box.type)
                    || "minf".equals(box.type)
                    || "stbl".equals(box.type)
                    || "edts".equals(box.type)
                    || "dinf".equals(box.type)) {
                patchOffsets(data, bodyFrom, bodyTo, delta);
            }
        }
    }

    public static boolean writeM4a(File audio, File tmp,
                                    byte[] image, String title,
                                    String artist) throws Exception {
        List<Mp4TopBox> boxes = Mp4Boxes.topBoxes(audio);
        if (boxes == null) return false;
        Mp4TopBox moovBox = null;
        long mdatOffset = -1;
        for (Mp4TopBox box : boxes) {
            if ("moof".equals(box.type)) return false; // fragmentado
            if ("moov".equals(box.type)) moovBox = box;
            if ("mdat".equals(box.type) && mdatOffset < 0) {
                mdatOffset = box.offset;
            }
        }
        if (moovBox == null || moovBox.size > 128 * 1024 * 1024) {
            return false;
        }
        byte[] moov = Mp4Boxes.readMoov(audio);
        if (moov == null) return false;
        byte[] newIlst = buildIlst(findIlst(moov), image, title,
                artist);
        byte[] newMoov = rebuildMoov(moov, newIlst);
        long delta = newMoov.length - moov.length;
        if (delta != 0 && mdatOffset >= 0
                && moovBox.offset < mdatOffset) {
            patchChunkOffsets(newMoov, delta);
        }
        try (InputStream in = new FileInputStream(audio);
             OutputStream out = new FileOutputStream(tmp)) {
            long pos = 0;
            for (Mp4TopBox box : boxes) {
                if (box == moovBox) {
                    TagBytes.skipFully(in, box.size);
                    out.write(newMoov);
                } else {
                    TagBytes.copyStream(in, out, box.size);
                }
                pos += box.size;
            }
            if (pos < audio.length()) {
                TagBytes.copyStream(in, out, audio.length() - pos);
            }
        }
        return true;
    }
}
