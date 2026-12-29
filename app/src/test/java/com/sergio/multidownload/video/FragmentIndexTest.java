package com.sergio.multidownload.video;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public class FragmentIndexTest {
    private static final int SYNC = 0;
    private static final int NOT_SYNC = 0x10000;

    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    @Test public void findsWhereEachFragmentStarts() throws IOException {
        byte[] start = moov();
        byte[] one = join(fragment(2, 0, SYNC, NOT_SYNC), mdat());
        // Este nao tem imagem completa: nao se comeca por ele.
        byte[] two = join(fragment(2, 2000, NOT_SYNC), mdat());
        // Este so a partir da segunda.
        byte[] three = join(fragment(2, 3000, NOT_SYNC, SYNC), mdat());
        FragmentIndex index = read(join(start, one, two, three));
        assertArrayEquals(new long[]{start.length,
                start.length + one.length + two.length}, index.offsets);
        assertArrayEquals(new long[]{0, 4_000_000}, index.timesUs);
        assertEquals(5_000_000, index.durationUs);
    }

    @Test public void soundDoesNotMarkTheTime() throws IOException {
        FragmentIndex index = read(join(moov(),
                fragment(1, 0, SYNC), mdat(),
                fragment(2, 0, SYNC), mdat()));
        assertEquals(1, index.offsets.length);
        assertEquals(1_000_000, index.durationUs);
    }

    @Test public void aCutFileKeepsWhatItHas() throws IOException {
        byte[] whole = join(moov(), fragment(2, 0, SYNC), mdat());
        byte[] cut = new byte[20];
        System.arraycopy(fragment(2, 1000, SYNC), 0, cut, 0, 20);
        assertEquals(1_000_000, read(join(whole, cut)).durationUs);
    }

    @Test public void othersHaveNoIndex() throws IOException {
        assertNull(read(join(moov(), mdat())));
        assertNull(read(new byte[0]));
        // Sem tempo no fragmento, saltar punha tudo no sitio errado.
        assertNull(read(join(moov(), fragment(2, -1, SYNC), mdat())));
        assertNull(read(join(moov(), box("moof", box("traf",
                box("tfhd", ints(0)))))));
    }

    // ---------------------------------------------- MP4 a mao

    /** Faixa 1 de som e faixa 2 de imagem, ambas a 1000 por segundo. */
    private static byte[] moov() {
        return box("moov", track(1, "soun"), track(2, "vide"));
    }

    private static byte[] track(int id, String kind) {
        return box("trak", box("tkhd", ints(0, 0, 0, id)),
                box("mdia", box("mdhd", ints(0, 0, 0, 1000, 0)),
                        box("hdlr", ints(0, 0), name(kind))));
    }

    /** Cada imagem dura um segundo. */
    private static byte[] fragment(int track, int time, int... flags) {
        byte[] samples = new byte[0];
        for (int one : flags) samples = join(samples, ints(1000, one));
        return box("moof", box("traf", box("tfhd", ints(0, track)),
                time < 0 ? new byte[0] : box("tfdt", ints(0, time)),
                box("trun", ints(0x500, flags.length), samples)));
    }

    private static byte[] mdat() { return box("mdat", ints(1, 2, 3)); }

    private static byte[] box(String type, byte[]... content) {
        byte[] all = join(content);
        return join(ints(all.length + 8), name(type), all);
    }

    private static byte[] name(String four) {
        return four.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] ints(int... values) {
        ByteBuffer out = ByteBuffer.allocate(values.length * 4);
        for (int value : values) out.putInt(value);
        return out.array();
    }

    private static byte[] join(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) out.write(part, 0, part.length);
        return out.toByteArray();
    }

    private FragmentIndex read(byte[] content) throws IOException {
        File file = folder.newFile();
        Files.write(file.toPath(), content);
        try (FileInputStream in = new FileInputStream(file)) {
            return FragmentIndex.read(in.getChannel());
        }
    }
}
