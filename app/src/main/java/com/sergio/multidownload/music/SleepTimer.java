package com.sergio.multidownload.music;

import android.os.SystemClock;

/** Temporizador para adormecer. So na thread principal. */
public final class SleepTimer {
    static final long FADE_MS = 10_000;
    private static long endAt;
    private static boolean endOfTrack;

    private SleepTimer() { }

    public static void start(int minutes) {
        endOfTrack = false;
        endAt = SystemClock.elapsedRealtime() + minutes * 60_000L;
        MusicService.refreshSettings();
    }

    public static void startEndOfTrack() {
        endAt = 0;
        endOfTrack = true;
        MusicService.refreshSettings();
    }

    public static void cancel() {
        endAt = 0;
        endOfTrack = false;
        MusicService.refreshSettings();
    }

    public static boolean isActive() {
        return endOfTrack || remainingMs() > 0;
    }

    public static boolean isEndOfTrack() { return endOfTrack; }

    public static long remainingMs() {
        return endAt == 0 ? 0 : Math.max(0,
                endAt - SystemClock.elapsedRealtime());
    }

    static boolean isDue() { return endAt != 0 && remainingMs() == 0; }
}
