package com.sergio.multidownload.ui.home;

import android.content.Context;
import android.widget.ArrayAdapter;
import android.widget.Filter;

import com.sergio.multidownload.R;

import java.util.Locale;

/** Autocomplete do campo do Inicio: o link copiado, com o campo
 *  vazio ou enquanto o que se escreve fizer parte dele. */
final class LinkSuggestions extends ArrayAdapter<String> {
    private volatile String link;

    LinkSuggestions(Context context) {
        super(context, R.layout.item_link_suggestion);
    }

    void setLink(String link) {
        this.link = link;
        if (link == null) clear();
    }

    /** Prepara a lista para o campo vazio; false se nao ha link. */
    boolean showLink() {
        show(link);
        return link != null;
    }

    private void show(String value) {
        clear();
        if (value != null) add(value);
    }

    static boolean matches(String link, CharSequence typed) {
        if (link == null || typed == null) return false;
        String text = typed.toString().trim()
                .toLowerCase(Locale.ROOT);
        String target = link.toLowerCase(Locale.ROOT);
        return !text.isEmpty() && !target.equals(text)
                && target.contains(text);
    }

    private final Filter filter = new Filter() {
        @Override
        protected FilterResults performFiltering(CharSequence typed) {
            String current = link;
            FilterResults results = new FilterResults();
            if (matches(current, typed)) {
                results.values = current;
                results.count = 1;
            }
            return results;
        }

        @Override
        protected void publishResults(CharSequence typed,
                                      FilterResults results) {
            show((String) results.values);
        }
    };

    @Override public Filter getFilter() { return filter; }
}
