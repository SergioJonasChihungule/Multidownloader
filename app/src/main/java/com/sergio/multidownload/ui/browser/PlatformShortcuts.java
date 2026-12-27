package com.sergio.multidownload.ui.browser;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.sergio.multidownload.R;

/** Grelha de plataformas do ecra Mais. Extraido de
 *  MainActivity sem mudar comportamento. */
public final class PlatformShortcuts {

    private PlatformShortcuts() { }

    public static void build(Activity activity,
            LinearLayout grid,
            java.util.function.Consumer<String> openBrowser) {
        // Icones reais/reconheciveis das plataformas, desenhados
        // em vector XML proprio (ic_platform_*), sobre circulos
        // com as cores da marca.
        String[][] platforms = {
                {"Facebook", "ic_platform_facebook", "24,119,242", "https://www.facebook.com/"},
                {"YouTube", "ic_platform_youtube", "255,0,0", "https://www.youtube.com/"},
                {"Instagram", "ic_platform_instagram", "225,48,108", "https://www.instagram.com/"},
                {"TikTok", "ic_platform_tiktok", "0,0,0", "https://www.tiktok.com/"},
                {"X", "ic_platform_x", "0,0,0", "https://x.com/"},
                {"Vimeo", "ic_platform_vimeo", "26,183,234", "https://vimeo.com/"},
                {"Twitch", "ic_platform_twitch", "145,70,255", "https://www.twitch.tv/"},
                {"SoundCloud", "ic_platform_soundcloud", "255,85,0", "https://soundcloud.com/"},
        };
        LinearLayout row = null;
        for (int i = 0; i < platforms.length; i++) {
            if (i % 4 == 0) {
                row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                grid.addView(row);
            }
            final String[] platform = platforms[i];
            View cell = activity.getLayoutInflater().inflate(
                    R.layout.item_platform, row, false);
            android.widget.ImageView iconImage =
                    cell.findViewById(R.id.platform_icon_image);
            int res = activity.getResources().getIdentifier(platform[1],
                    "drawable", activity.getPackageName());
            iconImage.setImageResource(res);
            iconImage.setContentDescription(platform[0]);
            String[] rgb = platform[2].split(",");
            GradientDrawable circle;
            if ("Instagram".equals(platform[0])) {
                // Gradiente da marca: roxo -> rosa -> laranja.
                circle = new GradientDrawable(
                        GradientDrawable.Orientation.BL_TR,
                        new int[]{Color.rgb(64, 93, 230),
                                Color.rgb(131, 58, 180),
                                Color.rgb(225, 48, 108),
                                Color.rgb(253, 29, 29),
                                Color.rgb(252, 176, 69)});
            } else {
                circle = new GradientDrawable();
                circle.setColor(Color.rgb(Integer.parseInt(rgb[0]),
                        Integer.parseInt(rgb[1]),
                        Integer.parseInt(rgb[2])));
            }
            circle.setShape(GradientDrawable.OVAL);
            cell.findViewById(R.id.platform_icon_bg)
                    .setBackground(circle);
            TextView name = cell.findViewById(R.id.platform_name);
            name.setText(platform[0]);
            cell.setOnClickListener(v -> openBrowser.accept(platform[3]));
            row.addView(cell);
        }
    }
}
