package com.sergio.multidownload.download.subtitle;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Que legendas do site acompanham o video: na lingua da app se
 *  as houver, senao as da lingua original. Nunca as que o YouTube
 *  traduz na hora: recusa-as quase sempre com HTTP 429. */
final class SubtitlePicker {
    private SubtitlePicker() { }

    /** Uma pagina com o video la dentro vem como lista de um so. */
    static JSONObject videoOf(JSONObject info) {
        JSONArray entries = info.optJSONArray("entries");
        JSONObject only = entries == null || entries.length() != 1
                ? null : entries.optJSONObject(0);
        return only == null ? info : only;
    }

    /** Faixas por ordem de preferencia, com o nome que o yt-dlp
     *  lhes da; vazia se o video nao tem legendas. */
    static List<String> rank(JSONObject info) {
        return rank(info, "pt");
    }

    /** wanted: a lingua da app, «pt» ou «en». */
    static List<String> rank(JSONObject info, String wanted) {
        List<String> manual = keys(info.optJSONObject("subtitles"));
        List<String> auto = keys(
                info.optJSONObject("automatic_captions"));
        Set<String> found = new LinkedHashSet<>();
        for (String exact : wanted.equals("en")
                ? new String[]{"en", "en-gb", "en-us"}
                : new String[]{"pt", "pt-pt", "pt-br"}) {
            for (String key : manual) {
                if (key.replace('_', '-').equalsIgnoreCase(exact)) {
                    found.add(key);
                }
            }
        }
        addLanguage(found, manual, wanted);
        addLanguage(found, auto, wanted);
        String original = info.isNull("language") ? ""
                : info.optString("language", "");
        for (String key : auto) {
            if (original.isEmpty() && key.endsWith("-orig")) {
                original = key;
            }
        }
        if (!original.isEmpty()) {
            addLanguage(found, manual, original);
            addLanguage(found, auto, original);
        }
        addLanguage(found, manual, "en");
        found.addAll(manual);
        found.addAll(auto);
        return new ArrayList<>(found);
    }

    /** Lingua em duas letras quando se conhece («por-PT» -> «pt»). */
    static String languageOf(String key) {
        String base = key.toLowerCase(Locale.ROOT)
                .split("[-_.]", 2)[0];
        if (base.length() != 3) return base;
        for (String two : Locale.getISOLanguages()) {
            if (base.equals(iso3(two))) return two;
        }
        return base;
    }

    /** Tres letras, como o MP4 guarda a lingua de uma faixa. */
    static String iso3(String language) {
        try {
            String code = Locale.forLanguageTag(language)
                    .getISO3Language();
            return code.isEmpty() ? "und" : code;
        } catch (java.util.MissingResourceException unknown) {
            return "und";
        }
    }

    private static void addLanguage(Set<String> found,
            List<String> keys, String language) {
        String wanted = languageOf(language);
        for (String key : keys) {
            if (languageOf(key).equals(wanted)) found.add(key);
        }
    }

    private static List<String> keys(JSONObject tracks) {
        List<String> keys = new ArrayList<>();
        if (tracks == null) return keys;
        for (Iterator<String> it = tracks.keys(); it.hasNext(); ) {
            String key = it.next();
            JSONArray formats = tracks.optJSONArray(key);
            if (formats == null || formats.length() == 0
                    || key.equals("live_chat")
                    || key.equals("danmaku")
                    || key.equals("rechat")) {
                continue;
            }
            JSONObject first = formats.optJSONObject(0);
            if (first != null && first.optString("url")
                    .contains("tlang=")) {
                continue;
            }
            keys.add(key);
        }
        return keys;
    }
}
