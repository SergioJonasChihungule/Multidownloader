package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.utils.Quiet;
import com.sergio.multidownload.data.models.Mp4Box;
import com.sergio.multidownload.services.Id3Tags;
import com.sergio.multidownload.services.Mp4Boxes;
import com.sergio.multidownload.services.Mp4Tags;
import com.sergio.multidownload.utils.PlainText;
import com.sergio.multidownload.utils.TagBytes;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

/**
 * Embute capa + titulo/artista no ficheiro de audio final.
 *
 * O download nativo M4A guarda a faixa pura do YouTube, sem
 * capa nem metadados: nos Recentes a capa aparecia (ficheiro
 * separado em .private/thumbs), mas no gestor de ficheiros e
 * no Samsung Music o .m4a vinha com o icone generico. O
 * --embed-thumbnail do yt-dlp so cobre o caminho yt-dlp.
 *
 * M4A/MP4: escreve udta/meta/ilst com covr (JPEG/PNG),
 * (c)nam e (c)ART, ajustando stco/co64 se o moov crescer
 * antes do mdat. MP3: tag ID3v2.3 com APIC/TIT2/TPE1,
 * preservando as outras frames. Escrita em temporario na
 * mesma pasta, verificacao por re-leitura (capa presente e
 * valida) e so depois substituicao do original: se algo
 * falhar, o audio fica intacto. Sem dependencias e sem
 * recodificar: copiar ~5 MB demora decimas de segundo.
 */

/**
 * Fachada das tags de audio: orquestra embed/verificacao e
 * delega o formato em services.Id3Tags (MP3) e
 * services.Mp4Tags/Mp4Boxes (M4A), com bytes partilhados em
 * utils.TagBytes e modelos em data.models. API e
 * comportamento inalterados.
 */
public final class AudioTagger {

    private AudioTagger() { }

    /**
     * Garante capa+titulo+artista embutidos. Devolve true se
     * o ficheiro final ficou verificado com capa. Se ja tiver
     * capa e titulo (caminho yt-dlp), nao reescreve nada.
     */
    public static boolean embed(File audio, File cover, String title,
                         String artist) {
        try {
            if (audio == null || !audio.isFile()
                    || audio.length() <= 0) return false;
            String name = audio.getName()
                    .toLowerCase(java.util.Locale.ROOT);
            boolean mp3 = name.endsWith(".mp3");
            boolean m4a = name.endsWith(".m4a")
                    || name.endsWith(".mp4");
            if (!mp3 && !m4a) return false;
            // Sempre reescrever: o yt-dlp podia ter capa+titulo
            // mas SEM artista (Samsung: «Desconhecido»). O
            // atalho antigo hasCoverAndTitle desistia nesses
            // casos. A capa entra inteira, nas dimensoes
            // originais e sem recorte (jpegCover).
            byte[] image = null;
            if (cover != null && cover.isFile()
                    && cover.length() > 0) {
                // Teto alto: capa maxima (PNG grande) nao pode
                // ficar de fora por tamanho.
                image = TagBytes.readAll(cover, 16 * 1024 * 1024);
                if (image != null && TagBytes.imageType(image) == 0) {
                    image = null;
                }
            }
            if (image == null) image = extractCover(audio, mp3);
            if (image == null || TagBytes.imageType(image) == 0) return false;
            String t = title == null ? "" : PlainText.of(title).trim();
            String a = artist == null ? "" : PlainText.of(artist).trim();
            if (t.isEmpty()) t = existingText(audio, mp3, true);
            if (a.isEmpty()) a = existingText(audio, mp3, false);
            File tmp = new File(audio.getParentFile(),
                    audio.getName() + ".tagtmp");
            boolean ok = mp3
                    ? Id3Tags.writeMp3(audio, tmp, image, t, a)
                    : Mp4Tags.writeM4a(audio, tmp, image, t, a);
            if (!ok || !tmp.isFile() || tmp.length() <= 0
                    || !hasCoverTitleArtist(tmp, mp3, a)) {
                tmp.delete();
                return false;
            }
            // Substituir so com o temporario verificado.
            File bak = new File(audio.getParentFile(),
                    audio.getName() + ".tagbak");
            bak.delete();
            if (!audio.renameTo(bak)) {
                tmp.delete();
                return false;
            }
            if (!tmp.renameTo(audio)) {
                bak.renameTo(audio);
                tmp.delete();
                return false;
            }
            bak.delete();
            return hasCoverTitleArtist(audio, mp3, a);
        } catch (Throwable th) {
            return false;
        }
    }

    /** Capa valida (JPEG/PNG) e titulo presentes no ficheiro. */
    public static boolean hasCoverAndTitle(File audio, boolean mp3) {
        try {
            if (mp3) {
                byte[][] frames = Id3Tags.readId3Frames(audio);
                boolean apic = false, tit2 = false;
                if (frames != null) {
                    for (byte[] frame : frames) {
                        String id = new String(frame, 0, 4, TagBytes.LATIN);
                        if ("APIC".equals(id)
                                && Id3Tags.apicImageType(frame) != 0) {
                            apic = true;
                        }
                        if ("TIT2".equals(id) && frame.length > 11) {
                            tit2 = true;
                        }
                    }
                }
                return apic && tit2;
            }
            byte[] moov = Mp4Boxes.readMoov(audio);
            if (moov == null) return false;
            byte[] ilst = Mp4Tags.findIlst(moov);
            if (ilst == null) return false;
            boolean covr = false, nam = false;
            for (Mp4Box child : Mp4Boxes.children(ilst, 8, ilst.length)) {
                if ("covr".equals(child.type)) {
                    byte[] data = Mp4Tags.dataPayload(ilst, child);
                    if (data != null && TagBytes.imageType(data) != 0) {
                        covr = true;
                    }
                }
                if (TagBytes.NAM.equals(child.type)
                        && Mp4Tags.dataPayload(ilst, child) != null) {
                    nam = true;
                }
            }
            return covr && nam;
        } catch (Throwable th) {
            return false;
        }
    }

    /** Capa+titulo e, se pedido, artista, relidos do ficheiro. */
    public static boolean hasCoverTitleArtist(File audio, boolean mp3,
                                       String artist) {
        if (!hasCoverAndTitle(audio, mp3)) return false;
        if (artist == null || artist.trim().isEmpty()) return true;
        String found = existingText(audio, mp3, false);
        return artist.trim().equals(found);
    }

    /** Titulo (true) ou artista (false) ja embutido, ou "". */
    public static String existingText(File audio, boolean mp3,
                               boolean title) {
        try {
            if (mp3) {
                byte[][] frames = Id3Tags.readId3Frames(audio);
                if (frames == null) return "";
                String want = title ? "TIT2" : "TPE1";
                for (byte[] frame : frames) {
                    if (want.equals(new String(frame, 0, 4, TagBytes.LATIN))
                            && frame.length > 5) {
                        return Id3Tags.decodeId3Text(frame);
                    }
                }
                return "";
            }
            byte[] moov = Mp4Boxes.readMoov(audio);
            if (moov == null) return "";
            byte[] ilst = Mp4Tags.findIlst(moov);
            if (ilst == null) return "";
            String want = title ? TagBytes.NAM : TagBytes.ART;
            for (Mp4Box child : Mp4Boxes.children(ilst, 8, ilst.length)) {
                if (want.equals(child.type)) {
                    byte[] data = Mp4Tags.dataPayload(ilst, child);
                    if (data != null) {
                        return new String(data, TagBytes.UTF8).trim();
                    }
                }
            }
        } catch (Throwable ignored) {
            Quiet.note(ignored);
        }
        return "";
    }

    /** Bytes da capa ja embutida, ou null. */
    public static byte[] extractCover(File audio, boolean mp3) {
        try {
            if (mp3) {
                byte[][] frames = Id3Tags.readId3Frames(audio);
                if (frames == null) return null;
                for (byte[] frame : frames) {
                    if ("APIC".equals(
                            new String(frame, 0, 4, TagBytes.LATIN))) {
                        int pos = 5;
                        while (pos < frame.length
                                && frame[pos] != 0) pos++;
                        pos += 2;
                        while (pos < frame.length
                                && frame[pos] != 0) pos++;
                        pos++;
                        if (pos < frame.length) {
                            byte[] image =
                                    new byte[frame.length - pos];
                            System.arraycopy(frame, pos, image, 0,
                                    image.length);
                            if (TagBytes.imageType(image) != 0) return image;
                        }
                    }
                }
                return null;
            }
            byte[] moov = Mp4Boxes.readMoov(audio);
            if (moov == null) return null;
            byte[] ilst = Mp4Tags.findIlst(moov);
            if (ilst == null) return null;
            for (Mp4Box child : Mp4Boxes.children(ilst, 8, ilst.length)) {
                if ("covr".equals(child.type)) {
                    byte[] data = Mp4Tags.dataPayload(ilst, child);
                    if (data != null && TagBytes.imageType(data) != 0) {
                        return data;
                    }
                }
            }
        } catch (Throwable ignored) {
            Quiet.note(ignored);
        }
        return null;
    }

    /** Grava a capa embutida num ficheiro, tal como esta. */
    public static boolean extractCoverTo(File audio, boolean mp3,
                                  File dest) {
        byte[] image = extractCover(audio, mp3);
        if (image == null) return false;
        try (OutputStream out = new FileOutputStream(dest)) {
            out.write(image);
            return dest.length() > 0;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
