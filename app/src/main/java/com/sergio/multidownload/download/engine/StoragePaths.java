package com.sergio.multidownload.download.engine;

import com.sergio.multidownload.utils.PlainText;

import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Environment;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Pastas finais exatamente na raiz do armazenamento interno:
 * /storage/emulated/0/MultiDownloader/audio
 * /storage/emulated/0/MultiDownloader/vídeo
 * /storage/emulated/0/MultiDownloader/status
 * /storage/emulated/0/MultiDownloader/capturas
 * /storage/emulated/0/MultiDownloader/log/error (CrashLog)
 * Dados da app (pasta oculta, fora dos dados internos):
 * /storage/emulated/0/MultiDownloader/.private
 *   encriptados/indice do Cofre na raiz de .private
 *   downloads/  pastas de trabalho e parciais (pausados)
 *   thumbs/     capas dos Recentes
 *   temp/       temporarios de download directo
 * Dentro da app (cache privada, apagados no fim) ficam so a
 * sessao/cookies, a cache da extraccao e o temporario
 * desencriptado do Cofre: em texto simples na pasta partilhada
 * eram a sessao e o video do Cofre ao alcance de outras apps.
 * Escrita direta (permissao de todo o armazenamento) + MediaScanner
 * para aparecer na galeria. Nada em Music/Movies/Pictures.
 */
public final class StoragePaths {
    public static final String AUDIO_LABEL = "MultiDownloader/audio";
    public static final String VIDEO_LABEL = "MultiDownloader/vídeo";
    public static final String STATUS_LABEL = "MultiDownloader/status";
    public static final String CAPTURES_LABEL =
            "MultiDownloader/capturas";

    private StoragePaths() { }

    /** Pasta unica da app: /storage/emulated/0/MultiDownloader */
    public static File root() {
        return new File(Environment.getExternalStorageDirectory(),
                "MultiDownloader");
    }

    public static File audioDir() { return new File(root(), "audio"); }
    public static File videoDir() { return new File(root(), "vídeo"); }
    public static File statusDir() { return new File(root(), "status"); }
    /** Imagens tiradas dos videos no leitor da aba Video. */
    public static File capturesDir() {
        return new File(root(), "capturas");
    }

    /** Cofre: /storage/emulated/0/MultiDownloader/.private */
    public static File privateDir() {
        return new File(root(), ".private");
    }

    /** Cria .private com .nomedia (nunca aparece na galeria). */
    public static File ensurePrivate() throws IOException {
        File dir = ensure(privateDir());
        File nomedia = new File(dir, ".nomedia");
        if (!nomedia.isFile()) {
            try (FileOutputStream out =
                         new FileOutputStream(nomedia)) {
                out.flush();
                out.getFD().sync();
            }
        }
        return dir;
    }

    public static File downloadsDir() {
        return new File(privateDir(), "downloads");
    }

    public static File thumbsDir() {
        return new File(privateDir(), "thumbs");
    }

    public static File tempDir() {
        return new File(privateDir(), "temp");
    }

    public static File vaultTempDir() {
        return new File(tempDir(), "vault");
    }

    /** Subpasta de .private criada (com .nomedia na raiz). */
    public static File ensurePrivateSubdir(File dir)
            throws IOException {
        ensurePrivate();
        return ensure(dir);
    }

    public static boolean hasAccess() {
        return Environment.isExternalStorageManager();
    }

    public static File ensure(File dir) throws IOException {
        if (!hasAccess()) {
            throw new IOException("Preciso que me deixes aceder "
                    + "aos ficheiros do telemóvel para poder "
                    + "guardar.");
        }
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("Não consegui criar a pasta "
                    + dir.getAbsolutePath());
        }
        return dir;
    }

    /**
     * Nome de ficheiro seguro a partir de um titulo qualquer:
     * sem separadores de caminho (/ e \ criavam subpastas, ex.
     * «vth3ccf/e_assim_que_uma_mulher...»), sem caracteres
     * ilegais/controlos, sem pontos/espacos nas pontas e com
     * comprimento limitado em bytes UTF-8 (acentos contam
     * mais), preservando a extensao.
     */
    public static String safeFileName(String displayName) {
        String name = displayName == null ? ""
                : PlainText.of(displayName);
        // Nunca aceitar caminho: so o ultimo componente interessa,
        // mas o separador vira "_" para nao perder o titulo.
        StringBuilder cleaned = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == 0x7f || "/\\:*?\"<>|".indexOf(c) >= 0) {
                cleaned.append('_');
            } else {
                cleaned.append(c);
            }
        }
        name = cleaned.toString().replaceAll("_+", "_")
                .replaceAll("\\s+", " ").trim();
        while (name.startsWith(".") || name.startsWith(" ")) {
            name = name.substring(1).trim();
        }
        while (name.endsWith(".") || name.endsWith(" ")) {
            name = name.substring(0, name.length() - 1).trim();
        }
        if (name.isEmpty() || name.equals(".") || name.equals("..")) {
            return "video";
        }
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        if (ext.length() > 16) {
            base = name;
            ext = "";
        }
        // Limite conservador: sistemas de ficheiros aceitam 255
        // bytes por nome; titulos longos com acentos passavam.
        int maxBaseBytes = 180 - ext.getBytes(
                java.nio.charset.StandardCharsets.UTF_8).length;
        while (!base.isEmpty() && base.getBytes(
                java.nio.charset.StandardCharsets.UTF_8).length
                > maxBaseBytes) {
            base = base.substring(0, base.length() - 1);
        }
        base = base.trim();
        while (base.endsWith(".") || base.endsWith(" ")) {
            base = base.substring(0, base.length() - 1).trim();
        }
        return (base.isEmpty() ? "video" : base) + ext;
    }

    /** Nome livre na pasta: nome.ext, nome (1).ext, ... */
    public static File uniqueFile(File dir, String displayName) {
        displayName = safeFileName(displayName);
        File dest = new File(dir, displayName);
        if (!dest.exists()) return dest;
        int dot = displayName.lastIndexOf('.');
        String base = dot > 0 ? displayName.substring(0, dot)
                : displayName;
        String ext = dot > 0 ? displayName.substring(dot) : "";
        for (int i = 1; ; i++) {
            dest = new File(dir, base + " (" + i + ")" + ext);
            if (!dest.exists()) return dest;
        }
    }

    public static void copyStream(InputStream in, OutputStream out)
            throws IOException {
        byte[] buffer = new byte[1024 * 1024];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        out.flush();
    }

    /**
     * Copia source para dir/displayName (nome unico), faz scan para a
     * galeria e devolve o ficheiro final. Em falha apaga o parcial.
     */
    public static final class CopyResult {
        public final File file;
        public final Uri uri;
        CopyResult(File file, Uri uri) {
            this.file = file;
            this.uri = uri;
        }
    }

    public static File copyToRoot(Context context, File source,
                                  File dir, String displayName,
                                  String mime) throws IOException {
        return copyToRootWithUri(context, source, dir,
                displayName, mime).file;
    }

    /** Como copyToRootWithUri, mas MOVE a origem (mesmo
     *  volume: .private e destino vivem em emulated/0):
     *  sem duplicar o ficheiro no «A guardar» nem exigir
     *  2x o espaco nessa fase. Se o rename falhar (outro
     *  volume), cai para a copia. So para ficheiros de
     *  trabalho da app — nunca para originais do utilizador
     *  (status WhatsApp continua a copiar). */
    public static CopyResult moveToRootWithUri(Context context,
                                  File source, File dir,
                                  String displayName, String mime)
                                  throws IOException {
        ensure(dir);
        if (source == null || !source.isFile()
                || source.length() <= 0) {
            throw new IOException("O ficheiro descarregado não "
                    + "está disponível para guardar. Tenta outra vez.");
        }
        long sourceLength = source.length();
        File dest = uniqueFile(dir, displayName);
        File temp = uniqueFile(dir, "." + dest.getName() + ".part");
        if (!source.renameTo(temp)) {
            return copyToRootWithUri(context, source, dir,
                    displayName, mime);
        }
        if (temp.length() != sourceLength
                || !temp.renameTo(dest)) {
            // Nao perder o download: tenta devolver a origem
            // e guardar por copia.
            if (!temp.renameTo(source)) {
                throw new IOException("Não consegui concluir a "
                        + "gravação em " + dest.getAbsolutePath()
                        + ". Tenta outra vez.");
            }
            return copyToRootWithUri(context, source, dir,
                    displayName, mime);
        }
        Uri uri = scan(context, dest, mime);
        return new CopyResult(dest, uri);
    }

    /**
     * Copia para um temporario na mesma pasta, fecha e sincroniza
     * os streams, confirma o tamanho e so depois renomeia para o
     * nome final e faz scan. Assim o MediaScanner/galeria nunca
     * ve um ficheiro ainda aberto ou parcial, e uma falha nao
     * deixa um destino truncado com nome final.
     */
    public static CopyResult copyToRootWithUri(Context context,
                                  File source, File dir,
                                  String displayName, String mime)
                                  throws IOException {
        ensure(dir);
        if (source == null || !source.isFile()
                || source.length() <= 0) {
            throw new IOException("O ficheiro descarregado não "
                    + "está disponível para guardar. Tenta outra vez.");
        }
        long sourceLength = source.length();
        File dest = uniqueFile(dir, displayName);
        File temp = uniqueFile(dir, "." + dest.getName() + ".part");
        try {
            try (InputStream in = new FileInputStream(source);
                 FileOutputStream out = new FileOutputStream(temp)) {
                copyStream(in, out);
                out.flush();
                out.getFD().sync();
            }
            if (temp.length() != sourceLength) {
                throw new IOException("Cópia incompleta para "
                        + dest.getAbsolutePath() + ". Tenta outra vez.");
            }
            if (!temp.renameTo(dest)) {
                throw new IOException("Não consegui concluir a "
                        + "gravação em " + dest.getAbsolutePath()
                        + ". Tenta outra vez.");
            }
        } catch (IOException e) {
            temp.delete();
            String message = e.getMessage();
            if (message != null && (message.startsWith("Cópia")
                    || message.startsWith("Não consegui")
                    || message.startsWith("O ficheiro"))) {
                throw e;
            }
            throw new IOException("Não consegui guardar o ficheiro em "
                    + dir.getAbsolutePath() + ". Verifica o espaço "
                    + "livre e tenta outra vez.", e);
        }
        // Scan apenas com o ficheiro final fechado e renomeado.
        Uri uri = scan(context, dest, mime);
        return new CopyResult(dest, uri);
    }

    /**
     * MediaScanner sincrono (espera ate 5 s): devolve o URI de
     * conteudo da galeria, ou null se o scan nao respondeu a tempo
     * (o ficheiro fica na pasta na mesma e aparece depois).
     */
    public static Uri scan(Context context, File file, String mime) {
        final Uri[] result = new Uri[1];
        CountDownLatch latch = new CountDownLatch(1);
        try {
            MediaScannerConnection.scanFile(context,
                    new String[] {file.getAbsolutePath()},
                    mime == null ? null : new String[] {mime},
                    (path, uri) -> {
                        result[0] = uri;
                        latch.countDown();
                    });
            latch.await(5, TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
        return result[0];
    }

    /** Scan assincrono (remocoes/movimentos): atualiza a galeria. */
    public static void scanAsync(Context context, File file,
                                 String mime) {
        try {
            MediaScannerConnection.scanFile(context,
                    new String[] {file.getAbsolutePath()},
                    mime == null ? null : new String[] {mime}, null);
        } catch (Exception ignored) {
        }
    }
}
