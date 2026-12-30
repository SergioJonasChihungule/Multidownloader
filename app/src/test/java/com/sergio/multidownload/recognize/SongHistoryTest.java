package com.sergio.multidownload.recognize;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class SongHistoryTest {
    private static SongHistory.Entry entry(String title, long when) {
        return new SongHistory.Entry(new Song(title, "Artista",
                "Álbum", "https://capa/1.jpg", true), when);
    }

    @Test public void newestFirstWithoutRepeating() {
        List<SongHistory.Entry> list = new ArrayList<>();
        SongHistory.add(list, entry("Um", 1));
        SongHistory.add(list, entry("Dois", 2));
        SongHistory.add(list, entry("um", 3));
        assertEquals(2, list.size());
        assertEquals(3, list.get(0).when);
        assertEquals("Dois", list.get(1).song.title);
    }

    @Test public void keepsOnlyTheLatest() {
        List<SongHistory.Entry> list = new ArrayList<>();
        for (int i = 0; i < SongHistory.MAX + 5; i++) {
            SongHistory.add(list, entry("Música " + i, i));
        }
        assertEquals(SongHistory.MAX, list.size());
        assertEquals("Música 5",
                list.get(SongHistory.MAX - 1).song.title);
    }

    @Test public void survivesSaving() {
        List<SongHistory.Entry> list = new ArrayList<>();
        SongHistory.add(list, entry("Canção", 42));
        SongHistory.Entry back =
                SongHistory.read(SongHistory.write(list)).get(0);
        assertEquals("Canção", back.song.title);
        assertEquals("Artista", back.song.artist);
        assertEquals("Álbum", back.song.album);
        assertEquals("https://capa/1.jpg", back.song.cover);
        assertEquals(42, back.when);
    }

    @Test public void damagedTextIsEmpty() {
        assertTrue(SongHistory.read("{").isEmpty());
        assertTrue(SongHistory.read("[{}, 3]").isEmpty());
    }
}
