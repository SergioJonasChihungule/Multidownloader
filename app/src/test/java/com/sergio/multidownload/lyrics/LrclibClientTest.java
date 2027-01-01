package com.sergio.multidownload.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class LrclibClientTest {
    private static final String ARTIST = "Eduardo Manhi\u00e7a";

    private static JSONObject item(String artist, String track,
                                   double duration, String lyrics)
            throws Exception {
        return new JSONObject().put("artistName", artist)
                .put("trackName", track).put("duration", duration)
                .put("syncedLyrics", lyrics);
    }

    @Test
    public void recusaOutroArtistaComOMesmoTitulo()
            throws Exception {
        JSONArray results = new JSONArray()
                .put(item("Outra Banda", "Facebook", 138, "errada"));
        assertNull(LrclibClient.pick(results, "Facebook", ARTIST, 138));
        results.put(item("Eduardo Manhica", "Facebook", 141, "certa"));
        assertEquals("certa",
                LrclibClient.pick(results, "Facebook", ARTIST, 138));
    }

    @Test
    public void recusaOutraVersaoPelaDuracao()
            throws Exception {
        assertNull(LrclibClient.pick(new JSONArray()
                .put(item(ARTIST, "Facebook", 200, "x")),
                "Facebook", ARTIST, 138));
    }

    @Test
    public void redesSociaisNaoProcuramLetra() {
        for (String url : new String[]{
                "https://www.facebook.com/watch/?v=123",
                "https://fb.watch/abc/",
                "https://m.facebook.com/reel/123",
                "https://vm.tiktok.com/abc/",
                "https://www.instagram.com/reel/abc/"}) {
            assertFalse(url, LyricsSource.mayHaveLyrics(url));
        }
        assertTrue(LyricsSource.mayHaveLyrics(
                "https://music.youtube.com/watch?v=abcdefghijk"));
        assertTrue(LyricsSource.mayHaveLyrics(
                "https://soundcloud.com/a/b"));
        assertTrue(LyricsSource.mayHaveLyrics(null));
    }

    private static boolean same(String title, String artist,
                                String foundTitle, String foundArtist) {
        return LyricsMatch.matches(title, artist, foundTitle,
                foundArtist);
    }

    @Test
    public void aceitaAsFormasHabituaisDoMesmoNome() {
        assertTrue(same("Facebook (Official Video)",
                "EduardoManhicaVEVO", "Facebook", ARTIST));
        assertTrue(same("Eduardo Manhi\u00e7a - Facebook [HD]",
                "Canal Qualquer", "Facebook", ARTIST));
        assertTrue(same("Eduardo Manhi\u00e7a ft. Hot Blaze - Facebook",
                "", "Facebook (feat. Hot Blaze)", ARTIST));
        assertTrue(same("Facebook", "Eduardo Manhi\u00e7a, Hot Blaze",
                "Facebook", "Eduardo Manhi\u00e7a & Hot Blaze"));
        assertTrue(same("Help!", "Beatles", "Help!", "The Beatles"));
        assertTrue(same("Don\u2019t Stop", "Alguem", "Don't Stop",
                "Alguem"));
        assertTrue(same("Metallica", "Metallica", "Metallica",
                "Metallica"));
    }

    @Test
    public void recusaOutraMusicaOuOutroNome() {
        assertFalse(same("Facebook", ARTIST, "Facebook Love", ARTIST));
        assertFalse(same("Facebook Love", ARTIST, "Facebook", ARTIST));
        assertFalse(same("Facebook", ARTIST, "Facebook", "Eduardo"));
        assertFalse(same("Love Story", "Taylor Swift", "Love", "Story"));
        assertFalse(same("Facebook", "", "Facebook", "Facebook"));
        assertFalse(same(null, ARTIST, "Facebook", ARTIST));
    }

    @Test
    public void semArtistaNaoHaComoConfirmar() {
        assertFalse(LyricsMatch.canCheck("Facebook", ""));
        assertTrue(LyricsMatch.canCheck("Facebook", ARTIST));
        assertTrue(LyricsMatch.canCheck("Alguem - Facebook", ""));
    }
}
