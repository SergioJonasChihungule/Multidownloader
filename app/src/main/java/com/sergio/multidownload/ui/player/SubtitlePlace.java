package com.sergio.multidownload.ui.player;

import android.view.View;

/** Altura das legendas: ao fundo da imagem do video e nao do ecra,
 *  que ao alto (retrato) fica muito abaixo dela. */
public final class SubtitlePlace {
    /** Margem de baixo da legenda no XML e a que fica entre ela e o
     *  fundo da imagem, em dp. */
    private static final int XML_MARGIN = 28;
    private static final int PICTURE_MARGIN = 8;

    private SubtitlePlace() { }

    /** highest: deslocacao ja precisa por causa dos controlos ou das
     *  barras do sistema (negativa = para cima). */
    public static float offset(View panel, View surface,
                               float highest) {
        boolean turned = surface.getRotation() % 180 != 0;
        float height = (turned ? surface.getWidth()
                : surface.getHeight()) * surface.getScaleY();
        return offset(panel.getHeight(), height,
                surface.getTranslationY(), highest,
                panel.getResources().getDisplayMetrics().density);
    }

    static float offset(float panel, float picture, float shift,
                        float highest, float density) {
        if (picture <= 0) return highest;
        float below = (panel - picture) / 2 - shift;
        return Math.min(highest,
                (XML_MARGIN - PICTURE_MARGIN) * density - below);
    }
}
