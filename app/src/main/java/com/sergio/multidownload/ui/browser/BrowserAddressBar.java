package com.sergio.multidownload.ui.browser;

import android.app.Activity;
import android.content.Context;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;

import com.sergio.multidownload.R;

/** Barra de endereco do navegador interno: campo privado
 *  (teclado sem aprender/sugestoes) e botao Ir/Fechar.
 *  Extraido de BrowserController sem mudar comportamento. */
public final class BrowserAddressBar {

    public interface Host {
        boolean siteOpen();
        String pageUrl();
        WebView webView();
        void showHome();
        void navigate(String target);
    }

    private final Activity activity;
    private final Host host;
    private EditText addressInput;
    private Button addressGoButton;

    public BrowserAddressBar(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    public void bind(EditText addressInput,
                     Button addressGoButton) {
        this.addressInput = addressInput;
        this.addressGoButton = addressGoButton;
    }

    public EditText input() { return addressInput; }

    public void setText(String text) {
        if (addressInput != null) addressInput.setText(text);
    }

    /** Campo de endereco privado + Ir/Fechar (ligado no
     *  buildUi, antes dos outros controladores). */
    public void bindAddress() {
        // Teclado nao aprende nada digitado no navegador:
        // sem aprendizagem personalizada, sugestoes nem
        // autocorrecao no campo de endereco.
        // A vista e textUri (captura de ecra permitida no
        // Mais): um EditText textVisiblePassword fazia alguns
        // telemoveis (A26) negarem a captura por informacao
        // sensivel no ecra. A variacao visible-password vai
        // so no EditorInfo do IME (PrivateAddressEditText),
        // onde Gboard/Samsung a tratam como campo privado,
        // sem sugestoes, autocorrecao nem aprendizagem.
        addressInput.setImeOptions(
                android.view.inputmethod.EditorInfo.IME_ACTION_GO
                        | android.view.inputmethod.EditorInfo
                                .IME_FLAG_NO_PERSONALIZED_LEARNING
                        | android.view.inputmethod.EditorInfo
                                .IME_FLAG_NO_EXTRACT_UI);
        addressInput.setInputType(
                android.text.InputType.TYPE_CLASS_TEXT
                        | android.text.InputType
                                .TYPE_TEXT_VARIATION_URI
                        | android.text.InputType
                                .TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        addressInput.setPrivateImeOptions(
                "com.google.android.inputmethod.latin.noMicrophoneKey");
        addressGoButton.setOnClickListener(v -> onAddressButton());
        addressInput.setOnEditorActionListener((v, actionId, event) -> {
            onAddressButton();
            return true;
        });
        // Num site o botao e «Fechar»; mal o texto muda para
        // outro endereco/pesquisa volta a «Ir».
        addressInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence t,
                    int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence t,
                    int start, int before, int count) { }
            @Override public void afterTextChanged(
                    android.text.Editable t) {
                updateButton();
            }
        });
        updateButton();
    }

    private boolean isAddressEdited() {
        if (addressInput == null) return false;
        String text = addressInput.getText().toString().trim();
        // Campo limpo num site e edicao: botao volta a «Ir»
        // (sem efeito com campo vazio), nao fica «Fechar» a
        // fechar o site a quem so apagou o endereco.
        if (text.isEmpty()) return host.siteOpen();
        String current = host.webView() != null ? host.webView().getUrl() : null;
        return !text.equals(current)
                && !text.equals(host.pageUrl());
    }

    public void updateButton() {
        if (addressGoButton == null) return;
        // Num site, sem texto novo escrito, o botao fecha o
        // site; na lista de plataformas (ou com endereco/
        // pesquisa escrito) o botao e «Ir».
        boolean closeMode = host.siteOpen() && !isAddressEdited();
        addressGoButton.setText(closeMode
                ? R.string.close : R.string.go);
    }

    private void onAddressButton() {
        if (host.siteOpen() && !isAddressEdited()) {
            host.showHome();
        } else {
            goToAddress();
        }
    }

    public void hideKeyboard() {
        if (addressInput == null) return;
        addressInput.clearFocus();
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager)
                        activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(
                    addressInput.getWindowToken(), 0);
        }
    }

    private void goToAddress() {
        String text = addressInput.getText().toString().trim();
        if (text.isEmpty()) return;
        String target;
        if (text.startsWith("http://") || text.startsWith("https://")) {
            target = text;
        } else if (!text.contains(" ") && text.contains(".")) {
            target = "https://" + text;
        } else {
            try {
                target = "https://www.google.com/search?q="
                        + java.net.URLEncoder.encode(text, "UTF-8");
            } catch (Exception e) {
                target = "https://www.google.com/search?q=" + text;
            }
        }
        host.navigate(target);
    }
}
