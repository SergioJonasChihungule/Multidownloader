package com.sergio.multidownload.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;

/** O que se escolhe no ecra Definicoes. O idioma nao esta aqui:
 *  guarda-o o Android (LocaleManager), que tambem o mostra nas
 *  definicoes do telemovel. */
public final class AppSettings {
    public static final int THEME_SYSTEM = 0;
    public static final int THEME_LIGHT = 1;
    public static final int THEME_DARK = 2;

    public static final int FORMAT_VIDEO = 0;
    public static final int FORMAT_MP3 = 1;
    public static final int FORMAT_M4A = 2;

    public static final int[] QUALITIES = {1080, 720, 480, 360};

    public static final String WIFI_ONLY = "wifi_only";

    private final SharedPreferences prefs;

    public AppSettings(Context context) {
        prefs = context.getSharedPreferences("settings",
                Context.MODE_PRIVATE);
    }

    public SharedPreferences prefs() { return prefs; }

    public int theme() { return prefs.getInt("theme", THEME_SYSTEM); }
    public void setTheme(int value) { put("theme", value); }

    /** Formato ja escolhido ao abrir o dialogo de download. */
    public int format() { return prefs.getInt("format", FORMAT_VIDEO); }
    public void setFormat(int value) { put("format", value); }

    public int quality() { return prefs.getInt("quality", 720); }
    public void setQuality(int value) { put("quality", value); }

    public boolean wifiOnly() { return prefs.getBoolean(WIFI_ONLY, false); }
    public void setWifiOnly(boolean on) { put(WIFI_ONLY, on); }

    public boolean subtitles() { return prefs.getBoolean("subtitles", true); }
    public void setSubtitles(boolean on) { put("subtitles", on); }

    public boolean lyrics() { return prefs.getBoolean("lyrics", true); }
    public void setLyrics(boolean on) { put("lyrics", on); }

    /** Sugestoes do YouTube enquanto se escreve uma pesquisa. */
    public boolean suggestions() {
        return prefs.getBoolean("suggestions", true);
    }
    public void setSuggestions(boolean on) { put("suggestions", on); }

    /** «So por Wi-Fi» ligado e o telemovel nos dados moveis. */
    public boolean blocks(NetworkCapabilities network) {
        return wifiOnly() && network != null && network.hasTransport(
                NetworkCapabilities.TRANSPORT_CELLULAR);
    }

    public static boolean isBlockedNow(Context context) {
        ConnectivityManager manager = context.getSystemService(
                ConnectivityManager.class);
        return manager != null && new AppSettings(context).blocks(
                manager.getNetworkCapabilities(
                        manager.getActiveNetwork()));
    }

    private void put(String key, boolean value) {
        prefs.edit().putBoolean(key, value).apply();
    }

    private void put(String key, int value) {
        prefs.edit().putInt(key, value).apply();
    }
}
