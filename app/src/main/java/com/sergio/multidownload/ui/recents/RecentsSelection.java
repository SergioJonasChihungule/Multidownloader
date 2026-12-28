package com.sergio.multidownload.ui.recents;

import android.app.Activity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.data.DownloadStore;

/** Selecao multipla dos Recentes (longo toque): estado,
 *  barra de contagem e funcoes na barra inferior. Extraido
 *  de RecentsController sem mudar comportamento. */
public final class RecentsSelection {

    public interface Host {
        void showSelectionNav(Runnable onDelete, Runnable onRemove,
                              Runnable onShare, Runnable onLock,
                              boolean onlyRemove);
        void restoreBottomNav();
        LinearLayout bottomNav();
        boolean isMissing(org.json.JSONObject item);
        /** Escondido pela pesquisa nao se pode selecionar. */
        boolean isShown(org.json.JSONObject item);
        void invalidateAndRefresh();
        void deleteSelected();
        void removeSelected();
        void shareSelected();
        void lockSelected();
    }

    private final Activity activity;
    private final Host host;
    // So terminados; as funcoes Eliminar/Remover/Partilhar/
    // Trancar vivem na barra de navegacao inferior, nao em
    // botoes na barra de selecao (essa fica com a contagem e
    // Selecionar tudo; sair da selecao e por voltar ou
    // desmarcar tudo). Selecao so de audios nao mostra
    // Trancar (so videos vao para o Cofre); mista mantem.
    private boolean mode;
    private final java.util.Set<Long> selectedIds =
            new java.util.LinkedHashSet<>();
    private View bar;
    private TextView count;
    private android.widget.CheckBox allCheck;
    private Boolean lastOnlyRemove;
    private Boolean lastHasVideo;

    public RecentsSelection(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    public void bind(View bar, TextView count,
                     android.widget.CheckBox allCheck) {
        this.bar = bar;
        this.count = count;
        this.allCheck = allCheck;
        if (allCheck != null) {
            allCheck.setOnClickListener(v -> selectAllOrNone());
        }
    }

    public boolean isMode() { return mode; }

    public void setMode(boolean mode) { this.mode = mode; }

    /** Conjunto vivo dos selecionados (uso interno dos
     *  Recentes: renderizacao e acoes). */
    public java.util.Set<Long> ids() { return selectedIds; }

    public Boolean lastOnlyRemove() { return lastOnlyRemove; }

    public Boolean lastHasVideo() { return lastHasVideo; }

    public void exit() {
        mode = false;
        selectedIds.clear();
        updateBar();
        host.invalidateAndRefresh();
    }

    public void updateBar() {
        // A barra inferior exerce as 4 funcoes durante a
        // selecao; fora dela volta a navegacao normal. Todos
        // os caminhos que ligam/desligam mode passam
        // por aqui (entrar, voltar/desmarcar tudo, esvaziar, acoes,
        // sair dos Recentes, lista vazia).
        if (mode) {
            boolean onlyRemove = onlyRemove();
            boolean hasVideo = hasVideo();
            lastOnlyRemove = onlyRemove;
            lastHasVideo = hasVideo;
            host.showSelectionNav(host::deleteSelected,
                    host::removeSelected, host::shareSelected,
                    host::lockSelected, onlyRemove);
            if (!onlyRemove && !hasVideo) {
                // So audios (nenhum video selecionado): sem
                // Trancar. A MainActivity poe sempre os 4
                // slots e nao e editada aqui; esconde-se o
                // slot do Trancar (3) e os restantes ficam
                // em tercios iguais. Mista com video mantem
                // os 4 (showSelectionNav repoe a visibilidade
                // a cada chamada; sair da selecao restaura a
                // navegacao normal).
                hideLockSlot();
            }
        } else {
            lastOnlyRemove = null;
            lastHasVideo = null;
            host.restoreBottomNav();
        }
        if (bar == null) return;
        bar.setVisibility(mode
                ? View.VISIBLE : View.GONE);
        if (count != null) {
            count.setText(activity.getString(
                    R.string.recents_selected_count,
                    selectedIds.size()));
        }
        if (allCheck != null && mode) {
            java.util.Set<Long> selectable = selectableIds();
            boolean all = !selectable.isEmpty()
                    && selectedIds.containsAll(selectable);
            allCheck.setChecked(all);
        }
    }

    private void hideLockSlot() {
        if (host.bottomNav() != null
                && host.bottomNav().getChildCount() > 3) {
            host.bottomNav().getChildAt(3)
                    .setVisibility(View.GONE);
            host.bottomNav().bringToFront();
        }
    }

    /** Algum selecionado e video (vai para o Cofre)? Selecao
     *  so de audios nao tem Trancar; mista com video mantem. */
    public boolean hasVideo() {
        for (org.json.JSONObject item : selectedItems()) {
            if (RecentsStatusText.isVideoRecent(item)) return true;
        }
        return false;
    }

    /** Ids selecionaveis: terminados, como o longo toque e as
     *  caixas de selecao dos cartoes. */
    private java.util.Set<Long> selectableIds() {
        java.util.Set<Long> ids = new java.util.LinkedHashSet<>();
        org.json.JSONArray all = DownloadStore.read(activity);
        for (int i = 0; i < all.length(); i++) {
            org.json.JSONObject item = all.optJSONObject(i);
            if (item != null && RecentsStatusText.isFinishedStatus(
                    item.optString("status", ""))
                    && host.isShown(item)) {
                ids.add(item.optLong("id"));
            }
        }
        return ids;
    }

    /** Selecionar tudo no modo selecao (terminados); com tudo
     *  ja selecionado, desmarcar a caixa desmarca tudo e sai. */
    private void selectAllOrNone() {
        if (!mode) return;
        java.util.Set<Long> selectable = selectableIds();
        if (selectable.isEmpty()) return;
        if (selectedIds.containsAll(selectable)) {
            exit();
            return;
        }
        selectedIds.addAll(selectable);
        updateBar();
        host.invalidateAndRefresh();
    }

    public void toggle(long itemId) {
        if (!selectedIds.remove(itemId)) selectedIds.add(itemId);
        if (selectedIds.isEmpty()) {
            exit();
            return;
        }
        updateBar();
        host.invalidateAndRefresh();
    }

    /** Indisponivel: Guardado mas ficheiro eliminado, ou
     *  Falhou/Cancelado (nunca houve ficheiro). Para estes,
     *  Eliminar/Partilhar/Trancar nao fazem sentido. */
    public boolean isUnavailable(org.json.JSONObject item) {
        String status = item.optString("status", "");
        if (status.startsWith("Guardado")) return host.isMissing(item);
        return status.startsWith("Falhou")
                || status.startsWith("Cancelado");
    }

    /** Todos os selecionados indisponiveis/eliminados: a
     *  barra fica so com Remover. Selecao mista mantem as
     *  opcoes para os disponiveis. */
    public boolean onlyRemove() {
        java.util.List<org.json.JSONObject> items =
                selectedItems();
        if (items.isEmpty()) return false;
        for (org.json.JSONObject item : items) {
            if (!isUnavailable(item)) return false;
        }
        return true;
    }

    /** Itens frescos selecionados, pela ordem dos Recentes. */
    public java.util.List<org.json.JSONObject> selectedItems() {
        java.util.List<org.json.JSONObject> out =
                new java.util.ArrayList<>();
        org.json.JSONArray all = DownloadStore.read(activity);
        for (int i = 0; i < all.length(); i++) {
            org.json.JSONObject item = all.optJSONObject(i);
            if (item != null
                    && selectedIds.contains(item.optLong("id"))) {
                out.add(item);
            }
        }
        return out;
    }
}
