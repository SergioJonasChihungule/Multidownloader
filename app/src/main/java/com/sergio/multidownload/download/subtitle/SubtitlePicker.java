package com.sergio.multidownload.download.subtitle;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Que legendas do site acompanham o video: sempre as da lingua
 *  original; so na falta delas (ou se o site nao disser qual e) as
 *  da lingua da app. Nunca as que o YouTube traduz na hora:
 *  recusa-as quase sempre com HTTP 429. */
public final class SubtitlePicker {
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
        String original = originalOf(info, auto);
        if (!original.isEmpty()) {
            addExact(found, manual, original);
            addLanguage(found, manual, original);
            addLanguage(found, auto, original);
        }
        for (String exact : wanted.equals("en")
                ? new String[]{"en", "en-gb", "en-us"}
                : new String[]{"pt", "pt-pt", "pt-br"}) {
            addExact(found, manual, exact);
        }
        addLanguage(found, manual, wanted);
        addLanguage(found, auto, wanted);
        addLanguage(found, manual, "en");
        found.addAll(manual);
        found.addAll(auto);
        return new ArrayList<>(found);
    }

    /** Legendas feitas a mao na lingua original, para a letra das
     *  musicas; null se nao houver ou se o site nao disser que
     *  lingua e. */
    public static String originalManual(JSONObject page) {
        JSONObject info = videoOf(page);
        String original = originalOf(info,
                keys(info.optJSONObject("automatic_captions")));
        if (original.isEmpty()) return null;
        List<String> manual = keys(info.optJSONObject("subtitles"));
        Set<String> found = new LinkedHashSet<>();
        addExact(found, manual, original);
        addLanguage(found, manual, original);
        return found.isEmpty() ? null : found.iterator().next();
    }

    /** O nome da faixa para o yt-dlp, que o le como expressao
     *  regular. */
    public static String pattern(String track) {
        return track.replaceAll("([^A-Za-z0-9_-])", "\\\\$1");
    }

    private static String originalOf(JSONObject info,
            List<String> auto) {
        if (!info.isNull("language")
                && !info.optString("language").isEmpty()) {
            return info.optString("language");
        }
        for (String key : auto) {
            if (key.endsWith("-orig")) return key;
        }
        return "";
    }

    private static void addExact(Set<String> found,
            List<String> keys, String name) {
        for (String key : keys) {
            if (key.replace('_', '-').equalsIgnoreCase(
                    name.replace('_', '-'))) {
                found.add(key);
            }
        }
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
