package com.sergio.multidownload.ui.vault;

import com.sergio.multidownload.utils.FormatUtils;

import android.app.Activity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.utils.vault.VaultNames;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Lista do Cofre (videos em lista, imagens em grelha de 4)
 * e selecao multipla com barra inferior Eliminar |
 * Restaurar | Partilhar. Sessao/acoes vem do host.
 */
public final class VaultListController {
    public interface Host {
        JSONArray index();
        boolean imagesTab();
        boolean pinPresent();
        boolean selectionBusy();
        boolean moving();
        boolean returningEmpty();
        void play(JSONObject item);
        void confirmDelete();
        void restoreSelected();
        void shareSelected();
        void showPicker();
        LinearLayout bottomNav();
        int dp(int value);
        void showSelectionNav(Runnable onDelete,
                              Runnable onRestore);
        void restoreSelectionNav();
    }

    private final Activity activity;
    private final Host host;
    private final VaultThumbLoader thumbLoader;
    private final VaultImageAdapter.Host imageHost;
    private LinearLayout listView;
    private View scrollView;
    private GridView gridView;
    private TextView emptyText;
    private View selectionBar;
    private TextView selectionCount;
    private CheckBox selectionAll;
    private Button importButton;
    private VaultImageAdapter imageAdapter;
    // Selecao multipla (longo toque, videos e imagens): barra
    // inferior vira Eliminar | Restaurar | Partilhar,
    // contagem + checkbox selecionar tudo, voltar/desmarcar sai.
    private boolean selectionMode;
    private final Set<String> selectedIds =
            new java.util.LinkedHashSet<>();
    private String renderedSignature;

    public VaultListController(Activity activity, Host host,
                               VaultThumbLoader thumbLoader) {
        this.activity = activity;
        this.host = host;
        this.thumbLoader = thumbLoader;
        imageHost = new VaultImageAdapter.Host() {
            @Override
            public void loadThumb(ImageView view,
                                  JSONObject item) {
                thumbLoader.loadVaultThumb(view, item);
            }

            @Override public boolean selectionMode() {
                return VaultListController.this.selectionMode;
            }

            @Override public Set<String> selectedIds() {
                return selectedIds;
            }
        };
    }

    public void bindViews(Activity activity) {
        listView = activity.findViewById(R.id.vault_list);
        scrollView = activity.findViewById(R.id.vault_scroll);
        gridView = activity.findViewById(R.id.vault_grid);
        emptyText = activity.findViewById(R.id.vault_empty);
        selectionBar = activity.findViewById(
                R.id.vault_selection_bar);
        selectionCount = activity.findViewById(
                R.id.vault_selection_count);
        importButton = activity.findViewById(
                R.id.vault_import_button);
        selectionAll = activity.findViewById(
                R.id.vault_selection_all);
        if (selectionAll != null) {
            selectionAll.setOnClickListener(
                    v -> selectAllOrNone());
        }
        importButton.setOnClickListener(v -> host.showPicker());
        // GridView: cliques/longos sao do AdapterView, nao das
        // celulas (filhos clicaveis roubavam o longo toque e a
        // selecao parou de funcionar).
        gridView.setLongClickable(true);
        gridView.setOnItemClickListener((parent, view, pos, id) -> {
            List<JSONObject> items = currentItems();
            if (pos < 0 || pos >= items.size()) return;
            JSONObject item = items.get(pos);
            if (selectionMode) {
                toggleSelected(item.optString("id", ""));
            } else {
                host.play(item);
            }
        });
        gridView.setOnItemLongClickListener(
                (parent, view, pos, id) -> {
                    List<JSONObject> items = currentItems();
                    if (pos < 0 || pos >= items.size()) return true;
                    return enterSelection(
                            items.get(pos).optString("id", ""));
                });
    }

    public boolean selectionMode() {
        return selectionMode;
    }

    /** Forca redesenhar na proxima renderList. */
    public void invalidate() {
        renderedSignature = null;
    }

    /** Ao trancar: lista/grelha limpas, assinatura esquecida. */
    public void onLock() {
        renderedSignature = null;
        imageAdapter = null;
        if (listView != null) listView.removeAllViews();
        if (gridView != null) gridView.setAdapter(null);
    }

    /** Itens da aba atual, mais recentes primeiro. */
    public List<JSONObject> currentItems() {
        List<JSONObject> items = new ArrayList<>();
        for (int i = host.index().length() - 1; i >= 0; i--) {
            JSONObject item = host.index().optJSONObject(i);
            if (item == null) continue;
            boolean image = "image".equals(item.optString("type"));
            if (image == host.imagesTab()) items.add(item);
        }
        return items;
    }

    public List<JSONObject> selectedItems() {
        List<JSONObject> out = new ArrayList<>();
        for (JSONObject item : currentItems()) {
            if (selectedIds.contains(item.optString("id"))) {
                out.add(item);
            }
        }
        return out;
    }

    public boolean enterSelection(String id) {
        if (!host.pinPresent() || host.selectionBusy() || host.moving()
                || !host.returningEmpty()) {
            return true; // consome o longo toque na mesma
        }
        selectionMode = true;
        selectedIds.add(id);
        refreshSelectionUi();
        return true;
    }

    public void toggleSelected(String id) {
        if (host.selectionBusy()) {
            refreshSelectionUi();
            return;
        }
        if (!selectedIds.remove(id)) selectedIds.add(id);
        if (selectedIds.isEmpty()) {
            exitSelection();
            return;
        }
        refreshSelectionUi();
    }

    /** Checkbox selecionar/desmarcar tudo (aba atual);
     *  desmarcar tudo sai do modo selecao. Sem Cancelar. */
    public void selectAllOrNone() {
        if (host.selectionBusy()) { refreshSelectionUi(); return; }
        List<JSONObject> items = currentItems();
        boolean all = !items.isEmpty();
        for (JSONObject item : items) {
            if (!selectedIds.contains(item.optString("id"))) {
                all = false; break;
            }
        }
        if (all) { exitSelection(); return; }
        selectionMode = true;
        for (JSONObject item : items) {
            selectedIds.add(item.optString("id"));
        }
        refreshSelectionUi();
    }

    public void exitSelection() {
        if (host.selectionBusy()) return;
        clearSelection();
        refreshSelectionUi();
    }

    /** Limpa a selecao e restaura a navegacao (so se a barra
     *  inferior for do Cofre). Sem redesenhar a lista. */
    public void clearSelection() {
        selectionMode = false;
        selectedIds.clear();
        updateSelectionBar();
    }

    private void updateSelectionBar() {
        if (selectionMode) {
            showVaultSelectionBar();
        } else {
            host.restoreSelectionNav();
        }
        if (selectionBar != null) {
            selectionBar.setVisibility(selectionMode
                    ? View.VISIBLE : View.GONE);
        }
        if (selectionCount != null) {
            selectionCount.setText(activity.getString(
                    R.string.vault_selected_count,
                    selectedIds.size()));
        }
        if (selectionAll != null) {
            List<JSONObject> items = currentItems();
            boolean all = selectionMode && !items.isEmpty();
            for (JSONObject item : items) {
                if (!selectedIds.contains(
                        item.optString("id"))) {
                    all = false; break;
                }
            }
            selectionAll.setChecked(all);
            selectionAll.setText(all
                    ? R.string.recents_deselect_all
                    : R.string.recents_select_all);
        }
        if (importButton != null) {
            importButton.setVisibility(selectionMode
                    ? View.GONE : View.VISIBLE);
        }
    }

    /** Barra inferior da selecao do Cofre: Eliminar |
     *  Restaurar | Partilhar. A MainActivity so conhece
     *  Eliminar|Restaurar (slots 0 e 3, 1/2 escondidos) e nao
     *  e editada aqui: reutilizam-se os slots 0/1/2 com os
     *  mesmos rotulos/icones/cores e esconde-se o 3, o que da
     *  tres tercios iguais. Sair da selecao
     *  (restoreVaultSelectionNav) repoe os 4 separadores. */
    private void showVaultSelectionBar() {
        host.showSelectionNav(host::confirmDelete,
                    host::restoreSelected);
        if (host.bottomNav() == null
                || host.bottomNav().getChildCount() < 4) return;
        configureSelectionSlot(0, R.string.nav_selection_delete,
                R.string.menu_delete, R.drawable.ic_delete,
                R.color.error, host::confirmDelete);
        configureSelectionSlot(1, R.string.nav_selection_restore,
                R.string.vault_restore, R.drawable.ic_restore,
                R.color.nav_selected, host::restoreSelected);
        configureSelectionSlot(2, R.string.nav_selection_share,
                R.string.menu_share, R.drawable.ic_share,
                R.color.nav_unselected, host::shareSelected);
        host.bottomNav().getChildAt(3)
                .setVisibility(View.GONE);
        host.bottomNav().bringToFront();
    }

    private void configureSelectionSlot(int index, int labelRes,
            int descriptionRes, int iconRes, int colorRes,
            Runnable action) {
        View child = host.bottomNav().getChildAt(index);
        if (!(child instanceof TextView)) return;
        TextView item = (TextView) child;
        item.setVisibility(View.VISIBLE);
        item.setText(labelRes);
        item.setContentDescription(
                activity.getString(descriptionRes));
        item.setOnClickListener(v -> action.run());
        int color = activity.getColor(colorRes);
        item.setTextColor(color);
        item.setTypeface(android.graphics.Typeface.DEFAULT);
        item.setTextSize(14);
        android.graphics.drawable.Drawable icon =
                activity.getDrawable(iconRes);
        if (icon != null) {
            icon = icon.mutate();
            icon.setTint(color);
            int size = host.dp(22);
            icon.setBounds(0, 0, size, size);
        }
        item.setCompoundDrawablePadding(host.dp(2));
        item.setCompoundDrawables(null, icon, null, null);
    }

    /** Checkbox no sitio, sem reconstruir a lista/grelha
     *  (a posicao de rolagem fica onde estava). */
    public void refreshSelectionUi() {
        updateSelectionBar();
        if (host.imagesTab()) {
            if (imageAdapter != null) {
                imageAdapter.notifyDataSetChanged();
            }
            return;
        }
        if (listView == null) return;
        for (int i = 0; i < listView.getChildCount(); i++) {
            View row = listView.getChildAt(i);
            Object tag = row.getTag();
            String id = tag instanceof String ? (String) tag : "";
            CheckBox check = row.findViewById(
                    R.id.vault_item_check);
            if (check != null) {
                check.setVisibility(selectionMode
                        ? View.VISIBLE : View.GONE);
                check.setChecked(selectedIds.contains(id));
            }
        }
    }

    /** Videos em lista (como Recentes); imagens em grelha de
     *  4 colunas reciclavel (GridView), placeholder imediato e
     *  capas amostradas fora da UI: rolar nao trava. */
    public void renderList() {
        String signature = (host.imagesTab() ? "img:" : "vid:")
                + host.index().toString();
        if (signature.equals(renderedSignature)
                && (host.imagesTab()
                        ? gridView != null
                                && gridView.getAdapter() != null
                                && gridView.getAdapter().getCount() > 0
                        : listView.getChildCount() > 0)) {
            return;
        }
        renderedSignature = signature;
        List<JSONObject> items = currentItems();
        if (selectionMode) {
            Set<String> present = new HashSet<>();
            for (JSONObject item : items) {
                present.add(item.optString("id"));
            }
            selectedIds.retainAll(present);
            if (selectedIds.isEmpty()) selectionMode = false;
        }
        updateSelectionBar();
        emptyText.setText(host.imagesTab() ? R.string.vault_empty_images
                : R.string.vault_empty_videos);
        emptyText.setVisibility(items.isEmpty()
                ? View.VISIBLE : View.GONE);
        if (host.imagesTab()) {
            if (scrollView != null) {
                scrollView.setVisibility(View.GONE);
            }
            listView.removeAllViews();
            gridView.setVisibility(View.VISIBLE);
            imageAdapter = new VaultImageAdapter(activity,
                        imageHost, items);
            gridView.setAdapter(imageAdapter);
            return;
        }
        gridView.setVisibility(View.GONE);
        gridView.setAdapter(null);
        imageAdapter = null;
        if (scrollView != null) scrollView.setVisibility(View.VISIBLE);
        listView.removeAllViews();
        for (JSONObject item : items) {
            View row = activity.getLayoutInflater().inflate(
                    R.layout.item_vault, listView, false);
            TextView title = row.findViewById(R.id.vault_item_name);
            title.setText(VaultNames.stripExtension(
                    item.optString("name", "video")));
            title.setSelected(true); // marquee como nos Recentes
            long duration = item.optLong("duration", 0);
            ((TextView) row.findViewById(R.id.vault_item_detail))
                    .setText(activity.getString(
                            R.string.vault_video_detail,
                            FormatUtils.formatSize(
                                    item.optLong("size", 0)),
                            duration > 0
                                    ? FormatUtils.formatDuration(duration)
                                    : "--:--"));
            ImageView thumb = row.findViewById(
                    R.id.vault_item_thumb);
            VaultCover.coverPlaceholder(activity, thumb, false);
            thumbLoader.loadVaultThumb(thumb, item);
            String id = item.optString("id", "");
            row.setTag(id);
            CheckBox check = row.findViewById(
                    R.id.vault_item_check);
            check.setVisibility(selectionMode
                    ? View.VISIBLE : View.GONE);
            check.setChecked(selectedIds.contains(id));
            check.setClickable(false);
            check.setFocusable(false);
            title.setClickable(false);
            title.setFocusable(false);
            title.setFocusableInTouchMode(false);
            row.setClickable(true);
            row.setLongClickable(true);
            row.setOnClickListener(v -> {
                if (selectionMode) toggleSelected(id);
                else host.play(item);
            });
            row.setOnLongClickListener(v -> enterSelection(id));
            listView.addView(row);
        }
    }
}
