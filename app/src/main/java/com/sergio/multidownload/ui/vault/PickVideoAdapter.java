package com.sergio.multidownload.ui.vault;

import com.sergio.multidownload.utils.FormatUtils;

import android.app.Activity;
import android.view.View;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.data.models.PickItem;
import com.sergio.multidownload.utils.vault.VaultDates;
import com.sergio.multidownload.utils.vault.VaultNames;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Picker de videos reciclado, separado por datas. */
public final class PickVideoAdapter extends BaseAdapter {
    public interface Host {
        void loadThumb(ImageView view, PickItem item);
        void updatePickButton();
    }

    private final Activity activity;
    private final Host host;
    private final List<Object> rows = new ArrayList<>();

    public PickVideoAdapter(Activity activity, Host host,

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
            rows.addAll(group.getValue());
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
        return false;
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
        PickItem item = (PickItem) row;
        View view = convertView;
        if (view == null) {
            view = activity.getLayoutInflater().inflate(
                    R.layout.item_vault_pick, parent, false);
        }
        TextView title = view.findViewById(
                R.id.vault_pick_name);
        title.setText(VaultNames.stripExtension(item.name));
        title.setSelected(true);
        title.setClickable(false);
        title.setFocusable(false);
        title.setFocusableInTouchMode(false);
        ((TextView) view.findViewById(R.id.vault_pick_detail))
                .setText(activity.getString(
                        R.string.vault_video_detail,
                        FormatUtils.formatSize(item.size),
                        item.durationSec > 0
                                ? FormatUtils.formatDuration(
                                        item.durationSec)
                                : "--:--"));
        CheckBox check = view.findViewById(
                R.id.vault_pick_check);
        check.setClickable(false);
        check.setFocusable(false);
        check.setChecked(item.selected);
        item.check = check;
        ImageView thumb = view.findViewById(
                R.id.vault_pick_thumb);
        VaultCover.coverPlaceholder(activity, thumb, false);
        host.loadThumb(thumb, item);
        view.setOnClickListener(v -> {
            item.selected = !item.selected;
            host.updatePickButton();
            notifyDataSetChanged();
        });
        return view;
    }
}
