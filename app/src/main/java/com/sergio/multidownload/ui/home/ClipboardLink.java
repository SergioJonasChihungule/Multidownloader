package com.sergio.multidownload.ui.home;

import com.sergio.multidownload.download.engine.ErrorReport;
import com.sergio.multidownload.download.fetch.LinkResolver;
import com.sergio.multidownload.download.fetch.VideoLinks;
import com.sergio.multidownload.utils.Quiet;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.view.textclassifier.TextClassifier;

/** Link de video que esteja na area de transferencia, para o campo do
 *  Inicio o sugerir.
 *
 *  Ler o texto copiado mostra o aviso «colou da area de
 *  transferencia» do Android. Por isso pergunta-se primeiro ao
 *  sistema, que ja classificou o texto, se e um link, e so nesse
 *  caso se le (uma vez por copia). */
final class ClipboardLink {

    interface Host {
        /** So se procura com o Inicio a vista. */
        boolean isHomeVisible();
        /** Link por usar, ou null se nao houver. isNew: acabado
         *  de encontrar. */
        void onLink(String url, boolean isNew);
    }

    private static final String HANDLED = "clipboard_handled";
    private static final int MAX_TRIES = 6;

    private final Context context;
    private final Handler handler;
    private final Host host;
    private final ClipboardManager.OnPrimaryClipChangedListener
            changed = this::check;
    private final Runnable inspect = this::inspect;
    private ClipboardManager clipboard;
    private SharedPreferences preferences;
    private int tries;
    // Ultima copia lida e o link que tinha (ou null).
    private long readStamp = -1;
    private String readLink;

    ClipboardLink(Context context, Handler handler, Host host) {
        this.context = context;
        this.handler = handler;
        this.host = host;
    }

    void bind(SharedPreferences preferences) {
        this.preferences = preferences;
        clipboard = (ClipboardManager)
                context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.addPrimaryClipChangedListener(changed);
        }
    }

    void destroy() {
        handler.removeCallbacks(inspect);
        if (clipboard != null) {
            clipboard.removePrimaryClipChangedListener(changed);
        }
    }

    /** Chamar quando a janela ganha foco (antes disso o Android
     *  nao mostra a area de transferencia) e ao voltar ao Inicio. */
    void check() {
        if (clipboard == null) return;
        tries = 0;
        handler.removeCallbacks(inspect);
        handler.post(inspect);
    }

    /** O link ja foi usado: so se volta a sugerir o proximo. */
    void markUsed() {
        preferences.edit().putLong(HANDLED, readStamp).apply();
    }

    private void inspect() {
        if (!host.isHomeVisible()) return;
        String link = null;
        boolean isNew = false;
        try {
            ClipDescription description =
                    clipboard.getPrimaryClipDescription();
            if (description != null && description.getTimestamp()
                    != preferences.getLong(HANDLED, -1)) {
                if (description.getTimestamp() != readStamp
                        && mayHaveLink(description)) {
                    readLink = read();
                    readStamp = description.getTimestamp();
                    isNew = readLink != null;
                }
                if (description.getTimestamp() == readStamp) {
                    link = readLink;
                }
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        host.onLink(link, isNew);
    }

    private boolean mayHaveLink(ClipDescription description) {
        if (!description.hasMimeType("text/*")) return false;
        if (description.getLabel() != null
                && ErrorReport.CLIP_LABEL.contentEquals(
                        description.getLabel())) return false;
        int status = description.getClassificationStatus();
        if (status == ClipDescription.CLASSIFICATION_COMPLETE) {
            return description.getConfidenceScore(
                    TextClassifier.TYPE_URL) >= 0.5f;
        }
        if (status == ClipDescription.CLASSIFICATION_NOT_COMPLETE) {
            // Acabado de copiar: a resposta chega logo a seguir.
            if (++tries < MAX_TRIES) handler.postDelayed(inspect, 400);
            return false;
        }
        // Por classificar: textos com mais de 400 caracteres, como
        // alguns links do Facebook. Le-se, exceto palavras-passe e
        // codigos.
        return description.getExtras() == null
                || !description.getExtras().getBoolean(
                        ClipDescription.EXTRA_IS_SENSITIVE);
    }

    private String read() {
        ClipData clip = clipboard.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return null;
        CharSequence text = clip.getItemAt(0).coerceToText(context);
        String url = LinkResolver.extractUrl(
                text == null ? null : text.toString());
        // So se sugere o que e de certeza um video ou playlist.
        VideoLinks.Kind kind = VideoLinks.check(url);
        return kind == VideoLinks.Kind.VIDEO
                || kind == VideoLinks.Kind.PLAYLIST ? url : null;
    }
}
