package com.sergio.multidownload.ui.video;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class VideoMathTest {
    @Test public void fitsFillsAndStretches() {
        // Video 2:1 num ecra ao alto de 1000x2000.
        assertArrayEquals(new int[]{1000, 500}, VideoFrame.sizeFor(
                VideoFrame.FIT, 2f, 1000, 2000));
        assertArrayEquals(new int[]{4000, 2000}, VideoFrame.sizeFor(
                VideoFrame.FILL, 2f, 1000, 2000));
        assertArrayEquals(new int[]{1000, 2000}, VideoFrame.sizeFor(
                VideoFrame.STRETCH, 2f, 1000, 2000));
        // Video ao alto num ecra deitado.
        assertArrayEquals(new int[]{500, 1000}, VideoFrame.sizeFor(
                VideoFrame.FIT, 0.5f, 2000, 1000));
        assertArrayEquals(new int[]{2000, 4000}, VideoFrame.sizeFor(
                VideoFrame.FILL, 0.5f, 2000, 1000));
    }

    @Test public void swipeStaysInsideTheVideo() {
        assertEquals(30_000, VideoTouch.swipeTarget(
                0, 0.5f, 60_000));
        assertEquals(660_000, VideoTouch.swipeTarget(
                600_000, 0.5f, 7_200_000));
        assertEquals(0, VideoTouch.swipeTarget(5_000, -1f, 60_000));
        assertEquals(60_000, VideoTouch.swipeTarget(
                50_000, 1f, 60_000));
    }
}
