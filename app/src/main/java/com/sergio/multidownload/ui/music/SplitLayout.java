package com.sergio.multidownload.ui.music;

import android.content.Context;
import android.content.res.Configuration;
import android.util.AttributeSet;
import android.view.View;
import android.widget.LinearLayout;

/** Dois blocos: um por cima do outro em pe, lado a lado com o
 *  telemovel deitado (a Activity nao e recriada ao rodar). */
public final class SplitLayout extends LinearLayout {
    public SplitLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        arrange(getResources().getConfiguration());
    }

    @Override
    protected void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        arrange(config);
    }

    private void arrange(Configuration config) {
        boolean side = config.orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        setOrientation(side ? HORIZONTAL : VERTICAL);
        View stage = getChildAt(0);
        View controls = getChildAt(1);
        stage.setLayoutParams(side
                ? new LayoutParams(0, LayoutParams.MATCH_PARENT, 1)
                : new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
        controls.setLayoutParams(side
                ? new LayoutParams(0, LayoutParams.MATCH_PARENT, 1)
                : new LayoutParams(LayoutParams.MATCH_PARENT,
                        LayoutParams.WRAP_CONTENT));
    }
}
