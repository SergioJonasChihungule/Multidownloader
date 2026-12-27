package com.sergio.multidownload.ui.browser;

import android.content.Context;
import android.text.InputType;
import android.util.AttributeSet;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.webkit.WebView;

/**
 * WebView do navegador interno sem aprendizagem do teclado:
 * nada do que for digitado nos sites (pesquisas, logins, textos)
 * deve ser aprendido pelo IME nem gerar sugestoes/autocorrecao.
 */
public class PrivateWebView extends WebView {

    public PrivateWebView(Context context) {
        super(context);
    }

    public PrivateWebView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public PrivateWebView(Context context, AttributeSet attrs,
                          int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
        InputConnection connection =
                super.onCreateInputConnection(outAttrs);
        if (outAttrs != null) {
            // O teclado nao aprende palavras digitadas aqui.
            outAttrs.imeOptions |=
                    EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                            | EditorInfo.IME_FLAG_NO_EXTRACT_UI;
            int inputClass = outAttrs.inputType
                    & InputType.TYPE_MASK_CLASS;
            if (inputClass == InputType.TYPE_CLASS_TEXT) {
                // So noSuggestions era ignorado por alguns
                // teclados (sugestoes continuavam nos sites):
                // campos de texto de uma linha passam a
                // visible-password, tratados como privados por
                // Gboard/Samsung (sem sugestoes/autocorrecao/
                // aprendizagem, texto visivel). Senhas mantem o
                // tipo; multilinha mantem a variacao para o
                // Enter continuar a fazer paragrafo.
                int variation = outAttrs.inputType
                        & InputType.TYPE_MASK_VARIATION;
                boolean multiline = (outAttrs.inputType
                        & InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0;
                if (!multiline
                        && variation != InputType
                                .TYPE_TEXT_VARIATION_PASSWORD
                        && variation != InputType
                                .TYPE_TEXT_VARIATION_WEB_PASSWORD) {
                    outAttrs.inputType &=
                            ~InputType.TYPE_MASK_VARIATION;
                    outAttrs.inputType |= InputType
                            .TYPE_TEXT_VARIATION_VISIBLE_PASSWORD;
                }
                outAttrs.inputType |=
                        InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
                outAttrs.inputType &=
                        ~InputType.TYPE_TEXT_FLAG_AUTO_CORRECT;
                outAttrs.inputType &=
                        ~InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE;
            }
        }
        return connection;
    }
}
