package com.sergio.multidownload.download.subtitle;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

public class SubtitlePickerTest {
    private static final String TRACK = "[{'url':'https://x/a'}]";
    private static final String TRANSLATED =
            "[{'url':'https://x/a?tlang=pt'}]";

    private static String first(String json)
            throws Exception {
        return SubtitlePicker.rank(new JSONObject(json)).get(0);
    }

    @Test public void prefersPortuguese() throws Exception {
        assertEquals("pt-BR", first("{'language':'en','subtitles':{"
                + "'en':" + TRACK + ",'pt-BR':" + TRACK + "}}"));
        assertEquals("por-PT", first("{'subtitles':{'eng-US':" + TRACK
                + ",'por-PT':" + TRACK + "}}"));
        assertEquals("pt-orig", first("{'subtitles':{'en':" + TRACK
                + "},'automatic_captions':{'pt-orig':" + TRACK
                + "}}"));
    }

    @Test public void ignoresTranslatedAndChat() throws Exception {
        assertEquals("en-orig", first("{'subtitles':{'live_chat':"
                + TRACK + "},'automatic_captions':{'pt':" + TRANSLATED
                + ",'en-orig':" + TRACK + "}}"));
        assertTrue(SubtitlePicker.rank(new JSONObject(
                "{'subtitles':{'live_chat':" + TRACK
                        + "},'language':null}")).isEmpty());
    }

    @Test public void fallsBackToTheOriginalLanguage() throws Exception {
        assertEquals("ja", first("{'language':'ja','subtitles':{"
                + "'de':" + TRACK + ",'en':" + TRACK + ",'ja':"
                + TRACK + "}}"));
        assertEquals("fr", first("{'subtitles':{'de':" + TRACK
                + ",'fr':" + TRACK + "},'automatic_captions':{"
                + "'fr-orig':" + TRACK + "}}"));
        assertEquals("en", first("{'subtitles':{'de':" + TRACK
                + ",'en':" + TRACK + "}}"));
    }

    @Test public void opensAPageWithOneVideo() throws Exception {
        assertEquals("a", SubtitlePicker.videoOf(new JSONObject(
                "{'entries':[{'id':'a'}]}")).getString("id"));
        assertEquals("b", SubtitlePicker.videoOf(new JSONObject(
                "{'id':'b','entries':[{},{}]}")).getString("id"));
    }

    @Test public void namesTheLanguage() throws Exception {
        assertEquals("pt", SubtitlePicker.languageOf("por-PT"));
        assertEquals("en", SubtitlePicker.languageOf("en_US"));
        assertEquals("por", SubtitlePicker.iso3("pt"));
        assertEquals("und", SubtitlePicker.iso3("??"));
    }

    @Test
    public void englishFirstWhenTheAppIsInEnglish() throws Exception {
        JSONObject info = new JSONObject("{\"subtitles\":{"
                + "\"pt\":[{\"url\":\"a\"}],"
                + "\"en\":[{\"url\":\"b\"}]}}");
        assertEquals("en", SubtitlePicker.rank(info, "en").get(0));
        assertEquals("pt", SubtitlePicker.rank(info, "pt").get(0));
    }
}
