package com.sergio.multidownload.utils;

import org.json.JSONException;
import org.json.JSONObject;

import java.text.Normalizer;

/** Letras «com estilo» (𝐂𝐨𝐢𝐬𝐚𝐬, 𝓒𝓸𝓲𝓼𝓪𝓼, Ⓒⓞⓘⓢⓐⓢ, ᴄᴏɪꜱᴀꜱ): nao sao
 *  um tipo de letra, sao outros caracteres, que o leitor de tags do
 *  Android mostra como «????» e que a pesquisa nao encontra. Passam a
 *  letras normais; emojis, acentos e outros alfabetos ficam. */
public final class PlainText {
    private static final String SMALL =
            "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘʀꜱᴛᴜᴠᴡʏᴢ";
    private static final String SMALL_PLAIN =
            "abcdefghijklmnoprstuvwyz";
    private static final String[] INFO_FIELDS = {"title", "fulltitle",
            "track", "artist", "creator", "uploader", "channel",
            "album"};

    private PlainText() { }

    public static String of(String text) {
        if (text == null) return null;
        StringBuilder out = null;
        int step;
        for (int i = 0; i < text.length(); i += step) {
            int c = text.codePointAt(i);
            step = Character.charCount(c);
            String plain = c < 0x250 ? null : letter(c);
            if (plain != null) {
                if (out == null) {
                    out = new StringBuilder(text.length())
                            .append(text, 0, i);
                }
                out.append(plain);
                // Pedido de desenho em emoji (🅰️), ja sem emoji.
                int next = i + step;
                if (next < text.length()
                        && text.charAt(next) == '\uFE0F') step++;
            } else if (out != null) {
                out.appendCodePoint(c);
            }
        }
        // Um acento solto junta-se agora a letra: 𝐚 + ̃ = ã.
        return out == null ? text : Normalizer.normalize(out,
                Normalizer.Form.NFC);
    }

    /** Letra normal correspondente, ou null se c ja o for. */
    private static String letter(int c) {
        int small = SMALL.indexOf(c);
        if (small >= 0) return SMALL_PLAIN.substring(small, small + 1);
        // 🅐 e 🅰: o Unicode nao diz que letra sao.
        if (c >= 0x1F150 && c <= 0x1F169) return latin(c - 0x1F150);
        if (c >= 0x1F170 && c <= 0x1F189) return latin(c - 0x1F170);
        // Matematicas, de largura inteira, dentro de circulo ou
        // quadrado, ℂ ℍ ℝ..., pequenas em cima da linha.
        boolean styled = c >= 0x1D400 && c <= 0x1D7FF
                || c >= 0xFF01 && c <= 0xFF5E
                || c >= 0x24B6 && c <= 0x24E9
                || c >= 0x1F130 && c <= 0x1F149
                || c >= 0x2100 && c <= 0x2134
                || c >= 0x213C && c <= 0x214F
                || c >= 0x1D2C && c <= 0x1D6A
                || c >= 0x1D9C && c <= 0x1DBB
                || c >= 0x2B0 && c <= 0x2B8
                || c >= 0x2E1 && c <= 0x2E3
                || c == 0x2071 || c == 0x207F;
        if (!styled) return null;
        String same = new String(Character.toChars(c));
        String plain = Normalizer.normalize(same, Normalizer.Form.NFKC);
        // So um caracter por outro: ™ e № ficam como estao.
        return plain.equals(same)
                || plain.codePointCount(0, plain.length()) != 1
                ? null : plain;
    }

    private static String latin(int index) {
        return String.valueOf((char) ('A' + index));
    }

    /** Nomes de um video do yt-dlp; true se mudou algum. */
    public static boolean fix(JSONObject info) throws JSONException {
        boolean changed = false;
        for (String field : INFO_FIELDS) {
            Object value = info.opt(field);
            if (!(value instanceof String)) continue;
            String plain = of((String) value);
            if (plain.equals(value)) continue;
            info.put(field, plain);
            changed = true;
        }
        return changed;
    }
}
