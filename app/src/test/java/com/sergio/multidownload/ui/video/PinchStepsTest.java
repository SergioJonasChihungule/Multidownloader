package com.sergio.multidownload.ui.video;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class PinchStepsTest {
    private final PinchSteps steps = new PinchSteps(100);

    @Test public void closingAddsColumnsAndOpeningRemoves() {
        steps.start(400);
        assertEquals(0, steps.move(380));
        assertEquals(1, steps.move(320));
        // Voltar um pouco atras nao desfaz logo a coluna.
        assertEquals(0, steps.move(350));
        assertEquals(-1, steps.move(410));
    }

    @Test public void oneQuickMoveCountsEveryStep() {
        steps.start(200);
        assertEquals(-6, steps.move(700));
        assertEquals(6, steps.move(190));
    }

    @Test public void fingersTogetherDoNotShake() {
        steps.start(40);
        assertEquals(0, steps.move(10));
        assertEquals(0, steps.move(100));
        assertEquals(-1, steps.move(130));
    }
}
