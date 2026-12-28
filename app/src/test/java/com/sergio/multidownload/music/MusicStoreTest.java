package com.sergio.multidownload.music;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;

public class MusicStoreTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private final Track a = Track.online("aaaaaaaaaaa", "A", "x", 60);
    private final Track b = Track.online("bbbbbbbbbbb", "B", "y", 90);

    @Test
    public void guardaEVoltaALer() throws Exception {
        File file = new File(folder.getRoot(), "music.json");
        MusicStore store = new MusicStore(file);
        assertTrue(store.toggleFavourite(a));
        MusicStore.Playlist list = store.create("Treino");
        assertEquals(2, store.add(list.id, Arrays.asList(a, b)));
        assertEquals(0, store.add(list.id, Arrays.asList(b)));
        store.played(a);
        store.played(b);
        store.played(b);
        MusicStore.awaitWrites();

        MusicStore again = new MusicStore(file);
        assertTrue(again.isFavourite(a.id));
        assertEquals("Treino", again.playlists().get(0).name);
        assertEquals(Arrays.asList(a, b),
                again.playlists().get(0).tracks);
        assertEquals(Arrays.asList(b, a), again.mostPlayed(10));
        assertEquals(90_000, again.mostPlayed(1).get(0).durationMs);
    }

    @Test
    public void esqueceAMusicaEliminada() {
        MusicStore store = new MusicStore(
                new File(folder.getRoot(), "novo.json"));
        store.toggleFavourite(a);
        long id = store.create("L").id;
        store.add(id, Arrays.asList(a, b));
        store.played(a);
        store.forget(java.util.Collections.singletonList(a));
        assertFalse(store.isFavourite(a.id));
        assertEquals(Arrays.asList(b), store.playlist(id).tracks);
        assertTrue(store.mostPlayed(10).isEmpty());
    }

    @Test
    public void ficheiroEstragadoFicaGuardadoAParte() throws Exception {
        File file = new File(folder.getRoot(), "mau.json");
        Files.write(file.toPath(), "{meio".getBytes());
        assertTrue(new MusicStore(file).playlists().isEmpty());
        assertTrue(new File(file.getPath() + ".bad").isFile());
    }
}
