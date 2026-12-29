package com.sergio.multidownload.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public class DeviceListTest {
    @Rule public final TemporaryFolder disk = new TemporaryFolder();
    private File own;
    private File other;
    private File snapshot;

    /** Os elementos sao os proprios caminhos. */
    private final class Paths extends DeviceList<String> {
        List<String> index = new ArrayList<>();
        final AtomicInteger opened = new AtomicInteger();
        /** O que estava a vista quando o indice foi consultado. */
        List<String> shownFirst;
        /** Quantos estavam a vista ao abrir o primeiro ficheiro. */
        volatile int shownOnRead = -1;
        volatile boolean current = true;

        @Override protected String snapshotName() { return "x"; }
        @Override protected String pathOf(String item) { return item; }
        @Override protected boolean same(String a, String b) {
            return a.equals(b);
        }
        @Override protected List<String> indexed(Context context) {
            shownFirst = items();
            return index;
        }
        @Override protected File ownFolder() { return own; }
        @Override protected boolean accepts(String name) {
            return name.endsWith(".mp3");
        }
        @Override protected String read(File file) {
            if (opened.getAndIncrement() == 0) {
                shownOnRead = items().size();
            }
            return file.getPath();
        }
        @Override protected boolean isCurrent(String item, File file) {
            return current;
        }
        @Override protected void write(String item,
                DataOutputStream out) throws IOException {
            out.writeUTF(item);
        }
        @Override protected String read(DataInputStream in)
                throws IOException {
            return in.readUTF();
        }
    }

    @Before public void folders() throws IOException {
        own = disk.newFolder("own");
        other = disk.newFolder("other");
        snapshot = new File(disk.getRoot(), "lista.bin");
    }

    private static String file(File folder, String name)
            throws IOException {
        File file = new File(folder, name);
        assertTrue(file.createNewFile());
        return file.getPath();
    }

    @Test public void indexPlusOwnFilesWithoutTheMissing()
            throws IOException {
        String a = file(other, "a.mp3");
        String b = file(own, "b.mp3");
        String c = file(own, "c.mp3");
        file(own, "c.lrc");
        Paths list = new Paths();
        list.index = Arrays.asList(a, other + "/apagada.mp3", b);
        list.update(null, snapshot);
        assertEquals(Arrays.asList(a, b, c), list.items());
        assertEquals(1, list.opened.get());
        assertEquals("o indice aparece antes de abrir ficheiros",
                2, list.shownOnRead);
        assertNull(list.find(other + "/apagada.mp3"));
    }

    @Test public void nextStartShowsTheSavedListFirst()
            throws IOException {
        String a = file(other, "a.mp3");
        String gone = file(other, "b.mp3");
        String mine = file(own, "c.mp3");
        Paths first = new Paths();
        first.index = Arrays.asList(a, gone);
        first.update(null, snapshot);
        assertTrue(new File(gone).delete());

        Paths next = new Paths();
        next.index = Arrays.asList(a, gone);
        next.update(null, snapshot);
        assertEquals(Arrays.asList(a, mine), next.shownFirst);
        assertEquals(Arrays.asList(a, mine), next.items());
        assertEquals("nao reabre o que ja conhece",
                0, next.opened.get());
    }

    @Test public void sameContentKeepsTheSameList() throws IOException {
        Paths list = new Paths();
        list.index = Collections.singletonList(file(other, "a.mp3"));
        list.update(null, snapshot);
        List<String> shown = list.items();
        list.update(null, snapshot);
        assertSame(shown, list.items());
    }

    @Test public void changedFilesAreReadAgain() throws IOException {
        file(own, "a.mp3");
        Paths list = new Paths();
        list.update(null, snapshot);
        list.current = false;
        list.update(null, snapshot);
        assertEquals(2, list.opened.get());
        assertEquals(1, list.items().size());
    }

    @Test public void failedIndexKeepsWhatWasThere() throws IOException {
        Paths list = new Paths();
        list.index = Collections.singletonList(file(other, "a.mp3"));
        list.update(null, snapshot);
        list.index = null;
        list.update(null, snapshot);
        assertEquals(1, list.items().size());
    }

    @Test public void emptyPhoneStopsSearching() {
        Paths list = new Paths();
        assertFalse(list.isLoaded());
        list.update(null, snapshot);
        assertTrue(list.isLoaded());
        assertTrue(list.items().isEmpty());
    }

    @Test public void damagedSnapshotIsIgnored() throws IOException {
        java.nio.file.Files.write(snapshot.toPath(),
                new byte[]{0, 0, 0, 1, 0, 0, 0, 9, 0});
        String a = file(other, "a.mp3");
        Paths list = new Paths();
        list.index = Collections.singletonList(a);
        list.update(null, snapshot);
        assertEquals(Collections.singletonList(a), list.items());
    }
}
