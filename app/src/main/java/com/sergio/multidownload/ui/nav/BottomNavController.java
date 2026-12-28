package com.sergio.multidownload.ui.nav;

import android.app.Activity;
import android.graphics.Typeface;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.sergio.multidownload.R;

/** Barra de navegacao inferior: separadores normais e modo
 *  selecao dos Recentes/Cofre nos mesmos lugares. Extraido
 *  de MainActivity sem mudar comportamento. */
public final class BottomNavController {

    public interface Host {
        void onNavClicked(int index);
    }

    /** Funcao de um lugar da barra durante uma selecao. */
    public static final class Action {
        final int label;
        final int description;
        final int icon;
        final int color;
        final Runnable run;

        public Action(int label, int description, int icon, int color,
                      Runnable run) {
            this.label = label;
            this.description = description;
            this.icon = icon;
            this.color = color;
            this.run = run;
        }
    }

    private final Activity activity;
    private final Host host;
    private LinearLayout bottomNav;
    private TextView[] navItems;
    private int selectedIndex;
    // Modo selecao: a barra inferior troca os separadores
    // pelas funcoes; sair da selecao restaura a navegacao.
    private boolean selectionActive;
    // Dono da barra de selecao: 1=Recentes, 2=Cofre,
    // 3=Musica/Video. Restaurar
    // so pelo dono (trancar o Cofre nao mata a selecao dos
    // Recentes e vice-versa).
    private int selectionOwner;

    public BottomNavController(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    public void bind(LinearLayout bottomNav, TextView[] navItems) {
        this.bottomNav = bottomNav;
        this.navItems = navItems;
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources()
                .getDisplayMetrics().density);
    }

    public int selected() { return selectedIndex; }

    public void select(int index) {
        selectedIndex = index;
        if (navItems == null || selectionActive) return;
        for (int i = 0; i < navItems.length; i++) {
            // Selecionado em ambar escuro no claro (o amarelo
            // #FFC400 sobre branco era quase invisivel); no
            // escuro continua amarelo vivo (values-night).
            int color = activity.getColor(i == index
                    ? R.color.nav_selected
                    : R.color.nav_unselected);
            navItems[i].setTextColor(color);
            // Icone vetorial tingido com a mesma cor do rotulo.
            int[] navIcons = {R.drawable.ic_home,
                    R.drawable.ic_more_horiz,
                    R.drawable.ic_music_note, R.drawable.ic_menu,
                    R.drawable.ic_video};
            android.graphics.drawable.Drawable icon =
                    activity.getDrawable(navIcons[i]);
            if (icon != null) {
                icon = icon.mutate();
                icon.setTint(color);
                int size = dp(22);
                icon.setBounds(0, 0, size, size);
            }
            navItems[i].setCompoundDrawablePadding(dp(2));
            navItems[i].setCompoundDrawables(null, icon, null, null);
            navItems[i].setTypeface(i == index
                    ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            navItems[i].setTextSize(14);
        }
    }

    /** Barra inferior em modo selecao dos Recentes: os mesmos
     *  4 lugares passam a Eliminar (vermelho)/Remover/Partilhar/
     *  Trancar, sem botoes na barra de selecao. */
    public void showSelectionNav(Runnable onDelete, Runnable onRemove,
                          Runnable onShare, Runnable onLock,
                          boolean onlyRemove) {
        if (navItems == null) return;
        if (selectionActive && selectionOwner != 1) {
            restoreSelectionNav();
        }
        // Nao sair se ja estiver ativa: a composicao da
        // selecao pode mudar (disponiveis <-> so eliminados)
        // e a barra tem de acompanhar sem sair/entrar.
        selectionActive = true;
        selectionOwner = 1;
        int[] labels = {R.string.nav_selection_delete,
                R.string.nav_selection_remove,
                R.string.nav_selection_share,
                R.string.nav_selection_lock};
        int[] descriptions = {R.string.menu_delete,
                R.string.menu_remove, R.string.menu_share,
                R.string.menu_lock_vault};
        Runnable[] actions = {onDelete, onRemove, onShare, onLock};
        // Icones Material padrao (XML), como nas outras apps:
        // lixo/partilha/remover/cadeado, tingidos com a cor do
        // rotulo para lerem no claro e no escuro.
        int[] icons = {R.drawable.ic_delete, R.drawable.ic_remove,
                R.drawable.ic_share, R.drawable.ic_lock};
        int[] colors = {R.color.error, R.color.nav_unselected,
                R.color.nav_unselected, R.color.nav_selected};
        navItems[4].setVisibility(View.GONE);
        for (int i = 0; i < actions.length; i++) {
            // So indisponiveis/eliminados selecionados: a
            // unica opcao e Remover (Eliminar/Partilhar/
            // Trancar escondidos). Mista: as 4, para os
            // disponiveis.
            navItems[i].setVisibility(!onlyRemove || i == 1
                    ? View.VISIBLE : View.GONE);
            final Runnable action = actions[i];
            navItems[i].setText(labels[i]);
            navItems[i].setContentDescription(
                    activity.getString(descriptions[i]));
            navItems[i].setOnClickListener(v -> action.run());
            navItems[i].setTextColor(activity.getColor(colors[i]));
            // Texto leve, sem negrito carregado.
            navItems[i].setTypeface(Typeface.DEFAULT);
            navItems[i].setTextSize(14);
            android.graphics.drawable.Drawable icon =
                    activity.getDrawable(icons[i]);
            if (icon != null) {
                icon = icon.mutate();
                icon.setTint(activity.getColor(colors[i]));
                int size = dp(22);
                icon.setBounds(0, 0, size, size);
            }
            navItems[i].setCompoundDrawablePadding(dp(2));
            navItems[i].setCompoundDrawables(null, icon, null, null);
        }
        if (bottomNav != null) bottomNav.bringToFront();
    }

    /** Barra inferior em modo selecao do Cofre: duas metades,
     *  Eliminar (vermelho) | Restaurar, com icones Material. */
    public void showVaultSelectionNav(Runnable onDelete,
                               Runnable onRestore) {
        if (navItems == null) return;
        // Barra presa noutro dono (Recentes) nao pode impedir
        // a selecao do Cofre de aparecer.
        if (selectionActive && selectionOwner != 2) {
            restoreSelectionNav();
        }
        if (selectionActive) return;
        selectionActive = true;
        selectionOwner = 2;
        int[] slots = {0, 3};
        int[] labels = {R.string.nav_selection_delete,
                R.string.nav_selection_restore};
        int[] descriptions = {R.string.menu_delete,
                R.string.vault_restore};
        Runnable[] actions = {onDelete, onRestore};
        int[] icons = {R.drawable.ic_delete, R.drawable.ic_restore};
        int[] colors = {R.color.error, R.color.nav_selected};
        navItems[1].setVisibility(View.GONE);
        navItems[2].setVisibility(View.GONE);
        navItems[4].setVisibility(View.GONE);
        for (int k = 0; k < slots.length; k++) {
            int i = slots[k];
            final Runnable action = actions[k];
            navItems[i].setVisibility(View.VISIBLE);
            navItems[i].setText(labels[k]);
            navItems[i].setContentDescription(
                    activity.getString(descriptions[k]));
            navItems[i].setOnClickListener(v -> action.run());
            navItems[i].setTextColor(activity.getColor(colors[k]));
            navItems[i].setTypeface(Typeface.DEFAULT);
            navItems[i].setTextSize(14);
            android.graphics.drawable.Drawable icon =
                    activity.getDrawable(icons[k]);
            if (icon != null) {
                icon = icon.mutate();
                icon.setTint(activity.getColor(colors[k]));
                int size = dp(22);
                icon.setBounds(0, 0, size, size);
            }
            navItems[i].setCompoundDrawablePadding(dp(2));
            navItems[i].setCompoundDrawables(null, icon, null, null);
        }
        if (bottomNav != null) bottomNav.bringToFront();
    }

    /** Barra inferior em modo selecao da Musica e do Video, com um
     *  lugar por acao (no maximo 5). */
    public void showActions(java.util.List<Action> actions) {
        if (navItems == null) return;
        selectionActive = true;
        selectionOwner = 3;
        for (int i = 0; i < navItems.length; i++) {
            // Pela ordem do ecra, que nao e a dos separadores.
            TextView item = (TextView) bottomNav.getChildAt(i);
            boolean used = i < actions.size();
            item.setVisibility(used ? View.VISIBLE : View.GONE);
            if (!used) continue;
            Action action = actions.get(i);
            int color = activity.getColor(action.color);
            item.setText(action.label);
            item.setContentDescription(
                    activity.getString(action.description));
            item.setOnClickListener(v -> action.run.run());
            item.setTextColor(color);
            item.setTypeface(Typeface.DEFAULT);
            item.setTextSize(14);
            android.graphics.drawable.Drawable icon =
                    activity.getDrawable(action.icon).mutate();
            icon.setTint(color);
            icon.setBounds(0, 0, dp(22), dp(22));
            item.setCompoundDrawablePadding(dp(2));
            item.setCompoundDrawables(null, icon, null, null);
        }
        bottomNav.bringToFront();
    }

    public void restoreActions() {
        if (selectionOwner != 3) return;
        restoreSelectionNav();
    }

    /** Sair da selecao: separadores e cliques normais de volta,
     *  com o separador atual outra vez assinalado. */
    public void restoreBottomNav() {
        if (selectionOwner != 1) return;
        restoreSelectionNav();
    }

    public void restoreVaultSelectionNav() {
        if (selectionOwner != 2) return;
        restoreSelectionNav();
    }

    private void restoreSelectionNav() {
        if (navItems == null || !selectionActive) return;
        selectionActive = false;
        selectionOwner = 0;
        int[] labels = {R.string.nav_home, R.string.nav_browser,
                R.string.nav_music, R.string.nav_recents,
                R.string.nav_videos};
        for (int i = 0; i < navItems.length; i++) {
            final int index = i;
            navItems[i].setVisibility(View.VISIBLE);
            navItems[i].setText(labels[i]);
            navItems[i].setCompoundDrawables(null, null, null, null);
            navItems[i].setContentDescription(null);
            navItems[i].setOnClickListener(
                    v -> host.onNavClicked(index));
        }
        select(selectedIndex);
    }
}
