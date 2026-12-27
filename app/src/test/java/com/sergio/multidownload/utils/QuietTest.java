package com.sergio.multidownload.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class QuietTest {
    @Test public void dizOSitioMasNuncaAMensagem() {
        String text = Quiet.describe(new IllegalStateException(
                "https://ex.com/v?token=segredo"));
        assertTrue(text, text.contains("QuietTest."));
        assertTrue(text, text.contains("IllegalStateException"));
        assertFalse(text, text.contains("segredo"));
    }
}
