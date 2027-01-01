package com.sergio.multidownload.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

public class PlainTextTest {
    @Test public void letrasComEstilo() {
        for (String styled : new String[]{"𝐂𝐨𝐢𝐬𝐚𝐬 𝐃𝐞 𝐀𝐦𝐨𝐫",
                "𝓒𝓸𝓲𝓼𝓪𝓼 𝓓𝓮 𝓐𝓶𝓸𝓻", "ℂ𝕠𝕚𝕤𝕒𝕤 𝔻𝕖 𝔸𝕞𝕠𝕣",
                "Ｃｏｉｓａｓ Ｄｅ Ａｍｏｒ", "Ⓒⓞⓘⓢⓐⓢ Ⓓⓔ Ⓐⓜⓞⓡ",
                "Cᴏɪꜱᴀꜱ Dᴇ Aᴍᴏʀ"}) {
            assertEquals("Coisas De Amor", PlainText.of(styled));
        }
        assertEquals("AMOR 24", PlainText.of("🅐🅼🅾️🆁 𝟐𝟒"
                .replace("🅼", "🄼")));
        assertEquals("não", PlainText.of("𝐧𝐚\u0303𝐨"));
    }

    @Test public void oRestoFica() {
        for (String text : new String[]{"Canção nº 1ª – só 🙏🏽❤️",
                "Marca™ ℹ️ №5 m² ½ …", "日本語 العربية Привет 🇲🇿", ""}) {
            assertSame(text, PlainText.of(text));
        }
        assertEquals(null, PlainText.of(null));
    }

    @Test public void nomesDoVideo() throws Exception {
        JSONObject info = new JSONObject().put("title", "𝐀 b")
                .put("uploader", "𝐂𝐨𝐢𝐬𝐚𝐬").put("artist", JSONObject.NULL)
                .put("url", "https://x/𝐀");
        assertTrue(PlainText.fix(info));
        assertEquals("A b", info.getString("title"));
        assertEquals("Coisas", info.getString("uploader"));
        assertTrue(info.isNull("artist"));
        assertEquals("https://x/𝐀", info.getString("url"));
        assertFalse(PlainText.fix(info));
    }
}
