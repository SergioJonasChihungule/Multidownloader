package com.sergio.multidownload.video;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class VideoLibraryTest {
    private static Video video(String folder, String title,
                               long duration, long size, long added) {
        return new Video("/storage/emulated/0/" + folder + "/" + title
                + ".mp4", title, duration, size, added, 1920, 1080, 1);
    }

    private static String titles(List<Video> videos) {
        List<String> titles = new ArrayList<>();
        for (Video video : videos) titles.add(video.title);
        return String.join(",", titles);
    }

    private final List<Video> all = Arrays.asList(
            video("DCIM/Camera", "Água", 10, 300, 1),
            video("Movies", "zebra", 30, 100, 2),
            video("Outra/Movies", "Beira", 20, 200, 3));

    @Test public void sortsByEachOrder() {
        assertEquals("Beira,zebra,Água", titles(VideoLibrary.sorted(all,
                VideoLibrary.SORT_ADDED)));
        assertEquals("Água,Beira,zebra", titles(VideoLibrary.sorted(all,
                VideoLibrary.SORT_TITLE)));
        assertEquals("zebra,Beira,Água", titles(VideoLibrary.sorted(all,
                VideoLibrary.SORT_DURATION)));
        assertEquals("Água,Beira,zebra", titles(VideoLibrary.sorted(all,
                VideoLibrary.SORT_SIZE)));
    }

    @Test public void searchIgnoresAccents() {
        assertEquals("Água", titles(VideoLibrary.filter(all, "agua")));
        assertEquals("", titles(VideoLibrary.filter(all, "agua mar")));
    }

    @Test public void foldersWithTheSameNameStayApart() {
        assertEquals(Arrays.asList("/storage/emulated/0/DCIM/Camera",
                "/storage/emulated/0/Movies",
                "/storage/emulated/0/Outra/Movies"), new ArrayList<>(
                VideoLibrary.folders(all).keySet()));
    }

    @Test public void titleLosesTheIdOnlyInOwnFolder() {
        assertEquals("Festa", VideoLibrary.titleOf(
                "/s/MultiDownloader/vídeo/Festa-dQw4w9WgXcQ.mp4"));
        assertEquals("Festa-dQw4w9WgXcQ", VideoLibrary.titleOf(
                "/s/Movies/Festa-dQw4w9WgXcQ.mp4"));
    }

    @Test public void partialDownloadsAreNotVideos() {
        assertTrue(VideoLibrary.isVideo("a.MKV"));
        assertFalse(VideoLibrary.isVideo(".a.mp4.part"));
        assertFalse(VideoLibrary.isVideo(".a.mp4"));
    }

    @Test public void resumesOnlyInTheMiddle() {
        assertFalse(VideoStore.worthResuming(2_000, 600_000));
        assertTrue(VideoStore.worthResuming(60_000, 600_000));
        assertFalse(VideoStore.worthResuming(590_000, 600_000));
        assertFalse(VideoStore.worthResuming(60_000, 0));
    }
}
