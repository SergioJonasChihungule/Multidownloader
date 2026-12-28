package com.sergio.multidownload.ui.video;

import android.app.Activity;
import android.content.res.Configuration;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.sergio.multidownload.R;

import java.util.List;

/** Opcoes do leitor, nas cores do tema: em baixo com o telemovel
 *  ao alto, a direita com ele deitado. */
final class PlayerSheet {

    static final class Item {
        final int icon;
        final String text;
        final String detail;
        final boolean checked;
        final Runnable action;

        /** icon 0 = sem icone; detail null = sem segunda linha. */
        Item(int icon, String text, String detail, boolean checked,
             Runnable action) {
            this.icon = icon;
            this.text = text;
            this.detail = detail;
            this.checked = checked;
            this.action = action;
        }

        static Item choice(String text, boolean checked,
                           Runnable action) {
            return new Item(0, text, null, checked, action);
        }
    }

    private final Activity activity;
    private final FrameLayout scrim;
    private final View card;
    private final TextView title;
    private final View back;
    private final ScrollView scroll;
    private final LinearLayout list;
    private Runnable onBack;

    PlayerSheet(Activity activity) {
        this.activity = activity;
        scrim = activity.findViewById(R.id.video_sheet);
        card = activity.findViewById(R.id.video_sheet_card);
        title = activity.findViewById(R.id.video_sheet_title);
        back = activity.findViewById(R.id.video_sheet_back);
        scroll = activity.findViewById(R.id.video_sheet_scroll);
        list = activity.findViewById(R.id.video_sheet_list);
        scrim.setOnClickListener(v -> close());
        back.setOnClickListener(v -> goBack());
    }

    boolean isOpen() { return scrim.getVisibility() == View.VISIBLE; }

    /** goBack: menu de onde se veio, ou null. */
    void show(String heading, List<Item> items, Runnable goBack) {
        onBack = goBack;
        title.setText(heading);
        back.setVisibility(goBack == null ? View.GONE : View.VISIBLE);
        list.removeAllViews();
        for (Item item : items) list.addView(row(item));
        scroll.scrollTo(0, 0);
        place();
        scrim.setVisibility(View.VISIBLE);
        scrim.bringToFront();
    }

    private View row(Item item) {
        View row = activity.getLayoutInflater().inflate(
                R.layout.item_player_option, list, false);
        ImageView icon = row.findViewById(R.id.option_icon);
        TextView text = row.findViewById(R.id.option_text);
        TextView detail = row.findViewById(R.id.option_detail);
        if (item.icon == 0) {
            icon.setVisibility(View.GONE);
        } else {
            icon.setImageResource(item.icon);
        }
        text.setText(item.text);
        detail.setText(item.detail);
        detail.setVisibility(item.detail == null
                ? View.GONE : View.VISIBLE);
        row.findViewById(R.id.option_check).setVisibility(item.checked
                ? View.VISIBLE : View.GONE);
        row.setSelected(item.checked);
        row.setOnClickListener(v -> {
            close();
            item.action.run();
        });
        return row;
    }

    void close() {
        onBack = null;
        scrim.setVisibility(View.GONE);
    }

    /** false = nao estava aberto. */
    boolean goBack() {
        if (!isOpen()) return false;
        Runnable previous = onBack;
        close();
        if (previous != null) previous.run();
        return true;
    }

    /** Chamar tambem quando o ecra roda. */
    void place() {
        boolean landscape = activity.getResources().getConfiguration()
                .orientation == Configuration.ORIENTATION_LANDSCAPE;
        float density = activity.getResources().getDisplayMetrics()
                .density;
        FrameLayout.LayoutParams params =
                (FrameLayout.LayoutParams) card.getLayoutParams();
        params.gravity = landscape ? Gravity.END | Gravity.BOTTOM
                : Gravity.BOTTOM;
        params.width = landscape ? Math.round(360 * density)
                : FrameLayout.LayoutParams.MATCH_PARENT;
        // Ao alto, o video continua a ver-se por cima.
        params.topMargin = landscape ? params.bottomMargin
                : ((View) scrim.getParent()).getHeight() * 3 / 10;
        card.setLayoutParams(params);
    }

    void setInsets(int left, int top, int right, int bottom) {
        scrim.setPadding(left, top, right, bottom);
    }
}
