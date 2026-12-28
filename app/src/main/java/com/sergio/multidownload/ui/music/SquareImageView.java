package com.sergio.multidownload.ui.music;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ImageView;

/** Capa quadrada da largura da coluna (grelha de albuns). */
public final class SquareImageView extends ImageView {
    public SquareImageView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onMeasure(int width, int height) {
        super.onMeasure(width, width);
        setMeasuredDimension(getMeasuredWidth(), getMeasuredWidth());
    }
}
