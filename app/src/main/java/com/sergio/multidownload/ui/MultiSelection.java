package com.sergio.multidownload.ui;

import android.view.View;
import android.widget.CheckBox;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.ui.nav.BottomNavController;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Escolher varios itens de uma lista: a linha do titulo da lugar a
 *  contagem e a barra inferior as acoes. */
public final class MultiSelection {

    public interface Host {
        /** Ids no ecra; so esses podem estar escolhidos. */
        List<String> selectable();
        /** O que se pode fazer aos escolhidos agora. */
        List<BottomNavController.Action> actions();
        void onSelectionChanged();
    }

    private final MainActivity activity;
    private final View header;
    private final View bar;
    private final TextView count;
    private final CheckBox all;
    private final Host host;
    private final Set<String> ids = new LinkedHashSet<>();

    /** header: a linha que a barra substitui. */
    public MultiSelection(MainActivity activity, View header, View bar,
                          Host host) {
        this.activity = activity;
        this.header = header;
        this.bar = bar;
        this.host = host;
        count = bar.findViewById(R.id.selection_count);
        all = bar.findViewById(R.id.selection_all);
        all.setOnClickListener(v -> allOrNone());
        bar.findViewById(R.id.selection_close)
                .setOnClickListener(v -> exit());
    }

    public boolean isActive() { return !ids.isEmpty(); }

    public boolean contains(String id) { return ids.contains(id); }

    /** O primeiro escolhido abre a selecao, o ultimo a sair fecha-a. */
    public void toggle(String id) {
        if (!ids.remove(id)) ids.add(id);
        update();
    }

    public void exit() {
        if (!isActive()) return;
        ids.clear();
        update();
    }

    /** A lista mudou: o que saiu do ecra deixa de estar escolhido. */
    public void retainVisible() {
        if (isActive() && ids.retainAll(
                new HashSet<>(host.selectable()))) update();
    }

    private void allOrNone() {
        List<String> visible = host.selectable();
        if (ids.containsAll(visible)) {
            ids.clear();
        } else {
            ids.addAll(visible);
        }
        update();
    }

    private void update() {
        boolean active = isActive();
        bar.setVisibility(active ? View.VISIBLE : View.GONE);
        header.setVisibility(active ? View.GONE : View.VISIBLE);
        if (active) {
            count.setText(activity.getString(
                    R.string.recents_selected_count, ids.size()));
            boolean everything = ids.containsAll(host.selectable());
            all.setChecked(everything);
            all.setText(everything ? R.string.recents_deselect_all
                    : R.string.recents_select_all);
            activity.showSelectionActions(host.actions());
        } else {
            activity.restoreSelectionActions();
        }
        host.onSelectionChanged();
    }
}
