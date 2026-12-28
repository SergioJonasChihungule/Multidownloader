package com.sergio.multidownload.video;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

public class SubtitleFilesTest {
    @Test public void findsTheSubtitleOfAVideo() {
        assertTrue(SubtitleFiles.belongs("Filme.mp4", "filme.srt"));
        assertTrue(SubtitleFiles.belongs("Filme.mp4", "Filme.pt.vtt"));
        assertFalse(SubtitleFiles.belongs("Filme.mp4", "Filme 2.srt"));
        assertFalse(SubtitleFiles.belongs("Filme.mp4", "Filme.txt"));
    }

    @Test public void readsOldAndNewEncodings() {
        String text = "Não há ligação";
        assertEquals(text, SubtitleFiles.decode(
                text.getBytes(StandardCharsets.UTF_8)));
        assertEquals(text, SubtitleFiles.decode(
                text.getBytes(Charset.forName("windows-1252"))));
        assertEquals(text, SubtitleFiles.decode(
                text.getBytes(StandardCharsets.UTF_16)));
    }
}
