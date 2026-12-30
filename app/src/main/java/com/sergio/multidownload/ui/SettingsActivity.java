package com.sergio.multidownload.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.LocaleManager;
import android.app.NotificationManager;
import android.app.UiModeManager;
import android.content.Intent;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.LocaleList;
import android.provider.Settings;
import android.view.View;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.sergio.multidownload.ui.home.SearchHistory;
import com.sergio.multidownload.ui.identify.IdentifyTile;
import com.sergio.multidownload.R;
import com.sergio.multidownload.crash.CrashLog;
import com.sergio.multidownload.data.AppSettings;
import com.sergio.multidownload.music.MusicService;
import com.sergio.multidownload.music.MusicSettings;
import com.sergio.multidownload.utils.Lang;

import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Definicoes: idioma, tema, downloads, permissoes e versao. */
public final class SettingsActivity extends Activity {
    private static final String SOURCE =
            "https://github.com/SergioJonasChihungule/Multidownloader";
    /** "" = o do telemovel; pela ordem em que aparecem. */
    private static final String[] LANGUAGES = {"", "pt", "en"};

    private AppSettings settings;
    private LinearLayout list;
    /** Grupo a que as linhas se juntam. */
    private LinearLayout card;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Lang.update(this);
        settings = new AppSettings(this);
        setContentView(R.layout.activity_settings);
        list = findViewById(R.id.settings_list);
        findViewById(R.id.settings_back)
                .setOnClickListener(v -> finish());
        findViewById(R.id.settings_root)
                .setOnApplyWindowInsetsListener((v, insets) -> {
                    Insets bars = insets.getInsets(
                            WindowInsets.Type.systemBars()
                                    | WindowInsets.Type.displayCutout());
                    v.setPadding(bars.left, bars.top, bars.right,
                            bars.bottom);
                    return WindowInsets.CONSUMED;
                });
    }

    @Override
    protected void onResume() {
        super.onResume();
        CrashLog.movePending(this);
        // As permissoes podem ter mudado la fora.
        show();
    }

    private void show() {
        list.removeAllViews();
        section(R.string.settings_general);
        choice(R.string.settings_language, languageNames(),
                languageIndex(), null, this::setLanguage);
        choice(R.string.settings_theme,
                getResources().getStringArray(R.array.settings_themes),
                settings.theme(), null, this::chooseTheme);

        section(R.string.settings_downloads);
        String[] formats = getResources()
                .getStringArray(R.array.settings_formats);
        choice(R.string.settings_format, formats, settings.format(),
                getString(R.string.settings_format_detail,
                        formats[settings.format()]),
                settings::setFormat);
        String[] qualities = new String[AppSettings.QUALITIES.length];
        int quality = 0;
        for (int i = 0; i < qualities.length; i++) {
            qualities[i] = AppSettings.QUALITIES[i] + "p";
            if (AppSettings.QUALITIES[i] == settings.quality()) {
                quality = i;
            }
        }
        choice(R.string.settings_quality, qualities, quality,
                getString(R.string.settings_quality_value,
                        settings.quality()),
                which -> settings.setQuality(
                        AppSettings.QUALITIES[which]));
        toggle(R.string.settings_wifi_only,
                R.string.settings_wifi_only_detail,
                settings.wifiOnly(), settings::setWifiOnly);
        toggle(R.string.settings_subtitles,
                R.string.settings_subtitles_detail,
                settings.subtitles(), settings::setSubtitles);
        toggle(R.string.settings_lyrics,
                R.string.settings_lyrics_detail,
                settings.lyrics(), settings::setLyrics);

        section(R.string.settings_search);
        toggle(R.string.settings_suggestions,
                R.string.settings_suggestions_detail,
                settings.suggestions(), settings::setSuggestions);
        int searches = SearchHistory.all(this).size();
        row(R.string.settings_searches, searches == 0
                        ? getString(R.string.settings_searches_none)
                        : getResources().getQuantityString(
                                R.plurals.settings_searches_count,
                                searches, searches),
                searches == 0 ? null : v -> {
                    SearchHistory.clear(this);
                    show();
                });

        MusicSettings music = new MusicSettings(this);
        section(R.string.nav_music);
        toggle(R.string.music_same_volume,
                R.string.music_same_volume_detail,
                music.sameVolume(), on -> {
                    music.setSameVolume(on);
                    MusicService.refreshSettings();
                });

        section(R.string.identify_open);
        row(R.string.identify_tile_add,
                getString(R.string.identify_tile_detail),
                v -> IdentifyTile.offer(this));

        section(R.string.settings_permissions);
        row(R.string.settings_files,
                allowed(Environment.isExternalStorageManager()),
                v -> open(new Intent(Settings
                        .ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName()))));
        row(R.string.settings_microphone,
                allowed(checkSelfPermission(
                        android.Manifest.permission.RECORD_AUDIO)
                        == android.content.pm.PackageManager
                                .PERMISSION_GRANTED),
                v -> open(new Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package",
                                getPackageName(), null))));
        row(R.string.settings_notifications,
                allowed(getSystemService(NotificationManager.class)
                        .areNotificationsEnabled()),
                v -> open(new Intent(
                        Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE,
                                getPackageName())));

        section(R.string.settings_errors);
        int errors = CrashLog.files(this).size();
        row(R.string.settings_errors_saved, errors == 0
                        ? getString(R.string.settings_errors_none)
                        : getResources().getQuantityString(
                                R.plurals.settings_errors_count,
                                errors, errors),
                errors == 0 ? null
                        : v -> new CrashDialog(this, this::show).open());

        section(R.string.settings_about);
        row(R.string.settings_version, version(), null);
        row(R.string.settings_source, SOURCE.substring(8),
                v -> open(new Intent(Intent.ACTION_VIEW,
                        Uri.parse(SOURCE))));
        TextView notice = new TextView(this);
        notice.setText(R.string.notice);
        notice.setTextColor(getColor(R.color.text_hint));
        notice.setTextSize(13);
        notice.setPadding(dp(8), dp(18), dp(8), 0);
        list.addView(notice);
    }

    // ------------------------------------------------------ escolhas

    private String[] languageNames() {
        return new String[]{
                getString(R.string.settings_language_system),
                "Português", "English"};
    }

    private int languageIndex() {
        LocaleList chosen = getSystemService(LocaleManager.class)
                .getApplicationLocales();
        if (chosen.isEmpty()) return 0;
        return "pt".equals(chosen.get(0).getLanguage()) ? 1 : 2;
    }

    /** O Android guarda a escolha e refaz os ecras abertos. */
    private void setLanguage(int which) {
        getSystemService(LocaleManager.class).setApplicationLocales(
                LocaleList.forLanguageTags(LANGUAGES[which]));
    }

    private void chooseTheme(int which) {
        settings.setTheme(which);
        getSystemService(UiModeManager.class).setApplicationNightMode(
                which == AppSettings.THEME_LIGHT
                        ? UiModeManager.MODE_NIGHT_NO
                        : which == AppSettings.THEME_DARK
                        ? UiModeManager.MODE_NIGHT_YES
                        : UiModeManager.MODE_NIGHT_AUTO);
    }

    private String allowed(boolean yes) {
        return getString(yes ? R.string.settings_allowed
                : R.string.settings_not_allowed);
    }

    private String version() {
        try {
            return getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager
                .NameNotFoundException impossible) {
            return "";
        }
    }

    private void open(Intent intent) {
        try {
            startActivity(intent);
        } catch (RuntimeException refused) {
            Toast.makeText(this, R.string.settings_open_failed,
                    Toast.LENGTH_LONG).show();
        }
    }

    // -------------------------------------------------------- linhas

    private void section(int title) {
        TextView name = new TextView(this);
        name.setText(title);
        name.setTextColor(getColor(R.color.nav_selected));
        name.setTextSize(14);
        name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        name.setPadding(dp(8), dp(18), dp(8), dp(8));
        name.setAccessibilityHeading(true);
        list.addView(name);
        card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setClipToOutline(true);
        list.addView(card);
    }

    private View row(int name, String detail,
                     View.OnClickListener onClick) {
        View row = getLayoutInflater().inflate(
                R.layout.item_setting, card, false);
        ((TextView) row.findViewById(R.id.setting_name)).setText(name);
        ((TextView) row.findViewById(R.id.setting_detail))
                .setText(detail);
        if (onClick != null) row.setOnClickListener(onClick);
        card.addView(row);
        return row;
    }

    /** detail: por omissao, o que esta escolhido. */
    private void choice(int name, String[] options, int chosen,
                        String detail, IntConsumer onChoose) {
        row(name, detail == null ? options[chosen] : detail, v ->
                new AlertDialog.Builder(this)
                        .setTitle(name)
                        .setSingleChoiceItems(options, chosen,
                                (dialog, which) -> {
                                    dialog.dismiss();
                                    if (which == chosen) return;
                                    onChoose.accept(which);
                                    show();
                                })
                        .setNegativeButton(R.string.cancel, null)
                        .show());
    }

    private void toggle(int name, int detail, boolean on,
                        Consumer<Boolean> onChange) {
        View row = row(name, getString(detail), null);
        Switch toggle = row.findViewById(R.id.setting_switch);
        toggle.setVisibility(View.VISIBLE);
        toggle.setChecked(on);
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility
                            .AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Switch.class.getName());
                info.setCheckable(true);
                info.setChecked(toggle.isChecked());
            }
        });
        row.setOnClickListener(v -> {
            toggle.toggle();
            onChange.accept(toggle.isChecked());
        });
    }

    private int dp(int value) {
        return Math.round(value
                * getResources().getDisplayMetrics().density);
    }
}
