package com.sergio.multidownload.ui.home;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.AutoCompleteTextView;

/** Campo do Inicio com sugestoes tambem quando esta vazio: o
 *  AutoCompleteTextView fecha a lista enquanto nao houver pelo
 *  menos um caracter escrito. */
public final class HomeField extends AutoCompleteTextView {

    public HomeField(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    public boolean enoughToFilter() {
        return true;
    }
}
