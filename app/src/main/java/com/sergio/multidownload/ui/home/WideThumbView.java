package com.sergio.multidownload.ui.home;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ImageView;

/** Capa 16:9 a toda a largura, como nas listas do YouTube:
 *  a altura nao depende de a imagem ja ter chegado. */
public final class WideThumbView extends ImageView {

    public WideThumbView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        setMeasuredDimension(width, width * 9 / 16);
    }
}
