package com.sergio.multidownload.ui.player;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class SubtitlePlaceTest {
    @Test public void staysOnThePictureInPortrait() {
        // 2400 de alto, imagem de 600: 900 por baixo dela.
        assertEquals(-840, SubtitlePlace.offset(
                2400, 600, 0, -50, 3), 0.1);
        // Imagem arrastada 100 para baixo com dois dedos.
        assertEquals(-740, SubtitlePlace.offset(
                2400, 600, 100, -50, 3), 0.1);
    }

    @Test public void staysAboveControlsInLandscape() {
        assertEquals(-300, SubtitlePlace.offset(
                1080, 1080, 0, -300, 3), 0.1);
        assertEquals(-50, SubtitlePlace.offset(
                1080, 0, 0, -50, 3), 0.1);
    }
}
