package com.sergio.multidownload.music;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public class PlaybackMathTest {
    @Test
    public void aleatorioMantemAAtualEDesfaz() {
        List<Integer> items = Arrays.asList(0, 1, 2, 3, 4, 5, 6, 7);
        List<Integer> mixed = QueueOrder.shuffle(items, 5,
                new Random(1));
        assertEquals(5, (int) mixed.get(0));
        List<Integer> back = new ArrayList<>(mixed);
        Collections.sort(back);
        assertEquals(items, back);
        assertEquals(items, QueueOrder.restore(mixed, i -> i));
    }

    @Test
    public void transicaoSoNasPontas() {
        assertEquals(0f, Fade.volume(0, 100_000, 4000), 0.001f);
        assertEquals(0.5f, Fade.volume(2000, 100_000, 4000), 0.001f);
        assertEquals(1f, Fade.volume(50_000, 100_000, 4000), 0.001f);
        assertEquals(0.25f, Fade.volume(99_000, 100_000, 4000), 0.001f);
        // Curta, sem duracao ou desligada: volume normal.
        assertEquals(1f, Fade.volume(0, 10_000, 4000), 0.001f);
        assertEquals(1f, Fade.volume(0, -1, 4000), 0.001f);
        assertEquals(1f, Fade.volume(0, 100_000, 0), 0.001f);
    }

    @Test
    public void curvaDoEqualizador() {
        float[] gains = EqCurve.PRESETS[6];
        assertEquals(gains[0], EqCurve.gainAt(gains, 20), 0.01f);
        assertEquals(gains[3], EqCurve.gainAt(gains, 1000), 0.01f);
        assertEquals(gains[6], EqCurve.gainAt(gains, 20_000), 0.01f);
        assertEquals(6, EqCurve.presetOf(gains));
        assertArrayEquals(gains, EqCurve.parse(EqCurve.format(gains)),
                0.01f);
        assertArrayEquals(new float[7], EqCurve.parse("estragado"), 0f);
        for (float[] preset : EqCurve.PRESETS) {
            assertEquals(EqCurve.POINTS_HZ.length, preset.length);
        }
    }

    @Test
    public void corDaCapaPrefereACor() {
        int[] pixels = new int[100];
        Arrays.fill(pixels, 0xFF202020);
        for (int i = 0; i < 20; i++) pixels[i] = 0xFFE01010;
        int accent = CoverColor.accent(pixels);
        assertTrue(((accent >> 16) & 255) > 180);
        assertEquals(0xFFFFFFFF, CoverColor.blend(0xFF000000,
                0xFFFFFFFF, 1f));
        assertEquals(0xFF123456, CoverColor.blend(0xFF123456,
                0xFFFFFFFF, 0f));
    }
}
