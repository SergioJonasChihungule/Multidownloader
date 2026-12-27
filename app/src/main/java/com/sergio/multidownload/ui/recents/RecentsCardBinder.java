package com.sergio.multidownload.ui.recents;

import com.sergio.multidownload.utils.FormatUtils;

import android.app.Activity;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.ui.ThumbLoader;

/** Cartao de um item dos Recentes (capa, titulo, estado,
 *  detalhe, selecao, cliques). Extraido de RecentsController
 *  sem mudar comportamento. */
public final class RecentsCardBinder {

    public interface Host {
        boolean isMissing(org.json.JSONObject item);
        boolean markSizeProbed(long id);
        long probeSize(org.json.JSONObject item);
        boolean markDurationProbed(long id);
        long probeDuration(org.json.JSONObject item);
        void bindPauseButton(View card, long itemId, String status);
        boolean selectionMode();
        boolean isSelected(long itemId);
        void toggleSelected(long itemId);
        void showMenu(View anchor, org.json.JSONObject item, long itemId);
        void enterSelection(long itemId);
        void toast(String text);
        void playRecent(org.json.JSONObject item);
    }

    private final Activity activity;
    private final Host host;
    private android.widget.LinearLayout listView;

    public RecentsCardBinder(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    public void bindList(android.widget.LinearLayout listView) {
        this.listView = listView;
    }

    public View bind(org.json.JSONObject item) {
    View card = activity.getLayoutInflater().inflate(
            R.layout.item_download, listView, false);
    android.widget.ImageView thumb = card.findViewById(R.id.item_thumb);
    String thumbPath = item.optString("thumb", "");
    if (!thumbPath.isEmpty() && new java.io.File(thumbPath).exists()) {
        thumb.setImageResource(android.R.drawable.ic_media_play);
        ThumbLoader.loadFile(thumb, thumbPath);
    } else {
        thumb.setImageResource(android.R.drawable.ic_media_play);
    }
    // Capa com cantos arredondados.
    thumb.setClipToOutline(true);
    thumb.setOutlineProvider(new android.view.ViewOutlineProvider() {
        @Override
        public void getOutline(View view, android.graphics.Outline outline) {
            outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(),
                    14 * activity.getResources().getDisplayMetrics().density);
        }
    });
    // Eliminado do armazenamento: capa desfocada com a
    // saturacao reduzida a 45%; o texto fica cinzento e
    // riscado, mais abaixo.
    boolean missing = host.isMissing(item);
    if (missing) {
        android.graphics.ColorMatrix matrix =
                new android.graphics.ColorMatrix();
        matrix.setSaturation(0.45f);
        thumb.setColorFilter(
                new android.graphics.ColorMatrixColorFilter(
                        matrix));
    } else {
        thumb.clearColorFilter();
    }
    thumb.setAlpha(1f);
    thumb.setRenderEffect(missing
            ? android.graphics.RenderEffect
                    .createBlurEffect(7f, 7f,
                            android.graphics.Shader
                                    .TileMode.CLAMP)
            : null);
    TextView titleView = card.findViewById(R.id.item_title);
    String status = item.optString("status", "");
    TextView statusView = card.findViewById(R.id.item_status);
    boolean done = status.startsWith("Guardado");
    String rawTitle = item.optString("title", "");
    // Concluído: o tipo (MP4/MP3) já aparece na linha de baixo,
    // por isso o título não repete a extensão do ficheiro.
    if (done) {
        int dot = rawTitle.lastIndexOf('.');
        if (dot > 0) {
            String ext = rawTitle.substring(dot + 1)
                    .toLowerCase(java.util.Locale.ROOT);
            if (ext.equals("mp4") || ext.equals("mp3")
                    || ext.equals("webm") || ext.equals("mov")
                    || ext.equals("m4v") || ext.equals("m4a")
                    || ext.equals("3gp")) {
                rawTitle = rawTitle.substring(0, dot);
            }
        }
    }
    rawTitle = rawTitle.replaceAll("-[A-Za-z0-9_-]{11}$", "")
            .replaceAll("^Facebook-[0-9]+$", "Facebook");
    titleView.setText(rawTitle);
    titleView.setSelected(true);
    titleView.post(() -> titleView.setSelected(true));
    boolean failed = status.startsWith("Falhou");
    ProgressBar bar = card.findViewById(R.id.item_progress);
    TextView detailView = card.findViewById(R.id.item_detail);
    String detail = item.optString("detail", "");
    if (done) {
        // Concluído: só título, tamanho e duração.
        statusView.setVisibility(View.GONE);
        bar.setVisibility(View.GONE);
        // Tamanho sempre formatado dos bytes exatos (duas
        // casas decimais). Itens antigos so tinham o texto
        // ja formatado em «detail» («96,8 MB»): sonda-se o
        // ficheiro guardado uma vez e persiste-se o valor.
        // Sem ficheiro, mantem-se o texto antigo.
        long sizeBytes = item.optLong("size_bytes", 0);
        if (sizeBytes <= 0
                && host.markSizeProbed(item.optLong("id"))) {
            sizeBytes = host.probeSize(item);
        }
        String size = sizeBytes > 0
                ? FormatUtils.formatSize(sizeBytes)
                : detail.split("·")[0].trim();
        long duration = item.optLong("duration", 0);
        if (duration <= 0
                && host.markDurationProbed(item.optLong("id"))) {
            duration = host.probeDuration(item);
        }
        String name = item.optString("title", "");
        int dot = name.lastIndexOf('.');
        String ext = dot > 0 && dot < name.length() - 1
                ? name.substring(dot + 1)
                        .toLowerCase(java.util.Locale.ROOT) : "";
        boolean audioType = ext.equals("mp3") || ext.equals("m4a")
                || ext.equals("aac") || ext.equals("ogg")
                || ext.equals("opus") || ext.equals("wav")
                || ext.equals("flac");
        String type = ext.isEmpty() ? ""
                : activity.getString(audioType
                        ? R.string.type_audio : R.string.type_video);
        String info = type.isEmpty() ? size : type + " · " + size;
        detailView.setText(duration > 0
                ? info + " · " + FormatUtils.formatDuration(duration) : info);
        detailView.setVisibility(View.VISIBLE);
    } else {
        String[] lines = RecentsStatusText.splitDownloadLines(status,
                RecentsStatusText.withSizePlaceholder(status, detail,
                        item.optBoolean("audio"),
                        item.optLong("duration", 0)));
        statusView.setVisibility(View.VISIBLE);
        statusView.setText(lines[0]);
        statusView.setTextColor(activity.getColor(failed ? R.color.error
                : R.color.warning));
        bar.setVisibility(View.VISIBLE);
        bar.setIndeterminate(status.startsWith("A preparar")
                || status.startsWith("A guardar")
                || status.startsWith("A tentar"));
        bar.setProgress(Math.max(0,
                Math.min(100, item.optInt("progress", 0))));
        detailView.setText(lines[1]);
        detailView.setVisibility(
                lines[1].isEmpty() ? View.GONE : View.VISIBLE);
    }
    // Eliminado: titulo e detalhe cinzentos e RISCADOS.
    // Repor cores e tirar o risco nos restantes (cartao
    // reinflado ou ficheiro que voltou a existir).
    titleView.setTextColor(activity.getColor(missing
            ? R.color.text_missing : R.color.text_primary));
    detailView.setTextColor(activity.getColor(missing
            ? R.color.text_missing
            : R.color.text_secondary));
    int strike = android.graphics.Paint.STRIKE_THRU_TEXT_FLAG;
    titleView.setPaintFlags(missing
            ? titleView.getPaintFlags() | strike
            : titleView.getPaintFlags() & ~strike);
    detailView.setPaintFlags(missing
            ? detailView.getPaintFlags() | strike
            : detailView.getPaintFlags() & ~strike);
    final long itemId = item.optLong("id");
    host.bindPauseButton(card, itemId, status);
    android.widget.CheckBox check =
            card.findViewById(R.id.item_check);
    boolean selectable = RecentsStatusText.isFinishedStatus(status);
    check.setVisibility(host.selectionMode() && selectable
            ? View.VISIBLE : View.GONE);
    check.setChecked(host.isSelected(itemId));
    check.setOnClickListener(v -> host.toggleSelected(itemId));
    if (host.selectionMode()) {
        card.findViewById(R.id.item_menu)
                .setVisibility(View.GONE);
        card.findViewById(R.id.item_pause)
                .setVisibility(View.GONE);
    }
        card.findViewById(R.id.item_menu).setOnClickListener(
                v -> host.showMenu(v, item, itemId));
    final long cardId = item.optLong("id");
    card.setOnLongClickListener(v -> {
        String freshStatus = DownloadStore
                .statusOf(activity, cardId);
        if (!RecentsStatusText.isFinishedStatus(freshStatus)) return false;
        host.enterSelection(cardId);
        return true;
    });
    card.setOnClickListener(v -> {
        if (host.selectionMode()) {
            String freshStatus = DownloadStore
                    .statusOf(activity, cardId);
            if (RecentsStatusText.isFinishedStatus(freshStatus)) {
                host.toggleSelected(cardId);
            }
            return;
        }
        // Reler pelo id: o item capturado pode estar velho
        // (ainda a descarregar quando o cartao foi criado).
        org.json.JSONArray fresh = DownloadStore.read(activity);
        for (int j = 0; j < fresh.length(); j++) {
            org.json.JSONObject f = fresh.optJSONObject(j);
            if (f != null && f.optLong("id") == cardId) {
                if (f.optString("status", "")
                        .startsWith("Guardado")) {
                    if (host.isMissing(f)) {
                        host.toast("Ficheiro já não "
                                + "está no telemóvel.");
                    } else {
                        host.playRecent(f);
                    }
                }
                return;
            }
        }
    });
        return card;
    }
}
