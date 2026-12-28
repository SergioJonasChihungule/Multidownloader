package com.sergio.multidownload.ui.home;

import com.sergio.multidownload.download.fetch.LinkResolver;
import com.sergio.multidownload.utils.Quiet;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.view.View;
import android.view.textclassifier.TextClassifier;

import com.sergio.multidownload.R;

/** Sugere colar quando ha um link na area de transferencia.
 *
 *  O Android ja classifica o texto copiado: basta perguntar-lhe
 *  se e um link, sem ler o conteudo (ler mostra o aviso «colou da
 *  area de transferencia»). So se le ao tocar em Colar, ou quando
 *  o sistema nao classificou (texto com mais de 400 caracteres,
 *  como alguns links do Facebook). */
final class ClipboardLink {

    interface Host {
        void onPaste(String url);
        void onNoLink();
    }

    private static final String HANDLED = "clipboard_handled";
    private static final int MAX_TRIES = 6;

    private final Activity activity;
    private final Handler handler;
    private final Host host;
    private final ClipboardManager.OnPrimaryClipChangedListener
            changed = this::check;
    private ClipboardManager clipboard;
    private SharedPreferences preferences;
    private View card;
    private int tries;

    ClipboardLink(Activity activity, Handler handler, Host host) {
        this.activity = activity;
        this.handler = handler;
        this.host = host;
    }

    void bind(SharedPreferences preferences) {
        this.preferences = preferences;
        clipboard = (ClipboardManager)
                activity.getSystemService(Context.CLIPBOARD_SERVICE);
        card = activity.findViewById(R.id.clipboard_card);
        activity.findViewById(R.id.clipboard_paste)
                .setOnClickListener(v -> paste());
        activity.findViewById(R.id.clipboard_dismiss)
                .setOnClickListener(v -> dismiss());
        if (clipboard != null) {
            clipboard.addPrimaryClipChangedListener(changed);
        }
    }

    void destroy() {
        handler.removeCallbacks(retry);
        if (clipboard != null) {
            clipboard.removePrimaryClipChangedListener(changed);
        }
    }

    /** Chamar quando a janela ganha foco: antes disso o Android
     *  nao deixa ver a area de transferencia. */
    void check() {
        tries = 0;
        handler.removeCallbacks(retry);
        inspect();
    }

    private final Runnable retry = this::inspect;

    private void inspect() {
        if (card == null || clipboard == null) return;
        boolean link = false;
        try {
            ClipDescription description =
                    clipboard.getPrimaryClipDescription();
            link = description != null
                    && description.getTimestamp() != handled()
                    && hasLink(description);
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        card.setVisibility(link ? View.VISIBLE : View.GONE);
    }

    private boolean hasLink(ClipDescription description) {
        if (!description.hasMimeType("text/*")) return false;
        int status = description.getClassificationStatus();
        if (status == ClipDescription.CLASSIFICATION_COMPLETE) {
            return description.getConfidenceScore(
                    TextClassifier.TYPE_URL) >= 0.5f;
        }
        if (status == ClipDescription.CLASSIFICATION_NOT_COMPLETE) {
            // Acabado de copiar: a resposta chega logo a seguir.
            if (++tries < MAX_TRIES) handler.postDelayed(retry, 400);
            return false;
        }
        // Palavras-passe e codigos: nunca se leem.
        if (description.getExtras() != null
                && description.getExtras().getBoolean(
                        ClipDescription.EXTRA_IS_SENSITIVE)) {
            return false;
        }
        if (readLink() != null) return true;
        // Nao ha link: nao voltar a ler o mesmo texto.
        remember(description);
        return false;
    }

    private String readLink() {
        ClipData clip = clipboard.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return null;
        CharSequence text = clip.getItemAt(0).coerceToText(activity);
        return LinkResolver.extractUrl(
                text == null ? null : text.toString());
    }

    private void paste() {
        String url = null;
        try {
            url = readLink();
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        dismiss();
        if (url == null) host.onNoLink();
        else host.onPaste(url);
    }

    /** Nao volta a sugerir este link; o proximo copiado sim. */
    void dismiss() {
        card.setVisibility(View.GONE);
        ClipDescription description = clipboard == null ? null
                : clipboard.getPrimaryClipDescription();
        if (description != null) remember(description);
    }

    private long handled() { return preferences.getLong(HANDLED, -1); }

    private void remember(ClipDescription description) {
        preferences.edit().putLong(HANDLED,
                description.getTimestamp()).apply();
    }
}
