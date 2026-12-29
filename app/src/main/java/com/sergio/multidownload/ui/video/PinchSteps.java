package com.sergio.multidownload.ui.video;

/** Distancia entre dois dedos convertida em passos: cada vez que
 *  cresce ou encolhe um tanto, uma coluna a menos ou a mais. */
final class PinchSteps {
    private static final float STEP = 1.22f;

    /** Dedos quase juntos tremem mais do que se afastam. */
    private final float minSpan;
    private float anchor;

    PinchSteps(float minSpan) { this.minSpan = minSpan; }

    void start(float span) { anchor = Math.max(minSpan, span); }

    /** Colunas a somar: negativo ao afastar os dedos. */
    int move(float span) {
        float now = Math.max(minSpan, span);
        int steps = 0;
        while (now >= anchor * STEP) {
            anchor *= STEP;
            steps--;
        }
        while (now <= anchor / STEP) {
            anchor /= STEP;
            steps++;
        }
        return steps;
    }
}
