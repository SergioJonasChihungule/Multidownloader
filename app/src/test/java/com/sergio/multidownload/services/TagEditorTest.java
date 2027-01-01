package com.sergio.multidownload.services;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.sergio.multidownload.download.engine.AudioTagger;
import com.sergio.multidownload.music.MusicLibrary;
import com.sergio.multidownload.music.Track;
import com.sergio.multidownload.utils.TagBytes;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

public class TagEditorTest {
    private static final byte[] SOUND = new byte[5000];
    private static final byte[] OLD_COVER = image(300, 1);
    private static final byte[] NEW_COVER = image(900, 2);

    static {
        Arrays.fill(SOUND, (byte) 0x55);
        SOUND[0] = (byte) 0xFF;
        SOUND[1] = (byte) 0xFB;
    }

    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private static byte[] image(int size, int fill) {
        byte[] data = new byte[size];
        Arrays.fill(data, (byte) fill);
        data[0] = (byte) 0xFF;
        data[1] = (byte) 0xD8;
        data[2] = (byte) 0xFF;
        return data;
    }

    private static byte[] join(byte[]... parts) throws Exception {
        return Mp4Boxes.concat(parts);
    }

    private static byte[] latin(String text) {
        return text.getBytes(StandardCharsets.ISO_8859_1);
    }

    private File file(String name, byte[]... parts) throws Exception {
        File file = new File(folder.getRoot(), name);
        Files.write(file.toPath(), join(parts));
        return file;
    }

    // ------------------------------------------------------- MP3

    private static byte[] frame(int major, String id, byte[] payload)
            throws Exception {
        return join(latin(id), major == 4
                ? TagBytes.synchsafeBytes(payload.length)
                : TagBytes.u32Bytes(payload.length),
                new byte[2], payload);
    }

    private static byte[] tag(int major, int flags, byte[] body)
            throws Exception {
        return join(latin("ID3"), new byte[]{(byte) major, 0,
                (byte) flags}, TagBytes.synchsafeBytes(body.length),
                body);
    }

    private static byte[] text(int major, String id, String text)
            throws Exception {
        return frame(major, id, join(new byte[1], latin(text)));
    }

    private static byte[] picture(int major) throws Exception {
        return frame(major, "APIC", join(latin("\0image/jpeg\0\3\0"),
                OLD_COVER));
    }

    private static String find(byte[] data, String text) {
        return new String(data, StandardCharsets.ISO_8859_1)
                .contains(text) ? text : null;
    }

    private void checkMp3(int major) throws Exception {
        byte[] body = join(text(major, "TIT2", "Velho"),
                text(major, "TPE1", "Antigo"),
                text(major, "TALB", "Disco"), picture(major),
                text(major, "TPE2", "Antigo"),
                text(major, "TRCK", "7"), new byte[50]);
        File file = file("a.mp3", tag(major, 0, body), SOUND);
        assertEquals(TagEditor.Result.DONE,
                TagEditor.edit(file, "Canção", "Ana 🎵", null));
        byte[] now = Files.readAllBytes(file.toPath());
        assertEquals(major, now[3]);
        assertEquals("Canção", AudioTagger.existingText(file, true, true));
        assertEquals("Ana 🎵",
                AudioTagger.existingText(file, true, false));
        assertArrayEquals(OLD_COVER, AudioTagger.extractCover(file, true));
        assertEquals("Disco", find(now, "Disco"));
        assertEquals("TRCK", find(now, "TRCK"));
        assertEquals(null, find(now, "Antigo"));
        assertArrayEquals(SOUND, Arrays.copyOfRange(now,
                now.length - SOUND.length, now.length));
        assertEquals(Id3Tags.id3AudioOffset(file),
                now.length - SOUND.length);

        assertEquals(TagEditor.Result.DONE,
                TagEditor.edit(file, "Canção", "", NEW_COVER));
        assertEquals("", AudioTagger.existingText(file, true, false));
        assertArrayEquals(NEW_COVER, AudioTagger.extractCover(file, true));
        assertEquals("Disco", find(Files.readAllBytes(file.toPath()),
                "Disco"));
        assertEquals(1, folder.getRoot().list().length);
    }

    @Test public void mp3Version3() throws Exception { checkMp3(3); }

    @Test public void mp3Version4() throws Exception { checkMp3(4); }

    @Test public void mp3WithoutTag() throws Exception {
        File file = file("b.mp3", SOUND);
        assertEquals(TagEditor.Result.DONE,
                TagEditor.edit(file, "Título", "Artista", NEW_COVER));
        assertEquals("Título", AudioTagger.existingText(file, true, true));
        byte[] now = Files.readAllBytes(file.toPath());
        assertArrayEquals(SOUND, Arrays.copyOfRange(now,
                now.length - SOUND.length, now.length));
    }

    @Test public void otherAlbumArtistStays() throws Exception {
        File file = file("c.mp3", tag(3, 0, join(
                text(3, "TPE1", "Antigo"), text(3, "TPE2", "Varios"))),
                SOUND);
        TagEditor.edit(file, "T", "Novo", null);
        assertEquals("Varios", find(Files.readAllBytes(file.toPath()),
                "Varios"));
    }

    @Test public void unsynchronisedTagIsRead() throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (byte one : picture(3)) {
            body.write(one);
            if (one == (byte) 0xFF) body.write(0);
        }
        File file = file("d.mp3", tag(3, 0x80, body.toByteArray()), SOUND);
        assertEquals(TagEditor.Result.DONE,
                TagEditor.edit(file, "T", "A", null));
        assertArrayEquals(OLD_COVER, AudioTagger.extractCover(file, true));
    }

    @Test public void unknownTagsAreLeftAlone() throws Exception {
        byte[][] tags = {
                tag(2, 0, latin("TT2\0\0\5\0Velho")),
                tag(3, 0x40, new byte[20]),
                tag(4, 0x80, text(4, "TIT2", "Velho")),
                tag(3, 0, join(text(3, "TIT2", "Velho"), latin("lixo "),
                        new byte[20]))};
        for (byte[] tag : tags) {
            File file = file("e.mp3", tag, SOUND);
            assertEquals(TagEditor.Result.UNSUPPORTED,
                    TagEditor.edit(file, "T", "A", NEW_COVER));
            assertArrayEquals(join(tag, SOUND),
                    Files.readAllBytes(file.toPath()));
            assertEquals(1, folder.getRoot().list().length);
        }
    }

    // ------------------------------------------------------- M4A

    private static byte[] item(String type, int kind, byte[] payload)
            throws Exception {
        return Mp4Boxes.box(type, Mp4Boxes.box("data", join(
                TagBytes.u32Bytes(kind), new byte[4], payload)));
    }

    private static byte[] moov(long soundAt, byte[]... extra)
            throws Exception {
        byte[] stco = Mp4Boxes.box("stco", join(new byte[4],
                TagBytes.u32Bytes(1), TagBytes.u32Bytes(soundAt)));
        byte[] trak = Mp4Boxes.box("trak", Mp4Boxes.box("mdia",
                Mp4Boxes.box("minf", Mp4Boxes.box("stbl", stco))));
        return Mp4Boxes.box("moov", join(trak, join(extra)));
    }

    private static byte[] tags(String albumArtist) throws Exception {
        byte[] ilst = Mp4Boxes.box("ilst", join(
                item(TagBytes.NAM, 1, latin("Velho")),
                item(TagBytes.ART, 1, latin("Antigo")),
                item("aART", 1, latin(albumArtist)),
                item("\u00a9alb", 1, latin("Disco")),
                item("covr", 13, OLD_COVER)));
        return Mp4Boxes.box("udta", Mp4Boxes.box("meta", join(
                new byte[4], Mp4Boxes.box("hdlr", new byte[25]), ilst)));
    }

    private static long soundAt(byte[] file) {
        int stco = new String(file, StandardCharsets.ISO_8859_1)
                .indexOf("stco");
        return TagBytes.u32(file, stco + 12);
    }

    private void checkM4a(boolean moovFirst) throws Exception {
        byte[] type = Mp4Boxes.box("ftyp", latin("M4A 0000"));
        byte[] sound = Mp4Boxes.box("mdat", SOUND);
        int size = moov(0, tags("Antigo")).length;
        long at = type.length + 8 + (moovFirst ? size : 0);
        byte[] moov = moov(at, tags("Antigo"));
        File file = moovFirst ? file("a.m4a", type, moov, sound)
                : file("a.m4a", type, sound, moov);
        for (byte[] cover : new byte[][]{null, NEW_COVER}) {
            assertEquals(TagEditor.Result.DONE,
                    TagEditor.edit(file, "Canção", "Ana", cover));
            byte[] now = Files.readAllBytes(file.toPath());
            assertEquals("Canção",
                    AudioTagger.existingText(file, false, true));
            assertEquals("Ana",
                    AudioTagger.existingText(file, false, false));
            assertArrayEquals(cover == null ? OLD_COVER : cover,
                    AudioTagger.extractCover(file, false));
            assertEquals("Disco", find(now, "Disco"));
            assertEquals(null, find(now, "Antigo"));
            int start = (int) soundAt(now);
            assertArrayEquals(SOUND, Arrays.copyOfRange(now, start,
                    start + SOUND.length));
        }
    }

    @Test public void m4aWithMoovFirst() throws Exception {
        checkM4a(true);
    }

    @Test public void m4aWithMoovLast() throws Exception {
        checkM4a(false);
    }

    @Test public void m4aWithoutTagsOrWithOtherAlbumArtist()
            throws Exception {
        byte[] sound = Mp4Boxes.box("mdat", SOUND);
        File file = file("b.m4a", sound, moov(8));
        assertEquals(TagEditor.Result.DONE,
                TagEditor.edit(file, "T", "A", null));
        assertEquals("T", AudioTagger.existingText(file, false, true));
        file = file("c.m4a", sound, moov(8, tags("Varios")));
        TagEditor.edit(file, "T", "A", null);
        assertEquals("Varios", find(Files.readAllBytes(file.toPath()),
                "Varios"));
    }

    @Test public void oddM4aIsLeftAlone() throws Exception {
        byte[] sound = Mp4Boxes.box("mdat", SOUND);
        byte[] odd = Mp4Boxes.box("udta", Mp4Boxes.box("meta",
                join(Mp4Boxes.box("hdlr", new byte[25]),
                        Mp4Boxes.box("ilst", new byte[0]))));
        for (byte[][] parts : new byte[][][]{
                {sound, moov(8, odd)}, {sound, moov(8), sound},
                {moov(8), Mp4Boxes.box("moof", new byte[8]), sound}}) {
            File file = file("d.m4a", parts);
            assertEquals(TagEditor.Result.UNSUPPORTED,
                    TagEditor.edit(file, "T", "A", NEW_COVER));
            assertArrayEquals(join(parts),
                    Files.readAllBytes(file.toPath()));
        }
    }

    @Test public void onlyMp3AndM4a() {
        assertTrue(TagEditor.supports("/a/B.MP3"));
        assertTrue(TagEditor.supports("/a/b.m4a"));
        assertFalse(TagEditor.supports("/a/b.flac"));
    }

    /** Musica ja descarregada que o Android mostra com «????». */
    @Test public void nomeEstragadoVemDoFicheiro() throws Exception {
        File file = file("e.mp3", SOUND);
        TagEditor.edit(file, "Dos dois 🙏", "𝐂𝐨𝐢𝐬𝐚𝐬 𝐃𝐞 𝐀𝐦𝐨𝐫", null);
        Track track = MusicLibrary.repaired(new Track(file.getPath(),
                "Dos dois ????", "???????????????????????? ????????",
                "", 1000, 5));
        assertEquals("Dos dois 🙏", track.title);
        assertEquals("Coisas De Amor", track.artist);
        Track fine = new Track(file.getPath(), "Porquê??", "Ana", "",
                1000, 5);
        assertSame(fine, MusicLibrary.repaired(fine));
    }
}
