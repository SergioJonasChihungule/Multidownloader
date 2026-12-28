package com.sergio.multidownload.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ReportTextTest {
    private static final String PAGE =
            "https://site.example/ver?viewkey=abc&token=segredo";

    @Test public void linkKeepsOnlyWhatNamesTheVideo() {
        assertEquals("https://site.example/ver?viewkey=abc&…",
                ReportText.link(PAGE));
        assertEquals("https://youtu.be/abc?…",
                ReportText.link("https://youtu.be/abc?si=x"));
        assertEquals("https://site.example/a",
                ReportText.link("https://ana:senha@site.example/a"));
        assertEquals(ReportText.REMOVED, ReportText.link("nada"));
    }

    @Test public void signedLinksKeepOnlyTheServer() {
        String text = ReportText.error("HTTP 403 em https://cdn"
                + ".example/f/chave|x/v.mp4?sig=1 e " + PAGE, PAGE);
        assertEquals("HTTP 403 em https://cdn.example/… e "
                + "https://site.example/ver?viewkey=abc&…", text);
    }

    @Test public void removesSession() {
        String text = ReportText.error("GET falhou\nCookie: sid=segredo;"
                + " b=2\n{'Authorization': 'Bearer segredo'}\n"
                + "access_token=segredo\nERROR: fim", PAGE);
        assertFalse(text, text.contains("segredo"));
        assertTrue(text, text.endsWith("ERROR: fim"));
    }

    @Test public void keepsUsualYtDlpAdvice() {
        String text = "ERROR: Use --cookies-from-browser or --cookies "
                + "for the authentication";
        assertEquals(text, ReportText.error(text, PAGE));
    }

    @Test public void cutsFromTheStart() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 1000; i++) text.append("WARNING: x\n");
        String cut = ReportText.error(text + "ERROR: fim", PAGE);
        assertTrue(cut.length() < 2600);
        assertTrue(cut.endsWith("ERROR: fim"));
    }
}
