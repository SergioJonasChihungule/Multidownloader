package com.sergio.multidownload.ui.browser;

import android.content.Context;
import android.text.InputType;
import android.util.AttributeSet;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.EditText;

/**
 * Campo de endereco do Mais com teclado privado SEM ser um
 * campo de password na hierarquia de vistas.
 *
 * Antes o EditText era textVisiblePassword: Gboard/Samsung
 * tratavam-no como privado (sem sugestoes/aprendizagem), mas
 * em alguns telemoveis (Galaxy A26) o sistema trata um campo
 * password visivel como informacao sensivel no ecra e nega a
 * captura de ecra da primeira tela do Mais, mesmo com o
 * FLAG_SECURE limpo -- era essa a causa de a captura
 * persistir negada fora do Cofre/PIN.
 *
 * Agora a vista e um campo URI normal (captura permitida) e
 * so o EditorInfo entregue ao IME leva a variacao
 * visible-password + noSuggestions + sem aprendizagem
 * personalizada: o teclado continua sem sugerir nem aprender
 * o que for digitado no navegador.
 */
public class PrivateAddressEditText extends EditText {

    public PrivateAddressEditText(Context context) {
        super(context);
    }

    public PrivateAddressEditText(Context context,
                                  AttributeSet attrs) {
        super(context, attrs);
    }

    public PrivateAddressEditText(Context context,
                                  AttributeSet attrs,
                                  int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    public InputConnection onCreateInputConnection(
            EditorInfo outAttrs) {
        InputConnection connection =
                super.onCreateInputConnection(outAttrs);
        if (outAttrs != null) {
            outAttrs.imeOptions |=
                    EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                            | EditorInfo.IME_FLAG_NO_EXTRACT_UI;
            // So para o IME: campo privado, sem sugestoes,
            // autocorrecao nem aprendizagem. A vista em si
            // continua textUri, por isso a captura de ecra
            // da tela do Mais nao e negada.
            outAttrs.inputType =
                    InputType.TYPE_CLASS_TEXT
                            | InputType
                                    .TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                            | InputType
                                    .TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        }
        return connection;
    }
}
