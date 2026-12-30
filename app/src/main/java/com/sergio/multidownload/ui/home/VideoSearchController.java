package com.sergio.multidownload.ui.home;

import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.download.fetch.LinkResolver;
import com.sergio.multidownload.download.fetch.VideoLister;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.widget.AutoCompleteTextView;
import android.widget.ImageButton;
import android.widget.ListView;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.download.fetch.LinkPrefetch;

import org.json.JSONObject;

/** Campo unico do Inicio: texto pesquisa videos, um link vai
 *  para o download. Com a pesquisa aberta, os resultados ocupam
 *  o resto do ecra. */
public final class VideoSearchController {

    public interface Host {
        void showDownloadOptions(String url, String cookies);
        void openVideo(String url);
        void openRecents();
        /** Escreveram um link em vez de uma pesquisa. */
        void onLink();
        void onPaste(String url);
        boolean isHomeVisible();
        void toast(String text);
    }

    private final Activity activity;
    private final Handler handler;
    private final Host host;
    private final VideoLister search;
    private final VideoAdapter adapter;
    private final ClipboardLink clipboard;
    private HomeSuggestions suggestions;
    private AutoCompleteTextView input;
    private View closeButton;
    private ImageButton submitButton;
    private View homeContent;
    private View resultsPanel;
    private TextView status;
    private ListView results;
    private long shownVersion;
    private final Runnable prefetch = this::prefetchLink;

    public VideoSearchController(Activity activity, Handler handler,
                                 Host host) {
        this.activity = activity;
        this.handler = handler;
        this.host = host;
        adapter = new VideoAdapter(activity, new VideoAdapter.Host() {
            @Override public void openVideo(String url) {
                host.openVideo(url);
            }
            @Override public void download(String url) {
                host.showDownloadOptions(url,
                        CookieManager.getInstance().getCookie(url));
            }
            @Override public void openRecents() {
                host.openRecents();
            }
        });
        clipboard = new ClipboardLink(activity, handler,
                new ClipboardLink.Host() {
                    @Override public boolean isHomeVisible() {
                        return host.isHomeVisible();
                    }
                    @Override public void onLink(String url,
                                                 boolean isNew) {
                        suggestions.setLink(url);
                        if (isNew) LinkPrefetch.prepare(activity, url);
                        // Link novo: a sugestao abre logo, sem
                        // esperar por um toque no campo.
                        if (isNew && input.length() == 0) {
                            input.requestFocus();
                            suggest();
                        }
                    }
                });
        search = new VideoLister(activity, handler,
                new VideoLister.Listener() {
                    @Override public void onVideo(JSONObject video) {
                        adapter.add(video);
                    }
                    @Override public void onFinished(boolean failed) {
                        finish(failed);
                    }
                });
    }

    public void bind(SharedPreferences preferences) {
        clipboard.bind(preferences);
        input = activity.findViewById(R.id.video_search_input);
        // So aqui: antes do onCreate a Activity ainda nao tem
        // LayoutInflater.
        suggestions = new HomeSuggestions(activity);
        input.setAdapter(suggestions);
        input.setOnClickListener(v -> suggest());
        input.setOnFocusChangeListener((v, focused) -> {
            if (focused) suggest();
        });
        input.setOnItemClickListener((parent, view, position, id) -> {
            HomeSuggestions.Row row = suggestions.chosen();
            if (row != null && row.kind != HomeSuggestions.Kind.LINK) {
                submit();
                return;
            }
            suggestions.close();
            clipboard.markUsed();
            suggestions.setLink(null);
            host.onPaste(input.getText().toString());
        });
        closeButton = activity.findViewById(R.id.video_search_close);
        homeContent = activity.findViewById(R.id.home_scroll);
        resultsPanel = activity.findViewById(R.id.video_results_panel);
        status = activity.findViewById(R.id.video_search_status);
        results = activity.findViewById(R.id.video_results);
        results.setAdapter(adapter);
        closeButton.setOnClickListener(v -> close());
        submitButton = activity.findViewById(R.id.video_search_button);
        submitButton.setOnClickListener(v -> submit());
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,
                    int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s,
                    int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                refreshButtons();
                suggestions.open(s);
                // So quando param de escrever.
                handler.removeCallbacks(prefetch);
                handler.postDelayed(prefetch, 300);
            }
        });
        input.setOnEditorActionListener((v, actionId, event) -> {
            // O Enter fisico chega duas vezes (premir e largar).
            if (event == null || event.getAction()
                    == android.view.KeyEvent.ACTION_DOWN) submit();
            return true;
        });
    }

    public boolean isOpen() {
        return resultsPanel != null
                && resultsPanel.getVisibility() == View.VISIBLE;
    }

    private void prefetchLink() {
        String link = LinkResolver.extractUrl(
                input.getText().toString());
        if (link != null) LinkPrefetch.prepare(activity, link);
    }

    /** Lupa para pesquisar, seta de descarregar para um link. */
    private void refreshButtons() {
        boolean link = LinkResolver.extractUrl(
                input.getText().toString()) != null;
        submitButton.setImageResource(link
                ? R.drawable.ic_download : R.drawable.ic_search);
        submitButton.setContentDescription(activity.getString(
                link ? R.string.download : R.string.music_search));
        closeButton.setVisibility(input.length() > 0 || isOpen()
                ? View.VISIBLE : View.GONE);
    }

    /** Ao tocar no campo; ao escrever, o autocomplete trata. */
    private void suggest() {
        if (input.isAttachedToWindow() && host.isHomeVisible()
                && suggestions.open(input.getText())) {
            input.showDropDown();
        }
    }

    public void checkClipboard() { clipboard.check(); }

    private void submit() {
        suggestions.close();
        input.dismissDropDown();
        String query = input.getText().toString().trim();
        if (query.isEmpty()) {
            host.toast(activity.getString(R.string.video_search_empty));
            return;
        }
        hideKeyboard();
        if (LinkResolver.extractUrl(query) != null) {
            closeResults();
            host.onLink();
            return;
        }
        suggestions.addRecent(query);
        status.setVisibility(View.GONE);
        homeContent.setVisibility(View.GONE);
        resultsPanel.setVisibility(View.VISIBLE);
        refreshButtons();
        adapter.reset(true);
        results.setSelection(0);
        search.search(query);
        shownVersion = -1;
        handler.removeCallbacks(downloadTick);
        handler.post(downloadTick);
    }

    private void finish(boolean failed) {
        adapter.finishLoading();
        // Uma falha a meio nao apaga o que ja apareceu.
        if (adapter.hasVideos()) return;
        status.setText(failed ? R.string.video_search_failed
                : R.string.video_search_none);
        status.setVisibility(View.VISIBLE);
    }

    /** Volta ao Inicio normal, com o campo limpo. */
    public void close() {
        if (input == null) return;
        input.setText("");
        suggestions.close();
        closeResults();
    }

    /** Fecha so os resultados: o texto do campo fica. */
    public void closeResults() {
        if (!isOpen()) return;
        hideKeyboard();
        search.cancel();
        handler.removeCallbacks(downloadTick);
        adapter.reset(false);
        resultsPanel.setVisibility(View.GONE);
        homeContent.setVisibility(View.VISIBLE);
        refreshButtons();
    }

    public void destroy() {
        clipboard.destroy();
        if (suggestions != null) suggestions.destroy();
        search.cancel();
        handler.removeCallbacks(downloadTick);
        handler.removeCallbacks(prefetch);
    }

    // Estado dos downloads nos botoes; so le o registo quando
    // houve alguma escrita desde a ultima vez.
    private final Runnable downloadTick = new Runnable() {
        @Override
        public void run() {
            long version = DownloadStore.version();
            if (version != shownVersion) {
                shownVersion = version;
                adapter.updateDownloads(
                        DownloadStore.read(activity), results);
            }
            handler.postDelayed(this, 500);
        }
    };

    private void hideKeyboard() {
        InputMethodManager keyboard = (InputMethodManager)
                activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null) {
            keyboard.hideSoftInputFromWindow(
                    input.getWindowToken(), 0);
        }
        input.clearFocus();
    }
}
