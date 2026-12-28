package com.sergio.multidownload.music;

import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.Virtualizer;

import com.sergio.multidownload.utils.Quiet;

/** Equalizador, graves e som envolvente da sessao de audio do
 *  leitor. Um telemovel sem um destes efeitos toca na mesma. */
final class AudioFx {
    private Equalizer equalizer;
    private BassBoost bass;
    private Virtualizer surround;

    AudioFx(int session) {
        try {
            equalizer = new Equalizer(0, session);
        } catch (RuntimeException unsupported) {
            Quiet.note(unsupported);
        }
        try {
            bass = new BassBoost(0, session);
        } catch (RuntimeException unsupported) {
            Quiet.note(unsupported);
        }
        try {
            surround = new Virtualizer(0, session);
        } catch (RuntimeException unsupported) {
            Quiet.note(unsupported);
        }
    }

    boolean supported() { return equalizer != null; }

    void apply(MusicSettings settings) {
        boolean on = settings.eqOn();
        try {
            if (equalizer != null) {
                if (on) applyBands(settings.eqGains());
                equalizer.setEnabled(on);
            }
            if (bass != null) {
                int strength = settings.bass();
                if (on) bass.setStrength((short) strength);
                bass.setEnabled(on && strength > 0);
            }
            if (surround != null) {
                int strength = settings.surround();
                if (on) surround.setStrength((short) strength);
                surround.setEnabled(on && strength > 0);
            }
        } catch (RuntimeException lost) {
            // Outra app pode ficar com o controlo do efeito.
            Quiet.note(lost);
        }
    }

    private void applyBands(float[] gains) {
        short[] range = equalizer.getBandLevelRange();
        for (short band = 0; band < equalizer.getNumberOfBands();
                band++) {
            double hz = equalizer.getCenterFreq(band) / 1000.0;
            int level = Math.round(EqCurve.gainAt(gains, hz) * 100);
            equalizer.setBandLevel(band, (short) Math.max(range[0],
                    Math.min(range[1], level)));
        }
    }

    void release() {
        if (equalizer != null) equalizer.release();
        if (bass != null) bass.release();
        if (surround != null) surround.release();
    }
}
