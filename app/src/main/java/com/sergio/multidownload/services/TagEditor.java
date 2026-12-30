package com.sergio.multidownload.services;

import com.sergio.multidownload.download.engine.AudioTagger;
import com.sergio.multidownload.utils.Quiet;

import java.io.File;
import java.util.Arrays;
import java.util.Locale;

/** Muda o titulo, o artista e a capa de um MP3 ou M4A do telemovel,
 *  sem tocar no som nem nos outros dados do ficheiro. */
public final class TagEditor {
    public enum Result {
        DONE,
        /** Formato que nao se sabe reescrever sem perder dados. */
        UNSUPPORTED,
        FAILED
    }

    private TagEditor() { }

    public static boolean supports(String path) {
        String name = path.toLowerCase(Locale.ROOT);
        return name.endsWith(".mp3") || name.endsWith(".m4a");
    }

    /** cover: JPEG ou PNG, ou null para manter a que la esta. Escreve
     *  ao lado, rele e so entao troca: se algo falhar, a musica fica
     *  como estava. */
    public static Result edit(File audio, String title, String artist,
                              byte[] cover) {
        if (!supports(audio.getName())) return Result.UNSUPPORTED;
        boolean mp3 = audio.getName().toLowerCase(Locale.ROOT)
                .endsWith(".mp3");
        File temp = new File(audio.getPath() + ".tagtmp");
        try {
            boolean written = mp3
                    ? Id3Tags.edit(audio, temp, cover, title, artist)
                    : Mp4Tags.edit(audio, temp, cover, title, artist);
            if (!written) return Result.UNSUPPORTED;
            if (!title.equals(AudioTagger.existingText(temp, mp3, true))
                    || !artist.equals(AudioTagger.existingText(temp,
                            mp3, false))
                    || cover != null && !Arrays.equals(cover,
                            AudioTagger.extractCover(temp, mp3))) {
                return Result.FAILED;
            }
            // Troca num so passo: a musica nunca deixa de existir, e
            // quem a esta a tocar continua a ler a antiga.
            return temp.renameTo(audio) ? Result.DONE : Result.FAILED;
        } catch (Exception | OutOfMemoryError failed) {
            Quiet.note(failed);
            return Result.FAILED;
        } finally {
            temp.delete();
        }
    }
}
