package com.sergio.multidownload.lyrics;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Diz se um resultado do LRCLIB e mesmo a musica pedida. So o
 *  titulo nao chega: ha muitas musicas com o mesmo nome. */
final class LyricsMatch {
    /** Palavras de canais e titulos de video que nao dizem nada
     *  sobre a musica nem sobre o artista. */
    private static final Set<String> NOISE = new HashSet<>(
            Arrays.asList("official", "oficial", "vevo", "topic",
                    "channel", "canal", "music", "musica", "tv",
                    "the", "video", "audio", "clipe", "videoclipe",
                    "letra", "lyrics", "hd", "4k"));
    private static final String DASH = "\\s+[-\u2013\u2014|]\\s+";

    private LyricsMatch() { }

    /** Sem artista (no campo ou em "Artista - Musica") nao ha como
     *  confirmar de quem e a letra. */
    static boolean canCheck(String title, String artist) {
        return !words(artist).isEmpty()
                || clean(title).split(DASH).length > 1;
    }

    static boolean matches(String title, String artist,
                           String foundTitle, String foundArtist) {
        List<String> found = words(clean(foundTitle));
        if (found.isEmpty() || words(foundArtist).isEmpty()) return false;
        String wanted = clean(title);
        return sameArtist(artist, foundArtist)
                ? sameSong(wanted, artist, found, foundArtist)
                : artistInTitle(wanted, found, foundArtist);
    }

    /** "Artista - Musica" ou "Musica - Artista". */
    private static boolean artistInTitle(String title,
            List<String> found, String foundArtist) {
        String[] parts = title.split(DASH);
        for (int i = 0; i < parts.length && parts.length > 1; i++) {
            if (!sameArtist(parts[i], foundArtist)) continue;
            StringBuilder rest = new StringBuilder();
            for (int j = 0; j < parts.length; j++) {
                if (j != i) rest.append(parts[j]).append(' ');
            }
            if (sameSong(rest.toString(), parts[i], found,
                    foundArtist)) return true;
        }
        return false;
    }

    /** O titulo encontrado nao traz palavras a mais, e nao falta
     *  nele nenhuma palavra do titulo pedido. */
    private static boolean sameSong(String title, String artist,
            List<String> found, String foundArtist) {
        Set<String> names = new HashSet<>(words(artist));
        names.addAll(words(foundArtist));
        List<String> wanted = words(title);
        Set<String> known = new HashSet<>(wanted);
        known.addAll(names);
        known.addAll(NOISE);
        if (!known.containsAll(found)) return false;
        boolean any = false;
        for (String word : wanted) {
            if (found.contains(word)) any = true;
            else if (!names.contains(word) && !NOISE.contains(word)) {
                return false;
            }
        }
        return any;
    }

    private static boolean sameArtist(String wanted, String found) {
        for (String a : names(wanted)) {
            for (String b : names(found)) {
                if (a.equals(b) || inside(a, b) || inside(b, a)
                        // Canal "EduardoManhicaVEVO".
                        || a.replace(" ", "").equals(
                                b.replace(" ", "") + "vevo")) {
                    return true;
                }
            }
        }
        return false;
    }

    /** So nomes com duas palavras ou mais: "Eduardo" nao e
     *  "Eduardo Manhica". */
    private static boolean inside(String longer, String name) {
        return name.contains(" ")
                && (" " + longer + " ").contains(" " + name + " ");
    }

    /** O nome inteiro e cada um dos artistas, normalizados. */
    private static List<String> names(String artist) {
        List<String> names = new ArrayList<>();
        if (artist == null) return names;
        List<String> pieces = new ArrayList<>();
        pieces.add(artist);
        pieces.addAll(Arrays.asList(artist.split("(?i)[,;&/+]"
                + "|\\s(?:feat|ft|featuring|with|and|vs|x|e)\\.?\\s")));
        for (String piece : pieces) {
            List<String> all = words(piece);
            List<String> useful = new ArrayList<>(all);
            useful.removeAll(NOISE);
            String name = String.join(" ",
                    useful.isEmpty() ? all : useful);
            if (!name.isEmpty()) names.add(name);
        }
        return names;
    }

    private static String clean(String title) {
        return LrclibClient.cleanSongTitle(title).replaceAll(
                "(?i)\\b(?:feat|ft|featuring|prod)\\b\\.?"
                        + "(?:(?!" + DASH + ").)*", " ");
    }

    /** Minusculas, sem acentos nem pontuacao. */
    private static List<String> words(String text) {
        List<String> words = new ArrayList<>();
        if (text == null) return words;
        String plain = Normalizer.normalize(text, Normalizer.Form.NFKD)
                .replaceAll("\\p{M}+", "")
                .replaceAll("['\u2019\u2018`]", "")
                .toLowerCase(Locale.ROOT);
        for (String word : plain.split("[^\\p{L}\\p{N}]+")) {
            if (!word.isEmpty()) words.add(word);
        }
        return words;
    }
}
