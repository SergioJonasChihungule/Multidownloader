package com.sergio.multidownload.music;

import android.media.audiofx.AudioEffect;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.Virtualizer;

import com.sergio.multidownload.utils.Quiet;

/** Equalizador, graves e som envolvente da sessao de audio do
 *  leitor. Um telemovel sem um destes efeitos toca na mesma. */
final class AudioFx {
    private final int session;
    private boolean created;
    private Equalizer equalizer;
    private BassBoost bass;
    private Virtualizer surround;

    AudioFx(int session) { this.session = session; }

    static boolean supported() {
        AudioEffect.Descriptor[] effects = AudioEffect.queryEffects();
        if (effects == null) return false;
        for (AudioEffect.Descriptor effect : effects) {
            if (AudioEffect.EFFECT_TYPE_EQUALIZER.equals(effect.type)) {
                return true;
            }
        }
        return false;
    }

    /** So com o equalizador ligado: sem ele, o som segue o
     *  caminho normal do telemovel, sem efeitos pelo meio. */
    private void create() {
        created = true;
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

    void apply(MusicSettings settings) {
        boolean on = settings.eqOn();
        if (on && !created) create();
        if (!on) release();
        try {
            if (equalizer != null) {
                applyBands(settings.eqGains());
                equalizer.setEnabled(true);
            }
            if (bass != null) {
                int strength = settings.bass();
                bass.setStrength((short) strength);
                bass.setEnabled(strength > 0);
            }
            if (surround != null) {
                int strength = settings.surround();
                surround.setStrength((short) strength);
                surround.setEnabled(strength > 0);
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
        equalizer = null;
        bass = null;
        surround = null;
        created = false;
    }
}
