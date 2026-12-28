package com.sergio.multidownload.music;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class MusicLibraryTest {
    private static Track track(String title, String artist,
                               long duration, long added) {
        return new Track("/storage/emulated/0/Music/" + title + ".mp3",
                title, artist, "", duration, added);
    }

    private static String titles(List<Track> tracks) {
        StringBuilder out = new StringBuilder();
        for (Track track : tracks) out.append(track.title).append(' ');
        return out.toString().trim();
    }

    private final List<Track> all = Arrays.asList(
            track("Zebra", "Ana", 100, 3),
            track("água", "", 300, 1),
            track("Bola", "Élio", 200, 2));

    @Test
    public void ordena() {
        assertEquals("água Bola Zebra", titles(MusicLibrary.sorted(
                all, MusicLibrary.SORT_TITLE)));
        assertEquals("Zebra Bola água", titles(MusicLibrary.sorted(
                all, MusicLibrary.SORT_ARTIST)));
        assertEquals("Zebra Bola água", titles(MusicLibrary.sorted(
                all, MusicLibrary.SORT_ADDED)));
        assertEquals("água Bola Zebra", titles(MusicLibrary.sorted(
                all, MusicLibrary.SORT_DURATION)));
    }

    @Test
    public void procuraSemAcentosETodasAsPalavras() {
        assertEquals("Bola", titles(MusicLibrary.filter(all, "elio bol")));
        assertEquals("água", titles(MusicLibrary.filter(all, "AGUA")));
        assertTrue(MusicLibrary.filter(all, "ana bola").isEmpty());
    }

    @Test
    public void grupoSemNomeFicaNoFim() {
        assertEquals("[Ana, Élio, ]", new ArrayList<>(MusicLibrary
                .group(all, t -> t.artist).keySet()).toString());
    }

    @Test
    public void tituloDoFicheiroQuandoFaltaATag() {
        assertEquals("A - B", MusicLibrary.titleOf("<unknown>",
                "/storage/x/A - B.mp3"));
        assertEquals("Certo", MusicLibrary.titleOf("Certo", "/x/y.mp3"));
    }

    @Test
    public void soIdsConhecidosTocam() {
        assertTrue(Track.isValidId("yt:dQw4w9WgXcQ"));
        assertTrue(Track.isValidId("/storage/emulated/0/a.mp3"));
        assertFalse(Track.isValidId("https://exemplo.com/a.mp3"));
        assertFalse(Track.isValidId("/data/data/x/cookies"));
        assertFalse(Track.isValidId("/storage/../data/x"));
        assertFalse(Track.isValidId(""));
    }

    @Test
    public void naoContaParciais() {
        assertTrue(MusicLibrary.isAudio("Musica.MP3"));
        assertFalse(MusicLibrary.isAudio(".Musica.mp3.part"));
        assertFalse(MusicLibrary.isAudio("Musica.lrc"));
    }
}
