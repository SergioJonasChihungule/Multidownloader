package com.sergio.multidownload.ui.home;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LinkSuggestionsTest {
    private static final String LINK =
            "https://www.facebook.com/watch/?v=1";

    @Test public void matchesPartOfLink() {
        assertTrue(LinkSuggestions.matches(LINK, "http"));
        assertTrue(LinkSuggestions.matches(LINK, "Facebook"));
        assertFalse(LinkSuggestions.matches(LINK, "kizomba"));
    }

    @Test public void emptyFieldSuggestsLink() {
        assertTrue(LinkSuggestions.matches(LINK, null));
        assertTrue(LinkSuggestions.matches(LINK, " "));
    }

    @Test public void nothingToSuggest() {
        assertFalse(LinkSuggestions.matches(null, "http"));
        assertFalse(LinkSuggestions.matches(LINK, LINK));
    }
}
