package com.sergio.multidownload.utils.vault;

import android.util.Base64;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Cripto do Cofre: PBKDF2 do PIN, AES-GCM v3 em streaming
 * por blocos (v1/v2 antigos so leitura), verificador e
 * prova do PIN pelo cabecalho. Sem estado nem UI.
 */
public final class VaultCrypto {

    private VaultCrypto() { }

    // 300k: metade das 600k anteriores, para abrir o Cofre
    // em cerca de metade do tempo. Cofres a 120k/600k migram
    // (re-encriptam) no primeiro PIN certo.
    public static final int ITERATIONS = 300_000;
    // Ficheiros v1 guardam salt proprio derivado com 120k:
    // leitura antiga mantem esse valor.
    public static final int LEGACY_ITERATIONS = 120_000;
    private static final byte[] MAGIC = {'M', 'D', 'V', '1'};
    private static final byte[] MAGIC_V2 = {'M', 'D', 'V', '2'};
    private static final byte[] MAGIC_V3 = {'M', 'D', 'V', '3'};
    // Bloco autenticado do formato v3: 1 MiB de texto limpo por
    // bloco AES-GCM proprio. Nunca o ficheiro inteiro num so
    // Cipher (a desencriptacao GCM de um so bloco pode reter
    // tudo em memoria ate ao doFinal e rebentar em ficheiros
    // grandes) nem em RAM: streaming real bloco a bloco.
    private static final int CHUNK_PLAIN = 1024 * 1024;
    private static final int GCM_TAG = 16;

    /** Progresso por bytes durante streaming (encriptar/desencriptar). */
    public interface ByteProgress {
        void onBytes(long done);
    }

    public static byte[] random(int n) {
        byte[] bytes = new byte[n];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }

    public static String b64(byte[] bytes) {
        return Base64.encodeToString(bytes, Base64.NO_WRAP);
    }

    public static byte[] unb64(String text) {
        // Tolerante: versoes antigas podem ter gravado com
        // quebras de linha/espacos; NO_WRAP rejeitava e o PIN
        // certo parecia impossivel de verificar.
        return Base64.decode(text == null ? ""
                : text.trim(), Base64.DEFAULT);
    }

    public static byte[] derive(char[] pin, byte[] salt, int bytes)
            throws Exception {
        return derive(pin, salt, bytes, ITERATIONS);
    }

    public static byte[] derive(char[] pin, byte[] salt, int bytes,
                                 int iterations)
            throws Exception {
        PBEKeySpec spec = new PBEKeySpec(pin, salt, iterations,
                bytes * 8);
        try {
            return SecretKeyFactory.getInstance(
                    "PBKDF2WithHmacSHA256").generateSecret(spec)
                    .getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    public static Cipher cipher(int mode, char[] pin, byte[] salt,
                                 byte[] iv) throws Exception {
        // So formato v1 (salt proprio, era 120k): leitura.
        byte[] key = derive(pin, salt, 32, LEGACY_ITERATIONS);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, iv));
        Arrays.fill(key, (byte) 0);
        return cipher;
    }

    public static Cipher cipherWithKey(int mode, byte[] key,
                                        byte[] iv) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, iv));
        return cipher;
    }

    /** PIN mesmo errado: hash antigo nao bate ou o AES-GCM do
     *  indice recusa a chave. Outros erros nao contam. */
    public static boolean isWrongPin(Exception e) {
        return e instanceof javax.crypto.AEADBadTagException
                || (e instanceof IllegalStateException
                        && "pin".equals(e.getMessage()));
    }

    /** Alteracao de PIN a meio e foi dado o PIN antigo:
     *  nao e PIN errado, pede-se o novo para concluir. */
    public static boolean isPinChangePending(Exception e) {
        return e instanceof IllegalStateException
                && "pin-change-pending".equals(e.getMessage());
    }

    /** So digitos ASCII: espacos/invisiveis do teclado do
     *  dialogo nunca mudam o PIN derivado. */
    public static String pinDigits(String raw) {
        if (raw == null) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c >= '0' && c <= '9') out.append(c);
        }
        return out.toString();
    }

    public static byte[] keyVerifier(byte[] key, byte[] salt)
            throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        mac.update("MultiDownloader vault verifier v1"
                .getBytes(StandardCharsets.UTF_8));
        return mac.doFinal(salt);
    }

    /** Encripta um segredo curto com a chave nova do Cofre
     *  (marcador de alteracao de PIN): nonce(12) | AES-GCM.
     *  Sem o PIN novo nao se le o segredo antigo. */
    public static byte[] wrapSecret(byte[] secret, byte[] key)
            throws Exception {
        byte[] nonce = random(12);
        Cipher cipher = cipherWithKey(Cipher.ENCRYPT_MODE, key, nonce);
        cipher.updateAAD("MultiDownloader vault pin change v1"
                .getBytes(StandardCharsets.UTF_8));
        byte[] enc = cipher.doFinal(secret);
        byte[] out = new byte[nonce.length + enc.length];
        System.arraycopy(nonce, 0, out, 0, nonce.length);
        System.arraycopy(enc, 0, out, nonce.length, enc.length);
        return out;
    }

    public static byte[] unwrapSecret(byte[] wrapped, byte[] key)
            throws Exception {
        if (wrapped == null || wrapped.length <= 12 + GCM_TAG) {
            throw new IllegalStateException("formato");
        }
        byte[] nonce = Arrays.copyOfRange(wrapped, 0, 12);
        Cipher cipher = cipherWithKey(Cipher.DECRYPT_MODE, key, nonce);
        cipher.updateAAD("MultiDownloader vault pin change v1"
                .getBytes(StandardCharsets.UTF_8));
        return cipher.doFinal(wrapped, 12, wrapped.length - 12);
    }

    /**
     * Formato v3 (escrita): MAGIC_V3 | nonce-base(12) | blocos.
     * Cada bloco: len(4 BE, bytes cifrados incl. tag) |
     * flags(1; bit0=ultimo) | AES-GCM(<=1 MiB) com nonce =
     * base XOR contador do bloco e AAD = indice|flags|len.
     * Autenticado bloco a bloco: truncar/reordenar falha.
     * Formatos v1 (salt proprio) e v2 (chave do Cofre, um so
     * Cipher) continuam legiveis na leitura.
     */
    public static long encryptStreamKey(InputStream in, File dest,
                                  byte[] key) throws Exception {
        return encryptStreamKey(in, dest, key, null);
    }

    public static long encryptStreamKey(InputStream in, File dest,
                                  byte[] key, ByteProgress progress)
            throws Exception {
        byte[] baseNonce = random(12);
        long plain = 0;
        long index = 0;
        byte[] current = new byte[CHUNK_PLAIN];
        int currentLen = Math.max(0, VaultFileUtils.readUpTo(in, current));
        try (FileOutputStream fos = new FileOutputStream(dest);
             BufferedOutputStream out =
                     new BufferedOutputStream(fos, 64 * 1024)) {
            out.write(MAGIC_V3);
            out.write(baseNonce);
            while (true) {
                byte[] next = new byte[CHUNK_PLAIN];
                int nextLen = currentLen == CHUNK_PLAIN
                        ? VaultFileUtils.readUpTo(in, next) : -1;
                boolean last = nextLen <= 0;
                Cipher cipher = cipherWithKey(Cipher.ENCRYPT_MODE,
                        key, chunkNonce(baseNonce, index));
                byte[] header = chunkHeader(currentLen + GCM_TAG,
                        last);
                cipher.updateAAD(chunkAad(index, header));
                byte[] enc = cipher.doFinal(current, 0, currentLen);
                out.write(header);
                out.write(enc);
                plain += currentLen;
                if (progress != null) progress.onBytes(plain);
                if (last) break;
                current = next;
                currentLen = nextLen;
                index++;
            }
            out.flush();
            fos.getFD().sync();
        }
        return plain;
    }

    public static void decryptFile(File enc, File dest, char[] pin,
                             byte[] key) throws Exception {
        decryptFile(enc, dest, pin, key, null);
    }

    public static void decryptFile(File enc, File dest, char[] pin,
                             byte[] key, ByteProgress progress)
            throws Exception {
        try (InputStream in = new FileInputStream(enc);
             FileOutputStream fos = new FileOutputStream(dest);
             BufferedOutputStream out =
                     new BufferedOutputStream(fos, 64 * 1024)) {
            decryptStream(in, out, pin, key, null, progress, -1);
            out.flush();
            fos.getFD().sync();
        } catch (Exception e) {
            dest.delete();
            throw e;
        }
    }

    /**
     * Desencripta em streaming qualquer formato: v3 bloco a
     * bloco (memoria = 1 bloco), v1/v2 antigos com um so Cipher
     * (ficheiros antigos, em geral pequenos). maxPlain >= 0
     * impoe tecto (capas/indice em memoria).
     */
    public static long decryptStream(InputStream in, OutputStream out,
                               char[] pin, byte[] key,
                               boolean[] oldFormat,
                               ByteProgress progress, long maxPlain)
            throws Exception {
        byte[] magic = new byte[4];
        VaultFileUtils.readFully(in, magic);
        long plain = 0;
        if (Arrays.equals(magic, MAGIC_V3)) {
            if (key == null) throw new IllegalStateException("chave");
            byte[] baseNonce = new byte[12];
            VaultFileUtils.readFully(in, baseNonce);
            long index = 0;
            while (true) {
                byte[] header = new byte[5];
                VaultFileUtils.readFully(in, header);
                int cipherLen = ((header[0] & 0xff) << 24)
                        | ((header[1] & 0xff) << 16)
                        | ((header[2] & 0xff) << 8)
                        | (header[3] & 0xff);
                boolean last = (header[4] & 1) != 0;
                if (cipherLen < GCM_TAG
                        || cipherLen > CHUNK_PLAIN + GCM_TAG
                        || (!last && cipherLen != CHUNK_PLAIN + GCM_TAG)) {
                    throw new IllegalStateException("formato");
                }
                byte[] enc = new byte[cipherLen];
                VaultFileUtils.readFully(in, enc);
                Cipher cipher = cipherWithKey(Cipher.DECRYPT_MODE,
                        key, chunkNonce(baseNonce, index));
                cipher.updateAAD(chunkAad(index, header));
                byte[] dec = cipher.doFinal(enc);
                plain += dec.length;
                if (maxPlain >= 0 && plain > maxPlain) {
                    throw new IllegalStateException("grande demais");
                }
                out.write(dec);
                if (progress != null) progress.onBytes(plain);
                if (last) break;
                index++;
            }
            return plain;
        }
        Cipher cipher;
        if (Arrays.equals(magic, MAGIC_V2)) {
            if (key == null) throw new IllegalStateException("chave");
            byte[] iv = new byte[12];
            VaultFileUtils.readFully(in, iv);
            cipher = cipherWithKey(Cipher.DECRYPT_MODE, key, iv);
        } else if (Arrays.equals(magic, MAGIC)) {
            if (oldFormat != null) oldFormat[0] = true;
            byte[] salt = new byte[16];
            byte[] iv = new byte[12];
            VaultFileUtils.readFully(in, salt);
            VaultFileUtils.readFully(in, iv);
            cipher = cipher(Cipher.DECRYPT_MODE, pin, salt, iv);
        } else {
            throw new IllegalStateException("formato");
        }
        byte[] buffer = new byte[64 * 1024];
        int read;
        while ((read = in.read(buffer)) != -1) {
            byte[] dec = cipher.update(buffer, 0, read);
            if (dec != null && dec.length > 0) {
                plain += dec.length;
                if (maxPlain >= 0 && plain > maxPlain) {
                    throw new IllegalStateException("grande demais");
                }
                out.write(dec);
                if (progress != null) progress.onBytes(plain);
            }
        }
        byte[] tail = cipher.doFinal();
        plain += tail.length;
        if (maxPlain >= 0 && plain > maxPlain) {
            throw new IllegalStateException("grande demais");
        }
        out.write(tail);
        if (progress != null) progress.onBytes(plain);
        return plain;
    }

    /** Desencripta em memoria (capas/indice), em streaming e
     *  com tecto: nunca readAllBytes de ficheiro grande. */
    public static byte[] decryptBytes(File enc, char[] pin, byte[] key,
                                boolean[] oldFormat) throws Exception {
        if (enc.length() > 16L * 1024 * 1024) {
            throw new IllegalStateException("grande demais");
        }
        try (InputStream in = new FileInputStream(enc)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            decryptStream(in, out, pin, key, oldFormat, null,
                    16L * 1024 * 1024);
            return out.toByteArray();
        }
    }

    private static byte[] chunkNonce(byte[] base, long index) {
        byte[] nonce = base.clone();
        for (int i = 0; i < 8; i++) {
            nonce[11 - i] ^= (byte) (index >>> (8 * i));
        }
        return nonce;
    }

    private static byte[] chunkHeader(int cipherLen, boolean last) {
        return new byte[] {
                (byte) (cipherLen >>> 24), (byte) (cipherLen >>> 16),
                (byte) (cipherLen >>> 8), (byte) cipherLen,
                (byte) (last ? 1 : 0)};
    }

    private static byte[] chunkAad(long index, byte[] header) {
        byte[] aad = new byte[8 + header.length];
        for (int i = 0; i < 8; i++) {
            aad[7 - i] = (byte) (index >>> (8 * i));
        }
        System.arraycopy(header, 0, aad, 8, header.length);
        return aad;
    }

    /** Desencripta so o cabecalho/1o bloco (v3) ou ficheiro
     *  pequeno (v1/v2): AEAD ok = chave certa. */
    public static boolean canDecryptHead(File enc, char[] pin, byte[] key)
            throws Exception {
        try (InputStream in = new FileInputStream(enc)) {
            byte[] magic = new byte[4];
            VaultFileUtils.readFully(in, magic);
            if (Arrays.equals(magic, MAGIC_V3)) {
                if (key == null) return false;
                byte[] baseNonce = new byte[12];
                VaultFileUtils.readFully(in, baseNonce);
                byte[] header = new byte[5];
                VaultFileUtils.readFully(in, header);
                int cipherLen = ((header[0] & 0xff) << 24)
                        | ((header[1] & 0xff) << 16)
                        | ((header[2] & 0xff) << 8)
                        | (header[3] & 0xff);
                if (cipherLen < GCM_TAG
                        || cipherLen > CHUNK_PLAIN + GCM_TAG) {
                    return false;
                }
                byte[] chunk = new byte[cipherLen];
                VaultFileUtils.readFully(in, chunk);
                Cipher cipher = cipherWithKey(Cipher.DECRYPT_MODE,
                        key, chunkNonce(baseNonce, 0));
                cipher.updateAAD(chunkAad(0, header));
                cipher.doFinal(chunk);
                return true;
            }
            if (enc.length() > 4L * 1024 * 1024) return false;
            decryptBytes(enc, pin, key, null);
            return true;
        }
    }

    /** Ja esta com a chave nova? So v3 conta: v1 le-se pelo
     *  PIN (120k) e v2 pela chave antiga, ambos por migrar. */
    public static boolean alreadyMigrated(File enc, byte[] newKey) {
        try (InputStream in = new FileInputStream(enc)) {
            byte[] magic = new byte[4];
            VaultFileUtils.readFully(in, magic);
            if (!Arrays.equals(magic, MAGIC_V3)) return false;
        } catch (Exception e) {
            return false;
        }
        try {
            return canDecryptHead(enc, null, newKey);
        } catch (Exception e) {
            return false;
        }
    }
}
