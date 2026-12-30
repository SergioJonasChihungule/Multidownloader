package com.sergio.multidownload.ui.home;

import com.sergio.multidownload.download.fetch.DurationFetcher;
import com.sergio.multidownload.download.fetch.LinkPrefetch;
import com.sergio.multidownload.ui.ThumbLoader;
import com.sergio.multidownload.utils.FormatUtils;
import com.sergio.multidownload.utils.VideoText;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import com.sergio.multidownload.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Cartoes dos resultados: capa com duracao, canal, titulo,
 *  visualizacoes, data e botao Descarregar. */
final class VideoAdapter extends BaseAdapter {

    interface Host {
        void openVideo(String url);
        void download(String url);
        void openRecents();
    }

    // Lado menor da capa descodificada (640x360): nitida no
    // telemovel sem guardar os 1280x720 em memoria.
    private static final int THUMB_TARGET = 360;

    private static final class Row {
        ImageView thumb;
        View open;
        TextView badge;
        TextView avatar;
        TextView title;
        TextView detail;
        View button;
        ImageView buttonIcon;
        TextView buttonText;
        String url;
    }

    private final Activity activity;
    private final Host host;
    private final List<JSONObject> videos = new ArrayList<>();
    // Download de cada link, do registo dos Recentes.
    private final Map<String, JSONObject> downloads = new HashMap<>();
    private boolean loading;

    VideoAdapter(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    void reset(boolean loading) {
        videos.clear();
        this.loading = loading;
        notifyDataSetChanged();
    }

    void add(JSONObject video) {
        videos.add(video);
        notifyDataSetChanged();
    }

    void finishLoading() {
        loading = false;
        notifyDataSetChanged();
    }

    boolean hasVideos() { return !videos.isEmpty(); }

    /** Atualiza so os botoes visiveis: refazer a lista a cada
     *  avanco do download interrompia o toque e o deslize. */
    void updateDownloads(JSONArray list, ListView view) {
        downloads.clear();
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null) continue;
            String url = item.optString("url");
            JSONObject known = downloads.get(url);
            // Do mais recente para o mais antigo; um download
            // ainda ativo manda sobre os terminados.
            if (known == null
                    || (VideoText.isFinished(known.optString("status"))
                    && !VideoText.isFinished(
                            item.optString("status")))) {
                downloads.put(url, item);
            }
        }
        for (int i = 0; i < view.getChildCount(); i++) {
            Object tag = view.getChildAt(i).getTag();
            if (tag instanceof Row) bindButton((Row) tag);
        }
    }

    @Override public int getCount() {
        return videos.size()
                + (!loading ? 0 : videos.isEmpty() ? 4 : 1);
    }

    @Override public Object getItem(int position) {
        return position < videos.size() ? videos.get(position) : null;
    }

    @Override public long getItemId(int position) { return position; }

    @Override public int getViewTypeCount() { return 2; }

    @Override public int getItemViewType(int position) {
        return position < videos.size() ? 0 : 1;
    }

    @Override public boolean areAllItemsEnabled() { return false; }

    // O toque e da capa e do botao, nao da linha.
    @Override public boolean isEnabled(int position) { return false; }

    @Override
    public View getView(int position, View view, ViewGroup parent) {
        if (position >= videos.size()) {
            return view != null ? view : skeleton(parent);
        }
        if (view == null) view = createRow(parent);
        bind((Row) view.getTag(), videos.get(position));
        return view;
    }

    private View createRow(ViewGroup parent) {
        View view = activity.getLayoutInflater()
                .inflate(R.layout.item_video, parent, false);
        Row row = new Row();
        row.thumb = view.findViewById(R.id.video_thumb);
        row.open = view.findViewById(R.id.video_open);
        row.badge = view.findViewById(R.id.video_badge);
        row.avatar = view.findViewById(R.id.video_avatar);
        row.title = view.findViewById(R.id.video_title);
        row.detail = view.findViewById(R.id.video_detail);
        row.button = view.findViewById(R.id.video_download);
        row.buttonIcon = view.findViewById(R.id.video_download_icon);
        row.buttonText = view.findViewById(R.id.video_download_text);
        row.open.setOnClickListener(v -> host.openVideo(row.url));
        // Mal o dedo pousa: ganha o tempo do toque.
        row.button.setOnTouchListener((v, event) -> {
            if (event.getActionMasked()
                    == android.view.MotionEvent.ACTION_DOWN) {
                LinkPrefetch.prepare(activity, row.url);
            }
            return false;
        });
        row.button.setOnClickListener(v -> {
            JSONObject item = downloads.get(row.url);
            if (item != null && !VideoText.isFinished(
                    item.optString("status"))) {
                // Ja a descarregar: pausar/cancelar e la.
                host.openRecents();
            } else {
                host.download(row.url);
            }
        });
        view.setTag(row);
        return view;
    }

    private void bind(Row row, JSONObject video) {
        String id = video.optString("id");
        String title = video.optString("title");
        String channel = text(video, "channel");
        if (channel.isEmpty()) channel = text(video, "uploader");
        boolean live = "is_live".equals(
                video.optString("live_status"));
        long duration = video.optLong("duration", 0);
        row.url = "https://www.youtube.com/watch?v=" + id;
        // Ja se sabe pela pesquisa: o dialogo mostra-a logo.
        if (!live) DurationFetcher.remember("yt:" + id, duration);
        row.title.setText(title);
        row.open.setContentDescription(
                activity.getString(R.string.video_open, title));
        row.avatar.setText(channel.isEmpty() ? "" : channel
                .substring(0, channel.offsetByCodePoints(0, 1))
                .toUpperCase(Locale.ROOT));
        row.avatar.setVisibility(channel.isEmpty()
                ? View.GONE : View.VISIBLE);
        row.detail.setText(VideoText.join(channel, live
                        ? VideoText.watching(video.optLong(
                                "concurrent_view_count", -1))
                        : VideoText.views(
                                video.optLong("view_count", -1)),
                live ? "" : VideoText.age(
                        video.optLong("timestamp", 0),
                        System.currentTimeMillis() / 1000)));
        row.badge.setVisibility(live || duration > 0
                ? View.VISIBLE : View.GONE);
        row.badge.setBackgroundResource(live
                ? R.drawable.bg_video_badge_live
                : R.drawable.bg_video_badge);
        row.badge.setText(live
                ? activity.getString(R.string.video_live)
                : FormatUtils.formatDuration(duration));
        row.thumb.setImageDrawable(null);
        String base = "https://i.ytimg.com/vi/" + id;
        ThumbLoader.load(row.thumb, base + "/hq720.jpg",
                base + "/hqdefault.jpg", THUMB_TARGET);
        bindButton(row);
    }

    private void bindButton(Row row) {
        JSONObject item = downloads.get(row.url);
        String label = item == null ? null : VideoText.buttonLabel(
                item.optString("status"), item.optInt("progress", 0));
        int color = label == null
                ? activity.getColor(R.color.on_primary) : 0xFFFFFFFF;
        String shown = label == null
                ? activity.getString(R.string.download) : label;
        row.button.setBackgroundResource(label == null
                ? R.drawable.bg_button_primary
                : R.drawable.bg_button_secondary);
        row.buttonIcon.setVisibility(
                label == null ? View.VISIBLE : View.GONE);
        row.buttonText.setTextColor(color);
        if (!shown.contentEquals(row.buttonText.getText())) {
            row.buttonText.setText(shown);
        }
    }

    /** optString devolve «null» quando o campo vem a null. */
    private static String text(JSONObject video, String key) {
        return video.isNull(key) ? "" : video.optString(key).trim();
    }

    private View skeleton(ViewGroup parent) {
        View view = activity.getLayoutInflater()
                .inflate(R.layout.item_video_skeleton, parent, false);
        ObjectAnimator pulse =
                ObjectAnimator.ofFloat(view, "alpha", 0.35f, 1f);
        pulse.setDuration(700);
        pulse.setRepeatMode(ValueAnimator.REVERSE);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        // So anima enquanto esta no ecra.
        view.addOnAttachStateChangeListener(
                new View.OnAttachStateChangeListener() {
                    @Override public void onViewAttachedToWindow(View v) {
                        pulse.start();
                    }
                    @Override public void onViewDetachedFromWindow(
                            View v) {
                        pulse.cancel();
                    }
                });
        return view;
    }
}
