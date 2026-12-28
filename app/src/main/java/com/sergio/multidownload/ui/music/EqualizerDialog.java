package com.sergio.multidownload.ui.music;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.drawable.InsetDrawable;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.music.EqCurve;
import com.sergio.multidownload.music.MusicService;
import com.sergio.multidownload.music.MusicSettings;

import java.util.function.IntConsumer;

/** Equalizador com predefinicoes, curva livre, graves e som
 *  envolvente. Ouve-se logo, sem botao de aplicar. */
final class EqualizerDialog {
    private final Activity activity;
    private final MusicSettings settings;
    private EqualizerView curve;
    private LinearLayout presets;
    private Switch on;

    private EqualizerDialog(Activity activity, MusicSettings settings) {
        this.activity = activity;
        this.settings = settings;
    }

    static void show(Activity activity, MusicSettings settings) {
        if (!MusicService.equalizerSupported()) {
            new AlertDialog.Builder(activity)
                    .setTitle(R.string.music_equalizer)
                    .setMessage(R.string.music_equalizer_none)
                    .setPositiveButton(R.string.music_done, null)
                    .show();
            return;
        }
        new EqualizerDialog(activity, settings).open();
    }

    private void open() {
        View view = activity.getLayoutInflater()
                .inflate(R.layout.dialog_equalizer, null);
        on = view.findViewById(R.id.eq_on);
        presets = view.findViewById(R.id.eq_presets);
        curve = view.findViewById(R.id.eq_curve);
        on.setChecked(settings.eqOn());
        on.setOnCheckedChangeListener((button, checked) -> {
            settings.setEqOn(checked);
            changed();
        });
        String[] names = activity.getResources().getStringArray(
                R.array.music_eq_presets);
        for (int i = 0; i < names.length; i++) {
            final int preset = i;
            TextView chip = MusicTabs.chip(activity, names[i]);
            chip.setOnClickListener(v -> {
                settings.setEqGains(EqCurve.PRESETS[preset]);
                curve.setGains(EqCurve.PRESETS[preset]);
                turnOn();
            });
            presets.addView(chip);
        }
        curve.setGains(settings.eqGains());
        curve.setOnChange(gains -> {
            settings.setEqGains(gains);
            turnOn();
        });
        slider(view.findViewById(R.id.eq_bass), settings.bass(),
                settings::setBass);
        slider(view.findViewById(R.id.eq_surround),
                settings.surround(), settings::setSurround);
        changed();
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(view)
                .setPositiveButton(R.string.music_done, null)
                .create();
        if (dialog.getWindow() != null) {
            // O fundo do sistema nao segue as cores da app; o do
            // cartao escondia os botoes, que sao da mesma cor.
            InsetDrawable background = new InsetDrawable(
                    activity.getDrawable(R.drawable.bg_card),
                    (int) (16 * activity.getResources()
                            .getDisplayMetrics().density));
            background.setTint(activity.getColor(R.color.bg));
            dialog.getWindow().setBackgroundDrawable(background);
        }
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(
                activity.getColor(R.color.nav_selected));
    }

    private void slider(SeekBar bar, int value, IntConsumer save) {
        bar.setProgress(value);
        bar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(
                            SeekBar bar, int progress, boolean user) {
                        if (!user) return;
                        save.accept(progress);
                        turnOn();
                    }
                    @Override public void onStartTrackingTouch(
                            SeekBar bar) { }
                    @Override public void onStopTrackingTouch(
                            SeekBar bar) { }
                });
    }

    /** Mexer num controlo com o equalizador desligado liga-o. */
    private void turnOn() {
        if (on.isChecked()) {
            changed();
        } else {
            on.setChecked(true);
        }
    }

    private void changed() {
        curve.setAlpha(settings.eqOn() ? 1f : 0.5f);
        int preset = EqCurve.presetOf(settings.eqGains());
        for (int i = 0; i < presets.getChildCount(); i++) {
            MusicTabs.select((TextView) presets.getChildAt(i),
                    i == preset);
        }
        MusicService.refreshSettings();
    }
}
