package com.sergio.multidownload.ui.vault;

import android.app.Activity;
import android.view.View;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.data.models.PickItem;
import com.sergio.multidownload.utils.vault.VaultDates;
import com.sergio.multidownload.utils.vault.VaultNames;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Grelha do picker de imagens SEPARADA POR DATAS (como os
 * videos): cabecalho Hoje/Ontem/data com selecao do grupo
 * e linhas recicladas de 4 celulas, placeholder imediato
 * em cada celula (reciclada nunca mostra a anterior),
 * capa amostrada em fundo com cache, checkbox limpo sem
 * fundo cinza sobre a imagem.
 */
public final class PickImageAdapter extends BaseAdapter {
    public interface Host {
        void loadThumb(ImageView view, PickItem item);
        void updatePickButton();
    }

    private final Activity activity;
    private final Host host;
    private final List<Object> rows = new ArrayList<>();

    public PickImageAdapter(Activity activity, Host host,

            List<PickItem> items) {

        this.activity = activity;

        this.host = host;
        Map<String, List<PickItem>> groups =
                new LinkedHashMap<>();
        for (PickItem item : items) {
            groups.computeIfAbsent(VaultDates.dayLabel(activity, item.dateMs),
                    k -> new ArrayList<>()).add(item);
        }
        for (Map.Entry<String, List<PickItem>> group
                : groups.entrySet()) {
            rows.add(group);
            List<PickItem> members = group.getValue();
            for (int i = 0; i < members.size(); i += 4) {
                rows.add(new ArrayList<>(members.subList(i,
                        Math.min(i + 4, members.size()))));
            }
        }
    }

    @Override public int getCount() { return rows.size(); }
    @Override public Object getItem(int pos) {
        return rows.get(pos);
    }
    @Override public long getItemId(int pos) { return pos; }
    @Override public int getViewTypeCount() { return 2; }
    @Override public int getItemViewType(int pos) {
        return rows.get(pos) instanceof Map.Entry ? 0 : 1;
    }
    @Override public boolean isEnabled(int pos) {
        return false; // cliques nas celulas/cabecalho
    }

    @Override
    @SuppressWarnings("unchecked")
    public View getView(int pos, View convertView,
                        android.view.ViewGroup parent) {
        Object row = rows.get(pos);
        if (row instanceof Map.Entry) {
            Map.Entry<String, List<PickItem>> group =
                    (Map.Entry<String, List<PickItem>>) row;
            View header = convertView;
            if (header == null) {
                header = activity.getLayoutInflater().inflate(
                        R.layout.item_vault_date, parent,
                        false);
            }
            ((TextView) header.findViewById(
                    R.id.vault_date_label))
                    .setText(group.getKey());
            CheckBox groupCheck = header.findViewById(
                    R.id.vault_date_check);
            boolean all = !group.getValue().isEmpty();
            for (PickItem member : group.getValue()) {
                if (!member.selected) { all = false; break; }
            }
            groupCheck.setOnCheckedChangeListener(null);
            groupCheck.setChecked(all);
            groupCheck.setOnCheckedChangeListener(
                    (b, checked) -> {
                        for (PickItem member
                                : group.getValue()) {
                            member.selected = checked;
                        }
                        host.updatePickButton();
                        notifyDataSetChanged();
                    });
            return header;
        }
        List<PickItem> cells = (List<PickItem>) row;
        LinearLayout line;
        if (convertView instanceof LinearLayout
                && ((LinearLayout) convertView)
                        .getChildCount() == 4) {
            line = (LinearLayout) convertView;
        } else {
            line = new LinearLayout(activity);
            line.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < 4; i++) {
                View cell = activity.getLayoutInflater()
                        .inflate(R.layout.item_vault_image,
                                line, false);
                cell.setLayoutParams(
                        new LinearLayout.LayoutParams(0,
                                android.view.ViewGroup
                                        .LayoutParams
                                        .WRAP_CONTENT, 1f));
                line.addView(cell);
            }
        }
        for (int i = 0; i < 4; i++) {
            View cell = line.getChildAt(i);
            if (i >= cells.size()) {
                cell.setVisibility(View.INVISIBLE);
                cell.setOnClickListener(null);
                continue;
            }
            cell.setVisibility(View.VISIBLE);
            bindPickCell(cell, cells.get(i));
        }
        return line;
    }

    private void bindPickCell(View cell, PickItem item) {
        ImageView thumb = cell.findViewById(
                R.id.vault_image_thumb);
        // Placeholder ja, antes de qualquer trabalho.
        VaultCover.coverPlaceholder(activity, thumb, true);
        host.loadThumb(thumb, item);
        ((TextView) cell.findViewById(R.id.vault_image_name))
                .setText(VaultNames.stripExtension(item.name));
        CheckBox check = cell.findViewById(
                R.id.vault_image_check);
        check.setVisibility(View.VISIBLE);
        check.setOnCheckedChangeListener(null);
        check.setChecked(item.selected);
        check.setOnCheckedChangeListener((b, checked) -> {
            item.selected = checked;
            host.updatePickButton();
            notifyDataSetChanged();
        });
        item.check = check;
        cell.setOnClickListener(v -> {
            item.selected = !item.selected;
            host.updatePickButton();
            notifyDataSetChanged();
        });
    }
}
