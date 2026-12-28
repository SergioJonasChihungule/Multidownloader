package com.sergio.multidownload.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class OpenedFileTest {
    @Test public void typeChoosesThePlayer() {
        assertTrue(OpenedFile.isAudio("audio/mpeg", "x"));
        assertTrue(OpenedFile.isAudio("application/ogg", "x"));
        assertFalse(OpenedFile.isAudio("video/mp4", "filme.mp4"));
        assertFalse(OpenedFile.isAudio("video/x-matroska", "x"));
    }

    @Test public void nameDecidesWhenTheTypeIsMissingOrWrong() {
        assertTrue(OpenedFile.isAudio(null, "Canção.MP3"));
        assertTrue(OpenedFile.isAudio("video/mp4", "voz.m4a"));
        assertFalse(OpenedFile.isAudio(null, "filme.mkv"));
    }

    @Test public void sameFileAlwaysHasTheSamePath() {
        String path = "/storage/emulated/0/Music/a.mp3";
        assertEquals(path, OpenedFile.publicPath(path));
        assertEquals(path, OpenedFile.publicPath(
                "/mnt/user/0/emulated/0/Music/a.mp3"));
        assertEquals(path, OpenedFile.publicPath(
                "/data/media/0/Music/a.mp3"));
        assertEquals(path, OpenedFile.publicPath(
                "/sdcard/Music/a.mp3"));
        assertEquals("/storage/1A2B-3C4D/a.mp4", OpenedFile.publicPath(
                "/mnt/user/0/1A2B-3C4D/a.mp4"));
    }
}
