package com.sergio.multidownload.utils;

import android.content.Context;

import com.sergio.multidownload.R;

import java.util.Locale;

/** Idioma em que a app esta (portugues ou ingles), para o codigo
 *  que nao tem um Context a mao e para o que fica gravado.
 *
 *  O estado e o detalhe de cada download gravam-se SEMPRE em
 *  portugues: a fila, as notificacoes e os Recentes decidem por
 *  eles («Pausado», «Guardado»...). Só ao mostrar e que passam por
 *  show(), e por isso mudar de idioma traduz tambem os antigos. */
public final class Lang {
    private static volatile boolean english;

    private Lang() { }

    /** No arranque e sempre que o idioma muda. */
    public static void update(Context context) {
        english = context.getResources().getBoolean(R.bool.english);
    }

    static void setEnglish(boolean on) { english = on; }

    public static boolean isEnglish() { return english; }

    public static Locale locale() {
        return english ? Locale.UK : Locale.forLanguageTag("pt-PT");
    }

    public static String pick(String portuguese, String inEnglish) {
        return english ? inEnglish : portuguese;
    }

    /** «1.5» como se escreve no idioma da app. */
    public static String decimal(String value) {
        return english ? value : value.replace('.', ',');
    }

    /** Estado ou detalhe gravado, pronto a mostrar. */
    public static String show(String stored) {
        if (stored == null || stored.isEmpty()) return stored;
        return english ? StoredText.toEnglish(stored)
                : StoredText.toPortuguese(stored);
    }
}
