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
    public void transicaoSobrepoeAsDuas() {
        assertEquals(10_000, Fade.overlapMs(10_000, 200_000, 180_000));
        // Uma curta de cada lado, ou a seguinte sem duracao.
        assertEquals(5_000, Fade.overlapMs(10_000, 200_000, 15_000));
        assertEquals(4_000, Fade.overlapMs(10_000, 12_000, 200_000));
        assertEquals(6_000, Fade.overlapMs(6_000, 200_000, -1));
        assertEquals(0, Fade.overlapMs(0, 200_000, 200_000));
        // A que entra comeca a metade; a que sai acaba calada.
        assertEquals(0.5f, Fade.in(0f), 0.001f);
        assertEquals(1f, Fade.in(2f), 0.001f);
        assertEquals(0f, Fade.out(1f), 0.001f);
        assertEquals(1f, Fade.out(0f), 0.001f);
        for (float p = 0.1f; p <= 1; p += 0.1f) {
            assertTrue(Fade.in(p) > Fade.in(p - 0.1f));
            assertTrue(Fade.out(p) < Fade.out(p - 0.1f));
        }
        // Os graves passam a meio: nunca estao inteiros nas duas.
        assertEquals(0f, Fade.bass(0.3f), 0.001f);
        assertEquals(0.5f, Fade.bass(0.5f), 0.001f);
        assertEquals(1f, Fade.bass(0.7f), 0.001f);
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

    @Test
    public void paletaSeparaOsTonsDaCapa() {
        int[] pixels = new int[100];
        java.util.Arrays.fill(pixels, 0, 40, 0xFF101010);
        java.util.Arrays.fill(pixels, 40, 80, 0xFFFF9020);
        java.util.Arrays.fill(pixels, 80, 100, 0xFF2040E0);
        int[] colors = CoverColor.palette(pixels, 3);
        assertEquals(0xFFFF9020, colors[0]);
        // Azul escuro na capa, o mesmo azul com a luz cheia.
        assertEquals(0xFF2449FF, colors[1]);
        assertEquals(CoverColor.blend(0xFFFF9020, 0xFFFFFFFF, 0.35f),
                colors[2]);
        // Capa a preto e branco: continua cinzenta.
        java.util.Arrays.fill(pixels, 0xFF808080);
        assertEquals(0xFF808080, CoverColor.palette(pixels, 3)[0]);
    }

    @Test
    public void fundoNuncaApagaOTexto() {
        int[][] themes = {{0xFF0B1026, 0xFFAAB6D7},
                {0xFFF4F6FC, 0xFF4A5578}};
        int[] covers = {0xFFFFFFFF, 0xFF000000, 0xFFFF9020, 0xFF2040E0,
                0xFFFFFF00};
        for (int[] theme : themes) {
            for (int cover : covers) {
                int color = CoverColor.readable(
                        theme[0], cover, theme[1], 4.5);
                assertTrue(CoverColor.contrast(color, theme[1]) >= 4.5);
            }
        }
    }
}
