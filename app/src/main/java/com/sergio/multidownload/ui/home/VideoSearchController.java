package com.sergio.multidownload.ui.home;

import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.download.fetch.LinkResolver;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import com.sergio.multidownload.R;

import org.json.JSONObject;

/** Pesquisa de videos no Inicio: enquanto esta aberta, os
 *  resultados ocupam o lugar do cartao do link. */
public final class VideoSearchController {

    public interface Host {
        void showDownloadOptions(String url, String cookies);
        void openVideo(String url);
        void openRecents();
        /** Escreveram um link em vez de uma pesquisa. */
        void onLink(String url);
        void toast(String text);
    }

    private final Activity activity;
    private final Handler handler;
    private final Host host;
    private final VideoSearch search;
    private final VideoAdapter adapter;
    private EditText input;
    private View closeButton;
    private View homeContent;
    private View resultsPanel;
    private TextView status;
    private ListView results;
    private long shownVersion;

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
        search = new VideoSearch(activity, handler,
                new VideoSearch.Listener() {
                    @Override public void onVideo(JSONObject video) {
                        adapter.add(video);
                    }
                    @Override public void onFinished(boolean failed) {
                        finish(failed);
                    }
                });
    }

    public void bind() {
        input = activity.findViewById(R.id.video_search_input);
        closeButton = activity.findViewById(R.id.video_search_close);
        homeContent = activity.findViewById(R.id.home_scroll);
        resultsPanel = activity.findViewById(R.id.video_results_panel);
        status = activity.findViewById(R.id.video_search_status);
        results = activity.findViewById(R.id.video_results);
        results.setAdapter(adapter);
        closeButton.setOnClickListener(v -> close());
        activity.findViewById(R.id.video_search_button)
                .setOnClickListener(v -> submit());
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

    private void submit() {
        String query = input.getText().toString().trim();
        if (query.isEmpty()) {
            host.toast(activity.getString(R.string.video_search_empty));
            return;
        }
        hideKeyboard();
        String url = LinkResolver.extractUrl(query);
        if (url != null) {
            close();
            host.onLink(url);
            return;
        }
        status.setVisibility(View.GONE);
        homeContent.setVisibility(View.GONE);
        resultsPanel.setVisibility(View.VISIBLE);
        closeButton.setVisibility(View.VISIBLE);
        adapter.reset(true);
        results.setSelection(0);
        search.start(query);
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
        if (!isOpen()) return;
        hideKeyboard();
        search.cancel();
        handler.removeCallbacks(downloadTick);
        adapter.reset(false);
        resultsPanel.setVisibility(View.GONE);
        closeButton.setVisibility(View.GONE);
        homeContent.setVisibility(View.VISIBLE);
    }

    public void destroy() {
        search.cancel();
        handler.removeCallbacks(downloadTick);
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
