package com.sergio.multidownload.utils.vault;

import android.content.Context;

import com.sergio.multidownload.R;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/** Rotulos de data do picker (Hoje/Ontem/data). */
public final class VaultDates {

    private VaultDates() { }

    public static String dayLabel(Context context, long dateMs) {
        Calendar day = Calendar.getInstance();
        day.setTimeInMillis(dateMs);
        Calendar today = Calendar.getInstance();
        if (sameDay(day, today)) {
            return context.getString(R.string.vault_today);
        }
        today.add(Calendar.DAY_OF_YEAR, -1);
        if (sameDay(day, today)) {
            return context.getString(R.string.vault_yesterday);
        }
        return new SimpleDateFormat("d 'de' MMMM 'de' yyyy",
                new Locale("pt", "PT")).format(day.getTime());
    }

    private static boolean sameDay(Calendar a, Calendar b) {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
                && a.get(Calendar.DAY_OF_YEAR)
                        == b.get(Calendar.DAY_OF_YEAR);
    }
}
