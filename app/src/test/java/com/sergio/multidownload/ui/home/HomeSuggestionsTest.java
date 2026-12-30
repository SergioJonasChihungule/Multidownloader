package com.sergio.multidownload.ui.home;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class HomeSuggestionsTest {
    private static final String LINK =
            "https://www.facebook.com/watch/?v=1";
    private static final List<String> NONE = Collections.emptyList();

    private static String rows(String typed, String link,
                               List<String> recent,
                               List<String> suggested) {
        StringBuilder text = new StringBuilder();
        for (HomeSuggestions.Row row : HomeSuggestions.rows(typed, link,
                recent, suggested)) {
            text.append(row.kind.name().charAt(0)).append(':')
                    .append(row.text).append('|');
        }
        return text.toString();
    }

    @Test public void matchesPartOfLink() {
        assertTrue(HomeSuggestions.matches(LINK, "http"));
        assertTrue(HomeSuggestions.matches(LINK, "Facebook"));
        assertFalse(HomeSuggestions.matches(LINK, "kizomba"));
    }

    @Test public void emptyFieldSuggestsLink() {
        assertTrue(HomeSuggestions.matches(LINK, null));
        assertTrue(HomeSuggestions.matches(LINK, " "));
    }

    @Test public void nothingToSuggest() {
        assertFalse(HomeSuggestions.matches(null, "http"));
        assertFalse(HomeSuggestions.matches(LINK, LINK));
    }

    @Test public void emptyFieldShowsLinkThenRecent() {
        assertEquals("L:" + LINK + "|R:kizomba|R:semba|",
                rows("", LINK, Arrays.asList("kizomba", "semba"), NONE));
    }

    @Test public void typingFiltersRecentAndSkipsRepeated() {
        assertEquals("R:Canção nova|S:cancao triste|",
                rows("cancao", null,
                        Arrays.asList("Canção nova", "semba", "cancao"),
                        Arrays.asList("cancao", "canção nova",
                                "cancao triste")));
    }

    @Test public void listStaysShort() {
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 20; i++) many.add("a" + i);
        assertEquals(8, HomeSuggestions.rows("", null, many, NONE)
                .size());
        List<String> others = new ArrayList<>();
        for (int i = 0; i < 20; i++) others.add("ab" + i);
        assertEquals(9, HomeSuggestions.rows("a", null, many, others)
                .size());
    }

    @Test public void historyKeepsLatestOnce() {
        List<String> list = new ArrayList<>();
        for (int i = 0; i < 40; i++) SearchHistory.add(list, "q" + i);
        SearchHistory.add(list, "Q35");
        assertEquals(SearchHistory.MAX, list.size());
        assertEquals("Q35", list.get(0));
        assertFalse(list.contains("q35"));
        assertTrue(SearchHistory.read("x").isEmpty());
        assertEquals(Arrays.asList("a", "b"),
                SearchHistory.read("[\"a\",\"\",\"b\"]"));
    }

    @Test public void readsYouTubeAnswer() throws Exception {
        assertEquals(Arrays.asList("kizomba 2026", "kizomba música"),
                YouTubeSuggest.parse("[\"kizomba\",[\"kizomba 2026\","
                        + "\"kizomba música\"],[],{\"google:x\":[1]}]"));
        assertTrue(YouTubeSuggest.parse("[\"zzz\"]").isEmpty());
    }

    @Test public void linksAreNotSearches() {
        assertTrue(YouTubeSuggest.worthAsking("kizomba"));
        assertFalse(YouTubeSuggest.worthAsking(""));
        assertFalse(YouTubeSuggest.worthAsking("https:/"));
        assertFalse(YouTubeSuggest.worthAsking("www.face"));
        assertFalse(YouTubeSuggest.worthAsking("vê " + LINK));
    }
}
