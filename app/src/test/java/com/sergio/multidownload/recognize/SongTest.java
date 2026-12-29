package com.sergio.multidownload.recognize;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

public class SongTest {
    private static String answer(double skew) {
        return "{\"matches\":[{\"id\":\"1\",\"timeskew\":" + skew
                + ",\"frequencyskew\":0}],\"track\":{\"title\":\"Canção\","
                + "\"subtitle\":\"Autora\",\"images\":{\"coverart\":"
                + "\"https://x/c.jpg\"},\"sections\":[{\"type\":\"SONG\","
                + "\"metadata\":[{\"title\":\"Album\",\"text\":\"Disco\"}"
                + "]}]}}";
    }

    @Test
    public void readsTitleArtistAlbumAndCover() throws Exception {
        Song song = Song.from(new JSONObject(answer(0.0001)));
        assertEquals("Canção", song.title);
        assertEquals("Autora", song.artist);
        assertEquals("Disco", song.album);
        assertEquals("https://x/c.jpg", song.cover);
        assertEquals("Autora Canção", song.query());
        assertTrue(song.sure);
    }

    @Test
    public void aSkewedMatchIsNotSure() throws Exception {
        assertFalse(Song.from(new JSONObject(answer(-0.05))).sure);
    }

    @Test
    public void missingDetailsStayEmpty() throws Exception {
        Song song = Song.from(new JSONObject(
                "{\"matches\":[{}],\"track\":{\"title\":\"T\"}}"));
        assertEquals("", song.artist + song.album + song.cover);
        assertEquals("T", song.query());
    }

    @Test
    public void noMatchIsNoSong() throws Exception {
        assertNull(Song.from(new JSONObject("{\"matches\":[]}")));
        assertNull(Song.from(new JSONObject("{}")));
    }

    @Test
    public void silenceIsNotSound() {
        short[] piece = new short[1600];
        assertTrue(SongListener.isSilent(piece));
        assertEquals(0f, SongListener.level(piece, piece.length), 0f);
        java.util.Arrays.fill(piece, (short) 8000);
        assertFalse(SongListener.isSilent(piece));
        assertTrue(SongListener.level(piece, piece.length) > 0.5f);
    }
}
