package com.sergio.multidownload.music;

import android.content.Context;
import android.content.SharedPreferences;

/** Preferencias do reprodutor de musica. */
public final class MusicSettings {
    private final SharedPreferences prefs;

    public MusicSettings(Context context) {
        prefs = context.getSharedPreferences("music",
                Context.MODE_PRIVATE);
    }

    public boolean shuffled() { return prefs.getBoolean("shuffled", false); }
    public void setShuffled(boolean on) { put("shuffled", on); }

    /** 10 s enquanto nao se escolhe outra; 0 e desligada. */
    public int fadeSeconds() { return prefs.getInt("fade", 10); }
    public void setFadeSeconds(int value) { put("fade", value); }

    /** Todas as musicas a soar com o mesmo volume. */
    public boolean sameVolume() {
        return prefs.getBoolean("same_volume", true);
    }
    public void setSameVolume(boolean on) { put("same_volume", on); }

    public int repeatMode() { return prefs.getInt("repeat", 0); }
    void setRepeatMode(int mode) { put("repeat", mode); }

    public int tab() { return prefs.getInt("tab", 0); }
    public void setTab(int tab) { put("tab", tab); }

    /** Do mais recente ao mais antigo enquanto nao se escolhe outra. */
    public int sort() { return prefs.getInt("order", MusicLibrary.SORT_ADDED); }
    public void setSort(int sort) { put("order", sort); }

    public boolean eqOn() { return prefs.getBoolean("eq_on", false); }
    public void setEqOn(boolean on) { put("eq_on", on); }

    /** Ganhos em dB nas frequencias de EqCurve.POINTS_HZ. */
    public float[] eqGains() {
        return EqCurve.parse(prefs.getString("eq_gains", ""));
    }

    public void setEqGains(float[] gains) {
        prefs.edit().putString("eq_gains", EqCurve.format(gains)).apply();
    }

    /** 0..1000, como no BassBoost/Virtualizer do Android. */
    public int bass() { return prefs.getInt("bass", 0); }
    public void setBass(int value) { put("bass", value); }

    public int surround() { return prefs.getInt("surround", 0); }
    public void setSurround(int value) { put("surround", value); }

    int queueIndex() { return prefs.getInt("queue_index", 0); }
    long queuePosition() { return prefs.getLong("queue_position", 0); }

    void setQueuePosition(int index, long positionMs) {
        prefs.edit().putInt("queue_index", index)
                .putLong("queue_position", positionMs).apply();
    }

    private void put(String key, boolean value) {
        prefs.edit().putBoolean(key, value).apply();
    }

    private void put(String key, int value) {
        prefs.edit().putInt(key, value).apply();
    }
}
