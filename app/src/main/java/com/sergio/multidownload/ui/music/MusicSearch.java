package com.sergio.multidownload.ui.music;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.services.YtDlpRuntime;

import android.app.Activity;
import android.os.Handler;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;


/** Pesquisa de musica em streaming (ytsearch, resultados um
 *  a um conforme chegam, fila de apresentacao). Extraido de
 *  MusicController sem mudar comportamento. */
public final class MusicSearch {

    public interface Host {
        void stopMusic();
        void hidePlayerBar();
        void toast(String text);
        Handler uiHandler();
        void showSkeleton(int count, boolean replace);
        void clearSkeletons();
        int skeletonInsertIndex();
        void appendEntry(org.json.JSONObject entry);
        void prefetchStreams(org.json.JSONArray entries);
        boolean cardsEmpty();
        void clearCards();
    }

    private final Activity activity;
    private final Host host;
    private EditText input;
    private TextView status;
    private View progress;
    private LinearLayout results;
    private String query = "";
    private int count = 0;
    private boolean loading = false;
    private boolean hasMore = true;
    private int searchGen = 0;
    private final java.util.Set<String> seenIds =
            new java.util.HashSet<>();
    // Fila de apresentacao (so thread principal): o yt-dlp entrega
    // cada pagina da pesquisa de uma vez (~20 linhas no mesmo
    // instante); sem fila, a pagina inteira entrava no mesmo frame
    // (agrupada) e depois havia pausa ate a pagina seguinte.
    // Com fila, cada resultado entra um a um, um por frame,
    // conforme as linhas chegam.
    private final java.util.ArrayDeque<org.json.JSONObject> pending =
            new java.util.ArrayDeque<>();
    private boolean draining = false;
    // Fim/erro da pesquisa so se aplica depois de a fila esvaziar:
    // limpar skeletons/loading antes apagava resultados ainda por
    // apresentar.
    private Runnable finishPending = null;

    public MusicSearch(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    public void bind(EditText input, TextView status,
                     View progress, LinearLayout results) {
        this.input = input;
        this.status = status;
        this.progress = progress;
        this.results = results;
    }

    public boolean isLoading() { return loading; }

    public boolean markSeen(String id) { return seenIds.add(id); }

    public void searchMusic() {
        // Recolher o teclado ao pesquisar.
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager)
                    activity.getSystemService(
                            android.content.Context.INPUT_METHOD_SERVICE);
            if (imm != null && activity.getCurrentFocus() != null) {
                imm.hideSoftInputFromWindow(
                        activity.getCurrentFocus().getWindowToken(), 0);
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        String query = input.getText().toString().trim();
        if (query.isEmpty()) {
            host.toast("Escreve o nome da música.");
            return;
        }
        host.stopMusic();
        host.hidePlayerBar();
        // Pesquisa nova mata a anterior ainda a correr: sem isto as
        // duas competiam (mesma rede/CPU) e a nova arrancava lenta.
        try {
            com.yausername.youtubedl_android.YoutubeDL.getInstance()
                    .destroyProcessById("vd-search-" + searchGen);
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        this.query = query;
        count = 0;
        seenIds.clear();
        host.clearCards();
        // Fila/fim da pesquisa anterior não entram na nova (o passo
        // de drenagem já agendado reconhece a geração antiga e sai
        // sem tocar neste estado).
        pending.clear();
        finishPending = null;
        draining = false;
        searchGen++;
        // Nova pesquisa não herda o estado da anterior: sem isto,
        // pesquisar durante um carregamento (ou depois de a lista
        // anterior se esgotar) deixava a pesquisa morta/sem mais
        // resultados ao rolar.
        loading = false;
        hasMore = true;
        status.setText("");
        status.setVisibility(View.GONE);
        // Placeholder já neste frame, antes de qualquer rede/thread:
        // a pesquisa nunca mostra ecrã vazio à espera.
        host.showSkeleton(6, true);
        fetchMusicPage();
    }

    public void fetchMusicPage() {
        if (loading) return;
        loading = true;
        progress.setVisibility(View.GONE);
        // Contínuo: uma só pesquisa em streaming, resultados
        // um a um conforme chegam e a lista rola para baixo,
        // sem páginas de 30/10 ao chegar ao fim.
        final int end = 200;
        // Placeholder rápido também nas páginas seguintes (sem
        // spinner nem salto de scroll): os resultados vão
        // substituindo estes skeletons um a um.
        if (host.skeletonInsertIndex() == results.getChildCount()) {
            host.showSkeleton(6, true);
        }
        status.setText("");
        status.setVisibility(View.GONE);
        final int gen = searchGen;
        final String query = this.query;
        new Thread(() -> {
            // Entradas recebidas (para saber se a página veio cheia
            // e para o prefetch no fim).
            final java.util.List<org.json.JSONObject> received =
                    java.util.Collections.synchronizedList(
                            new java.util.ArrayList<>());
            final java.util.Set<String> receivedIds =
                    java.util.Collections.synchronizedSet(
                            new java.util.HashSet<>());
            try {
                YtDlpRuntime.ensureInit(activity);
                com.yausername.youtubedl_android.YoutubeDLRequest request =
                        new com.yausername.youtubedl_android.YoutubeDLRequest(
                                "ytsearch" + end + ":" + query);
                request.addOption("--flat-playlist");
                // Streaming linha a linha: --lazy-playlist processa
                // cada entrada assim que chega (sem ele o yt-dlp
                // materializa a lista toda antes de imprimir) e
                // --print imprime uma linha JSON por resultado, só
                // com os campos usados no cartão. O --dump-json
                // anterior imprimia o JSON completo (~1,9 KB por
                // resultado, miniaturas incluídas) e cada página
                // (~20 resultados) chegava de uma vez à UI.
                // Sem --playlist-start/--end: o ytsearch200 já
                // limita o total.
                request.addOption("--lazy-playlist");
                request.addOption("--print",
                        "%(.{id,title,channel,uploader,duration})j");
                request.addOption("--no-warnings");
                String out = com.yausername.youtubedl_android.YoutubeDL
                        .getInstance().execute(request,
                                "vd-search-" + gen,
                                (progress, eta, line) -> {
                                    org.json.JSONObject entry =
                                            parseSearchLine(line);
                                    if (entry == null) {
                                        return kotlin.Unit.INSTANCE;
                                    }
                                    if (!receivedIds.add(
                                            entry.optString("id"))) {
                                        return kotlin.Unit.INSTANCE;
                                    }
                                    received.add(entry);
                                    // Entra na fila de apresentação
                                    // já, sem esperar pelo resto da
                                    // página: o primeiro resultado
                                    // aparece neste instante e os
                                    // seguintes um por frame.
                                    final boolean firstTen =
                                            received.size() == 10;
                                    host.uiHandler().post(() -> {
                                        if (gen == searchGen) {
                                            enqueueMusicEntry(entry, gen);
                                            if (firstTen) {
                                                org.json.JSONArray first =
                                                        new org.json.JSONArray();
                                                synchronized (received) {
                                                    for (org.json.JSONObject e
                                                            : received) {
                                                        first.put(e);
                                                    }
                                                }
                                                host.prefetchStreams(first);
                                            }
                                        }
                                    });
                                    return kotlin.Unit.INSTANCE;
                                }).getOut();
                // Rede de segurança: se alguma linha não tiver vindo
                // pelo callback, entra agora na mesma fila (um a
                // um; os duplicados já foram descartados por id).
                if (out != null) {
                    for (String line : out.split("\n")) {
                        org.json.JSONObject entry = parseSearchLine(line);
                        if (entry == null) continue;
                        if (!receivedIds.add(entry.optString("id"))) {
                            continue;
                        }
                        received.add(entry);
                        host.uiHandler().post(() ->
                                enqueueMusicEntry(entry, gen));
                    }
                }
                host.uiHandler().post(() -> finishWhenDrained(gen,
                        () -> finishMusicPage(end, received)));
            } catch (Exception e) {
                host.uiHandler().post(() -> finishWhenDrained(gen, () -> {
                    if (gen != searchGen) return;
                    // Sem repor loading, um erro deixava a
                    // pesquisa bloqueada para sempre (skeleton preso
                    // e nenhuma pesquisa nova arrancava).
                    loading = false;
                    progress.setVisibility(View.GONE);
                    host.clearSkeletons();
                    hasMore = false;
                    if (host.cardsEmpty()) {
                        results.removeAllViews();
                        status.setText("Não consegui pesquisar. "
                                + "Verifica a ligação e tenta outra vez.");
                        status.setVisibility(View.VISIBLE);
                    }
                    // Com resultados já apresentados, ficam: um erro
                    // a meio da página não apaga o que já apareceu.
                }));
            }
        }).start();
    }

    // Fila de apresentação (thread principal): cada linha que
    // chega entra aqui; o primeiro resultado de uma rajada aparece
    // já e os restantes um por frame, em vez de a página inteira
    // (~20) entrar no mesmo frame.
    public void enqueueMusicEntry(org.json.JSONObject entry, int gen) {
        if (gen != searchGen) return;
        pending.add(entry);
        if (!draining) {
            draining = true;
            drainMusicQueue(gen);
        }
    }

    public void drainMusicQueue(int gen) {
        // Geração antiga: sai sem tocar no estado da nova pesquisa
        // (searchMusic já repôs fila/drenagem/fim).
        if (gen != searchGen) return;
        org.json.JSONObject entry = pending.poll();
        if (entry != null) host.appendEntry(entry);
        if (!pending.isEmpty()) {
            results.postOnAnimation(() -> drainMusicQueue(gen));
        } else {
            draining = false;
            Runnable finish = finishPending;
            finishPending = null;
            if (finish != null) finish.run();
        }
    }

    // Fim/erro só depois de apresentar o que já chegou: limpar
    // skeletons e loading antes apagava resultados ainda na fila.
    public void finishWhenDrained(int gen, Runnable finish) {
        if (gen != searchGen) return;
        if (draining || !pending.isEmpty()) {
            finishPending = finish;
        } else {
            finish.run();
        }
    }

    // Uma linha de stdout do --print = um resultado. Linhas que
    // não são JSON de vídeo (progresso, avisos) devolvem null.
    public org.json.JSONObject parseSearchLine(String line) {
        if (line == null) return null;
        String trimmed = line.trim();
        if (!trimmed.startsWith("{")) return null;
        try {
            org.json.JSONObject entry = new org.json.JSONObject(trimmed);
            if (entry.optString("id", "").isEmpty()
                    || entry.optString("title", "").isEmpty()) {
                return null;
            }
            return entry;
        } catch (Exception ignored) {
            return null;
        }
    }

    public void finishMusicPage(int end,
                         java.util.List<org.json.JSONObject> received) {
        loading = false;
        progress.setVisibility(View.GONE);
        host.clearSkeletons();
        count = end;
        if (host.cardsEmpty()) {
            hasMore = false;
            status.setText("Sem resultados.");
            status.setVisibility(View.VISIBLE);
            return;
        }
        status.setText("");
        status.setVisibility(View.GONE);
        // Página incompleta = fim da lista; sem isto o scroll
        // continuava a pedir páginas vazias sem parar.
        hasMore = false;
        org.json.JSONArray entries = new org.json.JSONArray();
        for (org.json.JSONObject entry : received) entries.put(entry);
        host.prefetchStreams(entries);
    }
}
