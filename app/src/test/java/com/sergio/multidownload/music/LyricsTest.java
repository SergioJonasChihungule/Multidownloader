package com.sergio.multidownload.music;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LyricsTest {
    @Test
    public void ordenaTemposRepetidosEIgnoraEtiquetas() {
        Lyrics lyrics = Lyrics.parse("[ar:Alguem]\n[00:05.50]Dois\n"
                + "[00:01.2] [00:09.123]Refrao\n");
        assertTrue(lyrics.synced);
        assertEquals(3, lyrics.lines.size());
        assertEquals(1200, lyrics.lines.get(0).atMs);
        assertEquals("Refrao", lyrics.lines.get(0).text);
        assertEquals(5500, lyrics.lines.get(1).atMs);
        assertEquals(9123, lyrics.lines.get(2).atMs);
    }

    @Test
    public void linhaAtualSegueAPosicao() {
        Lyrics lyrics = Lyrics.parse("[00:01.00]a\n[00:02.00]b\n");
        assertEquals(-1, lyrics.indexAt(999));
        assertEquals(0, lyrics.indexAt(1000));
        assertEquals(1, lyrics.indexAt(60_000));
    }

    @Test
    public void offsetAdiantaALetra() {
        Lyrics lyrics = Lyrics.parse("[offset:+500]\n[00:02.00]a\n");
        assertEquals(1500, lyrics.lines.get(0).atMs);
    }

    @Test
    public void textoSemTemposNaoESincronizado() {
        Lyrics lyrics = Lyrics.parse("Uma linha\nOutra linha\n");
        assertFalse(lyrics.synced);
        assertEquals(-1, lyrics.indexAt(1000));
    }

    @Test
    public void semLetraDevolveNull() {
        assertNull(Lyrics.parse(null));
        assertNull(Lyrics.parse("[ar:x]\n\n[00:01.00]\n"));
    }
}
