package com.sergio.multidownload.ui.player;

import android.media.MediaPlayer;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;

import com.sergio.multidownload.utils.Quiet;

/** Legendas de dentro do video no leitor dos Recentes e do Cofre,
 *  com um botao para as ligar e desligar. */
final class TimedSubtitles {
    private final View panel;
    private final View surface;
    private final View bottomBar;
    private final TextView text;
    private final ImageButton button;
    private MediaPlayer player;
    private boolean on = true;

    TimedSubtitles(View panel, View surface, View bottomBar,
                   TextView text, ImageButton button) {
        this.panel = panel;
        this.surface = surface;
        this.bottomBar = bottomBar;
        this.text = text;
        this.button = button;
        button.setOnClickListener(v -> {
            on = !on;
            if (!on) show("");
            tint();
        });
        tint();
    }

    private void tint() {
        button.setAlpha(on ? 1f : 0.45f);
    }

    /** Com o video preparado: liga a primeira faixa de texto. */
    void attach(MediaPlayer prepared) {
        try {
            MediaPlayer.TrackInfo[] tracks = prepared.getTrackInfo();
            for (int i = 0; i < tracks.length; i++) {
                if (tracks[i].getTrackType() != MediaPlayer.TrackInfo
                        .MEDIA_TRACK_TYPE_TIMEDTEXT) {
                    continue;
                }
                player = prepared;
                prepared.setOnTimedTextListener((mp, cue) -> {
                    if (mp != player) return;
                    show(!on || cue == null || cue.getText() == null
                            ? "" : cue.getText().trim());
                });
                prepared.selectTrack(i);
                button.setVisibility(View.VISIBLE);
                return;
            }
        } catch (RuntimeException unsupported) {
            Quiet.note(unsupported);
        }
    }

    void release() {
        player = null;
        show("");
        button.setVisibility(View.GONE);
    }

    private void show(String line) {
        text.setText(line);
        text.setVisibility(line.isEmpty() ? View.GONE : View.VISIBLE);
        place();
    }

    /** Ao fundo da imagem, por cima dos controlos quando eles estao
     *  no ecra; mais pequenas na janela flutuante. */
    void place() {
        if (text.getVisibility() != View.VISIBLE) return;
        float density = panel.getResources().getDisplayMetrics()
                .density;
        text.setTextSize(panel.getHeight() < 300 * density ? 9 : 20);
        text.setTranslationY(SubtitlePlace.offset(panel, surface,
                bottomBar.isShown()
                        ? 20 * density - bottomBar.getHeight() : 0));
    }
}
