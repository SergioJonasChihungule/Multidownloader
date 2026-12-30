package com.sergio.multidownload.ui.home;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Filter;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.data.AppSettings;
import com.sergio.multidownload.music.MusicLibrary;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Autocomplete do campo do Inicio: o link copiado, as pesquisas
 *  recentes e o que o YouTube sugere para o que se escreve. */
final class HomeSuggestions extends ArrayAdapter<HomeSuggestions.Row> {
    enum Kind { LINK, RECENT, SUGGESTED }

    static final class Row {
        final Kind kind;
        final String text;

        Row(Kind kind, String text) {
            this.kind = kind;
            this.text = text;
        }

        /** O que fica escrito no campo ao escolher. */
        @Override public String toString() { return text; }
    }

    /** Com o campo vazio so ha recentes; a escrever partilham o
     *  espaco com as sugestoes. */
    private static final int MAX_RECENT = 8;
    private static final int MAX_RECENT_TYPING = 3;
    private static final int MAX_ROWS = 9;

    private final AppSettings settings;
    private final YouTubeSuggest youtube =
            new YouTubeSuggest(this::refresh);
    private volatile String link;
    private volatile List<String> recent;
    // Depois de pesquisar, uma sugestao atrasada nao volta a abrir a
    // lista por cima dos resultados.
    private volatile boolean active;
    private String typed = "";
    private Row chosen;

    HomeSuggestions(Context context) {
        super(context, R.layout.item_suggestion, R.id.suggestion_text);
        settings = new AppSettings(context);
        recent = SearchHistory.all(context);
    }

    void setLink(String link) {
        this.link = link;
        refresh();
    }

    void addRecent(String query) {
        SearchHistory.add(getContext(), query);
        recent = SearchHistory.all(getContext());
    }

    /** O campo mudou, ou tocaram nele: prepara a lista. Devolve se
     *  ha alguma coisa a mostrar. */
    boolean open(CharSequence text) {
        active = true;
        typed = clean(text);
        // Podem ter sido limpas nas Definicoes.
        recent = SearchHistory.all(getContext());
        if (settings.suggestions()) {
            youtube.ask(typed);
        } else {
            youtube.cancel();
        }
        refresh();
        return getCount() > 0;
    }

    void close() {
        active = false;
        youtube.cancel();
        clear();
    }

    /** A linha em que tocaram. Ao passar para o campo o texto dela
     *  muda a lista, por isso ja nao se encontra pela posicao. */
    Row chosen() { return chosen; }

    void destroy() { youtube.close(); }

    private void refresh() { show(find(typed)); }

    private void show(List<Row> rows) {
        setNotifyOnChange(false);
        clear();
        addAll(rows);
        notifyDataSetChanged();
    }

    private List<Row> find(String text) {
        return active ? rows(text, link, recent, settings.suggestions()
                ? youtube.of(text) : Collections.emptyList())
                : Collections.emptyList();
    }

    private static String clean(CharSequence text) {
        return text == null ? "" : text.toString().trim();
    }

    static List<Row> rows(String text, String link,
                          List<String> recent, List<String> suggested) {
        List<Row> rows = new ArrayList<>();
        if (matches(link, text)) rows.add(new Row(Kind.LINK, link));
        int left = text.isEmpty() ? MAX_RECENT : MAX_RECENT_TYPING;
        String plain = MusicLibrary.plain(text);
        for (String query : recent) {
            if (left == 0) break;
            if (query.equalsIgnoreCase(text)
                    || !MusicLibrary.plain(query).contains(plain)) {
                continue;
            }
            rows.add(new Row(Kind.RECENT, query));
            left--;
        }
        for (String query : suggested) {
            if (rows.size() == MAX_ROWS) break;
            boolean repeated = query.equalsIgnoreCase(text);
            for (Row row : rows) {
                repeated |= query.equalsIgnoreCase(row.text);
            }
            if (!repeated) rows.add(new Row(Kind.SUGGESTED, query));
        }
        return rows;
    }

    static boolean matches(String link, CharSequence typed) {
        if (link == null) return false;
        String text = clean(typed).toLowerCase(Locale.ROOT);
        String target = link.toLowerCase(Locale.ROOT);
        return !target.equals(text) && target.contains(text);
    }

    @Override
    public View getView(int position, View reused, ViewGroup parent) {
        View view = reused != null ? reused
                : LayoutInflater.from(getContext()).inflate(
                        R.layout.item_suggestion, parent, false);
        Row row = getItem(position);
        TextView text = view.findViewById(R.id.suggestion_text);
        text.setText(row.text);
        text.setCompoundDrawablesRelativeWithIntrinsicBounds(
                row.kind == Kind.LINK ? R.drawable.ic_link
                        : row.kind == Kind.RECENT ? R.drawable.ic_history
                        : R.drawable.ic_search, 0, 0, 0);
        View remove = view.findViewById(R.id.suggestion_remove);
        remove.setVisibility(row.kind == Kind.RECENT
                ? View.VISIBLE : View.GONE);
        remove.setContentDescription(getContext().getString(
                R.string.search_recent_remove, row.text));
        remove.setOnClickListener(v -> {
            SearchHistory.remove(getContext(), row.text);
            recent = SearchHistory.all(getContext());
            refresh();
        });
        return view;
    }

    private final Filter filter = new Filter() {
        @Override
        public CharSequence convertResultToString(Object row) {
            chosen = (Row) row;
            return super.convertResultToString(row);
        }

        @Override
        protected FilterResults performFiltering(CharSequence text) {
            List<Row> rows = find(clean(text));
            FilterResults results = new FilterResults();
            results.values = rows;
            results.count = rows.size();
            return results;
        }

        @Override
        protected void publishResults(CharSequence text,
                                      FilterResults results) {
            // Entretanto pode ter chegado a resposta do YouTube.
            if (clean(text).equals(typed)) refresh();
        }
    };

    @Override public Filter getFilter() { return filter; }
}
