package com.sergio.multidownload.ui.vault;

import android.content.Context;
import android.view.View;
import android.widget.ImageView;

import com.sergio.multidownload.R;

/** Capa do Cofre: cantos arredondados e placeholder imediato. */
public final class VaultCover {

    private VaultCover() { }

    /** Capa com cantos arredondados (como nos Recentes). */
    public static void roundCover(ImageView view) {
        if (view == null) return;
        view.setClipToOutline(true);
        view.setOutlineProvider(
                new android.view.ViewOutlineProvider() {
                    @Override
                    public void getOutline(View v,
                            android.graphics.Outline outline) {
                        outline.setRoundRect(0, 0, v.getWidth(),
                                v.getHeight(), 14 * v.getResources()
                                        .getDisplayMetrics().density);
                    }
                });
    }

    /** Placeholder imediato da capa: play nos videos, imagem
     *  nas imagens; nunca a capa anterior de celula reciclada. */
    public static void coverPlaceholder(Context context, ImageView view, boolean image) {
        if (view == null) return;
        roundCover(view);
        view.setImageResource(image
                ? R.drawable.ic_image : R.drawable.ic_play);
        view.setImageTintList(android.content.res.ColorStateList
                .valueOf(context.getColor(
                        R.color.text_secondary)));
    }
}
