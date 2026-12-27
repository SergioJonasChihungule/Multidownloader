package com.sergio.multidownload.utils.vault;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Fixa o formato v3 do Cofre: so testa, nao o altera. */
public class VaultCryptoTest {
    private static final int MIB = 1024 * 1024;
    private static final int HEAD = 4 + 12;
    private static final int CHUNK = 5 + MIB + 16;

    @Rule public final TemporaryFolder tmp = new TemporaryFolder();
    private final byte[] key = VaultCrypto.random(32);

    private File encrypt(byte[] plain) throws Exception {
        File file = tmp.newFile();
        VaultCrypto.encryptStreamKey(new ByteArrayInputStream(plain),
                file, key);
        return file;
    }

    private byte[] decrypt(File enc, byte[] withKey) throws Exception {
        File out = tmp.newFile();
        VaultCrypto.decryptFile(enc, out, null, withKey);
        return Files.readAllBytes(out.toPath());
    }

    @Test public void idaEVoltaNosLimitesDosBlocos() throws Exception {
        for (int size : new int[] {0, 1, MIB - 1, MIB, MIB + 1, 2 * MIB}) {
            byte[] plain = VaultCrypto.random(size);
            assertArrayEquals(plain, decrypt(encrypt(plain), key));
        }
    }

    @Test public void recusaChaveErrada() throws Exception {
        File enc = encrypt(new byte[] {1, 2, 3});
        assertThrows(javax.crypto.AEADBadTagException.class,
                () -> decrypt(enc, VaultCrypto.random(32)));
    }

    @Test public void recusaBytesAlteradosCortadosOuTrocados()
            throws Exception {
        File enc = encrypt(VaultCrypto.random(2 * MIB + 10));
        byte[] good = Files.readAllBytes(enc.toPath());

        byte[] flipped = good.clone();
        flipped[5000] ^= 1;
        byte[] cut = Arrays.copyOf(good, HEAD + 2 * CHUNK);
        byte[] swapped = good.clone();
        System.arraycopy(good, HEAD, swapped, HEAD + CHUNK, CHUNK);
        System.arraycopy(good, HEAD + CHUNK, swapped, HEAD, CHUNK);

        for (byte[] bad : new byte[][] {flipped, cut, swapped}) {
            Files.write(enc.toPath(), bad);
            assertThrows(Exception.class, () -> decrypt(enc, key));
        }
    }
}
