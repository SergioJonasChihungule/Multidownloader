package com.sergio.multidownload.ui.recents;

import android.app.Activity;
import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.download.fetch.LinkResolver;

import org.json.JSONObject;

import java.text.Normalizer;
import java.util.Locale;

/** Pesquisa dos Recentes (titulo ou site) com filtro de video e
 *  audio. */
final class RecentsFilter {
    static final int ALL = 0;
    static final int VIDEO = 1;
    static final int AUDIO = 2;

    private final Activity activity;
    private final Runnable changed;
    private View bar;
    private EditText input;
    private View clear;
    private TextView[] types;
    private String query = "";
    private int type = ALL;

    RecentsFilter(Activity activity, Runnable changed) {
        this.activity = activity;
        this.changed = changed;
    }

    void bind() {
        bar = activity.findViewById(R.id.recents_filter);
        input = activity.findViewById(R.id.recents_search);
        clear = activity.findViewById(R.id.recents_search_clear);
        types = new TextView[]{
                activity.findViewById(R.id.recents_type_all),
                activity.findViewById(R.id.recents_type_video),
                activity.findViewById(R.id.recents_type_audio)};
        for (int i = 0; i < types.length; i++) {
            final int index = i;
            types[i].setOnClickListener(v -> {
                if (type == index) return;
                type = index;
                refreshTypes();
                changed.run();
            });
        }
        clear.setOnClickListener(v -> input.setText(""));
        input.setOnEditorActionListener((v, actionId, event) -> {
            hideKeyboard();
            return true;
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,
                    int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s,
                    int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                clear.setVisibility(s.length() > 0
                        ? View.VISIBLE : View.GONE);
                String next = plain(s.toString());
                if (next.equals(query)) return;
                query = next;
                changed.run();
            }
        });
        refreshTypes();
    }

    private void refreshTypes() {
        for (int i = 0; i < types.length; i++) {
            boolean on = i == type;
            types[i].setSelected(on);
            types[i].setBackgroundResource(on
                    ? R.drawable.bg_button_primary
                    : R.drawable.bg_input);
            types[i].setTextColor(activity.getColor(on
                    ? R.color.on_primary : R.color.text_primary));
        }
    }

    /** Sem downloads nao ha o que procurar. */
    void setAvailable(boolean available) {
        bar.setVisibility(available ? View.VISIBLE : View.GONE);
    }

    boolean isActive() { return type != ALL || !query.isEmpty(); }

    /** Volta a mostrar tudo; false se ja mostrava. */
    boolean reset() {
        if (input == null || !isActive()) return false;
        type = ALL;
        refreshTypes();
        // O texto avisa sozinho quando muda.
        if (query.isEmpty()) changed.run();
        input.setText("");
        hideKeyboard();
        return true;
    }

    boolean accepts(JSONObject item) {
        return matches(item, query, type);
    }

    /** query ja sem acentos nem maiusculas; todas as palavras tem
     *  de aparecer, por qualquer ordem. */
    static boolean matches(JSONObject item, String query, int type) {
        if (type != ALL
                && RecentsPlayer.isAudio(item) != (type == AUDIO)) {
            return false;
        }
        if (query.isEmpty()) return true;
        String url = item.optString("url");
        String text = plain(item.optString("title") + " "
                + LinkResolver.platformName(url) + " "
                + LinkResolver.hostOf(url));
        for (String word : query.split(" ")) {
            if (!text.contains(word)) return false;
        }
        return true;
    }

    static String plain(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .trim().replaceAll("\\s+", " ");
    }

    void hideKeyboard() {
        InputMethodManager keyboard = (InputMethodManager)
                activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) {
            keyboard.hideSoftInputFromWindow(
                    input.getWindowToken(), 0);
        }
        input.clearFocus();
    }
}
