package com.sergio.multidownload.data;

import com.sergio.multidownload.utils.Quiet;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

/** Registo partilhado dos downloads, para o ecrã Recentes mostrar progresso. */
public final class DownloadStore {
    private static final String PREFS = "multidownload";
    private static final String KEY = "downloads_json";

    private static final int MAX_FINISHED = 100;

    private static final long SAVE_DELAY_MS = 500;
    private static final java.util.concurrent.ScheduledExecutorService
            SAVER = java.util.concurrent.Executors
                    .newSingleThreadScheduledExecutor();
    private static final java.util.concurrent.atomic.AtomicBoolean
            SAVE_PENDING =
                    new java.util.concurrent.atomic.AtomicBoolean();
    /** O registo atual, a frente do que ja esta em disco. */
    private static volatile String latest;

    private DownloadStore() {
    }

    // Sobe a cada escrita: quem refresca em ciclo (Recentes
    // de 300 em 300 ms) salta o parse/sort do JSON inteiro
    // quando nada mudou, sem perder deteccao de eliminados.
    private static volatile long version;

    /** Sem cadeado, como read(): o ecra pergunta em ciclo. */
    public static long version() { return version; }

    public static synchronized long add(Context context, String url,
                                        boolean audioOnly, int maxHeight) {
        return add(context, url, audioOnly, maxHeight, false);
    }

    public static synchronized long add(Context context, String url,
                                        boolean audioOnly, int maxHeight,
                                        boolean mp3) {
        return add(context, url, audioOnly, maxHeight, mp3, 0, 0);
    }

    /** clipStartMs/clipEndMs: trecho escolhido (0/0 = inteiro).
     *  Trechos diferentes do mesmo link sao downloads
     *  diferentes: nunca reutilizam a entrada um do outro nem
     *  a do video inteiro. */
    public static synchronized long add(Context context, String url,
                                        boolean audioOnly, int maxHeight,
                                        boolean mp3, long clipStartMs,
                                        long clipEndMs) {
        if (clipEndMs <= clipStartMs) {
            clipStartMs = 0;
            clipEndMs = 0;
        }
        JSONArray existing = read(context);
        for (int i = 0; i < existing.length(); i++) {
            org.json.JSONObject item = existing.optJSONObject(i);
            if (item != null && url.equals(item.optString("url"))) {
                String status = item.optString("status", "");
                boolean finished = status.startsWith("Guardado")
                        || status.startsWith("Falhou")
                        || status.startsWith("Cancelado");
                // Falhado/cancelado de audio reutiliza a entrada
                // mesmo mudando M4A->MP3 (Repetir/Baixar da musica
                // agora em MP3), sem duplicar nos Recentes; um
                // Guardado de outro formato mantem entrada propria.
                boolean sameType = (item.has("audio")
                        ? item.optBoolean("audio") == audioOnly
                        : item.optString("detail", "").startsWith("Áudio")
                                == audioOnly)
                        && (!audioOnly
                                || item.optBoolean("mp3") == mp3
                                || (finished && !status
                                        .startsWith("Guardado")))
                        && item.optLong("clip_start", 0) == clipStartMs
                        && item.optLong("clip_end", 0) == clipEndMs;
                if (finished && !sameType) {
                    // Mesmo link, tipo diferente (video guardado e
                    // agora audio, ou o contrario): entrada nova,
                    // senao perdia-se o registo/URI do ficheiro
                    // anterior. Continuar a procurar outra terminada
                    // do mesmo tipo.
                    continue;
                }
                if (finished) {
                    long id = item.optLong("id");
                    // Re-download: data nova, para voltar ao topo dos
                    // Recentes (ordenados pela data mais recente).
                    // Repetir reutiliza a entrada (tambem a cancelada,
                    // sem duplicar) e mantem titulo/capa/duracao.
                    // Data nova numa so escrita (era duas + update):
                    // volta ao topo dos Recentes.
                    try {
                        item.put("time", System.currentTimeMillis());
                        item.put("audio", audioOnly);
                        item.put("mp3", mp3);
                        item.put("height", maxHeight);
                        item.put("clip_start", clipStartMs);
                        item.put("clip_end", clipEndMs);
                        item.remove("uri");
                        item.remove("size_bytes");
                        removePausedFields(item);
                        write(context, existing, true);
                    } catch (Exception ignored) {
                        Quiet.note(ignored);
                    }
                    update(context, id, "Pendente", 0, null, "");
                    return id;
                }
                if (!finished && sameType
                        && (audioOnly
                                || item.optInt("height", 1080)
                                        == maxHeight)) {
                    // Mesmo download ja activo (toque duplo na
                    // musica/dialogo, partilha repetida): devolver
                    // o registo existente em vez de duplicar nos
                    // Recentes. Quem chama (servico) nao arranca
                    // um segundo job para o mesmo id.
                    return item.optLong("id");
                }
                // Mesmo link activo de outro tipo/qualidade:
                // continuar a procurar (pode haver terminado do
                // mesmo tipo mais abaixo); so no fim se cria nova.
            }
        }
        java.util.Set<Long> ids = new java.util.HashSet<>();
        for (int i = 0; i < existing.length(); i++) {
            org.json.JSONObject item = existing.optJSONObject(i);
            if (item != null) ids.add(item.optLong("id"));
        }
        long id = System.currentTimeMillis();
        while (ids.contains(id)) id++;
        JSONArray list = existing;
        try {
            JSONObject item = new JSONObject();
            item.put("id", id);
            item.put("url", url);
            item.put("title", url);
            item.put("status", "Pendente");
            item.put("progress", 0);
            item.put("detail", "");
            item.put("audio", audioOnly);
            item.put("mp3", mp3);
            item.put("height", maxHeight);
            item.put("clip_start", clipStartMs);
            item.put("clip_end", clipEndMs);
            item.put("time", id);
            JSONArray next = new JSONArray();
            next.put(item);
            // O limite so corta terminados: um ativo/pendente
            // removido daqui acabava invisivel nos Recentes. Os
            // ativos nao contam: por uma playlist na fila nao pode
            // apagar o que la estava.
            int finishedBudget = MAX_FINISHED;
            for (int i = 0; i < list.length(); i++) {
                org.json.JSONObject old = list.getJSONObject(i);
                if (isFinished(old.optString("status", ""))) {
                    if (finishedBudget-- <= 0) continue;
                }
                next.put(old);
            }
            write(context, next, true);
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
        return id;
    }

    /** Entrada já com título/duração/tamanho conhecidos (ex.: pesquisa
     *  de música): os Recentes mostram-nos desde o primeiro instante,
     *  sem esperar pelos metadados do descarregador. */
    public static synchronized void setKnownMetadata(Context context,
            long id, String title, long duration, String detail) {
        JSONArray list = read(context);
        try {
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.getJSONObject(i);
                if (item.optLong("id") == id) {
                    String status = item.optString("status", "");
                    if (status.startsWith("Guardado")
                            || status.startsWith("Falhou")
                            || status.startsWith("Cancelado")) {
                        // Metadados tardios nao podem pisar o detalhe
                        // final («20 MB · Filmes/...») de um terminado.
                        return;
                    }
                    if (title != null && !title.isEmpty()) {
                        item.put("title", title);
                    }
                    if (duration > 0) item.put("duration", duration);
                    if (detail != null && !detail.isEmpty()) {
                        // Actualizacao tardia sem tamanho nao apaga
                        // um tamanho exacto ja mostrado: o
                        // placeholder «a obter tamanho...» (ou um
                        // detalhe so com duracao) nunca substitui
                        // «Audio \u00b7 7,45 MB \u00b7 6:21».
                        String oldDetail = item.optString("detail", "");
                        boolean oldHasSize = oldDetail.contains(" KB")
                                || oldDetail.contains(" MB")
                                || oldDetail.contains(" GB");
                        boolean newHasSize = detail.contains(" KB")
                                || detail.contains(" MB")
                                || detail.contains(" GB");
                        if (!oldHasSize || newHasSize) {
                            item.put("detail", detail);
                        }
                    }
                    break;
                }
            }
            write(context, list);
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    public static synchronized void update(Context context, long id,
                                           String status, int progress,
                                           String title, String detail) {
        JSONArray list = read(context);
        try {
            boolean changed = false;
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.getJSONObject(i);
                if (item.optLong("id") == id) {
                    // Sem mudanca nao escreve: callbacks de
                    // progresso repetidos reescreviam o JSON
                    // inteiro e disparavam refresh a toa; um
                    // terminal repetido tambem nao move o
                    // finished_at (o ultimo a terminar manda
                    // no rotulo do Inicio).
                    if (status != null && !status.equals(
                            item.optString("status", ""))) {
                        item.put("status", status);
                        changed = true;
                        if (isFinished(status)) {
                            item.put("finished_at",
                                    System.currentTimeMillis());
                            removePausedFields(item);
                        }
                    } else if (status != null && isFinished(status)) {
                        for (String key : PAUSED_KEYS) {
                            if (item.has(key)) {
                                removePausedFields(item);
                                changed = true;
                                break;
                            }
                        }
                    }
                    if (progress >= 0
                            && item.optInt("progress", -1) != progress) {
                        item.put("progress", progress);
                        changed = true;
                    }
                    if (title != null && !title.equals(
                            item.optString("title", ""))) {
                        item.put("title", title);
                        changed = true;
                    }
                    if (detail != null && !detail.equals(
                            item.optString("detail", ""))) {
                        item.put("detail", detail);
                        changed = true;
                    }
                    break;
                }
            }
            if (changed) {
                write(context, list,
                        status != null && isFinished(status));
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    /**
     * Título vindo dos metadados (em paralelo com o download). Se o
     * download já terminou entretanto, não mexe: senão um item
     * «Guardado» voltava a «A preparar» com a barra outra vez.
     */
    public static synchronized void updateMetadataTitle(Context context,
                                                        long id, String title,
                                                        String detail) {
        JSONArray list = read(context);
        try {
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.getJSONObject(i);
                if (item.optLong("id") == id) {
                    String status = item.optString("status", "");
                    if (status.startsWith("Guardado")
                            || status.startsWith("Falhou")
                            || status.startsWith("Cancelado")) {
                        return;
                    }
                    // Só título/detalhe: os metadados chegam em
                    // paralelo e não podem fazer o progresso voltar
                    // a 0% nem o estado a «A preparar».
                    item.put("title", title);
                    if (detail != null && !detail.isEmpty()) {
                        String oldDetail = item.optString("detail", "");
                        boolean oldHasSize = oldDetail.contains(" KB")
                                || oldDetail.contains(" MB")
                                || oldDetail.contains(" GB");
                        boolean newHasSize = detail.contains(" KB")
                                || detail.contains(" MB")
                                || detail.contains(" GB");
                        if (!oldHasSize || newHasSize) {
                            item.put("detail", detail);
                        }
                    }
                    break;
                }
            }
            write(context, list);
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    public static synchronized void setThumb(Context context, long id, String path) {
        JSONArray list = read(context);
        try {
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.getJSONObject(i);
                if (item.optLong("id") == id) {
                    if (!path.equals(item.optString("thumb", ""))) {
                        item.put("thumb", path);
                        write(context, list);
                    }
                    break;
                }
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    public static synchronized void remove(Context context, long id) {
        JSONArray list = read(context);
        JSONArray next = new JSONArray();
        try {
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.getJSONObject(i);
                if (item.optLong("id") != id) next.put(item);
            }
            write(context, next, true);
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    public static synchronized void setUri(Context context, long id, String uri) {
        JSONArray list = read(context);
        try {
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.getJSONObject(i);
                if (item.optLong("id") == id) {
                    if (!uri.equals(item.optString("uri", ""))) {
                        item.put("uri", uri);
                        write(context, list);
                    }
                    break;
                }
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    /** Tamanho exato em bytes do ficheiro guardado. Os Recentes
     *  formatam a partir daqui; o texto em «detail» fica so como
     *  reserva (itens antigos guardavam «96,8 MB» ja formatado e
     *  nunca passavam a duas casas decimais). So escreve quando o
     *  valor e novo/diferente, para nao disparar refresh em ciclo. */
    public static synchronized void setSizeBytes(Context context, long id,
                                                 long bytes) {
        if (bytes <= 0) return;
        JSONArray list = read(context);
        boolean changed = false;
        try {
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.getJSONObject(i);
                if (item.optLong("id") == id) {
                    if (item.optLong("size_bytes", 0) != bytes) {
                        item.put("size_bytes", bytes);
                        changed = true;
                    }
                    break;
                }
            }
            if (changed) write(context, list);
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    public static synchronized void setDuration(Context context, long id,
                                                long seconds) {
        JSONArray list = read(context);
        try {
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.getJSONObject(i);
                if (item.optLong("id") == id) {
                    if (item.optLong("duration", 0) != seconds) {
                        item.put("duration", seconds);
                        write(context, list);
                    }
                    break;
                }
            }
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    /** Tamanho em bytes e duracao em segundos lidos dos proprios
     *  ficheiros ({bytes, segundos} por id; 0 = desconhecido), todos
     *  numa so escrita. O texto em «detail» fica so como reserva. */
    public static synchronized void setFileInfo(Context context,
            java.util.Map<Long, long[]> found) {
        JSONArray list = read(context);
        boolean changed = false;
        try {
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.getJSONObject(i);
                long[] info = found.get(item.optLong("id"));
                if (info == null) continue;
                if (info[0] > 0
                        && item.optLong("size_bytes", 0) != info[0]) {
                    item.put("size_bytes", info[0]);
                    changed = true;
                }
                if (info[1] > 0
                        && item.optLong("duration", 0) != info[1]) {
                    item.put("duration", info[1]);
                    changed = true;
                }
            }
            if (changed) write(context, list);
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    public static String statusOf(Context context, long id) {
        JSONArray list = read(context);
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item != null && item.optLong("id") == id) {
                return item.optString("status", "");
            }
        }
        return "";
    }

    public static long durationOf(Context context, long id) {
        JSONArray list = read(context);
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item != null && item.optLong("id") == id) {
                return item.optLong("duration", 0);
            }
        }
        return 0;
    }

    /** Nao terminados sem execucao viva passam a Falhou (com
     *  Repetir no menu), em vez de ficarem presos para sempre. */
    public static synchronized void markInterrupted(Context context,
            java.util.Set<Long> aliveIds) {
        JSONArray list = read(context);
        boolean changed = false;
        try {
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) continue;
                String status = item.optString("status", "");
                boolean finished = status.startsWith("Guardado")
                        || status.startsWith("Falhou")
                        || status.startsWith("Cancelado");
                // Pausado sobrevive ao reinicio do telemovel e a
                // morte do processo: nunca vira Falhou aqui. O
                // snapshot (pasta/parciais/selector) esta no
                // registo e o Retomar reconstroi o job.
                if (!finished && !status.startsWith("Pausado")
                        && !aliveIds.contains(item.optLong("id"))) {
                    item.put("status", "Falhou");
                    item.put("progress", -1);
                    item.put("detail", "Interrompido (a app fechou a "
                            + "meio). Prime Repetir no menu.");
                    item.put("finished_at", System.currentTimeMillis());
                    changed = true;
                }
            }
            if (changed) write(context, list, true);
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }


    /** Copia do registo de um download (null se nao existir). */
    public static JSONObject item(Context context, long id) {
        JSONArray list = read(context);
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item != null && item.optLong("id") == id) {
                try {
                    return new JSONObject(item.toString());
                } catch (Exception ignored) {
                    return item;
                }
            }
        }
        return null;
    }

    private static final String[] PAUSED_KEYS = {
            "paused_snapshot", "paused_dir", "paused_info",
            "paused_info_at", "paused_selector", "paused_known_size",
            "paused_total_bytes", "paused_downloaded_bytes",
            "paused_percent", "paused_title", "paused_duration",
            "paused_detail", "paused_seq", "paused_at",
            "paused_track_base", "paused_track_total",
            "paused_track_name", "paused_waiting_network"
    };

    private static void removePausedFields(JSONObject item) {
        for (String key : PAUSED_KEYS) item.remove(key);
    }

    /** Snapshot completo de um download pausado, gravado com
     *  commit(): tem de sobreviver a um reinicio do telemovel
     *  logo a seguir ao toque em Pausar. Funde os campos no
     *  registo existente (URL/tipo/altura ja la estao). */
    public static synchronized void savePausedSnapshot(Context context,
            long id, JSONObject fields) {
        JSONArray list = read(context);
        try {
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.getJSONObject(i);
                if (item.optLong("id") == id) {
                    java.util.Iterator<String> keys = fields.keys();
                    while (keys.hasNext()) {
                        String key = keys.next();
                        item.put(key, fields.opt(key));
                    }
                    break;
                }
            }
            write(context, list, true);
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    /** Retomar arrancou de facto: o snapshot deixa de ser
     *  necessario (pausar outra vez grava um novo). */
    public static synchronized void clearPausedSnapshot(Context context,
            long id) {
        JSONArray list = read(context);
        boolean changed = false;
        try {
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.getJSONObject(i);
                if (item.optLong("id") == id
                        && item.optBoolean("paused_snapshot")) {
                    removePausedFields(item);
                    changed = true;
                    break;
                }
            }
            if (changed) write(context, list, true);
        } catch (Exception ignored) {
            Quiet.note(ignored);
        }
    }

    /** Sem cadeado: o ecra le varias vezes por segundo e nao pode
     *  esperar por quem esta a gravar. */
    public static JSONArray read(Context context) {
        String text = latest;
        try {
            return new JSONArray(text != null ? text : context
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static boolean isFinished(String status) {
        return status != null && (status.startsWith("Guardado")
                || status.startsWith("Falhou")
                || status.startsWith("Cancelado"));
    }

    private static void write(Context context, JSONArray list) {
        write(context, list, false);
    }

    // sync=true (commit) para add/remove/terminais: com apply(), uma
    // morte do processo logo a seguir perdia o registo/estado final.
    // O progresso, que e frequente, grava-se a parte e sem apply():
    // ao tocar num botao da notificacao (ou ao sair da app), o
    // Android faz a thread do ecra esperar por todos os apply()
    // por gravar, e a app ficava «nao esta a responder».
    private static void write(Context context, JSONArray list,
                              boolean sync) {
        latest = list.toString();
        version++;
        if (sync) {
            save(context);
        } else if (SAVE_PENDING.compareAndSet(false, true)) {
            Context app = context.getApplicationContext();
            SAVER.schedule(() -> {
                SAVE_PENDING.set(false);
                save(app);
            }, SAVE_DELAY_MS, java.util.concurrent.TimeUnit
                    .MILLISECONDS);
        }
    }

    /** Grava sempre o mais recente: uma gravacao atrasada nunca
     *  volta atras no registo. */
    private static void save(Context context) {
        synchronized (SAVER) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY, latest).commit();
        }
    }
}
