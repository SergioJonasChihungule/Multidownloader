package com.sergio.multidownload.ui.cleanup;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.TextView;

import com.sergio.multidownload.R;
import com.sergio.multidownload.cleanup.CleanFile;
import com.sergio.multidownload.utils.FormatUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Ficheiros de uma ferramenta de limpeza, com os escolhidos. */
final class CleanupAdapter extends BaseAdapter {
    private final Activity activity;
    private final FileThumbs thumbs;
    private final String root;
    private List<CleanFile> files = Collections.emptyList();
    private final Set<String> chosen = new HashSet<>();

    CleanupAdapter(Activity activity, FileThumbs thumbs, String root) {
        this.activity = activity;
        this.thumbs = thumbs;
        this.root = root + "/";
    }

    void show(List<CleanFile> next) {
        files = next;
        chosen.clear();
        notifyDataSetChanged();
    }

    void toggle(int position) {
        String path = files.get(position).path();
        if (!chosen.remove(path)) chosen.add(path);
        notifyDataSetChanged();
    }

    boolean isAllChosen() { return chosen.size() == files.size(); }

    void chooseAll(boolean all) {
        chosen.clear();
        if (all) for (CleanFile one : files) chosen.add(one.path());
        notifyDataSetChanged();
    }

    List<CleanFile> chosen() {
        List<CleanFile> list = new ArrayList<>();
        for (CleanFile one : files) {
            if (chosen.contains(one.path())) list.add(one);
        }
        return list;
    }

    @Override public int getCount() { return files.size(); }
    @Override public CleanFile getItem(int at) { return files.get(at); }
    @Override public long getItemId(int at) { return at; }

    @Override
    public View getView(int position, View row, ViewGroup parent) {
        if (row == null) {
            row = activity.getLayoutInflater().inflate(
                    R.layout.item_cleanup_file, parent, false);
        }
        CleanFile one = files.get(position);
        ((TextView) row.findViewById(R.id.cleanup_name))
                .setText(one.name());
        String size = FormatUtils.formatSize(one.size);
        ((TextView) row.findViewById(R.id.cleanup_detail)).setText(
                one.kept == null ? size + " · " + shortPath(
                        one.file.getParent())
                        : activity.getString(R.string.cleanup_kept,
                                size + " · " + shortPath(
                                        one.file.getParent()),
                                shortPath(one.kept.path())));
        CheckBox check = row.findViewById(R.id.cleanup_check);
        boolean on = chosen.contains(one.path());
        check.setChecked(on);
        // Sem animar: a linha pode ter sido de outro ficheiro.
        check.jumpDrawablesToCurrentState();
        row.findViewById(R.id.cleanup_card).setBackgroundResource(
                on ? R.drawable.bg_card_selected : R.drawable.bg_card);
        thumbs.into(row.findViewById(R.id.cleanup_thumb), one);
        return row;
    }

    private String shortPath(String path) {
        return path.startsWith(root) ? path.substring(root.length())
                : path + "/";
    }
}
