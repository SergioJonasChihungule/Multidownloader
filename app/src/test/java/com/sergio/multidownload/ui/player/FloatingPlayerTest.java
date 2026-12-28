package com.sergio.multidownload.ui.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FloatingPlayerTest {
    @Test public void aspectStaysInsideAndroidLimits() {
        assertEquals(16f / 9, FloatingPlayer.clampAspect(16f / 9), 0);
        assertEquals(9f / 16, FloatingPlayer.clampAspect(9f / 16), 0);
        assertEquals(0, FloatingPlayer.clampAspect(0), 0);
        assertTrue(FloatingPlayer.clampAspect(4) < 2.39f);
        assertTrue(FloatingPlayer.clampAspect(0.1f) > 1 / 2.39f);
    }
}
