package com.sergio.multidownload.ui.recents;

import android.app.Activity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.sergio.multidownload.utils.Lang;
import com.sergio.multidownload.R;
import com.sergio.multidownload.data.DownloadStore;

/** Lista dos Recentes: ordenacao, assinatura para nao
 *  reinflar a toa e atualizacao rapida dos cartoes em curso.
 *  Extraido de RecentsController sem mudar comportamento. */
public final class RecentsRenderer {

    public interface Host {
        boolean isMissing(org.json.JSONObject item);
        boolean isRecentInVault(org.json.JSONObject item);
        void removeRecordAndThumb(org.json.JSONObject item);
        RecentsSelection selection();
        void updateSelectionBar();
        String missingSignature();
        View bindCard(org.json.JSONObject item);
        void bindPauseButton(View card, long itemId, String status);
        int dp(int value);
        /** Um leitor aberto tapa a lista. */
        boolean isCovered();
    }

    /** Cartoes novos por passagem: cem de uma vez prendem a app. */
    private static final int NEW_CARDS_PER_PASS = 5;

    private final Activity activity;
    private final Host host;
    private LinearLayout listView;
    private String signature = "";
    private org.json.JSONArray lastShown;
    private String lastSelectionSignature = "";
    private String lastMissingSignature = "";
    private long lastStoreVersion = -1;
    // Cartoes na lista e o que cada um mostra: quando a lista
    // muda, so se refazem os que mudaram. Uma playlist poe
    // dezenas de cartoes aqui e um deles muda a cada instante.
    private final java.util.Map<Long, View> cards =
            new java.util.HashMap<>();
    private final java.util.Map<Long, String> cardContents =
            new java.util.HashMap<>();
    private int cardsPerPass;
    private int nextCard;
    private final Runnable addNextCards = this::addNextCards;

    public RecentsRenderer(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    public void bind(LinearLayout listView) {
        this.listView = listView;
    }

    /** Forca reinflar na proxima atualizacao. */
    public void invalidate() {
        signature = "";
        lastStoreVersion = -1;
    }

    public void refresh() {
        // Refresher de 300 ms: sem escrita nova no registo,
        // selecao igual e eliminados iguais, nao reler/
        // parsear/ordenar/serializar o JSON inteiro na UI.
        // A sonda de eliminados continua a correr sobre a
        // lista mostrada (ficheiro apagado fora da app entra
        // na mesma), e content:// avisa por invalidate.
        long storeVersion = DownloadStore.version();
        String selectionNow = host.selection().isMode() + ":"
                + host.selection().ids().toString();
        if (lastShown != null && listView != null
                && listView.getChildCount() > 0
                && storeVersion == lastStoreVersion
                && selectionNow.equals(lastSelectionSignature)) {
            for (int i = 0; i < lastShown.length(); i++) {
                org.json.JSONObject item = lastShown.optJSONObject(i);
                if (item != null) host.isMissing(item);
            }
            if (host.missingSignature()
                    .equals(lastMissingSignature)) {
                return;
            }
        }
        org.json.JSONArray raw = DownloadStore.read(activity);
        java.util.List<org.json.JSONObject> sorted = new java.util.ArrayList<>();
        for (int i = 0; i < raw.length(); i++) {
            org.json.JSONObject item = raw.optJSONObject(i);
            if (item != null) sorted.add(item);
        }
        // Ordem do Sergio: 1 a descarregar/a guardar (sem
        // prioridade entre eles: mesmo grupo, so a sequencia manda),
        // 2 a preparar, 3 pendente, 4 falhou/cancelado, 5 concluido. Dentro de
        // cada grupo, o mais recente primeiro.
        sorted.sort((a, b) -> {
            int ga = RecentsStatusText.statusGroup(a.optString("status", ""));
            int gb = RecentsStatusText.statusGroup(b.optString("status", ""));
            if (ga != gb) return Integer.compare(ga, gb);
            return Long.compare(
                    b.optLong("time", b.optLong("id")),
                    a.optLong("time", a.optLong("id")));
        });
        // Ficheiro eliminado mas no Cofre (ex.: movido pelo
        // Adicionar do Cofre): o registo sai dos Recentes em
        // vez de ficar riscado. So com o Cofre aberto (indice
        // desencriptado em memoria); ao abrir, o Cofre tambem
        // reconcilia os registos antigos. Mover/Trancar
        // removem logo no momento da mudanca.
        boolean removedInVault = false;
        for (org.json.JSONObject item :
                new java.util.ArrayList<>(sorted)) {
            if (item.optString("status", "")
                    .startsWith("Guardado")
                    && host.isMissing(item)
                    && host.isRecentInVault(item)) {
                host.removeRecordAndThumb(item);
                host.selection().ids().remove(item.optLong("id"));
                removedInVault = true;
            }
        }
        if (removedInVault) {
            if (host.selection().ids().isEmpty()) host.selection().setMode(false);
            host.updateSelectionBar();
            signature = "";
            lastStoreVersion = -1;
            refresh();
            return;
        }
        org.json.JSONArray list = new org.json.JSONArray();
        for (org.json.JSONObject item : sorted) {
            list.put(item);
            // Detetar eliminados antes da assinatura: capa
            // desfocada/texto cinzento entra e sai sem
            // reinflar a toa.
            host.isMissing(item);
        }
        if (host.selection().isMode()) {
            // Selecionados que ja nao existem/terminaram (ex.:
            // Limpar historico) saem da selecao; vazia, fecha
            // e a barra inferior volta a navegacao normal.
            java.util.Set<Long> finishedIds =
                    new java.util.HashSet<>();
            for (org.json.JSONObject item : sorted) {
                if (RecentsStatusText.isFinishedStatus(
                        item.optString("status", ""))) {
                    finishedIds.add(item.optLong("id"));
                }
            }
            if (host.selection().ids().retainAll(finishedIds)) {
                // Encolheu (ex.: registo cortado): contagem
                // atualizada ja; vazia, fecha a selecao.
                if (host.selection().ids().isEmpty()) host.selection().setMode(false);
                host.updateSelectionBar();
            } else if (host.selection().ids().isEmpty()) {
                host.selection().setMode(false);
                host.updateSelectionBar();
            } else if (host.selection().lastOnlyRemove() == null
                    || host.selection().lastOnlyRemove()
                            != host.selection().onlyRemove()
                    || host.selection().lastHasVideo() == null
                    || host.selection().lastHasVideo()
                            != host.selection().hasVideo()) {
                // Sonda de eliminados (content://) concluiu ou
                // ficheiro voltou: barra acompanha (so Remover
                // <-> 4 opcoes; Trancar entra/sai conforme haja
                // video selecionado) sem sair da selecao.
                host.updateSelectionBar();
            }
        }
        String selectionSignature = host.selection().isMode() + ":"
                + host.selection().ids().toString();
        String missingSignature = host.missingSignature();
        String newSignature = list.toString() + selectionSignature
                + missingSignature;
        if (newSignature.equals(signature)
                && listView.getChildCount() > 0) {
            lastStoreVersion = storeVersion;
            return; // sem mudanças: não reiniciar o marquee dos títulos
        }
        if (selectionSignature.equals(lastSelectionSignature)
                && missingSignature.equals(lastMissingSignature)
                && lastShown != null
                && lastShown.length() == list.length()
                && listView.getChildCount() == list.length()
                && list.length() > 0) {
            boolean sameStructure = true;
            for (int i = 0; i < list.length(); i++) {
                org.json.JSONObject now = list.optJSONObject(i);
                org.json.JSONObject before = lastShown.optJSONObject(i);
                if (now == null || before == null
                        || now.optLong("id") != before.optLong("id")
                        || !now.optString("title", "")
                                .equals(before.optString("title", ""))
                        || !now.optString("thumb", "")
                                .equals(before.optString("thumb", ""))
                        || now.optLong("duration", 0)
                                != before.optLong("duration", 0)
                        || now.optLong("size_bytes", 0)
                                != before.optLong("size_bytes", 0)
                        || !now.optString("detail", "")
                                .equals(before.optString("detail", ""))
                        || now.optString("status", "").startsWith("Guardado")
                                != before.optString("status", "")
                                        .startsWith("Guardado")
                        || now.optString("status", "").startsWith("Falhou")
                                != before.optString("status", "")
                                        .startsWith("Falhou")
                        || now.optString("status", "").startsWith("Cancelado")
                                != before.optString("status", "")
                                        .startsWith("Cancelado")
                        || now.optString("status", "").startsWith("Pendente")
                                != before.optString("status", "")
                                        .startsWith("Pendente")) {
                    sameStructure = false;
                    break;
                }
            }
            if (sameStructure) {
                for (int i = 0; i < list.length(); i++) {
                    org.json.JSONObject item = list.optJSONObject(i);
                    String status = item.optString("status", "");
                    if (status.startsWith("Guardado")) continue;
                    View card = listView.getChildAt(i);
                    TextView statusView = card.findViewById(R.id.item_status);
                    String[] lines = RecentsStatusText.splitDownloadLines(status,
                            RecentsStatusText.withSizePlaceholder(status,
                                    item.optString("detail", ""),
                                    item.optBoolean("audio"),
                                    item.optLong("duration", 0)));
                    statusView.setText(Lang.show(lines[0]));
                    host.bindPauseButton(card, item.optLong("id"), status);
                    ProgressBar bar = card.findViewById(R.id.item_progress);
                    bar.setIndeterminate(status.startsWith("A preparar")
                            || status.startsWith("A guardar")
                            || status.startsWith("A tentar"));
                    bar.setProgress(Math.max(0,
                            Math.min(100, item.optInt("progress", 0))));
                    String detail = lines[1];
                    TextView detailView = card.findViewById(R.id.item_detail);
                    detailView.setText(Lang.show(detail));
                    detailView.setVisibility(
                            detail.isEmpty() ? View.GONE : View.VISIBLE);
                    cardContents.put(item.optLong("id"),
                            contentOf(item));
                }
                signature = newSignature;
                lastShown = list;
                lastSelectionSignature = selectionSignature;
                lastMissingSignature = missingSignature;
                lastStoreVersion = storeVersion;
                return;
            }
        }
        signature = newSignature;
        lastShown = list;
        lastSelectionSignature = selectionSignature;
        lastMissingSignature = missingSignature;
        lastStoreVersion = storeVersion;
        listView.removeCallbacks(addNextCards);
        // Com a lista deslocada poem-se todos ja: menos cartoes
        // faziam-na saltar de sitio.
        boolean atTop = ((View) listView.getParent()).getScrollY() == 0;
        listView.removeAllViews();
        if (list.length() == 0) {
            host.selection().setMode(false);
            host.selection().ids().clear();
            host.updateSelectionBar();
            TextView empty = new TextView(activity);
            empty.setText(R.string.recents_empty);
            empty.setTextSize(15);
            empty.setTextColor(activity.getColor(R.color.text_secondary));
            empty.setPadding(0, host.dp(20), 0, 0);
            listView.addView(empty);
            cards.clear();
            cardContents.clear();
            return;
        }
        java.util.Set<Long> shown = new java.util.HashSet<>();
        for (org.json.JSONObject item : sorted) {
            shown.add(item.optLong("id"));
        }
        cards.keySet().retainAll(shown);
        cardContents.keySet().retainAll(shown);
        cardsPerPass = atTop ? NEW_CARDS_PER_PASS : list.length();
        addCards(0);
    }

    private void addNextCards() {
        if (host.isCovered()) {
            // O leitor primeiro; a lista acaba-se quando fechar.
            listView.postDelayed(addNextCards, 300);
        } else {
            addCards(nextCard);
        }
    }

    /** Poe os cartoes a partir de from; ao fim de alguns novos, os
     *  restantes ficam para a passagem seguinte. */
    private void addCards(int from) {
        int created = 0;
        for (int i = from; i < lastShown.length(); i++) {
            org.json.JSONObject item = lastShown.optJSONObject(i);
            long id = item.optLong("id");
            String content = contentOf(item);
            View card = cards.get(id);
            if (card == null || card.getParent() != null
                    || !content.equals(cardContents.get(id))) {
                if (created == cardsPerPass) {
                    nextCard = i;
                    listView.postDelayed(addNextCards, 16);
                    return;
                }
                created++;
                card = host.bindCard(item);
                cards.put(id, card);
                cardContents.put(id, content);
            }
            listView.addView(card);
        }
    }

    /** Tudo o que decide o aspeto de um cartao. */
    private String contentOf(org.json.JSONObject item) {
        return item.toString() + host.selection().isMode()
                + host.selection().ids().contains(item.optLong("id"))
                + host.isMissing(item);
    }
}
